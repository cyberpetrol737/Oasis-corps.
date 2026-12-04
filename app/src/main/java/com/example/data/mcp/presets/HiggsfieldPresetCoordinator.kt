package com.example.data.mcp.presets

import android.content.Context
import android.net.Uri
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.ToolExecutionContext
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldCatalogSource
import com.example.domain.model.HiggsfieldCreativePreset
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldJobStatus
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldModelSpec
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SecurityAuditEventType
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class HiggsfieldSetupDraft(
  val apiKeyId: String,
  val apiKeySecret: String = "",
  val clearApiKeySecret: Boolean = false,
  val apiBaseUrl: String = HiggsfieldSettings.DEFAULT_API_BASE_URL,
  val enabled: Boolean = true,
  val projectScopeId: String? = null,
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
  val verifyImmediately: Boolean = true,
)

class HiggsfieldPresetCoordinator(
  private val projectRepository: ProjectRepository,
  private val credentialVault: ProviderCredentialVault,
  private val auditLogger: SecurityAuditLogger,
  val apiClient: HiggsfieldApiClient,
  private val appContext: Context? = null,
  private val fileService: ProjectFileService? = null,
  private val defaultPollIntervalMs: Long = 2_000L,
  private val defaultMaxPollAttempts: Int = 20,
) {
  private val submitMutex = Mutex()
  private val uploadedRefsById = ConcurrentHashMap<String, HiggsfieldReferenceAsset>()

  private val _accountState =
    MutableStateFlow(
      HiggsfieldAccountState(
        models = HiggsfieldApiClient.documentedFallbackModels(),
        presets = HiggsfieldApiClient.documentedFallbackPresets(),
      )
    )
  val accountState: StateFlow<HiggsfieldAccountState> = _accountState.asStateFlow()

  val jobsFlow: Flow<List<HiggsfieldGenerationJob>> = projectRepository.observeHiggsfieldJobs()

  suspend fun hydrateAccountStateFromStorage() {
    val conn = projectRepository.getMcpPresetConnection(McpPresetId.HIGGSFIELD) ?: return
    val stats = computeTodaySpendStats()
    _accountState.update { cur ->
      cur.copy(
        balanceUsd = conn.higgsfieldBalanceUsd ?: cur.balanceUsd,
        balanceStatusMessage = conn.higgsfieldBalanceNote ?: cur.balanceStatusMessage,
        spendEstimatedTodayUsd = stats.second,
        jobsSubmittedToday = stats.first,
        catalogSource = conn.parsedHiggsfieldCatalogSource,
        lastCatalogRefreshEpochMs = conn.higgsfieldCatalogUpdatedAtEpochMs ?: cur.lastCatalogRefreshEpochMs,
      )
    }
  }

  fun clearStateOnDisconnect() {
    uploadedRefsById.clear()
    _accountState.value =
      HiggsfieldAccountState(
        models = HiggsfieldApiClient.documentedFallbackModels(),
        presets = HiggsfieldApiClient.documentedFallbackPresets(),
      )
  }

  suspend fun saveConfiguration(
    current: McpPresetConnectionState,
    draft: HiggsfieldSetupDraft,
    onStateUpdated: suspend (McpPresetConnectionState) -> Unit,
  ): Result<McpPresetConnectionState> {
    val validatedUrl =
      runCatching { apiClient.validateBaseUrl(draft.apiBaseUrl) }
        .getOrElse { return Result.failure(it) }
    val cleanKeyId = draft.apiKeyId.trim()
    val cleanSecret = draft.apiKeySecret.trim()
    val now = System.currentTimeMillis()
    var hasSecret = current.hasClientSecret

    if (draft.clearApiKeySecret) {
      credentialVault.deleteApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId)
      hasSecret = false
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        label = "Higgsfield Creative AI · API Key Secret",
        categoryLabel = "Developer API Key",
        projectId = draft.projectScopeId,
      )
    } else if (cleanSecret.isNotEmpty()) {
      val saveRes = credentialVault.saveApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId, cleanSecret)
      if (saveRes.isFailure) {
        return Result.failure(saveRes.exceptionOrNull() ?: IllegalStateException("Vault save failed."))
      }
      hasSecret = true
      auditLogger.logCredentialEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
        label = "Higgsfield Creative AI · API Key Secret",
        categoryLabel = "Developer API Key",
        projectId = draft.projectScopeId,
      )
    }

    val secretRaw = if (hasSecret) credentialVault.readApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId) else null
    val hasValidKeys = cleanKeyId.isNotEmpty() && !secretRaw.isNullOrBlank()
    val maskedSecret = secretRaw?.let { ProviderCredentialVault.maskApiKey(it) }

    val updated =
      current.copy(
        enabled = draft.enabled,
        clientId = cleanKeyId,
        hasClientSecret = !secretRaw.isNullOrBlank(),
        higgsfieldApiBaseUrl = validatedUrl,
        maskedAccessToken = maskedSecret,
        projectScopeId = draft.projectScopeId?.takeIf { it.isNotBlank() },
        defaultPermissionPolicy = draft.defaultPermissionPolicy,
        connectionStatus =
          when {
            !hasValidKeys -> PresetConnectionStatus.NEEDS_CONFIGURATION
            current.connectionStatus == PresetConnectionStatus.NEEDS_CONFIGURATION ->
              PresetConnectionStatus.DISCONNECTED
            else -> current.connectionStatus
          },
        lastErrorMessage = if (hasValidKeys) null else current.lastErrorMessage,
        updatedAtEpochMs = now,
      )

    onStateUpdated(updated)
    return if (hasValidKeys && draft.verifyImmediately) {
      verifyAndRefresh(updated, isInitialConnect = true, onStateUpdated = onStateUpdated)
    } else {
      Result.success(updated)
    }
  }

  suspend fun saveSettings(
    current: McpPresetConnectionState,
    settings: HiggsfieldSettings,
    onStateUpdated: suspend (McpPresetConnectionState) -> Unit,
  ): Result<McpPresetConnectionState> {
    val validatedBase =
      runCatching { apiClient.validateBaseUrl(settings.apiBaseUrl) }
        .getOrElse { return Result.failure(it) }
    val cleanSettings =
      settings.copy(
        apiBaseUrl = validatedBase,
        jobsLimitPerDay = settings.jobsLimitPerDay.coerceIn(1, 500),
        maxEstimatedSpendPerJobUsd = settings.maxEstimatedSpendPerJobUsd.coerceIn(0.10, 500.0),
        dailySpendCapUsd = settings.dailySpendCapUsd.coerceIn(0.50, 2_500.0),
        defaultVideoDurationSec = settings.defaultVideoDurationSec.coerceIn(1, 30),
        webhookRelayUrl = settings.webhookRelayUrl.trim(),
      )
    val updated =
      current.copy(
        higgsfieldApiBaseUrl = validatedBase,
        higgsfieldSettingsJson = serializeSettings(cleanSettings),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    onStateUpdated(updated)
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.PERMISSION_GRANTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = updated.projectScopeId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      summary = "Updated Higgsfield spending limits & defaults (cap ${formatUsd(cleanSettings.dailySpendCapUsd)}/day, ${cleanSettings.jobsLimitPerDay} jobs/day)",
    )
    return Result.success(updated)
  }

  suspend fun verifyAndRefresh(
    state: McpPresetConnectionState,
    isInitialConnect: Boolean,
    onStateUpdated: suspend (McpPresetConnectionState) -> Unit,
  ): Result<McpPresetConnectionState> {
    val now = System.currentTimeMillis()
    val keyId = state.clientId.trim()
    val keySecret = credentialVault.readApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId)?.trim().orEmpty()
    if (keyId.isEmpty() || keySecret.isEmpty()) {
      val needs =
        state.copy(
          connectionStatus = PresetConnectionStatus.NEEDS_CONFIGURATION,
          hasClientSecret = keySecret.isNotEmpty(),
          lastErrorMessage = "Higgsfield API Key ID and Key Secret are both required (generate keys at open.higgsfield.ai).",
          updatedAtEpochMs = now,
        )
      onStateUpdated(needs)
      return Result.failure(IllegalStateException(needs.lastErrorMessage!!))
    }

    val discoverRes =
      runCatching {
        apiClient.verifyAndDiscoverCatalog(
          baseUrlRaw = state.higgsfieldApiBaseUrl,
          keyId = keyId,
          keySecret = keySecret,
        )
      }

    if (discoverRes.isFailure) {
      val rawErr = discoverRes.exceptionOrNull()?.message ?: "Higgsfield verification failed."
      val safeErr = SensitiveDataRedactor.redact(rawErr, listOf(keyId, keySecret))
      val failed =
        state.copy(
          connectionStatus = PresetConnectionStatus.ERROR,
          lastHealthCheckAtEpochMs = now,
          lastErrorMessage = safeErr,
          updatedAtEpochMs = now,
        )
      onStateUpdated(failed)
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.FAILED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = state.projectScopeId,
        integrationId = McpPresetId.HIGGSFIELD.integrationId,
        summary = "Higgsfield authentication/catalog check failed",
        details = safeErr,
      )
      return Result.failure(IllegalStateException(safeErr))
    }

    val discovered = discoverRes.getOrThrow()
    val stats = computeTodaySpendStats()
    _accountState.value =
      discovered.copy(
        jobsSubmittedToday = stats.first,
        spendEstimatedTodayUsd = stats.second,
      )

    val connected =
      state.copy(
        connectionStatus = PresetConnectionStatus.CONNECTED,
        maskedAccessToken = ProviderCredentialVault.maskApiKey(keySecret),
        higgsfieldBalanceUsd = discovered.balanceUsd,
        higgsfieldBalanceNote = discovered.balanceStatusMessage,
        higgsfieldCatalogSource = discovered.catalogSource.name,
        higgsfieldCatalogUpdatedAtEpochMs = discovered.lastCatalogRefreshEpochMs,
        lastConnectedAtEpochMs = if (isInitialConnect) now else (state.lastConnectedAtEpochMs ?: now),
        lastHealthCheckAtEpochMs = now,
        lastErrorMessage = null,
        updatedAtEpochMs = now,
      )
    onStateUpdated(connected)
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = connected.projectScopeId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      summary = "Connected Higgsfield Creative AI (${discovered.models.size} models, ${discovered.catalogSource.label})",
      details = discovered.balanceStatusMessage,
    )
    return Result.success(connected)
  }

  suspend fun uploadReferenceAsset(
    state: McpPresetConnectionState,
    projectId: String,
    workspacePath: String,
    explicitMediaKind: HiggsfieldMediaKind? = null,
    orderIndex: Int? = null,
    attachToJobId: String? = null,
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
    context: ToolExecutionContext? = null,
  ): Result<HiggsfieldReferenceAsset> {
    if (!state.isOperational) {
      return Result.failure(IllegalStateException("Higgsfield preset is not connected or is disabled."))
    }
    val validPath =
      ProjectValidation.validateRelativePath(workspacePath.trim())
        .getOrElse { return Result.failure(it) }
    if (SecretFilePolicy.isSecretFilePath(validPath)) {
      auditLogger.logCredentialBlockedLeak(
        principal = callerPrincipal,
        projectId = projectId,
        surface = "higgsfield:upload_reference",
        blockedTarget = validPath,
      )
      return Result.failure(SecurityException(SecretFilePolicy.secretBlockReason(validPath)))
    }

    val (keyId, keySecret) =
      readKeyPair(state).getOrElse { return Result.failure(it) }

    val (bytes, inferredKind, mimeType) =
      loadProjectMediaBytes(projectId, validPath, explicitMediaKind, context)
        .getOrElse { return Result.failure(it) }

    val presigned =
      runCatching {
        apiClient.uploadReferenceAssetBytes(
          baseUrlRaw = state.higgsfieldApiBaseUrl,
          keyId = keyId,
          keySecret = keySecret,
          contentType = mimeType,
          bytes = bytes,
        )
      }.getOrElse { err ->
        return Result.failure(IllegalStateException(SensitiveDataRedactor.redact(err.message ?: "Upload failed.", listOf(keyId, keySecret))))
      }

    val resolvedOrder = orderIndex ?: uploadedRefsById.values.count { it.projectId == projectId }
    val asset =
      HiggsfieldReferenceAsset(
        assetId = "hf_ref_${UUID.randomUUID().toString().take(10)}",
        projectId = projectId,
        localRelativePath = validPath,
        mediaKind = inferredKind,
        contentType = mimeType,
        sizeBytes = bytes.size.toLong(),
        orderIndex = resolvedOrder.coerceAtLeast(0),
        publicUrl = presigned.publicUrl,
        uploadedAtEpochMs = System.currentTimeMillis(),
        expiresAtEpochMs = presigned.expiresAtEpochMs,
      )
    uploadedRefsById[asset.assetId] = asset

    if (!attachToJobId.isNullOrBlank()) {
      val job = projectRepository.getHiggsfieldJobById(attachToJobId)
      if (job != null && job.projectId == projectId && !job.status.isTerminal && job.providerRequestId == null) {
        val nextRefs = (job.references + asset).sortedBy { it.orderIndex }
        projectRepository.saveHiggsfieldJob(
          job.copy(
            references = nextRefs,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        )
      }
    }

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_COMPLETED,
      outcome = AuditOutcome.COMPLETED,
      principal = callerPrincipal,
      projectId = projectId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      toolName = "higgsfield_upload_reference_asset",
      summary = "Uploaded ${inferredKind.label.lowercase()} reference $validPath (${bytes.size} bytes)",
    )
    return Result.success(asset)
  }

  suspend fun uploadReferenceBytes(
    state: McpPresetConnectionState,
    projectId: String,
    displayName: String,
    mimeTypeRaw: String,
    bytes: ByteArray,
    orderIndex: Int? = null,
    attachToJobId: String? = null,
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
  ): Result<HiggsfieldReferenceAsset> {
    if (!state.isOperational) {
      return Result.failure(IllegalStateException("Higgsfield preset is not connected or is disabled."))
    }
    if (bytes.isEmpty()) {
      return Result.failure(IllegalArgumentException("Selected media '$displayName' is empty."))
    }
    val cleanMime = mimeTypeRaw.substringBefore(';').trim().lowercase(Locale.US)
    val inferredKind =
      when (cleanMime) {
        "image/png", "image/jpeg", "image/jpg", "image/webp" -> HiggsfieldMediaKind.IMAGE
        "video/mp4", "video/quicktime" -> HiggsfieldMediaKind.VIDEO
        else ->
          return Result.failure(
            IllegalArgumentException("Unsupported media type '$cleanMime'. Allowed: png, jpg, webp, mp4, mov.")
          )
      }
    val maxBytes = if (inferredKind == HiggsfieldMediaKind.IMAGE) MAX_IMAGE_REF_BYTES else MAX_VIDEO_REF_BYTES
    if (bytes.size.toLong() > maxBytes) {
      return Result.failure(
        IllegalArgumentException(
          "Selected ${inferredKind.label.lowercase()} exceeds limit (${bytes.size / (1024 * 1024)}MB > ${maxBytes / (1024 * 1024)}MB)."
        )
      )
    }

    val (keyId, keySecret) =
      readKeyPair(state).getOrElse { return Result.failure(it) }
    val normalizedMime = if (cleanMime == "image/jpg") "image/jpeg" else cleanMime
    val presigned =
      runCatching {
        apiClient.uploadReferenceAssetBytes(
          baseUrlRaw = state.higgsfieldApiBaseUrl,
          keyId = keyId,
          keySecret = keySecret,
          contentType = normalizedMime,
          bytes = bytes,
        )
      }.getOrElse { err ->
        return Result.failure(
          IllegalStateException(
            SensitiveDataRedactor.redact(err.message ?: "Upload failed.", listOf(keyId, keySecret))
          )
        )
      }

    val resolvedOrder = orderIndex ?: uploadedRefsById.values.count { it.projectId == projectId }
    val safeLabel = displayName.substringAfterLast('/').take(60).ifBlank { "picked_media" }
    val asset =
      HiggsfieldReferenceAsset(
        assetId = "hf_ref_${UUID.randomUUID().toString().take(10)}",
        projectId = projectId,
        localRelativePath = safeLabel,
        mediaKind = inferredKind,
        contentType = normalizedMime,
        sizeBytes = bytes.size.toLong(),
        orderIndex = resolvedOrder.coerceAtLeast(0),
        publicUrl = presigned.publicUrl,
        uploadedAtEpochMs = System.currentTimeMillis(),
        expiresAtEpochMs = presigned.expiresAtEpochMs,
      )
    uploadedRefsById[asset.assetId] = asset

    if (!attachToJobId.isNullOrBlank()) {
      val job = projectRepository.getHiggsfieldJobById(attachToJobId)
      if (job != null && job.projectId == projectId && !job.status.isTerminal && job.providerRequestId == null) {
        val nextRefs = (job.references + asset).sortedBy { it.orderIndex }
        projectRepository.saveHiggsfieldJob(
          job.copy(references = nextRefs, updatedAtEpochMs = System.currentTimeMillis())
        )
      }
    }

    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_COMPLETED,
      outcome = AuditOutcome.COMPLETED,
      principal = callerPrincipal,
      projectId = projectId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      toolName = "higgsfield_upload_reference_asset",
      summary = "Uploaded picked ${inferredKind.label.lowercase()} reference $safeLabel (${bytes.size} bytes)",
    )
    return Result.success(asset)
  }

  suspend fun attachCompletedResultAsReference(
    sourceJobId: String,
    resultIndex: Int,
    targetProjectId: String,
    orderIndex: Int = 0,
  ): Result<HiggsfieldReferenceAsset> {
    val job =
      projectRepository.getHiggsfieldJobById(sourceJobId)
        ?: return Result.failure(IllegalArgumentException("Source generation job '$sourceJobId' not found."))
    if (job.projectId != targetProjectId) {
      return Result.failure(SecurityException("Cross-project reference reuse is blocked."))
    }
    if (job.status != HiggsfieldJobStatus.COMPLETED) {
      return Result.failure(IllegalStateException("Source job must be COMPLETED before reusing its result."))
    }
    val res =
      job.results.getOrNull(resultIndex)
        ?: return Result.failure(IllegalArgumentException("Result index $resultIndex not found on job '$sourceJobId'."))

    val asset =
      HiggsfieldReferenceAsset(
        assetId = "hf_resref_${UUID.randomUUID().toString().take(10)}",
        projectId = targetProjectId,
        sourceResultJobId = job.jobId,
        mediaKind = res.mediaKind,
        contentType = res.mimeType ?: if (res.mediaKind == HiggsfieldMediaKind.VIDEO) "video/mp4" else "image/png",
        sizeBytes = 0L,
        orderIndex = orderIndex.coerceAtLeast(0),
        publicUrl = res.url,
        uploadedAtEpochMs = System.currentTimeMillis(),
      )
    uploadedRefsById[asset.assetId] = asset
    return Result.success(asset)
  }

  suspend fun prepareGenerationDraft(
    state: McpPresetConnectionState,
    projectId: String,
    modelId: String,
    prompt: String,
    generationType: HiggsfieldGenerationType? = null,
    presetId: String? = null,
    aspectRatio: String? = null,
    resolution: String? = null,
    durationSec: Int? = null,
    outputCount: Int = 1,
    motionStrength: Double? = null,
    seed: Int? = null,
    references: List<HiggsfieldReferenceAsset> = emptyList(),
    referenceAssetIds: List<String> = emptyList(),
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
    requestingModelId: String? = null,
  ): Result<HiggsfieldGenerationJob> {
    val catalog = _accountState.value
    val model =
      catalog.models.firstOrNull { it.modelId.equals(modelId.trim(), ignoreCase = true) }
        ?: return Result.failure(IllegalArgumentException("Unknown Higgsfield model '$modelId'. Call discover_capabilities first."))
    val creativePreset =
      presetId?.trim()?.takeIf { it.isNotEmpty() }?.let { pid ->
        catalog.presets.firstOrNull { it.presetId == pid }
          ?: return Result.failure(IllegalArgumentException("Unknown Higgsfield preset '$pid'."))
      }

    val resolvedType =
      generationType
        ?: model.generationTypes.firstOrNull()
        ?: HiggsfieldGenerationType.TEXT_TO_IMAGE

    val mergedRefs =
      buildList {
        addAll(references)
        referenceAssetIds.forEachIndexed { idx, refId ->
          val found =
            uploadedRefsById[refId.trim()]
              ?: throw IllegalArgumentException("Reference asset '$refId' not found in current project session.")
          if (found.projectId != projectId) {
            throw SecurityException("Reference asset '$refId' belongs to a different project.")
          }
          if (none { it.assetId == found.assetId }) {
            add(found.copy(orderIndex = idx))
          }
        }
      }.sortedBy { it.orderIndex }

    val settings = parseSettings(state.higgsfieldSettingsJson)
    val stats = computeTodaySpendStats()
    val estimate =
      apiClient.validateAndEstimateGeneration(
        model = model,
        preset = creativePreset,
        generationType = resolvedType,
        prompt = prompt,
        aspectRatio = aspectRatio?.takeIf { it.isNotBlank() },
        resolution = resolution?.takeIf { it.isNotBlank() },
        durationSec = durationSec,
        outputCount = outputCount,
        motionStrength = motionStrength,
        references = mergedRefs,
        settings = settings,
        jobsToday = stats.first,
        spentTodayUsd = stats.second,
      ).getOrElse { return Result.failure(it) }

    val paramsJson =
      JSONObject().apply {
        aspectRatio?.takeIf { it.isNotBlank() }?.let { put("aspect_ratio", it) }
        resolution?.takeIf { it.isNotBlank() }?.let { put("resolution", it) }
        if (durationSec != null && model.isVideoModel) put("duration", durationSec)
        if (motionStrength != null) put("motion_strength", motionStrength)
        creativePreset?.motionId?.let { put("motion_id", it) }
        if (seed != null && model.supportsSeed) put("seed", seed)
      }.toString()

    val now = System.currentTimeMillis()
    val job =
      HiggsfieldGenerationJob(
        jobId = "hf_job_${UUID.randomUUID().toString().take(12)}",
        providerRequestId = null,
        idempotencyKey = UUID.randomUUID().toString(),
        projectId = projectId,
        requestingPrincipal = callerPrincipal.displayName,
        requestingModelId = requestingModelId,
        modelId = model.modelId,
        modelDisplayName = model.displayName,
        presetId = creativePreset?.presetId,
        generationType = resolvedType,
        prompt = prompt.trim(),
        status = HiggsfieldJobStatus.DRAFT,
        parametersJson = paramsJson,
        references = mergedRefs,
        outputCount = outputCount,
        estimatedCostUsd = estimate.estimatedUsd,
        isExactEstimate = estimate.isExact,
        costSummary = estimate.summary,
        billingNote = estimate.warningText,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    projectRepository.saveHiggsfieldJob(job)
    return Result.success(job)
  }

  suspend fun submitPreparedJob(
    state: McpPresetConnectionState,
    jobId: String,
    expectedProjectId: String? = null,
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
  ): Result<HiggsfieldGenerationJob> =
    submitMutex.withLock {
      if (!state.isOperational) {
        return@withLock Result.failure(IllegalStateException("Higgsfield preset must be connected and enabled before submitting jobs."))
      }
      val (keyId, keySecret) =
        readKeyPair(state).getOrElse { return@withLock Result.failure(it) }

      val job =
        projectRepository.getHiggsfieldJobById(jobId.trim())
          ?: return@withLock Result.failure(IllegalArgumentException("Higgsfield draft job '$jobId' not found."))
      if (expectedProjectId != null && job.projectId != expectedProjectId) {
        return@withLock Result.failure(SecurityException("Higgsfield job '$jobId' belongs to a different project."))
      }
      if (!job.providerRequestId.isNullOrBlank() ||
        (job.status != HiggsfieldJobStatus.DRAFT && job.status != HiggsfieldJobStatus.AWAITING_APPROVAL)
      ) {
        return@withLock Result.failure(
          IllegalStateException("Duplicate submission prevented: job '$jobId' is already in status ${job.status.label}.")
        )
      }
      val existingByKey = projectRepository.getHiggsfieldJobByIdempotencyKey(job.idempotencyKey)
      if (existingByKey != null && existingByKey.jobId != job.jobId && !existingByKey.providerRequestId.isNullOrBlank()) {
        return@withLock Result.failure(IllegalStateException("Duplicate submission blocked by Idempotency-Key guard."))
      }

      val catalog = _accountState.value
      val model =
        catalog.models.firstOrNull { it.modelId == job.modelId }
          ?: return@withLock Result.failure(IllegalStateException("Model '${job.modelId}' no longer in active catalog."))
      val preset = job.presetId?.let { pid -> catalog.presets.firstOrNull { it.presetId == pid } }
      val settings = parseSettings(state.higgsfieldSettingsJson)
      val params = runCatching { JSONObject(job.parametersJson) }.getOrDefault(JSONObject())
      val stats = computeTodaySpendStats()

      apiClient.validateAndEstimateGeneration(
        model = model,
        preset = preset,
        generationType = job.generationType,
        prompt = job.prompt,
        aspectRatio = params.optString("aspect_ratio", "").takeIf { it.isNotBlank() },
        resolution = params.optString("resolution", "").takeIf { it.isNotBlank() },
        durationSec = if (params.has("duration")) params.optInt("duration") else null,
        outputCount = job.outputCount,
        motionStrength = if (params.has("motion_strength")) params.optDouble("motion_strength") else null,
        references = job.references,
        settings = settings,
        jobsToday = stats.first,
        spentTodayUsd = stats.second,
      ).getOrElse { return@withLock Result.failure(it) }

      val submitRes =
        runCatching {
          apiClient.submitGenerationJob(
            baseUrlRaw = state.higgsfieldApiBaseUrl,
            keyId = keyId,
            keySecret = keySecret,
            model = model,
            preset = preset,
            job = job,
            webhookRelayUrl = settings.webhookRelayUrl,
          )
        }

      val now = System.currentTimeMillis()
      if (submitRes.isFailure) {
        val rawErr = submitRes.exceptionOrNull()?.message ?: "Generation submission failed."
        val safeErr = SensitiveDataRedactor.redact(rawErr, listOf(keyId, keySecret))
        val failedJob =
          job.copy(
            status = HiggsfieldJobStatus.FAILED,
            errorMessage = safeErr,
            updatedAtEpochMs = now,
            completedAtEpochMs = now,
          )
        projectRepository.saveHiggsfieldJob(failedJob)
        auditLogger.logEvent(
          eventType = SecurityAuditEventType.TOOL_FAILED,
          outcome = AuditOutcome.FAILED,
          principal = callerPrincipal,
          projectId = job.projectId,
          integrationId = McpPresetId.HIGGSFIELD.integrationId,
          toolName = "higgsfield_submit_generation",
          summary = "Higgsfield job submission failed (${model.modelId})",
          details = safeErr,
        )
        return@withLock Result.failure(IllegalStateException(safeErr))
      }

      val sub = submitRes.getOrThrow()
      val activeJob =
        job.copy(
          providerRequestId = sub.providerRequestId,
          status = sub.status,
          statusUrl = sub.statusUrl,
          cancelUrl = sub.cancelUrl,
          errorMessage = null,
          submittedAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      projectRepository.saveHiggsfieldJob(activeJob)
      refreshTodayAccountStats()
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_COMPLETED,
        outcome = AuditOutcome.COMPLETED,
        principal = callerPrincipal,
        projectId = job.projectId,
        integrationId = McpPresetId.HIGGSFIELD.integrationId,
        toolName = "higgsfield_submit_generation",
        summary = "Submitted Higgsfield job ${sub.providerRequestId} (${model.displayName})",
        details = activeJob.costSummary,
      )
      Result.success(activeJob)
    }

  suspend fun pollJobStatusOnce(
    state: McpPresetConnectionState,
    jobId: String,
    expectedProjectId: String? = null,
  ): Result<HiggsfieldGenerationJob> {
    val job =
      projectRepository.getHiggsfieldJobById(jobId.trim())
        ?: return Result.failure(IllegalArgumentException("Higgsfield job '$jobId' not found."))
    if (expectedProjectId != null && job.projectId != expectedProjectId) {
      return Result.failure(SecurityException("Higgsfield job '$jobId' belongs to a different project."))
    }
    if (job.status.isTerminal || job.providerRequestId.isNullOrBlank()) {
      return Result.success(job)
    }

    val (keyId, keySecret) =
      readKeyPair(state).getOrElse { return Result.failure(it) }
    val expectedKind =
      if (job.generationType.isVideo) HiggsfieldMediaKind.VIDEO else HiggsfieldMediaKind.IMAGE

    val pollRes =
      runCatching {
        apiClient.fetchJobStatus(
          baseUrlRaw = state.higgsfieldApiBaseUrl,
          keyId = keyId,
          keySecret = keySecret,
          providerRequestId = job.providerRequestId,
          statusUrlOverride = job.statusUrl,
          expectedMediaKind = expectedKind,
        )
      }
    if (pollRes.isFailure) {
      val safeErr = SensitiveDataRedactor.redact(pollRes.exceptionOrNull()?.message ?: "Polling failed.", listOf(keyId, keySecret))
      return Result.failure(IllegalStateException(safeErr))
    }

    val statusRes = pollRes.getOrThrow()
    val now = System.currentTimeMillis()
    val updated =
      job.copy(
        status = statusRes.status,
        results = if (statusRes.results.isNotEmpty()) statusRes.results else job.results,
        errorMessage = statusRes.errorMessage,
        updatedAtEpochMs = now,
        completedAtEpochMs = if (statusRes.status.isTerminal) now else job.completedAtEpochMs,
      )
    projectRepository.saveHiggsfieldJob(updated)
    return Result.success(updated)
  }

  suspend fun pollJobUntilTerminal(
    state: McpPresetConnectionState,
    jobId: String,
    maxAttempts: Int = defaultMaxPollAttempts,
    intervalMs: Long = defaultPollIntervalMs,
  ): Result<HiggsfieldGenerationJob> {
    var latest =
      projectRepository.getHiggsfieldJobById(jobId)
        ?: return Result.failure(IllegalArgumentException("Higgsfield job '$jobId' not found."))
    if (latest.status.isTerminal) return Result.success(latest)

    val boundedAttempts = maxAttempts.coerceIn(1, 40)
    for (attempt in 0 until boundedAttempts) {
      val res = pollJobStatusOnce(state, jobId)
      if (res.isFailure) return res
      latest = res.getOrThrow()
      if (latest.status.isTerminal) return Result.success(latest)
      if (attempt < boundedAttempts - 1) {
        delay(intervalMs.coerceAtLeast(100L))
      }
    }
    return Result.success(latest)
  }

  suspend fun cancelJob(
    state: McpPresetConnectionState,
    jobId: String,
    expectedProjectId: String? = null,
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
  ): Result<HiggsfieldGenerationJob> {
    val job =
      projectRepository.getHiggsfieldJobById(jobId.trim())
        ?: return Result.failure(IllegalArgumentException("Higgsfield job '$jobId' not found."))
    if (expectedProjectId != null && job.projectId != expectedProjectId) {
      return Result.failure(SecurityException("Higgsfield job '$jobId' belongs to a different project."))
    }
    if (!job.status.isCancellable) {
      return Result.failure(IllegalStateException("Job '$jobId' in status ${job.status.label} cannot be cancelled."))
    }
    val now = System.currentTimeMillis()
    if (job.providerRequestId.isNullOrBlank()) {
      val cancelledDraft =
        job.copy(
          status = HiggsfieldJobStatus.CANCELLED,
          updatedAtEpochMs = now,
          completedAtEpochMs = now,
        )
      projectRepository.saveHiggsfieldJob(cancelledDraft)
      return Result.success(cancelledDraft)
    }

    val (keyId, keySecret) =
      readKeyPair(state).getOrElse { return Result.failure(it) }
    val remoteRes =
      apiClient.cancelJob(
        baseUrlRaw = state.higgsfieldApiBaseUrl,
        keyId = keyId,
        keySecret = keySecret,
        providerRequestId = job.providerRequestId,
        cancelUrlOverride = job.cancelUrl,
      )
    if (remoteRes.isFailure) {
      val safeErr = SensitiveDataRedactor.redact(remoteRes.exceptionOrNull()?.message ?: "Cancel failed.", listOf(keyId, keySecret))
      return Result.failure(IllegalStateException(safeErr))
    }

    val cancelled =
      job.copy(
        status = HiggsfieldJobStatus.CANCELLED,
        updatedAtEpochMs = now,
        completedAtEpochMs = now,
      )
    projectRepository.saveHiggsfieldJob(cancelled)
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_CANCELLED,
      outcome = AuditOutcome.CANCELLED,
      principal = callerPrincipal,
      projectId = job.projectId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      toolName = "higgsfield_cancel_job",
      summary = "Cancelled Higgsfield job ${job.providerRequestId}",
    )
    return Result.success(cancelled)
  }

  suspend fun saveResultAssetToProject(
    jobId: String,
    resultIndex: Int = 0,
    targetRelativePath: String? = null,
    expectedProjectId: String? = null,
    callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
  ): Result<Pair<String, String>> {
    val job =
      projectRepository.getHiggsfieldJobById(jobId.trim())
        ?: return Result.failure(IllegalArgumentException("Higgsfield job '$jobId' not found."))
    if (expectedProjectId != null && job.projectId != expectedProjectId) {
      return Result.failure(SecurityException("Cross-project asset save blocked for job '$jobId'."))
    }
    if (job.status != HiggsfieldJobStatus.COMPLETED) {
      return Result.failure(IllegalStateException("Job '$jobId' is ${job.status.label}; only COMPLETED jobs can be saved."))
    }
    val asset =
      job.results.getOrNull(resultIndex)
        ?: return Result.failure(IllegalArgumentException("No result asset at index $resultIndex for job '$jobId'."))

    val defaultExt =
      when {
        asset.mimeType?.contains("jpeg", ignoreCase = true) == true -> "jpg"
        asset.mimeType?.contains("webp", ignoreCase = true) == true -> "webp"
        asset.mimeType?.contains("mp4", ignoreCase = true) == true -> "mp4"
        asset.mediaKind == HiggsfieldMediaKind.VIDEO -> "mp4"
        else -> "png"
      }
    val slug = job.modelId.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "_")
    val rawPath =
      targetRelativePath?.trim()?.takeIf { it.isNotEmpty() }
        ?: "assets/higgsfield/${slug}_${job.jobId.takeLast(6)}_${resultIndex + 1}.$defaultExt"
    val validPath =
      ProjectValidation.validateRelativePath(rawPath)
        .getOrElse { return Result.failure(it) }
    if (SecretFilePolicy.isSecretFilePath(validPath)) {
      return Result.failure(SecurityException(SecretFilePolicy.secretBlockReason(validPath)))
    }
    val sidecarPath = "$validPath.meta.json"
    val existingPaths = projectRepository.getFilesForProject(job.projectId).map { it.path }.toSet()
    if (validPath in existingPaths || sidecarPath in existingPaths) {
      return Result.failure(
        IllegalStateException("File already exists at '$validPath' (refusing to overwrite existing project asset).")
      )
    }

    val (bytes, detectedMime) =
      runCatching { apiClient.downloadResultMedia(asset.url) }
        .getOrElse { return Result.failure(it) }

    val mime = detectedMime?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() } ?: asset.mimeType ?: ProjectValidation.inferMimeType(validPath, false)
    val secrets =
      listOfNotNull(
        credentialVault.readApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId),
        projectRepository.getMcpPresetConnection(McpPresetId.HIGGSFIELD)?.clientId,
      ).filter { it.length >= 6 }

    val sidecarJson =
      JSONObject()
        .put("provider", "higgsfield")
        .put("jobId", job.jobId)
        .put("providerRequestId", job.providerRequestId ?: JSONObject.NULL)
        .put("modelId", job.modelId)
        .put("presetId", job.presetId ?: JSONObject.NULL)
        .put("generationType", job.generationType.storageKey)
        .put("prompt", SensitiveDataRedactor.redact(job.prompt, secrets))
        .put("mediaKind", asset.mediaKind.storageKey)
        .put("mimeType", mime)
        .put("sizeBytes", bytes.size)
        .put("width", asset.width ?: JSONObject.NULL)
        .put("height", asset.height ?: JSONObject.NULL)
        .put("durationSec", asset.durationSec ?: JSONObject.NULL)
        .put("savedAtEpochMs", System.currentTimeMillis())
        .toString(2)

    if (fileService != null) {
      val mediaSave =
        fileService.createBinaryFile(
          projectId = job.projectId,
          relativePath = validPath,
          bytes = bytes,
          mimeTypeOverride = mime,
          activitySummary = "Saved Higgsfield ${asset.mediaKind.label} to $validPath",
        )
      if (mediaSave is ProjectOperationResult.Error) {
        return Result.failure(IllegalStateException(mediaSave.message))
      }
      val metaSave = fileService.createFile(job.projectId, sidecarPath, sidecarJson)
      if (metaSave is ProjectOperationResult.Error) {
        return Result.failure(IllegalStateException(metaSave.message))
      }
    } else {
      val now = System.currentTimeMillis()
      if (appContext != null) {
        val projDir = File(File(appContext.filesDir, "oasis_projects"), job.projectId)
        val diskMedia = ProjectValidation.resolveConfinedFile(projDir, validPath).getOrThrow()
        val diskMeta = ProjectValidation.resolveConfinedFile(projDir, sidecarPath).getOrThrow()
        diskMedia.parentFile?.mkdirs()
        diskMedia.writeBytes(bytes)
        diskMeta.parentFile?.mkdirs()
        diskMeta.writeText(sidecarJson)
      }
      projectRepository.saveProjectFile(
        ProjectFile(
          id = UUID.randomUUID().toString(),
          projectId = job.projectId,
          path = validPath,
          name = validPath.substringAfterLast('/'),
          extension = ProjectValidation.extractExtension(validPath),
          isDirectory = false,
          content = null,
          mimeType = mime,
          sizeBytes = bytes.size.toLong(),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
      projectRepository.saveProjectFile(
        ProjectFile(
          id = UUID.randomUUID().toString(),
          projectId = job.projectId,
          path = sidecarPath,
          name = sidecarPath.substringAfterLast('/'),
          extension = "json",
          isDirectory = false,
          content = sidecarJson,
          mimeType = "application/json",
          sizeBytes = sidecarJson.toByteArray(Charsets.UTF_8).size.toLong(),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
    }

    val updatedJob =
      job.copy(
        savedProjectPaths = (job.savedProjectPaths + validPath).distinct(),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveHiggsfieldJob(updatedJob)
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_COMPLETED,
      outcome = AuditOutcome.COMPLETED,
      principal = callerPrincipal,
      projectId = job.projectId,
      integrationId = McpPresetId.HIGGSFIELD.integrationId,
      toolName = "higgsfield_save_result_to_project",
      summary = "Saved generated ${asset.mediaKind.label} to $validPath (${bytes.size} bytes)",
    )
    return Result.success(validPath to sidecarPath)
  }

  suspend fun executeTool(
    rawToolName: String,
    conn: McpPresetConnectionState,
    args: JSONObject,
    context: ToolExecutionContext,
    onStateUpdated: suspend (McpPresetConnectionState) -> Unit,
  ): JSONObject {
    return when (rawToolName) {
      "higgsfield_discover_capabilities" -> {
        val refresh = args.optBoolean("refresh", false)
        if (refresh) {
          verifyAndRefresh(conn, isInitialConnect = false, onStateUpdated = onStateUpdated).getOrThrow()
        } else {
          hydrateAccountStateFromStorage()
        }
        val acct = _accountState.value
        val modality = args.optString("modality", "all").lowercase(Locale.US)
        val filteredModels =
          when (modality) {
            "image" -> acct.models.filter { it.isImageModel }
            "video" -> acct.models.filter { it.isVideoModel }
            else -> acct.models
          }
        val settings = parseSettings(conn.higgsfieldSettingsJson)
        val modelsArr = JSONArray()
        filteredModels.forEach { m ->
          modelsArr.put(
            JSONObject()
              .put("modelId", m.modelId)
              .put("displayName", m.displayName)
              .put("family", m.family)
              .put("generationTypes", JSONArray(m.generationTypes.map { it.storageKey }))
              .put("aspectRatios", JSONArray(m.supportedAspectRatios))
              .put("resolutions", JSONArray(m.supportedResolutions))
              .put("durationsSec", JSONArray(m.supportedDurationsSec))
              .put("maxOutputs", m.maxOutputs)
              .put("maxReferenceImages", m.maxReferenceImages)
              .put("requiresImageInput", m.requiresImageInput)
              .put("requiresVideoInput", m.requiresVideoInput)
              .put("pricingNote", m.pricingUnitLabel ?: "See open.higgsfield.ai")
              .put("available", m.available)
          )
        }
        val presetsArr = JSONArray()
        acct.presets.forEach { p ->
          presetsArr.put(
            JSONObject()
              .put("presetId", p.presetId)
              .put("displayName", p.displayName)
              .put("category", p.category)
              .put("supportedInPublicApi", p.isPublicApiSupported)
              .put("compatibleModelIds", JSONArray(p.compatibleModelIds))
              .apply { p.unsupportedReason?.let { put("unsupportedReason", it) } }
          )
        }
        JSONObject()
          .put("catalogSource", acct.catalogSource.label)
          .put("balanceUsd", acct.balanceUsd ?: JSONObject.NULL)
          .put("balanceNote", acct.balanceStatusMessage)
          .put("jobsSubmittedToday", acct.jobsSubmittedToday)
          .put("dailyJobLimit", settings.jobsLimitPerDay)
          .put("dailySpendCapUsd", settings.dailySpendCapUsd)
          .put("models", modelsArr)
          .put("presets", presetsArr)
      }

      "higgsfield_explain_model_options" -> {
        val acct = _accountState.value
        val modelId = args.optString("modelId", "").trim()
        val presetId = args.optString("presetId", "").trim()
        val model = modelId.takeIf { it.isNotEmpty() }?.let { id ->
          acct.models.firstOrNull { it.modelId.equals(id, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown Higgsfield model '$id'.")
        }
        val preset = presetId.takeIf { it.isNotEmpty() }?.let { id ->
          acct.presets.firstOrNull { it.presetId == id }
            ?: throw IllegalArgumentException("Unknown Higgsfield preset '$id'.")
        }
        JSONObject().apply {
          if (model != null) {
            put("model", JSONObject()
              .put("modelId", model.modelId)
              .put("displayName", model.displayName)
              .put("description", model.description)
              .put("generationTypes", JSONArray(model.generationTypes.map { it.storageKey }))
              .put("supportedInputTypes", JSONArray(model.supportedInputTypes))
              .put("supportedAspectRatios", JSONArray(model.supportedAspectRatios))
              .put("supportedResolutions", JSONArray(model.supportedResolutions))
              .put("supportedDurationsSec", JSONArray(model.supportedDurationsSec))
              .put("maxOutputs", model.maxOutputs)
              .put("maxReferenceImages", model.maxReferenceImages)
              .put("requiresImageInput", model.requiresImageInput)
              .put("requiresVideoInput", model.requiresVideoInput)
              .put("supportsMotionPreset", model.supportsMotionPreset)
              .put("pricingNote", model.pricingUnitLabel ?: "Check open.higgsfield.ai")
              .put("pricingIsExact", model.pricingIsExact)
            )
          }
          if (preset != null) {
            put("preset", JSONObject()
              .put("presetId", preset.presetId)
              .put("displayName", preset.displayName)
              .put("category", preset.category)
              .put("supportedInPublicApi", preset.isPublicApiSupported)
              .put("requiredInputs", JSONArray(preset.requiredInputs))
              .put("optionalInputs", JSONArray(preset.optionalInputs))
              .put("compatibleModelIds", JSONArray(preset.compatibleModelIds))
              .apply { preset.unsupportedReason?.let { put("unsupportedReason", it) } }
            )
          }
        }
      }

      "higgsfield_upload_reference_asset" -> {
        val path = args.optString("workspacePath", "")
        val kind = args.optString("mediaKind", "").takeIf { it.isNotBlank() }?.let { HiggsfieldMediaKind.fromStorageKey(it) }
        val orderIdx = if (args.has("orderIndex")) args.optInt("orderIndex") else null
        val jobId = args.optString("jobId", "").takeIf { it.isNotBlank() }
        val asset =
          uploadReferenceAsset(
            state = conn,
            projectId = context.projectId,
            workspacePath = path,
            explicitMediaKind = kind,
            orderIndex = orderIdx,
            attachToJobId = jobId,
            callerPrincipal = context.principal,
            context = context,
          ).getOrThrow()
        JSONObject()
          .put("assetId", asset.assetId)
          .put("workspacePath", asset.localRelativePath)
          .put("mediaKind", asset.mediaKind.storageKey)
          .put("contentType", asset.contentType)
          .put("sizeBytes", asset.sizeBytes)
          .put("orderIndex", asset.orderIndex)
          .put("publicUrl", asset.publicUrl)
      }

      "higgsfield_prepare_generation_request" -> {
        val genType =
          args.optString("generationType", "").takeIf { it.isNotBlank() }?.let { HiggsfieldGenerationType.fromStorageKey(it) }
        val refIds = jsonStringList(args.optJSONArray("referenceAssetIds"))
        val draftJob =
          prepareGenerationDraft(
            state = conn,
            projectId = context.projectId,
            modelId = args.optString("modelId", ""),
            prompt = args.optString("prompt", ""),
            generationType = genType,
            presetId = args.optString("presetId", "").takeIf { it.isNotBlank() },
            aspectRatio = args.optString("aspectRatio", "").takeIf { it.isNotBlank() },
            resolution = args.optString("resolution", "").takeIf { it.isNotBlank() },
            durationSec = if (args.has("durationSec")) args.optInt("durationSec") else null,
            outputCount = args.optInt("outputCount", 1),
            motionStrength = if (args.has("motionStrength")) args.optDouble("motionStrength") else null,
            seed = if (args.has("seed")) args.optInt("seed") else null,
            referenceAssetIds = refIds,
            callerPrincipal = context.principal,
            requestingModelId = (context.principal.modelId ?: context.principal.id),
          ).getOrThrow()

        JSONObject()
          .put("prepared", true)
          .put("submitted", false)
          .put("jobId", draftJob.jobId)
          .put("idempotencyKey", draftJob.idempotencyKey)
          .put("modelId", draftJob.modelId)
          .put("generationType", draftJob.generationType.storageKey)
          .put("referenceCount", draftJob.references.size)
          .put("costSummary", draftJob.costSummary)
          .put("billingNote", draftJob.billingNote)
          .put("nextStep", "Call mcp__higgsfield__higgsfield_submit_generation with jobId='${draftJob.jobId}' to request explicit user approval before spending credits.")
      }

      "higgsfield_submit_generation" -> {
        val jobId = args.optString("jobId", "")
        val submitted =
          submitPreparedJob(
            state = conn,
            jobId = jobId,
            expectedProjectId = context.projectId,
            callerPrincipal = context.principal,
          ).getOrThrow()
        jobToSummaryJson(submitted)
      }

      "higgsfield_get_job_status" -> {
        val jobId = args.optString("jobId", "")
        val polled =
          pollJobStatusOnce(
            state = conn,
            jobId = jobId,
            expectedProjectId = context.projectId,
          ).getOrThrow()
        jobToSummaryJson(polled)
      }

      "higgsfield_cancel_job" -> {
        val jobId = args.optString("jobId", "")
        val cancelled =
          cancelJob(
            state = conn,
            jobId = jobId,
            expectedProjectId = context.projectId,
            callerPrincipal = context.principal,
          ).getOrThrow()
        jobToSummaryJson(cancelled)
      }

      "higgsfield_get_generation_result" -> {
        val jobId = args.optString("jobId", "").trim()
        val job =
          projectRepository.getHiggsfieldJobById(jobId)
            ?: throw IllegalArgumentException("Higgsfield job '$jobId' not found.")
        if (job.projectId != context.projectId) {
          throw SecurityException("Cross-project result access denied.")
        }
        jobToSummaryJson(job)
      }

      "higgsfield_save_result_to_project" -> {
        val jobId = args.optString("jobId", "")
        val idx = args.optInt("resultIndex", 0)
        val path = args.optString("targetRelativePath", "").takeIf { it.isNotBlank() }
        val (savedMedia, savedMeta) =
          saveResultAssetToProject(
            jobId = jobId,
            resultIndex = idx,
            targetRelativePath = path,
            expectedProjectId = context.projectId,
            callerPrincipal = context.principal,
          ).getOrThrow()
        JSONObject()
          .put("saved", true)
          .put("projectId", context.projectId)
          .put("mediaPath", savedMedia)
          .put("metadataSidecarPath", savedMeta)
      }

      else -> throw IllegalArgumentException("Unsupported Higgsfield tool '$rawToolName'.")
    }
  }

  private fun jobToSummaryJson(job: HiggsfieldGenerationJob): JSONObject {
    val resultsArr = JSONArray()
    job.results.forEach { res ->
      resultsArr.put(
        JSONObject()
          .put("index", res.index)
          .put("mediaKind", res.mediaKind.storageKey)
          .put("url", res.url)
          .put("mimeType", res.mimeType ?: JSONObject.NULL)
          .put("width", res.width ?: JSONObject.NULL)
          .put("height", res.height ?: JSONObject.NULL)
          .put("durationSec", res.durationSec ?: JSONObject.NULL)
          .put("expiresAtHint", res.expiresAtHint ?: JSONObject.NULL)
      )
    }
    return JSONObject()
      .put("jobId", job.jobId)
      .put("providerRequestId", job.providerRequestId ?: JSONObject.NULL)
      .put("idempotencyKey", job.idempotencyKey)
      .put("modelId", job.modelId)
      .put("status", job.status.storageKey)
      .put("isTerminal", job.status.isTerminal)
      .put("costSummary", job.costSummary)
      .put("results", resultsArr)
      .put("savedProjectPaths", JSONArray(job.savedProjectPaths))
      .apply {
        job.errorMessage?.let { put("errorMessage", it) }
        job.billingNote?.let { put("billingNote", it) }
      }
  }

  private suspend fun readKeyPair(state: McpPresetConnectionState): Result<Pair<String, String>> {
    val keyId = state.clientId.trim()
    val keySecret = credentialVault.readApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId)?.trim().orEmpty()
    if (keyId.isEmpty() || keySecret.isEmpty()) {
      return Result.failure(
        IllegalStateException("Higgsfield API Key ID & Secret are not configured. Open Higgsfield Setup first.")
      )
    }
    return Result.success(keyId to keySecret)
  }

  private suspend fun loadProjectMediaBytes(
    projectId: String,
    validPath: String,
    explicitMediaKind: HiggsfieldMediaKind?,
    context: ToolExecutionContext?,
  ): Result<Triple<ByteArray, HiggsfieldMediaKind, String>> {
    val ext = ProjectValidation.extractExtension(validPath).lowercase(Locale.US)
    val (kind, mimeType) =
      when (ext) {
        "png" -> HiggsfieldMediaKind.IMAGE to "image/png"
        "jpg", "jpeg" -> HiggsfieldMediaKind.IMAGE to "image/jpeg"
        "webp" -> HiggsfieldMediaKind.IMAGE to "image/webp"
        "mp4" -> HiggsfieldMediaKind.VIDEO to "video/mp4"
        "mov" -> HiggsfieldMediaKind.VIDEO to "video/quicktime"
        else -> {
          return Result.failure(
            IllegalArgumentException("Unsupported reference file format '.$ext'. Allowed images: png, jpg, jpeg, webp; videos: mp4, mov.")
          )
        }
      }
    if (explicitMediaKind != null && explicitMediaKind != kind) {
      return Result.failure(IllegalArgumentException("File '$validPath' is $kind, not $explicitMediaKind."))
    }

    val diskFile =
      fileService?.projectDirectory(projectId)?.let { ProjectValidation.resolveConfinedFile(it, validPath).getOrNull() }
        ?: appContext?.let { ctx ->
          ProjectValidation.resolveConfinedFile(File(File(ctx.filesDir, "oasis_projects"), projectId), validPath).getOrNull()
        }

    val bytes =
      when {
        diskFile != null && diskFile.exists() && diskFile.isFile -> diskFile.readBytes()
        context != null -> {
          when (val readRes = context.gateway.readFile(validPath)) {
            is ProjectOperationResult.Success -> (readRes.data.content ?: "").toByteArray(Charsets.UTF_8)
            is ProjectOperationResult.Error -> return Result.failure(IllegalStateException(readRes.message))
          }
        }
        else -> {
          val entry =
            projectRepository.getFilesForProject(projectId).firstOrNull { it.path == validPath && !it.isDirectory }
              ?: return Result.failure(IllegalStateException("Project file '$validPath' not found."))
          (entry.content ?: "").toByteArray(Charsets.UTF_8)
        }
      }

    if (bytes.isEmpty()) {
      return Result.failure(IllegalArgumentException("Reference file '$validPath' is empty."))
    }
    val maxBytes = if (kind == HiggsfieldMediaKind.IMAGE) MAX_IMAGE_REF_BYTES else MAX_VIDEO_REF_BYTES
    if (bytes.size.toLong() > maxBytes) {
      return Result.failure(
        IllegalArgumentException(
          "Reference ${kind.label.lowercase()} exceeds limit (${bytes.size / (1024 * 1024)}MB > ${maxBytes / (1024 * 1024)}MB)."
        )
      )
    }
    return Result.success(Triple(bytes, kind, mimeType))
  }

  private suspend fun computeTodaySpendStats(): Pair<Int, Double> {
    val startOfDay = startOfLocalDayEpochMs()
    val todayJobs =
      projectRepository.getHiggsfieldJobs().filter { job ->
        job.createdAtEpochMs >= startOfDay &&
          (job.submittedAtEpochMs != null || job.status in setOf(
            HiggsfieldJobStatus.SUBMITTED,
            HiggsfieldJobStatus.QUEUED,
            HiggsfieldJobStatus.RUNNING,
            HiggsfieldJobStatus.COMPLETED,
          ))
      }
    val sumUsd = todayJobs.mapNotNull { it.estimatedCostUsd }.sum()
    return todayJobs.size to sumUsd
  }

  private suspend fun refreshTodayAccountStats() {
    val stats = computeTodaySpendStats()
    _accountState.update { cur ->
      cur.copy(jobsSubmittedToday = stats.first, spendEstimatedTodayUsd = stats.second)
    }
  }

  private fun startOfLocalDayEpochMs(): Long {
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
  }

  private fun jsonStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
  }

  companion object {
    const val MAX_IMAGE_REF_BYTES = 20L * 1024L * 1024L
    const val MAX_VIDEO_REF_BYTES = 100L * 1024L * 1024L

    fun formatUsd(amount: Double): String = String.format(Locale.US, "$%.2f", amount)

    fun parseSettings(rawJson: String?): HiggsfieldSettings {
      val obj = runCatching { JSONObject(rawJson.orEmpty().ifBlank { "{}" }) }.getOrNull() ?: return HiggsfieldSettings()
      return HiggsfieldSettings(
        apiBaseUrl = obj.optString("apiBaseUrl", HiggsfieldSettings.DEFAULT_API_BASE_URL).ifBlank { HiggsfieldSettings.DEFAULT_API_BASE_URL },
        jobsLimitPerDay = obj.optInt("jobsLimitPerDay", 25).coerceIn(1, 500),
        maxEstimatedSpendPerJobUsd = obj.optDouble("maxEstimatedSpendPerJobUsd", 5.0).takeIf { !it.isNaN() }?.coerceIn(0.1, 500.0) ?: 5.0,
        dailySpendCapUsd = obj.optDouble("dailySpendCapUsd", 25.0).takeIf { !it.isNaN() }?.coerceIn(0.5, 2_500.0) ?: 25.0,
        defaultAspectRatio = obj.optString("defaultAspectRatio", "16:9").ifBlank { "16:9" },
        defaultImageResolution = obj.optString("defaultImageResolution", "1024x1024").ifBlank { "1024x1024" },
        defaultVideoDurationSec = obj.optInt("defaultVideoDurationSec", 5).coerceIn(1, 30),
        defaultVideoResolution = obj.optString("defaultVideoResolution", "720p").ifBlank { "720p" },
        webhookRelayUrl = obj.optString("webhookRelayUrl", "").trim(),
      )
    }

    fun serializeSettings(settings: HiggsfieldSettings): String =
      JSONObject()
        .put("apiBaseUrl", settings.apiBaseUrl)
        .put("jobsLimitPerDay", settings.jobsLimitPerDay)
        .put("maxEstimatedSpendPerJobUsd", settings.maxEstimatedSpendPerJobUsd)
        .put("dailySpendCapUsd", settings.dailySpendCapUsd)
        .put("defaultAspectRatio", settings.defaultAspectRatio)
        .put("defaultImageResolution", settings.defaultImageResolution)
        .put("defaultVideoDurationSec", settings.defaultVideoDurationSec)
        .put("defaultVideoResolution", settings.defaultVideoResolution)
        .put("webhookRelayUrl", settings.webhookRelayUrl)
        .toString()
  }
}
