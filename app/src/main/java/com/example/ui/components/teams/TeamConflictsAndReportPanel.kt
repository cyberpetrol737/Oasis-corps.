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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.DiffLineType
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamSession
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamFilesAndConflictsPanel(
  activeSession: TeamSession?,
  onResolveConflict: (conflictId: String, resolution: TeamConflictResolution) -> Unit,
  onOpenProjectWorkspace: (String) -> Unit,
  modifier: Modifier = Modifier,
  internalScroll: Boolean = true,
) {
  val colors = OasisTheme.colors
  if (activeSession == null) {
    OasisEmptyState(
      icon = Icons.Outlined.MergeType,
      title = "No active team session",
      description = "Run a team first to inspect shared file locks, staged Change Review diffs, and conflict resolution.",
      modifier = modifier,
    )
    return
  }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .let { if (internalScroll) it.verticalScroll(rememberScrollState()) else it }
        .testTag("team_files_conflicts_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // 1. Active File Locks
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Shared Workspace File Locks (${activeSession.activeLocks.size})",
        subtitle = "Only one team member may lock and edit a file path at a time.",
        action = {
          OasisButton(
            onClick = { onOpenProjectWorkspace(activeSession.projectId) },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_open_workspace_button"),
          ) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Workspace")
          }
        },
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      if (activeSession.activeLocks.isEmpty()) {
        Text(
          text = "No active file locks held right now.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          activeSession.activeLocks.forEach { lock ->
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .padding(OasisSpacing.sm),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.statusWarning, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                  text = "${lock.path} · ${lock.ownerMemberName}",
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textPrimary,
                )
              }
              TeamStatusBadge(text = "Locked", toneColor = colors.statusWarning)
            }
          }
        }
      }
    }

    // 2. Concurrent / Stale Base Hash Conflicts
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Workspace File Conflicts (${activeSession.conflicts.size})",
        subtitle = "Conflicting concurrent or unsaved edits are blocked rather than silently overwritten.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      if (activeSession.conflicts.isEmpty()) {
        Text(
          text = "No file conflicts detected. Modified files are staged safely via Oasis Change Review.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusSuccess,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
          activeSession.conflicts.forEach { conflict ->
            val isPending = conflict.resolution == TeamConflictResolution.PENDING
            val shape = RoundedCornerShape(OasisRadii.md)
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(
                    1.dp,
                    if (isPending) colors.statusWarning else colors.borderSubtle,
                    shape,
                  )
                  .padding(OasisSpacing.sm)
                  .testTag("team_conflict_card_${conflict.id}"),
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
                  Icon(
                    imageVector = if (isPending) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = if (isPending) colors.statusWarning else colors.statusSuccess,
                    modifier = Modifier.size(18.dp),
                  )
                  Column {
                    Text(
                      text = conflict.path,
                      style = OasisCodeTypography.codeBody,
                      color = colors.textPrimary,
                      fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                      text = "Proposed by ${conflict.proposingMemberName} · ${conflict.operation.name}",
                      style = MaterialTheme.typography.labelSmall,
                      color = colors.textSecondary,
                    )
                  }
                }
                TeamStatusBadge(
                  text = conflict.resolution.label,
                  toneColor = if (isPending) colors.statusWarning else colors.statusSuccess,
                )
              }

              Text(
                text = conflict.reason,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )

              if (conflict.diffLines.isNotEmpty()) {
                Column(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(OasisRadii.xs))
                      .background(colors.codeSurface)
                      .padding(8.dp),
                ) {
                  conflict.diffLines.take(24).forEach { dl ->
                    val prefix =
                      when (dl.type) {
                        DiffLineType.ADDED -> "+"
                        DiffLineType.REMOVED -> "-"
                        DiffLineType.CONTEXT -> " "
                      }
                    val lineColor =
                      when (dl.type) {
                        DiffLineType.ADDED -> colors.statusSuccess
                        DiffLineType.REMOVED -> colors.statusError
                        DiffLineType.CONTEXT -> colors.textSecondary
                      }
                    Text(
                      text = "$prefix ${dl.content}",
                      style = OasisCodeTypography.codeSmall,
                      color = lineColor,
                    )
                  }
                }
              }

              if (isPending) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                  verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                ) {
                  OasisButton(
                    onClick = { onResolveConflict(conflict.id, TeamConflictResolution.ACCEPT_INCOMING) },
                    style = OasisButtonStyle.Primary,
                    modifier = Modifier.testTag("conflict_accept_${conflict.id}"),
                  ) {
                    Text("Accept Incoming")
                  }
                  OasisButton(
                    onClick = { onResolveConflict(conflict.id, TeamConflictResolution.KEEP_CURRENT) },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.testTag("conflict_keep_${conflict.id}"),
                  ) {
                    Text("Keep Current")
                  }
                  OasisButton(
                    onClick = { onResolveConflict(conflict.id, TeamConflictResolution.REJECT_CHANGE) },
                    style = OasisButtonStyle.Destructive,
                    modifier = Modifier.testTag("conflict_reject_${conflict.id}"),
                  ) {
                    Text("Reject")
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamUsageAndReportPanel(
  activeSession: TeamSession?,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  if (activeSession == null) {
    OasisEmptyState(
      icon = Icons.Outlined.Assessment,
      title = "No usage or final report yet",
      description = "Launch or complete a team session to review token usage, independent verification evidence, and final reports.",
      modifier = modifier,
    )
    return
  }

  val usage = activeSession.usageSummary
  val ver = activeSession.verificationSummary
  val report = activeSession.finalReport

  Column(
    modifier = modifier.fillMaxWidth().testTag("team_usage_report_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // 1. Token, Cost & Request Usage Panel
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Team Token & Cost Usage",
        subtitle = "Separates provider-reported tokens from fallback estimates and unpriced models.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      val costLabel =
        usage.estimatedCostUsd?.let { String.format(Locale.US, "$%.4f USD", it) }
          ?: "Unavailable (unpriced model)"
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        TeamStatusBadge(text = "Reqs: ${usage.totalRequests}", toneColor = colors.textPrimary)
        TeamStatusBadge(text = "Actual Tokens: ${usage.totalActualTokens}", toneColor = colors.statusSuccess)
        TeamStatusBadge(text = "Est. Tokens: ${usage.totalEstimatedTokens}", toneColor = colors.textSecondary)
        TeamStatusBadge(text = "Cost: $costLabel", toneColor = if (usage.hasUnpricedModels) colors.statusWarning else colors.textPrimary)
        TeamStatusBadge(text = "MCP Calls: ${usage.totalMcpCalls}", toneColor = colors.textSecondary)
        if (usage.totalRetries > 0) {
          TeamStatusBadge(text = "Retries: ${usage.totalRetries}", toneColor = colors.statusWarning)
        }
      }
    }

    // 2. Independent Verification & Diagnostics Matrix
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_verification_summary_card")) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.Shield, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
        Text(
          text = "Independent Verification & Diagnostics",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        TeamStatusBadge(
          text = if (ver.independentPeerVerification) "Independent Peer Verified" else "Same-Model / Unverified",
          toneColor = if (ver.independentPeerVerification) colors.statusSuccess else colors.statusWarning,
        )
        TeamStatusBadge(
          text = "Debugger: ${statusWord(ver.debuggerPassed)}",
          toneColor = statusTone(ver.debuggerPassed, colors),
        )
        TeamStatusBadge(
          text = "Tester: ${statusWord(ver.testerPassed)}",
          toneColor = statusTone(ver.testerPassed, colors),
        )
        TeamStatusBadge(
          text = "Pentester: ${statusWord(ver.pentesterPassed)}",
          toneColor = statusTone(ver.pentesterPassed, colors),
        )
        TeamStatusBadge(
          text = "Diagnostics: ${statusWord(ver.automatedDiagnosticsPassed)} (${ver.diagnosticErrorCount} err)",
          toneColor = statusTone(ver.automatedDiagnosticsPassed, colors),
        )
        TeamStatusBadge(
          text = "Tests: ${ver.testPassedCount} pass / ${ver.testFailedCount} fail / ${ver.testNotExecutedCount} unrun",
          toneColor = if (ver.testFailedCount > 0) colors.statusError else colors.textSecondary,
        )
      }

      if (ver.findings.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          ver.findings.forEach { finding ->
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .padding(8.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.Top,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${finding.reviewerName} (${finding.reviewerRole.shortLabel}) · ${finding.severityLabel}",
                  style = MaterialTheme.typography.labelMedium,
                  color = if (finding.passed) colors.statusSuccess else colors.statusError,
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  text = finding.summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
            }
          }
        }
      }
    }

    // 3. Evidence-Backed Final Report
    if (report != null) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_final_report_card")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Outlined.Description, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
          Text(
            text = report.headline,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Goal: ${report.userGoalSummary}",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Tasks: ${report.completedTaskCount}/${report.totalTaskCount} · Modified Files: ${report.modifiedFiles.size} · Staged Change Sets: ${report.stagedChangeSetIds.size}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textPrimary,
        )

        if (report.modifiedFiles.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Files: ${report.modifiedFiles.joinToString(", ")}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
          )
        }
        if (report.skippedRolesWithReasons.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          report.skippedRolesWithReasons.forEach { (role, reason) ->
            Text(
              text = "Skipped ${role.displayName}: $reason",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }
        }
        if (report.unresolvedDefectsOrConflicts.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          report.unresolvedDefectsOrConflicts.forEach { defect ->
            Text(
              text = "• $defect",
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusError,
            )
          }
        }
        if (report.honestyNotes.isNotEmpty()) {
          Spacer(Modifier.height(8.dp))
          Text(
            text = "Honesty & Verification Notes:",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
          )
          report.honestyNotes.forEach { note ->
            Text(
              text = "• $note",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
        }
      }
    }
  }
}

private fun statusWord(value: Boolean?): String =
  when (value) {
    true -> "Pass"
    false -> "Fail"
    null -> "Not Run"
  }

private fun statusTone(
  value: Boolean?,
  colors: com.example.ui.theme.OasisColorTokens,
) =
  when (value) {
    true -> colors.statusSuccess
    false -> colors.statusError
    null -> colors.textMuted
  }
