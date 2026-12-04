package com.example.data.teams

import com.example.data.providers.UsageTrackingService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.data.security.SecretFilePolicy
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.ConservativeTokenizer
import com.example.data.workspace.ContextBudgetManager
import com.example.data.workspace.FittedContextPayload
import com.example.data.workspace.ModelContextCatalog
import com.example.data.workspace.ProjectConfigSnapshot
import com.example.domain.model.AIProvider
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.Project
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderUsageMetadata
import com.example.domain.model.TeamCostEstimate
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamMemberUsage
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamUsageSummary
import com.example.domain.model.UsageSource
import java.util.Locale
import java.util.UUID

/**
 * Coordinates team templates (ensuring the default exact 2-member Implementer + Debugger team),
 * selective per-member context assembly via [ContextBudgetManager] + [ModelContextCatalog],
 * pre-run cost estimation, and live request/token/spend/retry enforcement.
 */
class TeamContextAndBudgetCoordinator(
  private val projectRepository: ProjectRepository,
) {

  suspend fun ensureDefaultTeamExists(providers: List<AIProvider>): TeamDefinition {
    val existing = projectRepository.getTeamDefinitions()
    val existingDefault = existing.firstOrNull { it.id == TeamDefinition.DEFAULT_TEAM_ID }
    if (existingDefault != null && existingDefault.members.isNotEmpty()) {
      return existingDefault
    }

    val firstHealthyProvider = providers.firstOrNull { p -> p.enabled && p.configs.any { it.enabled } }
    val firstConfig = firstHealthyProvider?.configs?.firstOrNull { it.enabled }
    val firstModel =
      firstConfig?.let { cfg ->
        firstHealthyProvider.models.firstOrNull { it.configId == cfg.id && it.enabled && it.isDefault }
          ?: firstHealthyProvider.models.firstOrNull { it.configId == cfg.id && it.enabled }
      }

    val created =
      TeamDefinition.createDefaultTeam(
        id = TeamDefinition.DEFAULT_TEAM_ID,
        name = "Core Dev Team",
        implementerProviderId = firstHealthyProvider?.id.orEmpty(),
        implementerProviderName = firstHealthyProvider?.name ?: "Unassigned Provider",
        implementerConfigId = firstConfig?.id.orEmpty(),
        implementerConfigLabel = firstConfig?.label ?: "Select config",
        implementerModelId = firstModel?.modelId.orEmpty(),
        implementerModelDisplayName = firstModel?.displayName ?: "Select model",
      )
    projectRepository.saveTeamDefinition(created)
    return created
  }

  fun resolveConfiguredModel(
    providers: List<AIProvider>,
    member: TeamMemberConfig,
  ): ProviderModel? =
    providers
      .flatMap { it.models }
      .firstOrNull {
        it.configId == member.configId && it.modelId == member.modelId
      }

  fun buildMemberTaskPayload(
    config: ProjectConfigSnapshot,
    allFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    member: TeamMemberConfig,
    roleForTask: TeamRole,
    task: TeamTask,
    session: TeamSession,
    liveLoopMessages: List<ProviderChatMessage>,
    tools: List<ProviderToolSpec>,
    modelId: String,
    modelDisplayName: String,
    configuredContextWindowTokens: Int?,
    exactProviderInputTokens: Int? = null,
    aggressiveCompression: Boolean = false,
    skillsCatalogText: String = "",
    activeSkillsText: String = "",
    activeSkillSlugs: List<String> = emptyList(),
  ): FittedContextPayload {
    val relevantPaths =
      buildSet {
        task.relevantFiles
          .filterNot { SecretFilePolicy.isSecretFilePath(it) }
          .forEach { add(it) }
        if (roleForTask.isVerificationRole || roleForTask == TeamRole.POLISHER || roleForTask == TeamRole.HEAD) {
          session.tasks
            .flatMap { it.relevantFiles }
            .filterNot { SecretFilePolicy.isSecretFilePath(it) }
            .take(8)
            .forEach { add(it) }
        }
      }

    val selectiveMessages = buildSelectiveAgentHistory(session, member, roleForTask, task)
    val fitted =
      ContextBudgetManager.prepareAndFitBudget(
        config = config,
        allFiles = allFiles,
        explicitIncludedPaths = relevantPaths,
        unsavedOverrides = unsavedOverrides,
        conversationHistory = selectiveMessages,
        liveLoopMessages = liveLoopMessages,
        nativeToolsEnabled = tools.isNotEmpty(),
        tools = tools,
        modelId = modelId,
        modelDisplayName = modelDisplayName,
        configuredContextWindowTokens = configuredContextWindowTokens,
        exactProviderInputTokens = exactProviderInputTokens,
        aggressiveCompression = aggressiveCompression,
        skillsCatalogText = skillsCatalogText,
        activeSkillsText = activeSkillsText,
        activeSkillSlugs = activeSkillSlugs,
      )

    val roleDirective =
      buildRoleSystemDirective(
        member = member,
        role = roleForTask,
        task = task,
        session = session,
        hasMcpTools = member.canUseMcp && tools.any { it.name.startsWith("mcp__") && !it.name.startsWith("mcp__mother") },
        hasMotherTools = member.canUseMother && tools.any { it.name.startsWith("mcp__mother") || it.name.startsWith("mother_") },
      )
    val mergedSystemPrompt = "$roleDirective\n\n${fitted.systemPrompt}"
    val resolvedLimit = ModelContextCatalog.resolveLimit(modelId, configuredContextWindowTokens).tokens
    val isHydrogen4 = modelId.lowercase(Locale.US).let { it.contains("hydrogen") && it.contains("4") }
    val modelLimit =
      if (isHydrogen4) minOf(resolvedLimit, ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT)
      else resolvedLimit
    val directiveExtraTokens = ConservativeTokenizer.estimateTokens(roleDirective) + 8
    val updatedRequired = fitted.breakdown.totalRequiredTokens + directiveExtraTokens
    val updatedTotalInput = fitted.breakdown.totalInputTokens + directiveExtraTokens
    val updatedExceeds = updatedRequired > modelLimit
    val updatedRemaining = (modelLimit - updatedRequired).coerceAtLeast(0)
    val updatedUtil =
      if (modelLimit > 0) (updatedRequired.toFloat() / modelLimit.toFloat()).coerceIn(0f, 1.5f)
      else 1f

    val updatedBreakdown =
      fitted.breakdown.copy(
        modelContextLimit = modelLimit,
        contextLimitSourceLabel =
          if (isHydrogen4) "Hydrogen 4 strict limit (1M)"
          else fitted.breakdown.contextLimitSourceLabel,
        systemInstructionsTokens = fitted.breakdown.systemInstructionsTokens + directiveExtraTokens,
        totalInputTokens = updatedTotalInput,
        totalRequiredTokens = updatedRequired,
        remainingTokens = updatedRemaining,
        utilizationFraction = updatedUtil,
        exceedsLimit = updatedExceeds,
      )

    return fitted.copy(
      systemPrompt = mergedSystemPrompt,
      breakdown = updatedBreakdown,
    )
  }

  private fun buildSelectiveAgentHistory(
    session: TeamSession,
    member: TeamMemberConfig,
    role: TeamRole,
    task: TeamTask,
  ): List<ProjectAiMessage> {
    val history = mutableListOf<ProjectAiMessage>()
    val now = System.currentTimeMillis()
    history +=
      ProjectAiMessage(
        id = "team_goal_${session.id}_${task.id}",
        projectId = session.projectId,
        conversationId = session.id,
        role = ProjectAiRole.USER,
        content =
          buildString {
            if (!session.isMasterLooping) {
              appendLine("ORIGINAL USER REQUEST:")
              appendLine(session.userPrompt.trim())
              appendLine()
            } else if (role == TeamRole.HEAD) {
              appendLine("ORIGINAL USER VISION (HEAD SUPERVISOR ONLY):")
              appendLine(session.userPrompt.trim())
              appendLine()
            } else {
              val brief = task.headGeneratedBrief?.takeIf { it.isNotBlank() }
              if (brief != null) {
                appendLine(brief)
                appendLine()
              }
            }
            appendLine("ASSIGNED TASK [${task.priority.displayName}] (#${task.orderIndex + 1}): ${task.title}")
            appendLine("Required Role: ${role.displayName}")
            appendLine(task.description.trim())
            task.acceptanceCriteria?.takeIf { it.isNotBlank() }?.let { ac ->
              appendLine()
              appendLine("Acceptance Criteria:\n$ac")
            }
            task.assignedTests?.takeIf { it.isNotBlank() }?.let { tests ->
              appendLine("Expected Testing: $tests")
            }
            if (task.relevantFiles.isNotEmpty()) {
              appendLine("Relevant files: ${task.relevantFiles.joinToString(", ")}")
            }
          }.trim(),
        createdAtEpochMs = now,
      )

    // Restore latest Master Looping context checkpoint for this member when context rotated
    if (session.isMasterLooping) {
      val checkpoint =
        session.masterLoopState.contextCheckpoints.lastOrNull { it.memberId == member.memberId }
      if (checkpoint != null) {
        history +=
          ProjectAiMessage(
            id = "team_ckpt_${checkpoint.id}",
            projectId = session.projectId,
            conversationId = session.id,
            role = ProjectAiRole.SYSTEM,
            content =
              buildString {
                appendLine("RESTORED CONTEXT CHECKPOINT (Cycle ${checkpoint.cycleNumber}):")
                appendLine(checkpoint.summarizedWork)
                if (checkpoint.settledDecisions.isNotEmpty()) {
                  appendLine("Settled decisions: ${checkpoint.settledDecisions.joinToString("; ")}")
                }
                if (checkpoint.unresolvedIssues.isNotEmpty()) {
                  appendLine("Remaining work: ${checkpoint.unresolvedIssues.joinToString("; ")}")
                }
              }.trim(),
            createdAtEpochMs = now,
          )
      }
    }

    // Decisions shared across the team so members do not violate settled architecture
    if (session.decisions.isNotEmpty()) {
      val decText =
        session.decisions.takeLast(8).joinToString("\n") { d ->
          "- [${d.actorLabel}] ${d.decisionTitle}: ${d.rationale.take(220)}"
        }
      history +=
        ProjectAiMessage(
          id = "team_decisions_${session.id}",
          projectId = session.projectId,
          conversationId = session.id,
          role = ProjectAiRole.SYSTEM,
          content = "Settled Team Decisions:\n$decText",
          createdAtEpochMs = now,
        )
    }

    // Selective relevant messages instead of dumping full unrelated histories
    val relevantMsgs =
      session.messages.filter { msg ->
        msg.taskId == task.id ||
          msg.toMemberId == member.memberId ||
          msg.fromMemberId == member.memberId ||
          role.isVerificationRole ||
          role == TeamRole.HEAD ||
          role == TeamRole.POLISHER
      }.takeLast(if (role.isVerificationRole || role == TeamRole.HEAD) 12 else 6)

    if (relevantMsgs.isNotEmpty()) {
      val msgSummary =
        relevantMsgs.joinToString("\n") { m ->
          "[${m.type.displayLabel} | ${m.fromMemberName}]: ${m.summary}${
            if (m.details.isNotBlank()) " — ${m.details.take(360)}" else ""
          }"
        }
      history +=
        ProjectAiMessage(
          id = "team_msgs_${session.id}_${task.id}",
          projectId = session.projectId,
          conversationId = session.id,
          role = ProjectAiRole.SYSTEM,
          content = "Relevant Team Coordination Context:\n$msgSummary",
          createdAtEpochMs = now,
        )
    }

    // For independent verification roles, explicitly include changed files + current diagnostics/test facts
    if (role.isVerificationRole) {
      val completedImplEvidence =
        session.tasks
          .filter { !it.requiredRole.isVerificationRole && !it.completionEvidence.isNullOrBlank() }
          .takeLast(6)
          .joinToString("\n") { t ->
            "- Task '${t.title}': files=[${t.relevantFiles.joinToString(", ")}], evidence=${t.completionEvidence?.take(280)}"
          }
      if (completedImplEvidence.isNotBlank()) {
        val targetHeading =
          if (session.isMasterLooping) {
            "INDEPENDENT VERIFICATION TARGET:\nVerify against HEAD ACCEPTANCE CRITERIA + ACTUAL WORKSPACE FILES + DIAGNOSTICS (never trust Implementer summary alone)."
          } else {
            "INDEPENDENT VERIFICATION TARGET:\nVerify against ORIGINAL USER REQUEST + ACTUAL WORKSPACE FILES + DIAGNOSTICS (never trust Implementer summary alone)."
          }
        history +=
          ProjectAiMessage(
            id = "team_verify_ctx_${session.id}_${task.id}",
            projectId = session.projectId,
            conversationId = session.id,
            role = ProjectAiRole.SYSTEM,
            content = "$targetHeading\n$completedImplEvidence",
            createdAtEpochMs = now,
          )
      }
    }

    return history
  }

  fun buildRoleSystemDirective(
    member: TeamMemberConfig,
    role: TeamRole,
    task: TeamTask,
    session: TeamSession,
    hasMcpTools: Boolean,
    hasMotherTools: Boolean,
  ): String = buildString {
    appendLine("TEAM MEMBER IDENTITY & ROLE BOUNDARY:")
    appendLine("- You are '${member.customName}' (Member ID: ${member.memberId})")
    appendLine("- ROLE: ${role.displayName} (Assigned roles: ${member.effectiveRolesLabel})")
    appendLine("- Provider/Model: ${member.providerName} · ${member.modelDisplayName} (${member.modelId})")
    appendLine("- File Modification Permission: ${if (member.canEditFiles) "ALLOWED via staged Oasis Change Review" else "READ-ONLY (do NOT emit or invoke file edits)"}")
    appendLine("- External MCP Tools Permission: ${if (hasMcpTools) "ALLOWED (bounded by security policy)" else "DISABLED for this member"}")
    appendLine("- Mother Visual Pointer Permission: ${if (hasMotherTools) "ALLOWED (bounded by active locks & permissions)" else "DISABLED for this member"}")
    if (member.customInstructions.isNotBlank()) {
      appendLine("- Member Custom Instructions: ${member.customInstructions.trim()}")
    }
    appendLine()
    appendLine("ROLE RULES FOR ${role.displayName.uppercase(Locale.US)}:")
    when (role) {
      TeamRole.PLANNER -> {
        appendLine("1. Analyze the user goal and actual project tree cleanly.")
        appendLine("2. Output concrete architecture plan, task breakdown JSON or structured steps, dependency ordering, and risk notes.")
        appendLine("3. Do NOT edit files unless you explicitly also hold Implementer/Polisher editing permission.")
      }
      TeamRole.IMPLEMENTER -> {
        appendLine("1. Modify ONLY the files required for your assigned task: ${task.relevantFiles.ifEmpty { listOf("(inspect workspace first)") }.joinToString(", ")}.")
        appendLine("2. Use `create_file` / `edit_file` tools OR `oasis-file:` blocks; never overwrite teammates' concurrent edits or unrelated modules.")
        appendLine("3. You CANNOT certify your own work as final or verified; verification is performed independently.")
      }
      TeamRole.DEBUGGER -> {
        appendLine("1. Inspect the original user prompt, actual source files, staged/applied changes, diagnostics, and tests independently.")
        appendLine("2. Report concrete defects with file paths and line/symbol evidence, or explicitly state PASS ONLY if verified.")
        appendLine("3. Start your verdict with 'VERDICT: PASS' or 'VERDICT: FAIL' and list verified findings.")
      }
      TeamRole.TESTER -> {
        appendLine("1. Test functional behavior, boundary cases, empty/malformed inputs, concurrency/state transitions strictly in scope.")
        appendLine("2. Distinguish genuinely executed/observed checks from static code-inspection findings.")
        appendLine("3. Start your verdict with 'VERDICT: PASS' or 'VERDICT: FAIL'.")
      }
      TeamRole.PENTESTER -> {
        appendLine("1. Perform security review strictly within the active authorized workspace scope (no out-of-scope external targets).")
        appendLine("2. Check auth/authorization boundaries, secret handling, injection, traversal, insecure storage, and untrusted input paths.")
        appendLine("3. Clearly mark each item as [VERIFIED] vs [THEORETICAL]. Start verdict with 'VERDICT: PASS' or 'VERDICT: FAIL'.")
      }
      TeamRole.POLISHER -> {
        appendLine("1. Refine UX clarity, accessibility labels/touch targets, spacing, error handling, and code cleanliness.")
        appendLine("2. Do NOT refactor unrelated architecture or alter settled product behavior.")
      }
      TeamRole.HEAD -> {
        appendLine("1. Supervise team progress, coordinate role assignments, prevent duplicate work, and synthesize evidence.")
        appendLine("2. Never silently override failed diagnostics, unresolved conflicts, or skipped verification roles.")
        appendLine("3. Never run Git push or deployment operations (${session.executionPolicy.allowHeadGitOperations}/${session.executionPolicy.allowHeadDeploymentOperations}) unless explicitly authorized.")
      }
    }
  }

  fun estimateTeamCost(
    team: TeamDefinition,
    project: Project,
    files: List<ProjectFile>,
    prompt: String,
    providers: List<AIProvider>,
  ): TeamCostEstimate {
    val safeNonDir = files.filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
    val sampleChars =
      prompt.length +
        project.description.length +
        safeNonDir.take(8).sumOf { (it.content?.length ?: 0).coerceAtMost(4_000) } +
        2_000
    val estPromptTokensPerReq =
      ConservativeTokenizer.estimateTokens("a".repeat(sampleChars.coerceAtLeast(400)))
    val estOutputTokensPerReq = 750

    val activeMembers = team.members.filter { it.enabled && it.modelId.isNotBlank() }
    val expectedReqs =
      activeMembers.sumOf { member ->
        var steps = 1
        if (TeamRole.IMPLEMENTER in member.roles || TeamRole.POLISHER in member.roles) steps += 1
        if (TeamRole.HEAD in member.roles) steps += 1
        steps
      }.coerceAtLeast(1)
    val maxReqs = (expectedReqs * team.executionPolicy.maxRetries.coerceAtLeast(1) + 2)
      .coerceAtMost(team.executionPolicy.maxTotalRequests)

    val totalInEst = estPromptTokensPerReq.toLong() * expectedReqs
    val totalOutEst = estOutputTokensPerReq.toLong() * expectedReqs

    var pricedMembers = 0
    var unpricedMembers = 0
    var costAccum = 0.0

    activeMembers.forEach { member ->
      val modelMeta = resolveConfiguredModel(providers, member)
      val inRate = modelMeta?.inputCostPer1MTokensUsd
      val outRate = modelMeta?.outputCostPer1MTokensUsd
      if ((inRate != null && inRate >= 0.0) || (outRate != null && outRate >= 0.0)) {
        pricedMembers++
        val memberReqs = if (TeamRole.IMPLEMENTER in member.roles) 2 else 1
        val memberIn = estPromptTokensPerReq.toDouble() * memberReqs
        val memberOut = estOutputTokensPerReq.toDouble() * memberReqs
        costAccum += (memberIn / 1_000_000.0) * (inRate ?: 0.0) +
          (memberOut / 1_000_000.0) * (outRate ?: 0.0)
      } else {
        unpricedMembers++
      }
    }

    val totalCost = if (pricedMembers > 0) costAccum else null
    val requiresConfirm =
      team.executionPolicy.requirePreRunConfirmation &&
        (totalCost == null || totalCost >= team.executionPolicy.requireConfirmationAboveUsd || activeMembers.size >= 3)

    val summary =
      buildString {
        append("${activeMembers.size} active member(s), ~$expectedReqs–$maxReqs requests, ")
        append("~${UsageTrackingService.formatCount(totalInEst + totalOutEst)} est. tokens. ")
        if (totalCost != null) {
          append("Est. cost: ${UsageTrackingService.formatUsd(totalCost)}")
          if (unpricedMembers > 0) append(" (+ $unpricedMembers unpriced model(s))")
        } else {
          append("Cost unavailable (no model pricing configured).")
        }
      }

    return TeamCostEstimate(
      estimatedInputTokensTotal = totalInEst,
      estimatedOutputTokensTotal = totalOutEst,
      estimatedMinRequests = expectedReqs,
      estimatedMaxRequests = maxReqs,
      estimatedCostUsd = totalCost,
      pricedMemberCount = pricedMembers,
      unpricedMemberCount = unpricedMembers,
      requiresConfirmation = requiresConfirm,
      summaryText = summary,
    )
  }

  fun checkBudgetBeforeRequest(
    member: TeamMemberConfig,
    usage: TeamUsageSummary,
    policy: TeamExecutionPolicy,
  ): String? {
    if (usage.totalRequests >= policy.maxTotalRequests) {
      return "Paused: team maxTotalRequests limit reached (${usage.totalRequests}/${policy.maxTotalRequests})."
    }
    val maxTeamSpend = policy.maxTotalSpendUsd
    val currentTeamSpend = usage.estimatedCostUsd
    if (maxTeamSpend != null && maxTeamSpend > 0.0 && currentTeamSpend != null && currentTeamSpend >= maxTeamSpend) {
      return String.format(
        Locale.US,
        "Paused: team spend budget reached ($%.4f / $%.2f).",
        currentTeamSpend,
        maxTeamSpend,
      )
    }
    val memberUsage = usage.memberUsages[member.memberId]
    val maxMemberReq = member.maxMemberRequests
    if (maxMemberReq != null && maxMemberReq > 0 && (memberUsage?.requestCount ?: 0) >= maxMemberReq) {
      return "Member ${member.customName} reached per-member request cap (${memberUsage?.requestCount ?: 0}/$maxMemberReq)."
    }
    val maxMemberSpend = member.maxMemberSpendUsd
    val currentMemberSpend = memberUsage?.estimatedCostUsd
    if (maxMemberSpend != null && maxMemberSpend > 0.0 && currentMemberSpend != null && currentMemberSpend >= maxMemberSpend) {
      return String.format(
        Locale.US,
        "Member %s reached per-member spend cap ($%.4f / $%.2f).",
        member.customName,
        currentMemberSpend,
        maxMemberSpend,
      )
    }
    return null
  }

  fun recordMemberUsage(
    summary: TeamUsageSummary,
    member: TeamMemberConfig,
    modelMeta: ProviderModel?,
    providerUsage: ProviderUsageMetadata?,
    promptChars: Int,
    completionChars: Int,
    succeeded: Boolean,
    retryDelta: Int = 0,
    mcpCallDelta: Int = 0,
    generationCreditDelta: Double = 0.0,
    budgetBreakdown: ContextBudgetBreakdown? = null,
    failoverHop: FailoverHopRecord? = null,
    statusMessage: String? = null,
    activeModelIdOverride: String? = null,
    activeModelNameOverride: String? = null,
    activeProviderNameOverride: String? = null,
  ): TeamUsageSummary {
    val rec =
      UsageTrackingService.buildTokenUsageRecord(
        model = modelMeta,
        providerUsage = providerUsage,
        promptCharsEstimate = promptChars,
        completionCharsEstimate = completionChars,
        requestSucceeded = succeeded,
      )

    val prev =
      summary.memberUsages[member.memberId]
        ?: TeamMemberUsage(
          memberId = member.memberId,
          memberName = member.customName,
          providerName = activeProviderNameOverride ?: member.providerName,
          modelId = activeModelIdOverride ?: member.modelId,
          activeModelDisplayName = activeModelNameOverride ?: member.modelDisplayName,
        )

    val addActualIn = if (rec.usageSource == UsageSource.ACTUAL_REPORTED) (rec.inputTokens ?: 0).toLong() else 0L
    val addActualOut = if (rec.usageSource == UsageSource.ACTUAL_REPORTED) (rec.outputTokens ?: 0).toLong() else 0L
    val addEstIn = if (rec.usageSource == UsageSource.ESTIMATED) (rec.inputTokens ?: 0).toLong() else 0L
    val addEstOut = if (rec.usageSource == UsageSource.ESTIMATED) (rec.outputTokens ?: 0).toLong() else 0L

    val mergedUsageSource =
      when {
        prev.usageSource == UsageSource.ACTUAL_REPORTED || rec.usageSource == UsageSource.ACTUAL_REPORTED ->
          UsageSource.ACTUAL_REPORTED
        prev.usageSource == UsageSource.ESTIMATED || rec.usageSource == UsageSource.ESTIMATED ->
          UsageSource.ESTIMATED
        else -> UsageSource.UNAVAILABLE
      }

    val mergedCost: Double? =
      when {
        prev.estimatedCostUsd != null && rec.estimatedCostUsd != null -> prev.estimatedCostUsd + rec.estimatedCostUsd
        prev.estimatedCostUsd != null -> prev.estimatedCostUsd
        else -> rec.estimatedCostUsd
      }

    val mergedCostSource =
      if (mergedCost != null) CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES
      else CostEstimationSource.UNAVAILABLE

    val nextMember =
      prev.copy(
        providerName = activeProviderNameOverride ?: prev.providerName,
        modelId = activeModelIdOverride ?: prev.modelId,
        activeModelDisplayName = activeModelNameOverride ?: prev.activeModelDisplayName,
        requestCount = prev.requestCount + 1,
        failedRequests = prev.failedRequests + if (succeeded) 0 else 1,
        retryCount = prev.retryCount + retryDelta.coerceAtLeast(0),
        actualInputTokens = prev.actualInputTokens + addActualIn,
        actualOutputTokens = prev.actualOutputTokens + addActualOut,
        estimatedInputTokens = prev.estimatedInputTokens + addEstIn,
        estimatedOutputTokens = prev.estimatedOutputTokens + addEstOut,
        usageSource = mergedUsageSource,
        estimatedCostUsd = mergedCost,
        costSource = mergedCostSource,
        mcpCallCount = prev.mcpCallCount + mcpCallDelta.coerceAtLeast(0),
        generationCreditsUsed = prev.generationCreditsUsed + generationCreditDelta.coerceAtLeast(0.0),
        lastBudgetBreakdown = budgetBreakdown ?: prev.lastBudgetBreakdown,
        failoverHops = if (failoverHop != null) prev.failoverHops + failoverHop else prev.failoverHops,
        activeStatusMessage = statusMessage ?: prev.activeStatusMessage,
      )

    val nextMap = summary.memberUsages.toMutableMap().apply { put(member.memberId, nextMember) }
    val totalActual = nextMap.values.sumOf { it.actualInputTokens + it.actualOutputTokens }
    val totalEst = nextMap.values.sumOf { it.estimatedInputTokens + it.estimatedOutputTokens }
    val priced = nextMap.values.mapNotNull { it.estimatedCostUsd }
    val hasUnpriced = nextMap.values.any { it.requestCount > 0 && it.costSource == CostEstimationSource.UNAVAILABLE }

    return summary.copy(
      totalRequests = nextMap.values.sumOf { it.requestCount },
      failedRequests = nextMap.values.sumOf { it.failedRequests },
      totalRetries = nextMap.values.sumOf { it.retryCount },
      totalActualTokens = totalActual,
      totalEstimatedTokens = totalEst,
      estimatedCostUsd = if (priced.isNotEmpty()) priced.sum() else null,
      hasUnpricedModels = hasUnpriced,
      totalMcpCalls = nextMap.values.sumOf { it.mcpCallCount },
      totalGenerationCredits = nextMap.values.sumOf { it.generationCreditsUsed },
      memberUsages = nextMap,
    )
  }

  fun markMemberStatus(
    summary: TeamUsageSummary,
    member: TeamMemberConfig,
    statusMessage: String,
    isCancelled: Boolean? = null,
    budgetBreakdown: ContextBudgetBreakdown? = null,
  ): TeamUsageSummary {
    val prev =
      summary.memberUsages[member.memberId]
        ?: TeamMemberUsage(
          memberId = member.memberId,
          memberName = member.customName,
          providerName = member.providerName,
          modelId = member.modelId,
          activeModelDisplayName = member.modelDisplayName,
        )
    val nextMember =
      prev.copy(
        activeStatusMessage = statusMessage,
        isCancelled = isCancelled ?: prev.isCancelled,
        lastBudgetBreakdown = budgetBreakdown ?: prev.lastBudgetBreakdown,
      )
    val nextMap = summary.memberUsages.toMutableMap().apply { put(member.memberId, nextMember) }
    return summary.copy(memberUsages = nextMap)
  }

  fun duplicateTeam(source: TeamDefinition, newName: String = "${source.name} Copy"): TeamDefinition {
    val newId = "team_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    val now = System.currentTimeMillis()
    val clonedMembers =
      source.members.mapIndexed { idx, m ->
        m.copy(
          memberId = "${newId}_m_${idx}_${UUID.randomUUID().toString().take(4)}",
          orderIndex = idx,
        )
      }
    return source.copy(
      id = newId,
      name = newName.trim().ifBlank { "Copied Team" },
      isDefaultTemplate = false,
      members = clonedMembers,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }
}
