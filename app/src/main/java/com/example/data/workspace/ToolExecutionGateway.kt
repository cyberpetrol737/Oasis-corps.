package com.example.data.workspace

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.data.projects.ProjectValidation
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.domain.model.AuditOutcome
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceToolTrace
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

data class ToolExecutionContext(
  val projectId: String,
  val principal: CallerPrincipal,
  val gateway: WorkspaceFileGateway,
  val unsavedOverrides: Map<String, String> = emptyMap(),
  val stagedChanges: MutableMap<String, PreparedFileChangeInput> = linkedMapOf(),
  val knownSecrets: Collection<String> = emptyList(),
  val integrationId: String? = null,
)

data class GatewayToolResult(
  val trace: WorkspaceToolTrace,
  val resultJson: String,
  val wasPermissionDenied: Boolean = false,
  val wasCancelled: Boolean = false,
)

interface ToolHandler {
  suspend fun execute(
    call: ProviderToolCallRequest,
    args: JSONObject,
    context: ToolExecutionContext,
  ): GatewayToolResult
}

data class RegisteredToolDefinition(
  val name: String,
  val requiredCapability: OasisCapability,
  val isSensitive: Boolean,
  val requiredParams: Set<String> = emptySet(),
  val allowedParams: Set<String> = emptySet(),
  val pathParams: Set<String> = emptySet(),
  val timeoutMs: Long = 20_000L,
  val stagesChangeOnly: Boolean = false,
  val integrationId: String? = null,
  val integrationName: String? = null,
  val toolDescription: String = "",
  val parametersJsonSchema: String = """{"type":"object","properties":{}}""",
  val rawInputSchemaJson: String? = null,
  val mayModifyExternalData: Boolean = false,
  val projectScopeId: String? = null,
  val toolPolicyOverride: McpToolPermissionPolicy? = null,
  val effectiveServerPolicy: McpToolPermissionPolicy? = null,
  val isMcpTool: Boolean = false,
  val forceExplicitApprovalForAiModel: Boolean = false,
  val handler: ToolHandler,
)

/**
 * Single centralized, non-bypassable Tool Execution Gateway.
 *
 * Every workspace tool invocation (and future MCP Mothership / Mother / Create Teams tools)
 * MUST pass through:
 * 1. Explicit tool allowlisting
 * 2. Strict JSON schema & argument validation + relative path confinement
 * 3. SecretFilePolicy enforcement (blocking .env / keystores / private keys)
 * 4. PermissionAuthorizationEngine capability + scope checks + explicit user approval
 * 5. Timeout & permission-revocation job cancellation
 * 6. Output redaction via SensitiveDataRedactor
 * 7. Structured audit logging via SecurityAuditLogger
 */
