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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.mcp.presets.HiggsfieldPresetCoordinator
import com.example.data.mcp.presets.HiggsfieldSetupDraft
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldModelSpec
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.SecurityAuditEvent
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

enum class HiggsfieldInspectorTab(
  val label: String,
  val testTag: String,
) {
  OVERVIEW("Overview", "higgsfield_subtab_overview"),
  MODELS("Models", "higgsfield_subtab_models"),
  PRESETS("Presets", "higgsfield_subtab_presets"),
  JOBS("Generate & Jobs", "higgsfield_subtab_jobs"),
  SETTINGS("Settings", "higgsfield_subtab_settings"),
}

enum class HiggsfieldModelFilter(val label: String, val testTag: String) {
  ALL("All", "higgsfield_model_filter_all"),
  IMAGE("Image", "higgsfield_model_filter_image"),
  VIDEO("Video", "higgsfield_model_filter_video"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HiggsfieldPresetInspector(
  preset: McpPresetConnectionState,
  accountState: HiggsfieldAccountState,
  jobs: List<HiggsfieldGenerationJob>,
  activityLogs: List<SecurityAuditEvent>,
  projects: List<Project>,
  selectedProjectId: String?,
  projectMediaFiles: List<ProjectFile>,
  isBusy: Boolean,
  onSelectProject: (String) -> Unit,
  onRefreshCatalog: () -> Unit,
  onSaveSettings: (HiggsfieldSettings) -> Unit,
  onUploadProjectReference: (
    projectId: String,
    workspacePath: String,
    orderIndex: Int,
    onUploaded: (HiggsfieldReferenceAsset) -> Unit,
  ) -> Unit,
  onUploadPickedBytesReference: (
    projectId: String,
    displayName: String,
    mimeType: String,
    bytes: ByteArray,
    orderIndex: Int,
    onUploaded: (HiggsfieldReferenceAsset) -> Unit,
  ) -> Unit,
  onReuseResultAsReference: (
    sourceJobId: String,
    resultIndex: Int,
    targetProjectId: String,
    orderIndex: Int,
    onReused: (HiggsfieldReferenceAsset) -> Unit,
  ) -> Unit,
  onPrepareDraft: (HiggsfieldComposeRequest, onReady: (HiggsfieldGenerationJob) -> Unit) -> Unit,
  onConfirmSubmitJob: (String) -> Unit,
  onPollJob: (String) -> Unit,
  onCancelJob: (String) -> Unit,
  onSaveResultToProject: (jobId: String, resultIndex: Int, targetRelativePath: String?) -> Unit,
) {
  val colors = OasisTheme.colors
  var activeTab by rememberSaveable { mutableStateOf(HiggsfieldInspectorTab.OVERVIEW) }
  var modelFilter by rememberSaveable { mutableStateOf(HiggsfieldModelFilter.ALL) }
  var preselectedModelId by rememberSaveable { mutableStateOf<String?>(null) }
  var preselectedPresetId by rememberSaveable { mutableStateOf<String?>(null) }

  val settings =
    remember(preset.higgsfieldSettingsJson, preset.higgsfieldApiBaseUrl) {
      HiggsfieldPresetCoordinator.parseSettings(preset.higgsfieldSettingsJson)
        .copy(apiBaseUrl = preset.higgsfieldApiBaseUrl)
    }

  val hfEvents =
    remember(activityLogs) {
      activityLogs.filter { ev ->
        ev.integrationId == McpPresetId.HIGGSFIELD.integrationId ||
          ev.toolName?.startsWith("mcp__higgsfield__") == true ||
          ev.summary.contains("Higgsfield", ignoreCase = true)
      }
    }

  val warnings =
    remember(preset, accountState, settings) {
      buildList {
        if (!preset.hasValidClientConfig) {
          add("Developer API Key ID and Key Secret are required (separate from higgsfield.ai web login).")
        }
        if (accountState.jobsSubmittedToday >= settings.jobsLimitPerDay) {
          add("Daily Higgsfield job limit reached (${accountState.jobsSubmittedToday}/${settings.jobsLimitPerDay}).")
        }
        if (accountState.spendEstimatedTodayUsd >= settings.dailySpendCapUsd * 0.8) {
          add(
            "Estimated daily Higgsfield spend (${HiggsfieldPresetCoordinator.formatUsd(accountState.spendEstimatedTodayUsd)}) is near/at cap (${HiggsfieldPresetCoordinator.formatUsd(settings.dailySpendCapUsd)})."
          )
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
        .testTag("higgsfield_inspector_container"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      HiggsfieldInspectorTab.entries.forEach { tab ->
        val label =
          when (tab) {
            HiggsfieldInspectorTab.MODELS -> "${tab.label} (${accountState.models.size})"
            HiggsfieldInspectorTab.PRESETS -> "${tab.label} (${accountState.presets.size})"
            HiggsfieldInspectorTab.JOBS -> "${tab.label} (${jobs.size})"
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
      HiggsfieldInspectorTab.OVERVIEW -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("higgsfield_overview_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SmallMetaBadge(
              label = "Status: ${preset.connectionStatus.label}",
              highlighted = preset.isOperational,
            )
            SmallMetaBadge(label = accountState.catalogSource.label)
            SmallMetaBadge(
              label =
                if (accountState.balanceUsd != null) {
                  "Balance: ${HiggsfieldPresetCoordinator.formatUsd(accountState.balanceUsd)}"
                } else {
                  "Balance: open.higgsfield.ai"
                }
            )
            SmallMetaBadge(
              label = "Today: ${accountState.jobsSubmittedToday}/${settings.jobsLimitPerDay} jobs"
            )
          }

          val spendFrac =
            (accountState.spendEstimatedTodayUsd / settings.dailySpendCapUsd.coerceAtLeast(0.5))
              .toFloat()
              .coerceIn(0f, 1f)
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text =
                "Estimated Daily Spend: ${HiggsfieldPresetCoordinator.formatUsd(accountState.spendEstimatedTodayUsd)} / ${HiggsfieldPresetCoordinator.formatUsd(settings.dailySpendCapUsd)} · Max/Job: ${HiggsfieldPresetCoordinator.formatUsd(settings.maxEstimatedSpendPerJobUsd)}",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
            )
            LinearProgressIndicator(
              progress = { spendFrac },
              color = if (spendFrac >= 0.85f) colors.statusWarning else colors.textPrimary,
              trackColor = colors.borderSubtle,
              modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
            )
          }

          Text(
            text = accountState.balanceStatusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )

          if (warnings.isNotEmpty()) {
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.statusWarningSurface)
                  .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs)
                  .testTag("higgsfield_overview_warnings"),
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
                  text = "Billing & Guardrail Notices",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.statusWarning,
                )
              }
              warnings.forEach { w ->
                Text(
                  text = "• $w",
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textPrimary,
                )
              }
            }
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OasisButton(
              onClick = onRefreshCatalog,
              enabled = preset.hasValidClientConfig && !isBusy,
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("higgsfield_refresh_catalog_button"),
            ) {
              Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(4.dp))
              Text("Refresh Catalog & Auth")
            }

