package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.git.GitHubApiClient
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.local.OasisDatabase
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
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.WorkspaceMode
import com.example.ui.state.WorkspaceTab
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp")
class Prompt12DiagnosticsUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var httpServer: HttpServer? = null

  @After
  fun tearDown() {
    httpServer?.stop(0)
    httpServer = null
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
  }

  private fun createViewModelHarness(
    themeMode: OasisThemeMode = OasisThemeMode.BLACK,
    seedProviderServer: Boolean = false,
  ): Pair<ProjectWorkspaceViewModel, String> {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val providerService =
      ProviderService(
        RoomProviderRepository(db.providerDao(), vault),
        vault,
        ProviderAdapterRegistry(),
      )
    val gitService = GitRepositoryService(projectRepo, fileService)
    val authService = GitHubAuthService(projectRepo, vault, GitHubApiClient())
    val remoteSyncService = GitRemoteSyncService(projectRepo, fileService, gitService, authService)

    val created = runBlocking {
      val proj =
        (projectService.createProject(
          CreateProjectRequest(
            name = "DiagUiProject",
            description = "Diagnostics UI validation",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      // Add JS syntax error, broken import, and Jest test config to test full diagnostics & test cards
      fileService.writeFile(
        proj.id,
        "app.js",
        """
        import { ghost } from "./missing_module.js";
        const broken = ;
        """.trimIndent(),
      )
      fileService.writeFile(
        proj.id,
        "package.json",
        """
        {
          "name": "diag-ui",
          "scripts": { "test": "jest" },
          "devDependencies": { "jest": "^29.0.0" }
        }
        """.trimIndent(),
      )

      if (seedProviderServer) {
        val step = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer = server
        server.createContext("/v1/chat/completions") { exchange ->
          exchange.requestBody.readBytes()
          val n = step.incrementAndGet()
          exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
          exchange.sendResponseHeaders(200, 0)
          exchange.responseBody.bufferedWriter().use { out ->
            if (n == 1) {
              val args =
                JSONObject()
                  .put("path", "app.js")
                  .put("content", "const broken = 42;\nconsole.log(broken);\n")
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
                              .put("id", "call_ui_fix")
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
              out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Fixed app.js syntax.\"},\"finish_reason\":\"stop\"}]}\n\n")
              out.write("data: [DONE]\n\n")
            }
            out.flush()
          }
        }
        server.start()
        providerService.createProvider(
          CreateProviderRequest(
            name = "UI Debug OpenAI",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Loopback",
                baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = "sk-ui-test-key-123456",
            models = listOf(DraftModelInput("gpt-ui-fix", "GPT UI Fix", isDefault = true)),
          )
        )
      }
      proj.id
    }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        previewManager = ProjectPreviewManager(projectService),
        buildManager = AndroidBuildManager(context, projectService, vault),
        credentialVault = vault,
        gitService = gitService,
        gitHubAuthService = authService,
        gitRemoteSyncService = remoteSyncService,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = themeMode) {
        ProjectWorkspaceScreen(
          projectId = created,
          workspaceViewModel = vm,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onDuplicateProject = { _, _ -> },
          onArchiveProject = { _, _ -> },
          onRestoreProject = { _, _ -> },
          onDeleteProject = { _, _ -> },
          onOpenDuplicatedProject = {},
          onOpenProviders = {},
          onProjectDeleted = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }
    return vm to created
  }

  @Test
  fun diagnosticsTab_scanFilterJumpToCodeRunTestsAndHistoryFlow() {
    val (vm, _) = createViewModelHarness(themeMode = OasisThemeMode.BLACK, seedProviderServer = true)

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_tab_diagnostics").fetchSemanticsNodes().isNotEmpty()
    }

    // 1. Open Diagnostics tab
    composeTestRule.onNodeWithTag("workspace_tab_diagnostics").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_diagnostics_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_health_badge").assertIsDisplayed()

    // 2. Run Diagnostics
    composeTestRule.onNodeWithTag("diagnostics_run_button").performScrollTo().performClick()
    composeTestRule.waitUntil(8_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("diagnostics_run_meta").fetchSemanticsNodes().isNotEmpty() &&
        vm.uiState.value.diagnosticsState.displayedRun?.issues.orEmpty().any { it.filePath == "app.js" }
    }

    val firstErrorIssue =
      vm.uiState.value.diagnosticsState.displayedRun!!.issues.first {
        it.filePath == "app.js" && it.severity == DiagnosticSeverity.ERROR
      }
    composeTestRule.onNodeWithTag("diagnostics_health_badge").assertTextContains("Errors detected")

    // 3. Test severity filter pills
    composeTestRule.onNodeWithTag("diagnostics_filter_warning").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.diagnosticsState.severityFilter == DiagnosticSeverity.WARNING
    }
    composeTestRule.onNodeWithTag("diagnostics_filter_all").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.diagnosticsState.severityFilter == null &&
        composeTestRule
          .onAllNodesWithTag("diagnostics_open_issue_${firstErrorIssue.id}")
          .fetchSemanticsNodes()
          .isNotEmpty()
    }

    // 4. Jump from diagnostic issue directly into Code editor tab
    composeTestRule.onNodeWithTag("diagnostics_open_issue_${firstErrorIssue.id}").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.activeTab == WorkspaceTab.FILES &&
        vm.uiState.value.activeTabPath == "app.js"
    }

    // 5. Return to Diagnostics, Run Automated Tests (verifies loopback smoke + honest NOT_EXECUTED Jest message)
    composeTestRule.onNodeWithTag("workspace_tab_diagnostics").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("diagnostics_run_tests_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_run_tests_button").performScrollTo().performClick()
    composeTestRule.waitUntil(8_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("diagnostics_test_summary").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_test_limitation").performScrollTo().assertIsDisplayed()

    // 6. Trigger Ask AI to Fix -> switches to AI Assist & stages diff without auto-applying
    val latestIssueAfterTests =
      vm.uiState.value.diagnosticsState.displayedRun!!.issues.first {
        it.filePath == "app.js" && it.severity == DiagnosticSeverity.ERROR
      }
    composeTestRule.onNodeWithTag("diagnostics_ai_fix_${latestIssueAfterTests.id}").performScrollTo().performClick()
    composeTestRule.waitUntil(8_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.activeMode == WorkspaceMode.AI_ASSIST &&
        vm.uiState.value.changeSets.any { it.status == ChangeSetStatus.PENDING }
    }
    val changeSetId = vm.uiState.value.changeSets.first { it.status == ChangeSetStatus.PENDING }.id

    // Apply proposed fix -> navigate back to Diagnostics -> re-run to verify comparison diff
    vm.applyChangeSet(changeSetId) {}
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.changeSets.none { it.status == ChangeSetStatus.PENDING }
    }

    composeTestRule.onNodeWithTag("workspace_mode_manual").performClick()
    composeTestRule.onNodeWithTag("workspace_tab_diagnostics").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("diagnostics_run_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_run_button").performScrollTo().performClick()

    composeTestRule.waitUntil(8_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("diagnostics_comparison_card").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_comparison_summary").performScrollTo().assertTextContains("Resolved:", substring = true)

    // 7. Clear diagnostic history using confirmation dialog
    composeTestRule.onNodeWithTag("diagnostics_clear_history_button").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("confirm_dialog_accept").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("confirm_dialog_accept").performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.diagnosticsState.history.isEmpty()
    }
    assertTrue(vm.uiState.value.diagnosticsState.history.isEmpty())
  }

  @Test
  fun diagnosticsTab_rendersCleanlyInWhiteTheme() {
    val (vm, _) = createViewModelHarness(themeMode = OasisThemeMode.WHITE, seedProviderServer = false)
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_tab_diagnostics").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_tab_diagnostics").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("diagnostics_health_card").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_run_button").assertIsDisplayed()
    assertEquals(WorkspaceTab.DIAGNOSTICS, vm.uiState.value.activeTab)
  }

  @Test
  fun diagnosticsTab_rendersCleanlyInAmoledTheme() {
    val (vm, _) = createViewModelHarness(themeMode = OasisThemeMode.AMOLED, seedProviderServer = false)
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_tab_diagnostics").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_tab_diagnostics").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("diagnostics_health_card").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("diagnostics_run_button").assertIsDisplayed()
    assertEquals(WorkspaceTab.DIAGNOSTICS, vm.uiState.value.activeTab)
  }
}
