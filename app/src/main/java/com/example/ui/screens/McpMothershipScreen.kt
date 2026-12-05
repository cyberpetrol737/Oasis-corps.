package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.McpServerConfig
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisToastTone
import com.example.ui.components.mcp.McpActivitySection
import com.example.ui.components.mcp.McpOverviewSection
import com.example.ui.components.mcp.McpPresetsSection
import com.example.ui.components.mcp.McpServerEditorDialog
import com.example.ui.components.mcp.McpServersSection
import com.example.ui.components.mcp.McpSettingsSection
import com.example.ui.components.mcp.McpToolCatalogSection
import com.example.ui.state.McpMothershipTab
import com.example.ui.state.McpViewModel
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun McpMothershipScreen(
  mcpViewModel: McpViewModel,
  compactDensity: Boolean,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onShowToast: (String, OasisToastTone) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val context = LocalContext.current
  val uiState by mcpViewModel.uiState.collectAsStateWithLifecycle()
  val itemGap = if (compactDensity) OasisSpacing.sm else OasisSpacing.md

  var selectedTab by rememberSaveable { mutableStateOf(McpMothershipTab.OVERVIEW) }
  var showServerEditor by remember { mutableStateOf(false) }
  var editingServer by remember { mutableStateOf<McpServerConfig?>(null) }

  val launchBrowserUrl: (String) -> Unit = { rawUrl ->
    val launched =
      runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
      }.isSuccess
    if (!launched) {
      onShowToast(
        "No browser handler available. Copy the auth URL or paste redirect URL below.",
        OasisToastTone.INFO,
      )
    }
  }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      mcpViewModel.refreshMotherCapabilities()
      onShowToast(
        if (granted) {
          "Notifications enabled for active Mother status controls"
        } else {
          "Notification permission denied; foreground status banner may be hidden by Android"
        },
        if (granted) OasisToastTone.SUCCESS else OasisToastTone.INFO,
      )
    }

  val accessibilitySettingsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      mcpViewModel.refreshMotherCapabilities()
    }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .padding(bottom = bottomContentPadding)
        .padding(top = OasisSpacing.sm),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = OasisSpacing.md),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          Icon(
            imageVector = Icons.Outlined.Extension,
            contentDescription = null,
            tint = colors.textPrimary,
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.nav_mcp_mothership),
              style = MaterialTheme.typography.titleMedium,
              color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = stringResource(R.string.mcp_mothership_subtitle),
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        McpMothershipTab.entries.forEach { tab ->
          val label =
            when (tab) {
              McpMothershipTab.PRESETS -> {
                val activePresets = uiState.presets.count { it.isOperational }
                if (activePresets > 0) "${tab.label} ($activePresets)" else tab.label
              }
              McpMothershipTab.SERVERS -> "${tab.label} (${uiState.servers.size})"
              McpMothershipTab.TOOL_CATALOG -> "${tab.label} (${uiState.tools.size})"
              else -> tab.label
            }
          OasisPillChip(
            label = label,
            selected = selectedTab == tab,
            onClick = { selectedTab = tab },
            modifier = Modifier.testTag(tab.testTag),
          )
        }
      }
    }

    Spacer(Modifier.height(itemGap))

    LazyColumn(
      modifier =
        Modifier
          .weight(1f)
          .fillMaxWidth()
          .testTag("screen_mcp_mothership"),
      contentPadding =
        PaddingValues(
          start = OasisSpacing.md,
          end = OasisSpacing.md,
          bottom = OasisSpacing.lg,
        ),
      verticalArrangement = Arrangement.spacedBy(itemGap),
    ) {
      when (selectedTab) {
      McpMothershipTab.OVERVIEW -> {
        item {
          McpOverviewSection(
            uiState = uiState,
            onAddServer = {
              mcpViewModel.clearDraftDiagnostic()
              editingServer = null
              showServerEditor = true
            },
            onOpenPresetsTab = { selectedTab = McpMothershipTab.PRESETS },
            onOpenServersTab = { selectedTab = McpMothershipTab.SERVERS },
            onOpenToolsTab = { selectedTab = McpMothershipTab.TOOL_CATALOG },
          )
        }
      }

      McpMothershipTab.PRESETS -> {
        item {
          McpPresetsSection(
            uiState = uiState,
            confirmDestructiveActions = confirmDestructiveActions,
            onSaveConfig = { presetId, draft ->
              mcpViewModel.savePresetConfiguration(presetId, draft) { res ->
                res
                  .onSuccess {
                    onShowToast("${presetId.displayName} setup saved", OasisToastTone.SUCCESS)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Invalid OAuth setup", OasisToastTone.ERROR)
                  }
              }
            },
            onToggleGoogleService = { service, enabled ->
              mcpViewModel.toggleGoogleService(service, enabled) { res ->
                res.onSuccess {
                  onShowToast(
                    "${service.displayName} ${if (enabled) "enabled" else "disabled"}",
                    OasisToastTone.INFO,
                  )
                }
              }
            },
            onSaveRequestedScopes = { presetId, scopes ->
              mcpViewModel.setPresetRequestedScopes(presetId, scopes) { res ->
                res.onSuccess {
                  onShowToast("Updated requested OAuth scopes (${scopes.size})", OasisToastTone.INFO)
                }
              }
            },
            onToggleEnabled = { presetId, enabled ->
              mcpViewModel.setPresetEnabled(presetId, enabled) { res ->
                res.onSuccess {
                  onShowToast(
                    "${presetId.displayName} ${if (enabled) "enabled" else "disabled"}",
                    OasisToastTone.INFO,
                  )
                }
              }
            },
            onChangeDefaultPolicy = { presetId, policy ->
              mcpViewModel.setPresetDefaultPolicy(presetId, policy) { res ->
                res.onSuccess {
                  onShowToast("${presetId.shortLabel} default policy: ${policy.label}", OasisToastTone.SUCCESS)
                }
              }
            },
            onBeginOAuth = { presetId, explicitScopes ->
              mcpViewModel.beginPresetOAuth(presetId, explicitScopes) { res ->
                res
                  .onSuccess { req -> launchBrowserUrl(req.authorizationUrl) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Unable to start OAuth flow", OasisToastTone.ERROR)
                  }
              }
            },
            onLaunchOAuthUrl = launchBrowserUrl,
            onCompleteOAuth = { presetId, callbackInput ->
              mcpViewModel.completePresetOAuth(presetId, callbackInput) { res ->
                res
                  .onSuccess { conn ->
                    val who =
                      conn.instagramUsername?.let { "@$it" }
                        ?: conn.accountEmail
                        ?: conn.youtubeChannelTitle
                        ?: conn.presetId.displayName
                    onShowToast("Connected $who", OasisToastTone.SUCCESS)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "OAuth verification failed", OasisToastTone.ERROR)
                  }
              }
            },
            onRunHealthCheck = { presetId ->
              mcpViewModel.runPresetHealthCheck(presetId) { res ->
                res
                  .onSuccess { onShowToast("${presetId.displayName} verified healthy", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Health check failed", OasisToastTone.ERROR)
                  }
              }
            },
            onDisconnect = { presetId ->
              mcpViewModel.disconnectPreset(presetId) { res ->
                res
                  .onSuccess {
                    onShowToast("${presetId.displayName} disconnected & tokens cleared", OasisToastTone.INFO)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Disconnect failed", OasisToastTone.ERROR)
                  }
              }
            },
            onChangeToolPolicy = { stableId, policy ->
              mcpViewModel.setToolPermissionPolicy(stableId, policy) { res ->
                if (res.isSuccess) {
                  onShowToast("Updated tool permission to ${policy.label}", OasisToastTone.SUCCESS)
                }
              }
            },
            onClearYouTubeCache = {
              mcpViewModel.clearYouTubeCache {
                onShowToast("Cleared YouTube read cache", OasisToastTone.INFO)
              }
            },
            onClearInstagramCache = {
              mcpViewModel.clearInstagramCache {
                onShowToast("Cleared Instagram read cache", OasisToastTone.INFO)
              }
            },
            onCopyText = { msg -> onShowToast(msg, OasisToastTone.INFO) },
            onSaveHiggsfieldConfig = { draft ->
              mcpViewModel.saveHiggsfieldConfiguration(draft) { res ->
                res
                  .onSuccess {
                    onShowToast("Higgsfield API key verified & connected", OasisToastTone.SUCCESS)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Higgsfield verification failed", OasisToastTone.ERROR)
                  }
              }
            },
            onSaveHiggsfieldSettings = { hfSettings ->
              mcpViewModel.saveHiggsfieldSettings(hfSettings) { res ->
                res
                  .onSuccess { onShowToast("Saved Higgsfield limits & defaults", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Invalid Higgsfield settings", OasisToastTone.ERROR)
                  }
              }
            },
            onRefreshHiggsfieldCatalog = {
              mcpViewModel.refreshHiggsfieldCatalog { res ->
                res
                  .onSuccess { onShowToast("Refreshed Higgsfield catalog", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Higgsfield refresh failed", OasisToastTone.ERROR)
                  }
              }
            },
            onSelectHiggsfieldProject = { pid -> mcpViewModel.selectHiggsfieldProject(pid) },
            onUploadHiggsfieldProjectRef = { pid, path, orderIdx, onUploaded ->
              mcpViewModel.uploadHiggsfieldReference(pid, path, orderIndex = orderIdx) { res ->
                res
                  .onSuccess { asset ->
                    onShowToast("Uploaded reference ${asset.localRelativePath ?: ""}".trim(), OasisToastTone.SUCCESS)
                    onUploaded(asset)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Reference upload failed", OasisToastTone.ERROR)
                  }
              }
            },
            onUploadHiggsfieldBytesRef = { pid, name, mime, bytes, orderIdx, onUploaded ->
              mcpViewModel.uploadHiggsfieldReferenceBytes(pid, name, mime, bytes, orderIdx) { res ->
                res
                  .onSuccess { asset ->
                    onShowToast("Uploaded media reference", OasisToastTone.SUCCESS)
                    onUploaded(asset)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Media upload failed", OasisToastTone.ERROR)
                  }
              }
            },
            onReuseHiggsfieldResultRef = { sourceJobId, idx, targetPid, orderIdx, onReused ->
              mcpViewModel.reuseHiggsfieldResultAsReference(sourceJobId, idx, targetPid, orderIdx) { res ->
                res
                  .onSuccess { asset ->
                    onShowToast("Attached completed output as reference", OasisToastTone.INFO)
                    onReused(asset)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Unable to reuse output", OasisToastTone.ERROR)
                  }
              }
            },
            onPrepareHiggsfieldDraft = { req, onReady ->
              mcpViewModel.prepareHiggsfieldDraft(
                projectId = req.projectId,
                modelId = req.modelId,
                prompt = req.prompt,
                generationType = req.generationType,
                presetId = req.presetId,
                aspectRatio = req.aspectRatio,
                resolution = req.resolution,
                durationSec = req.durationSec,
                outputCount = req.outputCount,
                motionStrength = req.motionStrength,
                references = req.references,
              ) { res ->
                res
                  .onSuccess(onReady)
                  .onFailure { err ->
                    onShowToast(err.message ?: "Invalid generation request", OasisToastTone.ERROR)
                  }
              }
            },
            onSubmitHiggsfieldJob = { jobId ->
              mcpViewModel.submitHiggsfieldJob(jobId) { res ->
                res
                  .onSuccess { onShowToast("Submitted Higgsfield job (${it.status.label})", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Generation submission failed", OasisToastTone.ERROR)
                  }
              }
            },
            onPollHiggsfieldJob = { jobId ->
              mcpViewModel.pollHiggsfieldJob(jobId) { res ->
                res
                  .onSuccess { onShowToast("Job status: ${it.status.label}", OasisToastTone.INFO) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Status check failed", OasisToastTone.ERROR)
                  }
              }
            },
            onCancelHiggsfieldJob = { jobId ->
              mcpViewModel.cancelHiggsfieldJob(jobId) { res ->
                res
                  .onSuccess { onShowToast("Cancelled Higgsfield job", OasisToastTone.INFO) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Cancel failed", OasisToastTone.ERROR)
                  }
              }
            },
            onSaveHiggsfieldResult = { jobId, idx, path ->
              mcpViewModel.saveHiggsfieldResultToProject(jobId, idx, path) { res ->
                res
                  .onSuccess { pair -> onShowToast("Saved asset to ${pair.first}", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Save asset failed", OasisToastTone.ERROR)
                  }
              }
            },
            onStartMotherSession = { projectId ->
              mcpViewModel.startMotherSession(projectId) { res ->
                res
                  .onSuccess { onShowToast("Mother interaction session active", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Unable to start Mother session", OasisToastTone.ERROR)
                  }
              }
            },
            onPauseMotherSession = {
              mcpViewModel.pauseMotherSession()
              onShowToast("Mother interactions paused", OasisToastTone.INFO)
            },
            onResumeMotherSession = {
              mcpViewModel.resumeMotherSession { res ->
                res.onSuccess { onShowToast("Mother interactions resumed", OasisToastTone.SUCCESS) }
              }
            },
            onStopAllMotherInteractions = {
              mcpViewModel.stopAllMotherInteractions()
              onShowToast("Stopped all Mother interactions", OasisToastTone.INFO)
            },
            onEndMotherSession = {
              mcpViewModel.endMotherSession {
                onShowToast("Mother session ended", OasisToastTone.INFO)
              }
            },
            onSelectMotherEnvironment = { env ->
              mcpViewModel.setMotherEnvironment(env)
              onShowToast("Mother target: ${env.displayName}", OasisToastTone.INFO)
            },
            onToggleMotherDeviceControl = { enabled ->
              mcpViewModel.setMotherDeviceControlEnabled(enabled)
              onShowToast(
                if (enabled) "Android device control enabled (allowlisted apps only)" else "Android device control disabled",
                OasisToastTone.INFO,
              )
            },
            onAddMotherAllowedPackage = { pkg ->
              mcpViewModel.addMotherAllowedPackage(pkg) { res ->
                res
                  .onSuccess { onShowToast("Added $pkg to Mother allowlist", OasisToastTone.SUCCESS) }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Invalid package name", OasisToastTone.ERROR)
                  }
              }
            },
            onRemoveMotherAllowedPackage = { pkg ->
              mcpViewModel.removeMotherAllowedPackage(pkg)
              onShowToast("Removed $pkg from Mother allowlist", OasisToastTone.INFO)
            },
            onOpenAccessibilitySettings = {
              val launched =
                runCatching {
                  accessibilitySettingsLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }.isSuccess
              if (!launched) {
                onShowToast(
                  "Open Android Settings -> Accessibility -> Oasis Mother Interaction manually.",
                  OasisToastTone.INFO,
                )
              }
            },
            onRequestNotificationPermission = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              } else {
                mcpViewModel.refreshMotherCapabilities()
                onShowToast("Notifications permitted on this Android version", OasisToastTone.INFO)
              }
            },
            onOpenMotherControlledBrowser = {
              mcpViewModel.setMotherControlledBrowserOpen(true)
            },
            onRefreshMotherCapabilities = {
              mcpViewModel.refreshMotherCapabilities()
              onShowToast("Refreshed Mother platform capabilities", OasisToastTone.INFO)
            },
            onPauseMotherAgent = { agentId ->
              mcpViewModel.pauseMotherAgent(agentId)
              onShowToast("Paused agent $agentId", OasisToastTone.INFO)
            },
            onStopMotherAgent = { agentId ->
              mcpViewModel.unregisterMotherAgent(agentId)
              onShowToast("Removed cursor for $agentId", OasisToastTone.INFO)
            },
            onResolveMotherApproval = { requestId, approved ->
              mcpViewModel.resolveMotherApproval(requestId, approved)
              onShowToast(
                if (approved) "Approved Mother action" else "Denied Mother action",
                if (approved) OasisToastTone.SUCCESS else OasisToastTone.INFO,
              )
            },
          )
        }
      }

      McpMothershipTab.SERVERS -> {
        item {
          McpServersSection(
            uiState = uiState,
            confirmDestructiveActions = confirmDestructiveActions,
            onAddServer = {
              mcpViewModel.clearDraftDiagnostic()
              editingServer = null
              showServerEditor = true
            },
            onEditServer = { server ->
              mcpViewModel.clearDraftDiagnostic()
              editingServer = server
              showServerEditor = true
            },
            onConnectServer = { serverId ->
              mcpViewModel.connectServer(serverId) { res ->
                res
                  .onSuccess { diag ->
                    onShowToast(
                      if (diag.success) "Connected · ${diag.discoveredToolCount} tool(s)"
                      else (diag.errorSummary ?: "Connection failed"),
                      if (diag.success) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                    )
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "MCP connection failed", OasisToastTone.ERROR)
                  }
              }
            },
            onDisconnectServer = { serverId ->
              mcpViewModel.disconnectServer(serverId) {
                onShowToast("Disconnected MCP server", OasisToastTone.INFO)
              }
            },
            onRetryServer = { serverId ->
              mcpViewModel.manualRetryServer(serverId) { res ->
                res
                  .onSuccess { diag ->
                    onShowToast(
                      if (diag.success) "Reconnected · ${diag.discoveredToolCount} tool(s)"
                      else (diag.errorSummary ?: "Retry failed"),
                      if (diag.success) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                    )
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Retry failed", OasisToastTone.ERROR)
                  }
              }
            },
            onRefreshTools = { serverId ->
              mcpViewModel.refreshTools(serverId) { res ->
                res
                  .onSuccess { list ->
                    onShowToast("Discovered ${list.size} tool(s)", OasisToastTone.SUCCESS)
                  }
                  .onFailure { err ->
                    onShowToast(err.message ?: "Tool discovery failed", OasisToastTone.ERROR)
                  }
              }
            },
            onToggleEnabled = { serverId, enabled ->
              mcpViewModel.setServerEnabled(serverId, enabled) {
                onShowToast(
                  if (enabled) "Server enabled" else "Server disabled & tools unregistered",
                  OasisToastTone.INFO,
                )
              }
            },
            onChangeDefaultPolicy = { serverId, policy ->
              mcpViewModel.setServerDefaultPolicy(serverId, policy) { res ->
                if (res.isSuccess) {
                  onShowToast("Server default policy set to ${policy.label}", OasisToastTone.SUCCESS)
                }
              }
            },
            onRemoveServer = { serverId ->
              mcpViewModel.removeServer(serverId) {
                onShowToast("Removed MCP server", OasisToastTone.INFO)
              }
            },
          )
        }
      }

      McpMothershipTab.TOOL_CATALOG -> {
        item {
          McpToolCatalogSection(
            uiState = uiState,
            onChangeToolPolicy = { stableId, policy ->
              mcpViewModel.setToolPermissionPolicy(stableId, policy) { res ->
                if (res.isSuccess) {
                  onShowToast("Tool permission updated to ${policy.label}", OasisToastTone.SUCCESS)
                }
              }
            },
          )
        }
      }

      McpMothershipTab.ACTIVITY -> {
        item {
          McpActivitySection(events = uiState.activityLogs)
        }
      }

      McpMothershipTab.SETTINGS -> {
        item {
          McpSettingsSection(
            settings = uiState.settings,
            isBusy = uiState.isBusy,
            onSaveSettings = { updated ->
              mcpViewModel.saveGlobalSettings(updated) {
                onShowToast("Saved MCP Mothership settings", OasisToastTone.SUCCESS)
              }
            },
          )
        }
      }
    }
  }
  }

  if (showServerEditor) {
    McpServerEditorDialog(
      initialServer = editingServer,
      projects = uiState.projects,
      isTesting = uiState.isTestingDraft,
      testDiagnostic = uiState.lastDraftDiagnostic,
      onTestDraft = { draft -> mcpViewModel.testDraftConnection(draft) },
      onSave = { draft, connectImmediately ->
        val existing = editingServer
        if (existing == null) {
          mcpViewModel.addServer(draft, connectImmediately = connectImmediately) { res ->
            res
              .onSuccess { created ->
                showServerEditor = false
                editingServer = null
                selectedTab = McpMothershipTab.SERVERS
                onShowToast("Added \"${created.name}\"", OasisToastTone.SUCCESS)
              }
              .onFailure { err ->
                onShowToast(err.message ?: "Invalid server configuration", OasisToastTone.ERROR)
              }
          }
        } else {
          mcpViewModel.updateServer(existing.id, draft) { res ->
            res
              .onSuccess { updated ->
                showServerEditor = false
                editingServer = null
                onShowToast("Updated \"${updated.name}\"", OasisToastTone.SUCCESS)
              }
              .onFailure { err ->
                onShowToast(err.message ?: "Failed to update server", OasisToastTone.ERROR)
              }
          }
        }
      },
      onDismiss = {
        showServerEditor = false
        editingServer = null
        mcpViewModel.clearDraftDiagnostic()
      },
    )
  }
}
