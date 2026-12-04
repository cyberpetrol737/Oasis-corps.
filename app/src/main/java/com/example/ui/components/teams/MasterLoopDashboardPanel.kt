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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoGraph
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTaskPriority
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisEmptyState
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
fun MasterLoopDashboardPanel(
  activeSession: TeamSession?,
  onPauseSession: () -> Unit,
  onResumeSession: (String) -> Unit,
  onStopAll: () -> Unit,
  onAddMidLoopFeature: (title: String, description: String, priority: TeamTaskPriority) -> Unit,
  onDeferFeature: (String) -> Unit,
  onSendHeadInstruction: (String) -> Unit,
  onApproveAndStartRoadmap: (String) -> Unit,
  onReviseRoadmap: (String, String) -> Unit,
  onApproveMilestone: (String) -> Unit,
  onToggleAutoResume: (String, Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors

  if (activeSession == null || !activeSession.isMasterLooping) {
    OasisEmptyState(
      icon = Icons.Outlined.AutoGraph,
      title = "No Master Looping Session Active",
      description = "Start a team run with Master Looping enabled to view live roadmap progress, autonomous cycles, resource budgets, checkpoints, and mid-loop controls.",
      modifier = modifier,
    )
    return
  }

  val ml = activeSession.masterLoopState
  var newFeatureTitle by remember { mutableStateOf("") }
  var newFeatureDesc by remember { mutableStateOf("") }
  var headInstructionDraft by remember { mutableStateOf("") }

  Column(
    modifier = modifier.fillMaxWidth().testTag("master_loop_dashboard_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // Render active review/pause gates cleanly at top of Master Loop dashboard as well
    MasterLoopRoadmapReviewCard(
      session = activeSession,
      onApproveAndStart = onApproveAndStartRoadmap,
      onReviseRoadmap = onReviseRoadmap,
      onDeferFeature = onDeferFeature,
      onStopAll = onStopAll,
      onApproveMilestone = onApproveMilestone,
      onToggleAutoResume = onToggleAutoResume,
      onResumeManual = onResumeSession,
    )

    // 1. Overview & Live Controls
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("ml_overview_card")) {
      OasisSectionHeading(
        title = "Master Loop Overview · Cycle ${activeSession.activeCycleCount}/${activeSession.executionPolicy.maxOrchestrationCycles}",
        subtitle = "Phase: ${ml.phase.label} · Outcome: ${ml.completionStatus.label} · Status: ${activeSession.status.label}",
      )
      Spacer(Modifier.height(OasisSpacing.xs))

      val totalFeatures = ml.roadmap?.features?.count { it.status != RoadmapFeatureStatus.DEFERRED } ?: 0
      val doneFeatures = ml.roadmap?.features?.count { it.status == RoadmapFeatureStatus.COMPLETED } ?: 0
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        TeamStatusBadge(text = ml.phase.label, toneColor = colors.textPrimary)
        TeamStatusBadge(text = "Features: $doneFeatures/$totalFeatures", toneColor = colors.statusSuccess)
        TeamStatusBadge(text = "Tasks: ${activeSession.completedTaskCount}/${activeSession.tasks.size}", toneColor = colors.textPrimary)
        TeamStatusBadge(text = "Checkpoints: ${ml.contextCheckpoints.size}", toneColor = colors.statusWarning)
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
            modifier = Modifier.testTag("ml_dashboard_pause_button"),
          ) {
            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pause")
          }
        }
        if (activeSession.status == TeamSessionStatus.PAUSED || activeSession.status == TeamSessionStatus.RECOVERED_PAUSED) {
          OasisButton(
            onClick = { onResumeSession(activeSession.id) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("ml_dashboard_resume_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Resume Loop")
          }
        }
        if (activeSession.status.isActiveExecution || activeSession.status == TeamSessionStatus.PAUSED) {
          OasisButton(
            onClick = onStopAll,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.testTag("ml_dashboard_stop_button"),
          ) {
            Icon(Icons.Outlined.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Stop")
          }
        }
      }
    }

    // 2. Completion Report (Section 11)
    ml.completionReport?.let { report ->
      val reportColor =
        when (report.completionStatus) {
          MasterLoopCompletionStatus.COMPLETED -> colors.statusSuccess
          MasterLoopCompletionStatus.FAILED, MasterLoopCompletionStatus.BLOCKED -> colors.statusError
          else -> colors.statusWarning
        }
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("ml_completion_report_card"),
        borderColor = reportColor,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = reportColor)
          Text(
            text = "Completion Report · ${report.completionStatus.label}",
            style = MaterialTheme.typography.titleSmall,
            color = reportColor,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(text = report.headline, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
        if (report.verifiedCriteria.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Verified: ${report.verifiedCriteria.joinToString("; ")}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusSuccess,
          )
        }
        if (report.unmetCriteria.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Unmet / Remaining: ${report.unmetCriteria.joinToString("; ")}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusError,
          )
        }
        if (report.optionalRecommendations.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Optional Next Suggestions: ${report.optionalRecommendations.joinToString("; ")}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
      }
    }

    // 3. Feature Roadmap Statuses (Section 13B)
    val roadmapFeatures = ml.roadmap?.features.orEmpty()
    if (roadmapFeatures.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("ml_feature_roadmap_card")) {
        OasisSectionHeading(
          title = "Feature Roadmap (${roadmapFeatures.size})",
          subtitle = "Tracks user-requested vs Head-recommended features across autonomous development cycles.",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          roadmapFeatures.forEach { feat ->
            val shape = RoundedCornerShape(OasisRadii.sm)
            val statusColor =
              when (feat.status) {
                RoadmapFeatureStatus.COMPLETED -> colors.statusSuccess
                RoadmapFeatureStatus.BLOCKED -> colors.statusError
                RoadmapFeatureStatus.DEFERRED -> colors.textMuted
                else -> colors.statusWarning
              }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(1.dp, colors.borderSubtle, shape)
                  .padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = feat.title,
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                  modifier = Modifier.weight(1f),
                )
                TeamStatusBadge(text = feat.status.label, toneColor = statusColor)
              }
              FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TeamStatusBadge(
                  text = feat.origin.label,
                  toneColor =
                    if (feat.origin == RoadmapFeatureOrigin.USER_REQUESTED) colors.statusSuccess
                    else colors.textSecondary,
                )
                TeamStatusBadge(text = "Phase ${feat.phaseIndex}", toneColor = colors.textMuted)
              }
              if (feat.reviewNotes.isNotBlank()) {
                Text(text = feat.reviewNotes, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
              }
              if (feat.status != RoadmapFeatureStatus.COMPLETED && feat.status != RoadmapFeatureStatus.DEFERRED) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                  OasisButton(
                    onClick = { onDeferFeature(feat.id) },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.testTag("ml_dashboard_defer_${feat.id}"),
                  ) {
                    Text("Defer")
                  }
                }
              }
            }
          }
        }
      }
    }

    // 4. Mid-Loop Intervention & Post-Completion Add More Features (Section 11 & 12)
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("ml_mid_loop_controls_card")) {
      OasisSectionHeading(
        title =
          if (activeSession.status == TeamSessionStatus.COMPLETED) "Add More Features & Start New Cycle"
          else "Mid-Loop Steering & Feature Additions",
        subtitle = "Add features or send overriding direction directly to Head at any stage.",
      )
      Spacer(Modifier.height(OasisSpacing.xs))

      OasisTextField(
        value = newFeatureTitle,
        onValueChange = { newFeatureTitle = it },
        label = "Add Feature Title",
        placeholder = "e.g., Export PDF Reports",
        inputTestTag = "ml_midloop_add_feature_input",
      )
      Spacer(Modifier.height(6.dp))
      OasisTextField(
        value = newFeatureDesc,
        onValueChange = { newFeatureDesc = it },
        label = "Feature Notes (optional)",
        placeholder = "Requirements or acceptance expectations",
      )
      Spacer(Modifier.height(6.dp))
      OasisButton(
        onClick = {
          if (newFeatureTitle.isNotBlank()) {
            onAddMidLoopFeature(newFeatureTitle, newFeatureDesc, TeamTaskPriority.HIGH)
            newFeatureTitle = ""
            newFeatureDesc = ""
          }
        },
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("ml_midloop_add_feature_button"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Feature to Loop")
      }

      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = headInstructionDraft,
        onValueChange = { headInstructionDraft = it },
        label = "Direct Instruction to Head",
        placeholder = "Prioritize test stability, change UI style, or refocus next cycle...",
        inputTestTag = "ml_head_instruction_input",
      )
      Spacer(Modifier.height(6.dp))
      OasisButton(
        onClick = {
          if (headInstructionDraft.isNotBlank()) {
            onSendHeadInstruction(headInstructionDraft)
            headInstructionDraft = ""
          }
        },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("ml_send_head_instruction_button"),
      ) {
        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Send Direction to Head")
      }
    }

    // 5. Team Activity & Resource Checkpoints (Section 13C-D)
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("ml_resources_activity_card")) {
      OasisSectionHeading(
        title = "Resource Usage, Context Checkpoints & Team Activity",
        subtitle = ml.quotaState.statusMessage,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text =
          String.format(
            Locale.US,
            "Spend — Cycle: $%.4f · Daily: $%.4f · Monthly: $%.4f · Checkpoints: %d",
            ml.currentCycleSpendUsd,
            ml.dailySpendUsd,
            ml.monthlySpendUsd,
            ml.contextCheckpoints.size,
          ),
        style = OasisCodeTypography.codeSmall,
        color = colors.textPrimary,
      )

      if (ml.memberActivities.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          ml.memberActivities.values.forEach { act ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${act.memberName} (${act.rolesLabel})",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
              )
              TeamStatusBadge(
                text = act.statusLabel,
                toneColor = if (act.isWaitingOrBlocked) colors.statusError else colors.textSecondary,
              )
            }
          }
        }
      }

      if (ml.contextCheckpoints.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        ml.contextCheckpoints.takeLast(4).forEach { cp ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.Memory, contentDescription = null, tint = colors.statusWarning, modifier = Modifier.size(14.dp))
            Text(
              text = "${cp.memberName} · Cycle ${cp.cycleNumber} (${(cp.utilizationFraction * 100).toInt()}% ctx): ${cp.summarizedWork}",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
        }
      }
    }

    // 6. Development Cycle History (Section 13E)
    if (ml.cycles.isNotEmpty() || ml.history.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("ml_history_card")) {
        OasisSectionHeading(
          title = "Cycle & Decision History (${ml.cycles.size} cycle(s))",
          subtitle = "Chronological log of Head plans, reviews, checkpoints, and user interventions.",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          ml.history.takeLast(12).reversed().forEach { ev ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .padding(8.dp),
            ) {
              Text(
                text = "[Cycle ${ev.cycleNumber} · ${ev.type.label}] ${ev.title}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
              if (ev.details.isNotBlank()) {
                Text(text = ev.details, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
              }
            }
          }
        }
      }
    }
  }
}
