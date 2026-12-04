package com.example.ui.components.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.providers.UsageTrackingService
import com.example.data.workspace.WorkflowDependencyResolver
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.Project
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskStatus
import com.example.domain.model.WorkflowVerificationMode
import com.example.domain.model.WorkspaceChangeSet
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.state.WorkspaceWorkflowSnapshot
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProjectWorkflowPanel(
  project: Project,
  workflowState: WorkspaceWorkflowSnapshot,
  changeSets: List<WorkspaceChangeSet>,
  hasAiModelAvailable: Boolean,
  confirmDestructiveActions: Boolean,
  applyingChangeSetId: String?,
  onPlannerPromptChange: (String) -> Unit,
  onToggleUseExternalAiPlanner: (Boolean) -> Unit,
  onGeneratePlan: () -> Unit,
  onSelectWorkflowRun: (String?) -> Unit,
  onAuthorizeAndRun: (String) -> Unit,
  onRunNextTask: (String) -> Unit,
  onRunSpecificTask: (String, String, Boolean) -> Unit,
  onPauseWorkflow: (String) -> Unit,
  onResumeWorkflow: (String) -> Unit,
  onCancelWorkflow: (String) -> Unit,
  onSkipTask: (String, String) -> Unit,
  onVerifyTask: (String, String) -> Unit,
  onDeleteWorkflow: (String) -> Unit,
  onDismissBanner: () -> Unit,
  onApplyChangeSet: (String, Boolean) -> Unit,
  onRejectChangeSet: (String) -> Unit,
  onApplySingleFileChange: (String, String, Boolean) -> Unit,
  onRejectSingleFileChange: (String, String) -> Unit,
  onOpenFileInManual: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val activeRun = workflowState.activeRun
  val changeSetById = remember(changeSets) { changeSets.associateBy { it.id } }

  Column(
    modifier = modifier.fillMaxWidth().testTag("workspace_workflow_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 1. Planner Composer Card
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("workflow_planner_card")) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Task Orchestration & Planning",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Text(
            text = "Break complex features in ${project.name} into dependency-ordered, verifiable tasks.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        Icon(
          imageVector = Icons.Outlined.AccountTree,
          contentDescription = null,
          tint = colors.textSecondary,
          modifier = Modifier.size(20.dp),
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))

      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OasisPillChip(
          label = if (hasAiModelAvailable) "AI Planner" else "AI Planner (No Model)",
          selected = workflowState.useExternalAiPlanner,
          enabled = !workflowState.isPlanning && hasAiModelAvailable,
          onClick = { onToggleUseExternalAiPlanner(true) },
          modifier = Modifier.testTag("workflow_planner_mode_ai"),
        )
        OasisPillChip(
          label = "Local Plan",
          selected = !workflowState.useExternalAiPlanner,
          enabled = !workflowState.isPlanning,
          onClick = { onToggleUseExternalAiPlanner(false) },
          modifier = Modifier.testTag("workflow_planner_mode_local"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))

      OasisTextField(
        value = workflowState.plannerPromptInput,
        onValueChange = onPlannerPromptChange,
        placeholder = "e.g., Add user authentication with login UI, session state, and tests…",
        enabled = !workflowState.isPlanning,
        singleLine = false,
        inputTestTag = "workflow_planner_input",
        modifier = Modifier.fillMaxWidth(),
      )

      Spacer(Modifier.height(OasisSpacing.xs))

      OasisButton(
        onClick = onGeneratePlan,
        enabled = workflowState.plannerPromptInput.isNotBlank() && !workflowState.isPlanning,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("workflow_generate_plan_button"),
      ) {
        if (workflowState.isPlanning) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = colors.buttonPrimaryText,
          )
          Spacer(Modifier.width(8.dp))
          Text("Generating Plan…")
        } else {
          Icon(Icons.Outlined.AccountTree, contentDescription = null, modifier = Modifier.size(17.dp))
          Spacer(Modifier.width(6.dp))
          Text("Generate Workflow Plan", fontWeight = FontWeight.SemiBold)
        }
      }
    }

    // 2. Banner / Recovery Alert
    if (!workflowState.lastStatusBanner.isNullOrBlank()) {
      val bannerShape = RoundedCornerShape(OasisRadii.md)
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(bannerShape)
            .background(colors.surfaceSecondary, bannerShape)
            .border(1.dp, colors.borderStrong, bannerShape)
            .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
            .testTag("workflow_status_banner"),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = workflowState.lastStatusBanner,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
          modifier = Modifier.weight(1f),
        )
        IconButton(
          onClick = onDismissBanner,
          modifier = Modifier.size(40.dp).testTag("workflow_banner_dismiss"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = "Dismiss workflow notice",
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }

    // 3. Past / Saved Runs Switcher
    if (workflowState.runs.size > 1) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("workflow_runs_switcher"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        workflowState.runs.forEach { run ->
          OasisPillChip(
            label = "${run.title.take(22)} (${run.completedTaskCount}/${run.tasks.size})",
            selected = activeRun?.id == run.id,
            onClick = { onSelectWorkflowRun(run.id) },
            modifier = Modifier.testTag("workflow_history_chip_${run.id}"),
          )
        }
      }
    }

    // 4. Active Workflow View or Empty State
    if (activeRun == null) {
      OasisEmptyState(
        icon = Icons.Outlined.AccountTree,
        title = "No task workflows yet",
        description =
          "Enter a multi-step development goal above to create a dependency-aware task plan with controlled review and verification.",
      )
      return
    }

    WorkflowActiveRunSection(
      run = activeRun,
      workflowState = workflowState,
      changeSetById = changeSetById,
      confirmDestructiveActions = confirmDestructiveActions,
      applyingChangeSetId = applyingChangeSetId,
      onAuthorizeAndRun = { onAuthorizeAndRun(activeRun.id) },
      onRunNextTask = { onRunNextTask(activeRun.id) },
      onRunSpecificTask = { taskId, isRetry -> onRunSpecificTask(activeRun.id, taskId, isRetry) },
      onPauseWorkflow = { onPauseWorkflow(activeRun.id) },
      onResumeWorkflow = { onResumeWorkflow(activeRun.id) },
      onCancelWorkflow = { onCancelWorkflow(activeRun.id) },
      onSkipTask = { taskId -> onSkipTask(activeRun.id, taskId) },
      onVerifyTask = { taskId -> onVerifyTask(activeRun.id, taskId) },
      onDeleteWorkflow = { onDeleteWorkflow(activeRun.id) },
      onApplyChangeSet = onApplyChangeSet,
      onRejectChangeSet = onRejectChangeSet,
      onApplySingleFileChange = onApplySingleFileChange,
      onRejectSingleFileChange = onRejectSingleFileChange,
      onOpenFileInManual = onOpenFileInManual,
    )
  }
}

