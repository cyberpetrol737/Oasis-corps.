package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.Project
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisNavDestination
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.projects.BuildCompatibilityPill
import com.example.ui.components.projects.ProjectIconBadge
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.state.AppShellUiState
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun DashboardScreen(
  shellState: AppShellUiState,
  projects: List<Project>,
  bottomContentPadding: Dp,
  onNavigateToDestination: (OasisNavDestination) -> Unit,
  onCreateProjectClick: () -> Unit,
  onOpenProject: (String) -> Unit,
  modifier: Modifier = Modifier,
  onOpenMcpMothership: () -> Unit = {},
  onOpenCreateTeams: () -> Unit = {},
  onOpenSkills: () -> Unit = {},
) {
  val colors = OasisTheme.colors
  val compact = shellState.settings.compactDensity
  val itemGap = if (compact) OasisSpacing.sm else OasisSpacing.md

  val recentActiveProjects =
    remember(projects) {
      projects
        .filter { !it.archived }
        .sortedByDescending { it.lastOpenedAtEpochMs ?: it.updatedAtEpochMs }
        .take(4)
    }

  LazyColumn(
    modifier =
      modifier
        .fillMaxSize()
        .padding(bottom = bottomContentPadding)
        .testTag("screen_dashboard"),
    contentPadding =
      PaddingValues(
        start = OasisSpacing.md,
        end = OasisSpacing.md,
        top = OasisSpacing.sm,
        bottom = OasisSpacing.lg,
      ),
    verticalArrangement = Arrangement.spacedBy(itemGap),
  ) {
    // A. Welcome & Project creation entry point
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.dashboard_welcome_title),
          style = MaterialTheme.typography.headlineSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = stringResource(R.string.dashboard_welcome_body),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.md))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onCreateProjectClick,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("dashboard_create_project_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Add,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.dashboard_create_project_cta),
              fontWeight = FontWeight.SemiBold,
            )
          }
          OasisButton(
            onClick = { onNavigateToDestination(OasisNavDestination.PROJECTS) },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("dashboard_open_projects_button"),
          ) {
            Text(stringResource(R.string.dashboard_browse_projects_cta))
          }
        }
      }
    }

    // B. Quick-access shortcuts (compact 2-column grid so Recent Projects stays visible above the fold)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisSectionHeading(title = stringResource(R.string.dashboard_quick_access))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          QuickAccessTile(
            icon = Icons.Outlined.Folder,
            title = stringResource(R.string.nav_projects),
            subtitle = stringResource(R.string.dashboard_quick_projects_desc),
            onClick = { onNavigateToDestination(OasisNavDestination.PROJECTS) },
            modifier = Modifier.weight(1f).testTag("quick_access_projects"),
          )
          QuickAccessTile(
            icon = Icons.Outlined.Hub,
            title = stringResource(R.string.nav_providers),
            subtitle = stringResource(R.string.dashboard_quick_providers_desc),
            onClick = { onNavigateToDestination(OasisNavDestination.PROVIDERS) },
            modifier = Modifier.weight(1f).testTag("quick_access_providers"),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          QuickAccessTile(
            icon = Icons.Outlined.Extension,
            title = stringResource(R.string.nav_mcp_mothership),
            subtitle = stringResource(R.string.dashboard_quick_mcp_desc),
            onClick = onOpenMcpMothership,
            modifier = Modifier.weight(1f).testTag("quick_access_mcp"),
          )
          QuickAccessTile(
            icon = Icons.Outlined.Groups,
            title = stringResource(R.string.nav_create_teams),
            subtitle = stringResource(R.string.dashboard_quick_teams_desc),
            onClick = onOpenCreateTeams,
            modifier = Modifier.weight(1f).testTag("quick_access_create_teams"),
          )
        }
        QuickAccessRow(
          icon = Icons.Outlined.AutoStories,
          title = stringResource(R.string.nav_skills),
          subtitle = stringResource(R.string.dashboard_quick_skills_desc),
          onClick = onOpenSkills,
          modifier = Modifier.testTag("quick_access_skills"),
        )
      }
    }

    // C. Recent projects (real persistent active projects)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisSectionHeading(
          title = stringResource(R.string.dashboard_recent_projects),
          action =
            if (recentActiveProjects.isNotEmpty()) {
              {
                Text(
                  text = stringResource(R.string.dashboard_view_all_projects),
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.textSecondary,
                  modifier =
                    Modifier
                      .clip(RoundedCornerShape(OasisRadii.pill))
                      .clickable(role = Role.Button) {
                        onNavigateToDestination(OasisNavDestination.PROJECTS)
                      }
                      .padding(horizontal = 10.dp, vertical = 6.dp)
                      .testTag("dashboard_view_all_projects"),
                )
              }
            } else null,
        )

        if (recentActiveProjects.isEmpty()) {
          OasisEmptyState(
            icon = Icons.Outlined.Folder,
            title = stringResource(R.string.dashboard_recent_empty_title),
            description = stringResource(R.string.dashboard_recent_empty_body),
            actionLabel = stringResource(R.string.dashboard_create_project_cta),
            onActionClick = onCreateProjectClick,
            actionTestTag = "dashboard_empty_create_project",
          )
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
            recentActiveProjects.forEach { project ->
              DashboardRecentProjectRow(
                project = project,
                onClick = { onOpenProject(project.id) },
                modifier = Modifier.testTag("dashboard_recent_project_${project.id}"),
              )
            }
          }
        }
      }
    }

    // E. Application information (authentic runtime facts only)
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.dashboard_app_info),
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        InfoKeyValueRow(
          label = stringResource(R.string.dashboard_info_version),
          value = shellState.versionInfo.versionName,
        )
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 8.dp))
        InfoKeyValueRow(
          label = stringResource(R.string.dashboard_info_theme),
          value = stringResource(shellState.settings.themeMode.labelRes),
        )
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 8.dp))
        InfoKeyValueRow(
          label = stringResource(R.string.dashboard_info_target),
          value = stringResource(R.string.dashboard_info_target_value),
        )
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 8.dp))
        InfoKeyValueRow(
          label = stringResource(R.string.dashboard_info_storage),
          value =
            if (shellState.readiness.storageReady) {
              stringResource(R.string.dashboard_info_storage_ready)
            } else {
              stringResource(R.string.dashboard_info_storage_fallback)
            },
        )
      }
    }
  }
}

