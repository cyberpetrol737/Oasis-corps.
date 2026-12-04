package com.example.data.diagnostics

import com.example.data.runtime.DependencyInspector
import com.example.data.runtime.WorkspaceJsSyntaxValidator
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.DependencyInstallState
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticRunComparison
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.Project
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import java.io.File
import java.io.StringReader
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory

data class EffectiveWorkspaceFile(
  val path: String,
  val name: String,
  val extension: String,
  val content: String,
  val isUnsaved: Boolean,
)

data class WorkspaceDiagnosticsAnalysisResult(
  val issues: List<ProjectDiagnosticIssue>,
  val timedOut: Boolean = false,
  val scannedFileCount: Int = 0,
)

/**
 * Central, cancellable workspace diagnostics engine for Oasis Corp.
 * Inspects real workspace files (including active unsaved editor buffers), configuration manifests,
 * syntax, imports, assets, security hazards, build failures, and live runtime errors.
 */
class ProjectDiagnosticsEngine {

  companion object {
    const val MAX_SCANNED_FILES = 500
    const val MAX_FILE_BYTES = 512 * 1024
    const val ANALYSIS_TIMEOUT_MS = 15_000L

    private val ignoredPathPrefixes =
      listOf(".git/", ".oasis_git/", "node_modules/", "build/", ".gradle/", ".idea/")

    private val binaryExtensions =
      setOf(
        "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "svgz",
        "apk", "aab", "jar", "zip", "tar", "gz", "so", "dex", "class",
        "ttf", "otf", "woff", "woff2", "mp3", "wav", "ogg", "mp4", "pdf",
      )
  }

  suspend fun analyzeWorkspace(
    project: Project,
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    previewSession: PreviewSessionSnapshot,
    buildCompatibilityReport: BuildCompatibilityReport?,
    latestBuildRecord: AndroidBuildRecord?,
    activeBuildStatus: ActiveBuildStatus,
    knownSecrets: Collection<String> = emptyList(),
  ): WorkspaceDiagnosticsAnalysisResult =
    withContext(Dispatchers.IO) {
      var scanned = 0
      val issues = mutableListOf<ProjectDiagnosticIssue>()

      val completed =
        withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
          val effectiveFiles = buildEffectiveFiles(projectRoot, savedFiles, unsavedOverrides)
          val effectiveByPath = effectiveFiles.associateBy { it.path }
          val allKnownFilePaths =
            (savedFiles.filter { !it.isDirectory }.map { it.path } + effectiveFiles.map { it.path }).toSet()

          currentCoroutineContext().ensureActive()

          // 1. Project structure & required entry files per framework
          checkRequiredProjectStructure(
            project = project,
            effectiveByPath = effectiveByPath,
            allKnownFilePaths = allKnownFilePaths,
            out = issues,
          )

          // 2. Collect defined Android string resources for @string/... validation
          val definedAndroidStrings = collectDefinedAndroidStrings(effectiveFiles)

          // 3. Per-file bounded analysis
          val toScan = effectiveFiles.take(MAX_SCANNED_FILES)
          scanned = toScan.size
          for (file in toScan) {
            currentCoroutineContext().ensureActive()
            val text = file.content
            val lines = text.lines()

            detectMergeConflictMarkers(file, lines, knownSecrets, out = issues)
            detectSecurityAndReliabilityHazards(file, lines, knownSecrets, out = issues)

            when (file.extension.lowercase()) {
              "json" -> validateJsonFile(file, lines, knownSecrets, issues)
              "xml" -> validateXmlFile(file, lines, definedAndroidStrings, project, knownSecrets, issues)
              "html", "htm" -> validateHtmlFile(file, lines, projectRoot, allKnownFilePaths, effectiveByPath, knownSecrets, issues)
              "js", "mjs", "cjs", "jsx" -> validateJsOrTsFile(file, lines, isTypeScript = false, allKnownFilePaths, knownSecrets, issues)
              "ts", "tsx" -> validateJsOrTsFile(file, lines, isTypeScript = true, allKnownFilePaths, knownSecrets, issues)
              "css", "scss" -> validateCssFile(file, lines, knownSecrets, issues)
              "kt", "kts", "java" -> validateJvmSourceFile(file, lines, project, knownSecrets, issues)
              "py" -> validatePythonFile(file, lines, allKnownFilePaths, knownSecrets, issues)
              "c", "cc", "cpp", "cxx", "h", "hpp" -> validateCppFile(file, lines, allKnownFilePaths, knownSecrets, issues)
            }

            if (file.path == "CMakeLists.txt") {
              validateCMakeLists(file, lines, allKnownFilePaths, knownSecrets, issues)
            } else if (file.path == "project.godot") {
              validateGodotManifest(file, lines, allKnownFilePaths, knownSecrets, issues)
            }
          }

          if (effectiveFiles.size > MAX_SCANNED_FILES) {
            issues +=
              createIssue(
                severity = DiagnosticSeverity.INFO,
                category = DiagnosticCategory.RELIABILITY,
                title = "Workspace scan bounded at $MAX_SCANNED_FILES files",
                explanation = "Only the first $MAX_SCANNED_FILES text files were scanned to keep device responsiveness fast.",
                suggestedResolution = "Focus edits on active modules or remove generated artifacts from workspace directories.",
                sourceLabel = "Static Analyzer",
              )
          }

          // 4. Dependency inspection (reusing DependencyInspector)
          currentCoroutineContext().ensureActive()
          val mergedSavedFilesForDeps =
            savedFiles.map { pf ->
              val overrideText = unsavedOverrides[pf.path]
              if (overrideText != null && !pf.isDirectory) pf.copy(content = overrideText) else pf
            }
          val depReport = DependencyInspector.inspect(project, projectRoot, mergedSavedFilesForDeps)
          if (depReport.missingCount > 0 && depReport.manifestPath != null) {
            val missingNames =
              depReport.items
                .filter {
                  it.state == DependencyInstallState.MISSING ||
                    it.state == DependencyInstallState.TOOL_UNAVAILABLE
                }
                .take(6)
                .joinToString(", ") { "${it.name} (${it.declaredSpec})" }
            val sev =
              if (project.type == ProjectType.PYTHON) DiagnosticSeverity.INFO
              else DiagnosticSeverity.WARNING
            issues +=
              createIssue(
                severity = sev,
                category = DiagnosticCategory.MISSING_DEPENDENCY,
                title = "${depReport.missingCount} dependency package(s) require external installation",
                explanation =
                  SensitiveDataRedactor.redact(
                    "${depReport.summary}${if (missingNames.isNotBlank()) " Packages: $missingNames" else ""}",
                    knownSecrets,
                  ),
                suggestedResolution =
                  if (depReport.hasPrebuiltDist) "Use the pre-built dist/ output for WebView preview or run package install on a host machine."
                  else "Install declared packages using ${depReport.packageManager ?: "your package manager"} or bundle local modules.",
                filePath = depReport.manifestPath,
                lineNumber = 1,
                isFromUnsavedBuffer = depReport.manifestPath in unsavedOverrides,
                sourceLabel = "Dependency Inspector",
              )
          }

          // 5. Android Build compatibility & latest failed build logs
          currentCoroutineContext().ensureActive()
          issues +=
            BuildDiagnosticsLogParser.inspectBuildDiagnostics(
              project = project,
              compatibilityReport = buildCompatibilityReport,
              latestBuildRecord = latestBuildRecord,
              activeBuildStatus = activeBuildStatus,
              knownSecrets = knownSecrets,
            )

          // 6. Runtime preview diagnostics (WebView JS console, HTTP 404 assets, server port conflicts)
          currentCoroutineContext().ensureActive()
          ingestRuntimeDiagnostics(previewSession, knownSecrets, issues)
          true
        }

