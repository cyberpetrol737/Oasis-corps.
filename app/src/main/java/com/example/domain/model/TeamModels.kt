package com.example.domain.model

/**
 * The seven authoritative Create Teams preset roles in Oasis Corp.
 */
enum class TeamRole(
  val displayName: String,
  val shortLabel: String,
  val description: String,
  val defaultTaskType: WorkspaceTaskType,
  val defaultCapabilities: List<ModelCapability>,
  val defaultCanEditFiles: Boolean,
  val isVerificationRole: Boolean,
  val isSupervisorRole: Boolean = false,
) {
  PLANNER(
    displayName = "Planner",
    shortLabel = "Planner",
    description = "Analyzes the user request and project structure, decomposes work into dependency-ordered tasks, and identifies risks without modifying project files.",
    defaultTaskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CHAT),
    defaultCanEditFiles = false,
    isVerificationRole = false,
  ),
  IMPLEMENTER(
    displayName = "Implementer",
    shortLabel = "Implementer",
    description = "Writes and edits shared workspace files through Oasis Change Review and coordinates dependencies without overwriting teammates.",
    defaultTaskType = WorkspaceTaskType.CODE_GENERATION,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
    defaultCanEditFiles = true,
    isVerificationRole = false,
  ),
  DEBUGGER(
    displayName = "Debugger",
    shortLabel = "Debugger",
    description = "Independently inspects implemented code against original requirements, diagnostics, tests, and runtime errors; blocks completion if defects remain.",
    defaultTaskType = WorkspaceTaskType.BUG_DEBUGGING,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CODING, ModelCapability.TOOLS),
    defaultCanEditFiles = false,
    isVerificationRole = true,
  ),
  TESTER(
    displayName = "Tester / Exploiter",
    shortLabel = "Tester",
    description = "Probes functional correctness, edge cases, state transitions, and failure modes inside authorized project scope.",
    defaultTaskType = WorkspaceTaskType.BUG_DEBUGGING,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
    defaultCanEditFiles = false,
    isVerificationRole = true,
  ),
  PENTESTER(
    displayName = "Pentester / Security Tester",
    shortLabel = "Pentester",
    description = "Audits auth, permissions, credentials, secret exposure, input validation, and integrations strictly inside authorized project scope.",
    defaultTaskType = WorkspaceTaskType.CODE_REVIEW,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.TOOLS, ModelCapability.CHAT),
    defaultCanEditFiles = false,
    isVerificationRole = true,
  ),
  POLISHER(
    displayName = "Polisher",
    shortLabel = "Polisher",
    description = "Refines UI/UX polish, accessibility, responsive layout, readability, and error handling without altering unrelated architecture.",
    defaultTaskType = WorkspaceTaskType.CODE_REVIEW,
    defaultCapabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS, ModelCapability.CHAT),
    defaultCanEditFiles = true,
    isVerificationRole = false,
  ),
  HEAD(
    displayName = "Head (Supervisor)",
    shortLabel = "Head",
    description = "Coordinates assignments across member roles, prevents duplicate work, resolves conflicts, enforces budgets/approvals, and compiles evidence-backed final reports.",
    defaultTaskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
    defaultCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CHAT),
    defaultCanEditFiles = false,
    isVerificationRole = false,
    isSupervisorRole = true,
  ),
}

enum class TeamTaskPriority(val displayName: String, val weight: Int) {
  CRITICAL("Critical", 4),
  HIGH("High", 3),
  MEDIUM("Medium", 2),
  LOW("Low", 1),
}

