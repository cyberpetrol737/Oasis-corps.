package com.example.data.mcp

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.ProviderCredentialVault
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
import com.example.domain.model.McpAuthMethod
import com.example.domain.model.McpConnectionDiagnostic
import com.example.domain.model.McpConnectionState
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpServerDraft
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.McpTransportType
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceToolTrace
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

class McpMothershipManager(
  private val projectRepository: ProjectRepository,
  private val preferencesStorage: PreferencesStorage,
  private val credentialVault: ProviderCredentialVault,
  private val permissionEngine: PermissionAuthorizationEngine,
  private val auditLogger: SecurityAuditLogger = permissionEngine.auditLogger,
  private val toolGateway: ToolExecutionGateway,
  private val protocolClient: McpProtocolClient = McpProtocolClient(),
  private val reconnectBaseDelayMs: Long = 450L,
) {

  val servers: Flow<List<McpServerConfig>> = projectRepository.observeMcpServers()
  val tools: Flow<List<McpDiscoveredTool>> = projectRepository.observeMcpTools()
  val globalSettings: Flow<McpGlobalSettings> = preferencesStorage.mcpSettings

  private val _diagnosticsByServerId =
    MutableStateFlow<Map<String, McpConnectionDiagnostic>>(emptyMap())
  val diagnosticsByServerId: StateFlow<Map<String, McpConnectionDiagnostic>> =
    _diagnosticsByServerId.asStateFlow()

  private val _activeConnectingServerIds = MutableStateFlow<Set<String>>(emptySet())
  val activeConnectingServerIds: StateFlow<Set<String>> =
    _activeConnectingServerIds.asStateFlow()

  private val serverConnectMutexes = ConcurrentHashMap<String, Mutex>()

  private fun mutexFor(serverId: String): Mutex =
    serverConnectMutexes.computeIfAbsent(serverId) { Mutex() }

  suspend fun getGlobalSettings(): McpGlobalSettings =
    runCatching { preferencesStorage.mcpSettings.first() }.getOrDefault(McpGlobalSettings())

  suspend fun saveGlobalSettings(settings: McpGlobalSettings) {
    val sanitized =
      settings.copy(
        defaultTimeoutMs = settings.defaultTimeoutMs.coerceIn(2_000L, 120_000L),
        maxResultCharsForContext = settings.maxResultCharsForContext.coerceIn(1_000, 40_000),
        maxExposedToolsInContext = settings.maxExposedToolsInContext.coerceIn(1, 64),
      )
    preferencesStorage.saveMcpGlobalSettings(sanitized)
  }

  suspend fun syncReadyServerToolsToGateway() {
    val allServers = projectRepository.getMcpServers()
    val allTools = projectRepository.getMcpTools().groupBy { it.serverId }
    allServers.forEach { server ->
      if (server.enabled && server.connectionState == McpConnectionState.READY) {
        registerServerToolsInGateway(server, allTools[server.id].orEmpty())
      } else {
        toolGateway.unregisterToolsByIntegration(server.id)
      }
    }
  }

  suspend fun collectMcpSecretsForRedaction(): List<String> {
    val out = linkedSetOf<String>()
    projectRepository.getMcpServers().forEach { server ->
      if (server.hasCredentials) {
        credentialVault.readApiKey(server.credentialId)?.trim()?.takeIf { it.length >= 6 }?.let {
          out += it
        }
      }
    }
    return out.toList()
  }

  suspend fun addServer(draft: McpServerDraft): Result<McpServerConfig> {
    val validation = validateDraft(draft)
    if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)

    val now = System.currentTimeMillis()
    val serverId = "mcp_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    val credId = credentialIdFor(serverId)
    val secretTrimmed = draft.credentialSecret.trim()
    var hasCredentials = false
    var maskedCred: String? = null
    if (secretTrimmed.isNotEmpty()) {
      val saved = credentialVault.saveApiKey(credId, secretTrimmed)
      if (saved.isFailure) {
        return Result.failure(saved.exceptionOrNull() ?: IllegalStateException("Vault error."))
      }
      hasCredentials = true
      maskedCred = saved.getOrNull()
    }

    val headersMap = McpSecurityValidator.parseAndSanitizeCustomHeaders(draft.customHeadersText).getOrThrow()
    val cleanEndpoint =
      if (draft.transportType == McpTransportType.STDIO_HOST_BRIDGE) {
        ""
      } else {
        draft.endpointUrl.trim().trimEnd('/').ifEmpty { draft.endpointUrl.trim() }
      }

    val settings = getGlobalSettings()
    val normalizedPolicy = draft.defaultPermissionPolicy
    val initialState =
      if (!draft.enabled) McpConnectionState.DISABLED
      else McpConnectionState.DISCONNECTED

    val config =
      McpServerConfig(
        id = serverId,
        name = draft.name.trim(),
        description = draft.description.trim(),
        transportType = draft.transportType,
        endpointUrl = cleanEndpoint,
        allowInsecureHttp = draft.allowInsecureHttp,
        stdioCommand = draft.stdioCommand.trim(),
        stdioArgs = draft.stdioArgs.trim(),
        authMethod = draft.authMethod,
        authHeaderName = draft.authHeaderName.trim().ifEmpty { defaultHeaderForAuth(draft.authMethod) },
        credentialId = credId,
        hasCredentials = hasCredentials,
        maskedCredential = maskedCred,
        customHeadersJson = JSONObject(headersMap).toString(),
        timeoutMs = draft.timeoutMs.coerceIn(2_000L, 120_000L),
        enabled = draft.enabled,
        projectScopeId = draft.projectScopeId?.takeIf { it.isNotBlank() },
        defaultPermissionPolicy = normalizedPolicy,
        connectionState = initialState,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )

    projectRepository.saveMcpServer(config)
    syncServerPermissionGrant(config)

    if (hasCredentials) {
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
        label = "MCP · ${config.name}",
        categoryLabel = "MCP Server Credential",
        projectId = config.projectScopeId,
      )
    }

    val extraNote =
      if (!draft.transportType.isSupportedOnAndroidDeployment) {
        "Configured with unsupported Android STDIO transport (requires HTTP bridge)."
      } else if (draft.allowInsecureHttp && !settings.allowInsecureLocalDevHttp) {
        "HTTP plain-text transport enabled by user."
      } else ""
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = config.projectScopeId,
      integrationId = config.id,
      summary = "Configured MCP server '${config.name}' (${config.transportType.label})",
      details = extraNote,
    )

    return Result.success(config)
  }

  suspend fun updateServer(serverId: String, draft: McpServerDraft): Result<McpServerConfig> {
    val existing =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    val validation = validateDraft(draft, existingHasCredentials = existing.hasCredentials)
    if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)

    val now = System.currentTimeMillis()
    var hasCreds = existing.hasCredentials
    var maskedCred = existing.maskedCredential
    val newSecret = draft.credentialSecret.trim()

    if (draft.clearStoredCredential) {
      credentialVault.deleteApiKey(existing.credentialId)
      hasCreds = false
      maskedCred = null
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        label = "MCP · ${existing.name}",
        categoryLabel = "MCP Server Credential",
        projectId = existing.projectScopeId,
      )
    } else if (newSecret.isNotEmpty()) {
      val saved = credentialVault.saveApiKey(existing.credentialId, newSecret)
      if (saved.isFailure) {
        return Result.failure(saved.exceptionOrNull() ?: IllegalStateException("Vault save failed."))
      }
      hasCreds = true
      maskedCred = saved.getOrNull()
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_UPDATED,
        label = "MCP · ${draft.name.trim()}",
        categoryLabel = "MCP Server Credential",
        projectId = draft.projectScopeId,
      )
    }

    val headersMap = McpSecurityValidator.parseAndSanitizeCustomHeaders(draft.customHeadersText).getOrThrow()
    val cleanEndpoint =
      if (draft.transportType == McpTransportType.STDIO_HOST_BRIDGE) ""
      else draft.endpointUrl.trim().trimEnd('/').ifEmpty { draft.endpointUrl.trim() }

    val wasEnabled = existing.enabled
    val endpointChanged =
      existing.endpointUrl != cleanEndpoint || existing.transportType != draft.transportType

    val nextState =
      when {
        !draft.enabled -> McpConnectionState.DISABLED
        !wasEnabled || endpointChanged -> McpConnectionState.DISCONNECTED
        else -> existing.connectionState
      }

    if (!draft.enabled || endpointChanged) {
      if (!existing.sessionId.isNullOrBlank()) {
        val secret = credentialVault.readApiKey(existing.credentialId)
        protocolClient.closeSession(
          server = existing,
          secretCredential = secret,
          sessionId = existing.sessionId,
          allowGlobalLocalDevHttp = getGlobalSettings().allowInsecureLocalDevHttp,
        )
      }
      toolGateway.unregisterToolsByIntegration(existing.id)
    }

    val updated =
      existing.copy(
        name = draft.name.trim(),
        description = draft.description.trim(),
        transportType = draft.transportType,
        endpointUrl = cleanEndpoint,
        allowInsecureHttp = draft.allowInsecureHttp,
        stdioCommand = draft.stdioCommand.trim(),
        stdioArgs = draft.stdioArgs.trim(),
        authMethod = draft.authMethod,
        authHeaderName = draft.authHeaderName.trim().ifEmpty { defaultHeaderForAuth(draft.authMethod) },
        hasCredentials = hasCreds,
        maskedCredential = maskedCred,
        customHeadersJson = JSONObject(headersMap).toString(),
        timeoutMs = draft.timeoutMs.coerceIn(2_000L, 120_000L),
        enabled = draft.enabled,
        projectScopeId = draft.projectScopeId?.takeIf { it.isNotBlank() },
        defaultPermissionPolicy = draft.defaultPermissionPolicy,
        connectionState = nextState,
        sessionId = if (!draft.enabled || endpointChanged) null else existing.sessionId,
        reconnectAttempts = 0,
        updatedAtEpochMs = now,
      )

    projectRepository.saveMcpServer(updated)
    syncServerPermissionGrant(updated)
    if (updated.enabled && updated.connectionState == McpConnectionState.READY) {
      registerServerToolsInGateway(updated, projectRepository.getMcpToolsForServer(updated.id))
    } else {
      toolGateway.unregisterToolsByIntegration(updated.id)
    }

    return Result.success(updated)
  }

  suspend fun testDraftConnection(draft: McpServerDraft): McpConnectionDiagnostic {
    val now = System.currentTimeMillis()
    val name = draft.name.trim().ifBlank { "Draft MCP Server" }
    val check = validateDraft(draft, allowEmptyNameForTest = true)
    if (check.isFailure) {
      return McpConnectionDiagnostic(
        serverId = "draft",
        serverName = name,
        timestampEpochMs = now,
        success = false,
        transportType = draft.transportType,
        resolvedEndpoint = draft.endpointUrl.trim(),
        errorSummary = check.exceptionOrNull()?.message ?: "Invalid server configuration.",
      )
    }

    if (!draft.transportType.isSupportedOnAndroidDeployment) {
      return McpConnectionDiagnostic(
        serverId = "draft",
        serverName = name,
        timestampEpochMs = now,
        success = false,
        transportType = draft.transportType,
        resolvedEndpoint = "${draft.stdioCommand} ${draft.stdioArgs}".trim(),
        errorSummary =
          McpSecurityValidator.validateTransportDeploymentSupport(draft.transportType).exceptionOrNull()?.message,
      )
    }

    val headersMap =
      McpSecurityValidator.parseAndSanitizeCustomHeaders(draft.customHeadersText).getOrDefault(emptyMap())
    val settings = getGlobalSettings()
    val tempServer =
      McpServerConfig(
        id = "draft_probe",
        name = name,
        description = draft.description.trim(),
        transportType = draft.transportType,
        endpointUrl = draft.endpointUrl.trim().trimEnd('/').ifEmpty { draft.endpointUrl.trim() },
        allowInsecureHttp = draft.allowInsecureHttp,
        authMethod = draft.authMethod,
        authHeaderName = draft.authHeaderName.trim().ifEmpty { defaultHeaderForAuth(draft.authMethod) },
        credentialId = "draft_cred",
        customHeadersJson = JSONObject(headersMap).toString(),
        timeoutMs = draft.timeoutMs.coerceIn(2_000L, 120_000L),
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    val secret = draft.credentialSecret.trim().takeIf { it.isNotEmpty() }
    val initRes =
      protocolClient.initializeSession(
        server = tempServer,
        secretCredential = secret,
        allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
        knownSecrets = listOfNotNull(secret),
      )

    if (!initRes.success) {
      return McpConnectionDiagnostic(
        serverId = "draft",
        serverName = name,
        timestampEpochMs = System.currentTimeMillis(),
        success = false,
        transportType = draft.transportType,
        resolvedEndpoint = tempServer.endpointUrl,
        httpStatusCode = initRes.httpStatusCode,
        latencyMs = initRes.latencyMs,
        warnings = initRes.warnings,
        errorSummary = initRes.errorMessage,
      )
    }

    val toolsRes =
      if (initRes.supportsTools) {
        protocolClient.discoverTools(
          server = tempServer,
          secretCredential = secret,
          sessionId = initRes.sessionId,
          protocolVersion = initRes.negotiatedProtocolVersion,
          allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
          knownSecrets = listOfNotNull(secret),
        )
      } else {
        McpToolDiscoveryResult(success = true, tools = emptyList())
      }

    protocolClient.closeSession(
      server = tempServer,
      secretCredential = secret,
      sessionId = initRes.sessionId,
      allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
    )

    val warnings = initRes.warnings.toMutableList()
    if (!toolsRes.success && !toolsRes.errorMessage.isNullOrBlank()) {
      warnings += "Tool discovery notice: ${toolsRes.errorMessage}"
    }

    return McpConnectionDiagnostic(
      serverId = "draft",
      serverName = name,
      timestampEpochMs = System.currentTimeMillis(),
      success = true,
      transportType = draft.transportType,
      resolvedEndpoint = tempServer.endpointUrl,
      negotiatedProtocolVersion = initRes.negotiatedProtocolVersion,
      httpStatusCode = initRes.httpStatusCode,
      latencyMs = initRes.latencyMs,
      discoveredToolCount = toolsRes.tools.size,
      capabilitiesSummary =
        buildList {
          if (initRes.supportsTools) add("tools")
          if (initRes.supportsResources) add("resources")
          if (initRes.supportsPrompts) add("prompts")
          if (initRes.supportsListChanged) add("listChanged")
        }.joinToString(", ").ifBlank { "basic" },
      warnings = warnings,
    )
  }

  suspend fun connectServer(serverId: String): Result<McpConnectionDiagnostic> {
    val mutex = mutexFor(serverId)
    if (!mutex.tryLock()) {
      return Result.failure(
        IllegalStateException("Connection attempt is already in progress for this MCP server.")
      )
    }

    _activeConnectingServerIds.update { it + serverId }
    try {
      return performConnectLocked(serverId)
    } finally {
      _activeConnectingServerIds.update { it - serverId }
      mutex.unlock()
    }
  }

  suspend fun manualRetryServer(serverId: String): Result<McpConnectionDiagnostic> {
    val existing =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    projectRepository.saveMcpServer(
      existing.copy(reconnectAttempts = 0, updatedAtEpochMs = System.currentTimeMillis())
    )
    return connectServer(serverId)
  }

  suspend fun reconnectWithBoundedBackoff(serverId: String): Result<McpConnectionDiagnostic> {
    val initial =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    if (!initial.enabled) {
      return Result.failure(IllegalStateException("MCP server '${initial.name}' is disabled."))
    }

    var attemptsUsed = initial.reconnectAttempts
    var lastResult: Result<McpConnectionDiagnostic> =
      Result.failure(IllegalStateException("Maximum reconnect attempts ($MAX_RECONNECT_ATTEMPTS) reached."))

    while (attemptsUsed < MAX_RECONNECT_ATTEMPTS) {
      val current = projectRepository.getMcpServerById(serverId) ?: break
      if (!current.enabled || current.connectionState == McpConnectionState.DISABLED) {
        return Result.failure(IllegalStateException("Server disabled during reconnect backoff."))
      }
      if (attemptsUsed > 0) {
        val delayMs = (reconnectBaseDelayMs * (1L shl (attemptsUsed - 1))).coerceAtMost(4_000L)
        delay(delayMs)
      }
      attemptsUsed++
      val attemptRes = connectServer(serverId)
      if (attemptRes.isSuccess) {
        return attemptRes
      }
      lastResult = attemptRes
      projectRepository.getMcpServerById(serverId)?.let { afterFail ->
        projectRepository.saveMcpServer(
          afterFail.copy(
            reconnectAttempts = attemptsUsed,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        )
      }
    }

    return lastResult
  }

  suspend fun disconnectServer(serverId: String): Result<Unit> {
    val mutex = mutexFor(serverId)
    mutex.lock()
    try {
      val server =
        projectRepository.getMcpServerById(serverId)
          ?: return Result.failure(IllegalArgumentException("MCP server not found."))
      val settings = getGlobalSettings()
      val secret = credentialVault.readApiKey(server.credentialId)
      protocolClient.closeSession(
        server = server,
        secretCredential = secret,
        sessionId = server.sessionId,
        allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
      )
      toolGateway.unregisterToolsByIntegration(server.id)
      val nextState =
        if (server.enabled) McpConnectionState.DISCONNECTED
        else McpConnectionState.DISABLED
      projectRepository.saveMcpServer(
        server.copy(
          connectionState = nextState,
          sessionId = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "Disconnected MCP server '${server.name}'",
      )
      return Result.success(Unit)
    } finally {
      mutex.unlock()
    }
  }

  suspend fun setServerEnabled(serverId: String, enabled: Boolean): Result<Unit> {
    val server =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    if (!enabled) {
      val secret = credentialVault.readApiKey(server.credentialId)
      protocolClient.closeSession(
        server = server,
        secretCredential = secret,
        sessionId = server.sessionId,
        allowGlobalLocalDevHttp = getGlobalSettings().allowInsecureLocalDevHttp,
      )
      toolGateway.unregisterToolsByIntegration(server.id)
      projectRepository.saveMcpServer(
        server.copy(
          enabled = false,
          connectionState = McpConnectionState.DISABLED,
          sessionId = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "Disabled MCP server '${server.name}'",
      )
    } else {
      projectRepository.saveMcpServer(
        server.copy(
          enabled = true,
          connectionState = McpConnectionState.DISCONNECTED,
          reconnectAttempts = 0,
          lastErrorMessage = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
    }
    return Result.success(Unit)
  }

  suspend fun removeServer(serverId: String): Result<Unit> {
    val server =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))

    val secret = credentialVault.readApiKey(server.credentialId)
    protocolClient.closeSession(
      server = server,
      secretCredential = secret,
      sessionId = server.sessionId,
      allowGlobalLocalDevHttp = getGlobalSettings().allowInsecureLocalDevHttp,
    )
    toolGateway.unregisterToolsByIntegration(server.id)
    revokeAllGrantsForIntegration(server.id)
    if (server.hasCredentials) {
      credentialVault.deleteApiKey(server.credentialId)
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        label = "MCP · ${server.name}",
        categoryLabel = "MCP Server Credential",
        projectId = server.projectScopeId,
      )
    }
    projectRepository.deleteMcpServerById(server.id)
    _diagnosticsByServerId.update { it - server.id }

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = server.projectScopeId,
      integrationId = server.id,
      summary = "Removed MCP server '${server.name}'",
    )
    return Result.success(Unit)
  }

  suspend fun refreshServerTools(serverId: String): Result<List<McpDiscoveredTool>> {
    val server =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    if (!server.enabled) {
      return Result.failure(IllegalStateException("MCP server is disabled."))
    }
    if (!server.transportType.isSupportedOnAndroidDeployment) {
      return Result.failure(
        McpSecurityValidator.validateTransportDeploymentSupport(server.transportType).exceptionOrNull()!!
      )
    }
    val settings = getGlobalSettings()
    val secret = credentialVault.readApiKey(server.credentialId)
    val allSecrets = collectMcpSecretsForRedaction()

    projectRepository.saveMcpServer(
      server.copy(connectionState = McpConnectionState.DISCOVERING_TOOLS, updatedAtEpochMs = System.currentTimeMillis())
    )

    val existingPolicies =
      projectRepository.getMcpToolsForServer(server.id).associate { it.rawToolName to it.permissionPolicy }
    val res =
      protocolClient.discoverTools(
        server = server,
        secretCredential = secret,
        sessionId = server.sessionId,
        protocolVersion = server.negotiatedProtocolVersion,
        allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
        existingPoliciesByToolName = existingPolicies,
        knownSecrets = allSecrets,
      )

    if (!res.success) {
      val failedServer =
        server.copy(
          connectionState = McpConnectionState.ERROR,
          lastErrorMessage = res.errorMessage ?: "Tool discovery failed.",
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpServer(failedServer)
      toolGateway.unregisterToolsByIntegration(server.id)
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_FAILED,
        outcome = AuditOutcome.FAILED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "Tool discovery failed on '${server.name}'",
        details = res.errorMessage.orEmpty(),
      )
      return Result.failure(IllegalStateException(res.errorMessage ?: "Tool discovery failed."))
    }

    projectRepository.replaceMcpToolsForServer(server.id, res.tools)
    val readyServer =
      server.copy(
        connectionState = McpConnectionState.READY,
        lastErrorMessage = null,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpServer(readyServer)
    registerServerToolsInGateway(readyServer, res.tools)

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_COMPLETED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = server.projectScopeId,
      integrationId = server.id,
      summary = "Discovered ${res.tools.size} tool(s) from MCP server '${server.name}'",
    )
    return Result.success(res.tools)
  }

  suspend fun setServerDefaultPolicy(
    serverId: String,
    policy: McpToolPermissionPolicy,
  ): Result<McpServerConfig> {
    val server =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))
    val normalized =
      if (policy == McpToolPermissionPolicy.INHERIT_SERVER) McpToolPermissionPolicy.DENY
      else policy
    val updated =
      server.copy(
        defaultPermissionPolicy = normalized,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpServer(updated)
    syncServerPermissionGrant(updated)
    if (updated.enabled && updated.connectionState == McpConnectionState.READY) {
      registerServerToolsInGateway(updated, projectRepository.getMcpToolsForServer(updated.id))
    }
    return Result.success(updated)
  }

  suspend fun setToolPermissionPolicy(
    stableToolId: String,
    policy: McpToolPermissionPolicy,
  ): Result<McpDiscoveredTool> {
    val existing =
      projectRepository.getMcpToolByStableId(stableToolId)
        ?: return Result.failure(IllegalArgumentException("MCP tool not found."))
    val updated = existing.copy(permissionPolicy = policy)
    projectRepository.saveMcpTool(updated)

    val server = projectRepository.getMcpServerById(existing.serverId)
    if (server != null && server.enabled && server.connectionState == McpConnectionState.READY) {
      registerServerToolsInGateway(server, projectRepository.getMcpToolsForServer(server.id))
    }

    auditLogger.logEvent(
      eventType =
        if (policy == McpToolPermissionPolicy.DENY) SecurityAuditEventType.PERMISSION_REVOKED
        else SecurityAuditEventType.PERMISSION_GRANTED,
      outcome =
        if (policy == McpToolPermissionPolicy.DENY) AuditOutcome.DENIED
        else AuditOutcome.ALLOWED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = server?.projectScopeId,
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      integrationId = existing.serverId,
      toolName = existing.stableId,
      summary = "Set policy ${policy.label} for MCP tool '${existing.rawToolName}' (${existing.serverName})",
    )
    return Result.success(updated)
  }

  private suspend fun performConnectLocked(serverId: String): Result<McpConnectionDiagnostic> {
    val server =
      projectRepository.getMcpServerById(serverId)
        ?: return Result.failure(IllegalArgumentException("MCP server not found."))

    if (!server.enabled) {
      val disabled = server.copy(connectionState = McpConnectionState.DISABLED, updatedAtEpochMs = System.currentTimeMillis())
      projectRepository.saveMcpServer(disabled)
      toolGateway.unregisterToolsByIntegration(server.id)
      return Result.failure(IllegalStateException("MCP server '${server.name}' is disabled."))
    }

    val settings = getGlobalSettings()
    val allSecrets = collectMcpSecretsForRedaction()

    if (!server.transportType.isSupportedOnAndroidDeployment) {
      val reason =
        McpSecurityValidator.validateTransportDeploymentSupport(server.transportType).exceptionOrNull()?.message
          ?: "Transport unsupported on Android deployment."
      val errServer =
        server.copy(
          connectionState = McpConnectionState.ERROR,
          lastErrorMessage = reason,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpServer(errServer)
      toolGateway.unregisterToolsByIntegration(server.id)
      val diag =
        McpConnectionDiagnostic(
          serverId = server.id,
          serverName = server.name,
          timestampEpochMs = System.currentTimeMillis(),
          success = false,
          transportType = server.transportType,
          resolvedEndpoint = "${server.stdioCommand} ${server.stdioArgs}".trim(),
          errorSummary = reason,
        )
      _diagnosticsByServerId.update { it + (server.id to diag) }
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_FAILED,
        outcome = AuditOutcome.BLOCKED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "Blocked unsupported STDIO connection on '${server.name}'",
        details = reason,
      )
      return Result.failure(IllegalStateException(reason))
    }

    val connectingServer =
      server.copy(
        connectionState = McpConnectionState.CONNECTING,
        lastErrorMessage = null,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpServer(connectingServer)

    val secret = credentialVault.readApiKey(server.credentialId)
    val initRes =
      protocolClient.initializeSession(
        server = connectingServer,
        secretCredential = secret,
        allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
        knownSecrets = allSecrets,
      )

    if (!initRes.success) {
      val errMsg = initRes.errorMessage ?: "MCP handshake failed."
      val errServer =
        connectingServer.copy(
          connectionState = McpConnectionState.ERROR,
          lastErrorMessage = errMsg,
          lastLatencyMs = initRes.latencyMs.takeIf { it > 0L },
          reconnectAttempts = connectingServer.reconnectAttempts + 1,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpServer(errServer)
      toolGateway.unregisterToolsByIntegration(server.id)
      val diag =
        McpConnectionDiagnostic(
          serverId = server.id,
          serverName = server.name,
          timestampEpochMs = System.currentTimeMillis(),
          success = false,
          transportType = server.transportType,
          resolvedEndpoint = server.endpointUrl,
          httpStatusCode = initRes.httpStatusCode,
          latencyMs = initRes.latencyMs,
          warnings = initRes.warnings,
          errorSummary = errMsg,
        )
      _diagnosticsByServerId.update { it + (server.id to diag) }
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.FAILED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "Failed connecting MCP server '${server.name}'",
        details = errMsg,
        knownSecrets = allSecrets,
      )
      return Result.failure(IllegalStateException(errMsg))
    }

    val connectedServer =
      connectingServer.copy(
        connectionState = McpConnectionState.DISCOVERING_TOOLS,
        sessionId = initRes.sessionId,
        negotiatedProtocolVersion = initRes.negotiatedProtocolVersion,
        serverTitle = initRes.serverTitle,
        serverVersion = initRes.serverVersion,
        serverCapabilitiesJson = initRes.capabilitiesJson,
        supportsTools = initRes.supportsTools,
        supportsResources = initRes.supportsResources,
        supportsPrompts = initRes.supportsPrompts,
        supportsListChanged = initRes.supportsListChanged,
        lastLatencyMs = initRes.latencyMs,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMcpServer(connectedServer)

    val existingPolicies =
      projectRepository.getMcpToolsForServer(server.id).associate { it.rawToolName to it.permissionPolicy }
    val discoveredRes =
      if (initRes.supportsTools) {
        protocolClient.discoverTools(
          server = connectedServer,
          secretCredential = secret,
          sessionId = initRes.sessionId,
          protocolVersion = initRes.negotiatedProtocolVersion,
          allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
          existingPoliciesByToolName = existingPolicies,
          knownSecrets = allSecrets,
        )
      } else {
        McpToolDiscoveryResult(success = true, tools = emptyList())
      }

    if (!discoveredRes.success) {
      val errMsg = discoveredRes.errorMessage ?: "MCP tool discovery failed."
      val errServer =
        connectedServer.copy(
          connectionState = McpConnectionState.ERROR,
          lastErrorMessage = errMsg,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveMcpServer(errServer)
      toolGateway.unregisterToolsByIntegration(server.id)
      val diag =
        McpConnectionDiagnostic(
          serverId = server.id,
          serverName = server.name,
          timestampEpochMs = System.currentTimeMillis(),
          success = false,
          transportType = server.transportType,
          resolvedEndpoint = server.endpointUrl,
          negotiatedProtocolVersion = initRes.negotiatedProtocolVersion,
          httpStatusCode = initRes.httpStatusCode,
          latencyMs = initRes.latencyMs,
          warnings = initRes.warnings,
          errorSummary = errMsg,
        )
      _diagnosticsByServerId.update { it + (server.id to diag) }
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_FAILED,
        outcome = AuditOutcome.FAILED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = server.projectScopeId,
        integrationId = server.id,
        summary = "MCP connected to '${server.name}' but tools/list failed",
        details = errMsg,
        knownSecrets = allSecrets,
      )
      return Result.failure(IllegalStateException(errMsg))
    }

    val now = System.currentTimeMillis()
    val readyServer =
      connectedServer.copy(
        connectionState = McpConnectionState.READY,
        lastConnectedAtEpochMs = now,
        lastErrorMessage = null,
        reconnectAttempts = 0,
        updatedAtEpochMs = now,
      )
    projectRepository.saveMcpServer(readyServer)
    projectRepository.replaceMcpToolsForServer(readyServer.id, discoveredRes.tools)
    registerServerToolsInGateway(readyServer, discoveredRes.tools)

    val capsSummary =
      buildList {
        if (initRes.supportsTools) add("tools")
        if (initRes.supportsResources) add("resources")
        if (initRes.supportsPrompts) add("prompts")
        if (initRes.supportsListChanged) add("listChanged")
      }.joinToString(", ").ifBlank { "basic" }

    val diag =
      McpConnectionDiagnostic(
        serverId = readyServer.id,
        serverName = readyServer.name,
        timestampEpochMs = now,
        success = true,
        transportType = readyServer.transportType,
        resolvedEndpoint = readyServer.endpointUrl,
        negotiatedProtocolVersion = readyServer.negotiatedProtocolVersion,
        httpStatusCode = initRes.httpStatusCode,
        latencyMs = initRes.latencyMs,
        discoveredToolCount = discoveredRes.tools.size,
        capabilitiesSummary = capsSummary,
        warnings = initRes.warnings,
      )
    _diagnosticsByServerId.update { it + (readyServer.id to diag) }

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = readyServer.projectScopeId,
      integrationId = readyServer.id,
      summary =
        "Connected MCP '${readyServer.name}' (${readyServer.negotiatedProtocolVersion ?: "unknown"}) · ${discoveredRes.tools.size} tool(s)",
      details = "Capabilities: $capsSummary",
    )

    return Result.success(diag)
  }

  private fun registerServerToolsInGateway(
    server: McpServerConfig,
    tools: List<McpDiscoveredTool>,
  ) {
    toolGateway.unregisterToolsByIntegration(server.id)
    if (!server.enabled || server.connectionState != McpConnectionState.READY) return

    tools
      .filter { it.available && it.schemaValid }
      .forEach { tool ->
        val stableId = tool.stableId
        toolGateway.registerTool(
          RegisteredToolDefinition(
            name = stableId,
            requiredCapability = OasisCapability.ACCESS_MCP_TOOLS,
            isSensitive = tool.mayModifyExternalData,
            timeoutMs = server.timeoutMs.coerceIn(2_000L, 120_000L),
            integrationId = server.id,
            integrationName = server.name,
            toolDescription = "[MCP: ${server.name}] ${tool.description}",
            parametersJsonSchema = tool.inputSchemaJson,
            rawInputSchemaJson = tool.inputSchemaJson,
            mayModifyExternalData = tool.mayModifyExternalData,
            projectScopeId = server.projectScopeId,
            toolPolicyOverride = tool.permissionPolicy,
            effectiveServerPolicy = server.defaultPermissionPolicy,
            isMcpTool = true,
            handler =
              object : ToolHandler {
                override suspend fun execute(
                  call: ProviderToolCallRequest,
                  args: JSONObject,
                  context: ToolExecutionContext,
                ): GatewayToolResult {
                  val now = System.currentTimeMillis()
                  val liveServer = projectRepository.getMcpServerById(tool.serverId)
                  if (liveServer == null || !liveServer.enabled || liveServer.connectionState != McpConnectionState.READY) {
                    val reason = "MCP server '${tool.serverName}' is not connected or enabled."
                    return GatewayToolResult(
                      trace =
                        WorkspaceToolTrace(
                          id = UUID.randomUUID().toString(),
                          toolName = call.name,
                          argumentsSummary = ToolExecutionGateway.summarizeArgs(call.argumentsJson),
                          outcome = ToolExecutionOutcome.FAILED,
                          summary = reason,
                          timestampEpochMs = now,
                        ),
                      resultJson = JSONObject().put("error", reason).toString(),
                    )
                  }

                  val settings = getGlobalSettings()
                  val secret = credentialVault.readApiKey(liveServer.credentialId)
                  val allSecrets =
                    (context.knownSecrets.toList() + collectMcpSecretsForRedaction()).distinct()
                  val callRes =
                    protocolClient.callTool(
                      server = liveServer,
                      secretCredential = secret,
                      sessionId = liveServer.sessionId,
                      protocolVersion = liveServer.negotiatedProtocolVersion,
                      rawToolName = tool.rawToolName,
                      argumentsObj = args,
                      maxResultChars = settings.maxResultCharsForContext,
                      allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
                      knownSecrets = allSecrets,
                    )

                  if (!callRes.success || callRes.normalizedOutput == null) {
                    val err = SensitiveDataRedactor.redact(
                      callRes.errorMessage ?: "MCP tool call failed.",
                      allSecrets,
                    )
                    return GatewayToolResult(
                      trace =
                        WorkspaceToolTrace(
                          id = UUID.randomUUID().toString(),
                          toolName = call.name,
                          argumentsSummary = ToolExecutionGateway.summarizeArgs(call.argumentsJson),
                          outcome = ToolExecutionOutcome.FAILED,
                          summary = err,
                          timestampEpochMs = System.currentTimeMillis(),
                        ),
                      resultJson = JSONObject().put("error", err).toString(),
                    )
                  }

                  val normalized = callRes.normalizedOutput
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
              },
          )
        )
      }
  }

  private suspend fun syncServerPermissionGrant(server: McpServerConfig) {
    permissionEngine
      .getGrants()
      .filter {
        it.scopeIntegrationId == server.id &&
          it.scopeProjectId == server.projectScopeId &&
          it.principalType == CallerPrincipalType.AI_MODEL &&
          it.capability == OasisCapability.ACCESS_MCP_TOOLS
      }
      .forEach { permissionEngine.revokePermission(it.id) }
    when (server.defaultPermissionPolicy) {
      McpToolPermissionPolicy.ALLOW -> {
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.AI_MODEL,
          principalId = "*",
          capability = OasisCapability.ACCESS_MCP_TOOLS,
          scopeProjectId = server.projectScopeId,
          scopeIntegrationId = server.id,
          level = PermissionDecisionLevel.ALLOW,
          note = "MCP server policy for ${server.name}",
        )
      }
      McpToolPermissionPolicy.ASK_EVERY_TIME -> {
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.AI_MODEL,
          principalId = "*",
          capability = OasisCapability.ACCESS_MCP_TOOLS,
          scopeProjectId = server.projectScopeId,
          scopeIntegrationId = server.id,
          level = PermissionDecisionLevel.ASK_EVERY_TIME,
          note = "MCP server policy for ${server.name}",
        )
      }
      McpToolPermissionPolicy.DENY,
      McpToolPermissionPolicy.INHERIT_SERVER -> {
        // Default matrix for AI_MODEL + ACCESS_MCP_TOOLS is already DENY (Prompt 16 governance).
      }
    }
  }

  private suspend fun revokeAllGrantsForIntegration(integrationId: String) {
    permissionEngine
      .getGrants()
      .filter { it.scopeIntegrationId == integrationId }
      .forEach { permissionEngine.revokePermission(it.id) }
  }

  private suspend fun validateDraft(
    draft: McpServerDraft,
    allowEmptyNameForTest: Boolean = false,
    existingHasCredentials: Boolean = false,
  ): Result<Unit> {
    if (!allowEmptyNameForTest && draft.name.trim().isEmpty()) {
      return Result.failure(IllegalArgumentException("MCP server name is required."))
    }

    if (draft.transportType == McpTransportType.STDIO_HOST_BRIDGE) {
      val stdioCheck = McpSecurityValidator.validateStdioDraft(draft.stdioCommand, draft.stdioArgs)
      if (stdioCheck.isFailure) return stdioCheck
    } else {
      val settings = getGlobalSettings()
      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = draft.endpointUrl,
          allowInsecureHttp = draft.allowInsecureHttp,
          allowGlobalLocalDevHttp = settings.allowInsecureLocalDevHttp,
        )
      if (!endpointCheck.isValid) {
        return Result.failure(
          IllegalArgumentException(endpointCheck.errorMessage ?: "Invalid MCP endpoint URL.")
        )
      }
    }

    val headersCheck = McpSecurityValidator.parseAndSanitizeCustomHeaders(draft.customHeadersText)
    if (headersCheck.isFailure) return Result.failure(headersCheck.exceptionOrNull()!!)

    if (draft.authMethod == McpAuthMethod.BEARER_TOKEN || draft.authMethod == McpAuthMethod.API_KEY_HEADER) {
      val willHaveSecret =
        draft.credentialSecret.trim().isNotEmpty() || (existingHasCredentials && !draft.clearStoredCredential)
      if (!willHaveSecret) {
        return Result.failure(
          IllegalArgumentException("${draft.authMethod.label} authentication requires a credential token.")
        )
      }
    }

    return Result.success(Unit)
  }

  private fun defaultHeaderForAuth(authMethod: McpAuthMethod): String =
    when (authMethod) {
      McpAuthMethod.API_KEY_HEADER -> "X-API-Key"
      else -> "Authorization"
    }

  companion object {
    const val MAX_RECONNECT_ATTEMPTS = 3

    fun credentialIdFor(serverId: String): String = "mcp_cred_$serverId"
  }
}