@Composable
private fun WorkflowActiveRunSection(
  run: WorkflowRun,
  workflowState: WorkspaceWorkflowSnapshot,
  changeSetById: Map<String, WorkspaceChangeSet>,
  confirmDestructiveActions: Boolean,
  applyingChangeSetId: String?,
  onAuthorizeAndRun: () -> Unit,
  onRunNextTask: () -> Unit,
  onRunSpecificTask: (taskId: String, isRetry: Boolean) -> Unit,
  onPauseWorkflow: () -> Unit,
  onResumeWorkflow: () -> Unit,
  onCancelWorkflow: () -> Unit,
  onSkipTask: (taskId: String) -> Unit,
  onVerifyTask: (taskId: String) -> Unit,
  onDeleteWorkflow: () -> Unit,
  onApplyChangeSet: (String, Boolean) -> Unit,
  onRejectChangeSet: (String) -> Unit,
  onApplySingleFileChange: (String, String, Boolean) -> Unit,
  onRejectSingleFileChange: (String, String) -> Unit,
  onOpenFileInManual: (String) -> Unit,
) {
  val colors = OasisTheme.colors
  val tasksById = remember(run.tasks) { run.tasks.associateBy { it.id } }
  val independentReady = remember(run.tasks) {
    WorkflowDependencyResolver.identifyIndependentReadyTasks(run.tasks)
  }
  val hasReady = run.tasks.any { it.status == WorkflowTaskStatus.READY }
  val isTerminal =
    run.status == WorkflowRunStatus.COMPLETED ||
      run.status == WorkflowRunStatus.COMPLETED_WITH_WARNINGS ||
      run.status == WorkflowRunStatus.CANCELLED

  // Recovery Alert Card when workflow was interrupted
  if (run.status == WorkflowRunStatus.NEEDS_RECOVERY || run.recoveryTaskCount > 0) {
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("workflow_recovery_alert_card"),
      borderColor = colors.statusWarning,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.WarningAmber,
          contentDescription = null,
          tint = colors.statusWarning,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Workflow Recovery Required",
          style = MaterialTheme.typography.titleSmall,
          color = colors.statusWarning,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          run.errorMessage
            ?: "Execution stopped unexpectedly before completing ${run.recoveryTaskCount} task(s). Existing file changes are preserved cleanly.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisButton(
          onClick = onResumeWorkflow,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("workflow_recovery_resume_button"),
        ) {
          Text("Resume Safely")
        }
        OasisButton(
          onClick = onCancelWorkflow,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.weight(1f).testTag("workflow_recovery_cancel_button"),
        ) {
          Text("Cancel Run")
        }
      }
    }
  }

  // Active Workflow Overview + Controls
  OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("workflow_active_header_card")) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = run.title,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = "${run.complexityLevel.label} · ${run.plannerSource}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
        )
      }
      Spacer(Modifier.width(8.dp))
      WorkflowStatusBadge(
        label = run.status.label,
        tone = statusToneForRun(run.status),
        testTag = "workflow_run_status_badge",
      )
    }

    Spacer(Modifier.height(6.dp))
    Text(
      text = run.planSummary,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )

    Spacer(Modifier.height(OasisSpacing.xs))
    LinearProgressIndicator(
      progress = { run.progressFraction.coerceIn(0f, 1f) },
      modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
      color = colors.textPrimary,
      trackColor = colors.surfaceInteractive,
    )
    Spacer(Modifier.height(4.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text =
          buildString {
            append("${run.completedTaskCount}/${run.tasks.size} completed")
            if (run.skippedTaskCount > 0) append(" · ${run.skippedTaskCount} skipped")
            if (run.pendingApprovalCount > 0) append(" · ${run.pendingApprovalCount} needs review")
            if (run.failedTaskCount > 0) append(" · ${run.failedTaskCount} failed")
          },
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("workflow_progress_text"),
      )
      if (isTerminal || run.status == WorkflowRunStatus.DRAFT_PLAN) {
        IconButton(
          onClick = onDeleteWorkflow,
          enabled = !workflowState.isExecuting,
          modifier = Modifier.size(36.dp).testTag("workflow_delete_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = "Delete workflow plan",
            tint = colors.textMuted,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }

    if (independentReady.size > 1) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = "${independentReady.size} independent ready task(s) with non-overlapping files: ${independentReady.joinToString(", ") { "#${it.orderIndex + 1}" }}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.statusSuccess,
        modifier = Modifier.testTag("workflow_independent_tasks_note"),
      )
    }

    // Workflow Usage & Cost Metrics
    if (run.totalModelRequests > 0 || run.actualTokensTotal > 0L || run.estimatedTokensTotal > 0L) {
      Spacer(Modifier.height(6.dp))
      val costText = UsageTrackingService.formatUsd(run.estimatedCostUsd)
      val totalTok = run.actualTokensTotal + run.estimatedTokensTotal
      Text(
        text =
          "Usage: ${run.totalModelRequests} req (${run.failedModelRequests} failed, ${run.retryCount} retries) · " +
            "${UsageTrackingService.formatCount(totalTok)} tok · Cost: $costText",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
        modifier = Modifier.testTag("workflow_usage_metrics_text"),
      )
      if (run.modelsUsed.isNotEmpty()) {
        Text(
          text = "Models: ${run.modelsUsed.joinToString(", ")}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
        )
      }
    }

    if (workflowState.isExecuting && !workflowState.activeProgressDetail.isNullOrBlank()) {
      Spacer(Modifier.height(6.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          strokeWidth = 2.dp,
          color = colors.textPrimary,
        )
        Text(
          text = workflowState.activeProgressDetail,
          style = MaterialTheme.typography.labelSmall,
          color = colors.textPrimary,
          modifier = Modifier.testTag("workflow_live_progress_text"),
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))

    // Workflow Execution Controls
    when {
      workflowState.isExecuting || run.status == WorkflowRunStatus.RUNNING -> {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onPauseWorkflow,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f).testTag("workflow_pause_button"),
          ) {
            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pause")
          }
          OasisButton(
            onClick = onCancelWorkflow,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.weight(1f).testTag("workflow_cancel_button"),
          ) {
            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Cancel")
          }
        }
      }
      run.status == WorkflowRunStatus.DRAFT_PLAN -> {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onAuthorizeAndRun,
            enabled = hasReady,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("workflow_authorize_run_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(4.dp))
            Text("Authorize & Run", fontWeight = FontWeight.SemiBold)
          }
          OasisButton(
            onClick = onRunNextTask,
            enabled = hasReady,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("workflow_run_next_button"),
          ) {
            Text("Next Step")
          }
        }
      }
      run.status == WorkflowRunStatus.PAUSED || run.status == WorkflowRunStatus.FAILED -> {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onResumeWorkflow,
            enabled = hasReady,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("workflow_resume_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (run.status == WorkflowRunStatus.PAUSED) "Resume" else "Run Ready")
          }
          OasisButton(
            onClick = onCancelWorkflow,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("workflow_cancel_button"),
          ) {
            Text("Cancel")
          }
        }
      }
      run.status == WorkflowRunStatus.AWAITING_REVIEW -> {
        Text(
          text = "Approval Gate: Review pending file changes below to verify and unlock dependent tasks.",
          style = MaterialTheme.typography.labelMedium,
          color = colors.statusWarning,
          modifier = Modifier.testTag("workflow_awaiting_review_notice"),
        )
      }
    }
  }

  // 5. Ordered Workflow Task Cards + Inline Pending ChangeSet Review
  run.tasks.forEach { task ->
    val linkedChangeSet = task.stagedChangeSetId?.let { changeSetById[it] }
    WorkflowTaskCard(
      task = task,
      tasksById = tasksById,
      isWorkflowBusy = workflowState.isExecuting,
      isActiveTask = workflowState.activeTaskId == task.id,
      onRunTask = { onRunSpecificTask(task.id, false) },
      onRetryTask = { onRunSpecificTask(task.id, true) },
      onSkipTask = { onSkipTask(task.id) },
      onVerifyTask = { onVerifyTask(task.id) },
      onOpenFile = onOpenFileInManual,
    )

    if (linkedChangeSet != null &&
      linkedChangeSet.entries.any {
        it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT
      }
    ) {
      WorkspaceChangeReviewCard(
        changeSet = linkedChangeSet,
        isApplying = applyingChangeSetId == linkedChangeSet.id,
        confirmDestructiveActions = confirmDestructiveActions,
        onApplyAll = { force -> onApplyChangeSet(linkedChangeSet.id, force) },
        onRejectAll = { onRejectChangeSet(linkedChangeSet.id) },
        onApplyFile = { path, force -> onApplySingleFileChange(linkedChangeSet.id, path, force) },
        onRejectFile = { path -> onRejectSingleFileChange(linkedChangeSet.id, path) },
        onInspectFile = onOpenFileInManual,
      )
    }
  }
}

