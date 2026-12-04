package com.example.data.publishing

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentStage
import com.example.domain.model.HostingAccount
import com.example.domain.model.Project
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class PublishableFilePayload(
  val deployPath: String, // relative to outputDirectory (e.g. "index.html", "assets/app.js")
  val bytes: ByteArray,
  val isText: Boolean,
)

data class HostingConnectionProbeResult(
  val success: Boolean,
  val accountIdentifier: String = "",
  val scopes: String = "",
  val message: String,
)

data class WebDeploymentExecutionRequest(
  val deploymentId: String,
  val project: Project,
  val account: HostingAccount,
  val authToken: String,
  val targetSiteOrRepo: String,
  val branchOrChannel: String,
  val outputDirectory: String,
  val buildCommand: String,
  val environment: DeploymentEnvironment,
  val method: PublishingMethod,
  val files: List<PublishableFilePayload>,
  val environmentVariables: Map<String, String>,
  val knownSecrets: Collection<String>,
  val gitCommitShortHash: String? = null,
  val gitBranch: String? = null,
)

data class WebDeploymentExecutionOutcome(
  val success: Boolean,
  val stage: DeploymentStage,
  val publishedUrl: String? = null,
  val providerDeploymentId: String? = null,
  val logs: List<String> = emptyList(),
  val errorMessage: String? = null,
)

interface WebDeploymentAdapter {
  val providerKind: PublishingProviderKind

  fun validateEndpointUrl(rawUrl: String): Result<String>

  suspend fun verifyConnection(
    account: HostingAccount,
    authToken: String,
    knownSecrets: Collection<String> = emptyList(),
  ): HostingConnectionProbeResult

  suspend fun deploy(
    request: WebDeploymentExecutionRequest,
    onProgress: suspend (stage: DeploymentStage, progressPercent: Int?, message: String, logs: List<String>) -> Unit,
  ): WebDeploymentExecutionOutcome

  suspend fun cancelDeployment(
    account: HostingAccount,
    authToken: String,
    providerDeploymentId: String?,
  ) {
    // Default no-op if provider cancel API is not applicable
  }
}

object PublishingUrlValidator {
  fun validateUrl(
    rawUrl: String,
    allowEmptyFallback: String? = null,
    label: String = "Endpoint URL",
  ): Result<String> {
    val trimmed = rawUrl.trim().trimEnd('/').ifEmpty { allowEmptyFallback.orEmpty() }
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("$label cannot be empty."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrNull()
        ?: return Result.failure(IllegalArgumentException("$label is malformed."))
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("$label must include a valid host."))
    }
    val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
    if (scheme == "https" || (scheme == "http" && isLoopback)) {
      return Result.success(trimmed)
    }
    return Result.failure(
      IllegalArgumentException(
        "Plain HTTP endpoints are restricted to loopback (127.0.0.1 / localhost). Use HTTPS for remote hosting APIs."
      )
    )
  }

  internal fun sha1Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }
}

internal fun defaultPublishingOkHttpClient(): OkHttpClient =
  OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .writeTimeout(45, TimeUnit.SECONDS)
    .build()

/**
 * Netlify REST API v1 deployment adapter.
 * Uses digest-based deploy creation (`POST /sites/{site_id}/deploys`) and file upload
 * (`PUT /deploys/{deploy_id}/files/{path}`), then polls `GET /deploys/{deploy_id}` for live URL.
 */