            OasisButton(
              onClick = { activeTab = HiggsfieldInspectorTab.JOBS },
              enabled = preset.isOperational,
              style = OasisButtonStyle.Primary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("higgsfield_quick_generate_button"),
            ) {
              Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(4.dp))
              Text("Open Studio")
            }
          }

          if (hfEvents.isNotEmpty()) {
            Text(
              text = "Recent Higgsfield Activity",
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
            )
            hfEvents.take(3).forEach { ev ->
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

      HiggsfieldInspectorTab.MODELS -> {
        val visibleModels =
          remember(accountState.models, modelFilter) {
            when (modelFilter) {
              HiggsfieldModelFilter.ALL -> accountState.models
              HiggsfieldModelFilter.IMAGE -> accountState.models.filter { it.isImageModel }
              HiggsfieldModelFilter.VIDEO -> accountState.models.filter { it.isVideoModel }
            }
          }
        Column(
          modifier = Modifier.fillMaxWidth().testTag("higgsfield_models_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            HiggsfieldModelFilter.entries.forEach { filter ->
              OasisPillChip(
                label = filter.label,
                selected = modelFilter == filter,
                onClick = { modelFilter = filter },
                modifier = Modifier.testTag(filter.testTag),
              )
            }
          }

          visibleModels.forEach { model ->
            HiggsfieldModelCard(
              model = model,
              onUseModel = {
                preselectedModelId = model.modelId
                activeTab = HiggsfieldInspectorTab.JOBS
              },
            )
          }
        }
      }

      HiggsfieldInspectorTab.PRESETS -> {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("higgsfield_presets_panel"),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          accountState.presets.forEach { cp ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(if (cp.isPublicApiSupported) colors.surfacePrimary else colors.statusWarningSurface)
                  .border(
                    1.dp,
                    if (cp.isPublicApiSupported) colors.borderSubtle else colors.statusWarning,
                    RoundedCornerShape(OasisRadii.sm),
                  )
                  .padding(OasisSpacing.xs)
                  .testTag(
                    if (cp.isPublicApiSupported) "higgsfield_preset_item_${cp.presetId}"
                    else "higgsfield_preset_unsupported_${cp.presetId}"
                  ),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${cp.displayName} (${cp.category})",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textPrimary,
                )
                SmallMetaBadge(
                  label = if (cp.isPublicApiSupported) "Public API" else "Web Only / Unsupported",
                  highlighted = cp.isPublicApiSupported,
                )
              }
              Text(
                text = cp.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              if (!cp.isPublicApiSupported && !cp.unsupportedReason.isNullOrBlank()) {
                Text(
                  text = cp.unsupportedReason,
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusWarning,
                )
              } else {
                if (cp.compatibleModelIds.isNotEmpty()) {
                  Text(
                    text = "Compatible: ${cp.compatibleModelIds.joinToString(", ")}",
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textMuted,
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.End,
                ) {
                  OasisButton(
                    onClick = {
                      preselectedPresetId = cp.presetId
                      cp.compatibleModelIds.firstOrNull()?.let { preselectedModelId = it }
                      activeTab = HiggsfieldInspectorTab.JOBS
                    },
                    style = OasisButtonStyle.Secondary,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                  ) {
                    Text("Use Workflow")
                  }
                }
              }
            }
          }
        }
      }

      HiggsfieldInspectorTab.JOBS -> {
        HiggsfieldStudioSection(
          isOperational = preset.isOperational,
          isBusy = isBusy,
          models = accountState.models,
          presets = accountState.presets,
          settings = settings,
          projects = projects,
          selectedProjectId = selectedProjectId,
          projectMediaFiles = projectMediaFiles,
          jobs = jobs,
          preselectedModelId = preselectedModelId,
          preselectedPresetId = preselectedPresetId,
          onSelectProject = onSelectProject,
          onUploadProjectReference = onUploadProjectReference,
          onUploadPickedBytesReference = onUploadPickedBytesReference,
          onReuseResultAsReference = onReuseResultAsReference,
          onPrepareDraft = onPrepareDraft,
          onConfirmSubmitJob = onConfirmSubmitJob,
          onPollJob = onPollJob,
          onCancelJob = onCancelJob,
          onSaveResultToProject = onSaveResultToProject,
        )
      }

      HiggsfieldInspectorTab.SETTINGS -> {
        HiggsfieldSettingsTab(
          settings = settings,
          isBusy = isBusy,
          onSaveSettings = onSaveSettings,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiggsfieldModelCard(
  model: HiggsfieldModelSpec,
  onUseModel: () -> Unit,
) {
  val colors = OasisTheme.colors
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(OasisRadii.sm))
        .background(colors.surfacePrimary)
        .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
        .padding(OasisSpacing.xs)
        .testTag("higgsfield_model_card_${model.modelId}"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
        Text(
          text = model.displayName,
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text = "${model.family} · ${model.modelId}",
          style = OasisCodeTypography.codeSmall,
          color = colors.textMuted,
        )
      }
      SmallMetaBadge(
        label = model.catalogSource.label,
        highlighted = model.available,
      )
    }

    Text(
      text = model.description,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      model.generationTypes.forEach { gt ->
        SmallMetaBadge(label = gt.label)
      }
      if (model.maxReferenceImages > 0) {
        SmallMetaBadge(label = "Max ${model.maxReferenceImages} Ref(s)")
      }
      if (model.requiresImageInput) {
        SmallMetaBadge(label = "Requires Image")
      }
      if (model.requiresVideoInput) {
        SmallMetaBadge(label = "Requires Video")
      }
      model.pricingUnitLabel?.let { price ->
        SmallMetaBadge(label = price)
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
    ) {
      OasisButton(
        onClick = onUseModel,
        style = OasisButtonStyle.Secondary,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier = Modifier.testTag("higgsfield_use_model_${model.modelId}"),
      ) {
        Text("Use Model")
      }
    }
  }
}

