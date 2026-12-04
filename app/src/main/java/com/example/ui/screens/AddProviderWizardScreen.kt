package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderValidation
import com.example.data.providers.adapters.ProviderDiscoveryResult
import com.example.data.providers.adapters.ProviderTestResult
import com.example.data.security.ProviderCredentialVault
import com.example.domain.model.AIProvider
import com.example.domain.model.ModelOrigin
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisLoadingIndicator
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.components.providers.ModelOriginBadge
import com.example.ui.components.providers.ProviderStatusBadge
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class ProviderWizardStep(val index: Int, val titleRes: Int) {
  TYPE(0, R.string.provider_wizard_step_type),
  CONNECTION(1, R.string.provider_wizard_step_connection),
  MODELS(2, R.string.provider_wizard_step_models),
  TEST_AND_SAVE(3, R.string.provider_wizard_step_test),
}

@Composable
fun AddProviderWizardScreen(
  isBusy: Boolean,
  bottomContentPadding: Dp,
  onTestDraftConnection: (ApiConfigDraft, String, String?, (ProviderTestResult) -> Unit) -> Unit,
  onDiscoverDraftModels: (ApiConfigDraft, String, (ProviderDiscoveryResult) -> Unit) -> Unit,
  onSaveProvider: (CreateProviderRequest, (ProviderOperationResult<AIProvider>) -> Unit) -> Unit,
  onProviderCreated: (AIProvider) -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors

  var stepIndex by rememberSaveable { mutableIntStateOf(0) }
  var selectedPresetName by rememberSaveable { mutableStateOf(ProviderPreset.OPENAI_COMPATIBLE.name) }
  var providerName by rememberSaveable { mutableStateOf("") }
  var providerNameTouched by rememberSaveable { mutableStateOf(false) }
  var configLabel by rememberSaveable { mutableStateOf("Primary") }
  var configLabelTouched by rememberSaveable { mutableStateOf(false) }
  var baseUrl by rememberSaveable { mutableStateOf(ProviderPreset.OPENAI_COMPATIBLE.defaultBaseUrl) }
  var baseUrlTouched by rememberSaveable { mutableStateOf(false) }
  var selectedAdapterName by rememberSaveable {
    mutableStateOf(ProviderAdapterType.OPENAI_CHAT_COMPLETIONS.name)
  }
  var apiKey by rememberSaveable { mutableStateOf("") }
  var showApiKey by remember { mutableStateOf(false) }
  var organizationId by rememberSaveable { mutableStateOf("") }
  var projectId by rememberSaveable { mutableStateOf("") }

  val customHeaders = remember { mutableStateListOf<Pair<String, String>>() }
  var headerNameInput by rememberSaveable { mutableStateOf("") }
  var headerValueInput by rememberSaveable { mutableStateOf("") }

  val draftModels = remember { mutableStateListOf<DraftModelInput>() }
  var manualModelIdInput by rememberSaveable { mutableStateOf("") }
  var manualModelDisplayInput by rememberSaveable { mutableStateOf("") }
  var manualModelTouched by rememberSaveable { mutableStateOf(false) }
  var isDiscovering by remember { mutableStateOf(false) }
  var discoveryStatusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

  var isTesting by remember { mutableStateOf(false) }
  var lastTestResult by remember { mutableStateOf<ProviderTestResult?>(null) }

  val selectedPreset =
    remember(selectedPresetName) {
      runCatching { ProviderPreset.valueOf(selectedPresetName) }
        .getOrDefault(ProviderPreset.OPENAI_COMPATIBLE)
    }
  val selectedAdapter =
    remember(selectedAdapterName) {
      runCatching { ProviderAdapterType.valueOf(selectedAdapterName) }
        .getOrDefault(ProviderAdapterType.OPENAI_CHAT_COMPLETIONS)
    }

  val nameValidation = remember(providerName) { ProviderValidation.validateProviderName(providerName) }
  val labelValidation = remember(configLabel) { ProviderValidation.validateConfigLabel(configLabel) }
  val urlValidation = remember(baseUrl) { ProviderValidation.validateAndNormalizeBaseUrl(baseUrl) }
  val headersMap = remember(customHeaders.toList()) { customHeaders.toMap() }
  val headersValidation = remember(headersMap) { ProviderValidation.validateCustomHeaders(headersMap) }
  val modelIdValidation = remember(manualModelIdInput) { ProviderValidation.validateModelId(manualModelIdInput) }

  val currentStep = ProviderWizardStep.entries[stepIndex.coerceIn(0, ProviderWizardStep.entries.lastIndex)]

  fun buildConfigDraft(): ApiConfigDraft =
    ApiConfigDraft(
      label = configLabel,
      baseUrl = baseUrl,
      adapterType = selectedAdapter,
      organizationId = organizationId,
      projectId = projectId,
      customHeaders = headersMap,
      enabled = true,
    )

  fun applyPresetDefaults(preset: ProviderPreset) {
    selectedPresetName = preset.name
    selectedAdapterName = preset.defaultAdapterType.name
    if (preset.defaultBaseUrl.isNotEmpty() || baseUrl.isBlank() ||
      ProviderPreset.entries.any { it.defaultBaseUrl == baseUrl }
    ) {
      baseUrl = preset.defaultBaseUrl
    }
    lastTestResult = null
    discoveryStatusBanner = null
  }

  fun handleBack() {
    if (stepIndex > 0) {
      stepIndex -= 1
    } else {
      onNavigateBack()
    }
  }

  BackHandler(onBack = ::handleBack)

  val canProceedFromStep =
    when (currentStep) {
      ProviderWizardStep.TYPE -> true
      ProviderWizardStep.CONNECTION ->
        nameValidation.isSuccess &&
          labelValidation.isSuccess &&
          urlValidation.isSuccess &&
          headersValidation.isSuccess
      ProviderWizardStep.MODELS -> true
      ProviderWizardStep.TEST_AND_SAVE -> !isBusy && !isTesting
    }

  Column(
    modifier = modifier.fillMaxSize().imePadding().testTag("screen_provider_wizard"),
  ) {
    // Progress Header
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Step ${currentStep.index + 1} of ${ProviderWizardStep.entries.size}",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textMuted,
        )
        Text(
          text = stringResource(currentStep.titleRes),
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        ProviderWizardStep.entries.forEach { step ->
          Box(
            modifier =
              Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(OasisRadii.pill))
                .background(
                  if (step.index <= currentStep.index) colors.textPrimary else colors.borderSubtle
                ),
          )
        }
      }
    }

    HorizontalDivider(color = colors.divider)

    LazyColumn(
      modifier = Modifier.weight(1f).fillMaxWidth().testTag("wizard_lazy_column"),
      contentPadding =
        PaddingValues(
          start = OasisSpacing.md,
          end = OasisSpacing.md,
          top = OasisSpacing.md,
          bottom = OasisSpacing.lg,
        ),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      when (currentStep) {
        ProviderWizardStep.TYPE -> {
          item {
            OasisSectionHeading(
              title = "Choose Provider Preset",
              subtitle = "Presets pre-fill defaults; you can customize any base URL, headers, and protocol adapter.",
            )
          }
          itemsIndexed(ProviderPreset.entries) { _, preset ->
            val selected = preset == selectedPreset
            val shape = RoundedCornerShape(OasisRadii.lg)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .defaultMinSize(minHeight = 64.dp)
                  .clip(shape)
                  .background(if (selected) colors.surfaceElevated else colors.surfaceSecondary, shape)
                  .border(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) colors.textPrimary else colors.borderSubtle,
                    shape = shape,
                  )
                  .clickable(role = Role.RadioButton) { applyPresetDefaults(preset) }
                  .padding(OasisSpacing.md)
                  .testTag("wizard_preset_${preset.name}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = preset.displayName,
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                  fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                  text = preset.subtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                SmallMetaBadge(label = preset.defaultAdapterType.displayName)
              }
              if (selected) {
                Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = "Selected",
                  tint = colors.textPrimary,
                )
              }
            }
          }
        }

        ProviderWizardStep.CONNECTION -> {
          item {
            OasisSectionHeading(
              title = "Connection & Credentials",
              subtitle = "Credentials are encrypted cleanly outside project sandboxes and never stored in plaintext tables.",
            )
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              OasisTextField(
                value = providerName,
                onValueChange = {
                  providerNameTouched = true
                  providerName = it
                },
                label = "Provider Name",
                placeholder = "e.g., ${selectedPreset.displayName}",
                inputTestTag = "wizard_provider_name_input",
                isError = providerNameTouched && nameValidation.isFailure,
                supportingText =
                  if (providerNameTouched) nameValidation.exceptionOrNull()?.message
                  else "Shown on provider cards and routing selectors.",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisTextField(
                value = configLabel,
                onValueChange = {
                  configLabelTouched = true
                  configLabel = it
                },
                label = "API Configuration Label",
                placeholder = "Primary, Work Key, Local Node…",
                inputTestTag = "wizard_config_label_input",
                isError = configLabelTouched && labelValidation.isFailure,
                supportingText =
                  if (configLabelTouched) labelValidation.exceptionOrNull()?.message
                  else "A single provider can hold multiple API keys & endpoints.",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisTextField(
                value = baseUrl,
                onValueChange = {
                  baseUrlTouched = true
                  baseUrl = it
                  lastTestResult = null
                },
                label = "API Base URL",
                placeholder = "https://api.example.com/v1",
                inputTestTag = "wizard_base_url_input",
                isError = baseUrlTouched && urlValidation.isFailure,
                supportingText =
                  if (baseUrlTouched) urlValidation.exceptionOrNull()?.message
                  else "Supports custom gateways, reverse proxies, and http:// self-hosted nodes.",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisDropdownSelector(
                label = "Protocol Adapter",
                selectedOption = selectedAdapter,
                options = ProviderAdapterType.entries,
                optionLabel = { "${it.displayName} (${it.protocolSummary})" },
                onSelectOption = {
                  selectedAdapterName = it.name
                  lastTestResult = null
                },
                modifier = Modifier.testTag("wizard_adapter_dropdown"),
              )
            }
          }

          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              OasisTextField(
                value = apiKey,
                onValueChange = {
                  apiKey = it
                  lastTestResult = null
                },
                label =
                  if (selectedPreset.defaultApiKeyRequired) "API Key"
                  else "API Key (Optional for local endpoints)",
                placeholder = "Paste secret token…",
                inputTestTag = "wizard_api_key_input",
                visualTransformation =
                  if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingContent = {
                  IconButton(
                    onClick = { showApiKey = !showApiKey },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(
                      imageVector =
                        if (showApiKey) Icons.Outlined.VisibilityOff
                        else Icons.Outlined.Visibility,
                      contentDescription = if (showApiKey) "Hide key" else "Show key",
                      tint = colors.textSecondary,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                },
                supportingText =
                  if (apiKey.isNotBlank())
                    "Stored encrypted. Masked preview: ${ProviderCredentialVault.maskApiKey(apiKey)}"
                  else "Leave blank only if your self-hosted endpoint requires no authentication.",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                OasisTextField(
                  value = organizationId,
                  onValueChange = { organizationId = it },
                  label = "Organization ID (Opt.)",
                  placeholder = "org-…",
                  inputTestTag = "wizard_org_id_input",
                  modifier = Modifier.weight(1f),
                )
                OasisTextField(
                  value = projectId,
                  onValueChange = { projectId = it },
                  label = "Project ID (Opt.)",
                  placeholder = "proj_…",
                  inputTestTag = "wizard_project_id_input",
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }

          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              Text(
                text = "Custom Headers (Optional)",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Spacer(Modifier.height(4.dp))
              Text(
                text = "Add proxy tokens, CF-Access headers, or gateway routing headers.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              customHeaders.forEachIndexed { idx, (k, v) ->
                Row(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .padding(bottom = 6.dp)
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
                  value = headerNameInput,
                  onValueChange = { headerNameInput = it },
                  placeholder = "Header Name",
                  inputTestTag = "wizard_header_key_input",
                  modifier = Modifier.weight(1f),
                )
                OasisTextField(
                  value = headerValueInput,
                  onValueChange = { headerValueInput = it },
                  placeholder = "Value",
                  inputTestTag = "wizard_header_value_input",
                  modifier = Modifier.weight(1f),
                )
                OasisButton(
                  onClick = {
                    val k = headerNameInput.trim()
                    val v = headerValueInput.trim()
                    if (k.isNotEmpty()) {
                      val existingIdx =
                        customHeaders.indexOfFirst { it.first.equals(k, ignoreCase = true) }
                      if (existingIdx >= 0) customHeaders[existingIdx] = k to v
                      else customHeaders.add(k to v)
                      headerNameInput = ""
                      headerValueInput = ""
                    }
                  },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("wizard_add_header_button"),
                ) {
                  Icon(Icons.Outlined.Add, contentDescription = "Add header", modifier = Modifier.size(16.dp))
                }
              }
              if (headersValidation.isFailure) {
                Spacer(Modifier.height(4.dp))
                Text(
                  text = headersValidation.exceptionOrNull()?.message.orEmpty(),
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.statusError,
                )
              }
            }
          }
        }

        ProviderWizardStep.MODELS -> {
          item {
            OasisSectionHeading(
              title = "Model Configuration",
              subtitle = "Add models manually or fetch available models from the endpoint. Discovery failure never blocks saving.",
            )
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              OasisTextField(
                value = manualModelIdInput,
                onValueChange = {
                  manualModelTouched = true
                  manualModelIdInput = it
                },
                label = "Model ID",
                placeholder =
                  selectedPreset.suggestedModelId.takeIf { it.isNotEmpty() }
                    ?: "e.g., gpt-4o, claude-sonnet-4-20250514, my-local-model",
                inputTestTag = "wizard_model_id_input",
                isError = manualModelTouched && manualModelIdInput.isNotBlank() && modelIdValidation.isFailure,
                supportingText =
                  if (manualModelTouched && manualModelIdInput.isNotBlank())
                    modelIdValidation.exceptionOrNull()?.message
                  else null,
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisTextField(
                value = manualModelDisplayInput,
                onValueChange = { manualModelDisplayInput = it },
                label = "Custom Display Name (Optional)",
                placeholder = "Friendly label shown in UI",
                inputTestTag = "wizard_model_display_input",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
              ) {
                OasisButton(
                  onClick = {
                    manualModelTouched = true
                    val validId = modelIdValidation.getOrNull() ?: return@OasisButton
                    if (draftModels.any { it.modelId == validId }) {
                      onShowToast("Model \"$validId\" is already listed.", OasisToastTone.INFO)
                      return@OasisButton
                    }
                    draftModels.add(
                      DraftModelInput(
                        modelId = validId,
                        displayName = manualModelDisplayInput.trim().ifEmpty { validId },
                        origin = ModelOrigin.MANUAL,
                        isDefault = draftModels.isEmpty(),
                      )
                    )
                    manualModelIdInput = ""
                    manualModelDisplayInput = ""
                    manualModelTouched = false
                  },
                  style = OasisButtonStyle.Primary,
                  enabled = modelIdValidation.isSuccess,
                  modifier = Modifier.weight(1f).testTag("wizard_add_model_button"),
                ) {
                  Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Add Model")
                }

                if (selectedAdapter.supportsModelDiscovery) {
                  OasisButton(
                    onClick = {
                      isDiscovering = true
                      discoveryStatusBanner = null
                      onDiscoverDraftModels(buildConfigDraft(), apiKey) { res ->
                        isDiscovering = false
                        if (res.success) {
                          val existingIds = draftModels.map { it.modelId }.toSet()
                          var addedCount = 0
                          res.models.forEach { info ->
                            if (info.modelId !in existingIds) {
                              draftModels.add(
                                DraftModelInput(
                                  modelId = info.modelId,
                                  displayName = info.displayName,
                                  origin = ModelOrigin.DISCOVERED,
                                  capabilities = info.capabilities,
                                  contextWindowTokens = info.contextWindowTokens,
                                  isDefault = draftModels.isEmpty(),
                                )
                              )
                              addedCount++
                            }
                          }
                          discoveryStatusBanner =
                            true to "Discovered ${res.models.size} model(s) ($addedCount new added)."
                        } else {
                          discoveryStatusBanner = false to res.message
                        }
                      }
                    },
                    style = OasisButtonStyle.Secondary,
                    enabled = !isDiscovering,
                    modifier = Modifier.weight(1f).testTag("wizard_discover_models_button"),
                  ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isDiscovering) "Fetching…" else "Fetch API")
                  }
                }
              }

              if (selectedPreset.suggestedModelId.isNotEmpty() &&
                draftModels.none { it.modelId == selectedPreset.suggestedModelId }
              ) {
                Spacer(Modifier.height(OasisSpacing.xs))
                OasisButton(
                  onClick = {
                    val sample = selectedPreset.suggestedModelId
                    draftModels.add(
                      DraftModelInput(
                        modelId = sample,
                        displayName = sample,
                        origin = ModelOrigin.MANUAL,
                        isDefault = draftModels.isEmpty(),
                      )
                    )
                  },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("wizard_quick_add_suggested_model"),
                ) {
                  Text("Quick add ${selectedPreset.suggestedModelId}")
                }
              }
            }
          }

          discoveryStatusBanner?.let { (ok, message) ->
            item {
              OasisSurfacePanel(
                modifier = Modifier.fillMaxWidth().testTag("wizard_discovery_banner"),
                borderColor = if (ok) colors.statusSuccess else colors.statusWarning,
              ) {
                Text(
                  text = message,
                  style = MaterialTheme.typography.bodySmall,
                  color = if (ok) colors.statusSuccess else colors.statusWarning,
                )
              }
            }
          }

          if (draftModels.isEmpty()) {
            item {
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                Text(
                  text = "No models added yet. You can add manual models above, fetch from API, or add models after saving.",
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
            }
          } else {
            itemsIndexed(draftModels) { idx, model ->
              OasisSurfacePanel(
                modifier = Modifier.fillMaxWidth().testTag("wizard_draft_model_${model.modelId}"),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = model.displayName,
                      style = MaterialTheme.typography.titleSmall,
                      color = colors.textPrimary,
                    )
                    Text(
                      text = model.modelId,
                      style = OasisCodeTypography.codeSmall,
                      color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                      ModelOriginBadge(origin = model.origin)
                      if (model.isDefault) {
                        SmallMetaBadge(label = "Default", highlighted = true)
                      }
                      model.contextWindowTokens?.let { ctx ->
                        SmallMetaBadge(label = "${ctx / 1000}k ctx")
                      }
                    }
                  }
                  Row {
                    IconButton(
                      onClick = {
                        for (i in draftModels.indices) {
                          draftModels[i] = draftModels[i].copy(isDefault = i == idx)
                        }
                      },
                      modifier = Modifier.size(44.dp).testTag("wizard_set_default_${model.modelId}"),
                    ) {
                      Icon(
                        imageVector = if (model.isDefault) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                        contentDescription = "Set default model",
                        tint = if (model.isDefault) colors.textPrimary else colors.textMuted,
                      )
                    }
                    IconButton(
                      onClick = {
                        val wasDefault = draftModels[idx].isDefault
                        draftModels.removeAt(idx)
                        if (wasDefault && draftModels.isNotEmpty()) {
                          draftModels[0] = draftModels[0].copy(isDefault = true)
                        }
                      },
                      modifier = Modifier.size(44.dp).testTag("wizard_remove_model_${model.modelId}"),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove model",
                        tint = colors.textSecondary,
                      )
                    }
                  }
                }
              }
            }
          }
        }

        ProviderWizardStep.TEST_AND_SAVE -> {
          item {
            OasisSectionHeading(
              title = "Test Connection & Save",
              subtitle = "Run a live protocol probe or save now to test later.",
            )
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              ReviewRow("Provider", providerName.trim())
              ReviewRow("Preset", selectedPreset.displayName)
              ReviewRow("Config Label", configLabel.trim())
              ReviewRow("Base URL", baseUrl.trim().trimEnd('/'))
              ReviewRow("Protocol Adapter", selectedAdapter.displayName)
              ReviewRow(
                "API Key",
                ProviderCredentialVault.maskApiKey(apiKey) ?: "Not set (no auth header)",
              )
              ReviewRow(
                "Streaming Support",
                if (selectedAdapter.supportsStreaming) "Adapter supports streaming"
                else "Unavailable for unsupported protocol",
              )
              ReviewRow(
                "Default Model",
                draftModels.firstOrNull { it.isDefault }?.modelId
                  ?: draftModels.firstOrNull()?.modelId
                  ?: "None (${draftModels.size} configured)",
              )
            }
          }

          item {
            val defaultTestModel =
              draftModels.firstOrNull { it.isDefault }?.modelId
                ?: draftModels.firstOrNull()?.modelId
            OasisButton(
              onClick = {
                isTesting = true
                lastTestResult = null
                onTestDraftConnection(buildConfigDraft(), apiKey, defaultTestModel) { result ->
                  isTesting = false
                  lastTestResult = result
                }
              },
              style = OasisButtonStyle.Secondary,
              enabled = !isTesting && !isBusy,
              modifier = Modifier.fillMaxWidth().testTag("wizard_test_connection_button"),
            ) {
              Text(if (isTesting) "Testing Endpoint…" else stringResource(R.string.provider_wizard_test_connection))
            }
          }

          if (isTesting) {
            item {
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                OasisLoadingIndicator(message = "Probing ${selectedAdapter.displayName}…")
              }
            }
          }

          lastTestResult?.let { result ->
            item {
              val border =
                if (result.isSuccess) colors.statusSuccess
                else colors.statusError
              OasisSurfacePanel(
                modifier = Modifier.fillMaxWidth().testTag("wizard_test_result_panel"),
                borderColor = border,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector =
                      if (result.isSuccess) Icons.Outlined.CheckCircle
                      else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = border,
                  )
                  Text(
                    text = result.status.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = border,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Spacer(Modifier.weight(1f))
                  if (result.latencyMs > 0L) {
                    SmallMetaBadge(label = "${result.latencyMs} ms")
                  }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                  text = result.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textPrimary,
                )
                result.errorCategory?.let { cat ->
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = "Error Category: ${cat.displayName}",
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

    HorizontalDivider(color = colors.divider)

    // Sticky bottom navigation bar
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(
            start = OasisSpacing.md,
            end = OasisSpacing.md,
            top = OasisSpacing.sm,
            bottom = bottomContentPadding + OasisSpacing.sm,
          ),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
    ) {
      OasisButton(
        onClick = ::handleBack,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.weight(1f).testTag("wizard_back_button"),
      ) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (stepIndex == 0) "Cancel" else "Back")
      }

      if (currentStep != ProviderWizardStep.TEST_AND_SAVE) {
        OasisButton(
          onClick = {
            if (currentStep == ProviderWizardStep.CONNECTION) {
              providerNameTouched = true
              configLabelTouched = true
              baseUrlTouched = true
            }
            if (canProceedFromStep) {
              stepIndex += 1
            }
          },
          style = OasisButtonStyle.Primary,
          enabled = canProceedFromStep,
          modifier = Modifier.weight(1f).testTag("wizard_next_button"),
        ) {
          Text(stringResource(R.string.wizard_next))
          Spacer(Modifier.width(6.dp))
          Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
        }
      } else {
        OasisButton(
          onClick = {
            onSaveProvider(
              CreateProviderRequest(
                name = providerName,
                preset = selectedPreset,
                configDraft = buildConfigDraft(),
                rawApiKey = apiKey,
                models = draftModels.toList(),
                initialTestResult = lastTestResult,
              ),
            ) { result ->
              when (result) {
                is ProviderOperationResult.Success -> onProviderCreated(result.data)
                is ProviderOperationResult.Failure ->
                  onShowToast(result.message, OasisToastTone.ERROR)
              }
            }
          },
          style = OasisButtonStyle.Primary,
          enabled = !isBusy && !isTesting,
          modifier = Modifier.weight(1f).testTag("wizard_save_provider_button"),
        ) {
          Text(if (isBusy) "Saving…" else stringResource(R.string.provider_wizard_save))
        }
      }
    }
  }
}

@Composable
private fun ReviewRow(label: String, value: String) {
  val colors = OasisTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textMuted,
    )
    Spacer(Modifier.width(OasisSpacing.md))
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textPrimary,
      fontWeight = FontWeight.Medium,
    )
  }
}
