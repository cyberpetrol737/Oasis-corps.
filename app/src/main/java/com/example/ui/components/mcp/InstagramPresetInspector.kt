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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.mcp.presets.McpPresetToolCatalog
import com.example.domain.model.AuditOutcome
import com.example.domain.model.InstagramAccountType
import com.example.domain.model.InstagramCapabilityCategory
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.SecurityAuditEventType
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisPillChip
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

enum class InstagramInspectorTab(
  val label: String,
  val testTag: String,
) {
  OVERVIEW("Overview", "instagram_subtab_overview"),
  ACCOUNT("Account", "instagram_subtab_account"),
  TOOLS("Tools", "instagram_subtab_tools"),
  ACTIVITY("Activity", "instagram_subtab_activity"),
}

enum class InstagramActivityFilter(
  val label: String,
  val testTag: String,
) {
  ALL("All", "instagram_activity_filter_all"),
  API("API Ops", "instagram_activity_filter_api"),
  PUBLISHING("Publishing", "instagram_activity_filter_publishing"),
  COMMENTS("Comments", "instagram_activity_filter_comments"),
  FAILURES_POLICY("Failures & Policy", "instagram_activity_filter_failures"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstagramPresetInspector(
  preset: McpPresetConnectionState,
  activityLogs: List<SecurityAuditEvent>,
  isBusy: Boolean,
  onOpenScopes: () -> Unit,
  onRunHealthCheck: () -> Unit,
  onRequestDisconnect: () -> Unit,
  onClearCache: () -> Unit,
  onChangeToolPolicy: (String, McpToolPermissionPolicy) -> Unit,
) {
  val colors = OasisTheme.colors
  var activeTab by rememberSaveable { mutableStateOf(InstagramInspectorTab.OVERVIEW) }
  var activityFilter by rememberSaveable { mutableStateOf(InstagramActivityFilter.ALL) }

  val igEvents =
    remember(activityLogs) {
      activityLogs.filter { ev ->
        ev.integrationId == McpPresetId.INSTAGRAM.integrationId ||
          ev.toolName?.startsWith("mcp__instagram__") == true ||
          ev.summary.contains("Instagram", ignoreCase = true)
      }
    }

  val accountType = preset.instagramParsedAccountType
  val configWarnings =
    remember(preset) {
      buildList {
        if (!preset.hasValidClientConfig) {
          add("Meta App ID and Meta App Secret (Keystore) are required for Instagram Login.")
        }
        if (preset.instagramAccountType != null && !accountType.isProfessionalEligible) {
          add(
            "Connected account @${preset.instagramUsername ?: "user"} is PERSONAL. Personal accounts cannot use Insights, Publishing, Comments, or Messaging—switch to Business or Creator."
          )
        }
        if (preset.instagramRateLimitPct >= 75) {
          add("Meta API BUC usage is at ${preset.instagramRateLimitPct}%. Reduce polling frequency.")
        }
        if (preset.instagramPublishQuotaUsed24h != null &&
          preset.instagramPublishQuotaLimit24h != null &&
          preset.instagramPublishQuotaUsed24h >= preset.instagramPublishQuotaLimit24h
        ) {
          add("Rolling 24-hour publishing quota reached (${preset.instagramPublishQuotaUsed24h}/${preset.instagramPublishQuotaLimit24h}).")
        }
      }
    }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(OasisRadii.md))
        .background(colors.surfaceSecondary)
        .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
        .padding(OasisSpacing.sm)
        .testTag("instagram_inspector_container"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      InstagramInspectorTab.entries.forEach { tab ->
        val label =
          when (tab) {
            InstagramInspectorTab.TOOLS -> "${tab.label} (${McpPresetToolCatalog.instagramTools.size})"
            InstagramInspectorTab.ACTIVITY -> "${tab.label} (${igEvents.size})"
            else -> tab.label
          }
        OasisPillChip(
          label = label,
          selected = activeTab == tab,
          onClick = { activeTab = tab },
          modifier = Modifier.testTag(tab.testTag),
        )
      }
    }

    when (activeTab) {
      InstagramInspectorTab.OVERVIEW -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("instagram_overview_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SmallMetaBadge(label = "Status: ${preset.connectionStatus.label}", highlighted = preset.isOperational)
            SmallMetaBadge(
              label =
                preset.instagramUsername?.let { "@$it" }
                  ?: "Account: Not Connected",
            )
            if (preset.instagramAccountType != null) {
              SmallMetaBadge(
                label = "Type: ${accountType.label}",
                highlighted = accountType.isProfessionalEligible,
              )
            }
            SmallMetaBadge(label = "Policy: ${preset.defaultPermissionPolicy.label}")
          }

          Text(
            text = "Capabilities",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            InstagramCapabilityCategory.entries.forEach { cat ->
              val enabledCap =
                preset.isOperational && cat.requiredScope in preset.grantedScopes
              SmallMetaBadge(
                label = "${cat.displayName}: ${if (enabledCap) "Ready" else "Locked"}",
                highlighted = enabledCap,
              )
            }
          }

          if (preset.instagramPublishQuotaLimit24h != null && preset.instagramPublishQuotaUsed24h != null) {
            val used = preset.instagramPublishQuotaUsed24h
            val limit = preset.instagramPublishQuotaLimit24h.coerceAtLeast(1)
            val frac = (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = "24h Publishing Quota: $used / $limit posts · BUC Usage: ${preset.instagramRateLimitPct}%",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
              )
              LinearProgressIndicator(
                progress = { frac },
                color = if (used >= limit) colors.statusError else colors.textPrimary,
                trackColor = colors.borderSubtle,
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
              )
            }
          }

          if (configWarnings.isNotEmpty()) {
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.statusWarningSurface)
                  .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs)
                  .testTag("instagram_overview_warnings"),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.WarningAmber,
                  contentDescription = null,
                  tint = colors.statusWarning,
                  modifier = Modifier.size(15.dp),
                )
                Text(
                  text = "Configuration & Eligibility Warnings",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.statusWarning,
                )
              }
              configWarnings.forEach { warning ->
                Text(
                  text = "• $warning",
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textPrimary,
                )
              }
            }
          }

          Text(
            text = "Recent Instagram Activity",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
          if (igEvents.isEmpty()) {
            Text(
              text = "No Instagram API operations, publishing events, or permission decisions yet.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          } else {
            igEvents.take(3).forEach { ev ->
              Text(
                text = "• ${ev.summary} (${formatRelativeTimestamp(ev.timestampEpochMs)})",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      InstagramInspectorTab.ACCOUNT -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("instagram_account_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (preset.instagramUsername.isNullOrBlank() && !preset.hasAccessToken) {
            Text(
              text = "No Instagram Professional account connected yet. Configure Meta App ID + App Secret in Setup, choose scopes, and complete Instagram Login.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          } else {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = if (accountType.isProfessionalEligible) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = if (accountType.isProfessionalEligible) colors.statusSuccess else colors.statusError,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "@${preset.instagramUsername ?: "unknown"} · ${preset.accountDisplayName ?: accountType.label}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
              )
            }
            Text(
              text =
                buildString {
                  append("Account Type: ").append(accountType.label)
                  preset.instagramAccountId?.let { append("\nIG User ID: ").append(it) }
                  preset.instagramFollowersCount?.let { append("\nFollowers: ").append(it) }
                  preset.instagramMediaCount?.let { append(" · Media: ").append(it) }
                  append("\nAuth Status: ")
                  append(preset.connectionStatus.label)
                  preset.instagramTokenType?.let { append(" ($it)") }
                  preset.maskedAccessToken?.let { append(" · Vault: $it") }
                  preset.tokenExpiresAtEpochMs?.let { append("\nToken expires ").append(formatRelativeTimestamp(it)) }
                },
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
            )
          }

          Text(
            text = "Granted Permissions (${preset.grantedScopes.size})",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
          if (preset.grantedScopes.isEmpty()) {
            Text(
              text = "None granted yet.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textMuted,
            )
          } else {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              preset.grantedScopes.sorted().forEach { scope ->
                SmallMetaBadge(label = scope, highlighted = true)
              }
            }
          }

          Text(
            text =
              "Meta Eligibility & Review Note: Only Instagram Business & Creator accounts are supported. Public distribution beyond Meta App Testers requires Meta App Review (and Business Verification for Messaging).",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
          )

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            OasisButton(
              onClick = onOpenScopes,
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("instagram_account_scopes_button"),
            ) {
              Text("Permissions & Scopes")
            }
            if (preset.hasAccessToken) {
              OasisButton(
                onClick = onRunHealthCheck,
                enabled = !isBusy,
                style = OasisButtonStyle.Secondary,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("instagram_account_verify_button"),
              ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Verify Token")
              }
              OasisButton(
                onClick = onClearCache,
                style = OasisButtonStyle.Secondary,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("instagram_clear_cache_button"),
              ) {
                Text("Clear Cache")
              }
              OasisButton(
                onClick = onRequestDisconnect,
                enabled = !isBusy,
                style = OasisButtonStyle.Destructive,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("instagram_account_disconnect_button"),
              ) {
                Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Disconnect & Revoke")
              }
            }
          }
        }
      }

      InstagramInspectorTab.TOOLS -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("instagram_tools_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          McpPresetToolCatalog.instagramTools.forEach { spec ->
            val discovered = spec.toDiscoveredTool(preset)
            val available = discovered.available
            val availabilityLabel =
              when {
                available -> "Available"
                preset.instagramAccountType != null && !preset.isInstagramProfessionalEligible ->
                  "Personal Ineligible"
                !preset.isOperational -> preset.connectionStatus.label
                !spec.isScopeSatisfied(preset.grantedScopes) -> "Missing Scope"
                else -> "Unavailable"
              }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfacePrimary)
                  .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs)
                  .testTag("instagram_tool_item_${spec.stableId}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = spec.title,
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.textPrimary,
                  modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
                SmallMetaBadge(label = availabilityLabel, highlighted = available)
              }
              Text(
                text = spec.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                SmallMetaBadge(
                  label = spec.riskClassificationLabel,
                  highlighted = spec.destructiveHint || spec.highRiskDefaultAsk,
                )
                SmallMetaBadge(label = "Scope: ${spec.requiredAnyScopes.firstOrNull().orEmpty()}")
              }
              if (!discovered.schemaIssues.isNullOrBlank()) {
                Text(
                  text = discovered.schemaIssues,
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusWarning,
                )
              }
              OasisDropdownSelector(
                label = "Permission Policy",
                selectedOption = discovered.permissionPolicy,
                options = McpToolPermissionPolicy.entries,
                optionLabel = { it.label },
                onSelectOption = { policy -> onChangeToolPolicy(spec.stableId, policy) },
                modifier = Modifier.testTag("instagram_tool_policy_${spec.rawToolName}"),
              )
            }
          }
        }
      }

      InstagramInspectorTab.ACTIVITY -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("instagram_activity_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            InstagramActivityFilter.entries.forEach { f ->
              OasisPillChip(
                label = f.label,
                selected = activityFilter == f,
                onClick = { activityFilter = f },
                modifier = Modifier.testTag(f.testTag),
              )
            }
          }

          val filtered =
            remember(igEvents, activityFilter) {
              igEvents.filter { ev ->
                val tool = ev.toolName.orEmpty()
                when (activityFilter) {
                  InstagramActivityFilter.ALL -> true
                  InstagramActivityFilter.API ->
                    tool.contains("get_") || tool.contains("list_") || tool.contains("search_") ||
                      ev.eventType == SecurityAuditEventType.INTEGRATION_CONNECTED
                  InstagramActivityFilter.PUBLISHING ->
                    tool.contains("publish") || tool.contains("container") ||
                      ev.summary.contains("publish", ignoreCase = true)
                  InstagramActivityFilter.COMMENTS ->
                    tool.contains("comment") || ev.summary.contains("comment", ignoreCase = true)
                  InstagramActivityFilter.FAILURES_POLICY ->
                    ev.outcome in setOf(
                      AuditOutcome.FAILED,
                      AuditOutcome.DENIED,
                      AuditOutcome.BLOCKED,
                      AuditOutcome.APPROVAL_DENIED,
                    ) ||
                      ev.eventType in setOf(
                        SecurityAuditEventType.PERMISSION_GRANTED,
                        SecurityAuditEventType.PERMISSION_REVOKED,
                        SecurityAuditEventType.APPROVAL_REQUESTED,
                        SecurityAuditEventType.APPROVAL_GRANTED,
                        SecurityAuditEventType.APPROVAL_DENIED,
                      )
                }
              }
            }

          if (filtered.isEmpty()) {
            Text(
              text = "No matching Instagram events recorded for '${activityFilter.label}'.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          } else {
            filtered.take(25).forEach { ev ->
              val warn =
                ev.outcome in setOf(
                  AuditOutcome.FAILED,
                  AuditOutcome.DENIED,
                  AuditOutcome.BLOCKED,
                  AuditOutcome.APPROVAL_DENIED,
                )
              Column(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(OasisRadii.sm))
                    .background(colors.surfacePrimary)
                    .border(
                      1.dp,
                      if (warn) colors.statusWarning else colors.borderSubtle,
                      RoundedCornerShape(OasisRadii.sm),
                    )
                    .padding(OasisSpacing.xs)
                    .testTag("instagram_activity_item_${ev.id}"),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = "${ev.eventType.label} · ${ev.outcome.label}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (warn) colors.statusWarning else colors.textPrimary,
                  )
                  Text(
                    text = formatRelativeTimestamp(ev.timestampEpochMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                  )
                }
                Text(
                  text = ev.summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textPrimary,
                )
                if (ev.details.isNotBlank()) {
                  Text(
                    text = ev.details,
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
    }
  }
}
