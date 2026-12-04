package com.example.data.providers

import java.net.URI
import org.json.JSONObject

object ProviderValidation {
  const val MAX_PROVIDER_NAME_LENGTH = 60
  const val MAX_CONFIG_LABEL_LENGTH = 50
  const val MAX_MODEL_ID_LENGTH = 120
  const val MAX_CUSTOM_HEADERS = 20

  fun validateProviderName(raw: String): Result<String> {
    val trimmed = raw.trim()
    return when {
      trimmed.isEmpty() -> Result.failure(IllegalArgumentException("Provider name is required."))
      trimmed.length > MAX_PROVIDER_NAME_LENGTH ->
        Result.failure(
          IllegalArgumentException("Provider name must be $MAX_PROVIDER_NAME_LENGTH characters or less.")
        )
      trimmed.any { it.isISOControl() } ->
        Result.failure(IllegalArgumentException("Provider name contains invalid control characters."))
      else -> Result.success(trimmed)
    }
  }

  fun validateConfigLabel(raw: String): Result<String> {
    val trimmed = raw.trim()
    return when {
      trimmed.isEmpty() -> Result.failure(IllegalArgumentException("Configuration label is required."))
      trimmed.length > MAX_CONFIG_LABEL_LENGTH ->
        Result.failure(
          IllegalArgumentException("Label must be $MAX_CONFIG_LABEL_LENGTH characters or less.")
        )
      trimmed.any { it.isISOControl() } ->
        Result.failure(IllegalArgumentException("Label contains invalid control characters."))
      else -> Result.success(trimmed)
    }
  }

  fun validateAndNormalizeBaseUrl(raw: String): Result<String> {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("API base URL is required."))
    }
    if (trimmed.any { it.isWhitespace() || it.isISOControl() }) {
      return Result.failure(IllegalArgumentException("API base URL cannot contain spaces or control characters."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrNull()
        ?: return Result.failure(IllegalArgumentException("Enter a valid http:// or https:// URL."))
    val scheme = uri.scheme?.lowercase()
    val host = uri.host
    if (scheme != "https" && scheme != "http") {
      return Result.failure(IllegalArgumentException("API base URL must start with https:// or http://."))
    }
    if (host.isNullOrBlank()) {
      return Result.failure(IllegalArgumentException("API base URL must include a valid host or IP."))
    }
    if (!uri.query.isNullOrBlank() || !uri.fragment.isNullOrBlank()) {
      return Result.failure(
        IllegalArgumentException("API base URL should not include query parameters or fragments.")
      )
    }
    return Result.success(trimmed)
  }

  fun validateModelId(raw: String): Result<String> {
    val trimmed = raw.trim()
    return when {
      trimmed.isEmpty() -> Result.failure(IllegalArgumentException("Model ID is required."))
      trimmed.length > MAX_MODEL_ID_LENGTH ->
        Result.failure(
          IllegalArgumentException("Model ID must be $MAX_MODEL_ID_LENGTH characters or less.")
        )
      trimmed.any { it.isWhitespace() || it.isISOControl() } ->
        Result.failure(IllegalArgumentException("Model ID cannot contain whitespace or control characters."))
      else -> Result.success(trimmed)
    }
  }

  fun validateCustomHeaders(headers: Map<String, String>): Result<Map<String, String>> {
    if (headers.size > MAX_CUSTOM_HEADERS) {
      return Result.failure(IllegalArgumentException("At most $MAX_CUSTOM_HEADERS custom headers are allowed."))
    }
    val cleaned = linkedMapOf<String, String>()
    headers.forEach { (rawName, rawValue) ->
      val name = rawName.trim()
      val value = rawValue.trim()
      if (name.isEmpty()) {
        return Result.failure(IllegalArgumentException("Header name cannot be blank."))
      }
      if (name.any { it.isWhitespace() || it.isISOControl() || it == ':' }) {
        return Result.failure(IllegalArgumentException("Invalid HTTP header name: \"$name\"."))
      }
      if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
        return Result.failure(IllegalArgumentException("Header \"$name\" contains invalid newline characters."))
      }
      cleaned[name] = value
    }
    return Result.success(cleaned)
  }

  fun serializeCustomHeaders(headers: Map<String, String>): String {
    if (headers.isEmpty()) return "{}"
    val obj = JSONObject()
    headers.forEach { (k, v) -> obj.put(k, v) }
    return obj.toString()
  }

  fun deserializeCustomHeaders(json: String?): Map<String, String> {
    if (json.isNullOrBlank() || json == "{}") return emptyMap()
    return runCatching {
      val obj = JSONObject(json)
      val out = linkedMapOf<String, String>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val key = keys.next()
        out[key] = obj.optString(key, "")
      }
      out.toMap()
    }.getOrDefault(emptyMap())
  }

  fun sanitizeMessage(raw: String?, secretToRedact: String? = null): String {
    if (raw.isNullOrBlank()) return ""
    val secrets =
      secretToRedact?.trim()?.takeIf { it.length >= 4 }?.let { listOf(it) } ?: emptyList()
    return com.example.data.diagnostics.SensitiveDataRedactor
      .redact(raw.trim(), secrets)
      .take(360)
  }
}
