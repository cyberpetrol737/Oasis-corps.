package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
  @Transaction
  @Query("SELECT * FROM ai_providers ORDER BY updatedAtEpochMs DESC")
  fun observeProvidersWithRelations(): Flow<List<AIProviderWithRelations>>

  @Transaction
  @Query("SELECT * FROM ai_providers WHERE id = :providerId LIMIT 1")
  suspend fun getProviderWithRelations(providerId: String): AIProviderWithRelations?

  @Query("SELECT * FROM provider_api_configs WHERE id = :configId LIMIT 1")
  suspend fun getConfigById(configId: String): ProviderApiConfigEntity?

  @Query("SELECT * FROM provider_api_configs WHERE providerId = :providerId ORDER BY createdAtEpochMs ASC")
  suspend fun getConfigsForProvider(providerId: String): List<ProviderApiConfigEntity>

  @Query("SELECT * FROM provider_api_keys WHERE configId = :configId ORDER BY priority ASC, createdAtEpochMs ASC")
  suspend fun getApiKeysForConfig(configId: String): List<ProviderApiKeyEntity>

  @Query("SELECT * FROM provider_api_keys WHERE providerId = :providerId ORDER BY priority ASC, createdAtEpochMs ASC")
  suspend fun getApiKeysForProvider(providerId: String): List<ProviderApiKeyEntity>

  @Query("SELECT * FROM provider_api_keys WHERE id = :keyId LIMIT 1")
  suspend fun getApiKeyById(keyId: String): ProviderApiKeyEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertApiKey(entity: ProviderApiKeyEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertApiKeys(entities: List<ProviderApiKeyEntity>)

  @Query("DELETE FROM provider_api_keys WHERE id = :keyId")
  suspend fun deleteApiKeyById(keyId: String)

  @Query("SELECT * FROM provider_models WHERE configId = :configId ORDER BY isDefault DESC, priorityOrder ASC, displayName ASC")
  suspend fun getModelsForConfig(configId: String): List<ProviderModelEntity>

  @Query("SELECT * FROM provider_models WHERE id = :modelRecordId LIMIT 1")
  suspend fun getModelById(modelRecordId: String): ProviderModelEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertProvider(entity: AIProviderEntity)

  @Update
  suspend fun updateProvider(entity: AIProviderEntity)

  @Query("DELETE FROM ai_providers WHERE id = :providerId")
  suspend fun deleteProviderById(providerId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConfig(entity: ProviderApiConfigEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConfigs(entities: List<ProviderApiConfigEntity>)

  @Query("DELETE FROM provider_api_configs WHERE id = :configId")
  suspend fun deleteConfigById(configId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertModel(entity: ProviderModelEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertModels(entities: List<ProviderModelEntity>)

  @Query("DELETE FROM provider_models WHERE id = :modelRecordId")
  suspend fun deleteModelById(modelRecordId: String)

  @Query("DELETE FROM provider_models WHERE configId = :configId")
  suspend fun deleteModelsForConfig(configId: String)

  @Query("UPDATE provider_models SET isDefault = 0, updatedAtEpochMs = :updatedAt WHERE configId = :configId")
  suspend fun clearDefaultModelForConfig(configId: String, updatedAt: Long)

  @Query(
    "UPDATE provider_models SET isDefault = 1, updatedAtEpochMs = :updatedAt WHERE configId = :configId AND modelId = :modelId"
  )
  suspend fun markDefaultModelForConfig(configId: String, modelId: String, updatedAt: Long)

  @Query(
    "UPDATE provider_api_configs SET defaultModelId = :modelId, updatedAtEpochMs = :updatedAt WHERE id = :configId"
  )
  suspend fun updateConfigDefaultModelId(configId: String, modelId: String?, updatedAt: Long)

  @Query("SELECT * FROM routing_policy_config WHERE id = :policyId LIMIT 1")
  fun observeRoutingPolicy(policyId: String): Flow<RoutingPolicyConfigEntity?>

  @Query("SELECT * FROM routing_policy_config WHERE id = :policyId LIMIT 1")
  suspend fun getRoutingPolicy(policyId: String): RoutingPolicyConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRoutingPolicy(entity: RoutingPolicyConfigEntity)

  @Query("SELECT * FROM ai_request_history ORDER BY createdAtEpochMs DESC LIMIT :limit")
  fun observeRequestHistory(limit: Int = 250): Flow<List<AiRequestHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertRequestHistory(entity: AiRequestHistoryEntity)

  @Query("DELETE FROM ai_request_history")
  suspend fun clearAllRequestHistory()

  @Query("DELETE FROM ai_request_history WHERE projectId = :projectId")
  suspend fun clearRequestHistoryForProject(projectId: String)

  @Transaction
  suspend fun insertProviderTree(
    provider: AIProviderEntity,
    configs: List<ProviderApiConfigEntity>,
    models: List<ProviderModelEntity>,
    apiKeys: List<ProviderApiKeyEntity> = emptyList(),
  ) {
    upsertProvider(provider)
    if (configs.isNotEmpty()) upsertConfigs(configs)
    if (apiKeys.isNotEmpty()) upsertApiKeys(apiKeys)
    if (models.isNotEmpty()) upsertModels(models)
  }

  @Transaction
  suspend fun setDefaultModelTransaction(configId: String, modelId: String, updatedAt: Long) {
    clearDefaultModelForConfig(configId, updatedAt)
    markDefaultModelForConfig(configId, modelId, updatedAt)
    updateConfigDefaultModelId(configId, modelId, updatedAt)
  }
}
