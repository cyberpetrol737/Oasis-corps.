package com.example.data.providers.adapters

import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderUsageMetadata
import org.json.JSONArray
import org.json.JSONObject

class GoogleGeminiAdapter(
  private val httpExecutor: ProviderHttpExecutor = ProviderHttpExecutor(),
) : ProviderApiAdapter {
  override val adapterType: ProviderAdapterType = ProviderAdapterType.GOOGLE_GEMINI
  override val supportsStreaming: Boolean = true
  override val supportsNativeToolCalling: Boolean = true

  override suspend fun testConnection(
    config: ProviderApiConfig,
    apiKey: String?,
    modelId: String?,
  ): ProviderTestResult {
    val targetModel =
      (modelId?.trim()?.takeIf { it.isNotEmpty() } ?: config.defaultModelId?.trim())
        ?.removePrefix("models/")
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
            if (validJson == null || !validJson.has("models")) {
              ProviderTestResult(
                status = ProviderConnectionStatus.INVALID_ENDPOINT,
                errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
                message = "Endpoint returned HTTP ${resp.code}, but payload is not a valid Gemini /models response.",
                latencyMs = resp.latencyMs,
              )
            } else {
              ProviderTestResult(
                status = ProviderConnectionStatus.CONNECTED,
                errorCategory = null,
                message = "Connection successful via Gemini /models (no test model selected yet).",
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

    val url = resolveGenerateContentUrl(config.baseUrl, targetModel)
    val payload =
      JSONObject()
        .put(
          "contents",
          JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "ping")))),
        )
        .put("generationConfig", JSONObject().put("maxOutputTokens", 1))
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
          val valid = parsed != null && parsed.has("candidates")
          if (!valid) {
            ProviderTestResult(
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message = "Endpoint responded HTTP ${resp.code}, but payload is missing Gemini 'candidates'.",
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
          val modelsArray = root?.optJSONArray("models")
          if (modelsArray == null) {
            ProviderDiscoveryResult(
              success = false,
              status = ProviderConnectionStatus.INVALID_ENDPOINT,
              errorCategory = ProviderErrorCategory.INVALID_ENDPOINT,
              message = "Gemini model discovery returned HTTP ${resp.code}, but no 'models' array was present.",
              latencyMs = resp.latencyMs,
              rateLimitInfo = resp.rateLimitInfo,
            )
          } else {
            val seen = linkedSetOf<String>()
            val models = mutableListOf<DiscoveredModelInfo>()
            for (i in 0 until modelsArray.length()) {
              val item = modelsArray.optJSONObject(i) ?: continue
              val rawName = item.optString("name").trim()
              val id = rawName.removePrefix("models/")
              if (id.isNotEmpty() && seen.add(id)) {
                val methods = mutableListOf<String>()
                val methodsJson = item.optJSONArray("supportedGenerationMethods")
                if (methodsJson != null) {
                  for (j in 0 until methodsJson.length()) {
                    methods += methodsJson.optString(j)
                  }
                }
                val capabilities = mutableListOf<ModelCapability>()
                if ("generateContent" in methods) {
                  capabilities += ModelCapability.CHAT
                  capabilities += ModelCapability.TOOLS
                }
                if ("streamGenerateContent" in methods) capabilities += ModelCapability.STREAMING
                val inputLimit = item.optInt("inputTokenLimit", 0).takeIf { it > 0 }
                val display = item.optString("displayName").trim().takeIf { it.isNotEmpty() } ?: id
                models +=
                  DiscoveredModelInfo(
                    modelId = id,
                    displayName = display,
                    capabilities = capabilities,
                    contextWindowTokens = inputLimit,
                  )
              }
            }
            ProviderDiscoveryResult(
              success = true,
              models = models,
              status = ProviderConnectionStatus.CONNECTED,
              message = "Discovered ${models.size} model(s) from Gemini API.",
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
    val normalizedModel = request.modelId.trim().removePrefix("models/")
    if (normalizedModel.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
        errorCategory = ProviderErrorCategory.VALIDATION,
        errorMessage = "No model selected for Gemini completion.",
      )
    }

    val url = resolveGenerateContentUrl(config.baseUrl, normalizedModel)
    val headers = buildHeaders(config, apiKey)
    val payload = buildGeneratePayload(request)

    return when (val result = httpExecutor.execute(url, "POST", headers, payload, apiKey)) {
      is HttpExecutionResult.TransportFailure ->
        ProviderChatResult(
          success = false,
          status = result.status,
          errorCategory = result.category,
          errorMessage = result.message,
          latencyMs = result.latencyMs,
          modelUsed = normalizedModel,
        )
      is HttpExecutionResult.Completed ->
        handleCompletedResponse(
          resp = result.response,
          apiKey = apiKey,
          normalizedModel = normalizedModel,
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
    val normalizedModel = request.modelId.trim().removePrefix("models/")
    if (normalizedModel.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
        errorCategory = ProviderErrorCategory.VALIDATION,
        errorMessage = "No model selected for Gemini completion.",
      )
    }

    val url = resolveStreamGenerateContentUrl(config.baseUrl, normalizedModel)
    val headers = buildHeaders(config, apiKey).toMutableMap().apply {
      put("Accept", "text/event-stream")
    }
    val payload = buildGeneratePayload(request)

    val replyBuilder = StringBuilder()
    val collectedToolCalls = mutableListOf<ProviderToolCallRequest>()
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
            errObj.optString("message").takeIf { it.isNotBlank() } ?: "Gemini streaming error."
          return@executeStream
        }

        extractGeminiUsage(chunk)?.let { parsedUsage ->
          streamUsage = parsedUsage
        }

        val parsed = parseCandidateResponse(chunk, collectedToolCalls.size)
        if (parsed.hasThought) {
          onPhase(ProviderStreamPhase.THINKING)
        }
        if (parsed.finishReason != null) {
          finishReason = parsed.finishReason
        }
        if (parsed.text.isNotEmpty()) {
          onPhase(ProviderStreamPhase.RESPONDING)
          replyBuilder.append(parsed.text)
          onTextDelta(parsed.text)
        }
        if (parsed.toolCalls.isNotEmpty()) {
          onPhase(ProviderStreamPhase.TOOL_CALLING)
          collectedToolCalls += parsed.toolCalls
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
          modelUsed = normalizedModel,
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
            modelUsed = normalizedModel,
            rateLimitInfo = resp.rateLimitInfo,
          )
        }

        val isSse = resp.contentType.contains("text/event-stream", ignoreCase = true)
        if (!isSse) {
          val fallback =
            handleCompletedResponse(
              resp = resp,
              apiKey = apiKey,
              normalizedModel = normalizedModel,
              streamingUsed = false,
            )
          if (fallback.success && fallback.replyText.isNotEmpty()) {
            onPhase(ProviderStreamPhase.RESPONDING)
            onTextDelta(fallback.replyText)
          }
          return fallback
        }

        if (streamApiError != null && replyBuilder.isEmpty() && collectedToolCalls.isEmpty()) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.CONNECTION_ERROR,
            errorCategory = ProviderErrorCategory.UNKNOWN,
            errorMessage = streamApiError,
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = normalizedModel,
          )
        }

        val finalReply = replyBuilder.toString()
        if (!receivedAnyChunk || (malformedChunks > 0 && finalReply.isBlank() && collectedToolCalls.isEmpty())) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
            errorMessage =
              if (malformedChunks > 0) "Gemini stream returned malformed SSE JSON chunks."
              else "Gemini stream closed without returning any candidate chunks.",
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = normalizedModel,
          )
        }

        if (finalReply.isBlank() && collectedToolCalls.isEmpty()) {
          return ProviderChatResult(
            success = false,
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
            errorMessage =
              "Gemini stream responded HTTP ${resp.code}, but returned no candidate text or function calls.",
            streamingUsed = true,
            latencyMs = resp.latencyMs,
            modelUsed = normalizedModel,
          )
        }

        ProviderChatResult(
          success = true,
          replyText = finalReply,
          toolCalls = collectedToolCalls,
          finishReason = finishReason,
          streamingUsed = true,
          status = ProviderConnectionStatus.CONNECTED,
          latencyMs = resp.latencyMs,
          modelUsed = normalizedModel,
          usage = streamUsage,
          rateLimitInfo = resp.rateLimitInfo,
        )
      }
    }
  }

  private fun buildGeneratePayload(request: ProviderChatRequest): String {
    val mergedTurns = mutableListOf<Pair<String, JSONArray>>()

    fun appendPart(role: String, part: JSONObject) {
      val last = mergedTurns.lastOrNull()
      if (last != null && last.first == role) {
        last.second.put(part)
      } else {
        mergedTurns += role to JSONArray().put(part)
      }
    }

    request.messages.forEach { msg ->
      val lower = msg.role.lowercase()
      when {
        lower == "tool" -> {
          val parsedResult =
            runCatching { JSONObject(msg.content) }
              .getOrElse { JSONObject().put("result", msg.content) }
          val fnRespPart =
            JSONObject()
              .put(
                "functionResponse",
                JSONObject()
                  .put("name", msg.toolName?.takeIf { it.isNotBlank() } ?: "workspace_tool")
                  .put("response", parsedResult),
              )
          appendPart("user", fnRespPart)
        }
        lower == "assistant" || lower == "model" -> {
          if (msg.content.isNotBlank()) {
            appendPart("model", JSONObject().put("text", msg.content))
          }
          msg.toolCalls.forEach { tc ->
            val argsObj = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
            appendPart(
              "model",
              JSONObject()
                .put(
                  "functionCall",
                  JSONObject().put("name", tc.name).put("args", argsObj),
                ),
            )
          }
          if (msg.content.isBlank() && msg.toolCalls.isEmpty()) {
            appendPart("model", JSONObject().put("text", ""))
          }
        }
        else -> {
          appendPart("user", JSONObject().put("text", msg.content))
        }
      }
    }

    val contentsJson = JSONArray()
    mergedTurns.forEach { (role, parts) ->
      contentsJson.put(JSONObject().put("role", role).put("parts", parts))
    }

    val payloadObj =
      JSONObject()
        .put("contents", contentsJson)
        .put(
          "generationConfig",
          JSONObject()
            .put("temperature", request.temperature)
            .put("maxOutputTokens", request.maxTokens),
        )
    if (request.systemPrompt.isNotBlank()) {
      payloadObj.put(
        "systemInstruction",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.systemPrompt))),
      )
    }

    if (request.tools.isNotEmpty()) {
      val declarations = JSONArray()
      request.tools.forEach { spec ->
        val schema =
          runCatching { sanitizeGeminiSchema(JSONObject(spec.parametersJsonSchema)) }
            .getOrDefault(JSONObject().put("type", "object"))
        declarations.put(
          JSONObject()
            .put("name", spec.name)
            .put("description", spec.description)
            .put("parameters", schema)
        )
      }
      payloadObj.put(
        "tools",
        JSONArray().put(JSONObject().put("functionDeclarations", declarations)),
      )
    }

    return payloadObj.toString()
  }

  private fun sanitizeGeminiSchema(obj: JSONObject): JSONObject {
    val clean = JSONObject()
    val keys = obj.keys()
    while (keys.hasNext()) {
      val key = keys.next()
      if (key == "additionalProperties" || key == "\$schema") continue
      val value = obj.opt(key)
      when (value) {
        is JSONObject -> clean.put(key, sanitizeGeminiSchema(value))
        else -> clean.put(key, value)
      }
    }
    return clean
  }

  private fun handleCompletedResponse(
    resp: HttpExecutionResponse,
    apiKey: String?,
    normalizedModel: String,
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
        modelUsed = normalizedModel,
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
          "Gemini endpoint responded HTTP ${resp.code}, but returned malformed non-JSON content.",
        latencyMs = resp.latencyMs,
        modelUsed = normalizedModel,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    val usage = extractGeminiUsage(root)
    val parsed = parseCandidateResponse(root, callOffset = 0)
    if (parsed.text.isBlank() && parsed.toolCalls.isEmpty()) {
      return ProviderChatResult(
        success = false,
        status = ProviderConnectionStatus.INVALID_ENDPOINT,
        errorCategory = ProviderErrorCategory.MALFORMED_RESPONSE,
        errorMessage =
          "Gemini endpoint responded HTTP ${resp.code}, but returned no candidate text or function calls.",
        latencyMs = resp.latencyMs,
        modelUsed = normalizedModel,
        usage = usage,
        rateLimitInfo = resp.rateLimitInfo,
      )
    }

    return ProviderChatResult(
      success = true,
      replyText = parsed.text,
      toolCalls = parsed.toolCalls,
      finishReason = parsed.finishReason,
      streamingUsed = streamingUsed,
      status = ProviderConnectionStatus.CONNECTED,
      latencyMs = resp.latencyMs,
      modelUsed = normalizedModel,
      usage = usage,
      rateLimitInfo = resp.rateLimitInfo,
    )
  }

  private fun extractGeminiUsage(root: JSONObject): ProviderUsageMetadata? {
    val usage = root.optJSONObject("usageMetadata") ?: return null
    val input =
      if (usage.has("promptTokenCount") && !usage.isNull("promptTokenCount")) {
        usage.optInt("promptTokenCount")
      } else null
    val output =
      if (usage.has("candidatesTokenCount") && !usage.isNull("candidatesTokenCount")) {
        usage.optInt("candidatesTokenCount")
      } else null
    val total =
      if (usage.has("totalTokenCount") && !usage.isNull("totalTokenCount")) {
        usage.optInt("totalTokenCount")
      } else if (input != null && output != null) {
        input + output
      } else null
    val cached =
      if (usage.has("cachedContentTokenCount") && !usage.isNull("cachedContentTokenCount")) {
        usage.optInt("cachedContentTokenCount")
      } else null
    if (input == null && output == null && total == null) return null
    return ProviderUsageMetadata(
      inputTokens = input,
      outputTokens = output,
      totalTokens = total,
      cachedTokens = cached,
    )
  }

  private data class ParsedGeminiChunk(
    val text: String,
    val toolCalls: List<ProviderToolCallRequest>,
    val finishReason: String?,
    val hasThought: Boolean,
  )

  private fun parseCandidateResponse(root: JSONObject, callOffset: Int): ParsedGeminiChunk {
    val candidates = root.optJSONArray("candidates")
    val firstCandidate = candidates?.optJSONObject(0)
    val finishReason =
      firstCandidate?.optString("finishReason")?.takeIf { it.isNotBlank() && it != "null" }
    val parts = firstCandidate?.optJSONObject("content")?.optJSONArray("parts")
    val textBuilder = StringBuilder()
    val toolCalls = mutableListOf<ProviderToolCallRequest>()
    var hasThought = false

    if (parts != null) {
      for (i in 0 until parts.length()) {
        val part = parts.optJSONObject(i) ?: continue
        val isThought = part.optBoolean("thought", false)
        if (isThought) {
          hasThought = true
          continue
        }
        if (part.has("text") && !part.isNull("text")) {
          val piece = part.optString("text")
          if (piece.isNotEmpty()) textBuilder.append(piece)
        }
        val fnCall = part.optJSONObject("functionCall")
        if (fnCall != null) {
          val name = fnCall.optString("name").trim()
          if (name.isNotEmpty()) {
            val argsJson = fnCall.optJSONObject("args")?.toString() ?: "{}"
            toolCalls +=
              ProviderToolCallRequest(
                id = "gemini_call_${callOffset + toolCalls.size}",
                name = name,
                argumentsJson = argsJson,
              )
          }
        }
      }
    }

    return ParsedGeminiChunk(
      text = textBuilder.toString(),
      toolCalls = toolCalls,
      finishReason = finishReason,
      hasThought = hasThought,
    )
  }

  private fun buildHeaders(config: ProviderApiConfig, apiKey: String?): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    headers["Content-Type"] = "application/json"
    if (!apiKey.isNullOrBlank()) {
      headers["x-goog-api-key"] = apiKey.trim()
    }
    config.customHeaders.forEach { (k, v) -> headers[k] = v }
    return headers
  }

  private fun resolveModelsUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return if (clean.endsWith("/models")) clean else "$clean/models"
  }

  private fun resolveGenerateContentUrl(baseUrl: String, modelId: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    val normalizedModel = modelId.removePrefix("models/")
    return "$clean/models/$normalizedModel:generateContent"
  }

  private fun resolveStreamGenerateContentUrl(baseUrl: String, modelId: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    val normalizedModel = modelId.removePrefix("models/")
    return "$clean/models/$normalizedModel:streamGenerateContent?alt=sse"
  }
}