      val deduplicated = deduplicateAndSort(issues)
      WorkspaceDiagnosticsAnalysisResult(
        issues = deduplicated,
        timedOut = completed == null,
        scannedFileCount = scanned,
      )
    }

  internal fun buildEffectiveFiles(
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
  ): List<EffectiveWorkspaceFile> {
    val result = mutableListOf<EffectiveWorkspaceFile>()
    val seen = mutableSetOf<String>()

    savedFiles
      .asSequence()
      .filter { !it.isDirectory }
      .filterNot { pf -> ignoredPathPrefixes.any { pf.path.startsWith(it) } }
      .forEach { pf ->
        val ext = pf.extension.lowercase()
        if (ext in binaryExtensions || pf.sizeBytes > MAX_FILE_BYTES) return@forEach
        val override = unsavedOverrides[pf.path]
        val content =
          when {
            override != null -> override
            pf.content != null -> pf.content
            else -> {
              val disk = File(projectRoot, pf.path)
              if (disk.isFile && disk.length() <= MAX_FILE_BYTES) {
                runCatching { disk.readText() }.getOrNull().orEmpty()
              } else {
                ""
              }
            }
          }
        seen += pf.path
        result +=
          EffectiveWorkspaceFile(
            path = pf.path,
            name = pf.name,
            extension = ext,
            content = content,
            isUnsaved = override != null,
          )
      }

    unsavedOverrides.forEach { (path, content) ->
      if (path !in seen && ignoredPathPrefixes.none { path.startsWith(it) }) {
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        if (ext !in binaryExtensions) {
          result +=
            EffectiveWorkspaceFile(
              path = path,
              name = name,
              extension = ext,
              content = content,
              isUnsaved = true,
            )
        }
      }
    }

    return result.sortedBy { it.path }
  }

  private fun checkRequiredProjectStructure(
    project: Project,
    effectiveByPath: Map<String, EffectiveWorkspaceFile>,
    allKnownFilePaths: Set<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    when (project.framework) {
      ProjectFramework.VANILLA_WEB,
      ProjectFramework.STATIC_SITE,
      ProjectFramework.WEB_GAME -> {
        val hasEntry = "index.html" in allKnownFilePaths || "dist/index.html" in allKnownFilePaths
        if (!hasEntry) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing HTML entry point (index.html)",
              explanation = "Web project ${project.name} does not contain index.html or dist/index.html.",
              suggestedResolution = "Create index.html at the project root so preview and diagnostics can resolve the web entry point.",
              filePath = "index.html",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.REACT_TS -> {
        if ("package.json" !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing package.json manifest",
              explanation = "React + TypeScript workspace is missing package.json.",
              suggestedResolution = "Restore package.json with dependencies and scripts configuration.",
              filePath = "package.json",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
        val hasIndexHtml =
          "index.html" in allKnownFilePaths ||
            "public/index.html" in allKnownFilePaths ||
            "dist/index.html" in allKnownFilePaths
        if (!hasIndexHtml) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.WARNING,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing index.html entry page",
              explanation = "No index.html, public/index.html, or dist/index.html found.",
              suggestedResolution = "Add index.html or build dist/index.html to preview in WebView.",
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.KOTLIN_COMPOSE -> {
        val hasGradleSettings =
          "settings.gradle.kts" in allKnownFilePaths || "settings.gradle" in allKnownFilePaths
        val hasAppGradle =
          "app/build.gradle.kts" in allKnownFilePaths || "app/build.gradle" in allKnownFilePaths
        val hasManifest =
          "app/src/main/AndroidManifest.xml" in allKnownFilePaths ||
            "AndroidManifest.xml" in allKnownFilePaths
        if (!hasGradleSettings) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing settings.gradle.kts",
              explanation = "Android project requires settings.gradle.kts (or settings.gradle) at the workspace root.",
              suggestedResolution = "Create settings.gradle.kts declaring rootProject.name and include(\":app\").",
              filePath = "settings.gradle.kts",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
        if (!hasAppGradle) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing app/build.gradle.kts",
              explanation = "Android app module requires app/build.gradle.kts (or app/build.gradle).",
              suggestedResolution = "Create app/build.gradle.kts with android {} and dependencies {} configuration.",
              filePath = "app/build.gradle.kts",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
        if (!hasManifest) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing AndroidManifest.xml",
              explanation = "Expected app/src/main/AndroidManifest.xml for native Android APK packaging.",
              suggestedResolution = "Add app/src/main/AndroidManifest.xml with <application> and launcher <activity>.",
              filePath = "app/src/main/AndroidManifest.xml",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.PYTHON_STANDARD,
      ProjectFramework.PYTHON_SCRIPT -> {
        val hasPythonFile = allKnownFilePaths.any { it.endsWith(".py", ignoreCase = true) }
        if (!hasPythonFile) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "No Python source files found",
              explanation = "Expected at least one .py file (such as main.py) in this Python workspace.",
              suggestedResolution = "Create main.py in the project workspace.",
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.CPP_CMAKE -> {
        if ("CMakeLists.txt" !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing CMakeLists.txt",
              explanation = "CMake C++ project is missing CMakeLists.txt at the workspace root.",
              suggestedResolution = "Create CMakeLists.txt defining project() and add_executable().",
              filePath = "CMakeLists.txt",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.TS_MODULE -> {
        if ("tsconfig.json" !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.WARNING,
              category = DiagnosticCategory.CONFIGURATION,
              title = "Missing tsconfig.json",
              explanation = "TypeScript module workspace has no tsconfig.json compiler configuration.",
              suggestedResolution = "Add tsconfig.json with compilerOptions.",
              filePath = "tsconfig.json",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
      }
      ProjectFramework.GODOT_PROJECT -> {
        if ("project.godot" !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "Missing project.godot",
              explanation = "Godot project structure requires project.godot at the workspace root.",
              suggestedResolution = "Restore project.godot configuration.",
              filePath = "project.godot",
              lineNumber = 1,
              sourceLabel = "Project Structure",
            )
        }
      }
      else -> Unit
    }
    if (effectiveByPath.isEmpty()) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.WARNING,
          category = DiagnosticCategory.MISSING_FILE,
          title = "Workspace contains no source files",
          explanation = "No files were found in ${project.name}.",
          suggestedResolution = "Create source files in the Code tab before running builds or tests.",
          sourceLabel = "Project Structure",
        )
    }
  }

  private fun detectMergeConflictMarkers(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    lines.forEachIndexed { idx, line ->
      val trimmed = line.trimStart()
      if (trimmed.startsWith("<<<<<<<") || trimmed.startsWith("=======") || trimmed.startsWith(">>>>>>>")) {
        if (trimmed.startsWith("<<<<<<< ") || trimmed == "=======" || trimmed.startsWith(">>>>>>> ")) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.SYNTAX,
              title = "Unresolved Git merge conflict marker",
              explanation = "Unresolved conflict marker found in ${file.path} at line ${idx + 1}.",
              suggestedResolution = "Resolve the conflict manually or open the Git tab's conflict resolver.",
              filePath = file.path,
              lineNumber = idx + 1,
              columnNumber = 1,
              codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "Git / Static Analyzer",
            )
        }
      }
    }
  }

  private fun detectSecurityAndReliabilityHazards(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val isCodeOrConfig =
      file.extension in setOf("kt", "kts", "java", "js", "mjs", "ts", "tsx", "jsx", "py", "json", "xml", "properties", "env", "gradle")
    if (!isCodeOrConfig) return

    lines.forEachIndexed { idx, rawLine ->
      val secretReason = SensitiveDataRedactor.detectHardcodedCredentialReason(rawLine)
      if (secretReason != null) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.WARNING,
            category = DiagnosticCategory.SECURITY,
            title = "Potential hardcoded credential",
            explanation = secretReason,
            suggestedResolution = "Move secrets out of workspace source files into Oasis Providers vault or build Secrets.",
            filePath = file.path,
            lineNumber = idx + 1,
            codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Security Scanner",
          )
      }

      if (file.extension in setOf("js", "mjs", "ts", "tsx", "jsx") &&
        Regex("""\beval\s*\(""").containsMatchIn(rawLine)
      ) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.WARNING,
            category = DiagnosticCategory.SECURITY,
            title = "Unsafe eval() usage detected",
            explanation = "Dynamic code evaluation with eval() increases XSS and CSP failure risks.",
            suggestedResolution = "Replace eval() with JSON.parse() or structured logic.",
            filePath = file.path,
            lineNumber = idx + 1,
            codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Security Scanner",
          )
      }
    }
  }

  private fun validateJsonFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val trimmed = file.content.trim()
    if (trimmed.isEmpty()) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Empty JSON document",
          explanation = "${file.path} is empty; valid JSON must contain a root object {} or array [].",
          suggestedResolution = "Populate valid JSON or remove unused empty JSON file.",
          filePath = file.path,
          lineNumber = 1,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "JSON Validator",
        )
      return
    }
    try {
      when {
        trimmed.startsWith("{") -> JSONObject(trimmed)
        trimmed.startsWith("[") -> JSONArray(trimmed)
        else -> throw JSONException("JSON document must start with '{' or '['.")
      }
    } catch (e: JSONException) {
      val msg = SensitiveDataRedactor.redact(e.message ?: "Malformed JSON syntax.", knownSecrets)
      val charPos = Regex("""character\s+(\d+)""").find(msg)?.groupValues?.get(1)?.toIntOrNull()
      val lineNum =
        charPos?.let { pos ->
          val offsetInOriginal = file.content.indexOf(trimmed).coerceAtLeast(0) + pos
          lineNumberAt(file.content, offsetInOriginal)
        } ?: findJsonLineFallback(lines)
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Invalid JSON syntax",
          explanation = msg,
          suggestedResolution = "Fix trailing commas, missing quotes, or mismatched brackets in ${file.path}.",
          filePath = file.path,
          lineNumber = lineNum,
          codeSnippet = snippetAround(lines, lineNum, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "JSON Validator",
        )
    }

    if (file.path == "tsconfig.json" && trimmed.startsWith("{")) {
      runCatching { JSONObject(trimmed) }.getOrNull()?.let { tsJson ->
        if (!tsJson.has("compilerOptions")) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.WARNING,
              category = DiagnosticCategory.CONFIGURATION,
              title = "tsconfig.json missing compilerOptions",
              explanation = "TypeScript configuration does not declare a compilerOptions object.",
              suggestedResolution = "Add a \"compilerOptions\" section in tsconfig.json.",
              filePath = file.path,
              lineNumber = 1,
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "TypeScript Config",
            )
        }
      }
    }
  }

  private fun collectDefinedAndroidStrings(files: List<EffectiveWorkspaceFile>): Set<String> {
    val result = mutableSetOf<String>()
    val regex = Regex("""<string\s+[^>]*name\s*=\s*["']([^"']+)["']""")
    files
      .filter { it.extension == "xml" && it.path.contains("res/values", ignoreCase = true) }
      .forEach { file ->
        regex.findAll(file.content).forEach { m ->
          result += m.groupValues[1]
        }
      }
    return result
  }

  private fun validateXmlFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    definedStrings: Set<String>,
    project: Project,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val trimmed = file.content.trim()
    if (trimmed.isEmpty()) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Empty XML file",
          explanation = "${file.path} is empty.",
          suggestedResolution = "Provide a valid XML root element.",
          filePath = file.path,
          lineNumber = 1,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "XML Validator",
        )
      return
    }
    var hasApplicationTag = false
    var hasLauncherAction = false
    var xmlValid = true

    try {
      val factory = XmlPullParserFactory.newInstance()
      factory.isNamespaceAware = false
      val parser = factory.newPullParser()
      parser.setInput(StringReader(file.content))
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG) {
          when (parser.name) {
            "application" -> hasApplicationTag = true
            "action" -> {
              for (i in 0 until parser.attributeCount) {
                if (parser.getAttributeValue(i) == "android.intent.action.MAIN") {
                  hasLauncherAction = true
                }
              }
            }
          }
        }
        event = parser.next()
      }
    } catch (e: XmlPullParserException) {
      xmlValid = false
      val errLine = e.lineNumber.takeIf { it > 0 } ?: 1
      val errCol = e.columnNumber.takeIf { it > 0 }
      val msg = SensitiveDataRedactor.redact(e.message ?: "Malformed XML syntax.", knownSecrets)
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Malformed XML syntax",
          explanation = msg,
          suggestedResolution = "Verify opening/closing tags and attribute quotes near line $errLine in ${file.path}.",
          filePath = file.path,
          lineNumber = errLine,
          columnNumber = errCol,
          codeSnippet = snippetAround(lines, errLine, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "XML Validator",
        )
    } catch (e: Exception) {
      xmlValid = false
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Invalid XML document",
          explanation = SensitiveDataRedactor.redact(e.message ?: "Unable to parse XML.", knownSecrets),
          suggestedResolution = "Inspect XML formatting in ${file.path}.",
          filePath = file.path,
          lineNumber = 1,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "XML Validator",
        )
    }

    if (xmlValid && file.name.equals("AndroidManifest.xml", ignoreCase = true) && project.type == ProjectType.ANDROID_APP) {
      if (!hasApplicationTag) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.CONFIGURATION,
            title = "AndroidManifest missing <application>",
            explanation = "AndroidManifest.xml does not contain an <application> element.",
            suggestedResolution = "Declare <application> inside <manifest> in ${file.path}.",
            filePath = file.path,
            lineNumber = 1,
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Manifest Inspector",
          )
      }
      if (!hasLauncherAction) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.WARNING,
            category = DiagnosticCategory.CONFIGURATION,
            title = "AndroidManifest missing MAIN launcher intent",
            explanation = "No <action android:name=\"android.intent.action.MAIN\" /> found; generated APK may have no launcher icon.",
            suggestedResolution = "Add a MAIN/LAUNCHER intent-filter to your main <activity>.",
            filePath = file.path,
            lineNumber = 1,
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Manifest Inspector",
          )
      }
    }

    if (xmlValid && definedStrings.isNotEmpty() && !file.path.contains("res/values")) {
      val strRefRegex = Regex("""@string/([A-Za-z0-9_]+)""")
      lines.forEachIndexed { idx, line ->
        strRefRegex.findAll(line).forEach { m ->
          val refName = m.groupValues[1]
          if (refName !in definedStrings) {
            out +=
              createIssue(
                severity = DiagnosticSeverity.WARNING,
                category = DiagnosticCategory.BROKEN_ASSET,
                title = "Unresolved @string/$refName reference",
                explanation = "@string/$refName is referenced in ${file.path}:${idx + 1} but was not found in res/values/strings.xml.",
                suggestedResolution = "Add <string name=\"$refName\">...</string> to res/values/strings.xml.",
                filePath = file.path,
                lineNumber = idx + 1,
                codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
                isFromUnsavedBuffer = file.isUnsaved,
                sourceLabel = "Android Resource Inspector",
              )
          }
        }
      }
    }
  }

  private fun validateHtmlFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    projectRoot: File,
    allKnownFilePaths: Set<String>,
    effectiveByPath: Map<String, EffectiveWorkspaceFile>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val html = file.content
    val baseDir = file.path.substringBeforeLast('/', missingDelimiterValue = "")

    // Broken local <script src>, <link href>, <img src>, <source src>, <video src>, <audio src>
    val refPatterns =
      listOf(
        Regex("""<script[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE) to "Referenced script",
        Regex("""<link[^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE) to "Referenced stylesheet/asset",
        Regex("""<(?:img|video|audio|source)[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE) to "Referenced media asset",
      )
    refPatterns.forEach { (regex, label) ->
      for (match in regex.findAll(html)) {
        val rawRef = match.groupValues[1].trim()
        if (rawRef.isEmpty() || isExternalOrDataUri(rawRef)) continue
        val resolved = resolveRelativePath(baseDir, rawRef)
        val exists =
          resolved in allKnownFilePaths ||
            resolved in effectiveByPath ||
            File(projectRoot, resolved).isFile
        if (!exists) {
          val lineNum = lineNumberAt(html, match.range.first)
          val severity =
            if (label == "Referenced script") DiagnosticSeverity.ERROR else DiagnosticSeverity.WARNING
          val category =
            if (label == "Referenced script") DiagnosticCategory.BROKEN_IMPORT else DiagnosticCategory.BROKEN_ASSET
          out +=
            createIssue(
              severity = severity,
              category = category,
              title = "$label not found: $rawRef",
              explanation = "$label \"$rawRef\" resolves to \"$resolved\", which does not exist in the workspace.",
              suggestedResolution = "Create \"$resolved\" or update the path in ${file.path} line $lineNum.",
              filePath = file.path,
              lineNumber = lineNum,
              codeSnippet = snippetAround(lines, lineNum, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "HTML Reference Checker",
            )
        }
      }
    }

    // Inline script JS checks
    val inlineScriptRegex =
      Regex("""<script(?:(?![^>]*\bsrc=)[^>]*)>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
    for (match in inlineScriptRegex.findAll(html)) {
      val body = match.groupValues[1]
      if (body.isBlank()) continue
      val baseLine = lineNumberAt(html, match.groups[1]!!.range.first)
      val runtimeDiags = mutableListOf<com.example.domain.model.RuntimeDiagnostic>()
      WorkspaceJsSyntaxValidator.validateJavaScriptSyntax(file.path, body, runtimeDiags, lineOffset = baseLine - 1)
      runtimeDiags.forEach { diag ->
        val ln = diag.lineNumber ?: baseLine
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.SYNTAX,
            title = "Inline <script> JavaScript syntax error",
            explanation = SensitiveDataRedactor.redact(diag.message, knownSecrets),
            suggestedResolution = "Fix syntax in inline <script> inside ${file.path} at line $ln.",
            filePath = file.path,
            lineNumber = ln,
            codeSnippet = snippetAround(lines, ln, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "JS Syntax Analyzer",
          )
      }
    }

    // Check unclosed <script> or <style> tags
    checkBalancedHtmlTag(html, "script", file, lines, knownSecrets, out)
    checkBalancedHtmlTag(html, "style", file, lines, knownSecrets, out)
  }

  private fun checkBalancedHtmlTag(
    html: String,
    tag: String,
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val openRegex = Regex("""<$tag\b[^>]*>""", RegexOption.IGNORE_CASE)
    val closeRegex = Regex("""</$tag\s*>""", RegexOption.IGNORE_CASE)
    val opens = openRegex.findAll(html).toList()
    val closes = closeRegex.findAll(html).toList()
    if (opens.size > closes.size) {
      val lastOpenLine = lineNumberAt(html, opens.last().range.first)
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed <$tag> tag in HTML",
          explanation = "Found ${opens.size} <$tag> opening tag(s) but only ${closes.size} </$tag> closing tag(s).",
          suggestedResolution = "Add a matching </$tag> closing tag in ${file.path}.",
          filePath = file.path,
          lineNumber = lastOpenLine,
          codeSnippet = snippetAround(lines, lastOpenLine, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "HTML Validator",
        )
    }
  }

  private fun validateJsOrTsFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    isTypeScript: Boolean,
    allKnownFilePaths: Set<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    // 1. Reuse WorkspaceJsSyntaxValidator for bracket/quote/comment balance & empty assignments
    val runtimeDiags = mutableListOf<com.example.domain.model.RuntimeDiagnostic>()
    WorkspaceJsSyntaxValidator.validateJavaScriptSyntax(file.path, file.content, runtimeDiags)
    runtimeDiags.forEach { diag ->
      val ln = diag.lineNumber ?: 1
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = if (isTypeScript) "TypeScript / JSX syntax error" else "JavaScript syntax error",
          explanation = SensitiveDataRedactor.redact(diag.message, knownSecrets),
          suggestedResolution = "Inspect brackets, quotes, or statements around ${file.path}:$ln.",
          filePath = file.path,
          lineNumber = ln,
          codeSnippet = snippetAround(lines, ln, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = if (isTypeScript) "TS/JSX Analyzer" else "JS Analyzer",
        )
    }

    // 2. Broken relative ES imports / require()
    val baseDir = file.path.substringBeforeLast('/', missingDelimiterValue = "")
    val importFromRegex = Regex("""^\s*import\s+.*?\s+from\s+["']([^"']+)["']""")
    val sideEffectImportRegex = Regex("""^\s*import\s+["']([^"']+)["']""")
    val requireRegex = Regex("""require\(\s*["']([^"']+)["']\s*\)""")

    val jsTsCandidateSuffixes = listOf("", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs", ".json", ".css", "/index.ts", "/index.tsx", "/index.js")
    lines.forEachIndexed { idx, rawLine ->
      val trimmed = rawLine.trim()
      if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) return@forEachIndexed

      val targets = mutableListOf<String>()
      importFromRegex.find(rawLine)?.let { targets += it.groupValues[1] }
      if (targets.isEmpty()) {
        sideEffectImportRegex.find(rawLine)?.let { targets += it.groupValues[1] }
      }
      requireRegex.findAll(rawLine).forEach { targets += it.groupValues[1] }

      targets.forEach { target ->
        if (target.startsWith("./") || target.startsWith("../")) {
          val resolvedBase = resolveRelativePath(baseDir, target)
          val found = jsTsCandidateSuffixes.any { suffix -> "$resolvedBase$suffix" in allKnownFilePaths }
          if (!found) {
            out +=
              createIssue(
                severity = DiagnosticSeverity.ERROR,
                category = DiagnosticCategory.BROKEN_IMPORT,
                title = "Broken relative import \"$target\"",
                explanation = "Module \"$target\" imported in ${file.path}:${idx + 1} does not resolve to any workspace file.",
                suggestedResolution = "Create \"$resolvedBase\" or correct the relative import path.",
                filePath = file.path,
                lineNumber = idx + 1,
                codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
                isFromUnsavedBuffer = file.isUnsaved,
                sourceLabel = "Module Resolver",
              )
          }
        }
      }
    }
  }

  private fun validateCssFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val src = file.content
    var i = 0
    var line = 1
    var inComment = false
    var commentStart = 1
    var quote: Char? = null
    var quoteLine = 1
    var braceDepth = 0
    var lastOpenBraceLine = 1

    while (i < src.length) {
      val c = src[i]
      val next = src.getOrNull(i + 1) ?: '\u0000'
      if (c == '\n') {
        if (quote != null) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.SYNTAX,
              title = "Unterminated CSS string literal",
              explanation = "String opened with $quote on line $quoteLine was not closed before newline.",
              suggestedResolution = "Close the string quote on line $quoteLine in ${file.path}.",
              filePath = file.path,
              lineNumber = quoteLine,
              codeSnippet = snippetAround(lines, quoteLine, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "CSS Validator",
            )
          return
        }
        line++
        i++
        continue
      }
      if (inComment) {
        if (c == '*' && next == '/') {
          inComment = false
          i += 2
        } else {
          i++
        }
        continue
      }
      if (quote != null) {
        if (c == '\\') {
          i += 2
          continue
        }
        if (c == quote) quote = null
        i++
        continue
      }
      when {
        c == '/' && next == '*' -> {
          inComment = true
          commentStart = line
          i += 2
        }
        c == '"' || c == '\'' -> {
          quote = c
          quoteLine = line
          i++
        }
        c == '{' -> {
          braceDepth++
          lastOpenBraceLine = line
          i++
        }
        c == '}' -> {
          braceDepth--
          if (braceDepth < 0) {
            out +=
              createIssue(
                severity = DiagnosticSeverity.ERROR,
                category = DiagnosticCategory.SYNTAX,
                title = "Unexpected '}' in CSS",
                explanation = "Extra closing brace '}' found on line $line in ${file.path}.",
                suggestedResolution = "Remove the stray '}' or add the missing selector opening '{'.",
                filePath = file.path,
                lineNumber = line,
                codeSnippet = snippetAround(lines, line, knownSecrets),
                isFromUnsavedBuffer = file.isUnsaved,
                sourceLabel = "CSS Validator",
              )
            return
          }
          i++
        }
        else -> i++
      }
    }

    if (inComment) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed CSS block comment",
          explanation = "Block comment opened on line $commentStart was never closed with '*/'.",
          suggestedResolution = "Add closing '*/' in ${file.path}.",
          filePath = file.path,
          lineNumber = commentStart,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "CSS Validator",
        )
    } else if (braceDepth > 0) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed CSS rule block '{'",
          explanation = "CSS rule opened on line $lastOpenBraceLine is missing a closing '}'.",
          suggestedResolution = "Add the missing '}' in ${file.path}.",
          filePath = file.path,
          lineNumber = lastOpenBraceLine,
          codeSnippet = snippetAround(lines, lastOpenBraceLine, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "CSS Validator",
        )
    }
  }

  private fun validateJvmSourceFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    project: Project,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    // Skip gradle scripts from package check, still check delimiters cleanly
    val isGradle = file.extension == "kts"
    if (!isGradle && project.type == ProjectType.ANDROID_APP) {
      val packageLineIdx = lines.indexOfFirst { it.trimStart().startsWith("package ") }
      if (packageLineIdx < 0 && file.content.isNotBlank()) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.WARNING,
            category = DiagnosticCategory.CONFIGURATION,
            title = "Missing package declaration",
            explanation = "${file.path} has no package declaration.",
            suggestedResolution = "Add a matching `package ...` header at the top of ${file.path}.",
            filePath = file.path,
            lineNumber = 1,
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Kotlin/Java Analyzer",
          )
      }
    }

    checkCStyleDelimitersAndComments(
      file = file,
      lines = lines,
      allowTripleQuotes = file.extension in setOf("kt", "kts"),
      knownSecrets = knownSecrets,
      sourceLabel = "Kotlin/Java Analyzer",
      out = out,
    )
  }

  private fun validatePythonFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    allKnownFilePaths: Set<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    // 1. Check bracket balance & strings & trailing colons on compound headers
    val stack = ArrayDeque<Pair<Char, Int>>()
    var mixedTabs = false
    var mixedSpaces = false
    var inTripleQuote: String? = null
    var tripleStartLine = 1

    val headerMissingColonRegex =
      Regex("""^(def\s+[A-Za-z_][A-Za-z0-9_]*\s*\(.*\)|class\s+[A-Za-z_][A-Za-z0-9_]*(\s*\(.*\))?|if\s+.+|elif\s+.+|else|for\s+.+\s+in\s+.+|while\s+.+|try|except.*|finally|with\s+.+)$""")

    lines.forEachIndexed { idx, rawLine ->
      val lineNum = idx + 1
      val indent = rawLine.takeWhile { it == ' ' || it == '\t' }
      if ('\t' in indent) mixedTabs = true
      if (' ' in indent) mixedSpaces = true

      var i = 0
      var quote: Char? = null
      var quoteLine = lineNum
      while (i < rawLine.length) {
        val c = rawLine[i]
        val next2 = rawLine.substring(i, (i + 3).coerceAtMost(rawLine.length))
        if (inTripleQuote != null) {
          if (next2 == inTripleQuote) {
            inTripleQuote = null
            i += 3
          } else {
            i++
          }
          continue
        }
        if (quote != null) {
          if (c == '\\') {
            i += 2
            continue
          }
          if (c == quote) quote = null
          i++
          continue
        }
        if (c == '#') break
        if (next2 == "\"\"\"" || next2 == "'''") {
          inTripleQuote = next2
          tripleStartLine = lineNum
          i += 3
          continue
        }
        if (c == '\'' || c == '"') {
          quote = c
          quoteLine = lineNum
          i++
          continue
        }
        when (c) {
          '(', '[', '{' -> stack.addLast(c to lineNum)
          ')', ']', '}' -> {
            val expected = when (c) { ')' -> '('; ']' -> '['; else -> '{' }
            if (stack.isEmpty() || stack.last().first != expected) {
              out +=
                createIssue(
                  severity = DiagnosticSeverity.ERROR,
                  category = DiagnosticCategory.SYNTAX,
                  title = "Python unmatched delimiter '$c'",
                  explanation = "Unexpected closing '$c' in ${file.path}:$lineNum.",
                  suggestedResolution = "Fix bracket nesting around line $lineNum.",
                  filePath = file.path,
                  lineNumber = lineNum,
                  codeSnippet = snippetAround(lines, lineNum, knownSecrets),
                  isFromUnsavedBuffer = file.isUnsaved,
                  sourceLabel = "Python Analyzer",
                )
              return
            }
            stack.removeLast()
          }
        }
        i++
      }

      if (quote != null) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.SYNTAX,
            title = "Unterminated Python string literal",
            explanation = "String opened with $quote on line $quoteLine is unclosed.",
            suggestedResolution = "Add closing quote $quote in ${file.path}:$quoteLine.",
            filePath = file.path,
            lineNumber = quoteLine,
            codeSnippet = snippetAround(lines, quoteLine, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Python Analyzer",
          )
        return
      }

      // If no unclosed multi-line bracket/triple-quote, check single-line header colon
      if (inTripleQuote == null && stack.isEmpty()) {
        val codeOnly = stripTrailingHashCommentOutsideQuotes(rawLine).trim()
        if (codeOnly.isNotEmpty() && !codeOnly.endsWith(":") && !codeOnly.endsWith("\\") &&
          headerMissingColonRegex.matches(codeOnly)
        ) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.SYNTAX,
              title = "Python block header missing trailing ':'",
              explanation = "`$codeOnly` appears to start a Python block without a trailing colon ':'.",
              suggestedResolution = "Append ':' at the end of line $lineNum in ${file.path}.",
              filePath = file.path,
              lineNumber = lineNum,
              codeSnippet = snippetAround(lines, lineNum, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "Python Analyzer",
            )
        }
      }
    }

    if (inTripleQuote != null) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unterminated Python multi-line string",
          explanation = "Triple-quoted string opened on line $tripleStartLine is not closed.",
          suggestedResolution = "Close with $inTripleQuote in ${file.path}.",
          filePath = file.path,
          lineNumber = tripleStartLine,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "Python Analyzer",
        )
    } else if (stack.isNotEmpty()) {
      val (ch, ln) = stack.last()
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed Python delimiter '$ch'",
          explanation = "Opening '$ch' on line $ln in ${file.path} has no matching closing bracket.",
          suggestedResolution = "Close '$ch' in ${file.path}.",
          filePath = file.path,
          lineNumber = ln,
          codeSnippet = snippetAround(lines, ln, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "Python Analyzer",
        )
    }

    if (mixedTabs && mixedSpaces) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.WARNING,
          category = DiagnosticCategory.SYNTAX,
          title = "Mixed tabs and spaces in Python indentation",
          explanation = "${file.path} mixes tabs and spaces for indentation, which raises TabError in Python 3.",
          suggestedResolution = "Standardize indentation to 4 spaces across ${file.path}.",
          filePath = file.path,
          lineNumber = 1,
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = "Python Analyzer",
        )
    }

    // Check relative Python imports (`from .foo import bar`)
    val baseDir = file.path.substringBeforeLast('/', missingDelimiterValue = "")
    val relImportRegex = Regex("""^\s*from\s+(\.+)([A-Za-z0-9_.]*)\s+import\s+""")
    lines.forEachIndexed { idx, line ->
      val m = relImportRegex.find(line) ?: return@forEachIndexed
      val dots = m.groupValues[1].length
      val mod = m.groupValues[2].replace('.', '/')
      var dir = baseDir
      repeat(dots - 1) {
        dir = dir.substringBeforeLast('/', missingDelimiterValue = "")
      }
      if (mod.isNotEmpty()) {
        val candidatePy = if (dir.isEmpty()) "$mod.py" else "$dir/$mod.py"
        val candidatePkg = if (dir.isEmpty()) "$mod/__init__.py" else "$dir/$mod/__init__.py"
        if (candidatePy !in allKnownFilePaths && candidatePkg !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.BROKEN_IMPORT,
              title = "Broken relative Python import",
              explanation = "Relative import in ${file.path}:${idx + 1} cannot find $candidatePy or $candidatePkg.",
              suggestedResolution = "Create the target Python module or fix the relative import path.",
              filePath = file.path,
              lineNumber = idx + 1,
              codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "Python Analyzer",
            )
        }
      }
    }
  }

  private fun validateCppFile(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    allKnownFilePaths: Set<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    checkCStyleDelimitersAndComments(
      file = file,
      lines = lines,
      allowTripleQuotes = false,
      knownSecrets = knownSecrets,
      sourceLabel = "C/C++ Analyzer",
      out = out,
    )

    val baseDir = file.path.substringBeforeLast('/', missingDelimiterValue = "")
    val includeRegex = Regex("""^\s*#\s*include\s*"([^"]+)"""")
    lines.forEachIndexed { idx, line ->
      val match = includeRegex.find(line) ?: return@forEachIndexed
      val header = match.groupValues[1].trim()
      val relResolved = resolveRelativePath(baseDir, header)
      val candidates = listOf(relResolved, header, "include/$header", "src/$header")
      if (candidates.none { it in allKnownFilePaths }) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.ERROR,
            category = DiagnosticCategory.BROKEN_IMPORT,
            title = "Missing local #include \"$header\"",
            explanation = "Header \"$header\" included at ${file.path}:${idx + 1} was not found in project or include/ directories.",
            suggestedResolution = "Create \"$header\" or verify include path in CMakeLists.txt.",
            filePath = file.path,
            lineNumber = idx + 1,
            codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "C/C++ Analyzer",
          )
      }
    }
  }

  private fun validateCMakeLists(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    allKnownFilePaths: Set<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val srcRegex = Regex("""\b([A-Za-z0-9_.\-/]+\.(?:cpp|cc|cxx|c))\b""")
    lines.forEachIndexed { idx, rawLine ->
      val line = rawLine.substringBefore('#')
      srcRegex.findAll(line).forEach { m ->
        val ref = m.groupValues[1].trimStart('/')
        if (ref !in allKnownFilePaths) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.MISSING_FILE,
              title = "CMake references missing source file $ref",
              explanation = "CMakeLists.txt:${idx + 1} references \"$ref\", which does not exist in the workspace.",
              suggestedResolution = "Create \"$ref\" or update CMakeLists.txt.",
              filePath = file.path,
              lineNumber = idx + 1,
              codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = "CMake Inspector",
            )
        }
      }
    }
  }

  private fun validateGodotManifest(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    allKnownFilePaths: Set<String>,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val sceneRegex = Regex("""run/main_scene\s*=\s*"res://([^"]+)"""")
    lines.forEachIndexed { idx, line ->
      val m = sceneRegex.find(line) ?: return@forEachIndexed
      val scenePath = m.groupValues[1].trimStart('/')
      if (scenePath !in allKnownFilePaths) {
        out +=
          createIssue(
            severity = DiagnosticSeverity.WARNING,
            category = DiagnosticCategory.MISSING_FILE,
            title = "Godot main_scene missing: $scenePath",
            explanation = "project.godot points run/main_scene to res://$scenePath, which does not exist in workspace.",
            suggestedResolution = "Create $scenePath or update run/main_scene in project.godot.",
            filePath = file.path,
            lineNumber = idx + 1,
            codeSnippet = snippetAround(lines, idx + 1, knownSecrets),
            isFromUnsavedBuffer = file.isUnsaved,
            sourceLabel = "Godot Inspector",
          )
      }
    }
  }

  private fun checkCStyleDelimitersAndComments(
    file: EffectiveWorkspaceFile,
    lines: List<String>,
    allowTripleQuotes: Boolean,
    knownSecrets: Collection<String>,
    sourceLabel: String,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    val src = file.content
    if (src.isBlank()) return
    data class Bracket(val ch: Char, val line: Int)
    val stack = ArrayDeque<Bracket>()

    var i = 0
    var line = 1
    var inLineComment = false
    var inBlockComment = false
    var blockCommentStart = 1
    var quote: Char? = null
    var quoteStart = 1
    var inRawString = false

    while (i < src.length) {
      val c = src[i]
      val next = src.getOrNull(i + 1) ?: '\u0000'

      if (c == '\n') {
        if (quote != null && !inRawString) {
          out +=
            createIssue(
              severity = DiagnosticSeverity.ERROR,
              category = DiagnosticCategory.SYNTAX,
              title = "Unterminated string literal",
              explanation = "String opened on line $quoteStart was not closed before end of line.",
              suggestedResolution = "Close string literal on line $quoteStart in ${file.path}.",
              filePath = file.path,
              lineNumber = quoteStart,
              codeSnippet = snippetAround(lines, quoteStart, knownSecrets),
              isFromUnsavedBuffer = file.isUnsaved,
              sourceLabel = sourceLabel,
            )
          return
        }
        inLineComment = false
        line++
        i++
        continue
      }

      if (inLineComment) {
        i++
        continue
      }
      if (inBlockComment) {
        if (c == '*' && next == '/') {
          inBlockComment = false
          i += 2
        } else {
          i++
        }
        continue
      }
      if (inRawString) {
        if (c == '"' && next == '"' && src.getOrNull(i + 2) == '"') {
          inRawString = false
          i += 3
        } else {
          i++
        }
        continue
      }
      if (quote != null) {
        if (c == '\\') {
          i += if (next != '\u0000') 2 else 1
          continue
        }
        if (c == quote) quote = null
        i++
        continue
      }

      when {
        c == '/' && next == '/' -> {
          inLineComment = true
          i += 2
        }
        c == '/' && next == '*' -> {
          inBlockComment = true
          blockCommentStart = line
          i += 2
        }
        allowTripleQuotes && c == '"' && next == '"' && src.getOrNull(i + 2) == '"' -> {
          inRawString = true
          quoteStart = line
          i += 3
        }
        c == '"' || c == '\'' -> {
          quote = c
          quoteStart = line
          i++
        }
        c == '(' || c == '{' || c == '[' -> {
          stack.addLast(Bracket(c, line))
          i++
        }
        c == ')' || c == '}' || c == ']' -> {
          val expected = when (c) { ')' -> '('; '}' -> '{'; else -> '[' }
          if (stack.isEmpty() || stack.last().ch != expected) {
            val detail =
              if (stack.isEmpty()) "unexpected '$c' with no matching opening delimiter."
              else "mismatched '$c' (expected closing for '${stack.last().ch}' opened on line ${stack.last().line})."
            out +=
              createIssue(
                severity = DiagnosticSeverity.ERROR,
                category = DiagnosticCategory.SYNTAX,
                title = "Syntax delimiter mismatch",
                explanation = "Found $detail",
                suggestedResolution = "Check brackets/braces in ${file.path} near line $line.",
                filePath = file.path,
                lineNumber = line,
                codeSnippet = snippetAround(lines, line, knownSecrets),
                isFromUnsavedBuffer = file.isUnsaved,
                sourceLabel = sourceLabel,
              )
            return
          }
          stack.removeLast()
          i++
        }
        else -> i++
      }
    }

    if (inBlockComment) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed block comment '/*'",
          explanation = "Block comment opened on line $blockCommentStart in ${file.path} was never closed.",
          suggestedResolution = "Add closing '*/' in ${file.path}.",
          filePath = file.path,
          lineNumber = blockCommentStart,
          codeSnippet = snippetAround(lines, blockCommentStart, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = sourceLabel,
        )
    } else if (inRawString || quote != null) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unterminated string literal",
          explanation = "String opened on line $quoteStart in ${file.path} is unclosed.",
          suggestedResolution = "Close string literal in ${file.path}:$quoteStart.",
          filePath = file.path,
          lineNumber = quoteStart,
          codeSnippet = snippetAround(lines, quoteStart, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = sourceLabel,
        )
    } else if (stack.isNotEmpty()) {
      val unclosed = stack.last()
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.SYNTAX,
          title = "Unclosed '${unclosed.ch}' delimiter",
          explanation = "Opening '${unclosed.ch}' at ${file.path}:${unclosed.line} has no matching closing delimiter.",
          suggestedResolution = "Add missing closing delimiter in ${file.path}.",
          filePath = file.path,
          lineNumber = unclosed.line,
          codeSnippet = snippetAround(lines, unclosed.line, knownSecrets),
          isFromUnsavedBuffer = file.isUnsaved,
          sourceLabel = sourceLabel,
        )
    }
  }

  private fun ingestRuntimeDiagnostics(
    previewSession: PreviewSessionSnapshot,
    knownSecrets: Collection<String>,
    out: MutableList<ProjectDiagnosticIssue>,
  ) {
    if (previewSession.state == PreviewLifecycleState.FAILED &&
      previewSession.statusMessage.isNotBlank() &&
      previewSession.diagnostics.isEmpty()
    ) {
      out +=
        createIssue(
          severity = DiagnosticSeverity.ERROR,
          category = DiagnosticCategory.RUNTIME_ERROR,
          title = "Runtime preview failed",
          explanation = SensitiveDataRedactor.redact(previewSession.statusMessage, knownSecrets),
          suggestedResolution = "Open the Preview tab to inspect runtime status or adjust runtime settings.",
          filePath = previewSession.entryPath,
          lineNumber = 1.takeIf { !previewSession.entryPath.isNullOrBlank() },
          sourceLabel = "Runtime Preview",
        )
    }

    previewSession.diagnostics.forEach { rt ->
      val sev =
        when (rt.severity) {
          RuntimeDiagnosticSeverity.ERROR -> DiagnosticSeverity.ERROR
          RuntimeDiagnosticSeverity.WARNING -> DiagnosticSeverity.WARNING
          RuntimeDiagnosticSeverity.INFO -> DiagnosticSeverity.INFO
        }
      val cat =
        when (rt.category) {
          RuntimeDiagnosticCategory.STARTUP_ERROR,
          RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
          RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
          RuntimeDiagnosticCategory.PORT_CONFLICT,
          RuntimeDiagnosticCategory.RUNTIME_CRASH -> DiagnosticCategory.RUNTIME_ERROR
          RuntimeDiagnosticCategory.BUILD_ERROR -> DiagnosticCategory.BUILD_FAILURE
          RuntimeDiagnosticCategory.MISSING_DEPENDENCY -> DiagnosticCategory.MISSING_DEPENDENCY
          RuntimeDiagnosticCategory.MISSING_ENTRY_POINT -> DiagnosticCategory.MISSING_FILE
          RuntimeDiagnosticCategory.SECURITY_VIOLATION -> DiagnosticCategory.SECURITY
          RuntimeDiagnosticCategory.WARNING,
          RuntimeDiagnosticCategory.INFO -> DiagnosticCategory.RELIABILITY
        }
      val suggestion =
        when (rt.category) {
          RuntimeDiagnosticCategory.PORT_CONFLICT -> "Reset port to Auto in Preview runtime config or free the occupied port."
          RuntimeDiagnosticCategory.JAVASCRIPT_ERROR -> "Open the reported file/line and resolve the runtime JS exception."
          RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR -> "Check asset paths and ensure preview server files are saved."
          else -> "Inspect the Runtime Preview console and fix the offending file."
        }
      out +=
        createIssue(
          severity = sev,
          category = cat,
          title = rt.category.label,
          explanation = SensitiveDataRedactor.redact(rt.message, knownSecrets),
          suggestedResolution = suggestion,
          filePath = rt.filePath,
          lineNumber = rt.lineNumber,
          sourceLabel = "Runtime Preview",
        )
    }
  }

  private fun deduplicateAndSort(issues: List<ProjectDiagnosticIssue>): List<ProjectDiagnosticIssue> {
    val seen = LinkedHashMap<String, ProjectDiagnosticIssue>()
    for (issue in issues) {
      val key = "${issue.fingerprint}|${issue.filePath.orEmpty()}|${issue.lineNumber ?: 0}|${issue.sourceLabel}"
      if (key !in seen) {
        seen[key] = issue
      }
    }
    return seen.values.sortedWith(
      compareBy<ProjectDiagnosticIssue> { it.severity.rank }
        .thenBy { it.filePath ?: "zzz" }
        .thenBy { it.lineNumber ?: Int.MAX_VALUE }
        .thenBy { it.title }
    )
  }

  private fun createIssue(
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
  ): ProjectDiagnosticIssue =
    BuildDiagnosticsLogParser.createIssue(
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

  private fun snippetAround(
    lines: List<String>,
    lineNumber: Int,
    knownSecrets: Collection<String>,
    radius: Int = 2,
  ): String? {
    if (lines.isEmpty()) return null
    val start = (lineNumber - 1 - radius).coerceAtLeast(0)
    val end = (lineNumber - 1 + radius).coerceAtMost(lines.lastIndex)
    val raw =
      (start..end).joinToString("\n") { idx ->
        val marker = if (idx + 1 == lineNumber) ">" else " "
        "$marker ${idx + 1}: ${lines[idx]}"
      }
    return SensitiveDataRedactor.redact(raw, knownSecrets)
  }

  private fun isExternalOrDataUri(ref: String): Boolean =
    ref.startsWith("http://", ignoreCase = true) ||
      ref.startsWith("https://", ignoreCase = true) ||
      ref.startsWith("//") ||
      ref.startsWith("data:", ignoreCase = true) ||
      ref.startsWith("blob:", ignoreCase = true) ||
      ref.startsWith("#") ||
      ref.startsWith("mailto:", ignoreCase = true)

  private fun resolveRelativePath(baseDir: String, rawRef: String): String {
    val cleaned = rawRef.substringBefore('?').substringBefore('#').trim()
    val rawParts =
      if (cleaned.startsWith("/")) cleaned.removePrefix("/").split('/')
      else (if (baseDir.isEmpty()) cleaned else "$baseDir/$cleaned").split('/')
    val stack = ArrayDeque<String>()
    for (part in rawParts) {
      when (part) {
        "", "." -> Unit
        ".." -> if (stack.isNotEmpty()) stack.removeLast()
        else -> stack.addLast(part)
      }
    }
    return stack.joinToString("/")
  }

  private fun lineNumberAt(text: String, offset: Int): Int {
    val safeOffset = offset.coerceIn(0, text.length)
    var line = 1
    for (i in 0 until safeOffset) {
      if (text[i] == '\n') line++
    }
    return line
  }

  private fun findJsonLineFallback(lines: List<String>): Int {
    val lastContent = lines.indexOfLast { it.trim().isNotEmpty() }
    return if (lastContent >= 0) lastContent + 1 else 1
  }

  private fun stripTrailingHashCommentOutsideQuotes(line: String): String {
    var quote: Char? = null
    var i = 0
    while (i < line.length) {
      val c = line[i]
      if (quote != null) {
        if (c == '\\') {
          i += 2
          continue
        }
        if (c == quote) quote = null
      } else {
        if (c == '\'' || c == '"') quote = c
        else if (c == '#') return line.substring(0, i)
      }
      i++
    }
    return line
  }
}

object DiagnosticComparisonCalculator {
  fun compare(
    previous: DiagnosticRunRecord?,
    current: DiagnosticRunRecord,
  ): DiagnosticRunComparison? {
    if (previous == null || previous.id == current.id) return null
    val prevMap = previous.issues.associateBy { it.fingerprint }
    val currMap = current.issues.associateBy { it.fingerprint }
    val resolved = previous.issues.filter { it.fingerprint !in currMap }
    val introduced = current.issues.filter { it.fingerprint !in prevMap }
    val remaining = current.issues.filter { it.fingerprint in prevMap }
    return DiagnosticRunComparison(
      previousRunId = previous.id,
      previousTimestampEpochMs = previous.timestampEpochMs,
      currentRunId = current.id,
      newlyResolved = resolved,
      newlyIntroduced = introduced,
      remaining = remaining,
    )
  }
}