class NetlifyDeploymentAdapter(
  private val httpClient: OkHttpClient = defaultPublishingOkHttpClient(),
) : WebDeploymentAdapter {
  override val providerKind: PublishingProviderKind = PublishingProviderKind.NETLIFY

  override fun validateEndpointUrl(rawUrl: String): Result<String> =
    PublishingUrlValidator.validateUrl(
      rawUrl = rawUrl,
      allowEmptyFallback = PublishingProviderKind.NETLIFY.defaultApiBaseUrl,
      label = "Netlify API Base URL",
    )

  override suspend fun verifyConnection(
    account: HostingAccount,
    authToken: String,
    knownSecrets: Collection<String>,
  ): HostingConnectionProbeResult {
    val base =
      validateEndpointUrl(account.apiBaseUrl).getOrElse {
        return HostingConnectionProbeResult(false, message = it.message ?: "Invalid Netlify URL.")
      }
    val req =
      Request.Builder()
        .url("$base/user")
        .addHeader("Authorization", "Bearer $authToken")
        .addHeader("Accept", "application/json")
        .get()
        .build()
    return try {
      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return HostingConnectionProbeResult(
            success = false,
            message = SensitiveDataRedactor.redact("Netlify auth failed (HTTP ${resp.code}): ${raw.take(240)}", knownSecrets),
          )
        }
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val emailOrName =
          json?.optString("email")?.ifBlank { json.optString("full_name") }?.ifBlank { json.optString("slug") }
            ?: "Netlify User"
        HostingConnectionProbeResult(
          success = true,
          accountIdentifier = emailOrName,
          scopes = "sites:write,deploys:write",
          message = "Authenticated Netlify account: $emailOrName",
        )
      }
    } catch (e: IOException) {
      HostingConnectionProbeResult(
        success = false,
        message = SensitiveDataRedactor.redact("Unable to reach Netlify API: ${e.message}", knownSecrets),
      )
    }
  }

  override suspend fun deploy(
    request: WebDeploymentExecutionRequest,
    onProgress: suspend (DeploymentStage, Int?, String, List<String>) -> Unit,
  ): WebDeploymentExecutionOutcome {
    val base =
      validateEndpointUrl(request.account.apiBaseUrl).getOrElse {
        return WebDeploymentExecutionOutcome(
          success = false,
          stage = DeploymentStage.FAILED,
          errorMessage = it.message ?: "Invalid Netlify API base URL.",
        )
      }
    val logs = mutableListOf<String>()
    fun addLog(msg: String) {
      logs += SensitiveDataRedactor.redact(msg, request.knownSecrets + request.authToken)
    }

    val siteId = request.targetSiteOrRepo.trim()
    addLog("Preparing ${request.files.size} file(s) from '${request.outputDirectory}' for Netlify site '$siteId' (${request.environment.displayName})…")
    onProgress(DeploymentStage.PREPARING, 15, "Computing file digests for Netlify…", logs.toList())

    val digestToPayload = linkedMapOf<String, PublishableFilePayload>()
    val filesJson = JSONObject()
    request.files.forEach { file ->
      val cleanPath = "/" + file.deployPath.trimStart('/')
      val sha1 = PublishingUrlValidator.sha1Hex(file.bytes)
      filesJson.put(cleanPath, sha1)
      digestToPayload[sha1] = file
    }

    val deployPayload =
      JSONObject()
        .put("files", filesJson)
        .put("draft", request.environment != DeploymentEnvironment.PRODUCTION)
        .put("title", "Oasis ${request.environment.displayName} deploy (${request.project.name})")
        .apply {
          if (request.environment != DeploymentEnvironment.PRODUCTION && request.branchOrChannel.isNotBlank()) {
            put("branch", request.branchOrChannel.trim())
          }
        }

    var providerDeployId: String? = null
    try {
      val createReq =
        Request.Builder()
          .url("$base/sites/$siteId/deploys")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Accept", "application/json")
          .post(deployPayload.toString().toRequestBody("application/json".toMediaType()))
          .build()

      val requiredSha1s = mutableListOf<String>()
      var initialUrl: String? = null
      var initialState = ""

      httpClient.newCall(createReq).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val safe = SensitiveDataRedactor.redact("Netlify deploy creation failed (HTTP ${resp.code}): ${raw.take(300)}", request.knownSecrets + request.authToken)
          addLog(safe)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
        }
        val json = JSONObject(raw)
        providerDeployId = json.optString("id").takeIf { it.isNotBlank() }
        initialState = json.optString("state")
        initialUrl = json.optString("deploy_ssl_url").ifBlank { json.optString("ssl_url") }.ifBlank { json.optString("url") }.takeIf { it.isNotBlank() }
        val reqArr = json.optJSONArray("required")
        if (reqArr != null) {
          for (i in 0 until reqArr.length()) {
            reqArr.optString(i).takeIf { it.isNotBlank() }?.let { requiredSha1s += it }
          }
        }
      }

      val deployId =
        providerDeployId
          ?: return WebDeploymentExecutionOutcome(
            false,
            DeploymentStage.FAILED,
            logs = logs,
            errorMessage = "Netlify did not return a deployment ID.",
          )
      addLog("Created Netlify deploy $deployId (${requiredSha1s.size} file(s) requested for upload).")
      onProgress(DeploymentStage.UPLOADING, 35, "Uploading ${requiredSha1s.size} asset(s) to Netlify…", logs.toList())

      val toUpload =
        if (requiredSha1s.isEmpty()) emptyList()
        else request.files.filter { PublishingUrlValidator.sha1Hex(it.bytes) in requiredSha1s.toSet() }

      toUpload.forEachIndexed { index, payload ->
        currentCoroutineContext().ensureActive()
        val pathSegment = payload.deployPath.trimStart('/')
        val putReq =
          Request.Builder()
            .url("$base/deploys/$deployId/files/$pathSegment")
            .addHeader("Authorization", "Bearer ${request.authToken}")
            .put(payload.bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        httpClient.newCall(putReq).execute().use { putResp ->
          if (!putResp.isSuccessful) {
            val errBody = putResp.body?.string().orEmpty().take(200)
            val safe = SensitiveDataRedactor.redact("Failed uploading $pathSegment (HTTP ${putResp.code}): $errBody", request.knownSecrets + request.authToken)
            addLog(safe)
            return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = deployId, logs = logs, errorMessage = safe)
          }
        }
        addLog("Uploaded $pathSegment (${payload.bytes.size} bytes)")
        val pct = 35 + (((index + 1).toFloat() / toUpload.size.coerceAtLeast(1)) * 45).toInt()
        onProgress(DeploymentStage.UPLOADING, pct, "Uploaded ${index + 1}/${toUpload.size}: $pathSegment", logs.toList())
      }

      onProgress(DeploymentStage.PUBLISHING, 85, "Finalizing Netlify deploy…", logs.toList())
      var finalUrl = initialUrl
      var finalState = initialState
      repeat(20) { attempt ->
        currentCoroutineContext().ensureActive()
        if (finalState.equals("ready", ignoreCase = true) && !finalUrl.isNullOrBlank()) {
          addLog("Netlify deploy live at $finalUrl")
          return WebDeploymentExecutionOutcome(
            success = true,
            stage = DeploymentStage.SUCCESSFUL,
            publishedUrl = finalUrl,
            providerDeploymentId = deployId,
            logs = logs,
          )
        }
        if (finalState.equals("error", ignoreCase = true)) {
          val msg = "Netlify reported deploy state 'error'."
          addLog(msg)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = deployId, logs = logs, errorMessage = msg)
        }
        if (attempt > 0) delay(350)
        val pollReq =
          Request.Builder()
            .url("$base/deploys/$deployId")
            .addHeader("Authorization", "Bearer ${request.authToken}")
            .get()
            .build()
        httpClient.newCall(pollReq).execute().use { pollResp ->
          if (pollResp.isSuccessful) {
            val pj = JSONObject(pollResp.body?.string().orEmpty())
            finalState = pj.optString("state")
            finalUrl =
              pj.optString("deploy_ssl_url")
                .ifBlank { pj.optString("ssl_url") }
                .ifBlank { pj.optString("url") }
                .takeIf { it.isNotBlank() }
                ?: finalUrl
          }
        }
      }

      return if (finalState.equals("ready", ignoreCase = true) && !finalUrl.isNullOrBlank()) {
        addLog("Netlify deploy published: $finalUrl")
        WebDeploymentExecutionOutcome(true, DeploymentStage.SUCCESSFUL, finalUrl, deployId, logs)
      } else {
        val msg = "Netlify deploy $deployId did not reach 'ready' state (last state: ${finalState.ifBlank { "unknown" }})."
        addLog(msg)
        WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = deployId, logs = logs, errorMessage = msg)
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      val msg = SensitiveDataRedactor.redact("Netlify deployment failed: ${e.message ?: "network error"}", request.knownSecrets + request.authToken)
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = providerDeployId, logs = logs, errorMessage = msg)
    }
  }
}

