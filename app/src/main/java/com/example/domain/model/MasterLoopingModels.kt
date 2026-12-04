package com.example.domain.model

/**
 * Per-team execution mode selector so teams can follow the global Master Looping setting,
 * explicitly lock into Master Looping, or preserve standard one-shot execution.
 */
enum class TeamExecutionMode(val label: String, val summary: String) {
  FOLLOW_GLOBAL(
    label = "Follow Global Setting",
    summary = "Uses the global Master Looping setting (enabled by default).",
  ),
  MASTER_LOOPING(
    label = "Master Looping",
    summary = "Head designs/organizes roadmap, sends tailored prompts, and runs continuous verified cycles.",
  ),
  STANDARD_ONE_SHOT(
    label = "Standard One-Shot",
    summary = "Distributes tasks once across the team and concludes when the initial plan completes.",
  ),
}

enum class FeaturePlanningMethod(val label: String, val description: String) {
  USER_DEFINED(
    label = "User-Defined Features",
    description = "You list the features to build; Head organizes dependencies, breaks down tasks, and marks any extra suggestions separately.",
  ),
  HEAD_DESIGNED(
    label = "Head-Designed Features",
    description = "You describe the overall vision; Head proposes a focused roadmap for your review before execution starts.",
  ),
}

enum class UiStylePreset(val label: String) {
  MINIMALIST("Minimalist"),
  MODERN("Modern"),
  PROFESSIONAL("Professional"),
  CREATIVE("Creative"),
  MATERIAL_INSPIRED("Material-Inspired"),
  CUSTOM("Custom"),
}

enum class UiAppearanceMode(val label: String) {
  SYSTEM("System"),
  LIGHT("Light"),
  DARK("Dark"),
}

enum class AnimationIntensity(val label: String) {
  NONE("None"),
  SUBTLE("Subtle"),
  MODERATE("Moderate"),
  RICH("Rich"),
}

enum class InterfaceDensityPref(val label: String) {
  COMPACT("Compact"),
  COMFORTABLE("Comfortable"),
  SPACIOUS("Spacious"),
}

enum class PlatformTargetPref(val label: String) {
  MOBILE_FIRST("Mobile-First"),
  DESKTOP_FIRST("Desktop-First"),
  ADAPTIVE("Adaptive Multi-Screen"),
}

enum class OptimizationPriority(val label: String) {
  BALANCED("Balanced"),
  SPEED("Speed"),
  QUALITY("Quality"),
  COST("Cost"),
}

enum class DeliveryQualityLevel(val label: String) {
  PROTOTYPE("Prototype"),
  PRODUCTION("Production"),
  ENTERPRISE("Hardened Release"),
}

data class UserFeatureSeed(
  val id: String,
  val title: String,
  val description: String = "",
  val priority: TeamTaskPriority = TeamTaskPriority.HIGH,
)

data class MasterLoopUiUxPreferences(
  val stylePreset: UiStylePreset = UiStylePreset.MODERN,
  val customDesignDirection: String = "",
  val appearanceMode: UiAppearanceMode = UiAppearanceMode.DARK,
  val colorPaletteNotes: String = "",
  val typographyPreferences: String = "",
  val animationIntensity: AnimationIntensity = AnimationIntensity.SUBTLE,
  val interfaceDensity: InterfaceDensityPref = InterfaceDensityPref.COMFORTABLE,
  val platformTarget: PlatformTargetPref = PlatformTargetPref.MOBILE_FIRST,
  val accessibilityPriorities: String = "Screen reader labels, 48dp touch targets, strong contrast",
  val customDesignBrief: String = "",
  val referenceAssetPaths: List<String> = emptyList(),
)

