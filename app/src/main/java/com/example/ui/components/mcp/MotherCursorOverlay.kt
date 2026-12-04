package com.example.ui.components.mcp

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.mcp.McpSecurityValidator
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.mcp.mother.MotherWebBridge
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorShape
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisTextField
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import kotlin.math.roundToInt

/**
 * Overlay wrapping an active interactive viewport (Workspace, Live Preview, or Controlled Browser)
 * to draw independent, contrast-safe, collision-aware AI pointers with real trajectory updates.
 */
@Composable
fun MotherCursorOverlay(
  cursors: List<MotherCursorState>,
  modifier: Modifier = Modifier,
  activeEnvironmentFilter: MotherEnvironmentType? = null,
  onPauseAgent: (String) -> Unit = {},
  onRemoveAgent: (String) -> Unit = {},
  content: @Composable () -> Unit,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val density = LocalDensity.current
  var containerSize by remember { mutableStateOf(IntSize.Zero) }
  var inspectedAgentId by remember { mutableStateOf<String?>(null) }

  val visibleCursors =
    remember(cursors, activeEnvironmentFilter) {
      if (activeEnvironmentFilter == null) cursors
      else cursors.filter { it.environment == activeEnvironmentFilter }
    }

  Box(
    modifier =
      modifier.onSizeChanged { size ->
        containerSize = size
      },
  ) {
    content()

    if (visibleCursors.isNotEmpty() && containerSize.width > 0 && containerSize.height > 0) {
      val cw = containerSize.width.toFloat()
      val ch = containerSize.height.toFloat()

      // Trajectory dots behind pointers (for active MOVING/DRAGGING agents)
      if (!reducedMotion) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          visibleCursors.forEach { cursor ->
            if (cursor.trajectoryWaypoints.isNotEmpty() &&
              (cursor.activityState == MotherActivityState.MOVING ||
                cursor.activityState == MotherActivityState.DRAGGING)
            ) {
              val agentColor = Color(cursor.identity.contrastAdjustedColorArgb)
              val scaleX = cw / cursor.viewportWidth.coerceAtLeast(1f)
              val scaleY = ch / cursor.viewportHeight.coerceAtLeast(1f)
              cursor.trajectoryWaypoints.forEachIndexed { idx, pt ->
                val alpha = ((idx + 1).toFloat() / cursor.trajectoryWaypoints.size.toFloat()) * 0.45f
                drawCircle(
                  color = agentColor.copy(alpha = alpha),
                  radius = with(density) { 3.dp.toPx() },
                  center = Offset(
                    (pt.x * scaleX).coerceIn(0f, cw),
                    (pt.y * scaleY).coerceIn(0f, ch),
                  ),
                )
              }
            }
          }
        }
      }

      visibleCursors.forEach { cursor ->
        val scaleX = cw / cursor.viewportWidth.coerceAtLeast(1f)
        val scaleY = ch / cursor.viewportHeight.coerceAtLeast(1f)
        val rawX = (cursor.x * scaleX).coerceIn(4f, (cw - 24f).coerceAtLeast(4f))
        val rawY = (cursor.y * scaleY).coerceIn(4f, (ch - 24f).coerceAtLeast(4f))

        val animatedX by animateFloatAsState(
          targetValue = rawX,
          animationSpec = spring(stiffness = 650f, dampingRatio = 0.85f),
          label = "mother_cursor_x_${cursor.agentId}",
        )
        val animatedY by animateFloatAsState(
          targetValue = rawY,
          animationSpec = spring(stiffness = 650f, dampingRatio = 0.85f),
          label = "mother_cursor_y_${cursor.agentId}",
        )

        val drawX = if (reducedMotion) rawX else animatedX
        val drawY = if (reducedMotion) rawY else animatedY
        val pointerColor = Color(cursor.identity.contrastAdjustedColorArgb)
        val strokeColor = if (pointerColor.luminance() > 0.55f) Color(0xFF0A0A0D) else Color(0xFFFFFFFF)
        val labelFill = if (colors.isLight) Color(0xF2FFFFFF) else Color(0xEB15151A)
        val stateBadgeColor =
          when (cursor.activityState) {
            MotherActivityState.ERROR, MotherActivityState.DISCONNECTED -> colors.statusError
            MotherActivityState.AWAITING_APPROVAL, MotherActivityState.PAUSED -> colors.statusWarning
            MotherActivityState.CLICKING, MotherActivityState.DRAGGING -> pointerColor
            else -> colors.statusSuccess
          }

        Box(
          modifier =
            Modifier
              .offset {
                IntOffset(
                  x = drawX.roundToInt(),
                  y = drawY.roundToInt(),
                )
              }
              .semantics {
                contentDescription =
                  "AI Pointer ${cursor.identity.fullPointerLabel}, state ${cursor.activityState.label}"
              }
              .testTag("mother_cursor_${cursor.agentId}"),
        ) {
          Column(
            modifier =
              Modifier
                .clickable {
                  inspectedAgentId =
                    if (inspectedAgentId == cursor.agentId) null else cursor.agentId
                },
          ) {
            // Pointer shape + click pulse ring
            Box(contentAlignment = Alignment.TopStart) {
              Canvas(modifier = Modifier.size(28.dp)) {
                val w = size.width
                val h = size.height
                if (cursor.activityState == MotherActivityState.CLICKING) {
                  drawCircle(
                    color = pointerColor.copy(alpha = 0.35f),
                    radius = w * 0.45f,
                    center = Offset(w * 0.25f, h * 0.25f),
                  )
                }
                when (cursor.identity.accessibleShape) {
                  MotherCursorShape.ARROW -> {
                    val arrow =
                      Path().apply {
                        moveTo(2f, 2f)
                        lineTo(w * 0.78f, h * 0.46f)
                        lineTo(w * 0.44f, h * 0.54f)
                        lineTo(w * 0.62f, h * 0.88f)
                        lineTo(w * 0.48f, h * 0.94f)
                        lineTo(w * 0.30f, h * 0.60f)
                        lineTo(w * 0.14f, h * 0.80f)
                        close()
                      }
                    drawPath(arrow, color = pointerColor)
                    drawPath(arrow, color = strokeColor, style = Stroke(width = 2.2f))
                  }
                  MotherCursorShape.DIAMOND -> {
                    val diamond =
                      Path().apply {
                        moveTo(w * 0.5f, 2f)
                        lineTo(w - 2f, h * 0.5f)
                        lineTo(w * 0.5f, h - 2f)
                        lineTo(2f, h * 0.5f)
                        close()
                      }
                    drawPath(diamond, color = pointerColor)
                    drawPath(diamond, color = strokeColor, style = Stroke(width = 2.2f))
                  }
                  MotherCursorShape.HEXAGON -> {
                    val hex =
                      Path().apply {
                        moveTo(w * 0.5f, 2f)
                        lineTo(w - 3f, h * 0.28f)
                        lineTo(w - 3f, h * 0.72f)
                        lineTo(w * 0.5f, h - 2f)
                        lineTo(3f, h * 0.72f)
                        lineTo(3f, h * 0.28f)
                        close()
                      }
                    drawPath(hex, color = pointerColor)
                    drawPath(hex, color = strokeColor, style = Stroke(width = 2.2f))
                  }
                  MotherCursorShape.CIRCLE_RING -> {
                    drawCircle(color = pointerColor, radius = w * 0.36f, style = Stroke(width = 4f))
                    drawCircle(color = strokeColor, radius = w * 0.14f)
                  }
                  MotherCursorShape.CROSSHAIR -> {
                    drawLine(
                      color = pointerColor,
                      start = Offset(w * 0.5f, 2f),
                      end = Offset(w * 0.5f, h - 2f),
                      strokeWidth = 3f,
                    )
                    drawLine(
                      color = pointerColor,
                      start = Offset(2f, h * 0.5f),
                      end = Offset(w - 2f, h * 0.5f),
                      strokeWidth = 3f,
                    )
                    drawCircle(color = strokeColor, radius = w * 0.22f, style = Stroke(width = 2f))
                  }
                }
              }
            }

            // Collision-offset Floating Label Pill: DisplayName — ModelName — ProviderName
            val labelXOffsetDp = (cursor.labelOffsetX * 0.35f).dp
            val labelYOffsetDp = (cursor.labelOffsetY * 0.35f).dp
            Row(
              modifier =
                Modifier
                  .offset(x = 14.dp + labelXOffsetDp, y = (-2).dp + labelYOffsetDp)
                  .clip(RoundedCornerShape(OasisRadii.pill))
                  .background(labelFill)
                  .border(1.5.dp, pointerColor, RoundedCornerShape(OasisRadii.pill))
                  .padding(horizontal = 8.dp, vertical = 4.dp)
                  .testTag("mother_cursor_label_${cursor.agentId}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Box(
                modifier =
                  Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(stateBadgeColor),
              )
              Text(
                text = "${cursor.identity.accessibleShape.badgeSymbol} ${cursor.identity.fullPointerLabel}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = cursor.activityState.label,
                style = MaterialTheme.typography.labelSmall,
                color = stateBadgeColor,
                maxLines = 1,
              )
            }

            // Optional inline inspect/stop popup when tapped
            if (inspectedAgentId == cursor.agentId) {
              Column(
                modifier =
                  Modifier
                    .offset(x = 14.dp, y = 4.dp)
                    .clip(RoundedCornerShape(OasisRadii.md))
                    .background(colors.surfaceElevated)
                    .border(1.dp, pointerColor, RoundedCornerShape(OasisRadii.md))
                    .padding(8.dp)
                    .testTag("mother_cursor_inspect_${cursor.agentId}"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text = cursor.lastActionSummary.ifBlank { cursor.activityState.label },
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  OasisButton(
                    onClick = {
                      onPauseAgent(cursor.agentId)
                      inspectedAgentId = null
                    },
                    style = OasisButtonStyle.Secondary,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                  ) {
                    Text("Pause", style = MaterialTheme.typography.labelSmall)
                  }
                  OasisButton(
                    onClick = {
                      onRemoveAgent(cursor.agentId)
                      inspectedAgentId = null
                    },
                    style = OasisButtonStyle.Destructive,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                  ) {
                    Text("Stop", style = MaterialTheme.typography.labelSmall)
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

/**
 * Unobtrusive but unmistakable live status bar shown whenever Mother AI interaction is
 * active, paused with recovery notice, or displaying visible AI cursors.
 */
@Composable
fun MotherActiveSessionBanner(
  session: MotherSession,
  cursors: List<MotherCursorState>,
  activeTargetSummary: String,
  onPauseSession: () -> Unit,
  onResumeSession: () -> Unit,
  onStopAll: () -> Unit,
  onOpenMotherDashboard: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val isVisible =
    session.status == MotherSessionStatus.ACTIVE ||
      session.status == MotherSessionStatus.PAUSED ||
      cursors.isNotEmpty() ||
      !session.recoveryNotice.isNullOrBlank()
  if (!isVisible) return

  val isPaused = session.status == MotherSessionStatus.PAUSED
  val accentColor =
    when {
      isPaused -> colors.statusWarning
      session.status == MotherSessionStatus.ERROR -> colors.statusError
      else -> colors.statusSuccess
    }
  val bannerBg =
    when {
      isPaused -> colors.statusWarningSurface
      session.status == MotherSessionStatus.ERROR -> colors.statusErrorSurface
      else -> colors.surfaceElevated
    }

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = OasisSpacing.md, vertical = 4.dp)
        .clip(RoundedCornerShape(OasisRadii.md))
        .background(bannerBg)
        .border(1.dp, accentColor, RoundedCornerShape(OasisRadii.md))
        .clickable { onOpenMotherDashboard() }
        .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
        .testTag("mother_active_session_banner"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      modifier = Modifier.weight(1f).padding(end = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Icon(
        imageVector = if (isPaused) Icons.Outlined.WarningAmber else Icons.Outlined.TouchApp,
        contentDescription = "Mother AI status",
        tint = accentColor,
        modifier = Modifier.size(18.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text =
            when {
              isPaused -> "Mother AI Paused · ${session.activeEnvironment.displayName}"
              else -> "Mother AI Active · ${session.activeEnvironment.displayName} (${cursors.size} pointer)"
            },
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = session.recoveryNotice ?: activeTargetSummary,
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
      OasisIconButton(
        onClick = if (isPaused) onResumeSession else onPauseSession,
        icon = if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
        contentDescription = if (isPaused) "Resume Mother AI" else "Pause Mother AI",
        modifier = Modifier.testTag("mother_banner_pause_resume"),
      )
      OasisIconButton(
        onClick = onStopAll,
        icon = Icons.Outlined.StopCircle,
        contentDescription = "Emergency stop all Mother interactions",
        tint = colors.statusError,
        modifier = Modifier.testTag("mother_banner_stop_all"),
      )
    }
  }
}

/**
 * Isolated, policy-hardened in-app Browser modal for MCP Mother (`CONTROLLED_BROWSER`),
 * wrapped in [MotherCursorOverlay] with real DOM inspection/click/drag/scroll dispatch.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MotherControlledBrowserSheet(
  browserState: MotherBrowserState,
  cursors: List<MotherCursorState>,
  webBridge: MotherWebBridge,
  onNavigateUrl: (String) -> Unit,
  onPauseAll: () -> Unit,
  onStopAll: () -> Unit,
  onClose: () -> Unit,
) {
  if (!browserState.isOpen) return
  val colors = OasisTheme.colors
  var urlDraft by remember(browserState.currentUrl) { mutableStateOf(browserState.currentUrl) }
  val webViewSupported = remember {
    runCatching {
      Class.forName("android.webkit.WebView")
      true
    }.getOrDefault(false)
  }

  DisposableEffect(webBridge) {
    onDispose {
      webBridge.detachWebView(MotherEnvironmentType.CONTROLLED_BROWSER, MotherInteractionManager.BROWSER_KEY)
    }
  }

  Dialog(
    onDismissRequest = onClose,
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
      ),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .background(colors.canvas)
          .systemBarsPadding()
          .padding(OasisSpacing.sm)
          .testTag("mother_controlled_browser_sheet"),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      // Browser top bar + Pause / Stop All
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(OasisRadii.md))
            .padding(horizontal = OasisSpacing.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        Icon(
          imageVector = Icons.Outlined.Language,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = browserState.title.ifBlank { "Mother Controlled Browser" },
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          SmallMetaBadge(label = "Isolated Cookie/File Sandbox", highlighted = true)
        }
        OasisIconButton(
          onClick = onPauseAll,
          icon = Icons.Outlined.Pause,
          contentDescription = "Pause Mother browser control",
          modifier = Modifier.testTag("mother_browser_pause"),
        )
        OasisIconButton(
          onClick = onStopAll,
          icon = Icons.Outlined.StopCircle,
          contentDescription = "Stop all Mother actions",
          tint = colors.statusError,
          modifier = Modifier.testTag("mother_browser_stop"),
        )
        OasisIconButton(
          onClick = onClose,
          icon = Icons.Outlined.Close,
          contentDescription = "Close Controlled Browser",
          modifier = Modifier.testTag("mother_browser_close"),
        )
      }

      // Scoped URL bar
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = urlDraft,
          onValueChange = { urlDraft = it },
          label = "HTTPS / Localhost URL",
          placeholder = "https://example.org",
          singleLine = true,
          modifier = Modifier.weight(1f),
          inputTestTag = "mother_browser_url_input",
        )
        OasisButton(
          onClick = { onNavigateUrl(urlDraft) },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_browser_go"),
        ) {
          Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Go")
        }
      }

      browserState.lastBlockedReason?.let { blocked ->
        Text(
          text = blocked,
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusError,
          modifier = Modifier.testTag("mother_browser_blocked_warning"),
        )
      }

      if (browserState.isLoading) {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth(),
          color = colors.textPrimary,
          trackColor = colors.borderSubtle,
        )
      }

      MotherCursorOverlay(
        cursors = cursors,
        activeEnvironmentFilter = MotherEnvironmentType.CONTROLLED_BROWSER,
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        if (webViewSupported) {
          AndroidView(
            modifier =
              Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(OasisRadii.md))
                .border(1.dp, colors.borderStrong, RoundedCornerShape(OasisRadii.md))
                .testTag("mother_controlled_browser_webview"),
            factory = { ctx ->
              WebView(ctx).apply {
                settings.apply {
                  javaScriptEnabled = true
                  domStorageEnabled = true
                  allowFileAccess = false
                  allowContentAccess = false
                  @Suppress("DEPRECATION")
                  allowFileAccessFromFileURLs = false
                  @Suppress("DEPRECATION")
                  allowUniversalAccessFromFileURLs = false
                  mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                  setSupportMultipleWindows(false)
                }
                webViewClient =
                  object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                      view: WebView?,
                      request: WebResourceRequest?,
                    ): Boolean {
                      val raw = request?.url?.toString().orEmpty()
                      val validation =
                        McpSecurityValidator.validateRemoteEndpoint(
                          rawUrl = raw,
                          allowInsecureHttp = false,
                          allowGlobalLocalDevHttp = true,
                        )
                      if (!validation.isValid) {
                        webBridge.updateBrowserState {
                          it.copy(
                            lastBlockedReason = validation.errorMessage ?: "Blocked unsafe URL navigation.",
                            isLoading = false,
                          )
                        }
                        return true
                      }
                      return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                      webBridge.updateBrowserState {
                        it.copy(
                          currentUrl = url ?: it.currentUrl,
                          isLoading = true,
                          lastBlockedReason = null,
                        )
                      }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                      webBridge.updateBrowserState {
                        it.copy(
                          currentUrl = url ?: it.currentUrl,
                          title = view?.title.orEmpty().ifBlank { "Controlled Page" },
                          isLoading = false,
                        )
                      }
                    }
                  }
                webBridge.attachWebView(
                  MotherEnvironmentType.CONTROLLED_BROWSER,
                  MotherInteractionManager.BROWSER_KEY,
                  this,
                )
                loadUrl(browserState.currentUrl)
              }
            },
            update = { webView ->
              if (webView.url != browserState.currentUrl && browserState.currentUrl.isNotBlank()) {
                val valid =
                  McpSecurityValidator.validateRemoteEndpoint(
                    rawUrl = browserState.currentUrl,
                    allowInsecureHttp = false,
                    allowGlobalLocalDevHttp = true,
                  )
                if (valid.isValid) {
                  webView.loadUrl(valid.normalizedUrl)
                }
              }
            },
          )
        } else {
          Column(
            modifier =
              Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(OasisRadii.md))
                .background(colors.codeSurface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
                .padding(OasisSpacing.md),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = "Controlled Browser WebView Engine",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = browserState.currentUrl,
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
            )
          }
        }
      }
    }
  }
}