@Composable
private fun DashboardRecentProjectRow(
  project: Project,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 64.dp)
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(
          indication = ripple(color = colors.textPrimary),
          interactionSource = null,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(horizontal = OasisSpacing.md, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    ProjectIconBadge(iconKey = project.iconKey, size = 38.dp)
    Spacer(Modifier.width(OasisSpacing.sm))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = project.name,
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text =
          "${project.framework.displayName} · ${formatRelativeTimestamp(project.lastOpenedAtEpochMs ?: project.updatedAtEpochMs)}",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(OasisSpacing.xs))
    BuildCompatibilityPill(compatibility = project.buildCompatibility)
  }
}

@Composable
private fun QuickAccessTile(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Row(
    modifier =
      modifier
        .defaultMinSize(minHeight = 52.dp)
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(
          indication = ripple(color = colors.textPrimary),
          interactionSource = null,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(horizontal = OasisSpacing.sm, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier =
        Modifier
          .size(32.dp)
          .clip(CircleShape)
          .background(colors.surfaceInteractive)
          .border(1.dp, colors.borderSubtle, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.textPrimary,
        modifier = Modifier.size(16.dp),
      )
    }
    Spacer(Modifier.width(OasisSpacing.xs))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun QuickAccessRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 52.dp)
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(
          indication = ripple(color = colors.textPrimary),
          interactionSource = null,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(horizontal = OasisSpacing.md, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier =
        Modifier
          .size(34.dp)
          .clip(CircleShape)
          .background(colors.surfaceInteractive)
          .border(1.dp, colors.borderSubtle, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.textPrimary,
        modifier = Modifier.size(17.dp),
      )
    }
    Spacer(Modifier.width(OasisSpacing.sm))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
      contentDescription = null,
      tint = colors.textMuted,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
internal fun InfoKeyValueRow(label: String, value: String) {
  val colors = OasisTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = colors.textPrimary,
    )
  }
}
