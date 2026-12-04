package com.example.ui.components.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.Project
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProjectListCard(
  project: Project,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.lg)

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(
          interactionSource = null,
          indication = ripple(color = colors.textPrimary),
          role = Role.Button,
          onClick = onClick,
        )
        .padding(OasisSpacing.md),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ProjectIconBadge(iconKey = project.iconKey, size = 42.dp)
      Spacer(Modifier.width(OasisSpacing.sm))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = project.name,
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = "${project.type.displayName} · ${project.framework.displayName}",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(
        onClick = onMoreClick,
        modifier = Modifier.size(48.dp).testTag("project_menu_${project.id}"),
      ) {
        Icon(
          imageVector = Icons.Outlined.MoreVert,
          contentDescription = "Project actions for ${project.name}",
          tint = colors.textSecondary,
        )
      }
    }

    if (project.description.isNotBlank()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = project.description,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.xs))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BuildCompatibilityPill(compatibility = project.buildCompatibility)
      Spacer(Modifier.width(OasisSpacing.xs))
      val timestampSummary =
        buildString {
          if (!project.activeBranch.isNullOrBlank()) {
            append("Git: ")
            append(project.activeBranch)
            append(" · ")
          }
          append("Updated ")
          append(formatRelativeTimestamp(project.updatedAtEpochMs))
          if (project.lastOpenedAtEpochMs != null) {
            append(" · Opened ")
            append(formatRelativeTimestamp(project.lastOpenedAtEpochMs))
          }
        }
      Text(
        text = timestampSummary,
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun ProjectGridCard(
  project: Project,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.lg)

  Column(
    modifier =
      modifier
        .defaultMinSize(minHeight = 164.dp)
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(
          interactionSource = null,
          indication = ripple(color = colors.textPrimary),
          role = Role.Button,
          onClick = onClick,
        )
        .padding(OasisSpacing.sm),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ProjectIconBadge(iconKey = project.iconKey, size = 36.dp)
      IconButton(
        onClick = onMoreClick,
        modifier = Modifier.size(48.dp).testTag("project_menu_${project.id}"),
      ) {
        Icon(
          imageVector = Icons.Outlined.MoreVert,
          contentDescription = "Project actions for ${project.name}",
          tint = colors.textSecondary,
        )
      }
    }

    Column {
      Text(
        text = project.name,
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = project.framework.displayName,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      BuildCompatibilityPill(compatibility = project.buildCompatibility)
      Spacer(Modifier.height(6.dp))
      Text(
        text = formatRelativeTimestamp(project.updatedAtEpochMs),
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
