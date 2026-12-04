package com.example.data.providers.adapters

import com.example.domain.model.ProviderAdapterType

class ProviderAdapterRegistry(
  httpExecutor: ProviderHttpExecutor = ProviderHttpExecutor(),
) {
  private val adapters: Map<ProviderAdapterType, ProviderApiAdapter> =
    mapOf(
      ProviderAdapterType.OPENAI_CHAT_COMPLETIONS to OpenAiCompatibleAdapter(httpExecutor),
      ProviderAdapterType.ANTHROPIC_MESSAGES to AnthropicMessagesAdapter(httpExecutor),
      ProviderAdapterType.GOOGLE_GEMINI to GoogleGeminiAdapter(httpExecutor),
      ProviderAdapterType.UNSUPPORTED_CUSTOM to UnsupportedProtocolAdapter(),
    )

  fun adapterFor(type: ProviderAdapterType): ProviderApiAdapter =
    adapters[type] ?: UnsupportedProtocolAdapter()
}
