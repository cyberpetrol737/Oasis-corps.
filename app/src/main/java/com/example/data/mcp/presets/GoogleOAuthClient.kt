package com.example.data.mcp.presets

import android.net.Uri
import android.util.Base64
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.McpPresetId
import com.example.domain.model.PendingOAuthRequest
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

object OAuthRedirectBus {
  private val _redirects = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val redirects: SharedFlow<String> = _redirects.asSharedFlow()

  fun emitRedirectUri(rawUri: String?) {
    val clean = rawUri?.trim().orEmpty()
    if (clean.contains("oauth2redirect") && (clean.contains("code=") || clean.contains("error="))) {
      _redirects.tryEmit(clean)
    }
  }
}

data class GoogleOAuthEndpoints(
  val authorizationEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth",
  val tokenEndpoint: String = "https://oauth2.googleapis.com/token",
  val revokeEndpoint: String = "https://oauth2.googleapis.com/revoke",
  val userInfoEndpoint: String = "https://openidconnect.googleapis.com/v1/userinfo",
  val allowLoopbackHttp: Boolean = false,
)

data class OAuthTokenExchangeResult(
  val accessToken: String,
  val refreshToken: String?,
  val expiresInSeconds: Long,
  val grantedScopes: Set<String>,
  val tokenType: String = "Bearer",
)

data class GoogleUserInfo(
  val subjectId: String,
  val email: String?,
  val name: String?,
)

private data class PendingPkceTransaction(
  val presetId: McpPresetId,
  val clientId: String,
  val redirectUri: String,
  val state: String,
  val codeVerifier: String,
  val requestedScopes: Set<String>,
  val createdAtEpochMs: Long,
)