/**
 * Vercel Deployments API v13 adapter.
 */
class VercelDeploymentAdapter(
  private val httpClient: OkHttpClient = defaultPublishingOkHttpClient(),
) : WebDeploymentAdapter {
  override val providerKind: PublishingProviderKind = PublishingProviderKind.VERCEL

  override fun validateEndpointUrl(rawUrl: String): Result<String> =
    PublishingUrlValidator.validateUrl(
      rawUrl = rawUrl,
      allowEmptyFallback = PublishingProviderKind.VERCEL.defaultApiBaseUrl,
      label = "Vercel API Base URL",
    )

  override suspend fun verifyConnection(
    account: HostingAccount,
    authToken: String,
    knownSecrets: Collection<String>,
  ): HostingConnectionProbeResult {
    val base =
      validateEndpointUrl(account.apiBaseUrl).getOrElse {
        return HostingConnectionProbeResult(false, message = it.message ?: "Invalid Vercel URL.")
      }
    val req =
      Request.Builder()
        .url("$base/v2/user")
        .addHeader("Authorization", "Bearer $authToken")
        .addHeader("Accept", "application/json")
        .get()
        .build()
    return try {
      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return HostingConnectionProbeResult(
            false,
            message = SensitiveDataRedactor.redact("Vercel auth failed (HTTP ${resp.code}): ${raw.take(240)}", knownSecrets),
          )
        }
        val userObj = runCatching { JSONObject(raw).optJSONObject("user") }.getOrNull()
        val idLabel =
          userObj?.optString("username")?.ifBlank { userObj.optString("email") } ?: "Vercel User"
        HostingConnectionProbeResult(
          success = true,
          accountIdentifier = idLabel,
          scopes = "deployments:write",
          message = "Authenticated Vercel account: $idLabel",
        )
      }
    } catch (e: IOException) {
      HostingConnectionProbeResult(
        false,
        message = SensitiveDataRedactor.redact("Unable to reach Vercel API: ${e.message}", knownSecrets),
      )
    }
  }

  override suspend fun deploy(
    request: WebDeploymentExecutionRequest,
    onProgress: suspend (DeploymentStage, Int?, String, List<String>) -> Unit,
  ): WebDeploymentExecutionOutcome {
    val base =
      validateEndpointUrl(request.account.apiBaseUrl).getOrElse {
        return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, errorMessage = it.message)
      }
    val logs = mutableListOf<String>()
    fun addLog(msg: String) {
      logs += SensitiveDataRedactor.redact(msg, request.knownSecrets + request.authToken)
    }

    onProgress(DeploymentStage.PREPARING, 15, "Packaging ${request.files.size} file(s) for Vercel…", logs.toList())
    val filesArray = JSONArray()
    request.files.forEach { payload ->
      val obj =
        JSONObject()
          .put("file", payload.deployPath.trimStart('/'))
          .put("encoding", "base64")
          .put("data", Base64.getEncoder().encodeToString(payload.bytes))
      filesArray.put(obj)
    }

    val bodyJson =
      JSONObject()
        .put("name", request.targetSiteOrRepo.trim())
        .put("files", filesArray)
        .apply {
          if (request.environment == DeploymentEnvironment.PRODUCTION) {
            put("target", "production")
          }
          if (request.buildCommand.isNotBlank()) {
            put(
              "projectSettings",
              JSONObject().put("buildCommand", request.buildCommand.trim()),
            )
          }
          if (request.environmentVariables.isNotEmpty()) {
            val envObj = JSONObject()
            request.environmentVariables.forEach { (k, v) -> envObj.put(k, v) }
            put("env", envObj)
          }
        }

    var providerId: String? = null
    try {
      onProgress(DeploymentStage.UPLOADING, 45, "Submitting deployment to Vercel…", logs.toList())
      val createReq =
        Request.Builder()
          .url("$base/v13/deployments")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Content-Type", "application/json")
          .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
          .build()

      var readyState = ""
      var rawHost = ""
      httpClient.newCall(createReq).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val safe = SensitiveDataRedactor.redact("Vercel deployment failed (HTTP ${resp.code}): ${raw.take(300)}", request.knownSecrets + request.authToken)
          addLog(safe)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
        }
        val json = JSONObject(raw)
        providerId = json.optString("id").takeIf { it.isNotBlank() }
        readyState = json.optString("readyState")
        rawHost = json.optString("url")
      }

      val deployId =
        providerId
          ?: return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = "Vercel did not return a deployment ID.")
      addLog("Vercel deployment $deployId created (initial state: $readyState).")
      onProgress(DeploymentStage.PUBLISHING, 75, "Checking Vercel deployment status…", logs.toList())

      repeat(20) { attempt ->
        currentCoroutineContext().ensureActive()
        if (readyState.equals("READY", ignoreCase = true) && rawHost.isNotBlank()) {
          val url = if (rawHost.startsWith("http")) rawHost else "https://$rawHost"
          addLog("Vercel deployment ready at $url")
          return WebDeploymentExecutionOutcome(true, DeploymentStage.SUCCESSFUL, url, deployId, logs)
        }
        if (readyState.equals("ERROR", ignoreCase = true) || readyState.equals("CANCELED", ignoreCase = true)) {
          val msg = "Vercel deployment ended with state '$readyState'."
          addLog(msg)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = deployId, logs = logs, errorMessage = msg)
        }
        if (attempt > 0) delay(350)
        val pollReq =
          Request.Builder()
            .url("$base/v13/deployments/$deployId")
            .addHeader("Authorization", "Bearer ${request.authToken}")
            .get()
            .build()
        httpClient.newCall(pollReq).execute().use { pollResp ->
          if (pollResp.isSuccessful) {
            val pj = JSONObject(pollResp.body?.string().orEmpty())
            readyState = pj.optString("readyState")
            val host = pj.optString("url")
            if (host.isNotBlank()) rawHost = host
          }
        }
      }

      val url = if (rawHost.isNotBlank()) (if (rawHost.startsWith("http")) rawHost else "https://$rawHost") else null
      val msg = "Vercel deployment $deployId did not reach READY state (state: $readyState)."
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, url, deployId, logs, msg)
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      val msg = SensitiveDataRedactor.redact("Vercel deployment error: ${e.message ?: "network error"}", request.knownSecrets + request.authToken)
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = providerId, logs = logs, errorMessage = msg)
    }
  }
}

