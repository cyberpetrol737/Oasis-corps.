package com.example.domain.model

enum class WorkflowTaskStatus(val label: String) {
  PLANNED("Planned"),
  READY("Ready"),
  RUNNING("Running"),
  WAITING("Waiting"),
  NEEDS_REVIEW("Needs Review"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  CANCELLED("Cancelled"),
  SKIPPED("Skipped");

  val isTerminalSuccessOrSkipped: Boolean
    get() = this == COMPLETED || this == SKIPPED

  val isTerminalOrStopped: Boolean
    get() = this == COMPLETED || this == SKIPPED || this == FAILED || this == CANCELLED
}

enum class WorkflowRunStatus(val label: String) {
  DRAFT_PLAN("Draft Plan"),
  RUNNING("Running"),
  PAUSED("Paused"),
  AWAITING_REVIEW("Awaiting Review"),
  NEEDS_RECOVERY("Needs Recovery"),
  COMPLETED("Completed"),
  COMPLETED_WITH_WARNINGS("Completed w/ Warnings"),
  FAILED("Failed"),
  CANCELLED("Cancelled"),
}

/**
 * Reusable role seam for future multi-model Create Teams collaboration.
 * Kept strictly at the orchestration/data layer in Prompt 14 (no team-builder UI).
 */
enum class WorkflowTaskRoleHint(
  val displayName: String,
  val defaultTaskType: WorkspaceTaskType,
  val defaultCapabilities: List<ModelCapability>,
) {
  PLANNER(
    displayName = "Planner",
    defaultTaskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CHAT),
  ),
  SOFTWARE_ARCHITECT(
    displayName = "Software Architect",
    defaultTaskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CODING, ModelCapability.CHAT),
  ),
  BACKEND_DEVELOPER(
    displayName = "Backend Developer",
    defaultTaskType = WorkspaceTaskType.CODE_GENERATION,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
  ),
  FRONTEND_DEVELOPER(
    displayName = "Frontend Developer",
    defaultTaskType = WorkspaceTaskType.CODE_GENERATION,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
  ),
  UI_DESIGNER(
    displayName = "UI Designer",
    defaultTaskType = WorkspaceTaskType.CODE_GENERATION,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.CHAT),
  ),
  CODE_REVIEWER(
    displayName = "Code Reviewer",
    defaultTaskType = WorkspaceTaskType.CODE_REVIEW,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CODING, ModelCapability.CHAT),
  ),
  TESTER(
    displayName = "Tester",
    defaultTaskType = WorkspaceTaskType.BUG_DEBUGGING,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
  ),
  DEBUGGING_SPECIALIST(
    displayName = "Debugging Specialist",
    defaultTaskType = WorkspaceTaskType.BUG_DEBUGGING,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.REASONING, ModelCapability.TOOLS),
  ),
  GENERAL_ENGINEER(
    displayName = "Engineer",
    defaultTaskType = WorkspaceTaskType.CODE_GENERATION,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.CHAT),
  ),
}

enum class WorkflowVerificationMode(val label: String) {
  NONE("Model output only"),
  FILE_EXISTENCE_AND_DIAGNOSTICS("Files & Diagnostics"),
  DIAGNOSTICS_AND_TESTS("Diagnostics & Tests"),
}

enum class RequestComplexityLevel(val label: String) {
  SIMPLE("Simple Request"),
  MODERATE("Focused Multi-Step"),
  COMPLEX("Complex Workflow"),
}

data class TaskVerificationState(
  val modelResponseCompleted: Boolean = false,
  val fileModificationsCompleted: Boolean = false,
  val verificationPassed: Boolean? = null,
  val userApprovalPending: Boolean = false,
  val fullyCompleted: Boolean = false,
  val summary: String? = null,
  val diagnosticErrorCount: Int = 0,
  val testFailureCount: Int = 0,
  val diagnosticRunId: String? = null,
)

data class WorkflowTask(
  val id: String,
  val workflowId: String,
  val projectId: String,
  val orderIndex: Int,
  val title: String,
  val description: String,
  val objective: String,
  val roleHint: WorkflowTaskRoleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
  val preferredTaskType: WorkspaceTaskType = roleHint.defaultTaskType,
  val requiredCapabilities: List<ModelCapability> = roleHint.defaultCapabilities,
  val requiredContextPaths: List<String> = emptyList(),
  val dependencyTaskIds: List<String> = emptyList(),
  val status: WorkflowTaskStatus = WorkflowTaskStatus.PLANNED,
  val assignedProviderId: String? = null,
  val assignedProviderName: String? = null,
  val assignedConfigId: String? = null,
  val assignedModelId: String? = null,
  val assignedModelDisplayName: String? = null,
  val overrideConfigId: String? = null,
  val overrideModelId: String? = null,
  val expectedOutputs: List<String> = emptyList(),
  val relatedFiles: List<String> = emptyList(),
  val verificationMode: WorkflowVerificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
  val verificationState: TaskVerificationState = TaskVerificationState(),
  val stagedChangeSetId: String? = null,
  val errorMessage: String? = null,
  val errorCategory: ProviderErrorCategory? = null,
  val completionSummary: String? = null,
  val attemptCount: Int = 0,
  val retryCount: Int = 0,
  val needsRecovery: Boolean = false,
  val tokensUsed: Int? = null,
  val usageSource: UsageSource = UsageSource.UNAVAILABLE,
  val estimatedCostUsd: Double? = null,
  val costSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val startedAtEpochMs: Long? = null,
  val completedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long = createdAtEpochMs,
)

data class WorkflowRun(
  val id: String,
  val projectId: String,
  val conversationId: String? = null,
  val title: String,
  val originalUserRequest: String,
  val planSummary: String,
  val plannerSource: String,
  val complexityLevel: RequestComplexityLevel = RequestComplexityLevel.MODERATE,
  val status: WorkflowRunStatus = WorkflowRunStatus.DRAFT_PLAN,
  val requiresUserAuthorization: Boolean = true,
  val authorizedByUser: Boolean = false,
  val currentTaskId: String? = null,
  val allowParallelIndependent: Boolean = false,
  val tasks: List<WorkflowTask> = emptyList(),
  val totalModelRequests: Int = 0,
  val failedModelRequests: Int = 0,
  val retryCount: Int = 0,
  val modelsUsed: List<String> = emptyList(),
  val actualTokensTotal: Long = 0L,
  val estimatedTokensTotal: Long = 0L,
  val estimatedCostUsd: Double? = null,
  val costSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
  val errorMessage: String? = null,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val updatedAtEpochMs: Long = createdAtEpochMs,
  val completedAtEpochMs: Long? = null,
) {
  val completedTaskCount: Int
    get() = tasks.count { it.status == WorkflowTaskStatus.COMPLETED }

  val skippedTaskCount: Int
    get() = tasks.count { it.status == WorkflowTaskStatus.SKIPPED }

  val pendingApprovalCount: Int
    get() = tasks.count { it.status == WorkflowTaskStatus.NEEDS_REVIEW || it.verificationState.userApprovalPending }

  val failedTaskCount: Int
    get() = tasks.count { it.status == WorkflowTaskStatus.FAILED }

  val recoveryTaskCount: Int
    get() = tasks.count { it.needsRecovery }

  val progressFraction: Float
    get() =
      if (tasks.isEmpty()) 0f
      else tasks.count { it.status.isTerminalSuccessOrSkipped }.toFloat() / tasks.size.toFloat()
}
