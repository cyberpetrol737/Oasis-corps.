package com.example.domain.model

import java.util.Locale

enum class HiggsfieldCatalogSource(val label: String) {
  DYNAMIC_API("Dynamic API Catalog"),
  VERIFIED_DOCUMENTED_CATALOG("Verified Maintained Catalog"),
}

enum class HiggsfieldGenerationType(
  val storageKey: String,
  val label: String,
  val outputMediaKind: String,
) {
  TEXT_TO_IMAGE("TEXT_TO_IMAGE", "Text-to-Image", "image"),
  IMAGE_TO_IMAGE("IMAGE_TO_IMAGE", "Image-to-Image", "image"),
  TEXT_TO_VIDEO("TEXT_TO_VIDEO", "Text-to-Video", "video"),
  IMAGE_TO_VIDEO("IMAGE_TO_VIDEO", "Image-to-Video", "video"),
  MOTION_TRANSFER("MOTION_TRANSFER", "Motion Transfer", "video"),
  PRODUCT_VISUAL("PRODUCT_VISUAL", "Product Visual", "image");

  val isVideo: Boolean
    get() = outputMediaKind == "video"

  companion object {
    fun fromStorageKey(raw: String?): HiggsfieldGenerationType =
      entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) } ?: TEXT_TO_IMAGE
  }
}

enum class HiggsfieldMediaKind(val storageKey: String, val label: String) {
  IMAGE("IMAGE", "Image"),
  VIDEO("VIDEO", "Video"),
  AUDIO("AUDIO", "Audio");

  companion object {
    fun fromStorageKey(raw: String?): HiggsfieldMediaKind =
      entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) } ?: IMAGE
  }
}

data class HiggsfieldModelSpec(
  val modelId: String,
  val endpointPath: String,
  val displayName: String,
  val family: String,
  val description: String,
  val generationTypes: List<HiggsfieldGenerationType>,
  val supportedInputTypes: List<String>,
  val supportedAspectRatios: List<String> = emptyList(),
  val supportedResolutions: List<String> = emptyList(),
  val supportedDurationsSec: List<Int> = emptyList(),
  val maxOutputs: Int = 1,
  val maxReferenceImages: Int = 0,
  val requiresImageInput: Boolean = false,
  val requiresVideoInput: Boolean = false,
  val supportsMotionPreset: Boolean = false,
  val supportsSeed: Boolean = false,
  val estimatedUsdPerUnit: Double? = null,
  val pricingUnitLabel: String? = null,
  val pricingIsExact: Boolean = false,
  val maxOutputDescription: String = "",
  val available: Boolean = true,
  val catalogSource: HiggsfieldCatalogSource = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG,
  val unsupportedNotes: String? = null,
) {
  val isVideoModel: Boolean
    get() = generationTypes.any { it.isVideo }

  val isImageModel: Boolean
    get() = generationTypes.any { !it.isVideo }
}

data class HiggsfieldCreativePreset(
  val presetId: String,
  val displayName: String,
  val category: String,
  val description: String,
  val requiredInputs: List<String>,
  val optionalInputs: List<String> = emptyList(),
  val compatibleModelIds: List<String> = emptyList(),
  val supportedOutputTypes: List<String> = emptyList(),
  val motionId: String? = null,
  val defaultSettings: Map<String, String> = emptyMap(),
  val catalogSource: HiggsfieldCatalogSource = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG,
  val isPublicApiSupported: Boolean = true,
  val unsupportedReason: String? = null,
)

enum class HiggsfieldJobStatus(
  val storageKey: String,
  val label: String,
  val isTerminal: Boolean,
) {
  DRAFT("DRAFT", "Draft", false),
  AWAITING_APPROVAL("AWAITING_APPROVAL", "Awaiting Approval", false),
  SUBMITTED("SUBMITTED", "Submitted", false),
  QUEUED("QUEUED", "Queued", false),
  RUNNING("RUNNING", "Running", false),
  COMPLETED("COMPLETED", "Completed", true),
  FAILED("FAILED", "Failed", true),
  CANCELLED("CANCELLED", "Cancelled", true);

  val isCancellable: Boolean
    get() = this == SUBMITTED || this == QUEUED || this == AWAITING_APPROVAL || this == DRAFT

  companion object {
    fun fromStorageKey(raw: String?): HiggsfieldJobStatus =
      entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) } ?: DRAFT

    fun fromProviderStatus(raw: String?): HiggsfieldJobStatus =
      when (raw?.trim()?.lowercase(Locale.US)) {
        "queued", "pending", "in_queue" -> QUEUED
        "submitted", "accepted" -> SUBMITTED
        "in_progress", "running", "processing", "started" -> RUNNING
        "completed", "succeeded", "success", "done" -> COMPLETED
        "cancelled", "canceled", "aborted" -> CANCELLED
        "failed", "error", "nsfw", "blocked" -> FAILED
        else -> SUBMITTED
      }
  }
}

