package com.example.ui.components.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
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
import com.example.domain.model.DiffLineType
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitChangedFileDiff
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun GitChangeKindBadge(
  kind: GitChangeKind,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val (bg, fg) =
    when (kind) {
      GitChangeKind.ADDED, GitChangeKind.UNTRACKED -> colors.statusSuccessSurface to colors.statusSuccess
      GitChangeKind.DELETED -> colors.statusErrorSurface to colors.statusError
      GitChangeKind.CONFLICTING -> colors.statusWarningSurface to colors.statusWarning
      GitChangeKind.MODIFIED, GitChangeKind.RENAMED -> colors.surfaceInteractive to colors.textPrimary
    }
  val shape = RoundedCornerShape(OasisRadii.pill)
  Text(
    text = kind.badgeCode,
    style = OasisCodeTypography.codeSmall,
    fontWeight = FontWeight.Bold,
    color = fg,
    modifier =
      modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = 8.dp, vertical = 2.dp),
  )
}

@Composable
fun GitChangedFileDiffCard(
  diff: GitChangedFileDiff,
  modifier: Modifier = Modifier,
  initiallyExpanded: Boolean = false,
  onInspectSnapshot: (() -> Unit)? = null,
  onRestoreFile: (() -> Unit)? = null,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  var expanded by remember(diff.path, initiallyExpanded) { mutableStateOf(initiallyExpanded) }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.xs)
        .testTag("git_diff_card_${diff.path}"),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .clickable(role = Role.Button) { expanded = !expanded }
          .padding(horizontal = 4.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        GitChangeKindBadge(kind = diff.changeKind)
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = diff.path,
            style = OasisCodeTypography.codeSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${diff.changeKind.label} · +${diff.addedLines} / -${diff.removedLines}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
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

    if (expanded) {
      if (diff.diffLines.isEmpty()) {
        Text(
          text = "Binary file or empty content change.",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
      } else {
        Spacer(Modifier.height(4.dp))
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(max = 220.dp)
              .horizontalScroll(rememberScrollState())
              .verticalScroll(rememberScrollState()),
        ) {
          diff.diffLines.take(150).forEach { line ->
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
          if (diff.diffLines.size > 150) {
            Text(
              text = "… (${diff.diffLines.size - 150} more diff lines)",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
              modifier = Modifier.padding(4.dp),
            )
          }
        }
      }

      if (onInspectSnapshot != null || onRestoreFile != null) {
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
        ) {
          if (onInspectSnapshot != null) {
            OasisButton(
              onClick = onInspectSnapshot,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("git_inspect_file_${diff.path}"),
            ) {
              Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("View Version")
            }
          }
          if (onRestoreFile != null) {
            OasisButton(
              onClick = onRestoreFile,
              style = OasisButtonStyle.Primary,
              modifier = Modifier.testTag("git_restore_file_${diff.path}"),
            ) {
              Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Restore File")
            }
          }
        }
      }
    }
  }
}
