package com.example.data.build

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.projects.ProjectArchiveService
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.BuildStage
import com.example.domain.model.Project
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ReleaseSigningCredentials
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

object AndroidBuildUrlValidator {
  fun validateWorkerUrl(rawUrl: String): Result<String> {
    val trimmed = rawUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Build worker URL cannot be blank."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrNull()
        ?: return Result.failure(IllegalArgumentException("Invalid build worker URL format."))
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (host.isBlank()) {
      return Result.failure(IllegalArgumentException("Build worker URL must include a valid host."))
    }
    val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
    return when {
      scheme == "https" -> Result.success(trimmed)
      scheme == "http" && isLoopback -> Result.success(trimmed)
      scheme == "http" ->
        Result.failure(
          IllegalArgumentException(
            "Plaintext HTTP build worker URLs are restricted to loopback hosts (localhost / 127.0.0.1). Use HTTPS for remote workers."
          )
        )
      else ->
        Result.failure(
          IllegalArgumentException("Unsupported URL scheme '$scheme'. Use https:// (or http://localhost).")
        )
    }
  }
}

sealed interface RemoteBuildExecutionOutcome {
  data class Succeeded(
    val artifactFile: File,
    val apkFileName: String,
    val signatureKind: ApkSignatureKind,
    val sizeBytes: Long,
    val sha256: String,
    val logs: String,
  ) : RemoteBuildExecutionOutcome

  data class Failed(
    val message: String,
    val logs: String,
  ) : RemoteBuildExecutionOutcome
}

/**
 * Communicates with an external HTTPS / loopback Gradle Android Build Worker to compile
 * native Android projects into verified binary .apk artifacts.
 */