data class HiggsfieldReferenceAsset(
  val assetId: String,
  val projectId: String,
  val localRelativePath: String? = null,
  val sourceResultJobId: String? = null,
  val mediaKind: HiggsfieldMediaKind = HiggsfieldMediaKind.IMAGE,
  val contentType: String,
  val sizeBytes: Long,
  val orderIndex: Int,
  val publicUrl: String,
  val uploadedAtEpochMs: Long,
  val expiresAtEpochMs: Long? = null,
)

data class HiggsfieldCostEstimate(
  val estimatedUsd: Double?,
  val isExact: Boolean,
  val summary: String,
  val warningText: String,
)

data class HiggsfieldResultAsset(
  val index: Int,
  val mediaKind: HiggsfieldMediaKind,
  val url: String,
  val mimeType: String? = null,
  val width: Int? = null,
  val height: Int? = null,
  val durationSec: Double? = null,
  val expiresAtHint: String? = null,
)

data class HiggsfieldGenerationJob(
  val jobId: String,
  val providerRequestId: String? = null,
  val idempotencyKey: String,
  val projectId: String,
  val requestingPrincipal: String = "Workspace User",
  val requestingModelId: String? = null,
  val modelId: String,
  val modelDisplayName: String,
  val presetId: String? = null,
  val generationType: HiggsfieldGenerationType = HiggsfieldGenerationType.TEXT_TO_IMAGE,
  val prompt: String,
  val status: HiggsfieldJobStatus = HiggsfieldJobStatus.DRAFT,
  val parametersJson: String = "{}",
  val references: List<HiggsfieldReferenceAsset> = emptyList(),
  val outputCount: Int = 1,
  val estimatedCostUsd: Double? = null,
  val isExactEstimate: Boolean = false,
  val costSummary: String = "Estimate unavailable — check open.higgsfield.ai",
  val statusUrl: String? = null,
  val cancelUrl: String? = null,
  val results: List<HiggsfieldResultAsset> = emptyList(),
  val savedProjectPaths: List<String> = emptyList(),
  val errorMessage: String? = null,
  val billingNote: String? = null,
  val createdAtEpochMs: Long,
  val submittedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long = createdAtEpochMs,
  val completedAtEpochMs: Long? = null,
)

data class HiggsfieldSettings(
  val apiBaseUrl: String = DEFAULT_API_BASE_URL,
  val jobsLimitPerDay: Int = 25,
  val maxEstimatedSpendPerJobUsd: Double = 5.0,
  val dailySpendCapUsd: Double = 25.0,
  val defaultAspectRatio: String = "16:9",
  val defaultImageResolution: String = "1024x1024",
  val defaultVideoDurationSec: Int = 5,
  val defaultVideoResolution: String = "720p",
  val webhookRelayUrl: String = "",
) {
  companion object {
    const val DEFAULT_API_BASE_URL = "https://api.higgsfield.ai"
  }
}

data class HiggsfieldAccountState(
  val balanceUsd: Double? = null,
  val balanceCurrency: String = "USD",
  val balanceStatusMessage: String = "Balance endpoint not yet queried.",
  val spendEstimatedTodayUsd: Double = 0.0,
  val jobsSubmittedToday: Int = 0,
  val catalogSource: HiggsfieldCatalogSource = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG,
  val lastCatalogRefreshEpochMs: Long? = null,
  val models: List<HiggsfieldModelSpec> = emptyList(),
  val presets: List<HiggsfieldCreativePreset> = emptyList(),
)