@Composable
private fun WorkflowTaskCard(
  task: WorkflowTask,
  tasksById: Map<String, WorkflowTask>,
  isWorkflowBusy: Boolean,
  isActiveTask: Boolean,
  onRunTask: () -> Unit,
  onRetryTask: () -> Unit,
  onSkipTask: () -> Unit,
  onVerifyTask: () -> Unit,
  onOpenFile: (String) -> Unit,
) {
  val colors = OasisTheme.colors
  var expanded by remember(task.id) {
    mutableStateOf(
      task.status == WorkflowTaskStatus.FAILED ||
        task.status == WorkflowTaskStatus.NEEDS_REVIEW ||
        task.needsRecovery ||
        isActiveTask
    )
  }

  val failedDeps =
    remember(task, tasksById) { WorkflowDependencyResolver.blockedByFailedDependencies(task, tasksById) }
  val waitingDeps =
    remember(task, tasksById) { WorkflowDependencyResolver.unfinishedDependencies(task, tasksById) }

  val borderColor =
    when {
      isActiveTask || task.status == WorkflowTaskStatus.RUNNING -> colors.borderStrong
      task.status == WorkflowTaskStatus.FAILED -> colors.statusError
      task.needsRecovery || task.status == WorkflowTaskStatus.NEEDS_REVIEW -> colors.statusWarning
      task.status == WorkflowTaskStatus.COMPLETED -> colors.statusSuccess.copy(alpha = 0.45f)
      else -> colors.borderSubtle
    }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("workflow_task_card_${task.id}"),
    borderColor = borderColor,
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button) { expanded = !expanded },
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "#${task.orderIndex + 1}",
            style = OasisCodeTypography.codeSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textMuted,
          )
          Text(
            text = task.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
        }
        Spacer(Modifier.height(4.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          WorkflowStatusBadge(
            label = if (task.needsRecovery) "Needs Recovery" else task.status.label,
            tone = statusToneForTask(task),
            testTag = "workflow_task_status_${task.id}",
          )
          WorkflowMetaChip(label = task.roleHint.displayName)
          task.assignedModelDisplayName?.takeIf { it.isNotBlank() }?.let { m ->
            WorkflowMetaChip(label = m)
          }
        }
      }
      Icon(
        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
        contentDescription = if (expanded) "Collapse task details" else "Expand task details",
        tint = colors.textSecondary,
        modifier = Modifier.size(20.dp),
      )
    }

    if (failedDeps.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Blocked by failed upstream task(s): ${failedDeps.joinToString(", ") { "#${it.orderIndex + 1} ${it.title}" }}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.statusError,
        modifier = Modifier.testTag("workflow_task_blocked_${task.id}"),
      )
    } else if (task.status == WorkflowTaskStatus.WAITING && waitingDeps.isNotEmpty() && !task.needsRecovery) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Waiting for: ${waitingDeps.joinToString(", ") { "#${it.orderIndex + 1} ${it.title}" }}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }

    if (expanded) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = task.description,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )

      if (task.requiredContextPaths.isNotEmpty() || task.relatedFiles.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        val displayPaths = (task.relatedFiles + task.requiredContextPaths).distinct().take(6)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          displayPaths.forEach { path ->
            OasisPillChip(
              label = path.substringAfterLast('/'),
              selected = false,
              onClick = { onOpenFile(path) },
              modifier = Modifier.testTag("workflow_task_file_${task.id}_${path}"),
            )
          }
        }
      }

      // 4-phase Completion & Verification breakdown (never conflates model reply with verification!)
      Spacer(Modifier.height(6.dp))
      val vs = task.verificationState
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.xs))
            .background(colors.codeSurface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.xs))
            .padding(OasisSpacing.xs)
            .testTag("workflow_task_verification_${task.id}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text =
            "Completion Phases · Mode: ${task.verificationMode.label}",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = colors.textPrimary,
        )
        Text(
          text =
            "Model: ${if (vs.modelResponseCompleted) "Done" else "Pending"} · " +
              "Files: ${if (vs.userApprovalPending) "Awaiting Review" else if (vs.fileModificationsCompleted) "Ready" else "Pending"} · " +
              "Verify: ${when (vs.verificationPassed) { true -> "Passed"; false -> "Failed"; null -> "Pending" }} · " +
              "Complete: ${if (vs.fullyCompleted) "Yes" else "No"}",
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
        )
        vs.summary?.takeIf { it.isNotBlank() }?.let { summary ->
          Text(
            text = summary,
            style = MaterialTheme.typography.labelSmall,
            color =
              when (vs.verificationPassed) {
                true -> colors.statusSuccess
                false -> colors.statusError
                null -> colors.textMuted
              },
          )
        }
      }

      if (!task.completionSummary.isNullOrBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = task.completionSummary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 4,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (!task.errorMessage.isNullOrBlank()) {
        Spacer(Modifier.height(4.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.testTag("workflow_task_error_${task.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = colors.statusError,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = task.errorMessage,
            style = MaterialTheme.typography.labelSmall,
            color = colors.statusError,
          )
        }
      }

      if (task.tokensUsed != null || task.estimatedCostUsd != null) {
        Spacer(Modifier.height(4.dp))
        val tokText = task.tokensUsed?.let { "$it tok (${task.usageSource.displayLabel})" } ?: "Usage N/A"
        val costText = task.estimatedCostUsd?.let { " · ${UsageTrackingService.formatUsd(it)}" }.orEmpty()
        Text(
          text = "Task Usage: $tokText$costText · Attempts: ${task.attemptCount}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
        )
      }

      // Per-task controls
      val canRun = task.status == WorkflowTaskStatus.READY && !isWorkflowBusy
      val canRetry = (task.status == WorkflowTaskStatus.FAILED || task.needsRecovery) && !isWorkflowBusy
      val canSkip =
        task.status in setOf(
          WorkflowTaskStatus.READY,
          WorkflowTaskStatus.WAITING,
          WorkflowTaskStatus.FAILED,
          WorkflowTaskStatus.NEEDS_REVIEW,
        ) && !isWorkflowBusy
      val canVerify =
        task.verificationState.fileModificationsCompleted &&
          !task.verificationState.userApprovalPending &&
          task.verificationMode != WorkflowVerificationMode.NONE &&
          task.status != WorkflowTaskStatus.COMPLETED &&
          !isWorkflowBusy

      if (canRun || canRetry || canSkip || canVerify) {
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (canRun) {
            OasisButton(
              onClick = onRunTask,
              style = OasisButtonStyle.Primary,
              modifier = Modifier.testTag("workflow_task_run_${task.id}"),
            ) {
              Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Run Task")
            }
          }
          if (canRetry) {
            OasisButton(
              onClick = onRetryTask,
              style = OasisButtonStyle.Primary,
              modifier = Modifier.testTag("workflow_task_retry_${task.id}"),
            ) {
              Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Retry")
            }
          }
          if (canVerify) {
            OasisButton(
              onClick = onVerifyTask,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("workflow_task_verify_${task.id}"),
            ) {
              Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Re-Verify")
            }
          }
          if (canSkip) {
            OasisButton(
              onClick = onSkipTask,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("workflow_task_skip_${task.id}"),
            ) {
              Icon(Icons.Outlined.SkipNext, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Skip")
            }
          }
        }
      }
    }
  }
}