/**
 * GitHub Pages Git Data API publisher (`gh-pages` branch commit + Pages site provisioning/build).
 */
class GitHubPagesDeploymentAdapter(
  private val httpClient: OkHttpClient = defaultPublishingOkHttpClient(),
) : WebDeploymentAdapter {
  override val providerKind: PublishingProviderKind = PublishingProviderKind.GITHUB_PAGES

  override fun validateEndpointUrl(rawUrl: String): Result<String> =
    PublishingUrlValidator.validateUrl(
      rawUrl = rawUrl,
      allowEmptyFallback = PublishingProviderKind.GITHUB_PAGES.defaultApiBaseUrl,
      label = "GitHub API Base URL",
    )

  override suspend fun verifyConnection(
    account: HostingAccount,
    authToken: String,
    knownSecrets: Collection<String>,
  ): HostingConnectionProbeResult {
    val base =
      validateEndpointUrl(account.apiBaseUrl).getOrElse {
        return HostingConnectionProbeResult(false, message = it.message ?: "Invalid GitHub URL.")
      }
    val req =
      Request.Builder()
        .url("$base/user")
        .addHeader("Authorization", "Bearer $authToken")
        .addHeader("Accept", "application/vnd.github+json")
        .get()
        .build()
    return try {
      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return HostingConnectionProbeResult(
            false,
            message = SensitiveDataRedactor.redact("GitHub auth failed (HTTP ${resp.code}): ${raw.take(240)}", knownSecrets),
          )
        }
        val login = runCatching { JSONObject(raw).optString("login") }.getOrNull().orEmpty().ifBlank { "GitHub User" }
        HostingConnectionProbeResult(
          success = true,
          accountIdentifier = login,
          scopes = resp.header("X-OAuth-Scopes").orEmpty(),
          message = "Authenticated GitHub account @$login for Pages publishing.",
        )
      }
    } catch (e: IOException) {
      HostingConnectionProbeResult(
        false,
        message = SensitiveDataRedactor.redact("Unable to reach GitHub API: ${e.message}", knownSecrets),
      )
    }
  }

  override suspend fun deploy(
    request: WebDeploymentExecutionRequest,
    onProgress: suspend (DeploymentStage, Int?, String, List<String>) -> Unit,
  ): WebDeploymentExecutionOutcome {
    val base =
      validateEndpointUrl(request.account.apiBaseUrl).getOrElse {
        return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, errorMessage = it.message)
      }
    val repoSlug = request.targetSiteOrRepo.trim().removePrefix("https://github.com/").trim('/')
    val parts = repoSlug.split('/')
    if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
      return WebDeploymentExecutionOutcome(
        false,
        DeploymentStage.FAILED,
        errorMessage = "Target repository must use 'owner/repo' format (e.g. octocat/my-site).",
      )
    }
    val owner = parts[0]
    val repo = parts[1].removeSuffix(".git")
    val branch = request.branchOrChannel.trim().ifBlank { "gh-pages" }
    val logs = mutableListOf<String>()
    fun addLog(msg: String) {
      logs += SensitiveDataRedactor.redact(msg, request.knownSecrets + request.authToken)
    }

    try {
      onProgress(DeploymentStage.PREPARING, 15, "Checking GitHub repository $owner/$repo…", logs.toList())
      val existingRefReq =
        Request.Builder()
          .url("$base/repos/$owner/$repo/git/ref/heads/$branch")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Accept", "application/vnd.github+json")
          .get()
          .build()
      var parentCommitSha: String? = null
      var refExists = false
      httpClient.newCall(existingRefReq).execute().use { refResp ->
        if (refResp.isSuccessful) {
          refExists = true
          parentCommitSha =
            runCatching {
              JSONObject(refResp.body?.string().orEmpty()).optJSONObject("object")?.optString("sha")
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
      }

      onProgress(DeploymentStage.UPLOADING, 35, "Creating ${request.files.size} Git blob(s) on GitHub…", logs.toList())
      val treeEntries = JSONArray()
      request.files.forEachIndexed { idx, file ->
        currentCoroutineContext().ensureActive()
        val blobReqJson =
          JSONObject()
            .put("content", Base64.getEncoder().encodeToString(file.bytes))
            .put("encoding", "base64")
        val blobReq =
          Request.Builder()
            .url("$base/repos/$owner/$repo/git/blobs")
            .addHeader("Authorization", "Bearer ${request.authToken}")
            .addHeader("Accept", "application/vnd.github+json")
            .post(blobReqJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val blobSha =
          httpClient.newCall(blobReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
              val safe = SensitiveDataRedactor.redact("Failed creating blob for ${file.deployPath} (HTTP ${resp.code}): ${raw.take(200)}", request.knownSecrets + request.authToken)
              addLog(safe)
              return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
            }
            JSONObject(raw).getString("sha")
          }
        treeEntries.put(
          JSONObject()
            .put("path", file.deployPath.trimStart('/'))
            .put("mode", "100644")
            .put("type", "blob")
            .put("sha", blobSha)
        )
        val pct = 35 + (((idx + 1).toFloat() / request.files.size.coerceAtLeast(1)) * 35).toInt()
        onProgress(DeploymentStage.UPLOADING, pct, "Uploaded blob ${idx + 1}/${request.files.size}: ${file.deployPath}", logs.toList())
      }

      val treeReq =
        Request.Builder()
          .url("$base/repos/$owner/$repo/git/trees")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Accept", "application/vnd.github+json")
          .post(JSONObject().put("tree", treeEntries).toString().toRequestBody("application/json".toMediaType()))
          .build()
      val treeSha =
        httpClient.newCall(treeReq).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            val safe = SensitiveDataRedactor.redact("Failed creating Git tree (HTTP ${resp.code}): ${raw.take(200)}", request.knownSecrets + request.authToken)
            addLog(safe)
            return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
          }
          JSONObject(raw).getString("sha")
        }

      val commitBody =
        JSONObject()
          .put("message", "Deploy ${request.project.name} (${request.environment.displayName}) via Oasis")
          .put("tree", treeSha)
          .apply {
            if (!parentCommitSha.isNullOrBlank()) {
              put("parents", JSONArray().put(parentCommitSha))
            }
          }
      val commitReq =
        Request.Builder()
          .url("$base/repos/$owner/$repo/git/commits")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Accept", "application/vnd.github+json")
          .post(commitBody.toString().toRequestBody("application/json".toMediaType()))
          .build()
      val commitSha =
        httpClient.newCall(commitReq).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            val safe = SensitiveDataRedactor.redact("Failed creating Pages commit (HTTP ${resp.code}): ${raw.take(200)}", request.knownSecrets + request.authToken)
            addLog(safe)
            return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
          }
          JSONObject(raw).getString("sha")
        }

      val refBuilder = Request.Builder().addHeader("Authorization", "Bearer ${request.authToken}").addHeader("Accept", "application/vnd.github+json")
      val refUpdateReq =
        if (refExists) {
          refBuilder
            .url("$base/repos/$owner/$repo/git/refs/heads/$branch")
            .patch(JSONObject().put("sha", commitSha).put("force", true).toString().toRequestBody("application/json".toMediaType()))
            .build()
        } else {
          refBuilder
            .url("$base/repos/$owner/$repo/git/refs")
            .post(JSONObject().put("ref", "refs/heads/$branch").put("sha", commitSha).toString().toRequestBody("application/json".toMediaType()))
            .build()
        }
      httpClient.newCall(refUpdateReq).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val safe = SensitiveDataRedactor.redact("Failed updating branch '$branch' (HTTP ${resp.code}): ${raw.take(200)}", request.knownSecrets + request.authToken)
          addLog(safe)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
        }
      }
      addLog("Published ${request.files.size} file(s) to branch '$branch' (${commitSha.take(7)}).")

      onProgress(DeploymentStage.PUBLISHING, 85, "Checking GitHub Pages URL…", logs.toList())
      var pagesUrl: String? = null
      val pagesGetReq =
        Request.Builder()
          .url("$base/repos/$owner/$repo/pages")
          .addHeader("Authorization", "Bearer ${request.authToken}")
          .addHeader("Accept", "application/vnd.github+json")
          .get()
          .build()
      httpClient.newCall(pagesGetReq).execute().use { resp ->
        if (resp.isSuccessful) {
          pagesUrl = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("html_url") }.getOrNull()?.takeIf { it.isNotBlank() }
        } else if (resp.code == 404) {
          val enableBody = JSONObject().put("source", JSONObject().put("branch", branch).put("path", "/"))
          val enableReq =
            Request.Builder()
              .url("$base/repos/$owner/$repo/pages")
              .addHeader("Authorization", "Bearer ${request.authToken}")
              .addHeader("Accept", "application/vnd.github+json")
              .post(enableBody.toString().toRequestBody("application/json".toMediaType()))
              .build()
          httpClient.newCall(enableReq).execute().use { enResp ->
            if (enResp.isSuccessful) {
              pagesUrl = runCatching { JSONObject(enResp.body?.string().orEmpty()).optString("html_url") }.getOrNull()?.takeIf { it.isNotBlank() }
            }
          }
        }
      }

      if (pagesUrl.isNullOrBlank()) {
        val msg = "Branch '$branch' updated (${commitSha.take(7)}), but GitHub Pages did not return a published site URL. Ensure Pages is enabled on $owner/$repo."
        addLog(msg)
        return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = commitSha, logs = logs, errorMessage = msg)
      }

      addLog("GitHub Pages site live at $pagesUrl")
      return WebDeploymentExecutionOutcome(true, DeploymentStage.SUCCESSFUL, pagesUrl, commitSha, logs)
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      val msg = SensitiveDataRedactor.redact("GitHub Pages deployment error: ${e.message ?: "network error"}", request.knownSecrets + request.authToken)
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = msg)
    }
  }
}

