package com.example.data.projects

import java.io.File

object ProjectValidation {
  private val forbiddenNameChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

  fun validateProjectName(rawName: String): Result<String> {
    val trimmed = rawName.trim()
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Project name cannot be empty."))
    }
    if (trimmed.length > 60) {
      return Result.failure(IllegalArgumentException("Project name must be 60 characters or fewer."))
    }
    if (trimmed == "." || trimmed == ".." || trimmed.contains("..")) {
      return Result.failure(IllegalArgumentException("Project name contains invalid path segments."))
    }
    if (forbiddenNameChars.containsMatchIn(trimmed)) {
      return Result.failure(
        IllegalArgumentException("Project name cannot contain / \\ : * ? \" < > | characters.")
      )
    }
    return Result.success(trimmed)
  }

  fun validateRelativePath(rawPath: String): Result<String> {
    val trimmed = rawPath.trim().replace('\\', '/')
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("File path cannot be empty."))
    }
    if (trimmed.startsWith("/") || trimmed.contains('\u0000')) {
      return Result.failure(IllegalArgumentException("Absolute paths and null bytes are not allowed."))
    }
    if (trimmed.length >= 2 && trimmed[1] == ':') {
      return Result.failure(IllegalArgumentException("Drive-qualified paths are not allowed."))
    }
    val segments = trimmed.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) {
      return Result.failure(IllegalArgumentException("Path must specify a valid file or folder name."))
    }
    for (segment in segments) {
      if (segment == "." || segment == ".." || segment.contains('\u0000')) {
        return Result.failure(IllegalArgumentException("Path traversal segments are forbidden."))
      }
      if (segment.equals(".git", ignoreCase = true)) {
        return Result.failure(
          SecurityException("Direct access to internal .git metadata is managed by Oasis Git version control.")
        )
      }
      if (forbiddenNameChars.containsMatchIn(segment)) {
        return Result.failure(IllegalArgumentException("Invalid character in path segment: $segment"))
      }
    }
    return Result.success(segments.joinToString("/"))
  }

  fun resolveConfinedFile(projectRootDir: File, relativePath: String): Result<File> {
    val validPath = validateRelativePath(relativePath).getOrElse { return Result.failure(it) }
    val rootCanonical = projectRootDir.canonicalFile
    val targetFile = File(rootCanonical, validPath).canonicalFile
    val rootPrefix = rootCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
    if (!targetFile.path.startsWith(rootPrefix)) {
      return Result.failure(SecurityException("Resolved path escapes isolated project sandbox."))
    }
    return Result.success(targetFile)
  }

  fun sanitizePackageSegment(name: String): String {
    val cleaned =
      name.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "oasisapp" }
    return if (cleaned.first().isDigit()) "app$cleaned" else cleaned
  }

  fun extractExtension(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0 && dot < name.length - 1) name.substring(dot + 1).lowercase() else ""
  }

  fun inferMimeType(name: String, isDirectory: Boolean): String {
    if (isDirectory) return "inode/directory"
    return when (extractExtension(name)) {
      "kt", "kts" -> "text/x-kotlin"
      "java" -> "text/x-java-source"
      "xml" -> "application/xml"
      "json" -> "application/json"
      "html", "htm" -> "text/html"
      "css" -> "text/css"
      "js", "mjs" -> "application/javascript"
      "ts", "tsx" -> "application/typescript"
      "py" -> "text/x-python"
      "cpp", "cc", "cxx", "hpp", "h", "c" -> "text/x-c++"
      "md" -> "text/markdown"
      "txt", "properties", "gradle", "godot", "tscn", "gd" -> "text/plain"
      else -> "text/plain"
    }
  }
}
