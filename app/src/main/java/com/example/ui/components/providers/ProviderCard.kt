package com.example.ui.components.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import com.example.domain.model.AIProvider
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderModel
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderCard(
  provider: AIProvider,
  testingConfigIds: Set<String>,
  discoveringConfigIds: Set<String>,
  onToggleProviderEnabled: (Boolean) -> Unit,
  onEditProvider: () -> Unit,
  onDeleteProvider: () -> Unit,
  onAddConfig: () -> Unit,
  onEditConfig: (ProviderApiConfig) -> Unit,
  onDeleteConfig: (ProviderApiConfig) -> Unit,
  onToggleConfigEnabled: (ProviderApiConfig, Boolean) -> Unit,
  onTestConfig: (ProviderApiConfig) -> Unit,
  onDiscoverModelsForConfig: (ProviderApiConfig) -> Unit,
  onAddModel: (configId: String) -> Unit,
  onEditModel: (ProviderModel) -> Unit,
  onDeleteModel: (ProviderModel) -> Unit,
  onSetDefaultModel: (ProviderModel) -> Unit,
  modifier: Modifier = Modifier,
  testingKeyIds: Set<String> = emptySet(),
  onAddApiKey: (ProviderApiConfig) -> Unit = {},
  onTestApiKey: (ProviderApiKeyEntry) -> Unit = {},
  onToggleApiKeyEnabled: (ProviderApiKeyEntry, Boolean) -> Unit = { _, _ -> },
  onMoveApiKeyPriority: (ProviderApiKeyEntry, Int) -> Unit = { _, _ -> },
  onDeleteApiKey: (ProviderApiKeyEntry) -> Unit = {},
  onToggleModelEnabled: (ProviderModel, Boolean) -> Unit = { _, _ -> },
) {
  val colors = OasisTheme.colors

  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth().testTag("provider_card_${provider.id}"),
  ) {
    // Provider Header Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = provider.name,
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          ProviderStatusBadge(status = provider.effectiveStatus)
          SmallMetaBadge(label = provider.preset.displayName)
          SmallMetaBadge(label = "${provider.configs.size} config(s)")
          SmallMetaBadge(label = "${provider.models.size} model(s)")
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = onEditProvider,
          modifier = Modifier.size(48.dp).testTag("edit_provider_${provider.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = "Edit provider ${provider.name}",
            tint = colors.textSecondary,
          )
        }
        IconButton(
          onClick = onDeleteProvider,
          modifier = Modifier.size(48.dp).testTag("delete_provider_${provider.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = "Delete provider ${provider.name}",
            tint = colors.statusError,
          )
        }
        Switch(
          checked = provider.enabled,
          onCheckedChange = onToggleProviderEnabled,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = colors.buttonPrimaryText,
              checkedTrackColor = colors.buttonPrimaryBg,
              uncheckedThumbColor = colors.textSecondary,
              uncheckedTrackColor = colors.surfaceInteractive,
              uncheckedBorderColor = colors.borderStrong,
            ),
          modifier = Modifier.testTag("toggle_provider_${provider.id}"),
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.sm))

    // API Configurations Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "API Configurations (${provider.configs.size})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      OasisButton(
        onClick = onAddConfig,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("add_config_button_${provider.id}"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Config")
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    provider.configs.forEach { config ->
      val configModels = remember(provider.models, config.id) {
        provider.models.filter { it.configId == config.id }
      }
      ApiConfigBlock(
        config = config,
        configModels = configModels,
        isTesting = config.id in testingConfigIds,
        isDiscovering = config.id in discoveringConfigIds,
        testingKeyIds = testingKeyIds,
        allowDeleteConfig = provider.configs.size > 1,
        onEditConfig = { onEditConfig(config) },
        onDeleteConfig = { onDeleteConfig(config) },
        onToggleEnabled = { onToggleConfigEnabled(config, it) },
        onTestConnection = { onTestConfig(config) },
        onDiscoverModels = { onDiscoverModelsForConfig(config) },
        onAddApiKey = { onAddApiKey(config) },
        onTestApiKey = onTestApiKey,
        onToggleApiKeyEnabled = onToggleApiKeyEnabled,
        onMoveApiKeyPriority = onMoveApiKeyPriority,
        onDeleteApiKey = onDeleteApiKey,
        onAddModel = { onAddModel(config.id) },
        onEditModel = onEditModel,
        onDeleteModel = onDeleteModel,
        onSetDefaultModel = onSetDefaultModel,
        onToggleModelEnabled = onToggleModelEnabled,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApiConfigBlock(
  config: ProviderApiConfig,
  configModels: List<ProviderModel>,
  isTesting: Boolean,
  isDiscovering: Boolean,
  testingKeyIds: Set<String>,
  allowDeleteConfig: Boolean,
  onEditConfig: () -> Unit,
  onDeleteConfig: () -> Unit,
  onToggleEnabled: (Boolean) -> Unit,
  onTestConnection: () -> Unit,
  onDiscoverModels: () -> Unit,
  onAddApiKey: () -> Unit,
  onTestApiKey: (ProviderApiKeyEntry) -> Unit,
  onToggleApiKeyEnabled: (ProviderApiKeyEntry, Boolean) -> Unit,
  onMoveApiKeyPriority: (ProviderApiKeyEntry, Int) -> Unit,
  onDeleteApiKey: (ProviderApiKeyEntry) -> Unit,
  onAddModel: () -> Unit,
  onEditModel: (ProviderModel) -> Unit,
  onDeleteModel: (ProviderModel) -> Unit,
  onSetDefaultModel: (ProviderModel) -> Unit,
  onToggleModelEnabled: (ProviderModel, Boolean) -> Unit,
) {
  val colors = OasisTheme.colors
  var diagnosticsExpanded by remember { mutableStateOf(false) }
  var apiKeysExpanded by remember { mutableStateOf(false) }
  val shape = RoundedCornerShape(OasisRadii.md)

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.surfaceSecondary, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.sm)
        .testTag("config_card_${config.id}"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = config.label,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = config.baseUrl,
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Switch(
        checked = config.enabled,
        onCheckedChange = onToggleEnabled,
        colors =
          SwitchDefaults.colors(
            checkedThumbColor = colors.buttonPrimaryText,
            checkedTrackColor = colors.buttonPrimaryBg,
            uncheckedThumbColor = colors.textSecondary,
            uncheckedTrackColor = colors.surfaceInteractive,
            uncheckedBorderColor = colors.borderStrong,
          ),
        modifier = Modifier.testTag("toggle_config_${config.id}"),
      )
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      ProviderStatusBadge(status = config.connectionStatus)
      SmallMetaBadge(label = config.adapterType.displayName)
      if (config.effectiveHasApiKey) {
        val countLabel = if (config.apiKeys.size > 1) " (${config.apiKeys.size})" else ""
        SmallMetaBadge(label = "Key ${config.effectiveMaskedApiKey ?: "••••"}$countLabel")
      } else {
        SmallMetaBadge(label = "No API Key")
      }
      val cooldownSec =
        config.diagnostics.rateLimitResetEpochMs?.let {
          ((it - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        }
      if (cooldownSec != null && cooldownSec > 0L) {
        SmallMetaBadge(label = "Cooldown ~${cooldownSec}s")
      }
      config.diagnostics.rateLimitRemainingRequests?.let {
        SmallMetaBadge(label = "$it req left")
      }
      if (config.customHeaders.isNotEmpty()) {
        SmallMetaBadge(label = "${config.customHeaders.size} header(s)")
      }
    }

    // Action Bar for Configuration
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisButton(
        onClick = onTestConnection,
        style = OasisButtonStyle.Primary,
        enabled = !isTesting && config.enabled,
        modifier = Modifier.testTag("test_config_button_${config.id}"),
      ) {
        Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(if (isTesting) "Testing…" else "Test")
      }

      if (config.adapterType.supportsModelDiscovery) {
        OasisButton(
          onClick = onDiscoverModels,
          style = OasisButtonStyle.Secondary,
          enabled = !isDiscovering && config.enabled,
          modifier = Modifier.testTag("discover_config_button_${config.id}"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(if (isDiscovering) "Fetching…" else "Discover")
        }
      }

      OasisButton(
        onClick = onEditConfig,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("edit_config_button_${config.id}"),
      ) {
        Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Edit / Key")
      }

      if (allowDeleteConfig) {
        OasisButton(
          onClick = onDeleteConfig,
          style = OasisButtonStyle.Destructive,
          modifier = Modifier.testTag("delete_config_button_${config.id}"),
        ) {
          Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete configuration", modifier = Modifier.size(16.dp))
        }
      }
    }

    // Diagnostics Toggle & Panel
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(OasisRadii.sm))
          .clickable { diagnosticsExpanded = !diagnosticsExpanded }
          .padding(vertical = 4.dp)
          .testTag("diagnostics_toggle_${config.id}"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val latencyText = config.diagnostics.lastLatencyMs?.let { " · ${it} ms" }.orEmpty()
      Text(
        text = "Diagnostics (${config.diagnostics.selectedAdapter.displayName}$latencyText)",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary,
      )
      Icon(
        imageVector =
          if (diagnosticsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
        contentDescription = "Toggle diagnostics",
        tint = colors.textSecondary,
        modifier = Modifier.size(18.dp),
      )
    }

    if (diagnosticsExpanded) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.sm))
            .background(colors.surfacePrimary)
            .padding(OasisSpacing.sm)
            .testTag("diagnostics_panel_${config.id}"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        DiagnosticRow(
          "Last Successful Test",
          formatTimestamp(config.diagnostics.lastSuccessfulTestEpochMs),
        )
        DiagnosticRow(
          "Last Failed Test",
          formatTimestamp(config.diagnostics.lastFailedTestEpochMs),
        )
        DiagnosticRow(
          "Selected Adapter",
          config.diagnostics.selectedAdapter.displayName,
        )
        DiagnosticRow(
          "Streaming Compatible",
          if (config.diagnostics.selectedAdapter.supportsStreaming) "Yes" else "No",
        )
        DiagnosticRow(
          "Configured Models",
          "${configModels.size}",
        )
        config.diagnostics.lastErrorCategory?.let { cat ->
          DiagnosticRow("Error Category", cat.displayName)
        }
        config.diagnostics.lastErrorMessage?.let { msg ->
          Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusError,
          )
        }
      }
    }

    // API Keys scoped to this config (collapsible to keep models accessible on small viewports)
    HorizontalDivider(color = colors.divider)
    val sortedKeys = remember(config.apiKeys) { config.apiKeys.sortedBy { it.priority } }
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier =
          Modifier
            .weight(1f)
            .clip(RoundedCornerShape(OasisRadii.sm))
            .clickable { apiKeysExpanded = !apiKeysExpanded }
            .padding(vertical = 4.dp)
            .testTag("api_keys_toggle_${config.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "API Keys (${config.apiKeys.size})",
          style = MaterialTheme.typography.labelLarge,
          color = colors.textPrimary,
        )
        Icon(
          imageVector =
            if (apiKeysExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
          contentDescription = "Toggle API keys",
          tint = colors.textSecondary,
          modifier = Modifier.size(18.dp),
        )
      }
      OasisButton(
        onClick = onAddApiKey,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("add_key_button_${config.id}"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Key")
      }
    }

    if (apiKeysExpanded) {
      if (sortedKeys.isEmpty()) {
        Text(
          text = "No extra key entries added. Add a key here or via Edit / Key.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      } else {
      sortedKeys.forEachIndexed { idx, keyEntry ->
        val isTestingKey = keyEntry.id in testingKeyIds
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.surfacePrimary)
              .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs)
              .testTag("api_key_row_${keyEntry.id}"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "#${idx + 1} · ${keyEntry.label}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = keyEntry.maskedKey ?: "••••",
                style = OasisCodeTypography.codeSmall,
                color = colors.textSecondary,
              )
            }
            Switch(
              checked = keyEntry.enabled,
              onCheckedChange = { onToggleApiKeyEnabled(keyEntry, it) },
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = colors.buttonPrimaryText,
                  checkedTrackColor = colors.buttonPrimaryBg,
                  uncheckedThumbColor = colors.textSecondary,
                  uncheckedTrackColor = colors.surfaceInteractive,
                  uncheckedBorderColor = colors.borderStrong,
                ),
              modifier = Modifier.testTag("toggle_key_${keyEntry.id}"),
            )
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            ProviderStatusBadge(
              status =
                if (keyEntry.enabled) keyEntry.connectionStatus
                else ProviderConnectionStatus.DISABLED,
            )
            keyEntry.lastLatencyMs?.let { SmallMetaBadge(label = "${it}ms") }
            keyEntry.rateLimitRemainingRequests?.let { SmallMetaBadge(label = "$it req left") }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            OasisButton(
              onClick = { onTestApiKey(keyEntry) },
              enabled = keyEntry.enabled && config.enabled && !isTestingKey,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("test_key_button_${keyEntry.id}"),
            ) {
              Icon(
                Icons.Outlined.NetworkCheck,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
              )
              Spacer(Modifier.width(4.dp))
              Text(if (isTestingKey) "Testing…" else "Test Key")
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = { onMoveApiKeyPriority(keyEntry, -1) },
                enabled = idx > 0,
                modifier = Modifier.size(48.dp).testTag("move_key_up_${keyEntry.id}"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ArrowUpward,
                  contentDescription = "Move key higher priority",
                  tint = if (idx > 0) colors.textPrimary else colors.textMuted,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = { onMoveApiKeyPriority(keyEntry, 1) },
                enabled = idx < sortedKeys.lastIndex,
                modifier = Modifier.size(48.dp).testTag("move_key_down_${keyEntry.id}"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ArrowDownward,
                  contentDescription = "Move key lower priority",
                  tint = if (idx < sortedKeys.lastIndex) colors.textPrimary else colors.textMuted,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = { onDeleteApiKey(keyEntry) },
                modifier = Modifier.size(48.dp).testTag("delete_key_${keyEntry.id}"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.DeleteOutline,
                  contentDescription = "Remove API key ${keyEntry.label}",
                  tint = colors.statusError,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }
    }
    }

    // Models scoped to this config
    HorizontalDivider(color = colors.divider)
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Models (${configModels.size})",
        style = MaterialTheme.typography.labelLarge,
        color = colors.textPrimary,
      )
      OasisButton(
        onClick = onAddModel,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("add_model_button_${config.id}"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Model")
      }
    }

    if (configModels.isEmpty()) {
      Text(
        text = "No models configured for this endpoint. Add a manual model ID or tap Discover.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    } else {
      configModels.forEach { model ->
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.surfacePrimary)
              .border(
                width = 1.dp,
                color = if (model.isDefault) colors.borderStrong else colors.borderSubtle,
                shape = RoundedCornerShape(OasisRadii.sm),
              )
              .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs)
              .testTag("model_row_${model.modelId}"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = model.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = if (model.enabled) colors.textPrimary else colors.textMuted,
                fontWeight = FontWeight.Medium,
              )
              if (model.displayName != model.modelId) {
                Text(
                  text = model.modelId,
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textSecondary,
                )
              }
            }
            Switch(
              checked = model.enabled,
              onCheckedChange = { onToggleModelEnabled(model, it) },
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = colors.buttonPrimaryText,
                  checkedTrackColor = colors.buttonPrimaryBg,
                  uncheckedThumbColor = colors.textSecondary,
                  uncheckedTrackColor = colors.surfaceInteractive,
                  uncheckedBorderColor = colors.borderStrong,
                ),
              modifier = Modifier.testTag("toggle_model_${model.modelId}"),
            )
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            ModelOriginBadge(origin = model.origin)
            if (model.isDefault) {
              SmallMetaBadge(label = "Default", highlighted = true)
            }
            if (!model.enabled) {
              SmallMetaBadge(label = "Disabled")
            }
            SmallMetaBadge(label = "P${model.priorityOrder}")
            model.capabilities.forEach { cap ->
              SmallMetaBadge(label = cap.displayLabel)
            }
            model.contextWindowTokens?.let { tokens ->
              SmallMetaBadge(label = "${tokens / 1000}k ctx")
            }
            if (model.inputCostPer1MTokensUsd != null || model.outputCostPer1MTokensUsd != null) {
              val inCost = model.inputCostPer1MTokensUsd?.let { "$it" } ?: "-"
              val outCost = model.outputCostPer1MTokensUsd?.let { "$it" } ?: "-"
              SmallMetaBadge(label = "$$inCost/$$outCost per 1M")
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
          ) {
            IconButton(
              onClick = { onSetDefaultModel(model) },
              modifier = Modifier.size(48.dp).testTag("set_default_model_${model.modelId}"),
            ) {
              Icon(
                imageVector = if (model.isDefault) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                contentDescription = "Set ${model.displayName} as default",
                tint = if (model.isDefault) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(18.dp),
              )
            }
            IconButton(
              onClick = { onEditModel(model) },
              modifier = Modifier.size(48.dp).testTag("edit_model_${model.modelId}"),
            ) {
              Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "Edit model ${model.displayName}",
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
              )
            }
            IconButton(
              onClick = { onDeleteModel(model) },
              modifier = Modifier.size(48.dp).testTag("delete_model_${model.modelId}"),
            ) {
              Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Remove model ${model.displayName}",
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
  val colors = OasisTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = colors.textMuted,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelSmall,
      color = colors.textPrimary,
    )
  }
}

private fun formatTimestamp(epochMs: Long?): String {
  if (epochMs == null) return "Never"
  return runCatching {
      SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
    }
    .getOrDefault(epochMs.toString())
}
