package com.example.data.providers.adapters

import com.example.data.providers.ProviderValidation
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class HttpExecutionResponse(
  val code: Int,
  val body: String,
  val latencyMs: Long,
  val contentType: String = "",
  val rateLimitInfo: RateLimitHeaderInfo? = null,
)

sealed interface HttpExecutionResult {
  data class Completed(val response: HttpExecutionResponse) : HttpExecutionResult

  data class TransportFailure(
    val status: ProviderConnectionStatus,
    val category: ProviderErrorCategory,
    val message: String,
    val latencyMs: Long,
  ) : HttpExecutionResult
}

data class NormalizedHttpError(
  val status: ProviderConnectionStatus,
  val category: ProviderErrorCategory,
  val message: String,
)

/**
 * Shared non-logging HTTP transport for AI provider adapters.
 * Guarantees authorization headers and API keys are never logged or leaked in diagnostics,
 * enforces strict response size limits, and cancels in-flight OkHttp calls immediately on coroutine cancellation.
 */
class ProviderHttpExecutor(
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .writeTimeout(20, TimeUnit.SECONDS)
      .build(),
) {
  suspend fun execute(
    url: String,
    method: String,
    headers: Map<String, String>,
    jsonBody: String? = null,
    secretToRedact: String? = null,
  ): HttpExecutionResult =
    withContext(Dispatchers.IO) {
      val startedNs = System.nanoTime()
      var registration: kotlinx.coroutines.DisposableHandle? = null
      try {
        val request = buildRequest(url, method, headers, jsonBody)
        val call = client.newCall(request)
        registration = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        call.execute().use { response ->
          val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
          val bodyText = readLimitedBody(response)
          val contentType = response.header("Content-Type").orEmpty()
          val rateLimitInfo = extractRateLimitHeaderInfo(response)
          HttpExecutionResult.Completed(
            HttpExecutionResponse(
              code = response.code,
              body = bodyText,
              latencyMs = latencyMs,
              contentType = contentType,
              rateLimitInfo = rateLimitInfo,
            )
          )
        }
      } catch (e: Exception) {
        mapExceptionToTransportFailure(e, startedNs, secretToRedact)
      } finally {
        registration?.dispose()
      }
    }

  suspend fun executeStream(
    url: String,
    method: String,
    headers: Map<String, String>,
    jsonBody: String? = null,
    secretToRedact: String? = null,
    onSseLine: suspend (String) -> Unit,
  ): HttpExecutionResult =
    withContext(Dispatchers.IO) {
      val startedNs = System.nanoTime()
      var registration: kotlinx.coroutines.DisposableHandle? = null
      try {
        val request = buildRequest(url, method, headers, jsonBody)
        val call = client.newCall(request)
        registration = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        call.execute().use { response ->
          val contentType = response.header("Content-Type").orEmpty()
          val rateLimitInfo = extractRateLimitHeaderInfo(response)
          val isEventStream = contentType.contains("text/event-stream", ignoreCase = true)
          if (response.code !in 200..299 || !isEventStream) {
            val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            val bodyText = readLimitedBody(response)
            return@use HttpExecutionResult.Completed(
              HttpExecutionResponse(
                code = response.code,
                body = bodyText,
                latencyMs = latencyMs,
                contentType = contentType,
                rateLimitInfo = rateLimitInfo,
              )
            )
          }

          val source = response.body?.byteStream()?.bufferedReader(Charsets.UTF_8)
          val accumulatedRaw = StringBuilder()
          var bytesRead = 0
          if (source != null) {
            source.use { reader ->
              while (true) {
                if (currentCoroutineContext()[Job]?.isActive == false) break
                val line = reader.readLine() ?: break
                bytesRead += line.length + 1
                if (bytesRead > MAX_RESPONSE_CHARS) {
                  return@use HttpExecutionResult.TransportFailure(
                    status = ProviderConnectionStatus.CONNECTION_ERROR,
                    category = ProviderErrorCategory.MALFORMED_RESPONSE,
                    message = "Streaming response exceeded safety limit ($MAX_RESPONSE_CHARS chars).",
                    latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L),
                  )
                }
                if (accumulatedRaw.length < MAX_RECORDED_RAW_CHARS) {
                  accumulatedRaw.appendLine(line)
                }
                onSseLine(line)
              }
            }
          }
          val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
          HttpExecutionResult.Completed(
            HttpExecutionResponse(
              code = response.code,
              body = accumulatedRaw.toString(),
              latencyMs = latencyMs,
              contentType = contentType,
              rateLimitInfo = rateLimitInfo,
            )
          )
        }
      } catch (e: Exception) {
        mapExceptionToTransportFailure(e, startedNs, secretToRedact)
      } finally {
        registration?.dispose()
      }
    }

  private fun buildRequest(
    url: String,
    method: String,
    headers: Map<String, String>,
    jsonBody: String?,
  ): Request {
    val builder = Request.Builder().url(url)
    headers.forEach { (key, value) ->
      if (key.isNotBlank()) {
        builder.header(key, value)
      }
    }
    val body = jsonBody?.toRequestBody(JSON_MEDIA_TYPE)
    when (method.uppercase()) {
      "GET" -> builder.get()
      "POST" -> builder.post(body ?: "{}".toRequestBody(JSON_MEDIA_TYPE))
      else -> builder.method(method, body)
    }
    return builder.build()
  }

  private fun readLimitedBody(response: okhttp3.Response): String {
    val reader = response.body?.charStream() ?: return ""
    reader.use { charReader ->
      val buffer = CharArray(8192)
      val out = StringBuilder()
      while (out.length < MAX_RESPONSE_CHARS) {
        val read = charReader.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_CHARS - out.length))
        if (read <= 0) break
        out.appendRange(buffer, 0, read)
      }
      return out.toString()
    }
  }

  private fun mapExceptionToTransportFailure(
    e: Exception,
    startedNs: Long,
    secretToRedact: String?,
  ): HttpExecutionResult.TransportFailure {
    val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
    return when (e) {
      is IllegalArgumentException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.INVALID_ENDPOINT,
          category = ProviderErrorCategory.INVALID_ENDPOINT,
          message =
            ProviderValidation.sanitizeMessage(
              e.message ?: "Invalid endpoint URL.",
              secretToRedact,
            ),
          latencyMs = latencyMs,
        )
      is UnknownHostException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.INVALID_ENDPOINT,
          category = ProviderErrorCategory.INVALID_ENDPOINT,
          message = "Invalid endpoint: host could not be resolved.",
          latencyMs = latencyMs,
        )
      is SocketTimeoutException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          category = ProviderErrorCategory.NETWORK,
          message = "Connection timed out while contacting provider.",
          latencyMs = latencyMs,
        )
      is ConnectException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          category = ProviderErrorCategory.NETWORK,
          message = "Unable to connect to endpoint (${ProviderValidation.sanitizeMessage(e.message, secretToRedact)}).",
          latencyMs = latencyMs,
        )
      is SSLException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          category = ProviderErrorCategory.NETWORK,
          message = "TLS/SSL handshake failed: ${ProviderValidation.sanitizeMessage(e.message, secretToRedact)}",
          latencyMs = latencyMs,
        )
      is IOException ->
        HttpExecutionResult.TransportFailure(
          status = ProviderConnectionStatus.CONNECTION_ERROR,
          category = ProviderErrorCategory.NETWORK,
          message =
            ProviderValidation.sanitizeMessage(
              e.message ?: "Network error communicating with provider.",
              secretToRedact,
            ),
          latencyMs = latencyMs,
        )
      else -> throw e
    }
  }

  companion object {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    const val MAX_RESPONSE_CHARS = 1_500_000
    private const val MAX_RECORDED_RAW_CHARS = 250_000

    fun extractRateLimitHeaderInfo(
      response: okhttp3.Response,
      nowEpochMs: Long = System.currentTimeMillis(),
    ): RateLimitHeaderInfo? {
      val retryAfterRaw = response.header("Retry-After")?.trim()
      val retryAfterSeconds = retryAfterRaw?.toLongOrNull()?.coerceAtLeast(0L)
      val retryAfterEpochMs =
        retryAfterSeconds?.let { nowEpochMs + it * 1_000L }

      val remainingRequests =
        response.header("x-ratelimit-remaining-requests")?.trim()?.toIntOrNull()
          ?: response.header("anthropic-ratelimit-requests-remaining")?.trim()?.toIntOrNull()
      val remainingTokens =
        response.header("x-ratelimit-remaining-tokens")?.trim()?.toIntOrNull()
          ?: response.header("anthropic-ratelimit-tokens-remaining")?.trim()?.toIntOrNull()

      val resetHeader =
        response.header("x-ratelimit-reset-requests")?.trim()
          ?: response.header("anthropic-ratelimit-requests-reset")?.trim()
          ?: response.header("x-ratelimit-reset-tokens")?.trim()
      val parsedResetEpoch =
        parseResetHeaderToEpochMs(resetHeader, nowEpochMs) ?: retryAfterEpochMs

      if (
        retryAfterSeconds == null &&
          remainingRequests == null &&
          remainingTokens == null &&
          parsedResetEpoch == null
      ) {
        return null
      }
      return RateLimitHeaderInfo(
        retryAfterSeconds = retryAfterSeconds,
        retryAfterEpochMs = retryAfterEpochMs,
        remainingRequests = remainingRequests,
        remainingTokens = remainingTokens,
        resetEpochMs = parsedResetEpoch,
      )
    }

    private fun parseResetHeaderToEpochMs(raw: String?, nowEpochMs: Long): Long? {
      val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
      value.toLongOrNull()?.let { num ->
        return if (num > 1_000_000_000_000L) num
        else if (num > 1_000_000_000L) num * 1_000L
        else nowEpochMs + num.coerceAtLeast(0L) * 1_000L
      }
      // Duration format like "1m30s", "2s", "500ms"
      val durationRegex = Regex("""^(?:(\d+)m)?(?:(\d+)s)?(?:(\d+)ms)?$""", RegexOption.IGNORE_CASE)
      val match = durationRegex.matchEntire(value)
      if (match != null && (match.groupValues[1].isNotEmpty() || match.groupValues[2].isNotEmpty() || match.groupValues[3].isNotEmpty())) {
        val mins = match.groupValues[1].toLongOrNull() ?: 0L
        val secs = match.groupValues[2].toLongOrNull() ?: 0L
        val ms = match.groupValues[3].toLongOrNull() ?: 0L
        return nowEpochMs + mins * 60_000L + secs * 1_000L + ms
      }
      return runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrNull()
    }

    fun extractApiErrorDetail(body: String, secretToRedact: String?): String? {
      if (body.isBlank()) return null
      val parsed =
        runCatching {
            val root = JSONObject(body)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotBlank() }
              ?: root.optString("message").takeIf { it.isNotBlank() }
              ?: root.optString("detail").takeIf { it.isNotBlank() }
          }
          .getOrNull()
      val raw = parsed ?: body.take(240)
      return ProviderValidation.sanitizeMessage(raw, secretToRedact).takeIf { it.isNotBlank() }
    }

    fun isUnsupportedToolCallingError(code: Int, detail: String?): Boolean {
      if (code !in setOf(400, 422)) return false
      val lower = detail.orEmpty().lowercase()
      val mentionsTools =
        lower.contains("tool") || lower.contains("function_call") || lower.contains("function call") || lower.contains("functions")
      val mentionsUnsupported =
        lower.contains("not support") ||
          lower.contains("unsupported") ||
          lower.contains("unknown field") ||
          lower.contains("unrecognized") ||
          lower.contains("not allowed") ||
          lower.contains("invalid parameter")
      return mentionsTools && mentionsUnsupported
    }

    fun isUnsupportedStreamingError(code: Int, detail: String?): Boolean {
      if (code !in setOf(400, 422)) return false
      val lower = detail.orEmpty().lowercase()
      return lower.contains("stream") &&
        (lower.contains("not support") ||
          lower.contains("unsupported") ||
          lower.contains("unrecognized") ||
          lower.contains("must be false"))
    }

    fun normalizeHttpError(
      code: Int,
      body: String,
      secretToRedact: String?,
      hadModelInRequest: Boolean,
    ): NormalizedHttpError {
      val detail = extractApiErrorDetail(body, secretToRedact)
      val lowerDetail = detail.orEmpty().lowercase()
      val mentionsModelMissing =
        lowerDetail.contains("model") &&
          (lowerDetail.contains("not found") ||
            lowerDetail.contains("does not exist") ||
            lowerDetail.contains("unavailable") ||
            lowerDetail.contains("invalid model") ||
            lowerDetail.contains("unknown model") ||
            lowerDetail.contains("not supported"))
      val mentionsContextLimit =
        lowerDetail.contains("context length") ||
          lowerDetail.contains("context_length") ||
          lowerDetail.contains("maximum context") ||
          lowerDetail.contains("too many tokens") ||
          lowerDetail.contains("token limit") ||
          lowerDetail.contains("prompt is too long") ||
          lowerDetail.contains("exceeds the maximum")

      return when {
        code == 401 || code == 403 ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.AUTH_ERROR,
            category = ProviderErrorCategory.AUTHENTICATION,
            message = detail?.let { "Authentication failed ($code): $it" } ?: "Authentication failed ($code).",
          )
        code == 429 ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.RATE_LIMITED,
            category = ProviderErrorCategory.RATE_LIMIT,
            message = detail?.let { "Rate limited ($code): $it" } ?: "Rate limited by provider (HTTP 429).",
          )
        code == 400 && mentionsContextLimit ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.CONNECTED,
            category = ProviderErrorCategory.CONTEXT_LENGTH,
            message = detail?.let { "Context length exceeded ($code): $it" }
              ?: "Request exceeded the model's context length limit.",
          )
        code == 404 && (mentionsModelMissing || (hadModelInRequest && lowerDetail.contains("model"))) ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
            category = ProviderErrorCategory.MODEL_UNAVAILABLE,
            message = detail?.let { "Model unavailable ($code): $it" } ?: "Requested model was not found ($code).",
          )
        code == 404 ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.INVALID_ENDPOINT,
            category = ProviderErrorCategory.INVALID_ENDPOINT,
            message = detail?.let { "Invalid endpoint ($code): $it" } ?: "Endpoint not found (HTTP 404).",
          )
        code == 400 && mentionsModelMissing ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.MODEL_UNAVAILABLE,
            category = ProviderErrorCategory.MODEL_UNAVAILABLE,
            message = detail?.let { "Model unavailable ($code): $it" } ?: "Requested model is unavailable ($code).",
          )
        code in 500..599 ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.UNAVAILABLE,
            category = ProviderErrorCategory.PROVIDER_UNAVAILABLE,
            message = detail?.let { "Provider temporarily unavailable ($code): $it" }
              ?: "Provider temporarily unavailable (HTTP $code).",
          )
        else ->
          NormalizedHttpError(
            status = ProviderConnectionStatus.CONNECTION_ERROR,
            category = ProviderErrorCategory.UNKNOWN,
            message = detail?.let { "HTTP $code: $it" } ?: "Unexpected provider response (HTTP $code).",
          )
      }
    }
  }
}
