package com.example.data.providers.adapters

import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderUsageMetadata
import org.json.JSONArray
import org.json.JSONObject

class OpenAiCompatibleAdapter(
  private val httpExecutor: ProviderHttpExecutor = ProviderHttpExecutor(),
) : ProviderApiAdapter {
  override val adapterType: ProviderAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS
  override val supportsStreaming: Boolean = true
  override val supportsNativeToolCalling: Boolean = true

  override suspend fun testConnection(
    config: ProviderApiConfig,
    apiKey: String?,
    modelId: String?,
  ): ProviderTestResult {
    val targetModel = modelId?.trim()?.takeIf { it.isNotEmpty() } ?: config.defaultModelId?.trim()
    val headers = buildHeaders(config, apiKey)

    if (targetModel.isNullOrBlank()) {
      val modelsUrl = resolveModelsUrl(config.baseUrl)
      return when (val result = httpExecutor.execute(modelsUrl, "GET", headers, null, apiKey)) {
        is HttpExecutionResult.TransportFailure ->
          ProviderTestResult(
            status = result.status,
            errorCategory = result.category,
            message = result.message,
            latencyMs = result.latencyMs,
            streamingSupported = supportsStreaming,
          )
        is HttpExecutionResult.Completed -> {
          val resp = result.response
          if (resp.code in 200..299) {
            val validJson = runCatching { JSONObject(resp.body) }.getOrNull()
            if (validJson == null || !validJson.has("data")) {
              ProviderTestResult(
                status = ProviderConnectionStatus.INVALID_ENDPOINT,
                errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
                message =
                  "Endpoint returned HTTP ${resp.code}, but response is not an OpenAI-compatible JSON payload.",
                latencyMs = resp.latencyMs,
              )
            } else {
              ProviderTestResult(
                status = ProviderConnectionStatus.CONNECTED,
                errorCategory = null,
                message = "Connection successful via /models (no test model selected yet).",
                latencyMs = resp.latencyMs,
                streamingSupported = supportsStreaming,
                rateLimitInfo = resp.rateLimitInfo,
              )
            }
          } else {
            val err =
              ProviderHttpExecutor.normalizeHttpError(
                resp.code,
                resp.body,
                apiKey,
                hadModelInRequest = false,
              )
            ProviderTestResult(
              status = err.status,
              errorCategory = err.category,
              message = err.message,
              latencyMs = resp.latencyMs,
              rateLimitInfo = resp.rateLimitInfo,
            )
          }
        }
      }
    }

    val url = resolveChatCompletionsUrl(config.baseUrl)
    val payload =
      JSONObject()
        .put("model", targetModel)
        .put(
          "messages",
          JSONArray().put(JSONObject().put("role", "user").put("content", "ping")),
        )
        .put("max_tokens", 1)
        .toString()

    return when (val result = httpExecutor.execute(url, "POST", headers, payload, apiKey)) {
      is HttpExecutionResult.TransportFailure ->
        ProviderTestResult(
          status = result.status,
          errorCategory = result.category,
          message = result.message,
          latencyMs = result.latencyMs,
          testedModelId = targetModel,
        )
      is HttpExecutionResult.Completed -> {
        val resp = result.response
        if (resp.code in 200..299) {
          val parsed = runCatching { JSONObject(resp.body) }.getOrNull()
          val hasChoicesOrOutput = parsed != null && (parsed.has("choices") || parsed.has("id"))
          if (!hasChoicesOrOutput) {
            ProviderTestResult(
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message =
                "Endpoint responded HTTP ${resp.code}, but payload is missing chat completion fields.",
              latencyMs = resp.latencyMs,
              testedModelId = targetModel,
            )
          } else {
            ProviderTestResult(
              status = ProviderConnectionStatus.CONNECTED,
              errorCategory = null,
              message = "Connection successful using model \"$targetModel\".",
              latencyMs = resp.latencyMs,
              testedModelId = targetModel,
              streamingSupported = supportsStreaming,
              rateLimitInfo = resp.rateLimitInfo,
            )
          }
        } else {
          val err =
            ProviderHttpExecutor.normalizeHttpError(
              resp.code,
              resp.body,
              apiKey,
              hadModelInRequest = true,
            )
          ProviderTestResult(
            status = err.status,
            errorCategory = err.category,
            message = err.message,
            latencyMs = resp.latencyMs,
            testedModelId = targetModel,
            rateLimitInfo = resp.rateLimitInfo,
          )
        }
      }
    }
  }

  override suspend fun discoverModels(
    config: ProviderApiConfig,
    apiKey: String?,
  ): ProviderDiscoveryResult {
    val url = resolveModelsUrl(config.baseUrl)
    val headers = buildHeaders(config, apiKey)
    return when (val result = httpExecutor.execute(url, "GET", headers, null, apiKey)) {
      is HttpExecutionResult.TransportFailure ->
        ProviderDiscoveryResult(
          success = false,
          status = result.status,
          errorCategory = result.category,
          message = result.message,
          latencyMs = result.latencyMs,
        )
      is HttpExecutionResult.Completed -> {
        val resp = result.response
        if (resp.code !in 200..299) {
          val err =
            ProviderHttpExecutor.normalizeHttpError(
              resp.code,
              resp.body,
              apiKey,
              hadModelInRequest = false,
            )
          ProviderDiscoveryResult(
            success = false,
            status = err.status,
            errorCategory = err.category,
            message = err.message,
            latencyMs = resp.latencyMs,
            rateLimitInfo = resp.rateLimitInfo,
          )
        } else {
          val parsed = parseModelsPayload(resp.body)
          if (parsed == null) {
            ProviderDiscoveryResult(
              success = false,
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message =
                "Model discovery returned HTTP ${resp.code}, but payload did not contain a valid OpenAI 'data' array.",
              latencyMs = resp.latencyMs,
              rateLimitInfo = resp.rateLimitInfo,
            )
          } else {
            ProviderDiscoveryResult(
              success = true,
              models = parsed,
              status = ProviderConnectionStatus.CONNECTED,
              message = "Discovered ${parsed.size} model(s) from endpoint.",
              latencyMs = resp.latencyMs,
              rateLimitInfo = resp.rateLimitInfo,
            )
          }
        }
      }
    }
  }

  override suspend fun sendChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
  ): ProviderChatResult {
    val targetModel = request.modelId.trim()
    if (targetModel.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
        errorCategory = ProviderErrorCategory.VALIDATION,
        errorMessage = "No model selected for AI completion.",
      )
    }

    val url = resolveChatCompletionsUrl(config.baseUrl)
    val headers = buildHeaders(config, apiKey)
    val payload = buildChatPayload(targetModel, request, stream = false)

    return when (val result = httpExecutor.execute(url, "POST", headers, payload, apiKey)) {
      is HttpExecutionResult.TransportFailure ->
        ProviderChatResult(
          success = false,
          status = result.status,
          errorCategory = result.category,
          errorMessage = result.message,
          latencyMs = result.latencyMs,
          modelUsed = targetModel,
        )
      is HttpExecutionResult.Completed ->
        handleCompletedChatResponse(
          resp = result.response,
          apiKey = apiKey,
          targetModel = targetModel,
          streamingUsed = false,
        )
    }
  }

  override suspend fun streamChatCompletion(
    config: ProviderApiConfig,
    apiKey: String?,
    request: ProviderChatRequest,
    onTextDelta: suspend (String) -> Unit,
    onPhase: suspend (ProviderStreamPhase) -> Unit,
  ): ProviderChatResult {
    val targetModel = request.modelId.trim()
    if (targetModel.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
        errorCategory = ProviderErrorCategory.VALIDATION,
        errorMessage = "No model selected for AI completion.",
      )
    }

    val url = resolveChatCompletionsUrl(config.baseUrl)
    val headers = buildHeaders(config, apiKey).toMutableMap().apply {
      put("Accept", "text/event-stream")
    }
    val payload = buildChatPayload(targetModel, request, stream = true)

    val replyBuilder = StringBuilder()
    val toolAccumulators = sortedMapOf<Int, MutableOpenAiToolAccumulator>()
    var finishReason: String? = null
    var streamApiError: String? = null
    var streamUsage: ProviderUsageMetadata? = null
    var malformedChunks = 0
    var receivedAnyChunk = false

    val execution =
      httpExecutor.executeStream(url, "POST", headers, payload, apiKey) { rawLine ->
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) {
          return@executeStream
        }
        if (!trimmed.startsWith("data:")) return@executeStream
        val data = trimmed.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return@executeStream
        receivedAnyChunk = true

        val chunk = runCatching { JSONObject(data) }.getOrNull()
        if (chunk == null) {
          malformedChunks++
          return@executeStream
        }

        val errObj = chunk.optJSONObject("error")
        if (errObj != null) {
          streamApiError =
            errObj.optString("message").takeIf { it.isNotBlank() } ?: "Provider streaming error."
          return@executeStream
        }

        extractOpenAiUsage(chunk)?.let { parsedUsage ->
          streamUsage = parsedUsage
        }

        val choices = chunk.optJSONArray("choices") ?: return@executeStream
        if (choices.length() == 0) return@executeStream
        val first = choices.optJSONObject(0) ?: return@executeStream
        val fr = first.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }
        if (fr != null) finishReason = fr

        val delta = first.optJSONObject("delta") ?: first.optJSONObject("message") ?: return@executeStream
        val reasoning =
          delta.optString("reasoning_content").takeIf { it.isNotBlank() && it != "null" }
            ?: delta.optString("reasoning").takeIf { it.isNotBlank() && it != "null" }
        if (reasoning != null) {
          onPhase(ProviderStreamPhase.THINKING)
        }

        if (delta.has("content") && !delta.isNull("content")) {
          val piece = delta.optString("content")
          if (piece.isNotEmpty()) {
            onPhase(ProviderStreamPhase.RESPONDING)
            replyBuilder.append(piece)
            onTextDelta(piece)
          }
        }

        val deltaTools = delta.optJSONArray("tool_calls")
        if (deltaTools != null && deltaTools.length() > 0) {
          onPhase(ProviderStreamPhase.TOOL_CALLING)
          for (i in 0 until deltaTools.length()) {
            val item = deltaTools.optJSONObject(i) ?: continue
            val index = item.optInt("index", i)
            val acc = toolAccumulators.getOrPut(index) { MutableOpenAiToolAccumulator(index) }
            item.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { acc.id = it }
            val fn = item.optJSONObject("function")
            if (fn != null) {
              fn.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let {
                if (acc.name.isEmpty()) acc.name = it else acc.name += it
              }
              if (fn.has("arguments") && !fn.isNull("arguments")) {
                acc.arguments.append(fn.optString("arguments"))
              }
            }
          }
        }
      }

    return when (execution) {
      is HttpExecutionResult.TransportFailure ->
        ProviderChatResult(
          success = false,
          status = execution.status,
          errorCategory = execution.category,
          errorMessage = execution.message,
          latencyMs = execution.latencyMs,
          modelUsed = targetModel,
        )
      is HttpExecutionResult.Completed -> {
        val resp = execution.response
        if (resp.code !in 200..299) {
          val detail = ProviderHttpExecutor.extractApiErrorDetail(resp.body, apiKey)
          val unsupportedTools =
            request.tools.isNotEmpty() &&
              ProviderHttpExecutor.isUnsupportedToolCallingError(resp.code, detail)
          val unsupportedStream =
            ProviderHttpExecutor.isUnsupportedStreamingError(resp.code, detail)
          val err =
            ProviderHttpExecutor.normalizeHttpError(
              resp.code,
              resp.body,
              apiKey,
              hadModelInRequest = true,
            )
          return ProviderChatResult(
            success = false,
            status = err.status,
            errorCategory = err.category,
            errorMessage = err.message,
            unsupportedToolCalling = unsupportedTools,
            unsupportedStreaming = unsupportedStream,
            latencyMs = resp.latencyMs,
            modelUsed = targetModel,
            rateLimitInfo = resp.rateLimitInfo,
          )
        }

        val isSse = resp.contentType.contains("text/event-stream", ignoreCase = true)
        if (!isSse) {
          // Non-SSE JSON fallback
          val fallback =
            handleCompletedChatResponse(
              resp = resp,
              apiKey = apiKey,
              targetModel = targetModel,
              streamingUsed = false,
            )
          if (fallback.success && fallback.replyText.isNotEmpty()) {
            onPhase(ProviderStreamPhase.RESPONDING)
            onTextDelta(fallback.replyText)
          }
          return fallback
        }

        if (streamApiError != null && replyBuilder.isEmpty() && toolAccumulators.isEmpty()) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.CONNECTION_ERROR,
            errorCategory = ProviderErrorCategory.UNKNOWN,
            errorMessage = streamApiError,
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = targetModel,
          )
        }

        val assembledTools =
          toolAccumulators.values
            .filter { it.name.isNotBlank() }
            .map { acc ->
              ProviderToolCallRequest(
                id = acc.id.ifBlank { "call_${acc.index}" },
                name = acc.name.trim(),
                argumentsJson = acc.arguments.toString().ifBlank { "{}" },
              )
            }
        val finalReply = replyBuilder.toString()

        if (!receivedAnyChunk || (malformedChunks > 0 && finalReply.isBlank() && assembledTools.isEmpty())) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
            errorMessage =
              if (malformedChunks > 0) "Streaming endpoint returned malformed SSE JSON chunks."
              else "Streaming endpoint closed without returning any completion chunks.",
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = targetModel,
          )
        }

        if (finalReply.isBlank() && assembledTools.isEmpty()) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
            errorMessage =
              "Streaming provider responded HTTP ${resp.code}, but returned no completion text or tool calls.",
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = targetModel,
          )
        }

        ProviderChatResult(
          success = true,
          replyText = finalReply,
          toolCalls = assembledTools,
          finishReason = finishReason,
          streamingUsed = true,
          status = ProviderConnectionStatus.CONNECTED,
          latencyMs = resp.latencyMs,
          modelUsed = targetModel,
          usage = streamUsage,
          rateLimitInfo = resp.rateLimitInfo,
        )
      }
    }
  }

  private fun buildChatPayload(
    targetModel: String,
    request: ProviderChatRequest,
    stream: Boolean,
  ): String {
    val messagesJson = JSONArray()
    if (request.systemPrompt.isNotBlank()) {
      messagesJson.put(JSONObject().put("role", "system").put("content", request.systemPrompt))
    }
    request.messages.forEach { msg ->
      val normalizedRole = msg.role.lowercase()
      when {
        normalizedRole == "tool" -> {
          val obj =
            JSONObject()
              .put("role", "tool")
              .put("tool_call_id", msg.toolCallId.orEmpty())
              .put("content", msg.content)
          if (!msg.toolName.isNullOrBlank()) {
            obj.put("name", msg.toolName)
          }
          messagesJson.put(obj)
        }
        (normalizedRole == "assistant" || normalizedRole == "model") && msg.toolCalls.isNotEmpty() -> {
          val tcArray = JSONArray()
          msg.toolCalls.forEach { tc ->
            tcArray.put(
              JSONObject()
                .put("id", tc.id)
                .put("type", "function")
                .put(
                  "function",
                  JSONObject().put("name", tc.name).put("arguments", tc.argumentsJson),
                )
            )
          }
          val obj =
            JSONObject()
              .put("role", "assistant")
              .put("content", msg.content.ifBlank { JSONObject.NULL })
              .put("tool_calls", tcArray)
          messagesJson.put(obj)
        }
        else -> {
          val role =
            when (normalizedRole) {
              "assistant", "model" -> "assistant"
              "system" -> "system"
              else -> "user"
            }
          messagesJson.put(JSONObject().put("role", role).put("content", msg.content))
        }
      }
    }

    val root =
      JSONObject()
        .put("model", targetModel)
        .put("messages", messagesJson)
        .put("temperature", request.temperature)
        .put("max_tokens", request.maxTokens)
        .put("stream", stream)

    if (request.tools.isNotEmpty()) {
      val toolsArr = JSONArray()
      request.tools.forEach { spec ->
        val params = runCatching { JSONObject(spec.parametersJsonSchema) }.getOrDefault(JSONObject())
        toolsArr.put(
          JSONObject()
            .put("type", "function")
            .put(
              "function",
              JSONObject()
                .put("name", spec.name)
                .put("description", spec.description)
                .put("parameters", params),
            )
        )
      }
      root.put("tools", toolsArr)
    }

    return root.toString()
  }

  private fun handleCompletedChatResponse(
    resp: HttpExecutionResponse,
    apiKey: String?,
    targetModel: String,
    streamingUsed: Boolean,
  ): ProviderChatResult {
    if (resp.code !in 200..299) {
      val detail = ProviderHttpExecutor.extractApiErrorDetail(resp.body, apiKey)
      val unsupportedTools = ProviderHttpExecutor.isUnsupportedToolCallingError(resp.code, detail)
      val unsupportedStream = ProviderHttpExecutor.isUnsupportedStreamingError(resp.code, detail)
      val err =
        ProviderHttpExecutor.normalizeHttpError(
          resp.code,
          resp.body,
          apiKey,
          hadModelInRequest = true,
        )
      return ProviderChatResult(
        success = false,
        status = err.status,
        errorCategory = err.category,
        errorMessage = err.message,
        unsupportedToolCalling = unsupportedTools,
        unsupportedStreaming = unsupportedStream,
        latencyMs = resp.latencyMs,
        modelUsed = targetModel,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    val root = runCatching { JSONObject(resp.body) }.getOrNull()
    if (root == null) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.INVALID_ENDPOINT,
        errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
        errorMessage =
          "Provider responded HTTP ${resp.code}, but returned malformed non-JSON completion data.",
        latencyMs = resp.latencyMs,
        modelUsed = targetModel,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    val usage = extractOpenAiUsage(root)
    val parsed = extractAssistantCompletion(root)
    if (parsed.replyText.isBlank() && parsed.toolCalls.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.INVALID_ENDPOINT,
        errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
        errorMessage =
          "Provider responded HTTP ${resp.code}, but returned no readable completion text or tool calls.",
        latencyMs = resp.latencyMs,
        modelUsed = targetModel,
        usage = usage,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    return ProviderChatResult(
      success = true,
      replyText = parsed.replyText,
      toolCalls = parsed.toolCalls,
      finishReason = parsed.finishReason,
      streamingUsed = streamingUsed,
      status = ProviderConnectionStatus.CONNECTED,
      latencyMs = resp.latencyMs,
      modelUsed = targetModel,
      usage = usage,
      rateLimitInfo = resp.rateLimitInfo,
    )
  }

  private fun extractOpenAiUsage(root: JSONObject): ProviderUsageMetadata? {
    val usage = root.optJSONObject("usage") ?: return null
    val input =
      when {
        usage.has("prompt_tokens") && !usage.isNull("prompt_tokens") -> usage.optInt("prompt_tokens")
        usage.has("input_tokens") && !usage.isNull("input_tokens") -> usage.optInt("input_tokens")
        else -> null
      }
    val output =
      when {
        usage.has("completion_tokens") && !usage.isNull("completion_tokens") ->
          usage.optInt("completion_tokens")
        usage.has("output_tokens") && !usage.isNull("output_tokens") ->
          usage.optInt("output_tokens")
        else -> null
      }
    val total =
      if (usage.has("total_tokens") && !usage.isNull("total_tokens")) {
        usage.optInt("total_tokens")
      } else if (input != null && output != null) {
        input + output
      } else {
        null
      }
    val cached =
      usage.optJSONObject("prompt_tokens_details")?.let { details ->
        if (details.has("cached_tokens") && !details.isNull("cached_tokens")) {
          details.optInt("cached_tokens")
        } else null
      }
    if (input == null && output == null && total == null) return null
    return ProviderUsageMetadata(
      inputTokens = input,
      outputTokens = output,
      totalTokens = total,
      cachedTokens = cached,
    )
  }

  private data class ParsedOpenAiCompletion(
    val replyText: String,
    val toolCalls: List<ProviderToolCallRequest>,
    val finishReason: String?,
  )

  private fun extractAssistantCompletion(root: JSONObject): ParsedOpenAiCompletion {
    val choices = root.optJSONArray("choices")
    val toolCalls = mutableListOf<ProviderToolCallRequest>()
    var finishReason: String? = null
    var replyText = ""

    if (choices != null && choices.length() > 0) {
      val first = choices.optJSONObject(0)
      finishReason = first?.optString("finish_reason")?.takeIf { it.isNotBlank() && it != "null" }
      val message = first?.optJSONObject("message")
      if (message != null) {
        val rawContent = if (message.isNull("content")) null else message.opt("content")
        replyText =
          when (rawContent) {
            is String -> rawContent
            is JSONArray ->
              buildString {
                for (i in 0 until rawContent.length()) {
                  val part = rawContent.optJSONObject(i)
                  val text = part?.optString("text").orEmpty()
                  if (text.isNotEmpty()) append(text)
                }
              }
            else -> ""
          }
        val tcArray = message.optJSONArray("tool_calls")
        if (tcArray != null) {
          for (i in 0 until tcArray.length()) {
            val item = tcArray.optJSONObject(i) ?: continue
            val fn = item.optJSONObject("function") ?: continue
            val name = fn.optString("name").trim()
            if (name.isNotEmpty()) {
              val id = item.optString("id").trim().ifEmpty { "call_$i" }
              val args = fn.optString("arguments").ifBlank { "{}" }
              toolCalls += ProviderToolCallRequest(id = id, name = name, argumentsJson = args)
            }
          }
        }
      }
      if (replyText.isBlank()) {
        val textFallback = first?.optString("text")?.takeIf { it.isNotBlank() && it != "null" }
        if (textFallback != null) replyText = textFallback
      }
    }

    if (replyText.isBlank()) {
      replyText = root.optString("output_text").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
    }

    return ParsedOpenAiCompletion(
      replyText = replyText,
      toolCalls = toolCalls,
      finishReason = finishReason,
    )
  }

  private fun parseModelsPayload(body: String): List<DiscoveredModelInfo>? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val dataArray = root.optJSONArray("data") ?: return null
    val seen = linkedSetOf<String>()
    val models = mutableListOf<DiscoveredModelInfo>()
    for (i in 0 until dataArray.length()) {
      val item = dataArray.optJSONObject(i) ?: continue
      val id = item.optString("id").trim()
      if (id.isNotEmpty() && seen.add(id)) {
        val contextLength =
          when {
            item.has("context_length") && item.optInt("context_length", 0) > 0 ->
              item.optInt("context_length")
            item.has("max_context_length") && item.optInt("max_context_length", 0) > 0 ->
              item.optInt("max_context_length")
            else -> null
          }
        val capabilities = mutableListOf<ModelCapability>()
        val capsObj = item.optJSONObject("capabilities")
        if (capsObj != null) {
          if (capsObj.optBoolean("chat", false)) capabilities += ModelCapability.CHAT
          if (capsObj.optBoolean("vision", false)) capabilities += ModelCapability.VISION
          if (capsObj.optBoolean("tools", false) || capsObj.optBoolean("function_calling", false)) {
            capabilities += ModelCapability.TOOLS
          }
          if (capsObj.optBoolean("streaming", false)) capabilities += ModelCapability.STREAMING
        }
        val display =
          item.optString("display_name").trim().takeIf { it.isNotEmpty() }
            ?: item.optString("name").trim().takeIf { it.isNotEmpty() }
            ?: id
        models +=
          DiscoveredModelInfo(
            modelId = id,
            displayName = display,
            capabilities = capabilities,
            contextWindowTokens = contextLength,
          )
      }
    }
    return models
  }

  private fun buildHeaders(config: ProviderApiConfig, apiKey: String?): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    headers["Content-Type"] = "application/json"
    if (!apiKey.isNullOrBlank()) {
      headers["Authorization"] = "Bearer ${apiKey.trim()}"
    }
    if (!config.organizationId.isNullOrBlank()) {
      headers["OpenAI-Organization"] = config.organizationId.trim()
    }
    if (!config.projectId.isNullOrBlank()) {
      headers["OpenAI-Project"] = config.projectId.trim()
    }
    config.customHeaders.forEach { (k, v) -> headers[k] = v }
    return headers
  }

  private fun resolveChatCompletionsUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return if (clean.endsWith("/chat/completions")) clean else "$clean/chat/completions"
  }

  private fun resolveModelsUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return when {
      clean.endsWith("/models") -> clean
      clean.endsWith("/chat/completions") -> clean.removeSuffix("/chat/completions") + "/models"
      else -> "$clean/models"
    }
  }

  private class MutableOpenAiToolAccumulator(
    val index: Int,
    var id: String = "",
    var name: String = "",
    val arguments: StringBuilder = StringBuilder(),
  )
}