@Composable
private fun HiggsfieldSettingsTab(
  settings: HiggsfieldSettings,
  isBusy: Boolean,
  onSaveSettings: (HiggsfieldSettings) -> Unit,
) {
  var baseUrl by remember(settings.apiBaseUrl) { mutableStateOf(settings.apiBaseUrl) }
  var jobsLimit by remember(settings.jobsLimitPerDay) { mutableStateOf(settings.jobsLimitPerDay.toString()) }
  var maxPerJob by remember(settings.maxEstimatedSpendPerJobUsd) {
    mutableStateOf(settings.maxEstimatedSpendPerJobUsd.toString())
  }
  var dailyCap by remember(settings.dailySpendCapUsd) { mutableStateOf(settings.dailySpendCapUsd.toString()) }
  var defaultAr by remember(settings.defaultAspectRatio) { mutableStateOf(settings.defaultAspectRatio) }
  var defaultImgRes by remember(settings.defaultImageResolution) { mutableStateOf(settings.defaultImageResolution) }
  var defaultVidRes by remember(settings.defaultVideoResolution) { mutableStateOf(settings.defaultVideoResolution) }
  var defaultDur by remember(settings.defaultVideoDurationSec) { mutableStateOf(settings.defaultVideoDurationSec.toString()) }
  var webhookUrl by remember(settings.webhookRelayUrl) { mutableStateOf(settings.webhookRelayUrl) }

  Column(
    modifier = Modifier.fillMaxWidth().testTag("higgsfield_settings_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
  ) {
    OasisTextField(
      value = baseUrl,
      onValueChange = { baseUrl = it },
      label = "Developer API Base URL",
      placeholder = HiggsfieldSettings.DEFAULT_API_BASE_URL,
      inputTestTag = "higgsfield_settings_base_url_input",
    )
    OasisTextField(
      value = jobsLimit,
      onValueChange = { jobsLimit = it },
      label = "Max Jobs Per Day",
      placeholder = "25",
      inputTestTag = "higgsfield_settings_jobs_limit_input",
    )
    OasisTextField(
      value = maxPerJob,
      onValueChange = { maxPerJob = it },
      label = "Max Estimated Spend Per Job (USD)",
      placeholder = "5.0",
      inputTestTag = "higgsfield_settings_max_job_usd_input",
    )
    OasisTextField(
      value = dailyCap,
      onValueChange = { dailyCap = it },
      label = "Daily Estimated Spend Cap (USD)",
      placeholder = "25.0",
      inputTestTag = "higgsfield_settings_daily_cap_usd_input",
    )
    OasisTextField(
      value = defaultAr,
      onValueChange = { defaultAr = it },
      label = "Default Aspect Ratio",
      placeholder = "16:9",
      inputTestTag = "higgsfield_settings_aspect_ratio_input",
    )
    OasisTextField(
      value = defaultImgRes,
      onValueChange = { defaultImgRes = it },
      label = "Default Image Resolution",
      placeholder = "1024x1024",
    )
    OasisTextField(
      value = defaultVidRes,
      onValueChange = { defaultVidRes = it },
      label = "Default Video Resolution",
      placeholder = "720p",
    )
    OasisTextField(
      value = defaultDur,
      onValueChange = { defaultDur = it },
      label = "Default Video Duration (Seconds)",
      placeholder = "5",
    )
    OasisTextField(
      value = webhookUrl,
      onValueChange = { webhookUrl = it },
      label = "Optional External Webhook Relay URL (HTTPS)",
      placeholder = "https://relay.example.com/higgsfield-webhook",
    )

    OasisButton(
      onClick = {
        onSaveSettings(
          HiggsfieldSettings(
            apiBaseUrl = baseUrl.trim().ifBlank { HiggsfieldSettings.DEFAULT_API_BASE_URL },
            jobsLimitPerDay = jobsLimit.trim().toIntOrNull() ?: settings.jobsLimitPerDay,
            maxEstimatedSpendPerJobUsd = maxPerJob.trim().toDoubleOrNull() ?: settings.maxEstimatedSpendPerJobUsd,
            dailySpendCapUsd = dailyCap.trim().toDoubleOrNull() ?: settings.dailySpendCapUsd,
            defaultAspectRatio = defaultAr.trim().ifBlank { "16:9" },
            defaultImageResolution = defaultImgRes.trim().ifBlank { "1024x1024" },
            defaultVideoDurationSec = defaultDur.trim().toIntOrNull() ?: settings.defaultVideoDurationSec,
            defaultVideoResolution = defaultVidRes.trim().ifBlank { "720p" },
            webhookRelayUrl = webhookUrl.trim(),
          )
        )
      },
      enabled = !isBusy,
      style = OasisButtonStyle.Primary,
      modifier = Modifier.fillMaxWidth().testTag("higgsfield_save_settings_button"),
    ) {
      Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text("Save Higgsfield Settings")
    }
  }
}

@Composable
fun HiggsfieldPresetSetupDialog(
  preset: McpPresetConnectionState,
  projects: List<Project>,
  onSave: (HiggsfieldSetupDraft) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var apiKeyId by remember(preset.presetId) { mutableStateOf(preset.clientId) }
  var apiKeySecret by remember(preset.presetId) { mutableStateOf("") }
  var apiBaseUrl by remember(preset.presetId) { mutableStateOf(preset.higgsfieldApiBaseUrl) }
  var clearSecret by remember(preset.presetId) { mutableStateOf(false) }
  var selectedProjectId by remember(preset.presetId) { mutableStateOf(preset.projectScopeId) }
  val projectChoices = remember(projects) { listOf<String?>(null) + projects.map { it.id } }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Higgsfield Developer API Setup",
    modifier = Modifier.testTag("mcp_preset_setup_dialog_HIGGSFIELD"),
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
          text = "Developer API Key Pair (open.higgsfield.ai)",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text =
            "1. Sign in to open.higgsfield.ai and create an API Key ID + Key Secret.\n" +
              "2. Developer API billing & credits are separate from higgsfield.ai consumer subscriptions.\n" +
              "3. Your Key Secret is encrypted inside Android Keystore and never written to project files, AI prompts, or logs.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }

      OasisTextField(
        value = apiKeyId,
        onValueChange = { apiKeyId = it },
        label = "Higgsfield API Key ID",
        placeholder = "hf_key_id_...",
        inputTestTag = "higgsfield_api_key_id_input",
      )

      OasisTextField(
        value = apiKeySecret,
        onValueChange = {
          apiKeySecret = it
          if (it.isNotBlank()) clearSecret = false
        },
        label = "Higgsfield API Key Secret (Keystore Encrypted)",
        placeholder =
          if (preset.hasClientSecret) "Stored in Keystore (enter to replace)"
          else "Enter Key Secret from open.higgsfield.ai",
        visualTransformation = PasswordVisualTransformation(),
        inputTestTag = "higgsfield_api_key_secret_input",
      )

      OasisTextField(
        value = apiBaseUrl,
        onValueChange = { apiBaseUrl = it },
        label = "API Base URL",
        placeholder = HiggsfieldSettings.DEFAULT_API_BASE_URL,
        inputTestTag = "higgsfield_api_base_url_input",
      )

      if (preset.hasClientSecret) {
        OasisSwitchRow(
          title = "Remove stored API Key Secret",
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
          modifier = Modifier.testTag("mcp_preset_setup_cancel_HIGGSFIELD"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            onSave(
              HiggsfieldSetupDraft(
                apiKeyId = apiKeyId,
                apiKeySecret = apiKeySecret,
                clearApiKeySecret = clearSecret,
                apiBaseUrl = apiBaseUrl.trim().ifBlank { HiggsfieldSettings.DEFAULT_API_BASE_URL },
                enabled = preset.enabled,
                projectScopeId = selectedProjectId,
                defaultPermissionPolicy = preset.defaultPermissionPolicy,
                verifyImmediately = true,
              )
            )
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("mcp_preset_setup_save_HIGGSFIELD"),
        ) {
          Text("Save & Verify")
        }
      }
    }
  }
}