/**
 * Custom HTTPS or loopback deployment worker implementing:
 * - `GET /health`
 * - `POST /v1/deploys`
 * - `GET /v1/deploys/{id}`
 * - `POST /v1/deploys/{id}/cancel`
 */
class CustomWebhookDeploymentAdapter(
  private val httpClient: OkHttpClient = defaultPublishingOkHttpClient(),
) : WebDeploymentAdapter {
  override val providerKind: PublishingProviderKind = PublishingProviderKind.CUSTOM_WEBHOOK_WORKER

  override fun validateEndpointUrl(rawUrl: String): Result<String> =
    PublishingUrlValidator.validateUrl(rawUrl = rawUrl, label = "Deploy Worker URL")

  override suspend fun verifyConnection(
    account: HostingAccount,
    authToken: String,
    knownSecrets: Collection<String>,
  ): HostingConnectionProbeResult {
    val base =
      validateEndpointUrl(account.apiBaseUrl).getOrElse {
        return HostingConnectionProbeResult(false, message = it.message ?: "Invalid worker URL.")
      }
    val req =
      Request.Builder()
        .url("$base/health")
        .apply {
          if (authToken.isNotBlank()) addHeader("Authorization", "Bearer $authToken")
        }
        .get()
        .build()
    return try {
      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return HostingConnectionProbeResult(
            false,
            message = SensitiveDataRedactor.redact("Deploy worker returned HTTP ${resp.code}: ${raw.take(200)}", knownSecrets),
          )
        }
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val label = json?.optString("workerName")?.ifBlank { base } ?: base
        HostingConnectionProbeResult(
          success = true,
          accountIdentifier = label,
          scopes = "deploy:write",
          message = "Connected to deploy worker: $label",
        )
      }
    } catch (e: IOException) {
      HostingConnectionProbeResult(
        false,
        message = SensitiveDataRedactor.redact("Deploy worker unreachable: ${e.message}", knownSecrets),
      )
    }
  }

  override suspend fun deploy(
    request: WebDeploymentExecutionRequest,
    onProgress: suspend (DeploymentStage, Int?, String, List<String>) -> Unit,
  ): WebDeploymentExecutionOutcome {
    val effectiveUrl = request.account.apiBaseUrl.ifBlank { request.targetSiteOrRepo }
    val base =
      validateEndpointUrl(effectiveUrl).getOrElse {
        return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, errorMessage = it.message)
      }
    val logs = mutableListOf<String>()
    fun addLog(msg: String) {
      logs += SensitiveDataRedactor.redact(msg, request.knownSecrets + request.authToken)
    }

    onProgress(DeploymentStage.PREPARING, null, "Submitting ${request.files.size} file(s) to deploy worker…", logs.toList())
    val filesArr = JSONArray()
    request.files.forEach { file ->
      filesArr.put(
        JSONObject()
          .put("path", file.deployPath.trimStart('/'))
          .put("base64", Base64.getEncoder().encodeToString(file.bytes))
      )
    }
    val envObj = JSONObject()
    request.environmentVariables.forEach { (k, v) -> envObj.put(k, v) }

    val submitJson =
      JSONObject()
        .put("deploymentId", request.deploymentId)
        .put("projectId", request.project.id)
        .put("projectName", request.project.name)
        .put("method", request.method.name)
        .put("environment", request.environment.storageKey)
        .put("target", request.targetSiteOrRepo)
        .put("branch", request.branchOrChannel)
        .put("outputDirectory", request.outputDirectory)
        .put("buildCommand", request.buildCommand)
        .put("env", envObj)
        .put("files", filesArr)

    var remoteId: String = request.deploymentId
    try {
      val submitReq =
        Request.Builder()
          .url("$base/v1/deploys")
          .apply {
            if (request.authToken.isNotBlank()) addHeader("Authorization", "Bearer ${request.authToken}")
          }
          .post(submitJson.toString().toRequestBody("application/json".toMediaType()))
          .build()

      var stateStr = ""
      var publishedUrl: String? = null
      var errMsg: String? = null
      var progress: Int? = null

      httpClient.newCall(submitReq).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val safe = SensitiveDataRedactor.redact("Deploy worker rejected request (HTTP ${resp.code}): ${raw.take(240)}", request.knownSecrets + request.authToken)
          addLog(safe)
          return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, logs = logs, errorMessage = safe)
        }
        val j = runCatching { JSONObject(raw) }.getOrNull()
        if (j != null) {
          remoteId = j.optString("id").ifBlank { remoteId }
          stateStr = j.optString("stage").ifBlank { j.optString("status") }
          publishedUrl = j.optString("publishedUrl").ifBlank { j.optString("url") }.takeIf { it.isNotBlank() }
          errMsg = j.optString("error").ifBlank { j.optString("errorMessage") }.takeIf { it.isNotBlank() }
          progress = if (j.has("progressPercent") && !j.isNull("progressPercent")) j.optInt("progressPercent") else null
          j.optJSONArray("logs")?.let { arr ->
            for (i in 0 until arr.length()) addLog(arr.optString(i))
          }
        }
      }

      var pollAttempts = 0
      while (pollAttempts < 30) {
        currentCoroutineContext().ensureActive()
        val stage = mapWorkerStage(stateStr)
        if (stage == DeploymentStage.SUCCESSFUL) {
          if (publishedUrl.isNullOrBlank()) {
            val safe = "Deploy worker reported success without returning a published URL."
            addLog(safe)
            return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = remoteId, logs = logs, errorMessage = safe)
          }
          addLog("Worker published release at $publishedUrl")
          return WebDeploymentExecutionOutcome(true, DeploymentStage.SUCCESSFUL, publishedUrl, remoteId, logs)
        }
        if (stage == DeploymentStage.FAILED || stage == DeploymentStage.CANCELLED) {
          val safe = SensitiveDataRedactor.redact(errMsg ?: "Deploy worker reported ${stage.label}.", request.knownSecrets + request.authToken)
          addLog(safe)
          return WebDeploymentExecutionOutcome(false, stage, providerDeploymentId = remoteId, logs = logs, errorMessage = safe)
        }
        onProgress(stage, progress, "Worker status: ${stage.label}", logs.toList())
        delay(250)
        pollAttempts++
        val pollReq =
          Request.Builder()
            .url("$base/v1/deploys/$remoteId")
            .apply {
              if (request.authToken.isNotBlank()) addHeader("Authorization", "Bearer ${request.authToken}")
            }
            .get()
            .build()
        httpClient.newCall(pollReq).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            val safe = SensitiveDataRedactor.redact("Worker status poll failed (HTTP ${resp.code}): ${raw.take(200)}", request.knownSecrets + request.authToken)
            addLog(safe)
            return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = remoteId, logs = logs, errorMessage = safe)
          }
          val j = JSONObject(raw)
          stateStr = j.optString("stage").ifBlank { j.optString("status") }
          publishedUrl = j.optString("publishedUrl").ifBlank { j.optString("url") }.takeIf { it.isNotBlank() } ?: publishedUrl
          errMsg = j.optString("error").ifBlank { j.optString("errorMessage") }.takeIf { it.isNotBlank() } ?: errMsg
          progress = if (j.has("progressPercent") && !j.isNull("progressPercent")) j.optInt("progressPercent") else null
          j.optJSONArray("logs")?.let { arr ->
            logs.clear()
            for (i in 0 until arr.length()) addLog(arr.optString(i))
          }
        }
      }

      val msg = "Timed out waiting for deploy worker ($remoteId)."
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = remoteId, logs = logs, errorMessage = msg)
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      val msg = SensitiveDataRedactor.redact("Deploy worker error: ${e.message ?: "network error"}", request.knownSecrets + request.authToken)
      addLog(msg)
      return WebDeploymentExecutionOutcome(false, DeploymentStage.FAILED, providerDeploymentId = remoteId, logs = logs, errorMessage = msg)
    }
  }

  override suspend fun cancelDeployment(
    account: HostingAccount,
    authToken: String,
    providerDeploymentId: String?,
  ) {
    val deployId = providerDeploymentId?.takeIf { it.isNotBlank() } ?: return
    val base = validateEndpointUrl(account.apiBaseUrl).getOrNull() ?: return
    runCatching {
      val req =
        Request.Builder()
          .url("$base/v1/deploys/$deployId/cancel")
          .apply {
            if (authToken.isNotBlank()) addHeader("Authorization", "Bearer $authToken")
          }
          .post(ByteArray(0).toRequestBody("application/json".toMediaType()))
          .build()
      httpClient.newCall(req).execute().close()
    }
  }

  private fun mapWorkerStage(raw: String): DeploymentStage =
    when (raw.trim().uppercase()) {
      "PENDING", "QUEUED" -> DeploymentStage.PENDING
      "PREPARING" -> DeploymentStage.PREPARING
      "BUILDING" -> DeploymentStage.BUILDING
      "UPLOADING" -> DeploymentStage.UPLOADING
      "PUBLISHING" -> DeploymentStage.PUBLISHING
      "SUCCESS", "SUCCEEDED", "SUCCESSFUL", "READY", "PUBLISHED" -> DeploymentStage.SUCCESSFUL
      "CANCELLED", "CANCELED" -> DeploymentStage.CANCELLED
      "FAILED", "ERROR" -> DeploymentStage.FAILED
      else -> DeploymentStage.PUBLISHING
    }
}
