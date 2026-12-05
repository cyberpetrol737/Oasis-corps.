package com.example.data.build

import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.BuildCheckItem
import com.example.domain.model.BuildCompatibilityLevel
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.DeclaredAndroidDependency
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType

/**
 * Inspects project metadata, Gradle build files, manifest, and Kotlin/Java sources to determine
 * native Android APK build eligibility and dependency declarations.
 */
class ProjectBuildCompatibilityChecker {

  fun inspect(
    project: Project,
    files: List<ProjectFile>,
    envReport: AndroidEnvironmentReport,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): BuildCompatibilityReport {
    val isAndroidProject =
      project.type == ProjectType.ANDROID_APP || project.framework == ProjectFramework.KOTLIN_COMPOSE

    if (!isAndroidProject) {
      return BuildCompatibilityReport(
        projectId = project.id,
        level = BuildCompatibilityLevel.INCOMPATIBLE,
        isProjectEligible = false,
        canStartBuildNow = false,
        adapterId = "android_gradle",
        adapterName = "Android APK Compatibility",
        requiredTools = listOf("Android SDK", "Gradle", "JDK 17+"),
        checks =
          listOf(
            BuildCheckItem(
              label = "Project Type",
              passed = false,
              detail = "${project.type.displayName} (${project.framework.displayName}) is not a native Android Gradle project.",
            )
          ),
        declaredDependencies = emptyList(),
        missingItems = listOf("Native Android Gradle project structure"),
        summary =
          "${project.name} uses ${project.framework.displayName}. Direct Android APK compilation applies only to native Android projects; export a portable source ZIP instead.",
      )
    }

    val effectiveFiles = linkedMapOf<String, String>()
    files.filter { !it.isDirectory }.forEach { file ->
      effectiveFiles[file.path] = unsavedOverrides[file.path] ?: file.content.orEmpty()
    }
    unsavedOverrides.forEach { (path, content) ->
      if (!effectiveFiles.containsKey(path)) {
        effectiveFiles[path] = content
      }
    }

    val manifestPath =
      effectiveFiles.keys.firstOrNull {
        it.equals("app/src/main/AndroidManifest.xml", ignoreCase = true)
      } ?: effectiveFiles.keys.firstOrNull { it.endsWith("/AndroidManifest.xml", ignoreCase = true) }

    val appGradlePath =
      effectiveFiles.keys.firstOrNull {
        it.equals("app/build.gradle.kts", ignoreCase = true) ||
          it.equals("app/build.gradle", ignoreCase = true)
      } ?: effectiveFiles.keys.firstOrNull {
        it.equals("build.gradle.kts", ignoreCase = true) || it.equals("build.gradle", ignoreCase = true)
      }

    val settingsGradlePath =
      effectiveFiles.keys.firstOrNull {
        it.equals("settings.gradle.kts", ignoreCase = true) ||
          it.equals("settings.gradle", ignoreCase = true)
      }

    val sourceFilePath =
      effectiveFiles.keys.firstOrNull {
        (it.endsWith(".kt", ignoreCase = true) || it.endsWith(".java", ignoreCase = true)) &&
          it.contains("src/", ignoreCase = true)
      }

    val checks = mutableListOf<BuildCheckItem>()
    val missingItems = mutableListOf<String>()

    if (manifestPath != null) {
      checks +=
        BuildCheckItem(
          label = "AndroidManifest.xml",
          passed = true,
          detail = "Found at $manifestPath",
          filePath = manifestPath,
        )
    } else {
      checks +=
        BuildCheckItem(
          label = "AndroidManifest.xml",
          passed = false,
          detail = "Required AndroidManifest.xml is missing from app/src/main/.",
          filePath = null,
        )
      missingItems += "app/src/main/AndroidManifest.xml"
    }

    if (appGradlePath != null) {
      checks +=
        BuildCheckItem(
          label = "Gradle Build Script",
          passed = true,
          detail = "Found at $appGradlePath",
          filePath = appGradlePath,
        )
    } else {
      checks +=
        BuildCheckItem(
          label = "Gradle Build Script",
          passed = false,
          detail = "Missing app/build.gradle.kts or app/build.gradle.",
          filePath = null,
        )
      missingItems += "app/build.gradle.kts"
    }

    if (settingsGradlePath != null) {
      checks +=
        BuildCheckItem(
          label = "Gradle Settings",
          passed = true,
          detail = "Found at $settingsGradlePath",
          filePath = settingsGradlePath,
        )
    } else {
      checks +=
        BuildCheckItem(
          label = "Gradle Settings",
          passed = false,
          detail = "Missing settings.gradle.kts or settings.gradle.",
          filePath = null,
        )
      missingItems += "settings.gradle.kts"
    }

    if (sourceFilePath != null) {
      checks +=
        BuildCheckItem(
          label = "App Source Code",
          passed = true,
          detail = "Found Kotlin/Java sources (e.g. $sourceFilePath)",
          filePath = sourceFilePath,
        )
    } else {
      checks +=
        BuildCheckItem(
          label = "App Source Code",
          passed = false,
          detail = "No .kt or .java source files found under src/.",
          filePath = null,
        )
      missingItems += "Kotlin/Java source file in src/"
    }

    val gradleScriptsText =
      effectiveFiles.entries
        .filter { (path, _) ->
          path.endsWith(".gradle.kts", ignoreCase = true) ||
            path.endsWith(".gradle", ignoreCase = true) ||
            path.endsWith("libs.versions.toml", ignoreCase = true)
        }
        .joinToString("\n") { it.value }
    val declaredDependencies = parseDeclaredDependencies(gradleScriptsText)

    val isEligible = missingItems.isEmpty()
    val runnerAvailable = envReport.activeMode != BuildRunnerMode.UNAVAILABLE
    val canStartNow = isEligible && runnerAvailable
    val level =
      if (isEligible) BuildCompatibilityLevel.ELIGIBLE else BuildCompatibilityLevel.MISSING_CONFIG

    val summary =
      when {
        !isEligible ->
          "Missing required Android project files: ${missingItems.joinToString(", ")}."
        !runnerAvailable ->
          "Android project structure is valid and ready. Configure a reachable Remote Android Build Worker to compile an APK."
        else ->
          "Android project is verified and ready to compile via ${envReport.activeMode.label}."
      }

    return BuildCompatibilityReport(
      projectId = project.id,
      level = level,
      isProjectEligible = isEligible,
      canStartBuildNow = canStartNow,
      adapterId = "android_gradle",
      adapterName = "Android Gradle / Compose",
      requiredTools = listOf("Android SDK", "Gradle", "JDK 17+"),
      checks = checks,
      declaredDependencies = declaredDependencies,
      missingItems = missingItems,
      summary = summary,
    )
  }

