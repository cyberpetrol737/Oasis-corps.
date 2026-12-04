package com.example.data.security

/**
 * Single policy governing sensitive/secret workspace files that must never be exposed
 * to external AI models, exported into portable ZIP archives, staged into Git commits,
 * or bundled into public web deployments.
 */
object SecretFilePolicy {

  private val allowedEnvTemplates =
    setOf(
      ".env.example",
      ".env.sample",
      ".env.template",
      ".env.schema",
      ".env.dist",
    )

  private val secretExtensions =
    setOf(
      "jks",
      "keystore",
      "p12",
      "pfx",
      "pem",
      "key",
      "p8",
      "der",
      "mobileprovision",
    )

  private val secretExactNames =
    setOf(
      "keystore.properties",
      "signing.properties",
      "google-services-private.json",
      "id_rsa",
      "id_dsa",
      "id_ecdsa",
      "id_ed25519",
      "id_rsa.pub",
      ".npmrc",
      ".pypirc",
      ".netrc",
    )

  fun isSecretFilePath(rawPath: String): Boolean {
    val normalized = rawPath.replace('\\', '/').trim().trimStart('/')
    if (normalized.isEmpty()) return false
    val lower = normalized.lowercase()
    val segments = lower.split('/')
    val fileName = segments.lastOrNull().orEmpty()

    if (segments.any { it == ".oasis_vault" }) return true

    if (fileName == ".env") return true
    if (fileName.startsWith(".env.") && fileName !in allowedEnvTemplates) {
      return true
    }

    if (fileName in secretExactNames) return true

    val ext = fileName.substringAfterLast('.', "")
    if (ext in secretExtensions) return true

    if (
      fileName.endsWith(".json") &&
        (fileName.contains("service-account") ||
          fileName.contains("service_account") ||
          fileName.contains("firebase-adminsdk") ||
          fileName.contains("client_secret"))
    ) {
      return true
    }

    return false
  }

  fun secretBlockReason(path: String): String =
    "Blocked secret/credential file '$path' by Oasis SecretFilePolicy (.env, keystores, and private keys cannot be read by AI, exported in ZIPs, committed to Git, or deployed)."
}
