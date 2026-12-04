package com.example.ui.components.mcp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.mcp.presets.McpPresetToolCatalog
import com.example.data.mcp.presets.PresetSetupDraft
import com.example.domain.model.GoogleServiceCategory
import com.example.domain.model.InstagramAccountType
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.OAuthScopeSensitivity
import com.example.domain.model.PendingOAuthRequest
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.Project
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.YouTubeQuotaState
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.state.McpMothershipUiState
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.TouchApp
import com.example.data.mcp.presets.HiggsfieldSetupDraft
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentLock
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherPlatformCapabilities
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.ProjectFile

@Composable
fun McpPresetsSection(
  uiState: McpMothershipUiState,
  confirmDestructiveActions: Boolean,
  onSaveConfig: (McpPresetId, PresetSetupDraft) -> Unit,
  onToggleGoogleService: (GoogleServiceCategory, Boolean) -> Unit,
  onSaveRequestedScopes: (McpPresetId, Set<String>) -> Unit,
  onToggleEnabled: (McpPresetId, Boolean) -> Unit,
  onChangeDefaultPolicy: (McpPresetId, McpToolPermissionPolicy) -> Unit,
  onBeginOAuth: (McpPresetId, Set<String>?) -> Unit,
  onLaunchOAuthUrl: (String) -> Unit,
  onCompleteOAuth: (McpPresetId, String) -> Unit,
  onRunHealthCheck: (McpPresetId) -> Unit,
  onDisconnect: (McpPresetId) -> Unit,
  onChangeToolPolicy: (String, McpToolPermissionPolicy) -> Unit = { _, _ -> },
  onClearYouTubeCache: () -> Unit,
  onClearInstagramCache: () -> Unit = {},
  onCopyText: (String) -> Unit,
  onSaveHiggsfieldConfig: (HiggsfieldSetupDraft) -> Unit = {},
  onSaveHiggsfieldSettings: (HiggsfieldSettings) -> Unit = {},
  onRefreshHiggsfieldCatalog: () -> Unit = {},
  onSelectHiggsfieldProject: (String) -> Unit = {},
  onUploadHiggsfieldProjectRef: (String, String, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit = { _, _, _, _ -> },
  onUploadHiggsfieldBytesRef: (String, String, String, ByteArray, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
  onReuseHiggsfieldResultRef: (String, Int, String, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit = { _, _, _, _, _ -> },
  onPrepareHiggsfieldDraft: (HiggsfieldComposeRequest, (HiggsfieldGenerationJob) -> Unit) -> Unit = { _, _ -> },
  onSubmitHiggsfieldJob: (String) -> Unit = {},
  onPollHiggsfieldJob: (String) -> Unit = {},
  onCancelHiggsfieldJob: (String) -> Unit = {},
  onSaveHiggsfieldResult: (String, Int, String?) -> Unit = { _, _, _ -> },
  onStartMotherSession: (String?) -> Unit = {},
  onPauseMotherSession: () -> Unit = {},
  onResumeMotherSession: () -> Unit = {},
  onStopAllMotherInteractions: () -> Unit = {},
  onEndMotherSession: () -> Unit = {},
  onSelectMotherEnvironment: (MotherEnvironmentType) -> Unit = {},
  onToggleMotherDeviceControl: (Boolean) -> Unit = {},
  onAddMotherAllowedPackage: (String) -> Unit = {},
  onRemoveMotherAllowedPackage: (String) -> Unit = {},
  onOpenAccessibilitySettings: () -> Unit = {},
  onRequestNotificationPermission: () -> Unit = {},
  onOpenMotherControlledBrowser: () -> Unit = {},
  onRefreshMotherCapabilities: () -> Unit = {},
  onPauseMotherAgent: (String) -> Unit = {},
  onStopMotherAgent: (String) -> Unit = {},
  onResolveMotherApproval: (String, Boolean) -> Unit = { _, _ -> },
) {
  val colors = OasisTheme.colors
  var setupPreset by remember { mutableStateOf<McpPresetConnectionState?>(null) }
  var scopesPreset by remember { mutableStateOf<McpPresetConnectionState?>(null) }
  var disconnectPreset by remember { mutableStateOf<McpPresetConnectionState?>(null) }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("mcp_presets_intro_banner")) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        Icon(
          imageVector = Icons.Outlined.Shield,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Isolated Official OAuth & Device Control Presets",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          "Google Workspace, YouTube, Instagram (isolated OAuth 2.0), Higgsfield Creative AI (Developer API Key pair), and Mother Visible AI (multi-agent pointer & Accessibility control) maintain strict permissions and audit logging.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    }

    if (uiState.presets.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.CloudQueue,
        title = "Preset Manager Unavailable",
        description = "Built-in Google, YouTube, Instagram, Higgsfield, and Mother presets are not attached to this session.",
      )
    } else {
      uiState.presets.forEach { presetState ->
        val pendingReq = uiState.pendingOAuthRequests[presetState.presetId]
        val isBusy = presetState.presetId in uiState.activeBusyPresetIds
        val activeToolCount =
          uiState.tools.count {
            it.serverId == presetState.presetId.integrationId && it.available && it.schemaValid
          }

        McpPresetCard(
          preset = presetState,
          youtubeQuota = if (presetState.presetId == McpPresetId.YOUTUBE) uiState.youtubeQuota else null,
          higgsfieldAccount = if (presetState.presetId == McpPresetId.HIGGSFIELD) uiState.higgsfieldAccount else null,
          higgsfieldJobs = if (presetState.presetId == McpPresetId.HIGGSFIELD) uiState.higgsfieldJobs else emptyList(),
          selectedHiggsfieldProjectId = uiState.selectedHiggsfieldProjectId,
          higgsfieldProjectFiles = uiState.higgsfieldProjectFiles,
          motherSession = uiState.motherSession,
          motherCursors = uiState.motherCursors,
          motherLocks = uiState.motherLocks,
          motherCapabilities = uiState.motherCapabilities,
          motherActiveTarget = uiState.motherActiveTarget,
          motherBrowserState = uiState.motherBrowserState,
          motherActionHistory = uiState.motherActionHistory,
          motherPendingApprovals = uiState.motherPendingApprovals,
          activityLogs =
            if (presetState.presetId == McpPresetId.INSTAGRAM || presetState.presetId == McpPresetId.HIGGSFIELD) {
              uiState.activityLogs
            } else {
              emptyList()
            },
          pendingOAuth = pendingReq,
          isBusy = isBusy,
          activeToolCount = activeToolCount,
          projects = uiState.projects,
          onOpenSetup = { setupPreset = presetState },
          onOpenScopes = { scopesPreset = presetState },
          onToggleGoogleService = onToggleGoogleService,
          onToggleEnabled = { enabled -> onToggleEnabled(presetState.presetId, enabled) },
          onChangeDefaultPolicy = { policy -> onChangeDefaultPolicy(presetState.presetId, policy) },
          onBeginOAuth = { onBeginOAuth(presetState.presetId, null) },
          onLaunchOAuthUrl = onLaunchOAuthUrl,
          onCompleteOAuth = { callback -> onCompleteOAuth(presetState.presetId, callback) },
          onRunHealthCheck = { onRunHealthCheck(presetState.presetId) },
          onRequestDisconnect = {
            if (confirmDestructiveActions) {
              disconnectPreset = presetState
            } else {
              onDisconnect(presetState.presetId)
            }
          },
          onChangeToolPolicy = onChangeToolPolicy,
          onClearYouTubeCache = onClearYouTubeCache,
          onClearInstagramCache = onClearInstagramCache,
          onCopyText = onCopyText,
          onSaveHiggsfieldSettings = onSaveHiggsfieldSettings,
          onRefreshHiggsfieldCatalog = onRefreshHiggsfieldCatalog,
          onSelectHiggsfieldProject = onSelectHiggsfieldProject,
          onUploadHiggsfieldProjectRef = onUploadHiggsfieldProjectRef,
          onUploadHiggsfieldBytesRef = onUploadHiggsfieldBytesRef,
          onReuseHiggsfieldResultRef = onReuseHiggsfieldResultRef,
          onPrepareHiggsfieldDraft = onPrepareHiggsfieldDraft,
          onSubmitHiggsfieldJob = onSubmitHiggsfieldJob,
          onPollHiggsfieldJob = onPollHiggsfieldJob,
          onCancelHiggsfieldJob = onCancelHiggsfieldJob,
          onSaveHiggsfieldResult = onSaveHiggsfieldResult,
          onStartMotherSession = onStartMotherSession,
          onPauseMotherSession = onPauseMotherSession,
          onResumeMotherSession = onResumeMotherSession,
          onStopAllMotherInteractions = onStopAllMotherInteractions,
          onEndMotherSession = onEndMotherSession,
          onSelectMotherEnvironment = onSelectMotherEnvironment,
          onToggleMotherDeviceControl = onToggleMotherDeviceControl,
          onAddMotherAllowedPackage = onAddMotherAllowedPackage,
          onRemoveMotherAllowedPackage = onRemoveMotherAllowedPackage,
          onOpenAccessibilitySettings = onOpenAccessibilitySettings,
          onRequestNotificationPermission = onRequestNotificationPermission,
          onOpenMotherControlledBrowser = onOpenMotherControlledBrowser,
          onRefreshMotherCapabilities = onRefreshMotherCapabilities,
          onPauseMotherAgent = onPauseMotherAgent,
          onStopMotherAgent = onStopMotherAgent,
          onResolveMotherApproval = onResolveMotherApproval,
        )
      }
    }
  }

  setupPreset?.let { target ->
    if (target.presetId == McpPresetId.HIGGSFIELD) {
      HiggsfieldPresetSetupDialog(
        preset = target,
        projects = uiState.projects,
        onSave = { draft ->
          onSaveHiggsfieldConfig(draft)
          setupPreset = null
        },
        onDismiss = { setupPreset = null },
      )
    } else {
      PresetSetupDialog(
        preset = target,
        projects = uiState.projects,
        onSave = { draft ->
          onSaveConfig(target.presetId, draft)
          setupPreset = null
        },
        onCopyText = onCopyText,
        onDismiss = { setupPreset = null },
      )
    }
  }

  scopesPreset?.let { target ->
    PresetScopesDialog(
      preset = target,
      onSaveScopes = { selected -> onSaveRequestedScopes(target.presetId, selected) },
      onAuthorizeNow = { selected ->
        onSaveRequestedScopes(target.presetId, selected)
        onBeginOAuth(target.presetId, selected)
        scopesPreset = null
      },
      onDismiss = { scopesPreset = null },
    )
  }

  disconnectPreset?.let { target ->
    val msg =
      when (target.presetId) {
        McpPresetId.INSTAGRAM ->
          "This deletes stored Instagram tokens from Keystore, revokes Oasis permissions, and unregisters Instagram tools. To remove external app access on Meta's side, also disconnect Oasis Corp in Instagram Settings -> Apps and websites."
        McpPresetId.HIGGSFIELD ->
          "This wipes your stored Higgsfield API Key ID & encrypted Key Secret from Keystore, revokes preset permissions, and unregisters all Higgsfield tools from Workspace AI. Project assets already saved locally remain intact."
        McpPresetId.MOTHER ->
          "This stops all active Mother pointer interactions immediately, clears target locks and active agent cursors, removes Mother permissions, and disables Mother tools."
        else ->
          "This calls Google's OAuth revocation endpoint, deletes stored access/refresh tokens from Keystore, removes preset permissions, and unregisters ${target.presetId.shortLabel} tools from AI."
      }
    OasisConfirmationDialog(
      title = "Disconnect & Revoke ${target.presetId.displayName}?",
      message = msg,
      confirmLabel = "Disconnect & Revoke",
      destructive = true,
      onConfirm = {
        onDisconnect(target.presetId)
        disconnectPreset = null
      },
      onDismiss = { disconnectPreset = null },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpPresetCard(
  preset: McpPresetConnectionState,
  youtubeQuota: YouTubeQuotaState?,
  higgsfieldAccount: HiggsfieldAccountState?,
  higgsfieldJobs: List<HiggsfieldGenerationJob>,
  selectedHiggsfieldProjectId: String?,
  higgsfieldProjectFiles: List<ProjectFile>,
  motherSession: MotherSession,
  motherCursors: List<MotherCursorState>,
  motherLocks: List<MotherEnvironmentLock>,
  motherCapabilities: MotherPlatformCapabilities,
  motherActiveTarget: String,
  motherBrowserState: MotherBrowserState,
  motherActionHistory: List<MotherActionRecord>,
  motherPendingApprovals: List<PendingApprovalRequest>,
  activityLogs: List<SecurityAuditEvent>,
  pendingOAuth: PendingOAuthRequest?,
  isBusy: Boolean,
  activeToolCount: Int,
  projects: List<Project>,
  onOpenSetup: () -> Unit,
  onOpenScopes: () -> Unit,
  onToggleGoogleService: (GoogleServiceCategory, Boolean) -> Unit,
  onToggleEnabled: (Boolean) -> Unit,
  onChangeDefaultPolicy: (McpToolPermissionPolicy) -> Unit,
  onBeginOAuth: () -> Unit,
  onLaunchOAuthUrl: (String) -> Unit,
  onCompleteOAuth: (String) -> Unit,
  onRunHealthCheck: () -> Unit,
  onRequestDisconnect: () -> Unit,
  onChangeToolPolicy: (String, McpToolPermissionPolicy) -> Unit,
  onClearYouTubeCache: () -> Unit,
  onClearInstagramCache: () -> Unit,
  onCopyText: (String) -> Unit,
  onSaveHiggsfieldSettings: (HiggsfieldSettings) -> Unit,
  onRefreshHiggsfieldCatalog: () -> Unit,
  onSelectHiggsfieldProject: (String) -> Unit,
  onUploadHiggsfieldProjectRef: (String, String, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit,
  onUploadHiggsfieldBytesRef: (String, String, String, ByteArray, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit,
  onReuseHiggsfieldResultRef: (String, Int, String, Int, (HiggsfieldReferenceAsset) -> Unit) -> Unit,
  onPrepareHiggsfieldDraft: (HiggsfieldComposeRequest, (HiggsfieldGenerationJob) -> Unit) -> Unit,
  onSubmitHiggsfieldJob: (String) -> Unit,
  onPollHiggsfieldJob: (String) -> Unit,
  onCancelHiggsfieldJob: (String) -> Unit,
  onSaveHiggsfieldResult: (String, Int, String?) -> Unit,
  onStartMotherSession: (String?) -> Unit,
  onPauseMotherSession: () -> Unit,
  onResumeMotherSession: () -> Unit,
  onStopAllMotherInteractions: () -> Unit,
  onEndMotherSession: () -> Unit,
  onSelectMotherEnvironment: (MotherEnvironmentType) -> Unit,
  onToggleMotherDeviceControl: (Boolean) -> Unit,
  onAddMotherAllowedPackage: (String) -> Unit,
  onRemoveMotherAllowedPackage: (String) -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onOpenMotherControlledBrowser: () -> Unit,
  onRefreshMotherCapabilities: () -> Unit,
  onPauseMotherAgent: (String) -> Unit,
  onStopMotherAgent: (String) -> Unit,
  onResolveMotherApproval: (String, Boolean) -> Unit,
) {
  val colors = OasisTheme.colors
  val clipboard = LocalClipboardManager.current
  val key = preset.presetId.storageKey
  val isGoogle = preset.presetId == McpPresetId.GOOGLE
  val isInstagram = preset.presetId == McpPresetId.INSTAGRAM
  val isHiggsfield = preset.presetId == McpPresetId.HIGGSFIELD
  val isMother = preset.presetId == McpPresetId.MOTHER
  val icon =
    when (preset.presetId) {
      McpPresetId.GOOGLE -> Icons.Outlined.CloudQueue
      McpPresetId.YOUTUBE -> Icons.Outlined.PlayCircleOutline
      McpPresetId.INSTAGRAM -> Icons.Outlined.PhotoCamera
      McpPresetId.HIGGSFIELD -> Icons.Outlined.AutoAwesome
      McpPresetId.MOTHER -> Icons.Outlined.TouchApp
    }
  val projectName =
    remember(preset.projectScopeId, projects) {
      preset.projectScopeId?.let { pid -> projects.firstOrNull { it.id == pid }?.name }
    }
  var callbackInput by remember(pendingOAuth?.state) { mutableStateOf("") }
  var showManualComplete by remember(pendingOAuth?.state) { mutableStateOf(false) }

  val borderColor =
    when {
      preset.connectionStatus == PresetConnectionStatus.ERROR ||
        preset.connectionStatus == PresetConnectionStatus.EXPIRED_NEEDS_REFRESH -> colors.statusError
      preset.isOperational -> colors.statusSuccess
      preset.connectionStatus == PresetConnectionStatus.NEEDS_CONFIGURATION -> colors.statusWarning
      else -> colors.borderSubtle
    }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("mcp_preset_card_$key"),
    borderColor = borderColor,
  ) {
    // Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = preset.presetId.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
          )
          Text(
            text = preset.presetId.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
      }
      SmallMetaBadge(
        label = preset.connectionStatus.label,
        highlighted = preset.isOperational,
      )
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    // Status Badges
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SmallMetaBadge(label = "$activeToolCount Active Tool(s)", highlighted = activeToolCount > 0)
      if (isMother) {
        SmallMetaBadge(
          label = if (motherSession.deviceControlEnabled) "Device Control: On" else "In-App Only",
          highlighted = motherSession.deviceControlEnabled,
        )
        SmallMetaBadge(label = "Env: ${motherSession.activeEnvironment.shortLabel()}")
        SmallMetaBadge(label = "${motherCursors.size} Cursor(s)", highlighted = motherCursors.isNotEmpty())
      } else {
        SmallMetaBadge(
          label =
            when {
              preset.isApiKeyPreset && preset.hasValidClientConfig -> "API Key Pair Configured"
              preset.isApiKeyPreset -> "API Key Pair Missing"
              preset.hasValidClientConfig -> "Client ID Configured"
              else -> "Client ID Missing"
            },
        )
        if (!preset.isApiKeyPreset && preset.grantedScopes.isNotEmpty()) {
          SmallMetaBadge(label = "${preset.grantedScopes.size} Granted Scope(s)")
        }
        if (!preset.maskedAccessToken.isNullOrBlank()) {
          SmallMetaBadge(label = "Vault: ${preset.maskedAccessToken}")
        }
      }
      if (!projectName.isNullOrBlank()) {
        SmallMetaBadge(label = "Project: $projectName")
      }
    }

    // Connected identity summary
    if (isGoogle && (!preset.accountEmail.isNullOrBlank() || !preset.accountDisplayName.isNullOrBlank())) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
            .padding(OasisSpacing.sm),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.VerifiedUser,
            contentDescription = null,
            tint = colors.statusSuccess,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = preset.accountDisplayName ?: "Connected Google Account",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
        }
        if (!preset.accountEmail.isNullOrBlank()) {
          Text(
            text = preset.accountEmail,
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
          )
        }
        preset.lastHealthCheckAtEpochMs?.let { ts ->
          Text(
            text = "Verified ${formatRelativeTimestamp(ts)}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
          )
        }
      }
    }

    if (preset.presetId == McpPresetId.YOUTUBE && !preset.youtubeChannelTitle.isNullOrBlank()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
            .padding(OasisSpacing.sm),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.VerifiedUser,
            contentDescription = null,
            tint = colors.statusSuccess,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = preset.youtubeChannelTitle,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
        }
        if (!preset.youtubeChannelId.isNullOrBlank()) {
          Text(
            text = "Channel ID: ${preset.youtubeChannelId}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
          )
        }
        val statsParts =
          buildList {
            preset.youtubeSubscriberCount?.let { add("$it subscriber(s)") }
            preset.youtubeVideoCount?.let { add("$it video(s)") }
          }
        if (statsParts.isNotEmpty()) {
          Text(
            text = statsParts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
          )
        }
      }
    }

    // Configuration required disclosure
    if (!preset.hasValidClientConfig) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.statusWarningSurface)
            .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.md))
            .padding(OasisSpacing.sm)
            .testTag("mcp_preset_needs_setup_banner_$key"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.statusWarning,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text =
              when {
                isHiggsfield -> "Higgsfield API Key ID & Secret Required"
                isInstagram -> "Meta Instagram App ID & Secret Required"
                else -> "Google Cloud OAuth Client Required"
              },
            style = MaterialTheme.typography.labelMedium,
            color = colors.statusWarning,
          )
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text =
            when {
              isHiggsfield ->
                "Tap Configure Key to enter your Developer API Key ID & Key Secret from open.higgsfield.ai (Key Secret is stored encrypted in Keystore)."
              isInstagram ->
                "Tap Configure Client to enter your Meta App ID & App Secret (stored in Keystore) for Instagram API with Instagram Login. Requires an Instagram Business or Creator account."
              isGoogle ->
                "Tap Setup to configure your Google Cloud OAuth 2.0 Client ID and enable the Drive / Calendar / Gmail / Sheets / Docs APIs before connecting."
              else ->
                "Tap Setup to configure your Google Cloud OAuth 2.0 Client ID and enable the YouTube Data API v3 before connecting."
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
        )
      }
    }

    // Error message banner
    if (!preset.lastErrorMessage.isNullOrBlank()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = preset.lastErrorMessage,
        style = MaterialTheme.typography.bodySmall,
        color = colors.statusError,
        modifier = Modifier.testTag("mcp_preset_error_$key"),
      )
    }

    // Google Service Toggles
    if (isGoogle) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = "Enabled Google Services",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(4.dp))
      GoogleServiceCategory.entries.forEach { service ->
        val enabled = service in preset.enabledServices
        val serviceTools =
          McpPresetToolCatalog.googleTools.filter { it.serviceCategory == service }
        val grantedToolsCount =
          serviceTools.count { it.isScopeSatisfied(preset.grantedScopes) }

        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .clickable(role = Role.Switch) { onToggleGoogleService(service, !enabled) }
              .padding(vertical = 6.dp, horizontal = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = service.displayName,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textPrimary,
            )
            Text(
              text =
                if (preset.isOperational) {
                  "${service.apiEndpointLabel} · $grantedToolsCount/${serviceTools.size} authorized"
                } else {
                  "${service.apiConsoleProduct} · ${serviceTools.size} tool(s)"
                },
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Switch(
            checked = enabled,
            onCheckedChange = null,
            modifier = Modifier.testTag("mcp_google_service_${service.id}"),
            colors =
              SwitchDefaults.colors(
                checkedThumbColor = colors.buttonPrimaryText,
                checkedTrackColor = colors.buttonPrimaryBg,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surfaceInteractive,
                uncheckedBorderColor = colors.borderStrong,
              ),
          )
        }
      }
    }

    // YouTube Quota & Cache Panel
    if (youtubeQuota != null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))
      YouTubeQuotaCard(
        quota = youtubeQuota,
        onClearCache = onClearYouTubeCache,
      )
    }

    // Instagram Overview / Account / Tools / Activity Inspector
    if (isInstagram) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))
      InstagramPresetInspector(
        preset = preset,
        activityLogs = activityLogs,
        isBusy = isBusy,
        onOpenScopes = onOpenScopes,
        onRunHealthCheck = onRunHealthCheck,
        onRequestDisconnect = onRequestDisconnect,
        onClearCache = onClearInstagramCache,
        onChangeToolPolicy = onChangeToolPolicy,
      )
    }

    // Higgsfield Creative AI Inspector & Studio
    if (isHiggsfield && higgsfieldAccount != null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))
      HiggsfieldPresetInspector(
        preset = preset,
        accountState = higgsfieldAccount,
        jobs = higgsfieldJobs,
        activityLogs = activityLogs,
        projects = projects,
        selectedProjectId = selectedHiggsfieldProjectId,
        projectMediaFiles = higgsfieldProjectFiles,
        isBusy = isBusy,
        onSelectProject = onSelectHiggsfieldProject,
        onRefreshCatalog = onRefreshHiggsfieldCatalog,
        onSaveSettings = onSaveHiggsfieldSettings,
        onUploadProjectReference = onUploadHiggsfieldProjectRef,
        onUploadPickedBytesReference = onUploadHiggsfieldBytesRef,
        onReuseResultAsReference = onReuseHiggsfieldResultRef,
        onPrepareDraft = onPrepareHiggsfieldDraft,
        onConfirmSubmitJob = onSubmitHiggsfieldJob,
        onPollJob = onPollHiggsfieldJob,
        onCancelJob = onCancelHiggsfieldJob,
        onSaveResultToProject = onSaveHiggsfieldResult,
      )
    }

    // Mother Visible AI & Multi-Agent Cursor Inspector
    if (isMother) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))
      MotherPresetInspector(
        preset = preset,
        session = motherSession,
        cursors = motherCursors,
        locks = motherLocks,
        capabilities = motherCapabilities,
        activeTargetSummary = motherActiveTarget,
        browserState = motherBrowserState,
        actionHistory = motherActionHistory,
        pendingApprovals = motherPendingApprovals,
        projects = projects,
        onStartSession = onStartMotherSession,
        onPauseSession = onPauseMotherSession,
        onResumeSession = onResumeMotherSession,
        onStopAllInteractions = onStopAllMotherInteractions,
        onEndSession = onEndMotherSession,
        onSelectEnvironment = onSelectMotherEnvironment,
        onToggleDeviceControl = onToggleMotherDeviceControl,
        onAddAllowedPackage = onAddMotherAllowedPackage,
        onRemoveAllowedPackage = onRemoveMotherAllowedPackage,
        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
        onRequestNotificationPermission = onRequestNotificationPermission,
        onOpenControlledBrowser = onOpenMotherControlledBrowser,
        onRefreshCapabilities = onRefreshMotherCapabilities,
        onPauseAgent = onPauseMotherAgent,
        onStopAgent = onStopMotherAgent,
        onResolveApproval = onResolveMotherApproval,
      )
    }

    // Pending OAuth Flow Card
    if (!preset.isApiKeyPreset && !preset.isDeviceControlPreset && (pendingOAuth != null || showManualComplete)) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(OasisRadii.md))
            .padding(OasisSpacing.sm)
            .testTag("mcp_preset_oauth_pending_$key"),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        Text(
          text = "Authorization In Progress (${pendingOAuth?.requestedScopes?.size ?: preset.requestedScopes.size} scope(s))",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text =
            if (isInstagram) {
              "Complete Instagram Login consent in the browser using an Instagram Business or Creator account. If the deep-link callback does not return automatically, paste the full redirect URL (${preset.redirectUri}?code=...&state=...) below."
            } else {
              "Complete Google consent in the browser. If the deep-link callback does not return automatically, paste the full redirect URL (${preset.redirectUri}?code=...) below."
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        if (pendingOAuth != null) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            OasisButton(
              onClick = { onLaunchOAuthUrl(pendingOAuth.authorizationUrl) },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
              modifier = Modifier.weight(1f).testTag("mcp_preset_open_browser_$key"),
            ) {
              Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Open Browser")
            }
            OasisIconButton(
              onClick = {
                clipboard.setText(AnnotatedString(pendingOAuth.authorizationUrl))
                onCopyText("OAuth URL copied")
              },
              icon = Icons.Outlined.ContentCopy,
              contentDescription = "Copy authorization URL",
              modifier = Modifier.testTag("mcp_preset_copy_auth_url_$key"),
            )
          }
        }
        OasisTextField(
          value = callbackInput,
          onValueChange = { callbackInput = it },
          label = "Redirect Callback URL",
          placeholder = "${preset.redirectUri}?code=...&state=...",
          inputTestTag = "mcp_preset_callback_input_$key",
          singleLine = true,
        )
        OasisButton(
          onClick = { onCompleteOAuth(callbackInput) },
          enabled = callbackInput.isNotBlank() && !isBusy,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("mcp_preset_complete_oauth_button_$key"),
        ) {
          if (isBusy) {
            CircularProgressIndicator(
              modifier = Modifier.size(16.dp),
              strokeWidth = 2.dp,
              color = colors.buttonPrimaryText,
            )
            Spacer(Modifier.width(6.dp))
          }
          Text("Verify & Complete Sign-In")
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.xs))

    OasisSwitchRow(
      title = "Enable ${preset.presetId.shortLabel} Tools in Workspace AI",
      checked = preset.enabled,
      onCheckedChange = onToggleEnabled,
      modifier = Modifier.testTag("mcp_preset_enable_switch_$key"),
    )

    Spacer(Modifier.height(4.dp))
    val policyOptions =
      listOf(
        McpToolPermissionPolicy.DENY,
        McpToolPermissionPolicy.ASK_EVERY_TIME,
        McpToolPermissionPolicy.ALLOW,
      )
    OasisDropdownSelector(
      label = "Default Permission Policy",
      selectedOption = preset.defaultPermissionPolicy,
      options = policyOptions,
      optionLabel = { it.label },
      onSelectOption = onChangeDefaultPolicy,
      modifier = Modifier.testTag("mcp_preset_policy_$key"),
    )

    Spacer(Modifier.height(OasisSpacing.sm))

    // Primary Actions
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      if (!preset.isDeviceControlPreset) {
        OasisButton(
          onClick = onOpenSetup,
          style = if (!preset.hasValidClientConfig) OasisButtonStyle.Primary else OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_preset_setup_button_$key"),
        ) {
          Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(
            when {
              isHiggsfield && preset.hasValidClientConfig -> "Edit API Key"
              isHiggsfield -> "Configure Key"
              preset.hasValidClientConfig -> "Setup"
              else -> "Configure Client"
            }
          )
        }
      }

      if (!preset.isApiKeyPreset && !preset.isDeviceControlPreset) {
        OasisButton(
          onClick = onOpenScopes,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_preset_scopes_button_$key"),
        ) {
          Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Scopes (${preset.requestedScopes.size})")
        }

        OasisButton(
          onClick = onBeginOAuth,
          enabled = preset.hasValidClientConfig && !isBusy,
          style = if (preset.hasValidClientConfig && !preset.isOperational) OasisButtonStyle.Primary else OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_preset_authorize_button_$key"),
        ) {
          if (isBusy) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              strokeWidth = 2.dp,
              color = colors.textPrimary,
            )
            Spacer(Modifier.width(6.dp))
          }
          Text(if (preset.isOperational) "Re-Authorize / Add Scopes" else "Connect OAuth")
        }
      }

      if (preset.isDeviceControlPreset ||
        (preset.isApiKeyPreset && preset.hasValidClientConfig) ||
        preset.hasAccessToken ||
        preset.hasRefreshToken
      ) {
        OasisButton(
          onClick = onRunHealthCheck,
          enabled = !isBusy,
          style = if (preset.isApiKeyPreset && !preset.isOperational) OasisButtonStyle.Primary else OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_preset_test_button_$key"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(
            when {
              preset.isApiKeyPreset -> "Verify Key"
              preset.isDeviceControlPreset -> "Verify Readiness"
              else -> "Test"
            }
          )
        }

        if (!preset.isDeviceControlPreset ||
          preset.isOperational ||
          motherSession.status != MotherSessionStatus.INACTIVE
        ) {
          OasisButton(
            onClick = onRequestDisconnect,
            enabled = !isBusy,
            style = OasisButtonStyle.Destructive,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.testTag("mcp_preset_disconnect_button_$key"),
          ) {
            Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Disconnect")
          }
        }
      } else if (!preset.isApiKeyPreset && preset.hasValidClientConfig && pendingOAuth == null) {
        OasisButton(
          onClick = { showManualComplete = !showManualComplete },
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_preset_manual_callback_toggle_$key"),
        ) {
          Text(if (showManualComplete) "Hide Paste Box" else "Paste Redirect")
        }
      }
    }
  }
}

