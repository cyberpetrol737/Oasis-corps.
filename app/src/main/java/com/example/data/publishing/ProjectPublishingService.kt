package com.example.data.publishing

import com.example.data.build.AndroidBuildManager
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.ApkVerificationResult
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRepositoryService
import com.example.data.projects.ProjectService
import com.example.data.projects.ProjectValidation
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.domain.model.ActiveDeploymentStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.AuditOutcome
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildStage
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentSafetyReport
import com.example.domain.model.DeploymentStage
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.HostingAccount
import com.example.domain.model.OasisCapability
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.ProjectPublishingSupport
import com.example.domain.model.ProjectType
import com.example.domain.model.PublishingCallerContext
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.PwaReadinessReport
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.ReleaseStatus
import com.example.domain.model.ReleaseType
import com.example.domain.model.SecurityAuditEventType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Central publishing, web/PWA deployment, and release-management coordinator for Oasis Corp.
 * Reuses existing ProjectService, AndroidBuildManager, GitRepositoryService, ProviderCredentialVault,
 * ProjectArchiveService, and ProjectDiagnosticsEngine without duplicating storage or build systems.
 */
class ProjectPublishingService(
  private val projectService: ProjectService,
  private val buildManager: AndroidBuildManager,
  private val gitService: GitRepositoryService,
  private val credentialVault: ProviderCredentialVault,
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
  private val pwaChecker: PwaReadinessChecker = PwaReadinessChecker(diagnosticsEngine),
  private val safetyChecker: DeploymentSafetyChecker = DeploymentSafetyChecker(diagnosticsEngine, pwaChecker),
  private val adapterRegistry: WebDeploymentAdapterRegistry = WebDeploymentAdapterRegistry(),
  private val artifactStorage: BuildArtifactStorage = BuildArtifactStorage(projectService.fileService.appContext),
  private val permissionEngine: PermissionAuthorizationEngine? = projectService.permissionEngine,
  private val auditLogger: SecurityAuditLogger? = projectService.auditLogger ?: permissionEngine?.auditLogger,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeProviderCancelCtx = ConcurrentHashMap<String, Triple<PublishingProviderKind, HostingAccount, Pair<String, String?>>>()
  private val activeStatuses = MutableStateFlow<Map<String, ActiveDeploymentStatus>>(emptyMap())

  fun observeHostingAccounts(): Flow<List<HostingAccount>> =
    projectService.repository.observeHostingAccounts()

  fun observePublishingConfig(projectId: String): Flow<ProjectPublishingConfig?> =
    projectService.repository.observePublishingConfig(projectId)

  fun observeEnvVariables(projectId: String): Flow<List<ProjectEnvVariable>> =
    projectService.repository.observeEnvVariables(projectId)

  fun observeDeployments(projectId: String): Flow<List<DeploymentRecord>> =
    projectService.repository.observeDeployments(projectId)

  fun observeReleases(projectId: String): Flow<List<ReleaseRecord>> =
    projectService.repository.observeReleases(projectId)

  fun observeActiveDeployment(projectId: String): Flow<ActiveDeploymentStatus> =
    activeStatuses.map { it[projectId] ?: ActiveDeploymentStatus(projectId = projectId) }

  fun determinePublishingSupport(project: Project): ProjectPublishingSupport {
    return when {
      project.type == ProjectType.ANDROID_APP || project.framework == ProjectFramework.KOTLIN_COMPOSE ->
        ProjectPublishingSupport(
          supportedMethods = listOf(PublishingMethod.ANDROID_APK_RELEASE, PublishingMethod.SOURCE_ARCHIVE_ZIP),
          recommendedMethod = PublishingMethod.ANDROID_APK_RELEASE,
          supportsWebDeployment = false,
          supportsPwa = false,
          supportsAndroidApk = true,
          supportsZipArchive = true,
          explanation =
            "Native Android projects publish genuine compiled .apk releases (via Build tab) or portable Source ZIP archives.",
        )

      project.type == ProjectType.WEB_APP ||
        project.type == ProjectType.WEBSITE ||
        project.framework == ProjectFramework.WEB_GAME ->
        ProjectPublishingSupport(
          supportedMethods =
            listOf(
              PublishingMethod.WEB_HOSTING,
              PublishingMethod.PWA_HOSTING,
              PublishingMethod.SOURCE_ARCHIVE_ZIP,
            ),
          recommendedMethod = PublishingMethod.WEB_HOSTING,
          supportsWebDeployment = true,
          supportsPwa = true,
          supportsAndroidApk = false,
          supportsZipArchive = true,
          explanation =
            "Web and HTML5 Canvas projects can deploy to Netlify, Vercel, GitHub Pages, or a Custom Deploy Worker, publish as an installable PWA, or export as a Source ZIP.",
        )

      else ->
        ProjectPublishingSupport(
          supportedMethods = listOf(PublishingMethod.SOURCE_ARCHIVE_ZIP),
          recommendedMethod = PublishingMethod.SOURCE_ARCHIVE_ZIP,
          supportsWebDeployment = false,
          supportsPwa = false,
          supportsAndroidApk = false,
          supportsZipArchive = true,
          explanation =
            "${project.type.displayName} (${project.framework.displayName}) projects export as portable Source ZIP archives for external toolchains and servers.",
        )
    }
  }

  fun resolveEffectiveConfig(
    project: Project,
    stored: ProjectPublishingConfig?,
  ): ProjectPublishingConfig {
    val support = determinePublishingSupport(project)
    if (stored != null) {
      val method =
        if (stored.preferredMethod in support.supportedMethods) stored.preferredMethod
        else support.recommendedMethod
      return stored.copy(preferredMethod = method)
    }
    return ProjectPublishingConfig(
      projectId = project.id,
      preferredMethod = support.recommendedMethod,
      selectedEnvironment = DeploymentEnvironment.PRODUCTION,
      selectedProviderKind =
        if (support.supportsWebDeployment) PublishingProviderKind.NETLIFY else null,
      branchOrChannel = "gh-pages",
      outputDirectory = if (project.framework == ProjectFramework.REACT_TS) "dist" else ".",
      buildCommand = "",
      pwaEnabled = false,
    )
  }

  suspend fun savePublishingConfig(
    project: Project,
    candidate: ProjectPublishingConfig,
  ): ProjectOperationResult<ProjectPublishingConfig> =
    withContext(Dispatchers.IO) {
      val support = determinePublishingSupport(project)
      if (candidate.preferredMethod !in support.supportedMethods) {
        return@withContext ProjectOperationResult.Error(
          "${candidate.preferredMethod.label} is not supported for ${project.type.displayName}."
        )
      }
      val cleanOut =
        candidate.outputDirectory.trim().replace('\\', '/').trim('/').ifBlank { "." }
      if (cleanOut != "." && ProjectValidation.validateRelativePath(cleanOut).isFailure) {
        return@withContext ProjectOperationResult.Error(
          "Output directory must be '.' or a safe relative folder path inside the project."
        )
      }
      val cleanBranch = candidate.branchOrChannel.trim().ifBlank { "gh-pages" }
      val normalized =
        candidate.copy(
          projectId = project.id,
          outputDirectory = cleanOut,
          branchOrChannel = cleanBranch,
          targetSiteOrRepo = candidate.targetSiteOrRepo.trim(),
          buildCommand = candidate.buildCommand.trim(),
          pwaEnabled = candidate.preferredMethod == PublishingMethod.PWA_HOSTING || candidate.pwaEnabled,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectService.repository.savePublishingConfig(normalized)
      ProjectOperationResult.Success(normalized)
    }

  suspend fun connectAndSaveHostingAccount(
    providerKind: PublishingProviderKind,
    label: String,
    apiBaseUrl: String,
    rawToken: String,
    existingAccountId: String? = null,
    knownSecrets: Collection<String> = emptyList(),
  ): ProjectOperationResult<HostingAccount> =
    withContext(Dispatchers.IO) {
      val cleanLabel = label.trim().ifBlank { "${providerKind.displayName} Account" }
      val adapter = adapterRegistry.get(providerKind)
      val validatedUrl =
        adapter.validateEndpointUrl(apiBaseUrl).getOrElse { err ->
          return@withContext ProjectOperationResult.Error(err.message ?: "Invalid endpoint URL.")
        }
      val cleanToken = rawToken.trim()
      if (cleanToken.isEmpty() && providerKind != PublishingProviderKind.CUSTOM_WEBHOOK_WORKER) {
        return@withContext ProjectOperationResult.Error(
          "Enter an authentication token for ${providerKind.displayName}."
        )
      }

      val now = System.currentTimeMillis()
      val accountId = existingAccountId ?: UUID.randomUUID().toString()
      val credentialId = "oasis_hosting_${providerKind.name.lowercase()}_$accountId"
      val draft =
        HostingAccount(
          id = accountId,
          providerKind = providerKind,
          label = cleanLabel,
          accountIdentifier = "",
          apiBaseUrl = validatedUrl,
          credentialId = credentialId,
          hasToken = cleanToken.isNotEmpty(),
          maskedToken = ProviderCredentialVault.maskApiKey(cleanToken),
          scopes = "",
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )

      val probe = adapter.verifyConnection(draft, cleanToken, knownSecrets + cleanToken)
      if (!probe.success) {
        return@withContext ProjectOperationResult.Error(probe.message)
      }

      if (cleanToken.isNotEmpty()) {
        credentialVault.saveApiKey(credentialId, cleanToken).getOrElse { err ->
          return@withContext ProjectOperationResult.Error(
            "Unable to store hosting token in encrypted vault: ${err.message}"
          )
        }
      } else {
        credentialVault.deleteApiKey(credentialId)
      }

      val saved =
        draft.copy(
          accountIdentifier = probe.accountIdentifier,
          scopes = probe.scopes,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectService.repository.saveHostingAccount(saved)
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "hosting:${providerKind.name.lowercase()}",
        summary = "Connected ${providerKind.displayName} hosting account '${saved.label}' (${saved.maskedToken ?: "no-token"})",
        knownSecrets = if (cleanToken.isNotEmpty()) listOf(cleanToken) else emptyList(),
      )
      ProjectOperationResult.Success(saved)
    }

  suspend fun deleteHostingAccount(accountId: String): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val existing = projectService.repository.getHostingAccountById(accountId)
      if (existing != null) {
        credentialVault.deleteApiKey(existing.credentialId)
        projectService.repository.deleteHostingAccountById(accountId)
        auditLogger?.logEvent(
          eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          integrationId = "hosting:${existing.providerKind.name.lowercase()}",
          summary = "Disconnected hosting account '${existing.label}' and deleted token",
        )
      }
      ProjectOperationResult.Success(Unit)
    }

  suspend fun saveEnvVariable(
    projectId: String,
    environment: DeploymentEnvironment,
    key: String,
    value: String,
    isSecret: Boolean,
    existingId: String? = null,
  ): ProjectOperationResult<ProjectEnvVariable> =
    withContext(Dispatchers.IO) {
      val cleanKey = key.trim()
      if (!ENV_KEY_REGEX.matches(cleanKey)) {
        return@withContext ProjectOperationResult.Error(
          "Variable key must use letters, digits, or underscores and start with a letter or '_' (e.g. API_BASE_URL)."
        )
      }
      val rawVal = value
      if (isSecret && rawVal.trim().isEmpty()) {
        return@withContext ProjectOperationResult.Error("Secret environment variable value cannot be blank.")
      }

      val existingForProject = projectService.repository.getEnvVariables(projectId)
      val existingMatch =
        existingId?.let { id -> existingForProject.firstOrNull { it.id == id } }
          ?: existingForProject.firstOrNull { it.environment == environment && it.key == cleanKey }

      val varId = existingMatch?.id ?: UUID.randomUUID().toString()
      val credId =
        if (isSecret) {
          existingMatch?.credentialId
            ?: "oasis_env_${projectId}_${environment.storageKey}_${cleanKey}_$varId"
        } else {
          null
        }

      if (isSecret && credId != null) {
        credentialVault.saveApiKey(credId, rawVal.trim()).getOrElse { err ->
          return@withContext ProjectOperationResult.Error(
            "Unable to save secret in Vault: ${err.message}"
          )
        }
      } else if (!existingMatch?.credentialId.isNullOrBlank()) {
        // Switched from secret -> non-secret: remove old vault secret
        credentialVault.deleteApiKey(existingMatch!!.credentialId!!)
      }

      val saved =
        ProjectEnvVariable(
          id = varId,
          projectId = projectId,
          environment = environment,
          key = cleanKey,
          isSecret = isSecret,
          credentialId = credId,
          plainValue = if (isSecret) null else rawVal,
          maskedValue =
            if (isSecret) (ProviderCredentialVault.maskApiKey(rawVal) ?: "••••")
            else rawVal,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectService.repository.saveEnvVariable(saved)
      if (isSecret) {
        auditLogger?.logEvent(
          eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = projectId,
          capability = OasisCapability.READ_ENV_VARIABLES,
          summary = "Saved secret env var '$cleanKey' (${environment.displayName}) in encrypted Vault",
          knownSecrets = listOf(rawVal),
        )
      }
      ProjectOperationResult.Success(saved)
    }

  suspend fun deleteEnvVariable(
    projectId: String,
    variableId: String,
  ): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val existing =
        projectService.repository.getEnvVariables(projectId).firstOrNull { it.id == variableId }
      if (existing?.isSecret == true && !existing.credentialId.isNullOrBlank()) {
        credentialVault.deleteApiKey(existing.credentialId)
        auditLogger?.logEvent(
          eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = projectId,
          capability = OasisCapability.READ_ENV_VARIABLES,
          summary = "Deleted secret env var '${existing.key}' from Vault",
        )
      }
      projectService.repository.deleteEnvVariableById(variableId)
      ProjectOperationResult.Success(Unit)
    }

  suspend fun resolveEnvironmentVariablesMap(
    projectId: String,
    environment: DeploymentEnvironment,
  ): Map<String, String> =
    withContext(Dispatchers.IO) {
      val scoped =
        projectService.repository
          .getEnvVariables(projectId)
          .filter { it.environment == environment }
      val out = linkedMapOf<String, String>()
      scoped.forEach { entry ->
        val resolved =
          if (entry.isSecret) {
            entry.credentialId?.let { credentialVault.readApiKey(it) }
          } else {
            entry.plainValue
          }
        if (resolved != null) {
          out[entry.key] = resolved
        }
      }
      out
    }

  suspend fun evaluatePwaAndSafety(
    project: Project,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    config: ProjectPublishingConfig?,
    hostingAccounts: List<HostingAccount>,
    hasGitHubSessionFallback: Boolean,
    envVariables: List<ProjectEnvVariable>,
    gitState: GitRepositoryState,
    androidCompatibility: BuildCompatibilityReport?,
    latestVerifiedBuild: AndroidBuildRecord?,
    isApkFreshForSnapshot: Boolean,
    knownSecrets: Collection<String>,
  ): Pair<DeploymentSafetyReport, PwaReadinessReport> {
    val effectiveCfg = resolveEffectiveConfig(project, config)
    val selectedAccount =
      resolveHostingAccountForConfig(effectiveCfg, hostingAccounts)
    val scopedVars =
      envVariables.filter { it.environment == effectiveCfg.selectedEnvironment }
    val projectRoot = projectService.fileService.projectDirectory(project.id)
    return safetyChecker.evaluate(
      project = project,
      projectRoot = projectRoot,
      savedFiles = savedFiles,
      unsavedOverrides = unsavedOverrides,
      method = effectiveCfg.preferredMethod,
      config = effectiveCfg,
      hostingAccount = selectedAccount,
      hasGitHubSessionFallback = hasGitHubSessionFallback,
      envVariablesForEnvironment = scopedVars,
      gitState = gitState,
      androidCompatibility = androidCompatibility,
      latestVerifiedBuild = latestVerifiedBuild,
      isApkFreshForSnapshot = isApkFreshForSnapshot,
      knownSecrets = knownSecrets,
    )
  }

  /**
   * Explicitly authorized web / PWA deployment trigger.
   * Rejects any caller that does not carry [PublishingCallerContext.userExplicitlyAuthorized] == true.
   */
  fun authorizeAndDeployWeb(
    project: Project,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    caller: PublishingCallerContext,
    gitState: GitRepositoryState,
    knownSecrets: Collection<String> = emptyList(),
    onComplete: (ProjectOperationResult<DeploymentRecord>) -> Unit = {},
  ) {
    val callerPrincipal =
      if (caller.callerType.equals("WORKSPACE_UI", ignoreCase = true) || caller.callerType.equals("USER", ignoreCase = true)) {
        CallerPrincipal.workspaceUser()
      } else {
        CallerPrincipal(
          type = CallerPrincipalType.AI_MODEL,
          id = caller.callerType,
          displayName = caller.callerType,
        )
      }

    if (!caller.userExplicitlyAuthorized) {
      scope.launch {
        auditLogger?.logEvent(
          eventType = SecurityAuditEventType.PERMISSION_DENIED,
          outcome = AuditOutcome.DENIED,
          principal = callerPrincipal,
          projectId = project.id,
          capability = OasisCapability.PERFORM_DEPLOYMENTS,
          summary = "Blocked unapproved deployment attempt (caller=${caller.callerType})",
        )
      }
      onComplete(
        ProjectOperationResult.Error(
          "Publishing requires explicit user authorization (caller=${caller.callerType})."
        )
      )
      return
    }
    if (activeJobs[project.id]?.isActive == true) {
      onComplete(ProjectOperationResult.Error("A deployment is already in progress for this project."))
      return
    }

    val job =
      scope.launch {
        if (permissionEngine != null) {
          when (
            val auth =
              permissionEngine.authorize(
                principal = callerPrincipal,
                capability = OasisCapability.PERFORM_DEPLOYMENTS,
                projectId = project.id,
              )
          ) {
            is AuthorizationDecision.Denied -> {
              auditLogger?.logEvent(
                eventType = SecurityAuditEventType.PERMISSION_DENIED,
                outcome = AuditOutcome.DENIED,
                principal = callerPrincipal,
                projectId = project.id,
                capability = OasisCapability.PERFORM_DEPLOYMENTS,
                summary = auth.reason,
              )
              onComplete(ProjectOperationResult.Error(auth.reason))
              return@launch
            }
            is AuthorizationDecision.RequiresApproval -> {
              if (!caller.userExplicitlyAuthorized) {
                onComplete(ProjectOperationResult.Error(auth.reason))
                return@launch
              }
            }
            is AuthorizationDecision.Allowed -> Unit
          }
        }
        val opHandleId =
          permissionEngine?.registerActiveOperation(
            principal = callerPrincipal,
            capability = OasisCapability.PERFORM_DEPLOYMENTS,
            projectId = project.id,
            integrationId = null,
            onRevoke = { cancelDeployment(project.id) },
          )
        val deploymentId = UUID.randomUUID().toString()
        val releaseId = UUID.randomUUID().toString()
        val startedAt = System.currentTimeMillis()
        val storedConfig = projectService.repository.getPublishingConfig(project.id)
        val config = resolveEffectiveConfig(project, storedConfig)
        val providerKind = config.selectedProviderKind
        if (providerKind == null || (config.preferredMethod != PublishingMethod.WEB_HOSTING && config.preferredMethod != PublishingMethod.PWA_HOSTING)) {
          val err = "Select Web Deploy or PWA Publish and choose a hosting provider first."
          onComplete(ProjectOperationResult.Error(err))
          return@launch
        }

        val accounts = projectService.repository.getHostingAccounts()
        val resolvedAccountResult =
          resolveAccountAndToken(
            projectId = project.id,
            providerKind = providerKind,
            config = config,
            accounts = accounts,
          )
        val (account, token) =
          resolvedAccountResult.getOrElse { err ->
            val msg = err.message ?: "Hosting authentication unavailable."
            updateActiveStatus(project.id) {
              ActiveDeploymentStatus(
                projectId = project.id,
                deploymentId = deploymentId,
                providerKind = providerKind,
                stage = DeploymentStage.FAILED,
                isActive = false,
                statusMessage = msg,
                errorMessage = msg,
              )
            }
            onComplete(ProjectOperationResult.Error(msg))
            return@launch
          }

        val allEnvVars = projectService.repository.getEnvVariables(project.id)
        val scopedEnvVars = allEnvVars.filter { it.environment == config.selectedEnvironment }
        val resolvedEnvMap = resolveEnvironmentVariablesMap(project.id, config.selectedEnvironment)
        val combinedSecrets = (knownSecrets + token + resolvedEnvMap.values).filter { it.length >= 6 }

        val (safetyReport, _) =
          safetyChecker.evaluate(
            project = project,
            projectRoot = projectService.fileService.projectDirectory(project.id),
            savedFiles = savedFiles,
            unsavedOverrides = unsavedOverrides,
            method = config.preferredMethod,
            config = config,
            hostingAccount = account,
            hasGitHubSessionFallback = providerKind == PublishingProviderKind.GITHUB_PAGES,
            envVariablesForEnvironment = scopedEnvVars,
            gitState = gitState,
            androidCompatibility = null,
            latestVerifiedBuild = null,
            isApkFreshForSnapshot = false,
            knownSecrets = combinedSecrets,
          )
        if (safetyReport.hasBlockers) {
          val blockerMsg = safetyReport.summary
          updateActiveStatus(project.id) {
            ActiveDeploymentStatus(
              projectId = project.id,
              deploymentId = deploymentId,
              providerKind = providerKind,
              stage = DeploymentStage.FAILED,
              isActive = false,
              statusMessage = blockerMsg,
              errorMessage = blockerMsg,
            )
          }
          onComplete(ProjectOperationResult.Error(blockerMsg))
          return@launch
        }

        val payloads =
          collectPublishablePayloads(
            projectRoot = projectService.fileService.projectDirectory(project.id),
            savedFiles = savedFiles,
            unsavedOverrides = unsavedOverrides,
            outputDirectory = config.outputDirectory,
          )
        if (payloads.isEmpty()) {
          val msg = "No files found in output directory '${config.outputDirectory}'."
          onComplete(ProjectOperationResult.Error(msg))
          return@launch
        }

        activeProviderCancelCtx[project.id] = Triple(providerKind, account, token to null)

        val initialRecord =
          DeploymentRecord(
            id = deploymentId,
            projectId = project.id,
            releaseId = releaseId,
            providerKind = providerKind,
            hostingAccountId = account.id,
            environment = config.selectedEnvironment,
            method = config.preferredMethod,
            stage = DeploymentStage.PREPARING,
            progressPercent = 5,
            targetIdentifier = config.targetSiteOrRepo.ifBlank { account.apiBaseUrl },
            outputDirectory = config.outputDirectory,
            gitCommitShortHash = gitState.headShortId,
            gitBranch = if (gitState.isInitialized) gitState.currentBranch else null,
            startedAtEpochMs = startedAt,
          )
        projectService.repository.saveDeployment(initialRecord)

        updateActiveStatus(project.id) {
          ActiveDeploymentStatus(
            projectId = project.id,
            deploymentId = deploymentId,
            providerKind = providerKind,
            stage = DeploymentStage.PREPARING,
            isActive = true,
            progressPercent = 5,
            statusMessage = "Authorized deployment to ${providerKind.displayName} (${config.selectedEnvironment.displayName})…",
            logs = listOf("Authorized ${config.preferredMethod.label} -> ${providerKind.displayName}"),
            canCancel = true,
          )
        }

        val adapter = adapterRegistry.get(providerKind)
        try {
          val outcome =
            adapter.deploy(
              request =
                WebDeploymentExecutionRequest(
                  deploymentId = deploymentId,
                  project = project,
                  account = account,
                  authToken = token,
                  targetSiteOrRepo = config.targetSiteOrRepo,
                  branchOrChannel = config.branchOrChannel,
                  outputDirectory = config.outputDirectory,
                  buildCommand = config.buildCommand,
                  environment = config.selectedEnvironment,
                  method = config.preferredMethod,
                  files = payloads,
                  environmentVariables = resolvedEnvMap,
                  knownSecrets = combinedSecrets,
                  gitCommitShortHash = gitState.headShortId,
                  gitBranch = if (gitState.isInitialized) gitState.currentBranch else null,
                ),
              onProgress = { stage, pct, msg, logs ->
                updateActiveStatus(project.id) { cur ->
                  cur.copy(
                    projectId = project.id,
                    deploymentId = deploymentId,
                    providerKind = providerKind,
                    stage = stage,
                    isActive = !stage.isTerminal,
                    progressPercent = pct,
                    statusMessage = SensitiveDataRedactor.redact(msg, combinedSecrets),
                    logs = logs.map { SensitiveDataRedactor.redact(it, combinedSecrets) },
                    canCancel = !stage.isTerminal,
                  )
                }
              },
            )

          val finishedAt = System.currentTimeMillis()
          val cleanLogs = outcome.logs.map { SensitiveDataRedactor.redact(it, combinedSecrets) }
          val cleanErr = outcome.errorMessage?.let { SensitiveDataRedactor.redact(it, combinedSecrets) }
          val finalRecord =
            initialRecord.copy(
              releaseId = if (outcome.success) releaseId else null,
              stage = outcome.stage,
              progressPercent = if (outcome.success) 100 else null,
              publishedUrl = outcome.publishedUrl,
              providerDeploymentId = outcome.providerDeploymentId,
              logs = cleanLogs,
              errorMessage = cleanErr,
              finishedAtEpochMs = finishedAt,
            )
          projectService.repository.saveDeployment(finalRecord)

          if (outcome.success && !outcome.publishedUrl.isNullOrBlank()) {
            val releaseType =
              if (config.preferredMethod == PublishingMethod.PWA_HOSTING) ReleaseType.PWA_DEPLOYMENT
              else ReleaseType.WEB_DEPLOYMENT
            val versionTag =
              gitState.headShortId?.let { "git-$it" } ?: "v${project.version}.${finishedAt % 1000}"
            val releaseRecord =
              ReleaseRecord(
                id = releaseId,
                projectId = project.id,
                releaseName =
                  "${project.name} (${providerKind.displayName} · ${config.selectedEnvironment.displayName})",
                versionLabel = versionTag,
                releaseType = releaseType,
                status = ReleaseStatus.PUBLISHED,
                environment = config.selectedEnvironment,
                gitCommitHash = gitState.headCommitId,
                gitCommitShortHash = gitState.headShortId,
                gitBranch = if (gitState.isInitialized) gitState.currentBranch else null,
                publishedUrl = outcome.publishedUrl,
                deploymentId = deploymentId,
                releaseNotes =
                  "Published ${payloads.size} file(s) from '${config.outputDirectory}' to ${providerKind.displayName} (${config.selectedEnvironment.displayName}).",
                logsSummary = cleanLogs.takeLast(8).joinToString("\n"),
                createdAtEpochMs = startedAt,
                completedAtEpochMs = finishedAt,
              )
            projectService.repository.saveRelease(releaseRecord)
            recordActivity(
              project = project,
              type = ProjectActivityType.WEB_DEPLOYED,
              summary =
                "Deployed ${project.name} to ${providerKind.displayName} (${config.selectedEnvironment.displayName}): ${outcome.publishedUrl}",
            )
            updateActiveStatus(project.id) {
              ActiveDeploymentStatus(
                projectId = project.id,
                deploymentId = deploymentId,
                providerKind = providerKind,
                stage = DeploymentStage.SUCCESSFUL,
                isActive = false,
                progressPercent = 100,
                statusMessage = "Live at ${outcome.publishedUrl}",
                logs = cleanLogs,
                publishedUrl = outcome.publishedUrl,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Success(finalRecord))
          } else {
            val errMsg = cleanErr ?: "Deployment failed."
            recordActivity(
              project = project,
              type = ProjectActivityType.WEB_DEPLOY_FAILED,
              summary =
                "${providerKind.displayName} deploy failed: ${errMsg.take(120)}",
            )
            updateActiveStatus(project.id) {
              ActiveDeploymentStatus(
                projectId = project.id,
                deploymentId = deploymentId,
                providerKind = providerKind,
                stage = outcome.stage,
                isActive = false,
                progressPercent = null,
                statusMessage = errMsg,
                logs = cleanLogs,
                errorMessage = errMsg,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Error(errMsg))
          }
        } catch (ce: CancellationException) {
          val cancelLogs = activeStatuses.value[project.id]?.logs.orEmpty()
          withContext(NonCancellable) {
            adapter.cancelDeployment(account, token, initialRecord.providerDeploymentId)
            val cancelledRecord =
              initialRecord.copy(
                releaseId = null,
                stage = DeploymentStage.CANCELLED,
                logs = cancelLogs + "Deployment cancelled by user.",
                errorMessage = "Deployment cancelled by user.",
                finishedAtEpochMs = System.currentTimeMillis(),
              )
            projectService.repository.saveDeployment(cancelledRecord)
            updateActiveStatus(project.id) {
              ActiveDeploymentStatus(
                projectId = project.id,
                deploymentId = deploymentId,
                providerKind = providerKind,
                stage = DeploymentStage.CANCELLED,
                isActive = false,
                progressPercent = null,
                statusMessage = "Deployment cancelled by user.",
                logs = cancelledRecord.logs,
                canCancel = false,
              )
            }
            onComplete(ProjectOperationResult.Error("Deployment cancelled by user."))
          }
        } finally {
          opHandleId?.let { permissionEngine?.unregisterActiveOperation(it) }
          activeJobs.remove(project.id)
          activeProviderCancelCtx.remove(project.id)
        }
      }
    activeJobs[project.id] = job
  }

  fun cancelDeployment(projectId: String) {
    activeJobs[projectId]?.cancel()
    val ctx = activeProviderCancelCtx[projectId]
    if (ctx != null) {
      scope.launch {
        adapterRegistry.get(ctx.first).cancelDeployment(ctx.second, ctx.third.first, ctx.third.second)
      }
    }
  }

  /**
   * Creates an authentic Android APK Release record tied directly to a verified [AndroidBuildRecord].
   * Never clones/renames a ZIP file as an APK and never claims debug builds are release-signed.
   */
  suspend fun createAndroidApkRelease(
    project: Project,
    buildRecordId: String?,
    releaseName: String?,
    releaseNotes: String,
    gitState: GitRepositoryState,
    caller: PublishingCallerContext,
  ): ProjectOperationResult<ReleaseRecord> =
    withContext(Dispatchers.IO) {
      if (!caller.userExplicitlyAuthorized) {
        return@withContext ProjectOperationResult.Error("Release creation requires explicit user authorization.")
      }
      val builds = projectService.repository.getBuildRecords(project.id)
      val targetBuild =
        if (!buildRecordId.isNullOrBlank()) {
          builds.firstOrNull { it.id == buildRecordId }
        } else {
          builds.firstOrNull { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
        }
      if (targetBuild == null || targetBuild.stage != BuildStage.SUCCEEDED || !targetBuild.isVerifiedApk || targetBuild.artifactPath.isNullOrBlank()) {
        return@withContext ProjectOperationResult.Error(
          "No verified compiled .apk artifact found. Compile an APK in the Build tab first."
        )
      }
      val apkFile = File(targetBuild.artifactPath)
      when (val verify = artifactStorage.verifyApkFile(apkFile)) {
        is ApkVerificationResult.Invalid ->
          return@withContext ProjectOperationResult.Error(
            "APK artifact failed verification (${verify.reason}). Rebuild in the Build tab."
          )
        is ApkVerificationResult.Valid -> Unit
      }

      val isReleaseSigned = targetBuild.signatureKind == ApkSignatureKind.RELEASE_SIGNED
      val releaseType =
        if (isReleaseSigned) ReleaseType.ANDROID_RELEASE_APK else ReleaseType.ANDROID_DEBUG_APK
      val now = System.currentTimeMillis()
      val cleanNotes =
        releaseNotes.trim().ifBlank {
          if (isReleaseSigned) {
            "Release-signed Android APK (${targetBuild.applicationId})."
          } else {
            "Debug-signed Android APK (${targetBuild.applicationId}) — requires release keystore before Google Play distribution."
          }
        }

      val releaseRecord =
        ReleaseRecord(
          id = UUID.randomUUID().toString(),
          projectId = project.id,
          releaseName =
            releaseName?.trim()?.takeIf { it.isNotEmpty() }
              ?: "${project.name} v${targetBuild.versionName} (${targetBuild.signatureKind.label})",
          versionLabel = "${targetBuild.versionName} (${targetBuild.versionCode})",
          releaseType = releaseType,
          status = ReleaseStatus.PUBLISHED,
          environment =
            if (isReleaseSigned) DeploymentEnvironment.PRODUCTION else DeploymentEnvironment.DEVELOPMENT,
          gitCommitHash = gitState.headCommitId,
          gitCommitShortHash = gitState.headShortId,
          gitBranch = if (gitState.isInitialized) gitState.currentBranch else null,
          buildRecordId = targetBuild.id,
          artifactFileName = targetBuild.apkFileName,
          artifactPath = targetBuild.artifactPath,
          artifactSizeBytes = targetBuild.apkSizeBytes ?: apkFile.length(),
          artifactSha256 = targetBuild.apkSha256,
          signatureKind = targetBuild.signatureKind,
          releaseNotes = cleanNotes,
          logsSummary = "Verified APK SHA-256: ${targetBuild.apkSha256.orEmpty()}",
          createdAtEpochMs = now,
          completedAtEpochMs = now,
        )
      projectService.repository.saveRelease(releaseRecord)
      recordActivity(
        project = project,
        type = ProjectActivityType.RELEASE_CREATED,
        summary = "Created APK release ${releaseRecord.releaseName} (${targetBuild.signatureKind.label})",
      )
      ProjectOperationResult.Success(releaseRecord)
    }

  /**
   * Exports a real portable ZIP archive via [ProjectArchiveService] and records a [ReleaseRecord].
   */
  suspend fun exportAndRecordSourceZipRelease(
    project: Project,
    outputStream: OutputStream,
    fileName: String,
    releaseNotes: String,
    gitState: GitRepositoryState,
    caller: PublishingCallerContext,
  ): ProjectOperationResult<ReleaseRecord> =
    withContext(Dispatchers.IO) {
      if (!caller.userExplicitlyAuthorized) {
        return@withContext ProjectOperationResult.Error("Archive export requires explicit user authorization.")
      }
      val files = projectService.repository.getFilesForProject(project.id)
      val buffer = ByteArrayOutputStream()
      when (val exportRes = projectService.archiveService.exportProjectToZip(project, files, buffer)) {
        is ProjectOperationResult.Error -> return@withContext exportRes
        is ProjectOperationResult.Success -> {
          val zipBytes = buffer.toByteArray()
          try {
            outputStream.use { it.write(zipBytes) }
          } catch (e: Exception) {
            return@withContext ProjectOperationResult.Error(
              "Failed writing ZIP archive: ${e.message ?: "I/O error"}"
            )
          }
          val sha256 = sha256Hex(zipBytes)
          val now = System.currentTimeMillis()
          val release =
            ReleaseRecord(
              id = UUID.randomUUID().toString(),
              projectId = project.id,
              releaseName = "${project.name} Source Archive",
              versionLabel = gitState.headShortId?.let { "git-$it" } ?: "v${project.version}",
              releaseType = ReleaseType.SOURCE_ZIP_ARCHIVE,
              status = ReleaseStatus.PUBLISHED,
              environment = null,
              gitCommitHash = gitState.headCommitId,
              gitCommitShortHash = gitState.headShortId,
              gitBranch = if (gitState.isInitialized) gitState.currentBranch else null,
              artifactFileName = fileName,
              artifactSizeBytes = zipBytes.size.toLong(),
              artifactSha256 = sha256,
              releaseNotes =
                releaseNotes.trim().ifBlank {
                  "Portable source archive containing ${exportRes.data} file(s)."
                },
              logsSummary = "Exported ${exportRes.data} file(s) · ${zipBytes.size} bytes · SHA-256 ${sha256.take(12)}",
              createdAtEpochMs = now,
              completedAtEpochMs = now,
            )
          projectService.repository.saveRelease(release)
          recordActivity(
            project = project,
            type = ProjectActivityType.RELEASE_EXPORTED,
            summary = "Exported Source ZIP release $fileName (${exportRes.data} files)",
          )
          ProjectOperationResult.Success(release)
        }
      }
    }

  suspend fun deleteReleaseRecord(projectId: String, releaseId: String) {
    withContext(Dispatchers.IO) {
      val rec = projectService.repository.getReleaseById(releaseId) ?: return@withContext
      if (rec.projectId == projectId) {
        projectService.repository.deleteReleaseById(releaseId)
      }
    }
  }

  private fun resolveHostingAccountForConfig(
    config: ProjectPublishingConfig,
    accounts: List<HostingAccount>,
  ): HostingAccount? {
    val provider = config.selectedProviderKind ?: return null
    val selected =
      config.selectedHostingAccountId?.let { id ->
        accounts.firstOrNull { it.id == id && it.providerKind == provider }
      }
    return selected ?: accounts.firstOrNull { it.providerKind == provider }
  }

  private suspend fun resolveAccountAndToken(
    projectId: String,
    providerKind: PublishingProviderKind,
    config: ProjectPublishingConfig,
    accounts: List<HostingAccount>,
  ): Result<Pair<HostingAccount, String>> {
    val account = resolveHostingAccountForConfig(config, accounts)
    if (account != null) {
      val token = credentialVault.readApiKey(account.credentialId).orEmpty()
      if (token.isBlank() && providerKind != PublishingProviderKind.CUSTOM_WEBHOOK_WORKER) {
        return Result.failure(
          IllegalStateException(
            "Stored ${providerKind.displayName} token is missing from encrypted Vault. Reconnect the hosting account."
          )
        )
      }
      return Result.success(account to token)
    }

    if (providerKind == PublishingProviderKind.GITHUB_PAGES) {
      val ghSession = projectService.repository.getGitHubAccountSession()
      val ghToken =
        credentialVault.readApiKey(GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID)?.trim().orEmpty()
      if (ghSession != null && ghToken.isNotBlank()) {
        val synthetic =
          HostingAccount(
            id = "github_session_${ghSession.id}",
            providerKind = PublishingProviderKind.GITHUB_PAGES,
            label = "GitHub (@${ghSession.username})",
            accountIdentifier = ghSession.username,
            apiBaseUrl = ghSession.apiBaseUrl,
            credentialId = GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID,
            hasToken = true,
            maskedToken = ProviderCredentialVault.maskApiKey(ghToken),
            scopes = ghSession.scopes,
            createdAtEpochMs = ghSession.connectedAtEpochMs,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        return Result.success(synthetic to ghToken)
      }
    }

    return Result.failure(
      IllegalStateException("Connect a ${providerKind.displayName} hosting account before deploying $projectId.")
    )
  }

  internal fun collectPublishablePayloads(
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    outputDirectory: String,
  ): List<PublishableFilePayload> {
    val ignoredPrefixes = listOf(".git/", ".oasis_git/", "node_modules/", ".gradle/", ".idea/", ".oasis_vault/")
    val normalizedOut = outputDirectory.trim().replace('\\', '/').trim('/')
    val byRelPath = linkedMapOf<String, ByteArray>()

    fun toDeployPath(workspacePath: String): String? {
      if (ignoredPrefixes.any { workspacePath.startsWith(it) }) return null
      if (SecretFilePolicy.isSecretFilePath(workspacePath)) return null
      return when {
        normalizedOut.isEmpty() || normalizedOut == "." -> workspacePath
        workspacePath.startsWith("$normalizedOut/") -> workspacePath.removePrefix("$normalizedOut/")
        else -> null
      }
    }

    if (projectRoot.isDirectory) {
      projectRoot.walkTopDown()
        .onEnter { dir ->
          val rel = dir.relativeTo(projectRoot).path.replace('\\', '/')
          rel.isEmpty() || ignoredPrefixes.none { "$rel/".startsWith(it) }
        }
        .filter { it.isFile }
        .forEach { diskFile ->
          val rel = diskFile.relativeTo(projectRoot).path.replace('\\', '/')
          val deployPath = toDeployPath(rel) ?: return@forEach
          byRelPath[deployPath] = runCatching { diskFile.readBytes() }.getOrNull() ?: return@forEach
        }
    }

    savedFiles
      .filter { !it.isDirectory }
      .forEach { pf ->
        val deployPath = toDeployPath(pf.path) ?: return@forEach
        if (deployPath !in byRelPath && pf.content != null) {
          byRelPath[deployPath] = pf.content.toByteArray(Charsets.UTF_8)
        }
      }

    unsavedOverrides.forEach { (path, content) ->
      val deployPath = toDeployPath(path) ?: return@forEach
      byRelPath[deployPath] = content.toByteArray(Charsets.UTF_8)
    }

    return byRelPath.entries
      .sortedBy { it.key }
      .map { (path, bytes) ->
        PublishableFilePayload(
          deployPath = path,
          bytes = bytes,
          isText = !path.substringAfterLast('.', "").lowercase().let { it in BINARY_EXTENSIONS },
        )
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

  private fun updateActiveStatus(
    projectId: String,
    transform: (ActiveDeploymentStatus) -> ActiveDeploymentStatus,
  ) {
    activeStatuses.update { current ->
      val prev = current[projectId] ?: ActiveDeploymentStatus(projectId = projectId)
      current + (projectId to transform(prev))
    }
  }

  private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private companion object {
    val ENV_KEY_REGEX = Regex("""^[A-Za-z_][A-Za-z0-9_]{0,63}$""")
    val BINARY_EXTENSIONS =
      setOf("png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "woff", "woff2", "ttf", "otf", "mp3", "mp4", "zip", "apk")
  }
}
