package com.example.ui.components.mcp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentLock
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherPlatformCapabilities
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.Project
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class MotherInspectorTab(val label: String, val testTag: String) {
  OVERVIEW("Overview & Allowlist", "mother_tab_overview"),
  AGENTS("Agents & Cursors", "mother_tab_agents"),
  APPROVALS("Approvals & Locks", "mother_tab_approvals"),
  HISTORY("Action History", "mother_tab_history"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MotherPresetInspector(
  preset: McpPresetConnectionState,
  session: MotherSession,
  cursors: List<MotherCursorState>,
  locks: List<MotherEnvironmentLock>,
  capabilities: MotherPlatformCapabilities,
  activeTargetSummary: String,
  browserState: MotherBrowserState,
  actionHistory: List<MotherActionRecord>,
  pendingApprovals: List<PendingApprovalRequest>,
  projects: List<Project>,
  onStartSession: (String?) -> Unit,
  onPauseSession: () -> Unit,
  onResumeSession: () -> Unit,
  onStopAllInteractions: () -> Unit,
  onEndSession: () -> Unit,
  onSelectEnvironment: (MotherEnvironmentType) -> Unit,
  onToggleDeviceControl: (Boolean) -> Unit,
  onAddAllowedPackage: (String) -> Unit,
  onRemoveAllowedPackage: (String) -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onOpenControlledBrowser: () -> Unit,
  onRefreshCapabilities: () -> Unit,
  onPauseAgent: (String) -> Unit,
  onStopAgent: (String) -> Unit,
  onResolveApproval: (String, Boolean) -> Unit,
) {
  val colors = OasisTheme.colors
  var selectedTab by rememberSaveable { mutableStateOf(MotherInspectorTab.OVERVIEW) }
  var packageInput by remember { mutableStateOf("") }
  val activeProjectId = session.projectId ?: preset.projectScopeId ?: projects.firstOrNull()?.id

  val motherApprovals =
    remember(pendingApprovals) {
      pendingApprovals.filter {
        it.integrationId == preset.presetId.integrationId ||
          it.toolName?.startsWith("mother_") == true ||
          it.toolName?.contains("__mother_") == true
      }
    }

  Column(
    modifier = Modifier.fillMaxWidth().testTag("mother_preset_dashboard"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    // Live Status Summary Card
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(OasisRadii.md))
          .background(colors.surfaceSecondary)
          .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
          .padding(OasisSpacing.sm),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.TouchApp,
            contentDescription = null,
            tint =
              if (session.status == MotherSessionStatus.ACTIVE) colors.statusSuccess
              else colors.textSecondary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Mother Status: ${session.status.label}",
            style = MaterialTheme.typography.labelLarge,
            color = colors.textPrimary,
            modifier = Modifier.testTag("mother_session_status_label"),
          )
        }
        OasisIconButton(
          onClick = onRefreshCapabilities,
          icon = Icons.Outlined.Refresh,
          contentDescription = "Refresh Mother platform status",
          modifier = Modifier.testTag("mother_refresh_capabilities"),
        )
      }

      Text(
        text = "Current Target: $activeTargetSummary",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("mother_active_target_label"),
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        SmallMetaBadge(
          label = "Env: ${session.activeEnvironment.displayName}",
          highlighted = true,
        )
        SmallMetaBadge(
          label = if (capabilities.foregroundServiceActive) "Foreground Service Running" else "Foreground Service Idle",
          highlighted = capabilities.foregroundServiceActive,
        )
        SmallMetaBadge(
          label =
            if (capabilities.accessibilityServiceEnabled) "Accessibility Enabled"
            else "Accessibility Off",
          highlighted = capabilities.accessibilityServiceEnabled,
        )
        SmallMetaBadge(
          label =
            if (session.deviceControlEnabled) "Device Control On"
            else "Device Control Off",
          highlighted = session.deviceControlEnabled,
        )
        SmallMetaBadge(label = "${cursors.size} Active Cursor(s)", highlighted = cursors.isNotEmpty())
        if (motherApprovals.isNotEmpty()) {
          SmallMetaBadge(label = "${motherApprovals.size} Pending Approval(s)", highlighted = true)
        }
      }

      session.recoveryNotice?.let { notice ->
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.statusWarningSurface)
              .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs)
              .testTag("mother_recovery_notice"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = colors.statusWarning,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = notice,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
      }
    }

    // Session & Emergency Controls
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      when (session.status) {
        MotherSessionStatus.INACTIVE,
        MotherSessionStatus.STOPPED,
        MotherSessionStatus.ERROR -> {
          OasisButton(
            onClick = { onStartSession(activeProjectId) },
            style = OasisButtonStyle.Primary,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_enable_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Enable Mother")
          }
        }
        MotherSessionStatus.ACTIVE -> {
          OasisButton(
            onClick = onPauseSession,
            style = OasisButtonStyle.Secondary,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_pause_button"),
          ) {
            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pause")
          }
        }
        MotherSessionStatus.PAUSED -> {
          OasisButton(
            onClick = onResumeSession,
            style = OasisButtonStyle.Primary,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_resume_button"),
          ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Resume")
          }
        }
      }

      OasisButton(
        onClick = onStopAllInteractions,
        enabled = session.status == MotherSessionStatus.ACTIVE || session.status == MotherSessionStatus.PAUSED || cursors.isNotEmpty(),
        style = OasisButtonStyle.Destructive,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_stop_all_button"),
      ) {
        Icon(Icons.Outlined.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Stop All")
      }

      if (session.status != MotherSessionStatus.INACTIVE) {
        OasisButton(
          onClick = onEndSession,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_end_session_button"),
        ) {
          Text("End Session")
        }
      }

      OasisButton(
        onClick = onOpenControlledBrowser,
        style = OasisButtonStyle.Secondary,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_open_browser_button"),
      ) {
        Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(if (browserState.isOpen) "Browser Open" else "Controlled Browser")
      }
    }

    // Active Environment Selector
    Text(
      text = "Target Execution Environment",
      style = MaterialTheme.typography.labelMedium,
      color = colors.textPrimary,
    )
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      MotherEnvironmentType.entries.forEach { env ->
        val adapterReady = env in capabilities.connectedAdapters
        OasisPillChip(
          label = if (adapterReady) env.displayName else "${env.displayName} (Off)",
          selected = session.activeEnvironment == env,
          onClick = { onSelectEnvironment(env) },
          modifier = Modifier.testTag("mother_env_${env.storageKey}"),
        )
      }
    }

    Spacer(Modifier.height(4.dp))
    // Sub-tabs
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      MotherInspectorTab.entries.forEach { tab ->
        val label =
          when (tab) {
            MotherInspectorTab.AGENTS -> "Agents & Cursors (${cursors.size})"
            MotherInspectorTab.APPROVALS -> "Approvals (${motherApprovals.size}) · Locks (${locks.size})"
            MotherInspectorTab.HISTORY -> "History (${actionHistory.size})"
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

    HorizontalDivider(color = colors.divider)

    when (selectedTab) {
      MotherInspectorTab.OVERVIEW -> {
        OasisSwitchRow(
          title = "Enable Android Device Control (Accessibility)",
          checked = session.deviceControlEnabled,
          onCheckedChange = onToggleDeviceControl,
          modifier = Modifier.testTag("mother_device_control_switch"),
        )

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (!capabilities.accessibilityServiceEnabled) {
            OasisButton(
              onClick = onOpenAccessibilitySettings,
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_open_accessibility_settings"),
            ) {
              Icon(Icons.Outlined.AccessibilityNew, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Open Android Accessibility Settings")
            }
          }
          if (!capabilities.notificationPermissionGranted) {
            OasisButton(
              onClick = onRequestNotificationPermission,
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_request_notifications"),
            ) {
              Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Allow Session Notification")
            }
          }
        }

        // Honest Android capability disclosure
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
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Outlined.Security, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(16.dp))
            Text("Android Platform Boundaries", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
          }
          Text(
            text = "• In-app Workspace, Live Preview DOM, and Controlled Browser pointers work directly when Mother is active.\n" +
              "• External Android control requires your explicit Accessibility activation in System Settings plus per-app package allowlisting below.\n" +
              "• Password fields, OS Settings/Installer/Credential screens, and full-screen MediaProjection captures without explicit consent are blocked.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }

        // Package Allowlist Manager
        Text(
          text = "Allowlisted External Android Apps (${session.allowedAndroidPackages.size})",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisTextField(
            value = packageInput,
            onValueChange = { packageInput = it },
            label = "Package ID",
            placeholder = "com.example.targetapp",
            singleLine = true,
            modifier = Modifier.weight(1f),
            inputTestTag = "mother_package_input",
          )
          OasisButton(
            onClick = {
              onAddAllowedPackage(packageInput)
              packageInput = ""
            },
            enabled = packageInput.isNotBlank(),
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_add_package_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = "Add package", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Allow")
          }
        }
        if (session.allowedAndroidPackages.isEmpty()) {
          Text(
            text = "No external Android packages allowlisted. Device actions outside Oasis stay blocked.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
          )
        } else {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            session.allowedAndroidPackages.sorted().forEach { pkg ->
              Row(
                modifier =
                  Modifier
                    .clip(RoundedCornerShape(OasisRadii.pill))
                    .background(colors.surfaceSecondary)
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(OasisRadii.pill))
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                    .testTag("mother_allowed_pkg_$pkg"),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(text = pkg, style = OasisCodeTypography.codeSmall, color = colors.textPrimary)
                OasisIconButton(
                  onClick = { onRemoveAllowedPackage(pkg) },
                  icon = Icons.Outlined.DeleteOutline,
                  contentDescription = "Remove $pkg from allowlist",
                )
              }
            }
          }
        }
      }

      MotherInspectorTab.AGENTS -> {
        if (cursors.isEmpty()) {
          Text(
            text = "No active AI agent cursors. Agents register automatically with a distinct color and pointer shape when invoking Mother tools.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.testTag("mother_no_agents_text"),
          )
        } else {
          cursors.forEach { cursor ->
            val cursorColor = Color(cursor.identity.contrastAdjustedColorArgb)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.md))
                  .background(colors.surfaceSecondary)
                  .border(1.dp, cursorColor, RoundedCornerShape(OasisRadii.md))
                  .padding(OasisSpacing.sm)
                  .testTag("mother_agent_row_${cursor.agentId}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
              ) {
                Box(
                  modifier =
                    Modifier
                      .size(16.dp)
                      .clip(CircleShape)
                      .background(cursorColor)
                      .border(1.dp, colors.textPrimary, CircleShape),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "${cursor.identity.accessibleShape.badgeSymbol} ${cursor.identity.fullPointerLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${cursor.activityState.label} · ${cursor.environment.displayName} · (${cursor.x.toInt()}, ${cursor.y.toInt()})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                  )
                  Text(
                    text = "${cursor.identity.colorSource.label} · ${cursor.lastActionSummary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OasisIconButton(
                  onClick = { onPauseAgent(cursor.agentId) },
                  icon = Icons.Outlined.Pause,
                  contentDescription = "Pause ${cursor.identity.displayName}",
                )
                OasisIconButton(
                  onClick = { onStopAgent(cursor.agentId) },
                  icon = Icons.Outlined.Close,
                  contentDescription = "Remove ${cursor.identity.displayName} pointer",
                  tint = colors.statusError,
                )
              }
            }
          }
        }
      }

      MotherInspectorTab.APPROVALS -> {
        if (motherApprovals.isEmpty()) {
          Text(
            text = "No pending Mother approval prompts.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
          )
        } else {
          motherApprovals.forEach { req ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.md))
                  .background(colors.statusWarningSurface)
                  .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.md))
                  .padding(OasisSpacing.sm)
                  .testTag("mother_approval_card_${req.id}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.statusWarning, modifier = Modifier.size(16.dp))
                Text(text = req.actionTitle, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
              }
              Text(text = req.argumentsSummary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
              Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                OasisButton(
                  onClick = { onResolveApproval(req.id, true) },
                  style = OasisButtonStyle.Primary,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_approve_${req.id}"),
                ) {
                  Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Approve")
                }
                OasisButton(
                  onClick = { onResolveApproval(req.id, false) },
                  style = OasisButtonStyle.Destructive,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("mother_deny_${req.id}"),
                ) {
                  Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Deny")
                }
              }
            }
          }
        }

        if (locks.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text("Active Target Locks (${locks.size})", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
          locks.forEach { lock ->
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(15.dp))
              Column {
                Text(
                  text = "${lock.environment.displayName} · ${lock.targetKey}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textPrimary,
                )
                Text(
                  text = "Locked by ${lock.ownerDisplayName} (${lock.ownerAgentId})",
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textMuted,
                )
              }
            }
          }
        }
      }

      MotherInspectorTab.HISTORY -> {
        if (actionHistory.isEmpty()) {
          Text(
            text = "No Mother actions recorded yet.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
          )
        } else {
          actionHistory.take(25).forEach { record ->
            val outcomeColor =
              when (record.outcome) {
                MotherActionOutcome.SUCCEEDED -> colors.statusSuccess
                MotherActionOutcome.AWAITING_APPROVAL,
                MotherActionOutcome.PAUSED,
                MotherActionOutcome.DENIED,
                MotherActionOutcome.CONFLICT -> colors.statusWarning
                MotherActionOutcome.FAILED,
                MotherActionOutcome.UNSUPPORTED,
                MotherActionOutcome.CANCELLED -> colors.statusError
              }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs)
                  .testTag("mother_history_${record.id}"),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${record.actionType.label} · ${record.environment.displayName}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textPrimary,
                )
                Text(
                  text = record.outcome.label,
                  style = MaterialTheme.typography.labelSmall,
                  color = outcomeColor,
                  fontWeight = FontWeight.SemiBold,
                )
              }
              Text(
                text = "${record.agentLabel} -> ${record.targetSummary}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              if (!record.errorMessage.isNullOrBlank()) {
                Text(
                  text = record.errorMessage,
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusError,
                )
              }
              Text(
                text = formatRelativeTimestamp(record.timestampEpochMs),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
            }
          }
        }
      }
    }
  }
}