@Composable
private fun YouTubeQuotaCard(
  quota: YouTubeQuotaState,
  onClearCache: () -> Unit,
) {
  val colors = OasisTheme.colors
  val progressColor =
    when {
      quota.isQuotaExhausted -> colors.statusError
      quota.usageFraction >= 0.8f -> colors.statusWarning
      else -> colors.textPrimary
    }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(OasisRadii.md))
        .background(if (quota.isQuotaExhausted) colors.statusWarningSurface else colors.surfaceSecondary)
        .border(
          1.dp,
          if (quota.isQuotaExhausted) colors.statusError else colors.borderSubtle,
          RoundedCornerShape(OasisRadii.md),
        )
        .padding(OasisSpacing.sm)
        .testTag("mcp_youtube_quota_card"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "YouTube API v3 Daily Quota (${quota.quotaDayKey.ifBlank { "PT Today" }})",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textPrimary,
      )
      SmallMetaBadge(
        label = "${quota.unitsUsedToday} / ${quota.dailyLimitUnits} u",
        highlighted = quota.isQuotaExhausted,
      )
    }

    LinearProgressIndicator(
      progress = { quota.usageFraction },
      color = progressColor,
      trackColor = colors.borderSubtle,
      modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
    )

    Text(
      text =
        "Remaining: ${quota.remainingUnits} units · Calls today: ${quota.totalCallsToday} · Cache hits (0u): ${quota.cacheHitsToday}",
      style = MaterialTheme.typography.labelSmall,
      color = colors.textSecondary,
    )
    Text(
      text = "Unit costs: Search = 100u · Read/List = 1u · Playlist write = 50u · Video upload = 1,600u.",
      style = MaterialTheme.typography.labelSmall,
      color = colors.textMuted,
    )

    if (quota.isQuotaExhausted) {
      Text(
        text =
          quota.lastQuotaErrorMessage
            ?: "Daily YouTube quota exhausted. Circuit breaker is blocking outbound YouTube calls until Pacific midnight.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.statusError,
        modifier = Modifier.testTag("mcp_youtube_quota_exhausted_banner"),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
    ) {
      OasisButton(
        onClick = onClearCache,
        style = OasisButtonStyle.Secondary,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.testTag("mcp_youtube_clear_cache_button"),
      ) {
        Text("Clear Read Cache")
      }
    }
  }
}

