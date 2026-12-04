package com.example.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lock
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AIProvider
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderOperationResult
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSearchField
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisToastTone
import com.example.ui.components.providers.AddApiKeyDialog
import com.example.ui.components.providers.ProviderCard
import com.example.ui.components.providers.ProviderConfigEditorDialog
import com.example.ui.components.providers.ProviderHealthOverviewPanel
import com.example.ui.components.providers.ProviderMetadataDialog
import com.example.ui.components.providers.ProviderModelEditorDialog
import com.example.ui.components.providers.ProviderRoutingPanel
import com.example.ui.components.providers.UsageAndHistoryPanel
import com.example.ui.state.ProvidersUiState
import com.example.ui.state.ProvidersViewModel
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class ProvidersHubTab(val label: String, val testTag: String) {
  PROVIDERS("Providers", "providers_tab_providers"),
  ROUTING("Routing", "providers_tab_routing"),
  HEALTH("Health", "providers_tab_health"),
  USAGE("Usage & History", "providers_tab_usage"),
}

private sealed interface ActiveProviderDialog {
  data class EditProvider(val provider: AIProvider) : ActiveProviderDialog

  data class AddConfig(val provider: AIProvider) : ActiveProviderDialog

  data class EditConfig(val provider: AIProvider, val config: ProviderApiConfig) : ActiveProviderDialog

  data class AddApiKey(val config: ProviderApiConfig) : ActiveProviderDialog

  data class ConfirmDeleteApiKey(val keyEntry: ProviderApiKeyEntry) : ActiveProviderDialog

  data class AddModel(val provider: AIProvider, val configId: String) : ActiveProviderDialog

  data class EditModel(val model: ProviderModel) : ActiveProviderDialog

  data class ConfirmDeleteProvider(val provider: AIProvider) : ActiveProviderDialog

  data class ConfirmDeleteConfig(val config: ProviderApiConfig) : ActiveProviderDialog
}

