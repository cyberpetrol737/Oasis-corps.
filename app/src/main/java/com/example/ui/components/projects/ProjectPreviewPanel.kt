package com.example.ui.components.projects

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.mcp.mother.MotherWebBridge
import com.example.domain.model.DependencyInspectionReport
import com.example.domain.model.DependencyInstallState
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.PreviewViewportPreset
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import com.example.ui.components.mcp.MotherCursorOverlay
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisLoadingIndicator
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private class OasisPreviewJsBridge(
  private val onEvent: (String, String, String, Int) -> Unit,
) {
  @JavascriptInterface
  fun onDiagnostic(level: String, message: String, file: String, line: Int) {
    onEvent(level, message, file, line)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectPreviewPanel(
  project: Project,
  files: List<ProjectFile>,
  selectedFile: ProjectFile?,
  unsavedContentOverride: Pair<String, String>?,
  previewSession: PreviewSessionSnapshot,
  previewConfig: ProjectPreviewConfig,
  onRunPreview: () -> Unit,
  onStopPreview: () -> Unit,
  onReloadPreview: () -> Unit,
  onCheckDependencies: () -> Unit,
  onSavePreviewConfig: (entryOverride: String?, requestedPort: Int?) -> Unit,
  onToggleAutoReload: (Boolean) -> Unit,
  onSelectViewportPreset: (PreviewViewportPreset) -> Unit,
  onReportDiagnostic: (
    severity: RuntimeDiagnosticSeverity,
    category: RuntimeDiagnosticCategory,
    message: String,
    filePath: String?,
    lineNumber: Int?,
  ) -> Unit,
  onClearDiagnostics: () -> Unit,
  onOpenFileInEditor: (String) -> Unit,
  onOpenFilesTab: () -> Unit,
  modifier: Modifier = Modifier,
  motherWebBridge: MotherWebBridge? = null,
  motherCursors: List<MotherCursorState> = emptyList(),
  onPauseMotherAgent: (String) -> Unit = {},
  onStopMotherAgent: (String) -> Unit = {},
) {
  val colors = OasisTheme.colors
  val clipboardManager = LocalClipboardManager.current
  val keyboardController = LocalSoftwareKeyboardController.current
  var isFullscreen by rememberSaveable(project.id) { mutableStateOf(false) }
  var showConfigDialog by remember(project.id) { mutableStateOf(false) }
  var webViewCreationFailed by remember(previewSession.previewUrl, previewSession.reloadRevision) {
    mutableStateOf(false)
  }

  val isTransitioning =
    previewSession.state == PreviewLifecycleState.PREPARING ||
      previewSession.state == PreviewLifecycleState.STARTING
  val isRunning = previewSession.state == PreviewLifecycleState.RUNNING && previewSession.previewUrl != null

  val markdownReference =
    remember(selectedFile, files) {
      when {
        selectedFile != null && !selectedFile.isDirectory && selectedFile.extension.lowercase() == "md" ->
          selectedFile
        else -> files.firstOrNull { !it.isDirectory && it.path.equals("README.md", ignoreCase = true) }
      }
    }

  Column(
    modifier = modifier.fillMaxWidth().testTag("workspace_preview_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 1. Runtime Header & Lifecycle Status
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector =
              if (previewSession.isRuntimeSupported) Icons.Outlined.Preview
              else Icons.Outlined.Terminal,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(OasisSpacing.xs))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = previewSession.adapterName.ifBlank { "Runtime Environment" },
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text =
                buildString {
                  append(previewSession.runtimeName.ifBlank { project.runtime })
                  previewSession.entryPath?.let { append(" · $it") }
                },
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("preview_runtime_label"),
            )
          }
        }
        Spacer(Modifier.width(OasisSpacing.xs))
        PreviewLifecycleBadge(state = previewSession.state)
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = previewSession.previewUrl ?: previewSession.statusMessage,
        style =
          if (previewSession.previewUrl != null) OasisCodeTypography.codeSmall
          else MaterialTheme.typography.bodySmall,
        color =
          if (previewSession.previewUrl != null) colors.textPrimary
          else colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("preview_url_label"),
      )

      previewSession.recoveryNotice?.let { notice ->
        Spacer(Modifier.height(OasisSpacing.xs))
        PreviewNoticeBanner(
          icon = Icons.Outlined.Info,
          text = notice,
          tint = colors.textPrimary,
          surface = colors.surfaceInteractive,
          testTag = "preview_recovery_banner",
        )
      }

      if (previewSession.isBehindSavedChanges && isRunning) {
        Spacer(Modifier.height(OasisSpacing.xs))
        PreviewNoticeBanner(
          icon = Icons.Outlined.WarningAmber,
          text = "Workspace files changed since last load. Press Reload to refresh preview.",
          tint = colors.statusWarning,
          surface = colors.statusWarningSurface,
          testTag = "preview_stale_banner",
        )
      }

      if (previewSession.hasUnsavedEditorEdits) {
        Spacer(Modifier.height(OasisSpacing.xs))
        PreviewNoticeBanner(
          icon = Icons.Outlined.Code,
          text = "Editor has unsaved changes. Preview executes saved project files.",
          tint = colors.statusWarning,
          surface = colors.statusWarningSurface,
          testTag = "preview_unsaved_banner",
        )
      }
    }

    // 2. Execution Controls & Viewport Configuration
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = {
            keyboardController?.hide()
            onRunPreview()
          },
          enabled = !isTransitioning,
          style = if (isRunning) OasisButtonStyle.Secondary else OasisButtonStyle.Primary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("preview_run_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = if (isRunning) "Restart" else "Run",
            fontWeight = FontWeight.SemiBold,
          )
        }

        OasisButton(
          onClick = {
            isFullscreen = false
            onStopPreview()
          },
          enabled = isRunning || isTransitioning,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("preview_stop_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Stop,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Stop")
        }

        OasisButton(
          onClick = {
            keyboardController?.hide()
            onReloadPreview()
          },
          enabled = isRunning,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("preview_reload_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Reload")
        }

        OasisButton(
          onClick = {
            keyboardController?.hide()
            isFullscreen = true
          },
          enabled = isRunning,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("preview_fullscreen_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Fullscreen,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Full Screen")
        }

        OasisButton(
          onClick = onOpenFilesTab,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("preview_return_to_editor_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Code,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Return to Editor")
        }
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))

      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        PreviewViewportPreset.entries.forEach { preset ->
          OasisPillChip(
            label = preset.label,
            selected = previewConfig.viewportPreset == preset,
            onClick = { onSelectViewportPreset(preset) },
            modifier = Modifier.testTag("preview_viewport_${preset.name.lowercase()}"),
          )
        }

        OasisPillChip(
          label = if (previewConfig.autoReloadEnabled) "Auto-reload On" else "Auto-reload Off",
          selected = previewConfig.autoReloadEnabled,
          onClick = { onToggleAutoReload(!previewConfig.autoReloadEnabled) },
          modifier = Modifier.testTag("preview_autoreload_toggle"),
        )

        OasisPillChip(
          label = "Entry & Port",
          selected = previewConfig.entryPathOverride != null || previewConfig.requestedPort != null,
          leadingIcon = Icons.Outlined.Settings,
          onClick = { showConfigDialog = true },
          modifier = Modifier.testTag("preview_config_button"),
        )
      }
    }

    // 3. Preview Viewport Stage
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("preview_stage_container"),
    ) {
      when {
        isRunning -> {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "http://127.0.0.1:${previewSession.boundPort ?: "?"}/${previewSession.entryPath.orEmpty()}",
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(OasisSpacing.xs))
            Text(
              text = "rev ${previewSession.reloadRevision}",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }
          Spacer(Modifier.height(OasisSpacing.xs))

          ViewportConstrainedStage(
            preset = previewConfig.viewportPreset,
            modifier = Modifier.fillMaxWidth().height(360.dp),
          ) {
            MotherCursorOverlay(
              cursors = motherCursors,
              activeEnvironmentFilter = MotherEnvironmentType.LIVE_PREVIEW,
              onPauseAgent = onPauseMotherAgent,
              onRemoveAgent = onStopMotherAgent,
              modifier = Modifier.fillMaxSize(),
            ) {
              SandboxedLoopbackWebView(
                previewUrl = previewSession.previewUrl,
                boundPort = previewSession.boundPort,
                reloadRevision = previewSession.reloadRevision,
                webViewFailed = webViewCreationFailed,
                onWebViewFailed = { webViewCreationFailed = true },
                onReportDiagnostic = onReportDiagnostic,
                modifier = Modifier.fillMaxSize(),
                projectId = project.id,
                motherWebBridge = motherWebBridge,
              )
            }
          }
        }

        isTransitioning -> {
          OasisLoadingIndicator(
            message = previewSession.statusMessage,
            modifier = Modifier.fillMaxWidth(),
          )
        }

        previewSession.state == PreviewLifecycleState.UNSUPPORTED -> {
          Column(
            modifier = Modifier.fillMaxWidth().testTag("preview_unsupported_card"),
            verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Outlined.Terminal,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(OasisSpacing.xs))
              Text(
                text = "Runtime Unavailable in On-Device Sandbox",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
            }
            Text(
              text = previewSession.unsupportedReason ?: previewSession.statusMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
            OasisButton(
              onClick = onOpenFilesTab,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Inspect & Edit Source Files")
            }
          }
        }

        previewSession.state == PreviewLifecycleState.FAILED -> {
          Column(
            modifier = Modifier.fillMaxWidth().testTag("preview_failed_card"),
            verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = colors.statusError,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(OasisSpacing.xs))
              Text(
                text = "Execution / Validation Failed",
                style = MaterialTheme.typography.titleSmall,
                color = colors.statusError,
              )
            }
            Text(
              text = previewSession.statusMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary,
            )
            val entryTarget = previewSession.entryPath
            if (!entryTarget.isNullOrBlank() && files.any { !it.isDirectory && it.path == entryTarget }) {
              OasisButton(
                onClick = { onOpenFileInEditor(entryTarget) },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text("Open $entryTarget in Editor")
              }
            }
          }
        }

        else -> {
          Column(
            modifier = Modifier.fillMaxWidth().testTag("preview_idle_card"),
            verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            Text(
              text =
                if (previewSession.state == PreviewLifecycleState.STOPPED) "Preview Stopped"
                else "Ready to Run Project",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
            Text(
              text = previewSession.statusMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
            OasisButton(
              onClick = {
                keyboardController?.hide()
                onRunPreview()
              },
              style = OasisButtonStyle.Primary,
              modifier = Modifier.fillMaxWidth().testTag("preview_idle_run_cta"),
            ) {
              Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Run Project Preview", fontWeight = FontWeight.SemiBold)
            }
          }
        }
      }
    }

    // Optional documentation preview helper when runtime itself is unsupported or idle
    if (!isRunning && markdownReference != null && previewSession.state == PreviewLifecycleState.UNSUPPORTED) {
      val rawMd =
        if (unsavedContentOverride?.first == markdownReference.path) {
          unsavedContentOverride.second
        } else {
          markdownReference.content.orEmpty()
        }
      MarkdownPreviewCard(
        path = "${markdownReference.path} (Documentation Reference)",
        markdown = rawMd,
      )
    }

    // 4. Dependencies & Toolchain Inspection Panel
    DependencyStatusPanel(
      report = previewSession.dependencyReport,
      onCheckDependencies = onCheckDependencies,
    )

    // 5. Build & Runtime Diagnostics Console
    DiagnosticsConsolePanel(
      diagnostics = previewSession.diagnostics,
      onCopyAll = {
        val text =
          previewSession.diagnostics.joinToString("\n") { it.formattedCopyText() }
        if (text.isNotBlank()) {
          clipboardManager.setText(AnnotatedString(text))
        }
      },
      onCopySingle = { diag ->
        clipboardManager.setText(AnnotatedString(diag.formattedCopyText()))
      },
      onClear = onClearDiagnostics,
      onOpenFileInEditor = onOpenFileInEditor,
    )
  }

  if (isFullscreen && isRunning) {
    FullscreenPreviewDialog(
      projectName = project.name,
      session = previewSession,
      viewportPreset = previewConfig.viewportPreset,
      webViewFailed = webViewCreationFailed,
      onWebViewFailed = { webViewCreationFailed = true },
      onReload = onReloadPreview,
      onStop = {
        isFullscreen = false
        onStopPreview()
      },
      onClose = { isFullscreen = false },
      onReportDiagnostic = onReportDiagnostic,
      projectId = project.id,
      motherWebBridge = motherWebBridge,
      motherCursors = motherCursors,
      onPauseMotherAgent = onPauseMotherAgent,
      onStopMotherAgent = onStopMotherAgent,
    )
  }

  if (showConfigDialog) {
    PreviewRuntimeConfigDialog(
      currentEntryOverride = previewConfig.entryPathOverride,
      detectedCandidates = previewSession.detectedEntryCandidates,
      currentPort = previewConfig.requestedPort,
      onDismiss = { showConfigDialog = false },
      onSave = { entry, port ->
        showConfigDialog = false
        onSavePreviewConfig(entry, port)
      },
    )
  }
}

