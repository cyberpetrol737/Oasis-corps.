package com.example.ui.components.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AIProvider
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.PriorityModelEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.UsageBreakdownRow
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProviderRoutingPanel(
  providers: List<AIProvider>,
  policy: RoutingPolicyConfig,
  onSelectRoutingMode: (ModelRoutingMode) -> Unit,
  onAddPriorityEntry: (PriorityModelEntry) -> Unit,
  onMovePriorityEntry: (entryKey: String, delta: Int) -> Unit,
  onRemovePriorityEntry: (entryKey: String) -> Unit,
  onSavePolicy: (RoutingPolicyConfig) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors

  val allModelOptions =
    remember(providers) {
      providers.flatMap { provider ->
        val configById = provider.configs.associateBy { it.id }
        provider.models.mapNotNull { model ->
          val cfg = configById[model.configId] ?: return@mapNotNull null
          PriorityModelEntry(
            configId = cfg.id,
            modelId = model.modelId,
            providerId = provider.id,
            displayLabel = "${provider.name} · ${model.displayName} (${cfg.label})",
          )
        }
      }
    }

  val availableToAdd =
    remember(allModelOptions, policy.priorityOrder) {
      val existingKeys = policy.priorityOrder.map { it.key }.toSet()
      allModelOptions.filterNot { it.key in existingKeys }
    }

  var pendingAddOption by remember(availableToAdd) { mutableStateOf(availableToAdd.firstOrNull()) }

  var tokenThresholdInput by
    remember(policy.tokenWarningThreshold) {
      mutableStateOf(policy.tokenWarningThreshold?.toString().orEmpty())
    }
  var costThresholdInput by
    remember(policy.estimatedSpendWarningUsd) {
      mutableStateOf(policy.estimatedSpendWarningUsd?.toString().orEmpty())
    }

  Column(
    modifier = modifier.fillMaxWidth().testTag("providers_routing_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 1. Routing Strategy Selector
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Model Routing Mode",
        subtitle =
          "Choose how Oasis selects a model when sending workspace AI requests.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        ModelRoutingMode.entries.forEach { mode ->
          val selected = policy.routingMode == mode
          val shape = RoundedCornerShape(OasisRadii.md)
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .clip(shape)
                .background(
                  if (selected) colors.surfaceInteractive else colors.surfaceSecondary,
                  shape,
                )
                .border(
                  width = 1.dp,
                  color = if (selected) colors.borderStrong else colors.borderSubtle,
                  shape = shape,
                )
                .clickable { onSelectRoutingMode(mode) }
                .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs)
                .testTag("routing_mode_${mode.name.lowercase()}"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(
              selected = selected,
              onClick = { onSelectRoutingMode(mode) },
              colors =
                RadioButtonDefaults.colors(
                  selectedColor = colors.textPrimary,
                  unselectedColor = colors.textMuted,
                ),
            )
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = mode.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
              )
              Text(
                text = mode.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
          }
        }
      }
    }

    // 2. Priority Fallback List
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Priority Fallback Queue (${policy.priorityOrder.size})",
        subtitle =
          "Used in Priority mode and as preferred fallback ordering when a primary model is unavailable.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      if (policy.priorityOrder.isEmpty()) {
        Text(
          text =
            "No explicit priority entries configured yet. Add models below to define a custom fallback sequence.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
          modifier = Modifier.testTag("priority_queue_empty_text"),
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          policy.priorityOrder.forEachIndexed { idx, entry ->
            val shape = RoundedCornerShape(OasisRadii.sm)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(1.dp, colors.borderSubtle, shape)
                  .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
                  .testTag("priority_queue_item_$idx"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              SmallMetaBadge(label = "#${idx + 1}", highlighted = idx == 0)
              Spacer(Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = entry.displayLabel,
                  style = MaterialTheme.typography.bodyMedium,
                  color = colors.textPrimary,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = entry.modelId,
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              IconButton(
                onClick = { onMovePriorityEntry(entry.key, -1) },
                enabled = idx > 0,
                modifier = Modifier.size(48.dp).testTag("priority_move_up_$idx"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ArrowUpward,
                  contentDescription = "Move priority entry up",
                  tint = if (idx > 0) colors.textPrimary else colors.textMuted,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = { onMovePriorityEntry(entry.key, 1) },
                enabled = idx < policy.priorityOrder.lastIndex,
                modifier = Modifier.size(48.dp).testTag("priority_move_down_$idx"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ArrowDownward,
                  contentDescription = "Move priority entry down",
                  tint =
                    if (idx < policy.priorityOrder.lastIndex) colors.textPrimary
                    else colors.textMuted,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = { onRemovePriorityEntry(entry.key) },
                modifier = Modifier.size(48.dp).testTag("priority_remove_$idx"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.DeleteOutline,
                  contentDescription = "Remove from priority list",
                  tint = colors.statusError,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }

      if (availableToAdd.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        val activeChoice = pendingAddOption ?: availableToAdd.first()
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisDropdownSelector(
            label = "Add Model to Queue",
            selectedOption = activeChoice,
            options = availableToAdd,
            optionLabel = { it.displayLabel },
            onSelectOption = { pendingAddOption = it },
            modifier = Modifier.weight(1f).testTag("priority_add_model_dropdown"),
          )
          OasisButton(
            onClick = { onAddPriorityEntry(activeChoice) },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("priority_add_model_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add")
          }
        }
      }
    }

    // 3. Controlled Failover Settings
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Failover Controls",
        subtitle =
          "Auth errors (401/403) mark a key invalid immediately. Failover tries only healthy backup keys or eligible fallback models.",
      )
      Spacer(Modifier.height(OasisSpacing.xs))

      OasisSwitchRow(
        title = "Automatic failover in routed modes",
        description = "Applies to Automatic, Priority, and Task-Based routing on 429, 5xx, or network timeouts.",
        checked = policy.allowFailoverInAutomaticModes,
        onCheckedChange = { checked ->
          onSavePolicy(policy.copy(allowFailoverInAutomaticModes = checked))
        },
        modifier = Modifier.testTag("failover_auto_switch"),
      )

      OasisSwitchRow(
        title = "Allow failover in Manual mode",
        description = "Off by default to prevent unexpected model switching when a specific model was chosen.",
        checked = policy.allowManualModeFailover,
        onCheckedChange = { checked ->
          onSavePolicy(policy.copy(allowManualModeFailover = checked))
        },
        modifier = Modifier.testTag("failover_manual_switch"),
      )

      OasisSwitchRow(
        title = "Rotate backup API keys on same endpoint",
        description = "Uses configured enabled keys in priority order when one key hits rate limits or auth errors.",
        checked = policy.allowKeyFailover,
        onCheckedChange = { checked ->
          onSavePolicy(policy.copy(allowKeyFailover = checked))
        },
        modifier = Modifier.testTag("failover_key_switch"),
      )

      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Max Retry / Failover Attempts",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
          )
          Text(
            text = "Strict upper bound per AI turn (${policy.maxFailoverAttempts})",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = {
              onSavePolicy(
                policy.copy(maxFailoverAttempts = (policy.maxFailoverAttempts - 1).coerceIn(1, 6))
              )
            },
            enabled = policy.maxFailoverAttempts > 1,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("failover_max_minus"),
          ) {
            Text("-")
          }
          Text(
            text = "${policy.maxFailoverAttempts}",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 6.dp).testTag("failover_max_value"),
          )
          OasisButton(
            onClick = {
              onSavePolicy(
                policy.copy(maxFailoverAttempts = (policy.maxFailoverAttempts + 1).coerceIn(1, 6))
              )
            },
            enabled = policy.maxFailoverAttempts < 6,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("failover_max_plus"),
          ) {
            Text("+")
          }
        }
      }
    }

    // 4. Local Usage & Estimated Spend Warning Thresholds
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Usage & Estimated Cost Thresholds",
        subtitle =
          "Optional local warning alerts based on tracked tokens and configured model rates (not provider billing limits).",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = tokenThresholdInput,
          onValueChange = { tokenThresholdInput = it.filter { ch -> ch.isDigit() } },
          label = "Token Warning Threshold",
          placeholder = "e.g., 250000",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "budget_token_threshold_input",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = costThresholdInput,
          onValueChange = { costThresholdInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
          label = "Est. Spend Alert (USD)",
          placeholder = "e.g., 5.00",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          inputTestTag = "budget_cost_threshold_input",
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = {
            tokenThresholdInput = ""
            costThresholdInput = ""
            onSavePolicy(policy.copy(tokenWarningThreshold = null, estimatedSpendWarningUsd = null))
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("budget_clear_button"),
        ) {
          Text("Clear")
        }
        OasisButton(
          onClick = {
            val tokens = tokenThresholdInput.trim().toLongOrNull()?.takeIf { it > 0L }
            val usd = costThresholdInput.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
            onSavePolicy(policy.copy(tokenWarningThreshold = tokens, estimatedSpendWarningUsd = usd))
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("budget_save_button"),
        ) {
          Text("Save Thresholds")
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderHealthOverviewPanel(
  providers: List<AIProvider>,
  testingConfigIds: Set<String>,
  onTestConfig: (configId: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val now = System.currentTimeMillis()
  val allConfigs = providers.flatMap { it.configs }
  val rateLimitedCount =
    allConfigs.count { cfg ->
      cfg.connectionStatus == ProviderConnectionStatus.RATE_LIMITED ||
        (cfg.diagnostics.rateLimitResetEpochMs != null && cfg.diagnostics.rateLimitResetEpochMs > now)
    }
  val connectedCount =
    allConfigs.count { it.enabled && it.connectionStatus == ProviderConnectionStatus.CONNECTED }

  Column(
    modifier = modifier.fillMaxWidth().testTag("providers_health_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Provider & Model Health Overview",
        subtitle =
          "Reflects real connection tests and workspace execution telemetry (no background polling).",
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        SmallMetaBadge(label = "${providers.size} Provider(s)")
        SmallMetaBadge(label = "$connectedCount Connected Config(s)", highlighted = connectedCount > 0)
        if (rateLimitedCount > 0) {
          SmallMetaBadge(label = "$rateLimitedCount Rate-Limited")
        }
      }
    }

    if (providers.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.HealthAndSafety,
        title = "No providers to inspect",
        description = "Add an AI provider configuration to monitor connection health, rate limits, and model availability.",
      )
    } else {
      providers.forEach { provider ->
        OasisSurfacePanel(
          modifier = Modifier.fillMaxWidth().testTag("health_provider_${provider.id}"),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = provider.name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text =
                  if (provider.enabled) "${provider.configs.size} config(s) · ${provider.models.size} model(s)"
                  else "Disabled by user",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
            ProviderStatusBadge(status = provider.effectiveStatus)
          }

          Spacer(Modifier.height(OasisSpacing.xs))

          provider.configs.forEach { cfg ->
            val shape = RoundedCornerShape(OasisRadii.sm)
            val cooldownSec =
              cfg.diagnostics.rateLimitResetEpochMs?.let { ((it - now) / 1000L).coerceAtLeast(0L) }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(1.dp, colors.borderSubtle, shape)
                  .padding(OasisSpacing.sm)
                  .testTag("health_config_${cfg.id}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = cfg.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary,
                  )
                  Text(
                    text = cfg.baseUrl,
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                OasisButton(
                  onClick = { onTestConfig(cfg.id) },
                  enabled = cfg.enabled && cfg.id !in testingConfigIds,
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("health_test_config_${cfg.id}"),
                ) {
                  Icon(
                    Icons.Outlined.NetworkCheck,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(Modifier.width(4.dp))
                  Text(if (cfg.id in testingConfigIds) "Testing…" else "Test")
                }
              }

              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                ProviderStatusBadge(status = cfg.connectionStatus)
                cfg.diagnostics.lastLatencyMs?.let { SmallMetaBadge(label = "${it}ms") }
                if (cooldownSec != null && cooldownSec > 0L) {
                  SmallMetaBadge(
                    label = "Cooldown ~${cooldownSec}s",
                    modifier = Modifier.testTag("health_cooldown_${cfg.id}"),
                  )
                }
                cfg.diagnostics.rateLimitRemainingRequests?.let {
                  SmallMetaBadge(label = "$it req left")
                }
                cfg.diagnostics.rateLimitRemainingTokens?.let {
                  SmallMetaBadge(label = "$it tok left")
                }
                if (cfg.diagnostics.consecutiveFailures > 0) {
                  SmallMetaBadge(label = "${cfg.diagnostics.consecutiveFailures} fail(s)")
                }
              }

              Text(
                text =
                  "Last OK: ${formatShortTime(cfg.diagnostics.lastSuccessfulTestEpochMs)} · " +
                    "Last Err: ${formatShortTime(cfg.diagnostics.lastFailedTestEpochMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )

              if (!cfg.diagnostics.lastErrorMessage.isNullOrBlank()) {
                Text(
                  text = cfg.diagnostics.lastErrorMessage,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.statusError,
                )
              }

              if (cfg.apiKeys.isNotEmpty()) {
                HorizontalDivider(color = colors.divider)
                Text(
                  text = "API Keys (${cfg.apiKeys.size})",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textSecondary,
                )
                cfg.apiKeys.sortedBy { it.priority }.forEach { key ->
                  val keyCooldown =
                    key.rateLimitResetEpochMs?.let { ((it - now) / 1000L).coerceAtLeast(0L) }
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(
                      text =
                        buildString {
                          append("#${key.priority + 1} ${key.label} (${key.maskedKey ?: "••••"})")
                          if (!key.enabled) append(" · Disabled")
                          if (keyCooldown != null && keyCooldown > 0L) append(" · ~${keyCooldown}s")
                        },
                      style = MaterialTheme.typography.labelSmall,
                      color = colors.textSecondary,
                      modifier = Modifier.weight(1f),
                    )
                    ProviderStatusBadge(
                      status = if (key.enabled) key.connectionStatus else ProviderConnectionStatus.DISABLED,
                    )
                  }
                }
              }

              val cfgModels = provider.models.filter { it.configId == cfg.id }
              if (cfgModels.isNotEmpty()) {
                HorizontalDivider(color = colors.divider)
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  cfgModels.forEach { model ->
                    val statusTag = if (model.enabled) model.modelId else "${model.modelId} (off)"
                    SmallMetaBadge(label = statusTag, highlighted = model.isDefault && model.enabled)
                  }
                }
              }
            }
            Spacer(Modifier.height(6.dp))
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsageAndHistoryPanel(
  usageSummary: AggregatedUsageSummary,
  historyRecords: List<AiRequestHistoryRecord>,
  providers: List<AIProvider> = emptyList(),
  showProjectFilter: Boolean = false,
  selectedProjectFilter: String? = null,
  selectedProviderFilter: String? = null,
  selectedStatusFilter: RequestExecutionStatus? = null,
  confirmDestructiveActions: Boolean = true,
  onSelectProjectFilter: (String?) -> Unit = {},
  onSelectProviderFilter: (String?) -> Unit = {},
  onSelectStatusFilter: (RequestExecutionStatus?) -> Unit = {},
  onClearHistory: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var breakdownTab by remember { mutableStateOf(0) } // 0 = Provider, 1 = Model, 2 = Project
  var showClearConfirm by remember { mutableStateOf(false) }

  val projectOptions =
    remember(historyRecords) {
      historyRecords
        .mapNotNull { r ->
          val pid = r.projectId ?: return@mapNotNull null
          pid to (r.projectName ?: pid)
        }
        .distinctBy { it.first }
    }

  Column(
    modifier = modifier.fillMaxWidth().testTag("usage_and_history_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 1. Optional Budget Alert Banner
    if (usageSummary.budgetAlert.hasTokenWarning || usageSummary.budgetAlert.hasCostWarning) {
      val shape = RoundedCornerShape(OasisRadii.md)
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.statusWarningSurface, shape)
            .border(1.dp, colors.statusWarning, shape)
            .padding(OasisSpacing.sm)
            .testTag("usage_budget_alert_banner"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
            text = "Usage Threshold Warning",
            style = MaterialTheme.typography.titleSmall,
            color = colors.statusWarning,
            fontWeight = FontWeight.SemiBold,
          )
        }
        usageSummary.budgetAlert.tokenWarningMessage?.let {
          Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
        }
        usageSummary.budgetAlert.costWarningMessage?.let {
          Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
        }
      }
    }

    // 2. Aggregated Usage & Cost Summary Card
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("usage_summary_card"),
    ) {
      OasisSectionHeading(
        title = "Token Usage & Cost Summary",
        subtitle =
          "Separates provider-reported tokens from char-based estimates. Cost is calculated strictly from configured model rates.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        UsageKpiBox(
          title = "Actual Tokens",
          value = formatCompactNumber(usageSummary.actualTokensTotal),
          caption = "Provider reported",
          modifier = Modifier.weight(1f).testTag("usage_kpi_actual_tokens"),
        )
        UsageKpiBox(
          title = "Estimated Tokens",
          value = formatCompactNumber(usageSummary.estimatedTokensTotal),
          caption = "Fallback estimate",
          modifier = Modifier.weight(1f).testTag("usage_kpi_estimated_tokens"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        val costText =
          usageSummary.estimatedTotalCostUsd?.let { String.format(Locale.US, "$%.4f", it) }
            ?: "Rate Not Set"
        UsageKpiBox(
          title = "Estimated Cost",
          value = costText,
          caption =
            if (usageSummary.costUnavailableCount > 0 && usageSummary.costAvailableCount > 0) {
              "${usageSummary.costAvailableCount} priced · ${usageSummary.costUnavailableCount} unpriced"
            } else if (usageSummary.estimatedTotalCostUsd != null) {
              "From configured rates"
            } else {
              "No model rates configured"
            },
          modifier = Modifier.weight(1f).testTag("usage_kpi_estimated_cost"),
        )
        UsageKpiBox(
          title = "Requests",
          value = "${usageSummary.totalRequests}",
          caption =
            "${usageSummary.succeededRequests} ok · ${usageSummary.failedRequests} err · ${usageSummary.fallbackRequests} failover",
          modifier = Modifier.weight(1f).testTag("usage_kpi_requests"),
        )
      }
    }

    // 3. Breakdowns by Provider / Model / Project
    if (usageSummary.totalRequests > 0) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("usage_breakdown_card")) {
        Text(
          text = "Usage Breakdown",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OasisPillChip(
            label = "By Provider",
            selected = breakdownTab == 0,
            onClick = { breakdownTab = 0 },
            modifier = Modifier.testTag("usage_breakdown_provider_tab"),
          )
          OasisPillChip(
            label = "By Model",
            selected = breakdownTab == 1,
            onClick = { breakdownTab = 1 },
            modifier = Modifier.testTag("usage_breakdown_model_tab"),
          )
          if (showProjectFilter && usageSummary.byProject.isNotEmpty()) {
            OasisPillChip(
              label = "By Project",
              selected = breakdownTab == 2,
              onClick = { breakdownTab = 2 },
              modifier = Modifier.testTag("usage_breakdown_project_tab"),
            )
          }
        }
        Spacer(Modifier.height(OasisSpacing.xs))

        val rows: List<UsageBreakdownRow> =
          when (breakdownTab) {
            1 -> usageSummary.byModel
            2 -> usageSummary.byProject
            else -> usageSummary.byProvider
          }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          rows.forEach { row ->
            val shape = RoundedCornerShape(OasisRadii.sm)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(1.dp, colors.borderSubtle, shape)
                  .padding(OasisSpacing.sm),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = row.label,
                  style = MaterialTheme.typography.bodyMedium,
                  color = colors.textPrimary,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (row.secondaryLabel.isNotBlank()) {
                  Text(
                    text = row.secondaryLabel,
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                Text(
                  text =
                    "${row.requestCount} req · Actual: ${formatCompactNumber(row.actualTokens)} · Est: ${formatCompactNumber(row.estimatedTokens)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textSecondary,
                )
              }
              val rowCost =
                row.estimatedCostUsd?.let {
                  val suffix = if (row.hasPartialRates) " (part)" else " est"
                  String.format(Locale.US, "$%.4f%s", it, suffix)
                } ?: "No rate"
              Text(
                text = rowCost,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }

    // 4. Request History Filters & Privacy-Safe Records
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Request History (${historyRecords.size})",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Text(
            text =
              "Privacy-safe log: records routing, tokens, latency & status only — never prompts, source code, or raw API keys.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        if (historyRecords.isNotEmpty() || selectedStatusFilter != null || selectedProviderFilter != null || selectedProjectFilter != null) {
          OasisButton(
            onClick = {
              if (confirmDestructiveActions) showClearConfirm = true else onClearHistory()
            },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("history_clear_button"),
          ) {
            Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Clear")
          }
        }
      }

      Spacer(Modifier.height(OasisSpacing.xs))

      // Status Filter Chips
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OasisPillChip(
          label = "All Statuses",
          selected = selectedStatusFilter == null,
          onClick = { onSelectStatusFilter(null) },
          modifier = Modifier.testTag("history_filter_status_all"),
        )
        RequestExecutionStatus.entries.forEach { st ->
          OasisPillChip(
            label = st.displayLabel,
            selected = selectedStatusFilter == st,
            onClick = { onSelectStatusFilter(if (selectedStatusFilter == st) null else st) },
            modifier = Modifier.testTag("history_filter_status_${st.name.lowercase()}"),
          )
        }
      }

      if (providers.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        val providerOptions = listOf<String?>(null) + providers.map { it.id }
        val providerNameMap = providers.associate { it.id to it.name }
        OasisDropdownSelector(
          label = "Filter by Provider",
          selectedOption = selectedProviderFilter,
          options = providerOptions,
          optionLabel = { id -> if (id == null) "All Providers" else (providerNameMap[id] ?: id) },
          onSelectOption = onSelectProviderFilter,
          modifier = Modifier.testTag("history_filter_provider_dropdown"),
        )
      }

      if (showProjectFilter && projectOptions.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        val projectIds = listOf<String?>(null) + projectOptions.map { it.first }
        val projectMap = projectOptions.toMap()
        OasisDropdownSelector(
          label = "Filter by Project",
          selectedOption = selectedProjectFilter,
          options = projectIds,
          optionLabel = { id -> if (id == null) "All Projects" else (projectMap[id] ?: id) },
          onSelectOption = onSelectProjectFilter,
          modifier = Modifier.testTag("history_filter_project_dropdown"),
        )
      }
    }

    if (historyRecords.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.History,
        title = "No AI requests recorded",
        description =
          "Send a prompt from a project AI Assist workspace to inspect routing decisions, failover hops, token usage, and estimated cost.",
        modifier = Modifier.testTag("history_empty_state"),
      )
    } else {
      historyRecords.forEach { record ->
        RequestHistoryRecordCard(record = record)
      }
    }
  }

  if (showClearConfirm) {
    OasisConfirmationDialog(
      title = "Clear request history?",
      message = "Remove stored routing, usage, and request history records permanently?",
      confirmLabel = "Clear",
      destructive = true,
      onDismiss = { showClearConfirm = false },
      onConfirm = {
        showClearConfirm = false
        onClearHistory()
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestHistoryRecordCard(record: AiRequestHistoryRecord) {
  val colors = OasisTheme.colors
  val statusColor =
    when (record.status) {
      RequestExecutionStatus.SUCCEEDED -> colors.statusSuccess
      RequestExecutionStatus.FAILED -> colors.statusError
      RequestExecutionStatus.CANCELLED -> colors.statusWarning
    }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("history_record_${record.id}"),
    borderColor =
      if (record.status == RequestExecutionStatus.FAILED) colors.statusError.copy(alpha = 0.6f)
      else colors.borderSubtle,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "${record.providerName} · ${record.modelId}",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val sub =
          buildString {
            append(record.configLabel)
            if (!record.apiKeyLabel.isNullOrBlank()) append(" · Key: ${record.apiKeyLabel}")
            if (!record.projectName.isNullOrBlank()) append(" · ${record.projectName}")
          }
        Text(
          text = sub,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(8.dp))
      Text(
        text = record.status.displayLabel,
        style = MaterialTheme.typography.labelSmall,
        color = statusColor,
        fontWeight = FontWeight.SemiBold,
      )
    }

    Spacer(Modifier.height(6.dp))

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SmallMetaBadge(label = record.routingMode.shortLabel)
      SmallMetaBadge(label = record.taskType.shortLabel)
      SmallMetaBadge(label = "${record.durationMs}ms")
      val tokenLabel =
        if (record.totalTokens != null) {
          "${record.totalTokens} tok (${record.usageSource.displayLabel})"
        } else {
          "Usage: ${record.usageSource.displayLabel}"
        }
      SmallMetaBadge(label = tokenLabel)
      val costLabel =
        record.estimatedCostUsd?.let {
          String.format(Locale.US, "$%.4f Est.", it)
        } ?: record.costSource.displayLabel
      SmallMetaBadge(label = costLabel)
      if (record.fallbackOccurred) {
        SmallMetaBadge(label = "Failover", highlighted = true)
      }
    }

    if (record.selectionReason.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.AutoAwesome,
          contentDescription = null,
          tint = colors.textMuted,
          modifier = Modifier.size(13.dp),
        )
        Text(
          text = record.selectionReason,
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )
      }
    }

    if (record.fallbackOccurred && !record.fallbackSummary.isNullOrBlank()) {
      Spacer(Modifier.height(4.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.SwapHoriz,
          contentDescription = null,
          tint = colors.statusWarning,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = record.fallbackSummary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusWarning,
        )
      }
    }

    if (!record.errorMessage.isNullOrBlank()) {
      Spacer(Modifier.height(4.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.ErrorOutline,
          contentDescription = null,
          tint = colors.statusError,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = record.errorMessage,
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusError,
        )
      }
    }

    Spacer(Modifier.height(4.dp))
    Text(
      text = formatShortTime(record.createdAtEpochMs),
      style = MaterialTheme.typography.labelSmall,
      color = colors.textMuted,
    )
  }
}

@Composable
private fun UsageKpiBox(
  title: String,
  value: String,
  caption: String,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(colors.surfaceSecondary, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.sm),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = colors.textMuted,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.titleMedium,
      color = colors.textPrimary,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = caption,
      style = MaterialTheme.typography.labelSmall,
      color = colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private fun formatShortTime(epochMs: Long?): String {
  if (epochMs == null || epochMs <= 0L) return "Never"
  return runCatching {
      SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
    }
    .getOrDefault(epochMs.toString())
}

private fun formatCompactNumber(value: Long): String =
  when {
    value >= 1_000_000L -> String.format(Locale.US, "%.2fM", value / 1_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
  }
