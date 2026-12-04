package com.example.data.mcp.presets

import android.net.Uri
import android.util.Base64
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.McpPresetId
import com.example.domain.model.PendingOAuthRequest
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class InstagramOAuthEndpoints(
  val authorizationEndpoint: String = "https://www.instagram.com/oauth/authorize",
  val shortLivedTokenEndpoint: String = "https://api.instagram.com/oauth/access_token",
  val longLivedExchangeEndpoint: String = "https://graph.instagram.com/access_token",
  val longLivedRefreshEndpoint: String = "https://graph.instagram.com/refresh_access_token",
  val revokeEndpoint: String? = null,
  val allowLoopbackHttp: Boolean = false,
)

data class InstagramOAuthTokenResult(
  val accessToken: String,
  val tokenType: String,
  val expiresInSeconds: Long,
  val instagramUserId: String?,
  val grantedScopes: Set<String>,
  val isLongLived: Boolean,
)

private data class PendingInstagramOAuthTransaction(
  val clientId: String,
  val redirectUri: String,
  val state: String,
  val requestedScopes: Set<String>,
  val createdAtEpochMs: Long,
)

/**
 * Official Meta "Instagram API with Instagram Login" OAuth 2.0 client:
 * 1. Authorize URL -> https://www.instagram.com/oauth/authorize?client_id=...&redirect_uri=...&response_type=code&scope=instagram_business_...&state=...
 * 2. Code -> Short-lived User Token via POST https://api.instagram.com/oauth/access_token
 * 3. Short-lived -> Long-lived 60-day User Token via GET https://graph.instagram.com/access_token?grant_type=ig_exchange_token
 * 4. Long-lived Token Refresh via GET https://graph.instagram.com/refresh_access_token?grant_type=ig_refresh_token
 *
 * Security invariants:
 * - Requires Meta App ID + Meta App Secret stored exclusively in Keystore vault (never asks for Instagram password).
 * - Validates CSRF state on callback and rejects missing/mismatched state.
 * - Redacts tokens and client_secret from all error paths.
 */
