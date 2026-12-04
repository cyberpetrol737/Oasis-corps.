package com.example.data.diagnostics

import com.example.data.runtime.LocalWebPreviewServer
import com.example.domain.model.DetectedTestFramework
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.Project
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectTestCaseResult
import com.example.domain.model.ProjectTestSuiteReport
import com.example.domain.model.ProjectType
import com.example.domain.model.TestOutcome
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Automated project test detection & execution engine for Oasis Corp.
 * - Auto-detects project test frameworks and test files without altering dependencies.
 * - Executes genuine in-app validation suites and live loopback HTTP smoke assertions.
 * - Explicitly reports NOT_EXECUTED (never fabricated PASSED) when external CLIs
 *   (Node/Vitest/Jest/Gradle/Pytest/CTest) are unavailable inside the Android sandbox.
 */
class ProjectTestRunnerService {

  companion object {
    const val TEST_EXECUTION_TIMEOUT_MS = 12_000L
  }

  fun detectTestFrameworks(
    project: Project,
    effectiveFiles: List<EffectiveWorkspaceFile>,
  ): Pair<List<DetectedTestFramework>, List<String>> {
    val byPath = effectiveFiles.associateBy { it.path }
    val testFiles = findTestFiles(effectiveFiles)
    val frameworks = mutableListOf<DetectedTestFramework>()

    // 1. Package.json / JS / TS frameworks
    val pkgText = byPath["package.json"]?.content
    if (pkgText != null) {
      val pkgJson = runCatching { JSONObject(pkgText) }.getOrNull()
      val deps = buildSet {
        pkgJson?.optJSONObject("dependencies")?.keys()?.forEach { add(it) }
        pkgJson?.optJSONObject("devDependencies")?.keys()?.forEach { add(it) }
      }
      val testScript = pkgJson?.optJSONObject("scripts")?.optString("test").orEmpty()

      val hasVitest = "vitest" in deps || byPath.keys.any { it.startsWith("vitest.config.") } || testScript.contains("vitest")
      val hasJest = "jest" in deps || byPath.keys.any { it.startsWith("jest.config.") } || testScript.contains("jest")
      val hasMocha = "mocha" in deps || testScript.contains("mocha")
      val jsTestFiles = testFiles.filter {
        it.endsWith(".js") || it.endsWith(".jsx") || it.endsWith(".ts") || it.endsWith(".tsx") || it.endsWith(".mjs")
      }

      if (hasVitest || hasJest || hasMocha || jsTestFiles.isNotEmpty() || testScript.isNotBlank()) {
        val label =
          when {
            hasVitest -> "Vitest"
            hasJest -> "Jest"
            hasMocha -> "Mocha"
            else -> "Node / JS Test Runner"
          }
        frameworks +=
          DetectedTestFramework(
            id = label.lowercase().replace(' ', '_'),
            name = label,
            kind = "External JS/TS Suite",
            detectedConfigOrFiles = (listOfNotNull("package.json".takeIf { it in byPath }) + jsTestFiles).distinct(),
            canExecuteInSandbox = false,
            toolRequirement = "Requires Node.js + $label CLI outside the on-device Android sandbox.",
          )
      }
    } else if (project.type == ProjectType.JS_TS || project.type == ProjectType.WEB_APP) {
      val jsTests = testFiles.filter { it.endsWith(".js") || it.endsWith(".ts") || it.endsWith(".mjs") }
      if (jsTests.isNotEmpty()) {
        frameworks +=
          DetectedTestFramework(
            id = "node_test",
            name = "JS / TS Unit Tests",
            kind = "External JS/TS Suite",
            detectedConfigOrFiles = jsTests,
            canExecuteInSandbox = false,
            toolRequirement = "Requires Node.js test runner.",
          )
      }
    }

    // 2. Android / Gradle JUnit
    val androidTestFiles = testFiles.filter { it.endsWith(".kt") || it.endsWith(".java") }
    if (project.type == ProjectType.ANDROID_APP || project.framework == ProjectFramework.KOTLIN_COMPOSE) {
      val gradleFiles = listOfNotNull(
        "app/build.gradle.kts".takeIf { it in byPath },
        "app/build.gradle".takeIf { it in byPath },
      )
      if (androidTestFiles.isNotEmpty() || gradleFiles.isNotEmpty()) {
        frameworks +=
          DetectedTestFramework(
            id = "android_junit",
            name = "Android JUnit / Robolectric",
            kind = "Gradle Test Suite",
            detectedConfigOrFiles = (gradleFiles + androidTestFiles).distinct(),
            canExecuteInSandbox = false,
            toolRequirement = "Requires JDK + Gradle testDebugUnitTest runner (or remote worker).",
          )
      }
    }

    // 3. Python Pytest / Unittest
    val pyTests = testFiles.filter { it.endsWith(".py") }
    if (project.type == ProjectType.PYTHON || pyTests.isNotEmpty() || "pytest.ini" in byPath || "pyproject.toml" in byPath) {
      val hasPytest =
        "pytest.ini" in byPath ||
          byPath["requirements.txt"]?.content?.contains("pytest", ignoreCase = true) == true ||
          byPath["pyproject.toml"]?.content?.contains("pytest", ignoreCase = true) == true
      if (pyTests.isNotEmpty() || hasPytest) {
        frameworks +=
          DetectedTestFramework(
            id = if (hasPytest) "pytest" else "python_unittest",
            name = if (hasPytest) "pytest" else "Python unittest",
            kind = "External Python Suite",
            detectedConfigOrFiles = pyTests.ifEmpty { listOfNotNull("pytest.ini".takeIf { it in byPath }, "requirements.txt".takeIf { it in byPath }) },
            canExecuteInSandbox = false,
            toolRequirement = "Requires Python 3 / pytest runtime.",
          )
      }
    }

    // 4. C++ CTest
    val cppCmakeTests =
      byPath["CMakeLists.txt"]?.content?.let { it.contains("enable_testing", ignoreCase = true) || it.contains("add_test", ignoreCase = true) } == true
    val cppTestFiles = testFiles.filter { it.endsWith(".cpp") || it.endsWith(".cc") || it.endsWith(".c") }
    if (cppCmakeTests || cppTestFiles.isNotEmpty()) {
      frameworks +=
        DetectedTestFramework(
          id = "ctest",
          name = "CMake CTest",
          kind = "External C/C++ Suite",
          detectedConfigOrFiles = (listOfNotNull("CMakeLists.txt".takeIf { it in byPath }) + cppTestFiles).distinct(),
          canExecuteInSandbox = false,
          toolRequirement = "Requires CMake + C/C++ compiler toolchain.",
        )
    }

    // 5. Built-in executable Oasis checks (always genuine & runnable on-device)
    frameworks +=
      DetectedTestFramework(
        id = "oasis_integrity",
        name = "Workspace Integrity & Config Assertions",
        kind = "In-App Executable Checks",
        detectedConfigOrFiles = effectiveFiles.take(4).map { it.path },
        canExecuteInSandbox = true,
      )

    if (project.type in setOf(ProjectType.WEB_APP, ProjectType.WEBSITE, ProjectType.GAME) &&
      project.framework != ProjectFramework.GODOT_PROJECT &&
      project.framework != ProjectFramework.BLANK_GAME
    ) {
      val entry = listOf("index.html", "public/index.html", "dist/index.html").firstOrNull { it in byPath }
      frameworks +=
        DetectedTestFramework(
          id = "oasis_web_smoke",
          name = "Loopback HTTP & Asset Smoke Suite",
          kind = "In-App Runtime Smoke",
          detectedConfigOrFiles = listOfNotNull(entry),
          canExecuteInSandbox = entry != null,
          toolRequirement = if (entry == null) "Requires index.html or dist/index.html." else null,
        )
    }

    return frameworks to testFiles
  }

