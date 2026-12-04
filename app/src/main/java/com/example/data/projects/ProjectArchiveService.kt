package com.example.data.projects

import com.example.data.security.SecretFilePolicy
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ImportedArchiveEntry(
  val path: String,
  val isDirectory: Boolean,
  val content: String?,
)

data class InspectedProjectArchive(
  val suggestedName: String,
  val inferredType: ProjectType,
  val inferredFramework: ProjectFramework,
  val entries: List<ImportedArchiveEntry>,
  val fileCount: Int,
  val totalBytes: Long,
)

/**
 * Handles portable ZIP export and Zip-Slip-safe ZIP inspection/import.
 * Never executes imported project files and excludes SecretFilePolicy-blocked secrets by default.
 */
class ProjectArchiveService {

  companion object {
    private const val MAX_ENTRIES = 2_000
    private const val MAX_FILE_BYTES = 2_000_000L
    private const val MAX_TOTAL_BYTES = 25_000_000L
  }

  suspend fun exportProjectToZip(
    project: Project,
    files: List<ProjectFile>,
    outputStream: OutputStream,
    excludeSecretFiles: Boolean = true,
    onSecretFilesSkipped: (suspend (List<String>) -> Unit)? = null,
  ): ProjectOperationResult<Int> =
    withContext(Dispatchers.IO) {
      try {
        val skippedSecretPaths =
          if (excludeSecretFiles) {
            files.filter { !it.isDirectory && SecretFilePolicy.isSecretFilePath(it.path) }.map { it.path }
          } else {
            emptyList()
          }
        val exportableFiles =
          if (excludeSecretFiles) {
            files.filterNot { !it.isDirectory && SecretFilePolicy.isSecretFilePath(it.path) }
          } else {
            files
          }

        var writtenFiles = 0
        ZipOutputStream(outputStream).use { zip ->
          val recordedDirs = linkedSetOf<String>()

          // Record explicit directories first
          exportableFiles
            .filter { it.isDirectory }
            .sortedBy { it.path }
            .forEach { dir ->
              val entryName = dir.path.trimEnd('/') + "/"
              if (recordedDirs.add(entryName)) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.closeEntry()
              }
            }

          // Ensure parent directories exist for files
          exportableFiles
            .filter { !it.isDirectory }
            .sortedBy { it.path }
            .forEach { file ->
              val parts = file.path.split('/')
              var parent = ""
              for (i in 0 until parts.size - 1) {
                parent = if (parent.isEmpty()) parts[i] else "$parent/${parts[i]}"
                val dirEntry = "$parent/"
                if (recordedDirs.add(dirEntry)) {
                  zip.putNextEntry(ZipEntry(dirEntry))
                  zip.closeEntry()
                }
              }

              zip.putNextEntry(ZipEntry(file.path))
              val bytes = (file.content ?: "").toByteArray(Charsets.UTF_8)
              zip.write(bytes)
              zip.closeEntry()
              writtenFiles++
            }

          // Include oasis.project.json if not already present in project files
          if (exportableFiles.none { it.path == "oasis.project.json" }) {
            val metadataJson =
              JSONObject()
                .put("id", project.id)
                .put("name", project.name)
                .put("description", project.description)
                .put("projectType", project.type.name)
                .put("framework", project.framework.name)
                .put("runtime", project.runtime)
                .put("buildTarget", project.buildTarget.name)
                .put("templateId", project.templateId)
                .put("version", project.version)
                .toString(2)
            zip.putNextEntry(ZipEntry("oasis.project.json"))
            zip.write(metadataJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            writtenFiles++
          }
        }
        if (skippedSecretPaths.isNotEmpty()) {
          onSecretFilesSkipped?.invoke(skippedSecretPaths)
        }
        ProjectOperationResult.Success(writtenFiles)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to export project archive: ${e.message ?: "I/O error"}")
      }
    }

