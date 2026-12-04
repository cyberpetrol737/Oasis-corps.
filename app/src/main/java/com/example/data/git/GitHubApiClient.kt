package com.example.data.git

import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubAuthMethod
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.ProjectOperationResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

sealed interface DeviceFlowPollOutcome {
  data object Pending : DeviceFlowPollOutcome
  data class SlowDown(val nextIntervalSeconds: Int) : DeviceFlowPollOutcome
  data class Authorized(val accessToken: String, val scopes: String) : DeviceFlowPollOutcome
  data class Failed(val message: String) : DeviceFlowPollOutcome
}

data class VerifiedGitHubUser(
  val session: GitHubAccountSession,
)

/**
 * Direct REST client for optional GitHub OAuth Device Flow, PAT verification,
 * repository listing, and repository creation.
 */
class GitHubApiClient(
  private val client: OkHttpClient = defaultGitHubHttpClient(),
) {

  suspend fun requestDeviceCode(
    authBaseUrl: String,
    apiBaseUrl: String,
    clientId: String,
    scope: String = "repo read:user",
  ): ProjectOperationResult<GitHubDeviceCodePrompt> =
    withContext(Dispatchers.IO) {
      val cleanClientId = clientId.trim()
      if (cleanClientId.isEmpty()) {
        return@withContext ProjectOperationResult.Error(
          "GitHub OAuth Client ID is required for browser Device Flow, or use Personal Access Token sign-in."
        )
      }
      val validAuth =
        GitUrlValidator.validateEndpointBaseUrl(authBaseUrl, "GitHub auth URL").getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid GitHub auth URL.")
        }
      val validApi =
        GitUrlValidator.validateEndpointBaseUrl(apiBaseUrl, "GitHub API URL").getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid GitHub API URL.")
        }

      try {
        val body =
          FormBody.Builder()
            .add("client_id", cleanClientId)
            .add("scope", scope)
            .build()
        val req =
          Request.Builder()
            .url("$validAuth/login/device/code")
            .header("Accept", "application/json")
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            return@withContext ProjectOperationResult.Error(
              parseErrorMessage(raw, "GitHub device code request failed (HTTP ${resp.code}).")
            )
          }
          val json = JSONObject(raw)
          val deviceCode = json.optString("device_code").trim()
          val userCode = json.optString("user_code").trim()
          val verifyUri =
            json.optString("verification_uri").trim().ifBlank { "$validAuth/login/device" }
          val expires = json.optInt("expires_in", 900).coerceAtLeast(60)
          val interval = json.optInt("interval", 5).coerceAtLeast(2)
          if (deviceCode.isEmpty() || userCode.isEmpty()) {
            val errDesc = json.optString("error_description").ifBlank { json.optString("error") }
            return@withContext ProjectOperationResult.Error(
              errDesc.ifBlank { "GitHub returned an incomplete device verification response." }
            )
          }
          ProjectOperationResult.Success(
            GitHubDeviceCodePrompt(
              deviceCode = deviceCode,
              userCode = userCode,
              verificationUri = verifyUri,
              expiresInSeconds = expires,
              intervalSeconds = interval,
              authBaseUrl = validAuth,
              apiBaseUrl = validApi,
              clientId = cleanClientId,
            )
          )
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets("Unable to reach GitHub OAuth: ${e.message ?: "network error"}")
        )
      }
    }

  suspend fun pollDeviceAccessToken(prompt: GitHubDeviceCodePrompt): DeviceFlowPollOutcome =
    withContext(Dispatchers.IO) {
      try {
        val body =
          FormBody.Builder()
            .add("client_id", prompt.clientId)
            .add("device_code", prompt.deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        val req =
          Request.Builder()
            .url("${prompt.authBaseUrl}/login/oauth/access_token")
            .header("Accept", "application/json")
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            return@withContext DeviceFlowPollOutcome.Failed(
              parseErrorMessage(raw, "OAuth token exchange failed (HTTP ${resp.code}).")
            )
          }
          val json = JSONObject(raw)
          val token = json.optString("access_token").trim()
          if (token.isNotEmpty()) {
            return@withContext DeviceFlowPollOutcome.Authorized(
              accessToken = token,
              scopes = json.optString("scope").trim(),
            )
          }
          return@withContext when (val err = json.optString("error").trim()) {
            "authorization_pending" -> DeviceFlowPollOutcome.Pending
            "slow_down" -> {
              val next = json.optInt("interval", prompt.intervalSeconds + 5)
              DeviceFlowPollOutcome.SlowDown(next.coerceAtLeast(prompt.intervalSeconds + 2))
            }
            "expired_token" -> DeviceFlowPollOutcome.Failed("Device verification code expired. Request a new code.")
            "access_denied" -> DeviceFlowPollOutcome.Failed("GitHub authorization was canceled.")
            else -> {
              val desc = json.optString("error_description").ifBlank { err.ifBlank { "Authorization failed." } }
              DeviceFlowPollOutcome.Failed(desc)
            }
          }
        }
      } catch (e: Exception) {
        DeviceFlowPollOutcome.Failed(
          GitUrlValidator.redactSecrets("OAuth polling error: ${e.message ?: "network failure"}")
        )
      }
    }

  suspend fun fetchCurrentUser(
    apiBaseUrl: String,
    token: String,
    authMethod: GitHubAuthMethod,
    fallbackScopes: String = "",
  ): ProjectOperationResult<VerifiedGitHubUser> =
    withContext(Dispatchers.IO) {
      val validApi =
        GitUrlValidator.validateEndpointBaseUrl(apiBaseUrl, "GitHub API URL").getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid GitHub API URL.")
        }
      val cleanToken = token.trim()
      if (cleanToken.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Access token cannot be empty.")
      }
      try {
        val req =
          Request.Builder()
            .url("$validApi/user")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $cleanToken")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            return@withContext ProjectOperationResult.Error(
              GitUrlValidator.redactSecrets(
                parseErrorMessage(raw, "GitHub authentication failed (HTTP ${resp.code})."),
                listOf(cleanToken),
              )
            )
          }
          val json = JSONObject(raw)
          val login = json.optString("login").trim()
          if (login.isEmpty()) {
            return@withContext ProjectOperationResult.Error("GitHub response did not contain an account username.")
          }
          val display = json.optString("name").trim().ifBlank { login }
          val avatar = json.optString("avatar_url").trim().takeIf { it.isNotEmpty() }
          val headerScopes = resp.header("X-OAuth-Scopes")?.trim().orEmpty()
          val resolvedScopes = headerScopes.ifBlank { fallbackScopes }
          ProjectOperationResult.Success(
            VerifiedGitHubUser(
              session =
                GitHubAccountSession(
                  username = login,
                  displayName = display,
                  avatarUrl = avatar,
                  apiBaseUrl = validApi,
                  authMethod = authMethod,
                  scopes = resolvedScopes,
                  connectedAtEpochMs = System.currentTimeMillis(),
                )
            )
          )
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(
            "Unable to verify GitHub account: ${e.message ?: "network error"}",
            listOf(cleanToken),
          )
        )
      }
    }

  suspend fun listUserRepositories(
    apiBaseUrl: String,
    token: String,
  ): ProjectOperationResult<List<GitHubRepositorySummary>> =
    withContext(Dispatchers.IO) {
      val validApi =
        GitUrlValidator.validateEndpointBaseUrl(apiBaseUrl, "GitHub API URL").getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid GitHub API URL.")
        }
      val cleanToken = token.trim()
      try {
        val req =
          Request.Builder()
            .url("$validApi/user/repos?sort=updated&per_page=50&affiliation=owner,collaborator,organization_member")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $cleanToken")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            return@withContext ProjectOperationResult.Error(
              GitUrlValidator.redactSecrets(
                parseErrorMessage(raw, "Failed to list repositories (HTTP ${resp.code})."),
                listOf(cleanToken),
              )
            )
          }
          val arr = JSONArray(raw)
          val repos =
            buildList {
              for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseRepoSummary(obj)?.let { add(it) }
              }
            }
          ProjectOperationResult.Success(repos)
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(
            "Failed to load GitHub repositories: ${e.message ?: "network error"}",
            listOf(cleanToken),
          )
        )
      }
    }

  suspend fun createRepository(
    apiBaseUrl: String,
    token: String,
    name: String,
    description: String,
    isPrivate: Boolean,
  ): ProjectOperationResult<GitHubRepositorySummary> =
    withContext(Dispatchers.IO) {
      val cleanName = name.trim()
      if (cleanName.isEmpty() || !REPO_NAME_REGEX.matches(cleanName)) {
        return@withContext ProjectOperationResult.Error(
          "Repository name must contain only letters, numbers, '.', '-', or '_'."
        )
      }
      val validApi =
        GitUrlValidator.validateEndpointBaseUrl(apiBaseUrl, "GitHub API URL").getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid GitHub API URL.")
        }
      val cleanToken = token.trim()
      try {
        val payload =
          JSONObject()
            .put("name", cleanName)
            .put("description", description.trim())
            .put("private", isPrivate)
            .put("auto_init", false)
            .toString()
        val req =
          Request.Builder()
            .url("$validApi/user/repos")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $cleanToken")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            return@withContext ProjectOperationResult.Error(
              GitUrlValidator.redactSecrets(
                parseErrorMessage(raw, "Repository creation failed (HTTP ${resp.code})."),
                listOf(cleanToken),
              )
            )
          }
          val summary =
            parseRepoSummary(JSONObject(raw))
              ?: return@withContext ProjectOperationResult.Error("GitHub returned invalid repository metadata.")
          ProjectOperationResult.Success(summary)
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(
            "Failed to create GitHub repository: ${e.message ?: "network error"}",
            listOf(cleanToken),
          )
        )
      }
    }

  private fun parseRepoSummary(obj: JSONObject): GitHubRepositorySummary? {
    val name = obj.optString("name").trim()
    val cloneUrl = obj.optString("clone_url").trim()
    if (name.isEmpty() || cloneUrl.isEmpty()) return null
    val owner = obj.optJSONObject("owner")?.optString("login")?.trim().orEmpty()
    val fullName = obj.optString("full_name").trim().ifBlank { if (owner.isNotEmpty()) "$owner/$name" else name }
    return GitHubRepositorySummary(
      id = obj.optLong("id", name.hashCode().toLong()),
      name = name,
      fullName = fullName,
      ownerLogin = owner,
      description = obj.optString("description").let { if (it == "null") "" else it.trim() },
      isPrivate = obj.optBoolean("private", false),
      defaultBranch = obj.optString("default_branch", "main").trim().ifBlank { "main" },
      cloneUrl = cloneUrl,
      htmlUrl = obj.optString("html_url").trim(),
      updatedAtIso = obj.optString("updated_at").trim(),
    )
  }

  private fun parseErrorMessage(rawBody: String, fallback: String): String {
    val obj = runCatching { JSONObject(rawBody) }.getOrNull() ?: return fallback
    val msg = obj.optString("message").trim()
    val desc = obj.optString("error_description").trim()
    return when {
      desc.isNotEmpty() -> desc
      msg.isNotEmpty() -> msg
      else -> fallback
    }
  }

  companion object {
    private val REPO_NAME_REGEX = Regex("^[A-Za-z0-9._-]+$")

    fun defaultGitHubHttpClient(): OkHttpClient =
      OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
  }
}
