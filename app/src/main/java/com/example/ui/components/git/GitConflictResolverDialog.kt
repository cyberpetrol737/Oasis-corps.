package com.example.ui.components.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitConflictResolutionChoice
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class ConflictPaneTab(val label: String) {
  OURS("Current (Ours)"),
  THEIRS("Incoming (Theirs)"),
  BASE("Common Base"),
}

@Composable
fun GitConflictResolverDialog(
  conflicts: List<GitConflictEntry>,
  isMerging: Boolean,
  isBusy: Boolean,
  initialPath: String? = null,
  onResolveConflict: (path: String, choice: GitConflictResolutionChoice, customContent: String?) -> Unit,
  onFinalizeMerge: (message: String?) -> Unit,
  onOpenInEditor: (path: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var selectedPath by remember(conflicts, initialPath) {
    mutableStateOf(
      initialPath?.takeIf { target -> conflicts.any { it.path == target } }
        ?: conflicts.firstOrNull()?.path
    )
  }
  val activeEntry = conflicts.firstOrNull { it.path == selectedPath } ?: conflicts.firstOrNull()

  var activePane by remember { mutableIntStateOf(0) }
  var customDraft by remember(activeEntry?.path, activeEntry?.workingTreeContent) {
    mutableStateOf(activeEntry?.workingTreeContent ?: activeEntry?.oursContent.orEmpty())
  }
  var mergeCommitMsg by remember { mutableStateOf("") }

  LaunchedEffect(activeEntry?.path) {
    if (activeEntry != null) {
      customDraft = activeEntry.workingTreeContent ?: activeEntry.oursContent.orEmpty()
    }
  }

  val hasMarkersInDraft =
    customDraft.contains("<<<<<<<") ||
      customDraft.contains("=======") ||
      customDraft.contains(">>>>>>>")

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .imePadding()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.md),
      contentAlignment = Alignment.Center,
    ) {
      val shape = RoundedCornerShape(OasisRadii.xl)
      Column(
        modifier =
          Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .heightIn(max = 720.dp)
            .clip(shape)
            .background(colors.surfaceElevated, shape)
            .border(1.dp, colors.borderStrong, shape)
            .padding(OasisSpacing.md)
            .testTag("git_conflict_resolver_dialog"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Merge Conflict Resolution",
              style = MaterialTheme.typography.titleLarge,
              color = colors.textPrimary,
            )
            Text(
              text =
                if (conflicts.isEmpty()) "All conflicts resolved. Ready to create merge commit."
                else "${conflicts.size} conflicted file(s) remaining",
              style = MaterialTheme.typography.bodySmall,
              color = if (conflicts.isEmpty()) colors.statusSuccess else colors.statusWarning,
            )
          }
          OasisButton(
            onClick = onDismiss,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("conflict_resolver_close"),
          ) {
            Text("Close")
          }
        }

        Spacer(Modifier.height(OasisSpacing.sm))

        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .weight(1f, fill = false)
              .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
        ) {
          if (conflicts.isEmpty()) {
            val okShape = RoundedCornerShape(OasisRadii.md)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(okShape)
                  .background(colors.statusSuccessSurface, okShape)
                  .border(1.dp, colors.statusSuccess, okShape)
                  .padding(OasisSpacing.sm),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = colors.statusSuccess)
              Text(
                text = "Every conflict has been staged. Confirm below to finalize the merge commit.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusSuccess,
              )
            }

            if (isMerging) {
              OasisTextField(
                value = mergeCommitMsg,
                onValueChange = { mergeCommitMsg = it },
                label = "Merge Commit Message (Optional)",
                placeholder = "Merge resolved branch into current branch",
                inputTestTag = "conflict_finalize_message_input",
              )
              OasisButton(
                onClick = { onFinalizeMerge(mergeCommitMsg.takeIf { it.isNotBlank() }) },
                enabled = !isBusy,
                style = OasisButtonStyle.Primary,
                modifier = Modifier.fillMaxWidth().testTag("conflict_finalize_merge_button"),
              ) {
                Text("Complete Merge Commit", fontWeight = FontWeight.SemiBold)
              }
            }
          } else if (activeEntry != null) {
            if (conflicts.size > 1) {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
              ) {
                conflicts.forEach { entry ->
                  OasisPillChip(
                    label = entry.path.substringAfterLast('/'),
                    selected = entry.path == activeEntry.path,
                    onClick = { selectedPath = entry.path },
                    modifier = Modifier.testTag("conflict_file_tab_${entry.path}"),
                  )
                }
              }
            }

            Text(
              text = activeEntry.path,
              style = OasisCodeTypography.codeBody,
              fontWeight = FontWeight.SemiBold,
              color = colors.textPrimary,
            )

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
              val sideBySide = maxWidth >= 560.dp
              if (sideBySide) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                ) {
                  ConflictVersionPreviewBox(
                    title = activeEntry.oursLabel,
                    content = activeEntry.oursContent ?: "(File absent in current branch)",
                    modifier = Modifier.weight(1f),
                  )
                  ConflictVersionPreviewBox(
                    title = activeEntry.theirsLabel,
                    content = activeEntry.theirsContent ?: "(File absent in incoming branch)",
                    modifier = Modifier.weight(1f),
                  )
                }
              } else {
                Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                  Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                  ) {
                    ConflictPaneTab.entries.forEachIndexed { idx, tab ->
                      val title =
                        when (tab) {
                          ConflictPaneTab.OURS -> activeEntry.oursLabel
                          ConflictPaneTab.THEIRS -> activeEntry.theirsLabel
                          ConflictPaneTab.BASE -> tab.label
                        }
                      OasisPillChip(
                        label = title,
                        selected = activePane == idx,
                        onClick = { activePane = idx },
                        modifier = Modifier.testTag("conflict_pane_tab_${tab.name.lowercase()}"),
                      )
                    }
                  }
                  val paneContent =
                    when (ConflictPaneTab.entries[activePane]) {
                      ConflictPaneTab.OURS -> activeEntry.oursContent ?: "(File absent in current branch)"
                      ConflictPaneTab.THEIRS -> activeEntry.theirsContent ?: "(File absent in incoming branch)"
                      ConflictPaneTab.BASE -> activeEntry.baseContent ?: "(No common ancestor version)"
                    }
                  ConflictVersionPreviewBox(
                    title = ConflictPaneTab.entries[activePane].label,
                    content = paneContent,
                    modifier = Modifier.fillMaxWidth(),
                  )
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            ) {
              OasisButton(
                onClick = {
                  onResolveConflict(activeEntry.path, GitConflictResolutionChoice.KEEP_OURS, null)
                },
                enabled = !isBusy && activeEntry.oursContent != null,
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.weight(1f).testTag("conflict_keep_ours_button"),
              ) {
                Text("Keep Ours")
              }
              OasisButton(
                onClick = {
                  onResolveConflict(activeEntry.path, GitConflictResolutionChoice.KEEP_THEIRS, null)
                },
                enabled = !isBusy && activeEntry.theirsContent != null,
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.weight(1f).testTag("conflict_keep_theirs_button"),
              ) {
                Text("Keep Theirs")
              }
            }

            OasisTextField(
              value = customDraft,
              onValueChange = { customDraft = it },
              label = "Custom Merged Content",
              placeholder = "Edit final merged content without conflict markers…",
              singleLine = false,
              minLines = 5,
              maxLines = 12,
              isError = hasMarkersInDraft,
              supportingText =
                if (hasMarkersInDraft) "Remove <<<<<<<, =======, and >>>>>>> markers before saving."
                else "You can combine lines from Ours and Theirs and stage this file directly.",
              inputTestTag = "conflict_custom_editor_input",
            )

            if (hasMarkersInDraft) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  Icons.Outlined.WarningAmber,
                  contentDescription = null,
                  tint = colors.statusWarning,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = "Conflict markers detected in merged edit.",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusWarning,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            ) {
              OasisButton(
                onClick = {
                  onDismiss()
                  onOpenInEditor(activeEntry.path)
                },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.weight(1f).testTag("conflict_open_in_editor_button"),
              ) {
                Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Code Editor")
              }
              OasisButton(
                onClick = {
                  onResolveConflict(
                    activeEntry.path,
                    GitConflictResolutionChoice.CUSTOM_EDIT,
                    customDraft,
                  )
                },
                enabled = !isBusy && !hasMarkersInDraft,
                style = OasisButtonStyle.Primary,
                modifier = Modifier.weight(1f).testTag("conflict_save_custom_button"),
              ) {
                Text("Save Merged Edit", fontWeight = FontWeight.SemiBold)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ConflictVersionPreviewBox(
  title: String,
  content: String,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.xs),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(4.dp))
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 64.dp, max = 140.dp)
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
}
