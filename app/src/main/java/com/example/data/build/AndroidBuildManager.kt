package com.example.data.build

import android.content.Context
import com.example.data.projects.ProjectService
import com.example.data.security.ProviderCredentialVault
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkExportPreparation
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibilityLevel
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ReleaseSigningCredentials
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates Android APK compatibility inspection, Gradle/strings build configuration,
 * remote Gradle worker compilation, verified binary .apk storage, and export history.
 */
class AndroidBuildManager(
  private val context: Context,
  private val projectService: ProjectService,
  private val credentialVault: ProviderCredentialVault? = null,
  val configManager: BuildConfigurationManager = BuildConfigurationManager(),
  val compatibilityChecker: ProjectBuildCompatibilityChecker = ProjectBuildCompatibilityChecker(),
  val executionBackend: RemoteGradleBuildExecutor =
    RemoteGradleBuildExecutor(
      artifactStorage = BuildArtifactStorage(context),
      archiveService = projectService.archiveService,
    ),
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val activeJobs = ConcurrentHashMap<String, Job>()

  private val _environmentReport =
    MutableStateFlow(
      AndroidEnvironmentReport(
        activeMode = BuildRunnerMode.UNAVAILABLE,
        isOnDeviceGradleAvailable = false,
        remoteWorkerUrl = "",
        hasWorkerAuthToken = false,
        workerReachable = false,
        missingTools = listOf("Remote Android Build Worker URL"),
        summary =
          "On-device Gradle execution is unavailable inside Android apps. Configure a reachable Remote Android Build Worker to compile APKs.",
      )
    )
  val environmentReport: StateFlow<AndroidEnvironmentReport> = _environmentReport.asStateFlow()

  private val _activeBuilds = MutableStateFlow<Map<String, ActiveBuildStatus>>(emptyMap())

  fun observeBuildConfig(projectId: String): Flow<ProjectBuildConfig?> =
    projectService.repository.observeBuildConfig(projectId)

  fun observeBuildRecords(projectId: String): Flow<List<AndroidBuildRecord>> =
    projectService.repository.observeBuildRecords(projectId)

  fun observeActiveBuild(projectId: String): Flow<ActiveBuildStatus> =
    _activeBuilds.map { it[projectId] ?: ActiveBuildStatus(projectId = projectId) }

  fun observeBuildRunnerSettings(): Flow<BuildRunnerSettings?> =
    projectService.repository.observeBuildRunnerSettings()

  suspend fun refreshEnvironment(): AndroidEnvironmentReport {
    val settings = projectService.repository.getBuildRunnerSettings()
    val url = settings?.workerUrl.orEmpty()
    val token =
      if (settings?.hasAuthToken == true) {
        credentialVault?.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
      } else {
        credentialVault?.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
      }
    val report = executionBackend.probeEnvironment(url, token)
    _environmentReport.value = report
    return report
  }

  suspend fun saveWorkerSettings(
    workerUrl: String,
    authTokenInput: String?,
    clearAuthToken: Boolean = false,
  ): ProjectOperationResult<AndroidEnvironmentReport> {
    val trimmedUrl = workerUrl.trim().trimEnd('/')
    val normalizedUrl =
      if (trimmedUrl.isEmpty()) {
        ""
      } else {
        AndroidBuildUrlValidator.validateWorkerUrl(trimmedUrl).getOrElse { err ->
          return ProjectOperationResult.Error(err.message ?: "Invalid worker URL.")
        }
      }

    val existing = projectService.repository.getBuildRunnerSettings()
    var hasToken = existing?.hasAuthToken == true
    val cleanToken = authTokenInput?.trim().orEmpty()

    if (clearAuthToken) {
      credentialVault?.deleteApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
      hasToken = false
    } else if (cleanToken.isNotEmpty()) {
      val vault =
        credentialVault
          ?: return ProjectOperationResult.Error("Credential vault is unavailable to store worker token.")
      val saveRes = vault.saveApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY, cleanToken)
      if (saveRes.isFailure) {
        return ProjectOperationResult.Error(
          saveRes.exceptionOrNull()?.message ?: "Failed to store build worker token securely."
        )
      }
      hasToken = true
    }

    projectService.repository.saveBuildRunnerSettings(
      BuildRunnerSettings(
        id = BuildRunnerSettings.DEFAULT_ID,
        workerUrl = normalizedUrl,
        hasAuthToken = hasToken,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    )

    val report = refreshEnvironment()
    return ProjectOperationResult.Success(report)
  }

  fun inspectProject(
    project: Project,
    files: List<ProjectFile>,
    storedConfig: ProjectBuildConfig?,
    envReport: AndroidEnvironmentReport = _environmentReport.value,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): Pair<ProjectBuildConfig, BuildCompatibilityReport> {
    val effectiveConfig =
      configManager.resolveEffectiveConfig(
        project = project,
        files = files,
        storedConfig = storedConfig,
        unsavedOverrides = unsavedOverrides,
      )
    val compat =
      compatibilityChecker.inspect(
        project = project,
        files = files,
        envReport = envReport,
        unsavedOverrides = unsavedOverrides,
      )
    return effectiveConfig to compat
  }

  suspend fun saveBuildConfig(
    project: Project,
    files: List<ProjectFile>,
    candidate: ProjectBuildConfig,
    applyToWorkspaceFiles: Boolean = true,
  ): ProjectOperationResult<ProjectBuildConfig> {
    val validated =
      configManager.validateConfig(candidate).getOrElse { err ->
        return ProjectOperationResult.Error(err.message ?: "Invalid Android build configuration.")
      }
    projectService.repository.saveBuildConfig(validated)
    if (applyToWorkspaceFiles) {
      val syncRes =
        configManager.applyConfigToWorkspaceFiles(
          fileService = projectService.fileService,
          projectId = project.id,
          files = files,
          config = validated,
        )
      if (syncRes is ProjectOperationResult.Error) {
        return syncRes
      }
    }
    return ProjectOperationResult.Success(validated)
  }

  fun startBuild(
    project: Project,
    initialFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    variant: AndroidBuildVariant,
    releaseSigning: ReleaseSigningCredentials? = null,
    onComplete: (ProjectOperationResult<AndroidBuildRecord>) -> Unit = {},
  ) {
    activeJobs.remove(project.id)?.cancel()

    val buildId = "bld_${UUID.randomUUID().toString().take(12)}"
    val startedAt = System.currentTimeMillis()

    val job =
      scope.launch {
        try {
          val storedCfg = projectService.repository.getBuildConfig(project.id)
          val freshEnv = refreshEnvironment()
          val (effectiveConfig, compat) =
            inspectProject(
              project = project,
              files = initialFiles,
              storedConfig = storedCfg,
              envReport = freshEnv,
              unsavedOverrides = unsavedOverrides,
            )

          if (compat.level != BuildCompatibilityLevel.ELIGIBLE) {
            val errMsg = compat.summary
            updateActiveBuild(project.id) {
              ActiveBuildStatus(
                projectId = project.id,
                buildId = buildId,
                stage = BuildStage.FAILED,
                statusMessage = errMsg,
                errorMessage = errMsg,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Error(errMsg))
            return@launch
          }

          if (freshEnv.activeMode != BuildRunnerMode.REMOTE_WORKER || freshEnv.remoteWorkerUrl.isBlank()) {
            val errMsg = freshEnv.summary
            updateActiveBuild(project.id) {
              ActiveBuildStatus(
                projectId = project.id,
                buildId = buildId,
                stage = BuildStage.FAILED,
                statusMessage = errMsg,
                errorMessage = errMsg,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Error(errMsg))
            return@launch
          }

          if (variant.requiresReleaseSigning && releaseSigning == null) {
            val errMsg =
              "Release builds require keystore signing credentials (keystore, store password, alias, and key password)."
            updateActiveBuild(project.id) {
              ActiveBuildStatus(
                projectId = project.id,
                buildId = buildId,
                stage = BuildStage.FAILED,
                statusMessage = errMsg,
                errorMessage = errMsg,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Error(errMsg))
            return@launch
          }

          val mergedFiles = mergeUnsavedFiles(project.id, initialFiles, unsavedOverrides)
          val snapshotHash = configManager.computeSnapshotVersion(initialFiles, effectiveConfig, unsavedOverrides)
          val authToken = credentialVault?.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)

          updateActiveBuild(project.id) {
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = BuildStage.PREPARING,
              progressPercent = 5,
              statusMessage = "Packaging Android workspace for Gradle build worker…",
              canCancel = true,
            )
          }

          val outcome =
            executionBackend.executeBuild(
              buildId = buildId,
              project = project,
              effectiveFiles = mergedFiles,
              config = effectiveConfig,
              variant = variant,
              releaseSigning = releaseSigning,
              workerUrl = freshEnv.remoteWorkerUrl,
              authToken = authToken,
              onProgress = { status ->
                updateActiveBuild(project.id) { status }
              },
            )

          val finishedAt = System.currentTimeMillis()
          when (outcome) {
            is RemoteBuildExecutionOutcome.Succeeded -> {
              val record =
                AndroidBuildRecord(
                  id = buildId,
                  projectId = project.id,
                  variant = variant,
                  signatureKind = outcome.signatureKind,
                  stage = BuildStage.SUCCEEDED,
                  applicationId = effectiveConfig.applicationId,
                  versionName = effectiveConfig.versionName,
                  versionCode = effectiveConfig.versionCode,
                  apkFileName = outcome.apkFileName,
                  artifactPath = outcome.artifactFile.absolutePath,
                  apkSizeBytes = outcome.sizeBytes,
                  apkSha256 = outcome.sha256,
                  isVerifiedApk = true,
                  logs = outcome.logs,
                  startedAtEpochMs = startedAt,
                  finishedAtEpochMs = finishedAt,
                  snapshotVersion = snapshotHash,
                )
              projectService.repository.saveBuildRecord(record)
              recordActivity(
                project = project,
                type = ProjectActivityType.BUILD_APK_SUCCEEDED,
                summary = "Built verified ${outcome.signatureKind.label} (${outcome.apkFileName})",
              )
              updateActiveBuild(project.id) {
                ActiveBuildStatus(
                  projectId = project.id,
                  buildId = buildId,
                  stage = BuildStage.SUCCEEDED,
                  progressPercent = 100,
                  statusMessage = "Compiled verified ${outcome.apkFileName}",
                  logs = outcome.logs.lines().filter { it.isNotBlank() },
                  latestArtifact = record,
                  isArtifactUpToDateForSnapshot = true,
                  canCancel = false,
                )
              }
              onComplete(ProjectOperationResult.Success(record))
            }

            is RemoteBuildExecutionOutcome.Failed -> {
              val record =
                AndroidBuildRecord(
                  id = buildId,
                  projectId = project.id,
                  variant = variant,
                  signatureKind =
                    if (variant == AndroidBuildVariant.RELEASE) ApkSignatureKind.RELEASE_SIGNED
                    else ApkSignatureKind.DEBUG_SIGNED,
                  stage = BuildStage.FAILED,
                  applicationId = effectiveConfig.applicationId,
                  versionName = effectiveConfig.versionName,
                  versionCode = effectiveConfig.versionCode,
                  isVerifiedApk = false,
                  logs = outcome.logs,
                  errorMessage = outcome.message,
                  startedAtEpochMs = startedAt,
                  finishedAtEpochMs = finishedAt,
                  snapshotVersion = snapshotHash,
                )
              projectService.repository.saveBuildRecord(record)
              recordActivity(
                project = project,
                type = ProjectActivityType.BUILD_APK_FAILED,
                summary = "Android APK build failed: ${outcome.message.take(120)}",
              )
              updateActiveBuild(project.id) {
                ActiveBuildStatus(
                  projectId = project.id,
                  buildId = buildId,
                  stage = BuildStage.FAILED,
                  statusMessage = outcome.message,
                  logs = outcome.logs.lines().filter { it.isNotBlank() },
                  errorMessage = outcome.message,
                  canCancel = false,
                )
              }
              onComplete(ProjectOperationResult.Error(outcome.message))
            }
          }
        } catch (_: CancellationException) {
          val cancelledAt = System.currentTimeMillis()
          withContext(NonCancellable) {
            val storedCfg = projectService.repository.getBuildConfig(project.id)
            val eff = configManager.resolveEffectiveConfig(project, initialFiles, storedCfg, unsavedOverrides)
            val record =
              AndroidBuildRecord(
                id = buildId,
                projectId = project.id,
                variant = variant,
                signatureKind =
                  if (variant == AndroidBuildVariant.RELEASE) ApkSignatureKind.RELEASE_SIGNED
                  else ApkSignatureKind.DEBUG_SIGNED,
                stage = BuildStage.CANCELLED,
                applicationId = eff.applicationId,
                versionName = eff.versionName,
                versionCode = eff.versionCode,
                isVerifiedApk = false,
                logs = _activeBuilds.value[project.id]?.logs.orEmpty().joinToString("\n"),
                errorMessage = "Build cancelled by user.",
                startedAtEpochMs = startedAt,
                finishedAtEpochMs = cancelledAt,
              )
            projectService.repository.saveBuildRecord(record)
            updateActiveBuild(project.id) { prev ->
              prev.copy(
                buildId = buildId,
                stage = BuildStage.CANCELLED,
                statusMessage = "Build cancelled.",
                errorMessage = "Build cancelled by user.",
                canCancel = false,
              )
            }
          }
          onComplete(ProjectOperationResult.Error("Build cancelled by user."))
        } finally {
          activeJobs.remove(project.id)
        }
      }

    activeJobs[project.id] = job
  }

  fun cancelBuild(projectId: String) {
    activeJobs[projectId]?.cancel()
  }

  suspend fun prepareApkExport(
    projectId: String,
    preferredBuildId: String? = null,
  ): ApkExportPreparation {
    val records = projectService.repository.getBuildRecords(projectId)
    val target =
      if (!preferredBuildId.isNullOrBlank()) {
        records.firstOrNull { it.id == preferredBuildId }
      } else {
        records.firstOrNull { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
      }
    if (target == null || target.stage != BuildStage.SUCCEEDED || !target.isVerifiedApk || target.artifactPath.isNullOrBlank()) {
      return ApkExportPreparation.NeedsBuildOrOpenBuildTab(
        "No compiled binary .apk found yet. Run an APK build in the Build tab first."
      )
    }
    val file = File(target.artifactPath)
    return when (val verify = executionBackend.artifactStorage.verifyApkFile(file)) {
      is ApkVerificationResult.Valid ->
        ApkExportPreparation.ReadyToSave(
          record = target,
          suggestedFileName = target.apkFileName ?: file.name,
        )
      is ApkVerificationResult.Invalid ->
        ApkExportPreparation.Blocked("Stored APK failed binary verification: ${verify.reason}")
    }
  }

  suspend fun exportVerifiedApk(
    projectId: String,
    buildId: String,
    outputStream: OutputStream,
  ): ProjectOperationResult<AndroidBuildRecord> =
    withContext(Dispatchers.IO) {
      val record =
        projectService.repository.getBuildRecordById(buildId)
          ?: return@withContext ProjectOperationResult.Error("Build record not found.")
      if (record.projectId != projectId) {
        return@withContext ProjectOperationResult.Error("Build record does not belong to this project.")
      }
      val path =
        record.artifactPath
          ?: return@withContext ProjectOperationResult.Error("Build record has no APK artifact path.")
      val verification = executionBackend.artifactStorage.copyVerifiedArtifactToStream(File(path), outputStream)
      if (verification is ApkVerificationResult.Invalid) {
        return@withContext ProjectOperationResult.Error(
          "APK export blocked: ${verification.reason}"
        )
      }
      val project = projectService.repository.getProjectById(projectId)
      if (project != null) {
        recordActivity(
          project = project,
          type = ProjectActivityType.EXPORTED_APK,
          summary = "Exported verified binary APK (${record.apkFileName ?: File(path).name})",
        )
      }
      ProjectOperationResult.Success(record)
    }

  suspend fun deleteBuildRecord(
    projectId: String,
    buildId: String,
  ) {
    val record = projectService.repository.getBuildRecordById(buildId) ?: return
    if (record.projectId != projectId) return
    executionBackend.artifactStorage.deleteArtifact(record.artifactPath)
    projectService.repository.deleteBuildRecordById(buildId)
  }

  private fun mergeUnsavedFiles(
    projectId: String,
    files: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
  ): List<ProjectFile> {
    if (unsavedOverrides.isEmpty()) return files
    val now = System.currentTimeMillis()
    val updated =
      files.map { file ->
        val overrideText = unsavedOverrides[file.path]
        if (!file.isDirectory && overrideText != null) {
          file.copy(
            content = overrideText,
            sizeBytes = overrideText.toByteArray(Charsets.UTF_8).size.toLong(),
            updatedAtEpochMs = now,
          )
        } else {
          file
        }
      }.toMutableList()
    val knownPaths = files.map { it.path }.toSet()
    unsavedOverrides.forEach { (path, content) ->
      if (path !in knownPaths) {
        val name = path.substringAfterLast('/')
        updated +=
          ProjectFile(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = path,
            name = name,
            extension = name.substringAfterLast('.', ""),
            isDirectory = false,
            content = content,
            mimeType = "text/plain",
            sizeBytes = content.toByteArray(Charsets.UTF_8).size.toLong(),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
      }
    }
    return updated
  }

  private fun updateActiveBuild(
    projectId: String,
    transform: (ActiveBuildStatus) -> ActiveBuildStatus,
  ) {
    _activeBuilds.update { current ->
      val prev = current[projectId] ?: ActiveBuildStatus(projectId = projectId)
      current + (projectId to transform(prev))
    }
  }

  private suspend fun recordActivity(
    project: Project,
    type: ProjectActivityType,
    summary: String,
  ) {
    val now = System.currentTimeMillis()
    runCatching {
      projectService.repository.updateProject(
        project = project.copy(updatedAtEpochMs = now),
        activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = project.id,
            type = type,
            summary = summary,
            timestampEpochMs = now,
          ),
      )
    }
  }
}
