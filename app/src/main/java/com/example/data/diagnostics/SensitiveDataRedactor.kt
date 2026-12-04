package com.example.data.diagnostics

/**
 * Redacts API keys, tokens, signing secrets, and credential assignments from diagnostics,
 * build logs, test traces, and AI debugging prompts before UI display or persistence.
 */
object SensitiveDataRedactor {

  private val tokenPatterns =
    listOf(
      Regex("""sk-ant-[A-Za-z0-9_\-]{10,}"""),
      Regex("""sk-proj-[A-Za-z0-9_\-]{10,}"""),
      Regex("""sk-[A-Za-z0-9_\-]{12,}"""),
      Regex("""AIza[0-9A-Za-z_\-]{18,}"""),
      Regex("""ghp_[A-Za-z0-9]{16,}"""),
      Regex("""gho_[A-Za-z0-9]{16,}"""),
      Regex("""ghu_[A-Za-z0-9]{16,}"""),
      Regex("""ghs_[A-Za-z0-9]{16,}"""),
      Regex("""github_pat_[A-Za-z0-9_]{16,}"""),
      Regex("""xox[baprs]-[A-Za-z0-9\-]{10,}"""),
      Regex("""(?i)(Bearer|Token|Basic)\s+[A-Za-z0-9._\-+/=]{8,}"""),
    )

  private val urlUserInfoPattern =
    Regex("""(?i)(https?://)([^:@/\s]+):([^@/\s]+)@""")

  private val headerPattern =
    Regex("""(?i)\b(authorization|x-api-key|x-goog-api-key)\b(\s*[:=]\s*)([^\r\n,;]{5,})""")

  private val assignmentPattern =
    Regex(
      """(?i)(["']?\b(?:api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|secret|token|password|passwd|storePassword|keyPassword|private[_-]?key|auth[_-]?token)\b["']?)(\s*[:=]\s*["']?)([^\s"',;}{]{5,})(["']?)"""
    )

  fun redact(
    text: String,
    knownSecrets: Collection<String> = emptyList(),
  ): String {
    if (text.isEmpty()) return text
    var sanitized = text

    knownSecrets
      .asSequence()
      .map { it.trim() }
      .filter { it.length >= 6 }
      .sortedByDescending { it.length }
      .distinct()
      .forEach { secret ->
        if (sanitized.contains(secret)) {
          sanitized = sanitized.replace(secret, "[REDACTED_SECRET]")
        }
      }

    sanitized =
      urlUserInfoPattern.replace(sanitized) { match ->
        "${match.groupValues[1]}${match.groupValues[2]}:[REDACTED_TOKEN]@"
      }

    tokenPatterns.forEach { regex ->
      sanitized =
        regex.replace(sanitized) { match ->
          val raw = match.value
          when {
            raw.startsWith("Bearer ", ignoreCase = true) -> "Bearer [REDACTED_TOKEN]"
            raw.startsWith("Token ", ignoreCase = true) -> "Token [REDACTED_TOKEN]"
            raw.startsWith("Basic ", ignoreCase = true) -> "Basic [REDACTED_TOKEN]"
            else -> "[REDACTED_TOKEN]"
          }
        }
    }

    sanitized =
      headerPattern.replace(sanitized) { match ->
        "${match.groupValues[1]}${match.groupValues[2]}[REDACTED_TOKEN]"
      }

    sanitized =
      assignmentPattern.replace(sanitized) { match ->
        val key = match.groupValues[1]
        val sep = match.groupValues[2]
        val quoteEnd = match.groupValues[4]
        "$key$sep[REDACTED]$quoteEnd"
      }

    return sanitized
  }

  /**
   * Detects likely hardcoded credentials in source/config lines without exposing the secret value.
   */
  fun detectHardcodedCredentialReason(line: String): String? {
    val trimmed = line.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("*")) {
      return null
    }
    for (pattern in tokenPatterns) {
      if (pattern.containsMatchIn(trimmed)) {
        return "Detected token-like credential pattern in source/configuration."
      }
    }
    val assignMatch = assignmentPattern.find(trimmed)
    if (assignMatch != null) {
      val value = assignMatch.groupValues[3]
      val looksPlaceholder =
        value.equals("placeholder", ignoreCase = true) ||
          value.equals("changeme", ignoreCase = true) ||
          value.equals("your_api_key", ignoreCase = true) ||
          value.startsWith("YOUR_", ignoreCase = true) ||
          value.startsWith("REDACTED", ignoreCase = true) ||
          value.startsWith("BuildConfig.", ignoreCase = true) ||
          value.startsWith("process.env.", ignoreCase = true) ||
          value.startsWith("System.getenv", ignoreCase = true) ||
          value.contains("example", ignoreCase = true) ||
          value.startsWith("<") && value.endsWith(">")
      if (!looksPlaceholder && value.length >= 8) {
        return "Detected potential hardcoded \"${assignMatch.groupValues[1]}\" literal in workspace file."
      }
    }
    return null
  }
}