class RemoteGradleBuildExecutor(
  val artifactStorage: BuildArtifactStorage,
  private val archiveService: ProjectArchiveService = ProjectArchiveService(),
  private val pollIntervalMs: Long = 1000L,
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .build(),
) {

  suspend fun probeEnvironment(
    workerUrl: String,
    authToken: String?,
  ): AndroidEnvironmentReport =
    withContext(Dispatchers.IO) {
      val cleanUrl = workerUrl.trim().trimEnd('/')
      val hasToken = !authToken.isNullOrBlank()
      if (cleanUrl.isEmpty()) {
        return@withContext AndroidEnvironmentReport(
          activeMode = BuildRunnerMode.UNAVAILABLE,
          isOnDeviceGradleAvailable = false,
          remoteWorkerUrl = "",
          hasWorkerAuthToken = hasToken,
          workerReachable = false,
          missingTools = listOf("Remote Android Build Worker URL"),
          summary =
            "On-device Gradle execution is unavailable inside Android apps. Configure a reachable Remote Android Build Worker (HTTPS or loopback) to compile APKs.",
        )
      }

      val validated = AndroidBuildUrlValidator.validateWorkerUrl(cleanUrl)
      if (validated.isFailure) {
        return@withContext AndroidEnvironmentReport(
          activeMode = BuildRunnerMode.UNAVAILABLE,
          isOnDeviceGradleAvailable = false,
          remoteWorkerUrl = cleanUrl,
          hasWorkerAuthToken = hasToken,
          workerReachable = false,
          missingTools = listOf("Valid HTTPS / loopback worker URL"),
          summary = validated.exceptionOrNull()?.message ?: "Invalid worker URL.",
        )
      }
      val baseUrl = validated.getOrThrow()

      val secrets = listOfNotNull(authToken)
      val healthResult = runCatching {
        val reqBuilder = Request.Builder().url("$baseUrl/health").get()
        if (!authToken.isNullOrBlank()) {
          reqBuilder.header("Authorization", "Bearer $authToken")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            error("HTTP ${resp.code}: ${body.take(180)}")
          }
          val json = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
          val ok = json.optBoolean("ok", true)
          if (!ok) {
            error(json.optString("error", "Worker reported unhealthy status."))
          }
          val version = json.optString("version").takeIf { it.isNotBlank() }
          val builders = parseStringArray(json.optJSONArray("builders"))
          version to builders
        }
      }

      healthResult.fold(
        onSuccess = { (version, builders) ->
          AndroidEnvironmentReport(
            activeMode = BuildRunnerMode.REMOTE_WORKER,
            isOnDeviceGradleAvailable = false,
            remoteWorkerUrl = baseUrl,
            hasWorkerAuthToken = hasToken,
            workerReachable = true,
            workerVersion = version,
            supportedBuilders = builders,
            missingTools = emptyList(),
            summary =
              "Connected to Remote Android Build Worker${version?.let { " ($it)" }.orEmpty()} at $baseUrl.",
          )
        },
        onFailure = { err ->
          val msg = redactSecrets(err.message ?: "Connection failed", secrets)
          AndroidEnvironmentReport(
            activeMode = BuildRunnerMode.UNAVAILABLE,
            isOnDeviceGradleAvailable = false,
            remoteWorkerUrl = baseUrl,
            hasWorkerAuthToken = hasToken,
            workerReachable = false,
            missingTools = listOf("Reachable Gradle worker at $baseUrl"),
            summary = "Build worker unreachable ($msg). Verify the worker process and URL.",
          )
        },
      )
    }

  suspend fun executeBuild(
    buildId: String,
    project: Project,
    effectiveFiles: List<ProjectFile>,
    config: ProjectBuildConfig,
    variant: AndroidBuildVariant,
    releaseSigning: ReleaseSigningCredentials?,
    workerUrl: String,
    authToken: String?,
    onProgress: (ActiveBuildStatus) -> Unit,
  ): RemoteBuildExecutionOutcome =
    withContext(Dispatchers.IO) {
      val secrets =
        listOfNotNull(
          authToken,
          releaseSigning?.keystorePassword,
          releaseSigning?.keyPassword,
          releaseSigning?.keystorePathOrBase64?.takeIf { it.length > 24 },
        )

      val baseUrl =
        AndroidBuildUrlValidator.validateWorkerUrl(workerUrl).getOrElse { err ->
          return@withContext RemoteBuildExecutionOutcome.Failed(
            message = redactSecrets(err.message ?: "Invalid worker URL.", secrets),
            logs = "",
          )
        }

      val zipBaos = ByteArrayOutputStream()
      when (
        val zipRes =
          archiveService.exportProjectToZip(
            project = project,
            files = effectiveFiles,
            outputStream = zipBaos,
            excludeSecretFiles = true,
          )
      ) {
        is ProjectOperationResult.Error ->
          return@withContext RemoteBuildExecutionOutcome.Failed(
            message = redactSecrets(zipRes.message, secrets),
            logs = "",
          )
        is ProjectOperationResult.Success -> Unit
      }

      val multipartBuilder =
        MultipartBody.Builder()
          .setType(MultipartBody.FORM)
          .addFormDataPart(
            "archive",
            "workspace.zip",
            zipBaos.toByteArray().toRequestBody("application/zip".toMediaType()),
          )
          .addFormDataPart("projectId", project.id)
          .addFormDataPart("projectName", project.name)
          .addFormDataPart("applicationId", config.applicationId)
          .addFormDataPart("versionName", config.versionName)
          .addFormDataPart("versionCode", config.versionCode.toString())
          .addFormDataPart("minSdk", config.minSdk.toString())
          .addFormDataPart("targetSdk", config.targetSdk.toString())
          .addFormDataPart("variant", variant.storageKey)

      if (variant == AndroidBuildVariant.RELEASE && releaseSigning != null) {
        val signingJson =
          JSONObject()
            .put("keystore", releaseSigning.keystorePathOrBase64)
            .put("keystorePassword", releaseSigning.keystorePassword)
            .put("keyAlias", releaseSigning.keyAlias)
            .put("keyPassword", releaseSigning.keyPassword)
            .toString()
        multipartBuilder.addFormDataPart("releaseSigning", signingJson)
      }

      var jobId: String? = null
      val accumulatedLogs = mutableListOf<String>()

      try {
        val submitReqBuilder =
          Request.Builder()
            .url("$baseUrl/v1/builds")
            .post(multipartBuilder.build())
        if (!authToken.isNullOrBlank()) {
          submitReqBuilder.header("Authorization", "Bearer $authToken")
        }

        var latestJson =
          client.newCall(submitReqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
              val errMsg = redactSecrets("Build submission failed (HTTP ${resp.code}): ${body.take(240)}", secrets)
              return@withContext RemoteBuildExecutionOutcome.Failed(
                message = errMsg,
                logs = errMsg,
              )
            }
            JSONObject(body)
          }

        jobId = latestJson.optString("jobId").takeIf { it.isNotBlank() }

        while (true) {
          coroutineContext.ensureActive()
          val rawStage = latestJson.optString("stage", "PREPARING")
          val stage = BuildStage.fromStorageKey(rawStage)
          val progress =
            if (latestJson.has("progressPercent")) latestJson.optInt("progressPercent").coerceIn(0, 100)
            else null
          val statusMessage =
            redactSecrets(
              latestJson.optString("statusMessage").ifBlank { stage.label },
              secrets,
            )
          val parsedLogs = parseStringArray(latestJson.optJSONArray("logs")).map { redactSecrets(it, secrets) }
          if (parsedLogs.isNotEmpty()) {
            accumulatedLogs.clear()
            accumulatedLogs.addAll(parsedLogs)
          }

          onProgress(
            ActiveBuildStatus(
              projectId = project.id,
              buildId = buildId,
              stage = stage,
              progressPercent = progress,
              statusMessage = statusMessage,
              logs = accumulatedLogs.toList(),
              canCancel = !stage.isTerminal,
            )
          )

          when (stage) {
            BuildStage.SUCCEEDED -> {
              val artifactPathOrUrl = latestJson.optString("artifactUrl").trim()
              if (artifactPathOrUrl.isEmpty()) {
                return@withContext RemoteBuildExecutionOutcome.Failed(
                  message = "Build worker reported success without providing an APK artifact URL.",
                  logs = accumulatedLogs.joinToString("\n"),
                )
              }
              val downloadUrl = resolveArtifactUrl(baseUrl, artifactPathOrUrl)
                ?: return@withContext RemoteBuildExecutionOutcome.Failed(
                  message = "Build worker returned an unsafe or malformed APK artifact URL.",
                  logs = accumulatedLogs.joinToString("\n"),
                )

              val defaultFileName = "${project.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}-${variant.storageKey}.apk"
              val apkFileName = latestJson.optString("apkFileName").ifBlank { defaultFileName }
              val targetFile = artifactStorage.allocateArtifactFile(project.id, buildId, apkFileName)

              val dlReqBuilder = Request.Builder().url(downloadUrl).get()
              if (!authToken.isNullOrBlank()) {
                dlReqBuilder.header("Authorization", "Bearer $authToken")
              }
              client.newCall(dlReqBuilder.build()).execute().use { dlResp ->
                if (!dlResp.isSuccessful) {
                  artifactStorage.deleteArtifact(targetFile.absolutePath)
                  return@withContext RemoteBuildExecutionOutcome.Failed(
                    message = "Failed to download compiled APK (HTTP ${dlResp.code}).",
                    logs = accumulatedLogs.joinToString("\n"),
                  )
                }
                val bodyStream =
                  dlResp.body?.byteStream()
                    ?: run {
                      artifactStorage.deleteArtifact(targetFile.absolutePath)
                      return@withContext RemoteBuildExecutionOutcome.Failed(
                        message = "Build worker returned an empty APK response.",
                        logs = accumulatedLogs.joinToString("\n"),
                      )
                    }
                FileOutputStream(targetFile).use { fos ->
                  bodyStream.copyTo(fos)
                }
              }

              return@withContext when (val verification = artifactStorage.verifyApkFile(targetFile)) {
                is ApkVerificationResult.Invalid -> {
                  artifactStorage.deleteArtifact(targetFile.absolutePath)
                  RemoteBuildExecutionOutcome.Failed(
                    message = "Downloaded artifact failed binary APK verification: ${verification.reason}",
                    logs = accumulatedLogs.joinToString("\n"),
                  )
                }
                is ApkVerificationResult.Valid -> {
                  val signatureKind =
                    if (latestJson.has("signatureKind")) {
                      ApkSignatureKind.fromStorageKey(latestJson.optString("signatureKind"))
                    } else if (variant == AndroidBuildVariant.RELEASE) {
                      ApkSignatureKind.RELEASE_SIGNED
                    } else {
                      ApkSignatureKind.DEBUG_SIGNED
                    }
                  RemoteBuildExecutionOutcome.Succeeded(
                    artifactFile = targetFile,
                    apkFileName = targetFile.name,
                    signatureKind = signatureKind,
                    sizeBytes = verification.sizeBytes,
                    sha256 = verification.sha256,
                    logs = accumulatedLogs.joinToString("\n"),
                  )
                }
              }
            }

            BuildStage.FAILED -> {
              val errMsg =
                redactSecrets(
                  latestJson.optString("error").ifBlank { statusMessage.ifBlank { "Remote Gradle build failed." } },
                  secrets,
                )
              return@withContext RemoteBuildExecutionOutcome.Failed(
                message = errMsg,
                logs = accumulatedLogs.joinToString("\n"),
              )
            }

            BuildStage.CANCELLED -> {
              return@withContext RemoteBuildExecutionOutcome.Failed(
                message = "Build cancelled.",
                logs = accumulatedLogs.joinToString("\n"),
              )
            }

            else -> {
              delay(pollIntervalMs)
              coroutineContext.ensureActive()
              val activeJobId =
                jobId
                  ?: return@withContext RemoteBuildExecutionOutcome.Failed(
                    message = "Build worker returned non-terminal status without a jobId.",
                    logs = accumulatedLogs.joinToString("\n"),
                  )
              val pollReqBuilder = Request.Builder().url("$baseUrl/v1/builds/$activeJobId").get()
              if (!authToken.isNullOrBlank()) {
                pollReqBuilder.header("Authorization", "Bearer $authToken")
              }
              latestJson =
                client.newCall(pollReqBuilder.build()).execute().use { pollResp ->
                  val body = pollResp.body?.string().orEmpty()
                  if (!pollResp.isSuccessful) {
                    val errMsg =
                      redactSecrets("Build status poll failed (HTTP ${pollResp.code}): ${body.take(200)}", secrets)
                    return@withContext RemoteBuildExecutionOutcome.Failed(
                      message = errMsg,
                      logs = accumulatedLogs.joinToString("\n"),
                    )
                  }
                  JSONObject(body)
                }
            }
          }
        }
      } catch (ce: CancellationException) {
        val activeJobId = jobId
        if (activeJobId != null) {
          withContext(NonCancellable + Dispatchers.IO) {
            cancelRemoteJob(baseUrl, authToken, activeJobId)
          }
        }
        throw ce
      } catch (t: Throwable) {
        val msg = redactSecrets(t.message ?: "Remote Gradle build execution failed.", secrets)
        return@withContext RemoteBuildExecutionOutcome.Failed(
          message = msg,
          logs = (accumulatedLogs + msg).joinToString("\n"),
        )
      }
      @Suppress("UNREACHABLE_CODE")
      return@withContext RemoteBuildExecutionOutcome.Failed(
        message = "Build terminated unexpectedly.",
        logs = accumulatedLogs.joinToString("\n"),
      )
    }

  private fun cancelRemoteJob(
    baseUrl: String,
    authToken: String?,
    jobId: String,
  ) {
    runCatching {
      val reqBuilder =
        Request.Builder()
          .url("$baseUrl/v1/builds/$jobId/cancel")
          .post("{}".toRequestBody("application/json".toMediaType()))
      if (!authToken.isNullOrBlank()) {
        reqBuilder.header("Authorization", "Bearer $authToken")
      }
      client.newCall(reqBuilder.build()).execute().close()
    }
  }

  private fun resolveArtifactUrl(
    baseUrl: String,
    artifactUrl: String,
  ): String? {
    val resolved =
      if (artifactUrl.startsWith("/")) "$baseUrl$artifactUrl"
      else if (artifactUrl.startsWith("http://") || artifactUrl.startsWith("https://")) artifactUrl
      else "$baseUrl/$artifactUrl"
    return AndroidBuildUrlValidator.validateWorkerUrl(resolved).getOrNull()
  }

  private fun parseStringArray(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val item = arr.optString(i)
        if (item.isNotBlank()) add(item)
      }
    }
  }

  private fun redactSecrets(
    text: String,
    extraSecrets: List<String>,
  ): String =
    SensitiveDataRedactor.redact(
      text = text,
      knownSecrets = extraSecrets.filter { it.isNotBlank() },
    )
}
