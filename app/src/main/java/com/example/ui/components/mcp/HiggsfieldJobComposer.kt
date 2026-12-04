package com.example.ui.components.mcp

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.mcp.presets.HiggsfieldPresetCoordinator
import com.example.domain.model.HiggsfieldCreativePreset
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldJobStatus
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldModelSpec
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

data class HiggsfieldComposeRequest(
  val projectId: String,
  val modelId: String,
  val prompt: String,
  val generationType: HiggsfieldGenerationType,
  val presetId: String?,
  val aspectRatio: String?,
  val resolution: String?,
  val durationSec: Int?,
  val outputCount: Int,
  val motionStrength: Double?,
  val references: List<HiggsfieldReferenceAsset>,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HiggsfieldStudioSection(
  isOperational: Boolean,
  isBusy: Boolean,
  models: List<HiggsfieldModelSpec>,
  presets: List<HiggsfieldCreativePreset>,
  settings: HiggsfieldSettings,
  projects: List<Project>,
  selectedProjectId: String?,
  projectMediaFiles: List<ProjectFile>,
  jobs: List<HiggsfieldGenerationJob>,
  preselectedModelId: String?,
  preselectedPresetId: String?,
  onSelectProject: (String) -> Unit,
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
  val context = LocalContext.current
  val availableModels = remember(models) { models.filter { it.available } }
  val supportedPresets = remember(presets) { presets.filter { it.isPublicApiSupported } }

  var selectedModelId by remember(availableModels) {
    mutableStateOf(
      preselectedModelId?.takeIf { id -> availableModels.any { it.modelId == id } }
        ?: availableModels.firstOrNull()?.modelId.orEmpty()
    )
  }
  LaunchedEffect(preselectedModelId) {
    if (!preselectedModelId.isNullOrBlank() && availableModels.any { it.modelId == preselectedModelId }) {
      selectedModelId = preselectedModelId
    }
  }

  var selectedPresetId by remember { mutableStateOf<String?>(preselectedPresetId) }
  LaunchedEffect(preselectedPresetId) {
    if (!preselectedPresetId.isNullOrBlank() && supportedPresets.any { it.presetId == preselectedPresetId }) {
      selectedPresetId = preselectedPresetId
    }
  }

  val activeModel =
    remember(selectedModelId, availableModels) {
      availableModels.firstOrNull { it.modelId == selectedModelId } ?: availableModels.firstOrNull()
    }
  val activePreset =
    remember(selectedPresetId, supportedPresets) {
      selectedPresetId?.let { pid -> supportedPresets.firstOrNull { it.presetId == pid } }
    }

  var prompt by remember { mutableStateOf("") }
  var selectedGenType by remember(activeModel?.modelId) {
    mutableStateOf(activeModel?.generationTypes?.firstOrNull() ?: HiggsfieldGenerationType.TEXT_TO_IMAGE)
  }
  var selectedAspectRatio by remember(activeModel?.modelId, settings.defaultAspectRatio) {
    val options = activeModel?.supportedAspectRatios.orEmpty()
    mutableStateOf(
      settings.defaultAspectRatio.takeIf { it in options } ?: options.firstOrNull().orEmpty()
    )
  }
  var selectedResolution by remember(activeModel?.modelId, settings) {
    val options = activeModel?.supportedResolutions.orEmpty()
    val preferred =
      if (activeModel?.isVideoModel == true) settings.defaultVideoResolution
      else settings.defaultImageResolution
    mutableStateOf(preferred.takeIf { it in options } ?: options.firstOrNull().orEmpty())
  }
  var selectedDuration by remember(activeModel?.modelId, settings.defaultVideoDurationSec) {
    val options = activeModel?.supportedDurationsSec.orEmpty()
    mutableStateOf(
      settings.defaultVideoDurationSec.takeIf { it in options } ?: options.firstOrNull()
    )
  }
  var outputCount by remember(activeModel?.modelId) { mutableStateOf(1) }
  var motionStrength by remember(activeModel?.modelId) { mutableStateOf(0.5) }
  var attachedRefs by remember(selectedProjectId) { mutableStateOf<List<HiggsfieldReferenceAsset>>(emptyList()) }
  var pendingConfirmJob by remember { mutableStateOf<HiggsfieldGenerationJob?>(null) }
  var pendingSaveTarget by remember { mutableStateOf<Triple<HiggsfieldGenerationJob, Int, String>?>(null) }

  val pickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
      val pid = selectedProjectId ?: return@rememberLauncherForActivityResult
      if (uri == null) return@rememberLauncherForActivityResult
      val resolver = context.contentResolver
      val mime = resolver.getType(uri) ?: "image/png"
      var fileName = "picked_media"
      resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) fileName = cursor.getString(idx) ?: fileName
        }
      }
      val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@rememberLauncherForActivityResult
      onUploadPickedBytesReference(pid, fileName, mime, bytes, attachedRefs.size) { uploaded ->
        attachedRefs = (attachedRefs + uploaded).sortedBy { it.orderIndex }
      }
    }

  Column(
    modifier = Modifier.fillMaxWidth().testTag("higgsfield_jobs_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // Composer Panel
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(OasisRadii.md))
          .background(colors.surfacePrimary)
          .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.md))
          .padding(OasisSpacing.sm)
          .testTag("higgsfield_composer_card"),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.AutoAwesome,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "Creative Generation Studio",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }

      if (projects.isEmpty()) {
        Text(
          text = "Create an Oasis project first so Higgsfield jobs and generated media stay isolated per project.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusWarning,
        )
      } else {
        val currentProject = projects.firstOrNull { it.id == selectedProjectId } ?: projects.first()
        OasisDropdownSelector(
          label = "Target Oasis Project",
          selectedOption = currentProject.id,
          options = projects.map { it.id },
          optionLabel = { pid -> projects.firstOrNull { it.id == pid }?.name ?: pid },
          onSelectOption = onSelectProject,
          modifier = Modifier.testTag("higgsfield_project_selector"),
        )
      }

      if (activeModel != null) {
        OasisDropdownSelector(
          label = "Model",
          selectedOption = activeModel.modelId,
          options = availableModels.map { it.modelId },
          optionLabel = { id ->
            val m = availableModels.firstOrNull { it.modelId == id }
            if (m != null) "${m.displayName} (${m.family})" else id
          },
          onSelectOption = { selectedModelId = it },
          modifier = Modifier.testTag("higgsfield_model_selector"),
        )

        val compatPresets =
          supportedPresets.filter {
            it.compatibleModelIds.isEmpty() || activeModel.modelId in it.compatibleModelIds
          }
        if (compatPresets.isNotEmpty()) {
          val presetOptions = listOf<String?>(null) + compatPresets.map { it.presetId }
          OasisDropdownSelector(
            label = "Workflow / Camera Preset",
            selectedOption = selectedPresetId.takeIf { it in compatPresets.map { p -> p.presetId } },
            options = presetOptions,
            optionLabel = { pid ->
              if (pid == null) "Custom Prompt (No Preset)"
              else compatPresets.firstOrNull { it.presetId == pid }?.displayName ?: pid
            },
            onSelectOption = { selectedPresetId = it },
            modifier = Modifier.testTag("higgsfield_preset_selector"),
          )
        }

        if (activeModel.generationTypes.size > 1) {
          Text(
            text = "Generation Mode",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            activeModel.generationTypes.forEach { mode ->
              OasisPillChip(
                label = mode.label,
                selected = selectedGenType == mode,
                onClick = { selectedGenType = mode },
                modifier = Modifier.testTag("higgsfield_mode_${mode.storageKey}"),
              )
            }
          }
        }

        OasisTextField(
          value = prompt,
          onValueChange = { prompt = it },
          label = "Creative Prompt",
          placeholder = "Describe camera framing, lighting, subject motion, and visual style…",
          singleLine = false,
          minLines = 2,
          maxLines = 4,
          inputTestTag = "higgsfield_prompt_input",
        )

        if (activeModel.supportedAspectRatios.isNotEmpty()) {
          Text(
            text = "Aspect Ratio",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            activeModel.supportedAspectRatios.forEach { ar ->
              OasisPillChip(
                label = ar,
                selected = selectedAspectRatio == ar,
                onClick = { selectedAspectRatio = ar },
              )
            }
          }
        }

        if (activeModel.supportedResolutions.isNotEmpty()) {
          Text(
            text = "Resolution",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            activeModel.supportedResolutions.forEach { res ->
              OasisPillChip(
                label = res,
                selected = selectedResolution == res,
                onClick = { selectedResolution = res },
              )
            }
          }
        }

        if (activeModel.isVideoModel && activeModel.supportedDurationsSec.isNotEmpty()) {
          Text(
            text = "Duration",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            activeModel.supportedDurationsSec.forEach { sec ->
              OasisPillChip(
                label = "${sec}s",
                selected = selectedDuration == sec,
                onClick = { selectedDuration = sec },
              )
            }
          }
        }

        if (activeModel.maxOutputs > 1) {
          Text(
            text = "Output Count",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            (1..activeModel.maxOutputs).forEach { count ->
              OasisPillChip(
                label = "$count",
                selected = outputCount == count,
                onClick = { outputCount = count },
              )
            }
          }
        }

        if (activeModel.supportsMotionPreset) {
          Text(
            text = "Motion Strength",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            listOf(0.25, 0.5, 0.75, 1.0).forEach { strength ->
              OasisPillChip(
                label = "${(strength * 100).toInt()}%",
                selected = motionStrength == strength,
                onClick = { motionStrength = strength },
              )
            }
          }
        }

        // Reference Image / Video Attachments
        if (activeModel.maxReferenceImages > 0 || activeModel.requiresImageInput || activeModel.requiresVideoInput) {
          HorizontalDivider(color = colors.divider)
          Text(
            text = "Reference Media (${attachedRefs.size}/${activeModel.maxReferenceImages.coerceAtLeast(1)})",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
          if (attachedRefs.isNotEmpty()) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              attachedRefs.forEachIndexed { idx, ref ->
                Row(
                  modifier =
                    Modifier
                      .clip(RoundedCornerShape(OasisRadii.pill))
                      .background(colors.surfaceSecondary)
                      .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.pill))
                      .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Text(
                    text = "#${idx + 1} ${ref.localRelativePath ?: ref.mediaKind.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  OasisIconButton(
                    onClick = {
                      attachedRefs =
                        attachedRefs.filterNot { it.assetId == ref.assetId }
                          .mapIndexed { newIdx, item -> item.copy(orderIndex = newIdx) }
                    },
                    icon = Icons.Outlined.Close,
                    contentDescription = "Remove reference ${idx + 1}",
                    size = 28.dp,
                  )
                }
              }
            }
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OasisButton(
              onClick = {
                pickerLauncher.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
              },
              enabled = isOperational && selectedProjectId != null && !isBusy,
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("higgsfield_pick_media_button"),
            ) {
              Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Pick Photo/Video")
            }

            projectMediaFiles.take(4).forEach { file ->
              OasisButton(
                onClick = {
                  val pid = selectedProjectId ?: return@OasisButton
                  onUploadProjectReference(pid, file.path, attachedRefs.size) { uploaded ->
                    attachedRefs = (attachedRefs + uploaded).sortedBy { it.orderIndex }
                  }
                },
                enabled = isOperational && selectedProjectId != null && !isBusy,
                style = OasisButtonStyle.Secondary,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
              ) {
                Text("Attach ${file.name}")
              }
            }
          }
        }

        Spacer(Modifier.height(4.dp))
        OasisButton(
          onClick = {
            val pid = selectedProjectId ?: return@OasisButton
            onPrepareDraft(
              HiggsfieldComposeRequest(
                projectId = pid,
                modelId = activeModel.modelId,
                prompt = prompt,
                generationType = selectedGenType,
                presetId = activePreset?.presetId,
                aspectRatio = selectedAspectRatio.takeIf { it.isNotBlank() },
                resolution = selectedResolution.takeIf { it.isNotBlank() },
                durationSec = if (activeModel.isVideoModel) selectedDuration else null,
                outputCount = outputCount,
                motionStrength = if (activeModel.supportsMotionPreset) motionStrength else null,
                references = attachedRefs,
              )
            ) { draftJob ->
              pendingConfirmJob = draftJob
            }
          },
          enabled = isOperational && selectedProjectId != null && prompt.isNotBlank() && !isBusy,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("higgsfield_review_generate_button"),
        ) {
          if (isBusy) {
            CircularProgressIndicator(
              modifier = Modifier.size(16.dp),
              strokeWidth = 2.dp,
              color = colors.buttonPrimaryText,
            )
            Spacer(Modifier.width(6.dp))
          }
          Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Review Cost & Generate")
        }
      }
    }

    // Jobs History Header
    Text(
      text = "Generation History (${jobs.size})",
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
    )
    if (jobs.isEmpty()) {
      Text(
        text = "No Higgsfield generation jobs submitted yet.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("higgsfield_jobs_empty"),
      )
    } else {
      jobs.forEach { job ->
        GenerationJobCard(
          job = job,
          isBusy = isBusy,
          onPoll = { onPollJob(job.jobId) },
          onCancel = { onCancelJob(job.jobId) },
          onRequestSaveResult = { idx ->
            val ext =
              if (job.results.getOrNull(idx)?.mediaKind == HiggsfieldMediaKind.VIDEO) "mp4"
              else "png"
            val slug = job.modelId.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "_")
            val suggested = "assets/higgsfield/${slug}_${job.jobId.takeLast(6)}_${idx + 1}.$ext"
            pendingSaveTarget = Triple(job, idx, suggested)
          },
          onReuseAsReference = { idx ->
            val pid = selectedProjectId ?: job.projectId
            onReuseResultAsReference(job.jobId, idx, pid, attachedRefs.size) { reused ->
              attachedRefs = (attachedRefs + reused).sortedBy { it.orderIndex }
            }
          },
          onOpenExternalUrl = { url ->
            runCatching {
              context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              )
            }
          },
        )
      }
    }
  }

  pendingConfirmJob?.let { draft ->
    OasisModalDialog(
      onDismissRequest = { pendingConfirmJob = null },
      title = "Confirm Paid Higgsfield Generation",
      modifier = Modifier.testTag("higgsfield_confirm_generation_dialog"),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        Text(
          text = "${draft.modelDisplayName} · ${draft.generationType.label}",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text = draft.costSummary,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.statusWarningSurface)
              .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs),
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
              text = "Paid Developer API Action",
              style = MaterialTheme.typography.labelMedium,
              color = colors.statusWarning,
            )
          }
          Text(
            text =
              draft.billingNote
                ?: "Uses open.higgsfield.ai USD developer balance (separate from consumer web credits).",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
        Text(
          text = "Idempotency-Key: ${draft.idempotencyKey}\nReferences: ${draft.references.size} · Outputs: ${draft.outputCount}",
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = { pendingConfirmJob = null },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f).testTag("higgsfield_confirm_cancel_button"),
          ) {
            Text("Cancel")
          }
          OasisButton(
            onClick = {
              val id = draft.jobId
              pendingConfirmJob = null
              onConfirmSubmitJob(id)
            },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("higgsfield_confirm_spend_button"),
          ) {
            Text("Confirm & Submit")
          }
        }
      }
    }
  }

  pendingSaveTarget?.let { (job, resultIdx, suggestedPath) ->
    var pathInput by remember(job.jobId, resultIdx) { mutableStateOf(suggestedPath) }
    OasisModalDialog(
      onDismissRequest = { pendingSaveTarget = null },
      title = "Save Generated Asset to Project",
      modifier = Modifier.testTag("higgsfield_save_result_dialog"),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        Text(
          text = "Downloads the media asset into your project directory (refuses to overwrite existing files) and creates a redacted .meta.json provenance sidecar.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        OasisTextField(
          value = pathInput,
          onValueChange = { pathInput = it },
          label = "Target Project Relative Path",
          placeholder = suggestedPath,
          inputTestTag = "higgsfield_save_path_input",
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = { pendingSaveTarget = null },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f),
          ) {
            Text("Cancel")
          }
          OasisButton(
            onClick = {
              val target = pathInput.trim().takeIf { it.isNotEmpty() }
              pendingSaveTarget = null
              onSaveResultToProject(job.jobId, resultIdx, target)
            },
            enabled = pathInput.isNotBlank(),
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("higgsfield_confirm_save_asset_button"),
          ) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Save Asset")
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenerationJobCard(
  job: HiggsfieldGenerationJob,
  isBusy: Boolean,
  onPoll: () -> Unit,
  onCancel: () -> Unit,
  onRequestSaveResult: (Int) -> Unit,
  onReuseAsReference: (Int) -> Unit,
  onOpenExternalUrl: (String) -> Unit,
) {
  val colors = OasisTheme.colors
  val borderColor =
    when (job.status) {
      HiggsfieldJobStatus.COMPLETED -> colors.statusSuccess
      HiggsfieldJobStatus.FAILED -> colors.statusError
      HiggsfieldJobStatus.CANCELLED -> colors.statusWarning
      else -> colors.borderSubtle
    }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(OasisRadii.md))
        .background(colors.surfacePrimary)
        .border(1.dp, borderColor, RoundedCornerShape(OasisRadii.md))
        .padding(OasisSpacing.sm)
        .testTag("higgsfield_job_card_${job.jobId}"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
        Text(
          text = job.modelDisplayName,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Text(
          text = "${job.generationType.label} · ${formatRelativeTimestamp(job.updatedAtEpochMs)}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )
      }
      SmallMetaBadge(
        label = job.status.label,
        highlighted = job.status == HiggsfieldJobStatus.COMPLETED,
      )
    }

    Text(
      text = job.prompt,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textPrimary,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
    )

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SmallMetaBadge(label = job.costSummary)
      job.providerRequestId?.let { rid ->
        SmallMetaBadge(label = "Req: ${rid.take(12)}")
      }
      if (job.references.isNotEmpty()) {
        SmallMetaBadge(label = "${job.references.size} Ref(s)")
      }
      if (job.savedProjectPaths.isNotEmpty()) {
        SmallMetaBadge(label = "Saved (${job.savedProjectPaths.size})", highlighted = true)
      }
    }

    if (!job.errorMessage.isNullOrBlank()) {
      Text(
        text = job.errorMessage,
        style = MaterialTheme.typography.bodySmall,
        color = colors.statusError,
      )
    }

    if (!job.status.isTerminal) {
      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        if (!job.providerRequestId.isNullOrBlank()) {
          OasisButton(
            onClick = onPoll,
            enabled = !isBusy,
            style = OasisButtonStyle.Secondary,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.testTag("higgsfield_poll_job_${job.jobId}"),
          ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("Poll Status")
          }
        }
        if (job.status.isCancellable) {
          OasisButton(
            onClick = onCancel,
            enabled = !isBusy,
            style = OasisButtonStyle.Destructive,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.testTag("higgsfield_cancel_job_${job.jobId}"),
          ) {
            Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("Cancel")
          }
        }
      }
    }

    if (job.results.isNotEmpty()) {
      job.results.forEachIndexed { idx, res ->
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.surfaceSecondary)
              .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (res.mediaKind == HiggsfieldMediaKind.IMAGE) {
            Box(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .height(150.dp)
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.canvas),
            ) {
              AsyncImage(
                model = res.url,
                contentDescription = "Generated Higgsfield image ${idx + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(150.dp),
              )
            }
          } else {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.VideoFile,
                contentDescription = null,
                tint = colors.textPrimary,
                modifier = Modifier.size(20.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Generated Video #${idx + 1}",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textPrimary,
                )
                val metaParts =
                  buildList {
                    if (res.width != null && res.height != null) add("${res.width}x${res.height}")
                    res.durationSec?.let { add("${it}s") }
                    res.expiresAtHint?.let { add("Expires: $it") }
                  }
                if (metaParts.isNotEmpty()) {
                  Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                  )
                }
              }
            }
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OasisButton(
              onClick = { onRequestSaveResult(idx) },
              style = OasisButtonStyle.Primary,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              modifier = Modifier.testTag("higgsfield_open_save_dialog_${job.jobId}_$idx"),
            ) {
              Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(4.dp))
              Text("Save to Project")
            }

            OasisButton(
              onClick = { onReuseAsReference(idx) },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              modifier = Modifier.testTag("higgsfield_reuse_result_${job.jobId}_$idx"),
            ) {
              Text("Reuse as Reference")
            }

            OasisButton(
              onClick = { onOpenExternalUrl(res.url) },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
              Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(4.dp))
              Text("Open URL")
            }
          }
        }
      }
    }

    if (job.savedProjectPaths.isNotEmpty()) {
      Text(
        text = "Project files: ${job.savedProjectPaths.joinToString(", ")}",
        style = OasisCodeTypography.codeSmall,
        color = colors.textSecondary,
        fontWeight = FontWeight.Medium,
      )
    }
  }
}
