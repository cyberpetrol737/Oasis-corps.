package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.diagnostics.BuildDiagnosticsLogParser
import com.example.data.diagnostics.DiagnosticComparisonCalculator
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.ProjectTestRunnerService
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.git.GitHubApiClient
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCheckItem
import com.example.domain.model.BuildCompatibilityLevel
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import com.example.domain.model.TestOutcome
import com.example.ui.state.ProjectWorkspaceViewModel
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt12DiagnosticsEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private lateinit var vault: InMemoryCredentialVault
  private val diagnosticsEngine = ProjectDiagnosticsEngine()
  private val testRunner = ProjectTestRunnerService()
  private val tempDirs = mutableListOf<File>()
  private var httpServer: HttpServer? = null

  @OptIn(ExperimentalCoroutinesApi::class)
  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    projectService = ProjectService(projectRepo, fileService, ProjectArchiveService())
    vault = InMemoryCredentialVault()
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    httpServer?.stop(0)
    httpServer = null
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    tempDirs.forEach { it.deleteRecursively() }
    Dispatchers.resetMain()
  }

  private fun newTempDir(prefix: String): File =
    kotlin.io.path.createTempDirectory(prefix).toFile().also { tempDirs += it }

  @Test
  fun cleanWebProject_producesZeroSpuriousErrorsOrFalsePositives() = runTest {
    val created =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Clean Web",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success).data

    val files = projectRepo.getFilesForProject(created.id)
    val root = fileService.projectDirectory(created.id)

    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = created,
        projectRoot = root,
        savedFiles = files,
        unsavedOverrides = emptyMap(),
        previewSession = PreviewSessionSnapshot(projectId = created.id),
        buildCompatibilityReport = null,
        latestBuildRecord = null,
        activeBuildStatus = ActiveBuildStatus(),
      )

    assertFalse(analysis.timedOut)
    assertTrue(analysis.scannedFileCount >= 2)
    assertEquals(
      "Expected 0 errors on healthy template project, found: ${analysis.issues}",
      0,
      analysis.issues.count { it.severity == DiagnosticSeverity.ERROR },
    )
  }

  @Test
  fun staticDiagnostics_detectsRealSyntaxBrokenImportsAssetsXmlPythonCppAndConflicts() = runTest {
    val created =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Polyglot Buggy",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success).data

    // Introduce real verifiable faults across multiple languages/files
    fileService.writeFile(
      created.id,
      "web/app.js",
      """
      import { missingHelper } from "./nonexistent.js";
      const value = ;
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "web/index.html",
      """
      <!doctype html>
      <html>
      <body>
        <script src="missing_script.js"></script>
        <img src="assets/missing_logo.png" />
      </body>
      </html>
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "config.json",
      """
      {
        "name": "demo",
        "broken": true,
      }
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "app/src/main/res/layout/activity_main.xml",
      """
      <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
        android:text="@string/does_not_exist">
        <TextView android:text="ok"
      </LinearLayout>
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "scripts/helper.py",
      """
      def greet(name)
          return "hi " + name
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "native/engine.cpp",
      """
      #include "missing_header.hpp"
      int main() { return 0; }
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "README.md",
      """
      # App
      <<<<<<< HEAD
      version 1
      =======
      version 2
      >>>>>>> feature
      """.trimIndent(),
    )

    val savedFiles = projectRepo.getFilesForProject(created.id)
    val unsavedMap = mapOf("web/extra_unsaved.js" to "function broken(\n")
    val root = fileService.projectDirectory(created.id)

    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = created,
        projectRoot = root,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedMap,
        previewSession = PreviewSessionSnapshot(projectId = created.id),
        buildCompatibilityReport = null,
        latestBuildRecord = null,
        activeBuildStatus = ActiveBuildStatus(),
      )

    val issues = analysis.issues
    assertTrue(issues.any { it.category == DiagnosticCategory.SYNTAX && it.filePath == "web/app.js" })
    assertTrue(issues.any { it.category == DiagnosticCategory.BROKEN_IMPORT && it.filePath == "web/app.js" })
    assertTrue(issues.any { it.category == DiagnosticCategory.BROKEN_ASSET && it.filePath == "web/index.html" })
    assertTrue(issues.any { it.category == DiagnosticCategory.SYNTAX && it.filePath == "config.json" })
    assertTrue(issues.any { it.category == DiagnosticCategory.SYNTAX && it.filePath == "app/src/main/res/layout/activity_main.xml" })
    assertTrue(issues.any { it.category == DiagnosticCategory.SYNTAX && it.filePath == "scripts/helper.py" })
    assertTrue(issues.any { it.category == DiagnosticCategory.BROKEN_IMPORT && it.filePath == "native/engine.cpp" })
    assertTrue(issues.any { it.filePath == "README.md" && it.title.contains("conflict", ignoreCase = true) })
    assertTrue(issues.any { it.filePath == "web/extra_unsaved.js" && it.isFromUnsavedBuffer })
  }

  @Test
  fun buildAndRuntimeDiagnostics_parseExactLocationsAndRedactAllSecrets() = runTest {
    val secretKey = "sk-live-secret-oasis-xyz987"
    val githubPat = "ghp_super_secret_pat_654321"
    val created =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Android Build Bug",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success).data

    val compatReport =
      BuildCompatibilityReport(
        projectId = created.id,
        level = BuildCompatibilityLevel.MISSING_CONFIG,
        isProjectEligible = false,
        canStartBuildNow = false,
        adapterId = "android_gradle",
        adapterName = "Android Gradle",
        requiredTools = listOf("Gradle 8+", "Android SDK 35"),
        checks =
          listOf(
            BuildCheckItem(
              label = "AndroidManifest",
              passed = false,
              detail = "Missing <application> entry with token $secretKey",
              filePath = "app/src/main/AndroidManifest.xml",
            )
          ),
        declaredDependencies = emptyList(),
        missingItems = listOf("app/src/main/AndroidManifest.xml"),
        summary = "Missing manifest configuration",
      )

    val failedBuild =
      AndroidBuildRecord(
        id = "build_fail_1",
        projectId = created.id,
        variant = AndroidBuildVariant.DEBUG,
        signatureKind = ApkSignatureKind.DEBUG_SIGNED,
        stage = BuildStage.FAILED,
        applicationId = "com.demo.bug",
        versionName = "1.0",
        versionCode = 1,
        logs =
          """
          > Task :app:compileDebugKotlin FAILED
          e: app/src/main/java/com/demo/MainActivity.kt:14:9: error: Unresolved reference: BrokenWidget auth=$githubPat
          Could not resolve com.missing:sdk:2.1.0.
          """.trimIndent(),
        errorMessage = "Compilation failed for :app:compileDebugKotlin",
        startedAtEpochMs = 1_000L,
        finishedAtEpochMs = 2_000L,
      )

    val runtimeSnapshot =
      PreviewSessionSnapshot(
        projectId = created.id,
        state = PreviewLifecycleState.FAILED,
        diagnostics =
          listOf(
            RuntimeDiagnostic(
              id = "rt_1",
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
              message = "Uncaught ReferenceError: foo is not defined (Bearer $secretKey)",
              filePath = "app.js",
              lineNumber = 7,
            )
          ),
      )

    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = created,
        projectRoot = fileService.projectDirectory(created.id),
        savedFiles = projectRepo.getFilesForProject(created.id),
        unsavedOverrides = emptyMap(),
        previewSession = runtimeSnapshot,
        buildCompatibilityReport = compatReport,
        latestBuildRecord = failedBuild,
        activeBuildStatus = ActiveBuildStatus(),
        knownSecrets = listOf(secretKey, githubPat),
      )

    val ktIssue =
      analysis.issues.firstOrNull {
        it.category == DiagnosticCategory.BUILD_FAILURE && it.filePath?.endsWith("MainActivity.kt") == true
      }
    assertNotNull(ktIssue)
    assertEquals(14, ktIssue!!.lineNumber)
    assertEquals(9, ktIssue.columnNumber)
    assertFalse(ktIssue.explanation.contains(githubPat))

    assertTrue(analysis.issues.any { it.category == DiagnosticCategory.MISSING_DEPENDENCY })
    assertTrue(analysis.issues.any { it.category == DiagnosticCategory.CONFIGURATION && it.filePath == "app/src/main/AndroidManifest.xml" })
    val runtimeIssue = analysis.issues.firstOrNull { it.category == DiagnosticCategory.RUNTIME_ERROR }
    assertNotNull(runtimeIssue)
    assertEquals("app.js", runtimeIssue!!.filePath)
    assertEquals(7, runtimeIssue.lineNumber)

    // Verify no secret leaked into any issue field
    analysis.issues.forEach { issue ->
      val combined = "${issue.title} ${issue.explanation} ${issue.suggestedResolution} ${issue.codeSnippet.orEmpty()}"
      assertFalse("Secret leaked into diagnostic issue: $combined", combined.contains(secretKey))
      assertFalse("PAT leaked into diagnostic issue: $combined", combined.contains(githubPat))
    }
  }

  @Test
  fun automatedTestRunner_detectsFrameworksExecutesLoopbackSmokeAndNeverFakesExternalCliPasses() = runTest {
    val created =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Test Runner Web",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success).data

    fileService.writeFile(
      created.id,
      "package.json",
      """
      {
        "name": "test-runner-web",
        "scripts": { "test": "vitest run" },
        "devDependencies": { "vitest": "^2.1.0" }
      }
      """.trimIndent(),
    )
    fileService.writeFile(
      created.id,
      "tests/app.test.js",
      """
      import { describe, it, expect } from 'vitest';
      describe('math', () => { it('adds', () => expect(1 + 1).toBe(2)); });
      """.trimIndent(),
    )

    val savedFiles = projectRepo.getFilesForProject(created.id)
    val root = fileService.projectDirectory(created.id)
    val effective = diagnosticsEngine.buildEffectiveFiles(root, savedFiles, emptyMap())
    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = created,
        projectRoot = root,
        savedFiles = savedFiles,
        unsavedOverrides = emptyMap(),
        previewSession = PreviewSessionSnapshot(projectId = created.id),
        buildCompatibilityReport = null,
        latestBuildRecord = null,
        activeBuildStatus = ActiveBuildStatus(),
      )

    val passReport =
      testRunner.runTests(
        project = created,
        projectRoot = root,
        savedFiles = savedFiles,
        unsavedOverrides = emptyMap(),
        effectiveFiles = effective,
        staticIssues = analysis.issues,
      )

    assertTrue(passReport.detectedFrameworks.any { it.name.contains("Vitest", ignoreCase = true) })
    assertTrue(passReport.hasExecutedChecks)
    assertTrue(passReport.passedCount >= 2)
    assertEquals(0, passReport.failedCount)
    // Vitest CLI is NOT installed on Android: MUST report NOT_EXECUTED, never fake PASSED!
    assertTrue(
      "Expected Vitest case to be honestly reported NOT_EXECUTED",
      passReport.cases.any { it.outcome == TestOutcome.NOT_EXECUTED && it.requiredToolHint != null },
    )
    assertNotNull(passReport.limitationNotice)

    // Now break an HTML script reference via unsaved buffer and verify real loopback HTTP 404 smoke failure!
    val brokenUnsaved = mapOf("index.html" to "<!doctype html><html><body><script src=\"broken_missing.js\"></script></body></html>")
    val effectiveBroken = diagnosticsEngine.buildEffectiveFiles(root, savedFiles, brokenUnsaved)
    val failReport =
      testRunner.runTests(
        project = created,
        projectRoot = root,
        savedFiles = savedFiles,
        unsavedOverrides = brokenUnsaved,
        effectiveFiles = effectiveBroken,
        staticIssues = analysis.issues,
      )
    assertTrue(failReport.failedCount >= 1)
    assertTrue(failReport.cases.any { it.outcome == TestOutcome.FAILED && it.failureTrace.orEmpty().contains("404") })
  }

  @Test
  fun roomMigration8To9_preservesPriorDataAndPersistsDiagnosticHistory() = runTest {
    val dbFile = newTempDir("mig_v8_v9").resolve("oasis_v8.db")
    val rawV8 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    rawV8.execSQL(
      """
      CREATE TABLE IF NOT EXISTS `projects` (
        `id` TEXT NOT NULL PRIMARY KEY,
        `name` TEXT NOT NULL,
        `description` TEXT NOT NULL,
        `category` TEXT NOT NULL,
        `iconKey` TEXT NOT NULL,
        `type` TEXT NOT NULL,
        `framework` TEXT NOT NULL,
        `targetPlatform` TEXT NOT NULL,
        `entryFile` TEXT NOT NULL,
        `buildCompatibility` TEXT NOT NULL,
        `status` TEXT NOT NULL,
        `rootDirectory` TEXT NOT NULL,
        `gitBranch` TEXT NOT NULL,
        `gitDirtyCount` INTEGER NOT NULL,
        `lastOpenedAtEpochMs` INTEGER NOT NULL,
        `createdAtEpochMs` INTEGER NOT NULL,
        `updatedAtEpochMs` INTEGER NOT NULL
      )
      """.trimIndent(),
    )
    rawV8.execSQL(
      """
      INSERT INTO `projects` VALUES (
        'p_v8', 'Legacy V8 Project', 'Migrated', 'Web', 'web',
        'WEB_APP', 'VANILLA_WEB', 'WEB', 'index.html', 'WEB_WRAPPER_CANDIDATE',
        'ACTIVE', '/tmp/p_v8', 'main', 0, 100, 100, 100
      )
      """.trimIndent(),
    )
    rawV8.version = 8
    rawV8.close()

    val config =
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbFile.absolutePath)
        .callback(
          object : SupportSQLiteOpenHelper.Callback(9) {
            override fun onCreate(db: SupportSQLiteDatabase) = Unit
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
              OasisDatabaseMigrations.MIGRATION_8_9.migrate(db)
            }
          }
        )
        .build()
    val helper = FrameworkSQLiteOpenHelperFactory().create(config)
    val migratedDb = helper.writableDatabase
    migratedDb.query("SELECT name FROM projects WHERE id='p_v8'").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("Legacy V8 Project", cursor.getString(0))
    }
    migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='project_diagnostic_runs'").use {
      assertTrue(it.moveToFirst())
    }
    helper.close()

    // Verify full Round-Trip save/load of DiagnosticRunRecord & Comparison via RoomProjectRepository
    val project =
      (projectService.createProject(
        CreateProjectRequest(name = "Persist Diag", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      ) as ProjectOperationResult.Success).data

    val issueA =
      BuildDiagnosticsLogParser.createIssue(
        severity = DiagnosticSeverity.ERROR,
        category = DiagnosticCategory.SYNTAX,
        title = "Unclosed brace",
        explanation = "Missing '}' at line 2",
        suggestedResolution = "Add closing brace",
        filePath = "app.js",
        lineNumber = 2,
        sourceLabel = "Static Analyzer",
      )
    val run1 =
      DiagnosticRunRecord(
        id = "run_1",
        projectId = project.id,
        timestampEpochMs = 1_000L,
        durationMs = 45L,
        triggerLabel = "Manual Scan",
        errorCount = 1,
        warningCount = 0,
        infoCount = 0,
        issues = listOf(issueA),
        summary = "1 error(s), 0 warning(s)",
      )
    val run2 =
      DiagnosticRunRecord(
        id = "run_2",
        projectId = project.id,
        timestampEpochMs = 2_000L,
        durationMs = 30L,
        triggerLabel = "Re-run Scan",
        errorCount = 0,
        warningCount = 0,
        infoCount = 0,
        issues = emptyList(),
        summary = "0 error(s), 0 warning(s)",
      )

    projectService.saveDiagnosticRun(run1, "Initial scan")
    projectService.saveDiagnosticRun(run2, "Follow-up scan")

    val loaded = projectService.getDiagnosticRuns(project.id)
    assertEquals(2, loaded.size)
    assertEquals("run_2", loaded.first().id)

    val comparison = DiagnosticComparisonCalculator.compare(previous = loaded[1], current = loaded[0])
    assertNotNull(comparison)
    assertEquals(1, comparison!!.newlyResolved.size)
    assertEquals(0, comparison.newlyIntroduced.size)
    assertEquals(0, comparison.remaining.size)
  }

  @Test
  fun aiAssistedDebugging_redactsSecretsStagesChangeSetReviewAndVerifiesFixOnRerun() =
    kotlinx.coroutines.runBlocking {
    val apiSecret = "sk-oasis-debug-secret-token-7777"
    val capturedPayloads = mutableListOf<String>()
    val step = AtomicInteger(0)

    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server
    server.createContext("/v1/chat/completions") { exchange ->
      capturedPayloads += exchange.requestBody.bufferedReader().readText()
      val n = step.incrementAndGet()
      exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
      exchange.sendResponseHeaders(200, 0)
      exchange.responseBody.bufferedWriter().use { out ->
        if (n == 1) {
          val args =
            JSONObject()
              .put("path", "app.js")
              .put("content", "const greeting = \"fixed\";\n")
              .toString()
          val chunk =
            JSONObject()
              .put(
                "choices",
                JSONArray().put(
                  JSONObject().put(
                    "delta",
                    JSONObject().put(
                      "tool_calls",
                      JSONArray().put(
                        JSONObject()
                          .put("index", 0)
                          .put("id", "call_fix_1")
                          .put("type", "function")
                          .put("function", JSONObject().put("name", "edit_file").put("arguments", args))
                      )
                    )
                  ).put("finish_reason", "tool_calls")
                )
              )
          out.write("data: $chunk\n\n")
          out.write("data: [DONE]\n\n")
        } else {
          out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Staged syntax fix for app.js.\"},\"finish_reason\":\"stop\"}]}\n\n")
          out.write("data: [DONE]\n\n")
        }
        out.flush()
      }
    }
    server.start()
    val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

    providerService.createProvider(
      CreateProviderRequest(
        name = "Debug OpenAI",
        preset = ProviderPreset.OPENAI_COMPATIBLE,
        configDraft =
          ApiConfigDraft(
            label = "Local",
            baseUrl = baseUrl,
            adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
          ),
        rawApiKey = apiSecret,
        models = listOf(DraftModelInput("gpt-debug", "GPT Debug", isDefault = true)),
      )
    )

    // Store worker token & verify secret redaction before sending to AI
    val workerToken = "worker_tok_confidential_999"
    vault.saveApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY, workerToken)

    val project =
      (projectService.createProject(
        CreateProjectRequest(name = "AI Debug Web", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      ) as ProjectOperationResult.Success).data
    fileService.writeFile(project.id, "app.js", "const greeting = ;\n")

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        previewManager = ProjectPreviewManager(projectService),
        buildManager = AndroidBuildManager(context, projectService, vault),
        credentialVault = vault,
        gitService = GitRepositoryService(projectRepo, fileService),
        gitHubAuthService = GitHubAuthService(projectRepo, vault, GitHubApiClient()),
        gitRemoteSyncService =
          GitRemoteSyncService(
            projectRepo,
            fileService,
            GitRepositoryService(projectRepo, fileService),
            GitHubAuthService(projectRepo, vault, GitHubApiClient()),
          ),
      )

    vm.bindProject(project.id)
    vm.uiState.first { it.project?.id == project.id && it.selectedAiModel?.modelId == "gpt-debug" }

    // 1. Run Diagnostics -> detects syntax error in app.js
    val firstRunDeferred = kotlinx.coroutines.CompletableDeferred<ProjectOperationResult<DiagnosticRunRecord>>()
    vm.runDiagnostics { firstRunDeferred.complete(it) }
    val firstRunResult = kotlinx.coroutines.withTimeout(10_000L) { firstRunDeferred.await() }
    assertTrue(firstRunResult is ProjectOperationResult.Success)
    val jsError =
      (firstRunResult as ProjectOperationResult.Success)
        .data
        .issues
        .first { it.filePath == "app.js" && it.category == DiagnosticCategory.SYNTAX }

    // Ensure secret redaction on a synthetic issue containing workerToken
    val secretTaggedIssue = jsError.copy(explanation = "${jsError.explanation} auth=$workerToken")

    // 2. Investigate with AI -> prepares prompt & stages ChangeSet without mutating disk!
    val aiDeferred = kotlinx.coroutines.CompletableDeferred<ProjectOperationResult<Unit>>()
    vm.investigateDiagnosticWithAi(secretTaggedIssue, autoSend = true) { aiDeferred.complete(it) }
    val aiRes = kotlinx.coroutines.withTimeout(10_000L) { aiDeferred.await() }
    assertTrue(aiRes is ProjectOperationResult.Success)

    assertFalse("Worker token must never leak to external AI", capturedPayloads.any { it.contains(workerToken) })
    assertFalse("Provider API key must never leak to AI body", capturedPayloads.any { it.contains(apiSecret) })

    val diskBeforeApply = (fileService.readFile(project.id, "app.js") as ProjectOperationResult.Success).data.content
    assertEquals("const greeting = ;\n", diskBeforeApply)

    val pendingSet = vm.uiState.first { state ->
      state.changeSets.any { it.status == ChangeSetStatus.PENDING }
    }.changeSets.first { it.status == ChangeSetStatus.PENDING }
    assertNotNull(pendingSet)

    // 3. Apply staged diff review -> re-run diagnostics -> original error reported resolved!
    val applyDeferred = kotlinx.coroutines.CompletableDeferred<ProjectOperationResult<*>>()
    vm.applyChangeSet(pendingSet.id) { applyDeferred.complete(it) }
    val applyReportRes = kotlinx.coroutines.withTimeout(10_000L) { applyDeferred.await() }
    assertTrue(applyReportRes is ProjectOperationResult.Success)

    val secondRunDeferred = kotlinx.coroutines.CompletableDeferred<ProjectOperationResult<DiagnosticRunRecord>>()
    vm.runDiagnostics(triggerLabel = "Post-fix verification") { secondRunDeferred.complete(it) }
    val secondRunResult = kotlinx.coroutines.withTimeout(10_000L) { secondRunDeferred.await() }
    assertTrue(secondRunResult is ProjectOperationResult.Success)
    val postFixState =
      vm.uiState.first {
        it.diagnosticsState.displayedRun?.id == (secondRunResult as ProjectOperationResult.Success).data.id
      }.diagnosticsState
    assertEquals(0, postFixState.displayedRun!!.errorCount)
    assertNotNull(postFixState.comparison)
    assertTrue(postFixState.comparison!!.newlyResolved.any { it.filePath == "app.js" })
  }
}
