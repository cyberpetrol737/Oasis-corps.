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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DiffLineType
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceFileChangeEntry
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private data class PendingDestructiveAction(
  val title: String,
  val message: String,
  val confirmLabel: String,
  val onConfirm: () -> Unit,
)

@Composable
fun WorkspaceChangeReviewCard(
  changeSet: WorkspaceChangeSet,
  isApplying: Boolean,
  confirmDestructiveActions: Boolean = true,
  onApplyAll: (forceOverwriteConflicts: Boolean) -> Unit,
  onRejectAll: () -> Unit,
  onApplyFile: (path: String, forceOverwriteConflicts: Boolean) -> Unit,
  onRejectFile: (path: String) -> Unit,
  onInspectFile: (path: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var pendingConfirm by remember { mutableStateOf<PendingDestructiveAction?>(null) }

  val hasConflicts = changeSet.entries.any { it.decision == FileChangeDecision.CONFLICT }
  val hasActionable =
    changeSet.entries.any {
      it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT
    }

  val statusColor =
    when (changeSet.status) {
      ChangeSetStatus.APPLIED -> colors.statusSuccess
      ChangeSetStatus.REJECTED -> colors.textMuted
      ChangeSetStatus.CONFLICT -> colors.statusWarning
      ChangeSetStatus.PARTIALLY_APPLIED -> colors.textPrimary
      ChangeSetStatus.PENDING -> colors.textSecondary
    }

  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth().testTag("workspace_changeset_card_${changeSet.id}"),
    borderColor = if (hasConflicts) colors.statusWarning else colors.borderStrong,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Change Review · ${changeSet.entries.size} file(s)",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Text(
          text = changeSet.summary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(OasisSpacing.xs))
      Text(
        text = changeSet.status.label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = statusColor,
        modifier =
          Modifier
            .clip(RoundedCornerShape(OasisRadii.pill))
            .background(colors.surfaceInteractive)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("changeset_status_${changeSet.id}"),
      )
    }

    if (!changeSet.providerName.isNullOrBlank() || !changeSet.modelId.isNullOrBlank()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          listOfNotNull(changeSet.providerName, changeSet.modelId)
            .joinToString(" · ") + " · " + formatRelativeTimestamp(changeSet.updatedAtEpochMs),
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }

    if (hasConflicts) {
      Spacer(Modifier.height(OasisSpacing.xs))
      val warnShape = RoundedCornerShape(OasisRadii.sm)
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(OasisSpacing.xs),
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
          text =
            "Conflict detected: local workspace or unsaved editor changes differ from the snapshot used to prepare one or more entries.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusWarning,
          modifier = Modifier.weight(1f),
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))

    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      changeSet.entries.forEach { entry ->
        FileDiffReviewEntryCard(
          entry = entry,
          isApplying = isApplying,
          onApply = { force ->
            val isDelete = entry.operation == ChangeOperationType.DELETE
            if (confirmDestructiveActions && isDelete) {
              pendingConfirm =
                PendingDestructiveAction(
                  title = "Confirm File Deletion",
                  message = "Delete \"${entry.path}\" from this project workspace?",
                  confirmLabel = "Delete File",
                  onConfirm = { onApplyFile(entry.path, force) },
                )
            } else {
              onApplyFile(entry.path, force)
            }
          },
          onReject = { onRejectFile(entry.path) },
          onInspect = { onInspectFile(entry.path) },
        )
      }
    }

    if (hasActionable) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = onRejectAll,
          enabled = !isApplying,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.weight(1f).testTag("changeset_reject_all_${changeSet.id}"),
        ) {
          Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Reject All", fontWeight = FontWeight.Medium)
        }

        val pendingNoConflict = changeSet.entries.any { it.decision == FileChangeDecision.PENDING }
        val forceAll = hasConflicts && !pendingNoConflict
        val deletes =
          changeSet.entries.filter {
            it.operation == ChangeOperationType.DELETE &&
              (it.decision == FileChangeDecision.PENDING || it.decision == FileChangeDecision.CONFLICT)
          }
        OasisButton(
          onClick = {
            if (confirmDestructiveActions && (forceAll || deletes.isNotEmpty())) {
              pendingConfirm =
                PendingDestructiveAction(
                  title = if (forceAll) "Confirm Overwrite All" else "Confirm Change Set With Deletions",
                  message =
                    buildString {
                      if (deletes.isNotEmpty()) {
                        append("This change set deletes ${deletes.size} file(s): ${deletes.joinToString(", ") { it.path }}. ")
                      }
                      if (forceAll) {
                        append("Conflicting local edits will be overwritten.")
                      }
                    }.trim(),
                  confirmLabel = if (forceAll) "Overwrite All" else "Apply Changes",
                  onConfirm = { onApplyAll(forceAll) },
                )
            } else {
              onApplyAll(forceAll)
            }
          },
          enabled = !isApplying,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("changeset_apply_all_${changeSet.id}"),
        ) {
          if (isApplying) {
            CircularProgressIndicator(
              modifier = Modifier.size(16.dp),
              strokeWidth = 2.dp,
              color = colors.buttonPrimaryText,
            )
            Spacer(Modifier.width(6.dp))
            Text("Applying…")
          } else {
            Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
              text = if (forceAll) "Overwrite All" else "Apply All",
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }

  pendingConfirm?.let { action ->
    OasisConfirmationDialog(
      title = action.title,
      message = action.message,
      confirmLabel = action.confirmLabel,
      onConfirm = {
        pendingConfirm = null
        action.onConfirm()
      },
      onDismiss = { pendingConfirm = null },
      destructive = true,
    )
  }
}