private enum class StatusTone {
  NEUTRAL,
  ACTIVE,
  WARNING,
  ERROR,
  SUCCESS,
}

private fun statusToneForRun(status: WorkflowRunStatus): StatusTone =
  when (status) {
    WorkflowRunStatus.COMPLETED -> StatusTone.SUCCESS
    WorkflowRunStatus.COMPLETED_WITH_WARNINGS,
    WorkflowRunStatus.NEEDS_RECOVERY,
    WorkflowRunStatus.AWAITING_REVIEW -> StatusTone.WARNING
    WorkflowRunStatus.FAILED -> StatusTone.ERROR
    WorkflowRunStatus.RUNNING -> StatusTone.ACTIVE
    WorkflowRunStatus.DRAFT_PLAN,
    WorkflowRunStatus.PAUSED,
    WorkflowRunStatus.CANCELLED -> StatusTone.NEUTRAL
  }

private fun statusToneForTask(task: WorkflowTask): StatusTone =
  when {
    task.needsRecovery -> StatusTone.WARNING
    task.status == WorkflowTaskStatus.COMPLETED -> StatusTone.SUCCESS
    task.status == WorkflowTaskStatus.FAILED -> StatusTone.ERROR
    task.status == WorkflowTaskStatus.NEEDS_REVIEW -> StatusTone.WARNING
    task.status == WorkflowTaskStatus.RUNNING || task.status == WorkflowTaskStatus.READY -> StatusTone.ACTIVE
    else -> StatusTone.NEUTRAL
  }