  suspend fun runTests(
    project: Project,
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    effectiveFiles: List<EffectiveWorkspaceFile>,
    staticIssues: List<ProjectDiagnosticIssue>,
    knownSecrets: Collection<String> = emptyList(),
  ): ProjectTestSuiteReport =
    withContext(Dispatchers.IO) {
      val (detectedFrameworks, testFiles) = detectTestFrameworks(project, effectiveFiles)
      val cases = mutableListOf<ProjectTestCaseResult>()
      val now = System.currentTimeMillis()

      withTimeoutOrNull(TEST_EXECUTION_TIMEOUT_MS) {
        currentCoroutineContext().ensureActive()

        // 1. Manifest & Configuration Assertion
        cases += runConfigIntegrityCheck(project, staticIssues, knownSecrets)
        currentCoroutineContext().ensureActive()

        // 2. Syntax & Module/Asset Import Assertion
        cases += runSyntaxAndImportAssertion(staticIssues, knownSecrets)
        currentCoroutineContext().ensureActive()

        // 3. Test File Sanity Checks (for any discovered test files)
        testFiles.forEach { tf ->
          currentCoroutineContext().ensureActive()
          val fileErrors = staticIssues.filter { it.filePath == tf && it.severity == DiagnosticSeverity.ERROR }
          val tStart = System.currentTimeMillis()
          if (fileErrors.isNotEmpty()) {
            val first = fileErrors.first()
            cases +=
              ProjectTestCaseResult(
                id = UUID.randomUUID().toString(),
                suiteName = "Test File Validation",
                testName = "Syntax & imports valid in $tf",
                outcome = TestOutcome.FAILED,
                durationMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L),
                filePath = tf,
                lineNumber = first.lineNumber,
                message = SensitiveDataRedactor.redact(first.title, knownSecrets),
                failureTrace = SensitiveDataRedactor.redact(first.explanation, knownSecrets),
              )
          } else {
            cases +=
              ProjectTestCaseResult(
                id = UUID.randomUUID().toString(),
                suiteName = "Test File Validation",
                testName = "Syntax & imports valid in $tf",
                outcome = TestOutcome.PASSED,
                durationMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L),
                filePath = tf,
                lineNumber = 1,
                message = "Test file parsed without syntax or broken relative import errors.",
              )
          }
        }