@Composable
private fun PresetSetupDialog(
  preset: McpPresetConnectionState,
  projects: List<Project>,
  onSave: (PresetSetupDraft) -> Unit,
  onCopyText: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val clipboard = LocalClipboardManager.current
  val key = preset.presetId.storageKey

  var clientId by remember(preset.presetId) { mutableStateOf(preset.clientId) }
  var redirectUri by remember(preset.presetId) { mutableStateOf(preset.redirectUri) }
  var clientSecret by remember(preset.presetId) { mutableStateOf("") }
  var clearSecret by remember(preset.presetId) { mutableStateOf(false) }
  var selectedProjectId by remember(preset.presetId) { mutableStateOf(preset.projectScopeId) }

  val projectChoices = remember(projects) { listOf<String?>(null) + projects.map { it.id } }

  val isInstagram = preset.presetId == McpPresetId.INSTAGRAM

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "${preset.presetId.displayName} OAuth Setup",
    modifier = Modifier.testTag("mcp_preset_setup_dialog_$key"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.md))
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
            .padding(OasisSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = if (isInstagram) "Meta Developer App Checklist (Instagram Login)" else "Google Cloud Console Checklist",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text =
            if (isInstagram) {
              "1. Open Meta for Developers -> Create App -> Instagram API with Instagram Login.\n" +
                "2. Add the OAuth Redirect URI (${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}) in Instagram Business Login settings.\n" +
                "3. Enter your Instagram App ID and Instagram App Secret (encrypted in Keystore — Oasis never asks for your Instagram password).\n" +
                "4. Account Eligibility: Personal Instagram accounts cannot use insights/publishing/comments/messages; connect a Business or Creator account. Public users require Meta App Review & Business Verification."
            } else {
              "1. Open Google Cloud Console -> APIs & Services.\n" +
                "2. Enable ${if (preset.presetId == McpPresetId.GOOGLE) "Drive, Calendar, Gmail, Sheets, and Docs APIs" else "YouTube Data API v3"}.\n" +
                "3. Configure OAuth Consent Screen & add your account to Test Users while in Testing mode.\n" +
                "4. Create an OAuth 2.0 Client ID (Android or Desktop/Installed App with custom URI scheme)."
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }

      OasisTextField(
        value = clientId,
        onValueChange = { clientId = it },
        label = if (isInstagram) "Instagram App ID (Meta App ID)" else "Google Cloud OAuth Client ID",
        placeholder = if (isInstagram) "123456789012345" else "1234567890-abcdef.apps.googleusercontent.com",
        inputTestTag = "mcp_preset_client_id_input_$key",
      )

      OasisTextField(
        value = redirectUri,
        onValueChange = { redirectUri = it },
        label = "OAuth Redirect URI",
        placeholder = McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI,
        inputTestTag = "mcp_preset_redirect_uri_input_$key",
        trailingContent = {
          OasisIconButton(
            onClick = {
              clipboard.setText(AnnotatedString(redirectUri))
              onCopyText("Redirect URI copied")
            },
            icon = Icons.Outlined.ContentCopy,
            contentDescription = "Copy Redirect URI",
            size = 36.dp,
          )
        },
      )

      OasisTextField(
        value = clientSecret,
        onValueChange = {
          clientSecret = it
          if (it.isNotBlank()) clearSecret = false
        },
        label =
          if (isInstagram) "Instagram App Secret (Required · Keystore Encrypted)"
          else "Optional Client Secret (leave blank for PKCE public client)",
        placeholder =
          when {
            preset.hasClientSecret -> "Stored in Keystore (enter to replace)"
            isInstagram -> "Required by api.instagram.com/oauth/access_token"
            else -> "Not required for Android/Desktop PKCE"
          },
        visualTransformation = PasswordVisualTransformation(),
        inputTestTag = "mcp_preset_client_secret_input_$key",
      )

      if (preset.hasClientSecret) {
        OasisSwitchRow(
          title = "Remove stored Client Secret",
          checked = clearSecret,
          onCheckedChange = { clearSecret = it },
        )
      }

      if (projects.isNotEmpty()) {
        OasisDropdownSelector(
          label = "Project Scope",
          selectedOption = selectedProjectId,
          options = projectChoices,
          optionLabel = { pid ->
            if (pid == null) "Global (All Projects)"
            else projects.firstOrNull { it.id == pid }?.name ?: pid
          },
          onSelectOption = { selectedProjectId = it },
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = onDismiss,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("mcp_preset_setup_cancel_$key"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            onSave(
              PresetSetupDraft(
                clientId = clientId,
                redirectUri = redirectUri,
                clientSecret = clientSecret,
                clearClientSecret = clearSecret,
                enabled = preset.enabled,
                projectScopeId = selectedProjectId,
                defaultPermissionPolicy = preset.defaultPermissionPolicy,
              )
            )
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("mcp_preset_setup_save_$key"),
        ) {
          Text("Save Config")
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetScopesDialog(
  preset: McpPresetConnectionState,
  onSaveScopes: (Set<String>) -> Unit,
  onAuthorizeNow: (Set<String>) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val key = preset.presetId.storageKey
  val allOptions = remember(preset.presetId) { McpPresetScopeCatalog.optionsFor(preset.presetId) }
  var selected by remember(preset.presetId, preset.requestedScopes, preset.grantedScopes) {
    mutableStateOf((preset.requestedScopes + preset.grantedScopes).toSet())
  }

  val selectedOptions = remember(selected, allOptions) { allOptions.filter { it.scopeUri in selected } }
  val hasRestrictedSelected =
    selectedOptions.any { it.sensitivity == OAuthScopeSensitivity.RESTRICTED }
  val hasSensitiveSelected =
    selectedOptions.any { it.sensitivity == OAuthScopeSensitivity.SENSITIVE }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "${preset.presetId.shortLabel} Least-Privilege Scopes",
    modifier = Modifier.testTag("mcp_preset_scopes_dialog_$key"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      Text(
        text =
          "Select only the permissions you actually need. Oasis never silently expands granted scopes without an explicit authorization prompt.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )

      if (hasRestrictedSelected) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.md))
              .background(colors.statusWarningSurface)
              .border(1.dp, colors.statusError, RoundedCornerShape(OasisRadii.md))
              .padding(OasisSpacing.sm)
              .testTag("mcp_scope_restricted_warning_$key"),
        ) {
          Text(
            text = "Restricted Scope Verification Notice",
            style = MaterialTheme.typography.labelMedium,
            color = colors.statusError,
          )
          Text(
            text = OAuthScopeSensitivity.RESTRICTED.explanation,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
      } else if (hasSensitiveSelected) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.md))
              .background(colors.statusWarningSurface)
              .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.md))
              .padding(OasisSpacing.sm)
              .testTag("mcp_scope_sensitive_warning_$key"),
        ) {
          Text(
            text = "Sensitive Scope Notice",
            style = MaterialTheme.typography.labelMedium,
            color = colors.statusWarning,
          )
          Text(
            text = OAuthScopeSensitivity.SENSITIVE.explanation,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
      }

      allOptions.forEach { option ->
        val isChecked = option.scopeUri in selected
        val isAlreadyGranted = option.scopeUri in preset.grantedScopes
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.md))
              .background(colors.surfaceSecondary)
              .border(
                1.dp,
                if (isChecked) colors.borderStrong else colors.borderSubtle,
                RoundedCornerShape(OasisRadii.md),
              )
              .clickable {
                selected = if (isChecked) selected - option.scopeUri else selected + option.scopeUri
              }
              .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs)
              .testTag("mcp_scope_option_${option.scopeUri}"),
          verticalAlignment = Alignment.Top,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          Checkbox(
            checked = isChecked,
            onCheckedChange = null,
            colors =
              CheckboxDefaults.colors(
                checkedColor = colors.buttonPrimaryBg,
                checkmarkColor = colors.buttonPrimaryText,
                uncheckedColor = colors.textSecondary,
              ),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = option.displayName,
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
            )
            Text(
              text = option.description,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
            option.reviewRequirementNote?.let { note ->
              Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
            }
            Spacer(Modifier.height(4.dp))
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              SmallMetaBadge(
                label = option.sensitivity.label,
                highlighted = option.sensitivity == OAuthScopeSensitivity.RESTRICTED,
              )
              option.serviceCategory?.let { svc ->
                SmallMetaBadge(label = svc.displayName)
              }
              option.instagramCategory?.let { igCat ->
                SmallMetaBadge(label = igCat.displayName)
              }
              SmallMetaBadge(label = if (option.isWriteScope) "Read/Write" else "Read-Only")
              if (isAlreadyGranted) {
                SmallMetaBadge(label = "Granted", highlighted = true)
              }
            }
          }
        }
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = {
            onSaveScopes(selected)
            onDismiss()
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.weight(1f).testTag("mcp_scopes_save_only_$key"),
        ) {
          Text("Save Selection")
        }
        OasisButton(
          onClick = { onAuthorizeNow(selected) },
          enabled = selected.isNotEmpty() && preset.hasValidClientConfig,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("mcp_scopes_authorize_now_$key"),
        ) {
          Text("Authorize")
        }
      }
    }
  }
}
