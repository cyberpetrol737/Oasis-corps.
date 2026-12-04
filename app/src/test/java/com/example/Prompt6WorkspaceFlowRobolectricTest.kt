package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
class Prompt6WorkspaceFlowRobolectricTest {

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
    context.getDatabasePath("oasis_prompt6_e2e.db").delete()
  }

  @Test
  fun `ai workspace handles unconfigured state honestly without fake responses`() {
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

    val project =
      runBlocking {
        (projectService.createProject(
          CreateProjectRequest(
            name = "Honest Check",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data
      }

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        OasisAppShell(
          appShellViewModel = AppShellViewModel(storage, projectRepo, providerRepo),
          projectsViewModel = ProjectsViewModel(projectService, storage),
          projectWorkspaceViewModel = ProjectWorkspaceViewModel(projectService, providerService),
          providersViewModel = ProvidersViewModel(providerService),
          settingsViewModel = SettingsViewModel(storage),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Honest Check").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Honest Check").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_mode_ai").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_assist_panel").fetchSemanticsNodes().isNotEmpty()
    }

    // Honest unconfigured provider notice, disabled prompt composer, no conversation selected
    composeTestRule.onNodeWithText("No enabled AI provider configured").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_configure_providers_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_no_conversation_selected").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().assertIsNotEnabled()

    // Now add an enabled provider with 0 models -> honest zero-model state
    runBlocking {
      providerService.createProvider(
        CreateProviderRequest(
          name = "Empty Provider",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "No Models Yet",
              baseUrl = "https://api.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-test-0",
          models = emptyList(),
        )
      )
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithText("No models configured for Empty Provider")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_ai_provider_selector").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun `end to end multi conversation, stop generation, diff conflict review, manual verify, and restart persistence`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "oasis_prompt6_e2e.db"
    context.getDatabasePath(dbName).delete()

    var slowNextRequest = false
    val slowLatch = CountDownLatch(1)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      if (path == "/v1/chat/completions" && slowNextRequest) {
        slowLatch.await(3, TimeUnit.SECONDS)
      }
      val (code, body) =
        when (path) {
          "/v1/chat/completions" ->
            200 to
              """{"id":"p6-1","choices":[{"message":{"role":"assistant","content":"Prepared updates to index.html and added src/widget.js.\n\n```oasis-file:index.html\n<!doctype html><html><body><h1>AI Banner</h1></body></html>\n```\n\n```oasis-file:src/widget.js\nexport const widget = () => 'ready';\n```\n\n```oasis-file:src/skip_me.js\nexport const skipped = true;\n```"}}]}"""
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

    val project =
      runBlocking {
        providerService1.createProvider(
          CreateProviderRequest(
            name = "Loopback OpenAI",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Local Endpoint",
                baseUrl = baseUrl,
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = "sk-loopback-9999",
            models =
              listOf(
                DraftModelInput("coder-alpha", "Coder Alpha", isDefault = true),
                DraftModelInput("coder-beta", "Coder Beta"),
              ),
          )
        )
        (projectService1.createProject(
          CreateProjectRequest(
            name = "Prompt 6 App",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data
      }

    var activeSession by mutableStateOf(1)
    var restartedProjectRepo: RoomProjectRepository? = null
    var restartedFileService: ProjectFileService? = null

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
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

    // Step A-B: Open project, manually edit index.html and save
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Prompt 6 App").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Prompt 6 App").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_index.html").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("file_node_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_file_editor_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("workspace_file_editor_input")
      .performScrollTo()
      .performTextReplacement("<!doctype html><html><body><h1>Manual v1</h1></body></html>")
    composeTestRule.onNodeWithTag("workspace_file_save_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Saved").fetchSemanticsNodes().isNotEmpty()
    }

    // Step C-D: Switch to AI Assist & manage multiple conversations (create, rename)
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_no_conversation_selected").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_ai_new_conversation_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("create_conversation_title_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("create_conversation_title_input").performTextInput("Refactor Session")
    composeTestRule.onNodeWithTag("confirm_create_conversation_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Refactor Session").fetchSemanticsNodes().isNotEmpty()
    }

    // Rename active conversation
    composeTestRule.onNodeWithTag("workspace_ai_rename_conversation_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("rename_conversation_title_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("rename_conversation_title_input").performTextReplacement("UI Polish")
    composeTestRule.onNodeWithTag("confirm_rename_conversation_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("UI Polish").fetchSemanticsNodes().isNotEmpty()
    }

    // Verify Stop Generation button cancels an in-flight provider request cleanly
    slowNextRequest = true
    composeTestRule.onNodeWithTag("workspace_ai_prompt_input").performScrollTo().performTextInput("Slow test")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_stop_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_ai_stop_button").performScrollTo().performClick()
    slowLatch.countDown()
    slowNextRequest = false
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithText("Generation stopped before receiving a provider response.")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // Now send real prompt -> produces 3-file ChangeSet
    composeTestRule.onNodeWithTag("workspace_ai_prompt_input").performScrollTo().performTextInput("Build banner and widget")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Change Review · 3 file(s)").fetchSemanticsNodes().isNotEmpty()
    }

    // Reject src/skip_me.js, apply src/widget.js
    composeTestRule.onNodeWithTag("change_reject_file_src/skip_me.js").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("change_apply_file_src/widget.js").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("change_open_file_src/widget.js").fetchSemanticsNodes().isNotEmpty()
    }

    // Conflict Detection: switch to Manual Code, edit index.html after change set was prepared
    composeTestRule.onNodeWithTag("workspace_mode_manual").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("file_node_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_file_editor_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("workspace_file_editor_input")
      .performScrollTo()
      .performTextReplacement("<!doctype html><html><body><h1>Manual v2 Conflict</h1></body></html>")
    composeTestRule.onNodeWithTag("workspace_file_save_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Saved").fetchSemanticsNodes().isNotEmpty()
    }

    // Switch back to AI Assist -> conflict reason shown, Overwrite button available
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("change_conflict_reason_index.html").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("change_force_apply_file_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("change_open_file_index.html").fetchSemanticsNodes().isNotEmpty()
    }

    // Step H: Open updated index.html in Manual mode & verify rejected src/skip_me.js was not created
    composeTestRule.onNodeWithTag("change_open_file_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("AI Banner", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    val projectDir = fileService1.projectDirectory(project.id)
    assertTrue(projectDir.resolve("src/widget.js").exists())
    assertFalse(projectDir.resolve("src/skip_me.js").exists())

    // Step I: Simulate full app restart & verify project, files, conversations, messages, and change set persist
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
      composeTestRule.onAllNodesWithText("Prompt 6 App").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Prompt 6 App").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_mode_ai").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("UI Polish").fetchSemanticsNodes().isNotEmpty() &&
        composeTestRule.onAllNodesWithTag("change_open_file_index.html").fetchSemanticsNodes().isNotEmpty()
    }
  }
}
