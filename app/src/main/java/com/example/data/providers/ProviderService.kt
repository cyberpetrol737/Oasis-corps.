package com.example.data.providers

import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderChatRequest
import com.example.data.providers.adapters.ProviderChatResult
import com.example.data.providers.adapters.ProviderDiscoveryResult
import com.example.data.providers.adapters.ProviderStreamPhase
import com.example.data.providers.adapters.ProviderTestResult
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecurityAuditLogger
import com.example.domain.model.AIProvider
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelOrigin
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderDiagnostics
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.SecurityAuditEventType
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

data class DraftModelInput(
  val modelId: String,
  val displayName: String,
  val origin: ModelOrigin = ModelOrigin.MANUAL,
  val capabilities: List<ModelCapability> = emptyList(),
  val contextWindowTokens: Int? = null,
  val isDefault: Boolean = false,
  val priorityOrder: Int = 0,
  val inputCostPer1MTokensUsd: Double? = null,
  val outputCostPer1MTokensUsd: Double? = null,
)

data class ApiConfigDraft(
  val label: String,
  val baseUrl: String,
  val adapterType: ProviderAdapterType,
  val organizationId: String = "",
  val projectId: String = "",
  val customHeaders: Map<String, String> = emptyMap(),
  val enabled: Boolean = true,
)

data class CreateProviderRequest(
  val name: String,
  val preset: ProviderPreset,
  val configDraft: ApiConfigDraft,
  val rawApiKey: String,
  val models: List<DraftModelInput> = emptyList(),
  val initialTestResult: ProviderTestResult? = null,
)