@Composable
fun ProvidersScreen(
  uiState: ProvidersUiState,
  providersViewModel: ProvidersViewModel,
  compactDensity: Boolean,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onAddProviderClick: () -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  modifier: Modifier = Modifier,
  onOpenMcpMothership: () -> Unit = {},
) {
  val colors = OasisTheme.colors
  val itemGap = if (compactDensity) OasisSpacing.sm else OasisSpacing.md

  var selectedTab by rememberSaveable { mutableStateOf(ProvidersHubTab.PROVIDERS) }
  var searchQuery by remember { mutableStateOf("") }
  var activeDialog by remember { mutableStateOf<ActiveProviderDialog?>(null) }

  val filteredProviders =
    remember(uiState.providers, searchQuery) {
      val q = searchQuery.trim()
      if (q.isEmpty()) uiState.providers
      else {
        uiState.providers.filter { provider ->
          provider.name.contains(q, ignoreCase = true) ||
            provider.preset.displayName.contains(q, ignoreCase = true) ||
            provider.configs.any {
              it.label.contains(q, ignoreCase = true) || it.baseUrl.contains(q, ignoreCase = true)
            } ||
            provider.models.any {
              it.modelId.contains(q, ignoreCase = true) ||
                it.displayName.contains(q, ignoreCase = true)
            }
        }
      }
    }

  val connectedCount =
    remember(uiState.providers) {
      uiState.providers.count { it.enabled && it.effectiveStatus == ProviderConnectionStatus.CONNECTED }
    }
  val totalModelsCount = remember(uiState.providers) { uiState.providers.sumOf { it.models.size } }

  LazyColumn(
    modifier =
      modifier
        .fillMaxSize()
        .padding(bottom = bottomContentPadding)
        .testTag("screen_providers"),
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
        text = stringResource(R.string.providers_description),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
      )
    }

    // Security & Summary Strip
    item {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = uiState.vaultBackingLabel.ifBlank { "Encrypted Credential Vault" },
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text =
                "${uiState.providers.size} provider(s) · $connectedCount connected · $totalModelsCount model(s) · Mode: ${uiState.routingPolicy.routingMode.shortLabel}",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }

          OasisButton(
            onClick = onAddProviderClick,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("providers_add_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.providers_add_cta))
          }
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisButton(
          onClick = onOpenMcpMothership,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.fillMaxWidth().testTag("providers_open_mcp_button"),
        ) {
          Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.nav_mcp_mothership))
        }
      }
    }

    // Hub Sub-Navigation Tabs
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        ProvidersHubTab.entries.forEach { tab ->
          OasisPillChip(
            label = tab.label,
            selected = selectedTab == tab,
            onClick = { selectedTab = tab },
            modifier = Modifier.testTag(tab.testTag),
          )
        }
      }
    }

    when (selectedTab) {
      ProvidersHubTab.PROVIDERS -> {
        if (uiState.providers.size > 1) {
          item {
            OasisSearchField(
              query = searchQuery,
              onQueryChange = { searchQuery = it },
              placeholder = "Search providers, URLs, or model IDs…",
              inputTestTag = "providers_search_input",
            )
          }
        }

        item {
          OasisSectionHeading(title = stringResource(R.string.providers_configured_heading))
        }

        if (uiState.providers.isEmpty()) {
          item {
            OasisEmptyState(
              icon = Icons.Outlined.Hub,
              title = stringResource(R.string.providers_empty_title),
              description = stringResource(R.string.providers_empty_body),
              actionLabel = stringResource(R.string.providers_add_cta),
              onActionClick = onAddProviderClick,
              actionTestTag = "providers_empty_add_button",
            )
          }
        } else if (filteredProviders.isEmpty()) {
          item {
            OasisEmptyState(
              icon = Icons.Outlined.Hub,
              title = "No matching providers",
              description = "No configured providers or models match \"$searchQuery\".",
            )
          }
        } else {
          items(filteredProviders, key = { it.id }) { provider ->
            ProviderCard(
              provider = provider,
              testingConfigIds = uiState.testingConfigIds,
              discoveringConfigIds = uiState.discoveringConfigIds,
              testingKeyIds = uiState.testingKeyIds,
              onToggleProviderEnabled = { enabled ->
                providersViewModel.toggleProviderEnabled(provider.id, enabled)
              },
              onEditProvider = { activeDialog = ActiveProviderDialog.EditProvider(provider) },
              onDeleteProvider = {
                if (confirmDestructiveActions) {
                  activeDialog = ActiveProviderDialog.ConfirmDeleteProvider(provider)
                } else {
                  providersViewModel.deleteProvider(provider.id) {
                    onShowToast("Deleted \"${provider.name}\"", OasisToastTone.INFO)
                  }
                }
              },
              onAddConfig = { activeDialog = ActiveProviderDialog.AddConfig(provider) },
              onEditConfig = { cfg ->
                activeDialog = ActiveProviderDialog.EditConfig(provider, cfg)
              },
              onDeleteConfig = { cfg ->
                if (confirmDestructiveActions) {
                  activeDialog = ActiveProviderDialog.ConfirmDeleteConfig(cfg)
                } else {
                  providersViewModel.deleteApiConfig(cfg.id) {
                    onShowToast("Removed config \"${cfg.label}\"", OasisToastTone.INFO)
                  }
                }
              },
              onToggleConfigEnabled = { cfg, enabled ->
                providersViewModel.toggleConfigEnabled(cfg.id, enabled)
              },
              onTestConfig = { cfg ->
                providersViewModel.testConfigConnection(cfg.id) { result ->
                  onShowToast(
                    "${cfg.label}: ${result.status.displayName}",
                    if (result.isSuccess) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                  )
                }
              },
              onDiscoverModelsForConfig = { cfg ->
                providersViewModel.discoverModelsForConfig(cfg.id) { res ->
                  onShowToast(
                    res.message,
                    if (res.success) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                  )
                }
              },
              onAddApiKey = { cfg ->
                activeDialog = ActiveProviderDialog.AddApiKey(cfg)
              },
              onTestApiKey = { keyEntry ->
                providersViewModel.testApiKey(keyEntry.id) { result ->
                  onShowToast(
                    "${keyEntry.label}: ${result.status.displayName}",
                    if (result.isSuccess) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                  )
                }
              },
              onToggleApiKeyEnabled = { keyEntry, enabled ->
                providersViewModel.toggleApiKeyEnabled(keyEntry.id, enabled)
              },
              onMoveApiKeyPriority = { keyEntry, delta ->
                providersViewModel.moveApiKeyPriority(keyEntry.id, delta)
              },
              onDeleteApiKey = { keyEntry ->
                if (confirmDestructiveActions) {
                  activeDialog = ActiveProviderDialog.ConfirmDeleteApiKey(keyEntry)
                } else {
                  providersViewModel.removeApiKey(keyEntry.id) {
                    onShowToast("Removed key \"${keyEntry.label}\"", OasisToastTone.INFO)
                  }
                }
              },
              onAddModel = { configId ->
                activeDialog = ActiveProviderDialog.AddModel(provider, configId)
              },
              onEditModel = { model ->
                activeDialog = ActiveProviderDialog.EditModel(model)
              },
              onDeleteModel = { model ->
                providersViewModel.deleteModel(model.id) {
                  onShowToast("Removed model \"${model.displayName}\"", OasisToastTone.INFO)
                }
              },
              onSetDefaultModel = { model ->
                providersViewModel.setDefaultModel(model.configId, model.modelId) {
                  onShowToast("Default model set to ${model.displayName}", OasisToastTone.SUCCESS)
                }
              },
              onToggleModelEnabled = { model, enabled ->
                providersViewModel.toggleModelEnabled(model.id, enabled)
              },
            )
          }
        }
      }

      ProvidersHubTab.ROUTING -> {
        item {
          ProviderRoutingPanel(
            providers = uiState.providers,
            policy = uiState.routingPolicy,
            onSelectRoutingMode = { mode ->
              providersViewModel.setRoutingMode(mode)
              onShowToast("Routing mode set to ${mode.displayName}", OasisToastTone.SUCCESS)
            },
            onAddPriorityEntry = { entry ->
              providersViewModel.addPriorityEntry(entry)
              onShowToast("Added ${entry.modelId} to priority queue", OasisToastTone.SUCCESS)
            },
            onMovePriorityEntry = { key, delta ->
              providersViewModel.movePriorityEntry(key, delta)
            },
            onRemovePriorityEntry = { key ->
              providersViewModel.removePriorityEntry(key)
            },
            onSavePolicy = { updated ->
              providersViewModel.saveRoutingPolicy(updated) { res ->
                when (res) {
                  is ProviderOperationResult.Success ->
                    onShowToast("Saved routing & usage policy", OasisToastTone.SUCCESS)
                  is ProviderOperationResult.Failure ->
                    onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
          )
        }
      }

      ProvidersHubTab.HEALTH -> {
        item {
          ProviderHealthOverviewPanel(
            providers = uiState.providers,
            testingConfigIds = uiState.testingConfigIds,
            onTestConfig = { configId ->
              providersViewModel.testConfigConnection(configId) { result ->
                onShowToast(
                  "Health check: ${result.status.displayName}",
                  if (result.isSuccess) OasisToastTone.SUCCESS else OasisToastTone.ERROR,
                )
              }
            },
          )
        }
      }

      ProvidersHubTab.USAGE -> {
        item {
          UsageAndHistoryPanel(
            usageSummary = uiState.usageSummary,
            historyRecords = uiState.filteredRequestHistory,
            providers = uiState.providers,
            showProjectFilter = true,
            selectedProjectFilter = uiState.historyProjectFilter,
            selectedProviderFilter = uiState.historyProviderFilter,
            selectedStatusFilter = uiState.historyStatusFilter,
            confirmDestructiveActions = confirmDestructiveActions,
            onSelectProjectFilter = providersViewModel::setHistoryProjectFilter,
            onSelectProviderFilter = providersViewModel::setHistoryProviderFilter,
            onSelectStatusFilter = providersViewModel::setHistoryStatusFilter,
            onClearHistory = {
              providersViewModel.clearRequestHistory(projectId = uiState.historyProjectFilter) {
                onShowToast("Cleared request history", OasisToastTone.INFO)
              }
            },
          )
        }
      }
    }
  }

  when (val dialog = activeDialog) {
    is ActiveProviderDialog.EditProvider -> {
      ProviderMetadataDialog(
        provider = dialog.provider,
        onDismiss = { activeDialog = null },
        onConfirm = { name, preset, enabled ->
          providersViewModel.updateProviderMetadata(dialog.provider.id, name, preset, enabled) {
            when (it) {
              is ProviderOperationResult.Success -> {
                activeDialog = null
                onShowToast("Updated provider", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(it.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.AddConfig -> {
      ProviderConfigEditorDialog(
        title = "Add API Configuration",
        existingConfig = null,
        defaultBaseUrl =
          dialog.provider.primaryConfig?.baseUrl ?: dialog.provider.preset.defaultBaseUrl,
        defaultAdapterType =
          dialog.provider.primaryConfig?.adapterType
            ?: dialog.provider.preset.defaultAdapterType,
        onDismiss = { activeDialog = null },
        onSave = { draft, newKey, _ ->
          providersViewModel.addApiConfig(dialog.provider.id, draft, newKey.orEmpty()) { res ->
            when (res) {
              is ProviderOperationResult.Success -> {
                activeDialog = null
                onShowToast("Added config \"${res.data.label}\"", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.EditConfig -> {
      ProviderConfigEditorDialog(
        title = "Edit API Configuration",
        existingConfig = dialog.config,
        defaultBaseUrl = dialog.config.baseUrl,
        defaultAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
        onDismiss = { activeDialog = null },
        onSave = { draft, replacementKey, removeExisting ->
          providersViewModel.updateApiConfig(
            configId = dialog.config.id,
            draft = draft,
            replacementApiKey = replacementKey,
            removeExistingKey = removeExisting,
          ) { res ->
            when (res) {
              is ProviderOperationResult.Success -> {
                activeDialog = null
                onShowToast("Saved configuration \"${res.data.label}\"", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.AddApiKey -> {
      AddApiKeyDialog(
        configLabel = dialog.config.label,
        onDismiss = { activeDialog = null },
        onSave = { label, rawKey ->
          providersViewModel.addApiKey(dialog.config.id, label, rawKey) { res ->
            when (res) {
              is ProviderOperationResult.Success -> {
                activeDialog = null
                onShowToast("Added key \"${res.data.label}\"", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.ConfirmDeleteApiKey -> {
      OasisConfirmationDialog(
        title = "Remove API key?",
        message =
          "Permanently delete \"${dialog.keyEntry.label}\" from the encrypted credential vault?",
        confirmLabel = "Delete",
        destructive = true,
        onDismiss = { activeDialog = null },
        onConfirm = {
          activeDialog = null
          providersViewModel.removeApiKey(dialog.keyEntry.id) {
            onShowToast("Removed key \"${dialog.keyEntry.label}\"", OasisToastTone.INFO)
          }
        },
      )
    }

    is ActiveProviderDialog.AddModel -> {
      ProviderModelEditorDialog(
        title = "Add Model",
        existingModel = null,
        allowDefaultToggle = true,
        onDismiss = { activeDialog = null },
        onSave = { draft ->
          providersViewModel.addManualModel(
            providerId = dialog.provider.id,
            configId = dialog.configId,
            modelId = draft.modelId,
            displayName = draft.displayName,
            setAsDefault = draft.setAsDefault,
            capabilities = draft.capabilities,
            contextWindowTokens = draft.contextWindowTokens,
            enabled = draft.enabled,
            priorityOrder = draft.priorityOrder,
            inputCostPer1MTokensUsd = draft.inputCostPer1MTokensUsd,
            outputCostPer1MTokensUsd = draft.outputCostPer1MTokensUsd,
          ) { res ->
            when (res) {
              is ProviderOperationResult.Success -> {
                activeDialog = null
                onShowToast("Added model \"${res.data.displayName}\"", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.EditModel -> {
      ProviderModelEditorDialog(
        title = "Edit Model",
        existingModel = dialog.model,
        allowDefaultToggle = !dialog.model.isDefault,
        onDismiss = { activeDialog = null },
        onSave = { draft ->
          providersViewModel.updateModelMetadata(
            modelRecordId = dialog.model.id,
            modelId = draft.modelId,
            displayName = draft.displayName,
            capabilities = draft.capabilities,
            contextWindowTokens = draft.contextWindowTokens,
            enabled = draft.enabled,
            priorityOrder = draft.priorityOrder,
            inputCostPer1MTokensUsd = draft.inputCostPer1MTokensUsd,
            outputCostPer1MTokensUsd = draft.outputCostPer1MTokensUsd,
          ) { res ->
            when (res) {
              is ProviderOperationResult.Success -> {
                if (draft.setAsDefault) {
                  providersViewModel.setDefaultModel(res.data.configId, res.data.modelId) {}
                }
                activeDialog = null
                onShowToast("Updated model \"${res.data.displayName}\"", OasisToastTone.SUCCESS)
              }
              is ProviderOperationResult.Failure ->
                onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        },
      )
    }

    is ActiveProviderDialog.ConfirmDeleteProvider -> {
      OasisConfirmationDialog(
        title = "Delete provider?",
        message =
          "Remove \"${dialog.provider.name}\", its API configurations, models, and encrypted credentials permanently?",
        confirmLabel = "Delete",
        destructive = true,
        onDismiss = { activeDialog = null },
        onConfirm = {
          activeDialog = null
          providersViewModel.deleteProvider(dialog.provider.id) {
            onShowToast("Deleted \"${dialog.provider.name}\"", OasisToastTone.INFO)
          }
        },
      )
    }

    is ActiveProviderDialog.ConfirmDeleteConfig -> {
      OasisConfirmationDialog(
        title = "Delete configuration?",
        message =
          "Remove \"${dialog.config.label}\" and delete its stored credential from the vault?",
        confirmLabel = "Delete",
        destructive = true,
        onDismiss = { activeDialog = null },
        onConfirm = {
          activeDialog = null
          providersViewModel.deleteApiConfig(dialog.config.id) {
            onShowToast("Removed config \"${dialog.config.label}\"", OasisToastTone.INFO)
          }
        },
      )
    }

    null -> Unit
  }
}
