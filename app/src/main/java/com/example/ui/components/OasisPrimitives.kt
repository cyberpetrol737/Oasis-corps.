package com.example.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.OasisMotion
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

enum class OasisButtonStyle {
  Primary,
  Secondary,
  Destructive,
}

@Composable
fun OasisButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  style: OasisButtonStyle = OasisButtonStyle.Secondary,
  enabled: Boolean = true,
  cornerRadius: Dp = OasisRadii.pill,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
  content: @Composable RowScope.() -> Unit,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by
    animateFloatAsState(
      targetValue =
        if (isPressed && enabled && !reducedMotion) OasisMotion.PressScale else 1f,
      animationSpec =
        if (isPressed) OasisMotion.bouncySpring() else OasisMotion.settleSpring(),
      label = "oasis_button_scale",
    )

  val alpha by
    animateFloatAsState(
      targetValue =
        when {
          !enabled -> 0.42f
          isPressed -> OasisMotion.PressAlpha
          else -> 1f
        },
      animationSpec = tween(OasisMotion.FastDurationMs),
      label = "oasis_button_alpha",
    )

  val shape = RoundedCornerShape(cornerRadius)
  val backgroundBrush: Brush =
    when (style) {
      OasisButtonStyle.Primary -> SolidColor(colors.buttonPrimaryBg)
      OasisButtonStyle.Secondary -> colors.secondaryButtonBrush
      OasisButtonStyle.Destructive -> SolidColor(colors.buttonDestructiveBg)
    }

  val contentColor =
    when (style) {
      OasisButtonStyle.Primary -> colors.buttonPrimaryText
      OasisButtonStyle.Secondary -> colors.buttonSecondaryText
      OasisButtonStyle.Destructive -> colors.buttonDestructiveText
    }

  val border =
    when (style) {
      OasisButtonStyle.Primary -> null
      OasisButtonStyle.Secondary -> BorderStroke(1.dp, colors.borderSubtle)
      OasisButtonStyle.Destructive -> BorderStroke(1.dp, colors.buttonDestructiveBorder)
    }

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
          this.alpha = alpha
        }
        .clip(shape)
        .background(brush = backgroundBrush, shape = shape)
        .then(if (border != null) Modifier.border(border, shape) else Modifier)
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = contentColor),
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(contentPadding),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalTextStyle provides MaterialTheme.typography.labelLarge,
      ) {
        content()
      }
    }
  }
}

@Composable
fun OasisIconButton(
  onClick: () -> Unit,
  icon: ImageVector,
  contentDescription: String,
  modifier: Modifier = Modifier,
  highlighted: Boolean = false,
  enabled: Boolean = true,
  size: Dp = 48.dp,
  tint: Color? = null,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by
    animateFloatAsState(
      targetValue =
        if (isPressed && enabled && !reducedMotion) OasisMotion.IconPressScale else 1f,
      animationSpec = OasisMotion.bouncySpring(),
      label = "oasis_icon_scale",
    )

  val backgroundBrush =
    if (highlighted) SolidColor(colors.buttonPrimaryBg) else colors.secondaryButtonBrush
  val resolvedTint =
    tint
      ?: when {
        !enabled -> colors.textMuted
        highlighted -> colors.buttonPrimaryText
        else -> colors.textPrimary
      }

  Box(
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .size(size)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
          alpha = if (enabled) 1f else 0.45f
        }
        .clip(CircleShape)
        .background(brush = backgroundBrush, shape = CircleShape)
        .then(
          if (!highlighted) Modifier.border(1.dp, colors.borderSubtle, CircleShape)
          else Modifier
        )
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(bounded = true, color = resolvedTint),
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = resolvedTint,
      modifier = Modifier.size(20.dp),
    )
  }
}

@Composable
fun OasisSurfacePanel(
  modifier: Modifier = Modifier,
  cornerRadius: Dp = OasisRadii.lg,
  contentPadding: PaddingValues = PaddingValues(OasisSpacing.md),
  borderColor: Color = OasisTheme.colors.borderSubtle,
  content: @Composable ColumnScope.() -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(cornerRadius)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(brush = colors.panelBrush, shape = shape)
        .border(1.dp, borderColor, shape)
        .padding(contentPadding),
    content = content,
  )
}

@Composable
fun OasisSectionHeading(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  action: (@Composable () -> Unit)? = null,
) {
  val colors = OasisTheme.colors
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = colors.textPrimary,
      )
      if (!subtitle.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }
    if (action != null) {
      Spacer(Modifier.width(OasisSpacing.sm))
      action()
    }
  }
}

