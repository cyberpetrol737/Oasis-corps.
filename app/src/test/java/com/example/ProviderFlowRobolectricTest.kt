package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class ProviderFlowRobolectricTest {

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
  }

  @Test
  fun `4 step add provider wizard tests live endpoint, saves masked credential, and adds extra config`() {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val body =
        when (path) {
          "/v1/models" -> """{"data":[{"id":"discovered-qwen-coder"}]}"""
          "/v1/chat/completions" ->
            """{"id":"chatcmpl-1","choices":[{"message":{"role":"assistant","content":"ok"}}]}"""
          else -> """{"error":{"message":"Not found"}}"""
        }
      val code = if (path == "/v1/models" || path == "/v1/chat/completions") 200 else 404
      val bytes = body.toByteArray(Charsets.UTF_8)
      exchange.responseHeaders.add("Content-Type", "application/json")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    httpServer = server
    val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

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
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())

    runBlocking {
      projectService.createProject(
        CreateProjectRequest(
          name = "Gateway App",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      )
    }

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

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_dashboard").fetchSemanticsNodes().isNotEmpty()
    }

    // Open Providers tab and start Add Provider Wizard
    composeTestRule.onNodeWithTag("nav_providers").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("providers_add_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_provider_wizard").assertIsDisplayed()

    // Step 1: Select Custom API / Gateway preset inside LazyColumn
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_preset_CUSTOM_GATEWAY"))
    composeTestRule.onNodeWithTag("wizard_preset_CUSTOM_GATEWAY").performClick()
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 2: Enter Name, URL, and API Key
    composeTestRule.onNodeWithTag("wizard_provider_name_input").performTextInput("Oasis Gateway")
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_base_url_input"))
    composeTestRule.onNodeWithTag("wizard_base_url_input").performTextReplacement(baseUrl)
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_api_key_input"))
    composeTestRule.onNodeWithTag("wizard_api_key_input").performTextInput("sk-oasis-key-7890")
    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 3: Add a manual model AND discover from API
    composeTestRule.onNodeWithTag("wizard_model_id_input").performTextInput("manual-coder-v1")
    composeTestRule.onNodeWithTag("wizard_model_display_input").performTextInput("Manual Coder")
    composeTestRule.onNodeWithTag("wizard_add_model_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_draft_model_manual-coder-v1"))
    composeTestRule.onNodeWithTag("wizard_draft_model_manual-coder-v1").assertIsDisplayed()

    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_discover_models_button"))
    composeTestRule.onNodeWithTag("wizard_discover_models_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("wizard_discovery_banner")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_draft_model_discovered-qwen-coder"))
    composeTestRule.onNodeWithTag("wizard_draft_model_discovered-qwen-coder").assertIsDisplayed()

    composeTestRule.onNodeWithTag("wizard_next_button").performClick()
    composeTestRule.waitForIdle()

    // Step 4: Run live connection test, verify Connected status, then Save
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_test_connection_button"))
    composeTestRule.onNodeWithTag("wizard_test_connection_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("wizard_test_result_panel")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("wizard_lazy_column")
      .performScrollToNode(hasTestTag("wizard_test_result_panel"))
    composeTestRule.onNodeWithText("Connected").assertIsDisplayed()

    composeTestRule.onNodeWithTag("wizard_save_provider_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_providers").fetchSemanticsNodes().isNotEmpty()
    }

    // Verify Provider Card displays provider, masked key (••••7890), and manual/discovered models
    composeTestRule.onNodeWithText("Oasis Gateway").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("screen_providers")
      .performScrollToNode(hasText("Key ••••7890"))
    composeTestRule.onNodeWithText("Key ••••7890").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("screen_providers")
      .performScrollToNode(hasText("Manual Coder"))
    composeTestRule.onNodeWithText("Manual Coder").assertIsDisplayed()

    // Open the project and verify AI Assist mode sees configured provider & default model
    composeTestRule.onNodeWithTag("nav_projects").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Gateway App").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_project_workspace").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithText("Oasis Gateway · Manual Coder", substring = true)
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    org.junit.Assert.assertTrue(
      composeTestRule
        .onAllNodesWithText("Oasis Gateway · Manual Coder", substring = true)
        .fetchSemanticsNodes()
        .isNotEmpty()
    )
    composeTestRule.onNodeWithTag("workspace_ai_provider_selector").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_model_selector").assertIsDisplayed()
  }
}
