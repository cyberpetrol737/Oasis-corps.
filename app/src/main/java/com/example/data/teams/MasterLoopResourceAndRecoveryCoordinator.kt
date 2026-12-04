package com.example.data.teams

import com.example.data.storage.ProjectRepository
import com.example.data.workspace.ModelContextCatalog
import com.example.domain.model.AIProvider
import com.example.domain.model.AgentContextCheckpoint
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.MasterLoopBudgetConfig
import com.example.domain.model.MasterLoopQuotaSnapshot
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderModel
import com.example.domain.model.ResourceLimitKind
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import java.util.Locale
import java.util.UUID

sealed interface PreRequestResourceDecision {
  data object Proceed : PreRequestResourceDecision

  data class LimitReached(
    val quotaSnapshot: MasterLoopQuotaSnapshot,
    val message: String,
  ) : PreRequestResourceDecision
}

/**
 * Coordinates quota, rate-limit, credit, and Oasis spend/daily/monthly/cycle budget enforcement,
 * opt-in auto-resume safety checks, and context-window checkpointing (including Hydrogen 4's strict
 * 1,000,000-token hard ceiling) for Master Looping.
 */
class MasterLoopResourceAndRecoveryCoordinator(
  @Suppress("unused")
  private val projectRepository: ProjectRepository,
) {

  fun resolveStrictContextLimit(
    modelId: String?,
    configuredContextWindowTokens: Int?,
  ): Pair<Int, String> {
    val resolved = ModelContextCatalog.resolveLimit(modelId, configuredContextWindowTokens)
    val norm = modelId.orEmpty().trim().lowercase(Locale.US)
    val isHydrogen4 = norm.contains("hydrogen") && norm.contains("4")
    return if (isHydrogen4 && resolved.tokens > ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT) {
      ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT to "Hydrogen 4 strict 1M ceiling"
    } else if (isHydrogen4) {
      ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT to "Hydrogen 4 verified limit (1M)"
    } else {
      resolved.tokens to resolved.sourceLabel
    }
  }

  fun isApproachingContextCeiling(
    breakdown: ContextBudgetBreakdown,
    budgetConfig: MasterLoopBudgetConfig,
  ): Boolean {
    val strictLimit =
      if (breakdown.modelId.lowercase(Locale.US).let { it.contains("hydrogen") && it.contains("4") }) {
        minOf(breakdown.modelContextLimit, ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT)
      } else {
        breakdown.modelContextLimit
      }
    if (breakdown.totalRequiredTokens > strictLimit) return true
    return breakdown.utilizationFraction >= budgetConfig.maxContextUsageFraction.coerceIn(0.5f, 0.98f)
  }

  fun buildContextCheckpoint(
    session: TeamSession,
    member: TeamMemberConfig,
    task: TeamTask?,
    utilizationFraction: Float,
    reason: String,
  ): AgentContextCheckpoint {
    val decisions =
      session.decisions.takeLast(6).map { "${it.decisionTitle}: ${it.rationale.take(140)}" }
    val unresolved =
      session.tasks
        .filter { !it.status.isTerminalSuccess }
        .take(6)
        .map { "[${it.status.label}] ${it.title}" }
    val summarizedWork =
      buildString {
        appendLine("Progress checkpoint (${(utilizationFraction * 100).toInt()}% window utilization): $reason")
        val doneCount = session.tasks.count { it.status.isTerminalSuccess }
        appendLine("Completed $doneCount/${session.tasks.size} tasks cleanly.")
        task?.let { appendLine("Active task: ${it.title} (${it.relevantFiles.joinToString(", ")})") }
      }.trim()

    val restored =
      task?.headGeneratedBrief?.take(400)
        ?: "Continue assigned task cleanly preserving settled decisions and workspace state."

    return AgentContextCheckpoint(
      id = "ctxckpt_${UUID.randomUUID().toString().replace("-", "").take(10)}",
      memberId = member.memberId,
      memberName = member.customName,
      taskId = task?.id,
      cycleNumber = session.activeCycleCount.coerceAtLeast(1),
      utilizationFraction = utilizationFraction,
      summarizedWork = summarizedWork,
      settledDecisions = decisions,
      unresolvedIssues = unresolved,
      restoredInstructions = restored,
      newSessionStarted = true,
      createdAtEpochMs = System.currentTimeMillis(),
    )
  }

  fun checkLimitsBeforeRequest(
    session: TeamSession,
    member: TeamMemberConfig,
    providers: List<AIProvider>,
    nowMs: Long = System.currentTimeMillis(),
  ): PreRequestResourceDecision {
    val budget = session.masterLoopState.config.budgetConfig
    val totalSpend = session.usageSummary.estimatedCostUsd ?: 0.0
    val autoResume = budget.autoResumeAfterQuotaReset

    // 1. Oasis budget caps (user-configured limits always enforced cleanly)
    budget.maxTotalBudgetUsd?.takeIf { it > 0.0 }?.let { maxTotal ->
      if (totalSpend >= maxTotal) {
        val msg =
          String.format(
            Locale.US,
            "Paused: Oasis total project budget cap reached ($%.4f / $%.2f USD).",
            totalSpend,
            maxTotal,
          )
        return PreRequestResourceDecision.LimitReached(
          quotaSnapshot =
            MasterLoopQuotaSnapshot(
              limitKind = ResourceLimitKind.OASIS_TOTAL_BUDGET,
              statusMessage = msg,
              pausedDueToLimit = true,
              awaitingAutoResume = false,
            ),
          message = msg,
        )
      }
    }

    budget.maxCycleBudgetUsd?.takeIf { it > 0.0 }?.let { maxCycle ->
      if (session.masterLoopState.currentCycleSpendUsd >= maxCycle) {
        val msg =
          String.format(
            Locale.US,
            "Paused: Oasis cycle budget cap reached ($%.4f / $%.2f USD).",
            session.masterLoopState.currentCycleSpendUsd,
            maxCycle,
          )
        return PreRequestResourceDecision.LimitReached(
          quotaSnapshot =
            MasterLoopQuotaSnapshot(
              limitKind = ResourceLimitKind.OASIS_CYCLE_BUDGET,
              statusMessage = msg,
              pausedDueToLimit = true,
              awaitingAutoResume = false,
            ),
          message = msg,
        )
      }
    }

    budget.maxDailyBudgetUsd?.takeIf { it > 0.0 }?.let { maxDaily ->
      if (session.masterLoopState.dailySpendUsd >= maxDaily) {
        val msg =
          String.format(
            Locale.US,
            "Paused: Oasis daily budget cap reached ($%.4f / $%.2f USD).",
            session.masterLoopState.dailySpendUsd,
            maxDaily,
          )
        return PreRequestResourceDecision.LimitReached(
          quotaSnapshot =
            MasterLoopQuotaSnapshot(
              limitKind = ResourceLimitKind.OASIS_DAILY_BUDGET,
              statusMessage = msg,
              pausedDueToLimit = true,
              awaitingAutoResume = false,
            ),
          message = msg,
        )
      }
    }

    budget.maxMonthlyBudgetUsd?.takeIf { it > 0.0 }?.let { maxMonthly ->
      if (session.masterLoopState.monthlySpendUsd >= maxMonthly) {
        val msg =
          String.format(
            Locale.US,
            "Paused: Oasis monthly budget cap reached ($%.4f / $%.2f USD).",
            session.masterLoopState.monthlySpendUsd,
            maxMonthly,
          )
        return PreRequestResourceDecision.LimitReached(
          quotaSnapshot =
            MasterLoopQuotaSnapshot(
              limitKind = ResourceLimitKind.OASIS_MONTHLY_BUDGET,
              statusMessage = msg,
              pausedDueToLimit = true,
              awaitingAutoResume = false,
            ),
          message = msg,
        )
      }
    }

    // 2. Allowed model/provider guard (never silently switch to unauthorized pricier models)
    if (budget.preferredProviderIds.isNotEmpty() && member.providerId !in budget.preferredProviderIds) {
      val msg =
        "Blocked: ${member.customName}'s provider (${member.providerName}) is outside Master Looping's allowed provider list."
      return PreRequestResourceDecision.LimitReached(
        quotaSnapshot =
          MasterLoopQuotaSnapshot(
            limitKind = ResourceLimitKind.MODEL_LIMIT,
            affectedProviderId = member.providerId,
            affectedProviderName = member.providerName,
            affectedModelId = member.modelId,
            statusMessage = msg,
            pausedDueToLimit = true,
            awaitingAutoResume = false,
          ),
        message = msg,
      )
    }

    val memberModelKey = "${member.configId}::${member.modelId}"
    if (budget.allowedModelKeys.isNotEmpty() && memberModelKey !in budget.allowedModelKeys) {
      val msg =
        "Blocked: model '${member.modelDisplayName}' is outside the allowed Master Looping model list."
      return PreRequestResourceDecision.LimitReached(
        quotaSnapshot =
          MasterLoopQuotaSnapshot(
            limitKind = ResourceLimitKind.MODEL_LIMIT,
            affectedProviderId = member.providerId,
            affectedProviderName = member.providerName,
            affectedModelId = member.modelId,
            statusMessage = msg,
            pausedDueToLimit = true,
            awaitingAutoResume = false,
          ),
        message = msg,
      )
    }

    // 3. Provider config diagnostics (rate limit reset / exhausted remaining requests)
    val prov = providers.firstOrNull { it.id == member.providerId }
    val cfg = prov?.configs?.firstOrNull { it.id == member.configId }
    if (cfg != null) {
      val diag = cfg.diagnostics
      val resetAt = diag.rateLimitResetEpochMs
      if (diag.rateLimitRemainingRequests == 0 ||
        (diag.lastErrorCategory == ProviderErrorCategory.RATE_LIMIT && resetAt != null && resetAt > nowMs)
      ) {
        val kind =
          classifyErrorCategory(
            errorCategory = diag.lastErrorCategory,
            errorMessage = diag.lastErrorMessage,
          )
        val resetReliable = resetAt != null && resetAt > 0L
        val msg =
          buildLimitMessage(
            kind = kind,
            providerName = prov.name,
            modelId = member.modelId,
            rawMessage = diag.lastErrorMessage,
            resetEpochMs = resetAt,
            resetTimeReliable = resetReliable,
          )
        return PreRequestResourceDecision.LimitReached(
          quotaSnapshot =
            MasterLoopQuotaSnapshot(
              limitKind = kind,
              affectedProviderId = prov.id,
              affectedProviderName = prov.name,
              affectedModelId = member.modelId,
              remainingRequests = diag.rateLimitRemainingRequests,
              remainingTokens = diag.rateLimitRemainingTokens,
              resetEpochMs = resetAt,
              resetTimeReliable = resetReliable,
              statusMessage = msg,
              pausedDueToLimit = true,
              awaitingAutoResume = autoResume,
            ),
          message = msg,
        )
      }
    }

    return PreRequestResourceDecision.Proceed
  }

  fun classifyProviderFailureToQuotaSnapshot(
    provider: AIProvider?,
    config: ProviderApiConfig?,
    modelId: String?,
    errorCategory: ProviderErrorCategory?,
    errorMessage: String?,
    autoResumeEnabled: Boolean,
  ): MasterLoopQuotaSnapshot? {
    val kind = classifyErrorCategory(errorCategory, errorMessage)
    if (kind == ResourceLimitKind.NONE) return null
    val resetEpochMs = config?.diagnostics?.rateLimitResetEpochMs?.takeIf { it > 0L }
    val resetReliable = resetEpochMs != null
    val msg =
      buildLimitMessage(
        kind = kind,
        providerName = provider?.name ?: "Provider",
        modelId = modelId,
        rawMessage = errorMessage,
        resetEpochMs = resetEpochMs,
        resetTimeReliable = resetReliable,
      )
    val canWaitAutoResume =
      autoResumeEnabled &&
        (kind == ResourceLimitKind.RATE_LIMIT ||
          kind == ResourceLimitKind.PROVIDER_API_QUOTA ||
          kind == ResourceLimitKind.MODEL_LIMIT)
    return MasterLoopQuotaSnapshot(
      limitKind = kind,
      affectedProviderId = provider?.id,
      affectedProviderName = provider?.name,
      affectedModelId = modelId,
      remainingRequests = config?.diagnostics?.rateLimitRemainingRequests,
      remainingTokens = config?.diagnostics?.rateLimitRemainingTokens,
      resetEpochMs = resetEpochMs,
      resetTimeReliable = resetReliable,
      statusMessage = msg,
      pausedDueToLimit = true,
      awaitingAutoResume = canWaitAutoResume,
    )
  }

  fun canAutoResumeQuotaPausedSession(
    session: TeamSession,
    providers: List<AIProvider>,
    nowMs: Long = System.currentTimeMillis(),
  ): Boolean {
    if (!session.isMasterLooping || session.status != TeamSessionStatus.PAUSED_QUOTA_WAIT) return false
    val state = session.masterLoopState
    val budget = state.config.budgetConfig
    if (!budget.autoResumeAfterQuotaReset) return false

    val quota = state.quotaState
    if (!quota.awaitingAutoResume) return false

    // Hard Oasis user budget limits MUST NOT auto-resume unless user raised or cleared the cap
    when (quota.limitKind) {
      ResourceLimitKind.OASIS_TOTAL_BUDGET -> {
        val totalCap = budget.maxTotalBudgetUsd
        val cur = session.usageSummary.estimatedCostUsd ?: 0.0
        if (totalCap != null && cur >= totalCap) return false
      }
      ResourceLimitKind.OASIS_CYCLE_BUDGET -> {
        val cap = budget.maxCycleBudgetUsd
        if (cap != null && state.currentCycleSpendUsd >= cap) return false
      }
      ResourceLimitKind.OASIS_DAILY_BUDGET -> {
        val cap = budget.maxDailyBudgetUsd
        if (cap != null && state.dailySpendUsd >= cap) return false
      }
      ResourceLimitKind.OASIS_MONTHLY_BUDGET -> {
        val cap = budget.maxMonthlyBudgetUsd
        if (cap != null && state.monthlySpendUsd >= cap) return false
      }
      ResourceLimitKind.ACCOUNT_CREDITS,
      ResourceLimitKind.MONTHLY_USAGE_LIMIT,
      ResourceLimitKind.CONTEXT_WINDOW_EXHAUSTION -> return false
      else -> Unit
    }

    // If a reliable reset timestamp was reported, do NOT resume before it has elapsed
    if (quota.resetTimeReliable && quota.resetEpochMs != null && nowMs < quota.resetEpochMs) {
      return false
    }

    // Check if the affected provider config still reports blocked quota/reset in the future
    val affectedCfg =
      providers
        .firstOrNull { it.id == quota.affectedProviderId }
        ?.configs
        ?.firstOrNull { it.enabled }
    if (affectedCfg != null) {
      val cfgReset = affectedCfg.diagnostics.rateLimitResetEpochMs
      if (cfgReset != null && cfgReset > nowMs) return false
      if (affectedCfg.diagnostics.rateLimitRemainingRequests == 0 && quota.resetTimeReliable) return false
    }

    return true
  }

  fun isModelAllowedByBudget(
    budget: MasterLoopBudgetConfig,
    providerId: String,
    configId: String,
    modelId: String,
    modelCost: Double,
    originalMaxCost: Double,
  ): Boolean {
    if (budget.preferredProviderIds.isNotEmpty() && providerId !in budget.preferredProviderIds) {
      return false
    }
    if (budget.allowedModelKeys.isNotEmpty() && "$configId::$modelId" !in budget.allowedModelKeys) {
      return false
    }
    if (originalMaxCost > 0.0 && modelCost > originalMaxCost) {
      return false
    }
    return true
  }

  fun classifyErrorCategory(
    errorCategory: ProviderErrorCategory?,
    errorMessage: String?,
  ): ResourceLimitKind {
    val msg = errorMessage.orEmpty().lowercase(Locale.US)
    return when {
      errorCategory == ProviderErrorCategory.CONTEXT_LENGTH ||
        msg.contains("context length") ||
        msg.contains("maximum context") ||
        msg.contains("too many tokens") -> ResourceLimitKind.CONTEXT_WINDOW_EXHAUSTION
      msg.contains("insufficient_quota") ||
        msg.contains("billing") ||
        msg.contains("credit") ||
        msg.contains("payment required") ||
        msg.contains("402") -> ResourceLimitKind.ACCOUNT_CREDITS
      msg.contains("monthly") || msg.contains("hard limit reached for this month") ->
        ResourceLimitKind.MONTHLY_USAGE_LIMIT
      msg.contains("model limit") || msg.contains("model quota") ->
        ResourceLimitKind.MODEL_LIMIT
      msg.contains("quota") ->
        ResourceLimitKind.PROVIDER_API_QUOTA
      errorCategory == ProviderErrorCategory.RATE_LIMIT ||
        msg.contains("rate limit") ||
        msg.contains("429") ||
        msg.contains("too many requests") ->
        ResourceLimitKind.RATE_LIMIT
      else -> ResourceLimitKind.NONE
    }
  }

  fun resolveModelMeta(
    providers: List<AIProvider>,
    configId: String,
    modelId: String,
  ): ProviderModel? =
    providers.flatMap { it.models }.firstOrNull { it.configId == configId && it.modelId == modelId }

  private fun buildLimitMessage(
    kind: ResourceLimitKind,
    providerName: String,
    modelId: String?,
    rawMessage: String?,
    resetEpochMs: Long?,
    resetTimeReliable: Boolean,
  ): String = buildString {
    append("Paused [${kind.label}] on $providerName")
    if (!modelId.isNullOrBlank()) append(" ($modelId)")
    append(". ")
    if (resetTimeReliable && resetEpochMs != null) {
      append("Reset reported for ${java.util.Date(resetEpochMs)}. ")
    } else {
      append("Reset time unavailable from provider headers. ")
    }
    rawMessage?.trim()?.takeIf { it.isNotBlank() }?.let {
      append("Detail: ${it.take(160)}")
    }
  }.trim()
}
