package com.example.data.storage

import com.example.data.local.ProviderDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.security.ProviderCredentialVault
import com.example.domain.model.AIProvider
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RoutingPolicyConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

interface ProviderRepository {
  val providers: Flow<List<AIProvider>>

  val routingPolicy: Flow<RoutingPolicyConfig>

  val requestHistory: Flow<List<AiRequestHistoryRecord>>

  suspend fun getProviderById(providerId: String): AIProvider?

  suspend fun saveProviderTree(
    provider: AIProvider,
    configs: List<ProviderApiConfig>,
    models: List<ProviderModel>,
  )

  suspend fun updateProviderMetadata(
    providerId: String,
    name: String,
    preset: ProviderPreset,
    enabled: Boolean,
    updatedAtEpochMs: Long,
  )

  suspend fun deleteProvider(providerId: String)

  suspend fun getConfigById(configId: String): ProviderApiConfig?

  suspend fun saveConfig(config: ProviderApiConfig)

  suspend fun deleteConfig(configId: String)

  suspend fun getApiKeysForConfig(configId: String): List<ProviderApiKeyEntry>

  suspend fun getApiKeyById(keyId: String): ProviderApiKeyEntry?

  suspend fun saveApiKey(entry: ProviderApiKeyEntry)

  suspend fun saveApiKeys(entries: List<ProviderApiKeyEntry>)

  suspend fun deleteApiKey(keyId: String)

  suspend fun getModelsForConfig(configId: String): List<ProviderModel>

  suspend fun getModelById(modelRecordId: String): ProviderModel?

  suspend fun saveModel(model: ProviderModel)

  suspend fun saveModels(models: List<ProviderModel>)

  suspend fun deleteModel(modelRecordId: String)

  suspend fun setDefaultModel(configId: String, modelId: String, updatedAtEpochMs: Long)

  suspend fun touchProviderUpdatedAt(providerId: String, updatedAtEpochMs: Long)

  suspend fun getRoutingPolicy(): RoutingPolicyConfig

  suspend fun saveRoutingPolicy(policy: RoutingPolicyConfig)

  suspend fun recordRequestHistory(record: AiRequestHistoryRecord)

  suspend fun clearRequestHistory(projectId: String? = null)
}

