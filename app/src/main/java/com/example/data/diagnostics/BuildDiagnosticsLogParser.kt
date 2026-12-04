package com.example.data.diagnostics

import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.BuildCompatibility
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildStage
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.Project
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectType
import java.security.MessageDigest
import java.util.UUID

/**
 * Translates Android build compatibility checks and real Gradle/compiler build failure logs
 * into structured diagnostic issues with exact file paths and line numbers where available.
 */
object BuildDiagnosticsLogParser {

  private val kotlinOrJavaCompilerError =
    Regex("""(?:^|e:\s*|file://[^\s:]*?/)?([A-Za-z0-9_.\-/]+\.(?:kt|kts|java)):(\d+)(?::(\d+))?:\s*(?:error:\s*)?(.+)""")

  private val xmlAaptError =
    Regex("""([A-Za-z0-9_.\-/]+\.xml):(\d+)(?::(\d+))?:\s*(?:error:|AAPT:\s*error:)\s*(.+)""")

  fun inspectBuildDiagnostics(
    project: Project,
    compatibilityReport: BuildCompatibilityReport?,
    latestBuildRecord: AndroidBuildRecord?,
    activeBuildStatus: ActiveBuildStatus,
    knownSecrets: Collection<String>,
  ): List<ProjectDiagnosticIssue> {
    val issues = mutableListOf<ProjectDiagnosticIssue>()

    // 1. Compatibility blockers & warnings (only for native Android APK projects; web apps don't require Gradle/Manifest)
    val shouldCheckBuildStructure =
      project.type == ProjectType.ANDROID_APP ||
        project.buildCompatibility == BuildCompatibility.NATIVE_ANDROID_APK

    if (shouldCheckBuildStructure && compatibilityReport != null) {
      val failedChecks = compatibilityReport.checks.filter { !it.passed }
      failedChecks.forEach { check ->
        val inferredFile = check.filePath ?: inferFileFromMessage("${check.label} ${check.detail}", project)
        val clean = SensitiveDataRedactor.redact("${check.label}: ${check.detail}", knownSecrets)
        val isWorkerToolNotice =
          check.label.contains("worker", ignoreCase = true) ||
            check.label.contains("toolchain", ignoreCase = true) ||
            check.label.contains("runner", ignoreCase = true)
        val severity =
          when {
            isWorkerToolNotice -> DiagnosticSeverity.INFO
            !compatibilityReport.isProjectEligible -> DiagnosticSeverity.ERROR
            else -> DiagnosticSeverity.WARNING
          }
        issues +=
          createIssue(
            severity = severity,
            category = DiagnosticCategory.CONFIGURATION,
            title = if (severity == DiagnosticSeverity.ERROR) "Build compatibility blocker" else "Build environment notice",
            explanation = clean,
            suggestedResolution =
              if (isWorkerToolNotice) {
                "Configure a reachable Android build worker in the Build tab when ready to compile APKs."
              } else {
                "Add or repair ${inferredFile ?: "the required Android configuration"} before running the APK build pipeline."
              },
            filePath = inferredFile,
            lineNumber = 1.takeIf { inferredFile != null },
            sourceLabel = "Android Build Checker",
          )
      }
      if (failedChecks.isEmpty()) {
        compatibilityReport.missingItems.forEach { missing ->
          val inferredFile = inferFileFromMessage(missing, project)
          val clean = SensitiveDataRedactor.redact(missing, knownSecrets)
          issues +=
            createIssue(
              severity = if (compatibilityReport.isProjectEligible) DiagnosticSeverity.WARNING else DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.CONFIGURATION,
              title = "Missing build requirement",
              explanation = clean,
              suggestedResolution =
                "Add or configure ${inferredFile ?: "the missing Android build requirement"} in the workspace.",
              filePath = inferredFile,
              lineNumber = 1.takeIf { inferredFile != null },
              sourceLabel = "Android Build Checker",
            )
        }
      }
    }

    // 2. Parse actual build failure logs from active or latest failed build
    val failedLogs =
      when {
        activeBuildStatus.stage == BuildStage.FAILED ->
          buildString {
            if (!activeBuildStatus.errorMessage.isNullOrBlank()) {
              appendLine(activeBuildStatus.errorMessage)
            }
            if (activeBuildStatus.logs.isNotEmpty()) {
              appendLine(activeBuildStatus.logs.joinToString("\n"))
            }
          }
        latestBuildRecord != null && latestBuildRecord.stage == BuildStage.FAILED ->
          buildString {
            if (!latestBuildRecord.errorMessage.isNullOrBlank()) {
              appendLine(latestBuildRecord.errorMessage)
            }
            if (latestBuildRecord.logs.isNotBlank()) {
              appendLine(latestBuildRecord.logs)
            }
          }
        else -> ""
      }.trim()

    if (failedLogs.isNotEmpty()) {
      parseCompilerAndGradleFailures(
        rawLog = SensitiveDataRedactor.redact(failedLogs, knownSecrets),
        project = project,
        out = issues,
      )
    }

    return issues
  }