data class MasterLoopDevPreferences(
  val preferredLanguages: String = "",
  val preferredFrameworks: String = "",
  val architecturePreference: String = "",
  val projectStructureNotes: String = "",
  val databasePreference: String = "",
  val testingExpectations: String = "Unit & integration checks for changed behavior",
  val documentationRequirements: String = "Concise inline docs & setup notes for new APIs",
  val codeQualityStandards: String = "Clean modular functions, explicit error handling",
  val performancePriorities: String = "",
  val compatibilityTargets: String = "",
  val respectExistingTechStack: Boolean = true,
)

data class MasterLoopBudgetConfig(
  val maxTotalBudgetUsd: Double? = null,
  val maxCycleBudgetUsd: Double? = null,
  val maxDailyBudgetUsd: Double? = null,
  val maxMonthlyBudgetUsd: Double? = null,
  val preferredProviderIds: List<String> = emptyList(),
  val allowedModelKeys: List<String> = emptyList(),
  val maxTeamMemberCount: Int = 8,
  val maxParallelTasks: Int = 2,
  val maxRetriesPerTask: Int = 2,
  val maxExecutionSecondsPerTask: Int = 180,
  val maxContextUsageFraction: Float = 0.85f,
  val autoResumeAfterQuotaReset: Boolean = false,
)

data class MasterLoopAdditionalPreferences(
  val targetCompletionCriteria: String = "All approved features implemented, verified by tests/diagnostics, with no blocking defects.",
  val desiredDeliveryQuality: DeliveryQualityLevel = DeliveryQualityLevel.PRODUCTION,
  val optimizationPriority: OptimizationPriority = OptimizationPriority.BALANCED,
  val allowHeadProposeAdditionalFeatures: Boolean = true,
  val allowHeadModifyArchitecture: Boolean = false,
  val prioritizeTestsAndDocs: Boolean = true,
  val pauseForUserReviewAtMilestones: Boolean = false,
)

data class MasterLoopConfig(
  val featurePlanningMethod: FeaturePlanningMethod = FeaturePlanningMethod.HEAD_DESIGNED,
  val userDefinedFeatures: List<UserFeatureSeed> = emptyList(),
  val uiUxPreferences: MasterLoopUiUxPreferences = MasterLoopUiUxPreferences(),
  val devPreferences: MasterLoopDevPreferences = MasterLoopDevPreferences(),
  val budgetConfig: MasterLoopBudgetConfig = MasterLoopBudgetConfig(),
  val additionalPreferences: MasterLoopAdditionalPreferences = MasterLoopAdditionalPreferences(),
)

enum class RoadmapFeatureOrigin(val label: String) {
  USER_REQUESTED("User Feature"),
  HEAD_RECOMMENDED("Head Recommendation"),
}

enum class RoadmapFeatureStatus(val label: String) {
  PLANNED("Planned"),
  READY("Ready"),
  IN_PROGRESS("In Progress"),
  UNDER_REVIEW("Under Review"),
  TESTING("Testing"),
  COMPLETED("Completed"),
  BLOCKED("Blocked"),
  DEFERRED("Deferred"),
}

data class RoadmapFeatureItem(
  val id: String,
  val title: String,
  val description: String,
  val origin: RoadmapFeatureOrigin = RoadmapFeatureOrigin.USER_REQUESTED,
  val phaseIndex: Int = 1,
  val priority: TeamTaskPriority = TeamTaskPriority.HIGH,
  val dependencyFeatureIds: List<String> = emptyList(),
  val acceptanceCriteria: List<String> = emptyList(),
  val requiredSkillSlugs: List<String> = emptyList(),
  val assignedMemberIds: List<String> = emptyList(),
  val estimatedEffortNotes: String = "",
  val status: RoadmapFeatureStatus = RoadmapFeatureStatus.PLANNED,
  val reviewNotes: String = "",
)

data class RoadmapPhase(
  val phaseIndex: Int,
  val name: String,
  val goal: String,
  val exitCriteria: String = "",
)