class ProviderService(
  private val repository: ProviderRepositoryWrapper,
  private val credentialVault: ProviderCredentialVault,
  private val adapterRegistry: ProviderAdapterRegistry = ProviderAdapterRegistry(),
  private val auditLogger: SecurityAuditLogger? = null,
) {
  constructor(
    repository: com.example.data.storage.ProviderRepository,
    credentialVault: ProviderCredentialVault,
    adapterRegistry: ProviderAdapterRegistry = ProviderAdapterRegistry(),
    auditLogger: SecurityAuditLogger? = null,
  ) : this(ProviderRepositoryWrapper(repository), credentialVault, adapterRegistry, auditLogger)

  suspend fun collectStoredSecretsForRedaction(): List<String> {
    val providerList = runCatching { providers.first() }.getOrDefault(emptyList())
    val out = linkedSetOf<String>()
    providerList.forEach { provider ->
      provider.configs.forEach { cfg ->
        credentialVault.readApiKey(cfg.credentialId)?.trim()?.takeIf { it.length >= 6 }?.let { out += it }
        cfg.apiKeys.forEach { key ->
          credentialVault.readApiKey(key.credentialId)?.trim()?.takeIf { it.length >= 6 }?.let { out += it }
        }
      }
    }
    return out.toList()
  }

  val providers: Flow<List<AIProvider>>
    get() = repository.delegate.providers

  val routingPolicy: Flow<RoutingPolicyConfig>
    get() = repository.delegate.routingPolicy

  val requestHistory: Flow<List<AiRequestHistoryRecord>>
    get() = repository.delegate.requestHistory

  val vaultBackingLabel: String
    get() = credentialVault.vaultBackingLabel

  suspend fun getRoutingPolicy(): RoutingPolicyConfig =
    repository.delegate.getRoutingPolicy()

  suspend fun saveRoutingPolicy(
    policy: RoutingPolicyConfig,
  ): ProviderOperationResult<RoutingPolicyConfig> {
    val sanitized =
      policy.copy(
        maxFailoverAttempts = policy.maxFailoverAttempts.coerceIn(1, 6),
        tokenWarningThreshold = policy.tokenWarningThreshold?.takeIf { it > 0L },
        estimatedSpendWarningUsd = policy.estimatedSpendWarningUsd?.takeIf { it > 0.0 },
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    repository.delegate.saveRoutingPolicy(sanitized)
    return ProviderOperationResult.Success(sanitized)
  }

  suspend fun recordRequestHistory(record: AiRequestHistoryRecord) {
    val sanitized =
      record.copy(
        errorMessage =
          record.errorMessage?.let { ProviderValidation.sanitizeMessage(it, null) },
        selectionReason =
          ProviderValidation.sanitizeMessage(record.selectionReason, null),
        fallbackSummary =
          record.fallbackSummary?.let { ProviderValidation.sanitizeMessage(it, null) },
      )
    repository.delegate.recordRequestHistory(sanitized)
  }

  suspend fun clearRequestHistory(projectId: String? = null) {
    repository.delegate.clearRequestHistory(projectId)
  }

  suspend fun createProvider(request: CreateProviderRequest): ProviderOperationResult<AIProvider> {
    val validName =
      ProviderValidation.validateProviderName(request.name).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid provider name.")
      }
    val validatedConfig =
      validateConfigDraft(request.configDraft).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid API configuration.")
      }

    val now = System.currentTimeMillis()
    val providerId = UUID.randomUUID().toString()
    val configId = UUID.randomUUID().toString()
    val credentialId = "cred_${UUID.randomUUID()}"

    val trimmedKey = request.rawApiKey.trim()
    val maskedKey =
      if (trimmedKey.isNotEmpty()) {
        credentialVault.saveApiKey(credentialId, trimmedKey).getOrElse {
          return ProviderOperationResult.Failure(
            it.message ?: "Unable to store API credential securely.",
            ProviderErrorCategory.UNKNOWN,
          )
        }
      } else {
        null
      }

    val deduplicatedModels = deduplicateDraftModels(providerId, configId, request.models, now)
    val defaultModelId =
      deduplicatedModels.firstOrNull { it.isDefault }?.modelId
        ?: deduplicatedModels.firstOrNull()?.modelId

    val testResult = request.initialTestResult
    val initialStatus =
      when {
        !validatedConfig.enabled -> ProviderConnectionStatus.DISABLED
        testResult != null -> testResult.status
        else -> ProviderConnectionStatus.NOT_TESTED
      }

    val sanitizedTestError =
      testResult
        ?.takeIf { !it.isSuccess }
        ?.message
        ?.let { ProviderValidation.sanitizeMessage(it, trimmedKey) }

    val diagnostics =
      ProviderDiagnostics(
        lastSuccessfulTestEpochMs = if (testResult?.isSuccess == true) now else null,
        lastFailedTestEpochMs = if (testResult != null && !testResult.isSuccess) now else null,
        lastErrorCategory = testResult?.errorCategory,
        lastErrorMessage = sanitizedTestError,
        lastLatencyMs = testResult?.latencyMs,
        selectedAdapter = validatedConfig.adapterType,
        configuredModelCount = deduplicatedModels.size,
        rateLimitResetEpochMs =
          if (testResult?.status == ProviderConnectionStatus.RATE_LIMITED) {
            testResult.rateLimitInfo?.resetEpochMs ?: (now + DEFAULT_RATE_LIMIT_COOLDOWN_MS)
          } else null,
        rateLimitRemainingRequests = testResult?.rateLimitInfo?.remainingRequests,
        rateLimitRemainingTokens = testResult?.rateLimitInfo?.remainingTokens,
        consecutiveFailures = if (testResult != null && !testResult.isSuccess) 1 else 0,
      )

    val initialKeys =
      if (trimmedKey.isNotEmpty()) {
        listOf(
          ProviderApiKeyEntry(
            id = "key_primary_$configId",
            providerId = providerId,
            configId = configId,
            label = "Primary Key",
            credentialId = credentialId,
            hasSecret = true,
            maskedKey = maskedKey,
            enabled = true,
            priority = 0,
            connectionStatus = initialStatus,
            rateLimitResetEpochMs = diagnostics.rateLimitResetEpochMs,
            rateLimitRemainingRequests = diagnostics.rateLimitRemainingRequests,
            rateLimitRemainingTokens = diagnostics.rateLimitRemainingTokens,
            lastSuccessEpochMs = diagnostics.lastSuccessfulTestEpochMs,
            lastFailureEpochMs = diagnostics.lastFailedTestEpochMs,
            lastErrorCategory = diagnostics.lastErrorCategory,
            lastErrorMessage = sanitizedTestError,
            lastLatencyMs = diagnostics.lastLatencyMs,
            consecutiveFailures = diagnostics.consecutiveFailures,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        )
      } else {
        emptyList()
      }

    val config =
      ProviderApiConfig(
        id = configId,
        providerId = providerId,
        label = validatedConfig.label,
        baseUrl = validatedConfig.baseUrl,
        adapterType = validatedConfig.adapterType,
        credentialId = credentialId,
        hasApiKey = trimmedKey.isNotEmpty(),
        maskedApiKey = maskedKey,
        apiKeys = initialKeys,
        organizationId = validatedConfig.organizationId.ifBlank { null },
        projectId = validatedConfig.projectId.ifBlank { null },
        customHeaders = validatedConfig.customHeaders,
        enabled = validatedConfig.enabled,
        defaultModelId = defaultModelId,
        connectionStatus = initialStatus,
        diagnostics = diagnostics,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )

    val provider =
      AIProvider(
        id = providerId,
        name = validName,
        preset = request.preset,
        enabled = true,
        configs = listOf(config),
        models = deduplicatedModels,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )

    repository.delegate.saveProviderTree(provider, listOf(config), deduplicatedModels)
    if (trimmedKey.isNotEmpty()) {
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "provider:$providerId",
        summary = "Saved API key for provider '$validName' (${maskedKey ?: "masked"})",
        knownSecrets = listOf(trimmedKey),
      )
    }
    return ProviderOperationResult.Success(provider)
  }

  suspend fun updateProviderMetadata(
    providerId: String,
    name: String,
    preset: ProviderPreset,
    enabled: Boolean,
  ): ProviderOperationResult<Unit> {
    val validName =
      ProviderValidation.validateProviderName(name).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid provider name.")
      }
    repository.delegate.updateProviderMetadata(
      providerId = providerId,
      name = validName,
      preset = preset,
      enabled = enabled,
      updatedAtEpochMs = System.currentTimeMillis(),
    )
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun toggleProviderEnabled(providerId: String, enabled: Boolean): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getProviderById(providerId)
        ?: return ProviderOperationResult.Failure("Provider not found.", ProviderErrorCategory.UNKNOWN)
    repository.delegate.updateProviderMetadata(
      providerId = providerId,
      name = existing.name,
      preset = existing.preset,
      enabled = enabled,
      updatedAtEpochMs = System.currentTimeMillis(),
    )
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun deleteProvider(providerId: String): ProviderOperationResult<Unit> {
    repository.delegate.deleteProvider(providerId)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun addApiConfig(
    providerId: String,
    draft: ApiConfigDraft,
    rawApiKey: String,
  ): ProviderOperationResult<ProviderApiConfig> {
    val existingProvider =
      repository.delegate.getProviderById(providerId)
        ?: return ProviderOperationResult.Failure("Provider not found.")
    val validated =
      validateConfigDraft(draft).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid configuration.")
      }
    val now = System.currentTimeMillis()
    val configId = UUID.randomUUID().toString()
    val credentialId = "cred_${UUID.randomUUID()}"
    val trimmedKey = rawApiKey.trim()
    val masked =
      if (trimmedKey.isNotEmpty()) {
        credentialVault.saveApiKey(credentialId, trimmedKey).getOrElse {
          return ProviderOperationResult.Failure(
            it.message ?: "Unable to store API credential.",
            ProviderErrorCategory.UNKNOWN,
          )
        }
      } else null

    val initialStatus =
      if (validated.enabled) ProviderConnectionStatus.NOT_TESTED
      else ProviderConnectionStatus.DISABLED

    val initialKeys =
      if (trimmedKey.isNotEmpty()) {
        listOf(
          ProviderApiKeyEntry(
            id = "key_primary_$configId",
            providerId = existingProvider.id,
            configId = configId,
            label = "Primary Key",
            credentialId = credentialId,
            hasSecret = true,
            maskedKey = masked,
            enabled = true,
            priority = 0,
            connectionStatus = initialStatus,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        )
      } else emptyList()

    val config =
      ProviderApiConfig(
        id = configId,
        providerId = existingProvider.id,
        label = validated.label,
        baseUrl = validated.baseUrl,
        adapterType = validated.adapterType,
        credentialId = credentialId,
        hasApiKey = trimmedKey.isNotEmpty(),
        maskedApiKey = masked,
        apiKeys = initialKeys,
        organizationId = validated.organizationId.ifBlank { null },
        projectId = validated.projectId.ifBlank { null },
        customHeaders = validated.customHeaders,
        enabled = validated.enabled,
        defaultModelId = null,
        connectionStatus = initialStatus,
        diagnostics = ProviderDiagnostics(selectedAdapter = validated.adapterType),
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    repository.delegate.saveConfig(config)
    repository.delegate.touchProviderUpdatedAt(providerId, now)
    if (trimmedKey.isNotEmpty()) {
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "provider:$providerId",
        summary = "Saved API key for config '${validated.label}' (${masked ?: "masked"})",
        knownSecrets = listOf(trimmedKey),
      )
    }
    return ProviderOperationResult.Success(config)
  }

  suspend fun updateApiConfig(
    configId: String,
    draft: ApiConfigDraft,
    replacementApiKey: String? = null,
    removeExistingKey: Boolean = false,
  ): ProviderOperationResult<ProviderApiConfig> {
    val existing =
      repository.delegate.getConfigById(configId)
        ?: return ProviderOperationResult.Failure("API configuration not found.")
    val validated =
      validateConfigDraft(draft).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid configuration.")
      }
    val now = System.currentTimeMillis()
    val trimmedReplacement = replacementApiKey?.trim().orEmpty()

    val primaryKey = existing.apiKeys.minByOrNull { it.priority }
    val targetCredId = primaryKey?.credentialId ?: existing.credentialId

    var updatedKeys = existing.apiKeys
    val (hasKey, maskedKey) =
      when {
        trimmedReplacement.isNotEmpty() -> {
          val masked =
            credentialVault.saveApiKey(targetCredId, trimmedReplacement).getOrElse {
              return ProviderOperationResult.Failure(
                it.message ?: "Failed to update credential.",
                ProviderErrorCategory.UNKNOWN,
              )
            }
          if (primaryKey != null) {
            updatedKeys =
              existing.apiKeys.map {
                if (it.id == primaryKey.id) {
                  it.copy(
                    hasSecret = true,
                    maskedKey = masked,
                    connectionStatus = ProviderConnectionStatus.NOT_TESTED,
                    lastErrorCategory = null,
                    lastErrorMessage = null,
                    consecutiveFailures = 0,
                    updatedAtEpochMs = now,
                  )
                } else it
              }
          } else {
            updatedKeys =
              listOf(
                ProviderApiKeyEntry(
                  id = "key_primary_$configId",
                  providerId = existing.providerId,
                  configId = existing.id,
                  label = "Primary Key",
                  credentialId = targetCredId,
                  hasSecret = true,
                  maskedKey = masked,
                  enabled = true,
                  priority = 0,
                  connectionStatus = ProviderConnectionStatus.NOT_TESTED,
                  createdAtEpochMs = now,
                  updatedAtEpochMs = now,
                )
              )
          }
          true to masked
        }
        removeExistingKey -> {
          credentialVault.deleteApiKey(targetCredId)
          if (primaryKey != null) {
            repository.delegate.deleteApiKey(primaryKey.id)
            updatedKeys = existing.apiKeys.filterNot { it.id == primaryKey.id }
          }
          (updatedKeys.isNotEmpty()) to updatedKeys.firstOrNull()?.maskedKey
        }
        else -> existing.effectiveHasApiKey to existing.effectiveMaskedApiKey
      }

    val endpointOrAdapterChanged =
      existing.baseUrl != validated.baseUrl ||
        existing.adapterType != validated.adapterType ||
        trimmedReplacement.isNotEmpty() ||
        removeExistingKey

    val nextStatus =
      when {
        !validated.enabled -> ProviderConnectionStatus.DISABLED
        endpointOrAdapterChanged -> ProviderConnectionStatus.NOT_TESTED
        existing.connectionStatus == ProviderConnectionStatus.DISABLED ->
          ProviderConnectionStatus.NOT_TESTED
        else -> existing.connectionStatus
      }

    val updated =
      existing.copy(
        label = validated.label,
        baseUrl = validated.baseUrl,
        adapterType = validated.adapterType,
        hasApiKey = hasKey,
        maskedApiKey = maskedKey,
        apiKeys = updatedKeys,
        organizationId = validated.organizationId.ifBlank { null },
        projectId = validated.projectId.ifBlank { null },
        customHeaders = validated.customHeaders,
        enabled = validated.enabled,
        connectionStatus = nextStatus,
        diagnostics = existing.diagnostics.copy(selectedAdapter = validated.adapterType),
        updatedAtEpochMs = now,
      )
    repository.delegate.saveConfig(updated)
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    if (trimmedReplacement.isNotEmpty()) {
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_UPDATED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "provider:${existing.providerId}",
        summary = "Updated API key for config '${validated.label}' (${maskedKey ?: "masked"})",
        knownSecrets = listOf(trimmedReplacement),
      )
    } else if (removeExistingKey) {
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "provider:${existing.providerId}",
        summary = "Removed primary API key from config '${validated.label}'",
      )
    }
    return ProviderOperationResult.Success(updated)
  }

  suspend fun addApiKey(
    configId: String,
    label: String,
    rawApiKey: String,
  ): ProviderOperationResult<ProviderApiKeyEntry> {
    val config =
      repository.delegate.getConfigById(configId)
        ?: return ProviderOperationResult.Failure("API configuration not found.")
    val trimmedSecret = rawApiKey.trim()
    if (trimmedSecret.isEmpty()) {
      return ProviderOperationResult.Failure(
        "API key cannot be empty.",
        ProviderErrorCategory.VALIDATION,
      )
    }
    val existingKeys = repository.delegate.getApiKeysForConfig(configId)
    val now = System.currentTimeMillis()
    val keyNumber = existingKeys.size + 1
    val cleanLabel = label.trim().ifEmpty { "Key #$keyNumber" }
    val keyId = "key_${UUID.randomUUID()}"
    val credentialId = "cred_${UUID.randomUUID()}"
    val masked =
      credentialVault.saveApiKey(credentialId, trimmedSecret).getOrElse {
        return ProviderOperationResult.Failure(
          it.message ?: "Unable to store API credential securely.",
          ProviderErrorCategory.UNKNOWN,
        )
      }
    val nextPriority = (existingKeys.maxOfOrNull { it.priority } ?: -1) + 1
    val entry =
      ProviderApiKeyEntry(
        id = keyId,
        providerId = config.providerId,
        configId = config.id,
        label = cleanLabel,
        credentialId = credentialId,
        hasSecret = true,
        maskedKey = masked,
        enabled = true,
        priority = nextPriority,
        connectionStatus = ProviderConnectionStatus.NOT_TESTED,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    repository.delegate.saveApiKey(entry)
    syncConfigPrimaryKeySummary(configId, now)
    repository.delegate.touchProviderUpdatedAt(config.providerId, now)
    auditLogger?.logEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_SAVED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      integrationId = "provider:${config.providerId}",
      summary = "Added API key '$cleanLabel' (${masked ?: "masked"})",
      knownSecrets = listOf(trimmedSecret),
    )
    return ProviderOperationResult.Success(entry)
  }

  suspend fun removeApiKey(keyId: String): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getApiKeyById(keyId)
        ?: return ProviderOperationResult.Failure("API key not found.")
    val now = System.currentTimeMillis()
    credentialVault.deleteApiKey(existing.credentialId)
    repository.delegate.deleteApiKey(keyId)
    val remaining =
      repository.delegate.getApiKeysForConfig(existing.configId).sortedBy { it.priority }
    if (remaining.isNotEmpty()) {
      val reindexed =
        remaining.mapIndexed { idx, key ->
          key.copy(priority = idx, updatedAtEpochMs = now)
        }
      repository.delegate.saveApiKeys(reindexed)
    }
    syncConfigPrimaryKeySummary(existing.configId, now)
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    auditLogger?.logEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      integrationId = "provider:${existing.providerId}",
      summary = "Deleted API key '${existing.label}' (${existing.maskedKey ?: "masked"})",
    )
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun toggleApiKeyEnabled(keyId: String, enabled: Boolean): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getApiKeyById(keyId)
        ?: return ProviderOperationResult.Failure("API key not found.")
    val now = System.currentTimeMillis()
    repository.delegate.saveApiKey(existing.copy(enabled = enabled, updatedAtEpochMs = now))
    syncConfigPrimaryKeySummary(existing.configId, now)
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun moveApiKeyPriority(keyId: String, directionDelta: Int): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getApiKeyById(keyId)
        ?: return ProviderOperationResult.Failure("API key not found.")
    val list =
      repository.delegate
        .getApiKeysForConfig(existing.configId)
        .sortedBy { it.priority }
        .toMutableList()
    val index = list.indexOfFirst { it.id == keyId }
    if (index < 0) return ProviderOperationResult.Failure("API key not found.")
    val targetIndex = (index + directionDelta).coerceIn(0, list.lastIndex)
    if (targetIndex == index) return ProviderOperationResult.Success(Unit)
    val item = list.removeAt(index)
    list.add(targetIndex, item)
    val now = System.currentTimeMillis()
    val reindexed = list.mapIndexed { idx, key -> key.copy(priority = idx, updatedAtEpochMs = now) }
    repository.delegate.saveApiKeys(reindexed)
    syncConfigPrimaryKeySummary(existing.configId, now)
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun testApiKey(
    keyId: String,
    explicitModelId: String? = null,
  ): ProviderTestResult {
    val keyEntry =
      repository.delegate.getApiKeyById(keyId)
        ?: return ProviderTestResult(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          message = "API key entry not found.",
          latencyMs = 0L,
        )
    val config =
      repository.delegate.getConfigById(keyEntry.configId)
        ?: return ProviderTestResult(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          message = "Parent configuration not found.",
          latencyMs = 0L,
        )
    val models = repository.delegate.getModelsForConfig(config.id)
    val modelToUse =
      explicitModelId
        ?: config.defaultModelId
        ?: models.firstOrNull { it.isDefault }?.modelId
        ?: models.firstOrNull()?.modelId
    val secret = credentialVault.readApiKey(keyEntry.credentialId)
    val adapter = adapterRegistry.adapterFor(config.adapterType)
    val result = adapter.testConnection(config, secret, modelToUse)
    val now = System.currentTimeMillis()
    val sanitizedMessage =
      if (result.isSuccess) null else ProviderValidation.sanitizeMessage(result.message, secret)
    val rateLimitReset =
      when {
        result.isSuccess -> null
        result.status == ProviderConnectionStatus.RATE_LIMITED ->
          result.rateLimitInfo?.resetEpochMs ?: (now + DEFAULT_RATE_LIMIT_COOLDOWN_MS)
        else -> keyEntry.rateLimitResetEpochMs
      }

    val updatedKey =
      keyEntry.copy(
        connectionStatus = if (!keyEntry.enabled) ProviderConnectionStatus.DISABLED else result.status,
        rateLimitResetEpochMs = rateLimitReset,
        rateLimitRemainingRequests =
          result.rateLimitInfo?.remainingRequests ?: keyEntry.rateLimitRemainingRequests,
        rateLimitRemainingTokens =
          result.rateLimitInfo?.remainingTokens ?: keyEntry.rateLimitRemainingTokens,
        lastSuccessEpochMs = if (result.isSuccess) now else keyEntry.lastSuccessEpochMs,
        lastFailureEpochMs = if (!result.isSuccess) now else keyEntry.lastFailureEpochMs,
        lastErrorCategory = if (result.isSuccess) null else result.errorCategory,
        lastErrorMessage = sanitizedMessage,
        lastLatencyMs = result.latencyMs,
        consecutiveFailures = if (result.isSuccess) 0 else keyEntry.consecutiveFailures + 1,
        updatedAtEpochMs = now,
      )
    repository.delegate.saveApiKey(updatedKey)

    // Update parent config health if primary key or if test succeeded
    val allKeys = repository.delegate.getApiKeysForConfig(config.id).sortedBy { it.priority }
    val isPrimary = allKeys.firstOrNull()?.id == updatedKey.id
    val anyHealthyKey =
      allKeys.any { it.enabled && it.connectionStatus == ProviderConnectionStatus.CONNECTED }
    if (isPrimary || result.isSuccess || !anyHealthyKey) {
      val nextDiagnostics =
        config.diagnostics.copy(
          lastSuccessfulTestEpochMs =
            if (result.isSuccess) now else config.diagnostics.lastSuccessfulTestEpochMs,
          lastFailedTestEpochMs =
            if (!result.isSuccess) now else config.diagnostics.lastFailedTestEpochMs,
          lastErrorCategory = if (result.isSuccess) null else result.errorCategory,
          lastErrorMessage = sanitizedMessage,
          lastLatencyMs = result.latencyMs,
          selectedAdapter = config.adapterType,
          configuredModelCount = models.size,
          rateLimitResetEpochMs = rateLimitReset,
          rateLimitRemainingRequests =
            result.rateLimitInfo?.remainingRequests ?: config.diagnostics.rateLimitRemainingRequests,
          rateLimitRemainingTokens =
            result.rateLimitInfo?.remainingTokens ?: config.diagnostics.rateLimitRemainingTokens,
          consecutiveFailures = if (result.isSuccess) 0 else config.diagnostics.consecutiveFailures + 1,
        )
      repository.delegate.saveConfig(
        config.copy(
          connectionStatus = if (!config.enabled) ProviderConnectionStatus.DISABLED else result.status,
          apiKeys =
            config.apiKeys.map { existing ->
              if (existing.id == updatedKey.id) updatedKey else existing
            },
          diagnostics = nextDiagnostics,
          updatedAtEpochMs = now,
        )
      )
    }

    repository.delegate.touchProviderUpdatedAt(config.providerId, now)
    return result.copy(message = ProviderValidation.sanitizeMessage(result.message, secret))
  }

  private suspend fun syncConfigPrimaryKeySummary(configId: String, now: Long) {
    val cfg = repository.delegate.getConfigById(configId) ?: return
    val keys = repository.delegate.getApiKeysForConfig(configId).sortedBy { it.priority }
    val primary = keys.firstOrNull { it.enabled } ?: keys.firstOrNull()
    val updated =
      if (primary != null) {
        cfg.copy(
          credentialId = primary.credentialId,
          hasApiKey = primary.hasSecret,
          maskedApiKey = primary.maskedKey,
          apiKeys = keys,
          updatedAtEpochMs = now,
        )
      } else {
        cfg.copy(
          hasApiKey = false,
          maskedApiKey = null,
          apiKeys = emptyList(),
          updatedAtEpochMs = now,
        )
      }
    repository.delegate.saveConfig(updated)
  }

  suspend fun toggleConfigEnabled(configId: String, enabled: Boolean): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getConfigById(configId)
        ?: return ProviderOperationResult.Failure("Configuration not found.")
    val now = System.currentTimeMillis()
    val nextStatus =
      if (!enabled) ProviderConnectionStatus.DISABLED
      else if (existing.connectionStatus == ProviderConnectionStatus.DISABLED) {
        if (existing.diagnostics.lastSuccessfulTestEpochMs != null) {
          ProviderConnectionStatus.CONNECTED
        } else {
          ProviderConnectionStatus.NOT_TESTED
        }
      } else {
        existing.connectionStatus
      }
    repository.delegate.saveConfig(
      existing.copy(enabled = enabled, connectionStatus = nextStatus, updatedAtEpochMs = now)
    )
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun deleteApiConfig(configId: String): ProviderOperationResult<Unit> {
    val existing = repository.delegate.getConfigById(configId)
    repository.delegate.deleteConfig(configId)
    if (existing != null) {
      repository.delegate.touchProviderUpdatedAt(existing.providerId, System.currentTimeMillis())
    }
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun addManualModel(
    providerId: String,
    configId: String,
    modelId: String,
    displayName: String,
    setAsDefault: Boolean,
    capabilities: List<ModelCapability> = emptyList(),
    contextWindowTokens: Int? = null,
    priorityOrder: Int = 0,
    inputCostPer1MTokensUsd: Double? = null,
    outputCostPer1MTokensUsd: Double? = null,
  ): ProviderOperationResult<ProviderModel> {
    val validModelId =
      ProviderValidation.validateModelId(modelId).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid model ID.")
      }
    val existingModels = repository.delegate.getModelsForConfig(configId)
    if (existingModels.any { it.modelId.equals(validModelId, ignoreCase = false) }) {
      return ProviderOperationResult.Failure(
        "Model \"$validModelId\" already exists in this configuration.",
        ProviderErrorCategory.VALIDATION,
      )
    }

    val now = System.currentTimeMillis()
    val shouldBeDefault = setAsDefault || existingModels.isEmpty()
    val cleanDisplay = displayName.trim().ifEmpty { validModelId }
    val model =
      ProviderModel(
        id = UUID.randomUUID().toString(),
        providerId = providerId,
        configId = configId,
        modelId = validModelId,
        displayName = cleanDisplay,
        origin = ModelOrigin.MANUAL,
        capabilities = capabilities,
        isDefault = shouldBeDefault,
        contextWindowTokens = contextWindowTokens?.takeIf { it > 0 },
        enabled = true,
        priorityOrder = priorityOrder.coerceAtLeast(0),
        inputCostPer1MTokensUsd = inputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
        outputCostPer1MTokensUsd = outputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )

    repository.delegate.saveModel(model)
    if (shouldBeDefault) {
      repository.delegate.setDefaultModel(configId, validModelId, now)
    }
    repository.delegate.touchProviderUpdatedAt(providerId, now)
    return ProviderOperationResult.Success(model)
  }

  suspend fun updateModel(
    modelRecordId: String,
    modelId: String,
    displayName: String,
  ): ProviderOperationResult<ProviderModel> {
    val existing =
      repository.delegate.getModelById(modelRecordId)
        ?: return ProviderOperationResult.Failure("Model not found.")
    return updateModelMetadata(
      modelRecordId = modelRecordId,
      modelId = modelId,
      displayName = displayName,
      capabilities = existing.capabilities,
      contextWindowTokens = existing.contextWindowTokens,
      enabled = existing.enabled,
      priorityOrder = existing.priorityOrder,
      inputCostPer1MTokensUsd = existing.inputCostPer1MTokensUsd,
      outputCostPer1MTokensUsd = existing.outputCostPer1MTokensUsd,
    )
  }

  suspend fun updateModelMetadata(
    modelRecordId: String,
    modelId: String,
    displayName: String,
    capabilities: List<ModelCapability>,
    contextWindowTokens: Int?,
    enabled: Boolean,
    priorityOrder: Int,
    inputCostPer1MTokensUsd: Double?,
    outputCostPer1MTokensUsd: Double?,
  ): ProviderOperationResult<ProviderModel> {
    val existing =
      repository.delegate.getModelById(modelRecordId)
        ?: return ProviderOperationResult.Failure("Model not found.")
    val validModelId =
      ProviderValidation.validateModelId(modelId).getOrElse {
        return ProviderOperationResult.Failure(it.message ?: "Invalid model ID.")
      }
    val siblingModels = repository.delegate.getModelsForConfig(existing.configId)
    if (siblingModels.any { it.id != existing.id && it.modelId == validModelId }) {
      return ProviderOperationResult.Failure("Another entry already uses model ID \"$validModelId\".")
    }
    val now = System.currentTimeMillis()
    val updated =
      existing.copy(
        modelId = validModelId,
        displayName = displayName.trim().ifEmpty { validModelId },
        capabilities = capabilities.distinct(),
        contextWindowTokens = contextWindowTokens?.takeIf { it > 0 },
        enabled = enabled,
        priorityOrder = priorityOrder.coerceAtLeast(0),
        inputCostPer1MTokensUsd = inputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
        outputCostPer1MTokensUsd = outputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
        updatedAtEpochMs = now,
      )
    repository.delegate.saveModel(updated)
    if (existing.isDefault) {
      repository.delegate.setDefaultModel(existing.configId, validModelId, now)
    }
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(updated)
  }

  suspend fun toggleModelEnabled(modelRecordId: String, enabled: Boolean): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getModelById(modelRecordId)
        ?: return ProviderOperationResult.Failure("Model not found.")
    val now = System.currentTimeMillis()
    repository.delegate.saveModel(existing.copy(enabled = enabled, updatedAtEpochMs = now))
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun deleteModel(modelRecordId: String): ProviderOperationResult<Unit> {
    val existing =
      repository.delegate.getModelById(modelRecordId)
        ?: return ProviderOperationResult.Failure("Model not found.")
    val now = System.currentTimeMillis()
    repository.delegate.deleteModel(modelRecordId)
    if (existing.isDefault) {
      val remaining = repository.delegate.getModelsForConfig(existing.configId)
      val nextDefault = remaining.firstOrNull()?.modelId
      if (nextDefault != null) {
        repository.delegate.setDefaultModel(existing.configId, nextDefault, now)
      } else {
        val cfg = repository.delegate.getConfigById(existing.configId)
        if (cfg != null) {
          repository.delegate.saveConfig(cfg.copy(defaultModelId = null, updatedAtEpochMs = now))
        }
      }
    }
    repository.delegate.touchProviderUpdatedAt(existing.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun setDefaultModel(configId: String, modelId: String): ProviderOperationResult<Unit> {
    val cfg =
      repository.delegate.getConfigById(configId)
        ?: return ProviderOperationResult.Failure("Configuration not found.")
    val now = System.currentTimeMillis()
    repository.delegate.setDefaultModel(configId, modelId, now)
    repository.delegate.touchProviderUpdatedAt(cfg.providerId, now)
    return ProviderOperationResult.Success(Unit)
  }

  suspend fun testDraftConnection(
    draft: ApiConfigDraft,
    rawApiKey: String,
    modelId: String?,
  ): ProviderTestResult {
    val validated =
      validateConfigDraft(draft).getOrElse { err ->
        return ProviderTestResult(
          status = ProviderConnectionStatus.INVALID_ENDPOINT,
          errorCategory = ProviderErrorCategory.VALIDATION,
          message = err.message ?: "Invalid endpoint configuration.",
          latencyMs = 0L,
          testedModelId = modelId,
        )
      }

    val tempConfig =
      ProviderApiConfig(
        id = "draft",
        providerId = "draft",
        label = validated.label,
        baseUrl = validated.baseUrl,
        adapterType = validated.adapterType,
        credentialId = "draft",
        hasApiKey = rawApiKey.isNotBlank(),
        maskedApiKey = ProviderCredentialVault.maskApiKey(rawApiKey),
        organizationId = validated.organizationId.ifBlank { null },
        projectId = validated.projectId.ifBlank { null },
        customHeaders = validated.customHeaders,
        enabled = validated.enabled,
        defaultModelId = modelId,
      )
    val adapter = adapterRegistry.adapterFor(validated.adapterType)
    return adapter.testConnection(tempConfig, rawApiKey.trim().ifBlank { null }, modelId)
  }

  suspend fun testConfigConnection(
    configId: String,
    explicitModelId: String? = null,
  ): ProviderTestResult {
    val config =
      repository.delegate.getConfigById(configId)
        ?: return ProviderTestResult(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          message = "Configuration not found.",
          latencyMs = 0L,
        )

    val models = repository.delegate.getModelsForConfig(configId)
    val modelToUse =
      explicitModelId
        ?: config.defaultModelId
        ?: models.firstOrNull { it.isDefault }?.modelId
        ?: models.firstOrNull()?.modelId

    val activeKey =
      config.enabledApiKeys.firstOrNull { it.connectionStatus != ProviderConnectionStatus.AUTH_ERROR }
        ?: config.enabledApiKeys.firstOrNull()
    val secret = credentialVault.readApiKey(activeKey?.credentialId ?: config.credentialId)
    val adapter = adapterRegistry.adapterFor(config.adapterType)
    val result = adapter.testConnection(config, secret, modelToUse)
    val now = System.currentTimeMillis()
    val sanitizedMessage =
      if (result.isSuccess) null else ProviderValidation.sanitizeMessage(result.message, secret)
    val rateLimitReset =
      when {
        result.isSuccess -> null
        result.status == ProviderConnectionStatus.RATE_LIMITED ->
          result.rateLimitInfo?.resetEpochMs ?: (now + DEFAULT_RATE_LIMIT_COOLDOWN_MS)
        else -> config.diagnostics.rateLimitResetEpochMs
      }

    val updatedActiveKey =
      activeKey?.let { key ->
        key
          .copy(
            connectionStatus = result.status,
            rateLimitResetEpochMs = rateLimitReset,
            rateLimitRemainingRequests =
              result.rateLimitInfo?.remainingRequests ?: key.rateLimitRemainingRequests,
            rateLimitRemainingTokens =
              result.rateLimitInfo?.remainingTokens ?: key.rateLimitRemainingTokens,
            lastSuccessEpochMs = if (result.isSuccess) now else key.lastSuccessEpochMs,
            lastFailureEpochMs = if (!result.isSuccess) now else key.lastFailureEpochMs,
            lastErrorCategory = if (result.isSuccess) null else result.errorCategory,
            lastErrorMessage = sanitizedMessage,
            lastLatencyMs = result.latencyMs,
            consecutiveFailures = if (result.isSuccess) 0 else key.consecutiveFailures + 1,
            updatedAtEpochMs = now,
          )
          .also { repository.delegate.saveApiKey(it) }
      }

    val nextDiagnostics =
      config.diagnostics.copy(
        lastSuccessfulTestEpochMs =
          if (result.isSuccess) now else config.diagnostics.lastSuccessfulTestEpochMs,
        lastFailedTestEpochMs =
          if (!result.isSuccess) now else config.diagnostics.lastFailedTestEpochMs,
        lastErrorCategory = if (result.isSuccess) null else result.errorCategory,
        lastErrorMessage = sanitizedMessage,
        lastLatencyMs = result.latencyMs,
        selectedAdapter = config.adapterType,
        configuredModelCount = models.size,
        rateLimitResetEpochMs = rateLimitReset,
        rateLimitRemainingRequests =
          result.rateLimitInfo?.remainingRequests ?: config.diagnostics.rateLimitRemainingRequests,
        rateLimitRemainingTokens =
          result.rateLimitInfo?.remainingTokens ?: config.diagnostics.rateLimitRemainingTokens,
        consecutiveFailures = if (result.isSuccess) 0 else config.diagnostics.consecutiveFailures + 1,
      )

    val persistedStatus =
      if (!config.enabled) ProviderConnectionStatus.DISABLED else result.status
    repository.delegate.saveConfig(
      config.copy(
        connectionStatus = persistedStatus,
        apiKeys =
          if (updatedActiveKey == null) config.apiKeys
          else config.apiKeys.map { if (it.id == updatedActiveKey.id) updatedActiveKey else it },
        diagnostics = nextDiagnostics,
        updatedAtEpochMs = now,
      )
    )
    repository.delegate.touchProviderUpdatedAt(config.providerId, now)
    return result.copy(message = ProviderValidation.sanitizeMessage(result.message, secret))
  }

  suspend fun discoverModelsForDraft(
    draft: ApiConfigDraft,
    rawApiKey: String,
  ): ProviderDiscoveryResult {
    val validated =
      validateConfigDraft(draft).getOrElse { err ->
        return ProviderDiscoveryResult(
          success = false,
          status = ProviderConnectionStatus.INVALID_ENDPOINT,
          errorCategory = ProviderErrorCategory.VALIDATION,
          message = err.message ?: "Invalid endpoint configuration.",
        )
      }
    val tempConfig =
      ProviderApiConfig(
        id = "draft",
        providerId = "draft",
        label = validated.label,
        baseUrl = validated.baseUrl,
        adapterType = validated.adapterType,
        credentialId = "draft",
        hasApiKey = rawApiKey.isNotBlank(),
        organizationId = validated.organizationId.ifBlank { null },
        projectId = validated.projectId.ifBlank { null },
        customHeaders = validated.customHeaders,
      )
    val adapter = adapterRegistry.adapterFor(validated.adapterType)
    return adapter.discoverModels(tempConfig, rawApiKey.trim().ifBlank { null })
  }

  suspend fun discoverModelsForConfig(configId: String): ProviderDiscoveryResult {
    val config =
      repository.delegate.getConfigById(configId)
        ?: return ProviderDiscoveryResult(
          success = false,
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          message = "Configuration not found.",
        )
    val activeKey =
      config.enabledApiKeys.firstOrNull { it.connectionStatus != ProviderConnectionStatus.AUTH_ERROR }
        ?: config.enabledApiKeys.firstOrNull()
    val secret = credentialVault.readApiKey(activeKey?.credentialId ?: config.credentialId)
    val adapter = adapterRegistry.adapterFor(config.adapterType)
    val result = adapter.discoverModels(config, secret)
    val now = System.currentTimeMillis()

    if (result.success) {
      val existing = repository.delegate.getModelsForConfig(configId)
      val existingById = existing.associateBy { it.modelId }
      val toUpsert = mutableListOf<ProviderModel>()
      result.models.forEach { info ->
        val current = existingById[info.modelId]
        if (current == null) {
          toUpsert +=
            ProviderModel(
              id = UUID.randomUUID().toString(),
              providerId = config.providerId,
              configId = configId,
              modelId = info.modelId,
              displayName = info.displayName,
              origin = ModelOrigin.DISCOVERED,
              capabilities = info.capabilities,
              isDefault = existing.isEmpty() && toUpsert.isEmpty() && config.defaultModelId == null,
              contextWindowTokens = info.contextWindowTokens,
              createdAtEpochMs = now,
              updatedAtEpochMs = now,
            )
        } else if (info.capabilities.isNotEmpty() || info.contextWindowTokens != null) {
          toUpsert +=
            current.copy(
              capabilities =
                info.capabilities.ifEmpty { current.capabilities },
              contextWindowTokens = info.contextWindowTokens ?: current.contextWindowTokens,
              updatedAtEpochMs = now,
            )
        }
      }
      if (toUpsert.isNotEmpty()) {
        repository.delegate.saveModels(toUpsert)
      }
      val updatedModels = repository.delegate.getModelsForConfig(configId)
      val chosenDefault = config.defaultModelId ?: updatedModels.firstOrNull { it.isDefault }?.modelId
      repository.delegate.saveConfig(
        config.copy(
          defaultModelId = chosenDefault,
          diagnostics =
            config.diagnostics.copy(
              lastLatencyMs = result.latencyMs,
              configuredModelCount = updatedModels.size,
              rateLimitRemainingRequests =
                result.rateLimitInfo?.remainingRequests
                  ?: config.diagnostics.rateLimitRemainingRequests,
              rateLimitRemainingTokens =
                result.rateLimitInfo?.remainingTokens ?: config.diagnostics.rateLimitRemainingTokens,
            ),
          updatedAtEpochMs = now,
        )
      )
      repository.delegate.touchProviderUpdatedAt(config.providerId, now)
    }

    return result.copy(message = ProviderValidation.sanitizeMessage(result.message, secret))
  }

  suspend fun resolveModelMetadata(configId: String, modelId: String): ProviderModel? {
    val models = repository.delegate.getModelsForConfig(configId)
    return models.firstOrNull { it.modelId == modelId }
  }

  suspend fun sendProjectChat(
    configId: String,
    modelId: String,
    systemPrompt: String,
    messages: List<ProviderChatMessage>,
    tools: List<ProviderToolSpec> = emptyList(),
    apiKeyId: String? = null,
  ): ProviderChatResult =
    streamProjectChat(
      configId = configId,
      modelId = modelId,
      systemPrompt = systemPrompt,
      messages = messages,
      tools = tools,
      preferStreaming = false,
      apiKeyId = apiKeyId,
    )

  suspend fun streamProjectChat(
    configId: String,
    modelId: String,
    systemPrompt: String,
    messages: List<ProviderChatMessage>,
    tools: List<ProviderToolSpec> = emptyList(),
    preferStreaming: Boolean = true,
    onTextDelta: suspend (String) -> Unit = {},
    onPhase: suspend (ProviderStreamPhase) -> Unit = {},
    apiKeyId: String? = null,
  ): ProviderChatResult {
    val config =
      repository.delegate.getConfigById(configId)
        ?: return ProviderChatResult(
          success = false,
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          errorMessage = "Selected provider configuration was not found.",
          modelUsed = modelId,
        )
    val provider =
      repository.delegate.getProviderById(config.providerId)
        ?: return ProviderChatResult(
          success = false,
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          errorCategory = ProviderErrorCategory.UNKNOWN,
          errorMessage = "Selected AI provider no longer exists.",
          modelUsed = modelId,
        )

    if (!provider.enabled || !config.enabled) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.DISABLED,
        errorCategory = ProviderErrorCategory.VALIDATION,
        errorMessage = "Selected provider or API configuration is disabled. Enable it in Providers first.",
        modelUsed = modelId,
      )
    }

    val keyEntry =
      if (!apiKeyId.isNullOrBlank()) {
        config.apiKeys.firstOrNull { it.id == apiKeyId }
      } else {
        ModelRoutingEngine.selectHealthyKeyForConfig(config, emptySet()).key
      }

    if (config.apiKeys.isNotEmpty() && keyEntry == null) {
      val resolution = ModelRoutingEngine.selectHealthyKeyForConfig(config, emptySet())
      val status =
        when {
          resolution.blockReason?.contains("rate-limited", ignoreCase = true) == true ->
            ProviderConnectionStatus.RATE_LIMITED
          resolution.blockReason?.contains("authentication", ignoreCase = true) == true ->
            ProviderConnectionStatus.AUTH_ERROR
          else -> ProviderConnectionStatus.DISABLED
        }
      val category =
        when (status) {
          ProviderConnectionStatus.RATE_LIMITED -> ProviderErrorCategory.RATE_LIMIT
          ProviderConnectionStatus.AUTH_ERROR -> ProviderErrorCategory.AUTHENTICATION
          else -> ProviderErrorCategory.VALIDATION
        }
      return ProviderChatResult(
        success = false,
        status = status,
        errorCategory = category,
        errorMessage = resolution.blockReason ?: "No enabled healthy API key is available.",
        modelUsed = modelId,
      )
    }

    val secret = credentialVault.readApiKey(keyEntry?.credentialId ?: config.credentialId)
    val adapter = adapterRegistry.adapterFor(config.adapterType)
    val useStream = preferStreaming && adapter.supportsStreaming
    val request =
      ProviderChatRequest(
        modelId = modelId,
        systemPrompt = systemPrompt,
        messages = messages,
        tools = tools,
        stream = useStream,
      )
    val rawResult =
      if (useStream) {
        adapter.streamChatCompletion(
          config = config,
          apiKey = secret,
          request = request,
          onTextDelta = onTextDelta,
          onPhase = onPhase,
        )
      } else {
        adapter.sendChatCompletion(config, secret, request)
      }
    val sanitizedError =
      rawResult.errorMessage?.let { ProviderValidation.sanitizeMessage(it, secret) }

    val now = System.currentTimeMillis()
    val rateLimitReset =
      when {
        rawResult.success -> null
        rawResult.status == ProviderConnectionStatus.RATE_LIMITED ->
          rawResult.rateLimitInfo?.resetEpochMs ?: (now + DEFAULT_RATE_LIMIT_COOLDOWN_MS)
        else -> keyEntry?.rateLimitResetEpochMs ?: config.diagnostics.rateLimitResetEpochMs
      }

    val updatedKeyEntry =
      keyEntry?.let { entry ->
        entry
          .copy(
            connectionStatus =
              if (rawResult.success) ProviderConnectionStatus.CONNECTED else rawResult.status,
            rateLimitResetEpochMs = rateLimitReset,
            rateLimitRemainingRequests =
              rawResult.rateLimitInfo?.remainingRequests ?: entry.rateLimitRemainingRequests,
            rateLimitRemainingTokens =
              rawResult.rateLimitInfo?.remainingTokens ?: entry.rateLimitRemainingTokens,
            lastSuccessEpochMs = if (rawResult.success) now else entry.lastSuccessEpochMs,
            lastFailureEpochMs = if (!rawResult.success) now else entry.lastFailureEpochMs,
            lastErrorCategory = if (rawResult.success) null else rawResult.errorCategory,
            lastErrorMessage = if (rawResult.success) null else sanitizedError,
            lastLatencyMs =
              if (rawResult.latencyMs > 0) rawResult.latencyMs else entry.lastLatencyMs,
            consecutiveFailures = if (rawResult.success) 0 else entry.consecutiveFailures + 1,
            updatedAtEpochMs = now,
          )
          .also { repository.delegate.saveApiKey(it) }
      }

    val remainingHealthyKeysAfterFailure =
      if (!rawResult.success && keyEntry != null && rawResult.errorCategory == ProviderErrorCategory.AUTHENTICATION) {
        config.enabledApiKeys.any {
          it.id != keyEntry.id && it.connectionStatus != ProviderConnectionStatus.AUTH_ERROR
        }
      } else false

    val nextDiagnostics =
      config.diagnostics.copy(
        lastSuccessfulTestEpochMs =
          if (rawResult.success) now else config.diagnostics.lastSuccessfulTestEpochMs,
        lastFailedTestEpochMs =
          if (!rawResult.success) now else config.diagnostics.lastFailedTestEpochMs,
        lastLatencyMs =
          if (rawResult.latencyMs > 0) rawResult.latencyMs else config.diagnostics.lastLatencyMs,
        lastErrorCategory = if (rawResult.success) null else rawResult.errorCategory,
        lastErrorMessage = if (rawResult.success) null else sanitizedError,
        rateLimitResetEpochMs =
          if (remainingHealthyKeysAfterFailure) config.diagnostics.rateLimitResetEpochMs else rateLimitReset,
        rateLimitRemainingRequests =
          rawResult.rateLimitInfo?.remainingRequests ?: config.diagnostics.rateLimitRemainingRequests,
        rateLimitRemainingTokens =
          rawResult.rateLimitInfo?.remainingTokens ?: config.diagnostics.rateLimitRemainingTokens,
        consecutiveFailures =
          if (rawResult.success) 0 else config.diagnostics.consecutiveFailures + 1,
      )
    val configStatus =
      when {
        rawResult.success -> ProviderConnectionStatus.CONNECTED
        remainingHealthyKeysAfterFailure -> config.connectionStatus
        else -> rawResult.status
      }
    repository.delegate.saveConfig(
      config.copy(
        connectionStatus = configStatus,
        apiKeys =
          if (updatedKeyEntry == null) config.apiKeys
          else config.apiKeys.map { if (it.id == updatedKeyEntry.id) updatedKeyEntry else it },
        diagnostics = nextDiagnostics,
        updatedAtEpochMs = now,
      )
    )
    repository.delegate.touchProviderUpdatedAt(provider.id, now)

    return rawResult.copy(errorMessage = sanitizedError)
  }

  private fun validateConfigDraft(draft: ApiConfigDraft): Result<ApiConfigDraft> {
    val label = ProviderValidation.validateConfigLabel(draft.label).getOrElse { return Result.failure(it) }
    val url =
      ProviderValidation.validateAndNormalizeBaseUrl(draft.baseUrl).getOrElse {
        return Result.failure(it)
      }
    val headers =
      ProviderValidation.validateCustomHeaders(draft.customHeaders).getOrElse {
        return Result.failure(it)
      }
    return Result.success(
      draft.copy(
        label = label,
        baseUrl = url,
        organizationId = draft.organizationId.trim(),
        projectId = draft.projectId.trim(),
        customHeaders = headers,
      )
    )
  }

  private fun deduplicateDraftModels(
    providerId: String,
    configId: String,
    inputs: List<DraftModelInput>,
    now: Long,
  ): List<ProviderModel> {
    val seen = linkedSetOf<String>()
    val out = mutableListOf<ProviderModel>()
    inputs.forEach { input ->
      val validId = ProviderValidation.validateModelId(input.modelId).getOrNull() ?: return@forEach
      if (seen.add(validId)) {
        out +=
          ProviderModel(
            id = UUID.randomUUID().toString(),
            providerId = providerId,
            configId = configId,
            modelId = validId,
            displayName = input.displayName.trim().ifEmpty { validId },
            origin = input.origin,
            capabilities = input.capabilities,
            isDefault = input.isDefault,
            contextWindowTokens = input.contextWindowTokens,
            enabled = true,
            priorityOrder = input.priorityOrder.coerceAtLeast(0),
            inputCostPer1MTokensUsd = input.inputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
            outputCostPer1MTokensUsd = input.outputCostPer1MTokensUsd?.takeIf { it >= 0.0 },
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
      }
    }
    if (out.isNotEmpty() && out.none { it.isDefault }) {
      out[0] = out[0].copy(isDefault = true)
    }
    return out
  }

  companion object {
    const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 30_000L
  }
}

class ProviderRepositoryWrapper(val delegate: com.example.data.storage.ProviderRepository)
