package com.example.data.skills

import android.content.Context
import com.example.data.projects.ProjectValidation
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SkillResourceFile
import com.example.domain.model.SkillResourceFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Confined filesystem artifact store for Agent Skills packages.
 * Preserves the exact Open Agent Skills directory structure:
 * - <slug>/SKILL.md
 * - <slug>/scripts/...
 * - <slug>/references/...
 * - <slug>/assets/...
 *
 * All Oasis-internal state is kept strictly in Room; stored/exported directories stay 100% portable.
 */
class SkillArtifactStorage(
  val appContext: Context,
) {
  private val rootSkillsDir: File
    get() = File(appContext.filesDir, "oasis_skills").apply { if (!exists()) mkdirs() }

  fun skillDirectory(skillId: String): File {
    val cleanId = sanitizeId(skillId)
    return File(rootSkillsDir, cleanId)
  }

  fun currentPackageDirectory(skillId: String): File =
    File(skillDirectory(skillId), "current")

  fun versionSnapshotDirectory(skillId: String, versionId: String): File =
    File(File(skillDirectory(skillId), "versions"), sanitizeId(versionId))

  /**
   * Atomically materializes a skill package (raw files relative to skill root) into both
   * `current/` and `versions/<versionId>/`.
   */
  fun writeSkillSnapshot(
    skillId: String,
    versionId: String,
    files: Map<String, ByteArray>,
  ): File {
    val versionDir = versionSnapshotDirectory(skillId, versionId)
    val tempVersionDir = File(versionDir.parentFile, "${versionDir.name}.tmp_${System.nanoTime()}")
    try {
      tempVersionDir.mkdirs()
      writeRelativeFileMap(tempVersionDir, files)
      if (versionDir.exists()) versionDir.deleteRecursively()
      if (!tempVersionDir.renameTo(versionDir)) {
        tempVersionDir.copyRecursively(versionDir, overwrite = true)
        tempVersionDir.deleteRecursively()
      }
      val currentDir = currentPackageDirectory(skillId)
      if (currentDir.exists()) currentDir.deleteRecursively()
      currentDir.mkdirs()
      versionDir.copyRecursively(currentDir, overwrite = true)
      return currentDir
    } catch (e: Exception) {
      tempVersionDir.deleteRecursively()
      throw e
    }
  }

  fun restoreVersionToCurrent(skillId: String, versionId: String): Result<File> =
    runCatching {
      val versionDir = versionSnapshotDirectory(skillId, versionId)
      require(versionDir.isDirectory && File(versionDir, "SKILL.md").isFile) {
        "Saved version snapshot '$versionId' is missing from storage."
      }
      val currentDir = currentPackageDirectory(skillId)
      val tempDir = File(currentDir.parentFile, "current.tmp_${System.nanoTime()}")
      tempDir.mkdirs()
      versionDir.copyRecursively(tempDir, overwrite = true)
      if (currentDir.exists()) currentDir.deleteRecursively()
      if (!tempDir.renameTo(currentDir)) {
        tempDir.copyRecursively(currentDir, overwrite = true)
        tempDir.deleteRecursively()
      }
      currentDir
    }

  fun readFileMapFromDirectory(dir: File): Map<String, ByteArray> {
    if (!dir.isDirectory) return emptyMap()
    val result = linkedMapOf<String, ByteArray>()
    dir.walkTopDown()
      .filter { it.isFile }
      .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
      .forEach { file ->
        val rel = file.relativeTo(dir).invariantSeparatorsPath
        result[rel] = file.readBytes()
      }
    return result
  }

  fun readSkillRelativeText(skillId: String, relativePath: String): ProjectOperationResult<String> {
    val baseDir = currentPackageDirectory(skillId)
    val cleanRel =
      ProjectValidation.validateRelativePath(relativePath).getOrElse {
        return ProjectOperationResult.Error(it.message ?: "Invalid skill resource path.")
      }
    val resolved =
      ProjectValidation.resolveConfinedFile(baseDir, cleanRel).getOrElse {
        return ProjectOperationResult.Error(it.message ?: "Skill path escapes skill package.")
      }
    if (!resolved.isFile) {
      return ProjectOperationResult.Error("Resource not found inside skill: $cleanRel")
    }
    if (resolved.length() > MAX_READABLE_RESOURCE_BYTES) {
      return ProjectOperationResult.Error("Resource '$cleanRel' exceeds readable size cap.")
    }
    return ProjectOperationResult.Success(resolved.readText(Charsets.UTF_8))
  }

  fun deleteSkillStorage(skillId: String) {
    val dir = skillDirectory(skillId)
    if (dir.exists()) dir.deleteRecursively()
  }

  /**
   * Exports a portable Open Agent Skills ZIP archive (`<slug>/SKILL.md`, `<slug>/scripts/...`, etc.)
   * excluding any Oasis-internal state.
   */
  fun exportSkillAsZip(
    skillId: String,
    slug: String,
    outputStream: OutputStream,
  ): ProjectOperationResult<Int> {
    val currentDir = currentPackageDirectory(skillId)
    if (!currentDir.isDirectory || !File(currentDir, "SKILL.md").isFile) {
      return ProjectOperationResult.Error("Installed skill files are missing from disk.")
    }
    val rootName = sanitizeId(slug).ifBlank { "skill" }
    val files = readFileMapFromDirectory(currentDir)
    var count = 0
    ZipOutputStream(outputStream).use { zos ->
      files.forEach { (relPath, bytes) ->
        val entry = ZipEntry("$rootName/$relPath")
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
        count++
      }
    }
    return ProjectOperationResult.Success(count)
  }

  /**
   * Exports a portable skill directory into [destinationParentDir]/<slug>/ preserving structure.
   */
  fun exportSkillToDirectory(
    skillId: String,
    slug: String,
    destinationParentDir: File,
  ): ProjectOperationResult<File> {
    val currentDir = currentPackageDirectory(skillId)
    if (!currentDir.isDirectory || !File(currentDir, "SKILL.md").isFile) {
      return ProjectOperationResult.Error("Installed skill files are missing from disk.")
    }
    val rootName = sanitizeId(slug).ifBlank { "skill" }
    val targetDir = File(destinationParentDir, rootName)
    if (targetDir.exists()) targetDir.deleteRecursively()
    targetDir.mkdirs()
    currentDir.copyRecursively(targetDir, overwrite = true)
    return ProjectOperationResult.Success(targetDir)
  }

  /**
   * Unpacks a ZIP stream securely (Zip-Slip guard + size/entry cap) into a map of relative path -> bytes.
   */
  fun readZipEntriesSafely(inputStream: InputStream): ProjectOperationResult<Map<String, ByteArray>> {
    val entries = linkedMapOf<String, ByteArray>()
    var totalBytes = 0L
    var entryCount = 0
    return try {
      ZipInputStream(inputStream).use { zis ->
        while (true) {
          val entry = zis.nextEntry ?: break
          val normalized = normalizeZipEntryPath(entry.name)
          if (normalized == null) {
            return ProjectOperationResult.Error("Unsafe path detected inside ZIP archive: '${entry.name}'.")
          }
          if (!entry.isDirectory && normalized.isNotBlank()) {
            entryCount++
            if (entryCount > MAX_ARCHIVE_FILES) {
              return ProjectOperationResult.Error("Archive exceeds maximum $MAX_ARCHIVE_FILES file limit.")
            }
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
              val read = zis.read(chunk)
              if (read <= 0) break
              totalBytes += read
              if (totalBytes > MAX_ARCHIVE_TOTAL_BYTES) {
                return ProjectOperationResult.Error("Archive exceeds maximum ${MAX_ARCHIVE_TOTAL_BYTES / (1024 * 1024)}MB size limit.")
              }
              buf.write(chunk, 0, read)
            }
            entries[normalized] = buf.toByteArray()
          }
          zis.closeEntry()
        }
      }
      if (entries.isEmpty()) {
        ProjectOperationResult.Error("ZIP archive does not contain any files.")
      } else {
        ProjectOperationResult.Success(entries)
      }
    } catch (e: Exception) {
      ProjectOperationResult.Error("Could not read ZIP archive: ${e.message ?: "malformed archive"}")
    }
  }

  private fun writeRelativeFileMap(targetDir: File, files: Map<String, ByteArray>) {
    files.forEach { (rawRel, bytes) ->
      val cleanRel = ProjectValidation.validateRelativePath(rawRel).getOrThrow()
      val dest = ProjectValidation.resolveConfinedFile(targetDir, cleanRel).getOrThrow()
      dest.parentFile?.mkdirs()
      dest.writeBytes(bytes)
    }
  }

  companion object {
    const val MAX_ARCHIVE_FILES = 300
    const val MAX_ARCHIVE_TOTAL_BYTES = 16L * 1024L * 1024L
    const val MAX_READABLE_RESOURCE_BYTES = 512_000L

    fun sanitizeId(raw: String): String =
      raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "skill" }

    fun sha256Hex(bytes: ByteArray): String {
      val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      return digest.joinToString("") { "%02x".format(it) }
    }

    fun computePackageHash(files: Map<String, ByteArray>): String {
      val md = MessageDigest.getInstance("SHA-256")
      files.keys.sorted().forEach { path ->
        md.update(path.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(files.getValue(path))
        md.update(0)
      }
      return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun classifyResourceFolder(relativePath: String): SkillResourceFolder {
      val norm = relativePath.trimStart('/').lowercase()
      return when {
        norm.startsWith("scripts/") -> SkillResourceFolder.SCRIPTS
        norm.startsWith("references/") -> SkillResourceFolder.REFERENCES
        norm.startsWith("assets/") -> SkillResourceFolder.ASSETS
        else -> SkillResourceFolder.ROOT
      }
    }

    fun buildResourceMetadataList(files: Map<String, ByteArray>): List<SkillResourceFile> =
      files.entries
        .filter { !it.key.equals("SKILL.md", ignoreCase = false) }
        .sortedBy { it.key }
        .map { (path, bytes) ->
          val isText = isProbablyText(path, bytes)
          val preview =
            if (isText) {
              bytes.toString(Charsets.UTF_8).take(1_200)
            } else {
              null
            }
          SkillResourceFile(
            relativePath = path,
            folder = classifyResourceFolder(path),
            sizeBytes = bytes.size.toLong(),
            isText = isText,
            contentPreview = preview,
            sha256 = sha256Hex(bytes),
          )
        }

    fun isProbablyText(path: String, bytes: ByteArray): Boolean {
      val ext = path.substringAfterLast('.', "").lowercase()
      if (ext in setOf("md", "txt", "json", "yaml", "yml", "toml", "kt", "java", "py", "sh", "bash", "js", "ts", "tsx", "jsx", "xml", "html", "css", "sql", "gradle", "kts", "csv")) {
        return true
      }
      if (ext in setOf("png", "jpg", "jpeg", "webp", "gif", "ico", "pdf", "zip", "jar", "dex", "so", "exe", "bin", "wasm")) {
        return false
      }
      val sample = bytes.take(512)
      return sample.none { it == 0.toByte() }
    }

    private fun normalizeZipEntryPath(raw: String): String? {
      val normalized = raw.replace('\\', '/').trimStart('/')
      if (normalized.contains('\u0000')) return null
      val parts = normalized.split('/').filter { it.isNotEmpty() }
      if (parts.any { it == ".." || it == "." }) return null
      return parts.joinToString("/")
    }
  }
}
