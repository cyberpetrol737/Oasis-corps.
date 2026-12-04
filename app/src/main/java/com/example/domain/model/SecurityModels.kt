package com.example.domain.model

enum class OasisCapability(
  val label: String,
  val description: String,
  val isSensitiveByDefault: Boolean,
) {
  READ_PROJECT_FILES(
    label = "Read Project Files",
    description = "List and read non-secret source files inside a scoped project.",
    isSensitiveByDefault = false,
  ),
  CREATE_PROJECT_FILES(
    label = "Create Project Files",
    description = "Create or stage new files and folders inside a scoped project.",
    isSensitiveByDefault = false,
  ),
  MODIFY_PROJECT_FILES(
    label = "Modify Project Files",
    description = "Edit or rename existing files inside a scoped project.",
    isSensitiveByDefault = false,
  ),
  DELETE_PROJECT_FILES(
    label = "Delete Project Files",
    description = "Delete or stage deletion of project files.",
    isSensitiveByDefault = true,
  ),
  EXECUTE_PROJECT_TASKS(
    label = "Execute Tasks & Workflows",
    description = "Run multi-step project tasks, diagnostics, and workflow plans.",
    isSensitiveByDefault = false,
  ),
  ACCESS_EXTERNAL_APIS(
    label = "Access External APIs",
    description = "Call connected AI providers, GitHub, or configured external endpoints.",
    isSensitiveByDefault = false,
  ),
  ACCESS_MCP_TOOLS(
    label = "Execute MCP Tools",
    description = "Invoke tools exposed by MCP Mothership or custom MCP servers.",
    isSensitiveByDefault = true,
  ),
  READ_ENV_VARIABLES(
    label = "Read Environment Secrets",
    description = "Access .env files, keystores, or encrypted project environment secrets.",
    isSensitiveByDefault = true,
  ),
  PERFORM_DEPLOYMENTS(
    label = "Deploy & Publish",
    description = "Trigger hosting deployments, release exports, or remote builds.",
    isSensitiveByDefault = true,
  ),
  ANDROID_DEVICE_INTERACTION(
    label = "Android Device Interaction",
    description = "Invoke Android device automation and interaction capabilities (Mother).",
    isSensitiveByDefault = true,
  ),
  EXECUTE_SKILL_SCRIPTS(
    label = "Execute Skill Scripts",
    description = "Run bundled scripts inside installed Agent Skills under explicit approval and workspace confinement.",
    isSensitiveByDefault = true,
  ),
}

enum class CallerPrincipalType(val label: String) {
  USER_WORKSPACE("Workspace User"),
  AI_MODEL("AI Model"),
  MCP_SERVER("MCP Server"),
  DEVICE_AGENT("Device Agent (Mother)"),
  TEAM_MEMBER("Team Agent"),
}

data class CallerPrincipal(
  val type: CallerPrincipalType,
  val id: String,
  val displayName: String,
  val providerId: String? = null,
  val modelId: String? = null,
  val configId: String? = null,
) {
  companion object {
    fun workspaceUser(id: String = "local_user", displayName: String = "Workspace User"): CallerPrincipal =
      CallerPrincipal(type = CallerPrincipalType.USER_WORKSPACE, id = id, displayName = displayName)

    fun aiModel(
      providerId: String?,
      configId: String?,
      modelId: String?,
      displayName: String = modelId ?: "AI Model",
    ): CallerPrincipal =
      CallerPrincipal(
        type = CallerPrincipalType.AI_MODEL,
        id = modelId?.takeIf { it.isNotBlank() } ?: "*",
        displayName = displayName,
        providerId = providerId,
        modelId = modelId,
        configId = configId,
      )
  }
}

enum class PermissionDecisionLevel(val label: String) {
  ALLOW("Allow"),
  ASK_EVERY_TIME("Ask Every Time"),
  DENY("Deny"),
}

sealed interface AuthorizationDecision {
  data class Allowed(val matchedGrantId: String? = null, val reason: String) : AuthorizationDecision

