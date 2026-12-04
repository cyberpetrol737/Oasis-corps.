package com.example.data.mcp.presets

import android.content.Context
import android.net.Uri
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.data.mcp.mother.MotherAccessibilityService
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.GatewayToolResult
import com.example.data.workspace.RegisteredToolDefinition
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.data.workspace.ToolHandler
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.GoogleServiceCategory
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActionType
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherAgentIdentity
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.MotherUiNode
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingOAuthRequest
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceToolTrace
import com.example.domain.model.YouTubeQuotaState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class PresetSetupDraft(
  val clientId: String,
  val redirectUri: String = McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI,
  val clientSecret: String = "",
  val clearClientSecret: Boolean = false,
  val enabled: Boolean = true,
  val projectScopeId: String? = null,
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
)

class McpPresetManager(
  private val projectRepository: ProjectRepository,
  private val preferencesStorage: PreferencesStorage,
  private val credentialVault: ProviderCredentialVault,
  private val permissionEngine: PermissionAuthorizationEngine,
  private val auditLogger: SecurityAuditLogger = permissionEngine.auditLogger,
  private val toolGateway: ToolExecutionGateway,
  private val oauthClient: GoogleOAuthClient = GoogleOAuthClient(),
  private val googleApiEndpoints: GoogleApiEndpoints = GoogleApiEndpoints(),
  private val youTubeApiEndpoints: YouTubeApiEndpoints = YouTubeApiEndpoints(),
  private val instagramOAuthClient: InstagramOAuthClient = InstagramOAuthClient(),
  private val instagramApiEndpoints: InstagramApiEndpoints = InstagramApiEndpoints(),
  private val higgsfieldApiEndpoints: HiggsfieldApiEndpoints = HiggsfieldApiEndpoints(),
  private val appContext: Context? = null,
  private val fileService: ProjectFileService? = null,
  private val readCacheTtlMs: Long = 5 * 60 * 1000L,
  private val instagramReadRetryBaseDelayMs: Long = 350L,
  private val instagramContainerPollDelayMs: Long = 1_500L,
  private val higgsfieldPollIntervalMs: Long = 2_000L,
  private val higgsfieldMaxPollAttempts: Int = 20,
  val motherManager: MotherInteractionManager =
    MotherInteractionManager(
      projectRepository = projectRepository,
      auditLogger = auditLogger,
      appContext = appContext,
    ),
) {

  private val googleClient = GoogleWorkspaceApiClient(endpoints = googleApiEndpoints)

  private val youtubeQuotaStore =
    object : YouTubeApiClient.YouTubeQuotaStore {
      override suspend fun loadQuotaState(): YouTubeQuotaState =
        projectRepository.getYouTubeQuotaState()
          ?: YouTubeQuotaState(quotaDayKey = currentPacificDayKey())

      override suspend fun saveQuotaState(state: YouTubeQuotaState) {
        projectRepository.saveYouTubeQuotaState(state)
      }
    }

  val youtubeClient =
    YouTubeApiClient(
      endpoints = youTubeApiEndpoints,
      readCacheTtlMs = readCacheTtlMs,
      quotaPersistence = youtubeQuotaStore,
    )

  val instagramClient =
    InstagramApiClient(
      endpoints = instagramApiEndpoints,
      readCacheTtlMs = readCacheTtlMs,
      transientRetryBaseDelayMs = instagramReadRetryBaseDelayMs,
      containerPollDelayMs = instagramContainerPollDelayMs,
    )

  val higgsfieldClient = HiggsfieldApiClient(endpoints = higgsfieldApiEndpoints)

  val higgsfieldCoordinator =
    HiggsfieldPresetCoordinator(
      projectRepository = projectRepository,
      credentialVault = credentialVault,
      auditLogger = auditLogger,
      apiClient = higgsfieldClient,
      appContext = appContext,
      fileService = fileService,
      defaultPollIntervalMs = higgsfieldPollIntervalMs,
      defaultMaxPollAttempts = higgsfieldMaxPollAttempts,
    )

  private val refreshMutexes = ConcurrentHashMap<McpPresetId, Mutex>()
  private val _pendingOAuthRequests =
    MutableStateFlow<Map<McpPresetId, PendingOAuthRequest>>(emptyMap())
  val pendingOAuthRequests: StateFlow<Map<McpPresetId, PendingOAuthRequest>> =
    _pendingOAuthRequests.asStateFlow()

  private val _activeBusyPresetIds = MutableStateFlow<Set<McpPresetId>>(emptySet())
  val activeBusyPresetIds: StateFlow<Set<McpPresetId>> = _activeBusyPresetIds.asStateFlow()

  val higgsfieldAccountState: StateFlow<HiggsfieldAccountState> = higgsfieldCoordinator.accountState
  val higgsfieldJobs: Flow<List<HiggsfieldGenerationJob>> = higgsfieldCoordinator.jobsFlow

  val presetConnections: Flow<List<McpPresetConnectionState>> =
    projectRepository.observeMcpPresetConnections().map { rows ->
      val byId = rows.associateBy { it.presetId }
      McpPresetId.entries.map { id -> byId[id] ?: defaultConnectionState(id) }
    }

  val presetTools: Flow<List<McpDiscoveredTool>> =
    presetConnections.map { list ->
      list.flatMap { conn ->
        McpPresetToolCatalog.specsFor(conn.presetId).map { spec -> spec.toDiscoveredTool(conn) }
      }
    }

  val youtubeQuotaState: Flow<YouTubeQuotaState> =
    projectRepository.observeYouTubeQuotaState().map { stored ->
      stored ?: YouTubeQuotaState(quotaDayKey = currentPacificDayKey())
    }

  suspend fun getPresetConnection(presetId: McpPresetId): McpPresetConnectionState =
    projectRepository.getMcpPresetConnection(presetId) ?: defaultConnectionState(presetId)

  suspend fun getAllPresetConnections(): List<McpPresetConnectionState> {
    val byId = projectRepository.getMcpPresetConnections().associateBy { it.presetId }
    return McpPresetId.entries.map { id -> byId[id] ?: defaultConnectionState(id) }
  }

  suspend fun syncAllPresetsToGateway() {
    higgsfieldCoordinator.hydrateAccountStateFromStorage()
    motherManager.hydrateFromStorage()
    getAllPresetConnections().forEach { conn ->
      syncPresetToolsToGateway(conn)
      syncPresetPermissionGrant(conn)
    }
  }

  suspend fun collectSecretsForRedaction(): List<String> {
    val out = linkedSetOf<String>()
    McpPresetId.entries.forEach { preset ->
      listOf(
        preset.accessTokenCredentialId,
        preset.refreshTokenCredentialId,
        preset.clientSecretCredentialId,
      ).forEach { credId ->
        credentialVault.readApiKey(credId)?.trim()?.takeIf { it.length >= 6 }?.let { out += it }
      }
    }
    getPresetConnection(McpPresetId.HIGGSFIELD)
      .clientId
      .trim()
      .takeIf { it.length >= 6 }
      ?.let { out += it }
    return out.toList()
  }

  suspend fun savePresetConfiguration(
    presetId: McpPresetId,
    draft: PresetSetupDraft,
  ): Result<McpPresetConnectionState> {
    if (presetId == McpPresetId.HIGGSFIELD) {
      return saveHiggsfieldConfiguration(
        HiggsfieldSetupDraft(
          apiKeyId = draft.clientId,
          apiKeySecret = draft.clientSecret,
          clearApiKeySecret = draft.clearClientSecret,
          apiBaseUrl =
            draft.redirectUri
              .takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
              ?: HiggsfieldSettings.DEFAULT_API_BASE_URL,
          enabled = draft.enabled,
          projectScopeId = draft.projectScopeId,
          defaultPermissionPolicy = draft.defaultPermissionPolicy,
          verifyImmediately = false,
        )
      )
    }
    if (presetId == McpPresetId.MOTHER) {
      val current = getPresetConnection(McpPresetId.MOTHER)
      val updated =
        current.copy(
          enabled = draft.enabled,
          projectScopeId = draft.projectScopeId?.takeIf { it.isNotBlank() },
          defaultPermissionPolicy = draft.defaultPermissionPolicy,
          connectionStatus =
            if (draft.enabled) PresetConnectionStatus.CONNECTED else PresetConnectionStatus.DISCONNECTED,
          lastErrorMessage = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpPresetConnection(updated)
      syncPresetPermissionGrant(updated)
      syncPresetToolsToGateway(updated)
      return Result.success(updated)
    }
    val cleanClientId = draft.clientId.trim()
    val cleanRedirect = draft.redirectUri.trim().ifBlank { McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI }
    if (cleanRedirect.any { it.isWhitespace() || it.isISOControl() }) {
      return Result.failure(IllegalArgumentException("OAuth redirect URI contains invalid whitespace or control chars."))
    }

    val current = getPresetConnection(presetId)
    val now = System.currentTimeMillis()
    var hasClientSecret = current.hasClientSecret
    val trimmedSecret = draft.clientSecret.trim()

    if (draft.clearClientSecret) {
      credentialVault.deleteApiKey(presetId.clientSecretCredentialId)
      hasClientSecret = false
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        label = "${presetId.displayName} · OAuth Client Secret",
        categoryLabel = "OAuth Integration Token",
        projectId = draft.projectScopeId,
      )
    } else if (trimmedSecret.isNotEmpty()) {
      val saved = credentialVault.saveApiKey(presetId.clientSecretCredentialId, trimmedSecret)
      if (saved.isFailure) {
        return Result.failure(saved.exceptionOrNull() ?: IllegalStateException("Vault error saving client secret."))
      }
      hasClientSecret = true
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
        label = "${presetId.displayName} · OAuth Client Secret",
        categoryLabel = "OAuth Integration Token",
        projectId = draft.projectScopeId,
      )
    }

    val configComplete =
      cleanClientId.isNotEmpty() && (presetId != McpPresetId.INSTAGRAM || hasClientSecret)
    val nextStatus =
      when {
        !configComplete -> PresetConnectionStatus.NEEDS_CONFIGURATION
        current.connectionStatus == PresetConnectionStatus.NEEDS_CONFIGURATION ->
          PresetConnectionStatus.DISCONNECTED
        else -> current.connectionStatus
      }

    val updated =
      current.copy(
        enabled = draft.enabled,
        clientId = cleanClientId,
        hasClientSecret = hasClientSecret,
        redirectUri = cleanRedirect,
        projectScopeId = draft.projectScopeId?.takeIf { it.isNotBlank() },
        defaultPermissionPolicy = draft.defaultPermissionPolicy,
        connectionStatus = nextStatus,
        lastErrorMessage = if (cleanClientId.isNotEmpty()) null else current.lastErrorMessage,
        updatedAtEpochMs = now,
      )

    projectRepository.saveMcpPresetConnection(updated)
    syncPresetPermissionGrant(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  suspend fun toggleGoogleService(
    service: GoogleServiceCategory,
    enabled: Boolean,
  ): Result<McpPresetConnectionState> {
    val current = getPresetConnection(McpPresetId.GOOGLE)
    val nextServices =
      if (enabled) current.enabledServices + service
      else current.enabledServices - service

    val defaultScopesForService =
      when (service) {
        GoogleServiceCategory.DRIVE -> setOf(McpPresetScopeCatalog.SCOPE_DRIVE_FILE)
        GoogleServiceCategory.CALENDAR -> setOf(McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY)
        GoogleServiceCategory.GMAIL -> setOf(McpPresetScopeCatalog.SCOPE_GMAIL_READONLY)
        GoogleServiceCategory.SHEETS -> setOf(McpPresetScopeCatalog.SCOPE_SHEETS_READONLY)
        GoogleServiceCategory.DOCS -> setOf(McpPresetScopeCatalog.SCOPE_DOCS_READONLY)
      }

    val nextRequested =
      if (enabled && current.requestedScopes.none { McpPresetScopeCatalog.findOption(it)?.serviceCategory == service }) {
        current.requestedScopes + defaultScopesForService
      } else {
        current.requestedScopes
      }

    val updated =
      current.copy(
        enabledServices = nextServices,
        requestedScopes = nextRequested,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  suspend fun setRequestedScopes(
    presetId: McpPresetId,
    scopes: Set<String>,
  ): Result<McpPresetConnectionState> {
    val current = getPresetConnection(presetId)
    val validKnown = McpPresetScopeCatalog.optionsFor(presetId).map { it.scopeUri }.toSet()
    val filtered = scopes.map { it.trim() }.filter { it in validKnown }.toSet()
    val updated =
      current.copy(
        requestedScopes = filtered,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    return Result.success(updated)
  }

  suspend fun setPresetEnabled(
    presetId: McpPresetId,
    enabled: Boolean,
  ): Result<McpPresetConnectionState> {
    val current = getPresetConnection(presetId)
    if (presetId == McpPresetId.MOTHER && !enabled) {
      motherManager.stopAllInteractions("Mother preset disabled by user")
      motherManager.endSession()
    }
    val updated =
      current.copy(
        enabled = enabled,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetToolsToGateway(updated)
    auditLogger.logEvent(
      eventType =
        if (enabled) SecurityAuditEventType.PERMISSION_GRANTED
        else SecurityAuditEventType.INTEGRATION_DISCONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = updated.projectScopeId,
      integrationId = presetId.integrationId,
      summary = "${if (enabled) "Enabled" else "Disabled"} ${presetId.displayName} preset",
    )
    return Result.success(updated)
  }

  suspend fun setPresetDefaultPolicy(
    presetId: McpPresetId,
    policy: McpToolPermissionPolicy,
  ): Result<McpPresetConnectionState> {
    val normalized =
      if (policy == McpToolPermissionPolicy.INHERIT_SERVER) McpToolPermissionPolicy.ASK_EVERY_TIME
      else policy
    val current = getPresetConnection(presetId)
    val updated =
      current.copy(
        defaultPermissionPolicy = normalized,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetPermissionGrant(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  suspend fun setPresetToolPolicy(
    stableToolId: String,
    policy: McpToolPermissionPolicy,
  ): Result<McpDiscoveredTool> {
    val spec =
      McpPresetToolCatalog.findByStableId(stableToolId)
        ?: return Result.failure(IllegalArgumentException("Preset tool not found."))
    val current = getPresetConnection(spec.presetId)
    val nextMap = current.toolPolicies.toMutableMap()
    if (policy == McpToolPermissionPolicy.INHERIT_SERVER && !spec.highRiskDefaultAsk) {
      nextMap.remove(stableToolId)
    } else {
      nextMap[stableToolId] = policy
    }
    val updated =
      current.copy(
        toolPolicies = nextMap,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetToolsToGateway(updated)

    auditLogger.logEvent(
      eventType =
        if (policy == McpToolPermissionPolicy.DENY) SecurityAuditEventType.PERMISSION_REVOKED
        else SecurityAuditEventType.PERMISSION_GRANTED,
      outcome = if (policy == McpToolPermissionPolicy.DENY) AuditOutcome.DENIED else AuditOutcome.ALLOWED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = updated.projectScopeId,
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      integrationId = spec.presetId.integrationId,
      toolName = spec.stableId,
      summary = "Set policy ${policy.label} for ${spec.title}",
    )
    return Result.success(spec.toDiscoveredTool(updated))
  }

  suspend fun beginOAuthAuthorization(
    presetId: McpPresetId,
    explicitScopes: Set<String>? = null,
  ): Result<PendingOAuthRequest> {
    if (presetId.isApiKeyPreset || presetId.isDeviceControlPreset) {
      return Result.failure(
        IllegalStateException("${presetId.displayName} does not use OAuth 2.0.")
      )
    }
    val current = getPresetConnection(presetId)
    if (!current.hasValidClientConfig) {
      val missingMsg =
        if (presetId == McpPresetId.INSTAGRAM) {
          "Missing Meta App ID or App Secret. Configure both in Instagram Preset Setup (App Secret is stored encrypted in Keystore)."
        } else {
          "Missing Google Cloud OAuth Client ID. Enter your OAuth Client ID (Android/Installed App) in Preset Setup."
        }
      val updated =
        current.copy(
          connectionStatus = PresetConnectionStatus.NEEDS_CONFIGURATION,
          lastErrorMessage = missingMsg,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpPresetConnection(updated)
      return Result.failure(IllegalStateException(updated.lastErrorMessage!!))
    }

    val chosenScopes =
      (explicitScopes ?: current.requestedScopes)
        .ifEmpty { defaultRequestedScopes(presetId) }
        .toMutableSet()

    // Ensure minimal identity scopes are included for Google preset so connected email can be verified cleanly
    if (presetId == McpPresetId.GOOGLE) {
      chosenScopes += McpPresetScopeCatalog.googleIdentityScopes
    }
    // Preserve already granted scopes during incremental scope authorization for the same preset
    chosenScopes += current.grantedScopes

    val reqResult =
      if (presetId == McpPresetId.INSTAGRAM) {
        instagramOAuthClient.createAuthorizationRequest(
          clientId = current.clientId,
          hasClientSecret = current.hasClientSecret,
          redirectUri = current.redirectUri,
          scopes = chosenScopes,
        )
      } else {
        oauthClient.createAuthorizationRequest(
          presetId = presetId,
          clientId = current.clientId,
          redirectUri = current.redirectUri,
          scopes = chosenScopes,
          loginHint = current.accountEmail,
        )
      }
    if (reqResult.isFailure) {
      return Result.failure(reqResult.exceptionOrNull()!!)
    }

    val pendingReq = reqResult.getOrThrow()
    _pendingOAuthRequests.update { it + (presetId to pendingReq) }
    projectRepository.saveMcpPresetConnection(
      current.copy(
        connectionStatus = PresetConnectionStatus.AUTHORIZING,
        requestedScopes = chosenScopes - McpPresetScopeCatalog.googleIdentityScopes.toSet(),
        lastErrorMessage = null,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    )
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.APPROVAL_REQUESTED,
      outcome = AuditOutcome.STARTED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = current.projectScopeId,
      integrationId = presetId.integrationId,
      summary = "Started ${presetId.displayName} OAuth authorization (${chosenScopes.size} scope(s))",
    )
    return Result.success(pendingReq)
  }

  suspend fun handleIncomingRedirectUri(rawUri: String): Result<McpPresetConnectionState>? {
    val parsedQueryState = runCatching { Uri.parse(rawUri).getQueryParameter("state") }.getOrNull()
    val targetPreset =
      McpPresetId.entries
        .filterNot { it.isApiKeyPreset || it.isDeviceControlPreset }
        .firstOrNull { id ->
          val pendingState =
            if (id == McpPresetId.INSTAGRAM) instagramOAuthClient.getPendingRequestState()
            else oauthClient.getPendingRequestState(id)
          pendingState != null && (parsedQueryState == null || pendingState == parsedQueryState)
        } ?: return null
    return completeOAuthAuthorization(targetPreset, rawUri)
  }

  suspend fun completeOAuthAuthorization(
    presetId: McpPresetId,
    callbackInput: String,
  ): Result<McpPresetConnectionState> {
    if (presetId.isApiKeyPreset || presetId.isDeviceControlPreset) {
      return Result.failure(
        IllegalStateException("${presetId.displayName} does not accept OAuth redirect callbacks.")
      )
    }
    _activeBusyPresetIds.update { it + presetId }
    try {
      val current = getPresetConnection(presetId)
      val clientSecret = credentialVault.readApiKey(presetId.clientSecretCredentialId)

      if (presetId == McpPresetId.INSTAGRAM) {
        val igRes =
          instagramOAuthClient.completeAuthorizationFromRedirect(
            callbackInput = callbackInput,
            clientSecret = clientSecret,
          )
        if (igRes.isFailure) {
          val errMsg = igRes.exceptionOrNull()?.message ?: "Instagram OAuth token exchange failed."
          _pendingOAuthRequests.update { it - presetId }
          val failed =
            current.copy(
              connectionStatus = PresetConnectionStatus.ERROR,
              lastErrorMessage = errMsg,
              updatedAtEpochMs = System.currentTimeMillis(),
            )
          projectRepository.saveMcpPresetConnection(failed)
          syncPresetToolsToGateway(failed)
          auditLogger.logEvent(
            eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
            outcome = AuditOutcome.FAILED,
            principal = CallerPrincipal.workspaceUser(),
            projectId = current.projectScopeId,
            integrationId = presetId.integrationId,
            summary = "OAuth authorization failed for Instagram",
            details = errMsg,
          )
          return Result.failure(IllegalStateException(errMsg))
        }
        val tokenResult = igRes.getOrThrow()
        val accessSave = credentialVault.saveApiKey(presetId.accessTokenCredentialId, tokenResult.accessToken)
        if (accessSave.isFailure) {
          return Result.failure(accessSave.exceptionOrNull() ?: IllegalStateException("Vault save failed."))
        }
        val now = System.currentTimeMillis()
        val expiresAt = now + (tokenResult.expiresInSeconds * 1000L)
        val masked = accessSave.getOrNull() ?: ProviderCredentialVault.maskApiKey(tokenResult.accessToken)
        val mergedGranted = (current.grantedScopes + tokenResult.grantedScopes).toSet()
        val interim =
          current.copy(
            hasAccessToken = true,
            hasRefreshToken = false,
            maskedAccessToken = masked,
            tokenExpiresAtEpochMs = expiresAt,
            grantedScopes = mergedGranted.ifEmpty { tokenResult.grantedScopes },
            instagramAccountId = tokenResult.instagramUserId ?: current.instagramAccountId,
            instagramTokenType = if (tokenResult.isLongLived) "LONG_LIVED" else "SHORT_LIVED",
            instagramLastTokenRefreshEpochMs = now,
            updatedAtEpochMs = now,
          )
        return verifyAndPersistConnection(interim, isInitialConnect = true)
      }

      val exchangeRes =
        oauthClient.completeAuthorizationFromRedirect(
          presetId = presetId,
          callbackInput = callbackInput,
          clientSecret = clientSecret,
        )
      if (exchangeRes.isFailure) {
        val errMsg = exchangeRes.exceptionOrNull()?.message ?: "OAuth token exchange failed."
        _pendingOAuthRequests.update { it - presetId }
        val failed =
          current.copy(
            connectionStatus = PresetConnectionStatus.ERROR,
            lastErrorMessage = errMsg,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        projectRepository.saveMcpPresetConnection(failed)
        syncPresetToolsToGateway(failed)
        auditLogger.logEvent(
          eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
          outcome = AuditOutcome.FAILED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = current.projectScopeId,
          integrationId = presetId.integrationId,
          summary = "OAuth authorization failed for ${presetId.displayName}",
          details = errMsg,
        )
        return Result.failure(IllegalStateException(errMsg))
      }

      val tokenResult = exchangeRes.getOrThrow()
      val accessSave =
        credentialVault.saveApiKey(presetId.accessTokenCredentialId, tokenResult.accessToken)
      if (accessSave.isFailure) {
        return Result.failure(accessSave.exceptionOrNull() ?: IllegalStateException("Vault save failed."))
      }
      var hasRefresh = current.hasRefreshToken
      if (!tokenResult.refreshToken.isNullOrBlank()) {
        val refSave =
          credentialVault.saveApiKey(presetId.refreshTokenCredentialId, tokenResult.refreshToken)
        if (refSave.isSuccess) hasRefresh = true
      }

      val now = System.currentTimeMillis()
      val expiresAt = now + (tokenResult.expiresInSeconds * 1000L)
      val masked = accessSave.getOrNull() ?: ProviderCredentialVault.maskApiKey(tokenResult.accessToken)
      val mergedGranted = (current.grantedScopes + tokenResult.grantedScopes)
        .filterNot { it in McpPresetScopeCatalog.googleIdentityScopes }
        .toSet()

      val interim =
        current.copy(
          hasAccessToken = true,
          hasRefreshToken = hasRefresh,
          maskedAccessToken = masked,
          tokenExpiresAtEpochMs = expiresAt,
          grantedScopes = mergedGranted.ifEmpty { tokenResult.grantedScopes },
          updatedAtEpochMs = now,
        )

      // Real API verification before transitioning to CONNECTED
      return verifyAndPersistConnection(interim, isInitialConnect = true)
    } finally {
      _pendingOAuthRequests.update { it - presetId }
      _activeBusyPresetIds.update { it - presetId }
    }
  }

  suspend fun runHealthCheck(presetId: McpPresetId): Result<McpPresetConnectionState> {
    _activeBusyPresetIds.update { it + presetId }
    try {
      val current = getPresetConnection(presetId)
      if (presetId == McpPresetId.HIGGSFIELD) {
        return higgsfieldCoordinator.verifyAndRefresh(
          state = current,
          isInitialConnect = current.lastConnectedAtEpochMs == null,
          onStateUpdated = { updated ->
            projectRepository.saveMcpPresetConnection(updated)
            syncPresetPermissionGrant(updated)
            syncPresetToolsToGateway(updated)
          },
        )
      }
      if (presetId == McpPresetId.MOTHER) {
        return verifyAndPersistConnection(current, isInitialConnect = current.lastConnectedAtEpochMs == null)
      }
      if (!current.hasValidClientConfig) {
        val needs =
          current.copy(
            connectionStatus = PresetConnectionStatus.NEEDS_CONFIGURATION,
            lastErrorMessage = "OAuth Client ID is not configured.",
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        projectRepository.saveMcpPresetConnection(needs)
        syncPresetToolsToGateway(needs)
        return Result.failure(IllegalStateException(needs.lastErrorMessage!!))
      }
      if (!current.hasAccessToken && !current.hasRefreshToken) {
        val disc =
          current.copy(
            connectionStatus = PresetConnectionStatus.DISCONNECTED,
            lastErrorMessage = "Not connected. Complete ${presetId.displayName} OAuth authorization first.",
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        projectRepository.saveMcpPresetConnection(disc)
        syncPresetToolsToGateway(disc)
        return Result.failure(IllegalStateException(disc.lastErrorMessage!!))
      }
      return verifyAndPersistConnection(current, isInitialConnect = false)
    } finally {
      _activeBusyPresetIds.update { it - presetId }
    }
  }

  suspend fun disconnectAndRevoke(presetId: McpPresetId): Result<McpPresetConnectionState> {
    _activeBusyPresetIds.update { it + presetId }
    try {
      val current = getPresetConnection(presetId)
      if (presetId == McpPresetId.MOTHER) {
        motherManager.stopAllInteractions("Mother preset disconnected")
        motherManager.endSession()
        toolGateway.unregisterToolsByIntegration(presetId.integrationId)
        permissionEngine
          .getGrants()
          .filter { it.scopeIntegrationId == presetId.integrationId }
          .forEach { permissionEngine.revokePermission(it.id) }
        val disconnected =
          current.copy(
            connectionStatus = PresetConnectionStatus.DISCONNECTED,
            lastErrorMessage = null,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        projectRepository.saveMcpPresetConnection(disconnected)
        auditLogger.logEvent(
          eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = disconnected.projectScopeId,
          capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
          integrationId = presetId.integrationId,
          summary = "Disconnected Mother Visible AI preset and ended active pointer session",
        )
        return Result.success(disconnected)
      }
      if (presetId == McpPresetId.HIGGSFIELD) {
        credentialVault.deleteApiKey(presetId.clientSecretCredentialId)
        credentialVault.deleteApiKey(presetId.accessTokenCredentialId)
        credentialVault.deleteApiKey(presetId.refreshTokenCredentialId)
        higgsfieldCoordinator.clearStateOnDisconnect()
        toolGateway.unregisterToolsByIntegration(presetId.integrationId)
        permissionEngine
          .getGrants()
          .filter { it.scopeIntegrationId == presetId.integrationId }
          .forEach { permissionEngine.revokePermission(it.id) }

        val disconnected =
          current.copy(
            clientId = "",
            hasClientSecret = false,
            hasAccessToken = false,
            hasRefreshToken = false,
            maskedAccessToken = null,
            higgsfieldBalanceUsd = null,
            higgsfieldBalanceNote = null,
            connectionStatus = PresetConnectionStatus.NEEDS_CONFIGURATION,
            lastErrorMessage = null,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        projectRepository.saveMcpPresetConnection(disconnected)
        auditLogger.logCredentialEvent(
          eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
          label = "Higgsfield Creative AI · API Key Secret",
          categoryLabel = "Developer API Key",
          projectId = disconnected.projectScopeId,
        )
        auditLogger.logEvent(
          eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = disconnected.projectScopeId,
          integrationId = presetId.integrationId,
          summary = "Disconnected & wiped Higgsfield API Key Pair",
        )
        return Result.success(disconnected)
      }

      val refreshTok = credentialVault.readApiKey(presetId.refreshTokenCredentialId)
      val accessTok = credentialVault.readApiKey(presetId.accessTokenCredentialId)
      val revokeTarget = refreshTok ?: accessTok
      var revokeWarning: String? = null
      if (!revokeTarget.isNullOrBlank()) {
        if (presetId == McpPresetId.INSTAGRAM) {
          val revRes = instagramOAuthClient.attemptRemoteRevokeIfSupported(accessTok.orEmpty())
          revRes.onSuccess { note -> if (!note.isNullOrBlank()) revokeWarning = note }
          revRes.onFailure { err -> revokeWarning = err.message }
        } else {
          val revRes = oauthClient.revokeToken(revokeTarget)
          if (revRes.isFailure) {
            revokeWarning = revRes.exceptionOrNull()?.message
          }
        }
      }

      credentialVault.deleteApiKey(presetId.accessTokenCredentialId)
      credentialVault.deleteApiKey(presetId.refreshTokenCredentialId)
      if (presetId == McpPresetId.INSTAGRAM) {
        instagramOAuthClient.clearPending()
        instagramClient.clearStateForDisconnect()
      } else {
        oauthClient.clearPending(presetId)
      }
      _pendingOAuthRequests.update { it - presetId }
      toolGateway.unregisterToolsByIntegration(presetId.integrationId)
      if (presetId == McpPresetId.YOUTUBE) {
        youtubeClient.clearReadCache()
      }

      permissionEngine
        .getGrants()
        .filter { it.scopeIntegrationId == presetId.integrationId }
        .forEach { permissionEngine.revokePermission(it.id) }

      val nextStatus =
        if (current.hasValidClientConfig) PresetConnectionStatus.DISCONNECTED
        else PresetConnectionStatus.NEEDS_CONFIGURATION

      val disconnected =
        current.copy(
          grantedScopes = emptySet(),
          connectionStatus = nextStatus,
          accountEmail = null,
          accountDisplayName = null,
          accountSubjectId = null,
          youtubeChannelId = null,
          youtubeChannelTitle = null,
          youtubeSubscriberCount = null,
          youtubeVideoCount = null,
          instagramAccountId = null,
          instagramUsername = null,
          instagramAccountType = null,
          instagramFollowersCount = null,
          instagramMediaCount = null,
          instagramTokenType = null,
          instagramLastTokenRefreshEpochMs = null,
          instagramRateLimitPct = 0,
          instagramPublishQuotaUsed24h = null,
          instagramPublishQuotaLimit24h = null,
          hasAccessToken = false,
          hasRefreshToken = false,
          maskedAccessToken = null,
          tokenExpiresAtEpochMs = null,
          lastErrorMessage = revokeWarning,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpPresetConnection(disconnected)

      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        label = "${presetId.displayName} · OAuth Session",
        categoryLabel = "OAuth Integration Token",
        projectId = disconnected.projectScopeId,
      )
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = disconnected.projectScopeId,
        integrationId = presetId.integrationId,
        summary = "Disconnected & revoked ${presetId.displayName} OAuth session",
        details = revokeWarning.orEmpty(),
      )
      return Result.success(disconnected)
    } finally {
      _activeBusyPresetIds.update { it - presetId }
    }
  }

  private suspend fun verifyAndPersistConnection(
    state: McpPresetConnectionState,
    isInitialConnect: Boolean,
  ): Result<McpPresetConnectionState> {
    val now = System.currentTimeMillis()
    if (state.presetId == McpPresetId.MOTHER) {
      val caps = motherManager.refreshPlatformCapabilities()
      val updatedMother =
        state.copy(
          connectionStatus =
            if (state.enabled) PresetConnectionStatus.CONNECTED else PresetConnectionStatus.DISCONNECTED,
          lastConnectedAtEpochMs = if (isInitialConnect) now else (state.lastConnectedAtEpochMs ?: now),
          lastHealthCheckAtEpochMs = now,
          lastErrorMessage = null,
          updatedAtEpochMs = now,
        )
      projectRepository.saveMcpPresetConnection(updatedMother)
      syncPresetPermissionGrant(updatedMother)
      syncPresetToolsToGateway(updatedMother)
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = updatedMother.projectScopeId,
        capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
        integrationId = updatedMother.presetId.integrationId,
        summary = "Mother Visible AI ready (${caps.connectedAdapters.size} adapter(s))",
      )
      return Result.success(updatedMother)
    }

    val tokenRes = resolveValidAccessToken(state.presetId, forceRefresh = false)
    if (tokenRes.isFailure) {
      val errMsg = tokenRes.exceptionOrNull()?.message ?: "Unable to resolve valid OAuth token."
      val expired =
        state.copy(
          connectionStatus = PresetConnectionStatus.EXPIRED_NEEDS_REFRESH,
          lastErrorMessage = errMsg,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpPresetConnection(expired)
      syncPresetToolsToGateway(expired)
      return Result.failure(IllegalStateException(errMsg))
    }

    val updated: McpPresetConnectionState =
      when (state.presetId) {
        McpPresetId.GOOGLE -> {
          val infoRes = oauthClient.fetchGoogleUserInfo(tokenRes.getOrThrow())
          if (infoRes.isFailure) {
            val err = infoRes.exceptionOrNull()?.message ?: "Google account verification failed."
            val failed =
              state.copy(
                connectionStatus = PresetConnectionStatus.ERROR,
                lastHealthCheckAtEpochMs = now,
                lastErrorMessage = err,
                updatedAtEpochMs = now,
              )
            projectRepository.saveMcpPresetConnection(failed)
            syncPresetToolsToGateway(failed)
            return Result.failure(IllegalStateException(err))
          }
          val info = infoRes.getOrThrow()
          state.copy(
            connectionStatus = PresetConnectionStatus.CONNECTED,
            accountSubjectId = info.subjectId,
            accountEmail = info.email ?: state.accountEmail,
            accountDisplayName = info.name ?: info.email ?: "Google Account",
            lastConnectedAtEpochMs = if (isInitialConnect) now else (state.lastConnectedAtEpochMs ?: now),
            lastHealthCheckAtEpochMs = now,
            lastErrorMessage = null,
            updatedAtEpochMs = now,
          )
        }
        McpPresetId.YOUTUBE -> {
          val channelRes =
            runCatching {
              youtubeClient.fetchOwnChannelProfile(
                grantedScopes = state.grantedScopes,
                tokenProvider = { force -> resolveValidAccessToken(McpPresetId.YOUTUBE, force) },
              )
            }
          if (channelRes.isFailure) {
            val err = channelRes.exceptionOrNull()?.message ?: "YouTube channel verification failed."
            val failed =
              state.copy(
                connectionStatus = PresetConnectionStatus.ERROR,
                lastHealthCheckAtEpochMs = now,
                lastErrorMessage = err,
                updatedAtEpochMs = now,
              )
            projectRepository.saveMcpPresetConnection(failed)
            syncPresetToolsToGateway(failed)
            return Result.failure(IllegalStateException(err))
          }
          val ch = channelRes.getOrThrow()
          state.copy(
            connectionStatus = PresetConnectionStatus.CONNECTED,
            youtubeChannelId = ch.channelId,
            youtubeChannelTitle = ch.title,
            youtubeSubscriberCount = ch.subscriberCount,
            youtubeVideoCount = ch.videoCount,
            lastConnectedAtEpochMs = if (isInitialConnect) now else (state.lastConnectedAtEpochMs ?: now),
            lastHealthCheckAtEpochMs = now,
            lastErrorMessage = null,
            updatedAtEpochMs = now,
          )
        }
        McpPresetId.INSTAGRAM -> {
          val profileRes =
            runCatching {
              instagramClient.fetchOwnAccountProfile(
                grantedScopes = state.grantedScopes,
                tokenProvider = { force -> resolveValidAccessToken(McpPresetId.INSTAGRAM, force) },
                bypassCache = true,
              )
            }
          if (profileRes.isFailure) {
            val err = profileRes.exceptionOrNull()?.message ?: "Instagram account verification failed."
            val failed =
              state.copy(
                connectionStatus = PresetConnectionStatus.ERROR,
                lastHealthCheckAtEpochMs = now,
                lastErrorMessage = err,
                updatedAtEpochMs = now,
              )
            projectRepository.saveMcpPresetConnection(failed)
            syncPresetToolsToGateway(failed)
            return Result.failure(IllegalStateException(err))
          }
          val ig = profileRes.getOrThrow()
          if (!ig.accountType.isProfessionalEligible) {
            val ineligibleMsg =
              "Instagram account @${ig.username} is ${ig.accountType.label}. Instagram Platform APIs only support Business or Creator (Professional) accounts. Switch to a Professional account in Instagram Settings."
            val ineligible =
              state.copy(
                connectionStatus = PresetConnectionStatus.ERROR,
                accountDisplayName = ig.name ?: "@${ig.username}",
                instagramAccountId = ig.igUserId,
                instagramUsername = ig.username,
                instagramAccountType = ig.accountType.rawValue,
                instagramFollowersCount = ig.followersCount,
                instagramMediaCount = ig.mediaCount,
                instagramRateLimitPct = ig.rateLimitPct,
                lastHealthCheckAtEpochMs = now,
                lastErrorMessage = ineligibleMsg,
                updatedAtEpochMs = now,
              )
            projectRepository.saveMcpPresetConnection(ineligible)
            syncPresetToolsToGateway(ineligible)
            auditLogger.logEvent(
              eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
              outcome = AuditOutcome.BLOCKED,
              principal = CallerPrincipal.workspaceUser(),
              projectId = state.projectScopeId,
              integrationId = state.presetId.integrationId,
              summary = "Rejected Personal Instagram account @${ig.username}",
              details = ineligibleMsg,
            )
            return Result.failure(IllegalStateException(ineligibleMsg))
          }
          state.copy(
            connectionStatus = PresetConnectionStatus.CONNECTED,
            accountDisplayName = ig.name ?: "@${ig.username}",
            accountSubjectId = ig.igUserId,
            instagramAccountId = ig.igUserId,
            instagramUsername = ig.username,
            instagramAccountType = ig.accountType.rawValue,
            instagramFollowersCount = ig.followersCount,
            instagramMediaCount = ig.mediaCount,
            instagramRateLimitPct = ig.rateLimitPct,
            instagramPublishQuotaUsed24h = ig.publishQuotaUsed24h,
            instagramPublishQuotaLimit24h = ig.publishQuotaLimit24h,
            lastConnectedAtEpochMs = if (isInitialConnect) now else (state.lastConnectedAtEpochMs ?: now),
            lastHealthCheckAtEpochMs = now,
            lastErrorMessage = null,
            updatedAtEpochMs = now,
          )
        }
        McpPresetId.HIGGSFIELD -> {
          return higgsfieldCoordinator.verifyAndRefresh(
            state = state,
            isInitialConnect = isInitialConnect,
            onStateUpdated = { persisted ->
              projectRepository.saveMcpPresetConnection(persisted)
              syncPresetPermissionGrant(persisted)
              syncPresetToolsToGateway(persisted)
            },
          )
        }
        McpPresetId.MOTHER -> error("Handled above")
      }

    projectRepository.saveMcpPresetConnection(updated)
    syncPresetPermissionGrant(updated)
    syncPresetToolsToGateway(updated)

    auditLogger.logCredentialEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
      label = "${updated.presetId.displayName} · OAuth Session",
      categoryLabel = "OAuth Integration Token",
      projectId = updated.projectScopeId,
    )
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = updated.projectScopeId,
      integrationId = updated.presetId.integrationId,
      summary =
        when (updated.presetId) {
          McpPresetId.YOUTUBE ->
            "Connected YouTube channel '${updated.youtubeChannelTitle ?: "Channel"}' (${updated.grantedScopes.size} scope(s))"
          McpPresetId.INSTAGRAM ->
            "Connected Instagram @${updated.instagramUsername ?: "account"} [${updated.instagramParsedAccountType.label}] (${updated.grantedScopes.size} scope(s))"
          McpPresetId.GOOGLE ->
            "Connected Google account '${updated.accountEmail ?: updated.accountDisplayName ?: "Account"}' (${updated.grantedScopes.size} scope(s))"
          McpPresetId.HIGGSFIELD ->
            "Connected Higgsfield Creative AI (${updated.parsedHiggsfieldCatalogSource.label})"
          McpPresetId.MOTHER ->
            "Connected Mother Visible AI"
        },
      details = "Granted scopes: ${updated.grantedScopes.joinToString(", ")}",
    )
    return Result.success(updated)
  }

  suspend fun resolveValidAccessToken(
    presetId: McpPresetId,
    forceRefresh: Boolean = false,
  ): Result<String> {
    val mutex = refreshMutexes.computeIfAbsent(presetId) { Mutex() }
    return mutex.withLock {
      val conn = getPresetConnection(presetId)
      val currentAccess = credentialVault.readApiKey(presetId.accessTokenCredentialId)
      val now = System.currentTimeMillis()
      val nearExpiry =
        if (presetId == McpPresetId.INSTAGRAM) {
          conn.tokenExpiresAtEpochMs != null && now >= (conn.tokenExpiresAtEpochMs - 24 * 3600_000L)
        } else {
          conn.tokenExpiresAtEpochMs != null && now >= (conn.tokenExpiresAtEpochMs - 60_000L)
        }

      if (!forceRefresh && !nearExpiry && !currentAccess.isNullOrBlank()) {
        return@withLock Result.success(currentAccess)
      }

      if (presetId == McpPresetId.INSTAGRAM) {
        if (currentAccess.isNullOrBlank()) {
          projectRepository.saveMcpPresetConnection(
            conn.copy(
              connectionStatus = PresetConnectionStatus.EXPIRED_NEEDS_REFRESH,
              lastErrorMessage = "Instagram long-lived token is missing or expired. Re-authorize Instagram.",
              updatedAtEpochMs = now,
            )
          )
          return@withLock Result.failure(
            IllegalStateException("Instagram OAuth session expired. Please reconnect.")
          )
        }
        val refreshRes =
          instagramOAuthClient.refreshLongLivedToken(
            currentAccessToken = currentAccess,
            grantedScopes = conn.grantedScopes,
          )
        if (refreshRes.isFailure) {
          val msg = refreshRes.exceptionOrNull()?.message ?: "Instagram token refresh failed."
          val updated =
            conn.copy(
              connectionStatus = PresetConnectionStatus.EXPIRED_NEEDS_REFRESH,
              lastErrorMessage = msg,
              updatedAtEpochMs = now,
            )
          projectRepository.saveMcpPresetConnection(updated)
          syncPresetToolsToGateway(updated)
          return@withLock Result.failure(IllegalStateException(msg))
        }
        val refreshed = refreshRes.getOrThrow()
        val maskedRes = credentialVault.saveApiKey(presetId.accessTokenCredentialId, refreshed.accessToken)
        projectRepository.saveMcpPresetConnection(
          conn.copy(
            hasAccessToken = true,
            maskedAccessToken = maskedRes.getOrNull(),
            tokenExpiresAtEpochMs = now + refreshed.expiresInSeconds * 1000L,
            instagramTokenType = "LONG_LIVED",
            instagramLastTokenRefreshEpochMs = now,
            connectionStatus = PresetConnectionStatus.CONNECTED,
            lastErrorMessage = null,
            updatedAtEpochMs = now,
          )
        )
        return@withLock Result.success(refreshed.accessToken)
      }

      val refreshToken = credentialVault.readApiKey(presetId.refreshTokenCredentialId)
      if (refreshToken.isNullOrBlank()) {
        if (!forceRefresh && !currentAccess.isNullOrBlank()) {
          return@withLock Result.success(currentAccess)
        }
        projectRepository.saveMcpPresetConnection(
          conn.copy(
            connectionStatus = PresetConnectionStatus.EXPIRED_NEEDS_REFRESH,
            lastErrorMessage = "Access token expired and no refresh token is stored. Re-authorize ${presetId.displayName}.",
            updatedAtEpochMs = now,
          )
        )
        return@withLock Result.failure(
          IllegalStateException("OAuth session expired for ${presetId.displayName}. Please reconnect.")
        )
      }

      val clientSecret = credentialVault.readApiKey(presetId.clientSecretCredentialId)
      val refreshRes =
        oauthClient.refreshAccessToken(
          clientId = conn.clientId,
          clientSecret = clientSecret,
          refreshToken = refreshToken,
          existingScopes = conn.grantedScopes,
        )
      if (refreshRes.isFailure) {
        val msg = refreshRes.exceptionOrNull()?.message ?: "Token refresh failed."
        val updated =
          conn.copy(
            connectionStatus = PresetConnectionStatus.EXPIRED_NEEDS_REFRESH,
            lastErrorMessage = msg,
            updatedAtEpochMs = now,
          )
        projectRepository.saveMcpPresetConnection(updated)
        syncPresetToolsToGateway(updated)
        return@withLock Result.failure(IllegalStateException(msg))
      }

      val exchanged = refreshRes.getOrThrow()
      val maskedRes = credentialVault.saveApiKey(presetId.accessTokenCredentialId, exchanged.accessToken)
      var hasRefresh = conn.hasRefreshToken
      if (!exchanged.refreshToken.isNullOrBlank()) {
        if (credentialVault.saveApiKey(presetId.refreshTokenCredentialId, exchanged.refreshToken).isSuccess) {
          hasRefresh = true
        }
      }
      val mergedScopes =
        (conn.grantedScopes + exchanged.grantedScopes)
          .filterNot { it in McpPresetScopeCatalog.googleIdentityScopes }
          .toSet()

      projectRepository.saveMcpPresetConnection(
        conn.copy(
          hasAccessToken = true,
          hasRefreshToken = hasRefresh,
          maskedAccessToken = maskedRes.getOrNull(),
          tokenExpiresAtEpochMs = now + exchanged.expiresInSeconds * 1000L,
          grantedScopes = mergedScopes.ifEmpty { conn.grantedScopes },
          connectionStatus = PresetConnectionStatus.CONNECTED,
          lastErrorMessage = null,
          updatedAtEpochMs = now,
        )
      )
      Result.success(exchanged.accessToken)
    }
  }

  private suspend fun syncPresetPermissionGrant(conn: McpPresetConnectionState) {
    val targetPrincipals =
      if (conn.presetId == McpPresetId.MOTHER) {
        listOf(CallerPrincipalType.AI_MODEL, CallerPrincipalType.DEVICE_AGENT, CallerPrincipalType.TEAM_MEMBER)
      } else {
        listOf(CallerPrincipalType.AI_MODEL)
      }
    val targetCapabilities =
      if (conn.presetId == McpPresetId.MOTHER) {
        listOf(OasisCapability.ACCESS_MCP_TOOLS, OasisCapability.ANDROID_DEVICE_INTERACTION)
      } else {
        listOf(OasisCapability.ACCESS_MCP_TOOLS)
      }

    permissionEngine
      .getGrants()
      .filter {
        it.scopeIntegrationId == conn.presetId.integrationId &&
          it.scopeProjectId == conn.projectScopeId &&
          it.principalType in targetPrincipals &&
          it.capability in targetCapabilities
      }
      .forEach { permissionEngine.revokePermission(it.id) }

    val decisionLevel =
      when (conn.defaultPermissionPolicy) {
        McpToolPermissionPolicy.ALLOW -> PermissionDecisionLevel.ALLOW
        McpToolPermissionPolicy.ASK_EVERY_TIME -> PermissionDecisionLevel.ASK_EVERY_TIME
        McpToolPermissionPolicy.DENY,
        McpToolPermissionPolicy.INHERIT_SERVER -> null
      }

    if (decisionLevel != null) {
      targetPrincipals.forEach { pType ->
        targetCapabilities.forEach { cap ->
          permissionEngine.grantPermission(
            principalType = pType,
            principalId = "*",
            capability = cap,
            scopeProjectId = conn.projectScopeId,
            scopeIntegrationId = conn.presetId.integrationId,
            level = decisionLevel,
            note = "MCP preset policy for ${conn.presetId.displayName}",
          )
        }
      }
    }
  }

  private fun syncPresetToolsToGateway(conn: McpPresetConnectionState) {
    toolGateway.unregisterToolsByIntegration(conn.presetId.integrationId)
    if (!conn.isOperational) return

    McpPresetToolCatalog.specsFor(conn.presetId)
      .filter { it.isActiveForConnection(conn) }
      .forEach { spec ->
        val discovered = spec.toDiscoveredTool(conn)
        val serverDisplayLabel =
          if (conn.presetId == McpPresetId.INSTAGRAM && !conn.instagramUsername.isNullOrBlank()) {
            "Instagram (@${conn.instagramUsername})"
          } else {
            conn.presetId.displayName
          }
        val requiredCap =
          if (conn.presetId == McpPresetId.MOTHER && !spec.readOnlyHint) {
            OasisCapability.ANDROID_DEVICE_INTERACTION
          } else {
            OasisCapability.ACCESS_MCP_TOOLS
          }
        toolGateway.registerTool(
          RegisteredToolDefinition(
            name = spec.stableId,
            requiredCapability = requiredCap,
            isSensitive = discovered.mayModifyExternalData || spec.highRiskDefaultAsk,
            timeoutMs = if (conn.presetId == McpPresetId.HIGGSFIELD) 60_000L else 30_000L,
            integrationId = conn.presetId.integrationId,
            integrationName = serverDisplayLabel,
            toolDescription = "[${conn.presetId.shortLabel}] ${spec.description}",
            parametersJsonSchema = spec.inputSchemaJson,
            rawInputSchemaJson = spec.inputSchemaJson,
            mayModifyExternalData = discovered.mayModifyExternalData,
            projectScopeId = conn.projectScopeId,
            toolPolicyOverride = discovered.permissionPolicy,
            effectiveServerPolicy = conn.defaultPermissionPolicy,
            isMcpTool = true,
            forceExplicitApprovalForAiModel = spec.requiresNonBypassableAiApproval,
            handler = createPresetToolHandler(spec),
          )
        )
      }
  }

  private fun createPresetToolHandler(spec: McpPresetToolSpec): ToolHandler =
    object : ToolHandler {
      override suspend fun execute(
        call: ProviderToolCallRequest,
        args: JSONObject,
        context: ToolExecutionContext,
      ): GatewayToolResult {
        val now = System.currentTimeMillis()
        val liveConn = getPresetConnection(spec.presetId)
        val settings =
          runCatching { preferencesStorage.mcpSettings.first() }.getOrDefault(McpGlobalSettings())
        val allSecrets =
          (context.knownSecrets.toList() + collectSecretsForRedaction()).distinct()

        if (!spec.isActiveForConnection(liveConn)) {
          val reason =
            when {
              !liveConn.enabled -> "${spec.presetId.displayName} preset is disabled."
              !liveConn.isOperational -> "${spec.presetId.displayName} is ${liveConn.connectionStatus.label}."
              spec.serviceCategory != null && spec.serviceCategory !in liveConn.enabledServices ->
                "${spec.serviceCategory.displayName} is disabled in the Google preset."
              else ->
                "Missing required OAuth scope (${spec.requiredAnyScopes.joinToString(" or ")}). Authorize it in MCP Mothership -> Presets."
            }
          return failureResult(call, reason, allSecrets, now)
        }

        val tokenProvider: suspend (Boolean) -> Result<String> = { force ->
          if (spec.presetId.isApiKeyPreset || spec.presetId.isDeviceControlPreset) {
            Result.failure(IllegalStateException("${spec.presetId.displayName} does not use OAuth tokens."))
          } else {
            resolveValidAccessToken(spec.presetId, force)
          }
        }

        val execResult =
          runCatching {
            when (spec.presetId) {
              McpPresetId.GOOGLE -> executeGoogleTool(spec.rawToolName, liveConn.grantedScopes, tokenProvider, args, context)
              McpPresetId.YOUTUBE -> executeYouTubeTool(spec.rawToolName, liveConn.grantedScopes, tokenProvider, args, context)
              McpPresetId.INSTAGRAM -> executeInstagramTool(spec.rawToolName, liveConn, tokenProvider, args)
              McpPresetId.HIGGSFIELD ->
                higgsfieldCoordinator.executeTool(
                  rawToolName = spec.rawToolName,
                  conn = liveConn,
                  args = args,
                  context = context,
                  onStateUpdated = { persisted ->
                    projectRepository.saveMcpPresetConnection(persisted)
                    syncPresetToolsToGateway(persisted)
                  },
                )
              McpPresetId.MOTHER ->
                executeMotherTool(
                  rawToolName = spec.rawToolName,
                  args = args,
                  context = context,
                )
            }
          }

        if (execResult.isFailure) {
          val msg = execResult.exceptionOrNull()?.message ?: "Preset tool execution failed."
          return failureResult(call, msg, allSecrets, now)
        }

        val payloadJson = execResult.getOrThrow()
        val mcpResultWrapper =
          JSONObject().put(
            "content",
            JSONArray().put(JSONObject().put("type", "text").put("text", payloadJson.toString())),
          )
        val normalized =
          McpSecurityValidator.normalizeAndBoundToolResult(
            serverName = spec.presetId.displayName,
            rawToolName = spec.rawToolName,
            resultObj = mcpResultWrapper,
            knownSecrets = allSecrets,
            maxResultChars = settings.maxResultCharsForContext,
          )
        return GatewayToolResult(
          trace =
            WorkspaceToolTrace(
              id = UUID.randomUUID().toString(),
              toolName = call.name,
              argumentsSummary = ToolExecutionGateway.summarizeArgs(call.argumentsJson),
              outcome =
                if (normalized.isError) ToolExecutionOutcome.FAILED
                else ToolExecutionOutcome.EXECUTED,
              summary = normalized.summary,
              timestampEpochMs = System.currentTimeMillis(),
            ),
          resultJson = normalized.wrappedJson,
        )
      }
    }

  private suspend fun executeGoogleTool(
    rawToolName: String,
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    args: JSONObject,
    context: ToolExecutionContext,
  ): JSONObject =
    when (rawToolName) {
      "drive_list_files" ->
        googleClient.driveListFiles(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          query = args.optString("query", "").takeIf { it.isNotBlank() },
          pageSize = args.optInt("pageSize", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "drive_search_files" ->
        googleClient.driveSearchFiles(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          nameOrQuery = args.optString("query", ""),
          pageSize = args.optInt("pageSize", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "drive_get_file_metadata" ->
        googleClient.driveGetFileMetadata(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          fileId = args.optString("fileId", ""),
        )
      "drive_read_file" ->
        googleClient.driveReadFile(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          fileId = args.optString("fileId", ""),
        )
      "drive_create_file" ->
        googleClient.driveCreateFile(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          name = args.optString("name", ""),
          mimeType = args.optString("mimeType", "text/plain"),
          content = if (args.has("content")) args.optString("content") else null,
          parentFolderId = args.optString("parentFolderId", "").takeIf { it.isNotBlank() },
        )
      "drive_upload_file" -> {
        val rawPath = args.optString("workspacePath", "").trim()
        val validPath = ProjectValidation.validateRelativePath(rawPath).getOrThrow()
        if (SecretFilePolicy.isSecretFilePath(validPath)) {
          throw SecurityException(SecretFilePolicy.secretBlockReason(validPath))
        }
        val content =
          context.unsavedOverrides[validPath]
            ?: when (val read = context.gateway.readFile(validPath)) {
              is ProjectOperationResult.Success -> read.data.content.orEmpty()
              is ProjectOperationResult.Error -> throw IllegalStateException(read.message)
            }
        val driveName = args.optString("driveName", "").trim().ifEmpty { validPath.substringAfterLast('/') }
        googleClient.driveCreateFile(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          name = driveName,
          mimeType = args.optString("mimeType", "text/plain"),
          content = content,
          parentFolderId = args.optString("parentFolderId", "").takeIf { it.isNotBlank() },
        )
      }
      "drive_move_file" ->
        googleClient.driveMoveFile(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          fileId = args.optString("fileId", ""),
          addParentFolderId = args.optString("addParentFolderId", ""),
          removeParentFolderId = args.optString("removeParentFolderId", "").takeIf { it.isNotBlank() },
        )
      "calendar_list_calendars" ->
        googleClient.calendarListCalendars(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          maxResults = args.optInt("maxResults", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "calendar_list_events" ->
        googleClient.calendarListEvents(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          calendarId = args.optString("calendarId", "primary"),
          timeMinIso = args.optString("timeMinIso", "").takeIf { it.isNotBlank() },
          timeMaxIso = args.optString("timeMaxIso", "").takeIf { it.isNotBlank() },
          maxResults = args.optInt("maxResults", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "calendar_search_events" ->
        googleClient.calendarListEvents(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          calendarId = args.optString("calendarId", "primary"),
          query = args.optString("query", ""),
          maxResults = args.optInt("maxResults", 20),
        )
      "calendar_create_event" ->
        googleClient.calendarCreateEvent(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          calendarId = args.optString("calendarId", "primary"),
          summary = args.optString("summary", ""),
          startDateTimeIso = args.optString("startDateTimeIso", ""),
          endDateTimeIso = args.optString("endDateTimeIso", ""),
          description = args.optString("description", "").takeIf { it.isNotBlank() },
          location = args.optString("location", "").takeIf { it.isNotBlank() },
          timeZone = args.optString("timeZone", "").takeIf { it.isNotBlank() },
        )
      "calendar_update_event" ->
        googleClient.calendarUpdateEvent(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          calendarId = args.optString("calendarId", "primary"),
          eventId = args.optString("eventId", ""),
          summary = args.optString("summary", "").takeIf { it.isNotBlank() },
          startDateTimeIso = args.optString("startDateTimeIso", "").takeIf { it.isNotBlank() },
          endDateTimeIso = args.optString("endDateTimeIso", "").takeIf { it.isNotBlank() },
          description = if (args.has("description")) args.optString("description") else null,
          location = if (args.has("location")) args.optString("location") else null,
        )
      "calendar_delete_event" ->
        googleClient.calendarDeleteEvent(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          calendarId = args.optString("calendarId", "primary"),
          eventId = args.optString("eventId", ""),
        )
      "gmail_search_messages" ->
        googleClient.gmailSearchMessages(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          query = args.optString("query", ""),
          maxResults = args.optInt("maxResults", 10),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "gmail_get_message_metadata" ->
        googleClient.gmailGetMessageMetadata(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          messageId = args.optString("messageId", ""),
        )
      "gmail_read_message" ->
        googleClient.gmailReadMessage(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          messageId = args.optString("messageId", ""),
        )
      "gmail_create_draft" ->
        googleClient.gmailCreateDraft(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          to = args.optString("to", ""),
          subject = args.optString("subject", ""),
          bodyText = args.optString("body", ""),
          threadId = args.optString("threadId", "").takeIf { it.isNotBlank() },
        )
      "gmail_send_message" ->
        googleClient.gmailSendMessage(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          to = args.optString("to", ""),
          subject = args.optString("subject", ""),
          bodyText = args.optString("body", ""),
          threadId = args.optString("threadId", "").takeIf { it.isNotBlank() },
        )
      "gmail_modify_labels" -> {
        val addArr = args.optJSONArray("addLabelIds")
        val remArr = args.optJSONArray("removeLabelIds")
        googleClient.gmailModifyLabels(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          messageId = args.optString("messageId", ""),
          addLabelIds = jsonStringList(addArr),
          removeLabelIds = jsonStringList(remArr),
        )
      }
      "sheets_get_metadata" ->
        googleClient.sheetsGetMetadata(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          spreadsheetId = args.optString("spreadsheetId", ""),
        )
      "sheets_read_range" ->
        googleClient.sheetsReadRange(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          spreadsheetId = args.optString("spreadsheetId", ""),
          rangeA1 = args.optString("range", ""),
        )
      "sheets_update_range" ->
        googleClient.sheetsUpdateRange(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          spreadsheetId = args.optString("spreadsheetId", ""),
          rangeA1 = args.optString("range", ""),
          values = args.optJSONArray("values") ?: JSONArray(),
        )
      "sheets_create_spreadsheet" ->
        googleClient.sheetsCreateSpreadsheet(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          title = args.optString("title", ""),
          sheetTitles = jsonStringList(args.optJSONArray("sheetTitles")),
        )
      "docs_get_document" ->
        googleClient.docsGetDocument(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          documentId = args.optString("documentId", ""),
        )
      "docs_create_document" ->
        googleClient.docsCreateDocument(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          title = args.optString("title", ""),
        )
      "docs_batch_update" -> {
        val rawRequests = args.optJSONArray("requests")
        val requests =
          if (rawRequests != null && rawRequests.length() > 0) {
            rawRequests
          } else {
            val insertText = args.optString("insertText", "")
            require(insertText.isNotEmpty()) { "Provide either 'insertText' or 'requests' for docs_batch_update." }
            val index = args.optInt("index", 1).coerceAtLeast(1)
            JSONArray().put(
              JSONObject().put(
                "insertText",
                JSONObject()
                  .put("text", insertText)
                  .put("location", JSONObject().put("index", index)),
              )
            )
          }
        googleClient.docsBatchUpdate(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          documentId = args.optString("documentId", ""),
          requests = requests,
        )
      }
      else -> throw IllegalArgumentException("Unsupported Google preset tool '$rawToolName'.")
    }

  private suspend fun executeYouTubeTool(
    rawToolName: String,
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    args: JSONObject,
    context: ToolExecutionContext,
  ): JSONObject =
    when (rawToolName) {
      "search_videos" ->
        youtubeClient.searchVideos(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          query = args.optString("query", ""),
          maxResults = args.optInt("maxResults", 10),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "get_video" ->
        youtubeClient.getVideoDetails(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          videoIds = args.optString("videoId", ""),
        )
      "get_channel" -> {
        val chId = args.optString("channelId", "").takeIf { it.isNotBlank() }
        val mine = args.optBoolean("mine", chId == null)
        youtubeClient.getChannelInfo(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          channelId = chId,
          mine = mine,
        )
      }
      "list_playlists" -> {
        val chId = args.optString("channelId", "").takeIf { it.isNotBlank() }
        val mine = args.optBoolean("mine", chId == null)
        youtubeClient.listPlaylists(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          channelId = chId,
          mine = mine,
          maxResults = args.optInt("maxResults", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      }
      "list_playlist_items" ->
        youtubeClient.listPlaylistItems(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          playlistId = args.optString("playlistId", ""),
          maxResults = args.optInt("maxResults", 25),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "list_comments" ->
        youtubeClient.listCommentThreads(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          videoId = args.optString("videoId", ""),
          maxResults = args.optInt("maxResults", 20),
          pageToken = args.optString("pageToken", "").takeIf { it.isNotBlank() },
        )
      "create_playlist" ->
        youtubeClient.createPlaylist(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          title = args.optString("title", ""),
          description = args.optString("description", ""),
          privacyStatus = args.optString("privacyStatus", "private"),
        )
      "delete_playlist" ->
        youtubeClient.deletePlaylist(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          playlistId = args.optString("playlistId", ""),
        )
      "add_playlist_item" ->
        youtubeClient.addPlaylistItem(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          playlistId = args.optString("playlistId", ""),
          videoId = args.optString("videoId", ""),
          position = if (args.has("position")) args.optInt("position") else null,
        )
      "remove_playlist_item" ->
        youtubeClient.removePlaylistItem(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          playlistItemId = args.optString("playlistItemId", ""),
        )
      "upload_video" -> {
        val wsPath = args.optString("workspacePath", "").trim()
        val mediaUri = args.optString("mediaUri", "").trim()
        val title = args.optString("title", "")
        val desc = args.optString("description", "")
        val privacy = args.optString("privacyStatus", "private")
        val mime = args.optString("mimeType", "video/mp4")

        when {
          wsPath.isNotEmpty() -> {
            val validPath = ProjectValidation.validateRelativePath(wsPath).getOrThrow()
            if (SecretFilePolicy.isSecretFilePath(validPath)) {
              throw SecurityException(SecretFilePolicy.secretBlockReason(validPath))
            }
            val diskFile =
              appContext?.let { ctx ->
                val projectDir = File(File(ctx.filesDir, "oasis_projects"), context.projectId)
                ProjectValidation.resolveConfinedFile(projectDir, validPath).getOrNull()
              }
            if (diskFile != null && diskFile.exists() && diskFile.isFile) {
              youtubeClient.uploadVideoFromFile(
                grantedScopes = grantedScopes,
                tokenProvider = tokenProvider,
                videoFile = diskFile,
                title = title,
                description = desc,
                privacyStatus = privacy,
                mimeType = mime,
              )
            } else {
              val contentBytes =
                when (val readRes = context.gateway.readFile(validPath)) {
                  is ProjectOperationResult.Success ->
                    (readRes.data.content ?: "").toByteArray(Charsets.UTF_8)
                  is ProjectOperationResult.Error ->
                    throw IllegalStateException("Project file not found: $validPath (${readRes.message})")
                }
              youtubeClient.uploadVideoStream(
                grantedScopes = grantedScopes,
                tokenProvider = tokenProvider,
                streamProvider = { contentBytes.inputStream() },
                byteLength = contentBytes.size.toLong(),
                title = title,
                description = desc,
                privacyStatus = privacy,
                mimeType = mime,
              )
            }
          }
          mediaUri.isNotEmpty() -> {
            val resolver =
              appContext?.contentResolver
                ?: throw IllegalStateException("Android ContentResolver unavailable for mediaUri upload.")
            val parsed = Uri.parse(mediaUri)
            val bytesLen =
              resolver.openAssetFileDescriptor(parsed, "r")?.use { it.length }?.takeIf { it > 0L }
                ?: resolver.openInputStream(parsed)?.use { it.available().toLong() }?.takeIf { it > 0L }
                ?: 1L
            youtubeClient.uploadVideoStream(
              grantedScopes = grantedScopes,
              tokenProvider = tokenProvider,
              streamProvider = {
                resolver.openInputStream(parsed)
                  ?: throw IllegalStateException("Unable to read selected video URI.")
              },
              byteLength = bytesLen,
              title = title,
              description = desc,
              privacyStatus = privacy,
              mimeType = mime,
            )
          }
          else ->
            throw IllegalArgumentException(
              "Provide either 'workspacePath' (file in active Oasis project) or 'mediaUri' (picked via Android Photo Picker)."
            )
        }
      }
      else -> throw IllegalArgumentException("Unsupported YouTube preset tool '$rawToolName'.")
    }

  private suspend fun executeInstagramTool(
    rawToolName: String,
    conn: McpPresetConnectionState,
    tokenProvider: suspend (Boolean) -> Result<String>,
    args: JSONObject,
  ): JSONObject {
    if (conn.instagramAccountType != null && !conn.isInstagramProfessionalEligible) {
      throw IllegalStateException(
        "Connected Instagram account @${conn.instagramUsername ?: "user"} is ${conn.instagramParsedAccountType.label}. Switch to a Business or Creator account first."
      )
    }
    val granted = conn.grantedScopes
    val resolvedIgUserId =
      conn.instagramAccountId?.takeIf { it.isNotBlank() }
        ?: instagramClient.fetchOwnAccountProfile(granted, tokenProvider, bypassCache = false).igUserId

    val result =
      when (rawToolName) {
        "get_account_info" ->
          instagramClient.getAccountInfoJson(granted, tokenProvider)
        "list_media" ->
          instagramClient.listMedia(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            limit = args.optInt("limit", 20),
            afterCursor = args.optString("afterCursor", "").takeIf { it.isNotBlank() },
          )
        "get_media_details" ->
          instagramClient.getMediaDetails(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            mediaId = args.optString("mediaId", ""),
          )
        "search_media" ->
          instagramClient.searchMedia(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            query = args.optString("query", "").takeIf { it.isNotBlank() },
            mediaType = args.optString("mediaType", "").takeIf { it.isNotBlank() },
            sinceDateIso = args.optString("sinceDate", "").takeIf { it.isNotBlank() },
            untilDateIso = args.optString("untilDate", "").takeIf { it.isNotBlank() },
            maxResults = args.optInt("maxResults", 15),
          )
        "get_account_insights" ->
          instagramClient.getAccountInsights(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            igUserId = resolvedIgUserId,
            period = args.optString("period", "day"),
            metrics = jsonStringList(args.optJSONArray("metrics")).ifEmpty { InstagramApiClient.DEFAULT_ACCOUNT_METRICS },
            sinceUnixSec = if (args.has("sinceUnixSec")) args.optLong("sinceUnixSec") else null,
            untilUnixSec = if (args.has("untilUnixSec")) args.optLong("untilUnixSec") else null,
          )
        "get_media_insights" ->
          instagramClient.getMediaInsights(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            mediaId = args.optString("mediaId", ""),
            metrics = jsonStringList(args.optJSONArray("metrics")).ifEmpty { InstagramApiClient.DEFAULT_MEDIA_METRICS },
          )
        "list_comments" ->
          instagramClient.listComments(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            mediaId = args.optString("mediaId", ""),
            limit = args.optInt("limit", 25),
            afterCursor = args.optString("afterCursor", "").takeIf { it.isNotBlank() },
          )
        "reply_comment" ->
          instagramClient.replyToComment(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            commentId = args.optString("commentId", ""),
            message = args.optString("message", ""),
          )
        "moderate_comment" ->
          instagramClient.moderateComment(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            commentId = args.optString("commentId", ""),
            action = args.optString("action", ""),
          )
        "get_publishing_limit" ->
          instagramClient.getPublishingLimit(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            igUserId = resolvedIgUserId,
            bypassCache = true,
          )
        "create_media_container" ->
          instagramClient.createMediaContainer(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            igUserId = resolvedIgUserId,
            mediaType = args.optString("mediaType", "IMAGE"),
            mediaUrl = args.optString("mediaUrl", "").takeIf { it.isNotBlank() },
            caption = args.optString("caption", "").takeIf { it.isNotBlank() },
            childrenContainerIds = jsonStringList(args.optJSONArray("childrenContainerIds")),
            isCarouselItem = args.optBoolean("isCarouselItem", false),
            shareToFeed = args.optBoolean("shareToFeed", true),
          )
        "publish_post" -> {
          val creationId = args.optString("creationId", "").trim()
          if (creationId.isNotEmpty()) {
            instagramClient.publishMediaContainer(
              grantedScopes = granted,
              tokenProvider = tokenProvider,
              igUserId = resolvedIgUserId,
              creationId = creationId,
              waitForReady = true,
            )
          } else {
            instagramClient.publishPost(
              grantedScopes = granted,
              tokenProvider = tokenProvider,
              igUserId = resolvedIgUserId,
              mediaType = args.optString("mediaType", "IMAGE"),
              mediaUrl = args.optString("mediaUrl", "").takeIf { it.isNotBlank() },
              caption = args.optString("caption", "").takeIf { it.isNotBlank() },
              childrenContainerIds = jsonStringList(args.optJSONArray("childrenContainerIds")),
              shareToFeed = args.optBoolean("shareToFeed", true),
            )
          }
        }
        "list_messages" ->
          instagramClient.listMessages(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            igUserId = resolvedIgUserId,
            conversationId = args.optString("conversationId", "").takeIf { it.isNotBlank() },
            limit = args.optInt("limit", 15),
          )
        "send_message" ->
          instagramClient.sendDirectMessage(
            grantedScopes = granted,
            tokenProvider = tokenProvider,
            igUserId = resolvedIgUserId,
            recipientId = args.optString("recipientId", ""),
            text = args.optString("text", ""),
          )
        else -> throw IllegalArgumentException("Unsupported Instagram preset tool '$rawToolName'.")
      }

    // Persist latest rate-limit / publish quota telemetry into Room without touching secrets
    val latestPct = instagramClient.latestRateLimitTelemetry.maxUsagePct
    val quotaUsed =
      if (rawToolName == "get_publishing_limit") result.optInt("quota_usage", -1).takeIf { it >= 0 }
      else conn.instagramPublishQuotaUsed24h
    val quotaLimit =
      if (rawToolName == "get_publishing_limit") result.optInt("quota_total", -1).takeIf { it > 0 }
      else conn.instagramPublishQuotaLimit24h
    if (latestPct != conn.instagramRateLimitPct || quotaUsed != conn.instagramPublishQuotaUsed24h) {
      projectRepository.saveMcpPresetConnection(
        conn.copy(
          instagramRateLimitPct = latestPct,
          instagramPublishQuotaUsed24h = quotaUsed,
          instagramPublishQuotaLimit24h = quotaLimit,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
    }
    return result
  }

  private fun failureResult(
    call: ProviderToolCallRequest,
    reason: String,
    secrets: List<String>,
    now: Long,
  ): GatewayToolResult {
    val safe = SensitiveDataRedactor.redact(reason, secrets)
    return GatewayToolResult(
      trace =
        WorkspaceToolTrace(
          id = UUID.randomUUID().toString(),
          toolName = call.name,
          argumentsSummary = ToolExecutionGateway.summarizeArgs(call.argumentsJson),
          outcome = ToolExecutionOutcome.FAILED,
          summary = safe,
          timestampEpochMs = now,
        ),
      resultJson = JSONObject().put("error", safe).toString(),
    )
  }

  private fun jsonStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
  }

  private fun defaultConnectionState(presetId: McpPresetId): McpPresetConnectionState =
    McpPresetConnectionState(
      presetId = presetId,
      enabled = true,
      clientId = "",
      requestedScopes = defaultRequestedScopes(presetId),
      connectionStatus =
        if (presetId == McpPresetId.MOTHER) PresetConnectionStatus.DISCONNECTED
        else PresetConnectionStatus.NEEDS_CONFIGURATION,
      defaultPermissionPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
    )

  // --- Higgsfield Creative AI Direct Actions (UI & Test Harness) ---

  suspend fun saveHiggsfieldConfiguration(draft: HiggsfieldSetupDraft): Result<McpPresetConnectionState> {
    _activeBusyPresetIds.update { it + McpPresetId.HIGGSFIELD }
    return try {
      val current = getPresetConnection(McpPresetId.HIGGSFIELD)
      higgsfieldCoordinator.saveConfiguration(
        current = current,
        draft = draft,
        onStateUpdated = { persisted ->
          projectRepository.saveMcpPresetConnection(persisted)
          syncPresetPermissionGrant(persisted)
          syncPresetToolsToGateway(persisted)
        },
      )
    } finally {
      _activeBusyPresetIds.update { it - McpPresetId.HIGGSFIELD }
    }
  }

  suspend fun saveHiggsfieldSettings(settings: HiggsfieldSettings): Result<McpPresetConnectionState> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.saveSettings(
      current = current,
      settings = settings,
      onStateUpdated = { persisted ->
        projectRepository.saveMcpPresetConnection(persisted)
        syncPresetToolsToGateway(persisted)
      },
    )
  }

  suspend fun refreshHiggsfieldCatalog(): Result<McpPresetConnectionState> =
    runHealthCheck(McpPresetId.HIGGSFIELD)

  suspend fun uploadHiggsfieldReference(
    projectId: String,
    workspacePath: String,
    explicitMediaKind: HiggsfieldMediaKind? = null,
    orderIndex: Int? = null,
    attachToJobId: String? = null,
  ): Result<HiggsfieldReferenceAsset> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.uploadReferenceAsset(
      state = current,
      projectId = projectId,
      workspacePath = workspacePath,
      explicitMediaKind = explicitMediaKind,
      orderIndex = orderIndex,
      attachToJobId = attachToJobId,
    )
  }

  suspend fun uploadHiggsfieldReferenceBytes(
    projectId: String,
    displayName: String,
    mimeType: String,
    bytes: ByteArray,
    orderIndex: Int? = null,
    attachToJobId: String? = null,
  ): Result<HiggsfieldReferenceAsset> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.uploadReferenceBytes(
      state = current,
      projectId = projectId,
      displayName = displayName,
      mimeTypeRaw = mimeType,
      bytes = bytes,
      orderIndex = orderIndex,
      attachToJobId = attachToJobId,
    )
  }

  suspend fun reuseHiggsfieldResultAsReference(
    sourceJobId: String,
    resultIndex: Int,
    targetProjectId: String,
    orderIndex: Int = 0,
  ): Result<HiggsfieldReferenceAsset> =
    higgsfieldCoordinator.attachCompletedResultAsReference(
      sourceJobId = sourceJobId,
      resultIndex = resultIndex,
      targetProjectId = targetProjectId,
      orderIndex = orderIndex,
    )

  suspend fun prepareHiggsfieldGenerationDraft(
    projectId: String,
    modelId: String,
    prompt: String,
    generationType: HiggsfieldGenerationType? = null,
    presetId: String? = null,
    aspectRatio: String? = null,
    resolution: String? = null,
    durationSec: Int? = null,
    outputCount: Int = 1,
    motionStrength: Double? = null,
    seed: Int? = null,
    references: List<HiggsfieldReferenceAsset> = emptyList(),
    referenceAssetIds: List<String> = emptyList(),
  ): Result<HiggsfieldGenerationJob> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.prepareGenerationDraft(
      state = current,
      projectId = projectId,
      modelId = modelId,
      prompt = prompt,
      generationType = generationType,
      presetId = presetId,
      aspectRatio = aspectRatio,
      resolution = resolution,
      durationSec = durationSec,
      outputCount = outputCount,
      motionStrength = motionStrength,
      seed = seed,
      references = references,
      referenceAssetIds = referenceAssetIds,
    )
  }

  suspend fun submitHiggsfieldJob(jobId: String): Result<HiggsfieldGenerationJob> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.submitPreparedJob(state = current, jobId = jobId)
  }

  suspend fun pollHiggsfieldJobStatus(jobId: String): Result<HiggsfieldGenerationJob> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.pollJobStatusOnce(state = current, jobId = jobId)
  }

  suspend fun pollHiggsfieldJobUntilTerminal(jobId: String): Result<HiggsfieldGenerationJob> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.pollJobUntilTerminal(state = current, jobId = jobId)
  }

  suspend fun cancelHiggsfieldJob(jobId: String): Result<HiggsfieldGenerationJob> {
    val current = getPresetConnection(McpPresetId.HIGGSFIELD)
    return higgsfieldCoordinator.cancelJob(state = current, jobId = jobId)
  }

  suspend fun saveHiggsfieldResultToProject(
    jobId: String,
    resultIndex: Int = 0,
    targetRelativePath: String? = null,
  ): Result<Pair<String, String>> =
    higgsfieldCoordinator.saveResultAssetToProject(
      jobId = jobId,
      resultIndex = resultIndex,
      targetRelativePath = targetRelativePath,
    )

  // --- Mother Visible AI & Multi-Agent Cursor Direct Lifecycle ---

  suspend fun startMotherSession(
    projectId: String?,
    environment: MotherEnvironmentType = motherManager.session.value.activeEnvironment,
    deviceControlEnabled: Boolean = motherManager.session.value.deviceControlEnabled,
  ): Result<McpPresetConnectionState> {
    motherManager.startSession(
      projectId = projectId,
      environment = environment,
      deviceControlEnabled = deviceControlEnabled,
    )
    val current = getPresetConnection(McpPresetId.MOTHER)
    val updated =
      current.copy(
        enabled = true,
        projectScopeId = projectId ?: current.projectScopeId,
        connectionStatus = PresetConnectionStatus.CONNECTED,
        lastConnectedAtEpochMs = current.lastConnectedAtEpochMs ?: System.currentTimeMillis(),
        lastErrorMessage = null,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetPermissionGrant(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  suspend fun pauseMotherSession(reason: String = "Paused by user"): MotherSession =
    motherManager.pauseSession(reason)

  suspend fun resumeMotherSession(): Result<McpPresetConnectionState> {
    motherManager.resumeSession()
    val current = getPresetConnection(McpPresetId.MOTHER)
    val updated =
      current.copy(
        enabled = true,
        connectionStatus = PresetConnectionStatus.CONNECTED,
        lastErrorMessage = null,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetPermissionGrant(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  suspend fun stopAllMotherInteractions(reason: String = "Emergency Stop triggered by user"): MotherSession =
    motherManager.stopAllInteractions(reason)

  val pendingApprovals: StateFlow<List<com.example.domain.model.PendingApprovalRequest>>
    get() = permissionEngine.pendingApprovals

  suspend fun respondToMotherApproval(
    requestId: String,
    approved: Boolean,
    allowForProject: Boolean = false,
  ) {
    permissionEngine.respondToApproval(
      requestId = requestId,
      approved = approved,
      allowForProject = allowForProject,
    )
  }

  suspend fun endMotherSession(): Result<McpPresetConnectionState> {
    motherManager.endSession()
    val current = getPresetConnection(McpPresetId.MOTHER)
    val updated =
      current.copy(
        connectionStatus = PresetConnectionStatus.DISCONNECTED,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpPresetConnection(updated)
    syncPresetToolsToGateway(updated)
    return Result.success(updated)
  }

  private suspend fun executeMotherTool(
    rawToolName: String,
    args: JSONObject,
    context: ToolExecutionContext,
  ): JSONObject {
    val session = motherManager.session.value
    val env = parseMotherEnvironment(args.optString("environment", ""), session.activeEnvironment)
    val agentId =
      args.optString("agentId", "").trim().ifBlank {
        context.principal.configId?.takeIf { it.isNotBlank() } ?: context.principal.id
      }
    val displayName =
      args.optString("agentName", "").trim().ifBlank { context.principal.displayName }
    val modelName = context.principal.modelId ?: context.principal.id
    val providerName = context.principal.providerId ?: context.principal.type.label
    val teamMemberId = args.optString("teamMemberId", "").trim().takeIf { it.isNotBlank() }
    val role = args.optString("role", "").trim().takeIf { it.isNotBlank() }

    val cursor =
      motherManager.registerOrResolveAgent(
        agentId = agentId,
        displayName = displayName,
        modelName = modelName,
        providerName = providerName,
        providerId = context.principal.providerId,
        configId = context.principal.configId,
        teamMemberId = teamMemberId,
        role = role,
        environment = env,
      ).getOrThrow()
    val identity: MotherAgentIdentity = cursor.identity

    // Dynamic consequential / external device confirmation gate (non-bypassable for AI/Team/Device agents)
    val targetLabelRaw = args.optString("targetLabel", "").trim()
    val targetNodeId = args.optString("targetNodeId", "").trim().takeIf { it.isNotBlank() }
    val requiresDynamicApproval =
      rawToolName != "mother_request_approval" &&
        shouldRequireExplicitMotherConfirmation(rawToolName, env, targetLabelRaw, targetNodeId, context)

    if (requiresDynamicApproval) {
      val summaryTarget = targetLabelRaw.ifBlank { targetNodeId ?: env.displayName }
      motherManager.markCursorState(
        agentId = identity.agentId,
        state = MotherActivityState.AWAITING_APPROVAL,
        summary = "Awaiting approval for $rawToolName ($summaryTarget)",
      )
      val approved =
        permissionEngine.requestUserApproval(
          projectId = context.projectId,
          principal = context.principal,
          capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
          toolName = "mother_$rawToolName",
          actionTitle = "Mother (${identity.fullPointerLabel}) · $rawToolName on ${env.displayName}",
          argumentsSummary =
            SensitiveDataRedactor.redact(
              "target=$summaryTarget, env=${env.storageKey}",
              context.knownSecrets.toList(),
            ),
          isSensitive = true,
          integrationId = McpPresetId.MOTHER.integrationId,
          integrationName = McpPresetId.MOTHER.displayName,
          affectedTarget = summaryTarget,
          mayModifyExternalData = env == MotherEnvironmentType.ANDROID_DEVICE || rawToolName == "mother_enter_text",
        )
      if (!approved) {
        motherManager.markCursorState(
          agentId = identity.agentId,
          state = MotherActivityState.PAUSED,
          summary = "Approval declined for $rawToolName",
        )
        motherManager.recordAction(
          agentId = identity.agentId,
          agentLabel = identity.fullPointerLabel,
          environment = env,
          actionType = mapToolToActionType(rawToolName),
          targetSummary = summaryTarget,
          outcome = MotherActionOutcome.DENIED,
          requiredApproval = true,
          errorMessage = "User declined explicit Mother confirmation.",
        )
        throw SecurityException("User declined explicit confirmation for Mother '$rawToolName' on $summaryTarget.")
      }
      motherManager.markCursorState(identity.agentId, MotherActivityState.IDLE, "Approved")
    }

    return when (rawToolName) {
      "mother_get_environment" -> {
        val caps = motherManager.refreshPlatformCapabilities()
        JSONObject()
          .put("sessionId", session.sessionId)
          .put("status", session.status.name)
          .put("activeEnvironment", session.activeEnvironment.name)
          .put("deviceControlEnabled", session.deviceControlEnabled)
          .put("accessibilityEnabled", caps.accessibilityServiceEnabled)
          .put("foregroundServiceActive", caps.foregroundServiceActive)
          .put("notificationPermissionGranted", caps.notificationPermissionGranted)
          .put("allowedAndroidPackages", JSONArray(session.allowedAndroidPackages.toList()))
          .put("connectedAdapters", JSONArray(caps.connectedAdapters.map { it.name }))
          .put("activeCursors", motherManager.cursors.value.size)
          .put("recoveryNotice", session.recoveryNotice ?: JSONObject.NULL)
      }
      "mother_get_screen_state" -> {
        val caps = motherManager.refreshPlatformCapabilities()
        val cursorsArr = JSONArray()
        motherManager.cursors.value.forEach { c ->
          cursorsArr.put(
            JSONObject()
              .put("agentId", c.agentId)
              .put("label", c.identity.fullPointerLabel)
              .put("environment", c.environment.name)
              .put("x", c.x.toDouble())
              .put("y", c.y.toDouble())
              .put("viewportWidth", c.viewportWidth.toDouble())
              .put("viewportHeight", c.viewportHeight.toDouble())
              .put("state", c.activityState.name)
              .put("shape", c.identity.accessibleShape.name)
              .put("colorHex", "#${c.identity.contrastAdjustedColorArgb.toString(16)}")
              .put("targetLabel", c.targetLabel ?: JSONObject.NULL)
          )
        }
        val locksArr = JSONArray()
        motherManager.locks.value.forEach { l ->
          locksArr.put(
            JSONObject()
              .put("lockId", l.lockId)
              .put("environment", l.environment.name)
              .put("targetKey", l.targetKey)
              .put("ownerAgentId", l.ownerAgentId)
          )
        }
        val browser = motherManager.browserState.value
        JSONObject()
          .put("sessionStatus", motherManager.session.value.status.name)
          .put("environment", env.name)
          .put("activeTargetSummary", motherManager.activeTargetSummary.value)
          .put("foregroundPackage", caps.activeForegroundPackage ?: JSONObject.NULL)
          .put("browserOpen", browser.isOpen)
          .put("browserUrl", browser.currentUrl)
          .put("browserLoading", browser.isLoading)
          .put("cursors", cursorsArr)
          .put("locks", locksArr)
      }
      "mother_read_ui_tree" -> {
        val maxNodes = args.optInt("maxNodes", 25).coerceIn(1, 50)
        val nodes = motherManager.readUiTree(identity, env, maxNodes).getOrThrow()
        JSONObject()
          .put("environment", env.name)
          .put("nodeCount", nodes.size)
          .put("nodes", motherManager.nodesToConciseJson(nodes, maxNodes))
      }
      "mother_move_cursor", "mother_hover_element" -> {
        val (tx, ty, resolvedLabel) = resolveTargetCoordinates(identity, env, args)
        val settled =
          motherManager.movePointerTo(
            agent = identity,
            environment = env,
            targetX = tx,
            targetY = ty,
            targetNodeId = targetNodeId,
            targetLabel = resolvedLabel,
            hoverAfterMove = (rawToolName == "mother_hover_element"),
          ).getOrThrow()
        JSONObject()
          .put("ok", true)
          .put("state", settled.activityState.name)
          .put("x", settled.x.toDouble())
          .put("y", settled.y.toDouble())
          .put("summary", settled.lastActionSummary)
      }
      "mother_click", "mother_double_click", "mother_right_click" -> {
        val (tx, ty, resolvedLabel) = resolveTargetCoordinates(identity, env, args)
        val summary =
          motherManager.performClick(
            agent = identity,
            environment = env,
            x = tx,
            y = ty,
            targetNodeId = targetNodeId,
            targetLabel = resolvedLabel,
            doubleClick = (rawToolName == "mother_double_click"),
            rightClick = (rawToolName == "mother_right_click"),
          ).getOrThrow()
        JSONObject()
          .put("ok", true)
          .put("environment", env.name)
          .put("summary", summary)
      }
      "mother_drag" -> {
        val summary =
          motherManager.performDrag(
            agent = identity,
            environment = env,
            fromX = args.optDouble("fromX", 0.0).toFloat(),
            fromY = args.optDouble("fromY", 0.0).toFloat(),
            toX = args.optDouble("toX", 0.0).toFloat(),
            toY = args.optDouble("toY", 0.0).toFloat(),
          ).getOrThrow()
        JSONObject().put("ok", true).put("summary", summary)
      }
      "mother_scroll" -> {
        val summary =
          motherManager.performScroll(
            agent = identity,
            environment = env,
            deltaX = args.optDouble("deltaX", 0.0).toFloat(),
            deltaY = args.optDouble("deltaY", 240.0).toFloat(),
          ).getOrThrow()
        JSONObject().put("ok", true).put("summary", summary)
      }
      "mother_enter_text" -> {
        val text = args.optString("text", "")
        require(text.isNotEmpty()) { "Provide non-empty 'text' for mother_enter_text." }
        val (tx, ty, resolvedLabel) = resolveTargetCoordinates(identity, env, args)
        val summary =
          motherManager.performEnterText(
            agent = identity,
            environment = env,
            x = tx,
            y = ty,
            text = text,
            targetNodeId = targetNodeId,
            targetLabel = resolvedLabel,
          ).getOrThrow()
        JSONObject().put("ok", true).put("summary", summary)
      }
      "mother_request_screenshot" -> {
        val shot = motherManager.captureBoundedScreenshot(identity, env).getOrThrow()
        JSONObject()
          .put("captureId", shot.captureId)
          .put("environment", shot.environment.name)
          .put("widthPx", shot.widthPx)
          .put("heightPx", shot.heightPx)
          .put("format", shot.format)
          .put("byteSize", shot.byteSize)
          .put("filePath", shot.previewFilePath ?: JSONObject.NULL)
          .put("redactedNotice", shot.redactedNotice)
      }
      "mother_wait_for_state" -> {
        val timeoutMs = args.optLong("timeoutMs", 3_000L).coerceIn(250L, 8_000L)
        val deadline = System.currentTimeMillis() + timeoutMs
        val wantLabel = args.optString("targetLabel", "").trim().takeIf { it.isNotBlank() }
        val wantId = args.optString("targetNodeId", "").trim().takeIf { it.isNotBlank() }
        var matched: MotherUiNode? = null
        motherManager.markCursorState(identity.agentId, MotherActivityState.WAITING, "Waiting for state")
        while (System.currentTimeMillis() <= deadline) {
          val treeRes = motherManager.readUiTree(identity, env, 35)
          if (treeRes.isSuccess) {
            val nodes = treeRes.getOrThrow()
            matched =
              when {
                wantId != null -> nodes.firstOrNull { it.nodeId == wantId }
                wantLabel != null ->
                  nodes.firstOrNull { it.label.contains(wantLabel, ignoreCase = true) }
                env == MotherEnvironmentType.CONTROLLED_BROWSER ->
                  if (!motherManager.browserState.value.isLoading) nodes.firstOrNull() else null
                else -> nodes.firstOrNull()
              }
            if (matched != null) break
          }
          delay(250L)
        }
        motherManager.markCursorState(
          identity.agentId,
          MotherActivityState.IDLE,
          if (matched != null) "State ready: ${matched.label}" else "Wait timed out",
        )
        JSONObject()
          .put("matched", matched != null)
          .put("nodeId", matched?.nodeId ?: JSONObject.NULL)
          .put("label", matched?.label ?: JSONObject.NULL)
      }
      "mother_pause_interaction" -> {
        val reason = args.optString("reason", "").trim().ifBlank { "Paused by agent request" }
        if (args.has("agentId")) {
          motherManager.markCursorState(identity.agentId, MotherActivityState.PAUSED, reason)
        } else {
          motherManager.pauseSession(reason)
        }
        JSONObject().put("paused", true).put("reason", reason)
      }
      "mother_request_approval" -> {
        val actionTitle = args.optString("actionTitle", "").trim().ifBlank { "Mother requested confirmation" }
        val argSum = args.optString("argumentsSummary", "").trim().ifBlank { "Requested by ${identity.fullPointerLabel}" }
        motherManager.markCursorState(
          identity.agentId,
          MotherActivityState.AWAITING_APPROVAL,
          actionTitle,
        )
        val approved =
          permissionEngine.requestUserApproval(
            projectId = context.projectId,
            principal = context.principal,
            capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
            toolName = "mother_request_approval",
            actionTitle = actionTitle,
            argumentsSummary = SensitiveDataRedactor.redact(argSum, context.knownSecrets.toList()),
            isSensitive = true,
            integrationId = McpPresetId.MOTHER.integrationId,
            integrationName = McpPresetId.MOTHER.displayName,
            affectedTarget = env.displayName,
            mayModifyExternalData = env == MotherEnvironmentType.ANDROID_DEVICE,
          )
        motherManager.markCursorState(
          identity.agentId,
          if (approved) MotherActivityState.IDLE else MotherActivityState.PAUSED,
          if (approved) "User approved: $actionTitle" else "User denied: $actionTitle",
        )
        motherManager.recordAction(
          agentId = identity.agentId,
          agentLabel = identity.fullPointerLabel,
          environment = env,
          actionType = MotherActionType.REQUEST_APPROVAL,
          targetSummary = actionTitle,
          outcome = if (approved) MotherActionOutcome.SUCCEEDED else MotherActionOutcome.DENIED,
          requiredApproval = true,
        )
        JSONObject().put("approved", approved).put("actionTitle", actionTitle)
      }
      "mother_acquire_lock" -> {
        val targetKey = args.optString("targetKey", "").trim()
        val ttlMs = args.optLong("ttlMs", 12_000L)
        val lock = motherManager.acquireLock(identity.agentId, identity.displayName, env, targetKey, ttlMs).getOrThrow()
        JSONObject()
          .put("lockId", lock.lockId)
          .put("targetKey", lock.targetKey)
          .put("environment", lock.environment.name)
          .put("expiresAtEpochMs", lock.expiresAtEpochMs)
      }
      "mother_release_lock" -> {
        val key = args.optString("lockIdOrTarget", "").trim()
        val released = motherManager.releaseLock(identity.agentId, key)
        motherManager.returnToNeutral(identity.agentId)
        JSONObject().put("released", released)
      }
      else -> throw IllegalArgumentException("Unsupported Mother preset tool '$rawToolName'.")
    }
  }

  private fun parseMotherEnvironment(
    raw: String,
    fallback: MotherEnvironmentType,
  ): MotherEnvironmentType =
    if (raw.isBlank()) fallback else MotherEnvironmentType.fromStorageKey(raw)

  private suspend fun resolveTargetCoordinates(
    identity: MotherAgentIdentity,
    env: MotherEnvironmentType,
    args: JSONObject,
  ): Triple<Float, Float, String?> {
    val explicitLabel = args.optString("targetLabel", "").trim().takeIf { it.isNotBlank() }
    val explicitNodeId = args.optString("targetNodeId", "").trim().takeIf { it.isNotBlank() }
    if (args.has("x") && args.has("y")) {
      return Triple(
        args.optDouble("x", 0.0).toFloat(),
        args.optDouble("y", 0.0).toFloat(),
        explicitLabel ?: explicitNodeId,
      )
    }
    if (explicitNodeId != null || explicitLabel != null) {
      val nodes = motherManager.readUiTree(identity, env, 40).getOrDefault(emptyList())
      val matched =
        when {
          explicitNodeId != null -> nodes.firstOrNull { it.nodeId == explicitNodeId }
          explicitLabel != null -> nodes.firstOrNull { it.label.contains(explicitLabel, ignoreCase = true) }
          else -> null
        }
      if (matched != null) {
        return Triple(matched.centerX, matched.centerY, matched.label.ifBlank { explicitLabel ?: matched.nodeId })
      }
      throw IllegalArgumentException(
        "Target element '${explicitLabel ?: explicitNodeId}' not found in ${env.displayName}. Read the UI tree or provide explicit coordinates."
      )
    }
    throw IllegalArgumentException("Provide explicit (x, y) coordinates or targetNodeId/targetLabel.")
  }

  private fun shouldRequireExplicitMotherConfirmation(
    rawToolName: String,
    env: MotherEnvironmentType,
    targetLabel: String,
    targetNodeId: String?,
    context: ToolExecutionContext,
  ): Boolean {
    if (context.principal.type == CallerPrincipalType.USER_WORKSPACE) return false
    if (rawToolName == "mother_enter_text") return true
    if (env == MotherEnvironmentType.ANDROID_DEVICE &&
      rawToolName in setOf("mother_click", "mother_double_click", "mother_right_click", "mother_drag", "mother_scroll")
    ) {
      return true
    }
    val haystack = "${targetLabel.lowercase()} ${targetNodeId.orEmpty().lowercase()}"
    val consequentialKeywords =
      listOf(
        "send", "publish", "pay", "purchase", "delete", "remove",
        "install", "uninstall", "permission", "account", "security",
        "checkout", "transfer", "submit", "confirm", "revoke",
      )
    return consequentialKeywords.any { haystack.contains(it) }
  }

  private fun mapToolToActionType(rawToolName: String): MotherActionType =
    when (rawToolName) {
      "mother_move_cursor" -> MotherActionType.MOVE_CURSOR
      "mother_hover_element" -> MotherActionType.HOVER_ELEMENT
      "mother_click" -> MotherActionType.CLICK
      "mother_double_click" -> MotherActionType.DOUBLE_CLICK
      "mother_right_click" -> MotherActionType.RIGHT_CLICK
      "mother_drag" -> MotherActionType.DRAG
      "mother_scroll" -> MotherActionType.SCROLL
      "mother_enter_text" -> MotherActionType.ENTER_TEXT
      "mother_read_ui_tree" -> MotherActionType.READ_UI_TREE
      "mother_request_screenshot" -> MotherActionType.REQUEST_SCREENSHOT
      "mother_wait_for_state" -> MotherActionType.WAIT_FOR_STATE
      "mother_pause_interaction" -> MotherActionType.PAUSE_INTERACTION
      "mother_request_approval" -> MotherActionType.REQUEST_APPROVAL
      "mother_acquire_lock" -> MotherActionType.ACQUIRE_LOCK
      "mother_release_lock" -> MotherActionType.RELEASE_LOCK
      else -> MotherActionType.CLICK
    }

  private fun defaultRequestedScopes(presetId: McpPresetId): Set<String> =
    McpPresetScopeCatalog.optionsFor(presetId).filter { it.defaultSelected }.map { it.scopeUri }.toSet()

  private fun currentPacificDayKey(): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("America/Los_Angeles")
    return fmt.format(Date())
  }
}
