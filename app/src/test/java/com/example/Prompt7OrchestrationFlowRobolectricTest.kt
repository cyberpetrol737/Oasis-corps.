package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
class Prompt7OrchestrationFlowRobolectricTest {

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
    context.getDatabasePath("oasis_prompt7_persist.db").delete()
  }

  @Test
  fun `end_to_end tool orchestration streams response, stages diff, applies after review, and persists across restart`() {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server
    val step = AtomicInteger(0)

    server.createContext("/v1/chat/completions") { exchange ->
      exchange.requestBody.bufferedReader().readText()
      val s = step.incrementAndGet()
      exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
      exchange.sendResponseHeaders(200, 0)
      exchange.responseBody.bufferedWriter().use { out ->
        when (s) {
          1 -> {
            val toolResp =
              """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_list","type":"function","function":{"name":"list_files","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
            out.write("data: $toolResp\n\n")
            out.write("data: [DONE]\n\n")
          }
          2 -> {
            val editArgs =
              JSONObject()
                .put("path", "index.html")
                .put("content", "<!doctype html><html><body><h1>Oasis E2E</h1></body></html>")
                .toString()
            val editChunk =
              JSONObject().put(
                "choices",
                JSONArray().put(
                  JSONObject().put(
                    "delta",
                    JSONObject().put(
                      "tool_calls",
                      JSONArray().put(
                        JSONObject()
                          .put("index", 0)
                          .put("id", "c_edit")
                          .put("type", "function")
                          .put("function", JSONObject().put("name", "edit_file").put("arguments", editArgs))
                      )
                    )
                  ).put("finish_reason", "tool_calls")
                )
              )
            out.write("data: $editChunk\n\n")
            out.write("data: [DONE]\n\n")
          }
          else -> {
            out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Prepared \"}}]}\n\n")
            out.write("data: {\"choices\":[{\"delta\":{\"content\":\"index.html update via tools.\"},\"finish_reason\":\"stop\"}]}\n\n")
            out.write("data: [DONE]\n\n")
          }
        }
        out.flush()
      }
    }
    server.start()
    val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "oasis_prompt7_persist.db"
    context.getDatabasePath(dbName).delete()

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
    val vault = InMemoryCredentialVault()
    val providerRepo1 = RoomProviderRepository(db1.providerDao(), vault)
    val providerService1 = ProviderService(providerRepo1, vault, ProviderAdapterRegistry())

    val project =
      runBlocking {
        val p =
          (projectService1.createProject(
            CreateProjectRequest("Prompt7 Web", "", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
          ) as ProjectOperationResult.Success).data
        providerService1.createProvider(
          CreateProviderRequest(
            name = "External SSE",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft = ApiConfigDraft("Loopback", baseUrl, ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
            rawApiKey = "sk-e2e-key",
            models = listOf(DraftModelInput("gpt-4o", "GPT-4o", isDefault = true)),
          )
        )
        p
      }

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        OasisAppShell(
          appShellViewModel = AppShellViewModel(storage, projectRepo1, providerRepo1),
          projectsViewModel = ProjectsViewModel(projectService1, storage),
          projectWorkspaceViewModel = ProjectWorkspaceViewModel(projectService1, providerService1),
          providersViewModel = ProvidersViewModel(providerService1),
          settingsViewModel = SettingsViewModel(storage),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Prompt7 Web").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Prompt7 Web").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_mode_ai").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_capability_tools").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Tools: Native").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Streaming: SSE").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag("workspace_ai_prompt_input").performScrollTo().performTextInput("Update heading")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()

    composeTestRule.waitUntil(10_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_live_response_card").fetchSemanticsNodes().isEmpty() &&
        composeTestRule.onAllNodesWithText("Prepared index.html update via tools.").fetchSemanticsNodes().isNotEmpty() &&
        composeTestRule.onAllNodesWithText("Change Review · 1 file(s)").fetchSemanticsNodes().isNotEmpty()
    }

    // Verify tool traces rendered on assistant message AND disk file NOT overwritten before review
    composeTestRule.onNodeWithText("Workspace Tool Activity (2)", substring = true).performScrollTo().assertIsDisplayed()
    val diskBefore =
      runBlocking { (fileService1.readFile(project.id, "index.html") as ProjectOperationResult.Success).data.content.orEmpty() }
    assertFalse(diskBefore.contains("Oasis E2E"))

    // Approve Change Set
    val changeSet = runBlocking { projectRepo1.getChangeSetsForProject(project.id).first() }
    composeTestRule.onNodeWithTag("changeset_apply_all_${changeSet.id}").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      val updated = runBlocking { (fileService1.readFile(project.id, "index.html") as ProjectOperationResult.Success).data.content.orEmpty() }
      updated.contains("Oasis E2E")
    }

    // Open file in Manual editor and verify shared workspace reflects the applied edit
    composeTestRule.onNodeWithTag("change_open_file_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Oasis E2E", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_file_editor_input").performScrollTo()
    composeTestRule.onNodeWithText("Oasis E2E", substring = true).assertExists()

    // Close DB and reopen fresh instance simulating app restart -> verify persisted toolTraces & ChangeSet status
    db1.close()
    openDb = null
    val db2 =
      Room.databaseBuilder(context, OasisDatabase::class.java, dbName)
        .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    openDb = db2

    val repo2 = RoomProjectRepository(db2.projectDao())
    val convs = runBlocking { repo2.getConversations(project.id) }
    assertEquals(1, convs.size)
    val msgs = runBlocking { repo2.getAiMessagesForConversation(convs.first().id) }
    val assistantMsg = msgs.first { it.content.contains("Prepared index.html") }
    assertEquals(2, assistantMsg.toolTraces.size)
    assertEquals("list_files", assistantMsg.toolTraces[0].toolName)
    assertEquals("edit_file", assistantMsg.toolTraces[1].toolName)
    val persistedCs = runBlocking { repo2.getChangeSetById(changeSet.id) }!!
    assertEquals(com.example.domain.model.ChangeSetStatus.APPLIED, persistedCs.status)
  }

  @Test
  fun `stop generation cancels active sse stream and destructive delete staged change requires confirmation`() {
    val streamStarted = CountDownLatch(1)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server

    server.createContext("/v1/chat/completions") { exchange ->
      exchange.requestBody.bufferedReader().readText()
      exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
      exchange.sendResponseHeaders(200, 0)
      val out = exchange.responseBody.bufferedWriter()
      out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Partial \"}}]}\n\n")
      out.flush()
      streamStarted.countDown()
      // Hold stream open until client aborts or closes socket
      try {
        Thread.sleep(6_000)
      } catch (_: InterruptedException) {
      }
      runCatching { out.close() }
    }
    server.start()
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

    val project =
      runBlocking {
        val p =
          (projectService.createProject(
            CreateProjectRequest("Stop & Confirm", "", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
          ) as ProjectOperationResult.Success).data
        providerService.createProvider(
          CreateProviderRequest(
            name = "Streaming Host",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft = ApiConfigDraft("SSE", baseUrl, ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
            rawApiKey = "sk-stop",
            models = listOf(DraftModelInput("gpt-4o", "GPT-4o", isDefault = true)),
          )
        )
        p
      }

    // Also pre-stage a DELETE change set to test destructive confirmation dialog
    val deleteCs =
      runBlocking {
        (projectService.changeReviewService.prepareChangeSet(
          projectId = project.id,
          inputs =
            listOf(
              com.example.domain.model.PreparedFileChangeInput(
                path = "src/main.js",
                operation = com.example.domain.model.ChangeOperationType.DELETE,
              )
            ),
          summary = "Remove obsolete src/main.js",
        ) as ProjectOperationResult.Success).data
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
      composeTestRule.onAllNodesWithText("Stop & Confirm").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Stop & Confirm").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_mode_ai").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()

    // 1. Trigger destructive DELETE entry -> confirmation dialog must appear first
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("change_apply_file_src/main.js").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("change_apply_file_src/main.js").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("oasis_confirmation_dialog").assertIsDisplayed()
    // Dismissing keeps src/main.js intact
    composeTestRule.onNodeWithTag("confirm_dialog_cancel").performClick()
    assertTrue(runBlocking { fileService.readFile(project.id, "src/main.js") is ProjectOperationResult.Success })

    // Confirming deletes src/main.js
    composeTestRule.onNodeWithTag("change_apply_file_src/main.js").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("confirm_dialog_accept").performClick()
    composeTestRule.waitUntil(5_000L) {
      runBlocking { fileService.readFile(project.id, "src/main.js") is ProjectOperationResult.Error }
    }

    // 2. Start streaming request -> wait for streamed partial text (pumping MainLooper via fetchSemanticsNodes), then click Stop
    composeTestRule.onNodeWithTag("workspace_ai_prompt_input").performScrollTo().performTextInput("Stream slowly")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_stop_button").fetchSemanticsNodes().isNotEmpty() &&
        composeTestRule.onAllNodesWithText("Partial ", substring = true).fetchSemanticsNodes().isNotEmpty() &&
        streamStarted.count == 0L
    }
    composeTestRule.onNodeWithTag("workspace_ai_stop_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Generation stopped by user.").fetchSemanticsNodes().isNotEmpty()
    }
    assertTrue(deleteCs.id.isNotBlank())
  }
}