@Composable
private fun FileDiffReviewEntryCard(
  entry: WorkspaceFileChangeEntry,
  isApplying: Boolean,
  onApply: (forceOverwriteConflicts: Boolean) -> Unit,
  onReject: () -> Unit,
  onInspect: () -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  var expanded by remember(entry.path) { mutableStateOf(true) }

  val decisionColor =
    when (entry.decision) {
      FileChangeDecision.APPLIED -> colors.statusSuccess
      FileChangeDecision.REJECTED -> colors.textMuted
      FileChangeDecision.CONFLICT -> colors.statusWarning
      FileChangeDecision.PENDING -> colors.textSecondary
    }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(
          width = 1.dp,
          color = if (entry.decision == FileChangeDecision.CONFLICT) colors.statusWarning else colors.borderSubtle,
          shape = shape,
        )
        .padding(OasisSpacing.xs)
        .testTag("change_entry_${entry.path}"),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button) { expanded = !expanded }
          .padding(horizontal = 4.dp, vertical = 2.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = entry.path,
          style = OasisCodeTypography.codeSmall,
          fontWeight = FontWeight.SemiBold,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = entry.operation.label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
          Text(
            text = "+${entry.addedLines} / -${entry.removedLines}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textMuted,
          )
          Text(
            text = "· ${entry.decision.label}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = decisionColor,
          )
        }
      }
      Icon(
        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
        contentDescription = if (expanded) "Collapse diff" else "Expand diff",
        tint = colors.textSecondary,
        modifier = Modifier.size(18.dp),
      )
    }

    if (!entry.conflictReason.isNullOrBlank()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = entry.conflictReason,
        style = MaterialTheme.typography.labelSmall,
        color = colors.statusWarning,
        modifier = Modifier.padding(horizontal = 4.dp).testTag("change_conflict_reason_${entry.path}"),
      )
    }

    if (expanded && entry.diffLines.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(max = 190.dp)
            .horizontalScroll(rememberScrollState())
            .verticalScroll(rememberScrollState()),
      ) {
        entry.diffLines.take(120).forEach { line ->
          val (prefix, rowBg, textColor) =
            when (line.type) {
              DiffLineType.ADDED -> Triple("+", colors.statusSuccessSurface, colors.statusSuccess)
              DiffLineType.REMOVED -> Triple("-", colors.statusErrorSurface, colors.statusError)
              DiffLineType.CONTEXT -> Triple(" ", colors.codeSurface, colors.textSecondary)
            }
          val lineNum = (line.newLineNumber ?: line.oldLineNumber)?.toString()?.padStart(3, ' ') ?: "   "
          Row(
            modifier = Modifier.fillMaxWidth().background(rowBg).padding(horizontal = 4.dp, vertical = 1.dp),
          ) {
            Text(
              text = "$lineNum $prefix ${line.content}",
              style = OasisCodeTypography.codeSmall,
              color = textColor,
              softWrap = false,
            )
          }
        }
        if (entry.diffLines.size > 120) {
          Text(
            text = "… (${entry.diffLines.size - 120} more diff lines)",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            modifier = Modifier.padding(4.dp),
          )
        }
      }
    }

    Spacer(Modifier.height(6.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (entry.decision == FileChangeDecision.APPLIED) {
        OasisButton(
          onClick = onInspect,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("change_open_file_${entry.path}"),
        ) {
          Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Open File")
        }
      } else if (entry.decision != FileChangeDecision.REJECTED) {
        OasisButton(
          onClick = onReject,
          enabled = !isApplying,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("change_reject_file_${entry.path}"),
        ) {
          Text("Reject")
        }
        val isConflict = entry.decision == FileChangeDecision.CONFLICT
        OasisButton(
          onClick = { onApply(false) },
          enabled = !isApplying,
          style = if (isConflict) OasisButtonStyle.Secondary else OasisButtonStyle.Primary,
          modifier = Modifier.testTag("change_apply_file_${entry.path}"),
        ) {
          Text(if (isConflict) "Check & Apply" else "Apply")
        }
        if (isConflict) {
          OasisButton(
            onClick = { onApply(true) },
            enabled = !isApplying,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.testTag("change_force_apply_file_${entry.path}"),
          ) {
            Text("Overwrite")
          }
        }
      }
    }
  }
}
