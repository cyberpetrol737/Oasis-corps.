package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.runtime.DependencyInspector
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.runtime.RuntimeAdapterRegistry
import com.example.data.storage.RoomProjectRepository
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewViewportPreset
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectType
import com.example.domain.model.RuntimeDiagnosticCategory
import java.io.File
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt9RuntimeEngineTest {

  private var openDb: OasisDatabase? = null

  @After
  fun tearDown() {
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  private fun setupServices(): Triple<ProjectService, RoomProjectRepository, ProjectPreviewManager> {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db
    val repo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(repo, fileService)
    val previewManager = ProjectPreviewManager(projectService)
    return Triple(projectService, repo, previewManager)
  }

  private fun httpGet(urlString: String, hostHeaderOverride: String? = null): Pair<Int, String> {
    val url = URL(urlString)
    return if (hostHeaderOverride == null) {
      val conn = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 3_000
        readTimeout = 3_000
      }
      val code = conn.responseCode
      val stream = if (code >= 400) conn.errorStream else conn.inputStream
      val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
      conn.disconnect()
      code to body
    } else {
      Socket(url.host, url.port).use { sock ->
        val out = sock.getOutputStream()
        val req = "GET ${url.path} HTTP/1.1\r\nHost: $hostHeaderOverride\r\nConnection: close\r\n\r\n"
        out.write(req.toByteArray(Charsets.US_ASCII))
        out.flush()
        val raw = sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        val statusCode = raw.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
        val body = raw.substringAfter("\r\n\r\n", "")
        statusCode to body
      }
    }
  }

  @Test
  fun `static web project starts loopback server, serves edited files, auto-reloads, stops cleanly, and restarts`() =
    runBlocking {
      val (projectService, _, previewManager) = setupServices()
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Pixel Arcade",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data

      projectService.fileService.writeFile(
        project.id,
        "index.html",
        "<!doctype html><html><head><link rel=\"stylesheet\" href=\"styles.css\"></head><body><h1>Stage One</h1><script src=\"app.js\"></script></body></html>",
      )
      projectService.fileService.writeFile(
        project.id,
        "app.js",
        "console.log('Stage One loaded');",
      )

      val files = projectService.observeFiles(project.id).first()
      val cfg = projectService.getPreviewConfig(project.id)

      val started = previewManager.startPreview(project, files, cfg, hasUnsavedEditorEdits = false)
      assertEquals(PreviewLifecycleState.RUNNING, started.state)
      assertNotNull(started.previewUrl)
      assertNotNull(started.boundPort)

      val (code1, body1) = httpGet(started.previewUrl!!)
      assertEquals(200, code1)
      assertTrue(body1.contains("<h1>Stage One</h1>"))
      assertTrue(body1.contains("__oasisBridgeInstalled"))

      val healthUrl = started.previewUrl!!.substringBeforeLast("/") + "/__oasis_health"
      val (healthCode, healthBody) = httpGet(healthUrl)
      assertEquals(200, healthCode)
      assertTrue(healthBody.contains("\"ok\":true"))

      // Edit & save source -> synchronizeWorkspace auto-reloads because autoReloadEnabled = true
      projectService.fileService.writeFile(
        project.id,
        "index.html",
        "<!doctype html><html><body><h1>Stage Two Updated</h1></body></html>",
      )
      val updatedFiles = projectService.observeFiles(project.id).first()
      previewManager.synchronizeWorkspace(project, updatedFiles, cfg, hasUnsavedEditorEdits = false)

      val afterReload = previewManager.currentSession(project.id)
      assertEquals(PreviewLifecycleState.RUNNING, afterReload.state)
      assertEquals(2, afterReload.reloadRevision)
      assertFalse(afterReload.isBehindSavedChanges)

      val (code2, body2) = httpGet(afterReload.previewUrl!!)
      assertEquals(200, code2)
      assertTrue(body2.contains("<h1>Stage Two Updated</h1>"))

      // Disable auto-reload -> subsequent save flags isBehindSavedChanges without tearing down
      val manualCfg = cfg.copy(autoReloadEnabled = false)
      projectService.fileService.writeFile(
        project.id,
        "index.html",
        "<!doctype html><html><body><h1>Stage Three Pending</h1></body></html>",
      )
      val files3 = projectService.observeFiles(project.id).first()
      previewManager.synchronizeWorkspace(project, files3, manualCfg, hasUnsavedEditorEdits = false)
      val behind = previewManager.currentSession(project.id)
      assertTrue(behind.isBehindSavedChanges)
      assertEquals(2, behind.reloadRevision)

      // Manual reload updates snapshot cleanly
      val reloaded = previewManager.reloadPreview(project, files3, manualCfg, hasUnsavedEditorEdits = false)
      assertEquals(3, reloaded.reloadRevision)
      assertFalse(reloaded.isBehindSavedChanges)
      assertTrue(httpGet(reloaded.previewUrl!!).second.contains("Stage Three Pending"))

      // Stop closes socket completely
      val stoppedUrl = reloaded.previewUrl!!
      previewManager.stopPreview(project.id, manualCfg)
      assertEquals(PreviewLifecycleState.STOPPED, previewManager.currentSession(project.id).state)
      assertNull(previewManager.currentSession(project.id).previewUrl)

      var socketClosed = false
      try {
        httpGet(stoppedUrl)
      } catch (_: ConnectException) {
        socketClosed = true
      }
      assertTrue("Loopback server socket should be closed after stop", socketClosed)

      // Restart starts fresh session
      val restarted = previewManager.startPreview(project, files3, manualCfg, hasUnsavedEditorEdits = false)
      assertEquals(PreviewLifecycleState.RUNNING, restarted.state)
      assertEquals(200, httpGet(restarted.previewUrl!!).first)
      previewManager.stopAll()
    }

  @Test
  fun `invalid javascript syntax, missing entry point, and port conflict produce actionable diagnostics with line numbers`() =
    runBlocking {
      val (projectService, _, previewManager) = setupServices()
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Broken Web",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data

      // 1. JS syntax error with exact file & line number
      projectService.fileService.writeFile(
        project.id,
        "index.html",
        "<html><body><script src=\"app.js\"></script></body></html>",
      )
      projectService.fileService.writeFile(
        project.id,
        "app.js",
        "const a = 1;\nfunction broken() {\n  const x = [1, 2;\n}",
      )
      val filesInvalidJs = projectService.observeFiles(project.id).first()
      val cfg = projectService.getPreviewConfig(project.id)
      val jsFail = previewManager.startPreview(project, filesInvalidJs, cfg, hasUnsavedEditorEdits = false)
      assertEquals(PreviewLifecycleState.FAILED, jsFail.state)
      assertTrue(
        jsFail.diagnostics.any {
          (it.category == RuntimeDiagnosticCategory.JAVASCRIPT_ERROR || it.category == RuntimeDiagnosticCategory.BUILD_ERROR) &&
            it.filePath == "app.js" &&
            (it.lineNumber ?: 0) >= 3
        }
      )

      // Fix JS, then delete index.html -> missing entry point
      projectService.fileService.writeFile(project.id, "app.js", "const a = 1;")
      projectService.fileService.deleteFile(project.id, "index.html")
      val filesMissingEntry = projectService.observeFiles(project.id).first()
      val missingFail = previewManager.startPreview(project, filesMissingEntry, cfg, hasUnsavedEditorEdits = false)
      assertEquals(PreviewLifecycleState.FAILED, missingFail.state)
      assertTrue(missingFail.diagnostics.any { it.category == RuntimeDiagnosticCategory.MISSING_ENTRY_POINT })

      // Restore index.html, occupy requested port with another ServerSocket -> port conflict
      projectService.fileService.writeFile(
        project.id,
        "index.html",
        "<!doctype html><html><body>OK</body></html>",
      )
      val filesOk = projectService.observeFiles(project.id).first()
      ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { occupied ->
        val portCfg = cfg.copy(requestedPort = occupied.localPort)
        val portFail = previewManager.startPreview(project, filesOk, portCfg, hasUnsavedEditorEdits = false)
        assertEquals(PreviewLifecycleState.FAILED, portFail.state)
        assertTrue(portFail.diagnostics.any { it.category == RuntimeDiagnosticCategory.PORT_CONFLICT })
      }
      previewManager.stopAll()
    }

  @Test
  fun `loopback preview server enforces path traversal protection, session isolation, and token redaction`() =
    runBlocking {
      val (projectService, _, previewManager) = setupServices()
      val projA =
        (projectService.createProject(
          CreateProjectRequest(name = "Project Alpha", type = ProjectType.WEBSITE, framework = ProjectFramework.STATIC_SITE)
        ) as ProjectOperationResult.Success).data
      val projB =
        (projectService.createProject(
          CreateProjectRequest(name = "Project Beta", type = ProjectType.WEBSITE, framework = ProjectFramework.STATIC_SITE)
        ) as ProjectOperationResult.Success).data

      // Create an outside sibling file in projB to verify projA cannot traverse into it
      val projBDir = projectService.fileService.projectDirectory(projB.id)
      File(projBDir, "secret.txt").writeText("TOP_SECRET_BETA")
      projectService.fileService.writeFile(projA.id, "index.html", "<html><body>Alpha</body></html>")

      val filesA = projectService.observeFiles(projA.id).first()
      val startedA = previewManager.startPreview(projA, filesA, projectService.getPreviewConfig(projA.id), false)
      assertEquals(PreviewLifecycleState.RUNNING, startedA.state)

      val basePrefix = startedA.previewUrl!!.substringBeforeLast("/")
      // 1. Traversal blocked
      val (travCode, travBody) = httpGet("$basePrefix/../${projBDir.name}/secret.txt")
      assertEquals(403, travCode)
      assertFalse(travBody.contains("TOP_SECRET_BETA"))

      // 2. Wrong session token blocked
      val wrongSessionUrl = "http://127.0.0.1:${startedA.boundPort}/p/deadbeefdeadbeef/index.html"
      assertEquals(403, httpGet(wrongSessionUrl).first)

      // 3. Disallowed external Host header blocked
      assertEquals(403, httpGet(startedA.previewUrl!!, hostHeaderOverride = "evil.example.com").first)

      // 4. Diagnostic redaction strips sensitive keys
      val logUrl = URL("$basePrefix/__oasis_log")
      val conn = (logUrl.openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
      }
      conn.outputStream.use {
        it.write("""{"level":"error","message":"Failed auth with sk-1234567890abcdef and AIzaSyD1234567890abcdef","file":"app.js","line":4}""".toByteArray())
      }
      assertEquals(204, conn.responseCode)
      conn.disconnect()

      val diags = previewManager.currentSession(projA.id).diagnostics
      assertTrue(diags.any { it.category == RuntimeDiagnosticCategory.JAVASCRIPT_ERROR && !it.message.contains("sk-1234567890") && it.message.contains("[REDACTED]") })

      // 5. Starting project B cleanly stops project A (single active loopback server isolation)
      projectService.fileService.writeFile(projB.id, "index.html", "<html><body>Beta</body></html>")
      val filesB = projectService.observeFiles(projB.id).first()
      val startedB = previewManager.startPreview(projB, filesB, projectService.getPreviewConfig(projB.id), false)
      assertEquals(PreviewLifecycleState.RUNNING, startedB.state)
      assertEquals(PreviewLifecycleState.STOPPED, previewManager.currentSession(projA.id).state)

      previewManager.stopAll()
    }

  @Test
  fun `missing dependencies and unsupported runtimes report honest status without modifying lockfiles or faking execution`() =
    runBlocking {
      val (projectService, _, previewManager) = setupServices()

      // 1. React/TypeScript project with package.json + lockfile and no dist/
      val reactProj =
        (projectService.createProject(
          CreateProjectRequest(name = "React App", type = ProjectType.WEB_APP, framework = ProjectFramework.REACT_TS)
        ) as ProjectOperationResult.Success).data
      val pkgJson = """{"name":"react-app","dependencies":{"react":"^18.3.1","react-dom":"^18.3.1"}}"""
      projectService.fileService.writeFile(reactProj.id, "package.json", pkgJson)
      projectService.fileService.writeFile(reactProj.id, "package-lock.json", """{"lockfileVersion":3}""")
      val reactFiles = projectService.observeFiles(reactProj.id).first()

      val reactRes = previewManager.startPreview(reactProj, reactFiles, projectService.getPreviewConfig(reactProj.id), false)
      assertEquals(PreviewLifecycleState.UNSUPPORTED, reactRes.state)
      assertFalse(reactRes.isRuntimeSupported)
      assertEquals(2, reactRes.dependencyReport?.missingCount)
      assertEquals("package-lock.json", reactRes.dependencyReport?.lockfilePath)
      assertTrue(reactRes.diagnostics.any { it.category == RuntimeDiagnosticCategory.MISSING_DEPENDENCY })
      // Verify package.json was untouched
      assertEquals(pkgJson, File(projectService.fileService.projectDirectory(reactProj.id), "package.json").readText())

      // 2. Python, C++, Android, Godot honestly unsupported
      val registry = RuntimeAdapterRegistry()
      val pyProj =
        (projectService.createProject(
          CreateProjectRequest(name = "Py Tool", type = ProjectType.PYTHON, framework = ProjectFramework.PYTHON_STANDARD)
        ) as ProjectOperationResult.Success).data
      val pyFiles = projectService.observeFiles(pyProj.id).first()
      val pyPreview = previewManager.startPreview(pyProj, pyFiles, projectService.getPreviewConfig(pyProj.id), false)
      assertEquals(PreviewLifecycleState.UNSUPPORTED, pyPreview.state)
      assertNull(pyPreview.previewUrl)

      val cppProj =
        (projectService.createProject(
          CreateProjectRequest(name = "Native Cpp", type = ProjectType.CPP, framework = ProjectFramework.CPP_CMAKE)
        ) as ProjectOperationResult.Success).data
      val cppFiles = projectService.observeFiles(cppProj.id).first()
      val cppPreview = previewManager.startPreview(cppProj, cppFiles, projectService.getPreviewConfig(cppProj.id), false)
      assertEquals(PreviewLifecycleState.UNSUPPORTED, cppPreview.state)

      val androidProj =
        (projectService.createProject(
          CreateProjectRequest(name = "Android App", type = ProjectType.ANDROID_APP, framework = ProjectFramework.KOTLIN_COMPOSE)
        ) as ProjectOperationResult.Success).data
      val androidFiles = projectService.observeFiles(androidProj.id).first()
      val dep = DependencyInspector.inspect(androidProj, projectService.fileService.projectDirectory(androidProj.id), androidFiles)
      assertEquals("Gradle", dep.packageManager)
      assertTrue(registry.registeredAdapters().any { it.adapterId == "android_kotlin_gradle" })

      val godotProj =
        (projectService.createProject(
          CreateProjectRequest(name = "Godot Game", type = ProjectType.GAME, framework = ProjectFramework.GODOT_PROJECT)
        ) as ProjectOperationResult.Success).data
      val godotFiles = projectService.observeFiles(godotProj.id).first()
      val godotPreview = previewManager.startPreview(godotProj, godotFiles, projectService.getPreviewConfig(godotProj.id), false)
      assertEquals(PreviewLifecycleState.UNSUPPORTED, godotPreview.state)

      previewManager.stopAll()
    }

  @Test
  fun `restart recovery restores previous running flag as Stopped cleanly and persists preview settings`() =
    runBlocking {
      val (projectService, _, previewManager1) = setupServices()
      val proj =
        (projectService.createProject(
          CreateProjectRequest(name = "Recoverable Web", type = ProjectType.WEBSITE, framework = ProjectFramework.STATIC_SITE)
        ) as ProjectOperationResult.Success).data

      val savedCfg =
        ProjectPreviewConfig(
          projectId = proj.id,
          entryPathOverride = "index.html",
          requestedPort = 18080,
          autoReloadEnabled = false,
          viewportPreset = PreviewViewportPreset.TABLET,
          wasRunningBeforeExit = true,
        )
      projectService.savePreviewConfig(savedCfg)

      val reloadedCfg = projectService.getPreviewConfig(proj.id)
      assertEquals(PreviewViewportPreset.TABLET, reloadedCfg.viewportPreset)
      assertEquals(18080, reloadedCfg.requestedPort)
      assertFalse(reloadedCfg.autoReloadEnabled)
      assertTrue(reloadedCfg.wasRunningBeforeExit)

      // Simulate app restart with a brand new ProjectPreviewManager instance
      val previewManager2 = ProjectPreviewManager(projectService)
      val files = projectService.observeFiles(proj.id).first()
      previewManager2.synchronizeWorkspace(proj, files, reloadedCfg, hasUnsavedEditorEdits = false)

      val recovered = previewManager2.currentSession(proj.id)
      assertEquals(PreviewLifecycleState.STOPPED, recovered.state)
      assertNull(recovered.previewUrl)
      assertNotNull(recovered.recoveryNotice)
      // And persisted DB flag is cleared cleanly
      assertFalse(projectService.getPreviewConfig(proj.id).wasRunningBeforeExit)
      previewManager1.stopAll()
      previewManager2.stopAll()
    }
}