@Composable
private fun PreviewLifecycleBadge(state: PreviewLifecycleState) {
  val colors = OasisTheme.colors
  val (fg, bg) =
    when (state) {
      PreviewLifecycleState.RUNNING -> colors.statusSuccess to colors.statusSuccessSurface
      PreviewLifecycleState.PREPARING, PreviewLifecycleState.STARTING ->
        colors.statusWarning to colors.statusWarningSurface
      PreviewLifecycleState.FAILED -> colors.statusError to colors.statusErrorSurface
      PreviewLifecycleState.STOPPED, PreviewLifecycleState.NOT_STARTED, PreviewLifecycleState.UNSUPPORTED ->
        colors.textSecondary to colors.surfaceInteractive
    }
  val shape = RoundedCornerShape(OasisRadii.pill)
  Row(
    modifier =
      Modifier
        .semantics(mergeDescendants = true) {}
        .testTag("preview_status_badge")
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = 10.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier.size(7.dp).clip(CircleShape).background(fg),
    )
    Spacer(Modifier.width(6.dp))
    Text(
      text = state.label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      color = fg,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@Composable
private fun PreviewNoticeBanner(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  text: String,
  tint: Color,
  surface: Color,
  testTag: String,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(surface, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs)
        .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = tint,
      modifier = Modifier.size(16.dp),
    )
    Spacer(Modifier.width(OasisSpacing.xs))
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textPrimary,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun ViewportConstrainedStage(
  preset: PreviewViewportPreset,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val colors = OasisTheme.colors
  BoxWithConstraints(modifier = modifier) {
    val availableWidth = maxWidth
    val availableHeight = maxHeight
    val targetWidth = preset.widthDp?.dp
    if (targetWidth == null) {
      Box(modifier = Modifier.fillMaxSize()) {
        content()
      }
    } else {
      val scrollState = rememberScrollState()
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.codeSurface)
            .horizontalScroll(scrollState),
      ) {
        Box(
          modifier =
            Modifier
              .width(if (availableWidth > targetWidth) availableWidth else targetWidth)
              .height(availableHeight),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier =
              Modifier
                .width(targetWidth)
                .height(availableHeight),
          ) {
            content()
          }
        }
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
@Composable
private fun SandboxedLoopbackWebView(
  previewUrl: String,
  boundPort: Int?,
  reloadRevision: Int,
  webViewFailed: Boolean,
  onWebViewFailed: () -> Unit,
  onReportDiagnostic: (
    RuntimeDiagnosticSeverity,
    RuntimeDiagnosticCategory,
    String,
    String?,
    Int?,
  ) -> Unit,
  modifier: Modifier = Modifier,
  projectId: String? = null,
  motherWebBridge: MotherWebBridge? = null,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  val webViewSupported = remember {
    runCatching {
      Class.forName("android.webkit.WebView")
      true
    }.getOrDefault(false)
  }

  DisposableEffect(motherWebBridge, projectId) {
    onDispose {
      if (motherWebBridge != null && !projectId.isNullOrBlank()) {
        motherWebBridge.detachWebView(MotherEnvironmentType.LIVE_PREVIEW, projectId)
      }
    }
  }

  val jsBridge = remember(onReportDiagnostic) {
    OasisPreviewJsBridge { level, message, file, line ->
      val severity =
        when (level.lowercase()) {
          "warn", "warning" -> RuntimeDiagnosticSeverity.WARNING
          "info", "log" -> RuntimeDiagnosticSeverity.INFO
          else -> RuntimeDiagnosticSeverity.ERROR
        }
      val category =
        if (severity == RuntimeDiagnosticSeverity.WARNING) RuntimeDiagnosticCategory.WARNING
        else RuntimeDiagnosticCategory.JAVASCRIPT_ERROR
      onReportDiagnostic(
        severity,
        category,
        message,
        file.takeIf { it.isNotBlank() },
        line.takeIf { it > 0 },
      )
    }
  }

  if (webViewSupported && !webViewFailed) {
    key(previewUrl, reloadRevision) {
      val rendered =
        runCatching {
          AndroidView(
            modifier =
              modifier
                .clip(shape)
                .border(1.dp, colors.borderStrong, shape)
                .testTag("preview_webview"),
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
                  useWideViewPort = true
                  loadWithOverviewMode = true
                }
                addJavascriptInterface(jsBridge, "OasisPreviewBridge")
                webViewClient =
                  object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                      view: WebView?,
                      request: WebResourceRequest?,
                    ): Boolean {
                      val uri = request?.url ?: return true
                      val allowedHost = uri.host == "127.0.0.1" || uri.host == "localhost"
                      val allowedPort = boundPort == null || uri.port == boundPort
                      val allowedScheme = uri.scheme == "http"
                      if (allowedHost && allowedPort && allowedScheme) {
                        return false
                      }
                      onReportDiagnostic(
                        RuntimeDiagnosticSeverity.WARNING,
                        RuntimeDiagnosticCategory.SECURITY_VIOLATION,
                        "Blocked navigation outside isolated project loopback (${uri.scheme}://${uri.host}).",
                        null,
                        null,
                      )
                      return true
                    }

                    override fun onReceivedError(
                      view: WebView?,
                      request: WebResourceRequest?,
                      error: WebResourceError?,
                    ) {
                      super.onReceivedError(view, request, error)
                      if (request?.isForMainFrame == true) {
                        onReportDiagnostic(
                          RuntimeDiagnosticSeverity.ERROR,
                          RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
                          "Preview load failed: ${error?.description ?: "unknown network error"}",
                          null,
                          null,
                        )
                      }
                    }

                    override fun onReceivedHttpError(
                      view: WebView?,
                      request: WebResourceRequest?,
                      errorResponse: WebResourceResponse?,
                    ) {
                      super.onReceivedHttpError(view, request, errorResponse)
                      val code = errorResponse?.statusCode ?: return
                      if (code >= 400) {
                        onReportDiagnostic(
                          RuntimeDiagnosticSeverity.WARNING,
                          RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
                          "HTTP $code while loading ${request?.url?.path ?: "asset"}",
                          request?.url?.path?.trimStart('/'),
                          null,
                        )
                      }
                    }
                  }
                webChromeClient =
                  object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                      val cm = consoleMessage ?: return false
                      val level = cm.messageLevel()
                      if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
                        val sev =
                          if (level == ConsoleMessage.MessageLevel.ERROR) RuntimeDiagnosticSeverity.ERROR
                          else RuntimeDiagnosticSeverity.WARNING
                        val cat =
                          if (sev == RuntimeDiagnosticSeverity.ERROR) RuntimeDiagnosticCategory.JAVASCRIPT_ERROR
                          else RuntimeDiagnosticCategory.WARNING
                        val normalizedFile =
                          cm.sourceId()?.let { rawSource ->
                            runCatching { Uri.parse(rawSource).path?.trimStart('/') }.getOrNull()
                              ?.takeIf { it.isNotBlank() }
                              ?: rawSource.takeIf { !it.startsWith("http") && it.isNotBlank() }
                          }
                        onReportDiagnostic(
                          sev,
                          cat,
                          cm.message().orEmpty().ifBlank { "WebView console ${level.name.lowercase()}" },
                          normalizedFile,
                          cm.lineNumber().takeIf { it > 0 },
                        )
                      }
                      return true
                    }
                  }
                if (motherWebBridge != null && !projectId.isNullOrBlank()) {
                  motherWebBridge.attachWebView(MotherEnvironmentType.LIVE_PREVIEW, projectId, this)
                }
                loadUrl(previewUrl)
              }
            },
            update = { webView ->
              if (motherWebBridge != null && !projectId.isNullOrBlank()) {
                motherWebBridge.attachWebView(MotherEnvironmentType.LIVE_PREVIEW, projectId, webView)
              }
              if (webView.url != previewUrl) {
                webView.loadUrl(previewUrl)
              } else {
                webView.reload()
              }
            },
          )
          true
        }.getOrElse {
          onWebViewFailed()
          false
        }
      if (!rendered) {
        LoopbackRunningSummaryCard(previewUrl = previewUrl)
      }
    }
  } else {
    LoopbackRunningSummaryCard(previewUrl = previewUrl)
  }
}

