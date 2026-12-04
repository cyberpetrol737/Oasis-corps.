package com.example.domain.model

enum class ProviderPreset(
  val displayName: String,
  val subtitle: String,
  val defaultBaseUrl: String,
  val defaultAdapterType: ProviderAdapterType,
  val suggestedModelId: String,
  val defaultApiKeyRequired: Boolean = true,
) {
  OPENAI_COMPATIBLE(
    displayName = "OpenAI-Compatible",
    subtitle = "OpenAI, Groq, Together, OpenRouter, or compatible APIs",
    defaultBaseUrl = "https://api.openai.com/v1",
    defaultAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
    suggestedModelId = "gpt-4o-mini",
  ),
  ANTHROPIC_COMPATIBLE(
    displayName = "Anthropic-Compatible",
    subtitle = "Anthropic Messages API or compatible proxies",
    defaultBaseUrl = "https://api.anthropic.com",
    defaultAdapterType = ProviderAdapterType.ANTHROPIC_MESSAGES,
    suggestedModelId = "claude-sonnet-4-20250514",
  ),
  GOOGLE_GEMINI(
    displayName = "Google Gemini API",
    subtitle = "Gemini Developer API (generativelanguage.googleapis.com)",
    defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
    defaultAdapterType = ProviderAdapterType.GOOGLE_GEMINI,
    suggestedModelId = "gemini-2.5-flash",
  ),
  CUSTOM_GATEWAY(
    displayName = "Custom API / Gateway",
    subtitle = "LiteLLM, Cloudflare AI Gateway, corporate reverse proxy",
    defaultBaseUrl = "",
    defaultAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
    suggestedModelId = "",
  ),
  SELF_HOSTED(
    displayName = "Self-Hosted Endpoint",
    subtitle = "Ollama, vLLM, LM Studio, llama.cpp, or private server",
    defaultBaseUrl = "http://127.0.0.1:11434/v1",
    defaultAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
    suggestedModelId = "llama3.2",
    defaultApiKeyRequired = false,
  ),
}

enum class ProviderAdapterType(
  val displayName: String,
  val protocolSummary: String,
  val supportsStreaming: Boolean,
  val supportsModelDiscovery: Boolean,
  val supportsNativeToolCalling: Boolean,
) {
  OPENAI_CHAT_COMPLETIONS(
    displayName = "OpenAI Chat Completions",
    protocolSummary = "POST /chat/completions · Bearer auth",
    supportsStreaming = true,
    supportsModelDiscovery = true,
    supportsNativeToolCalling = true,
  ),
  ANTHROPIC_MESSAGES(
    displayName = "Anthropic Messages",
    protocolSummary = "POST /v1/messages · x-api-key + anthropic-version",
    supportsStreaming = true,
    supportsModelDiscovery = true,
    supportsNativeToolCalling = true,
  ),
  GOOGLE_GEMINI(
    displayName = "Google Gemini REST",
    protocolSummary = "POST /models/{id}:generateContent · x-goog-api-key",
    supportsStreaming = true,
    supportsModelDiscovery = true,
    supportsNativeToolCalling = true,
  ),
  UNSUPPORTED_CUSTOM(
    displayName = "Other / Unsupported Protocol",
    protocolSummary = "Custom non-standard protocol (testing unavailable)",
    supportsStreaming = false,
    supportsModelDiscovery = false,
    supportsNativeToolCalling = false,
  ),
}

enum class ProviderConnectionStatus(val displayName: String) {
  NOT_TESTED("Not Tested"),
  CONNECTED("Connected"),
  AUTH_ERROR("Authentication Failed"),
  INVALID_ENDPOINT("Invalid Endpoint"),
  MODEL_UNAVAILABLE("Model Unavailable"),
  RATE_LIMITED("Rate Limited"),
  UNAVAILABLE("Provider Unavailable"),
  UNSUPPORTED_PROTOCOL("Unsupported Protocol"),
  CONNECTION_ERROR("Connection Error"),
  DISABLED("Disabled"),
}

enum class ProviderErrorCategory(val displayName: String) {
  AUTHENTICATION("Authentication"),
  INVALID_ENDPOINT("Invalid Endpoint"),
  MODEL_UNAVAILABLE("Model Unavailable"),
  RATE_LIMIT("Rate Limit"),
  CONTEXT_LENGTH("Context Limit Exceeded"),
  MALFORMED_RESPONSE("Malformed Response"),
  PROVIDER_UNAVAILABLE("Provider Unavailable"),
  UNSUPPORTED_PROTOCOL("Unsupported Protocol"),
  NETWORK("Network / Timeout"),
  VALIDATION("Validation"),
  UNKNOWN("Unknown"),
}

