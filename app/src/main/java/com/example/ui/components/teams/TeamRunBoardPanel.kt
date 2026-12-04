package com.example.ui.components.teams

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.Project
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamRunBoardPanel(
  projects: List<Project>,
  selectedProject: Project?,
  selectedTeam: TeamDefinition?,
  sessionsForProject: List<TeamSession>,
  activeSession: TeamSession?,
  promptInput: String,
  isBusy: Boolean,
  onSelectProject: (String) -> Unit,
  onSelectSession: (String) -> Unit,
  onPromptChange: (String) -> Unit,
  onPrepareAndRun: () -> Unit,
  onConfirmAndLaunch: (String) -> Unit,
  onResumeSession: (String) -> Unit,
  onPauseSession: () -> Unit,
  onStopAll: () -> Unit,
  onCancelOrRemoveMember: (memberId: String, removeFromRoster: Boolean) -> Unit,
  onReassignTask: (taskId: String, newMemberId: String) -> Unit,
  onUpdateMemberInstructions: (memberId: String, instructions: String) -> Unit,
  onDeleteSession: (String) -> Unit,
  modifier: Modifier = Modifier,
  isMasterLoopActive: Boolean = false,
  masterLoopConfig: MasterLoopConfig = MasterLoopConfig(),
  onUpdateMasterLoopConfig: ((MasterLoopConfig) -> MasterLoopConfig) -> Unit = {},
  onAddUserDefinedFeature: (String, String, TeamTaskPriority) -> Unit = { _, _, _ -> },
  onRemoveUserDefinedFeature: (String) -> Unit = {},
  onReviseMasterRoadmap: (String, String) -> Unit = { _, _ -> },
  onDeferFeature: (String) -> Unit = {},
  onApproveMilestone: (String) -> Unit = {},
  onToggleAutoResume: (String, Boolean) -> Unit = { _, _ -> },
) {
  val colors = OasisTheme.colors
  var editingLiveMember by remember { mutableStateOf<TeamMemberConfig?>(null) }
  var reassigningTask by remember { mutableStateOf<TeamTask?>(null) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("team_run_board_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // 1. Project Target & Task Goal Launcher
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Launch Team on Shared Project",
        subtitle = selectedTeam?.let { "Using \"${it.name}\" (${it.members.size} members)" }
          ?: "Select a team in Team Builder",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      if (projects.isNotEmpty() && selectedProject != null) {
        OasisDropdownSelector(
          label = "Target Project",
          selectedOption = selectedProject,
          options = projects.filter { !it.archived }.ifEmpty { projects },
          optionLabel = { "${it.name} (${it.framework.displayName})" },
          onSelectOption = { onSelectProject(it.id) },
          modifier = Modifier.testTag("teams_project_selector"),
        )
        Spacer(Modifier.height(OasisSpacing.xs))
      }

      OasisTextField(
        value = promptInput,
        onValueChange = onPromptChange,
        label = "Development Goal / Task Prompt",
        placeholder = "Describe what the team should plan, implement, verify, and polish inside the shared workspace…",
        singleLine = false,
        minLines = 3,
        maxLines = 6,
        inputTestTag = "teams_goal_prompt_input",
      )
      if (isMasterLoopActive) {
        Spacer(Modifier.height(OasisSpacing.sm))
        MasterLoopConfigPanel(
          config = masterLoopConfig,
          onUpdateConfig = onUpdateMasterLoopConfig,
          onAddUserFeature = onAddUserDefinedFeature,
          onRemoveUserFeature = onRemoveUserDefinedFeature,
        )
      }

      Spacer(Modifier.height(OasisSpacing.sm))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text =
            when {
              isMasterLoopActive ->
                "Master Looping: vision goes to Head first for roadmap planning & review"
              selectedTeam?.executionPolicy?.requirePreRunConfirmation == true ->
                "Estimates token budget & cost before executing"
              else ->
                "Ready to run immediately upon task plan creation"
            },
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
          modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(OasisSpacing.xs))
        OasisButton(
          onClick = onPrepareAndRun,
          enabled = !isBusy && selectedTeam != null && selectedProject != null,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("teams_prepare_run_button"),
        ) {
          Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text(
            text =
              when {
                isBusy -> "Preparing…"
                isMasterLoopActive -> "Plan with Head"
                else -> "Run Team"
              },
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }

    // 2. Session Switcher
    if (sessionsForProject.isNotEmpty() && activeSession != null) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OasisDropdownSelector(
            label = "Team Run History (${sessionsForProject.size})",
            selectedOption = activeSession,
            options = sessionsForProject,
            optionLabel = { s ->
              "${s.teamName} · ${s.status.label} · ${s.completedTaskCount}/${s.tasks.size} tasks"
            },
            onSelectOption = { onSelectSession(it.id) },
            modifier = Modifier.weight(1f).testTag("teams_session_selector"),
          )
          if (!activeSession.status.isActiveExecution) {
            OasisButton(
              onClick = { onDeleteSession(activeSession.id) },
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("teams_delete_session_button"),
            ) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete session record", modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    if (activeSession == null) {
      OasisEmptyState(
        icon = Icons.Outlined.AccountTree,
        title = "No team runs yet",
        description = "Enter a goal above and launch your multi-model team to see live task execution, verification, and messages.",
      )
      return@Column
    }

    if (activeSession.isMasterLooping) {
      MasterLoopRoadmapReviewCard(
        session = activeSession,
        onApproveAndStart = onConfirmAndLaunch,
        onReviseRoadmap = onReviseMasterRoadmap,
        onDeferFeature = onDeferFeature,
        onStopAll = onStopAll,
        onApproveMilestone = onApproveMilestone,
        onToggleAutoResume = onToggleAutoResume,
        onResumeManual = onResumeSession,
      )
    }

    // 3. Pre-Run Cost Confirmation Banner
    if (activeSession.status == TeamSessionStatus.AWAITING_APPROVAL) {
      val estimate = activeSession.costEstimate
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("teams_cost_confirm_card"),
        borderColor = colors.statusWarning,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.statusWarning,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Pre-Run Cost & Authorization Confirmation",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = estimate?.summaryText
            ?: "Review planned tasks (${activeSession.tasks.size}) and confirm launch.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        if (estimate != null) {
          Spacer(Modifier.height(4.dp))
          val costText =
            estimate.estimatedCostUsd?.let { String.format(Locale.US, "~$%.4f USD", it) }
              ?: "Pricing unavailable for ${estimate.unpricedMemberCount} member(s)"
          Text(
            text = "Est. tokens: ${estimate.estimatedInputTokensTotal} in / ${estimate.estimatedOutputTokensTotal} out · Reqs: ${estimate.estimatedMinRequests}..${estimate.estimatedMaxRequests} · $costText",
            style = OasisCodeTypography.codeSmall,
            color = colors.textPrimary,
          )
        }
        Spacer(Modifier.height(OasisSpacing.sm))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
        ) {
          OasisButton(
            onClick = onStopAll,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_cancel_prepare_button"),
          ) {
            Text("Cancel")
          }
          OasisButton(
            onClick = { onConfirmAndLaunch(activeSession.id) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("teams_confirm_launch_button"),
          ) {
            Text("Confirm & Start", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // 4. Recovered-Paused Banner
    if (activeSession.status == TeamSessionStatus.RECOVERED_PAUSED) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("teams_recovered_banner"),
        borderColor = colors.statusWarning,
      ) {
        Text(
          text = "Interrupted Session Recovered Safely",
          style = MaterialTheme.typography.titleSmall,
          color = colors.statusWarning,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = activeSession.pauseOrStopReason
            ?: "Execution paused on restart so no file edits or external tools ran automatically.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisButton(
            onClick = { onResumeSession(activeSession.id) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("teams_recovered_resume_button"),
          ) {
            Text("Resume Session")
          }
          OasisButton(
            onClick = onStopAll,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.testTag("teams_recovered_stop_button"),
          ) {
            Text("Stop")
          }
        }
      }
    }

    // 5. Global Session Controls & Progress
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_session_status_card")) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "${activeSession.teamName} · ${activeSession.status.label}",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Text(
            text = "${activeSession.headModeLabel} · Cycle ${activeSession.activeCycleCount}/${activeSession.executionPolicy.maxOrchestrationCycles}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
        }
        TeamStatusBadge(
          text = "${activeSession.completedTaskCount}/${activeSession.tasks.size} done",
          toneColor =
            when (activeSession.status) {
              TeamSessionStatus.COMPLETED -> colors.statusSuccess
              TeamSessionStatus.FAILED, TeamSessionStatus.STOPPED -> colors.statusError
              TeamSessionStatus.PAUSED, TeamSessionStatus.RECOVERED_PAUSED, TeamSessionStatus.AWAITING_APPROVAL -> colors.statusWarning
              else -> colors.textPrimary
            },
        )
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      LinearProgressIndicator(
        progress = { activeSession.progressFraction },
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(OasisRadii.pill)),
        color = colors.buttonPrimaryBg,
        trackColor = colors.surfaceSecondary,
      )
      activeSession.pauseOrStopReason?.let { reason ->
        Spacer(Modifier.height(6.dp))
        Text(text = reason, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
      }
      activeSession.lastErrorMessage?.let { err ->
        Spacer(Modifier.height(4.dp))
        Text(text = err, style = MaterialTheme.typography.bodySmall, color = colors.statusError)
      }
      Spacer(Modifier.height(OasisSpacing.sm))

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        if (activeSession.status == TeamSessionStatus.RUNNING) {
          OasisButton(
            onClick = onPauseSession,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_pause_button"),
          ) {
            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pause")
          }
        }
        if (activeSession.status == TeamSessionStatus.PAUSED || activeSession.status == TeamSessionStatus.IDLE) {
          OasisButton(
            onClick = { onResumeSession(activeSession.id) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("teams_resume_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (activeSession.status == TeamSessionStatus.IDLE) "Start" else "Resume")
          }
        }
        if (activeSession.status.isActiveExecution || activeSession.status == TeamSessionStatus.PAUSED) {
          OasisButton(
            onClick = onStopAll,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.testTag("teams_stop_all_button"),
          ) {
            Icon(Icons.Outlined.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Stop All")
          }
        }
      }
    }

    // 6. Live Member Cards with Cancel/Remove/Edit Instructions
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(title = "Active Member Status (${activeSession.membersSnapshot.size})")
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        activeSession.membersSnapshot.forEach { member ->
          val mUsage = activeSession.usageSummary.memberUsages[member.memberId]
          val shape = RoundedCornerShape(OasisRadii.md)
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceSecondary, shape)
                .border(1.dp, colors.borderSubtle, shape)
                .padding(OasisSpacing.sm)
                .testTag("live_member_card_${member.memberId}"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(Icons.Outlined.Groups, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(16.dp))
                Column {
                  Text(
                    text = "${member.customName} (${member.effectiveRolesLabel})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                  )
                  Text(
                    text = "${member.providerName} · ${mUsage?.activeModelDisplayName ?: member.modelDisplayName}",
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textSecondary,
                  )
                }
              }
              TeamStatusBadge(
                text = mUsage?.activeStatusMessage ?: if (member.enabled) "Ready" else "Disabled",
                toneColor = if (mUsage?.isCancelled == true || !member.enabled) colors.statusError else colors.textPrimary,
              )
            }

            if (mUsage != null) {
              Text(
                text = "Reqs: ${mUsage.requestCount} · Tokens: ${mUsage.totalTokens} (${mUsage.usageSource.name}) · Failovers: ${mUsage.failoverHops.size}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
            }

            if (activeSession.status.isActiveExecution || activeSession.status == TeamSessionStatus.PAUSED) {
              Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                OasisButton(
                  onClick = { editingLiveMember = member },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("live_member_edit_${member.memberId}"),
                ) {
                  Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Instructions")
                }
                if (member.enabled && mUsage?.isCancelled != true) {
                  OasisButton(
                    onClick = { onCancelOrRemoveMember(member.memberId, false) },
                    style = OasisButtonStyle.Destructive,
                    modifier = Modifier.testTag("live_member_cancel_${member.memberId}"),
                  ) {
                    Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cancel")
                  }
                }
              }
            }
          }
        }
      }
    }

    // 7. Shared Task Board
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_task_board")) {
      OasisSectionHeading(title = "Shared Task Board (${activeSession.tasks.size})")
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        val membersById = remember(activeSession.membersSnapshot) {
          activeSession.membersSnapshot.associateBy { it.memberId }
        }
        activeSession.tasks.sortedBy { it.orderIndex }.forEach { task ->
          val assignee = task.assignedMemberId?.let { membersById[it] }
          val shape = RoundedCornerShape(OasisRadii.md)
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceSecondary, shape)
                .border(1.dp, colors.borderSubtle, shape)
                .padding(OasisSpacing.sm)
                .testTag("team_task_card_${task.id}"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = task.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              TeamStatusBadge(
                text = task.status.label,
                toneColor =
                  when (task.status) {
                    TeamTaskStatus.COMPLETED -> colors.statusSuccess
                    TeamTaskStatus.FAILED, TeamTaskStatus.CANCELLED -> colors.statusError
                    TeamTaskStatus.BLOCKED, TeamTaskStatus.AWAITING_REVIEW -> colors.statusWarning
                    else -> colors.textPrimary
                  },
              )
            }
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              TeamStatusBadge(text = task.requiredRole.shortLabel, toneColor = colors.textSecondary)
              TeamStatusBadge(text = task.priority.displayName, toneColor = colors.textMuted)
              TeamStatusBadge(
                text = assignee?.customName ?: "Unassigned",
                toneColor = colors.textPrimary,
              )
              if (task.dependencyTaskIds.isNotEmpty()) {
                TeamStatusBadge(text = "${task.dependencyTaskIds.size} dep(s)", toneColor = colors.textMuted)
              }
              task.stagedChangeSetId?.let {
                TeamStatusBadge(text = "Change Set Staged", toneColor = colors.statusSuccess)
              }
            }
            task.verificationSummary?.let { ver ->
              Text(text = ver, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            task.errorMessage?.let { err ->
              Text(text = err, style = MaterialTheme.typography.bodySmall, color = colors.statusError)
            }
            if (!task.status.isTerminal && activeSession.membersSnapshot.any { it.enabled }) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OasisButton(
                  onClick = { reassigningTask = task },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("team_task_reassign_${task.id}"),
                ) {
                  Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Reassign")
                }
              }
            }
          }
        }
      }
    }

    // 8. Structured Inter-Agent Communication & Decision Log
    if (activeSession.messages.isNotEmpty() || activeSession.decisions.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_messages_feed")) {
        OasisSectionHeading(
          title = "Team Coordination Log",
          subtitle = "${activeSession.messages.size} structured message(s) · ${activeSession.decisions.size} decision(s)",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          activeSession.messages.takeLast(12).reversed().forEach { msg ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .padding(8.dp),
            ) {
              Text(
                text = "[${msg.type.displayLabel}] ${msg.fromMemberName}${msg.toMemberName?.let { " -> $it" }.orEmpty()}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = msg.summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
          }
        }
      }
    }
  }

  editingLiveMember?.let { member ->
    var draft by remember(member) { mutableStateOf(member.customInstructions) }
    OasisModalDialog(
      onDismissRequest = { editingLiveMember = null },
      title = "Update Instructions · ${member.customName}",
    ) {
      OasisTextField(
        value = draft,
        onValueChange = { draft = it },
        label = "Active Session Instructions",
        placeholder = "Refine scope or guidance for upcoming turns",
        singleLine = false,
        minLines = 3,
        maxLines = 6,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End)) {
        OasisButton(onClick = { editingLiveMember = null }, style = OasisButtonStyle.Secondary) { Text("Cancel") }
        OasisButton(
          onClick = {
            onUpdateMemberInstructions(member.memberId, draft)
            editingLiveMember = null
          },
          style = OasisButtonStyle.Primary,
        ) {
          Text("Apply")
        }
      }
    }
  }

  reassigningTask?.let { task ->
    val enabledMembers = activeSession?.membersSnapshot?.filter { it.enabled }.orEmpty()
    var picked by remember(task, enabledMembers) {
      mutableStateOf(
        enabledMembers.firstOrNull { it.memberId == task.assignedMemberId }
          ?: enabledMembers.firstOrNull(),
      )
    }
    OasisModalDialog(
      onDismissRequest = { reassigningTask = null },
      title = "Reassign Task",
    ) {
      Text(
        text = task.title,
        style = MaterialTheme.typography.titleSmall,
        color = OasisTheme.colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      if (enabledMembers.isNotEmpty() && picked != null) {
        OasisDropdownSelector(
          label = "Assign To Member",
          selectedOption = picked!!,
          options = enabledMembers,
          optionLabel = { "${it.customName} (${it.effectiveRolesLabel})" },
          onSelectOption = { picked = it },
        )
      }
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End)) {
        OasisButton(onClick = { reassigningTask = null }, style = OasisButtonStyle.Secondary) { Text("Cancel") }
        OasisButton(
          onClick = {
            picked?.let { onReassignTask(task.id, it.memberId) }
            reassigningTask = null
          },
          style = OasisButtonStyle.Primary,
        ) {
          Text("Reassign")
        }
      }
    }
  }
}
