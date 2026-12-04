package com.example.data.build

import android.content.Context
import com.example.domain.model.ProjectOperationResult
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

sealed interface ApkVerificationResult {
  data class Valid(
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val entriesCount: Int,
    val hasAndroidManifest: Boolean,
    val hasResourcesArsc: Boolean,
    val dexEntries: List<String>,
  ) : ApkVerificationResult

  data class Invalid(
    val reason: String,
  ) : ApkVerificationResult
}

/**
 * Manages persisted binary APK artifacts inside app-private storage (`filesDir/oasis_builds`)
 * and verifies genuine APK structure (`AndroidManifest.xml` + `classes*.dex`, never source ZIPs or HTML).
 */
class BuildArtifactStorage(
  private val appContext: Context,
) {
  private val rootDir: File
    get() = File(appContext.filesDir, "oasis_builds").apply { mkdirs() }

  fun allocateArtifactFile(
    projectId: String,
    buildId: String,
    fileName: String,
  ): File {
    val safeProject = sanitizeSegment(projectId)
    val safeBuild = sanitizeSegment(buildId)
    val safeName =
      sanitizeFileName(fileName).let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
    val dir = File(rootDir, "$safeProject/$safeBuild").apply { mkdirs() }
    return File(dir, safeName)
  }

  fun storeArtifactBytes(
    projectId: String,
    buildId: String,
    fileName: String,
    bytes: ByteArray,
  ): File {
    val target = allocateArtifactFile(projectId, buildId, fileName)
    target.writeBytes(bytes)
    return target
  }

  fun verifyApkFile(file: File): ApkVerificationResult {
    if (!file.exists() || !file.isFile) {
      return ApkVerificationResult.Invalid("APK artifact file does not exist.")
    }
    val size = file.length()
    if (size < 64L) {
      return ApkVerificationResult.Invalid("Artifact is too small ($size bytes) to be a valid APK.")
    }

    val header = ByteArray(minOf(size, 256L).toInt())
    FileInputStream(file).use { it.read(header) }
    val headerText = String(header, Charsets.UTF_8).trimStart().lowercase(Locale.US)
    if (headerText.startsWith("<html") || headerText.startsWith("<!doctype") || headerText.startsWith("<?xml")) {
      return ApkVerificationResult.Invalid("Artifact is an HTML or XML response rather than a compiled binary APK.")
    }
    if (header.size < 4 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
      return ApkVerificationResult.Invalid("Artifact is not a valid ZIP/APK binary archive.")
    }

    val entryNames = linkedSetOf<String>()
    var hasManifest = false
    var hasResourcesArsc = false
    val dexEntries = mutableListOf<String>()
    var hasSourceMarkers = false

    val parseError =
      runCatching {
        ZipInputStream(FileInputStream(file)).use { zis ->
          var entry = zis.nextEntry
          while (entry != null) {
            val name = entry.name
            entryNames += name
            when {
              name == "AndroidManifest.xml" -> hasManifest = true
              name == "resources.arsc" -> hasResourcesArsc = true
              name.matches(Regex("""classes\d*\.dex""")) -> dexEntries += name
              name == "settings.gradle" ||
                name == "settings.gradle.kts" ||
                name == "build.gradle" ||
                name == "build.gradle.kts" ||
                name.endsWith(".kt", ignoreCase = true) ||
                name.endsWith(".java", ignoreCase = true) -> hasSourceMarkers = true
            }
            zis.closeEntry()
            entry = zis.nextEntry
          }
        }
      }.exceptionOrNull()

    if (parseError != null) {
      return ApkVerificationResult.Invalid("Corrupted APK archive: ${parseError.message}")
    }
    if (hasSourceMarkers && (!hasManifest || dexEntries.isEmpty())) {
      return ApkVerificationResult.Invalid(
        "Artifact appears to be a source archive rather than a compiled binary APK.",
      )
    }
    if (!hasManifest) {
      return ApkVerificationResult.Invalid("APK archive is missing AndroidManifest.xml.")
    }
    if (dexEntries.isEmpty()) {
      return ApkVerificationResult.Invalid("APK archive is missing compiled DEX bytecode (classes.dex).")
    }

    val sha256 = computeSha256(file)
    return ApkVerificationResult.Valid(
      file = file,
      sizeBytes = size,
      sha256 = sha256,
      entriesCount = entryNames.size,
      hasAndroidManifest = hasManifest,
      hasResourcesArsc = hasResourcesArsc,
      dexEntries = dexEntries,
    )
  }

  fun exportArtifactToStream(
    file: File,
    outputStream: OutputStream,
  ): ProjectOperationResult<Long> =
    runCatching {
      FileInputStream(file).use { input ->
        input.copyTo(outputStream)
        outputStream.flush()
      }
      file.length()
    }.fold(
      onSuccess = { ProjectOperationResult.Success(it) },
      onFailure = { ProjectOperationResult.Error(it.message ?: "Failed to export APK artifact.") },
    )

  fun deleteArtifact(path: String?) {
    if (path.isNullOrBlank()) return
    val target = File(path)
    runCatching {
      val rootCanonical = rootDir.canonicalPath
      val targetCanonical = target.canonicalPath
      if (targetCanonical.startsWith(rootCanonical)) {
        target.delete()
        target.parentFile?.takeIf { it.listFiles().isNullOrEmpty() }?.delete()
      }
    }
  }

  private fun computeSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(8192)
    FileInputStream(file).use { fis ->
      var read = fis.read(buffer)
      while (read > 0) {
        digest.update(buffer, 0, read)
        read = fis.read(buffer)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun sanitizeSegment(raw: String): String =
    raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }

  private fun sanitizeFileName(raw: String): String =
    File(raw).name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "app-debug.apk" }
}