        // 4. Web Loopback Runtime Smoke Test (real local HTTP server + GET + asset verification)
        if (project.type in setOf(ProjectType.WEB_APP, ProjectType.WEBSITE, ProjectType.GAME) &&
          project.framework != ProjectFramework.GODOT_PROJECT &&
          project.framework != ProjectFramework.BLANK_GAME
        ) {
          currentCoroutineContext().ensureActive()
          cases +=
            runWebLoopbackSmokeSuite(
              projectId = project.id,
              projectRoot = projectRoot,
              savedFiles = savedFiles,
              unsavedOverrides = unsavedOverrides,
              effectiveFiles = effectiveFiles,
              knownSecrets = knownSecrets,
            )
        }

        // 5. External Test Frameworks — honest NOT_EXECUTED status inside Android sandbox
        detectedFrameworks
          .filter { !it.canExecuteInSandbox }
          .forEach { fw ->
            val targetFile = fw.detectedConfigOrFiles.firstOrNull { f -> f in testFiles } ?: fw.detectedConfigOrFiles.firstOrNull()
            cases +=
              ProjectTestCaseResult(
                id = UUID.randomUUID().toString(),
                suiteName = fw.name,
                testName = "Execute ${fw.name} suite",
                outcome = TestOutcome.NOT_EXECUTED,
                durationMs = 0L,
                filePath = targetFile,
                lineNumber = 1.takeIf { targetFile != null },
                message =
                  if (testFiles.isEmpty()) {
                    "${fw.name} configured, but no local test runner binary is installed in the Android sandbox."
                  } else {
                    "Found ${fw.detectedConfigOrFiles.count { it in testFiles }} test file(s); ${fw.toolRequirement ?: "external CLI runner unavailable in Android sandbox."}"
                  },
                requiredToolHint = fw.toolRequirement,
              )
          }
      }

      val passed = cases.count { it.outcome == TestOutcome.PASSED }
      val failed = cases.count { it.outcome == TestOutcome.FAILED }
      val skipped = cases.count { it.outcome == TestOutcome.SKIPPED }
      val notExecuted = cases.count { it.outcome == TestOutcome.NOT_EXECUTED }
      val hasExecutedChecks = passed + failed > 0

      val limitationNotice =
        detectedFrameworks
          .filter { !it.canExecuteInSandbox }
          .takeIf { it.isNotEmpty() }
          ?.let { ext ->
            "External runners (${ext.joinToString(", ") { it.name }}) cannot spawn host CLIs on Android; external test suites are reported as Not Executed while in-app integrity and loopback smoke checks executed."
          }

      val summary =
        buildString {
          append("$passed passed, $failed failed")
          if (skipped > 0) append(", $skipped skipped")
          if (notExecuted > 0) append(", $notExecuted not executed")
          append(".")
        }

      ProjectTestSuiteReport(
        id = UUID.randomUUID().toString(),
        projectId = project.id,
        executedAtEpochMs = now,
        detectedFrameworks = detectedFrameworks,
        testFiles = testFiles,
        cases = cases,
        passedCount = passed,
        failedCount = failed,
        skippedCount = skipped,
        notExecutedCount = notExecuted,
        summary = summary,
        hasExecutedChecks = hasExecutedChecks,
        limitationNotice = limitationNotice,
      )
    }

  private fun runConfigIntegrityCheck(
    project: Project,
    staticIssues: List<ProjectDiagnosticIssue>,
    knownSecrets: Collection<String>,
  ): ProjectTestCaseResult {
    val start = System.currentTimeMillis()
    val configErrors =
      staticIssues.filter {
        it.severity == DiagnosticSeverity.ERROR &&
          (it.category == DiagnosticCategory.CONFIGURATION || it.category == DiagnosticCategory.MISSING_FILE)
      }
    return if (configErrors.isEmpty()) {
      ProjectTestCaseResult(
        id = UUID.randomUUID().toString(),
        suiteName = "Workspace Integrity",
        testName = "${project.framework.displayName} structure & manifests valid",
        outcome = TestOutcome.PASSED,
        durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        message = "All required entry files and project manifests are present and valid.",
      )
    } else {
      val first = configErrors.first()
      ProjectTestCaseResult(
        id = UUID.randomUUID().toString(),
        suiteName = "Workspace Integrity",
        testName = "${project.framework.displayName} structure & manifests valid",
        outcome = TestOutcome.FAILED,
        durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        filePath = first.filePath,
        lineNumber = first.lineNumber,
        message = "${configErrors.size} structure/configuration error(s): ${SensitiveDataRedactor.redact(first.title, knownSecrets)}",
        failureTrace =
          configErrors.take(4).joinToString("\n") { issue ->
            "${issue.locationLabel}: ${SensitiveDataRedactor.redact(issue.explanation, knownSecrets)}"
          },
      )
    }
  }

  private fun runSyntaxAndImportAssertion(
    staticIssues: List<ProjectDiagnosticIssue>,
    knownSecrets: Collection<String>,
  ): ProjectTestCaseResult {
    val start = System.currentTimeMillis()
    val syntaxAndImportErrors =
      staticIssues.filter {
        it.severity == DiagnosticSeverity.ERROR &&
          (it.category == DiagnosticCategory.SYNTAX ||
            it.category == DiagnosticCategory.BROKEN_IMPORT ||
            it.category == DiagnosticCategory.BROKEN_ASSET)
      }
    return if (syntaxAndImportErrors.isEmpty()) {
      ProjectTestCaseResult(
        id = UUID.randomUUID().toString(),
        suiteName = "Workspace Integrity",
        testName = "Zero syntax errors or broken relative imports",
        outcome = TestOutcome.PASSED,
        durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        message = "All scanned source files pass syntax and local import resolution assertions.",
      )
    } else {
      val first = syntaxAndImportErrors.first()
      ProjectTestCaseResult(
        id = UUID.randomUUID().toString(),
        suiteName = "Workspace Integrity",
        testName = "Zero syntax errors or broken relative imports",
        outcome = TestOutcome.FAILED,
        durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        filePath = first.filePath,
        lineNumber = first.lineNumber,
        message = "${syntaxAndImportErrors.size} syntax/import error(s): ${SensitiveDataRedactor.redact(first.title, knownSecrets)}",
        failureTrace =
          syntaxAndImportErrors.take(5).joinToString("\n") { issue ->
            "${issue.locationLabel}: ${SensitiveDataRedactor.redact(issue.explanation, knownSecrets)}"
          },
      )
    }
  }

  private fun runWebLoopbackSmokeSuite(
    projectId: String,
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    effectiveFiles: List<EffectiveWorkspaceFile>,
    knownSecrets: Collection<String>,
  ): List<ProjectTestCaseResult> {
    val byPath = effectiveFiles.associateBy { it.path }
    val entryPath =
      listOf("dist/index.html", "index.html", "public/index.html").firstOrNull { it in byPath }
        ?: return listOf(
          ProjectTestCaseResult(
            id = UUID.randomUUID().toString(),
            suiteName = "Web Loopback Smoke",
            testName = "Entry HTML HTTP 200 smoke test",
            outcome = TestOutcome.FAILED,
            durationMs = 1L,
            filePath = "index.html",
            lineNumber = 1,
            message = "Missing HTML entry file (index.html or dist/index.html).",
            failureTrace = "Cannot launch loopback HTTP smoke check without an entry HTML file.",
          )
        )

    // Materialize isolated temporary smoke directory combining saved + unsaved overrides cleanly
    val smokeRoot = Files.createTempDirectory("oasis_smoke_${projectId.take(8)}_").toFile()
    val canonicalSmokeRoot = smokeRoot.canonicalFile
    val contentByPath = linkedMapOf<String, ByteArray>()
    savedFiles.filter { !it.isDirectory }.forEach { pf ->
      val textOverride = unsavedOverrides[pf.path] ?: pf.content
      val bytes =
        if (textOverride != null) {
          textOverride.toByteArray(Charsets.UTF_8)
        } else {
          runCatching {
              val f = File(projectRoot, pf.path)
              if (f.isFile) f.readBytes() else ByteArray(0)
            }
            .getOrElse { ByteArray(0) }
        }
      contentByPath[pf.path] = bytes
    }
    unsavedOverrides.forEach { (path, txt) ->
      contentByPath[path] = txt.toByteArray(Charsets.UTF_8)
    }

    contentByPath.forEach { (relPath, bytes) ->
      val normalized = relPath.trimStart('/')
      if (normalized.isNotEmpty() && !normalized.contains("..")) {
        val target = File(canonicalSmokeRoot, normalized).canonicalFile
        if (target.path.startsWith(canonicalSmokeRoot.path + File.separator)) {
          target.parentFile?.mkdirs()
          target.writeBytes(bytes)
        }
      }
    }

    val server =
      LocalWebPreviewServer(
        projectRoot = canonicalSmokeRoot,
        initialEntryPath = entryPath,
        initialSnapshotVersion = "smoke_${System.currentTimeMillis()}",
      )
    val results = mutableListOf<ProjectTestCaseResult>()
    val start = System.currentTimeMillis()

    try {
      val boundPort = server.start().getOrThrow()
      val sessionRootUrl = "http://127.0.0.1:$boundPort/p/${server.sessionToken}"
      val entryUrl = server.currentEntryUrl() ?: "$sessionRootUrl/$entryPath"
      val (statusCode, htmlBody) = fetchHttp(entryUrl)
      if (statusCode != 200 || htmlBody.isBlank()) {
        results +=
          ProjectTestCaseResult(
            id = UUID.randomUUID().toString(),
            suiteName = "Web Loopback Smoke",
            testName = "Entry HTML HTTP 200 smoke test",
            outcome = TestOutcome.FAILED,
            durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            filePath = entryPath,
            lineNumber = 1,
            message = "Loopback server returned HTTP $statusCode for /$entryPath.",
            failureTrace = "GET $entryUrl -> status $statusCode, body length ${htmlBody.length}.",
          )
      } else {
        results +=
          ProjectTestCaseResult(
            id = UUID.randomUUID().toString(),
            suiteName = "Web Loopback Smoke",
            testName = "Entry HTML HTTP 200 smoke test",
            outcome = TestOutcome.PASSED,
            durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            filePath = entryPath,
            lineNumber = 1,
            message = "Served /$entryPath (HTTP 200, ${htmlBody.length} chars) on ephemeral loopback.",
          )

        // Verify local <script src> and <link href> assets respond HTTP 200
        val assetStart = System.currentTimeMillis()
        val entryDir = entryPath.substringBeforeLast('/', missingDelimiterValue = "")
        val refs =
          (Regex("""<script[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(htmlBody) +
            Regex("""<link[^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(htmlBody))
            .map { it.groupValues[1].trim() }
            .filter { ref ->
              ref.isNotEmpty() &&
                !ref.startsWith("http://", ignoreCase = true) &&
                !ref.startsWith("https://", ignoreCase = true) &&
                !ref.startsWith("data:", ignoreCase = true) &&
                !ref.startsWith("#")
            }
            .distinct()
            .take(15)
            .toList()

        val brokenAssets = mutableListOf<String>()
        for (ref in refs) {
          val resolved = resolveRelativeWebPath(entryDir, ref)
          val (code, _) = fetchHttp("$sessionRootUrl/$resolved")
          if (code !in 200..299) {
            brokenAssets += "$ref -> HTTP $code ($resolved)"
          }
        }
        if (brokenAssets.isNotEmpty()) {
          results +=
            ProjectTestCaseResult(
              id = UUID.randomUUID().toString(),
              suiteName = "Web Loopback Smoke",
              testName = "Local script & stylesheet asset HTTP fetch",
              outcome = TestOutcome.FAILED,
              durationMs = (System.currentTimeMillis() - assetStart).coerceAtLeast(1L),
              filePath = entryPath,
              lineNumber = 1,
              message = "${brokenAssets.size} local asset(s) failed HTTP load: ${brokenAssets.first()}",
              failureTrace = SensitiveDataRedactor.redact(brokenAssets.joinToString("\n"), knownSecrets),
            )
        } else {
          results +=
            ProjectTestCaseResult(
              id = UUID.randomUUID().toString(),
              suiteName = "Web Loopback Smoke",
              testName = "Local script & stylesheet asset HTTP fetch",
              outcome = TestOutcome.PASSED,
              durationMs = (System.currentTimeMillis() - assetStart).coerceAtLeast(1L),
              filePath = entryPath,
              lineNumber = 1,
              message = "Verified ${refs.size} referenced local asset(s) return HTTP 200.",
            )
        }
      }
    } catch (e: Exception) {
      results +=
        ProjectTestCaseResult(
          id = UUID.randomUUID().toString(),
          suiteName = "Web Loopback Smoke",
          testName = "Entry HTML HTTP 200 smoke test",
          outcome = TestOutcome.FAILED,
          durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
          filePath = entryPath,
          lineNumber = 1,
          message = "Loopback smoke execution error: ${SensitiveDataRedactor.redact(e.message ?: "unknown", knownSecrets)}",
          failureTrace = SensitiveDataRedactor.redact(e.stackTraceToString().take(400), knownSecrets),
        )
    } finally {
      server.stop()
      runCatching { smokeRoot.deleteRecursively() }
    }
    return results
  }

  private fun fetchHttp(urlString: String): Pair<Int, String> {
    val conn = URL(urlString).openConnection() as HttpURLConnection
    return try {
      conn.connectTimeout = 2_000
      conn.readTimeout = 2_000
      conn.requestMethod = "GET"
      val code = conn.responseCode
      val stream = if (code in 200..299) conn.inputStream else conn.errorStream
      val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
      code to body
    } finally {
      conn.disconnect()
    }
  }

  private fun findTestFiles(files: List<EffectiveWorkspaceFile>): List<String> =
    files
      .map { it.path }
      .filter { path ->
        val name = path.substringAfterLast('/')
        name.contains(".test.", ignoreCase = true) ||
          name.contains(".spec.", ignoreCase = true) ||
          name.endsWith("Test.kt") ||
          name.endsWith("Tests.kt") ||
          name.endsWith("Test.java") ||
          (name.startsWith("test_") && name.endsWith(".py")) ||
          name.endsWith("_test.py") ||
          path.startsWith("tests/") ||
          path.contains("/__tests__/") ||
          path.contains("/src/test/")
      }
      .sorted()

  private fun resolveRelativeWebPath(baseDir: String, rawRef: String): String {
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
}