class RoomProviderRepository(
  private val providerDao: ProviderDao,
  private val credentialVault: ProviderCredentialVault,
) : ProviderRepository {

  override val providers: Flow<List<AIProvider>> =
    providerDao.observeProvidersWithRelations().map { list -> list.map { it.toDomain() } }

  override val routingPolicy: Flow<RoutingPolicyConfig> =
    providerDao
      .observeRoutingPolicy(RoutingPolicyConfig.DEFAULT_POLICY_ID)
      .map { entity -> entity?.toDomain() ?: RoutingPolicyConfig() }

  override val requestHistory: Flow<List<AiRequestHistoryRecord>> =
    providerDao.observeRequestHistory().map { list -> list.map { it.toDomain() } }

  override suspend fun getProviderById(providerId: String): AIProvider? =
    providerDao.getProviderWithRelations(providerId)?.toDomain()

  override suspend fun saveProviderTree(
    provider: AIProvider,
    configs: List<ProviderApiConfig>,
    models: List<ProviderModel>,
  ) {
    providerDao.insertProviderTree(
      provider = provider.toEntity(),
      configs = configs.map { it.toEntity() },
      models = models.map { it.toEntity() },
      apiKeys = configs.flatMap { it.apiKeys }.map { it.toEntity() },
    )
  }

  override suspend fun updateProviderMetadata(
    providerId: String,
    name: String,
    preset: ProviderPreset,
    enabled: Boolean,
    updatedAtEpochMs: Long,
  ) {
    val existing = providerDao.getProviderWithRelations(providerId)?.provider ?: return
    providerDao.updateProvider(
      existing.copy(
        name = name,
        preset = preset.name,
        enabled = enabled,
        updatedAtEpochMs = updatedAtEpochMs,
      )
    )
  }

  override suspend fun deleteProvider(providerId: String) {
    val configs = providerDao.getConfigsForProvider(providerId)
    val keys = providerDao.getApiKeysForProvider(providerId)
    providerDao.deleteProviderById(providerId)
    val credentialIds =
      (configs.map { it.credentialId } + keys.map { it.credentialId }).distinct()
    credentialIds.forEach { credentialVault.deleteApiKey(it) }
  }

  override suspend fun getConfigById(configId: String): ProviderApiConfig? {
    val entity = providerDao.getConfigById(configId) ?: return null
    val modelCount = providerDao.getModelsForConfig(configId).size
    val keys = providerDao.getApiKeysForConfig(configId).map { it.toDomain() }
    return entity.toDomain(modelCount, keys)
  }

  override suspend fun saveConfig(config: ProviderApiConfig) {
    providerDao.upsertConfig(config.toEntity())
    if (config.apiKeys.isNotEmpty()) {
      providerDao.upsertApiKeys(config.apiKeys.map { it.toEntity() })
    }
  }

  override suspend fun deleteConfig(configId: String) {
    val config = providerDao.getConfigById(configId)
    val keys = providerDao.getApiKeysForConfig(configId)
    providerDao.deleteModelsForConfig(configId)
    providerDao.deleteConfigById(configId)
    val credentialIds =
      buildSet {
        if (config != null) add(config.credentialId)
        keys.forEach { add(it.credentialId) }
      }
    credentialIds.forEach { credentialVault.deleteApiKey(it) }
  }

  override suspend fun getApiKeysForConfig(configId: String): List<ProviderApiKeyEntry> =
    providerDao.getApiKeysForConfig(configId).map { it.toDomain() }

  override suspend fun getApiKeyById(keyId: String): ProviderApiKeyEntry? =
    providerDao.getApiKeyById(keyId)?.toDomain()

  override suspend fun saveApiKey(entry: ProviderApiKeyEntry) {
    providerDao.upsertApiKey(entry.toEntity())
  }

  override suspend fun saveApiKeys(entries: List<ProviderApiKeyEntry>) {
    if (entries.isNotEmpty()) {
      providerDao.upsertApiKeys(entries.map { it.toEntity() })
    }
  }

  override suspend fun deleteApiKey(keyId: String) {
    val existing = providerDao.getApiKeyById(keyId)
    providerDao.deleteApiKeyById(keyId)
    if (existing != null) {
      credentialVault.deleteApiKey(existing.credentialId)
    }
  }

  override suspend fun getModelsForConfig(configId: String): List<ProviderModel> =
    providerDao.getModelsForConfig(configId).map { it.toDomain() }

  override suspend fun getModelById(modelRecordId: String): ProviderModel? =
    providerDao.getModelById(modelRecordId)?.toDomain()

  override suspend fun saveModel(model: ProviderModel) {
    providerDao.upsertModel(model.toEntity())
  }

  override suspend fun saveModels(models: List<ProviderModel>) {
    if (models.isNotEmpty()) {
      providerDao.upsertModels(models.map { it.toEntity() })
    }
  }

  override suspend fun deleteModel(modelRecordId: String) {
    providerDao.deleteModelById(modelRecordId)
  }

  override suspend fun setDefaultModel(
    configId: String,
    modelId: String,
    updatedAtEpochMs: Long,
  ) {
    providerDao.setDefaultModelTransaction(configId, modelId, updatedAtEpochMs)
  }

  override suspend fun touchProviderUpdatedAt(providerId: String, updatedAtEpochMs: Long) {
    val existing = providerDao.getProviderWithRelations(providerId)?.provider ?: return
    providerDao.updateProvider(existing.copy(updatedAtEpochMs = updatedAtEpochMs))
  }

  override suspend fun getRoutingPolicy(): RoutingPolicyConfig =
    providerDao.getRoutingPolicy(RoutingPolicyConfig.DEFAULT_POLICY_ID)?.toDomain()
      ?: RoutingPolicyConfig()

  override suspend fun saveRoutingPolicy(policy: RoutingPolicyConfig) {
    providerDao.upsertRoutingPolicy(policy.toEntity())
  }

  override suspend fun recordRequestHistory(record: AiRequestHistoryRecord) {
    providerDao.insertRequestHistory(record.toEntity())
  }

  override suspend fun clearRequestHistory(projectId: String?) {
    if (projectId.isNullOrBlank()) {
      providerDao.clearAllRequestHistory()
    } else {
      providerDao.clearRequestHistoryForProject(projectId)
    }
  }
}

class LocalProviderRepository : ProviderRepository {
  private val _providers = MutableStateFlow<List<AIProvider>>(emptyList())
  override val providers: Flow<List<AIProvider>> = _providers.asStateFlow()

  private val _routingPolicy = MutableStateFlow(RoutingPolicyConfig())
  override val routingPolicy: Flow<RoutingPolicyConfig> = _routingPolicy.asStateFlow()

  private val _requestHistory = MutableStateFlow<List<AiRequestHistoryRecord>>(emptyList())
  override val requestHistory: Flow<List<AiRequestHistoryRecord>> = _requestHistory.asStateFlow()

  override suspend fun getProviderById(providerId: String): AIProvider? =
    _providers.value.firstOrNull { it.id == providerId }

  override suspend fun saveProviderTree(
    provider: AIProvider,
    configs: List<ProviderApiConfig>,
    models: List<ProviderModel>,
  ) {
    val full = provider.copy(configs = configs, models = models)
    _providers.value =
      (_providers.value.filterNot { it.id == provider.id } + full)
        .sortedByDescending { it.updatedAtEpochMs }
  }

  override suspend fun updateProviderMetadata(
    providerId: String,
    name: String,
    preset: ProviderPreset,
    enabled: Boolean,
    updatedAtEpochMs: Long,
  ) {
    _providers.value =
      _providers.value.map {
        if (it.id == providerId)
          it.copy(name = name, preset = preset, enabled = enabled, updatedAtEpochMs = updatedAtEpochMs)
        else it
      }
  }

