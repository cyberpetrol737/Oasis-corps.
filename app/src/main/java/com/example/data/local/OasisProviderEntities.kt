package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.example.data.providers.ProviderValidation
import com.example.domain.model.AIProvider
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelOrigin
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.PriorityModelEntry
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderDiagnostics
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkspaceTaskType
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "ai_providers")
data class AIProviderEntity(
  @PrimaryKey val id: String,
  val name: String,
  val preset: String,
  val enabled: Boolean,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "provider_api_configs",
  foreignKeys =
    [
      ForeignKey(
        entity = AIProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index(value = ["providerId"])],
)
data class ProviderApiConfigEntity(
  @PrimaryKey val id: String,
  val providerId: String,
  val label: String,
  val baseUrl: String,
  val adapterType: String,
  val credentialId: String,
  val hasApiKey: Boolean,
  val maskedApiKey: String?,
  val organizationId: String?,
  val projectId: String?,
  val customHeadersJson: String,
  val enabled: Boolean,
  val defaultModelId: String?,
  val connectionStatus: String,
  val lastSuccessfulTestEpochMs: Long?,
  val lastFailedTestEpochMs: Long?,
  val lastErrorCategory: String?,
  val lastErrorMessage: String?,
  val lastLatencyMs: Long?,
  val rateLimitResetEpochMs: Long? = null,
  val rateLimitRemainingRequests: Int? = null,
  val rateLimitRemainingTokens: Int? = null,
  @ColumnInfo(defaultValue = "0") val consecutiveFailures: Int = 0,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "provider_api_keys",
  foreignKeys =
    [
      ForeignKey(
        entity = AIProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE,
      ),
      ForeignKey(
        entity = ProviderApiConfigEntity::class,
        parentColumns = ["id"],
        childColumns = ["configId"],
        onDelete = ForeignKey.CASCADE,
      ),
    ],
  indices = [Index(value = ["providerId"]), Index(value = ["configId"])],
)
data class ProviderApiKeyEntity(
  @PrimaryKey val id: String,
  val providerId: String,
  val configId: String,
  val label: String,
  val credentialId: String,
  val hasSecret: Boolean,
  val maskedKey: String?,
  val enabled: Boolean,
  val priority: Int,
  val connectionStatus: String,
  val rateLimitResetEpochMs: Long?,
  val rateLimitRemainingRequests: Int?,
  val rateLimitRemainingTokens: Int?,
  val lastSuccessEpochMs: Long?,
  val lastFailureEpochMs: Long?,
  val lastErrorCategory: String?,
  val lastErrorMessage: String?,
  val lastLatencyMs: Long?,
  val consecutiveFailures: Int,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "provider_models",
  foreignKeys =
    [
      ForeignKey(
        entity = AIProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices =
    [
      Index(value = ["providerId"]),
      Index(value = ["configId"]),
      Index(value = ["configId", "modelId"], unique = true),
    ],
)
data class ProviderModelEntity(
  @PrimaryKey val id: String,
  val providerId: String,
  val configId: String,
  val modelId: String,
  val displayName: String,
  val origin: String,
  val capabilitiesCsv: String,
  val isDefault: Boolean,
  val contextWindowTokens: Int?,
  @ColumnInfo(defaultValue = "1") val enabled: Boolean = true,
  @ColumnInfo(defaultValue = "0") val priorityOrder: Int = 0,
  val inputCostPer1MTokensUsd: Double? = null,
  val outputCostPer1MTokensUsd: Double? = null,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(tableName = "routing_policy_config")
data class RoutingPolicyConfigEntity(
  @PrimaryKey val id: String,
  val routingMode: String,
  val preferredConfigId: String?,
  val preferredModelId: String?,
  val priorityOrderJson: String,
  val allowFailoverInAutomaticModes: Boolean,
  val allowManualModeFailover: Boolean,
  val allowKeyFailover: Boolean,
  val maxFailoverAttempts: Int,
  val tokenWarningThreshold: Long?,
  val estimatedSpendWarningUsd: Double?,
  val taskPreferredCapabilitiesJson: String,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "ai_request_history",
  indices =
    [
      Index(value = ["createdAtEpochMs"]),
      Index(value = ["projectId", "createdAtEpochMs"]),
      Index(value = ["providerId", "createdAtEpochMs"]),
    ],
)
data class AiRequestHistoryEntity(
  @PrimaryKey val id: String,
  val projectId: String?,
  val projectName: String?,
  val conversationId: String?,
  val providerId: String,
  val providerName: String,
  val configId: String,
  val configLabel: String,
  val modelId: String,
  val apiKeyId: String?,
  val apiKeyLabel: String?,
  val routingMode: String,
  val taskType: String,
  val selectionReason: String,
  val fallbackOccurred: Boolean,
  val fallbackSummary: String?,
  val status: String,
  val errorCategory: String?,
  val errorMessage: String?,
  val durationMs: Long,
  val inputTokens: Int?,
  val outputTokens: Int?,
  val totalTokens: Int?,
  val cachedTokens: Int?,
  val usageSource: String,
  val estimatedCostUsd: Double?,
  val costSource: String,
  val createdAtEpochMs: Long,
)

data class AIProviderWithRelations(
  @Embedded val provider: AIProviderEntity,
  @Relation(parentColumn = "id", entityColumn = "providerId")
  val configs: List<ProviderApiConfigEntity>,
  @Relation(parentColumn = "id", entityColumn = "providerId")
  val models: List<ProviderModelEntity>,
  @Relation(parentColumn = "id", entityColumn = "providerId")
  val apiKeys: List<ProviderApiKeyEntity> = emptyList(),
)

fun ProviderModelEntity.toDomain(): ProviderModel {
  val resolvedOrigin =
    runCatching { ModelOrigin.valueOf(origin) }.getOrDefault(ModelOrigin.MANUAL)
  val resolvedCapabilities =
    capabilitiesCsv
      .split(',')
      .mapNotNull { token ->
        val trimmed = token.trim()
        if (trimmed.isEmpty()) null
        else runCatching { ModelCapability.valueOf(trimmed) }.getOrNull()
      }
  return ProviderModel(
    id = id,
    providerId = providerId,
    configId = configId,
    modelId = modelId,
    displayName = displayName,
    origin = resolvedOrigin,
    capabilities = resolvedCapabilities,
    isDefault = isDefault,
    contextWindowTokens = contextWindowTokens,
    enabled = enabled,
    priorityOrder = priorityOrder,
    inputCostPer1MTokensUsd = inputCostPer1MTokensUsd,
    outputCostPer1MTokensUsd = outputCostPer1MTokensUsd,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun ProviderModel.toEntity(): ProviderModelEntity =
  ProviderModelEntity(
    id = id,
    providerId = providerId,
    configId = configId,
    modelId = modelId,
    displayName = displayName,
    origin = origin.name,
    capabilitiesCsv = capabilities.joinToString(",") { it.name },
    isDefault = isDefault,
    contextWindowTokens = contextWindowTokens,
    enabled = enabled,
    priorityOrder = priorityOrder,
    inputCostPer1MTokensUsd = inputCostPer1MTokensUsd,
    outputCostPer1MTokensUsd = outputCostPer1MTokensUsd,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProviderApiKeyEntity.toDomain(): ProviderApiKeyEntry =
  ProviderApiKeyEntry(
    id = id,
    providerId = providerId,
    configId = configId,
    label = label,
    credentialId = credentialId,
    hasSecret = hasSecret,
    maskedKey = maskedKey,
    enabled = enabled,
    priority = priority,
    connectionStatus =
      runCatching { ProviderConnectionStatus.valueOf(connectionStatus) }
        .getOrDefault(ProviderConnectionStatus.NOT_TESTED),
    rateLimitResetEpochMs = rateLimitResetEpochMs,
    rateLimitRemainingRequests = rateLimitRemainingRequests,
    rateLimitRemainingTokens = rateLimitRemainingTokens,
    lastSuccessEpochMs = lastSuccessEpochMs,
    lastFailureEpochMs = lastFailureEpochMs,
    lastErrorCategory =
      lastErrorCategory?.let { raw -> runCatching { ProviderErrorCategory.valueOf(raw) }.getOrNull() },
    lastErrorMessage = lastErrorMessage,
    lastLatencyMs = lastLatencyMs,
    consecutiveFailures = consecutiveFailures,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProviderApiKeyEntry.toEntity(): ProviderApiKeyEntity =
  ProviderApiKeyEntity(
    id = id,
    providerId = providerId,
    configId = configId,
    label = label,
    credentialId = credentialId,
    hasSecret = hasSecret,
    maskedKey = maskedKey,
    enabled = enabled,
    priority = priority,
    connectionStatus = connectionStatus.name,
    rateLimitResetEpochMs = rateLimitResetEpochMs,
    rateLimitRemainingRequests = rateLimitRemainingRequests,
    rateLimitRemainingTokens = rateLimitRemainingTokens,
    lastSuccessEpochMs = lastSuccessEpochMs,
    lastFailureEpochMs = lastFailureEpochMs,
    lastErrorCategory = lastErrorCategory?.name,
    lastErrorMessage = lastErrorMessage,
    lastLatencyMs = lastLatencyMs,
    consecutiveFailures = consecutiveFailures,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProviderApiConfigEntity.toDomain(
  modelCountForConfig: Int,
  apiKeysForConfig: List<ProviderApiKeyEntry> = emptyList(),
): ProviderApiConfig {
  val resolvedAdapter =
    runCatching { ProviderAdapterType.valueOf(adapterType) }
      .getOrDefault(ProviderAdapterType.OPENAI_CHAT_COMPLETIONS)
  val resolvedStatus =
    runCatching { ProviderConnectionStatus.valueOf(connectionStatus) }
      .getOrDefault(ProviderConnectionStatus.NOT_TESTED)
  val resolvedErrorCategory =
    lastErrorCategory?.let { raw ->
      runCatching { ProviderErrorCategory.valueOf(raw) }.getOrNull()
    }
  return ProviderApiConfig(
    id = id,
    providerId = providerId,
    label = label,
    baseUrl = baseUrl,
    adapterType = resolvedAdapter,
    credentialId = credentialId,
    hasApiKey = hasApiKey,
    maskedApiKey = maskedApiKey,
    apiKeys = apiKeysForConfig.sortedBy { it.priority },
    organizationId = organizationId,
    projectId = projectId,
    customHeaders = ProviderValidation.deserializeCustomHeaders(customHeadersJson),
    enabled = enabled,
    defaultModelId = defaultModelId,
    connectionStatus = resolvedStatus,
    diagnostics =
      ProviderDiagnostics(
        lastSuccessfulTestEpochMs = lastSuccessfulTestEpochMs,
        lastFailedTestEpochMs = lastFailedTestEpochMs,
        lastErrorCategory = resolvedErrorCategory,
        lastErrorMessage = lastErrorMessage,
        lastLatencyMs = lastLatencyMs,
        selectedAdapter = resolvedAdapter,
        configuredModelCount = modelCountForConfig,
        rateLimitResetEpochMs = rateLimitResetEpochMs,
        rateLimitRemainingRequests = rateLimitRemainingRequests,
        rateLimitRemainingTokens = rateLimitRemainingTokens,
        consecutiveFailures = consecutiveFailures,
      ),
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun ProviderApiConfig.toEntity(): ProviderApiConfigEntity =
  ProviderApiConfigEntity(
    id = id,
    providerId = providerId,
    label = label,
    baseUrl = baseUrl,
    adapterType = adapterType.name,
    credentialId = credentialId,
    hasApiKey = hasApiKey,
    maskedApiKey = maskedApiKey,
    organizationId = organizationId,
    projectId = projectId,
    customHeadersJson = ProviderValidation.serializeCustomHeaders(customHeaders),
    enabled = enabled,
    defaultModelId = defaultModelId,
    connectionStatus = connectionStatus.name,
    lastSuccessfulTestEpochMs = diagnostics.lastSuccessfulTestEpochMs,
    lastFailedTestEpochMs = diagnostics.lastFailedTestEpochMs,
    lastErrorCategory = diagnostics.lastErrorCategory?.name,
    lastErrorMessage = diagnostics.lastErrorMessage,
    lastLatencyMs = diagnostics.lastLatencyMs,
    rateLimitResetEpochMs = diagnostics.rateLimitResetEpochMs,
    rateLimitRemainingRequests = diagnostics.rateLimitRemainingRequests,
    rateLimitRemainingTokens = diagnostics.rateLimitRemainingTokens,
    consecutiveFailures = diagnostics.consecutiveFailures,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun AIProviderWithRelations.toDomain(): AIProvider {
  val resolvedPreset =
    runCatching { ProviderPreset.valueOf(provider.preset) }
      .getOrDefault(ProviderPreset.CUSTOM_GATEWAY)
  val domainModels =
    models
      .map { it.toDomain() }
      .sortedWith(
        compareByDescending<ProviderModel> { it.isDefault }
          .thenBy { it.priorityOrder }
          .thenBy { it.displayName.lowercase() }
      )
  val keysByConfig =
    apiKeys.map { it.toDomain() }.sortedBy { it.priority }.groupBy { it.configId }
  val countsByConfig = domainModels.groupingBy { it.configId }.eachCount()
  val domainConfigs =
    configs
      .map { cfg -> cfg.toDomain(countsByConfig[cfg.id] ?: 0, keysByConfig[cfg.id].orEmpty()) }
      .sortedBy { it.createdAtEpochMs }

  return AIProvider(
    id = provider.id,
    name = provider.name,
    preset = resolvedPreset,
    enabled = provider.enabled,
    configs = domainConfigs,
    models = domainModels,
    createdAtEpochMs = provider.createdAtEpochMs,
    updatedAtEpochMs = provider.updatedAtEpochMs,
  )
}

fun AIProvider.toEntity(): AIProviderEntity =
  AIProviderEntity(
    id = id,
    name = name,
    preset = preset.name,
    enabled = enabled,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun RoutingPolicyConfigEntity.toDomain(): RoutingPolicyConfig {
  val parsedPriority =
    runCatching {
      val arr = JSONArray(priorityOrderJson)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val cfgId = obj.optString("configId").trim()
          val mId = obj.optString("modelId").trim()
          if (cfgId.isNotEmpty() && mId.isNotEmpty()) {
            add(
              PriorityModelEntry(
                configId = cfgId,
                modelId = mId,
                providerId = obj.optString("providerId").trim(),
                displayLabel = obj.optString("displayLabel").trim().ifEmpty { mId },
              )
            )
          }
        }
      }
    }.getOrDefault(emptyList())

  val parsedTaskCaps =
    runCatching {
      val obj = JSONObject(taskPreferredCapabilitiesJson)
      val out = linkedMapOf<WorkspaceTaskType, List<ModelCapability>>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val task = runCatching { WorkspaceTaskType.valueOf(k) }.getOrNull() ?: continue
        val arr = obj.optJSONArray(k) ?: continue
        val caps =
          buildList {
            for (i in 0 until arr.length()) {
              runCatching { ModelCapability.valueOf(arr.optString(i)) }.getOrNull()?.let { add(it) }
            }
          }
        out[task] = caps
      }
      if (out.isEmpty()) RoutingPolicyConfig.defaultTaskCapabilities() else out
    }.getOrDefault(RoutingPolicyConfig.defaultTaskCapabilities())

  return RoutingPolicyConfig(
    id = id,
    routingMode =
      runCatching { ModelRoutingMode.valueOf(routingMode) }.getOrDefault(ModelRoutingMode.MANUAL),
    preferredConfigId = preferredConfigId,
    preferredModelId = preferredModelId,
    priorityOrder = parsedPriority,
    allowFailoverInAutomaticModes = allowFailoverInAutomaticModes,
    allowManualModeFailover = allowManualModeFailover,
    allowKeyFailover = allowKeyFailover,
    maxFailoverAttempts = maxFailoverAttempts.coerceIn(1, 6),
    tokenWarningThreshold = tokenWarningThreshold,
    estimatedSpendWarningUsd = estimatedSpendWarningUsd,
    taskPreferredCapabilities = parsedTaskCaps,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun RoutingPolicyConfig.toEntity(): RoutingPolicyConfigEntity {
  val priorityArr = JSONArray()
  priorityOrder.forEach { entry ->
    priorityArr.put(
      JSONObject()
        .put("configId", entry.configId)
        .put("modelId", entry.modelId)
        .put("providerId", entry.providerId)
        .put("displayLabel", entry.displayLabel)
    )
  }
  val taskCapsObj = JSONObject()
  taskPreferredCapabilities.forEach { (task, caps) ->
    val arr = JSONArray()
    caps.forEach { arr.put(it.name) }
    taskCapsObj.put(task.name, arr)
  }
  return RoutingPolicyConfigEntity(
    id = id,
    routingMode = routingMode.name,
    preferredConfigId = preferredConfigId,
    preferredModelId = preferredModelId,
    priorityOrderJson = priorityArr.toString(),
    allowFailoverInAutomaticModes = allowFailoverInAutomaticModes,
    allowManualModeFailover = allowManualModeFailover,
    allowKeyFailover = allowKeyFailover,
    maxFailoverAttempts = maxFailoverAttempts,
    tokenWarningThreshold = tokenWarningThreshold,
    estimatedSpendWarningUsd = estimatedSpendWarningUsd,
    taskPreferredCapabilitiesJson = taskCapsObj.toString(),
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun AiRequestHistoryEntity.toDomain(): AiRequestHistoryRecord =
  AiRequestHistoryRecord(
    id = id,
    projectId = projectId,
    projectName = projectName,
    conversationId = conversationId,
    providerId = providerId,
    providerName = providerName,
    configId = configId,
    configLabel = configLabel,
    modelId = modelId,
    apiKeyId = apiKeyId,
    apiKeyLabel = apiKeyLabel,
    routingMode =
      runCatching { ModelRoutingMode.valueOf(routingMode) }.getOrDefault(ModelRoutingMode.MANUAL),
    taskType =
      runCatching { WorkspaceTaskType.valueOf(taskType) }.getOrDefault(WorkspaceTaskType.GENERAL_CHAT),
    selectionReason = selectionReason,
    fallbackOccurred = fallbackOccurred,
    fallbackSummary = fallbackSummary,
    status =
      runCatching { RequestExecutionStatus.valueOf(status) }
        .getOrDefault(RequestExecutionStatus.SUCCEEDED),
    errorCategory =
      errorCategory?.let { raw -> runCatching { ProviderErrorCategory.valueOf(raw) }.getOrNull() },
    errorMessage = errorMessage,
    durationMs = durationMs,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    totalTokens = totalTokens,
    cachedTokens = cachedTokens,
    usageSource =
      runCatching { UsageSource.valueOf(usageSource) }.getOrDefault(UsageSource.UNAVAILABLE),
    estimatedCostUsd = estimatedCostUsd,
    costSource =
      runCatching { CostEstimationSource.valueOf(costSource) }
        .getOrDefault(CostEstimationSource.UNAVAILABLE),
    createdAtEpochMs = createdAtEpochMs,
  )

fun AiRequestHistoryRecord.toEntity(): AiRequestHistoryEntity =
  AiRequestHistoryEntity(
    id = id,
    projectId = projectId,
    projectName = projectName,
    conversationId = conversationId,
    providerId = providerId,
    providerName = providerName,
    configId = configId,
    configLabel = configLabel,
    modelId = modelId,
    apiKeyId = apiKeyId,
    apiKeyLabel = apiKeyLabel,
    routingMode = routingMode.name,
    taskType = taskType.name,
    selectionReason = selectionReason,
    fallbackOccurred = fallbackOccurred,
    fallbackSummary = fallbackSummary,
    status = status.name,
    errorCategory = errorCategory?.name,
    errorMessage = errorMessage,
    durationMs = durationMs,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    totalTokens = totalTokens,
    cachedTokens = cachedTokens,
    usageSource = usageSource.name,
    estimatedCostUsd = estimatedCostUsd,
    costSource = costSource.name,
    createdAtEpochMs = createdAtEpochMs,
  )
