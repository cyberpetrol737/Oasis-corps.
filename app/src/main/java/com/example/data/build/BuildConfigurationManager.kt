package com.example.data.build

import com.example.data.projects.ProjectFileService
import com.example.data.security.SecretFilePolicy
import com.example.domain.model.Project
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import java.security.MessageDigest

/**
 * Resolves, validates, hashes, and syncs Android build configuration with Gradle and strings.xml.
 */
class BuildConfigurationManager {

  fun resolveEffectiveConfig(
    project: Project,
    files: List<ProjectFile>,
    storedConfig: ProjectBuildConfig?,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): ProjectBuildConfig {
    if (storedConfig != null) {
      return storedConfig
    }
    val effectiveByPath =
      files.filter { !it.isDirectory }.associate { it.path to (unsavedOverrides[it.path] ?: it.content.orEmpty()) }
    val appGradle =
      effectiveByPath["app/build.gradle.kts"]
        ?: effectiveByPath["app/build.gradle"]
        ?: effectiveByPath.entries.firstOrNull {
          it.key.endsWith("build.gradle.kts", ignoreCase = true) ||
            it.key.endsWith("build.gradle", ignoreCase = true)
        }?.value.orEmpty()
    val stringsXml =
      effectiveByPath["app/src/main/res/values/strings.xml"]
        ?: effectiveByPath.entries.firstOrNull {
          it.key.endsWith("res/values/strings.xml", ignoreCase = true)
        }?.value.orEmpty()

    val parsedAppName =
      Regex("""<string\s+name=["']app_name["']\s*>([^<]+)</string>""")
        .find(stringsXml)
        ?.groupValues
        ?.getOrNull(1)
        ?.let(::unescapeXml)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: project.name

    val parsedAppId =
      Regex("""applicationId\s*=?\s*["']([A-Za-z][A-Za-z0-9_.]*)["']""")
        .find(appGradle)
        ?.groupValues
        ?.getOrNull(1)
        ?.takeIf { it.contains('.') }
        ?: defaultApplicationId(project.name)

    val parsedVersionName =
      Regex("""versionName\s*=?\s*["']([^"']+)["']""")
        .find(appGradle)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "1.0"

    val parsedVersionCode =
      Regex("""versionCode\s*=?\s*(\d+)""")
        .find(appGradle)
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
        ?.coerceAtLeast(1)
        ?: 1

    val parsedMinSdk =
      Regex("""minSdk\s*=?\s*(\d+)""")
        .find(appGradle)
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
        ?.coerceIn(21, 36)
        ?: 24

    val parsedTargetSdk =
      Regex("""targetSdk\s*=?\s*(\d+)""")
        .find(appGradle)
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
        ?.coerceIn(parsedMinSdk, 36)
        ?: 35

    return ProjectBuildConfig(
      projectId = project.id,
      appName = parsedAppName,
      applicationId = parsedAppId,
      versionName = parsedVersionName,
      versionCode = parsedVersionCode,
      minSdk = parsedMinSdk,
      targetSdk = parsedTargetSdk,
      iconKey = project.iconKey,
    )
  }

