package com.example.data.security

import com.example.data.storage.ProjectRepository
import com.example.domain.model.AuditOutcome
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEventType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Centralized capability-based authorization engine shared across:
 * - Workspace AI file & project tools
 * - Publishing & deployment gates
 * - Project environment secrets
 * - Extensible future callers (MCP Mothership, Mother Android Device Agent, Create Teams)
 *
 * Enforces strict project & integration isolation: granting Project A access NEVER grants Project B.
 * Revoking a grant takes immediate effect and cancels active registered operations matching its scope.
 */
class PermissionAuthorizationEngine(
  private val projectRepository: ProjectRepository? = null,
  val auditLogger: SecurityAuditLogger = SecurityAuditLogger(projectRepository),
) {
  private val stateMutex = Mutex()
  private val inMemoryGrants = MutableStateFlow<List<ScopedPermissionGrant>>(emptyList())

  private val _pendingApprovals = MutableStateFlow<List<PendingApprovalRequest>>(emptyList())
  val pendingApprovals: StateFlow<List<PendingApprovalRequest>> = _pendingApprovals.asStateFlow()

  private val approvalWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
  private val approvalRememberProjectFlags = ConcurrentHashMap<String, Boolean>()

  private data class ActiveOperationEntry(
    val handleId: String,
    val principalType: CallerPrincipalType,
    val principalId: String,
    val capability: OasisCapability,
    val projectId: String?,
    val integrationId: String?,
    val onRevoke: () -> Unit,
  )

  private val activeOperations = ConcurrentHashMap<String, ActiveOperationEntry>()

  fun hasActiveApprovalObservers(): Boolean = _pendingApprovals.subscriptionCount.value > 0

  fun observeGrants(): Flow<List<ScopedPermissionGrant>> =
    projectRepository?.observePermissionGrants() ?: inMemoryGrants.asStateFlow()

  suspend fun getGrants(): List<ScopedPermissionGrant> =
    if (projectRepository != null) {
      projectRepository.getPermissionGrants()
    } else {
      inMemoryGrants.value
    }

  /**
   * Evaluates authorization for [principal] exercising [capability] within optional [projectId] and [integrationId].
   * Guarantees strict project isolation: grants bound to a different [projectId] never match.
   */
  suspend fun authorize(
    principal: CallerPrincipal,
    capability: OasisCapability,
    projectId: String? = null,
    integrationId: String? = null,
  ): AuthorizationDecision {
    val grants = getGrants()
    val matched = selectHighestPrecedenceGrant(grants, principal, capability, projectId, integrationId)
    if (matched != null) {
      val scopeText =
        buildString {
          append(matched.principalType.label)
          append(if (matched.principalId == "*") " (All)" else " (${matched.principalId})")
          append(matched.scopeProjectId?.let { " · project=$it" } ?: " · global")
          matched.scopeIntegrationId?.let { append(" · integration=$it") }
        }
      return when (matched.level) {
        PermissionDecisionLevel.ALLOW ->
          AuthorizationDecision.Allowed(
            matchedGrantId = matched.id,
            reason = "Allowed by scoped grant [$scopeText]",
          )
        PermissionDecisionLevel.ASK_EVERY_TIME ->
          AuthorizationDecision.RequiresApproval(
            matchedGrantId = matched.id,
            reason = "Approval required by policy [$scopeText] for ${capability.label}.",
            isSensitive = capability.isSensitiveByDefault || true,
          )
        PermissionDecisionLevel.DENY ->
          AuthorizationDecision.Denied(
            matchedGrantId = matched.id,
            reason = "Denied by scoped permission rule [$scopeText] for ${capability.label}.",
          )
      }
    }

    // Default matrix when no explicit grant rule matches
    val defaultLevel = defaultLevelFor(principal, capability)
    return when (defaultLevel) {
      PermissionDecisionLevel.ALLOW ->
        AuthorizationDecision.Allowed(reason = "Permitted in active workspace scope.")
      PermissionDecisionLevel.ASK_EVERY_TIME ->
        AuthorizationDecision.RequiresApproval(
          reason = "${capability.label} is a sensitive action requiring explicit user approval.",
          isSensitive = true,
        )
      PermissionDecisionLevel.DENY ->
        AuthorizationDecision.Denied(
          reason =
            "${principal.displayName} does not have permission for ${capability.label}" +
              (projectId?.let { " on project $it." } ?: "."),
        )
    }
  }

  suspend fun grantPermission(
    principalType: CallerPrincipalType,
    principalId: String = "*",
    capability: OasisCapability,
    scopeProjectId: String? = null,
    scopeIntegrationId: String? = null,
    level: PermissionDecisionLevel = PermissionDecisionLevel.ALLOW,
    note: String = "",
  ): ScopedPermissionGrant {
    val cleanPrincipalId = principalId.trim().ifBlank { "*" }
    val cleanProjectId = scopeProjectId?.trim()?.takeIf { it.isNotEmpty() }
    val cleanIntegrationId = scopeIntegrationId?.trim()?.takeIf { it.isNotEmpty() }
    val now = System.currentTimeMillis()

    val saved =
      stateMutex.withLock {
        val current = getGrants()
        val existing =
          current.firstOrNull {
            it.principalType == principalType &&
              it.principalId == cleanPrincipalId &&
              it.capability == capability &&
              it.scopeProjectId == cleanProjectId &&
              it.scopeIntegrationId == cleanIntegrationId
          }
        val record =
          ScopedPermissionGrant(
            id = existing?.id ?: UUID.randomUUID().toString(),
            principalType = principalType,
            principalId = cleanPrincipalId,
            capability = capability,
            scopeProjectId = cleanProjectId,
            scopeIntegrationId = cleanIntegrationId,
            level = level,
            note = note.trim(),
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
            updatedAtEpochMs = now,
          )
        if (projectRepository != null) {
          projectRepository.savePermissionGrant(record)
        }
        inMemoryGrants.update { prev ->
          (listOf(record) + prev.filterNot { it.id == record.id })
        }
        record
      }

    auditLogger.logEvent(
      eventType =
        if (level == PermissionDecisionLevel.DENY) SecurityAuditEventType.PERMISSION_REVOKED
        else SecurityAuditEventType.PERMISSION_GRANTED,
      outcome =
        if (level == PermissionDecisionLevel.DENY) AuditOutcome.DENIED
        else AuditOutcome.ALLOWED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = cleanProjectId,
      capability = capability,
      integrationId = cleanIntegrationId,
      summary =
        "${level.label} ${capability.label} for ${principalType.label} ($cleanPrincipalId)" +
          (cleanProjectId?.let { " in project $it" } ?: " (Global)"),
      details = note,
    )

    if (level == PermissionDecisionLevel.DENY || level == PermissionDecisionLevel.ASK_EVERY_TIME) {
      cancelMatchingActiveOperations(saved)
    }

    return saved
  }

  suspend fun revokePermission(grantId: String): Boolean {
    val existing = getGrants().firstOrNull { it.id == grantId } ?: return false
    stateMutex.withLock {
      if (projectRepository != null) {
        projectRepository.deletePermissionGrantById(grantId)
      }
      inMemoryGrants.update { list -> list.filterNot { it.id == grantId } }
    }

    cancelMatchingActiveOperations(existing)

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.PERMISSION_REVOKED,
      outcome = AuditOutcome.CANCELLED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = existing.scopeProjectId,
      capability = existing.capability,
      integrationId = existing.scopeIntegrationId,
      summary =
        "Revoked ${existing.capability.label} from ${existing.principalType.label} (${existing.principalId})",
      details = existing.scopeProjectId?.let { "Scope project=$it" } ?: "Global scope",
    )
    return true
  }

  suspend fun revokeProjectScope(projectId: String, principalType: CallerPrincipalType? = null) {
    val matching =
      getGrants().filter {
        it.scopeProjectId == projectId && (principalType == null || it.principalType == principalType)
      }
    matching.forEach { grant -> revokePermission(grant.id) }
    // Also cancel any active operations running inside this project matching principalType
    activeOperations.values.forEach { op ->
      if (op.projectId == projectId && (principalType == null || op.principalType == principalType)) {
        runCatching { op.onRevoke() }
      }
    }
  }

  fun registerActiveOperation(
    principal: CallerPrincipal,
    capability: OasisCapability,
    projectId: String?,
    integrationId: String?,
    onRevoke: () -> Unit,
  ): String {
    val handleId = UUID.randomUUID().toString()
    activeOperations[handleId] =
      ActiveOperationEntry(
        handleId = handleId,
        principalType = principal.type,
        principalId = principal.id,
        capability = capability,
        projectId = projectId,
        integrationId = integrationId,
        onRevoke = onRevoke,
      )
    return handleId
  }

  fun unregisterActiveOperation(handleId: String) {
    activeOperations.remove(handleId)
  }

  /**
   * Suspends waiting for explicit user approval via [_pendingApprovals].
   * Can optionally persist an ALLOW grant for the project if user checks "Allow for Project".
   */
  suspend fun requestUserApproval(
    projectId: String?,
    principal: CallerPrincipal,
    capability: OasisCapability,
    toolName: String?,
    actionTitle: String,
    argumentsSummary: String,
    isSensitive: Boolean = true,
    integrationId: String? = null,
    integrationName: String? = null,
    affectedTarget: String? = null,
    mayModifyExternalData: Boolean = false,
  ): Boolean {
    val request =
      PendingApprovalRequest(
        id = UUID.randomUUID().toString(),
        projectId = projectId,
        principal = principal,
        capability = capability,
        toolName = toolName,
        actionTitle = actionTitle,
        argumentsSummary = argumentsSummary,
        isSensitive = isSensitive,
        createdAtEpochMs = System.currentTimeMillis(),
        integrationId = integrationId,
        integrationName = integrationName,
        affectedTarget = affectedTarget,
        mayModifyExternalData = mayModifyExternalData,
      )
    val deferred = CompletableDeferred<Boolean>()
    approvalWaiters[request.id] = deferred
    _pendingApprovals.update { it + request }

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.APPROVAL_REQUESTED,
      outcome = AuditOutcome.STARTED,
      principal = principal,
      projectId = projectId,
      capability = capability,
      integrationId = integrationId,
      toolName = toolName,
      summary = "Requested approval: $actionTitle",
      details = argumentsSummary,
    )

    val approved =
      try {
        deferred.await()
      } finally {
        approvalWaiters.remove(request.id)
        approvalRememberProjectFlags.remove(request.id)
        _pendingApprovals.update { list -> list.filterNot { it.id == request.id } }
      }

    auditLogger.logEvent(
      eventType =
        if (approved) SecurityAuditEventType.APPROVAL_GRANTED
        else SecurityAuditEventType.APPROVAL_DENIED,
      outcome =
        if (approved) AuditOutcome.APPROVAL_GRANTED
        else AuditOutcome.APPROVAL_DENIED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = projectId,
      capability = capability,
      integrationId = integrationId,
      toolName = toolName,
      summary =
        if (approved) "Approved: $actionTitle"
        else "Denied: $actionTitle",
      details = "Principal=${principal.displayName}; args=$argumentsSummary",
    )

    return approved
  }

  suspend fun respondToApproval(
    requestId: String,
    approved: Boolean,
    allowForProject: Boolean = false,
  ) {
    val req = _pendingApprovals.value.firstOrNull { it.id == requestId }
    if (approved && allowForProject && req != null && !req.projectId.isNullOrBlank()) {
      grantPermission(
        principalType = req.principal.type,
        principalId = req.principal.id,
        capability = req.capability,
        scopeProjectId = req.projectId,
        scopeIntegrationId = req.integrationId,
        level = PermissionDecisionLevel.ALLOW,
        note = "Remembered from user approval prompt",
      )
    }
    approvalWaiters[requestId]?.complete(approved)
  }

  fun cancelAllPendingApprovals() {
    approvalWaiters.values.forEach { it.complete(false) }
    approvalWaiters.clear()
    _pendingApprovals.value = emptyList()
  }

  private fun cancelMatchingActiveOperations(grant: ScopedPermissionGrant) {
    activeOperations.values.forEach { op ->
      val typeMatch = op.principalType == grant.principalType
      val idMatch = grant.principalId == "*" || grant.principalId == op.principalId
      val capMatch = op.capability == grant.capability
      val projectMatch = grant.scopeProjectId == null || grant.scopeProjectId == op.projectId
      val integrationMatch =
        grant.scopeIntegrationId == null || grant.scopeIntegrationId == op.integrationId
      if (typeMatch && idMatch && capMatch && projectMatch && integrationMatch) {
        runCatching { op.onRevoke() }
      }
    }
  }

  private fun selectHighestPrecedenceGrant(
    grants: List<ScopedPermissionGrant>,
    principal: CallerPrincipal,
    capability: OasisCapability,
    projectId: String?,
    integrationId: String?,
  ): ScopedPermissionGrant? {
    val candidates =
      grants.filter { g ->
        if (g.capability != capability) return@filter false
        if (g.principalType != principal.type) return@filter false
        val idOk = g.principalId == principal.id || g.principalId == "*"
        if (!idOk) return@filter false
        // Strict project isolation: a grant scoped to Project A MUST NOT apply to Project B or null
        val projectOk = g.scopeProjectId == null || g.scopeProjectId == projectId
        if (!projectOk) return@filter false
        val integrationOk = g.scopeIntegrationId == null || g.scopeIntegrationId == integrationId
        integrationOk
      }

    return candidates.maxWithOrNull(
      compareBy<ScopedPermissionGrant>(
        { if (it.scopeProjectId != null) 2 else 0 },
        { if (it.scopeIntegrationId != null) 1 else 0 },
        { if (it.principalId != "*") 1 else 0 },
        {
          when (it.level) {
            PermissionDecisionLevel.DENY -> 3
            PermissionDecisionLevel.ASK_EVERY_TIME -> 2
            PermissionDecisionLevel.ALLOW -> 1
          }
        },
        { it.updatedAtEpochMs },
      )
    )
  }

  private fun defaultLevelFor(
    principal: CallerPrincipal,
    capability: OasisCapability,
  ): PermissionDecisionLevel =
    when (principal.type) {
      CallerPrincipalType.USER_WORKSPACE ->
        when (capability) {
          OasisCapability.READ_PROJECT_FILES,
          OasisCapability.CREATE_PROJECT_FILES,
          OasisCapability.MODIFY_PROJECT_FILES,
          OasisCapability.EXECUTE_PROJECT_TASKS,
          OasisCapability.ACCESS_EXTERNAL_APIS -> PermissionDecisionLevel.ALLOW
          OasisCapability.DELETE_PROJECT_FILES,
          OasisCapability.ACCESS_MCP_TOOLS,
          OasisCapability.READ_ENV_VARIABLES,
          OasisCapability.PERFORM_DEPLOYMENTS,
          OasisCapability.ANDROID_DEVICE_INTERACTION,
          OasisCapability.EXECUTE_SKILL_SCRIPTS -> PermissionDecisionLevel.ASK_EVERY_TIME
        }

      CallerPrincipalType.AI_MODEL ->
        when (capability) {
          OasisCapability.READ_PROJECT_FILES,
          OasisCapability.CREATE_PROJECT_FILES,
          OasisCapability.MODIFY_PROJECT_FILES,
          OasisCapability.EXECUTE_PROJECT_TASKS,
          OasisCapability.ACCESS_EXTERNAL_APIS -> PermissionDecisionLevel.ALLOW
          OasisCapability.DELETE_PROJECT_FILES,
          OasisCapability.EXECUTE_SKILL_SCRIPTS -> PermissionDecisionLevel.ASK_EVERY_TIME
          OasisCapability.ACCESS_MCP_TOOLS,
          OasisCapability.READ_ENV_VARIABLES,
          OasisCapability.PERFORM_DEPLOYMENTS,
          OasisCapability.ANDROID_DEVICE_INTERACTION -> PermissionDecisionLevel.DENY
        }

      CallerPrincipalType.MCP_SERVER,
      CallerPrincipalType.DEVICE_AGENT,
      CallerPrincipalType.TEAM_MEMBER -> PermissionDecisionLevel.DENY
    }
}
