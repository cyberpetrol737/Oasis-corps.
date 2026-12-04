package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class ProjectWorkspaceFlowRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null
  private var httpServer: HttpServer? = null

  @After
  fun tearDown() {
    httpServer?.stop(0)
    httpServer = null
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("oasis_e2e_test.db").delete()
  }

  @Test
  fun `4 step creation wizard initializes workspace, explores files, edits config, and updates dashboard`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db

    val storage = FakePreferencesStorage()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val credentialVault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), credentialVault)
    val providerService = ProviderService(providerRepo, credentialVault)

    val appShellVm = AppShellViewModel(storage, projectRepo, providerRepo)
    val projectsVm = ProjectsViewModel(projectService, storage)
    val projectWorkspaceVm = ProjectWorkspaceViewModel(projectService, providerService)
    val providersVm = ProvidersViewModel(providerService)
    val settingsVm = SettingsViewModel(storage)

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        OasisAppShell(
          appShellViewModel = appShellVm,
          projectsViewModel = projectsVm,
          projectWorkspaceViewModel = projectWorkspaceVm,
          providersViewModel = providersVm,
          settingsViewModel = settingsVm,
        )
      }
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule
        .onAllNodesWithTag("dashboard_create_project_button")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // 1. Enter Project Creation Wizard from Dashboard
    composeTestRule.onNodeWithTag("dashboard_create_project_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_project_create").assertIsDisplayed()

    // Step 1: Identity
    composeTestRule.onNodeWithTag("wizard_name_input").performTextInput("Nebula Studio")
    composeTestRule.onNodeWithTag("wizard_desc_input").performTextInput("Web workspace test")
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 2: Select Web App type
    composeTestRule.onNodeWithTag("wizard_type_WEB_APP").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 3: Select React + TypeScript framework
    composeTestRule.onNodeWithTag("wizard_framework_REACT_TS").performClick()
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 4: Verify Template Preview & Create
    composeTestRule.onNodeWithTag("wizard_template_preview").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("wizard_create_button").performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("screen_project_workspace").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_project_title").assertIsDisplayed()

    // 2. Explore Files tab, expand src folder, open App.tsx in interactive editor
    composeTestRule.onNodeWithTag("workspace_tab_files").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("file_node_src").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("file_node_src/App.tsx").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule
        .onAllNodesWithTag("workspace_file_preview_panel")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_file_preview_panel").performScrollTo().assertIsDisplayed()

    // Create a new file inside workspace
    composeTestRule.onNodeWithTag("workspace_new_file_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("new_file_path_input").performTextInput("src/notes.md")
    composeTestRule.onNodeWithTag("new_file_content_input").performTextInput("# Notes")
    composeTestRule.onNodeWithTag("new_file_confirm_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src/notes.md").fetchSemanticsNodes().isNotEmpty()
    }

    // Check Preview tab renders Web/Markdown preview cleanly
    composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_preview_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_preview_panel").assertIsDisplayed()

    // 3. Check Activity tab records creation and new file
    composeTestRule.onNodeWithTag("workspace_tab_activity").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Created file src/notes.md").assertIsDisplayed()

    // 4. Update metadata in Configuration tab
    composeTestRule.onNodeWithTag("workspace_tab_configuration").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("config_name_input").performScrollTo().performTextReplacement("Nebula Web Studio")
    composeTestRule.onNodeWithTag("config_save_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("oasis_toast_banner").fetchSemanticsNodes().isNotEmpty()
    }

    // 5. Return to Dashboard and verify Recent Projects reflects persisted updated project
    composeTestRule.onNodeWithTag("header_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_dashboard").assertIsDisplayed()
    composeTestRule.onNodeWithText("Nebula Web Studio").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun `unified workspace shares manual edits and ai coding edits on one project across restart`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "oasis_e2e_test.db"
    context.getDatabasePath(dbName).delete()

    var capturedRequestBody = ""
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val reqBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      if (path == "/v1/chat/completions") {
        capturedRequestBody = reqBody
      }
      val (code, body) =
        when (path) {
          "/v1/chat/completions" ->
            200 to
              """{"id":"chat-e2e-1","choices":[{"message":{"role":"assistant","content":"Added helper and updated index.\n\n```oasis-file:index.html\n<!doctype html>\n<html><body><h1>Aurora Live</h1><script src=\"src/helper.js\"></script></body></html>\n```\n\n```oasis-file:src/helper.js\nexport const auroraBanner = () => \"Aurora Ready\";\n```"}}]}"""
          else -> 404 to """{"error":{"message":"Not found"}}"""
        }
      val bytes = body.toByteArray(Charsets.UTF_8)
      exchange.responseHeaders.add("Content-Type", "application/json")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    httpServer = server
    val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

    // Session 1: Create project, manually edit & rename files, then switch to AI Assist and apply AI changes
    val db1 =
      Room.databaseBuilder(context, OasisDatabase::class.java, dbName)
        .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    openDb = db1

    val storage = FakePreferencesStorage()
    val projectRepo1 = RoomProjectRepository(db1.projectDao())
    val fileService1 = ProjectFileService(context, db1.projectDao())
    val projectService1 = ProjectService(projectRepo1, fileService1)
    val vault1 = InMemoryCredentialVault()
    val providerRepo1 = RoomProviderRepository(db1.providerDao(), vault1)
    val providerService1 = ProviderService(providerRepo1, vault1, ProviderAdapterRegistry())

    // Configure an OpenAI-compatible provider pointing to the loopback server
    runBlocking {
      providerService1.createProvider(
        CreateProviderRequest(
          name = "Local Coder",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Loopback",
              baseUrl = baseUrl,
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-e2e-test-1234",
          models = listOf(DraftModelInput("oasis-coder", "Oasis Coder", isDefault = true)),
        )
      )
    }

    var activeSession by androidx.compose.runtime.mutableStateOf(1)
    var restartedProjectRepo: RoomProjectRepository? = null
    var restartedFileService: ProjectFileService? = null

    composeTestRule.setContent {
      val currentTheme = storage.currentSettings().themeMode
      OasisTheme(themeMode = currentTheme) {
        if (activeSession == 1) {
          OasisAppShell(
            appShellViewModel = AppShellViewModel(storage, projectRepo1, providerRepo1),
            projectsViewModel = ProjectsViewModel(projectService1, storage),
            projectWorkspaceViewModel = ProjectWorkspaceViewModel(projectService1, providerService1),
            providersViewModel = ProvidersViewModel(providerService1),
            settingsViewModel = SettingsViewModel(storage),
          )
        } else {
          val db2 = openDb!!
          val repo2 = restartedProjectRepo!!
          val fs2 = restartedFileService!!
          val ps2 = ProjectService(repo2, fs2)
          val pvRepo2 = RoomProviderRepository(db2.providerDao(), vault1)
          val pvSvc2 = ProviderService(pvRepo2, vault1, ProviderAdapterRegistry())
          OasisAppShell(
            appShellViewModel = AppShellViewModel(storage, repo2, pvRepo2),
            projectsViewModel = ProjectsViewModel(ps2, storage),
            projectWorkspaceViewModel = ProjectWorkspaceViewModel(ps2, pvSvc2),
            providersViewModel = ProvidersViewModel(pvSvc2),
            settingsViewModel = SettingsViewModel(storage),
          )
        }
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("dashboard_create_project_button")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // Create Web App project ("Aurora Web") -> opens directly into unified workspace
    composeTestRule.onNodeWithTag("dashboard_create_project_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("wizard_name_input").performTextInput("Aurora Web")
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("wizard_type_WEB_APP").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("wizard_framework_VANILLA_WEB").performClick()
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("wizard_create_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_project_workspace").fetchSemanticsNodes().isNotEmpty()
    }

    // Manual Mode: open index.html, edit content, save to Room + disk
    composeTestRule.onNodeWithTag("workspace_tab_files").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("file_node_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_file_editor_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("workspace_file_editor_input")
      .performScrollTo()
      .performTextReplacement("<!doctype html><html><body><h1>Manual Draft</h1></body></html>")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Modified").assertIsDisplayed()

    composeTestRule.onNodeWithTag("workspace_file_save_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Saved").fetchSemanticsNodes().isNotEmpty()
    }

    // Manual Mode: expand src/ and rename src/styles.css -> src/theme.css
    composeTestRule.onNodeWithTag("file_node_src").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("rename_file_src/styles.css").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("rename_file_src/styles.css").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("rename_workspace_entry_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("rename_entry_input").performTextReplacement("theme.css")
    composeTestRule.onNodeWithTag("rename_entry_confirm_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src/theme.css").fetchSemanticsNodes().isNotEmpty()
    }
    assertEquals(0, composeTestRule.onAllNodesWithTag("file_node_src/styles.css").fetchSemanticsNodes().size)

    // Manual Mode: inspect Preview tab
    composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_preview_panel").fetchSemanticsNodes().isNotEmpty()
    }

    // Switch to AI Assist Mode on the EXACT SAME project
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_assist_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_project_title").assertIsDisplayed()
    composeTestRule.onNodeWithText("Shared Project Context · Aurora Web", substring = true).assertIsDisplayed()
    composeTestRule.onAllNodesWithText("Local Coder · Oasis Coder", substring = true).onFirst().performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_provider_selector").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_model_selector").performScrollTo().assertIsDisplayed()

    // Send prompt -> invokes real loopback HTTP server with project files & manual edit context
    composeTestRule
      .onNodeWithTag("workspace_ai_prompt_input")
      .performScrollTo()
      .performTextInput("Update index.html and add src/helper.js")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Change Review · 2 file(s)").fetchSemanticsNodes().isNotEmpty()
    }
    val normalizedRequestBody = capturedRequestBody.replace("\\/", "/")
    assertTrue(normalizedRequestBody.contains("Aurora Web"))
    assertTrue(normalizedRequestBody.contains("src/theme.css"))
    assertTrue(normalizedRequestBody.contains("Manual Draft"))

    // Apply proposed AI edits through Change Review to the SAME project
    composeTestRule.onNodeWithText("Apply All").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("change_open_file_index.html")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // Switch back to Manual Mode and verify AI-created src/helper.js + updated index.html
    composeTestRule.onNodeWithTag("workspace_mode_manual").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_tab_files").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src").fetchSemanticsNodes().isNotEmpty()
    }
    if (composeTestRule.onAllNodesWithTag("file_node_src/helper.js").fetchSemanticsNodes().isEmpty()) {
      composeTestRule.onNodeWithTag("file_node_src").performScrollTo().performClick()
      composeTestRule.waitUntil(5_000L) {
        composeTestRule.onAllNodesWithTag("file_node_src/helper.js").fetchSemanticsNodes().isNotEmpty()
      }
    }
    composeTestRule.onNodeWithTag("file_node_src/helper.js").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("src/helper.js").fetchSemanticsNodes().isNotEmpty()
    }

    // Verify Activity timeline logged both manual edits/rename and AI change-set application
    composeTestRule.onNodeWithTag("workspace_tab_activity").performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("workspace_body_list")
      .performScrollToNode(hasText("Moved src/styles.css to src/theme.css"))
    composeTestRule.onNodeWithText("Moved src/styles.css to src/theme.css").assertIsDisplayed()

    // Verify actual sandbox files on disk before simulating restart
    val createdProjectId = runBlocking { projectRepo1.projects.first().first().id }
    val projectDir = fileService1.projectDirectory(createdProjectId)
    assertTrue(projectDir.resolve("src/theme.css").exists())
    assertFalse(projectDir.resolve("src/styles.css").exists())
    assertTrue(projectDir.resolve("src/helper.js").readText().contains("Aurora Ready"))
    assertTrue(projectDir.resolve("index.html").readText().contains("Aurora Live"))

    // Session 2: Simulate full app restart by closing DB1 and opening fresh DB2 + fresh ViewModels
    db1.close()
    val db2 =
      Room.databaseBuilder(context, OasisDatabase::class.java, dbName)
        .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    openDb = db2
    restartedProjectRepo = RoomProjectRepository(db2.projectDao())
    restartedFileService = ProjectFileService(context, db2.projectDao())

    composeTestRule.runOnUiThread { activeSession = 2 }
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_dashboard").fetchSemanticsNodes().isNotEmpty()
    }

    // Re-open persisted Aurora Web project from Dashboard -> verify files + persisted AI Assist conversation & change set
    composeTestRule.onNodeWithText("Aurora Web").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_project_workspace").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("file_node_src").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src/theme.css").fetchSemanticsNodes().isNotEmpty() &&
        composeTestRule.onAllNodesWithTag("file_node_src/helper.js").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("change_open_file_index.html")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // Theme switching consistency on mobile screen (BLACK -> WHITE -> AMOLED)
    composeTestRule.onNodeWithTag("header_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("nav_settings").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("theme_chip_white").performClick()
    composeTestRule.waitForIdle()
    assertEquals(OasisThemeMode.WHITE, storage.currentSettings().themeMode)
    composeTestRule.onNodeWithTag("theme_chip_amoled").performClick()
    composeTestRule.waitForIdle()
    assertEquals(OasisThemeMode.AMOLED, storage.currentSettings().themeMode)
  }
}