@Composable
fun OasisPillChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
  enabled: Boolean = true,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by
    animateFloatAsState(
      targetValue =
        if (isPressed && enabled && !reducedMotion) OasisMotion.PressScale else 1f,
      animationSpec = OasisMotion.bouncySpring(),
      label = "oasis_chip_scale",
    )

  val bgColor by
    animateColorAsState(
      targetValue = if (selected) colors.chipSelectedBg else colors.chipUnselectedBg,
      animationSpec = tween(OasisMotion.FastDurationMs),
      label = "oasis_chip_bg",
    )
  val textColor by
    animateColorAsState(
      targetValue = if (selected) colors.chipSelectedText else colors.chipUnselectedText,
      animationSpec = tween(OasisMotion.FastDurationMs),
      label = "oasis_chip_text",
    )

  val shape = RoundedCornerShape(OasisRadii.pill)

  Row(
    modifier =
      modifier
        .defaultMinSize(minHeight = 44.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
          alpha = if (enabled) 1f else 0.45f
        }
        .clip(shape)
        .background(bgColor, shape)
        .then(
          if (!selected) Modifier.border(1.dp, colors.borderSubtle, shape) else Modifier
        )
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = textColor),
          enabled = enabled,
          role = Role.Tab,
          onClick = onClick,
        )
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        tint = textColor,
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
    }
    Text(
      text = label,
      color = textColor,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

enum class OasisNavDestination(
  val route: String,
  val routeTag: String,
  @param:StringRes val labelRes: Int,
  @param:StringRes val shortLabelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  DASHBOARD(
    route = "dashboard",
    routeTag = "nav_dashboard",
    labelRes = R.string.nav_dashboard,
    shortLabelRes = R.string.nav_dashboard,
    selectedIcon = Icons.Rounded.Dashboard,
    unselectedIcon = Icons.Outlined.Dashboard,
  ),
  PROJECTS(
    route = "projects",
    routeTag = "nav_projects",
    labelRes = R.string.nav_projects,
    shortLabelRes = R.string.nav_projects,
    selectedIcon = Icons.Rounded.Folder,
    unselectedIcon = Icons.Outlined.Folder,
  ),
  PROVIDERS(
    route = "providers",
    routeTag = "nav_providers",
    labelRes = R.string.nav_providers,
    shortLabelRes = R.string.nav_providers,
    selectedIcon = Icons.Rounded.Hub,
    unselectedIcon = Icons.Outlined.Hub,
  ),
  SETTINGS(
    route = "settings",
    routeTag = "nav_settings",
    labelRes = R.string.nav_settings,
    shortLabelRes = R.string.nav_settings,
    selectedIcon = Icons.Rounded.Settings,
    unselectedIcon = Icons.Outlined.Settings,
  );

  companion object {
    fun fromRoute(route: String?): OasisNavDestination? =
      entries.firstOrNull { it.route == route }
  }
}

@Composable
fun OasisNavItem(
  destination: OasisNavDestination,
  selected: Boolean,
  onClick: () -> Unit,
  expanded: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val label = stringResource(destination.labelRes)
  val shortLabel = stringResource(destination.shortLabelRes)
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by
    animateFloatAsState(
      targetValue = if (isPressed && !reducedMotion) OasisMotion.PressScale else 1f,
      animationSpec = OasisMotion.bouncySpring(),
      label = "nav_item_scale",
    )

  val itemShape = RoundedCornerShape(OasisRadii.pill)
  val pillBg by
    animateColorAsState(
      targetValue = if (selected) colors.navActivePill else Color.Transparent,
      animationSpec = tween(OasisMotion.StandardDurationMs),
      label = "nav_pill_bg",
    )
  val tint by
    animateColorAsState(
      targetValue = if (selected) colors.textPrimary else colors.textSecondary,
      animationSpec = tween(OasisMotion.StandardDurationMs),
      label = "nav_tint",
    )

  Row(
    modifier =
      modifier
        .testTag(destination.routeTag)
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .clip(itemShape)
        .background(pillBg, itemShape)
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = colors.textPrimary),
          role = Role.Tab,
          onClick = onClick,
        )
        .padding(
          horizontal = if (expanded || selected) 14.dp else 12.dp,
          vertical = 10.dp,
        ),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
  ) {
    Icon(
      imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
      contentDescription = label,
      tint = tint,
      modifier = Modifier.size(20.dp),
    )
    if (expanded) {
      Spacer(Modifier.width(12.dp))
      Text(
        text = label,
        color = tint,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    } else if (selected) {
      Spacer(Modifier.width(6.dp))
      Text(
        text = shortLabel,
        color = tint,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun OasisFloatingNavBar(
  selectedDestination: OasisNavDestination?,
  onSelectDestination: (OasisNavDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.pill)

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = shape,
      color = Color.Transparent,
      shadowElevation = 8.dp,
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(shape)
          .background(brush = colors.navBarBrush, shape = shape)
          .border(1.dp, colors.borderStrong, shape),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OasisNavDestination.entries.forEach { destination ->
          OasisNavItem(
            destination = destination,
            selected = destination == selectedDestination,
            onClick = { onSelectDestination(destination) },
            expanded = false,
          )
        }
      }
    }
  }
}

@Composable
fun OasisSideNavigationRail(
  selectedDestination: OasisNavDestination?,
  onSelectDestination: (OasisNavDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  Column(
    modifier =
      modifier
        .width(228.dp)
        .fillMaxHeight()
        .background(colors.surfacePrimary)
        .border(width = 1.dp, color = colors.divider)
        .statusBarsPadding()
        .navigationBarsPadding()
        .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.md),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    Column(modifier = Modifier.padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs)) {
      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.titleLarge,
        color = colors.textPrimary,
      )
      Text(
        text = stringResource(R.string.dashboard_info_target_value),
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    OasisNavDestination.entries.forEach { destination ->
      OasisNavItem(
        destination = destination,
        selected = destination == selectedDestination,
        onClick = { onSelectDestination(destination) },
        expanded = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}