class ToolExecutionGateway(
  private val permissionEngine: PermissionAuthorizationEngine,
  private val auditLogger: SecurityAuditLogger = permissionEngine.auditLogger,
  private val defaultTimeoutMs: Long = 20_000L,
) {
  private val registry = ConcurrentHashMap<String, RegisteredToolDefinition>()

  init {
    registerBuiltInWorkspaceTools()
  }

  fun registerTool(definition: RegisteredToolDefinition) {
    registry[definition.name] = definition
  }

  fun unregisterTool(name: String) {
    registry.remove(name)
  }

  fun unregisterToolsByIntegration(integrationId: String) {
    val toRemove =
      registry.values.filter { it.integrationId == integrationId }.map { it.name }
    toRemove.forEach { registry.remove(it) }
  }

  fun listMcpToolSpecsForProject(
    projectId: String,
    maxTools: Int = 24,
  ): List<ProviderToolSpec> {
    if (maxTools <= 0) return emptyList()
    return registry.values
      .asSequence()
      .filter { def ->
        if (!def.isMcpTool) return@filter false
        if (def.projectScopeId != null && def.projectScopeId != projectId) return@filter false
        val effective =
          when (def.toolPolicyOverride) {
            null, McpToolPermissionPolicy.INHERIT_SERVER ->
              def.effectiveServerPolicy ?: McpToolPermissionPolicy.DENY
            else -> def.toolPolicyOverride
          }
        effective != McpToolPermissionPolicy.DENY
      }
      .sortedBy { it.name }
      .take(maxTools)
      .map { def ->
        ProviderToolSpec(
          name = def.name,
          description = def.toolDescription.ifBlank { "External MCP tool (${def.integrationName ?: "server"})." },
          parametersJsonSchema = def.parametersJsonSchema,
        )
      }
      .toList()
  }

  fun listMcpToolSpecsFiltered(
    projectId: String,
    allowMcp: Boolean,
    allowMother: Boolean,
    allowedIntegrationIds: Set<String> = emptySet(),
    maxTools: Int = 24,
  ): List<ProviderToolSpec> {
    if (maxTools <= 0 || (!allowMcp && !allowMother)) return emptyList()
    return registry.values
      .asSequence()
      .filter { def ->
        if (!def.isMcpTool) return@filter false
        if (def.projectScopeId != null && def.projectScopeId != projectId) return@filter false
        val effective =
          when (def.toolPolicyOverride) {
            null, McpToolPermissionPolicy.INHERIT_SERVER ->
              def.effectiveServerPolicy ?: McpToolPermissionPolicy.DENY
            else -> def.toolPolicyOverride
          }
        if (effective == McpToolPermissionPolicy.DENY) return@filter false
        val isMotherTool = def.integrationId == "mcp_preset_mother" || def.name.startsWith("mcp__mother")
        if (isMotherTool) {
          allowMother
        } else {
          allowMcp && (allowedIntegrationIds.isEmpty() || def.integrationId in allowedIntegrationIds)
        }
      }
      .sortedBy { it.name }
      .take(maxTools)
      .map { def ->
        ProviderToolSpec(
          name = def.name,
          description = def.toolDescription.ifBlank { "External MCP tool (${def.integrationName ?: "server"})." },
          parametersJsonSchema = def.parametersJsonSchema,
        )
      }
      .toList()
  }

  fun listConnectedMcpIntegrationIds(projectId: String): Set<String> =
    registry.values
      .asSequence()
      .filter { def ->
        if (!def.isMcpTool) return@filter false
        if (def.projectScopeId != null && def.projectScopeId != projectId) return@filter false
        val effective =
          when (def.toolPolicyOverride) {
            null, McpToolPermissionPolicy.INHERIT_SERVER ->
              def.effectiveServerPolicy ?: McpToolPermissionPolicy.DENY
            else -> def.toolPolicyOverride
          }
        effective != McpToolPermissionPolicy.DENY
      }
      .flatMap { def ->
        listOfNotNull(
          def.integrationId?.lowercase(),
          def.integrationName?.lowercase(),
          def.name.substringAfter("mcp__", "").substringBefore("__").takeIf { it.isNotBlank() }?.lowercase(),
        ).asSequence()
      }
      .toSet()

  fun isToolRegistered(name: String): Boolean = registry.containsKey(name)

  fun registeredToolNames(): Set<String> = registry.keys.toSet()

  suspend fun executeTool(
    call: ProviderToolCallRequest,
    context: ToolExecutionContext,
  ): GatewayToolResult {
    val now = System.currentTimeMillis()
    val rawSummaryArgs = summarizeArgs(call.argumentsJson)
    val summaryArgs = SensitiveDataRedactor.redact(rawSummaryArgs, context.knownSecrets)
    val matchedDef = registry[call.name]
    val resolvedIntegrationId = context.integrationId ?: matchedDef?.integrationId
    val resolvedContext =
      if (resolvedIntegrationId == context.integrationId) context
      else context.copy(integrationId = resolvedIntegrationId)

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_REQUESTED,
      outcome = AuditOutcome.STARTED,
      principal = resolvedContext.principal,
      projectId = resolvedContext.projectId,
      integrationId = resolvedContext.integrationId,
      toolName = call.name,
      summary = "Requested tool ${call.name}${if (summaryArgs.isNotBlank()) " ($summaryArgs)" else ""}",
      details = SensitiveDataRedactor.redact(call.argumentsJson.take(300), resolvedContext.knownSecrets),
      knownSecrets = resolvedContext.knownSecrets,
    )

    val toolDef =
      matchedDef
        ?: return denyAndLog(
          call = call,
          context = resolvedContext,
          capability = OasisCapability.ACCESS_MCP_TOOLS,
          reason = "Blocked unregistered or disallowed tool '${call.name}'.",
          now = now,
        )

    if (toolDef.projectScopeId != null && toolDef.projectScopeId != resolvedContext.projectId) {
      return denyAndLog(
        call = call,
        context = resolvedContext,
        capability = toolDef.requiredCapability,
        reason =
          "MCP tool '${call.name}' is scoped to project '${toolDef.projectScopeId}' and blocked in project '${resolvedContext.projectId}'.",
        now = now,
      )
    }

    if (call.argumentsJson.length > MAX_TOOL_ARGS_CHARS) {
      val msg = "Tool arguments exceeded safety limit ($MAX_TOOL_ARGS_CHARS chars)."
      return failAndLog(call, resolvedContext, toolDef.requiredCapability, msg, ToolExecutionOutcome.REJECTED, now)
    }

    val argsObj =
      runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
        ?: return failAndLog(
          call = call,
          context = resolvedContext,
          capability = toolDef.requiredCapability,
          reason = "Malformed JSON arguments for tool ${call.name}.",
          outcome = ToolExecutionOutcome.FAILED,
          now = now,
        )

    if (toolDef.rawInputSchemaJson != null) {
      val schemaErr = McpSecurityValidator.validateArgumentsAgainstSchema(argsObj, toolDef.rawInputSchemaJson)
      if (schemaErr != null) {
        return failAndLog(
          call = call,
          context = resolvedContext,
          capability = toolDef.requiredCapability,
          reason = schemaErr,
          outcome = ToolExecutionOutcome.REJECTED,
          now = now,
        )
      }
    } else {
      // Schema check: unknown keys
      val keys = argsObj.keys().asSequence().toSet()
      val unknownKeys = keys - toolDef.allowedParams
      if (unknownKeys.isNotEmpty()) {
        return failAndLog(
          call = call,
          context = resolvedContext,
          capability = toolDef.requiredCapability,
          reason = "Unsupported parameter(s) for ${call.name}: ${unknownKeys.sorted().joinToString(", ")}",
          outcome = ToolExecutionOutcome.REJECTED,
          now = now,
        )
      }

      // Schema check: required params & non-empty string checks + path confinement
      for (req in toolDef.requiredParams) {
        if (!argsObj.has(req) || argsObj.isNull(req)) {
          return failAndLog(
            call = call,
            context = resolvedContext,
            capability = toolDef.requiredCapability,
            reason = "Missing required argument '$req' for tool ${call.name}.",
            outcome = ToolExecutionOutcome.FAILED,
            now = now,
          )
        }
        val value = argsObj.opt(req)
        if (value !is String) {
          return failAndLog(
            call = call,
            context = resolvedContext,
            capability = toolDef.requiredCapability,
            reason = "Argument '$req' for tool ${call.name} must be a string.",
            outcome = ToolExecutionOutcome.FAILED,
            now = now,
          )
        }
        if (req in toolDef.pathParams && value.trim().isEmpty()) {
          return failAndLog(
            call = call,
            context = resolvedContext,
            capability = toolDef.requiredCapability,
            reason = "Path argument '$req' cannot be empty.",
            outcome = ToolExecutionOutcome.REJECTED,
            now = now,
          )
        }
      }
    }

    // Validate all path parameters for traversal & secret-file policy
    var effectiveCapability = toolDef.requiredCapability
    for (pathParam in toolDef.pathParams) {
      val raw = argsObj.optString(pathParam, "").trim()
      if (raw.isEmpty() && pathParam !in toolDef.requiredParams) continue
      val validPath =
        ProjectValidation.validateRelativePath(raw).getOrElse { err ->
          return failAndLog(
            call = call,
            context = resolvedContext,
            capability = toolDef.requiredCapability,
            reason = err.message ?: "Invalid relative path.",
            outcome = ToolExecutionOutcome.REJECTED,
            now = now,
          )
        }
      if (SecretFilePolicy.isSecretFilePath(validPath)) {
        effectiveCapability = OasisCapability.READ_ENV_VARIABLES
        auditLogger.logCredentialBlockedLeak(
          principal = resolvedContext.principal,
          projectId = resolvedContext.projectId,
          surface = "tool:${call.name}",
          blockedTarget = validPath,
          knownSecrets = resolvedContext.knownSecrets,
        )
        return denyAndLog(
          call = call,
          context = resolvedContext,
          capability = OasisCapability.READ_ENV_VARIABLES,
          reason = SecretFilePolicy.secretBlockReason(validPath),
          now = now,
        )
      }
    }

    if (toolDef.toolPolicyOverride == McpToolPermissionPolicy.DENY) {
      return denyAndLog(
        call = call,
        context = resolvedContext,
        capability = effectiveCapability,
        reason = "Tool '${call.name}' is blocked by per-tool Deny policy.",
        now = now,
      )
    }

    // Centralized authorization check
    val authDecision =
      permissionEngine.authorize(
        principal = resolvedContext.principal,
        capability = effectiveCapability,
        projectId = resolvedContext.projectId,
        integrationId = resolvedContext.integrationId,
      )
    val mustPromptAiModel =
      toolDef.forceExplicitApprovalForAiModel &&
        resolvedContext.principal.type != CallerPrincipalType.USER_WORKSPACE

    when (authDecision) {
      is AuthorizationDecision.Denied -> {
        val canPromptForToolOverride =
          mustPromptAiModel ||
            (authDecision.matchedGrantId == null &&
              toolDef.isMcpTool &&
              toolDef.toolPolicyOverride == McpToolPermissionPolicy.ASK_EVERY_TIME)
        val canAllowForToolOverride =
          !mustPromptAiModel &&
            authDecision.matchedGrantId == null &&
            toolDef.isMcpTool &&
            toolDef.toolPolicyOverride == McpToolPermissionPolicy.ALLOW
        when {
          canAllowForToolOverride -> Unit
          canPromptForToolOverride -> {
            val actionTitle =
              "${toolDef.integrationName ?: "MCP"} · ${toolDef.toolDescription.take(100).ifBlank { call.name }}"
            val approved =
              permissionEngine.requestUserApproval(
                projectId = resolvedContext.projectId,
                principal = resolvedContext.principal,
                capability = effectiveCapability,
                toolName = call.name,
                actionTitle = actionTitle,
                argumentsSummary =
                  SensitiveDataRedactor.redact(
                    summaryArgs.ifBlank { call.argumentsJson.take(160) },
                    resolvedContext.knownSecrets,
                  ),
                isSensitive = true,
                integrationId = resolvedContext.integrationId,
                integrationName = toolDef.integrationName,
                affectedTarget = toolDef.projectScopeId ?: resolvedContext.projectId,
                mayModifyExternalData = toolDef.mayModifyExternalData,
              )
            if (!approved) {
              return denyAndLog(
                call = call,
                context = resolvedContext,
                capability = effectiveCapability,
                reason = "User declined approval for MCP tool '${call.name}'.",
                now = now,
              )
            }
          }
          else ->
            return denyAndLog(
              call = call,
              context = resolvedContext,
              capability = effectiveCapability,
              reason = authDecision.reason,
              now = now,
            )
        }
      }

      is AuthorizationDecision.RequiresApproval -> {
        val skippedByToolAllow =
          !mustPromptAiModel && toolDef.toolPolicyOverride == McpToolPermissionPolicy.ALLOW
        if (!skippedByToolAllow) {
          val shouldSuspendForApproval =
            mustPromptAiModel ||
              toolDef.isMcpTool ||
              permissionEngine.hasActiveApprovalObservers() ||
              authDecision.matchedGrantId != null ||
              !toolDef.stagesChangeOnly
          if (shouldSuspendForApproval) {
            val actionTitle =
              if (toolDef.isMcpTool) {
                "${toolDef.integrationName ?: "MCP"} · ${toolDef.toolDescription.take(100).ifBlank { call.name }}"
              } else {
                "${call.name}${if (summaryArgs.isNotBlank()) " ($summaryArgs)" else ""}"
              }
            val approved =
              permissionEngine.requestUserApproval(
                projectId = resolvedContext.projectId,
                principal = resolvedContext.principal,
                capability = effectiveCapability,
                toolName = call.name,
                actionTitle = actionTitle,
                argumentsSummary =
                  SensitiveDataRedactor.redact(
                    summaryArgs.ifBlank { call.argumentsJson.take(160) },
                    resolvedContext.knownSecrets,
                  ),
                isSensitive = authDecision.isSensitive || toolDef.mayModifyExternalData || mustPromptAiModel,
                integrationId = resolvedContext.integrationId,
                integrationName = toolDef.integrationName,
                affectedTarget = toolDef.projectScopeId ?: resolvedContext.projectId,
                mayModifyExternalData = toolDef.mayModifyExternalData,
              )
            if (!approved) {
              return denyAndLog(
                call = call,
                context = resolvedContext,
                capability = effectiveCapability,
                reason = "User declined approval for sensitive action '${call.name}'.",
                now = now,
              )
            }
          }
        }
      }

      is AuthorizationDecision.Allowed -> {
        if (mustPromptAiModel || toolDef.toolPolicyOverride == McpToolPermissionPolicy.ASK_EVERY_TIME) {
          val actionTitle =
            if (toolDef.isMcpTool) {
              "${toolDef.integrationName ?: "MCP"} · ${toolDef.toolDescription.take(100).ifBlank { call.name }}"
            } else {
              "${call.name}${if (summaryArgs.isNotBlank()) " ($summaryArgs)" else ""}"
            }
          val approved =
            permissionEngine.requestUserApproval(
              projectId = resolvedContext.projectId,
              principal = resolvedContext.principal,
              capability = effectiveCapability,
              toolName = call.name,
              actionTitle = actionTitle,
              argumentsSummary =
                SensitiveDataRedactor.redact(
                  summaryArgs.ifBlank { call.argumentsJson.take(160) },
                  resolvedContext.knownSecrets,
                ),
              isSensitive = toolDef.isSensitive || toolDef.mayModifyExternalData || mustPromptAiModel,
              integrationId = resolvedContext.integrationId,
              integrationName = toolDef.integrationName,
              affectedTarget = toolDef.projectScopeId ?: resolvedContext.projectId,
              mayModifyExternalData = toolDef.mayModifyExternalData,
            )
          if (!approved) {
            return denyAndLog(
              call = call,
              context = resolvedContext,
              capability = effectiveCapability,
              reason = "User declined approval for MCP tool '${call.name}'.",
              now = now,
            )
          }
        }
      }
    }

    // Execute inside timeout-guarded child job registered for immediate revocation cancellation
    val timeoutMs = toolDef.timeoutMs.takeIf { it > 0L } ?: defaultTimeoutMs
    var opHandleId: String? = null
    return try {
      coroutineScope {
        val execJob: Job = coroutineContext[Job]!!
        opHandleId =
          permissionEngine.registerActiveOperation(
            principal = resolvedContext.principal,
            capability = effectiveCapability,
            projectId = resolvedContext.projectId,
            integrationId = resolvedContext.integrationId,
            onRevoke = {
              execJob.cancel(
                CancellationException("Permission for ${effectiveCapability.label} was revoked.")
              )
            },
          )
        withContext(Dispatchers.Default) {
          withTimeout(timeoutMs) {
            val rawOutcome = toolDef.handler.execute(call, argsObj, resolvedContext)
            val redactedJson =
              SensitiveDataRedactor.redact(rawOutcome.resultJson, resolvedContext.knownSecrets)
            val redactedTrace =
              rawOutcome.trace.copy(
                summary = SensitiveDataRedactor.redact(rawOutcome.trace.summary, resolvedContext.knownSecrets),
                argumentsSummary =
                  SensitiveDataRedactor.redact(rawOutcome.trace.argumentsSummary, resolvedContext.knownSecrets),
              )
            val outcomeStatus =
              when (redactedTrace.outcome) {
                ToolExecutionOutcome.FAILED -> AuditOutcome.FAILED
                ToolExecutionOutcome.REJECTED -> AuditOutcome.DENIED
                else -> AuditOutcome.COMPLETED
              }
            val eventType =
              when (redactedTrace.outcome) {
                ToolExecutionOutcome.FAILED, ToolExecutionOutcome.REJECTED -> SecurityAuditEventType.TOOL_FAILED
                else -> SecurityAuditEventType.TOOL_COMPLETED
              }
            auditLogger.logEvent(
              eventType = eventType,
              outcome = outcomeStatus,
              principal = resolvedContext.principal,
              projectId = resolvedContext.projectId,
              capability = effectiveCapability,
              integrationId = resolvedContext.integrationId,
              toolName = call.name,
              summary = redactedTrace.summary,
              knownSecrets = resolvedContext.knownSecrets,
            )
            GatewayToolResult(trace = redactedTrace, resultJson = redactedJson)
          }
        }
      }
    } catch (ce: CancellationException) {
      val reason = ce.message?.takeIf { it.isNotBlank() } ?: "Tool '${call.name}' cancelled due to permission revocation or timeout."
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_CANCELLED,
        outcome = AuditOutcome.CANCELLED,
        principal = resolvedContext.principal,
        projectId = resolvedContext.projectId,
        capability = effectiveCapability,
        integrationId = resolvedContext.integrationId,
        toolName = call.name,
        summary = reason,
        knownSecrets = resolvedContext.knownSecrets,
      )
      GatewayToolResult(
        trace =
          WorkspaceToolTrace(
            id = UUID.randomUUID().toString(),
            toolName = call.name,
            argumentsSummary = summaryArgs,
            outcome = ToolExecutionOutcome.REJECTED,
            summary = reason,
            timestampEpochMs = System.currentTimeMillis(),
          ),
        resultJson = JSONObject().put("error", reason).put("cancelled", true).toString(),
        wasCancelled = true,
      )
    } catch (e: Exception) {
      val safeMsg = SensitiveDataRedactor.redact(e.message ?: "Tool execution error.", resolvedContext.knownSecrets)
      failAndLog(call, resolvedContext, effectiveCapability, safeMsg, ToolExecutionOutcome.FAILED, System.currentTimeMillis())
    } finally {
      opHandleId?.let { permissionEngine.unregisterActiveOperation(it) }
    }
  }

  private suspend fun denyAndLog(
    call: ProviderToolCallRequest,
    context: ToolExecutionContext,
    capability: OasisCapability,
    reason: String,
    now: Long,
  ): GatewayToolResult {
    val safeReason = SensitiveDataRedactor.redact(reason, context.knownSecrets)
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.PERMISSION_DENIED,
      outcome = AuditOutcome.DENIED,
      principal = context.principal,
      projectId = context.projectId,
      capability = capability,
      integrationId = context.integrationId,
      toolName = call.name,
      summary = safeReason,
      knownSecrets = context.knownSecrets,
    )
    return GatewayToolResult(
      trace =
        WorkspaceToolTrace(
          id = UUID.randomUUID().toString(),
          toolName = call.name,
          argumentsSummary = summarizeArgs(call.argumentsJson),
          outcome = ToolExecutionOutcome.REJECTED,
          summary = safeReason,
          timestampEpochMs = now,
        ),
      resultJson = JSONObject().put("error", safeReason).put("rejected", true).put("denied", true).toString(),
      wasPermissionDenied = true,
    )
  }

  private suspend fun failAndLog(
    call: ProviderToolCallRequest,
    context: ToolExecutionContext,
    capability: OasisCapability,
    reason: String,
    outcome: ToolExecutionOutcome,
    now: Long,
  ): GatewayToolResult {
    val safeReason = SensitiveDataRedactor.redact(reason, context.knownSecrets)
    auditLogger.logEvent(
      eventType =
        if (outcome == ToolExecutionOutcome.REJECTED) SecurityAuditEventType.PERMISSION_DENIED
        else SecurityAuditEventType.TOOL_FAILED,
      outcome = if (outcome == ToolExecutionOutcome.REJECTED) AuditOutcome.DENIED else AuditOutcome.FAILED,
      principal = context.principal,
      projectId = context.projectId,
      capability = capability,
      integrationId = context.integrationId,
      toolName = call.name,
      summary = safeReason,
      knownSecrets = context.knownSecrets,
    )
    return GatewayToolResult(
      trace =
        WorkspaceToolTrace(
          id = UUID.randomUUID().toString(),
          toolName = call.name,
          argumentsSummary = summarizeArgs(call.argumentsJson),
          outcome = outcome,
          summary = safeReason,
          timestampEpochMs = now,
        ),
      resultJson =
        JSONObject()
          .put("error", safeReason)
          .apply { if (outcome == ToolExecutionOutcome.REJECTED) put("rejected", true) }
          .toString(),
    )
  }

  private fun registerBuiltInWorkspaceTools() {
    val inspectHandler =
      object : ToolHandler {
        override suspend fun execute(
          call: ProviderToolCallRequest,
          args: JSONObject,
          context: ToolExecutionContext,
        ): GatewayToolResult {
          val now = System.currentTimeMillis()
          return when (val res = context.gateway.inspectProjectConfig()) {
            is ProjectOperationResult.Success -> {
              val snap = res.data
              val filesRes = context.gateway.listAllFiles()
              val files = (filesRes as? ProjectOperationResult.Success)?.data.orEmpty()
              val manifests =
                files.filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) && isManifestPath(it.path) }
                  .map { it.path }
              val json =
                JSONObject()
                  .put("projectId", snap.projectId)
                  .put("name", snap.name)
                  .put("description", snap.description)
                  .put("type", snap.type.name)
                  .put("framework", snap.framework.name)
                  .put("runtime", snap.runtime)
                  .put("buildTarget", snap.buildTarget.name)
                  .put("buildCompatibility", snap.buildCompatibility.name)
                  .put("status", snap.status.name)
                  .put("activeBranch", snap.activeBranch ?: JSONObject.NULL)
                  .put("fileCount", snap.fileCount)
                  .put("directoryCount", snap.directoryCount)
                  .put("detectedManifests", JSONArray(manifests))
                  .toString()
              GatewayToolResult(
                trace =
                  WorkspaceToolTrace(
                    id = UUID.randomUUID().toString(),
                    toolName = call.name,
                    argumentsSummary = "",
                    outcome = ToolExecutionOutcome.INSPECTED,
                    summary = "Inspected ${snap.name} (${snap.fileCount} files)",
                    timestampEpochMs = now,
                  ),
                resultJson = json,
              )
            }
            is ProjectOperationResult.Error -> simpleError(call, res.message, now)
          }
        }
      }

    listOf("inspect_project", "inspect_project_config").forEach { toolName ->
      registerTool(
        RegisteredToolDefinition(
          name = toolName,
          requiredCapability = OasisCapability.READ_PROJECT_FILES,
          isSensitive = false,
          handler = inspectHandler,
        )
      )
    }

    registerTool(
      RegisteredToolDefinition(
        name = "list_files",
        requiredCapability = OasisCapability.READ_PROJECT_FILES,
        isSensitive = false,
        allowedParams = setOf("directoryPath"),
        pathParams = setOf("directoryPath"),
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val dir = args.optString("directoryPath", "").trim()
              val result =
                if (dir.isBlank()) context.gateway.listAllFiles() else context.gateway.listFiles(dir)
              return when (result) {
                is ProjectOperationResult.Success -> {
                  val entries = result.data.sortedBy { it.path.lowercase() }
                  val arr = JSONArray()
                  entries.forEach { file ->
                    arr.put(
                      JSONObject()
                        .put("path", file.path)
                        .put("isDirectory", file.isDirectory)
                        .put("sizeBytes", file.sizeBytes)
                        .apply {
                          if (!file.isDirectory && SecretFilePolicy.isSecretFilePath(file.path)) {
                            put("secretProtected", true)
                          }
                        }
                    )
                  }
                  val json =
                    JSONObject()
                      .put("directory", dir.ifBlank { "/" })
                      .put("count", entries.size)
                      .put("entries", arr)
                      .toString()
                  GatewayToolResult(
                    trace =
                      WorkspaceToolTrace(
                        id = UUID.randomUUID().toString(),
                        toolName = "list_files",
                        argumentsSummary = dir.ifBlank { "/" },
                        outcome = ToolExecutionOutcome.LISTED,
                        summary = "Listed ${entries.size} item(s) in ${dir.ifBlank { "root" }}",
                        timestampEpochMs = now,
                      ),
                    resultJson = json,
                  )
                }
                is ProjectOperationResult.Error -> simpleError(call, result.message, now)
              }
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "read_file",
        requiredCapability = OasisCapability.READ_PROJECT_FILES,
        isSensitive = false,
        requiredParams = setOf("path"),
        allowedParams = setOf("path"),
        pathParams = setOf("path"),
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validPath = ProjectValidation.validateRelativePath(args.optString("path").trim()).getOrThrow()
              if (context.unsavedOverrides.containsKey(validPath)) {
                val liveContent = context.unsavedOverrides[validPath].orEmpty()
                val truncated = liveContent.length > MAX_FILE_READ_CHARS
                val out =
                  if (truncated) liveContent.take(MAX_FILE_READ_CHARS) + "\n... [truncated]"
                  else liveContent
                val json =
                  JSONObject()
                    .put("path", validPath)
                    .put("unsavedEditorBuffer", true)
                    .put("truncated", truncated)
                    .put("charCount", liveContent.length)
                    .put("content", out)
                    .toString()
                return GatewayToolResult(
                  trace =
                    WorkspaceToolTrace(
                      id = UUID.randomUUID().toString(),
                      toolName = "read_file",
                      argumentsSummary = validPath,
                      outcome = ToolExecutionOutcome.READ,
                      summary = "Read $validPath (unsaved editor buffer, ${liveContent.length} chars)",
                      timestampEpochMs = now,
                    ),
                  resultJson = json,
                )
              }

              return when (val res = context.gateway.readFile(validPath)) {
                is ProjectOperationResult.Success -> {
                  val content = res.data.content.orEmpty()
                  val truncated = content.length > MAX_FILE_READ_CHARS
                  val out =
                    if (truncated) content.take(MAX_FILE_READ_CHARS) + "\n... [truncated]"
                    else content
                  val json =
                    JSONObject()
                      .put("path", res.data.path)
                      .put("unsavedEditorBuffer", false)
                      .put("truncated", truncated)
                      .put("charCount", content.length)
                      .put("content", out)
                      .toString()
                  GatewayToolResult(
                    trace =
                      WorkspaceToolTrace(
                        id = UUID.randomUUID().toString(),
                        toolName = "read_file",
                        argumentsSummary = res.data.path,
                        outcome = ToolExecutionOutcome.READ,
                        summary = "Read ${res.data.path} (${content.length} chars)",
                        timestampEpochMs = now,
                      ),
                    resultJson = json,
                  )
                }
                is ProjectOperationResult.Error -> simpleError(call, res.message, now)
              }
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "create_file",
        requiredCapability = OasisCapability.CREATE_PROJECT_FILES,
        isSensitive = false,
        requiredParams = setOf("path", "content"),
        allowedParams = setOf("path", "content"),
        pathParams = setOf("path"),
        stagesChangeOnly = true,
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validPath = ProjectValidation.validateRelativePath(args.optString("path").trim()).getOrThrow()
              val content = args.optString("content", "")
              val files = (context.gateway.listAllFiles() as? ProjectOperationResult.Success)?.data.orEmpty()
              val existing = files.firstOrNull { it.path == validPath }
              if (existing?.isDirectory == true) {
                return simpleRejected(call, "Target path is a directory: $validPath", now)
              }
              if (existing != null) {
                return simpleError(
                  call,
                  "File already exists: $validPath. Use edit_file to modify an existing file.",
                  now,
                )
              }
              context.stagedChanges[validPath] =
                PreparedFileChangeInput(
                  path = validPath,
                  operation = ChangeOperationType.CREATE,
                  proposedContent = content,
                )
              return GatewayToolResult(
                trace =
                  WorkspaceToolTrace(
                    id = UUID.randomUUID().toString(),
                    toolName = "create_file",
                    argumentsSummary = validPath,
                    outcome = ToolExecutionOutcome.STAGED_CHANGE,
                    summary = "Staged new file $validPath for user review",
                    timestampEpochMs = now,
                  ),
                resultJson =
                  JSONObject()
                    .put("staged", true)
                    .put("operation", "CREATE")
                    .put("path", validPath)
                    .put("message", "Staged in Oasis Change Review for explicit user approval.")
                    .toString(),
              )
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "edit_file",
        requiredCapability = OasisCapability.MODIFY_PROJECT_FILES,
        isSensitive = false,
        requiredParams = setOf("path", "content"),
        allowedParams = setOf("path", "content"),
        pathParams = setOf("path"),
        stagesChangeOnly = true,
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validPath = ProjectValidation.validateRelativePath(args.optString("path").trim()).getOrThrow()
              val content = args.optString("content", "")
              val files = (context.gateway.listAllFiles() as? ProjectOperationResult.Success)?.data.orEmpty()
              val existing =
                files.firstOrNull { it.path == validPath }
                  ?: return simpleError(
                    call,
                    "File not found: $validPath. Use create_file to create a new file.",
                    now,
                  )
              if (existing.isDirectory) {
                return simpleRejected(call, "Cannot edit a directory: $validPath", now)
              }
              context.stagedChanges[validPath] =
                PreparedFileChangeInput(
                  path = validPath,
                  operation = ChangeOperationType.MODIFY,
                  proposedContent = content,
                )
              return GatewayToolResult(
                trace =
                  WorkspaceToolTrace(
                    id = UUID.randomUUID().toString(),
                    toolName = "edit_file",
                    argumentsSummary = validPath,
                    outcome = ToolExecutionOutcome.STAGED_CHANGE,
                    summary = "Staged edit to $validPath for user review",
                    timestampEpochMs = now,
                  ),
                resultJson =
                  JSONObject()
                    .put("staged", true)
                    .put("operation", "MODIFY")
                    .put("path", validPath)
                    .put("message", "Staged in Oasis Change Review for explicit user approval.")
                    .toString(),
              )
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "rename_file",
        requiredCapability = OasisCapability.MODIFY_PROJECT_FILES,
        isSensitive = false,
        requiredParams = setOf("oldPath", "newName"),
        allowedParams = setOf("oldPath", "newName"),
        pathParams = setOf("oldPath"),
        stagesChangeOnly = true,
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validOldPath = ProjectValidation.validateRelativePath(args.optString("oldPath").trim()).getOrThrow()
              val newName = args.optString("newName").trim()
              if (newName.contains('/') || newName.contains('\\')) {
                return simpleRejected(call, "Target file name cannot contain path separators.", now)
              }
              val validNewName =
                ProjectValidation.validateRelativePath(newName).getOrElse { err ->
                  return simpleRejected(call, err.message ?: "Invalid target file name.", now)
                }
              val parent = validOldPath.substringBeforeLast('/', "")
              val targetPath = if (parent.isEmpty()) validNewName else "$parent/$validNewName"
              if (SecretFilePolicy.isSecretFilePath(targetPath)) {
                return simpleRejected(call, SecretFilePolicy.secretBlockReason(targetPath), now)
              }
              val files = (context.gateway.listAllFiles() as? ProjectOperationResult.Success)?.data.orEmpty()
              val existing =
                files.firstOrNull { it.path == validOldPath }
                  ?: return simpleError(call, "File not found to rename: $validOldPath", now)
              if (existing.isDirectory) {
                return simpleRejected(
                  call,
                  "Renaming folders via AI tool is blocked; rename individual files or use Manual mode.",
                  now,
                )
              }
              if (files.any { it.path == targetPath }) {
                return simpleError(call, "Target path already exists: $targetPath", now)
              }
              val currentContent =
                context.unsavedOverrides[validOldPath]
                  ?: (context.gateway.readFile(validOldPath) as? ProjectOperationResult.Success)?.data?.content
                  ?: existing.content.orEmpty()

              context.stagedChanges[validOldPath] =
                PreparedFileChangeInput(
                  path = validOldPath,
                  operation = ChangeOperationType.DELETE,
                  proposedContent = null,
                )
              context.stagedChanges[targetPath] =
                PreparedFileChangeInput(
                  path = targetPath,
                  operation = ChangeOperationType.CREATE,
                  proposedContent = currentContent,
                )
              return GatewayToolResult(
                trace =
                  WorkspaceToolTrace(
                    id = UUID.randomUUID().toString(),
                    toolName = "rename_file",
                    argumentsSummary = "$validOldPath -> $targetPath",
                    outcome = ToolExecutionOutcome.STAGED_CHANGE,
                    summary = "Staged rename $validOldPath -> $targetPath for user review",
                    timestampEpochMs = now,
                  ),
                resultJson =
                  JSONObject()
                    .put("staged", true)
                    .put("operation", "RENAME")
                    .put("oldPath", validOldPath)
                    .put("newPath", targetPath)
                    .put("message", "Staged delete+create pair in Oasis Change Review.")
                    .toString(),
              )
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "delete_file",
        requiredCapability = OasisCapability.DELETE_PROJECT_FILES,
        isSensitive = true,
        requiredParams = setOf("path"),
        allowedParams = setOf("path"),
        pathParams = setOf("path"),
        stagesChangeOnly = true,
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validPath = ProjectValidation.validateRelativePath(args.optString("path").trim()).getOrThrow()
              val files = (context.gateway.listAllFiles() as? ProjectOperationResult.Success)?.data.orEmpty()
              val existing =
                files.firstOrNull { it.path == validPath }
                  ?: return simpleError(call, "File not found: $validPath", now)
              if (existing.isDirectory) {
                return simpleRejected(
                  call,
                  "Deleting entire directories via AI tool is blocked for safety; delete specific files or use Manual mode.",
                  now,
                )
              }
              context.stagedChanges[validPath] =
                PreparedFileChangeInput(
                  path = validPath,
                  operation = ChangeOperationType.DELETE,
                  proposedContent = null,
                )
              return GatewayToolResult(
                trace =
                  WorkspaceToolTrace(
                    id = UUID.randomUUID().toString(),
                    toolName = "delete_file",
                    argumentsSummary = validPath,
                    outcome = ToolExecutionOutcome.STAGED_CHANGE,
                    summary = "Staged deletion of $validPath for user confirmation",
                    timestampEpochMs = now,
                  ),
                resultJson =
                  JSONObject()
                    .put("staged", true)
                    .put("operation", "DELETE")
                    .put("path", validPath)
                    .put("message", "Staged deletion in Oasis Change Review for explicit user confirmation.")
                    .toString(),
              )
            }
          },
      )
    )

    registerTool(
      RegisteredToolDefinition(
        name = "create_directory",
        requiredCapability = OasisCapability.CREATE_PROJECT_FILES,
        isSensitive = false,
        requiredParams = setOf("path"),
        allowedParams = setOf("path"),
        pathParams = setOf("path"),
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              val now = System.currentTimeMillis()
              val validPath = ProjectValidation.validateRelativePath(args.optString("path").trim()).getOrThrow()
              return when (val res = context.gateway.createDirectory(validPath)) {
                is ProjectOperationResult.Success ->
                  GatewayToolResult(
                    trace =
                      WorkspaceToolTrace(
                        id = UUID.randomUUID().toString(),
                        toolName = "create_directory",
                        argumentsSummary = res.data.path,
                        outcome = ToolExecutionOutcome.CREATED_DIRECTORY,
                        summary = "Created directory ${res.data.path}",
                        timestampEpochMs = now,
                      ),
                    resultJson =
                      JSONObject().put("created", true).put("path", res.data.path).toString(),
                  )
                is ProjectOperationResult.Error -> simpleError(call, res.message, now)
              }
            }
          },
      )
    )
  }

  private fun simpleError(
    call: ProviderToolCallRequest,
    message: String,
    timestamp: Long,
  ): GatewayToolResult =
    GatewayToolResult(
      trace =
        WorkspaceToolTrace(
          id = UUID.randomUUID().toString(),
          toolName = call.name,
          argumentsSummary = summarizeArgs(call.argumentsJson),
          outcome = ToolExecutionOutcome.FAILED,
          summary = message,
          timestampEpochMs = timestamp,
        ),
      resultJson = JSONObject().put("error", message).toString(),
    )

  private fun simpleRejected(
    call: ProviderToolCallRequest,
    message: String,
    timestamp: Long,
  ): GatewayToolResult =
    GatewayToolResult(
      trace =
        WorkspaceToolTrace(
          id = UUID.randomUUID().toString(),
          toolName = call.name,
          argumentsSummary = summarizeArgs(call.argumentsJson),
          outcome = ToolExecutionOutcome.REJECTED,
          summary = message,
          timestampEpochMs = timestamp,
        ),
      resultJson = JSONObject().put("error", message).put("rejected", true).toString(),
    )

  companion object {
    const val MAX_TOOL_ARGS_CHARS = 180_000
    const val MAX_FILE_READ_CHARS = 32_000

    fun summarizeArgs(rawJson: String): String {
      val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return rawJson.take(60)
      val path = obj.optString("path").takeIf { it.isNotBlank() }
      if (path != null) return path
      val dir = obj.optString("directoryPath").takeIf { it.isNotBlank() }
      if (dir != null) return dir
      val oldPath = obj.optString("oldPath").takeIf { it.isNotBlank() }
      val newName = obj.optString("newName").takeIf { it.isNotBlank() }
      if (oldPath != null && newName != null) return "$oldPath -> $newName"
      return rawJson.take(60)
    }

    fun isManifestPath(path: String): Boolean {
      val file = path.substringAfterLast('/').lowercase()
      return file in setOf(
        "oasis.project.json",
        "package.json",
        "tsconfig.json",
        "build.gradle.kts",
        "build.gradle",
        "settings.gradle.kts",
        "androidmanifest.xml",
        "requirements.txt",
        "pyproject.toml",
        "cmakelists.txt",
        "project.godot",
        "cargo.toml",
        "go.mod",
      )
    }
  }
}
