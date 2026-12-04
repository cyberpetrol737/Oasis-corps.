package com.example.ui.components.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.ProviderValidation
import com.example.domain.model.AIProvider
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelOrigin
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderPreset
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProviderStatusBadge(
  status: ProviderConnectionStatus,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val (tint, bg) =
    when (status) {
      ProviderConnectionStatus.CONNECTED ->
        colors.statusSuccess to colors.statusSuccess.copy(alpha = 0.14f)
      ProviderConnectionStatus.AUTH_ERROR,
      ProviderConnectionStatus.INVALID_ENDPOINT,
      ProviderConnectionStatus.MODEL_UNAVAILABLE,
      ProviderConnectionStatus.UNSUPPORTED_PROTOCOL,
      ProviderConnectionStatus.CONNECTION_ERROR ->
        colors.statusError to colors.statusError.copy(alpha = 0.14f)
      ProviderConnectionStatus.RATE_LIMITED,
      ProviderConnectionStatus.UNAVAILABLE ->
        colors.statusWarning to colors.statusWarning.copy(alpha = 0.15f)
      ProviderConnectionStatus.NOT_TESTED,
      ProviderConnectionStatus.DISABLED ->
        colors.textMuted to colors.surfaceInteractive
    }

  val shape = RoundedCornerShape(OasisRadii.pill)
  Row(
    modifier =
      modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, tint.copy(alpha = 0.35f), shape)
        .padding(horizontal = 10.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    androidx.compose.foundation.layout.Box(
      modifier =
        Modifier
          .size(6.dp)
          .clip(RoundedCornerShape(50))
          .background(tint),
    )
    Text(
      text = status.displayName,
      style = MaterialTheme.typography.labelSmall,
      color = tint,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
fun SmallMetaBadge(
  label: String,
  highlighted: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.pill)
  val bg = if (highlighted) colors.chipSelectedBg else colors.surfaceInteractive
  val fg = if (highlighted) colors.chipSelectedText else colors.textSecondary
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    color = fg,
    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
    modifier =
      modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

@Composable
fun ModelOriginBadge(
  origin: ModelOrigin,
  modifier: Modifier = Modifier,
) {
  SmallMetaBadge(
    label = origin.badgeLabel,
    highlighted = false,
    modifier = modifier,
  )
}

@Composable
fun ProviderMetadataDialog(
  provider: AIProvider,
  onDismiss: () -> Unit,
  onConfirm: (name: String, preset: ProviderPreset, enabled: Boolean) -> Unit,
) {
  var name by remember { mutableStateOf(provider.name) }
  var preset by remember { mutableStateOf(provider.preset) }
  var enabled by remember { mutableStateOf(provider.enabled) }
  var touched by remember { mutableStateOf(false) }
  val validation = remember(name) { ProviderValidation.validateProviderName(name) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Edit Provider",
    modifier = Modifier.testTag("dialog_edit_provider"),
  ) {
    OasisTextField(
      value = name,
      onValueChange = {
        touched = true
        name = it
      },
      label = "Provider Name",
      placeholder = "e.g., OpenAI Production",
      inputTestTag = "edit_provider_name_input",
      isError = touched && validation.isFailure,
      supportingText = if (touched) validation.exceptionOrNull()?.message else null,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisDropdownSelector(
      label = "Provider Type Preset",
      selectedOption = preset,
      options = ProviderPreset.entries,
      optionLabel = { it.displayName },
      onSelectOption = { preset = it },
      modifier = Modifier.testTag("edit_provider_preset_dropdown"),
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisSwitchRow(
      title = "Provider Enabled",
      checked = enabled,
      onCheckedChange = { enabled = it },
      modifier = Modifier.testTag("edit_provider_enabled_switch"),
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
          touched = true
          if (validation.isSuccess) onConfirm(name, preset, enabled)
        },
        style = OasisButtonStyle.Primary,
        enabled = validation.isSuccess,
        modifier = Modifier.testTag("edit_provider_save_button"),
      ) {
        Text("Save")
      }
    }
  }
}

@Composable
fun ProviderConfigEditorDialog(
  title: String,
  existingConfig: ProviderApiConfig?,
  defaultBaseUrl: String,
  defaultAdapterType: ProviderAdapterType,
  onDismiss: () -> Unit,
  onSave: (
    draft: ApiConfigDraft,
    newOrReplacementKey: String?,
    removeExistingKey: Boolean,
  ) -> Unit,
) {
  val colors = OasisTheme.colors
  var label by remember { mutableStateOf(existingConfig?.label ?: "Secondary Config") }
  var baseUrl by remember { mutableStateOf(existingConfig?.baseUrl ?: defaultBaseUrl) }
  var adapterType by remember {
    mutableStateOf(existingConfig?.adapterType ?: defaultAdapterType)
  }
  var apiKeyInput by remember { mutableStateOf("") }
  var showKey by remember { mutableStateOf(false) }
  var removeExistingKey by remember { mutableStateOf(false) }
  var orgId by remember { mutableStateOf(existingConfig?.organizationId.orEmpty()) }
  var projectId by remember { mutableStateOf(existingConfig?.projectId.orEmpty()) }
  var enabled by remember { mutableStateOf(existingConfig?.enabled ?: true) }
  var touched by remember { mutableStateOf(false) }

  val customHeaders = remember {
    mutableStateListOf<Pair<String, String>>().apply {
      existingConfig?.customHeaders?.forEach { (k, v) -> add(k to v) }
    }
  }
  var newHeaderName by remember { mutableStateOf("") }
  var newHeaderValue by remember { mutableStateOf("") }

  val labelValidation = remember(label) { ProviderValidation.validateConfigLabel(label) }
  val urlValidation = remember(baseUrl) { ProviderValidation.validateAndNormalizeBaseUrl(baseUrl) }
  val headersMap = remember(customHeaders.toList()) { customHeaders.toMap() }
  val headersValidation = remember(headersMap) { ProviderValidation.validateCustomHeaders(headersMap) }

  val canSave = labelValidation.isSuccess && urlValidation.isSuccess && headersValidation.isSuccess

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = title,
    modifier = Modifier.testTag("dialog_config_editor"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      OasisTextField(
        value = label,
        onValueChange = {
          touched = true
          label = it
        },
        label = "Configuration Label",
        placeholder = "e.g., Production, Sandbox, Gateway US",
        inputTestTag = "config_label_input",
        isError = touched && labelValidation.isFailure,
        supportingText = if (touched) labelValidation.exceptionOrNull()?.message else null,
      )

      OasisTextField(
        value = baseUrl,
        onValueChange = {
          touched = true
          baseUrl = it
        },
        label = "API Base URL",
        placeholder = "https://api.openai.com/v1",
        inputTestTag = "config_base_url_input",
        isError = touched && urlValidation.isFailure,
        supportingText = if (touched) urlValidation.exceptionOrNull()?.message else null,
      )

      OasisDropdownSelector(
        label = "Protocol Adapter",
        selectedOption = adapterType,
        options = ProviderAdapterType.entries,
        optionLabel = { it.displayName },
        onSelectOption = { adapterType = it },
        modifier = Modifier.testTag("config_adapter_dropdown"),
      )

      if (existingConfig?.hasApiKey == true && !removeExistingKey) {
        Text(
          text = "Stored credential: ${existingConfig.maskedApiKey ?: "••••"}",
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
        )
      }

      OasisTextField(
        value = apiKeyInput,
        onValueChange = {
          apiKeyInput = it
          if (it.isNotEmpty()) removeExistingKey = false
        },
        label =
          if (existingConfig?.hasApiKey == true) "Replace API Key (leave blank to keep current)"
          else "API Key (Optional for self-hosted)",
        placeholder = "sk-…",
        inputTestTag = "config_api_key_input",
        visualTransformation =
          if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        trailingContent = {
          IconButton(
            onClick = { showKey = !showKey },
            modifier = Modifier.size(32.dp),
          ) {
            Icon(
              imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
              contentDescription = if (showKey) "Hide API key" else "Show API key",
              tint = colors.textSecondary,
              modifier = Modifier.size(18.dp),
            )
          }
        },
      )

      if (existingConfig?.hasApiKey == true && apiKeyInput.isBlank()) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.md))
              .clickable { removeExistingKey = !removeExistingKey }
              .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(
            checked = removeExistingKey,
            onCheckedChange = { removeExistingKey = it },
            colors = CheckboxDefaults.colors(checkedColor = colors.statusError),
            modifier = Modifier.testTag("config_remove_key_checkbox"),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = "Remove saved API key",
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusError,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisTextField(
          value = orgId,
          onValueChange = { orgId = it },
          label = "Org ID (Optional)",
          placeholder = "org-…",
          inputTestTag = "config_org_id_input",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = projectId,
          onValueChange = { projectId = it },
          label = "Project ID (Opt.)",
          placeholder = "proj_…",
          inputTestTag = "config_project_id_input",
          modifier = Modifier.weight(1f),
        )
      }

      Text(
        text = "Custom HTTP Headers",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary,
      )

      customHeaders.forEachIndexed { idx, (k, v) ->
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.md))
              .background(colors.surfaceInteractive)
              .padding(horizontal = OasisSpacing.sm, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "$k: $v",
            style = OasisCodeTypography.codeSmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
          )
          IconButton(
            onClick = { customHeaders.removeAt(idx) },
            modifier = Modifier.size(36.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = "Remove header",
              tint = colors.textSecondary,
              modifier = Modifier.size(16.dp),
            )
          }
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = newHeaderName,
          onValueChange = { newHeaderName = it },
          placeholder = "Header Name",
          inputTestTag = "config_header_key_input",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = newHeaderValue,
          onValueChange = { newHeaderValue = it },
          placeholder = "Value",
          inputTestTag = "config_header_value_input",
          modifier = Modifier.weight(1f),
        )
        OasisButton(
          onClick = {
            val k = newHeaderName.trim()
            val v = newHeaderValue.trim()
            if (k.isNotEmpty()) {
              val existingIdx = customHeaders.indexOfFirst { it.first.equals(k, ignoreCase = true) }
              if (existingIdx >= 0) customHeaders[existingIdx] = k to v else customHeaders.add(k to v)
              newHeaderName = ""
              newHeaderValue = ""
            }
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("config_add_header_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = "Add header", modifier = Modifier.size(16.dp))
        }
      }

      if (headersValidation.isFailure) {
        Text(
          text = headersValidation.exceptionOrNull()?.message.orEmpty(),
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusError,
        )
      }

      OasisSwitchRow(
        title = "Configuration Enabled",
        checked = enabled,
        onCheckedChange = { enabled = it },
        modifier = Modifier.testTag("config_enabled_switch"),
      )
    }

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
          touched = true
          if (canSave) {
            onSave(
              ApiConfigDraft(
                label = label,
                baseUrl = baseUrl,
                adapterType = adapterType,
                organizationId = orgId,
                projectId = projectId,
                customHeaders = headersMap,
                enabled = enabled,
              ),
              apiKeyInput.trim().ifBlank { null },
              removeExistingKey,
            )
          }
        },
        style = OasisButtonStyle.Primary,
        enabled = canSave,
        modifier = Modifier.testTag("config_save_button"),
      ) {
        Text("Save")
      }
    }
  }
}

