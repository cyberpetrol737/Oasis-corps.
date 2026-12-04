package com.example.domain.model

enum class ModelRoutingMode(
  val displayName: String,
  val shortLabel: String,
  val description: String,
) {
  MANUAL(
    displayName = "Manual Selection",
    shortLabel = "Manual",
    description = "Always uses the exact provider and model you select without silent switching.",
  ),
  AUTOMATIC(
    displayName = "Automatic Best Available",
    shortLabel = "Automatic",
    description = "Balances health, latency, model priority, and context needs across enabled providers.",
  ),
  PRIORITY(
    displayName = "Priority Fallback List",
    shortLabel = "Priority",
    description = "Walks your ordered priority queue and chooses the first healthy available model.",
  ),
  TASK_BASED(
    displayName = "Task-Based Routing",
    shortLabel = "Task-Based",
    description = "Matches prompt complexity and required capabilities (Tools, Reasoning, Coding, Context) to configured model metadata.",
  ),
}

enum class WorkspaceTaskType(
  val displayName: String,
  val shortLabel: String,
) {
  AUTO_DETECT("Auto-Detect Task", "Auto"),
  GENERAL_CHAT("General Assistance", "Chat"),
  CODE_EXPLANATION("Code Explanation", "Explain"),
  CODE_GENERATION("Code Generation", "Generate"),
  CODE_REVIEW("Code Review", "Review"),
  BUG_DEBUGGING("Debugging & Fixes", "Debug"),
  ARCHITECTURE_PLANNING("Architecture & Planning", "Plan"),
  LARGE_CONTEXT_ANALYSIS("Large Context Analysis", "Large Context"),
}

enum class TaskComplexity(val displayName: String) {
  SIMPLE("Simple"),
  STANDARD("Standard"),
  COMPLEX("Complex"),
}