  suspend fun inspectZipArchive(
    inputStream: InputStream,
    fallbackName: String,
  ): ProjectOperationResult<InspectedProjectArchive> =
    withContext(Dispatchers.IO) {
      try {
        val rawEntries = mutableListOf<ImportedArchiveEntry>()
        var totalBytes = 0L
        var entryCount = 0

        ZipInputStream(inputStream).use { zis ->
          var entry = zis.nextEntry
          while (entry != null) {
            entryCount++
            if (entryCount > MAX_ENTRIES) {
              return@withContext ProjectOperationResult.Error(
                "Archive exceeds maximum supported entry count ($MAX_ENTRIES)."
              )
            }

            val rawName = entry.name.replace('\\', '/')
            val isDir = entry.isDirectory || rawName.endsWith("/")
            val trimmedName = rawName.trim('/')
            if (trimmedName.isNotEmpty()) {
              val validPath =
                ProjectValidation.validateRelativePath(trimmedName).getOrElse {
                  return@withContext ProjectOperationResult.Error(
                    "Unsafe path detected inside archive: $rawName"
                  )
                }

              if (isDir) {
                rawEntries += ImportedArchiveEntry(path = validPath, isDirectory = true, content = null)
              } else {
                val buffer = ByteArray(8192)
                val baos = ByteArrayOutputStream()
                var fileBytes = 0L
                while (true) {
                  val read = zis.read(buffer)
                  if (read <= 0) break
                  fileBytes += read
                  totalBytes += read
                  if (fileBytes > MAX_FILE_BYTES) {
                    return@withContext ProjectOperationResult.Error(
                      "File $validPath exceeds maximum supported size."
                    )
                  }
                  if (totalBytes > MAX_TOTAL_BYTES) {
                    return@withContext ProjectOperationResult.Error(
                      "Archive total uncompressed size exceeds 25 MB limit."
                    )
                  }
                  baos.write(buffer, 0, read)
                }
                val textContent = baos.toString(Charsets.UTF_8.name())
                rawEntries +=
                  ImportedArchiveEntry(path = validPath, isDirectory = false, content = textContent)
              }
            }
            zis.closeEntry()
            entry = zis.nextEntry
          }
        }

        if (rawEntries.isEmpty()) {
          return@withContext ProjectOperationResult.Error(
            "Archive is empty or not a valid ZIP file."
          )
        }

        val normalizedEntries = stripSingleRootWrapperIfPresent(rawEntries)
        val nonEmptyFiles = normalizedEntries.filter { !it.isDirectory }
        if (nonEmptyFiles.isEmpty()) {
          return@withContext ProjectOperationResult.Error(
            "Archive contains folders only and no readable source files."
          )
        }

        val metadataFile = normalizedEntries.firstOrNull { it.path == "oasis.project.json" }
        val parsedMeta = parseOasisMetadataOrNull(metadataFile?.content)

        val suggestedName =
          parsedMeta?.name?.takeIf { it.isNotBlank() }
            ?: fallbackName.removeSuffix(".zip").ifBlank { "Imported Project" }
        val (inferredType, inferredFramework) =
          if (parsedMeta != null) {
            parsedMeta.type to parsedMeta.framework
          } else {
            inferProjectStructure(normalizedEntries)
          }

        ProjectOperationResult.Success(
          InspectedProjectArchive(
            suggestedName = suggestedName,
            inferredType = inferredType,
            inferredFramework = inferredFramework,
            entries = normalizedEntries,
            fileCount = nonEmptyFiles.size,
            totalBytes = totalBytes,
          )
        )
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          "Could not read ZIP archive: ${e.message ?: "corrupted or unsupported archive"}"
        )
      }
    }

  private fun stripSingleRootWrapperIfPresent(
    entries: List<ImportedArchiveEntry>,
  ): List<ImportedArchiveEntry> {
    val topSegments = entries.map { it.path.substringBefore('/') }.distinct()
    if (topSegments.size != 1) return entries
    val rootName = topSegments.first()
    val hasRootOnlyDir = entries.any { it.path == rootName && it.isDirectory }
    val allHaveNested = entries.all { it.path == rootName || it.path.startsWith("$rootName/") }
    if (!hasRootOnlyDir || !allHaveNested) return entries

    return entries.mapNotNull { entry ->
      if (entry.path == rootName) null
      else entry.copy(path = entry.path.removePrefix("$rootName/"))
    }
  }

  private data class ParsedOasisMeta(
    val name: String,
    val type: ProjectType,
    val framework: ProjectFramework,
  )

  private fun parseOasisMetadataOrNull(jsonText: String?): ParsedOasisMeta? {
    if (jsonText.isNullOrBlank()) return null
    return runCatching {
        val obj = JSONObject(jsonText)
        val name = obj.optString("name", "")
        val type =
          runCatching { ProjectType.valueOf(obj.optString("projectType", "")) }
            .getOrDefault(ProjectType.BLANK)
        val framework =
          runCatching { ProjectFramework.valueOf(obj.optString("framework", "")) }
            .getOrElse { ProjectFramework.forProjectType(type).first() }
        ParsedOasisMeta(name = name, type = type, framework = framework)
      }
      .getOrNull()
  }

  fun inferProjectStructure(
    entries: List<ImportedArchiveEntry>,
  ): Pair<ProjectType, ProjectFramework> {
    val paths = entries.map { it.path.lowercase() }.toSet()
    return when {
      paths.any { it.endsWith("androidmanifest.xml") || it.endsWith("build.gradle.kts") } ->
        ProjectType.ANDROID_APP to ProjectFramework.KOTLIN_COMPOSE
      paths.any { it == "project.godot" } ->
        ProjectType.GAME to ProjectFramework.GODOT_PROJECT
      paths.any { it == "cmakelists.txt" } ->
        ProjectType.CPP to ProjectFramework.CPP_CMAKE
      paths.any { it.endsWith(".cpp") || it.endsWith(".c") } ->
        ProjectType.CPP to ProjectFramework.CPP_STANDARD
      paths.any { it == "package.json" } -> {
        val pkg = entries.firstOrNull { it.path.equals("package.json", ignoreCase = true) }?.content.orEmpty()
        when {
          pkg.contains("\"react\"", ignoreCase = true) ->
            ProjectType.WEB_APP to ProjectFramework.REACT_TS
          paths.any { it.endsWith(".ts") || it.endsWith(".tsx") } ->
            ProjectType.JS_TS to ProjectFramework.TS_MODULE
          else -> ProjectType.WEB_APP to ProjectFramework.VANILLA_WEB
        }
      }
      paths.any { it == "index.html" } ->
        ProjectType.WEBSITE to ProjectFramework.STATIC_SITE
      paths.any { it.endsWith(".py") } ->
        ProjectType.PYTHON to ProjectFramework.PYTHON_STANDARD
      else -> ProjectType.BLANK to ProjectFramework.NONE
    }
  }
}
