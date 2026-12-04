package com.example.data.build

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.projects.ProjectArchiveService
import com.example.data.security.SecretFilePolicy
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.BuildStage
import com.example.domain.model.Project
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ReleaseSigningCredentials
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

object AndroidBuildUrlValidator {
  private val loopbackHosts = setOf("127.0.0.1", "localhost", "::1", "[::1]")

  fun validateWorkerUrl(rawUrl: String): Result<String> {
    val trimmed = rawUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Build worker URL cannot be empty."))
    }
    val uri =
      runCatching { URI(trimmed) }.getOrElse {
        return Result.failure(IllegalArgumentException("Malformed build worker URL."))
      }
    val scheme = uri.scheme?.lowercase() ?: ""
    val host = uri.host?.lowercase() ?: ""
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("Build worker URL must include a valid host."))
    }
    if (scheme == "https") {
      return Result.success(trimmed)
    }
    if (scheme == "http" && host in loopbackHosts) {
      return Result.success(trimmed)
    }
    return Result.failure(
      IllegalArgumentException(
        "Cleartext HTTP is restricted to localhost/127.0.0.1. Use HTTPS for remote Android build workers.",
      ),
    )
  }
}

sealed interface RemoteBuildExecutionResult {
  data class Succeeded(
    val apkFile: File,
    val apkFileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val signatureKind: ApkSignatureKind,
    val logs: String,
  ) : RemoteBuildExecutionResult

  data class Failed(
    val errorMessage: String,
    val logs: String,
  ) : RemoteBuildExecutionResult

  data class Cancelled(
    val logs: String,
  ) : RemoteBuildExecutionResult
}

/**
 * Executes remote Gradle Android APK builds against a configured HTTP(S) worker,
 * streams progress/log updates, enforces secret redaction, supports cancellation,
 * and verifies downloaded APK binaries.
 */