  data class RequiresApproval(
    val matchedGrantId: String? = null,
    val reason: String,
    val isSensitive: Boolean = true,
  ) : AuthorizationDecision

  data class Denied(val matchedGrantId: String? = null, val reason: String) : AuthorizationDecision
}

data class ScopedPermissionGrant(
  val id: String,
  val principalType: CallerPrincipalType,
  val principalId: String,
  val capability: OasisCapability,
  val scopeProjectId: String?,
  val scopeIntegrationId: String?,
  val level: PermissionDecisionLevel,
  val note: String = "",
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

data class PendingApprovalRequest(
  val id: String,
  val projectId: String?,
  val principal: CallerPrincipal,
  val capability: OasisCapability,
  val toolName: String?,
  val actionTitle: String,
  val argumentsSummary: String,
  val isSensitive: Boolean,
  val createdAtEpochMs: Long,
  val integrationId: String? = null,
  val integrationName: String? = null,
  val affectedTarget: String? = null,
  val mayModifyExternalData: Boolean = false,
)

enum class SecurityAuditEventType(val label: String) {
  PERMISSION_GRANTED("Permission Granted"),
  PERMISSION_REVOKED("Permission Revoked"),
  PERMISSION_DENIED("Permission Denied"),
  APPROVAL_REQUESTED("Approval Requested"),
  APPROVAL_GRANTED("Approval Granted"),
  APPROVAL_DENIED("Approval Denied"),
  CREDENTIAL_SAVED("Credential Saved"),
  CREDENTIAL_UPDATED("Credential Updated"),
  CREDENTIAL_DELETED("Credential Deleted"),
  CREDENTIAL_BLOCKED_LEAK("Blocked Secret Exposure"),
  INTEGRATION_CONNECTED("Integration Connected"),
  INTEGRATION_DISCONNECTED("Integration Disconnected"),
  TOOL_REQUESTED("Tool Requested"),
  TOOL_COMPLETED("Tool Completed"),
  TOOL_FAILED("Tool Failed"),
  TOOL_CANCELLED("Tool Cancelled"),
  SKILL_INSTALLED("Skill Installed"),
  SKILL_UPDATED("Skill Updated"),
  SKILL_UNINSTALLED("Skill Uninstalled"),
  SKILL_ACTIVATED("Skill Activated"),
  SKILL_SCRIPT_BLOCKED("Skill Script Blocked"),
}

enum class AuditOutcome(val label: String) {
  ALLOWED("Allowed"),
  DENIED("Denied"),
  APPROVAL_GRANTED("Approved"),
  APPROVAL_DENIED("Declined"),
  STARTED("Started"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  CANCELLED("Cancelled"),
  BLOCKED("Blocked"),
}

data class SecurityAuditEvent(
  val id: String,
  val timestampEpochMs: Long,
  val eventType: SecurityAuditEventType,
  val outcome: AuditOutcome,
  val principalType: CallerPrincipalType,
  val principalId: String,
  val principalDisplayName: String,
  val projectId: String? = null,
  val capability: OasisCapability? = null,
  val integrationId: String? = null,
  val toolName: String? = null,
  val summary: String,
  val details: String = "",
)

enum class VaultCredentialCategory(val label: String) {
  AI_PROVIDER_KEY("AI Provider Key"),
  GITHUB_TOKEN("GitHub Token"),
  HOSTING_TOKEN("Hosting Provider Token"),
  BUILD_WORKER_TOKEN("Build Worker Token"),
  ENV_SECRET("Environment Secret"),
  MCP_SERVER_TOKEN("MCP Server Credential"),
  OAUTH_INTEGRATION_TOKEN("OAuth Integration Token"),
}

data class VaultCredentialSummary(
  val credentialId: String,
  val category: VaultCredentialCategory,
  val ownerId: String,
  val projectId: String? = null,
  val label: String,
  val subtitle: String,
  val maskedPreview: String,
  val backingLabel: String,
  val updatedAtEpochMs: Long,
  val rotatable: Boolean = true,
)
