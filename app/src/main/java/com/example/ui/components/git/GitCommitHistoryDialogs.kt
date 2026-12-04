package com.example.ui.components.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import com.example.domain.model.GitCommitDetails
import com.example.domain.model.GitRestorePrecondition
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.projects.formatExactDateTime
import com.example.ui.screens.InfoKeyValueRow
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun GitCommitDetailDialog(
  details: GitCommitDetails,
  isBusy: Boolean,
  onInspectFile: (commitId: String, path: String) -> Unit,
  onRequestRestoreFile: (commitId: String, path: String) -> Unit,
  onRequestRestoreProject: (commitId: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val summary = details.summary

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Commit ${summary.shortId}",
    modifier = Modifier.testTag("git_commit_detail_dialog"),
  ) {
    Text(
      text = summary.message,
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    InfoKeyValueRow("Author", "${summary.authorName} <${summary.authorEmail}>")
    Spacer(Modifier.height(4.dp))
    InfoKeyValueRow("Timestamp", formatExactDateTime(summary.timestampEpochMs))
    Spacer(Modifier.height(4.dp))
    InfoKeyValueRow("Commit SHA", summary.id.take(12))
    if (summary.parentIds.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      InfoKeyValueRow("Parents", summary.parentIds.joinToString(", ") { it.take(7) })
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = { onRequestRestoreProject(summary.id) },
      enabled = !isBusy,
      style = OasisButtonStyle.Secondary,
      modifier = Modifier.fillMaxWidth().testTag("git_restore_snapshot_button"),
    ) {
      Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text("Restore Project to This Commit", fontWeight = FontWeight.SemiBold)
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.sm))

    Text(
      text = "Changed Files (${details.changedFiles.size})",
      style = MaterialTheme.typography.labelLarge,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    if (details.changedFiles.isEmpty()) {
      Text(
        text = "No file diffs recorded in this commit.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        details.changedFiles.forEach { diff ->
          GitChangedFileDiffCard(
            diff = diff,
            initiallyExpanded = details.changedFiles.size == 1,
            onInspectSnapshot = { onInspectFile(summary.id, diff.path) },
            onRestoreFile = { onRequestRestoreFile(summary.id, diff.path) },
          )
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.md))
    OasisButton(
      onClick = onDismiss,
      style = OasisButtonStyle.Primary,
      modifier = Modifier.fillMaxWidth().testTag("git_commit_detail_close"),
    ) {
      Text("Done", fontWeight = FontWeight.SemiBold)
    }
  }
}

@Composable
fun GitHistoricalFileDialog(
  commitShortId: String,
  path: String,
  content: String?,
  onRestoreFile: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "$path @ $commitShortId",
    modifier = Modifier.testTag("git_historical_file_dialog"),
  ) {
    if (content == null) {
      Text(
        text = "This file was deleted or binary in commit $commitShortId.",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
      )
    } else {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 100.dp, max = 300.dp)
            .clip(shape)
            .background(colors.codeSurface, shape)
            .border(1.dp, colors.borderSubtle, shape)
            .padding(OasisSpacing.xs)
            .horizontalScroll(rememberScrollState())
            .verticalScroll(rememberScrollState()),
      ) {
        Text(
          text = content,
          style = OasisCodeTypography.codeSmall,
          color = colors.textPrimary,
        )
      }
    }
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Close")
      }
      if (content != null) {
        OasisButton(
          onClick = onRestoreFile,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("git_historical_restore_button"),
        ) {
          Text("Restore File", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
fun GitRestoreConfirmationDialog(
  precondition: GitRestorePrecondition,
  onConfirm: (preserveDirtyInStash: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var preserveStash by remember(precondition.targetLabel) { mutableStateOf(true) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Restore Version?",
    modifier = Modifier.testTag("git_restore_confirm_dialog"),
  ) {
    Text(
      text = "Target: ${precondition.targetLabel}",
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    if (precondition.requiresConfirmation) {
      val warnShape = RoundedCornerShape(OasisRadii.sm)
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.statusWarning,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Uncommitted changes detected",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.statusWarning,
          )
        }
        if (precondition.hasUnsavedEditorEdits) {
          Text(
            text = "Unsaved editor tabs: ${precondition.unsavedEditorPaths.joinToString(", ")}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
        if (precondition.hasUncommittedGitChanges) {
          Text(
            text = "Uncommitted files: ${precondition.uncommittedPaths.joinToString(", ")}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
      }

      if (precondition.hasUncommittedGitChanges) {
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(
            checked = preserveStash,
            onCheckedChange = { preserveStash = it },
            colors =
              CheckboxDefaults.colors(
                checkedColor = colors.buttonPrimaryBg,
                checkmarkColor = colors.buttonPrimaryText,
                uncheckedColor = colors.textSecondary,
              ),
          )
          Text(
            text = "Back up current uncommitted changes in a safety Git stash first",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
          )
        }
      }
    } else {
      Text(
        text = "Your working tree is clean. Restoring replaces the target files in the shared project workspace without creating a commit.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    }

    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = { onConfirm(preserveStash) },
        style = if (precondition.requiresConfirmation) OasisButtonStyle.Destructive else OasisButtonStyle.Primary,
        modifier = Modifier.testTag("git_restore_confirm_button"),
      ) {
        Text("Confirm Restore", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
