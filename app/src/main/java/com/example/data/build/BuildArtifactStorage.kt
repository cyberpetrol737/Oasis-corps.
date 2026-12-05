package com.example.data.build

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

sealed interface ApkVerificationResult {
  data class Valid(
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val hasAndroidManifest: Boolean,
    val dexEntries: List<String>,
  ) : ApkVerificationResult

  data class Invalid(
    val reason: String,
  ) : ApkVerificationResult
}

/**
 * Manages persisted binary .apk artifacts inside app-private storage and verifies that
 * every stored or exported file is a genuine compiled Android APK archive (never HTML or source ZIP).
 */
class BuildArtifactStorage(
  private val context: Context,
) {
  private val buildsRootDir: File
    get() = File(context.filesDir, "oasis_builds")

  fun allocateArtifactFile(
    projectId: String,
    buildId: String,
    fileName: String,
  ): File {
    val safeProject = sanitizeSegment(projectId, "project")
    val safeBuild = sanitizeSegment(buildId, "build")
    val rawName = sanitizeFileName(fileName)
    val finalName = if (rawName.endsWith(".apk", ignoreCase = true)) rawName else "$rawName.apk"
    val targetDir = File(File(buildsRootDir, safeProject), safeBuild).apply { mkdirs() }
    return File(targetDir, finalName)
  }

  fun verifyApkFile(file: File): ApkVerificationResult {
    if (!file.exists() || !file.isFile) {
      return ApkVerificationResult.Invalid("APK artifact file does not exist on disk.")
    }
    val sizeBytes = file.length()
    if (sizeBytes < 64L) {
      return ApkVerificationResult.Invalid("Artifact is empty or truncated ($sizeBytes bytes).")
    }

    val header = ByteArray(4)
    val headerRead =
      runCatching {
        FileInputStream(file).use { fis -> fis.read(header) }
      }.getOrDefault(-1)
    if (headerRead < 4 ||
      header[0] != 0x50.toByte() ||
      header[1] != 0x4B.toByte() ||
      header[2] != 0x03.toByte() ||
      header[3] != 0x04.toByte()
    ) {
      return ApkVerificationResult.Invalid(
        "File does not have a valid APK/ZIP binary header (possible HTML error response or plain text)."
      )
    }

    var hasAndroidManifest = false
    val dexEntries = mutableListOf<String>()
    var looksLikeSourceArchive = false
    var entryCount = 0

    val parseResult = runCatching {
      ZipInputStream(FileInputStream(file).buffered()).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
          entryCount++
          if (entryCount > 25_000) {
            return ApkVerificationResult.Invalid("APK archive exceeds safe ZIP entry limit.")
          }
          val normalized = entry.name.replace('\\', '/')
          if (normalized == "AndroidManifest.xml") {
            hasAndroidManifest = true
          }
          if (!entry.isDirectory && normalized.endsWith(".dex", ignoreCase = true) && !normalized.contains('/')) {
            dexEntries += normalized
          }
          val lower = normalized.lowercase()
          if (lower == "settings.gradle" ||
            lower == "settings.gradle.kts" ||
            lower == "build.gradle" ||
            lower == "build.gradle.kts" ||
            lower.endsWith(".kt") ||
            lower.endsWith(".java") ||
            lower == "package.json"
          ) {
            looksLikeSourceArchive = true
          }
          zis.closeEntry()
          entry = zis.nextEntry
        }
      }
    }

    if (parseResult.isFailure || entryCount == 0) {
      return ApkVerificationResult.Invalid(
        "Corrupted or unreadable APK archive: ${parseResult.exceptionOrNull()?.message ?: "empty archive"}."
      )
    }

    if (!hasAndroidManifest || dexEntries.isEmpty()) {
      if (looksLikeSourceArchive) {
        return ApkVerificationResult.Invalid(
          "Artifact is a source archive masquerading as an APK (missing compiled AndroidManifest.xml and classes.dex)."
        )
      }
      val missing = buildList {
        if (!hasAndroidManifest) add("AndroidManifest.xml")
        if (dexEntries.isEmpty()) add("classes.dex")
      }.joinToString(", ")
      return ApkVerificationResult.Invalid(
        "Archive is not a compiled Android APK (missing $missing)."
      )
    }

    val sha256 = computeSha256(file)
    return ApkVerificationResult.Valid(
      file = file,
      sizeBytes = sizeBytes,
      sha256 = sha256,
      hasAndroidManifest = true,
      dexEntries = dexEntries.toList(),
    )
  }

  fun copyVerifiedArtifactToStream(
    file: File,
    outputStream: OutputStream,
  ): ApkVerificationResult {
    val verification = verifyApkFile(file)
    if (verification is ApkVerificationResult.Invalid) return verification
    FileInputStream(file).use { input ->
      input.copyTo(outputStream)
    }
    outputStream.flush()
    return verification
  }

  fun deleteArtifact(artifactPath: String?) {
    if (artifactPath.isNullOrBlank()) return
    val file = File(artifactPath)
    runCatching {
      if (file.exists()) {
        file.delete()
      }
      val parent = file.parentFile
      if (parent != null && parent.exists() && parent.listFiles().isNullOrEmpty()) {
        parent.delete()
      }
    }
  }

  private fun computeSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16_384)
    FileInputStream(file).use { fis ->
      while (true) {
        val read = fis.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun sanitizeSegment(raw: String, fallback: String): String =
    raw.replace(Regex("""[^A-Za-z0-9._-]"""), "_").trim('.').ifBlank { fallback }.take(64)

  private fun sanitizeFileName(raw: String): String =
    raw.substringAfterLast('/').substringAfterLast('\\')
      .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
      .trim('.')
      .ifBlank { "app-debug.apk" }
      .take(120)
}