data class MasterLoopRoadmap(
  val revision: Int = 1,
  val projectObjective: String,
  val requirementsInterpretation: String,
  val features: List<RoadmapFeatureItem> = emptyList(),
  val phases: List<RoadmapPhase> = emptyList(),
  val testingStrategy: String = "",
  val resourceEstimateSummary: String = "",
  val estimatedCostUsd: Double? = null,
  val completionCriteria: List<String> = emptyList(),
  val knownRisksAndLimitations: List<String> = emptyList(),
  val headCapabilityNotes: String = "",
  val approvedByUser: Boolean = false,
  val revisionFeedback: String = "",
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val updatedAtEpochMs: Long = createdAtEpochMs,
)

enum class MasterLoopPhase(val label: String) {
  IDLE("Idle"),
  INITIALIZING("Initializing"),
  HEAD_PLANNING("Head Planning"),
  AWAITING_ROADMAP_APPROVAL("Awaiting Roadmap Review"),
  PLAN("Plan"),
  DELEGATE("Delegate"),
  EXECUTE("Execute"),
  REVIEW("Review"),
  VERIFY("Verify"),
  REASSESS("Reassess"),
  AWAITING_MILESTONE_REVIEW("Milestone Review"),
  PAUSED("Paused"),
  BLOCKED("Blocked"),
  COMPLETED("Completed"),
  FAILED("Failed"),
}

enum class MasterLoopCompletionStatus(val label: String) {
  NOT_STARTED("Not Started"),
  IN_PROGRESS("In Progress"),
  COMPLETED("Completed"),
  PARTIALLY_COMPLETED("Partially Completed"),
  BLOCKED("Blocked"),
  PAUSED("Paused"),
  FAILED("Failed"),
}

enum class ResourceLimitKind(val label: String) {
  NONE("Healthy"),
  PROVIDER_API_QUOTA("Provider API Quota"),
  MONTHLY_USAGE_LIMIT("Monthly Usage Limit"),
  RATE_LIMIT("Rate Limit"),
  ACCOUNT_CREDITS("Account Credits Exhausted"),
  MODEL_LIMIT("Model-Specific Limit"),
  OASIS_TOTAL_BUDGET("Oasis Total Budget Cap"),
  OASIS_CYCLE_BUDGET("Oasis Per-Cycle Budget Cap"),
  OASIS_DAILY_BUDGET("Oasis Daily Budget Cap"),
  OASIS_MONTHLY_BUDGET("Oasis Monthly Budget Cap"),
  CONTEXT_WINDOW_EXHAUSTION("Context Window Limit"),
}

data class MasterLoopQuotaSnapshot(
  val limitKind: ResourceLimitKind = ResourceLimitKind.NONE,
  val affectedProviderId: String? = null,
  val affectedProviderName: String? = null,
  val affectedModelId: String? = null,
  val remainingRequests: Int? = null,
  val remainingTokens: Int? = null,
  val resetEpochMs: Long? = null,
  val resetTimeReliable: Boolean = false,
  val statusMessage: String = "Quotas & budget within configured limits",
  val pausedDueToLimit: Boolean = false,
  val awaitingAutoResume: Boolean = false,
)

data class MasterLoopCycleRecord(
  val cycleNumber: Int,
  val summary: String,
  val focusedFeatureIds: List<String> = emptyList(),
  val assignedTaskIds: List<String> = emptyList(),
  val completedTaskIds: List<String> = emptyList(),
  val failedTaskIds: List<String> = emptyList(),
  val reviewSummary: String = "",
  val verificationSummary: String = "",
  val reassessmentDecision: String = "",
  val cycleCostUsd: Double? = null,
  val cycleTokens: Long = 0L,
  val startedAtEpochMs: Long = System.currentTimeMillis(),
  val completedAtEpochMs: Long? = null,
)

