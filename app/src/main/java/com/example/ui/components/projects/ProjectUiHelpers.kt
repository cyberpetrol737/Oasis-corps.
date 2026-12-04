package com.example.ui.components.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.model.BuildCompatibility
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProjectIconOption(val key: String, val label: String, val icon: ImageVector)

val OasisProjectIconOptions =
  listOf(
    ProjectIconOption("android", "Android", Icons.Outlined.Android),
    ProjectIconOption("web", "Web App", Icons.Outlined.Language),
    ProjectIconOption("globe", "Website", Icons.Outlined.Public),
    ProjectIconOption("gamepad", "Game", Icons.Outlined.SportsEsports),
    ProjectIconOption("terminal", "Script", Icons.Outlined.Terminal),
    ProjectIconOption("memory", "Native", Icons.Outlined.Memory),
    ProjectIconOption("code", "Code", Icons.Outlined.Code),
    ProjectIconOption("folder", "Blank", Icons.Outlined.Folder),
  )

fun resolveProjectIcon(iconKey: String): ImageVector =
  OasisProjectIconOptions.firstOrNull { it.key == iconKey }?.icon ?: Icons.Outlined.Folder

@Composable
fun ProjectIconBadge(
  iconKey: String,
  modifier: Modifier = Modifier,
  size: Dp = 42.dp,
) {
  val colors = OasisTheme.colors
  Box(
    modifier =
      modifier
        .size(size)
        .clip(CircleShape)
        .background(colors.surfaceInteractive)
        .border(1.dp, colors.borderSubtle, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = resolveProjectIcon(iconKey),
      contentDescription = null,
      tint = colors.textPrimary,
      modifier = Modifier.size(size * 0.48f),
    )
  }
}

@Composable
fun BuildCompatibilityPill(
  compatibility: BuildCompatibility,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val (bg, fg) =
    when (compatibility) {
      BuildCompatibility.NATIVE_ANDROID_APK -> colors.statusSuccessSurface to colors.statusSuccess
      BuildCompatibility.WEB_WRAPPER_CANDIDATE -> colors.statusWarningSurface to colors.statusWarning
      BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN ->
        colors.surfaceInteractive to colors.textSecondary
    }
  val shape = RoundedCornerShape(OasisRadii.pill)
  Box(
    modifier =
      modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = 10.dp, vertical = 4.dp),
  ) {
    Text(
      text = compatibility.badgeLabel,
      style = MaterialTheme.typography.labelSmall,
      color = fg,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

fun formatRelativeTimestamp(epochMs: Long): String {
  val diff = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
  val minutes = diff / 60_000L
  val hours = diff / 3_600_000L
  val days = diff / 86_400_000L
  return when {
    minutes < 1 -> "Just now"
    minutes < 60 -> "${minutes}m ago"
    hours < 24 -> "${hours}h ago"
    days < 7 -> "${days}d ago"
    else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(epochMs))
  }
}

fun formatExactDateTime(epochMs: Long): String =
  SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()).format(Date(epochMs))

fun formatByteSize(bytes: Long): String =
  when {
    bytes < 1024L -> "${bytes} B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
  }
