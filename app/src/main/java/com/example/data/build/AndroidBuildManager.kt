package com.example.data.build

import android.content.Context
import com.example.data.projects.ProjectService
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.ProviderCredentialVault
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkExportPreparation
import com.example.domain.model.ApkSignatureKind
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
 * Coordinates Android project compatibility inspection, build configuration persistence,
 * worker environment checks, remote Gradle APK builds, cancellation, and verified APK export.
 */
class AndroidBuildManager(
  private val context: Context,
  private val projectService: ProjectService,
  private val credentialVault: ProviderCredentialVault = AndroidKeystoreCredentialVault(context),
  val artifactStorage: BuildArtifactStorage = BuildArtifactStorage(context),
  val configManager: BuildConfigurationManager = BuildConfigurationManager(),
  val compatibilityChecker: ProjectBuildCompatibilityChecker = ProjectBuildCompatibilityChecker(),
  private val executionBackend: RemoteGradleBuildExecutor =
    RemoteGradleBuildExecutor(artifactStorage, projectService.archiveService),
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val _activeBuilds = MutableStateFlow<Map<String, ActiveBuildStatus>>(emptyMap())

  private val _environmentReport =
    MutableStateFlow(
      AndroidEnvironmentReport(
        activeMode = BuildRunnerMode.UNAVAILABLE,
        isOnDeviceGradleAvailable = false,
        remoteWorkerUrl = "",
        hasWorkerAuthToken = false,
        workerReachable = false,
        summary = "Checking Android build runner environment…",
      ),
    )
  val environmentReport: StateFlow<AndroidEnvironmentReport> = _environmentReport.asStateFlow()

  fun observeBuildConfig(projectId: String): Flow<ProjectBuildConfig?> =
    projectService.repository.observeBuildConfig(projectId)

  fun observeBuildRecords(projectId: String): Flow<List<AndroidBuildRecord>> =
    projectService.repository.observeBuildRecords(projectId)

  fun observeActiveBuild(projectId: String): Flow<ActiveBuildStatus> =
    _activeBuilds.map { it[projectId] ?: ActiveBuildStatus(projectId = projectId) }

  fun observeBuildRunnerSettings(): Flow<BuildRunnerSettings?> =
    projectService.repository.observeBuildRunnerSettings()

  suspend fun refreshEnvironment(): AndroidEnvironmentReport {
    val runner = projectService.repository.getBuildRunnerSettings()
    val url = runner?.workerUrl.orEmpty()
    val token =
      if (runner?.hasAuthToken == true || credentialVault.hasApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)) {
        credentialVault.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
      } else {
        null
      }
    val report = executionBackend.checkHealth(url, token)
    _environmentReport.value = report
    return report
  }

  suspend fun saveWorkerSettings(
    workerUrl: String,
    authTokenInput: String?,
    clearAuthToken: Boolean = false,
  ): ProjectOperationResult<AndroidEnvironmentReport> {
    val trimmedUrl = workerUrl.trim().trimEnd('/')
    if (trimmedUrl.isNotEmpty()) {
      val validated = AndroidBuildUrlValidator.validateWorkerUrl(trimmedUrl)
      if (validated.isFailure) {
        return ProjectOperationResult.Error(
          validated.exceptionOrNull()?.message ?: "Invalid build worker URL.",
        )
      }
    }

    if (clearAuthToken) {
      credentialVault.deleteApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
    } else if (!authTokenInput.isNullOrBlank()) {
      credentialVault.saveApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY, authTokenInput.trim())
    }

    val hasToken =
      !clearAuthToken &&
        credentialVault.hasApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
    projectService.repository.saveBuildRunnerSettings(
      BuildRunnerSettings(
        id = BuildRunnerSettings.DEFAULT_ID,
        workerUrl = trimmedUrl,
        hasAuthToken = hasToken,
        updatedAtEpochMs = System.currentTimeMillis(),
      ),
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
    val effectiveConfig = configManager.resolveEffectiveConfig(project, files, storedConfig, unsavedOverrides)
    val compat = compatibilityChecker.inspect(project, files, envReport, unsavedOverrides)
    return effectiveConfig to compat
  }

  suspend fun saveBuildConfig(
    project: Project,
    files: List<ProjectFile>,
    candidate: ProjectBuildConfig,
    applyToWorkspaceFiles: Boolean = true,
  ): ProjectOperationResult<ProjectBuildConfig> {
    val validated =
      when (val res = configManager.validateConfig(candidate.copy(projectId = project.id))) {
        is ProjectOperationResult.Success -> res.data
        is ProjectOperationResult.Error -> return res
      }

    projectService.repository.saveBuildConfig(validated)

    if (applyToWorkspaceFiles) {
      val updates = configManager.computeFileUpdatesForConfig(files, validated)
      updates.forEach { (path, content) ->
        projectService.fileService.writeFile(project.id, path, content)
      }
    }

    val savedAt = System.currentTimeMillis()
    projectService.repository.updateProject(
      project = project.copy(updatedAtEpochMs = savedAt),
      activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = project.id,
          type = ProjectActivityType.METADATA_UPDATED,
          summary = "Updated Android build config (${validated.applicationId}, v${validated.versionName}).",
          timestampEpochMs = savedAt,
        ),
    )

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

    val job =
      scope.launch {
        val startedAt = System.currentTimeMillis()
        val buildId = "bld_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val storedConfig = projectService.repository.getBuildConfig(project.id)
        val env = refreshEnvironment()
        val (effectiveConfig, compat) =
          inspectProject(project, initialFiles, storedConfig, env, unsavedOverrides)

        if (!compat.isProjectEligible) {
          val msg = compat.summary
          val failed =
            AndroidBuildRecord(
              id = buildId,
              projectId = project.id,
              variant = variant,
              signatureKind = if (variant == AndroidBuildVariant.RELEASE) ApkSignatureKind.RELEASE_SIGNED else ApkSignatureKind.DEBUG_SIGNED,
              stage = BuildStage.FAILED,
              applicationId = effectiveConfig.applicationId,
              versionName = effectiveConfig.versionName,
              versionCode = effectiveConfig.versionCode,
              logs = msg,
              errorMessage = msg,
              startedAtEpochMs = startedAt,
              finishedAtEpochMs = System.currentTimeMillis(),
            )
          projectService.repository.saveBuildRecord(failed)
          updateActiveStatus(
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = BuildStage.FAILED,
              statusMessage = msg,
              errorMessage = msg,
            ),
          )
          onComplete(ProjectOperationResult.Error(msg))
          return@launch
        }

        if (env.remoteWorkerUrl.isBlank() || !env.workerReachable) {
          val msg = env.summary.ifBlank { "No reachable Android build worker configured." }
          updateActiveStatus(
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = BuildStage.FAILED,
              statusMessage = msg,
              errorMessage = msg,
            ),
          )
          onComplete(ProjectOperationResult.Error(msg))
          return@launch
        }

        if (variant == AndroidBuildVariant.RELEASE && releaseSigning == null) {
          val msg = "Release APK builds require release keystore signing credentials."
          updateActiveStatus(
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = BuildStage.FAILED,
              statusMessage = msg,
              errorMessage = msg,
            ),
          )
          onComplete(ProjectOperationResult.Error(msg))
          return@launch
        }

        val snapshotHash = configManager.computeSnapshotVersion(initialFiles, effectiveConfig, unsavedOverrides)
        val token = credentialVault.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)

        val runningPlaceholder =
          AndroidBuildRecord(
            id = buildId,
            projectId = project.id,
            variant = variant,
            signatureKind = if (variant == AndroidBuildVariant.RELEASE) ApkSignatureKind.RELEASE_SIGNED else ApkSignatureKind.DEBUG_SIGNED,
            stage = BuildStage.PREPARING,
            applicationId = effectiveConfig.applicationId,
            versionName = effectiveConfig.versionName,
            versionCode = effectiveConfig.versionCode,
            startedAtEpochMs = startedAt,
            snapshotVersion = snapshotHash,
          )
        projectService.repository.saveBuildRecord(runningPlaceholder)
        updateActiveStatus(
          ActiveBuildStatus(
            projectId = project.id,
            buildId = buildId,
            stage = BuildStage.PREPARING,
            progressPercent = 5,
            statusMessage = "Starting ${variant.displayName} build…",
            canCancel = true,
          ),
        )

        var lastLogs = emptyList<String>()
        try {
          val execOutcome =
            executionBackend.executeRemoteBuild(
              buildId = buildId,
              project = project,
              files = initialFiles,
              unsavedOverrides = unsavedOverrides,
              config = effectiveConfig,
              variant = variant,
              workerUrl = env.remoteWorkerUrl,
              authToken = token,
              releaseSigning = releaseSigning,
              onProgress = { stage, progress, message, logs ->
                lastLogs = logs
                updateActiveStatus(
                  ActiveBuildStatus(
                    projectId = project.id,
                    buildId = buildId,
                    stage = stage,
                    progressPercent = progress,
                    statusMessage = message,
                    logs = logs,
                    canCancel = !stage.isTerminal,
                  ),
                )
              },
            )

          val finishedAt = System.currentTimeMillis()
          when (execOutcome) {
            is RemoteBuildExecutionResult.Succeeded -> {
              val succeededRecord =
                runningPlaceholder.copy(
                  stage = BuildStage.SUCCEEDED,
                  signatureKind = execOutcome.signatureKind,
                  apkFileName = execOutcome.apkFileName,
                  artifactPath = execOutcome.apkFile.absolutePath,
                  apkSizeBytes = execOutcome.sizeBytes,
                  apkSha256 = execOutcome.sha256,
                  isVerifiedApk = true,
                  logs = execOutcome.logs,
                  finishedAtEpochMs = finishedAt,
                )
              projectService.repository.saveBuildRecord(succeededRecord)
              projectService.repository.updateProject(
                project = project.copy(updatedAtEpochMs = finishedAt),
                activity =
                  ProjectActivityEvent(
                    id = UUID.randomUUID().toString(),
                    projectId = project.id,
                    type = ProjectActivityType.BUILD_APK_SUCCEEDED,
                    summary = "Compiled ${execOutcome.signatureKind.label}: ${execOutcome.apkFileName}",
                    timestampEpochMs = finishedAt,
                  ),
              )
              updateActiveStatus(
                ActiveBuildStatus(
                  projectId = project.id,
                  buildId = buildId,
                  stage = BuildStage.SUCCEEDED,
                  progressPercent = 100,
                  statusMessage = "Compiled ${execOutcome.apkFileName}",
                  logs = execOutcome.logs.lines(),
                  latestArtifact = succeededRecord,
                  isArtifactUpToDateForSnapshot = unsavedOverrides.isEmpty(),
                  canCancel = false,
                ),
              )
              onComplete(ProjectOperationResult.Success(succeededRecord))
            }

            is RemoteBuildExecutionResult.Failed -> {
              val failedRecord =
                runningPlaceholder.copy(
                  stage = BuildStage.FAILED,
                  logs = execOutcome.logs,
                  errorMessage = execOutcome.errorMessage,
                  finishedAtEpochMs = finishedAt,
                )
              projectService.repository.saveBuildRecord(failedRecord)
              projectService.repository.updateProject(
                project = project.copy(updatedAtEpochMs = finishedAt),
                activity =
                  ProjectActivityEvent(
                    id = UUID.randomUUID().toString(),
                    projectId = project.id,
                    type = ProjectActivityType.BUILD_APK_FAILED,
                    summary = "APK build failed: ${execOutcome.errorMessage}",
                    timestampEpochMs = finishedAt,
                  ),
              )
              updateActiveStatus(
                ActiveBuildStatus(
                  projectId = project.id,
                  buildId = buildId,
                  stage = BuildStage.FAILED,
                  statusMessage = execOutcome.errorMessage,
                  logs = execOutcome.logs.lines(),
                  errorMessage = execOutcome.errorMessage,
                  canCancel = false,
                ),
              )
              onComplete(ProjectOperationResult.Error(execOutcome.errorMessage))
            }

            is RemoteBuildExecutionResult.Cancelled -> {
              val cancelledRecord =
                runningPlaceholder.copy(
                  stage = BuildStage.CANCELLED,
                  logs = execOutcome.logs,
                  errorMessage = "Build cancelled by user.",
                  finishedAtEpochMs = finishedAt,
                )
              withContext(NonCancellable) {
                projectService.repository.saveBuildRecord(cancelledRecord)
              }
              updateActiveStatus(
                ActiveBuildStatus(
                  projectId = project.id,
                  buildId = buildId,
                  stage = BuildStage.CANCELLED,
                  statusMessage = "Build cancelled.",
                  logs = execOutcome.logs.lines(),
                  canCancel = false,
                ),
              )
              onComplete(ProjectOperationResult.Error("Build cancelled by user."))
            }
          }
        } catch (_: CancellationException) {
          val cancelledAt = System.currentTimeMillis()
          val cancelledRecord =
            runningPlaceholder.copy(
              stage = BuildStage.CANCELLED,
              logs = (lastLogs + "> Build cancelled by user.").joinToString("\n"),
              errorMessage = "Build cancelled by user.",
              finishedAtEpochMs = cancelledAt,
            )
          withContext(NonCancellable) {
            projectService.repository.saveBuildRecord(cancelledRecord)
          }
          updateActiveStatus(
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = BuildStage.CANCELLED,
              statusMessage = "Build cancelled.",
              logs = lastLogs + "> Build cancelled by user.",
              canCancel = false,
            ),
          )
          onComplete(ProjectOperationResult.Error("Build cancelled by user."))
        } finally {
          activeJobs.remove(project.id)
        }
      }

    activeJobs[project.id] = job
  }

  fun cancelBuild(projectId: String) {
    activeJobs.remove(projectId)?.cancel()
  }

  suspend fun prepareApkExport(
    projectId: String,
    preferredBuildId: String? = null,
  ): ApkExportPreparation {
    val project = projectService.repository.getProjectById(projectId)
      ?: return ApkExportPreparation.Blocked("Project not found.")
    val files = projectService.repository.getFilesForProject(projectId)
    val compat = compatibilityChecker.inspect(project, files, _environmentReport.value)
    if (!compat.isProjectEligible) {
      return ApkExportPreparation.Blocked(compat.summary)
    }

    val records = projectService.repository.getBuildRecords(projectId)
    val target =
      if (!preferredBuildId.isNullOrBlank()) {
        records.firstOrNull { it.id == preferredBuildId }
      } else {
        records.firstOrNull { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
      }

    if (target == null || target.stage != BuildStage.SUCCEEDED || !target.isVerifiedApk || target.artifactPath.isNullOrBlank()) {
      return ApkExportPreparation.NeedsBuildOrOpenBuildTab(
        "No compiled binary APK found yet. Run a Gradle APK build in the Build tab first.",
      )
    }

    val artifactFile = File(target.artifactPath)
    return when (val verified = artifactStorage.verifyApkFile(artifactFile)) {
      is ApkVerificationResult.Valid ->
        ApkExportPreparation.ReadyToSave(
          record = target,
          suggestedFileName = target.apkFileName ?: artifactFile.name,
        )
      is ApkVerificationResult.Invalid ->
        ApkExportPreparation.NeedsBuildOrOpenBuildTab(
          "Stored APK artifact is missing or invalid (${verified.reason}). Rebuild in the Build tab.",
        )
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
          ?: projectService.repository.getBuildRecords(projectId).firstOrNull { it.id == buildId }
          ?: return@withContext ProjectOperationResult.Error("Build record not found.")

      if (record.stage != BuildStage.SUCCEEDED || !record.isVerifiedApk || record.artifactPath.isNullOrBlank()) {
        return@withContext ProjectOperationResult.Error("Build record does not hold a verified binary APK.")
      }

      val file = File(record.artifactPath)
      when (val verified = artifactStorage.verifyApkFile(file)) {
        is ApkVerificationResult.Invalid ->
          return@withContext ProjectOperationResult.Error("APK verification failed: ${verified.reason}")
        is ApkVerificationResult.Valid -> Unit
      }

      when (val writeRes = artifactStorage.exportArtifactToStream(file, outputStream)) {
        is ProjectOperationResult.Error -> return@withContext ProjectOperationResult.Error(writeRes.message)
        is ProjectOperationResult.Success -> Unit
      }

      val project = projectService.repository.getProjectById(projectId)
      if (project != null) {
        val exportedAt = System.currentTimeMillis()
        projectService.repository.updateProject(
          project = project.copy(updatedAtEpochMs = exportedAt),
          activity =
            ProjectActivityEvent(
              id = UUID.randomUUID().toString(),
              projectId = project.id,
              type = ProjectActivityType.EXPORTED_APK,
              summary = "Exported verified binary APK: ${record.apkFileName ?: file.name}",
              timestampEpochMs = exportedAt,
            ),
        )
      }
      ProjectOperationResult.Success(record)
    }

  suspend fun deleteBuildRecord(
    projectId: String,
    buildId: String,
  ) {
    val existing = projectService.repository.getBuildRecordById(buildId)
    if (existing != null && existing.projectId == projectId) {
      artifactStorage.deleteArtifact(existing.artifactPath)
    }
    projectService.repository.deleteBuildRecordById(buildId)
  }

  private fun updateActiveStatus(status: ActiveBuildStatus) {
    _activeBuilds.update { it + (status.projectId to status) }
  }
}