@Composable
private fun LoopbackRunningSummaryCard(previewUrl: String) {
  val colors = OasisTheme.colors
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .clip(RoundedCornerShape(OasisRadii.md))
        .background(colors.codeSurface)
        .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
        .padding(OasisSpacing.md)
        .testTag("preview_loopback_active_card"),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Outlined.CheckCircle,
      contentDescription = null,
      tint = colors.statusSuccess,
      modifier = Modifier.size(28.dp),
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    Text(
      text = "Loopback Preview Server Active",
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = previewUrl,
      style = OasisCodeTypography.codeSmall,
      color = colors.textSecondary,
    )
  }
}

@Composable
private fun DependencyStatusPanel(
  report: DependencyInspectionReport?,
  onCheckDependencies: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("preview_dependencies_panel"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
        Icon(
          imageVector = Icons.Outlined.Inventory2,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(OasisSpacing.xs))
        Text(
          text = "Dependencies & Toolchain",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }
      OasisPillChip(
        label = "Inspect",
        selected = false,
        onClick = onCheckDependencies,
        modifier = Modifier.testTag("preview_install_deps_button"),
      )
    }

    Spacer(Modifier.height(OasisSpacing.xs))
    Text(
      text = report?.summary ?: "No external runtime dependencies required.",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )

    if (report != null && (report.manifestPath != null || report.lockfilePath != null)) {
      Spacer(Modifier.height(6.dp))
      Text(
        text =
          buildString {
            report.packageManager?.let { append("Manager: $it") }
            report.manifestPath?.let { append(" · Manifest: $it") }
            report.lockfilePath?.let { append(" · Lockfile: $it") }
          },
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }

    if (report != null && report.items.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        report.items.take(12).forEach { item ->
          val statusColor =
            when (item.state) {
              DependencyInstallState.SATISFIED, DependencyInstallState.NOT_APPLICABLE ->
                colors.statusSuccess
              DependencyInstallState.MISSING -> colors.statusError
              DependencyInstallState.TOOL_UNAVAILABLE -> colors.statusWarning
            }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "${item.name} (${item.declaredSpec})",
              style = OasisCodeTypography.codeSmall,
              color = colors.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(OasisSpacing.xs))
            Text(
              text = item.state.label,
              style = MaterialTheme.typography.labelSmall,
              color = statusColor,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticsConsolePanel(
  diagnostics: List<RuntimeDiagnostic>,
  onCopyAll: () -> Unit,
  onCopySingle: (RuntimeDiagnostic) -> Unit,
  onClear: () -> Unit,
  onOpenFileInEditor: (String) -> Unit,
) {
  val colors = OasisTheme.colors
  val errCount = diagnostics.count { it.severity == RuntimeDiagnosticSeverity.ERROR }
  val warnCount = diagnostics.count { it.severity == RuntimeDiagnosticSeverity.WARNING }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("preview_diagnostics_panel"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Console & Diagnostics",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Text(
          text = "$errCount error(s) · $warnCount warning(s) · ${diagnostics.size} total",
          style = MaterialTheme.typography.labelSmall,
          color = if (errCount > 0) colors.statusError else colors.textMuted,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisIconButton(
          onClick = onCopyAll,
          icon = Icons.Outlined.ContentCopy,
          contentDescription = "Copy diagnostics",
          enabled = diagnostics.isNotEmpty(),
          modifier = Modifier.testTag("preview_copy_diagnostics_button"),
        )
        OasisIconButton(
          onClick = onClear,
          icon = Icons.Outlined.DeleteOutline,
          contentDescription = "Clear diagnostics",
          enabled = diagnostics.isNotEmpty(),
          modifier = Modifier.testTag("preview_clear_diagnostics_button"),
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))
    if (diagnostics.isEmpty()) {
      Text(
        text = "No startup, syntax, asset, or runtime errors recorded.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        diagnostics.forEach { diag ->
          val tint =
            when (diag.severity) {
              RuntimeDiagnosticSeverity.ERROR -> colors.statusError
              RuntimeDiagnosticSeverity.WARNING -> colors.statusWarning
              RuntimeDiagnosticSeverity.INFO -> colors.textSecondary
            }
          val cardSurface =
            when (diag.severity) {
              RuntimeDiagnosticSeverity.ERROR -> colors.statusErrorSurface
              RuntimeDiagnosticSeverity.WARNING -> colors.statusWarningSurface
              RuntimeDiagnosticSeverity.INFO -> colors.surfaceSecondary
            }
          val shape = RoundedCornerShape(OasisRadii.sm)
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(cardSurface, shape)
                .border(1.dp, colors.borderSubtle, shape)
                .padding(OasisSpacing.sm)
                .testTag("preview_diagnostic_item"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = diag.category.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = tint,
              )
              Row(
                horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                val filePath = diag.filePath
                if (!filePath.isNullOrBlank()) {
                  val locText =
                    if (diag.lineNumber != null && diag.lineNumber > 0) "$filePath:${diag.lineNumber}"
                    else filePath
                  Text(
                    text = locText,
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textPrimary,
                    modifier =
                      Modifier
                        .clip(RoundedCornerShape(OasisRadii.xs))
                        .background(colors.surfaceInteractive)
                        .clickable { onOpenFileInEditor(filePath) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("diagnostic_jump_${diag.id}"),
                  )
                }
                Icon(
                  imageVector = Icons.Outlined.ContentCopy,
                  contentDescription = "Copy error line",
                  tint = colors.textSecondary,
                  modifier =
                    Modifier
                      .size(16.dp)
                      .clickable { onCopySingle(diag) },
                )
              }
            }
            Text(
              text = diag.message,
              style = OasisCodeTypography.codeSmall,
              color = colors.textPrimary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FullscreenPreviewDialog(
  projectName: String,
  session: PreviewSessionSnapshot,
  viewportPreset: PreviewViewportPreset,
  webViewFailed: Boolean,
  onWebViewFailed: () -> Unit,
  onReload: () -> Unit,
  onStop: () -> Unit,
  onClose: () -> Unit,
  onReportDiagnostic: (
    RuntimeDiagnosticSeverity,
    RuntimeDiagnosticCategory,
    String,
    String?,
    Int?,
  ) -> Unit,
  projectId: String? = null,
  motherWebBridge: MotherWebBridge? = null,
  motherCursors: List<MotherCursorState> = emptyList(),
  onPauseMotherAgent: (String) -> Unit = {},
  onStopMotherAgent: (String) -> Unit = {},
) {
  val colors = OasisTheme.colors
  val url = session.previewUrl ?: return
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
          .testTag("preview_fullscreen_dialog"),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.pill))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(OasisRadii.pill))
            .padding(horizontal = OasisSpacing.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "$projectName · ${session.entryPath ?: "Preview"}",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "127.0.0.1:${session.boundPort ?: "?"} · rev ${session.reloadRevision}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisIconButton(
            onClick = onReload,
            icon = Icons.Outlined.Refresh,
            contentDescription = "Reload fullscreen preview",
            modifier = Modifier.testTag("preview_fullscreen_reload"),
          )
          OasisIconButton(
            onClick = onStop,
            icon = Icons.Outlined.Stop,
            contentDescription = "Stop preview",
            modifier = Modifier.testTag("preview_fullscreen_stop"),
          )
          OasisIconButton(
            onClick = onClose,
            icon = Icons.Outlined.FullscreenExit,
            contentDescription = "Exit full screen",
            modifier = Modifier.testTag("preview_fullscreen_close"),
          )
        }
      }

      ViewportConstrainedStage(
        preset = viewportPreset,
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        MotherCursorOverlay(
          cursors = motherCursors,
          activeEnvironmentFilter = MotherEnvironmentType.LIVE_PREVIEW,
          onPauseAgent = onPauseMotherAgent,
          onRemoveAgent = onStopMotherAgent,
          modifier = Modifier.fillMaxSize(),
        ) {
          SandboxedLoopbackWebView(
            previewUrl = url,
            boundPort = session.boundPort,
            reloadRevision = session.reloadRevision,
            webViewFailed = webViewFailed,
            onWebViewFailed = onWebViewFailed,
            onReportDiagnostic = onReportDiagnostic,
            modifier = Modifier.fillMaxSize(),
            projectId = projectId,
            motherWebBridge = motherWebBridge,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewRuntimeConfigDialog(
  currentEntryOverride: String?,
  detectedCandidates: List<String>,
  currentPort: Int?,
  onDismiss: () -> Unit,
  onSave: (entryOverride: String?, requestedPort: Int?) -> Unit,
) {
  var entryText by remember { mutableStateOf(currentEntryOverride.orEmpty()) }
  var portText by remember { mutableStateOf(currentPort?.toString().orEmpty()) }

  val trimmedPort = portText.trim()
  val parsedPort = trimmedPort.toIntOrNull()
  val portValid = trimmedPort.isEmpty() || (parsedPort != null && parsedPort in 1024..65535)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Preview Runtime Config",
    modifier = Modifier.testTag("preview_config_dialog"),
  ) {
    OasisTextField(
      value = entryText,
      onValueChange = { entryText = it },
      label = "Entry File Override",
      placeholder = "Auto-detect (e.g., index.html)",
      inputTestTag = "preview_entry_input",
      supportingText = "Leave blank to auto-detect entry point or read oasis.project.json.",
    )

    if (detectedCandidates.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisPillChip(
          label = "Auto",
          selected = entryText.isBlank(),
          onClick = { entryText = "" },
        )
        detectedCandidates.take(4).forEach { candidate ->
          OasisPillChip(
            label = candidate,
            selected = entryText.trim() == candidate,
            onClick = { entryText = candidate },
          )
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = portText,
      onValueChange = { portText = it },
      label = "Loopback Port (127.0.0.1)",
      placeholder = "Auto port (recommended)",
      inputTestTag = "preview_port_input",
      isError = !portValid,
      supportingText =
        if (!portValid) "Enter a port between 1024 and 65535, or leave blank for Auto."
        else "Leave blank for automatic available loopback port.",
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )

    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = {
          if (portValid) {
            onSave(
              entryText.trim().takeIf { it.isNotEmpty() },
              parsedPort,
            )
          }
        },
        enabled = portValid,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("preview_config_save_button"),
      ) {
        Text("Save", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
private fun MarkdownPreviewCard(
  path: String,
  markdown: String,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = path,
      style = MaterialTheme.typography.labelMedium,
      color = colors.textMuted,
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.xs))
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(max = 260.dp)
          .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      markdown.lines().take(120).forEach { rawLine ->
        val line = rawLine.trimEnd()
        when {
          line.startsWith("# ") ->
            Text(
              text = line.removePrefix("# "),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = colors.textPrimary,
            )
          line.startsWith("## ") ->
            Text(
              text = line.removePrefix("## "),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = colors.textPrimary,
            )
          line.startsWith("### ") ->
            Text(
              text = line.removePrefix("### "),
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = colors.textPrimary,
            )
          line.startsWith("- ") || line.startsWith("* ") ->
            Text(
              text = "• ${line.drop(2)}",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          line.isBlank() -> Spacer(Modifier.height(2.dp))
          else ->
            Text(
              text = line,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
        }
      }
    }
  }
}