class GoogleOAuthClient(
  private val endpoints: GoogleOAuthEndpoints = GoogleOAuthEndpoints(),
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
  private val pendingByPreset = ConcurrentHashMap<McpPresetId, PendingPkceTransaction>()

  fun createAuthorizationRequest(
    presetId: McpPresetId,
    clientId: String,
    redirectUri: String,
    scopes: Set<String>,
    loginHint: String? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): Result<PendingOAuthRequest> {
    val cleanClientId = clientId.trim()
    if (cleanClientId.isEmpty()) {
      return Result.failure(
        IllegalStateException("Google Cloud OAuth Client ID is required before starting authorization.")
      )
    }
    val cleanRedirect = redirectUri.trim()
    if (cleanRedirect.isEmpty() || cleanRedirect.any { it.isWhitespace() || it.isISOControl() }) {
      return Result.failure(IllegalArgumentException("Invalid OAuth redirect URI."))
    }
    if (scopes.isEmpty()) {
      return Result.failure(IllegalArgumentException("Select at least one OAuth scope to authorize."))
    }

    val state = generateUrlSafeToken(32)
    val codeVerifier = generateUrlSafeToken(64)
    val codeChallenge = sha256Base64Url(codeVerifier)
    val sortedScopes = scopes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    val url =
      buildString {
        append(endpoints.authorizationEndpoint)
        append("?client_id=").append(urlEncode(cleanClientId))
        append("&redirect_uri=").append(urlEncode(cleanRedirect))
        append("&response_type=code")
        append("&scope=").append(urlEncode(sortedScopes.joinToString(" ")))
        append("&state=").append(urlEncode(state))
        append("&code_challenge=").append(urlEncode(codeChallenge))
        append("&code_challenge_method=S256")
        append("&access_type=offline")
        append("&prompt=consent")
        append("&include_granted_scopes=true")
        if (!loginHint.isNullOrBlank()) {
          append("&login_hint=").append(urlEncode(loginHint.trim()))
        }
      }

    pendingByPreset[presetId] =
      PendingPkceTransaction(
        presetId = presetId,
        clientId = cleanClientId,
        redirectUri = cleanRedirect,
        state = state,
        codeVerifier = codeVerifier,
        requestedScopes = sortedScopes.toSet(),
        createdAtEpochMs = nowEpochMs,
      )

    return Result.success(
      PendingOAuthRequest(
        presetId = presetId,
        authorizationUrl = url,
        state = state,
        redirectUri = cleanRedirect,
        requestedScopes = sortedScopes.toSet(),
        createdAtEpochMs = nowEpochMs,
      )
    )
  }

  fun getPendingRequestState(presetId: McpPresetId): String? = pendingByPreset[presetId]?.state

  fun clearPending(presetId: McpPresetId) {
    pendingByPreset.remove(presetId)
  }

  suspend fun completeAuthorizationFromRedirect(
    presetId: McpPresetId,
    callbackInput: String,
    clientSecret: String? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): Result<OAuthTokenExchangeResult> =
    withContext(Dispatchers.IO) {
      val pending =
        pendingByPreset[presetId]
          ?: return@withContext Result.failure(
            IllegalStateException("No active OAuth authorization session for ${presetId.displayName}. Start authorization again.")
          )

      if (nowEpochMs - pending.createdAtEpochMs > TRANSACTION_TTL_MS) {
        pendingByPreset.remove(presetId)
        return@withContext Result.failure(
          IllegalStateException("OAuth authorization session expired. Please start authorization again.")
        )
      }

      val parsedParams = parseCallbackInput(callbackInput)
      val oauthError = parsedParams["error"]
      if (!oauthError.isNullOrBlank()) {
        pendingByPreset.remove(presetId)
        val desc = parsedParams["error_description"]?.takeIf { it.isNotBlank() }
        return@withContext Result.failure(
          IllegalStateException(
            buildString {
              append("OAuth authorization failed (").append(oauthError).append(")")
              if (desc != null) append(": ").append(desc)
              if (oauthError == "access_denied") {
                append(". User declined consent or account is not listed under GCP OAuth Test Users.")
              }
            }
          )
        )
      }

      val returnedState = parsedParams["state"].orEmpty()
      if (returnedState.isEmpty() || returnedState != pending.state) {
        return@withContext Result.failure(
          SecurityException(
            "OAuth CSRF state validation failed: callback state did not match active authorization request."
          )
        )
      }

      val code = parsedParams["code"].orEmpty().trim()
      if (code.isEmpty()) {
        return@withContext Result.failure(
          IllegalArgumentException("Authorization callback is missing the authorization 'code' parameter.")
        )
      }

      val exchangeResult =
        exchangeAuthorizationCode(
          clientId = pending.clientId,
          clientSecret = clientSecret,
          code = code,
          codeVerifier = pending.codeVerifier,
          redirectUri = pending.redirectUri,
          fallbackScopes = pending.requestedScopes,
        )

      if (exchangeResult.isSuccess) {
        pendingByPreset.remove(presetId)
      }
      exchangeResult
    }

  suspend fun exchangeAuthorizationCode(
    clientId: String,
    clientSecret: String?,
    code: String,
    codeVerifier: String,
    redirectUri: String,
    fallbackScopes: Set<String>,
  ): Result<OAuthTokenExchangeResult> =
    withContext(Dispatchers.IO) {
      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = endpoints.tokenEndpoint,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!endpointCheck.isValid) {
        return@withContext Result.failure(IllegalStateException(endpointCheck.errorMessage ?: "Invalid OAuth token endpoint."))
      }

      val formBuilder =
        FormBody.Builder()
          .add("grant_type", "authorization_code")
          .add("client_id", clientId.trim())
          .add("code", code.trim())
          .add("code_verifier", codeVerifier)
          .add("redirect_uri", redirectUri.trim())

      clientSecret?.trim()?.takeIf { it.isNotEmpty() }?.let {
        formBuilder.add("client_secret", it)
      }

      val request =
        Request.Builder()
          .url(endpointCheck.normalizedUrl)
          .post(formBuilder.build())
          .header("Accept", "application/json")
          .build()

      executeTokenRequest(request, fallbackScopes, clientSecret)
    }

  suspend fun refreshAccessToken(
    clientId: String,
    clientSecret: String?,
    refreshToken: String,
    existingScopes: Set<String>,
  ): Result<OAuthTokenExchangeResult> =
    withContext(Dispatchers.IO) {
      val cleanRefresh = refreshToken.trim()
      if (cleanRefresh.isEmpty()) {
        return@withContext Result.failure(IllegalStateException("No OAuth refresh token available."))
      }
      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = endpoints.tokenEndpoint,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!endpointCheck.isValid) {
        return@withContext Result.failure(IllegalStateException(endpointCheck.errorMessage ?: "Invalid OAuth token endpoint."))
      }

      val formBuilder =
        FormBody.Builder()
          .add("grant_type", "refresh_token")
          .add("client_id", clientId.trim())
          .add("refresh_token", cleanRefresh)
      clientSecret?.trim()?.takeIf { it.isNotEmpty() }?.let {
        formBuilder.add("client_secret", it)
      }

      val request =
        Request.Builder()
          .url(endpointCheck.normalizedUrl)
          .post(formBuilder.build())
          .header("Accept", "application/json")
          .build()

      executeTokenRequest(
        request = request,
        fallbackScopes = existingScopes,
        knownSecret = clientSecret,
        additionalSecrets = listOf(cleanRefresh),
      )
    }

  suspend fun revokeToken(token: String): Result<Unit> =
    withContext(Dispatchers.IO) {
      val cleanToken = token.trim()
      if (cleanToken.isEmpty()) return@withContext Result.success(Unit)
      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = endpoints.revokeEndpoint,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!endpointCheck.isValid) {
        return@withContext Result.failure(IllegalStateException(endpointCheck.errorMessage ?: "Invalid revoke endpoint."))
      }

      val body = FormBody.Builder().add("token", cleanToken).build()
      val request =
        Request.Builder()
          .url(endpointCheck.normalizedUrl)
          .post(body)
          .header("Content-Type", "application/x-www-form-urlencoded")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          if (!resp.isSuccessful && resp.code != 400) {
            throw IllegalStateException("Token revocation failed (HTTP ${resp.code}).")
          }
        }
      }.mapErrorRedacted(listOf(cleanToken))
    }

  suspend fun fetchGoogleUserInfo(accessToken: String): Result<GoogleUserInfo> =
    withContext(Dispatchers.IO) {
      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = endpoints.userInfoEndpoint,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!endpointCheck.isValid) {
        return@withContext Result.failure(IllegalStateException(endpointCheck.errorMessage ?: "Invalid userinfo endpoint."))
      }
      val request =
        Request.Builder()
          .url(endpointCheck.normalizedUrl)
          .get()
          .header("Authorization", "Bearer $accessToken")
          .header("Accept", "application/json")
          .build()

      runCatching {
        okHttpClient.newCall(request).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            val errDetail = parseGoogleOAuthError(raw) ?: "HTTP ${resp.code}"
            throw IllegalStateException("Google account verification failed: $errDetail")
          }
          val obj = JSONObject(raw)
          GoogleUserInfo(
            subjectId = obj.optString("sub", "").ifBlank { obj.optString("id", "") },
            email = obj.optString("email", "").takeIf { it.isNotBlank() },
            name = obj.optString("name", "").takeIf { it.isNotBlank() },
          )
        }
      }.mapErrorRedacted(listOf(accessToken))
    }

  private fun executeTokenRequest(
    request: Request,
    fallbackScopes: Set<String>,
    knownSecret: String?,
    additionalSecrets: List<String> = emptyList(),
  ): Result<OAuthTokenExchangeResult> {
    val secrets = listOfNotNull(knownSecret) + additionalSecrets
    return runCatching {
      okHttpClient.newCall(request).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        val obj = runCatching { JSONObject(raw) }.getOrNull()
        if (!resp.isSuccessful) {
          val errCode = obj?.optString("error").orEmpty()
          val errDesc = obj?.optString("error_description").orEmpty()
          val msg =
            when {
              errCode == "invalid_grant" ->
                "OAuth token grant invalid or expired ($errDesc). Re-authorize the account."
              errCode == "invalid_client" ->
                "Invalid OAuth Client ID/secret ($errDesc). Verify credentials in Google Cloud Console."
              errCode.isNotBlank() ->
                "OAuth token exchange failed ($errCode): $errDesc"
              else ->
                "OAuth token exchange failed (HTTP ${resp.code})."
            }
          throw IllegalStateException(msg)
        }
        val json = obj ?: throw IllegalStateException("Malformed OAuth token response.")
        val access = json.optString("access_token", "").trim()
        if (access.isEmpty()) {
          throw IllegalStateException("OAuth token response did not contain an access_token.")
        }
        val refresh = json.optString("refresh_token", "").trim().takeIf { it.isNotEmpty() }
        val expiresIn = json.optLong("expires_in", 3600L).coerceAtLeast(60L)
        val rawScope = json.optString("scope", "")
        val grantedScopes =
          rawScope
            .split(' ', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
            .ifEmpty { fallbackScopes }

        OAuthTokenExchangeResult(
          accessToken = access,
          refreshToken = refresh,
          expiresInSeconds = expiresIn,
          grantedScopes = grantedScopes,
          tokenType = json.optString("token_type", "Bearer"),
        )
      }
    }.mapErrorRedacted(secrets)
  }

  private fun parseCallbackInput(rawInput: String): Map<String, String> {
    val trimmed = rawInput.trim()
    val queryPart =
      if (trimmed.contains('?')) {
        trimmed.substringAfter('?').substringBefore('#')
      } else {
        trimmed
      }
    val uriQuery =
      runCatching { Uri.parse(trimmed).encodedQuery }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: queryPart
    return uriQuery
      .split('&')
      .mapNotNull { pair ->
        val idx = pair.indexOf('=')
        if (idx <= 0) null
        else {
          val k = urlDecode(pair.substring(0, idx))
          val v = urlDecode(pair.substring(idx + 1))
          k to v
        }
      }
      .toMap()
  }

  private fun parseGoogleOAuthError(rawBody: String): String? =
    runCatching {
      val obj = JSONObject(rawBody)
      obj.optString("error_description").takeIf { it.isNotBlank() }
        ?: obj.optString("error").takeIf { it.isNotBlank() }
        ?: obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    }.getOrNull()

  private fun generateUrlSafeToken(numBytes: Int): String {
    val bytes = ByteArray(numBytes)
    random.nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  private fun sha256Base64Url(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
    return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  private fun urlDecode(value: String): String =
    runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

  private fun <T> Result<T>.mapErrorRedacted(secrets: Collection<String>): Result<T> {
    val err = exceptionOrNull() ?: return this
    val redactedMsg = SensitiveDataRedactor.redact(err.message ?: "OAuth error", secrets)
    val wrapped =
      if (err is SecurityException) SecurityException(redactedMsg)
      else IllegalStateException(redactedMsg)
    return Result.failure(wrapped)
  }

  companion object {
    private const val TRANSACTION_TTL_MS = 15 * 60 * 1000L
  }
}
