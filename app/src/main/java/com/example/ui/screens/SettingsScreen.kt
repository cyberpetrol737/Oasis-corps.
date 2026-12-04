package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppSettings
import com.example.domain.model.AppVersionInfo
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.Project
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.StartupDestination
import com.example.domain.model.SystemReadiness
import com.example.domain.model.VaultCredentialSummary
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisToastTone
import com.example.ui.components.git.GitHubAuthCard
import com.example.ui.components.security.SecurityPermissionsAndVaultSection
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode

@Composable
fun SettingsScreen(
  settings: AppSettings,
  versionInfo: AppVersionInfo,
  readiness: SystemReadiness,
  showResetConfirmation: Boolean,
  bottomContentPadding: Dp,
  onSelectTheme: (OasisThemeMode) -> Unit,
  onToggleCompactDensity: (Boolean) -> Unit,
  onToggleConfirmDestructive: (Boolean) -> Unit,
  onSelectStartupDestination: (StartupDestination) -> Unit,
  onRequestReset: () -> Unit,
  onDismissReset: () -> Unit,
  onConfirmReset: () -> Unit,
  modifier: Modifier = Modifier,
  gitAuthorSettings: GitAuthorSettings = GitAuthorSettings(),
  githubSession: GitHubAccountSession? = null,
  activeDevicePrompt: GitHubDeviceCodePrompt? = null,
  isGitAuthBusy: Boolean = false,
  onSaveGitAuthor: (name: String, email: String, clientId: String) -> Unit = { _, _, _ -> },
  onConnectGitHubToken: (token: String, apiBaseUrl: String) -> Unit = { _, _ -> },
  onStartGitHubDeviceFlow: (clientId: String) -> Unit = {},
  onPollGitHubDeviceFlow: () -> Unit = {},
  onDismissGitHubDevicePrompt: () -> Unit = {},
  onDisconnectGitHub: () -> Unit = {},
  permissionGrants: List<ScopedPermissionGrant> = emptyList(),
  credentialInventory: List<VaultCredentialSummary> = emptyList(),
  securityAuditLogs: List<SecurityAuditEvent> = emptyList(),
  availableProjects: List<Project> = emptyList(),
  vaultBackingLabel: String = "Android Keystore Encrypted Vault",
  isSecurityBusy: Boolean = false,
  onGrantOrUpdatePermission: (
    CallerPrincipalType,
    String,
    OasisCapability,
    String?,
    PermissionDecisionLevel,
    String,
  ) -> Unit = { _, _, _, _, _, _ -> },
  onRevokePermission: (String) -> Unit = {},
  onRefreshCredentials: () -> Unit = {},
  onRotateCredential: (VaultCredentialSummary, String) -> Unit = { _, _ -> },
  onDeleteCredential: (VaultCredentialSummary) -> Unit = {},
  onClearSecurityAuditLogs: () -> Unit = {},
  onShowToast: (String, OasisToastTone) -> Unit = { _, _ -> },
  onOpenMcpMothership: () -> Unit = {},
  onToggleMasterLooping: (Boolean) -> Unit = {},
) {
  val colors = OasisTheme.colors
  val itemGap = if (settings.compactDensity) OasisSpacing.sm else OasisSpacing.md

  if (showResetConfirmation) {
    OasisConfirmationDialog(
      title = stringResource(R.string.settings_reset_title),
      message = stringResource(R.string.settings_reset_body),
      confirmLabel = stringResource(R.string.settings_reset_confirm),
      onConfirm = onConfirmReset,
      onDismiss = onDismissReset,
      destructive = true,
    )
  }

  LazyColumn(
    modifier =
      modifier
        .fillMaxSize()
        .padding(bottom = bottomContentPadding)
        .testTag("screen_settings"),
    contentPadding =
      PaddingValues(
        start = OasisSpacing.md,
        end = OasisSpacing.md,
        top = OasisSpacing.sm,
        bottom = OasisSpacing.lg,
      ),
    verticalArrangement = Arrangement.spacedBy(itemGap),
  ) {
    item {
      Text(
        text = stringResource(R.string.settings_description),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
      )
    }

    // Appearance & 3-theme selector
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.theme_section_title),
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = stringResource(R.string.theme_section_caption),
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.sm))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisThemeMode.entries.forEach { mode ->
            val label = stringResource(mode.labelRes)
            OasisPillChip(
              label = label,
              selected = mode == settings.themeMode,
              onClick = { onSelectTheme(mode) },
              leadingIcon = if (mode == settings.themeMode) Icons.Outlined.Check else null,
              modifier = Modifier.weight(1f).testTag("theme_chip_${mode.storageKey}"),
            )
          }
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(OasisSpacing.sm))

        Text(
          text = stringResource(settings.themeMode.descriptionRes),
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }

    // Workspace Preferences (persisted via DataStore)
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.settings_workspace_heading),
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))

        OasisSwitchRow(
          title = stringResource(R.string.settings_compact_density),
          description = stringResource(R.string.settings_compact_density_desc),
          checked = settings.compactDensity,
          onCheckedChange = onToggleCompactDensity,
          modifier = Modifier.testTag("switch_compact_density"),
        )

        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))

        OasisSwitchRow(
          title = stringResource(R.string.settings_confirm_destructive),
          description = stringResource(R.string.settings_confirm_destructive_desc),
          checked = settings.confirmDestructiveActions,
          onCheckedChange = onToggleConfirmDestructive,
          modifier = Modifier.testTag("switch_confirm_destructive"),
        )

        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))

        OasisSwitchRow(
          title = "Master Looping (Create Teams)",
          description =
            "Enabled by default for Create Teams only. Sends initial vision exclusively to Head for roadmap planning, user review, tailored team prompts, and continuous verified cycles. Disabling runs standard one-shot execution.",
          checked = settings.masterLoopingEnabled,
          onCheckedChange = onToggleMasterLooping,
          modifier = Modifier.testTag("settings_master_looping_switch"),
        )

        Spacer(Modifier.height(OasisSpacing.sm))

        OasisDropdownSelector(
          label = stringResource(R.string.settings_startup_route),
          selectedOption = settings.startupDestination,
          options = StartupDestination.entries,
          optionLabel = { it.label },
          onSelectOption = onSelectStartupDestination,
          modifier = Modifier.testTag("dropdown_startup_destination"),
        )

        Spacer(Modifier.height(OasisSpacing.md))

        OasisButton(
          onClick = onRequestReset,
          style = OasisButtonStyle.Destructive,
          modifier = Modifier.fillMaxWidth().testTag("settings_reset_button"),
        ) {
          Text(stringResource(R.string.settings_reset_button))
        }
      }
    }

    // Git Author & Optional GitHub Account
    item {
      GitHubAuthCard(
        authorSettings = gitAuthorSettings,
        githubSession = githubSession,
        activeDevicePrompt = activeDevicePrompt,
        isBusy = isGitAuthBusy,
        confirmDestructiveActions = settings.confirmDestructiveActions,
        onSaveAuthor = onSaveGitAuthor,
        onConnectToken = onConnectGitHubToken,
        onStartDeviceFlow = onStartGitHubDeviceFlow,
        onPollDeviceFlow = onPollGitHubDeviceFlow,
        onDismissDevicePrompt = onDismissGitHubDevicePrompt,
        onDisconnectGitHub = onDisconnectGitHub,
        onShowToast = onShowToast,
      )
    }

    // Security, Scoped Permissions, Credential Vault & Audit Logs
    item {
      SecurityPermissionsAndVaultSection(
        grants = permissionGrants,
        credentials = credentialInventory,
        auditLogs = securityAuditLogs,
        projects = availableProjects,
        vaultBackingLabel = vaultBackingLabel,
        isBusy = isSecurityBusy,
        confirmDestructiveActions = settings.confirmDestructiveActions,
        onGrantOrUpdatePermission = onGrantOrUpdatePermission,
        onRevokePermission = onRevokePermission,
        onRefreshCredentials = onRefreshCredentials,
        onRotateCredential = onRotateCredential,
        onDeleteCredential = onDeleteCredential,
        onClearAuditLogs = onClearSecurityAuditLogs,
      )
    }

    // MCP Mothership Hub entry
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.nav_mcp_mothership),
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = stringResource(R.string.mcp_mothership_subtitle),
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisButton(
          onClick = onOpenMcpMothership,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.fillMaxWidth().testTag("settings_open_mcp_button"),
        ) {
          Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Open ${stringResource(R.string.nav_mcp_mothership)}")
        }
      }
    }

    // Application Info
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.settings_about_heading),
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        InfoKeyValueRow(
          label = stringResource(R.string.dashboard_info_version),
          value = "${versionInfo.versionName} (${versionInfo.versionCode})",
        )
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 8.dp))
        InfoKeyValueRow(
          label = stringResource(R.string.settings_about_app_id),
          value = versionInfo.applicationId,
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
            if (readiness.storageReady) {
              stringResource(R.string.dashboard_info_storage_ready)
            } else {
              stringResource(R.string.dashboard_info_storage_fallback)
            },
        )
      }
    }
  }
}