data class ModelEditorDraft(
  val modelId: String,
  val displayName: String,
  val setAsDefault: Boolean,
  val capabilities: List<ModelCapability>,
  val contextWindowTokens: Int?,
  val enabled: Boolean,
  val priorityOrder: Int,
  val inputCostPer1MTokensUsd: Double?,
  val outputCostPer1MTokensUsd: Double?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderModelEditorDialog(
  title: String,
  existingModel: ProviderModel?,
  allowDefaultToggle: Boolean,
  onDismiss: () -> Unit,
  onSave: (ModelEditorDraft) -> Unit,
) {
  val colors = OasisTheme.colors
  var modelId by remember { mutableStateOf(existingModel?.modelId.orEmpty()) }
  var displayName by remember { mutableStateOf(existingModel?.displayName.orEmpty()) }
  var setAsDefault by remember { mutableStateOf(existingModel?.isDefault ?: false) }
  var enabled by remember { mutableStateOf(existingModel?.enabled ?: true) }
  var selectedCapabilities by
    remember {
      mutableStateOf(existingModel?.capabilities?.toSet() ?: emptySet())
    }
  var contextWindowInput by
    remember {
      mutableStateOf(existingModel?.contextWindowTokens?.toString().orEmpty())
    }
  var priorityOrderInput by
    remember {
      mutableStateOf((existingModel?.priorityOrder ?: 100).toString())
    }
  var inputRateInput by
    remember {
      mutableStateOf(existingModel?.inputCostPer1MTokensUsd?.toString().orEmpty())
    }
  var outputRateInput by
    remember {
      mutableStateOf(existingModel?.outputCostPer1MTokensUsd?.toString().orEmpty())
    }
  var touched by remember { mutableStateOf(false) }
  val idValidation = remember(modelId) { ProviderValidation.validateModelId(modelId) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = title,
    modifier = Modifier.testTag("dialog_model_editor"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      OasisTextField(
        value = modelId,
        onValueChange = {
          touched = true
          modelId = it
        },
        label = "Model ID",
        placeholder = "e.g., gpt-4o, claude-sonnet-4-20250514, llama3.2",
        inputTestTag = "model_id_input",
        isError = touched && idValidation.isFailure,
        supportingText = if (touched) idValidation.exceptionOrNull()?.message else null,
      )

      OasisTextField(
        value = displayName,
        onValueChange = { displayName = it },
        label = "Display Name (Optional)",
        placeholder = "Defaults to model ID if empty",
        inputTestTag = "model_display_name_input",
      )

      Text(
        text = "Configured Capabilities (never invented automatically)",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        ModelCapability.entries.forEach { cap ->
          val active = cap in selectedCapabilities
          OasisPillChip(
            label = cap.displayLabel,
            selected = active,
            onClick = {
              selectedCapabilities =
                if (active) selectedCapabilities - cap else selectedCapabilities + cap
            },
            modifier = Modifier.testTag("model_cap_chip_${cap.name.lowercase()}"),
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisTextField(
          value = contextWindowInput,
          onValueChange = { contextWindowInput = it.filter { ch -> ch.isDigit() } },
          label = "Context Window (Tokens)",
          placeholder = "e.g., 128000",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "model_context_window_input",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = priorityOrderInput,
          onValueChange = { priorityOrderInput = it.filter { ch -> ch.isDigit() } },
          label = "Priority Rank (lower = first)",
          placeholder = "100",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "model_priority_input",
          modifier = Modifier.weight(1f),
        )
      }

      Text(
        text = "Optional Local Cost Estimate Rates (USD per 1M tokens)",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisTextField(
          value = inputRateInput,
          onValueChange = { inputRateInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
          label = "Input $/1M",
          placeholder = "Optional",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          inputTestTag = "model_input_rate_input",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = outputRateInput,
          onValueChange = { outputRateInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
          label = "Output $/1M",
          placeholder = "Optional",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          inputTestTag = "model_output_rate_input",
          modifier = Modifier.weight(1f),
        )
      }

      OasisSwitchRow(
        title = "Model Enabled for Routing",
        checked = enabled,
        onCheckedChange = { enabled = it },
        modifier = Modifier.testTag("model_enabled_switch"),
      )

      if (allowDefaultToggle) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 48.dp)
              .clip(RoundedCornerShape(OasisRadii.md))
              .clickable { setAsDefault = !setAsDefault },
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(
            checked = setAsDefault,
            onCheckedChange = { setAsDefault = it },
            colors = CheckboxDefaults.colors(checkedColor = colors.textPrimary),
            modifier = Modifier.testTag("model_default_checkbox"),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = "Set as default model for this configuration",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
          )
        }
      }
    }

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
          touched = true
          if (idValidation.isSuccess) {
            onSave(
              ModelEditorDraft(
                modelId = modelId,
                displayName = displayName,
                setAsDefault = setAsDefault,
                capabilities = ModelCapability.entries.filter { it in selectedCapabilities },
                contextWindowTokens = contextWindowInput.trim().toIntOrNull()?.takeIf { it > 0 },
                enabled = enabled,
                priorityOrder = priorityOrderInput.trim().toIntOrNull()?.coerceAtLeast(0) ?: 100,
                inputCostPer1MTokensUsd = inputRateInput.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                outputCostPer1MTokensUsd = outputRateInput.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
              )
            )
          }
        },
        style = OasisButtonStyle.Primary,
        enabled = idValidation.isSuccess,
        modifier = Modifier.testTag("model_save_button"),
      ) {
        Text("Save")
      }
    }
  }
}

