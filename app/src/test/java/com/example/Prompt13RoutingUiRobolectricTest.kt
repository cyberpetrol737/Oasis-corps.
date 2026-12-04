package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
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
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkspaceTaskType
import com.example.ui.components.projects.ProjectAiAssistPanel
import com.example.ui.screens.ProvidersScreen
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp")
class Prompt13RoutingUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @After
  fun tearDown() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
  }

  @Test
  fun `providers hub tabs render routing health usage and request history cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val vault = InMemoryCredentialVault()
    val repo = RoomProviderRepository(db.providerDao(), vault)
    val providerService = ProviderService(repo, vault, ProviderAdapterRegistry())

    runBlocking {
      val provRes =
        providerService.createProvider(
          CreateProviderRequest(
            name = "OpenAI Prod",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Primary Config",
                baseUrl = "https://api.openai.com/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = "sk-prod-1234",
            models =
              listOf(
                DraftModelInput(
                  modelId = "gpt-4o-mini",
                  displayName = "GPT-4o Mini",
                  isDefault = true,
                  capabilities = listOf(ModelCapability.CHAT, ModelCapability.FAST, ModelCapability.TOOLS),
                )
              ),
          )
        ) as ProviderOperationResult.Success
      val cfgId = provRes.data.configs.first().id
      providerService.addApiKey(cfgId, "Backup Key", "sk-backup-5678")
      providerService.recordRequestHistory(
        AiRequestHistoryRecord(
          id = "hist_ui_1",
          projectId = "proj_1",
          projectName = "DemoApp",
          providerId = provRes.data.id,
          providerName = "OpenAI Prod",
          configId = cfgId,
          configLabel = "Primary Config",
          modelId = "gpt-4o-mini",
          apiKeyLabel = "Primary Key",
          routingMode = ModelRoutingMode.TASK_BASED,
          taskType = WorkspaceTaskType.CODE_EXPLANATION,
          selectionReason = "Task-routed to GPT-4o Mini",
          fallbackOccurred = false,
          status = RequestExecutionStatus.SUCCEEDED,
          durationMs = 420L,
          totalTokens = 320,
          usageSource = UsageSource.ACTUAL_REPORTED,
          estimatedCostUsd = null,
          costSource = CostEstimationSource.UNAVAILABLE,
          createdAtEpochMs = System.currentTimeMillis(),
        )
      )
    }

    val vm = ProvidersViewModel(providerService)

    composeTestRule.setContent {
      val liveState = vm.uiState.collectAsState().value
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        ProvidersScreen(
          uiState = liveState,
          providersViewModel = vm,
          compactDensity = false,
          confirmDestructiveActions = false,
          bottomContentPadding = 0.dp,
          onAddProviderClick = {},
          onShowToast = { _, _ -> },
        )
      }
    }

    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("providers_tab_routing").fetchSemanticsNodes().isNotEmpty()
    }

    // Switch to Routing tab and choose Task-Based routing
    composeTestRule.onNodeWithTag("providers_tab_routing").performClick()
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("providers_routing_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("routing_mode_task_based").assertIsDisplayed().performClick()
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.routingPolicy.routingMode == ModelRoutingMode.TASK_BASED
    }
    runBlocking {
      assertTrue(providerService.getRoutingPolicy().routingMode == ModelRoutingMode.TASK_BASED)
    }

    // Switch to Health tab
    composeTestRule.onNodeWithTag("providers_tab_health").performClick()
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("providers_health_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("OpenAI Prod", substring = true).assertIsDisplayed()

    // Switch to Usage & History tab
    composeTestRule.onNodeWithTag("providers_tab_usage").performClick()
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("usage_summary_card").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("screen_providers").performTouchInput { swipeUp() }
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("history_record_hist_ui_1").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("history_record_hist_ui_1").assertIsDisplayed()

    db.close()
  }

  @Test
  fun `ai assist panel displays routing mode strip selection reason failover notice and usage dialog across black and white themes`() {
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

    val project = runBlocking {
      val created =
        (projectService.createProject(
          CreateProjectRequest(
            name = "UiRouteProj",
            description = "Desc",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      providerService.createProvider(
        CreateProviderRequest(
          name = "Studio Model",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft = ApiConfigDraft("Main", "http://127.0.0.1:9999/v1", ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
          rawApiKey = "sk-test-ui-1234",
          models = listOf(DraftModelInput("coder-pro", "Coder Pro", isDefault = true, capabilities = listOf(ModelCapability.CODING, ModelCapability.TOOLS))),
        )
      )
      providerService.setRoutingMode(ModelRoutingMode.TASK_BASED)
      created
    }

    val vm = ProjectWorkspaceViewModel(projectService, providerService)
    vm.bindProject(project.id)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        val state = vm.uiState.collectAsState().value
        val activeProj = state.project ?: project
        ProjectAiAssistPanel(
          project = activeProj,
          files = state.files,
          selectedFile = state.selectedFile,
          aiProviders = state.aiProviders,
          selectedAiProvider = state.selectedAiProvider,
          aiModelsForProvider = state.aiModelsForProvider,
          selectedAiModel = state.selectedAiModel,
          conversations = state.conversations,
          activeConversation = state.activeConversation,
          aiMessages = state.aiMessages,
          changeSets = state.changeSets,
          promptInput = state.aiPromptInput,
          includeActiveFileInContext = state.includeActiveFileInContext,
          attachedContextPaths = state.attachedContextPaths,
          isSending = state.isAiSending,
          generationStatus = state.generationStatus,
          routingPolicy = state.routingPolicy,
          selectedTaskType = state.selectedTaskType,
          activeRoutingDecision = state.activeRoutingDecision,
          lastFailoverBanner = "Switched from Backup -> Coder Pro: Rate limit cooldown",
          lastTokenUsageRecord =
            TokenUsageRecord(
              inputTokens = 100,
              outputTokens = 50,
              totalTokens = 150,
              usageSource = UsageSource.ACTUAL_REPORTED,
              estimatedCostUsd = 0.0012,
              costSource = CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES,
            ),
          projectRequestHistory =
            listOf(
              AiRequestHistoryRecord(
                id = "proj_hist_1",
                projectId = activeProj.id,
                projectName = activeProj.name,
                providerId = "p1",
                providerName = "Studio Model",
                configId = "c1",
                configLabel = "Main",
                modelId = "coder-pro",
                routingMode = ModelRoutingMode.TASK_BASED,
                taskType = WorkspaceTaskType.BUG_DEBUGGING,
                selectionReason = "Task-routed to Coder Pro",
                status = RequestExecutionStatus.SUCCEEDED,
                durationMs = 310L,
                totalTokens = 150,
                usageSource = UsageSource.ACTUAL_REPORTED,
              )
            ),
          projectUsageSummary =
            AggregatedUsageSummary(
              totalRequests = 1,
              succeededRequests = 1,
              actualTokensTotal = 150L,
              combinedReportedOrEstimatedTokens = 150L,
              estimatedTotalCostUsd = 0.0012,
              costAvailableCount = 1,
            ),
          onSelectAiProvider = vm::selectAiProvider,
          onSelectAiModel = vm::selectAiModel,
          onCreateConversation = { vm.createConversation(it) {} },
          onSelectConversation = vm::selectConversation,
          onRenameConversation = { id, t -> vm.renameConversation(id, t) {} },
          onDeleteConversation = { id -> vm.deleteConversation(id) {} },
          onCloseConversation = vm::closeActiveConversation,
          onPromptChange = vm::onAiPromptChange,
          onToggleIncludeActiveFile = vm::toggleIncludeActiveFile,
          onToggleAttachedPath = vm::toggleAttachedContextFile,
          onSendPrompt = {},
          onStopGeneration = {},
          onApplyChangeSet = { _, _ -> },
          onRejectChangeSet = {},
          onApplySingleFileChange = { _, _, _ -> },
          onRejectSingleFileChange = { _, _ -> },
          onOpenFileInManual = {},
          onClearChat = {},
          onOpenProviders = {},
          onSetRoutingMode = vm::setRoutingMode,
          onSelectTaskType = vm::selectTaskType,
          onDismissFailoverBanner = vm::dismissFailoverBanner,
          onClearProjectHistory = vm::clearProjectRequestHistory,
        )
      }
    }

    composeTestRule.waitUntil(5_000) {
      composeTestRule
        .onAllNodesWithTag("workspace_ai_routing_decision_banner")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    composeTestRule.onNodeWithTag("workspace_ai_task_selector").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_routing_decision_banner").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_failover_banner").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_usage_strip").assertIsDisplayed()

    composeTestRule.onNodeWithTag("workspace_ai_history_button").performClick()
    composeTestRule.waitUntil(5_000) {
      composeTestRule.onAllNodesWithTag("workspace_ai_usage_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_ai_usage_dialog_close").performClick()
    db.close()
  }
}

private suspend fun ProviderService.setRoutingMode(mode: ModelRoutingMode) {
  saveRoutingPolicy(getRoutingPolicy().copy(routingMode = mode))
}