  private fun parseCompilerAndGradleFailures(
    rawLog: String,
    project: Project,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val startSize = out.size
    val lines = rawLog.lines()

    lines.forEach { rawLine ->
      val line = rawLine.trim()
      if (line.isEmpty()) return@forEach

      val ktMatch = kotlinOrJavaCompilerError.find(line)
      if (ktMatch != null && (line.contains("error:", ignoreCase = true) || line.startsWith("e:"))) {
        val rawPath = ktMatch.groupValues[1].trimStart('/')
        val lineNum = ktMatch.groupValues[2].toIntOrNull()
        val colNum = ktMatch.groupValues[3].toIntOrNull()
        val msg = ktMatch.groupValues[4].trim()
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.BUILD_FAILURE,
            title = "Compiler error in ${rawPath.substringAfterLast('/')}",
            explanation = msg,
            suggestedResolution = "Open $rawPath${lineNum?.let { " at line $it" }.orEmpty()} and fix the reported compiler error.",
            filePath = rawPath,
            lineNumber = lineNum,
            columnNumber = colNum,
            sourceLabel = "Android Build",
          )
        return@forEach
      }

      val xmlMatch = xmlAaptError.find(line)
      if (xmlMatch != null) {
        val rawPath = xmlMatch.groupValues[1].trimStart('/')
        val lineNum = xmlMatch.groupValues[2].toIntOrNull()
        val colNum = xmlMatch.groupValues[3].toIntOrNull()
        val msg = xmlMatch.groupValues[4].trim()
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.BUILD_FAILURE,
            title = "Android resource / AAPT2 error",
            explanation = msg,
            suggestedResolution = "Inspect XML syntax and resource names in $rawPath.",
            filePath = rawPath,
            lineNumber = lineNum,
            columnNumber = colNum,
            sourceLabel = "Android Build",
          )
        return@forEach
      }

      if (line.contains("Could not resolve", ignoreCase = true) ||
        line.contains("Failed to resolve", ignoreCase = true) ||
        line.contains("Could not find ", ignoreCase = true)
      ) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.MISSING_DEPENDENCY,
            title = "Gradle dependency resolution failure",
            explanation = line,
            suggestedResolution =
              "Verify dependency coordinates and repositories in app/build.gradle.kts or build.gradle.kts.",
            filePath = "app/build.gradle.kts".takeIf { project.type == ProjectType.ANDROID_APP },
            lineNumber = 1.takeIf { project.type == ProjectType.ANDROID_APP },
            sourceLabel = "Android Build",
          )
      } else if (line.contains("keystore", ignoreCase = true) ||
        line.contains("signing", ignoreCase = true) && line.contains("fail", ignoreCase = true)
      ) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.CONFIGURATION,
            title = "APK signing failure",
            explanation = line,
            suggestedResolution = "Check signing configuration or switch to ephemeral debug/release signing in the Build tab.",
            sourceLabel = "Android Build",
          )
      }
    }

    if (out.size == startSize) {
      val firstMeaningful =
        lines.firstOrNull { l ->
          val t = l.trim()
          t.isNotEmpty() && !t.startsWith("> Task") && !t.startsWith("FAILURE:")
        } ?: lines.firstOrNull().orEmpty()
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.BUILD_FAILURE,
          title = "Latest Android APK build failed",
          explanation = firstMeaningful.ifBlank { "APK build reported a failure." },
          suggestedResolution = "Review full build output in the Build tab or use Ask AI to Investigate.",
          sourceLabel = "Android Build",
        )
    }
  }

  private fun inferFileFromMessage(message: String, project: Project): String? {
    val candidates =
      listOf(
        "app/src/main/AndroidManifest.xml",
        "app/build.gradle.kts",
        "app/build.gradle",
        "settings.gradle.kts",
        "settings.gradle",
        "build.gradle.kts",
        "index.html",
        "package.json",
      )
    candidates.forEach { candidate ->
      if (message.contains(candidate, ignoreCase = true)) return candidate
    }
    return when {
      message.contains("AndroidManifest", ignoreCase = true) -> "app/src/main/AndroidManifest.xml"
      message.contains("Gradle", ignoreCase = true) && project.type == ProjectType.ANDROID_APP -> "app/build.gradle.kts"
      else -> null
    }
  }

  internal fun createIssue(
    severity: DiagnosticSeverity,
    category: DiagnosticCategory,
    title: String,
    explanation: String,
    suggestedResolution: String,
    filePath: String? = null,
    lineNumber: Int? = null,
    columnNumber: Int? = null,
    codeSnippet: String? = null,
    isFromUnsavedBuffer: Boolean = false,
    sourceLabel: String,
  ): ProjectDiagnosticIssue {
    val fp =
      stableFingerprint(
        category.name,
        filePath.orEmpty(),
        title,
        explanation.take(96),
      )
    return ProjectDiagnosticIssue(
      id = UUID.randomUUID().toString(),
      fingerprint = fp,
      severity = severity,
      category = category,
      title = title,
      explanation = explanation,
      suggestedResolution = suggestedResolution,
      filePath = filePath,
      lineNumber = lineNumber,
      columnNumber = columnNumber,
      codeSnippet = codeSnippet,
      isFromUnsavedBuffer = isFromUnsavedBuffer,
      sourceLabel = sourceLabel,
    )
  }

  fun stableFingerprint(vararg parts: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val joined = parts.joinToString("|")
    val bytes = digest.digest(joined.toByteArray(Charsets.UTF_8))
    return bytes.take(12).joinToString("") { "%02x".format(it) }
  }
}
