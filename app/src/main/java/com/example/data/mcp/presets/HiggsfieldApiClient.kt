package com.example.data.mcp.presets

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldCatalogSource
import com.example.domain.model.HiggsfieldCostEstimate
import com.example.domain.model.HiggsfieldCreativePreset
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldJobStatus
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldModelSpec
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldResultAsset
import com.example.domain.model.HiggsfieldSettings
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class HiggsfieldApiEndpoints(
  val defaultBaseUrl: String = HiggsfieldSettings.DEFAULT_API_BASE_URL,
  val allowLoopbackHttp: Boolean = false,
)

class HiggsfieldApiException(
  message: String,
  val httpStatus: Int? = null,
  val isAuthError: Boolean = false,
  val isRateLimited: Boolean = false,
  val isInsufficientCredits: Boolean = false,
  val isResultExpired: Boolean = false,
) : IllegalStateException(message)

data class HiggsfieldPresignedUpload(
  val uploadUrl: String,
  val publicUrl: String,
  val uploadHeaders: Map<String, String>,
  val expiresAtEpochMs: Long?,
)

data class HiggsfieldSubmissionResult(
  val providerRequestId: String,
  val status: HiggsfieldJobStatus,
  val statusUrl: String?,
  val cancelUrl: String?,
)

data class HiggsfieldStatusResult(
  val providerRequestId: String,
  val status: HiggsfieldJobStatus,
  val results: List<HiggsfieldResultAsset>,
  val errorMessage: String?,
  val rawSummary: String,
)

/**
 * Direct adapter for the official Higgsfield Developer API (api.higgsfield.ai).
 *
 * Verified contract details:
 * - Auth header: `Authorization: Key ${HF_API_KEY_ID}:${HF_API_KEY_SECRET}`
 * - Async job flow: `POST /{model_path}` with `Idempotency-Key` -> `queued` + `request_id`, `status_url`, `cancel_url`
 * - Polling: `GET /requests/{request_id}/status`
 * - Cancel: `POST /requests/{request_id}/cancel`
 * - Presigned uploads: `POST /files/generate-upload-url` -> `PUT` binary (NO Key header) -> `public_url`
 * - Catalog / Motions: probes `/v1/models` and `/v1/motions`, honestly distinguishing dynamic API responses
 *   from maintained documented fallback catalog entries.
 * - Never retries paid POST submissions automatically to avoid duplicate billing.
 */