  private fun parseDeclaredDependencies(gradleText: String): List<DeclaredAndroidDependency> {
    if (gradleText.isBlank()) return emptyList()
    val results = linkedMapOf<String, DeclaredAndroidDependency>()
    val regex =
      Regex(
        """\b(implementation|api|ksp|kapt|compileOnly|runtimeOnly|testImplementation|androidTestImplementation|debugImplementation)\s*(?:\(\s*)?["']([^"'\n]+)["']\s*\)?"""
      )
    regex.findAll(gradleText).forEach { match ->
      val config = match.groupValues[1]
      val notation = match.groupValues[2].trim()
      if (notation.isNotBlank()) {
        results.putIfAbsent("$config:$notation", DeclaredAndroidDependency(notation = notation, configuration = config))
      }
    }
    val catalogRegex =
      Regex(
        """\b(implementation|api|ksp|kapt|testImplementation|androidTestImplementation|debugImplementation)\s*\(\s*(?:platform\(\s*)?(libs\.[A-Za-z0-9_.]+)\s*\)?\s*\)?"""
      )
    catalogRegex.findAll(gradleText).forEach { match ->
      val config = match.groupValues[1]
      val notation = match.groupValues[2].trim()
      results.putIfAbsent("$config:$notation", DeclaredAndroidDependency(notation = notation, configuration = config))
    }
    return results.values.toList()
  }
}