class RemoteGradleBuildExecutor(
  private val artifactStorage: BuildArtifactStorage,
  private val archiveService: ProjectArchiveService = ProjectArchiveService(),
  private val pollIntervalMs: Long = 1_500L,
) {

  suspend fun checkHealth(
    workerUrl: String,
    authToken: String?,
  ): AndroidEnvironmentReport =
    withContext(Dispatchers.IO) {
      val trimmed = workerUrl.trim().trimEnd('/')
      if (trimmed.isEmpty()) {
        return@withContext AndroidEnvironmentReport(
          activeMode = BuildRunnerMode.UNAVAILABLE,
          isOnDeviceGradleAvailable = false,
          remoteWorkerUrl = "",
          hasWorkerAuthToken = !authToken.isNullOrBlank(),
          workerReachable = false,
          missingTools = listOf("Configured Remote Android Build Worker"),
          summary = "No Android build worker URL configured. Configure a remote Gradle build worker to compile APKs.",
        )
      }
      val urlCheck = AndroidBuildUrlValidator.validateWorkerUrl(trimmed)
      if (urlCheck.isFailure) {
        return@withContext AndroidEnvironmentReport(
          activeMode = BuildRunnerMode.UNAVAILABLE,
          isOnDeviceGradleAvailable = false,
          remoteWorkerUrl = trimmed,
          hasWorkerAuthToken = !authToken.isNullOrBlank(),
          workerReachable = false,
          missingTools = listOf("Valid HTTPS or Loopback Build Worker URL"),
          summary = urlCheck.exceptionOrNull()?.message ?: "Invalid build worker URL.",
        )
      }
      val validUrl = urlCheck.getOrThrow()
      val healthResult =
        runCatching {
          val conn = (URL("$validUrl/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            if (!authToken.isNullOrBlank()) {
              setRequestProperty("Authorization", "Bearer $authToken")
            }
          }
          try {
            val code = conn.responseCode
            val body =
              (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            code to body
          } finally {
            conn.disconnect()
          }
        }

      healthResult.fold(
        onSuccess = { (code, body) ->
          if (code !in 200..299) {
            AndroidEnvironmentReport(
              activeMode = BuildRunnerMode.REMOTE_WORKER,
              isOnDeviceGradleAvailable = false,
              remoteWorkerUrl = validUrl,
              hasWorkerAuthToken = !authToken.isNullOrBlank(),
              workerReachable = false,
              summary = "Build worker returned HTTP $code on /health.",
            )
          } else {
            val json = runCatching { JSONObject(body) }.getOrNull()
            val ok = json?.optBoolean("ok", true) ?: true
            val version = json?.optString("version")?.takeIf { it.isNotBlank() }
            val builders =
              json?.optJSONArray("builders")?.let { arr ->
                (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotBlank() } }
              }.orEmpty()
            AndroidEnvironmentReport(
              activeMode = if (ok) BuildRunnerMode.REMOTE_WORKER else BuildRunnerMode.UNAVAILABLE,
              isOnDeviceGradleAvailable = false,
              remoteWorkerUrl = validUrl,
              hasWorkerAuthToken = !authToken.isNullOrBlank(),
              workerReachable = ok,
              workerVersion = version,
              supportedBuilders = builders,
              summary =
                if (ok) {
                  "Connected to remote Android Gradle worker${version?.let { " ($it)" }.orEmpty()}."
                } else {
                  "Remote build worker reported unhealthy status."
                },
            )
          }
        },
        onFailure = { err ->
          AndroidEnvironmentReport(
            activeMode = BuildRunnerMode.REMOTE_WORKER,
            isOnDeviceGradleAvailable = false,
            remoteWorkerUrl = validUrl,
            hasWorkerAuthToken = !authToken.isNullOrBlank(),
            workerReachable = false,
            summary = "Build worker unreachable: ${err.message ?: "connection failed"}",
          )
        },
      )
    }

  suspend fun executeRemoteBuild(
    buildId: String,
    project: Project,
    files: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    config: ProjectBuildConfig,
    variant: AndroidBuildVariant,
    workerUrl: String,
    authToken: String?,
    releaseSigning: ReleaseSigningCredentials?,
    onProgress: (stage: BuildStage, progress: Int?, message: String, logs: List<String>) -> Unit,
  ): RemoteBuildExecutionResult =
    withContext(Dispatchers.IO) {
      val extraSecrets =
        listOfNotNull(
          authToken?.takeIf { it.isNotBlank() },
          releaseSigning?.keystorePassword?.takeIf { it.isNotBlank() },
          releaseSigning?.keyPassword?.takeIf { it.isNotBlank() },
          releaseSigning?.keystorePathOrBase64?.takeIf { it.length > 16 },
        )

      fun redact(text: String): String =
        SensitiveDataRedactor.redact(text, extraSecrets)

      val urlValidation = AndroidBuildUrlValidator.validateWorkerUrl(workerUrl)
      if (urlValidation.isFailure) {
        return@withContext RemoteBuildExecutionResult.Failed(
          errorMessage = urlValidation.exceptionOrNull()?.message ?: "Invalid build worker URL.",
          logs = "",
        )
      }
      val baseUrl = urlValidation.getOrThrow()

      val zipBytes = createProjectBundleBytes(project, files, unsavedOverrides)
      var currentLogs = mutableListOf("> Packaged workspace (${zipBytes.size} bytes) for ${variant.displayName}")
      onProgress(BuildStage.PREPARING, 10, "Uploading workspace snapshot to build worker…", currentLogs.toList())

      var activeJobId: String? = null
      try {
        val submitJson =
          submitMultipartBuild(
            baseUrl = baseUrl,
            authToken = authToken,
            zipBytes = zipBytes,
            config = config,
            variant = variant,
            releaseSigning = releaseSigning,
          )
        activeJobId = submitJson.optString("jobId").takeIf { it.isNotBlank() }
        var stage = BuildStage.fromStorageKey(submitJson.optString("stage", "PREPARING"))
        var progress = if (submitJson.has("progressPercent")) submitJson.optInt("progressPercent") else 20
        var statusMsg = redact(submitJson.optString("statusMessage", stage.label))
        val initLogs = parseLogLines(submitJson, ::redact)
        if (initLogs.isNotEmpty()) {
          currentLogs = initLogs.toMutableList()
        }
        onProgress(stage, progress, statusMsg, currentLogs.toList())

        var latestJson = submitJson
        while (!stage.isTerminal && isActive) {
          val jobId = activeJobId
            ?: return@withContext RemoteBuildExecutionResult.Failed(
              errorMessage = "Build worker did not return a jobId.",
              logs = currentLogs.joinToString("\n"),
            )
          delay(pollIntervalMs)
          latestJson = fetchBuildStatus(baseUrl, jobId, authToken)
          stage = BuildStage.fromStorageKey(latestJson.optString("stage", stage.name))
          progress = if (latestJson.has("progressPercent")) latestJson.optInt("progressPercent") else progress
          statusMsg = redact(latestJson.optString("statusMessage", stage.label))
          val polledLogs = parseLogLines(latestJson, ::redact)
          if (polledLogs.isNotEmpty()) {
            currentLogs = polledLogs.toMutableList()
          }
          onProgress(stage, progress, statusMsg, currentLogs.toList())
        }

        if (!isActive || stage == BuildStage.CANCELLED) {
          if (activeJobId != null) {
            withContext(NonCancellable) {
              runCatching { requestRemoteCancel(baseUrl, activeJobId!!, authToken) }
            }
          }
          return@withContext RemoteBuildExecutionResult.Cancelled(
            logs = (currentLogs + "> Build cancelled.").joinToString("\n"),
          )
        }

        if (stage == BuildStage.FAILED) {
          val err = redact(latestJson.optString("errorMessage").ifBlank { statusMsg.ifBlank { "Remote Gradle build failed." } })
          return@withContext RemoteBuildExecutionResult.Failed(
            errorMessage = err,
            logs = currentLogs.joinToString("\n"),
          )
        }

        val artifactPathOrUrl = latestJson.optString("artifactUrl").trim()
        if (artifactPathOrUrl.isEmpty()) {
          return@withContext RemoteBuildExecutionResult.Failed(
            errorMessage = "Build succeeded but worker did not provide an APK artifactUrl.",
            logs = currentLogs.joinToString("\n"),
          )
        }

        val downloadUrl =
          if (artifactPathOrUrl.startsWith("http://") || artifactPathOrUrl.startsWith("https://")) {
            val resolvedCheck = AndroidBuildUrlValidator.validateWorkerUrl(artifactPathOrUrl)
            if (resolvedCheck.isFailure) {
              return@withContext RemoteBuildExecutionResult.Failed(
                errorMessage = "Rejected unsafe artifact download URL.",
                logs = currentLogs.joinToString("\n"),
              )
            }
            artifactPathOrUrl
          } else {
            val rel = if (artifactPathOrUrl.startsWith("/")) artifactPathOrUrl else "/$artifactPathOrUrl"
            "$baseUrl$rel"
          }

        onProgress(BuildStage.PACKAGING, 95, "Downloading & verifying compiled APK…", currentLogs.toList())
        val downloadedBytes = downloadArtifactBytes(downloadUrl, authToken)
        val rawFileName =
          latestJson.optString("apkFileName").trim().ifBlank {
            val slug = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "-").ifBlank { "app" }
            "$slug-${variant.storageKey}.apk"
          }
        val storedFile = artifactStorage.storeArtifactBytes(project.id, buildId, rawFileName, downloadedBytes)
        when (val verified = artifactStorage.verifyApkFile(storedFile)) {
          is ApkVerificationResult.Invalid -> {
            artifactStorage.deleteArtifact(storedFile.absolutePath)
            val errMsg = "APK verification failed: ${verified.reason}"
            currentLogs += "> ERROR: $errMsg"
            return@withContext RemoteBuildExecutionResult.Failed(
              errorMessage = errMsg,
              logs = currentLogs.joinToString("\n"),
            )
          }
          is ApkVerificationResult.Valid -> {
            val rawSig = latestJson.optString("signatureKind").trim()
            val sigKind =
              if (rawSig.isNotEmpty()) {
                ApkSignatureKind.fromStorageKey(rawSig)
              } else if (variant == AndroidBuildVariant.RELEASE && releaseSigning != null) {
                ApkSignatureKind.RELEASE_SIGNED
              } else {
                ApkSignatureKind.DEBUG_SIGNED
              }
            currentLogs += "> Verified binary APK (${verified.sizeBytes} bytes, sha256=${verified.sha256.take(12)}…)"
            return@withContext RemoteBuildExecutionResult.Succeeded(
              apkFile = storedFile,
              apkFileName = storedFile.name,
              sizeBytes = verified.sizeBytes,
              sha256 = verified.sha256,
              signatureKind = sigKind,
              logs = currentLogs.joinToString("\n"),
            )
          }
        }
      } catch (ce: CancellationException) {
        if (activeJobId != null) {
          withContext(NonCancellable) {
            runCatching { requestRemoteCancel(baseUrl, activeJobId, authToken) }
          }
        }
        throw ce
      } catch (t: Throwable) {
        val msg = redact(t.message ?: "Remote Gradle build execution failed.")
        currentLogs += "> ERROR: $msg"
        return@withContext RemoteBuildExecutionResult.Failed(
          errorMessage = msg,
          logs = currentLogs.joinToString("\n"),
        )
      }
    }

  private fun createProjectBundleBytes(
    project: Project,
    files: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
  ): ByteArray {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      val seen = mutableSetOf<String>()
      files
        .filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
        .sortedBy { it.path }
        .forEach { file ->
          seen += file.path
          zos.putNextEntry(ZipEntry(file.path))
          val content = unsavedOverrides[file.path] ?: file.content.orEmpty()
          zos.write(content.toByteArray(Charsets.UTF_8))
          zos.closeEntry()
        }
      unsavedOverrides.entries
        .filter { (path, _) -> path !in seen && !SecretFilePolicy.isSecretFilePath(path) }
        .sortedBy { it.key }
        .forEach { (path, content) ->
          zos.putNextEntry(ZipEntry(path))
          zos.write(content.toByteArray(Charsets.UTF_8))
          zos.closeEntry()
        }
      if ("oasis.project.json" !in seen) {
        zos.putNextEntry(ZipEntry("oasis.project.json"))
        val meta = JSONObject().put("id", project.id).put("name", project.name).toString()
        zos.write(meta.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
    }
    return baos.toByteArray()
  }

  private fun submitMultipartBuild(
    baseUrl: String,
    authToken: String?,
    zipBytes: ByteArray,
    config: ProjectBuildConfig,
    variant: AndroidBuildVariant,
    releaseSigning: ReleaseSigningCredentials?,
  ): JSONObject {
    val boundary = "----OasisBuildBoundary${UUID.randomUUID().toString().replace("-", "")}"
    val conn = (URL("$baseUrl/v1/builds").openConnection() as HttpURLConnection).apply {
      requestMethod = "POST"
      doOutput = true
      connectTimeout = 10_000
      readTimeout = 30_000
      setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
      if (!authToken.isNullOrBlank()) {
        setRequestProperty("Authorization", "Bearer $authToken")
      }
    }
    try {
      DataOutputStream(conn.outputStream).use { dos ->
        fun writeField(name: String, value: String) {
          dos.writeBytes("--$boundary\r\n")
          dos.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
          dos.write(value.toByteArray(Charsets.UTF_8))
          dos.writeBytes("\r\n")
        }
        writeField("variant", variant.storageKey)
        writeField("applicationId", config.applicationId)
        writeField("appName", config.appName)
        writeField("versionName", config.versionName)
        writeField("versionCode", config.versionCode.toString())
        writeField("minSdk", config.minSdk.toString())
        writeField("targetSdk", config.targetSdk.toString())
        if (variant == AndroidBuildVariant.RELEASE && releaseSigning != null) {
          writeField("keyAlias", releaseSigning.keyAlias)
          writeField("keystorePassword", releaseSigning.keystorePassword)
          writeField("keyPassword", releaseSigning.keyPassword)
          writeField("keystore", releaseSigning.keystorePathOrBase64)
        }
        dos.writeBytes("--$boundary\r\n")
        dos.writeBytes("Content-Disposition: form-data; name=\"bundle\"; filename=\"project.zip\"\r\n")
        dos.writeBytes("Content-Type: application/zip\r\n\r\n")
        dos.write(zipBytes)
        dos.writeBytes("\r\n--$boundary--\r\n")
        dos.flush()
      }
      val code = conn.responseCode
      val body =
        (if (code in 200..299) conn.inputStream else conn.errorStream)
          ?.bufferedReader()?.readText().orEmpty()
      if (code !in 200..299) {
        throw IllegalStateException("Worker rejected build request (HTTP $code): $body")
      }
      return JSONObject(body)
    } finally {
      conn.disconnect()
    }
  }

  private fun fetchBuildStatus(
    baseUrl: String,
    jobId: String,
    authToken: String?,
  ): JSONObject {
    val conn = (URL("$baseUrl/v1/builds/$jobId").openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 10_000
      readTimeout = 15_000
      if (!authToken.isNullOrBlank()) {
        setRequestProperty("Authorization", "Bearer $authToken")
      }
    }
    try {
      val code = conn.responseCode
      val body =
        (if (code in 200..299) conn.inputStream else conn.errorStream)
          ?.bufferedReader()?.readText().orEmpty()
      if (code !in 200..299) {
        throw IllegalStateException("Failed to poll build status (HTTP $code): $body")
      }
      return JSONObject(body)
    } finally {
      conn.disconnect()
    }
  }

  private fun requestRemoteCancel(
    baseUrl: String,
    jobId: String,
    authToken: String?,
  ) {
    val conn = (URL("$baseUrl/v1/builds/$jobId/cancel").openConnection() as HttpURLConnection).apply {
      requestMethod = "POST"
      doOutput = true
      connectTimeout = 5_000
      readTimeout = 5_000
      if (!authToken.isNullOrBlank()) {
        setRequestProperty("Authorization", "Bearer $authToken")
      }
    }
    try {
      conn.outputStream.use { it.write(ByteArray(0)) }
      conn.responseCode
    } finally {
      conn.disconnect()
    }
  }

  private fun downloadArtifactBytes(
    url: String,
    authToken: String?,
  ): ByteArray {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 10_000
      readTimeout = 30_000
      if (!authToken.isNullOrBlank()) {
        setRequestProperty("Authorization", "Bearer $authToken")
      }
    }
    try {
      val code = conn.responseCode
      if (code !in 200..299) {
        val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
        throw IllegalStateException("Failed to download APK artifact (HTTP $code): $err")
      }
      return conn.inputStream.use { it.readBytes() }
    } finally {
      conn.disconnect()
    }
  }

  private fun parseLogLines(
    json: JSONObject,
    redact: (String) -> String,
  ): List<String> {
    val arr = json.optJSONArray("logs") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { idx ->
      arr.optString(idx)?.takeIf { it.isNotEmpty() }?.let(redact)
    }
  }
}