data class MasterLoopMemberActivity(
  val memberId: String,
  val memberName: String,
  val rolesLabel: String,
  val currentTaskId: String? = null,
  val currentTaskTitle: String? = null,
  val statusLabel: String = "Idle",
  val activeSkillSlugs: List<String> = emptyList(),
  val lastResultSummary: String? = null,
  val isWaitingOrBlocked: Boolean = false,
  val blockerReason: String? = null,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

data class AgentContextCheckpoint(
  val id: String,
  val memberId: String,
  val memberName: String,
  val taskId: String? = null,
  val cycleNumber: Int,
  val utilizationFraction: Float,
  val summarizedWork: String,
  val settledDecisions: List<String> = emptyList(),
  val unresolvedIssues: List<String> = emptyList(),
  val restoredInstructions: String = "",
  val newSessionStarted: Boolean = true,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
)

enum class MasterLoopHistoryType(val label: String) {
  PLANNING_DECISION("Planning"),
  FEATURE_ADDED("Feature Added"),
  FEATURE_UPDATED("Feature Updated"),
  TASK_ASSIGNMENT("Assigned"),
  TASK_COMPLETED("Completed"),
  TASK_FAILED("Failed"),
  REVIEW_RESULT("Review"),
  PAUSED("Paused"),
  RESUMED("Resumed"),
  QUOTA_OR_BUDGET_EVENT("Quota/Budget"),
  CONTEXT_CHECKPOINT("Context Saved"),
  MILESTONE("Milestone"),
  USER_INTERVENTION("User Direction"),
}

data class MasterLoopHistoryEvent(
  val id: String,
  val cycleNumber: Int,
  val type: MasterLoopHistoryType,
  val title: String,
  val details: String = "",
  val actorLabel: String = "Head",
  val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class MasterLoopMilestoneNotice(
  val phaseName: String,
  val summary: String,
  val completedFeatureCount: Int,
  val totalFeatureCount: Int,
  val requiresArchitecturalApproval: Boolean = false,
)

data class UserFeatureRequest(
  val id: String,
  val title: String,
  val description: String = "",
  val priority: TeamTaskPriority = TeamTaskPriority.HIGH,
  val addedAtEpochMs: Long = System.currentTimeMillis(),
)

data class MasterLoopCompletionReport(
  val completionStatus: MasterLoopCompletionStatus,
  val headline: String,
  val verifiedCriteria: List<String> = emptyList(),
  val unmetCriteria: List<String> = emptyList(),
  val completedFeatures: List<String> = emptyList(),
  val remainingFeatures: List<String> = emptyList(),
  val optionalRecommendations: List<String> = emptyList(),
  val totalCyclesRun: Int = 0,
  val totalSpendUsd: Double? = null,
  val estimatedRemainingCostUsd: Double? = null,
  val generatedAtEpochMs: Long = System.currentTimeMillis(),
)

data class MasterLoopSessionState(
  val config: MasterLoopConfig = MasterLoopConfig(),
  val phase: MasterLoopPhase = MasterLoopPhase.IDLE,
  val roadmap: MasterLoopRoadmap? = null,
  val cycles: List<MasterLoopCycleRecord> = emptyList(),
  val pendingUserFeatures: List<UserFeatureRequest> = emptyList(),
  val pendingUserInstructions: List<String> = emptyList(),
  val quotaState: MasterLoopQuotaSnapshot = MasterLoopQuotaSnapshot(),
  val completionStatus: MasterLoopCompletionStatus = MasterLoopCompletionStatus.NOT_STARTED,
  val completionReport: MasterLoopCompletionReport? = null,
  val milestoneAwaitingReview: MasterLoopMilestoneNotice? = null,
  val contextCheckpoints: List<AgentContextCheckpoint> = emptyList(),
  val history: List<MasterLoopHistoryEvent> = emptyList(),
  val memberActivities: Map<String, MasterLoopMemberActivity> = emptyMap(),
  val currentCycleSpendUsd: Double = 0.0,
  val dailySpendUsd: Double = 0.0,
  val monthlySpendUsd: Double = 0.0,
  val estimatedRemainingCostUsd: Double? = null,
  val headUnavailableError: String? = null,
  val currentPhaseName: String = "Initialization",
)
