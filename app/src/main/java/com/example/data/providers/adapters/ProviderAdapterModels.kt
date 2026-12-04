package com.example.data.providers.adapters

import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderUsageMetadata

data class RateLimitHeaderInfo(
  val retryAfterSeconds: Long? = null,
  val retryAfterEpochMs: Long? = null,
  val remainingRequests: Int? = null,
  val remainingTokens: Int? = null,
  val resetEpochMs: Long? = null,
)

data class ProviderTestResult(
  val status: ProviderConnectionStatus,
  val errorCategory: ProviderErrorCategory?,
  val message: String,
  val latencyMs: Long,
  val testedModelId: String? = null,
  val streamingSupported: Boolean = false,
  val rateLimitInfo: RateLimitHeaderInfo? = null,
) {
  val isSuccess: Boolean
    get() = status == ProviderConnectionStatus.CONNECTED
}

data class DiscoveredModelInfo(
  val modelId: String,
  val displayName: String,
  val capabilities: List<ModelCapability> = emptyList(),
  val contextWindowTokens: Int? = null,
)

data class ProviderDiscoveryResult(
  val success: Boolean,
  val models: List<DiscoveredModelInfo> = emptyList(),
  val status: ProviderConnectionStatus,
  val errorCategory: ProviderErrorCategory? = null,
  val message: String,
  val latencyMs: Long = 0L,
  val rateLimitInfo: RateLimitHeaderInfo? = null,
)

data class ProviderToolSpec(
  val name: String,
  val description: String,
  val parametersJsonSchema: String,
)

data class ProviderToolCallRequest(
  val id: String,
  val name: String,
  val argumentsJson: String,
)

data class ProviderChatMessage(
  val role: String,
  val content: String = "",
  val toolCalls: List<ProviderToolCallRequest> = emptyList(),
  val toolCallId: String? = null,
  val toolName: String? = null,
)

enum class ProviderStreamPhase {
  THINKING,
  RESPONDING,
  TOOL_CALLING,
}

data class ProviderChatRequest(
  val modelId: String,
  val systemPrompt: String,
  val messages: List<ProviderChatMessage>,
  val tools: List<ProviderToolSpec> = emptyList(),
  val stream: Boolean = false,
  val temperature: Double = 0.2,
  val maxTokens: Int = 4096,
)

data class ProviderChatResult(
  val success: Boolean,
  val replyText: String = "",
  val toolCalls: List<ProviderToolCallRequest> = emptyList(),
  val finishReason: String? = null,
  val streamingUsed: Boolean = false,
  val unsupportedToolCalling: Boolean = false,
  val unsupportedStreaming: Boolean = false,
  val status: ProviderConnectionStatus,
  val errorCategory: ProviderErrorCategory? = null,
  val errorMessage: String? = null,
  val latencyMs: Long = 0L,
  val modelUsed: String = "",
  val usage: ProviderUsageMetadata? = null,
  val rateLimitInfo: RateLimitHeaderInfo? = null,
)

interface ProviderApiAdapter {
  val adapterType: ProviderAdapterType
  val supportsStreaming: Boolean
  val supportsNativeToolCalling: Boolean
    get() = adapterType.supportsNativeToolCalling

  suspend fun testConnection(
    config: ProviderApiConfig,
    apiKey: String?,
    modelId: String?,
  ): ProviderTestResult

  suspend fun discoverModels(
    config: ProviderApiConfig,
    apiKey: String?,
  ): ProviderDiscoveryResult

  suspend fun sendChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
  ): ProviderChatResult

  suspend fun streamChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
    onTextDelta: suspend (String) -> Unit,
    onPhase: suspend (ProviderStreamPhase) -> Unit = {},
  ): ProviderChatResult = sendChatCompletion(config, apiKey, request.copy(stream = false))
}
