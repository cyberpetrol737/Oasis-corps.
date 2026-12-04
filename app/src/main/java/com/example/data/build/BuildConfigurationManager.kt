package com.example.data.build

import com.example.data.projects.ProjectValidation
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.Project
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import java.security.MessageDigest

/**
 * Resolves, validates, hashes, and syncs Android build configuration with Gradle and strings.xml files.
 */
class BuildConfigurationManager {

  private val packageRegex = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")

  fun resolveEffectiveConfig(
    project: Project,
    files: List<ProjectFile>,
    storedConfig: ProjectBuildConfig?,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): ProjectBuildConfig {
    if (storedConfig != null) return storedConfig

    val appGradle =
      unsavedOverrides["app/build.gradle.kts"]
        ?: unsavedOverrides["app/build.gradle"]
        ?: files.firstOrNull { it.path == "app/build.gradle.kts" || it.path == "app/build.gradle" }?.content
        ?: ""
    val stringsXml =
      unsavedOverrides["app/src/main/res/values/strings.xml"]
        ?: files.firstOrNull { it.path == "app/src/main/res/values/strings.xml" }?.content
        ?: ""

    val defaultPkg = "com.oasis.${ProjectValidation.sanitizePackageSegment(project.name)}"
    val parsedAppId =
      Regex("""applicationId\s*=?\s*["']([^"']+)["']""")
        .find(appGradle)?.groupValues?.getOrNull(1)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: defaultPkg
    val parsedVersionName =
      Regex("""versionName\s*=?\s*["']([^"']+)["']""")
        .find(appGradle)?.groupValues?.getOrNull(1)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "1.0"
    val parsedVersionCode =
      Regex("""versionCode\s*=?\s*(\d+)""")
        .find(appGradle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.coerceAtLeast(1)
        ?: 1
    val parsedMinSdk =
      Regex("""minSdk\s*=?\s*(\d+)""")
        .find(appGradle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.coerceIn(21, 36)
        ?: 24
    val parsedTargetSdk =
      Regex("""targetSdk\s*=?\s*(\d+)""")
        .find(appGradle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.coerceIn(parsedMinSdk, 36)
        ?: 35
    val parsedAppName =
      Regex("""<string\s+name=["']app_name["']\s*>([^<]*)</string>""")
        .find(stringsXml)?.groupValues?.getOrNull(1)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: project.name

    return ProjectBuildConfig(
      projectId = project.id,
      appName = parsedAppName,
      applicationId = parsedAppId,
      versionName = parsedVersionName,
      versionCode = parsedVersionCode,
      minSdk = parsedMinSdk,
      targetSdk = parsedTargetSdk,
      iconKey = project.iconKey.ifBlank { "android" },
      variant = AndroidBuildVariant.DEBUG,
    )
  }

  fun validateConfig(candidate: ProjectBuildConfig): ProjectOperationResult<ProjectBuildConfig> {
    val cleanName = candidate.appName.trim()
    if (cleanName.isEmpty()) {
      return ProjectOperationResult.Error("App name cannot be blank.")
    }
    val cleanPkg = candidate.applicationId.trim()
    if (!packageRegex.matches(cleanPkg)) {
      return ProjectOperationResult.Error(
        "Invalid applicationId \"$cleanPkg\". Use a dot-separated package name like com.example.myapp.",
      )
    }
    val cleanVersionName = candidate.versionName.trim()
    if (cleanVersionName.isEmpty()) {
      return ProjectOperationResult.Error("Version name cannot be blank.")
    }
    if (candidate.versionCode < 1) {
      return ProjectOperationResult.Error("Version code must be 1 or greater.")
    }
    if (candidate.minSdk !in 21..36) {
      return ProjectOperationResult.Error("minSdk must be between 21 and 36.")
    }
    if (candidate.targetSdk !in candidate.minSdk..36) {
      return ProjectOperationResult.Error("targetSdk must be between minSdk (${candidate.minSdk}) and 36.")
    }
    return ProjectOperationResult.Success(
      candidate.copy(
        appName = cleanName,
        applicationId = cleanPkg,
        versionName = cleanVersionName,
        updatedAtEpochMs = System.currentTimeMillis(),
      ),
    )
  }

  fun computeSnapshotVersion(
    files: List<ProjectFile>,
    config: ProjectBuildConfig,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun feed(text: String) {
      digest.update(text.toByteArray(Charsets.UTF_8))
      digest.update(0)
    }
    feed("cfg:${config.appName}|${config.applicationId}|${config.versionName}|${config.versionCode}|${config.minSdk}|${config.targetSdk}|${config.variant.name}")
    files
      .filter { !it.isDirectory }
      .sortedBy { it.path }
      .forEach { file ->
        feed(file.path)
        feed(unsavedOverrides[file.path] ?: file.content.orEmpty())
      }
    unsavedOverrides.keys
      .filter { path -> files.none { it.path == path } }
      .sorted()
      .forEach { path ->
        feed(path)
        feed(unsavedOverrides[path].orEmpty())
      }
    return digest.digest().joinToString("") { "%02x".format(it) }.take(24)
  }

  fun computeFileUpdatesForConfig(
    files: List<ProjectFile>,
    config: ProjectBuildConfig,
  ): Map<String, String> {
    val updates = linkedMapOf<String, String>()
    val gradleFile =
      files.firstOrNull { it.path == "app/build.gradle.kts" }
        ?: files.firstOrNull { it.path == "app/build.gradle" }
    if (gradleFile != null && !gradleFile.isDirectory) {
      var updated = gradleFile.content.orEmpty()
      val isKts = gradleFile.path.endsWith(".kts")
      updated = replaceGradleProperty(updated, "applicationId", "\"${config.applicationId}\"", isKts)
      updated = replaceGradleProperty(updated, "minSdk", config.minSdk.toString(), isKts)
      updated = replaceGradleProperty(updated, "targetSdk", config.targetSdk.toString(), isKts)
      updated = replaceGradleProperty(updated, "versionCode", config.versionCode.toString(), isKts)
      updated = replaceGradleProperty(updated, "versionName", "\"${config.versionName}\"", isKts)
      if (updated != gradleFile.content) {
        updates[gradleFile.path] = updated
      }
    }

    val stringsFile = files.firstOrNull { it.path == "app/src/main/res/values/strings.xml" }
    if (stringsFile != null && !stringsFile.isDirectory) {
      val escapedName =
        config.appName
          .replace("&", "&amp;")
          .replace("<", "&lt;")
          .replace(">", "&gt;")
      val oldContent = stringsFile.content.orEmpty()
      val tagRegex = Regex("""<string\s+name=["']app_name["']\s*>.*?</string>""", RegexOption.DOT_MATCHES_ALL)
      val nextContent =
        if (tagRegex.containsMatchIn(oldContent)) {
          tagRegex.replaceFirst(oldContent, "<string name=\"app_name\">$escapedName</string>")
        } else if (oldContent.contains("</resources>")) {
          oldContent.replace(
            "</resources>",
            "    <string name=\"app_name\">$escapedName</string>\n</resources>",
          )
        } else {
          """<resources>
    <string name="app_name">$escapedName</string>
</resources>"""
        }
      if (nextContent != oldContent) {
        updates[stringsFile.path] = nextContent
      }
    }
    return updates
  }

  private fun replaceGradleProperty(
    source: String,
    key: String,
    newValueLiteral: String,
    isKts: Boolean,
  ): String {
    val pattern = Regex("""(\b$key\b)(\s*=?\s*)([^\r\n]+)""")
    val match = pattern.find(source) ?: return source
    val eq = if (isKts || match.groupValues[2].contains("=")) " = " else " "
    return source.replaceRange(match.range, "${match.groupValues[1]}$eq$newValueLiteral")
  }
}
