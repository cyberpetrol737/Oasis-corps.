package com.example.ui.components.mcp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AuditOutcome
import com.example.domain.model.McpConnectionDiagnostic
import com.example.domain.model.McpConnectionState
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.SecurityAuditEvent
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisSearchField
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
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpOverviewSection(
  uiState: McpMothershipUiState,
  onAddServer: () -> Unit,
  onOpenPresetsTab: () -> Unit = {},
  onOpenServersTab: () -> Unit,
  onOpenToolsTab: () -> Unit,
) {
  val colors = OasisTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("mcp_overview_metrics")) {
      Text(
        text = "Mothership Status",
        style = MaterialTheme.typography.titleMedium,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        McpMetricBox(
          label = "Connected",
          value = uiState.connectedServersCount.toString(),
          accentWarn = false,
          modifier = Modifier.weight(1f).testTag("mcp_metric_connected"),
        )
        McpMetricBox(
          label = "Disconnected",
          value = uiState.disconnectedServersCount.toString(),
          accentWarn = false,
          modifier = Modifier.weight(1f).testTag("mcp_metric_disconnected"),
        )
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        McpMetricBox(
          label = "Errors",
          value = uiState.errorServersCount.toString(),
          accentWarn = uiState.errorServersCount > 0,
          modifier = Modifier.weight(1f).testTag("mcp_metric_errors"),
        )
        McpMetricBox(
          label = "Discovered Tools",
          value = uiState.availableToolsCount.toString(),
          accentWarn = false,
          modifier = Modifier.weight(1f).testTag("mcp_metric_tools"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.sm))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = onAddServer,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("mcp_overview_add_server_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Add Server")
        }
        OasisButton(
          onClick = if (uiState.tools.isNotEmpty()) onOpenToolsTab else onOpenServersTab,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.weight(1f).testTag("mcp_overview_browse_button"),
        ) {
          Text(if (uiState.tools.isNotEmpty()) "Tool Catalog" else "Manage Servers")
        }
      }
    }

    if (uiState.presets.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("mcp_overview_presets_summary")) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Built-in Service Presets",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          OasisButton(
            onClick = onOpenPresetsTab,
            style = OasisButtonStyle.Secondary,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.testTag("mcp_overview_open_presets_button"),
          ) {
            Text("Open Presets")
          }
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          uiState.presets.forEach { preset ->
            val identity =
              when (preset.presetId) {
                McpPresetId.HIGGSFIELD ->
                  when {
                    preset.isOperational && uiState.higgsfieldAccount.balanceUsd != null ->
                      "API Ready ($${String.format(java.util.Locale.US, "%.2f", uiState.higgsfieldAccount.balanceUsd)})"
                    preset.isOperational -> "API Key Ready"
                    else -> preset.connectionStatus.label
                  }
                else ->
                  preset.accountEmail
                    ?: preset.youtubeChannelTitle
                    ?: preset.instagramUsername?.let { "@$it" }
                    ?: preset.connectionStatus.label
              }
            SmallMetaBadge(
              label = "${preset.presetId.shortLabel}: $identity",
              highlighted = preset.isOperational,
            )
          }
        }
      }
    }

    // Permission & security warnings
    val warnings =
      remember(uiState.servers, uiState.presets, uiState.youtubeQuota) {
        buildList {
          uiState.servers.forEach { srv ->
            if (srv.enabled && srv.defaultPermissionPolicy == McpToolPermissionPolicy.ALLOW) {
              add("${srv.name} has default permission set to Allow (skips per-call prompts).")
            }
            if (srv.enabled && srv.allowInsecureHttp) {
              add("${srv.name} uses unencrypted HTTP transport.")
            }
            if (!srv.transportType.isSupportedOnAndroidDeployment) {
              add("${srv.name} uses STDIO transport (requires external HTTP bridge on Android).")
            }
          }
          uiState.presets.forEach { preset ->
            if (preset.enabled && preset.defaultPermissionPolicy == McpToolPermissionPolicy.ALLOW) {
              add("${preset.presetId.displayName} preset has default policy Allow (high-risk send/upload/publish tools still ask unless overridden).")
            }
            if (preset.presetId == McpPresetId.INSTAGRAM && preset.instagramAccountType == "PERSONAL") {
              add("Connected Instagram account is PERSONAL; Instagram Login professional capabilities require a Business or Creator account.")
            }
            if (preset.presetId == McpPresetId.INSTAGRAM && preset.instagramRateLimitPct >= 75) {
              add("Instagram API Business Use Case usage is elevated (${preset.instagramRateLimitPct}%). Outbound requests may be throttled.")
            }
            if (preset.presetId == McpPresetId.HIGGSFIELD && preset.isOperational) {
              val hfSettings =
                com.example.data.mcp.presets.HiggsfieldPresetCoordinator.parseSettings(preset.higgsfieldSettingsJson)
              if (uiState.higgsfieldAccount.jobsSubmittedToday >= hfSettings.jobsLimitPerDay) {
                add("Higgsfield daily job limit reached (${uiState.higgsfieldAccount.jobsSubmittedToday}/${hfSettings.jobsLimitPerDay}).")
              }
              if (uiState.higgsfieldAccount.spendEstimatedTodayUsd >= hfSettings.dailySpendCapUsd * 0.8) {
                add("Higgsfield estimated daily spend is near/at cap (${com.example.data.mcp.presets.HiggsfieldPresetCoordinator.formatUsd(uiState.higgsfieldAccount.spendEstimatedTodayUsd)} / ${com.example.data.mcp.presets.HiggsfieldPresetCoordinator.formatUsd(hfSettings.dailySpendCapUsd)}).")
              }
            }
          }
          if (uiState.youtubeQuota.isQuotaExhausted) {
            add("YouTube daily API quota is exhausted; outbound calls are paused until Pacific midnight.")
          }
        }
      }

    if (warnings.isNotEmpty()) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("mcp_overview_warnings_panel"),
        borderColor = colors.statusWarning,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.statusWarning,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Permission & Transport Warnings (${warnings.size})",
            style = MaterialTheme.typography.titleSmall,
            color = colors.statusWarning,
          )
        }
        Spacer(Modifier.height(6.dp))
        warnings.forEach { w ->
          Text(
            text = "• $w",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
      }
    }

    // Recent Activity summary
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("mcp_overview_recent_activity")) {
      Text(
        text = "Recent MCP Activity",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      if (uiState.activityLogs.isEmpty()) {
        Text(
          text = "No MCP connections or tool invocations recorded yet.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      } else {
        uiState.activityLogs.take(5).forEachIndexed { index, event ->
          if (index > 0) {
            HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 6.dp))
          }
          Text(
            text = "${event.eventType.label} · ${event.outcome.label}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
          Text(
            text = event.summary,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun McpMetricBox(
  label: String,
  value: String,
  accentWarn: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(if (accentWarn) colors.statusWarningSurface else colors.surfaceSecondary, shape)
        .border(1.dp, if (accentWarn) colors.statusWarning else colors.borderSubtle, shape)
        .padding(OasisSpacing.sm),
  ) {
    Text(
      text = value,
      style = MaterialTheme.typography.headlineSmall,
      color = if (accentWarn) colors.statusWarning else colors.textPrimary,
      fontWeight = FontWeight.Bold,
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = colors.textSecondary,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpServersSection(
  uiState: McpMothershipUiState,
  confirmDestructiveActions: Boolean,
  onAddServer: () -> Unit,
  onEditServer: (McpServerConfig) -> Unit,
  onConnectServer: (String) -> Unit,
  onDisconnectServer: (String) -> Unit,
  onRetryServer: (String) -> Unit,
  onRefreshTools: (String) -> Unit,
  onToggleEnabled: (String, Boolean) -> Unit,
  onChangeDefaultPolicy: (String, McpToolPermissionPolicy) -> Unit,
  onRemoveServer: (String) -> Unit,
) {
  val colors = OasisTheme.colors
  val projectNames = remember(uiState.projects) { uiState.projects.associate { it.id to it.name } }
  val toolCounts = remember(uiState.tools) { uiState.tools.groupingBy { it.serverId }.eachCount() }
  var pendingDeleteServer by remember { mutableStateOf<McpServerConfig?>(null) }
  var diagnosticsServer by remember { mutableStateOf<Pair<McpServerConfig, McpConnectionDiagnostic?>?>(null) }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "${uiState.servers.size} configured server(s)",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      OasisButton(
        onClick = onAddServer,
        style = OasisButtonStyle.Primary,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.testTag("mcp_servers_add_button"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Server")
      }
    }

    if (uiState.servers.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.Extension,
        title = "No MCP Servers Configured",
        description =
          "Connect any compatible Streamable HTTP or HTTP+SSE MCP server to inspect tools and expose them safely to Workspace AI.",
        actionLabel = "Add Custom MCP Server",
        onActionClick = onAddServer,
        actionTestTag = "mcp_servers_empty_add_button",
      )
    } else {
      uiState.servers.forEach { server ->
        val isConnecting =
          server.id in uiState.activeConnectingServerIds ||
            server.connectionState == McpConnectionState.CONNECTING ||
            server.connectionState == McpConnectionState.DISCOVERING_TOOLS
        val diag = uiState.diagnosticsByServerId[server.id]
        val policyOptions =
          listOf(
            McpToolPermissionPolicy.DENY,
            McpToolPermissionPolicy.ASK_EVERY_TIME,
            McpToolPermissionPolicy.ALLOW,
          )

        OasisSurfacePanel(
          modifier = Modifier.fillMaxWidth().testTag("mcp_server_card_${server.id}"),
          borderColor =
            when (server.connectionState) {
              McpConnectionState.ERROR -> colors.statusError
              McpConnectionState.READY -> colors.statusSuccess
              else -> colors.borderSubtle
            },
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text(
                text = server.name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              if (server.description.isNotBlank()) {
                Text(
                  text = server.description,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            SmallMetaBadge(
              label = server.connectionState.label,
              highlighted = server.connectionState == McpConnectionState.READY,
            )
          }

          Spacer(Modifier.height(6.dp))
          Text(
            text =
              if (server.transportType.isSupportedOnAndroidDeployment) {
                "${server.transportType.label} · ${server.endpointUrl}"
              } else {
                "${server.transportType.label} · ${server.stdioCommand} ${server.stdioArgs}".trim()
              },
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )

          Spacer(Modifier.height(6.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SmallMetaBadge(
              label =
                if (server.hasCredentials) "Auth: ${server.authMethod.label} (${server.maskedCredential ?: "vault"})"
                else "Auth: ${server.authMethod.label}",
            )
            SmallMetaBadge(label = "Tools: ${toolCounts[server.id] ?: 0}")
            SmallMetaBadge(
              label =
                server.projectScopeId?.let { "Project: ${projectNames[it] ?: it}" } ?: "All Projects",
            )
            server.negotiatedProtocolVersion?.let { SmallMetaBadge(label = "MCP $it") }
            if (server.supportsResources) SmallMetaBadge(label = "Resources")
            if (server.supportsPrompts) SmallMetaBadge(label = "Prompts")
            server.lastConnectedAtEpochMs?.let { ts ->
              SmallMetaBadge(label = "Last OK: ${formatRelativeTimestamp(ts)}")
            }
          }

          if (!server.lastErrorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
              text = server.lastErrorMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusError,
            )
          }

          Spacer(Modifier.height(OasisSpacing.xs))
          OasisDropdownSelector(
            label = "Default Tool Permission",
            selectedOption =
              server.defaultPermissionPolicy.takeIf { it != McpToolPermissionPolicy.INHERIT_SERVER }
                ?: McpToolPermissionPolicy.DENY,
            options = policyOptions,
            optionLabel = { it.label },
            onSelectOption = { onChangeDefaultPolicy(server.id, it) },
            modifier = Modifier.testTag("mcp_server_policy_${server.id}"),
          )

          Spacer(Modifier.height(OasisSpacing.xs))
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (server.enabled) {
              if (server.connectionState == McpConnectionState.READY) {
                OasisButton(
                  onClick = { onDisconnectServer(server.id) },
                  style = OasisButtonStyle.Secondary,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.testTag("mcp_server_disconnect_${server.id}"),
                ) {
                  Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Disconnect")
                }
                OasisButton(
                  onClick = { onRefreshTools(server.id) },
                  style = OasisButtonStyle.Secondary,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.testTag("mcp_server_refresh_${server.id}"),
                ) {
                  Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Discover")
                }
              } else {
                OasisButton(
                  onClick = {
                    if (server.connectionState == McpConnectionState.ERROR) {
                      onRetryServer(server.id)
                    } else {
                      onConnectServer(server.id)
                    }
                  },
                  enabled = !isConnecting,
                  style = OasisButtonStyle.Primary,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.testTag("mcp_server_connect_${server.id}"),
                ) {
                  if (isConnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("Connecting")
                  } else {
                    Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (server.connectionState == McpConnectionState.ERROR) "Retry" else "Connect")
                  }
                }
              }
            }

            OasisButton(
              onClick = { onToggleEnabled(server.id, !server.enabled) },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("mcp_server_toggle_enabled_${server.id}"),
            ) {
              Text(if (server.enabled) "Disable" else "Enable")
            }

            OasisButton(
              onClick = { diagnosticsServer = server to diag },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("mcp_server_diagnostics_${server.id}"),
            ) {
              Text("Diagnostics")
            }

            OasisIconButton(
              onClick = { onEditServer(server) },
              icon = Icons.Outlined.Edit,
              contentDescription = "Edit server ${server.name}",
              modifier = Modifier.testTag("mcp_server_edit_${server.id}"),
            )
            OasisIconButton(
              onClick = {
                if (confirmDestructiveActions) {
                  pendingDeleteServer = server
                } else {
                  onRemoveServer(server.id)
                }
              },
              icon = Icons.Outlined.DeleteOutline,
              contentDescription = "Delete server ${server.name}",
              modifier = Modifier.testTag("mcp_server_delete_${server.id}"),
            )
          }
        }
      }
    }
  }

  pendingDeleteServer?.let { srv ->
    com.example.ui.components.OasisConfirmationDialog(
      title = "Remove MCP Server?",
      message =
        "Remove \"${srv.name}\", revoke its scoped grants, delete its discovered tool catalog, and erase any stored vault credential?",
      confirmLabel = "Remove",
      destructive = true,
      onConfirm = {
        onRemoveServer(srv.id)
        pendingDeleteServer = null
      },
      onDismiss = { pendingDeleteServer = null },
    )
  }

  diagnosticsServer?.let { (srv, diag) ->
    McpDiagnosticsModal(
      server = srv,
      diagnostic = diag,
      onDismiss = { diagnosticsServer = null },
    )
  }
}

@Composable
private fun McpDiagnosticsModal(
  server: McpServerConfig,
  diagnostic: McpConnectionDiagnostic?,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Diagnostics · ${server.name}",
    modifier = Modifier.testTag("mcp_diagnostics_modal"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = "State: ${server.connectionState.label} · Transport: ${server.transportType.label}",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textPrimary,
      )
      Text(
        text = "Endpoint: ${server.endpointUrl.ifBlank { "${server.stdioCommand} ${server.stdioArgs}" }}",
        style = OasisCodeTypography.codeSmall,
        color = colors.textSecondary,
      )
      Text(
        text =
          "Protocol: ${diagnostic?.negotiatedProtocolVersion ?: server.negotiatedProtocolVersion ?: "Not negotiated"} · " +
            "Latency: ${diagnostic?.latencyMs ?: server.lastLatencyMs ?: 0}ms",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      diagnostic?.httpStatusCode?.let { code ->
        Text(
          text = "Last HTTP Status: $code",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
      Text(
        text = "Capabilities JSON: ${server.serverCapabilitiesJson}",
        style = OasisCodeTypography.codeSmall,
        color = colors.textMuted,
      )
      val errText = diagnostic?.errorSummary ?: server.lastErrorMessage
      if (!errText.isNullOrBlank()) {
        Text(
          text = "Last Error: $errText",
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusError,
        )
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisButton(
        onClick = onDismiss,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("mcp_diagnostics_close_button"),
      ) {
        Text("Close")
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpToolCatalogSection(
  uiState: McpMothershipUiState,
  onChangeToolPolicy: (stableId: String, policy: McpToolPermissionPolicy) -> Unit,
) {
  val colors = OasisTheme.colors
  var query by remember { mutableStateOf("") }
  var inspectedTool by remember { mutableStateOf<McpDiscoveredTool?>(null) }
  val serverById = remember(uiState.servers) { uiState.servers.associateBy { it.id } }
  val presetByIntegrationId =
    remember(uiState.presets) { uiState.presets.associateBy { it.presetId.integrationId } }

  val filteredTools =
    remember(uiState.tools, query) {
      val q = query.trim().lowercase()
      if (q.isEmpty()) uiState.tools
      else {
        uiState.tools.filter { tool ->
          tool.rawToolName.lowercase().contains(q) ||
            tool.description.lowercase().contains(q) ||
            tool.serverName.lowercase().contains(q) ||
            tool.stableId.lowercase().contains(q)
        }
      }
    }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    OasisSearchField(
      query = query,
      onQueryChange = { query = it },
      placeholder = "Search discovered tools, servers, or descriptions…",
      inputTestTag = "mcp_tools_search_input",
    )

    if (filteredTools.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.Build,
        title = if (uiState.tools.isEmpty()) "No Discovered Tools" else "No Matching Tools",
        description =
          if (uiState.tools.isEmpty()) {
            "Connect an MCP server or Google/YouTube/Instagram/Higgsfield preset to discover its capabilities and inspect tool schemas safely."
          } else {
            "No discovered MCP tools match \"$query\"."
          },
      )
    } else {
      filteredTools.forEach { tool ->
        val parentServer = serverById[tool.serverId]
        val parentPreset = presetByIntegrationId[tool.serverId]
        val serverReady =
          when {
            parentServer != null ->
              parentServer.enabled && parentServer.connectionState == McpConnectionState.READY
            parentPreset != null -> parentPreset.isOperational
            else -> false
          }
        val effectiveAvailable = tool.available && tool.schemaValid && serverReady

        OasisSurfacePanel(
          modifier = Modifier.fillMaxWidth().testTag("mcp_tool_card_${tool.stableId}"),
          borderColor = if (!tool.schemaValid) colors.statusWarning else colors.borderSubtle,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text(
                text = tool.title ?: tool.rawToolName,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Text(
                text = "Server: ${tool.serverName} · ID: ${tool.stableId}",
                style = OasisCodeTypography.codeSmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            SmallMetaBadge(
              label = if (effectiveAvailable) "Ready" else "Unavailable",
              highlighted = effectiveAvailable,
            )
          }

          Spacer(Modifier.height(4.dp))
          Text(
            text = tool.description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )

          Spacer(Modifier.height(6.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SmallMetaBadge(
              label = if (tool.mayModifyExternalData) "May Modify External Data" else "Read-Only",
            )
            SmallMetaBadge(
              label = if (tool.schemaValid) "Schema Valid" else "Invalid Schema",
            )
            SmallMetaBadge(label = "Policy: ${tool.permissionPolicy.label}")
          }

          if (!tool.schemaIssues.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = "Schema Issue: ${tool.schemaIssues}",
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusWarning,
            )
          }

          Spacer(Modifier.height(OasisSpacing.xs))
          OasisDropdownSelector(
            label = "Permission Status",
            selectedOption = tool.permissionPolicy,
            options = McpToolPermissionPolicy.entries,
            optionLabel = { it.label },
            onSelectOption = { onChangeToolPolicy(tool.stableId, it) },
            modifier = Modifier.testTag("mcp_tool_policy_${tool.stableId}"),
          )

          Spacer(Modifier.height(6.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
          ) {
            OasisButton(
              onClick = { inspectedTool = tool },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("mcp_tool_inspect_schema_${tool.stableId}"),
            ) {
              Text("Inspect Schema")
            }
          }
        }
      }
    }
  }

  inspectedTool?.let { tool ->
    val prettySchema =
      remember(tool.inputSchemaJson) {
        runCatching { JSONObject(tool.inputSchemaJson).toString(2) }.getOrDefault(tool.inputSchemaJson)
      }
    OasisModalDialog(
      onDismissRequest = { inspectedTool = null },
      title = "Schema · ${tool.rawToolName}",
      modifier = Modifier.testTag("mcp_tool_schema_dialog"),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Server: ${tool.serverName}\nStable Identifier: ${tool.stableId}",
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
        )
        Text(
          text = tool.description,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
        )
        val shape = RoundedCornerShape(OasisRadii.sm)
        Text(
          text = prettySchema,
          style = OasisCodeTypography.codeSmall,
          color = colors.textPrimary,
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceSecondary, shape)
              .border(1.dp, colors.borderSubtle, shape)
              .padding(OasisSpacing.xs)
              .testTag("mcp_tool_schema_json_text"),
        )
        OasisButton(
          onClick = { inspectedTool = null },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("mcp_tool_schema_close_button"),
        ) {
          Text("Close")
        }
      }
    }
  }
}

@Composable
fun McpActivitySection(
  events: List<SecurityAuditEvent>,
) {
  val colors = OasisTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
    if (events.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.History,
        title = "No MCP Activity Yet",
        description =
          "Connection attempts, tool discovery, approvals, rejections, tool executions, and errors will appear here.",
      )
    } else {
      events.take(60).forEach { event ->
        val isWarn =
          event.outcome == AuditOutcome.DENIED ||
            event.outcome == AuditOutcome.BLOCKED ||
            event.outcome == AuditOutcome.FAILED ||
            event.outcome == AuditOutcome.CANCELLED ||
            event.outcome == AuditOutcome.APPROVAL_DENIED
        OasisSurfacePanel(
          modifier = Modifier.fillMaxWidth().testTag("mcp_activity_event_${event.id}"),
          borderColor = if (isWarn) colors.statusWarning else colors.borderSubtle,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "${event.eventType.label} · ${event.outcome.label}",
              style = MaterialTheme.typography.labelMedium,
              color = if (isWarn) colors.statusWarning else colors.textPrimary,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = formatRelativeTimestamp(event.timestampEpochMs),
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }
          Spacer(Modifier.height(2.dp))
          Text(
            text = event.summary,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
          if (event.details.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
              text = event.details,
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
fun McpSettingsSection(
  settings: McpGlobalSettings,
  isBusy: Boolean,
  onSaveSettings: (McpGlobalSettings) -> Unit,
) {
  var defaultPolicy by remember(settings) { mutableStateOf(settings.defaultPermissionPolicy) }
  var timeoutSeconds by remember(settings) {
    mutableStateOf(((settings.defaultTimeoutMs / 1_000L).coerceIn(2L, 120L)).toString())
  }
  var maxResultChars by remember(settings) {
    mutableStateOf(settings.maxResultCharsForContext.toString())
  }
  var maxExposedTools by remember(settings) {
    mutableStateOf(settings.maxExposedToolsInContext.toString())
  }
  var allowLocalDevHttp by remember(settings) {
    mutableStateOf(settings.allowInsecureLocalDevHttp)
  }
  var verboseDiagnostics by remember(settings) {
    mutableStateOf(settings.diagnosticVerboseLogging)
  }

  val policyOptions =
    remember {
      listOf(
        McpToolPermissionPolicy.DENY,
        McpToolPermissionPolicy.ASK_EVERY_TIME,
        McpToolPermissionPolicy.ALLOW,
      )
    }

  OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("mcp_settings_panel")) {
    Text(
      text = "MCP Connection & Security Defaults",
      style = MaterialTheme.typography.titleMedium,
      color = OasisTheme.colors.textPrimary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))

    OasisDropdownSelector(
      label = "Default Permission for New Servers",
      selectedOption =
        defaultPolicy.takeIf { it != McpToolPermissionPolicy.INHERIT_SERVER }
          ?: McpToolPermissionPolicy.DENY,
      options = policyOptions,
      optionLabel = { it.label },
      onSelectOption = { defaultPolicy = it },
      modifier = Modifier.testTag("mcp_settings_default_policy"),
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    OasisTextField(
      value = timeoutSeconds,
      onValueChange = { timeoutSeconds = it },
      label = "Default Connection & Tool Timeout (Seconds)",
      placeholder = "20",
      inputTestTag = "mcp_settings_timeout_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    OasisTextField(
      value = maxResultChars,
      onValueChange = { maxResultChars = it },
      label = "Max MCP Tool Output Chars in Context Budget",
      placeholder = "12000",
      inputTestTag = "mcp_settings_max_result_chars_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    OasisTextField(
      value = maxExposedTools,
      onValueChange = { maxExposedTools = it },
      label = "Max MCP Tools Exposed per AI Request",
      placeholder = "24",
      inputTestTag = "mcp_settings_max_tools_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))

    OasisSwitchRow(
      title = "Allow Loopback Local Dev HTTP",
      description = "Permits plain HTTP for localhost / 127.0.0.1 bridges without per-server override.",
      checked = allowLocalDevHttp,
      onCheckedChange = { allowLocalDevHttp = it },
      modifier = Modifier.testTag("mcp_settings_local_http_switch"),
    )
    OasisSwitchRow(
      title = "Verbose Connection Diagnostics",
      description = "Retain detailed MCP protocol handshake metadata in diagnostics views.",
      checked = verboseDiagnostics,
      onCheckedChange = { verboseDiagnostics = it },
      modifier = Modifier.testTag("mcp_settings_diagnostics_switch"),
    )

    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = {
        val tSec = timeoutSeconds.trim().toLongOrNull()?.coerceIn(2L, 120L) ?: 20L
        val maxChars = maxResultChars.trim().toIntOrNull()?.coerceIn(1_000, 40_000) ?: 12_000
        val maxTools = maxExposedTools.trim().toIntOrNull()?.coerceIn(1, 64) ?: 24
        onSaveSettings(
          McpGlobalSettings(
            defaultPermissionPolicy = defaultPolicy,
            defaultTimeoutMs = tSec * 1_000L,
            maxResultCharsForContext = maxChars,
            maxExposedToolsInContext = maxTools,
            allowInsecureLocalDevHttp = allowLocalDevHttp,
            diagnosticVerboseLogging = verboseDiagnostics,
          )
        )
      },
      enabled = !isBusy,
      style = OasisButtonStyle.Primary,
      modifier = Modifier.fillMaxWidth().testTag("mcp_settings_save_button"),
    ) {
      Icon(Icons.Outlined.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text("Save MCP Settings")
    }
  }
}
