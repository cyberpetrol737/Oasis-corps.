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
 * Inspects workspace files and runtime runner environment to honestly determine whether
 * a project can be compiled as a native Android APK.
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
        adapterId = "unsupported_non_android",
        adapterName = "${project.type.displayName} · ${project.framework.displayName}",
        requiredTools = emptyList(),
        checks =
          listOf(
            BuildCheckItem(
              label = "Native Android / Gradle Project",
              passed = false,
              detail = "${project.framework.displayName} projects cannot compile directly into a native Android APK.",
            ),
          ),
        declaredDependencies = emptyList(),
        missingItems = emptyList(),
        summary =
          "Unsupported for APK compilation (${project.framework.displayName}). Export a source ZIP or publish to web instead.",
      )
    }

    fun fileContent(path: String): String? {
      if (path in unsavedOverrides) return unsavedOverrides[path]
      return files.firstOrNull { !it.isDirectory && it.path == path }?.content
    }

    fun hasAny(vararg paths: String): String? =
      paths.firstOrNull { p -> p in unsavedOverrides || files.any { !it.isDirectory && it.path == p } }

    val settingsPath = hasAny("settings.gradle.kts", "settings.gradle")
    val rootBuildPath = hasAny("build.gradle.kts", "build.gradle")
    val appBuildPath = hasAny("app/build.gradle.kts", "app/build.gradle")
    val manifestPath = hasAny("app/src/main/AndroidManifest.xml")

    val hasKotlinSource =
      files.any { !it.isDirectory && (it.path.endsWith(".kt") || it.path.endsWith(".java")) } ||
        unsavedOverrides.keys.any { it.endsWith(".kt") || it.endsWith(".java") }

    val checks =
      listOf(
        BuildCheckItem(
          label = "Gradle Settings",
          passed = settingsPath != null,
          detail = settingsPath ?: "Missing settings.gradle.kts or settings.gradle",
          filePath = settingsPath,
        ),
        BuildCheckItem(
          label = "Root Gradle Build",
          passed = rootBuildPath != null,
          detail = rootBuildPath ?: "Missing build.gradle.kts or build.gradle",
          filePath = rootBuildPath,
        ),
        BuildCheckItem(
          label = "App Module Build",
          passed = appBuildPath != null,
          detail = appBuildPath ?: "Missing app/build.gradle.kts or app/build.gradle",
          filePath = appBuildPath,
        ),
        BuildCheckItem(
          label = "AndroidManifest.xml",
          passed = manifestPath != null,
          detail = manifestPath ?: "Missing app/src/main/AndroidManifest.xml",
          filePath = manifestPath,
        ),
        BuildCheckItem(
          label = "Kotlin / Java Sources",
          passed = hasKotlinSource,
          detail = if (hasKotlinSource) "Source files present" else "No .kt or .java source files found",
        ),
      )

    val missing = checks.filter { !it.passed }.map { it.detail }
    val appBuildContent = appBuildPath?.let { fileContent(it) }.orEmpty()
    val deps = extractDeclaredDependencies(appBuildContent)

    val level =
      if (missing.isEmpty()) BuildCompatibilityLevel.ELIGIBLE
      else BuildCompatibilityLevel.MISSING_CONFIG

    val runnerReady =
      (envReport.activeMode == BuildRunnerMode.REMOTE_WORKER && envReport.workerReachable) ||
        envReport.isOnDeviceGradleAvailable
    val canStartNow = level == BuildCompatibilityLevel.ELIGIBLE && runnerReady

    val summary =
      when {
        level == BuildCompatibilityLevel.MISSING_CONFIG ->
          "Missing Android project files: ${missing.joinToString(", ")}"
        runnerReady ->
          "Android Kotlin/Compose project ready to compile via ${envReport.activeMode.label}."
        else ->
          "Project structure is eligible for APK builds, but no reachable Android Gradle build runner is configured."
      }

    return BuildCompatibilityReport(
      projectId = project.id,
      level = level,
      isProjectEligible = level == BuildCompatibilityLevel.ELIGIBLE,
      canStartBuildNow = canStartNow,
      adapterId = "android_gradle_compose",
      adapterName = "Android Gradle + Jetpack Compose",
      requiredTools = listOf("Gradle", "Android SDK Platform", "JDK 17+"),
      checks = checks,
      declaredDependencies = deps,
      missingItems = missing,
      summary = summary,
    )
  }

  private fun extractDeclaredDependencies(gradleText: String): List<DeclaredAndroidDependency> {
    if (gradleText.isBlank()) return emptyList()
    val depRegex =
      Regex("""\b(implementation|api|ksp|kapt|testImplementation|androidTestImplementation)\s*\(\s*(?:platform\s*\(\s*)?["']([^"']+)["']""")
    return depRegex.findAll(gradleText)
      .map { match ->
        DeclaredAndroidDependency(
          configuration = match.groupValues[1],
          notation = match.groupValues[2],
        )
      }
      .toList()
  }
}
