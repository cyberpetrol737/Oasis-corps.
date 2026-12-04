package com.example

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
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
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class Prompt9PreviewFlowRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null
  private var activePreviewManager: ProjectPreviewManager? = null

  @After
  fun tearDown() {
    activePreviewManager?.stopAll()
    activePreviewManager = null
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  private fun httpGetBody(url: String): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = 3_000
      readTimeout = 3_000
    }
    return try {
      conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
      conn.disconnect()
    }
  }

  @Test
  fun `end to end manual edit, live loopback preview, ai change reload, diagnostics, fullscreen, and stop flow`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "oasis_prompt9_e2e.db"
    context.getDatabasePath(dbName).delete()

    val aiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    aiServer.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val (code, body) =
        when (path) {
          "/v1/chat/completions" ->
            200 to
              """{"id":"p9-chat","choices":[{"message":{"role":"assistant","content":"Updated preview hero.\n\n```oasis-file:index.html\n<!doctype html><html><body><h1>AI Updated Preview v2</h1></body></html>\n```"}}]}"""
          else -> 404 to """{"error":{"message":"Not found"}}"""
        }
      val bytes = body.toByteArray(Charsets.UTF_8)
      exchange.responseHeaders.set("Content-Type", "application/json")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    aiServer.start()

    try {
      val db =
        Room.databaseBuilder(context, OasisDatabase::class.java, dbName)
          .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
          .allowMainThreadQueries()
          .build()
      openDb = db
      val projectRepo = RoomProjectRepository(db.projectDao())
      val fileService = ProjectFileService(context, db.projectDao())
      val projectService = ProjectService(projectRepo, fileService)
      val vault = InMemoryCredentialVault()
      val providerRepo = RoomProviderRepository(db.providerDao(), vault)
      val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
      val previewManager = ProjectPreviewManager(projectService)
      activePreviewManager = previewManager

      val projectId =
        runBlocking {
          val created =
            (projectService.createProject(
              CreateProjectRequest(
                name = "Neon Pulse Web",
                type = ProjectType.WEB_APP,
                framework = ProjectFramework.VANILLA_WEB,
              )
            ) as ProjectOperationResult.Success).data
          projectService.fileService.writeFile(
            created.id,
            "index.html",
            "<!doctype html><html><body><h1>Manual Hero v1</h1><script src=\"app.js\"></script></body></html>",
          )
          projectService.fileService.writeFile(
            created.id,
            "app.js",
            "console.log('ready');",
          )
          providerService.createProvider(
            CreateProviderRequest(
              name = "Local Mock AI",
              preset = ProviderPreset.OPENAI_COMPATIBLE,
              configDraft =
                ApiConfigDraft(
                  label = "Local",
                  baseUrl = "http://127.0.0.1:${aiServer.address.port}/v1",
                  adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
                ),
              rawApiKey = "sk-test-p9-000000",
              models = listOf(DraftModelInput(modelId = "gpt-p9", displayName = "GPT P9", isDefault = true)),
            )
          )
          created.id
        }

      val storage = FakePreferencesStorage()
      val appShellVm = AppShellViewModel(storage, projectRepo, providerRepo)
      val projectsVm = ProjectsViewModel(projectService, storage)
      val providersVm = ProvidersViewModel(providerService)
      val settingsVm = SettingsViewModel(storage)
      val workspaceVm = ProjectWorkspaceViewModel(projectService, providerService, previewManager = previewManager)

      composeTestRule.setContent {
        OasisTheme {
          OasisAppShell(
            appShellViewModel = appShellVm,
            projectsViewModel = projectsVm,
            providersViewModel = providersVm,
            settingsViewModel = settingsVm,
            projectWorkspaceViewModel = workspaceVm,
          )
        }
      }

      // Open project from Projects tab
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("nav_projects").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("nav_projects").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithText("Neon Pulse Web").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithText("Neon Pulse Web").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("screen_project_workspace").fetchSemanticsNodes().isNotEmpty()
      }

      // Switch to Preview tab and Run
      composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_run_button").fetchSemanticsNodes().isNotEmpty() &&
          composeTestRule.onAllNodesWithText("Not started").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("preview_status_badge").assertTextContains("Not started", substring = true)
      composeTestRule.onNodeWithTag("preview_run_button").performClick()

      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithText("Running").fetchSemanticsNodes().isNotEmpty()
      }
      val runningUrl1 = previewManager.currentSession(projectId).previewUrl!!
      assertTrue(httpGetBody(runningUrl1).contains("Manual Hero v1"))

      // Open Fullscreen preview and close cleanly
      composeTestRule.onNodeWithTag("preview_fullscreen_button").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_fullscreen_dialog").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("preview_fullscreen_close").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_fullscreen_dialog").fetchSemanticsNodes().isEmpty()
      }

      // Apply an AI change set to the SAME project -> Preview automatically reflects updated file
      composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("workspace_ai_prompt_input").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("workspace_ai_prompt_input").performScrollTo().performTextInput("Update hero heading")
      composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()

      composeTestRule.waitUntil(10_000L) {
        composeTestRule.onAllNodesWithText("Change Review · 1 file(s)").fetchSemanticsNodes().isNotEmpty()
      }
      val changeSet = runBlocking { projectRepo.getChangeSetsForProject(projectId).first() }
      composeTestRule.onNodeWithTag("changeset_apply_all_${changeSet.id}").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithText("Applied", substring = true).fetchSemanticsNodes().isNotEmpty()
      }

      // Switch back to Preview and confirm updated file is served live
      composeTestRule.onNodeWithTag("workspace_mode_manual").performClick()
      composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
      composeTestRule.waitUntil(5_000L) {
        val url = previewManager.currentSession(projectId).previewUrl ?: return@waitUntil false
        httpGetBody(url).contains("AI Updated Preview v2")
      }

      // Open config modal & change viewport preset
      composeTestRule.onNodeWithTag("preview_viewport_mobile").performScrollTo().performClick()
      composeTestRule.onNodeWithTag("preview_config_button").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_config_dialog").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("preview_config_save_button").performClick()

      // Stop preview & return cleanly to editor
      composeTestRule.onNodeWithTag("preview_stop_button").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithText("Stopped").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("preview_return_to_editor_button").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("file_node_index.html").fetchSemanticsNodes().isNotEmpty()
      }

      // Inject a syntax error manually -> verify diagnostics console captures it & clears it cleanly
      runBlocking {
        projectService.fileService.writeFile(projectId, "app.js", "function bad( { ")
      }
      composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
      composeTestRule.onNodeWithTag("preview_run_button").performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_diagnostic_item").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag("preview_diagnostics_panel").performScrollTo().assertIsDisplayed()
      composeTestRule.onNodeWithTag("preview_clear_diagnostics_button").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("preview_diagnostic_item").fetchSemanticsNodes().isEmpty()
      }
    } finally {
      aiServer.stop(0)
    }
  }

  @Test
  @Config(sdk = [36], qualifiers = "w960dp-h740dp")
  fun `wide desktop viewport supports side by side split code and live preview`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
    val previewManager = ProjectPreviewManager(projectService)
    activePreviewManager = previewManager

    runBlocking {
      val created =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Desktop Split Site",
            type = ProjectType.WEBSITE,
            framework = ProjectFramework.STATIC_SITE,
          )
        ) as ProjectOperationResult.Success).data
      projectService.fileService.writeFile(
        created.id,
        "index.html",
        "<!doctype html><html><body>Split Screen Works</body></html>",
      )
    }

    val storage = FakePreferencesStorage()
    composeTestRule.setContent {
      OasisTheme {
        OasisAppShell(
          appShellViewModel = AppShellViewModel(storage, projectRepo, providerRepo),
          projectsViewModel = ProjectsViewModel(projectService, storage),
          providersViewModel = ProvidersViewModel(providerService),
          settingsViewModel = SettingsViewModel(storage),
          projectWorkspaceViewModel = ProjectWorkspaceViewModel(projectService, providerService, previewManager = previewManager),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("nav_projects").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("nav_projects").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Desktop Split Site").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Desktop Split Site").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_split_preview_toggle").fetchSemanticsNodes().isNotEmpty()
    }

    // Enable side-by-side split view
    composeTestRule.onNodeWithTag("workspace_split_preview_toggle").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_split_container").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("file_node_index.html").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_preview_panel").assertIsDisplayed()

    // Cycle split ratio & start live preview directly inside split view
    composeTestRule.onNodeWithTag("workspace_split_ratio_button").performClick()
    composeTestRule.onNodeWithTag("preview_run_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Running").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("preview_stop_button").assertIsEnabled()
    composeTestRule.onNodeWithTag("preview_stop_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Stopped").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("preview_stop_button").assertIsNotEnabled()
  }
}
