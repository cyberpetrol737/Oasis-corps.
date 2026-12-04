package com.example.domain.model

enum class McpTransportType(
  val label: String,
  val isSupportedOnAndroidDeployment: Boolean,
  val supportSummary: String,
) {
  STREAMABLE_HTTP(
    label = "Streamable HTTP",
    isSupportedOnAndroidDeployment = true,
    supportSummary = "Supported: single-endpoint JSON-RPC 2.0 + SSE (MCP 2025-03-26 / 2025-06-18).",
  ),
  LEGACY_HTTP_SSE(
    label = "HTTP + SSE (Legacy)",
    isSupportedOnAndroidDeployment = true,
    supportSummary = "Supported fallback for MCP 2024-11-05 HTTP+SSE endpoints.",
  ),
  STDIO_HOST_BRIDGE(
    label = "STDIO (Local Process)",
    isSupportedOnAndroidDeployment = false,
    supportSummary =
      "Unsupported directly on Android sandbox: local shell spawning is blocked. Host via a remote or loopback Streamable HTTP bridge instead.",
  );

  companion object {
    fun fromStorageKey(raw: String?): McpTransportType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: STREAMABLE_HTTP
  }
}

enum class McpAuthMethod(val label: String) {
  NONE("None"),
  BEARER_TOKEN("Bearer Token"),
  API_KEY_HEADER("API Key Header"),
  CUSTOM_HEADERS("Custom Headers");

  companion object {
    fun fromStorageKey(raw: String?): McpAuthMethod =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
  }
}

enum class McpConnectionState(
  val label: String,
  val isOperational: Boolean,
) {
  NOT_CONFIGURED("Not Configured", false),
  DISCONNECTED("Disconnected", false),
  CONNECTING("Connecting", false),
  CONNECTED("Connected", false),
  DISCOVERING_TOOLS("Discovering Tools", false),
  READY("Ready", true),
  ERROR("Error", false),
  DISABLED("Disabled", false);

  companion object {
    fun fromStorageKey(raw: String?): McpConnectionState =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DISCONNECTED
  }
}

enum class McpToolPermissionPolicy(val label: String) {
  INHERIT_SERVER("Inherit Server"),
  ALLOW("Allow"),
  ASK_EVERY_TIME("Ask Every Time"),
  DENY("Deny");

  companion object {
    fun fromStorageKey(raw: String?): McpToolPermissionPolicy =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DENY
  }
}

object McpIdentifiers {
  fun sanitizeSegment(raw: String, maxLen: Int): String =
    raw
      .lowercase()
      .replace(Regex("[^a-z0-9_]+"), "_")
      .trim('_')
      .ifBlank { "item" }
      .take(maxLen)

  fun stableToolId(serverId: String, rawToolName: String): String {
    val srvPart = sanitizeSegment(serverId.replace("-", ""), 10)
    val toolPart = sanitizeSegment(rawToolName, 44)
    return "mcp__${srvPart}__${toolPart}".take(64)
  }
}

data class McpServerDraft(
  val name: String = "",
  val description: String = "",
  val transportType: McpTransportType = McpTransportType.STREAMABLE_HTTP,
  val endpointUrl: String = "",
  val allowInsecureHttp: Boolean = false,
  val stdioCommand: String = "",
  val stdioArgs: String = "",
  val authMethod: McpAuthMethod = McpAuthMethod.NONE,
  val authHeaderName: String = "Authorization",
  val credentialSecret: String = "",
  val clearStoredCredential: Boolean = false,
  val customHeadersText: String = "",
  val timeoutMs: Long = 20_000L,
  val enabled: Boolean = true,
  val projectScopeId: String? = null,
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.DENY,
)

data class McpServerConfig(
  val id: String,
  val name: String,
  val description: String = "",
  val transportType: McpTransportType = McpTransportType.STREAMABLE_HTTP,
  val endpointUrl: String = "",
  val allowInsecureHttp: Boolean = false,
  val stdioCommand: String = "",
  val stdioArgs: String = "",
  val authMethod: McpAuthMethod = McpAuthMethod.NONE,
  val authHeaderName: String = "Authorization",
  val credentialId: String,
  val hasCredentials: Boolean = false,
  val maskedCredential: String? = null,
  val customHeadersJson: String = "{}",
  val timeoutMs: Long = 20_000L,
  val enabled: Boolean = true,
  val projectScopeId: String? = null,
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.DENY,
  val connectionState: McpConnectionState = McpConnectionState.DISCONNECTED,
  val negotiatedProtocolVersion: String? = null,
  val serverTitle: String? = null,
  val serverVersion: String? = null,
  val serverCapabilitiesJson: String = "{}",
  val supportsTools: Boolean = false,
  val supportsResources: Boolean = false,
  val supportsPrompts: Boolean = false,
  val supportsListChanged: Boolean = false,
  val sessionId: String? = null,
  val lastConnectedAtEpochMs: Long? = null,
  val lastErrorMessage: String? = null,
  val lastLatencyMs: Long? = null,
  val reconnectAttempts: Int = 0,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

data class McpDiscoveredTool(
  val stableId: String,
  val serverId: String,
  val serverName: String,
  val rawToolName: String,
  val title: String? = null,
  val description: String = "",
  val inputSchemaJson: String = """{"type":"object","properties":{}}""",
  val schemaValid: Boolean = true,
  val schemaIssues: String? = null,
  val readOnlyHint: Boolean = false,
  val destructiveHint: Boolean = true,
  val idempotentHint: Boolean = false,
  val openWorldHint: Boolean = true,
  val discoveredAtEpochMs: Long,
  val available: Boolean = true,
  val permissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.INHERIT_SERVER,
) {
  val mayModifyExternalData: Boolean
    get() = !readOnlyHint || destructiveHint
}

data class McpGlobalSettings(
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.DENY,
  val defaultTimeoutMs: Long = 20_000L,
  val maxResultCharsForContext: Int = 12_000,
  val maxExposedToolsInContext: Int = 24,
  val allowInsecureLocalDevHttp: Boolean = false,
  val diagnosticVerboseLogging: Boolean = false,
)

data class McpConnectionDiagnostic(
  val serverId: String,
  val serverName: String,
  val timestampEpochMs: Long,
  val success: Boolean,
  val transportType: McpTransportType,
  val resolvedEndpoint: String,
  val negotiatedProtocolVersion: String? = null,
  val httpStatusCode: Int? = null,
  val latencyMs: Long = 0L,
  val discoveredToolCount: Int = 0,
  val capabilitiesSummary: String = "",
  val warnings: List<String> = emptyList(),
  val errorSummary: String? = null,
)