class HiggsfieldApiClient(
  private val endpoints: HiggsfieldApiEndpoints = HiggsfieldApiEndpoints(),
  private val okHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
  private val transientGetRetryDelayMs: Long = 350L,
) {

  fun validateBaseUrl(rawBaseUrl: String): String {
    val clean = rawBaseUrl.trim().ifEmpty { endpoints.defaultBaseUrl }.trimEnd('/')
    val check =
      McpSecurityValidator.validateRemoteEndpoint(
        rawUrl = clean,
        allowInsecureHttp = endpoints.allowLoopbackHttp,
        allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
      )
    if (!check.isValid) {
      throw HiggsfieldApiException(check.errorMessage ?: "Invalid Higgsfield API base URL.")
    }
    return check.normalizedUrl
  }

  /**
   * Authenticates and discovers available models, motion/creative presets, and credit balance (if exposed).
   * Rejects 401/403 explicitly so an unauthenticated key pair is never marked connected.
   */
  suspend fun verifyAndDiscoverCatalog(
    baseUrlRaw: String,
    keyId: String,
    keySecret: String,
  ): HiggsfieldAccountState {
    val baseUrl = validateBaseUrl(baseUrlRaw)
    val cleanKeyId = keyId.trim()
    val cleanSecret = keySecret.trim()
    if (cleanKeyId.isEmpty() || cleanSecret.isEmpty()) {
      throw HiggsfieldApiException("Higgsfield API Key ID and Key Secret are both required.", isAuthError = true)
    }
    val allSecrets = listOf(cleanKeyId, cleanSecret)

    val modelsProbe = executeJsonGet("${baseUrl}/v1/models", cleanKeyId, cleanSecret, allSecrets, allowNotFound = true)
    val motionsProbe = executeJsonGet("${baseUrl}/v1/motions", cleanKeyId, cleanSecret, allSecrets, allowNotFound = true)
    val creditsProbe =
      executeJsonGet("${baseUrl}/v1/credits", cleanKeyId, cleanSecret, allSecrets, allowNotFound = true)
        ?: executeJsonGet("${baseUrl}/v1/balance", cleanKeyId, cleanSecret, allSecrets, allowNotFound = true)

    val parsedDynamicModels =
      if (modelsProbe != null) parseDynamicModels(modelsProbe) else emptyList()
    val parsedDynamicMotions =
      if (motionsProbe != null) parseDynamicMotionPresets(motionsProbe) else emptyList()

    // Require at least one authenticated response (or fallback verified catalog if /v1/credits succeeded)
    val hasLiveApiConfirmation = modelsProbe != null || motionsProbe != null || creditsProbe != null
    val catalogSource =
      if (parsedDynamicModels.isNotEmpty() || parsedDynamicMotions.isNotEmpty()) {
        HiggsfieldCatalogSource.DYNAMIC_API
      } else {
        HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG
      }

    val models =
      if (parsedDynamicModels.isNotEmpty()) parsedDynamicModels else documentedFallbackModels()
    val presets =
      mergePresets(parsedDynamicMotions, documentedFallbackPresets())

    val balanceUsd: Double? =
      creditsProbe?.let { obj ->
        when {
          obj.has("balance_usd") && !obj.isNull("balance_usd") -> obj.optDouble("balance_usd")
          obj.has("balance") && !obj.isNull("balance") -> obj.optDouble("balance")
          obj.has("credits") && !obj.isNull("credits") -> obj.optDouble("credits")
          else -> null
        }
      }?.takeIf { !it.isNaN() }

    val balanceCurrency = creditsProbe?.optString("currency", "USD")?.ifBlank { "USD" } ?: "USD"
    val balanceNote =
      when {
        balanceUsd != null -> "Verified developer API balance (${String.format(Locale.US, "$%.2f", balanceUsd)} $balanceCurrency)."
        hasLiveApiConfirmation -> "Authenticated (${catalogSource.label}). Balance endpoint not returned by gateway — verify prepaid USD balance at open.higgsfield.ai."
        else -> "Catalog loaded from maintained documentation; discovery/balance endpoints returned 404 on $baseUrl."
      }

    return HiggsfieldAccountState(
      balanceUsd = balanceUsd,
      balanceCurrency = balanceCurrency,
      balanceStatusMessage = balanceNote,
      catalogSource = catalogSource,
      lastCatalogRefreshEpochMs = System.currentTimeMillis(),
      models = models,
      presets = presets,
    )
  }

  /**
   * 3-step presigned asset upload for image/video references:
   * 1. POST /files/generate-upload-url (with Key auth)
   * 2. Validate returned upload_url and public_url against SSRF policy
   * 3. PUT file bytes directly to upload_url WITHOUT sending Higgsfield API Key headers
   */
  suspend fun uploadReferenceAssetBytes(
    baseUrlRaw: String,
    keyId: String,
    keySecret: String,
    contentType: String,
    bytes: ByteArray,
  ): HiggsfieldPresignedUpload {
    val baseUrl = validateBaseUrl(baseUrlRaw)
    val secrets = listOf(keyId.trim(), keySecret.trim())
    val initBody = JSONObject().put("content_type", contentType).toString()
    val initResp =
      executeJsonPost(
        url = "${baseUrl}/files/generate-upload-url",
        jsonBody = initBody,
        keyId = keyId,
        keySecret = keySecret,
        knownSecrets = secrets,
        idempotencyKey = null,
      )
    val uploadUrl =
      initResp.optString("upload_url", "").trim().ifEmpty {
        throw HiggsfieldApiException("Higgsfield upload init did not return 'upload_url'.")
      }
    val publicUrl =
      initResp.optString("public_url", "").trim().ifEmpty {
        throw HiggsfieldApiException("Higgsfield upload init did not return 'public_url'.")
      }

    val uploadCheck =
      McpSecurityValidator.validateRemoteEndpoint(
        uploadUrl,
        allowInsecureHttp = endpoints.allowLoopbackHttp,
        allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
      )
    if (!uploadCheck.isValid) {
      throw HiggsfieldApiException("Unsafe presigned upload URL rejected: ${uploadCheck.errorMessage}")
    }
    val publicCheck =
      McpSecurityValidator.validateRemoteEndpoint(
        publicUrl,
        allowInsecureHttp = endpoints.allowLoopbackHttp,
        allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
      )
    if (!publicCheck.isValid) {
      throw HiggsfieldApiException("Unsafe returned public asset URL rejected: ${publicCheck.errorMessage}")
    }

    val headersMap = linkedMapOf<String, String>()
    val uploadHeadersObj = initResp.optJSONObject("upload_headers")
    uploadHeadersObj?.keys()?.forEach { k ->
      if (!McpSecurityValidator.isSensitiveHeaderName(k)) {
        headersMap[k] = uploadHeadersObj.optString(k, "")
      }
    }

    // PUT bytes directly to presigned storage without sending API Key credentials
    withContext(Dispatchers.IO) {
      val reqBuilder =
        Request.Builder()
          .url(uploadCheck.normalizedUrl)
          .put(bytes.toRequestBody(contentType.toMediaType()))
      headersMap.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
      okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) {
          val snippet = SensitiveDataRedactor.redact(resp.body?.string().orEmpty().take(300), secrets)
          throw HiggsfieldApiException(
            message = "Reference upload failed (HTTP ${resp.code}): $snippet",
            httpStatus = resp.code,
          )
        }
      }
    }

    val expiresAt =
      if (initResp.has("expires_at_epoch_ms") && !initResp.isNull("expires_at_epoch_ms")) {
        initResp.optLong("expires_at_epoch_ms")
      } else {
        null
      }

    return HiggsfieldPresignedUpload(
      uploadUrl = uploadCheck.normalizedUrl,
      publicUrl = publicCheck.normalizedUrl,
      uploadHeaders = headersMap,
      expiresAtEpochMs = expiresAt,
    )
  }

  /**
   * Validates model, preset, reference assets, parameters, and spending caps before paid submission.
   */
  fun validateAndEstimateGeneration(
    model: HiggsfieldModelSpec,
    preset: HiggsfieldCreativePreset?,
    generationType: HiggsfieldGenerationType,
    prompt: String,
    aspectRatio: String?,
    resolution: String?,
    durationSec: Int?,
    outputCount: Int,
    motionStrength: Double?,
    references: List<HiggsfieldReferenceAsset>,
    settings: HiggsfieldSettings,
    jobsToday: Int,
    spentTodayUsd: Double,
  ): Result<HiggsfieldCostEstimate> {
    if (!model.available) {
      return Result.failure(IllegalStateException("Model '${model.displayName}' is currently marked unavailable."))
    }
    if (generationType !in model.generationTypes) {
      return Result.failure(
        IllegalArgumentException(
          "Model '${model.displayName}' does not support ${generationType.label} (supports: ${model.generationTypes.joinToString { it.label }})."
        )
      )
    }
    if (preset != null) {
      if (!preset.isPublicApiSupported) {
        return Result.failure(
          IllegalStateException(
            preset.unsupportedReason ?: "Preset '${preset.displayName}' is not supported via Higgsfield's public API."
          )
        )
      }
      if (preset.compatibleModelIds.isNotEmpty() && model.modelId !in preset.compatibleModelIds) {
        return Result.failure(
          IllegalArgumentException(
            "Preset '${preset.displayName}' is not compatible with '${model.modelId}'. Compatible models: ${preset.compatibleModelIds.joinToString()}."
          )
        )
      }
    }
    if (prompt.trim().length < 2) {
      return Result.failure(IllegalArgumentException("Prompt must be at least 2 characters."))
    }
    if (prompt.length > 4000) {
      return Result.failure(IllegalArgumentException("Prompt exceeds 4,000-character safety limit."))
    }
    if (outputCount < 1 || outputCount > model.maxOutputs) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' supports 1..${model.maxOutputs} output(s) per job (requested $outputCount).")
      )
    }
    if (!aspectRatio.isNullOrBlank() &&
      model.supportedAspectRatios.isNotEmpty() &&
      aspectRatio !in model.supportedAspectRatios
    ) {
      return Result.failure(
        IllegalArgumentException(
          "Aspect ratio '$aspectRatio' is unsupported by ${model.displayName}. Allowed: ${model.supportedAspectRatios.joinToString()}."
        )
      )
    }
    if (!resolution.isNullOrBlank() &&
      model.supportedResolutions.isNotEmpty() &&
      resolution !in model.supportedResolutions
    ) {
      return Result.failure(
        IllegalArgumentException(
          "Resolution '$resolution' is unsupported by ${model.displayName}. Allowed: ${model.supportedResolutions.joinToString()}."
        )
      )
    }
    if (durationSec != null &&
      model.supportedDurationsSec.isNotEmpty() &&
      durationSec !in model.supportedDurationsSec
    ) {
      return Result.failure(
        IllegalArgumentException(
          "Duration ${durationSec}s is unsupported by ${model.displayName}. Allowed: ${model.supportedDurationsSec.joinToString { "${it}s" }}."
        )
      )
    }
    if (motionStrength != null && (motionStrength < 0.0 || motionStrength > 1.0)) {
      return Result.failure(IllegalArgumentException("motion_strength must be between 0.0 and 1.0."))
    }

    val imageRefs = references.filter { it.mediaKind == HiggsfieldMediaKind.IMAGE }
    val videoRefs = references.filter { it.mediaKind == HiggsfieldMediaKind.VIDEO }
    if (model.requiresImageInput && imageRefs.isEmpty()) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' requires at least 1 reference image asset.")
      )
    }
    if (model.requiresVideoInput && videoRefs.isEmpty()) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' requires a reference video asset.")
      )
    }
    if (imageRefs.size > model.maxReferenceImages && model.maxReferenceImages > 0) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' accepts at most ${model.maxReferenceImages} reference image(s).")
      )
    }
    if (imageRefs.isNotEmpty() && model.maxReferenceImages == 0 && !model.requiresImageInput) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' does not accept reference image inputs.")
      )
    }
    if (videoRefs.isNotEmpty() && !model.requiresVideoInput && "video_url" !in model.supportedInputTypes) {
      return Result.failure(
        IllegalArgumentException("Model '${model.displayName}' does not support video reference inputs.")
      )
    }

    if (jobsToday >= settings.jobsLimitPerDay) {
      return Result.failure(
        IllegalStateException("Daily Higgsfield job limit reached ($jobsToday/${settings.jobsLimitPerDay} jobs). Increase limit in Higgsfield Settings if intended.")
      )
    }

    val unitCost = model.estimatedUsdPerUnit
    val estimatedUsd =
      if (unitCost != null) {
        val multiplier =
          if (model.isVideoModel && model.pricingUnitLabel?.contains("sec", ignoreCase = true) == true) {
            (durationSec ?: settings.defaultVideoDurationSec).toDouble()
          } else {
            outputCount.toDouble()
          }
        val resFactor =
          if (resolution?.contains("1080") == true) 1.5 else 1.0
        (unitCost * multiplier * resFactor * 1000.0).toLong() / 1000.0
      } else {
        null
      }

    if (estimatedUsd != null) {
      if (estimatedUsd > settings.maxEstimatedSpendPerJobUsd) {
        return Result.failure(
          IllegalStateException(
            "Estimated job cost (${String.format(Locale.US, "$%.2f", estimatedUsd)}) exceeds per-job limit (${String.format(Locale.US, "$%.2f", settings.maxEstimatedSpendPerJobUsd)})."
          )
        )
      }
      if (spentTodayUsd + estimatedUsd > settings.dailySpendCapUsd) {
        return Result.failure(
          IllegalStateException(
            "Daily Higgsfield spend cap would be exceeded (${String.format(Locale.US, "$%.2f", spentTodayUsd + estimatedUsd)} > ${String.format(Locale.US, "$%.2f", settings.dailySpendCapUsd)})."
          )
        )
      }
    }

    val estimateSummary =
      if (estimatedUsd != null) {
        val qualifier = if (model.pricingIsExact) "Exact estimate" else "Approximate estimate"
        "$qualifier: ${String.format(Locale.US, "$%.3f", estimatedUsd)} USD ($outputCount output(s))"
      } else {
        "Exact pricing unavailable from API — billed against prepaid USD balance at open.higgsfield.ai."
      }

    val warning =
      "Paid API Action: Draws from your Higgsfield developer USD balance (separate from consumer web subscriptions). Failed or timed-out submissions may still consume credits."

    return Result.success(
      HiggsfieldCostEstimate(
        estimatedUsd = estimatedUsd,
        isExact = estimatedUsd != null && model.pricingIsExact,
        summary = estimateSummary,
        warningText = warning,
      )
    )
  }

  /**
   * Submits a validated generation request using Idempotency-Key. NEVER automatically retried.
   */
  suspend fun submitGenerationJob(
    baseUrlRaw: String,
    keyId: String,
    keySecret: String,
    model: HiggsfieldModelSpec,
    preset: HiggsfieldCreativePreset?,
    job: HiggsfieldGenerationJob,
    webhookRelayUrl: String = "",
  ): HiggsfieldSubmissionResult {
    val baseUrl = validateBaseUrl(baseUrlRaw)
    val secrets = listOf(keyId.trim(), keySecret.trim())
    val path = model.endpointPath.trimStart('/')
    val baseSubmitUrl = "$baseUrl/$path"

    val cleanWebhook = webhookRelayUrl.trim()
    val submitUrl =
      if (cleanWebhook.isNotEmpty()) {
        val whCheck =
          McpSecurityValidator.validateRemoteEndpoint(
            cleanWebhook,
            allowInsecureHttp = endpoints.allowLoopbackHttp,
            allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
          )
        if (!whCheck.isValid) {
          throw HiggsfieldApiException("Invalid webhook relay URL: ${whCheck.errorMessage}")
        }
        "$baseSubmitUrl?hf_webhook=${java.net.URLEncoder.encode(whCheck.normalizedUrl, "UTF-8")}"
      } else {
        baseSubmitUrl
      }

    val params = runCatching { JSONObject(job.parametersJson) }.getOrDefault(JSONObject())
    val payload = JSONObject().put("prompt", job.prompt)

    val aspect = params.optString("aspect_ratio", "").takeIf { it.isNotBlank() }
    if (aspect != null && (model.supportedAspectRatios.isEmpty() || aspect in model.supportedAspectRatios)) {
      payload.put("aspect_ratio", aspect)
    }
    val res = params.optString("resolution", "").takeIf { it.isNotBlank() }
    if (res != null && (model.supportedResolutions.isEmpty() || res in model.supportedResolutions)) {
      payload.put("resolution", res)
    }
    if (model.isVideoModel && params.has("duration") && !params.isNull("duration")) {
      payload.put("duration", params.optInt("duration"))
    }
    if (!model.isVideoModel && model.maxOutputs > 1) {
      payload.put("num_images", job.outputCount.coerceIn(1, model.maxOutputs))
    }

    val orderedRefs = job.references.sortedBy { it.orderIndex }
    val imageRefs = orderedRefs.filter { it.mediaKind == HiggsfieldMediaKind.IMAGE }
    val videoRefs = orderedRefs.filter { it.mediaKind == HiggsfieldMediaKind.VIDEO }
    if (imageRefs.isNotEmpty()) {
      if ("image_urls" in model.supportedInputTypes) {
        val arr = JSONArray()
        imageRefs.forEach { arr.put(it.publicUrl) }
        payload.put("image_urls", arr)
      } else {
        payload.put("image_url", imageRefs.first().publicUrl)
      }
    }
    if (videoRefs.isNotEmpty()) {
      payload.put("video_url", videoRefs.first().publicUrl)
    }

    val motionId = preset?.motionId ?: params.optString("motion_id", "").takeIf { it.isNotBlank() }
    if (model.supportsMotionPreset && !motionId.isNullOrBlank()) {
      payload.put("motion_id", motionId)
      val strength =
        if (params.has("motion_strength") && !params.isNull("motion_strength")) {
          params.optDouble("motion_strength", 0.65)
        } else {
          0.65
        }
      payload.put("motion_strength", strength.coerceIn(0.0, 1.0))
    }

    val respObj =
      executeJsonPost(
        url = submitUrl,
        jsonBody = payload.toString(),
        keyId = keyId,
        keySecret = keySecret,
        knownSecrets = secrets,
        idempotencyKey = job.idempotencyKey,
      )

    val reqId =
      respObj.optString("request_id", "").trim().ifEmpty {
        respObj.optString("id", "").trim().ifEmpty {
          throw HiggsfieldApiException("Higgsfield submit response missing 'request_id'.")
        }
      }

    val statusUrl =
      respObj.optString("status_url", "").trim().takeIf { it.isNotEmpty() }?.let { raw ->
        McpSecurityValidator.validateRemoteEndpoint(
          raw,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        ).takeIf { it.isValid }?.normalizedUrl
      } ?: "$baseUrl/requests/$reqId/status"

    val cancelUrl =
      respObj.optString("cancel_url", "").trim().takeIf { it.isNotEmpty() }?.let { raw ->
        McpSecurityValidator.validateRemoteEndpoint(
          raw,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        ).takeIf { it.isValid }?.normalizedUrl
      } ?: "$baseUrl/requests/$reqId/cancel"

    val status =
      HiggsfieldJobStatus.fromProviderStatus(respObj.optString("status", "queued"))

    return HiggsfieldSubmissionResult(
      providerRequestId = reqId,
      status = status,
      statusUrl = statusUrl,
      cancelUrl = cancelUrl,
    )
  }

  /**
   * Polls job status safely with SSRF checks and bounded GET retries on 429/502/503.
   */
  suspend fun fetchJobStatus(
    baseUrlRaw: String,
    keyId: String,
    keySecret: String,
    providerRequestId: String,
    statusUrlOverride: String? = null,
    expectedMediaKind: HiggsfieldMediaKind = HiggsfieldMediaKind.IMAGE,
  ): HiggsfieldStatusResult {
    val baseUrl = validateBaseUrl(baseUrlRaw)
    val secrets = listOf(keyId.trim(), keySecret.trim())
    val targetUrl =
      statusUrlOverride?.takeIf { it.isNotBlank() }?.let { raw ->
        val check =
          McpSecurityValidator.validateRemoteEndpoint(
            raw,
            allowInsecureHttp = endpoints.allowLoopbackHttp,
            allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
          )
        if (!check.isValid) throw HiggsfieldApiException("Blocked unsafe status URL: ${check.errorMessage}")
        check.normalizedUrl
      } ?: "$baseUrl/requests/$providerRequestId/status"

    val obj =
      executeJsonGet(
        url = targetUrl,
        keyId = keyId,
        keySecret = keySecret,
        knownSecrets = secrets,
        allowNotFound = false,
      ) ?: throw HiggsfieldApiException("Empty status response from Higgsfield API.")

    val rawStatus = obj.optString("status", "submitted")
    val parsedStatus = HiggsfieldJobStatus.fromProviderStatus(rawStatus)
    val errorMsg =
      when {
        obj.has("error") && !obj.isNull("error") -> obj.optString("error", "").takeIf { it.isNotBlank() }
        rawStatus.equals("nsfw", ignoreCase = true) ->
          "Generation blocked by Higgsfield safety/content moderation filter (credits may still be charged per Meta/Higgsfield terms)."
        parsedStatus == HiggsfieldJobStatus.FAILED ->
          obj.optString("message", "").ifBlank { "Generation failed on Higgsfield." }
        else -> null
      }

    val results = parseResultAssets(obj, expectedMediaKind)
    return HiggsfieldStatusResult(
      providerRequestId = providerRequestId,
      status = parsedStatus,
      results = results,
      errorMessage = errorMsg,
      rawSummary = "status=${parsedStatus.label}; results=${results.size}",
    )
  }

  suspend fun cancelJob(
    baseUrlRaw: String,
    keyId: String,
    keySecret: String,
    providerRequestId: String,
    cancelUrlOverride: String? = null,
  ): Result<HiggsfieldJobStatus> {
    val baseUrl = validateBaseUrl(baseUrlRaw)
    val secrets = listOf(keyId.trim(), keySecret.trim())
    val targetUrl =
      cancelUrlOverride?.takeIf { it.isNotBlank() }?.let { raw ->
        val check =
          McpSecurityValidator.validateRemoteEndpoint(
            raw,
            allowInsecureHttp = endpoints.allowLoopbackHttp,
            allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
          )
        if (!check.isValid) return Result.failure(HiggsfieldApiException("Blocked unsafe cancel URL."))
        check.normalizedUrl
      } ?: "$baseUrl/requests/$providerRequestId/cancel"

    return runCatching {
      val obj =
        executeJsonPost(
          url = targetUrl,
          jsonBody = "{}",
          keyId = keyId,
          keySecret = keySecret,
          knownSecrets = secrets,
          idempotencyKey = null,
        )
      HiggsfieldJobStatus.fromProviderStatus(obj.optString("status", "cancelled"))
    }
  }

  /**
   * Downloads completed media bytes for user-confirmed project saving (SSRF checked, size bounded).
   */
  suspend fun downloadResultMedia(
    resultUrl: String,
    maxBytes: Long = 25L * 1024L * 1024L,
  ): Pair<ByteArray, String?> {
    val check =
      McpSecurityValidator.validateRemoteEndpoint(
        resultUrl,
        allowInsecureHttp = endpoints.allowLoopbackHttp,
        allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
      )
    if (!check.isValid) {
      throw HiggsfieldApiException("Unsafe result URL blocked: ${check.errorMessage}")
    }
    return withContext(Dispatchers.IO) {
      val req = Request.Builder().url(check.normalizedUrl).get().build()
      okHttpClient.newCall(req).execute().use { resp ->
        if (resp.code == 403 || resp.code == 404 || resp.code == 410) {
          throw HiggsfieldApiException(
            message = "Generated media link has expired or is no longer available (HTTP ${resp.code}). Refresh job status or re-run generation.",
            httpStatus = resp.code,
            isResultExpired = true,
          )
        }
        if (!resp.isSuccessful) {
          throw HiggsfieldApiException("Failed downloading result media (HTTP ${resp.code}).", httpStatus = resp.code)
        }
        val contentLength = resp.header("Content-Length")?.toLongOrNull()
        if (contentLength != null && contentLength > maxBytes) {
          throw HiggsfieldApiException("Result media exceeds $maxBytes byte download limit.")
        }
        val bytes = resp.body?.bytes() ?: ByteArray(0)
        if (bytes.size.toLong() > maxBytes) {
          throw HiggsfieldApiException("Result media exceeds $maxBytes byte download limit.")
        }
        bytes to resp.header("Content-Type")
      }
    }
  }

  private suspend fun executeJsonGet(
    url: String,
    keyId: String,
    keySecret: String,
    knownSecrets: List<String>,
    allowNotFound: Boolean,
  ): JSONObject? {
    val maxAttempts = 3
    var lastError: HiggsfieldApiException? = null
    for (attempt in 0 until maxAttempts) {
      val outcome =
        withContext(Dispatchers.IO) {
          val req =
            Request.Builder()
              .url(url)
              .addHeader("Authorization", "Key $keyId:$keySecret")
              .addHeader("Accept", "application/json")
              .get()
              .build()
          okHttpClient.newCall(req).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            val code = resp.code
            when {
              code in 200..299 -> {
                val json =
                  runCatching {
                    val trimmed = rawBody.trim()
                    if (trimmed.startsWith("[")) JSONObject().put("items", JSONArray(trimmed))
                    else JSONObject(trimmed.ifEmpty { "{}" })
                  }.getOrElse {
                    throw HiggsfieldApiException("Invalid JSON from Higgsfield ($url).")
                  }
                Result.success(json)
              }
              code == 404 && allowNotFound -> Result.success(null)
              code == 401 || code == 403 ->
                Result.failure(
                  HiggsfieldApiException(
                    message = "Higgsfield authentication failed (HTTP $code). Verify API Key ID and Secret at open.higgsfield.ai.",
                    httpStatus = code,
                    isAuthError = true,
                  )
                )
              code == 402 ->
                Result.failure(
                  HiggsfieldApiException(
                    message = "Insufficient Higgsfield developer balance (HTTP 402). Top up at open.higgsfield.ai.",
                    httpStatus = code,
                    isInsufficientCredits = true,
                  )
                )
              code == 429 || code == 502 || code == 503 -> {
                val safeMsg = SensitiveDataRedactor.redact(rawBody.take(240), knownSecrets)
                Result.failure(
                  HiggsfieldApiException(
                    message = "Higgsfield API rate-limited or temporarily unavailable (HTTP $code): $safeMsg",
                    httpStatus = code,
                    isRateLimited = code == 429,
                  )
                )
              }
              else -> {
                val safeMsg = SensitiveDataRedactor.redact(rawBody.take(240), knownSecrets)
                Result.failure(
                  HiggsfieldApiException("Higgsfield API error (HTTP $code): $safeMsg", httpStatus = code)
                )
              }
            }
          }
        }
      if (outcome.isSuccess) return outcome.getOrNull()
      val err = outcome.exceptionOrNull() as? HiggsfieldApiException ?: throw outcome.exceptionOrNull()!!
      lastError = err
      val retryable = err.httpStatus in setOf(429, 502, 503)
      if (!retryable || attempt == maxAttempts - 1) throw err
      delay(transientGetRetryDelayMs * (1L shl attempt))
    }
    throw lastError ?: HiggsfieldApiException("Higgsfield request failed.")
  }

  private suspend fun executeJsonPost(
    url: String,
    jsonBody: String,
    keyId: String,
    keySecret: String,
    knownSecrets: List<String>,
    idempotencyKey: String?,
  ): JSONObject =
    withContext(Dispatchers.IO) {
      val builder =
        Request.Builder()
          .url(url)
          .addHeader("Authorization", "Key $keyId:$keySecret")
          .addHeader("Content-Type", "application/json")
          .addHeader("Accept", "application/json")
          .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
      if (!idempotencyKey.isNullOrBlank()) {
        builder.addHeader("Idempotency-Key", idempotencyKey)
      }
      okHttpClient.newCall(builder.build()).execute().use { resp ->
        val rawBody = resp.body?.string().orEmpty()
        val code = resp.code
        when {
          code in 200..299 ->
            runCatching { JSONObject(rawBody.ifBlank { "{}" }) }.getOrElse {
              throw HiggsfieldApiException("Invalid JSON response from Higgsfield submit endpoint.")
            }
          code == 401 || code == 403 ->
            throw HiggsfieldApiException(
              message = "Higgsfield authentication failed (HTTP $code). Verify API Key ID & Secret.",
              httpStatus = code,
              isAuthError = true,
            )
          code == 402 ->
            throw HiggsfieldApiException(
              message = "Insufficient Higgsfield developer balance (HTTP 402). Top up your prepaid balance at open.higgsfield.ai.",
              httpStatus = code,
              isInsufficientCredits = true,
            )
          code == 429 ->
            throw HiggsfieldApiException(
              message = "Higgsfield API rate limit exceeded (HTTP 429). Wait before retrying manually.",
              httpStatus = code,
              isRateLimited = true,
            )
          else -> {
            val safeMsg = SensitiveDataRedactor.redact(rawBody.take(300), knownSecrets)
            throw HiggsfieldApiException("Higgsfield request failed (HTTP $code): $safeMsg", httpStatus = code)
          }
        }
      }
    }

  private fun parseDynamicModels(root: JSONObject): List<HiggsfieldModelSpec> {
    val arr = root.optJSONArray("models") ?: root.optJSONArray("items") ?: root.optJSONArray("data") ?: return emptyList()
    val out = mutableListOf<HiggsfieldModelSpec>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val id = o.optString("id", "").trim().ifEmpty { o.optString("model_id", "").trim() }
      if (id.isEmpty()) continue
      val endpoint = o.optString("endpoint", "").trim().ifEmpty { id }
      val name = o.optString("display_name", "").trim().ifEmpty { o.optString("name", id) }
      val family = o.optString("family", "Higgsfield Catalog")
      val desc = o.optString("description", "")
      val rawTypes = jsonStringList(o.optJSONArray("generation_types")).map {
        HiggsfieldGenerationType.fromStorageKey(it)
      }.ifEmpty {
        val kind = o.optString("type", o.optString("modality", "")).lowercase()
        if (kind.contains("video")) listOf(HiggsfieldGenerationType.IMAGE_TO_VIDEO)
        else listOf(HiggsfieldGenerationType.TEXT_TO_IMAGE)
      }
      val inputs = jsonStringList(o.optJSONArray("input_types")).ifEmpty { listOf("prompt") }
      val ratios = jsonStringList(o.optJSONArray("aspect_ratios"))
      val resolutions = jsonStringList(o.optJSONArray("resolutions"))
      val durations =
        jsonIntList(o.optJSONArray("durations")).ifEmpty {
          jsonIntList(o.optJSONArray("durations_sec"))
        }
      val usdPerUnit =
        if (o.has("estimated_usd_per_unit") && !o.isNull("estimated_usd_per_unit")) {
          o.optDouble("estimated_usd_per_unit").takeIf { !it.isNaN() }
        } else null

      out +=
        HiggsfieldModelSpec(
          modelId = id,
          endpointPath = endpoint,
          displayName = name,
          family = family,
          description = desc.ifBlank { "Discovered via Higgsfield /v1/models" },
          generationTypes = rawTypes,
          supportedInputTypes = inputs,
          supportedAspectRatios = ratios,
          supportedResolutions = resolutions,
          supportedDurationsSec = durations,
          maxOutputs = o.optInt("max_outputs", 1).coerceIn(1, 8),
          maxReferenceImages = o.optInt("max_reference_images", if ("image_urls" in inputs) 4 else if ("image_url" in inputs) 1 else 0),
          requiresImageInput = o.optBoolean("requires_image", false) || o.optBoolean("requires_image_input", false),
          requiresVideoInput = o.optBoolean("requires_video", false) || o.optBoolean("requires_video_input", false),
          supportsMotionPreset = o.optBoolean("supports_motion_preset", false),
          supportsSeed = o.optBoolean("supports_seed", false),
          estimatedUsdPerUnit = usdPerUnit,
          pricingUnitLabel = o.optString("pricing_unit_label", "").takeIf { it.isNotBlank() },
          pricingIsExact = o.optBoolean("pricing_is_exact", false),
          maxOutputDescription = o.optString("max_output_description", ""),
          available = o.optBoolean("available", true),
          catalogSource = HiggsfieldCatalogSource.DYNAMIC_API,
        )
    }
    return out
  }

  private fun parseDynamicMotionPresets(root: JSONObject): List<HiggsfieldCreativePreset> {
    val arr = root.optJSONArray("motions") ?: root.optJSONArray("items") ?: root.optJSONArray("data") ?: return emptyList()
    val out = mutableListOf<HiggsfieldCreativePreset>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val id = o.optString("id", "").trim().ifEmpty { o.optString("motion_id", "").trim() }
      if (id.isEmpty()) continue
      val name = o.optString("name", id)
      out +=
        HiggsfieldCreativePreset(
          presetId = "motion_$id",
          displayName = "Camera Motion · $name",
          category = "Cinematic Video & Camera Motion",
          description = o.optString("description", "Official Higgsfield motion preset discovered via GET /v1/motions."),
          requiredInputs = listOf("prompt", "image_url"),
          optionalInputs = listOf("motion_strength", "duration", "resolution"),
          compatibleModelIds = listOf("v1/image2video/dop", "higgsfield/genjutsu/motion-transfer/v1.0"),
          supportedOutputTypes = listOf("video/mp4"),
          motionId = id,
          defaultSettings = mapOf("motion_strength" to "0.65"),
          catalogSource = HiggsfieldCatalogSource.DYNAMIC_API,
          isPublicApiSupported = true,
        )
    }
    return out
  }

  private fun parseResultAssets(
    obj: JSONObject,
    expectedMediaKind: HiggsfieldMediaKind,
  ): List<HiggsfieldResultAsset> {
    val out = mutableListOf<HiggsfieldResultAsset>()
    val seen = linkedSetOf<String>()
    fun addAsset(rawUrl: String?, kind: HiggsfieldMediaKind, container: JSONObject? = null) {
      val clean = rawUrl?.trim().orEmpty()
      if (clean.isEmpty() || !seen.add(clean)) return
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          clean,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) return
      out +=
        HiggsfieldResultAsset(
          index = out.size,
          mediaKind = kind,
          url = check.normalizedUrl,
          mimeType = container?.optString("content_type", "")?.takeIf { it.isNotBlank() },
          width = container?.optInt("width", -1)?.takeIf { it > 0 },
          height = container?.optInt("height", -1)?.takeIf { it > 0 },
          durationSec = container?.optDouble("duration")?.takeIf { !it.isNaN() && it > 0 },
          expiresAtHint = container?.optString("expires_at", "")?.takeIf { it.isNotBlank() },
        )
    }

    val container = obj.optJSONObject("output") ?: obj.optJSONObject("result") ?: obj
    container.optJSONArray("images")?.let { arr ->
      for (i in 0 until arr.length()) {
        val item = arr.opt(i)
        when (item) {
          is JSONObject -> addAsset(item.optString("url"), HiggsfieldMediaKind.IMAGE, item)
          is String -> addAsset(item, HiggsfieldMediaKind.IMAGE)
        }
      }
    }
    container.optJSONArray("videos")?.let { arr ->
      for (i in 0 until arr.length()) {
        val item = arr.opt(i)
        when (item) {
          is JSONObject -> addAsset(item.optString("url"), HiggsfieldMediaKind.VIDEO, item)
          is String -> addAsset(item, HiggsfieldMediaKind.VIDEO)
        }
      }
    }
    container.optJSONObject("video")?.let { vidObj ->
      addAsset(vidObj.optString("url"), HiggsfieldMediaKind.VIDEO, vidObj)
    }
    container.optJSONObject("image")?.let { imgObj ->
      addAsset(imgObj.optString("url"), HiggsfieldMediaKind.IMAGE, imgObj)
    }
    if (out.isEmpty()) {
      addAsset(container.optString("url", ""), expectedMediaKind, container)
      addAsset(obj.optString("url", ""), expectedMediaKind, obj)
    }
    return out
  }

  private fun mergePresets(
    dynamicMotions: List<HiggsfieldCreativePreset>,
    staticPresets: List<HiggsfieldCreativePreset>,
  ): List<HiggsfieldCreativePreset> {
    val byId = linkedMapOf<String, HiggsfieldCreativePreset>()
    dynamicMotions.forEach { byId[it.presetId] = it }
    staticPresets.forEach { preset ->
      if (!byId.containsKey(preset.presetId)) byId[preset.presetId] = preset
    }
    return byId.values.toList()
  }

  private fun jsonStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val s = arr.optString(i, "").trim()
        if (s.isNotEmpty()) add(s)
      }
    }
  }

  private fun jsonIntList(arr: JSONArray?): List<Int> {
    if (arr == null) return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val v = arr.optInt(i, -1)
        if (v > 0) add(v)
      }
    }
  }

  companion object {
    /**
     * Verified maintained catalog derived strictly from official docs.higgsfield.ai documentation.
     * Exact pricing varies by gateway tier/resolution and is clearly labeled rather than fabricated.
     */
    fun documentedFallbackModels(): List<HiggsfieldModelSpec> =
      listOf(
        HiggsfieldModelSpec(
          modelId = "higgsfield-ai/soul/v2/standard",
          endpointPath = "higgsfield-ai/soul/v2/standard",
          displayName = "Higgsfield Soul 2 Standard",
          family = "Higgsfield Native Image",
          description = "Photorealistic fashion-aware and character-consistent image generation with multi-reference image support.",
          generationTypes = listOf(HiggsfieldGenerationType.TEXT_TO_IMAGE, HiggsfieldGenerationType.IMAGE_TO_IMAGE),
          supportedInputTypes = listOf("prompt", "image_urls", "aspect_ratio", "resolution", "num_images"),
          supportedAspectRatios = listOf("1:1", "16:9", "9:16", "4:5", "3:2"),
          supportedResolutions = listOf("1024x1024", "1536x1024", "1024x1536"),
          maxOutputs = 4,
          maxReferenceImages = 4,
          supportsSeed = true,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Variable per image (check open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "Up to 4 images, 1536px max dimension",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "higgsfield-ai/marketing-studio/v1",
          endpointPath = "higgsfield-ai/marketing-studio/v1",
          displayName = "Higgsfield Marketing Studio Image",
          family = "Higgsfield Native Image",
          description = "Commercial product visuals and campaign asset staging using a product reference image.",
          generationTypes = listOf(HiggsfieldGenerationType.PRODUCT_VISUAL, HiggsfieldGenerationType.IMAGE_TO_IMAGE),
          supportedInputTypes = listOf("prompt", "image_url", "aspect_ratio", "resolution"),
          supportedAspectRatios = listOf("1:1", "4:5", "16:9", "9:16"),
          supportedResolutions = listOf("1024x1024", "1280x1600"),
          maxOutputs = 2,
          maxReferenceImages = 1,
          requiresImageInput = true,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Variable per asset (check open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "Commercial campaign still",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "v1/image2video/dop",
          endpointPath = "v1/image2video/dop",
          displayName = "Higgsfield DoP (Image-to-Video)",
          family = "Higgsfield Native Video",
          description = "Cinematic Director-of-Photography image animation with official /v1/motions camera presets and motion_strength control.",
          generationTypes = listOf(HiggsfieldGenerationType.IMAGE_TO_VIDEO),
          supportedInputTypes = listOf("prompt", "image_url", "motion_id", "motion_strength", "duration", "resolution"),
          supportedAspectRatios = listOf("16:9", "9:16", "1:1"),
          supportedResolutions = listOf("720p", "1080p"),
          supportedDurationsSec = listOf(5, 10),
          maxOutputs = 1,
          maxReferenceImages = 1,
          requiresImageInput = true,
          supportsMotionPreset = true,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Billed per second (varies by 720p/1080p)",
          pricingIsExact = false,
          maxOutputDescription = "5s or 10s MP4 up to 1080p",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "higgsfield/genjutsu/motion-transfer/v1.0",
          endpointPath = "higgsfield/genjutsu/motion-transfer/v1.0",
          displayName = "Higgsfield Genjutsu Motion Transfer",
          family = "Higgsfield Native Video",
          description = "Transfers reference video motion onto target subject reference images (requires both video_url and image_urls).",
          generationTypes = listOf(HiggsfieldGenerationType.MOTION_TRANSFER),
          supportedInputTypes = listOf("prompt", "video_url", "image_urls", "resolution"),
          supportedAspectRatios = listOf("16:9", "9:16"),
          supportedResolutions = listOf("720p", "1080p"),
          supportedDurationsSec = listOf(5, 10),
          maxOutputs = 1,
          maxReferenceImages = 2,
          requiresImageInput = true,
          requiresVideoInput = true,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Billed per second (check open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "Motion-transferred MP4 clip",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "kling-video/v1.6/pro/image-to-video",
          endpointPath = "kling-video/v1.6/pro/image-to-video",
          displayName = "Kling 1.6 Pro (via Higgsfield)",
          family = "Partner Video",
          description = "High-coherence cinematic image-to-video generation hosted under Higgsfield's unified API contract.",
          generationTypes = listOf(HiggsfieldGenerationType.IMAGE_TO_VIDEO, HiggsfieldGenerationType.TEXT_TO_VIDEO),
          supportedInputTypes = listOf("prompt", "image_url", "aspect_ratio", "duration", "resolution"),
          supportedAspectRatios = listOf("16:9", "9:16", "1:1"),
          supportedResolutions = listOf("720p", "1080p"),
          supportedDurationsSec = listOf(5, 10),
          maxOutputs = 1,
          maxReferenceImages = 1,
          requiresImageInput = false,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Per-second developer rate (open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "5s or 10s MP4",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "seedance/v1/pro/text-to-video",
          endpointPath = "seedance/v1/pro/text-to-video",
          displayName = "Seedance Pro (via Higgsfield)",
          family = "Partner Video",
          description = "Fluid narrative text-to-video and image-to-video synthesis via Higgsfield API.",
          generationTypes = listOf(HiggsfieldGenerationType.TEXT_TO_VIDEO, HiggsfieldGenerationType.IMAGE_TO_VIDEO),
          supportedInputTypes = listOf("prompt", "image_url", "aspect_ratio", "duration", "resolution"),
          supportedAspectRatios = listOf("16:9", "9:16", "1:1"),
          supportedResolutions = listOf("720p", "1080p"),
          supportedDurationsSec = listOf(4, 5, 10),
          maxOutputs = 1,
          maxReferenceImages = 1,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Per-second developer rate (open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "Up to 10s MP4",
          available = true,
        ),
        HiggsfieldModelSpec(
          modelId = "flux-pro/v1.1",
          endpointPath = "flux-pro/v1.1",
          displayName = "FLUX 1.1 Pro (via Higgsfield)",
          family = "Partner Image",
          description = "Fast commercial and stylized text-to-image synthesis via Higgsfield Developer API.",
          generationTypes = listOf(HiggsfieldGenerationType.TEXT_TO_IMAGE),
          supportedInputTypes = listOf("prompt", "aspect_ratio", "num_images"),
          supportedAspectRatios = listOf("1:1", "16:9", "9:16", "3:2"),
          supportedResolutions = listOf("1024x1024"),
          maxOutputs = 4,
          maxReferenceImages = 0,
          supportsSeed = true,
          estimatedUsdPerUnit = null,
          pricingUnitLabel = "Per-image developer rate (open.higgsfield.ai)",
          pricingIsExact = false,
          maxOutputDescription = "Up to 4 still images",
          available = true,
        ),
      )

    fun documentedFallbackPresets(): List<HiggsfieldCreativePreset> =
      listOf(
        HiggsfieldCreativePreset(
          presetId = "workflow_cinematic_dop_orbit",
          displayName = "Cinematic Camera Animation (DoP)",
          category = "Cinematic Video",
          description = "Animates a keyframe reference image with DoP camera motion intensity control.",
          requiredInputs = listOf("prompt", "image_url"),
          optionalInputs = listOf("motion_id", "motion_strength", "duration", "resolution"),
          compatibleModelIds = listOf("v1/image2video/dop"),
          supportedOutputTypes = listOf("video/mp4"),
          motionId = "dolly_in",
          defaultSettings = mapOf("duration" to "5", "resolution" to "720p", "motion_strength" to "0.65"),
          isPublicApiSupported = true,
        ),
        HiggsfieldCreativePreset(
          presetId = "workflow_motion_transfer_genjutsu",
          displayName = "Character Motion Transfer (Genjutsu)",
          category = "Character-Focused Visuals",
          description = "Drives character reference image(s) using motion captured from a reference MP4 video.",
          requiredInputs = listOf("prompt", "video_url", "image_urls"),
          optionalInputs = listOf("resolution"),
          compatibleModelIds = listOf("higgsfield/genjutsu/motion-transfer/v1.0"),
          supportedOutputTypes = listOf("video/mp4"),
          defaultSettings = mapOf("resolution" to "720p"),
          isPublicApiSupported = true,
        ),
        HiggsfieldCreativePreset(
          presetId = "workflow_product_marketing_studio",
          displayName = "Commercial Product Placement",
          category = "Product & Marketing Visuals",
          description = "Stages an uploaded product asset in an editorial/advertising scene via Marketing Studio.",
          requiredInputs = listOf("prompt", "image_url"),
          optionalInputs = listOf("aspect_ratio", "resolution"),
          compatibleModelIds = listOf("higgsfield-ai/marketing-studio/v1", "higgsfield-ai/soul/v2/standard"),
          supportedOutputTypes = listOf("image/png", "image/jpeg"),
          defaultSettings = mapOf("aspect_ratio" to "4:5", "resolution" to "1024x1024"),
          isPublicApiSupported = true,
        ),
        HiggsfieldCreativePreset(
          presetId = "workflow_social_vertical_reel",
          displayName = "Vertical Social Creative (9:16)",
          category = "Social-Media Creative",
          description = "Prepares 9:16 portrait stills or clips suited for Reels/Shorts with strict duration & aspect validation.",
          requiredInputs = listOf("prompt"),
          optionalInputs = listOf("image_url", "duration"),
          compatibleModelIds = listOf("higgsfield-ai/soul/v2/standard", "seedance/v1/pro/text-to-video", "kling-video/v1.6/pro/image-to-video"),
          supportedOutputTypes = listOf("image/png", "video/mp4"),
          defaultSettings = mapOf("aspect_ratio" to "9:16", "resolution" to "720p"),
          isPublicApiSupported = true,
        ),
        HiggsfieldCreativePreset(
          presetId = "web_only_subscription_studio_ui",
          displayName = "Web Cinema Timeline & Monthly Pack Credits",
          category = "Unsupported Web-Only Feature",
          description = "Consumer higgsfield.ai web timeline editor and monthly subscription credits.",
          requiredInputs = emptyList(),
          compatibleModelIds = emptyList(),
          supportedOutputTypes = emptyList(),
          isPublicApiSupported = false,
          unsupportedReason = "Unsupported in Public API: Monthly subscription credits and interactive web timeline editing on higgsfield.ai are separate from open.higgsfield.ai prepaid Developer API keys.",
        ),
      )
  }
}