  fun validateConfig(candidate: ProjectBuildConfig): Result<ProjectBuildConfig> {
    val cleanAppName = candidate.appName.trim()
    if (cleanAppName.isEmpty()) {
      return Result.failure(IllegalArgumentException("App name cannot be blank."))
    }
    val cleanAppId = candidate.applicationId.trim()
    if (!APPLICATION_ID_REGEX.matches(cleanAppId)) {
      return Result.failure(
        IllegalArgumentException(
          "Application ID must be a valid reverse-domain package (for example, com.oasis.myapp)."
        )
      )
    }
    val cleanVersionName = candidate.versionName.trim()
    if (cleanVersionName.isEmpty()) {
      return Result.failure(IllegalArgumentException("Version name cannot be blank."))
    }
    if (candidate.versionCode < 1) {
      return Result.failure(IllegalArgumentException("Version code must be 1 or greater."))
    }
    if (candidate.minSdk !in 21..36) {
      return Result.failure(IllegalArgumentException("minSdk must be between 21 and 36."))
    }
    if (candidate.targetSdk < candidate.minSdk || candidate.targetSdk > 36) {
      return Result.failure(
        IllegalArgumentException("targetSdk must be between minSdk (${candidate.minSdk}) and 36.")
      )
    }
    return Result.success(
      candidate.copy(
        appName = cleanAppName,
        applicationId = cleanAppId,
        versionName = cleanVersionName,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    )
  }

  suspend fun applyConfigToWorkspaceFiles(
    fileService: ProjectFileService,
    projectId: String,
    files: List<ProjectFile>,
    config: ProjectBuildConfig,
  ): ProjectOperationResult<Unit> {
    val gradlePath =
      files.firstOrNull {
        !it.isDirectory &&
          (it.path.equals("app/build.gradle.kts", ignoreCase = true) ||
            it.path.equals("app/build.gradle", ignoreCase = true))
      }?.path

    if (gradlePath != null) {
      val currentRes = fileService.readFile(projectId, gradlePath)
      if (currentRes is ProjectOperationResult.Success) {
        val updatedGradle = patchGradleFile(currentRes.data.content.orEmpty(), config, gradlePath.endsWith(".kts"))
        val writeRes = fileService.writeFile(projectId, gradlePath, updatedGradle)
        if (writeRes is ProjectOperationResult.Error) {
          return writeRes
        }
      }
    }

    val stringsPath =
      files.firstOrNull {
        !it.isDirectory && it.path.equals("app/src/main/res/values/strings.xml", ignoreCase = true)
      }?.path
    if (stringsPath != null) {
      val currentRes = fileService.readFile(projectId, stringsPath)
      if (currentRes is ProjectOperationResult.Success) {
        val updatedStrings = patchStringsXml(currentRes.data.content.orEmpty(), config.appName)
        val writeRes = fileService.writeFile(projectId, stringsPath, updatedStrings)
        if (writeRes is ProjectOperationResult.Error) {
          return writeRes
        }
      }
    }
    return ProjectOperationResult.Success(Unit)
  }

  fun computeSnapshotVersion(
    files: List<ProjectFile>,
    config: ProjectBuildConfig,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun updateStr(s: String) {
      digest.update(s.toByteArray(Charsets.UTF_8))
      digest.update(0.toByte())
    }

    updateStr(config.appName)
    updateStr(config.applicationId)
    updateStr(config.versionName)
    updateStr(config.versionCode.toString())
    updateStr(config.minSdk.toString())
    updateStr(config.targetSdk.toString())
    updateStr(config.variant.storageKey)

    val merged = linkedMapOf<String, String>()
    files
      .filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
      .forEach { file ->
        merged[file.path] = unsavedOverrides[file.path] ?: file.content.orEmpty()
      }
    unsavedOverrides.forEach { (path, content) ->
      if (!SecretFilePolicy.isSecretFilePath(path)) {
        merged[path] = content
      }
    }

    merged.entries
      .sortedBy { it.key }
      .forEach { (path, content) ->
        updateStr(path)
        updateStr(content)
      }

    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun patchGradleFile(
    original: String,
    config: ProjectBuildConfig,
    isKts: Boolean,
  ): String {
    var updated = original
    updated =
      replaceOrAppendInDefaultConfig(
        text = updated,
        regex = Regex("""(applicationId\s*(?:=\s*|\s+))["'][^"']*["']"""),
        replacement =
          if (isKts) """applicationId = "${config.applicationId}""""
          else """applicationId "${config.applicationId}"""",
      )
    updated =
      replaceOrAppendInDefaultConfig(
        text = updated,
        regex = Regex("""(versionCode\s*(?:=\s*|\s+))\d+"""),
        replacement =
          if (isKts) "versionCode = ${config.versionCode}"
          else "versionCode ${config.versionCode}",
      )
    updated =
      replaceOrAppendInDefaultConfig(
        text = updated,
        regex = Regex("""(versionName\s*(?:=\s*|\s+))["'][^"']*["']"""),
        replacement =
          if (isKts) """versionName = "${config.versionName}""""
          else """versionName "${config.versionName}"""",
      )
    updated =
      replaceOrAppendInDefaultConfig(
        text = updated,
        regex = Regex("""(minSdk\s*(?:=\s*|\s+))\d+"""),
        replacement =
          if (isKts) "minSdk = ${config.minSdk}"
          else "minSdk ${config.minSdk}",
      )
    updated =
      replaceOrAppendInDefaultConfig(
        text = updated,
        regex = Regex("""(targetSdk\s*(?:=\s*|\s+))\d+"""),
        replacement =
          if (isKts) "targetSdk = ${config.targetSdk}"
          else "targetSdk ${config.targetSdk}",
      )
    return updated
  }

  private fun replaceOrAppendInDefaultConfig(
    text: String,
    regex: Regex,
    replacement: String,
  ): String {
    if (regex.containsMatchIn(text)) {
      return regex.replaceFirst(text, Regex.escapeReplacement(replacement))
    }
    val defaultCfgRegex = Regex("""defaultConfig\s*\{""")
    val match = defaultCfgRegex.find(text) ?: return text
    val insertPos = match.range.last + 1
    return buildString {
      append(text.substring(0, insertPos))
      append("\n        ")
      append(replacement)
      append(text.substring(insertPos))
    }
  }

  private fun patchStringsXml(
    original: String,
    appName: String,
  ): String {
    val escaped = escapeXml(appName)
    val regex = Regex("""<string\s+name=["']app_name["']\s*>[^<]*</string>""")
    return if (regex.containsMatchIn(original)) {
      regex.replaceFirst(original, Regex.escapeReplacement("""<string name="app_name">$escaped</string>"""))
    } else if (original.contains("</resources>")) {
      original.replace(
        "</resources>",
        """    <string name="app_name">$escaped</string>
</resources>""",
      )
    } else {
      """<resources>
    <string name="app_name">$escaped</string>
</resources>
"""
    }
  }

  private fun defaultApplicationId(projectName: String): String {
    val cleaned =
      projectName.lowercase().replace(Regex("""[^a-z0-9]"""), "").ifBlank { "app" }
    val segment = if (cleaned.first().isDigit()) "app$cleaned" else cleaned
    return "com.oasis.$segment"
  }

  private fun escapeXml(raw: String): String =
    raw
      .replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
      .replace("'", "&apos;")

  private fun unescapeXml(raw: String): String =
    raw
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&apos;", "'")

  private companion object {
    val APPLICATION_ID_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")
  }
}
