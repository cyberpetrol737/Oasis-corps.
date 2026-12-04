package com.example.data.providers.adapters

import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderUsageMetadata
import org.json.JSONArray
import org.json.JSONObject

class AnthropicMessagesAdapter(
  private val httpExecutor: ProviderHttpExecutor = ProviderHttpExecutor(),
) : ProviderApiAdapter {
  override val adapterType: ProviderAdapterType = ProviderAdapterType.ANTHROPIC_MESSAGES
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
          )
        is HttpExecutionResult.Completed -> {
          val resp = result.response
          if (resp.code in 200..299) {
            val validJson = runCatching { JSONObject(resp.body) }.getOrNull()
            if (validJson == null || !validJson.has("data")) {
              ProviderTestResult(
                status = ProviderConnectionStatus.INVALID_ENDPOINT,
                errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
                message = "Endpoint returned HTTP ${resp.code}, but payload is not an Anthropic JSON response.",
                latencyMs = resp.latencyMs,
              )
            } else {
              ProviderTestResult(
                status = ProviderConnectionStatus.CONNECTED,
                errorCategory = null,
                message = "Connection successful via /v1/models (no test model selected yet).",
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

    val url = resolveMessagesUrl(config.baseUrl)
    val payload =
      JSONObject()
        .put("model", targetModel)
        .put("max_tokens", 1)
        .put(
          "messages",
          JSONArray().put(JSONObject().put("role", "user").put("content", "ping")),
        )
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
          val valid = parsed != null && (parsed.has("content") || parsed.has("id"))
          if (!valid) {
            ProviderTestResult(
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message = "Endpoint responded HTTP ${resp.code}, but payload is missing Anthropic message fields.",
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
          val root = runCatching { JSONObject(resp.body) }.getOrNull()
          val dataArray = root?.optJSONArray("data")
          if (dataArray == null) {
            ProviderDiscoveryResult(
              success = false,
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message = "Anthropic model listing returned HTTP ${resp.code}, but no 'data' list was found.",
              latencyMs = resp.latencyMs,
              rateLimitInfo = resp.rateLimitInfo,
            )
          } else {
            val seen = linkedSetOf<String>()
            val models = mutableListOf<DiscoveredModelInfo>()
            for (i in 0 until dataArray.length()) {
              val item = dataArray.optJSONObject(i) ?: continue
              val id = item.optString("id").trim()
              if (id.isNotEmpty() && seen.add(id)) {
                val display =
                  item.optString("display_name").trim().takeIf { it.isNotEmpty() } ?: id
                models +=
                  DiscoveredModelInfo(
                    modelId = id,
                    displayName = display,
                    capabilities =
                      listOf(
                        ModelCapability.CHAT,
                        ModelCapability.STREAMING,
                        ModelCapability.TOOLS,
                      ),
                  )
              }
            }
            ProviderDiscoveryResult(
              success = true,
              models = models,
              status = ProviderConnectionStatus.CONNECTED,
              message = "Discovered ${models.size} model(s) from Anthropic endpoint.",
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
        errorMessage = "No model selected for Anthropic completion.",
      )
    }

    val url = resolveMessagesUrl(config.baseUrl)
    val headers = buildHeaders(config, apiKey)
    val payload = buildMessagesPayload(targetModel, request, stream = false)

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
        handleCompletedResponse(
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
        errorMessage = "No model selected for Anthropic completion.",
      )
    }

    val url = resolveMessagesUrl(config.baseUrl)
    val headers = buildHeaders(config, apiKey).toMutableMap().apply {
      put("Accept", "text/event-stream")
    }
    val payload = buildMessagesPayload(targetModel, request, stream = true)

    val replyBuilder = StringBuilder()
    val toolBlocks = sortedMapOf<Int, MutableAnthropicToolBlock>()
    var finishReason: String? = null
    var streamApiError: String? = null
    var streamInputTokens: Int? = null
    var streamOutputTokens: Int? = null
    var streamCachedTokens: Int? = null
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
        if (data.isEmpty()) return@executeStream
        receivedAnyChunk = true

        val obj = runCatching { JSONObject(data) }.getOrNull()
        if (obj == null) {
          malformedChunks++
          return@executeStream
        }

        when (obj.optString("type")) {
          "error" -> {
            val errObj = obj.optJSONObject("error")
            streamApiError =
              errObj?.optString("message")?.takeIf { it.isNotBlank() }
                ?: "Anthropic streaming error."
          }
          "message_start" -> {
            val messageUsage = obj.optJSONObject("message")?.optJSONObject("usage")
            if (messageUsage != null) {
              if (messageUsage.has("input_tokens") && !messageUsage.isNull("input_tokens")) {
                streamInputTokens = messageUsage.optInt("input_tokens")
              }
              if (messageUsage.has("output_tokens") && !messageUsage.isNull("output_tokens")) {
                streamOutputTokens = messageUsage.optInt("output_tokens")
              }
              if (messageUsage.has("cache_read_input_tokens") && !messageUsage.isNull("cache_read_input_tokens")) {
                streamCachedTokens = messageUsage.optInt("cache_read_input_tokens")
              }
            }
          }
          "content_block_start" -> {
            val index = obj.optInt("index", 0)
            val block = obj.optJSONObject("content_block") ?: return@executeStream
            when (block.optString("type")) {
              "thinking" -> onPhase(ProviderStreamPhase.THINKING)
              "text" -> {
                onPhase(ProviderStreamPhase.RESPONDING)
                val initialText = block.optString("text")
                if (initialText.isNotEmpty()) {
                  replyBuilder.append(initialText)
                  onTextDelta(initialText)
                }
              }
              "tool_use" -> {
                onPhase(ProviderStreamPhase.TOOL_CALLING)
                val id = block.optString("id").trim().ifEmpty { "toolu_$index" }
                val name = block.optString("name").trim()
                val initialInput = block.optJSONObject("input")
                toolBlocks[index] =
                  MutableAnthropicToolBlock(
                    index = index,
                    id = id,
                    name = name,
                    initialInputJson =
                      if (initialInput != null && initialInput.length() > 0) initialInput.toString()
                      else null,
                  )
              }
            }
          }
          "content_block_delta" -> {
            val index = obj.optInt("index", 0)
            val delta = obj.optJSONObject("delta") ?: return@executeStream
            when (delta.optString("type")) {
              "thinking_delta" -> onPhase(ProviderStreamPhase.THINKING)
              "text_delta" -> {
                val text = delta.optString("text")
                if (text.isNotEmpty()) {
                  onPhase(ProviderStreamPhase.RESPONDING)
                  replyBuilder.append(text)
                  onTextDelta(text)
                }
              }
              "input_json_delta" -> {
                val partial = delta.optString("partial_json")
                if (partial.isNotEmpty()) {
                  val block =
                    toolBlocks.getOrPut(index) {
                      MutableAnthropicToolBlock(index = index, id = "toolu_$index", name = "")
                    }
                  block.partialJson.append(partial)
                }
              }
            }
          }
          "message_delta" -> {
            val delta = obj.optJSONObject("delta")
            val stop = delta?.optString("stop_reason")?.takeIf { it.isNotBlank() && it != "null" }
            if (stop != null) finishReason = stop
            val deltaUsage = obj.optJSONObject("usage")
            if (deltaUsage != null) {
              if (deltaUsage.has("input_tokens") && !deltaUsage.isNull("input_tokens")) {
                streamInputTokens = deltaUsage.optInt("input_tokens")
              }
              if (deltaUsage.has("output_tokens") && !deltaUsage.isNull("output_tokens")) {
                streamOutputTokens = deltaUsage.optInt("output_tokens")
              }
              if (deltaUsage.has("cache_read_input_tokens") && !deltaUsage.isNull("cache_read_input_tokens")) {
                streamCachedTokens = deltaUsage.optInt("cache_read_input_tokens")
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
          val fallback =
            handleCompletedResponse(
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

        if (streamApiError != null && replyBuilder.isEmpty() && toolBlocks.isEmpty()) {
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
          toolBlocks.values
            .filter { it.name.isNotBlank() }
            .map { block ->
              val rawArgs =
                block.partialJson.toString().ifBlank { block.initialInputJson ?: "{}" }
              ProviderToolCallRequest(
                id = block.id,
                name = block.name,
                argumentsJson = rawArgs,
              )
            }
        val finalReply = replyBuilder.toString()

        if (!receivedAnyChunk || (malformedChunks > 0 && finalReply.isBlank() && assembledTools.isEmpty())) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
            errorMessage =
              if (malformedChunks > 0) "Anthropic stream returned malformed SSE JSON data."
              else "Anthropic stream closed without completion events.",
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
              "Anthropic stream responded HTTP ${resp.code}, but returned no text or tool_use blocks.",
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = targetModel,
          )
        }

        val finalStreamUsage =
          if (streamInputTokens != null || streamOutputTokens != null) {
            val total =
              if (streamInputTokens != null && streamOutputTokens != null) {
                streamInputTokens!! + streamOutputTokens!!
              } else null
            ProviderUsageMetadata(
              inputTokens = streamInputTokens,
              outputTokens = streamOutputTokens,
              totalTokens = total,
              cachedTokens = streamCachedTokens,
            )
          } else null

        ProviderChatResult(
          success = true,
          replyText = finalReply,
          toolCalls = assembledTools,
          finishReason = finishReason,
          streamingUsed = true,
          status = ProviderConnectionStatus.CONNECTED,
          latencyMs = resp.latencyMs,
          modelUsed = targetModel,
          usage = finalStreamUsage,
          rateLimitInfo = resp.rateLimitInfo,
        )
      }
    }
  }

  private fun buildMessagesPayload(
    targetModel: String,
    request: ProviderChatRequest,
    stream: Boolean,
  ): String {
    // Anthropic requires merging consecutive same-role messages (e.g. multiple tool_result blocks under one user turn)
    val mergedTurns = mutableListOf<Pair<String, JSONArray>>()

    fun appendTurn(role: String, block: JSONObject) {
      val last = mergedTurns.lastOrNull()
      if (last != null && last.first == role) {
        last.second.put(block)
      } else {
        mergedTurns += role to JSONArray().put(block)
      }
    }

    request.messages.forEach { msg ->
      val lower = msg.role.lowercase()
      when {
        lower == "tool" -> {
          val block =
            JSONObject()
              .put("type", "tool_result")
              .put("tool_use_id", msg.toolCallId.orEmpty())
              .put("content", msg.content)
          appendTurn("user", block)
        }
        lower == "assistant" || lower == "model" -> {
          if (msg.content.isNotBlank()) {
            appendTurn("assistant", JSONObject().put("type", "text").put("text", msg.content))
          }
          msg.toolCalls.forEach { tc ->
            val inputObj = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
            appendTurn(
              "assistant",
              JSONObject()
                .put("type", "tool_use")
                .put("id", tc.id)
                .put("name", tc.name)
                .put("input", inputObj),
            )
          }
          if (msg.content.isBlank() && msg.toolCalls.isEmpty()) {
            appendTurn("assistant", JSONObject().put("type", "text").put("text", ""))
          }
        }
        else -> {
          appendTurn("user", JSONObject().put("type", "text").put("text", msg.content))
        }
      }
    }

    val messagesJson = JSONArray()
    mergedTurns.forEach { (role, blocks) ->
      messagesJson.put(JSONObject().put("role", role).put("content", blocks))
    }

    val root =
      JSONObject()
        .put("model", targetModel)
        .put("max_tokens", request.maxTokens)
        .put("temperature", request.temperature)
        .put("messages", messagesJson)
        .put("stream", stream)

    if (request.systemPrompt.isNotBlank()) {
      root.put("system", request.systemPrompt)
    }

    if (request.tools.isNotEmpty()) {
      val toolsArr = JSONArray()
      request.tools.forEach { spec ->
        val schema = runCatching { JSONObject(spec.parametersJsonSchema) }.getOrDefault(JSONObject())
        toolsArr.put(
          JSONObject()
            .put("name", spec.name)
            .put("description", spec.description)
            .put("input_schema", schema)
        )
      }
      root.put("tools", toolsArr)
    }

    return root.toString()
  }

  private fun handleCompletedResponse(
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
          "Anthropic endpoint responded HTTP ${resp.code}, but returned malformed non-JSON content.",
        latencyMs = resp.latencyMs,
        modelUsed = targetModel,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    val usage = extractAnthropicUsage(root)
    val blocks = root.optJSONArray("content")
    val textBuilder = StringBuilder()
    val toolCalls = mutableListOf<ProviderToolCallRequest>()
    if (blocks != null) {
      for (i in 0 until blocks.length()) {
        val block = blocks.optJSONObject(i) ?: continue
        when (block.optString("type")) {
          "tool_use" -> {
            val name = block.optString("name").trim()
            if (name.isNotEmpty()) {
              val id = block.optString("id").trim().ifEmpty { "toolu_$i" }
              val inputJson = block.optJSONObject("input")?.toString() ?: "{}"
              toolCalls += ProviderToolCallRequest(id = id, name = name, argumentsJson = inputJson)
            }
          }
          "text", "" -> {
            if (block.has("text")) {
              textBuilder.append(block.optString("text"))
            }
          }
        }
      }
    }

    val finalText = textBuilder.toString()
    if (finalText.isBlank() && toolCalls.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.INVALID_ENDPOINT,
        errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
        errorMessage =
          "Anthropic endpoint responded HTTP ${resp.code}, but returned no text or tool_use blocks.",
        latencyMs = resp.latencyMs,
        modelUsed = targetModel,
        usage = usage,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    return ProviderChatResult(
      success = true,
      replyText = finalText,
      toolCalls = toolCalls,
      finishReason = root.optString("stop_reason").takeIf { it.isNotBlank() && it != "null" },
      streamingUsed = streamingUsed,
      status = ProviderConnectionStatus.CONNECTED,
      latencyMs = resp.latencyMs,
      modelUsed = targetModel,
      usage = usage,
      rateLimitInfo = resp.rateLimitInfo,
    )
  }

  private fun extractAnthropicUsage(root: JSONObject): ProviderUsageMetadata? {
    val usage = root.optJSONObject("usage") ?: return null
    val input =
      if (usage.has("input_tokens") && !usage.isNull("input_tokens")) usage.optInt("input_tokens")
      else null
    val output =
      if (usage.has("output_tokens") && !usage.isNull("output_tokens")) usage.optInt("output_tokens")
      else null
    val cached =
      if (usage.has("cache_read_input_tokens") && !usage.isNull("cache_read_input_tokens")) {
        usage.optInt("cache_read_input_tokens")
      } else null
    if (input == null && output == null) return null
    return ProviderUsageMetadata(
      inputTokens = input,
      outputTokens = output,
      totalTokens = if (input != null && output != null) input + output else null,
      cachedTokens = cached,
    )
  }

  private fun buildHeaders(config: ProviderApiConfig, apiKey: String?): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    headers["Content-Type"] = "application/json"
    headers["anthropic-version"] = ANTHROPIC_VERSION
    if (!apiKey.isNullOrBlank()) {
      headers["x-api-key"] = apiKey.trim()
    }
    config.customHeaders.forEach { (k, v) -> headers[k] = v }
    return headers
  }

  private fun resolveMessagesUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return when {
      clean.endsWith("/messages") -> clean
      clean.endsWith("/v1") -> "$clean/messages"
      else -> "$clean/v1/messages"
    }
  }

  private fun resolveModelsUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return when {
      clean.endsWith("/models") -> clean
      clean.endsWith("/v1/messages") -> clean.removeSuffix("/messages") + "/models"
      clean.endsWith("/v1") -> "$clean/models"
      else -> "$clean/v1/models"
    }
  }

  private class MutableAnthropicToolBlock(
    val index: Int,
    val id: String,
    val name: String,
    val initialInputJson: String? = null,
    val partialJson: StringBuilder = StringBuilder(),
  )

  private companion object {
    const val ANTHROPIC_VERSION = "2023-06-01"
  }
}
