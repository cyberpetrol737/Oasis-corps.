package com.example.data.teams

import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.domain.model.AIProvider
import com.example.domain.model.MasterLoopCompletionReport
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.MasterLoopCycleRecord
import com.example.domain.model.MasterLoopHistoryEvent
import com.example.domain.model.MasterLoopHistoryType
import com.example.domain.model.MasterLoopMemberActivity
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.MasterLoopRoadmap
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskStatus
import com.example.domain.model.TeamUsageSummary
import java.util.Locale
import java.util.UUID

sealed interface HeadReassessmentOutcome {
  data class Complete(
    val roadmap: MasterLoopRoadmap,
    val summary: String,
  ) : HeadReassessmentOutcome

  data class ContinueNextCycle(
    val roadmap: MasterLoopRoadmap,
    val summary: String,
    val followUpTasks: List<TeamTask> = emptyList(),
  ) : HeadReassessmentOutcome

  data class PauseForMilestone(
    val roadmap: MasterLoopRoadmap,
    val phaseName: String,
    val summary: String,
  ) : HeadReassessmentOutcome

  data class Blocked(
    val roadmap: MasterLoopRoadmap,
    val summary: String,
  ) : HeadReassessmentOutcome

  data class HeadFailed(
    val errorMessage: String,
    val category: com.example.domain.model.ProviderErrorCategory?,
  ) : HeadReassessmentOutcome
}

/**
 * Supervises the continuous Master Looping cycle:
 * PLAN -> DELEGATE -> EXECUTE -> REVIEW -> VERIFY -> REASSESS -> REPEAT
 * Ensures honest completion detection against actual workspace files, verification findings,
 * pending conflicts, and user-added requirements.
 */
