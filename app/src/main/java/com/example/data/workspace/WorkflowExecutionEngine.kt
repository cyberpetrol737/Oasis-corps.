package com.example.data.workspace

import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.ProjectTestRunnerService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.UsageTrackingService
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.TaskVerificationState
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskStatus
import com.example.domain.model.WorkflowVerificationMode
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Dependency-aware workflow orchestration engine for Oasis Corp.
 *
 * Reuses existing infrastructure without duplication:
 * - WorkspaceAiOrchestrator (ModelRoutingEngine, ProviderService, UsageTrackingService)
 * - WorkspaceChangeReviewService (user-gated diff staging on the shared workspace filesystem)
 * - ProjectDiagnosticsEngine & ProjectTestRunnerService (authentic post-change verification)
 */
class WorkflowExecutionEngine(
  private val projectService: ProjectService,
  private val providerService: ProviderService,
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
  private val testRunnerService: ProjectTestRunnerService = ProjectTestRunnerService(),
) {

  private val repository = projectService.repository

  /**
   * Reconciles any workflows left in RUNNING state across app restart/process kill
   * without ever assuming incomplete tasks succeeded.
   */
  suspend fun reconcileInterruptedWorkflows(projectId: String): Int =
    withContext(kotlinx.coroutines.Dispatchers.IO) {
      val runs = repository.getWorkflowRuns(projectId)
      var recoveredCount = 0
      val now = System.currentTimeMillis()

      for (run in runs) {
        val hasRunningTask = run.tasks.any { it.status == WorkflowTaskStatus.RUNNING }
        if (run.status == WorkflowRunStatus.RUNNING || hasRunningTask) {
          val updatedTasks =
            run.tasks.map { task ->
              if (task.status == WorkflowTaskStatus.RUNNING) {
                task.copy(
                  status = WorkflowTaskStatus.WAITING,
                  needsRecovery = true,
                  errorMessage =
                    "Interrupted before completion. Inspect workspace changes and Retry or Skip.",
                  updatedAtEpochMs = now,
                )
              } else {
                task
              }
            }
          val updatedRun =
            run.copy(
              status = WorkflowRunStatus.NEEDS_RECOVERY,
              currentTaskId = null,
              tasks = WorkflowDependencyResolver.reconcileTaskStatuses(updatedTasks),
              errorMessage =
                "Workflow interrupted mid-execution. Review recovery state before continuing.",
              updatedAtEpochMs = now,
            )
          repository.saveWorkflowRun(updatedRun)
          recoveredCount++
        }
      }
      recoveredCount
    }

  suspend fun pauseWorkflow(workflowId: String): ProjectOperationResult<WorkflowRun> =
    mutateRun(workflowId) { run ->
      if (run.status == WorkflowRunStatus.COMPLETED ||
        run.status == WorkflowRunStatus.COMPLETED_WITH_WARNINGS ||
        run.status == WorkflowRunStatus.CANCELLED
      ) {
        return@mutateRun ProjectOperationResult.Error("Completed or cancelled workflows cannot be paused.")
      }
      val now = System.currentTimeMillis()
      val updatedTasks =
        run.tasks.map { task ->
          if (task.status == WorkflowTaskStatus.RUNNING) {
            task.copy(
              status = WorkflowTaskStatus.WAITING,
              needsRecovery = true,
              errorMessage = "Paused mid-execution; resume or retry to continue cleanly.",
              updatedAtEpochMs = now,
            )
          } else {
            task
          }
        }
      val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(updatedTasks)
      ProjectOperationResult.Success(
        run.copy(
          status = WorkflowRunStatus.PAUSED,
          currentTaskId = null,
          tasks = reconciled,
          updatedAtEpochMs = now,
        )
      )
    }

  suspend fun resumeWorkflow(workflowId: String): ProjectOperationResult<WorkflowRun> =
    mutateRun(workflowId) { run ->
      if (run.status == WorkflowRunStatus.CANCELLED || run.status == WorkflowRunStatus.COMPLETED) {
        return@mutateRun ProjectOperationResult.Error("Cannot resume a ${run.status.label.lowercase(Locale.US)} workflow.")
      }
      val now = System.currentTimeMillis()
      val clearedTasks =
        run.tasks.map { task ->
          if (task.needsRecovery && task.status == WorkflowTaskStatus.WAITING) {
            task.copy(needsRecovery = false, errorMessage = null, updatedAtEpochMs = now)
          } else {
            task
          }
        }
      val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(clearedTasks)
      val hasPendingReview = reconciled.any { it.status == WorkflowTaskStatus.NEEDS_REVIEW }
      val hasReady = reconciled.any { it.status == WorkflowTaskStatus.READY }
      val candidateRun =
        run.copy(
          status = if (hasReady && !hasPendingReview) WorkflowRunStatus.RUNNING else WorkflowRunStatus.PAUSED,
          tasks = reconciled,
          authorizedByUser = true,
        )
      val derived = deriveWorkflowStatus(candidateRun)
      val nextStatus =
        if ((derived == WorkflowRunStatus.PAUSED || derived == WorkflowRunStatus.NEEDS_RECOVERY) &&
          hasReady &&
          !hasPendingReview
        ) {
          WorkflowRunStatus.RUNNING
        } else {
          derived
        }
      ProjectOperationResult.Success(
        candidateRun.copy(
          status = nextStatus,
          errorMessage = null,
          updatedAtEpochMs = now,
        )
      )
    }

  suspend fun cancelWorkflow(workflowId: String): ProjectOperationResult<WorkflowRun> =
    mutateRun(workflowId) { run ->
      val now = System.currentTimeMillis()
      val cancelledTasks =
        run.tasks.map { task ->
          when (task.status) {
            WorkflowTaskStatus.COMPLETED,
            WorkflowTaskStatus.SKIPPED,
            WorkflowTaskStatus.FAILED -> task
            else ->
              task.copy(
                status = WorkflowTaskStatus.CANCELLED,
                needsRecovery = false,
                updatedAtEpochMs = now,
              )
          }
        }
      ProjectOperationResult.Success(
        run.copy(
          status = WorkflowRunStatus.CANCELLED,
          currentTaskId = null,
          tasks = cancelledTasks,
          updatedAtEpochMs = now,
          completedAtEpochMs = now,
        )
      )
    }

  suspend fun skipTask(workflowId: String, taskId: String): ProjectOperationResult<WorkflowRun> =
    mutateRun(workflowId) { run ->
      val target =
        run.tasks.firstOrNull { it.id == taskId }
          ?: return@mutateRun ProjectOperationResult.Error("Workflow task not found.")
      if (target.status == WorkflowTaskStatus.COMPLETED || target.status == WorkflowTaskStatus.RUNNING) {
        return@mutateRun ProjectOperationResult.Error(
          "Tasks that are currently ${target.status.label.lowercase(Locale.US)} cannot be skipped."
        )
      }
      val now = System.currentTimeMillis()
      val updatedTasks =
        run.tasks.map { task ->
          if (task.id == taskId) {
            task.copy(
              status = WorkflowTaskStatus.SKIPPED,
              needsRecovery = false,
              verificationState =
                task.verificationState.copy(
                  userApprovalPending = false,
                  fullyCompleted = false,
                  summary = "Skipped by user.",
                ),
              completedAtEpochMs = now,
              updatedAtEpochMs = now,
            )
          } else {
            task
          }
        }
      val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(updatedTasks)
      val base = run.copy(tasks = reconciled, updatedAtEpochMs = now)
      ProjectOperationResult.Success(base.copy(status = deriveWorkflowStatus(base)))
    }

  /**
   * Reusable seam for future Create Teams role/model assignment without building team UI yet.
   */
  suspend fun assignModelOverrideToTask(
    workflowId: String,
    taskId: String,
    configId: String?,
    modelId: String?,
  ): ProjectOperationResult<WorkflowRun> =
    mutateRun(workflowId) { run ->
      val now = System.currentTimeMillis()
      val updatedTasks =
        run.tasks.map { task ->
          if (task.id == taskId) {
            task.copy(
              overrideConfigId = configId,
              overrideModelId = modelId,
              updatedAtEpochMs = now,
            )
          } else {
            task
          }
        }
      ProjectOperationResult.Success(run.copy(tasks = updatedTasks, updatedAtEpochMs = now))
    }

  /**
   * Executes one specific READY, FAILED (retry), or interrupted (recovery) task using
   * strict dependency checking and scoped project context.
   */
  suspend fun executeTask(
    workflowId: String,
    taskId: String,
    unsavedOverrides: Map<String, String> = emptyMap(),
    isRetryOrRecovery: Boolean = false,
    fallbackManualConfigId: String? = null,
    fallbackManualModelId: String? = null,
    onProgress: suspend (WorkflowTask, WorkspaceOrchestrationProgress) -> Unit = { _, _ -> },
  ): ProjectOperationResult<WorkflowRun> {
    val initialRun =
      repository.getWorkflowRun(workflowId)
        ?: return ProjectOperationResult.Error("Workflow not found.")
    if (initialRun.status == WorkflowRunStatus.CANCELLED) {
      return ProjectOperationResult.Error("Workflow has been cancelled.")
    }

    val reconciledInitialTasks = WorkflowDependencyResolver.reconcileTaskStatuses(initialRun.tasks)
    val byId = reconciledInitialTasks.associateBy { it.id }
    val task =
      byId[taskId]
        ?: return ProjectOperationResult.Error("Task not found in workflow.")

    val unfinishedDeps = WorkflowDependencyResolver.unfinishedDependencies(task, byId)
    if (unfinishedDeps.isNotEmpty()) {
      return ProjectOperationResult.Error(
        "Cannot run \"${task.title}\" before dependency task(s): ${unfinishedDeps.joinToString(", ") { it.title }}."
      )
    }

    val isEligibleState =
      when (task.status) {
        WorkflowTaskStatus.READY -> true
        WorkflowTaskStatus.FAILED -> isRetryOrRecovery
        WorkflowTaskStatus.WAITING -> task.needsRecovery && isRetryOrRecovery
        WorkflowTaskStatus.NEEDS_REVIEW -> {
          val cs = task.stagedChangeSetId?.let { repository.getChangeSetById(it) }
          isRetryOrRecovery || cs == null
        }
        else -> false
      }
    if (!isEligibleState) {
      return ProjectOperationResult.Error(
        "Task \"${task.title}\" is in ${task.status.label} state and cannot run right now."
      )
    }

    // Duplicate-edit prevention guard on retry or recovery
    val priorNotes = mutableListOf<String>()
    if (task.stagedChangeSetId != null) {
      val existingCs = repository.getChangeSetById(task.stagedChangeSetId)
      if (existingCs != null) {
        val appliedPaths =
          existingCs.entries
            .filter { it.decision == FileChangeDecision.APPLIED }
            .map { it.path }
        val pendingPaths =
          existingCs.entries
            .filter { it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT }
            .map { it.path }
        if (pendingPaths.isNotEmpty()) {
          // Supersede stale un-applied change set before creating a fresh retry change set
          projectService.changeReviewService.rejectChangeSet(initialRun.projectId, existingCs.id)
          priorNotes +=
            "A previous un-applied change set for (${pendingPaths.joinToString(", ")}) was superseded by this retry."
        }
        if (appliedPaths.isNotEmpty()) {
          priorNotes +=
            "Already applied on disk from previous attempt: ${appliedPaths.joinToString(", ")}. Do not duplicate existing edits unless fixing an error."
        }
      }
    }

    val now = System.currentTimeMillis()
    val runningTask =
      task.copy(
        status = WorkflowTaskStatus.RUNNING,
        attemptCount = task.attemptCount + 1,
        retryCount = if (isRetryOrRecovery) task.retryCount + 1 else task.retryCount,
        needsRecovery = false,
        errorMessage = null,
        errorCategory = null,
        startedAtEpochMs = task.startedAtEpochMs ?: now,
        updatedAtEpochMs = now,
      )
    val runningRun =
      initialRun.copy(
        status = WorkflowRunStatus.RUNNING,
        authorizedByUser = true,
        currentTaskId = runningTask.id,
        retryCount = if (isRetryOrRecovery) initialRun.retryCount + 1 else initialRun.retryCount,
        tasks =
          WorkflowDependencyResolver.reconcileTaskStatuses(
            reconciledInitialTasks.map { if (it.id == runningTask.id) runningTask else it }
          ),
        errorMessage = null,
        updatedAtEpochMs = now,
      )
    repository.saveWorkflowRun(runningRun)

    val project =
      repository.getProjectById(runningRun.projectId)
        ?: return ProjectOperationResult.Error("Project not found.")
    val allFiles = repository.getFilesForProject(runningRun.projectId)
    val existingFilePaths = allFiles.filter { !it.isDirectory }.map { it.path }.toSet()

    val directDeps = runningTask.dependencyTaskIds.mapNotNull { depId -> byId[depId] }
    val scopedContextPaths =
      buildSet {
        runningTask.requiredContextPaths.filter { it in existingFilePaths }.forEach { add(it) }
        directDeps.flatMap { it.relatedFiles }.filter { it in existingFilePaths }.forEach { add(it) }
        runningTask.expectedOutputs.filter { it in existingFilePaths }.forEach { add(it) }
      }

    val scopedPrompt =
      buildTaskScopedPrompt(
        run = runningRun,
        task = runningTask,
        directDeps = directDeps,
        priorAttemptNotes = priorNotes,
      )

    val policy = providerService.getRoutingPolicy()
    val effectivePolicy =
      if (!runningTask.overrideConfigId.isNullOrBlank() && !runningTask.overrideModelId.isNullOrBlank()) {
        policy.copy(
          routingMode = ModelRoutingMode.MANUAL,
          preferredConfigId = runningTask.overrideConfigId,
          preferredModelId = runningTask.overrideModelId,
        )
      } else {
        policy
      }

    val effectiveManualConfigId = runningTask.overrideConfigId ?: fallbackManualConfigId
    val effectiveManualModelId = runningTask.overrideModelId ?: fallbackManualModelId

    val orchestrator = projectService.createAiOrchestrator(providerService)
    val isolatedConversationId = "wf_${runningRun.id}_${runningTask.id}_a${runningTask.attemptCount}"

    val orchResult =
      try {
        orchestrator.runRoutedTurn(
          request =
            RoutedWorkspaceRequest(
              projectId = runningRun.projectId,
              projectName = project.name,
              conversationId = isolatedConversationId,
              userPrompt = scopedPrompt,
              explicitManualConfigId = effectiveManualConfigId,
              explicitManualModelId = effectiveManualModelId,
              requestedTaskType = runningTask.preferredTaskType,
              policyOverride = effectivePolicy,
              includedPaths = scopedContextPaths,
              unsavedOverrides = unsavedOverrides,
              recordHistory = true,
            ),
          onProgress = { progress -> onProgress(runningTask, progress) },
        )
      } catch (ce: CancellationException) {
        withContext(NonCancellable) {
          val cancelNow = System.currentTimeMillis()
          val latest = repository.getWorkflowRun(workflowId) ?: runningRun
          if (latest.status != WorkflowRunStatus.PAUSED && latest.status != WorkflowRunStatus.CANCELLED) {
            val recoveredTasks =
              latest.tasks.map { t ->
                if (t.id == runningTask.id && t.status == WorkflowTaskStatus.RUNNING) {
                  t.copy(
                    status = WorkflowTaskStatus.WAITING,
                    needsRecovery = true,
                    errorMessage = "Execution interrupted before model response completed.",
                    updatedAtEpochMs = cancelNow,
                  )
                } else t
              }
            repository.saveWorkflowRun(
              latest.copy(
                status = WorkflowRunStatus.NEEDS_RECOVERY,
                currentTaskId = null,
                tasks = WorkflowDependencyResolver.reconcileTaskStatuses(recoveredTasks),
                updatedAtEpochMs = cancelNow,
              )
            )
          }
        }
        throw ce
      }

    currentCoroutineContext().ensureActive()

    // Tag staged ChangeSet with workflow task attribution so Change Review clearly identifies it
    var attributedChangeSet = orchResult.changeSet
    if (attributedChangeSet != null) {
      val taggedSummary = "[Task: ${runningTask.title}] ${attributedChangeSet.summary}"
      val updatedCs =
        attributedChangeSet.copy(
          conversationId = runningRun.conversationId,
          summary = taggedSummary,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      repository.saveChangeSet(updatedCs)
      attributedChangeSet = updatedCs
    }

    val latestRun = repository.getWorkflowRun(workflowId) ?: runningRun
    val finishTime = System.currentTimeMillis()
    val modelDisplay =
      orchResult.modelUsed.ifBlank {
        orchResult.routingDecision?.primaryCandidate?.model?.displayName ?: runningTask.assignedModelId.orEmpty()
      }

    val mergedRelatedFiles =
      (runningTask.relatedFiles +
        orchResult.proposedFiles.map { it.path } +
        attributedChangeSet?.entries?.map { it.path }.orEmpty())
        .distinct()

    val nextActualTokens =
      latestRun.actualTokensTotal +
        if (orchResult.tokenUsageRecord.usageSource == UsageSource.ACTUAL_REPORTED) {
          orchResult.tokenUsageRecord.totalTokens?.toLong() ?: 0L
        } else 0L
    val nextEstTokens =
      latestRun.estimatedTokensTotal +
        if (orchResult.tokenUsageRecord.usageSource == UsageSource.ESTIMATED) {
          orchResult.tokenUsageRecord.totalTokens?.toLong() ?: 0L
        } else 0L
    val stepCost = orchResult.tokenUsageRecord.estimatedCostUsd
    val nextCost =
      when {
        latestRun.estimatedCostUsd == null && stepCost == null -> null
        else -> (latestRun.estimatedCostUsd ?: 0.0) + (stepCost ?: 0.0)
      }
    val nextCostSource =
      if (nextCost != null && (orchResult.tokenUsageRecord.costSource == CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES || latestRun.costSource == CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES)) {
        CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES
      } else {
        CostEstimationSource.UNAVAILABLE
      }
    val nextModelsUsed =
      (latestRun.modelsUsed + listOfNotNull(modelDisplay.takeIf { it.isNotBlank() })).distinct()

    if (!orchResult.success) {
      val failedTask =
        runningTask.copy(
          status = WorkflowTaskStatus.FAILED,
          assignedProviderId = orchResult.providerIdUsed,
          assignedProviderName = orchResult.providerNameUsed,
          assignedConfigId = orchResult.configIdUsed,
          assignedModelId = orchResult.modelUsed.ifBlank { null },
          assignedModelDisplayName = modelDisplay.ifBlank { null },
          errorMessage = orchResult.errorMessage ?: "External AI request failed.",
          errorCategory = orchResult.errorCategory ?: ProviderErrorCategory.UNKNOWN,
          needsRecovery = false,
          tokensUsed = orchResult.tokenUsageRecord.totalTokens,
          usageSource = orchResult.tokenUsageRecord.usageSource,
          estimatedCostUsd = orchResult.tokenUsageRecord.estimatedCostUsd,
          costSource = orchResult.tokenUsageRecord.costSource,
          verificationState =
            TaskVerificationState(
              modelResponseCompleted = false,
              fileModificationsCompleted = false,
              verificationPassed = false,
              userApprovalPending = false,
              fullyCompleted = false,
              summary = orchResult.errorMessage ?: "Model execution failed.",
            ),
          updatedAtEpochMs = finishTime,
        )
      val reconciledTasks =
        WorkflowDependencyResolver.reconcileTaskStatuses(
          latestRun.tasks.map { if (it.id == failedTask.id) failedTask else it }
        )
      val updatedRun =
        latestRun.copy(
          currentTaskId = null,
          tasks = reconciledTasks,
          totalModelRequests = latestRun.totalModelRequests + 1,
          failedModelRequests = latestRun.failedModelRequests + 1,
          modelsUsed = nextModelsUsed,
          actualTokensTotal = nextActualTokens,
          estimatedTokensTotal = nextEstTokens,
          estimatedCostUsd = nextCost,
          costSource = nextCostSource,
          errorMessage = "Task \"${failedTask.title}\" failed: ${failedTask.errorMessage}",
          updatedAtEpochMs = finishTime,
        ).let { it.copy(status = deriveWorkflowStatus(it)) }
      repository.saveWorkflowRun(updatedRun)
      return ProjectOperationResult.Error(failedTask.errorMessage ?: "Task execution failed.")
    }

    val hasPendingChangeSet =
      attributedChangeSet != null &&
        attributedChangeSet.entries.any {
          it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT
        }

    val completedModelTask =
      runningTask.copy(
        status =
          if (hasPendingChangeSet) WorkflowTaskStatus.NEEDS_REVIEW else WorkflowTaskStatus.RUNNING,
        assignedProviderId = orchResult.providerIdUsed,
        assignedProviderName = orchResult.providerNameUsed,
        assignedConfigId = orchResult.configIdUsed,
        assignedModelId = orchResult.modelUsed.ifBlank { null },
        assignedModelDisplayName = modelDisplay.ifBlank { null },
        relatedFiles = mergedRelatedFiles,
        stagedChangeSetId = attributedChangeSet?.id ?: runningTask.stagedChangeSetId,
        completionSummary = orchResult.replyText.trim().take(600),
        needsRecovery = false,
        errorMessage = null,
        errorCategory = null,
        tokensUsed = orchResult.tokenUsageRecord.totalTokens,
        usageSource = orchResult.tokenUsageRecord.usageSource,
        estimatedCostUsd = orchResult.tokenUsageRecord.estimatedCostUsd,
        costSource = orchResult.tokenUsageRecord.costSource,
        verificationState =
          if (hasPendingChangeSet) {
            TaskVerificationState(
              modelResponseCompleted = true,
              fileModificationsCompleted = false,
              verificationPassed = null,
              userApprovalPending = true,
              fullyCompleted = false,
              summary =
                "Model completed and staged ${attributedChangeSet?.entries?.size ?: 0} file change(s). Apply changes in Change Review before verification can finish.",
            )
          } else {
            TaskVerificationState(
              modelResponseCompleted = true,
              fileModificationsCompleted = true,
              verificationPassed = null,
              userApprovalPending = false,
              fullyCompleted = false,
              summary = "Model response completed. Running verification…",
            )
          },
        updatedAtEpochMs = finishTime,
      )

    val intermediateRun =
      latestRun.copy(
        currentTaskId = if (hasPendingChangeSet) null else completedModelTask.id,
        tasks =
          WorkflowDependencyResolver.reconcileTaskStatuses(
            latestRun.tasks.map { if (it.id == completedModelTask.id) completedModelTask else it }
          ),
        totalModelRequests = latestRun.totalModelRequests + 1,
        modelsUsed = nextModelsUsed,
        actualTokensTotal = nextActualTokens,
        estimatedTokensTotal = nextEstTokens,
        estimatedCostUsd = nextCost,
        costSource = nextCostSource,
        errorMessage = null,
        updatedAtEpochMs = finishTime,
      ).let {
        it.copy(
          status =
            if (hasPendingChangeSet) WorkflowRunStatus.AWAITING_REVIEW else deriveWorkflowStatus(it)
        )
      }

    repository.saveWorkflowRun(intermediateRun)

    return if (hasPendingChangeSet) {
      ProjectOperationResult.Success(intermediateRun)
    } else {
      verifyTaskOutput(
        workflowId = intermediateRun.id,
        taskId = completedModelTask.id,
        unsavedOverrides = unsavedOverrides,
      )
    }
  }

  /**
   * Executes the next READY task (prioritizing conflict-free independent READY tasks).
   */
  suspend fun executeNextReadyTask(
    workflowId: String,
    unsavedOverrides: Map<String, String> = emptyMap(),
    fallbackManualConfigId: String? = null,
    fallbackManualModelId: String? = null,
    onProgress: suspend (WorkflowTask, WorkspaceOrchestrationProgress) -> Unit = { _, _ -> },
  ): ProjectOperationResult<WorkflowRun> {
    val run =
      repository.getWorkflowRun(workflowId)
        ?: return ProjectOperationResult.Error("Workflow not found.")
    val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(run.tasks)
    val nextTask =
      WorkflowDependencyResolver.identifyIndependentReadyTasks(reconciled).firstOrNull()
        ?: reconciled.firstOrNull { it.status == WorkflowTaskStatus.READY }
        ?: return ProjectOperationResult.Error(
          when {
            run.pendingApprovalCount > 0 ->
              "Resolve pending file changes in Change Review before advancing dependent tasks."
            reconciled.all { it.status.isTerminalSuccessOrSkipped } ->
              "All workflow tasks have already completed."
            else ->
              "No READY task is available right now (check failed or waiting tasks)."
          }
        )
    return executeTask(
      workflowId = workflowId,
      taskId = nextTask.id,
      unsavedOverrides = unsavedOverrides,
      isRetryOrRecovery = false,
      fallbackManualConfigId = fallbackManualConfigId,
      fallbackManualModelId = fallbackManualModelId,
      onProgress = onProgress,
    )
  }

  /**
   * Executes sequential READY tasks until completion, user-approval review gate,
   * failure, pause, or cancellation.
   */
  suspend fun runWorkflowUntilGate(
    workflowId: String,
    unsavedOverridesProvider: () -> Map<String, String> = { emptyMap() },
    fallbackManualConfigId: String? = null,
    fallbackManualModelId: String? = null,
    onProgress: suspend (WorkflowTask, WorkspaceOrchestrationProgress) -> Unit = { _, _ -> },
  ): ProjectOperationResult<WorkflowRun> {
    var safetyStep = 0
    while (safetyStep < 25) {
      currentCoroutineContext().ensureActive()
      val run =
        repository.getWorkflowRun(workflowId)
          ?: return ProjectOperationResult.Error("Workflow not found.")
      if ((safetyStep > 0 && run.status == WorkflowRunStatus.PAUSED) ||
        run.status == WorkflowRunStatus.CANCELLED ||
        run.status == WorkflowRunStatus.AWAITING_REVIEW ||
        run.status == WorkflowRunStatus.NEEDS_RECOVERY ||
        run.status == WorkflowRunStatus.COMPLETED ||
        run.status == WorkflowRunStatus.COMPLETED_WITH_WARNINGS
      ) {
        return ProjectOperationResult.Success(run)
      }
      val nextReady =
        WorkflowDependencyResolver.identifyIndependentReadyTasks(
          WorkflowDependencyResolver.reconcileTaskStatuses(run.tasks)
        ).firstOrNull()
          ?: return ProjectOperationResult.Success(run)

      val stepRes =
        executeTask(
          workflowId = workflowId,
          taskId = nextReady.id,
          unsavedOverrides = unsavedOverridesProvider(),
          isRetryOrRecovery = false,
          fallbackManualConfigId = fallbackManualConfigId,
          fallbackManualModelId = fallbackManualModelId,
          onProgress = onProgress,
        )
      if (stepRes is ProjectOperationResult.Error) {
        return stepRes
      }
      val updatedRun = (stepRes as ProjectOperationResult.Success).data
      if (updatedRun.status == WorkflowRunStatus.AWAITING_REVIEW ||
        updatedRun.status == WorkflowRunStatus.PAUSED ||
        updatedRun.status == WorkflowRunStatus.CANCELLED ||
        updatedRun.status == WorkflowRunStatus.FAILED
      ) {
        return stepRes
      }
      safetyStep++
    }
    val finalRun = repository.getWorkflowRun(workflowId)
    return if (finalRun != null) ProjectOperationResult.Success(finalRun)
    else ProjectOperationResult.Error("Workflow missing after execution.")
  }

  /**
   * Called whenever a user applies or rejects files in a WorkspaceChangeSet.
   * Advances any workflow task gated on that ChangeSet only once user approval is settled.
   */
  suspend fun onChangeSetResolved(
    projectId: String,
    changeSetId: String,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ) {
    val runs = repository.getWorkflowRuns(projectId)
    val changeSet = repository.getChangeSetById(changeSetId) ?: return

    for (run in runs) {
      val linkedTasks = run.tasks.filter { it.stagedChangeSetId == changeSetId }
      if (linkedTasks.isEmpty()) continue

      val now = System.currentTimeMillis()
      val hasPending =
        changeSet.entries.any {
          it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT
        }
      if (hasPending) {
        val updatedTasks =
          run.tasks.map { task ->
            if (task.stagedChangeSetId == changeSetId) {
              val appliedCount = changeSet.entries.count { it.decision == FileChangeDecision.APPLIED }
              task.copy(
                status = WorkflowTaskStatus.NEEDS_REVIEW,
                verificationState =
                  task.verificationState.copy(
                    modelResponseCompleted = true,
                    fileModificationsCompleted = false,
                    userApprovalPending = true,
                    fullyCompleted = false,
                    summary = "$appliedCount applied; remaining staged file changes still need review.",
                  ),
                updatedAtEpochMs = now,
              )
            } else task
          }
        repository.saveWorkflowRun(
          run.copy(
            status = WorkflowRunStatus.AWAITING_REVIEW,
            tasks = updatedTasks,
            updatedAtEpochMs = now,
          )
        )
        continue
      }

      val appliedEntries = changeSet.entries.filter { it.decision == FileChangeDecision.APPLIED }
      if (appliedEntries.isEmpty() && changeSet.status == ChangeSetStatus.REJECTED) {
        val rejectedTasks =
          run.tasks.map { task ->
            if (task.stagedChangeSetId == changeSetId) {
              task.copy(
                status = WorkflowTaskStatus.FAILED,
                errorMessage = "Proposed file changes were rejected in Change Review. Retry with guidance or Skip task.",
                verificationState =
                  TaskVerificationState(
                    modelResponseCompleted = true,
                    fileModificationsCompleted = false,
                    verificationPassed = false,
                    userApprovalPending = false,
                    fullyCompleted = false,
                    summary = "User rejected staged file changes.",
                  ),
                updatedAtEpochMs = now,
              )
            } else task
          }
        val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(rejectedTasks)
        val updatedRun =
          run.copy(
            currentTaskId = null,
            tasks = reconciled,
            errorMessage = "Staged file changes were rejected during review.",
            updatedAtEpochMs = now,
          ).let { it.copy(status = deriveWorkflowStatus(it)) }
        repository.saveWorkflowRun(updatedRun)
        continue
      }

      // Applied! Update relatedFiles to applied paths and execute genuine verification
      var currentRun = run
      val appliedPaths = appliedEntries.map { it.path }
      val preVerifyTasks =
        currentRun.tasks.map { task ->
          if (task.stagedChangeSetId == changeSetId) {
            task.copy(
              relatedFiles = (appliedPaths + task.expectedOutputs).distinct(),
              verificationState =
                task.verificationState.copy(
                  modelResponseCompleted = true,
                  fileModificationsCompleted = true,
                  userApprovalPending = false,
                  summary = "Applied ${appliedPaths.size} file change(s); verifying workspace…",
                ),
              updatedAtEpochMs = now,
            )
          } else task
        }
      currentRun = currentRun.copy(tasks = preVerifyTasks, updatedAtEpochMs = now)
      repository.saveWorkflowRun(currentRun)

      linkedTasks.forEach { target ->
        verifyTaskOutput(
          workflowId = currentRun.id,
          taskId = target.id,
          unsavedOverrides = unsavedOverrides,
        )
      }
    }
  }

  /**
   * Executes authentic post-task verification using ProjectDiagnosticsEngine and
   * ProjectTestRunnerService. Never invents verification passes when checks fail.
   */
  suspend fun verifyTaskOutput(
    workflowId: String,
    taskId: String,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): ProjectOperationResult<WorkflowRun> {
    val run =
      repository.getWorkflowRun(workflowId)
        ?: return ProjectOperationResult.Error("Workflow not found.")
    val task =
      run.tasks.firstOrNull { it.id == taskId }
        ?: return ProjectOperationResult.Error("Task not found.")

    if (task.verificationState.userApprovalPending) {
      return ProjectOperationResult.Error(
        "Staged file changes are still awaiting user approval in Change Review."
      )
    }

    val now = System.currentTimeMillis()
    if (task.verificationMode == WorkflowVerificationMode.NONE) {
      val doneTask =
        task.copy(
          status = WorkflowTaskStatus.COMPLETED,
          completedAtEpochMs = task.completedAtEpochMs ?: now,
          updatedAtEpochMs = now,
          verificationState =
            task.verificationState.copy(
              modelResponseCompleted = true,
              fileModificationsCompleted = true,
              verificationPassed = true,
              userApprovalPending = false,
              fullyCompleted = true,
              summary = "Completed without requiring workspace build/diagnostics checks.",
            ),
        )
      val reconciled =
        WorkflowDependencyResolver.reconcileTaskStatuses(
          run.tasks.map { if (it.id == doneTask.id) doneTask else it }
        )
      val finished =
        run.copy(
          currentTaskId = null,
          tasks = reconciled,
          errorMessage = null,
          updatedAtEpochMs = now,
        ).let {
          val nextStatus = deriveWorkflowStatus(it)
          it.copy(
            status = nextStatus,
            completedAtEpochMs =
              if (nextStatus == WorkflowRunStatus.COMPLETED || nextStatus == WorkflowRunStatus.COMPLETED_WITH_WARNINGS) {
                now
              } else {
                it.completedAtEpochMs
              },
          )
        }
      repository.saveWorkflowRun(finished)
      return ProjectOperationResult.Success(finished)
    }

    val project =
      repository.getProjectById(run.projectId)
        ?: return ProjectOperationResult.Error("Project not found.")
    val savedFiles = repository.getFilesForProject(run.projectId)
    val savedPathSet = savedFiles.filter { !it.isDirectory }.map { it.path }.toSet()
    val effectivePathSet = savedPathSet + unsavedOverrides.keys

    // 1. Check expected outputs exist
    val missingOutputs = task.expectedOutputs.filter { it.trimStart('/') !in effectivePathSet }

    // 2. Run real static diagnostics
    val projectRoot = projectService.fileService.projectDirectory(run.projectId)
    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = project,
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
        previewSession = PreviewSessionSnapshot(),
        buildCompatibilityReport = null,
        latestBuildRecord = repository.getBuildRecords(run.projectId).firstOrNull(),
        activeBuildStatus = ActiveBuildStatus(),
      )

    val relevantPaths =
      (task.relatedFiles + task.expectedOutputs + task.requiredContextPaths)
        .map { it.trimStart('/') }
        .toSet()

    val blockingErrors =
      analysis.issues.filter { issue ->
        issue.severity == DiagnosticSeverity.ERROR &&
          (issue.filePath == null ||
            issue.filePath in relevantPaths ||
            relevantPaths.isEmpty() ||
            task.verificationMode == WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS)
      }
    val warningCount =
      analysis.issues.count { issue ->
        issue.severity == DiagnosticSeverity.WARNING &&
          (issue.filePath == null || issue.filePath in relevantPaths)
      }

    // 3. Optionally run real automated tests
    val effectiveFiles = diagnosticsEngine.buildEffectiveFiles(projectRoot, savedFiles, unsavedOverrides)
    val testReport =
      if (task.verificationMode == WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS) {
        testRunnerService.runTests(
          project = project,
          projectRoot = projectRoot,
          savedFiles = savedFiles,
          unsavedOverrides = unsavedOverrides,
          effectiveFiles = effectiveFiles,
          staticIssues = analysis.issues,
        )
      } else {
        null
      }

    val totalErrCount = analysis.issues.count { it.severity == DiagnosticSeverity.ERROR }
    val diagSummary =
      buildString {
        append("$totalErrCount error(s), $warningCount warning(s)")
        testReport?.let { append(" · Tests: ${it.summary}") }
      }
    val diagRecord =
      DiagnosticRunRecord(
        id = UUID.randomUUID().toString(),
        projectId = run.projectId,
        timestampEpochMs = now,
        durationMs = 1L,
        triggerLabel = "Workflow Verify · ${task.title.take(36)}",
        errorCount = totalErrCount,
        warningCount = warningCount,
        infoCount = analysis.issues.count { it.severity == DiagnosticSeverity.INFO },
        issues = analysis.issues,
        testReport = testReport,
        runtimeStateLabel = "Workflow Verification",
        summary = diagSummary,
      )
    projectService.saveDiagnosticRun(
      record = diagRecord,
      activitySummary = "Workflow task verify (${task.title}): $diagSummary",
    )

    val testFailureCount = testReport?.failedCount ?: 0
    val passed =
      missingOutputs.isEmpty() && blockingErrors.isEmpty() && testFailureCount == 0

    val verificationSummary =
      when {
        missingOutputs.isNotEmpty() ->
          "Missing expected output file(s): ${missingOutputs.joinToString(", ")}"
        blockingErrors.isNotEmpty() ->
          "Diagnostics found ${blockingErrors.size} blocking error(s): ${blockingErrors.first().title} (${blockingErrors.first().locationLabel})"
        testFailureCount > 0 ->
          "Automated checks reported $testFailureCount failed test(s): ${testReport?.summary.orEmpty()}"
        testReport != null && testReport.notExecutedCount > 0 ->
          "Diagnostics clean ($warningCount warning(s)). ${testReport.passedCount} in-app check(s) passed; ${testReport.notExecutedCount} external test runner(s) require host CLI."
        testReport != null ->
          "Diagnostics clean ($warningCount warning(s)). ${testReport.summary}"
        else ->
          "Workspace diagnostics verified ($warningCount warning(s), 0 blocking errors)."
      }

    val verifiedTask =
      task.copy(
        status = if (passed) WorkflowTaskStatus.COMPLETED else WorkflowTaskStatus.FAILED,
        errorMessage = if (passed) null else verificationSummary,
        errorCategory = null,
        completedAtEpochMs = if (passed) now else null,
        updatedAtEpochMs = now,
        verificationState =
          TaskVerificationState(
            modelResponseCompleted = true,
            fileModificationsCompleted = true,
            verificationPassed = passed,
            userApprovalPending = false,
            fullyCompleted = passed,
            summary = verificationSummary,
            diagnosticErrorCount = blockingErrors.size + missingOutputs.size,
            testFailureCount = testFailureCount,
            diagnosticRunId = diagRecord.id,
          ),
      )

    val reconciledTasks =
      WorkflowDependencyResolver.reconcileTaskStatuses(
        run.tasks.map { if (it.id == verifiedTask.id) verifiedTask else it }
      )
    val baseNextRun =
      run.copy(
        currentTaskId = null,
        tasks = reconciledTasks,
        errorMessage = if (passed) null else "Verification failed for \"${task.title}\": $verificationSummary",
        updatedAtEpochMs = now,
      )
    val nextRunStatus = deriveWorkflowStatus(baseNextRun)
    val finalRun =
      baseNextRun.copy(
        status = nextRunStatus,
        completedAtEpochMs =
          if (nextRunStatus == WorkflowRunStatus.COMPLETED || nextRunStatus == WorkflowRunStatus.COMPLETED_WITH_WARNINGS) {
            now
          } else {
            null
          },
      )
    repository.saveWorkflowRun(finalRun)

    return if (passed) {
      ProjectOperationResult.Success(finalRun)
    } else {
      ProjectOperationResult.Error(verificationSummary)
    }
  }

  private fun deriveWorkflowStatus(run: WorkflowRun): WorkflowRunStatus {
    val tasks = run.tasks
    if (run.status == WorkflowRunStatus.CANCELLED) return WorkflowRunStatus.CANCELLED
    if (tasks.isEmpty()) return WorkflowRunStatus.COMPLETED

    if (tasks.any { it.needsRecovery }) return WorkflowRunStatus.NEEDS_RECOVERY
    if (tasks.any { it.status == WorkflowTaskStatus.RUNNING }) return WorkflowRunStatus.RUNNING
    if (tasks.any { it.status == WorkflowTaskStatus.NEEDS_REVIEW || it.verificationState.userApprovalPending }) {
      return WorkflowRunStatus.AWAITING_REVIEW
    }
    if (tasks.all { it.status.isTerminalSuccessOrSkipped }) {
      val hasSkipped = tasks.any { it.status == WorkflowTaskStatus.SKIPPED }
      val hasWarnings = tasks.any { it.verificationState.verificationPassed == false }
      return if (hasSkipped || hasWarnings) WorkflowRunStatus.COMPLETED_WITH_WARNINGS else WorkflowRunStatus.COMPLETED
    }
    if (tasks.any { it.status == WorkflowTaskStatus.FAILED } &&
      tasks.none { it.status == WorkflowTaskStatus.READY }
    ) {
      return WorkflowRunStatus.FAILED
    }
    if (run.status == WorkflowRunStatus.PAUSED) return WorkflowRunStatus.PAUSED
    if (run.status == WorkflowRunStatus.RUNNING &&
      tasks.any { it.status == WorkflowTaskStatus.READY && !it.needsRecovery }
    ) {
      return WorkflowRunStatus.RUNNING
    }
    if (!run.authorizedByUser && tasks.all { it.status == WorkflowTaskStatus.READY || it.status == WorkflowTaskStatus.WAITING || it.status == WorkflowTaskStatus.PLANNED }) {
      return WorkflowRunStatus.DRAFT_PLAN
    }
    return WorkflowRunStatus.PAUSED
  }

  private fun buildTaskScopedPrompt(
    run: WorkflowRun,
    task: WorkflowTask,
    directDeps: List<WorkflowTask>,
    priorAttemptNotes: List<String>,
  ): String =
    buildString {
      appendLine("You are executing ONE specific step inside an Oasis Corp multi-step development workflow.")
      appendLine("Overall User Goal: ${run.originalUserRequest}")
      appendLine()
      appendLine("=== CURRENT TASK (${task.orderIndex + 1}/${run.tasks.size}) ===")
      appendLine("Role: ${task.roleHint.displayName}")
      appendLine("Title: ${task.title}")
      appendLine("Objective: ${task.objective}")
      appendLine("Instructions: ${task.description}")
      if (task.expectedOutputs.isNotEmpty()) {
        appendLine("Expected Output Files: ${task.expectedOutputs.joinToString(", ")}")
      }
      if (task.requiredContextPaths.isNotEmpty()) {
        appendLine("Primary Workspace Files for This Task: ${task.requiredContextPaths.joinToString(", ")}")
      }
      if (directDeps.isNotEmpty()) {
        appendLine()
        appendLine("=== COMPLETED UPSTREAM DEPENDENCY CONTEXT ===")
        directDeps.forEach { dep ->
          appendLine("- ${dep.title} [${dep.status.label}]:")
          if (!dep.completionSummary.isNullOrBlank()) {
            appendLine("  Summary: ${dep.completionSummary.take(280)}")
          }
          if (dep.relatedFiles.isNotEmpty()) {
            appendLine("  Related/Changed Files: ${dep.relatedFiles.joinToString(", ")}")
          }
        }
      }
      if (priorAttemptNotes.isNotEmpty()) {
        appendLine()
        appendLine("=== RETRY / RECOVERY STATE ===")
        priorAttemptNotes.forEach { appendLine("- $it") }
      }
      appendLine()
      append(
        "Focus strictly on this task's objective without duplicating unrelated changes. " +
          "Inspect only the relevant files via workspace tools, and propose any code edits cleanly so they are staged for Change Review."
      )
    }

  private suspend fun mutateRun(
    workflowId: String,
    transform: suspend (WorkflowRun) -> ProjectOperationResult<WorkflowRun>,
  ): ProjectOperationResult<WorkflowRun> {
    val existing =
      repository.getWorkflowRun(workflowId)
        ?: return ProjectOperationResult.Error("Workflow not found.")
    val res = transform(existing)
    if (res is ProjectOperationResult.Success) {
      repository.saveWorkflowRun(res.data)
    }
    return res
  }
}