@Composable
private fun WorkflowStatusBadge(
  label: String,
  tone: StatusTone,
  testTag: String,
) {
  val colors = OasisTheme.colors
  val (bg, fg, border) =
    when (tone) {
      StatusTone.SUCCESS -> Triple(colors.statusSuccessSurface, colors.statusSuccess, colors.statusSuccess)
      StatusTone.WARNING -> Triple(colors.statusWarningSurface, colors.statusWarning, colors.statusWarning)
      StatusTone.ERROR -> Triple(colors.statusErrorSurface, colors.statusError, colors.statusError)
      StatusTone.ACTIVE -> Triple(colors.surfaceInteractive, colors.textPrimary, colors.borderStrong)
      StatusTone.NEUTRAL -> Triple(colors.surfaceSecondary, colors.textMuted, colors.borderSubtle)
    }
  val shape = RoundedCornerShape(OasisRadii.pill)
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    fontWeight = FontWeight.SemiBold,
    color = fg,
    modifier =
      Modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, border, shape)
        .padding(horizontal = 8.dp, vertical = 2.dp)
        .testTag(testTag),
  )
}

@Composable
private fun WorkflowMetaChip(label: String) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.xs)
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    color = colors.textSecondary,
    modifier =
      Modifier
        .clip(shape)
        .background(colors.surfaceSecondary, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = 6.dp, vertical = 2.dp),
  )
}