@Composable
fun AddApiKeyDialog(
  configLabel: String,
  onDismiss: () -> Unit,
  onSave: (label: String, rawApiKey: String) -> Unit,
) {
  val colors = OasisTheme.colors
  var label by remember { mutableStateOf("") }
  var rawKey by remember { mutableStateOf("") }
  var showKey by remember { mutableStateOf(false) }
  var touched by remember { mutableStateOf(false) }
  val canSave = rawKey.trim().isNotEmpty()

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Add API Key",
    modifier = Modifier.testTag("dialog_add_api_key"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      Text(
        text = "Add a secondary or backup credential for \"$configLabel\". Keys are encrypted and masked after saving.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      OasisTextField(
        value = label,
        onValueChange = { label = it },
        label = "Key Label (Optional)",
        placeholder = "e.g., Production Primary, Team Quota Backup",
        inputTestTag = "add_key_label_input",
      )
      OasisTextField(
        value = rawKey,
        onValueChange = {
          touched = true
          rawKey = it
        },
        label = "API Key",
        placeholder = "sk-…",
        inputTestTag = "add_key_secret_input",
        isError = touched && !canSave,
        supportingText = if (touched && !canSave) "API key cannot be empty." else null,
        visualTransformation =
          if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        trailingContent = {
          IconButton(
            onClick = { showKey = !showKey },
            modifier = Modifier.size(32.dp),
          ) {
            Icon(
              imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
              contentDescription = if (showKey) "Hide API key" else "Show API key",
              tint = colors.textSecondary,
              modifier = Modifier.size(18.dp),
            )
          }
        },
      )
    }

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
          touched = true
          if (canSave) onSave(label.trim(), rawKey.trim())
        },
        style = OasisButtonStyle.Primary,
        enabled = canSave,
        modifier = Modifier.testTag("add_key_save_button"),
      ) {
        Text("Save Key")
      }
    }
  }
}
