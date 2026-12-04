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
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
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
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MasterLoopRoadmapReviewCard(
  session: TeamSession,
  onApproveAndStart: (String) -> Unit,
  onReviseRoadmap: (sessionId: String, feedback: String) -> Unit,
  onDeferFeature: (String) -> Unit,
  onStopAll: () -> Unit,
  onApproveMilestone: (String) -> Unit,
  onToggleAutoResume: (String, Boolean) -> Unit,
  onResumeManual: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val mlState = session.masterLoopState

  // 1. User Review Gate for Head's Master Plan (Section 4)
  if (session.status == TeamSessionStatus.AWAITING_ROADMAP_REVIEW && mlState.roadmap != null) {
    val roadmap = mlState.roadmap
    var revisionFeedback by remember(roadmap.revision) { mutableStateOf("") }

    OasisSurfacePanel(
      modifier = modifier.fillMaxWidth().testTag("ml_roadmap_review_card"),
      borderColor = colors.statusWarning,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.PlaylistAddCheck,
          contentDescription = null,
          tint = colors.statusWarning,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Head Master Plan & Roadmap Review (v${roadmap.revision})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Objective: ${roadmap.projectObjective}",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = roadmap.requirementsInterpretation,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(8.dp))

      // Proposed Features distinguishing User vs Head Recommended
      Text(
        text = "Proposed Features (${roadmap.features.size})",
        style = MaterialTheme.typography.labelLarge,
        color = colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
      )
      Spacer(Modifier.height(6.dp))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        roadmap.features.forEach { feat ->
          val shape = RoundedCornerShape(OasisRadii.sm)
          val originColor =
            if (feat.origin == RoadmapFeatureOrigin.USER_REQUESTED) colors.statusSuccess
            else colors.statusWarning
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceSecondary, shape)
                .border(1.dp, colors.borderSubtle, shape)
                .padding(10.dp)
                .testTag("ml_roadmap_feature_${feat.id}"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Phase ${feat.phaseIndex} · ${feat.title}",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
              )
              if (feat.status != RoadmapFeatureStatus.DEFERRED) {
                OasisButton(
                  onClick = { onDeferFeature(feat.id) },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("ml_defer_feature_${feat.id}"),
                ) {
                  Text("Defer")
                }
              }
            }
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              TeamStatusBadge(text = feat.origin.label, toneColor = originColor)
              TeamStatusBadge(text = feat.priority.displayName, toneColor = colors.textSecondary)
              if (feat.status == RoadmapFeatureStatus.DEFERRED) {
                TeamStatusBadge(text = "Deferred", toneColor = colors.textMuted)
              }
            }
            if (feat.description.isNotBlank()) {
              Text(
                text = feat.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
          }
        }
      }

      Spacer(Modifier.height(8.dp))
      if (roadmap.testingStrategy.isNotBlank()) {
        Text(
          text = "Verification & Testing: ${roadmap.testingStrategy}",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
      if (roadmap.knownRisksAndLimitations.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Risks: ${roadmap.knownRisksAndLimitations.joinToString("; ")}",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      }
      val costLabel =
        roadmap.estimatedCostUsd?.let { String.format(Locale.US, "~$%.4f USD", it) }
          ?: "Exact pricing varies by configured providers"
      Spacer(Modifier.height(4.dp))
      Text(
        text = "${roadmap.resourceEstimateSummary} · Est. cost: $costLabel",
        style = OasisCodeTypography.codeSmall,
        color = colors.textPrimary,
      )

      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.sm))

      OasisTextField(
        value = revisionFeedback,
        onValueChange = { revisionFeedback = it },
        label = "Request Roadmap Revision (optional)",
        placeholder = "Ask Head to adjust scope, reorder phases, or modify priorities before starting",
        singleLine = false,
        minLines = 2,
        maxLines = 3,
        inputTestTag = "ml_roadmap_revision_input",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = onStopAll,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("ml_cancel_roadmap_button"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            onReviseRoadmap(session.id, revisionFeedback)
            revisionFeedback = ""
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("ml_revise_roadmap_button"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Revise Plan")
        }
        OasisButton(
          onClick = { onApproveAndStart(session.id) },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("ml_approve_roadmap_button"),
        ) {
          Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Approve & Start Loop", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }

  // 2. Milestone Review Gate Banner
  val milestone = mlState.milestoneAwaitingReview
  if (session.status == TeamSessionStatus.AWAITING_MILESTONE_REVIEW && milestone != null) {
    OasisSurfacePanel(
      modifier = modifier.fillMaxWidth().testTag("ml_milestone_review_card"),
      borderColor = colors.statusWarning,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.AutoMirrored.Outlined.PlaylistAddCheck, contentDescription = null, tint = colors.statusWarning)
        Text(
          text = "Milestone Checkpoint: ${milestone.phaseName}",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = milestone.summary,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisButton(
          onClick = onStopAll,
          style = OasisButtonStyle.Secondary,
        ) {
          Text("Stop Here")
        }
        OasisButton(
          onClick = { onApproveMilestone(session.id) },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("ml_approve_milestone_button"),
        ) {
          Text("Approve & Continue Loop", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }

  // 3. Quota / Budget Pause Banner (Section 9)
  if (session.status == TeamSessionStatus.PAUSED_QUOTA_WAIT) {
    val quota = mlState.quotaState
    val resetLabel =
      if (quota.resetTimeReliable && quota.resetEpochMs != null) {
        "Verified reset time: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(quota.resetEpochMs))}"
      } else {
        "Reset window was not reported by provider — manual verification required before continuing."
      }
    OasisSurfacePanel(
      modifier = modifier.fillMaxWidth().testTag("ml_quota_pause_card"),
      borderColor = colors.statusError,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.HourglassBottom,
          contentDescription = null,
          tint = colors.statusError,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Paused · ${quota.limitKind.label}",
          style = MaterialTheme.typography.titleSmall,
          color = colors.statusError,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = quota.statusMessage,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = resetLabel,
        style = OasisCodeTypography.codeSmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(6.dp))
      OasisSwitchRow(
        title = "Opt-In Auto-Resume on Verified Reset",
        description = "Only resumes automatically once the verified reset timestamp passes and budget remains compliant.",
        checked = mlState.config.budgetConfig.autoResumeAfterQuotaReset,
        onCheckedChange = { enabled -> onToggleAutoResume(session.id, enabled) },
        modifier = Modifier.testTag("ml_quota_auto_resume_switch"),
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisButton(
          onClick = { onResumeManual(session.id) },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("ml_quota_manual_resume_button"),
        ) {
          Text("Resume Manually")
        }
        OasisButton(
          onClick = onStopAll,
          style = OasisButtonStyle.Secondary,
        ) {
          Text("Stop Session")
        }
      }
    }
  }

  // 4. Head Failure Safety Notice (Section 7)
  mlState.headUnavailableError?.let { headErr ->
    OasisSurfacePanel(
      modifier = modifier.fillMaxWidth().testTag("ml_head_error_card"),
      borderColor = colors.statusError,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.statusError)
        Text(
          text = "Head Supervision Unavailable",
          style = MaterialTheme.typography.titleSmall,
          color = colors.statusError,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(text = headErr, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
    }
  }
}
