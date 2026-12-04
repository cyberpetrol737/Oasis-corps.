package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

enum class OasisToastTone {
  INFO,
  SUCCESS,
  ERROR,
}

data class OasisToastMessage(
  val id: Long,
  val message: String,
  val tone: OasisToastTone = OasisToastTone.INFO,
)

@Composable
fun OasisToastHost(
  toast: OasisToastMessage?,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors

  AnimatedVisibility(
    visible = toast != null,
    enter = fadeIn() + slideInVertically { -it / 2 },
    exit = fadeOut() + slideOutVertically { -it / 2 },
    modifier = modifier,
  ) {
    if (toast != null) {
      val (icon, tint) =
        when (toast.tone) {
          OasisToastTone.INFO -> Icons.Outlined.Info to colors.textPrimary
          OasisToastTone.SUCCESS -> Icons.Outlined.CheckCircle to colors.statusSuccess
          OasisToastTone.ERROR -> Icons.Outlined.ErrorOutline to colors.statusError
        }

      val shape = RoundedCornerShape(OasisRadii.pill)
      Row(
        modifier =
          Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .testTag("oasis_toast_banner")
            .clip(shape)
            .background(colors.surfaceElevated, shape)
            .border(1.dp, colors.borderStrong, shape)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = tint,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
          text = toast.message,
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textPrimary,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.action_dismiss),
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }
  }
}

@Composable
fun OasisModalDialog(
  onDismissRequest: () -> Unit,
  title: String,
  modifier: Modifier = Modifier,
  footer: (@Composable ColumnScope.() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.xl)
  Dialog(
    onDismissRequest = onDismissRequest,
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
      ),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .imePadding()
          .padding(horizontal = OasisSpacing.lg, vertical = OasisSpacing.md),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier =
          modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .heightIn(max = 780.dp)
            .clip(shape)
            .background(colors.surfaceElevated, shape)
            .border(1.dp, colors.borderStrong, shape)
            .padding(OasisSpacing.lg),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .weight(1f, fill = false)
              .verticalScroll(rememberScrollState()),
        ) {
          content()
        }
        if (footer != null) {
          Spacer(Modifier.height(OasisSpacing.md))
          footer()
        }
      }
    }
  }
}

@Composable
fun OasisConfirmationDialog(
  title: String,
  message: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  cancelLabel: String = stringResource(R.string.action_cancel),
  destructive: Boolean = false,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = title,
    modifier = Modifier.testTag("oasis_confirmation_dialog"),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.lg))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(
        onClick = onDismiss,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("confirm_dialog_cancel"),
      ) {
        Text(cancelLabel)
      }
      OasisButton(
        onClick = onConfirm,
        style = if (destructive) OasisButtonStyle.Destructive else OasisButtonStyle.Primary,
        modifier = Modifier.testTag("confirm_dialog_accept"),
      ) {
        Text(confirmLabel, fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
fun OasisLoadingIndicator(
  modifier: Modifier = Modifier,
  message: String? = null,
) {
  val colors = OasisTheme.colors
  Column(
    modifier = modifier.padding(OasisSpacing.lg),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    CircularProgressIndicator(
      color = colors.textPrimary,
      trackColor = colors.borderSubtle,
      strokeWidth = 2.5.dp,
      modifier = Modifier.size(28.dp),
    )
    if (!message.isNullOrBlank()) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    }
  }
}

@Composable
fun OasisEmptyState(
  icon: ImageVector,
  title: String,
  description: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onActionClick: (() -> Unit)? = null,
  actionTestTag: String? = null,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(horizontal = OasisSpacing.lg, vertical = OasisSpacing.xl),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier =
          Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(colors.surfaceInteractive)
            .border(1.dp, colors.borderSubtle, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(24.dp),
        )
      }
      Spacer(Modifier.height(OasisSpacing.md))
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = colors.textPrimary,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(6.dp))
      Text(
        text = description,
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
        textAlign = TextAlign.Center,
      )
      if (!actionLabel.isNullOrBlank() && onActionClick != null) {
        Spacer(Modifier.height(OasisSpacing.md))
        OasisButton(
          onClick = onActionClick,
          style = OasisButtonStyle.Primary,
          modifier = if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier,
        ) {
          Text(actionLabel, fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}