data class ProviderApiKeyEntry(
  val id: String,
  val providerId: String,
  val configId: String,
  val label: String,
  val credentialId: String,
  val hasSecret: Boolean = true,
  val maskedKey: String? = null,
  val enabled: Boolean = true,
  val priority: Int = 0,
  val connectionStatus: ProviderConnectionStatus = ProviderConnectionStatus.NOT_TESTED,
  val rateLimitResetEpochMs: Long? = null,
  val rateLimitRemainingRequests: Int? = null,
  val rateLimitRemainingTokens: Int? = null,
  val lastSuccessEpochMs: Long? = null,
  val lastFailureEpochMs: Long? = null,
  val lastErrorCategory: ProviderErrorCategory? = null,
  val lastErrorMessage: String? = null,
  val lastLatencyMs: Long? = null,
  val consecutiveFailures: Int = 0,
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

data class PriorityModelEntry(
  val configId: String,
  val modelId: String,
  val providerId: String = "",
  val displayLabel: String = modelId,
) {
  val key: String get() = "$configId::$modelId"
}

data class RoutingPolicyConfig(
  val id: String = DEFAULT_POLICY_ID,
  val routingMode: ModelRoutingMode = ModelRoutingMode.MANUAL,
  val preferredConfigId: String? = null,
  val preferredModelId: String? = null,
  val priorityOrder: List<PriorityModelEntry> = emptyList(),
  val allowFailoverInAutomaticModes: Boolean = true,
  val allowManualModeFailover: Boolean = false,
  val allowKeyFailover: Boolean = true,
  val maxFailoverAttempts: Int = 3,
  val tokenWarningThreshold: Long? = null,
  val estimatedSpendWarningUsd: Double? = null,
  val taskPreferredCapabilities: Map<WorkspaceTaskType, List<ModelCapability>> = defaultTaskCapabilities(),
  val updatedAtEpochMs: Long = 0L,
) {
  companion object {
    const val DEFAULT_POLICY_ID = "default_routing_policy"

    fun defaultTaskCapabilities(): Map<WorkspaceTaskType, List<ModelCapability>> =
      mapOf(
        WorkspaceTaskType.CODE_EXPLANATION to listOf(ModelCapability.FAST, ModelCapability.CHAT),
        WorkspaceTaskType.CODE_GENERATION to listOf(ModelCapability.CODING, ModelCapability.TOOLS),
        WorkspaceTaskType.CODE_REVIEW to listOf(ModelCapability.REASONING, ModelCapability.CODING),
        WorkspaceTaskType.BUG_DEBUGGING to listOf(ModelCapability.REASONING, ModelCapability.TOOLS),
        WorkspaceTaskType.ARCHITECTURE_PLANNING to listOf(ModelCapability.REASONING, ModelCapability.CODING),
        WorkspaceTaskType.LARGE_CONTEXT_ANALYSIS to listOf(ModelCapability.REASONING, ModelCapability.TOOLS),
      )
  }
}

data class ModelSelectionCandidate(
  val provider: AIProvider,
  val config: ProviderApiConfig,
  val model: ProviderModel,
  val apiKey: ProviderApiKeyEntry?,
  val score: Double,
  val reason: String,
)

data class ModelSelectionDecision(
  val routingMode: ModelRoutingMode,
  val detectedTaskType: WorkspaceTaskType,
  val complexity: TaskComplexity,
  val estimatedContextTokens: Int,
  val primaryCandidate: ModelSelectionCandidate?,
  val fallbackCandidates: List<ModelSelectionCandidate> = emptyList(),
  val selectionReason: String,
  val blockedReason: String? = null,
)

data class FailoverHopRecord(
  val fromProviderName: String,
  val fromConfigId: String,
  val fromModelId: String,
  val fromKeyLabel: String?,
  val errorCategory: ProviderErrorCategory,
  val errorMessage: String,
  val toProviderName: String?,
  val toConfigId: String?,
  val toModelId: String?,
  val toKeyLabel: String?,
  val reason: String,
)

enum class UsageSource(val displayLabel: String) {
  ACTUAL_REPORTED("Actual"),
  ESTIMATED("Estimated"),
  UNAVAILABLE("Unavailable"),
}

enum class CostEstimationSource(val displayLabel: String) {
  ESTIMATED_FROM_CONFIGURED_RATES("Est. (Configured Rates)"),
  UNAVAILABLE("Rate Not Set"),
}

data class ProviderUsageMetadata(
  val inputTokens: Int? = null,
  val outputTokens: Int? = null,
  val totalTokens: Int? = null,
  val cachedTokens: Int? = null,
) {
  val hasAnyCount: Boolean
    get() = inputTokens != null || outputTokens != null || totalTokens != null

  operator fun plus(other: ProviderUsageMetadata?): ProviderUsageMetadata {
    if (other == null) return this
    val inTok =
      if (inputTokens != null || other.inputTokens != null) (inputTokens ?: 0) + (other.inputTokens ?: 0)
      else null
    val outTok =
      if (outputTokens != null || other.outputTokens != null) (outputTokens ?: 0) + (other.outputTokens ?: 0)
      else null
    val cachedTok =
      if (cachedTokens != null || other.cachedTokens != null) (cachedTokens ?: 0) + (other.cachedTokens ?: 0)
      else null
    val explicitTot =
      if (totalTokens != null || other.totalTokens != null) (totalTokens ?: 0) + (other.totalTokens ?: 0)
      else if (inTok != null || outTok != null) (inTok ?: 0) + (outTok ?: 0)
      else null
    return ProviderUsageMetadata(
      inputTokens = inTok,
      outputTokens = outTok,
      totalTokens = explicitTot,
      cachedTokens = cachedTok,
    )
  }
}

data class TokenUsageRecord(
  val inputTokens: Int? = null,
  val outputTokens: Int? = null,
  val totalTokens: Int? = null,
  val cachedTokens: Int? = null,
  val usageSource: UsageSource = UsageSource.UNAVAILABLE,
  val estimatedCostUsd: Double? = null,
  val costSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
)

enum class RequestExecutionStatus(val displayLabel: String) {
  SUCCEEDED("Succeeded"),
  FAILED("Failed"),
  CANCELLED("Cancelled"),
}

/**
 * Privacy-safe AI execution record.
 * Never persists raw API credentials, user prompts, or private source code contents.
 */
data class AiRequestHistoryRecord(
  val id: String,
  val projectId: String? = null,
  val projectName: String? = null,
  val conversationId: String? = null,
  val providerId: String,
  val providerName: String,
  val configId: String,
  val configLabel: String,
  val modelId: String,
  val apiKeyId: String? = null,
  val apiKeyLabel: String? = null,
  val routingMode: ModelRoutingMode = ModelRoutingMode.MANUAL,
  val taskType: WorkspaceTaskType = WorkspaceTaskType.GENERAL_CHAT,
  val selectionReason: String = "",
  val fallbackOccurred: Boolean = false,
  val fallbackSummary: String? = null,
  val status: RequestExecutionStatus = RequestExecutionStatus.SUCCEEDED,
  val errorCategory: ProviderErrorCategory? = null,
  val errorMessage: String? = null,
  val durationMs: Long = 0L,
  val inputTokens: Int? = null,
  val outputTokens: Int? = null,
  val totalTokens: Int? = null,
  val cachedTokens: Int? = null,
  val usageSource: UsageSource = UsageSource.UNAVAILABLE,
  val estimatedCostUsd: Double? = null,
  val costSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
  val createdAtEpochMs: Long = 0L,
)

data class UsageBreakdownRow(
  val id: String,
  val label: String,
  val secondaryLabel: String = "",
  val requestCount: Int,
  val successCount: Int,
  val failureCount: Int,
  val actualTokens: Long,
  val estimatedTokens: Long,
  val unavailableUsageCount: Int,
  val estimatedCostUsd: Double?,
  val hasPartialRates: Boolean = false,
)

data class BudgetAlertStatus(
  val hasTokenWarning: Boolean = false,
  val tokenWarningMessage: String? = null,
  val hasCostWarning: Boolean = false,
  val costWarningMessage: String? = null,
)

data class AggregatedUsageSummary(
  val totalRequests: Int = 0,
  val succeededRequests: Int = 0,
  val failedRequests: Int = 0,
  val fallbackRequests: Int = 0,
  val actualTokensTotal: Long = 0L,
  val estimatedTokensTotal: Long = 0L,
  val combinedReportedOrEstimatedTokens: Long = 0L,
  val unavailableUsageCount: Int = 0,
  val estimatedTotalCostUsd: Double? = null,
  val costAvailableCount: Int = 0,
  val costUnavailableCount: Int = 0,
  val byProvider: List<UsageBreakdownRow> = emptyList(),
  val byModel: List<UsageBreakdownRow> = emptyList(),
  val byProject: List<UsageBreakdownRow> = emptyList(),
  val budgetAlert: BudgetAlertStatus = BudgetAlertStatus(),
)
