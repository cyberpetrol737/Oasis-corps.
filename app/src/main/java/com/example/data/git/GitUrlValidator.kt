package com.example.data.git

import java.net.URI

/**
 * Validates Git remote URLs and GitHub API endpoints while preventing embedded
 * credentials in URLs or secret leakage in logs/errors.
 */
object GitUrlValidator {

  fun validateRemoteUrl(rawUrl: String): Result<String> {
    val trimmed = rawUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Repository URL cannot be empty."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrElse {
        return Result.failure(IllegalArgumentException("Malformed repository URL."))
      }
    if (!uri.userInfo.isNullOrBlank()) {
      return Result.failure(
        SecurityException(
          "Do not embed tokens or passwords in repository URLs. Connect GitHub authentication securely instead."
        )
      )
    }
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("Repository URL must include a valid host."))
    }
    val isLoopback = host == "127.0.0.1" || host == "localhost"
    return when {
      scheme == "https" -> Result.success(trimmed)
      scheme == "http" && isLoopback -> Result.success(trimmed)
      else ->
        Result.failure(
          IllegalArgumentException(
            "Only HTTPS repository URLs are allowed (or http://127.0.0.1 / http://localhost for local testing)."
          )
        )
    }
  }

  fun validateEndpointBaseUrl(rawUrl: String, label: String): Result<String> {
    val trimmed = rawUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("$label cannot be empty."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrElse {
        return Result.failure(IllegalArgumentException("Malformed $label URL."))
      }
    if (!uri.userInfo.isNullOrBlank()) {
      return Result.failure(SecurityException("$label URL cannot contain embedded credentials."))
    }
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("$label URL must include a valid host."))
    }
    val isLoopback = host == "127.0.0.1" || host == "localhost"
    return when {
      scheme == "https" -> Result.success(trimmed)
      scheme == "http" && isLoopback -> Result.success(trimmed)
      else ->
        Result.failure(
          IllegalArgumentException("$label must use HTTPS (or loopback HTTP for local tests).")
        )
    }
  }

  fun extractRepoFullName(remoteUrl: String): String? {
    val uri = runCatching { URI(remoteUrl.trim()) }.getOrNull() ?: return null
    val path = uri.path?.trim('/')?.removeSuffix(".git") ?: return null
    val parts = path.split('/').filter { it.isNotBlank() }
    return if (parts.size >= 2) "${parts[parts.size - 2]}/${parts[parts.size - 1]}" else null
  }

  fun sanitizeRepositoryNameFromUrl(remoteUrl: String): String {
    val full = extractRepoFullName(remoteUrl)
    val raw = full?.substringAfterLast('/') ?: remoteUrl.substringAfterLast('/').removeSuffix(".git")
    return raw.ifBlank { "Cloned Repo" }.take(60)
  }

  fun redactSecrets(text: String, secrets: List<String> = emptyList()): String {
    var sanitized = text
    secrets
      .filter { it.isNotBlank() && it.length >= 4 }
      .forEach { secret ->
        sanitized = sanitized.replace(secret, "••••REDACTED••••")
      }
    sanitized =
      sanitized.replace(
        Regex("""Bearer\s+[A-Za-z0-9._\-+/=]+""", RegexOption.IGNORE_CASE),
        "Bearer ••••REDACTED••••",
      )
    sanitized =
      sanitized.replace(
        Regex("""token\s+[A-Za-z0-9._\-+/=]+""", RegexOption.IGNORE_CASE),
        "token ••••REDACTED••••",
      )
    sanitized =
      sanitized.replace(
        Regex("""(ghp_|gho_|github_pat_)[A-Za-z0-9_]+"""),
        "••••REDACTED_GITHUB_TOKEN••••",
      )
    sanitized =
      sanitized.replace(
        Regex("""https?://[^:@/\s]+:[^@/\s]+@"""),
        "https://••••:••••@",
      )
    return sanitized
  }
}
