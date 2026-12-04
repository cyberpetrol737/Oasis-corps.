package com.example.data.providers.adapters

import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory

class UnsupportedProtocolAdapter : ProviderApiAdapter {
  override val adapterType: ProviderAdapterType = ProviderAdapterType.UNSUPPORTED_CUSTOM
  override val supportsStreaming: Boolean = false
  override val supportsNativeToolCalling: Boolean = false

  override suspend fun testConnection(
    config: ProviderApiConfig,
    apiKey: String?,
    modelId: String?,
  ): ProviderTestResult =
    ProviderTestResult(
      status = ProviderConnectionStatus.UNSUPPORTED_PROTOCOL,
      errorCategory = ProviderErrorCategory.UNSUPPORTED_PROTOCOL,
      message =
        "Unsupported protocol: select OpenAI Chat Completions, Anthropic Messages, or Google Gemini REST to test this configuration.",
      latencyMs = 0L,
      testedModelId = modelId,
      streamingSupported = false,
    )

  override suspend fun discoverModels(
    config: ProviderApiConfig,
    apiKey: String?,
  ): ProviderDiscoveryResult =
    ProviderDiscoveryResult(
      success = false,
      status = ProviderConnectionStatus.UNSUPPORTED_PROTOCOL,
      errorCategory = ProviderErrorCategory.UNSUPPORTED_PROTOCOL,
      message =
        "Model discovery is unavailable because this configuration uses an unsupported custom protocol.",
      latencyMs = 0L,
    )

  override suspend fun sendChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
  ): ProviderChatResult =
    ProviderChatResult(
      success = false,
      status = ProviderConnectionStatus.UNSUPPORTED_PROTOCOL,
      errorCategory = ProviderErrorCategory.UNSUPPORTED_PROTOCOL,
      errorMessage =
        "Selected provider uses an unsupported protocol. Choose OpenAI Chat Completions, Anthropic Messages, or Google Gemini REST.",
      unsupportedToolCalling = true,
      unsupportedStreaming = true,
      latencyMs = 0L,
      modelUsed = request.modelId,
    )

  override suspend fun streamChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
    onTextDelta: suspend (String) -> Unit,
    onPhase: suspend (ProviderStreamPhase) -> Unit,
  ): ProviderChatResult = sendChatCompletion(config, apiKey, request)
}