class InstagramOAuthClient(
  private val endpoints: InstagramOAuthEndpoints = InstagramOAuthEndpoints(),
  private val okHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .writeTimeout(25, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
) {
  private val random = SecureRandom()
  @Volatile private var pendingTransaction: PendingInstagramOAuthTransaction? = null

  fun createAuthorizationRequest(
    clientId: String,
    hasClientSecret: Boolean,
    redirectUri: String,
    scopes: Set<String>,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): Result<PendingOAuthRequest> {
    val cleanClientId = clientId.trim()
    if (cleanClientId.isEmpty()) {
      return Result.failure(
        IllegalStateException("Meta App ID (Instagram App ID) is required before starting authorization.")
      )
    }
    if (!hasClientSecret) {
      return Result.failure(
        IllegalStateException(
          "Meta App Secret is required for Instagram Login confidential token exchange. Enter it in Setup (stored encrypted in Keystore)."
        )
      )
    }
    val cleanRedirect = redirectUri.trim()
    if (cleanRedirect.isEmpty() || cleanRedirect.any { it.isWhitespace() || it.isISOControl() }) {
      return Result.failure(IllegalArgumentException("Invalid Instagram OAuth redirect URI."))
    }
    val sortedScopes = scopes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    if (sortedScopes.isEmpty()) {
      return Result.failure(IllegalArgumentException("Select at least one Instagram permission scope to authorize."))
    }

    val state = generateUrlSafeToken(32)
    val url =
      buildString {
        append(endpoints.authorizationEndpoint)
        append("?enable_fb_login=0")
        append("&force_authentication=1")
        append("&client_id=").append(urlEncode(cleanClientId))
        append("&redirect_uri=").append(urlEncode(cleanRedirect))
        append("&response_type=code")
        append("&scope=").append(urlEncode(sortedScopes.joinToString(",")))
        append("&state=").append(urlEncode(state))
      }

    pendingTransaction =
      PendingInstagramOAuthTransaction(
        clientId = cleanClientId,
        redirectUri = cleanRedirect,
        state = state,
        requestedScopes = sortedScopes.toSet(),
        createdAtEpochMs = nowEpochMs,
      )

    return Result.success(
      PendingOAuthRequest(
        presetId = McpPresetId.INSTAGRAM,
        authorizationUrl = url,
        state = state,
        redirectUri = cleanRedirect,
        requestedScopes = sortedScopes.toSet(),
        createdAtEpochMs = nowEpochMs,
      )
    )
  }

  fun getPendingRequestState(): String? = pendingTransaction?.state

  fun clearPending() {
    pendingTransaction = null
  }

  suspend fun completeAuthorizationFromRedirect(
    callbackInput: String,
    clientSecret: String?,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): Result<InstagramOAuthTokenResult> =
    withContext(Dispatchers.IO) {
      val pending =
        pendingTransaction
          ?: return@withContext Result.failure(
            IllegalStateException("No active Instagram OAuth authorization session. Start authorization again.")
          )

      if (nowEpochMs - pending.createdAtEpochMs > TRANSACTION_TTL_MS) {
        pendingTransaction = null
        return@withContext Result.failure(
          IllegalStateException("Instagram OAuth authorization session expired. Start authorization again.")
        )
      }

      val cleanSecret = clientSecret?.trim().orEmpty()
      if (cleanSecret.isEmpty()) {
        return@withContext Result.failure(
          IllegalStateException("Meta App Secret is missing from Keystore vault. Re-enter it in Instagram Setup.")
        )
      }

      val parsed = parseCallbackInput(callbackInput)
      val oauthError = parsed["error"]
      if (!oauthError.isNullOrBlank()) {
        pendingTransaction = null
        val reason = parsed["error_reason"]?.takeIf { it.isNotBlank() }
        val desc = parsed["error_description"]?.takeIf { it.isNotBlank() }
        return@withContext Result.failure(
          IllegalStateException(
            buildString {
              append("Instagram OAuth failed (").append(oauthError).append(")")
              if (reason != null) append(" [").append(reason).append("]")
              if (desc != null) append(": ").append(desc)
              if (oauthError == "access_denied") {
                append(". User declined authorization or the Instagram account lacks Tester/App Review access.")
              }
            }
          )
        )
      }

      val returnedState = parsed["state"].orEmpty()
      if (returnedState.isEmpty() || returnedState != pending.state) {
        return@withContext Result.failure(
          SecurityException(
            "Instagram OAuth CSRF state validation failed: callback state did not match active authorization request."
          )
        )
      }

      // Meta appends `#_` fragment to redirect codes in some browser flows; strip if present
      val rawCode = parsed["code"].orEmpty().trim().removeSuffix("#_")
      if (rawCode.isEmpty()) {
        return@withContext Result.failure(
          IllegalArgumentException("Authorization callback is missing the Instagram authorization 'code' parameter.")
        )
      }

      val shortResult =
        exchangeCodeForShortLivedToken(
          clientId = pending.clientId,
          clientSecret = cleanSecret,
          redirectUri = pending.redirectUri,
          code = rawCode,
          fallbackScopes = pending.requestedScopes,
        )
      if (shortResult.isFailure) {
        return@withContext shortResult
      }

      val shortToken = shortResult.getOrThrow()
      if (shortToken.isLongLived) {
        pendingTransaction = null
        return@withContext Result.success(shortToken)
      }

      val longResult =
        exchangeForLongLivedToken(
          shortLivedToken = shortToken.accessToken,
          clientSecret = cleanSecret,
          fallbackUserId = shortToken.instagramUserId,
          grantedScopes = shortToken.grantedScopes,
        )
      pendingTransaction = null
      if (longResult.isSuccess) {
        longResult
      } else {
        // Long-lived exchange failed cleanly; bubble clear error rather than leaving unverified token state ambiguous
        longResult
      }
    }

  suspend fun exchangeCodeForShortLivedToken(
    clientId: String,
    clientSecret: String,
    redirectUri: String,
    code: String,
    fallbackScopes: Set<String>,
  ): Result<InstagramOAuthTokenResult> =
    withContext(Dispatchers.IO) {
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = endpoints.shortLivedTokenEndpoint,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) {
        return@withContext Result.failure(IllegalStateException(check.errorMessage ?: "Invalid Instagram token endpoint."))
      }

      val form =
        FormBody.Builder()
          .add("client_id", clientId.trim())
          .add("client_secret", clientSecret.trim())
          .add("grant_type", "authorization_code")
          .add("redirect_uri", redirectUri.trim())
          .add("code", code.trim())
          .build()

      val request =
        Request.Builder()
          .url(check.normalizedUrl)
          .post(form)
          .header("Accept", "application/json")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          val obj = runCatching { JSONObject(raw) }.getOrNull()
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatMetaOAuthError(obj, resp.code, "Short-lived token exchange"))
          }
          val json = obj ?: throw IllegalStateException("Malformed Instagram OAuth response.")

          // Instagram Login may wrap tokens inside {"data":[{"access_token":...,"user_id":...,"permissions":...}]} OR top-level JSON
          val payload = json.optJSONArray("data")?.optJSONObject(0) ?: json
          val access = payload.optString("access_token", "").trim()
          if (access.isEmpty()) {
            throw IllegalStateException("Instagram OAuth response did not include an access_token.")
          }
          val userId =
            payload.optString("user_id", "").ifBlank { payload.optLong("user_id", 0L).takeIf { it > 0L }?.toString().orEmpty() }
              .takeIf { it.isNotBlank() }
          val expiresIn = payload.optLong("expires_in", 3600L).coerceAtLeast(60L)
          val permissions = parseGrantedPermissions(payload, fallbackScopes)

          InstagramOAuthTokenResult(
            accessToken = access,
            tokenType = payload.optString("token_type", "bearer"),
            expiresInSeconds = expiresIn,
            instagramUserId = userId,
            grantedScopes = permissions,
            isLongLived = expiresIn > 7200L,
          )
        }
      }.mapErrorRedacted(listOf(clientSecret, code))
    }

  suspend fun exchangeForLongLivedToken(
    shortLivedToken: String,
    clientSecret: String,
    fallbackUserId: String?,
    grantedScopes: Set<String>,
  ): Result<InstagramOAuthTokenResult> =
    withContext(Dispatchers.IO) {
      val cleanToken = shortLivedToken.trim()
      val cleanSecret = clientSecret.trim()
      val url =
        "${endpoints.longLivedExchangeEndpoint}?grant_type=ig_exchange_token" +
          "&client_secret=${urlEncode(cleanSecret)}" +
          "&access_token=${urlEncode(cleanToken)}"

      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = url,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) {
        return@withContext Result.failure(IllegalStateException(check.errorMessage ?: "Invalid long-lived token endpoint."))
      }

      val request =
        Request.Builder()
          .url(url)
          .get()
          .header("Accept", "application/json")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          val obj = runCatching { JSONObject(raw) }.getOrNull()
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatMetaOAuthError(obj, resp.code, "Long-lived token exchange"))
          }
          val json = obj ?: throw IllegalStateException("Malformed Meta long-lived token response.")
          val access = json.optString("access_token", "").trim()
          if (access.isEmpty()) {
            throw IllegalStateException("Meta long-lived token response missing access_token.")
          }
          val expiresIn = json.optLong("expires_in", DEFAULT_LONG_LIVED_EXPIRES_SEC).coerceAtLeast(3600L)
          InstagramOAuthTokenResult(
            accessToken = access,
            tokenType = json.optString("token_type", "bearer"),
            expiresInSeconds = expiresIn,
            instagramUserId = fallbackUserId,
            grantedScopes = grantedScopes,
            isLongLived = true,
          )
        }
      }.mapErrorRedacted(listOf(cleanToken, cleanSecret))
    }

  suspend fun refreshLongLivedToken(
    currentAccessToken: String,
    grantedScopes: Set<String>,
  ): Result<InstagramOAuthTokenResult> =
    withContext(Dispatchers.IO) {
      val cleanToken = currentAccessToken.trim()
      if (cleanToken.isEmpty()) {
        return@withContext Result.failure(IllegalStateException("No Instagram access token stored to refresh."))
      }
      val url =
        "${endpoints.longLivedRefreshEndpoint}?grant_type=ig_refresh_token&access_token=${urlEncode(cleanToken)}"
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = url,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) {
        return@withContext Result.failure(IllegalStateException(check.errorMessage ?: "Invalid Instagram refresh endpoint."))
      }

      val request =
        Request.Builder()
          .url(url)
          .get()
          .header("Accept", "application/json")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          val obj = runCatching { JSONObject(raw) }.getOrNull()
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatMetaOAuthError(obj, resp.code, "Long-lived token refresh"))
          }
          val json = obj ?: throw IllegalStateException("Malformed Instagram refresh response.")
          val refreshed = json.optString("access_token", "").trim().ifEmpty { cleanToken }
          val expiresIn = json.optLong("expires_in", DEFAULT_LONG_LIVED_EXPIRES_SEC).coerceAtLeast(3600L)
          InstagramOAuthTokenResult(
            accessToken = refreshed,
            tokenType = json.optString("token_type", "bearer"),
            expiresInSeconds = expiresIn,
            instagramUserId = null,
            grantedScopes = grantedScopes,
            isLongLived = true,
          )
        }
      }.mapErrorRedacted(listOf(cleanToken))
    }

  /**
   * Meta's Instagram API with Instagram Login does not expose a guaranteed programmatic revoke endpoint
   * like Facebook Login's DELETE /me/permissions. Local Keystore purge + gateway unregistration always occur;
   * if an explicit revokeEndpoint is configured (e.g. for custom proxy/test verification), we call it.
   */
  suspend fun attemptRemoteRevokeIfSupported(accessToken: String): Result<String?> =
    withContext(Dispatchers.IO) {
      val cleanToken = accessToken.trim()
      val revokeUrl = endpoints.revokeEndpoint?.trim()?.takeIf { it.isNotEmpty() }
      if (revokeUrl == null || cleanToken.isEmpty()) {
        return@withContext Result.success(
          "Local Keystore tokens & Oasis permissions cleared. Note: Meta Instagram Login does not support programmatic server-side revocation; to revoke external consent completely, remove Oasis Corp in Instagram Settings -> Apps and websites."
        )
      }
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = revokeUrl,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) {
        return@withContext Result.failure(IllegalStateException(check.errorMessage ?: "Invalid revoke endpoint."))
      }

      val request =
        Request.Builder()
          .url(check.normalizedUrl)
          .delete()
          .header("Authorization", "Bearer $cleanToken")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          if (!resp.isSuccessful && resp.code !in listOf(400, 404)) {
            throw IllegalStateException("Remote Instagram permission revoke returned HTTP ${resp.code}.")
          }
          null
        }
      }.mapErrorRedacted(listOf(cleanToken))
    }

  private fun parseGrantedPermissions(payload: JSONObject, fallbackScopes: Set<String>): Set<String> {
    val parsed = linkedSetOf<String>()
    val arr = payload.optJSONArray("permissions")
    if (arr != null) {
      for (i in 0 until arr.length()) {
        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { parsed += it }
      }
    } else {
      val str =
        payload.optString("permissions", "").ifBlank { payload.optString("scope", "") }
      str.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { parsed += it }
    }
    return if (parsed.isNotEmpty()) parsed else fallbackScopes
  }

  private fun formatMetaOAuthError(obj: JSONObject?, httpCode: Int, stage: String): String {
    val nested = obj?.optJSONObject("error")
    val msg =
      nested?.optString("message")?.takeIf { it.isNotBlank() }
        ?: obj?.optString("error_message")?.takeIf { it.isNotBlank() }
        ?: obj?.optString("error_description")?.takeIf { it.isNotBlank() }
        ?: obj?.optString("error")?.takeIf { it.isNotBlank() }
        ?: "HTTP $httpCode"
    val code = nested?.optInt("code")?.takeIf { it > 0 } ?: obj?.optInt("code")?.takeIf { it > 0 }
    return buildString {
      append(stage).append(" failed")
      if (code != null) append(" (Meta code ").append(code).append(")")
      append(": ").append(msg)
    }
  }

  private fun parseCallbackInput(rawInput: String): Map<String, String> {
    val trimmed = rawInput.trim()
    val queryPart =
      if (trimmed.contains('?')) trimmed.substringAfter('?').substringBefore('#')
      else trimmed.substringBefore('#')
    val uriQuery =
      runCatching { Uri.parse(trimmed).encodedQuery }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: queryPart
    return uriQuery
      .split('&')
      .mapNotNull { pair ->
        val idx = pair.indexOf('=')
        if (idx <= 0) null
        else {
          val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
          val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
          k to v
        }
      }
      .toMap()
  }

  private fun generateUrlSafeToken(numBytes: Int): String {
    val bytes = ByteArray(numBytes)
    random.nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  private fun <T> Result<T>.mapErrorRedacted(secrets: Collection<String>): Result<T> {
    val err = exceptionOrNull() ?: return this
    val redactedMsg = SensitiveDataRedactor.redact(err.message ?: "Instagram OAuth error", secrets)
    val wrapped =
      if (err is SecurityException) SecurityException(redactedMsg)
      else IllegalStateException(redactedMsg)
    return Result.failure(wrapped)
  }

  companion object {
    private const val TRANSACTION_TTL_MS = 15 * 60 * 1000L
    const val DEFAULT_LONG_LIVED_EXPIRES_SEC = 60L * 24L * 3600L // 60 days
  }
}