enum class ModelOrigin(val badgeLabel: String) {
  MANUAL("Manual"),
  DISCOVERED("Discovered"),
}

enum class ModelCapability(val displayLabel: String) {
  CHAT("Chat"),
  STREAMING("Streaming"),
  VISION("Vision"),
  TOOLS("Tools"),
  JSON_MODE("JSON"),
  REASONING("Reasoning"),
  CODING("Coding"),
  FAST("Fast"),
}

data class ProviderModel(
  val id: String,
  val providerId: String,
  val configId: String,
  val modelId: String,
  val displayName: String,
  val origin: ModelOrigin = ModelOrigin.MANUAL,
  val capabilities: List<ModelCapability> = emptyList(),
  val isDefault: Boolean = false,
  val contextWindowTokens: Int? = null,
  val enabled: Boolean = true,
  val priorityOrder: Int = 100,
  val inputCostPer1MTokensUsd: Double? = null,
  val outputCostPer1MTokensUsd: Double? = null,
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

data class ProviderDiagnostics(
  val lastSuccessfulTestEpochMs: Long? = null,
  val lastFailedTestEpochMs: Long? = null,
  val lastErrorCategory: ProviderErrorCategory? = null,
  val lastErrorMessage: String? = null,
  val lastLatencyMs: Long? = null,
  val selectedAdapter: ProviderAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
  val configuredModelCount: Int = 0,
  val rateLimitResetEpochMs: Long? = null,
  val rateLimitRemainingRequests: Int? = null,
  val rateLimitRemainingTokens: Int? = null,
  val consecutiveFailures: Int = 0,
)

data class ProviderApiConfig(
  val id: String,
  val providerId: String,
  val label: String,
  val baseUrl: String,
  val adapterType: ProviderAdapterType,
  val credentialId: String,
  val hasApiKey: Boolean = false,
  val maskedApiKey: String? = null,
  val organizationId: String? = null,
  val projectId: String? = null,
  val customHeaders: Map<String, String> = emptyMap(),
  val enabled: Boolean = true,
  val defaultModelId: String? = null,
  val connectionStatus: ProviderConnectionStatus = ProviderConnectionStatus.NOT_TESTED,
  val diagnostics: ProviderDiagnostics = ProviderDiagnostics(selectedAdapter = adapterType),
  val apiKeys: List<ProviderApiKeyEntry> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
) {
  val enabledApiKeys: List<ProviderApiKeyEntry>
    get() = apiKeys.filter { it.enabled }.sortedBy { it.priority }

  val effectiveHasApiKey: Boolean
    get() = hasApiKey || apiKeys.any { it.hasSecret }

  val effectiveMaskedApiKey: String?
    get() =
      enabledApiKeys.firstOrNull { it.hasSecret }?.maskedKey
        ?: apiKeys.firstOrNull { it.hasSecret }?.maskedKey
        ?: maskedApiKey
}

data class AIProvider(
  val id: String,
  val name: String,
  val preset: ProviderPreset = ProviderPreset.OPENAI_COMPATIBLE,
  val enabled: Boolean = true,
  val configs: List<ProviderApiConfig> = emptyList(),
  val models: List<ProviderModel> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
) {
  val primaryConfig: ProviderApiConfig?
    get() = configs.firstOrNull { it.enabled } ?: configs.firstOrNull()

  val defaultModel: ProviderModel?
    get() = models.firstOrNull { it.isDefault } ?: models.firstOrNull()

  val effectiveStatus: ProviderConnectionStatus
    get() =
      when {
        !enabled -> ProviderConnectionStatus.DISABLED
        configs.isEmpty() -> ProviderConnectionStatus.NOT_TESTED
        configs.any { it.enabled && it.connectionStatus == ProviderConnectionStatus.CONNECTED } ->
          ProviderConnectionStatus.CONNECTED
        else -> primaryConfig?.connectionStatus ?: ProviderConnectionStatus.DISABLED
      }
}

sealed interface ProviderOperationResult<out T> {
  data class Success<T>(val data: T) : ProviderOperationResult<T>

  data class Failure(
    val message: String,
    val category: ProviderErrorCategory = ProviderErrorCategory.VALIDATION,
  ) : ProviderOperationResult<Nothing>
}