enum class TeamTaskStatus(val label: String) {
  PLANNED("Planned"),
  READY("Ready"),
  ASSIGNED("Assigned"),
  IN_PROGRESS("In Progress"),
  BLOCKED("Blocked"),
  AWAITING_REVIEW("Awaiting Review"),
  AWAITING_VERIFICATION("Awaiting Verification"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  CANCELLED("Cancelled");

  val isTerminalSuccess: Boolean
    get() = this == COMPLETED

  val isTerminal: Boolean
    get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

enum class TeamInternalMessageType(val displayLabel: String) {
  TASK_ASSIGNMENT("Task Assignment"),
  TASK_COMPLETION("Task Completion"),
  BLOCKER_REPORT("Blocker Report"),
  CODE_CHANGE_NOTIFICATION("Code Change"),
  REVIEW_REQUEST("Review Request"),
  VERIFICATION_RESULT("Verification Result"),
  DISAGREEMENT("Disagreement"),
  CLARIFICATION_REQUEST("Clarification Request"),
}

enum class TeamSessionStatus(val label: String) {
  IDLE("Ready"),
  ESTIMATING("Estimating"),
  RUNNING("Running"),
  PAUSED("Paused"),
  PAUSED_QUOTA_WAIT("Paused (Quota/Budget)"),
  AWAITING_APPROVAL("Awaiting Approval"),
  AWAITING_ROADMAP_REVIEW("Awaiting Roadmap Approval"),
  AWAITING_MILESTONE_REVIEW("Awaiting Milestone Review"),
  BLOCKED("Blocked"),
  STOPPED("Stopped"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  RECOVERED_PAUSED("Recovered (Paused)");

  val isActiveExecution: Boolean
    get() =
      this == RUNNING ||
        this == ESTIMATING ||
        this == AWAITING_APPROVAL ||
        this == AWAITING_ROADMAP_REVIEW ||
        this == AWAITING_MILESTONE_REVIEW
}

enum class TeamConflictResolution(val label: String) {
  PENDING("Pending Resolution"),
  ACCEPT_INCOMING("Accept Incoming Edit"),
  KEEP_CURRENT("Keep Current Workspace File"),
  REJECT_CHANGE("Reject Conflicting Change"),
}

data class TeamMemberConfig(
  val memberId: String,
  val customName: String,
  val providerId: String,
  val providerName: String,
  val configId: String,
  val configLabel: String,
  val modelId: String,
  val modelDisplayName: String,
  val roles: Set<TeamRole>,
  val customInstructions: String = "",
  val canEditFiles: Boolean = roles.any { it.defaultCanEditFiles },
  val canUseMcp: Boolean = false,
  val canUseMother: Boolean = false,
  val allowedMcpIntegrationIds: Set<String> = emptySet(),
  val maxMemberRequests: Int? = null,
  val maxMemberSpendUsd: Double? = null,
  val orderIndex: Int = 0,
  val enabled: Boolean = true,
) {
  val primaryRole: TeamRole
    get() = roles.firstOrNull() ?: TeamRole.IMPLEMENTER

  val effectiveRolesLabel: String
    get() = roles.joinToString(" + ") { it.shortLabel }.ifBlank { "Unassigned" }

  fun supportsRole(role: TeamRole): Boolean = role in roles

  fun toCallerPrincipal(): CallerPrincipal =
    CallerPrincipal(
      type = CallerPrincipalType.TEAM_MEMBER,
      id = memberId,
      displayName = "$customName ($modelDisplayName)",
      providerId = providerId,
      modelId = modelId,
      configId = configId,
    )
}

data class TeamExecutionPolicy(
  val concurrencyLimit: Int = 2,
  val maxTotalRequests: Int = 40,
  val maxTotalSpendUsd: Double? = null,
  val maxTaskDurationSec: Int = 180,
  val maxRetries: Int = 2,
  val maxOrchestrationCycles: Int = 4,
  val allowFailoverAcrossConfigs: Boolean = true,
  val allowFailoverToLowerOrEqualCostOnly: Boolean = true,
  val requirePreRunConfirmation: Boolean = true,
  val requireConfirmationAboveUsd: Double = 0.05,
  val enableMotherCursors: Boolean = true,
  val allowHeadGitOperations: Boolean = false,
  val allowHeadDeploymentOperations: Boolean = false,
)

data class TeamDefinition(
  val id: String,
  val name: String,
  val description: String = "",
  val projectScopeId: String? = null,
  val isDefaultTemplate: Boolean = false,
  val members: List<TeamMemberConfig>,
  val executionPolicy: TeamExecutionPolicy = TeamExecutionPolicy(),
  val executionMode: TeamExecutionMode = TeamExecutionMode.FOLLOW_GLOBAL,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val updatedAtEpochMs: Long = createdAtEpochMs,
) {
  companion object {
    const val DEFAULT_TEAM_ID = "team_default_implementer_debugger"

    /**
     * Authoritative default team containing EXACTLY two members:
     * 1. Implementer
     * 2. Debugger
     */
    fun createDefaultTeam(
      id: String = DEFAULT_TEAM_ID,
      name: String = "Core Dev Team",
      projectScopeId: String? = null,
      implementerProviderId: String = "",
      implementerProviderName: String = "Unassigned Provider",
      implementerConfigId: String = "",
      implementerConfigLabel: String = "Select config",
      implementerModelId: String = "",
      implementerModelDisplayName: String = "Select model",
      debuggerProviderId: String = implementerProviderId,
      debuggerProviderName: String = implementerProviderName,
      debuggerConfigId: String = implementerConfigId,
      debuggerConfigLabel: String = implementerConfigLabel,
      debuggerModelId: String = implementerModelId,
      debuggerModelDisplayName: String = implementerModelDisplayName,
      nowMs: Long = System.currentTimeMillis(),
    ): TeamDefinition {
      val implementer =
        TeamMemberConfig(
          memberId = "${id}_member_implementer",
          customName = "Implementer",
          providerId = implementerProviderId,
          providerName = implementerProviderName,
          configId = implementerConfigId,
          configLabel = implementerConfigLabel,
          modelId = implementerModelId,
          modelDisplayName = implementerModelDisplayName,
          roles = setOf(TeamRole.IMPLEMENTER),
          customInstructions = "Implement requested changes cleanly in the shared workspace without modifying unrelated modules.",
          canEditFiles = true,
          canUseMcp = false,
          canUseMother = false,
          orderIndex = 0,
        )
      val debugger =
        TeamMemberConfig(
          memberId = "${id}_member_debugger",
          customName = "Debugger",
          providerId = debuggerProviderId,
          providerName = debuggerProviderName,
          configId = debuggerConfigId,
          configLabel = debuggerConfigLabel,
          modelId = debuggerModelId,
          modelDisplayName = debuggerModelDisplayName,
          roles = setOf(TeamRole.DEBUGGER),
          customInstructions = "Independently verify implementation against original user requirements, diagnostics, tests, and runtime errors.",
          canEditFiles = false,
          canUseMcp = false,
          canUseMother = false,
          orderIndex = 1,
        )
      return TeamDefinition(
        id = id,
        name = name,
        description = "Default two-agent development team (Implementer + independent Debugger).",
        projectScopeId = projectScopeId,
        isDefaultTemplate = id == DEFAULT_TEAM_ID,
        members = listOf(implementer, debugger),
        createdAtEpochMs = nowMs,
        updatedAtEpochMs = nowMs,
      )
    }
  }
}

data class TeamTask(
  val id: String,
  val sessionId: String,
  val projectId: String,
  val orderIndex: Int,
  val title: String,
  val description: String,
  val assignedMemberId: String?,
  val supportingMemberIds: List<String> = emptyList(),
  val requiredRole: TeamRole,
  val priority: TeamTaskPriority = TeamTaskPriority.MEDIUM,
  val dependencyTaskIds: List<String> = emptyList(),
  val status: TeamTaskStatus = TeamTaskStatus.PLANNED,
  val relevantFiles: List<String> = emptyList(),
  val stagedChangeSetId: String? = null,
  val completionEvidence: String? = null,
  val verificationSummary: String? = null,
  val errorMessage: String? = null,
  val attemptCount: Int = 0,
  val retryCount: Int = 0,
  val cycleCount: Int = 0,
  val featureId: String? = null,
  val acceptanceCriteria: String? = null,
  val assignedTests: String? = null,
  val headGeneratedBrief: String? = null,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val startedAtEpochMs: Long? = null,
  val completedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long = createdAtEpochMs,
)

data class TeamInternalMessage(
  val id: String,
  val sessionId: String,
  val taskId: String? = null,
  val type: TeamInternalMessageType,
  val fromMemberId: String,
  val fromMemberName: String,
  val fromRole: TeamRole?,
  val toMemberId: String? = null,
  val toMemberName: String? = null,
  val summary: String,
  val details: String = "",
  val referencedFiles: List<String> = emptyList(),
  val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class TeamDecisionRecord(
  val id: String,
  val sessionId: String,
  val actorMemberId: String,
  val actorLabel: String,
  val decisionTitle: String,
  val rationale: String,
  val affectedTaskIds: List<String> = emptyList(),
  val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class TeamFileLock(
  val path: String,
  val ownerMemberId: String,
  val ownerMemberName: String,
  val taskId: String,
  val baseContentHash: String,
  val acquiredAtEpochMs: Long = System.currentTimeMillis(),
)

data class TeamFileConflict(
  val id: String,
  val sessionId: String,
  val projectId: String,
  val path: String,
  val taskId: String,
  val proposingMemberId: String,
  val proposingMemberName: String,
  val baseContentHash: String,
  val currentWorkspaceHash: String,
  val currentWorkspaceContent: String?,
  val proposedContent: String?,
  val operation: ChangeOperationType,
  val reason: String,
  val diffLines: List<DiffLine> = emptyList(),
  val resolution: TeamConflictResolution = TeamConflictResolution.PENDING,
  val resolvedBy: String? = null,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
  val resolvedAtEpochMs: Long? = null,
)

data class TeamVerificationFinding(
  val id: String,
  val taskId: String,
  val reviewerMemberId: String,
  val reviewerName: String,
  val reviewerRole: TeamRole,
  val passed: Boolean,
  val severityLabel: String,
  val isVerifiedEvidence: Boolean,
  val summary: String,
  val details: String = "",
  val affectedFiles: List<String> = emptyList(),
  val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class TeamVerificationSummary(
  val implementerCompleted: Boolean = false,
  val debuggerReviewed: Boolean = false,
  val debuggerPassed: Boolean? = null,
  val testerPassed: Boolean? = null,
  val pentesterReviewed: Boolean = false,
  val pentesterPassed: Boolean? = null,
  val polisherApplied: Boolean = false,
  val automatedDiagnosticsPassed: Boolean? = null,
  val automatedTestsPassed: Boolean? = null,
  val diagnosticErrorCount: Int = 0,
  val diagnosticWarningCount: Int = 0,
  val testPassedCount: Int = 0,
  val testFailedCount: Int = 0,
  val testNotExecutedCount: Int = 0,
  val independentPeerVerification: Boolean = false,
  val unresolvedIssueCount: Int = 0,
  val findings: List<TeamVerificationFinding> = emptyList(),
)

data class TeamMemberUsage(
  val memberId: String,
  val memberName: String,
  val providerName: String,
  val modelId: String,
  val activeModelDisplayName: String,
  val requestCount: Int = 0,
  val failedRequests: Int = 0,
  val retryCount: Int = 0,
  val actualInputTokens: Long = 0L,
  val actualOutputTokens: Long = 0L,
  val estimatedInputTokens: Long = 0L,
  val estimatedOutputTokens: Long = 0L,
  val usageSource: UsageSource = UsageSource.UNAVAILABLE,
  val estimatedCostUsd: Double? = null,
  val costSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
  val mcpCallCount: Int = 0,
  val generationCreditsUsed: Double = 0.0,
  val lastBudgetBreakdown: ContextBudgetBreakdown? = null,
  val failoverHops: List<FailoverHopRecord> = emptyList(),
  val activeStatusMessage: String = "Idle",
  val isCancelled: Boolean = false,
) {
  val totalTokens: Long
    get() = actualInputTokens + actualOutputTokens + estimatedInputTokens + estimatedOutputTokens
}

data class TeamUsageSummary(
  val totalRequests: Int = 0,
  val failedRequests: Int = 0,
  val totalRetries: Int = 0,
  val totalActualTokens: Long = 0L,
  val totalEstimatedTokens: Long = 0L,
  val estimatedCostUsd: Double? = null,
  val hasUnpricedModels: Boolean = false,
  val totalMcpCalls: Int = 0,
  val totalGenerationCredits: Double = 0.0,
  val memberUsages: Map<String, TeamMemberUsage> = emptyMap(),
)

data class TeamCostEstimate(
  val estimatedInputTokensTotal: Long,
  val estimatedOutputTokensTotal: Long,
  val estimatedMinRequests: Int,
  val estimatedMaxRequests: Int,
  val estimatedCostUsd: Double?,
  val pricedMemberCount: Int,
  val unpricedMemberCount: Int,
  val requiresConfirmation: Boolean,
  val summaryText: String,
)

data class TeamFinalReport(
  val sessionId: String,
  val projectId: String,
  val generatedAtEpochMs: Long = System.currentTimeMillis(),
  val headline: String,
  val userGoalSummary: String,
  val executedRoles: List<TeamRole> = emptyList(),
  val skippedRolesWithReasons: Map<TeamRole, String> = emptyMap(),
  val completedTaskCount: Int = 0,
  val totalTaskCount: Int = 0,
  val modifiedFiles: List<String> = emptyList(),
  val stagedChangeSetIds: List<String> = emptyList(),
  val verificationSummary: TeamVerificationSummary = TeamVerificationSummary(),
  val unresolvedDefectsOrConflicts: List<String> = emptyList(),
  val usageSummary: TeamUsageSummary = TeamUsageSummary(),
  val honestyNotes: List<String> = emptyList(),
)

data class TeamSession(
  val id: String,
  val teamId: String,
  val teamName: String,
  val projectId: String,
  val userPrompt: String,
  val status: TeamSessionStatus = TeamSessionStatus.IDLE,
  val membersSnapshot: List<TeamMemberConfig> = emptyList(),
  val executionPolicy: TeamExecutionPolicy = TeamExecutionPolicy(),
  val headMemberId: String? = null,
  val headModeLabel: String = "Built-in Head Coordinator",
  val tasks: List<TeamTask> = emptyList(),
  val messages: List<TeamInternalMessage> = emptyList(),
  val decisions: List<TeamDecisionRecord> = emptyList(),
  val activeLocks: List<TeamFileLock> = emptyList(),
  val conflicts: List<TeamFileConflict> = emptyList(),
  val verificationSummary: TeamVerificationSummary = TeamVerificationSummary(),
  val usageSummary: TeamUsageSummary = TeamUsageSummary(),
  val costEstimate: TeamCostEstimate? = null,
  val finalReport: TeamFinalReport? = null,
  val activeCycleCount: Int = 0,
  val isMasterLooping: Boolean = false,
  val masterLoopState: MasterLoopSessionState = MasterLoopSessionState(),
  val wasRunningBeforeExit: Boolean = false,
  val pauseOrStopReason: String? = null,
  val lastErrorMessage: String? = null,
  val startedAtEpochMs: Long? = null,
  val completedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
  val completedTaskCount: Int
    get() = tasks.count { it.status == TeamTaskStatus.COMPLETED }

  val pendingConflictCount: Int
    get() = conflicts.count { it.resolution == TeamConflictResolution.PENDING }

  val progressFraction: Float
    get() = if (tasks.isEmpty()) 0f else completedTaskCount.toFloat() / tasks.size.toFloat()
}