class MasterLoopCycleSupervisor(
  private val providerService: ProviderService,
  private val planningService: MasterLoopPlanningService,
  private val verificationCoordinator: TeamVerificationCoordinator,
) {

  fun synchronizeRoadmapWithTasks(
    session: TeamSession,
    diagnosticsPassed: Boolean?,
    testsPassed: Boolean?,
  ): MasterLoopRoadmap? {
    val roadmap = session.masterLoopState.roadmap ?: return null
    val tasksByFeature = session.tasks.filter { it.featureId != null }.groupBy { it.featureId!! }
    val pendingConflicts = session.conflicts.any { it.resolution == TeamConflictResolution.PENDING }
    val failedVerifiers = session.verificationSummary.findings.any { !it.passed }

    val updatedFeatures =
      roadmap.features.map { feat ->
        if (feat.status == RoadmapFeatureStatus.DEFERRED) return@map feat
        val allFeatureTasks = tasksByFeature[feat.id].orEmpty()
        val latestFeatureCycle = allFeatureTasks.maxOfOrNull { it.cycleCount }
        val featureTasks =
          if (latestFeatureCycle != null) allFeatureTasks.filter { it.cycleCount == latestFeatureCycle }
          else allFeatureTasks
        val hasFailedOrBlocked =
          featureTasks.any { it.status == TeamTaskStatus.FAILED || it.status == TeamTaskStatus.BLOCKED }
        val hasRunning =
          featureTasks.any { it.status == TeamTaskStatus.IN_PROGRESS || it.status == TeamTaskStatus.ASSIGNED }
        val allFeatureTasksDone =
          featureTasks.isNotEmpty() && featureTasks.all { it.status == TeamTaskStatus.COMPLETED }

        val nextStatus =
          when {
            featureTasks.isEmpty() -> feat.status
            hasRunning -> RoadmapFeatureStatus.IN_PROGRESS
            hasFailedOrBlocked -> RoadmapFeatureStatus.BLOCKED
            allFeatureTasksDone && (pendingConflicts || failedVerifiers || diagnosticsPassed == false || testsPassed == false) ->
              RoadmapFeatureStatus.UNDER_REVIEW
            allFeatureTasksDone -> RoadmapFeatureStatus.COMPLETED
            else -> RoadmapFeatureStatus.READY
          }
        feat.copy(status = nextStatus)
      }

    return roadmap.copy(features = updatedFeatures, updatedAtEpochMs = System.currentTimeMillis())
  }

  suspend fun reviewAndReassessCycle(
    session: TeamSession,
    headMember: TeamMemberConfig,
    providers: List<AIProvider>,
    unsavedOverrides: Map<String, String>,
    knownSecrets: List<String>,
  ): HeadReassessmentOutcome {
    val autoChecks =
      verificationCoordinator.runWorkspaceDiagnosticsAndTests(
        projectId = session.projectId,
        unsavedOverrides = unsavedOverrides,
        knownSecrets = knownSecrets,
      )
    val syncedRoadmap =
      synchronizeRoadmapWithTasks(
        session = session,
        diagnosticsPassed = autoChecks?.let { it.errorIssues.isEmpty() },
        testsPassed = autoChecks?.testReport?.let { it.failedCount == 0 },
      ) ?: return HeadReassessmentOutcome.Blocked(
        roadmap =
          MasterLoopRoadmap(
            projectObjective = session.userPrompt,
            requirementsInterpretation = "Missing roadmap state",
          ),
        summary = "Blocked: missing Master Looping roadmap.",
      )

    val cycleNumber = session.activeCycleCount.coerceAtLeast(1)
    val cycleTasks = session.tasks.filter { it.cycleCount == cycleNumber }
    val pendingConflicts = session.conflicts.count { it.resolution == TeamConflictResolution.PENDING }
    val failedFindings = session.verificationSummary.findings.filter { !it.passed && it.taskId in cycleTasks.map { t -> t.id }.toSet() }
    val hasPendingUserItems =
      session.masterLoopState.pendingUserFeatures.isNotEmpty() ||
        session.masterLoopState.pendingUserInstructions.isNotEmpty()

    val headPrompt =
      buildHeadReassessmentPrompt(
        session = session,
        roadmap = syncedRoadmap,
        cycleTasks = cycleTasks,
        pendingConflicts = pendingConflicts,
        diagErrorCount = autoChecks?.errorIssues?.size ?: 0,
        testFailedCount = autoChecks?.testReport?.failedCount ?: 0,
        failedFindingsCount = failedFindings.size,
      )

    // Ask the configured Head model to review & decide if enabled in providers
    val hasLiveConfig =
      providers.any { p -> p.id == headMember.providerId && p.configs.any { c -> c.id == headMember.configId } }
    var headReplyText = ""
    if (hasLiveConfig) {
      val callRes =
        providerService.streamProjectChat(
          configId = headMember.configId,
          modelId = headMember.modelId,
          systemPrompt =
            "You are the Master Looping Head Supervisor. Inspect actual work products, verification results, conflicts, and remaining features. End your response with 'DECISION: COMPLETED', 'DECISION: CONTINUE', or 'DECISION: BLOCKED'.",
          messages = listOf(ProviderChatMessage(role = "user", content = headPrompt)),
          tools = emptyList(),
          preferStreaming = false,
        )
      if (!callRes.success) {
        return HeadReassessmentOutcome.HeadFailed(
          errorMessage = callRes.errorMessage ?: "Head failed during cycle review.",
          category = callRes.errorCategory,
        )
      }
      headReplyText = callRes.replyText
    }

    val remainingFeatures =
      syncedRoadmap.features.filter {
        it.status != RoadmapFeatureStatus.COMPLETED && it.status != RoadmapFeatureStatus.DEFERRED
      }
    val hasHardBlockers =
      pendingConflicts > 0 ||
        (autoChecks?.errorIssues?.isNotEmpty() == true) ||
        (autoChecks?.testReport?.failedCount ?: 0) > 0 ||
        failedFindings.isNotEmpty()

    val followUpTasks =
      if (hasHardBlockers && !session.tasks.any { !it.status.isTerminal && it.cycleCount > cycleNumber }) {
        val impl =
          session.membersSnapshot.firstOrNull { it.enabled && TeamRole.IMPLEMENTER in it.roles && it.modelId.isNotBlank() }
        if (impl != null) {
          val issueSummary =
            buildList {
              if (pendingConflicts > 0) add("$pendingConflicts unresolved file conflict(s)")
              if ((autoChecks?.errorIssues?.size ?: 0) > 0) add("${autoChecks?.errorIssues?.size} diagnostic error(s)")
              if ((autoChecks?.testReport?.failedCount ?: 0) > 0) add("${autoChecks?.testReport?.failedCount} failed test(s)")
              failedFindings.forEach { add("[${it.reviewerRole.shortLabel}] ${it.summary}") }
            }.joinToString("; ")
          val now = System.currentTimeMillis()
          val orderBase = (session.tasks.maxOfOrNull { it.orderIndex } ?: -1) + 1
          listOf(
            TeamTask(
              id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
              sessionId = session.id,
              projectId = session.projectId,
              orderIndex = orderBase,
              title = "Remediate Cycle $cycleNumber verification/diagnostic findings",
              description = "Resolve issues identified during Cycle $cycleNumber review: $issueSummary",
              assignedMemberId = impl.memberId,
              requiredRole = TeamRole.IMPLEMENTER,
              priority = com.example.domain.model.TeamTaskPriority.CRITICAL,
              status = TeamTaskStatus.READY,
              relevantFiles = cycleTasks.flatMap { it.relevantFiles }.distinct(),
              cycleCount = cycleNumber + 1,
              headGeneratedBrief = "HEAD REMEDIATION BRIEF: Fix verified defects before completion: $issueSummary",
              createdAtEpochMs = now,
              updatedAtEpochMs = now,
            )
          )
        } else emptyList()
      } else emptyList()

    // Anti-premature completion guard: Head cannot declare COMPLETED while blockers, failures, or remaining features exist
    val summaryLine =
      headReplyText.lineSequence().firstOrNull { it.isNotBlank() }?.take(180)
        ?: "Cycle $cycleNumber reviewed: ${syncedRoadmap.features.count { it.status == RoadmapFeatureStatus.COMPLETED }}/${syncedRoadmap.features.size} feature(s) complete."

    if (pendingConflicts > 0 && remainingFeatures.isEmpty() && followUpTasks.isEmpty()) {
      return HeadReassessmentOutcome.Blocked(
        roadmap = syncedRoadmap,
        summary = "Blocked: $pendingConflicts pending file conflict(s) require user resolution.",
      )
    }

    if (remainingFeatures.isEmpty() && !hasHardBlockers && !hasPendingUserItems) {
      return HeadReassessmentOutcome.Complete(
        roadmap = syncedRoadmap,
        summary = summaryLine,
      )
    }

    // Milestone pause check
    val config = session.masterLoopState.config
    val completedCount = syncedRoadmap.features.count { it.status == RoadmapFeatureStatus.COMPLETED }
    if (config.additionalPreferences.pauseForUserReviewAtMilestones && completedCount > 0 && remainingFeatures.isNotEmpty()) {
      val phaseName =
        syncedRoadmap.phases.firstOrNull { p ->
          remainingFeatures.any { f -> f.phaseIndex == p.phaseIndex }
        }?.name ?: "Phase Milestone"
      return HeadReassessmentOutcome.PauseForMilestone(
        roadmap = syncedRoadmap,
        phaseName = phaseName,
        summary = "Completed $completedCount/${syncedRoadmap.features.size} feature(s). Review milestone before continuing.",
      )
    }

    return HeadReassessmentOutcome.ContinueNextCycle(
      roadmap = syncedRoadmap,
      summary = summaryLine,
      followUpTasks = followUpTasks,
    )
  }

  fun evaluateCompletionStatus(session: TeamSession): MasterLoopCompletionStatus {
    val roadmap = session.masterLoopState.roadmap
    return when (session.status) {
      TeamSessionStatus.STOPPED,
      TeamSessionStatus.FAILED -> {
        val anyDone = roadmap?.features?.any { it.status == RoadmapFeatureStatus.COMPLETED } == true || session.completedTaskCount > 0
        if (anyDone) MasterLoopCompletionStatus.PARTIALLY_COMPLETED else MasterLoopCompletionStatus.FAILED
      }
      TeamSessionStatus.BLOCKED -> MasterLoopCompletionStatus.BLOCKED
      TeamSessionStatus.PAUSED,
      TeamSessionStatus.PAUSED_QUOTA_WAIT,
      TeamSessionStatus.RECOVERED_PAUSED,
      TeamSessionStatus.AWAITING_MILESTONE_REVIEW -> MasterLoopCompletionStatus.PAUSED
      TeamSessionStatus.COMPLETED -> {
        val nonDeferred = roadmap?.features?.filter { it.status != RoadmapFeatureStatus.DEFERRED }.orEmpty()
        val allFeatsDone = nonDeferred.isEmpty() || nonDeferred.all { it.status == RoadmapFeatureStatus.COMPLETED }
        val latestCycle = session.tasks.maxOfOrNull { it.cycleCount } ?: session.activeCycleCount
        val blockers =
          session.pendingConflictCount > 0 ||
            session.tasks.any { it.cycleCount == latestCycle && it.status == TeamTaskStatus.FAILED }
        if (allFeatsDone && !blockers) MasterLoopCompletionStatus.COMPLETED
        else MasterLoopCompletionStatus.PARTIALLY_COMPLETED
      }
      else -> MasterLoopCompletionStatus.IN_PROGRESS
    }
  }

  fun buildCompletionReport(session: TeamSession): MasterLoopCompletionReport {
    val state = session.masterLoopState
    val roadmap = state.roadmap
    val completionStatus = evaluateCompletionStatus(session)
    val features = roadmap?.features.orEmpty()
    val completedNames = features.filter { it.status == RoadmapFeatureStatus.COMPLETED }.map { it.title }
    val remainingNames =
      features
        .filter { it.status != RoadmapFeatureStatus.COMPLETED && it.status != RoadmapFeatureStatus.DEFERRED }
        .map { "${it.title} (${it.status.label})" }

    val verifiedCriteria = mutableListOf<String>()
    val unmetCriteria = mutableListOf<String>()

    if (completedNames.isNotEmpty()) {
      verifiedCriteria += "${completedNames.size}/${features.size} roadmap feature(s) completed."
    }
    if (session.verificationSummary.debuggerPassed == true) {
      verifiedCriteria += "Independent Debugger check passed."
    } else if (session.verificationSummary.debuggerReviewed) {
      unmetCriteria += "Debugger reported unresolved issue(s)."
    }
    if (session.verificationSummary.automatedDiagnosticsPassed == true) {
      verifiedCriteria += "Project diagnostics clean (0 errors)."
    } else if ((session.verificationSummary.diagnosticErrorCount) > 0) {
      unmetCriteria += "${session.verificationSummary.diagnosticErrorCount} diagnostic error(s) remaining."
    }
    if (session.pendingConflictCount > 0) {
      unmetCriteria += "${session.pendingConflictCount} file conflict(s) pending user review."
    }
    remainingNames.forEach { unmetCriteria += "Remaining feature: $it" }

    val optionalRecs =
      features
        .filter { it.origin == RoadmapFeatureOrigin.HEAD_RECOMMENDED && it.status != RoadmapFeatureStatus.COMPLETED }
        .map { it.title }

    val headline =
      when (completionStatus) {
        MasterLoopCompletionStatus.COMPLETED ->
          "Master Looping completed cleanly across ${state.cycles.size.coerceAtLeast(session.activeCycleCount)} cycle(s)."
        MasterLoopCompletionStatus.PARTIALLY_COMPLETED ->
          "Master Looping partially completed (${completedNames.size}/${features.size} feature(s) done)."
        MasterLoopCompletionStatus.BLOCKED ->
          "Master Looping blocked pending resolution of conflicts or failures."
        MasterLoopCompletionStatus.PAUSED ->
          "Master Looping paused cleanly with progress preserved."
        MasterLoopCompletionStatus.FAILED ->
          session.masterLoopState.headUnavailableError ?: session.lastErrorMessage ?: "Master Looping failed."
        MasterLoopCompletionStatus.NOT_STARTED,
        MasterLoopCompletionStatus.IN_PROGRESS ->
          "Master Looping in progress (${completedNames.size}/${features.size} features complete)."
      }

    return MasterLoopCompletionReport(
      completionStatus = completionStatus,
      headline = headline,
      verifiedCriteria = verifiedCriteria,
      unmetCriteria = unmetCriteria,
      completedFeatures = completedNames,
      remainingFeatures = remainingNames,
      optionalRecommendations = optionalRecs,
      totalCyclesRun = maxOf(state.cycles.size, session.activeCycleCount),
      totalSpendUsd = session.usageSummary.estimatedCostUsd,
      estimatedRemainingCostUsd = state.estimatedRemainingCostUsd,
      generatedAtEpochMs = System.currentTimeMillis(),
    )
  }

  fun buildHistoryEvent(
    cycleNumber: Int,
    type: MasterLoopHistoryType,
    title: String,
    details: String = "",
    actorLabel: String = "Head",
  ): MasterLoopHistoryEvent =
    MasterLoopHistoryEvent(
      id = "mlhist_${UUID.randomUUID().toString().replace("-", "").take(10)}",
      cycleNumber = cycleNumber,
      type = type,
      title = title,
      details = details.take(400),
      actorLabel = actorLabel,
      timestampEpochMs = System.currentTimeMillis(),
    )

  fun buildMemberActivitySnapshot(session: TeamSession): Map<String, MasterLoopMemberActivity> {
    val activeByMember =
      session.tasks
        .filter { !it.status.isTerminal }
        .groupBy { it.assignedMemberId }
    val doneByMember =
      session.tasks
        .filter { it.status == TeamTaskStatus.COMPLETED }
        .groupBy { it.assignedMemberId }

    return session.membersSnapshot.associate { m ->
      val currentTask =
        activeByMember[m.memberId]?.firstOrNull { it.status == TeamTaskStatus.IN_PROGRESS }
          ?: activeByMember[m.memberId]?.firstOrNull { it.status == TeamTaskStatus.BLOCKED }
          ?: activeByMember[m.memberId]?.firstOrNull()
      val blockedTask = activeByMember[m.memberId]?.firstOrNull { it.status == TeamTaskStatus.BLOCKED }
      val lastDone = doneByMember[m.memberId]?.lastOrNull()
      val usage = session.usageSummary.memberUsages[m.memberId]
      val statusLabel =
        when {
          !m.enabled || usage?.isCancelled == true -> "Unavailable"
          currentTask?.status == TeamTaskStatus.IN_PROGRESS -> "Executing"
          blockedTask != null -> "Blocked"
          currentTask != null -> "Queued"
          lastDone != null -> "Done"
          else -> "Standby"
        }
      m.memberId to
        MasterLoopMemberActivity(
          memberId = m.memberId,
          memberName = m.customName,
          rolesLabel = m.effectiveRolesLabel,
          currentTaskId = currentTask?.id,
          currentTaskTitle = currentTask?.title,
          statusLabel = statusLabel,
          lastResultSummary = lastDone?.completionEvidence?.take(120),
          isWaitingOrBlocked = blockedTask != null,
          blockerReason = blockedTask?.errorMessage,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
    }
  }

  fun buildCycleRecord(
    cycleNumber: Int,
    tasksInCycle: List<TeamTask>,
    reviewSummary: String,
    verificationSummary: String,
    reassessmentDecision: String,
    usageSummary: TeamUsageSummary,
  ): MasterLoopCycleRecord =
    MasterLoopCycleRecord(
      cycleNumber = cycleNumber,
      summary = "Cycle $cycleNumber · ${tasksInCycle.count { it.status == TeamTaskStatus.COMPLETED }}/${tasksInCycle.size} tasks completed",
      focusedFeatureIds = tasksInCycle.mapNotNull { it.featureId }.distinct(),
      assignedTaskIds = tasksInCycle.map { it.id },
      completedTaskIds = tasksInCycle.filter { it.status == TeamTaskStatus.COMPLETED }.map { it.id },
      failedTaskIds = tasksInCycle.filter { it.status == TeamTaskStatus.FAILED }.map { it.id },
      reviewSummary = reviewSummary,
      verificationSummary = verificationSummary,
      reassessmentDecision = reassessmentDecision,
      cycleCostUsd = usageSummary.estimatedCostUsd,
      cycleTokens = usageSummary.totalActualTokens + usageSummary.totalEstimatedTokens,
      completedAtEpochMs = System.currentTimeMillis(),
    )

  private fun buildHeadReassessmentPrompt(
    session: TeamSession,
    roadmap: MasterLoopRoadmap,
    cycleTasks: List<TeamTask>,
    pendingConflicts: Int,
    diagErrorCount: Int,
    testFailedCount: Int,
    failedFindingsCount: Int,
  ): String = buildString {
    appendLine("MASTER LOOPING CYCLE ${session.activeCycleCount.coerceAtLeast(1)} REVIEW & REASSESSMENT")
    appendLine("Project Objective: ${roadmap.projectObjective}")
    appendLine()
    appendLine("FEATURE ROADMAP STATUS:")
    roadmap.features.forEach { f ->
      appendLine("- [${f.status.label} | ${f.origin.label}] ${f.title}")
    }
    appendLine()
    appendLine("CYCLE TASK OUTCOMES:")
    cycleTasks.forEach { t ->
      appendLine("- [${t.requiredRole.shortLabel}] ${t.title} => ${t.status.label}${t.errorMessage?.let { " (Error: $it)" }.orEmpty()}")
      t.completionEvidence?.take(160)?.let { appendLine("  Evidence: $it") }
    }
    appendLine()
    appendLine("VERIFICATION SIGNALS:")
    appendLine("- Pending file conflicts: $pendingConflicts")
    appendLine("- Workspace diagnostic errors: $diagErrorCount")
    appendLine("- Automated test failures: $testFailedCount")
    appendLine("- Failed peer review findings: $failedFindingsCount")
    if (session.masterLoopState.pendingUserFeatures.isNotEmpty()) {
      appendLine("- Pending user-added features: ${session.masterLoopState.pendingUserFeatures.joinToString(", ") { it.title }}")
    }
    if (session.masterLoopState.pendingUserInstructions.isNotEmpty()) {
      appendLine("- Latest user instructions: ${session.masterLoopState.pendingUserInstructions.joinToString(" | ")}")
    }
  }.trim()
}