  override suspend fun deleteProvider(providerId: String) {
    _providers.value = _providers.value.filterNot { it.id == providerId }
  }

  override suspend fun getConfigById(configId: String): ProviderApiConfig? =
    _providers.value.flatMap { it.configs }.firstOrNull { it.id == configId }

  override suspend fun saveConfig(config: ProviderApiConfig) {
    _providers.value =
      _providers.value.map { provider ->
        if (provider.id != config.providerId) provider
        else {
          val updatedConfigs =
            provider.configs.filterNot { it.id == config.id } + config
          provider.copy(configs = updatedConfigs, updatedAtEpochMs = config.updatedAtEpochMs)
        }
      }
  }

  override suspend fun deleteConfig(configId: String) {
    _providers.value =
      _providers.value.map { provider ->
        provider.copy(
          configs = provider.configs.filterNot { it.id == configId },
          models = provider.models.filterNot { it.configId == configId },
        )
      }
  }

  override suspend fun getApiKeysForConfig(configId: String): List<ProviderApiKeyEntry> =
    getConfigById(configId)?.apiKeys.orEmpty().sortedBy { it.priority }

  override suspend fun getApiKeyById(keyId: String): ProviderApiKeyEntry? =
    _providers.value.flatMap { it.configs }.flatMap { it.apiKeys }.firstOrNull { it.id == keyId }

  override suspend fun saveApiKey(entry: ProviderApiKeyEntry) {
    saveApiKeys(listOf(entry))
  }

  override suspend fun saveApiKeys(entries: List<ProviderApiKeyEntry>) {
    if (entries.isEmpty()) return
    val grouped = entries.groupBy { it.configId }
    _providers.value =
      _providers.value.map { provider ->
        provider.copy(
          configs =
            provider.configs.map { config ->
              val incoming = grouped[config.id].orEmpty()
              if (incoming.isEmpty()) config
              else {
                val incomingIds = incoming.map { it.id }.toSet()
                val merged =
                  (config.apiKeys.filterNot { it.id in incomingIds } + incoming).sortedBy { it.priority }
                config.copy(apiKeys = merged)
              }
            }
        )
      }
  }

  override suspend fun deleteApiKey(keyId: String) {
    _providers.value =
      _providers.value.map { provider ->
        provider.copy(
          configs =
            provider.configs.map { config ->
              config.copy(apiKeys = config.apiKeys.filterNot { it.id == keyId })
            }
        )
      }
  }

  override suspend fun getModelsForConfig(configId: String): List<ProviderModel> =
    _providers.value.flatMap { it.models }.filter { it.configId == configId }

  override suspend fun getModelById(modelRecordId: String): ProviderModel? =
    _providers.value.flatMap { it.models }.firstOrNull { it.id == modelRecordId }

  override suspend fun saveModel(model: ProviderModel) {
    saveModels(listOf(model))
  }

  override suspend fun saveModels(models: List<ProviderModel>) {
    if (models.isEmpty()) return
    val grouped = models.groupBy { it.providerId }
    _providers.value =
      _providers.value.map { provider ->
        val incoming = grouped[provider.id].orEmpty()
        if (incoming.isEmpty()) provider
        else {
          val incomingIds = incoming.map { it.id }.toSet()
          provider.copy(models = provider.models.filterNot { it.id in incomingIds } + incoming)
        }
      }
  }

  override suspend fun deleteModel(modelRecordId: String) {
    _providers.value =
      _providers.value.map { provider ->
        provider.copy(models = provider.models.filterNot { it.id == modelRecordId })
      }
  }

  override suspend fun setDefaultModel(configId: String, modelId: String, updatedAtEpochMs: Long) {
    _providers.value =
      _providers.value.map { provider ->
        provider.copy(
          configs =
            provider.configs.map {
              if (it.id == configId) it.copy(defaultModelId = modelId, updatedAtEpochMs = updatedAtEpochMs)
              else it
            },
          models =
            provider.models.map {
              if (it.configId == configId) it.copy(isDefault = it.modelId == modelId, updatedAtEpochMs = updatedAtEpochMs)
              else it
            },
        )
      }
  }

  override suspend fun touchProviderUpdatedAt(providerId: String, updatedAtEpochMs: Long) {
    _providers.value =
      _providers.value.map {
        if (it.id == providerId) it.copy(updatedAtEpochMs = updatedAtEpochMs) else it
      }
  }

  override suspend fun getRoutingPolicy(): RoutingPolicyConfig = _routingPolicy.value

  override suspend fun saveRoutingPolicy(policy: RoutingPolicyConfig) {
    _routingPolicy.value = policy
  }

  override suspend fun recordRequestHistory(record: AiRequestHistoryRecord) {
    _requestHistory.value = (listOf(record) + _requestHistory.value).take(250)
  }

  override suspend fun clearRequestHistory(projectId: String?) {
    _requestHistory.value =
      if (projectId.isNullOrBlank()) emptyList()
      else _requestHistory.value.filterNot { it.projectId == projectId }
  }
}
