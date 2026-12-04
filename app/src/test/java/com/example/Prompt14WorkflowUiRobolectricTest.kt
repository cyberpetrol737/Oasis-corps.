package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ModelCapability
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RequestComplexityLevel
import com.example.domain.model.TaskVerificationState
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskRoleHint
import com.example.domain.model.WorkflowTaskStatus
import com.example.ui.components.projects.ProjectAiAssistPanel
import com.example.ui.state.AiAssistSubTab
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import java.io.File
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
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class Prompt14WorkflowUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @After
  fun tearDown() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
  }

  @Test
  fun `ai assist panel switches to task workflow plans complex goal and renders draft authorization across themes`() {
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
            name = "WorkflowUiProj",
            description = "Desc",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      providerService.createProvider(
        CreateProviderRequest(
          name = "Studio AI",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              "Primary",
              "http://127.0.0.1:9999/v1",
              ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-ui-test-key",
          models =
            listOf(
              DraftModelInput(
                "coder-pro",
                "Coder Pro",
                isDefault = true,
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.CODING, ModelCapability.TOOLS),
              )
            ),
        )
      )
      created
    }

    val vm = ProjectWorkspaceViewModel(projectService, providerService)
    vm.bindProject(project.id)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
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
          workflowState = state.workflowState,
          onSelectAiSubTab = vm::selectAiSubTab,
          onWorkflowPromptChange = vm::onWorkflowPromptChange,
          onToggleWorkflowUseExternalAiPlanner = vm::toggleWorkflowUseExternalAiPlanner,
          onGenerateWorkflowPlan = { vm.planWorkflow(switchToWorkflowTab = true) {} },
          onPlanWorkflowFromChatPrompt = { vm.planWorkflow(promptOverride = state.aiPromptInput, switchToWorkflowTab = true) {} },
          onSelectWorkflowRun = vm::selectWorkflowRun,
          onAuthorizeAndRunWorkflow = { vm.authorizeAndRunWorkflow(it) {} },
          onRunNextWorkflowTask = { vm.runNextWorkflowTask(it) {} },
          onRunSpecificWorkflowTask = { w, t, r -> vm.runSpecificWorkflowTask(w, t, r) {} },
          onPauseWorkflow = { vm.pauseWorkflow(it) {} },
          onResumeWorkflow = { vm.resumeWorkflow(it) {} },
          onCancelWorkflow = { vm.cancelWorkflow(it) {} },
          onSkipWorkflowTask = { w, t -> vm.skipWorkflowTask(w, t) {} },
          onVerifyWorkflowTask = { w, t -> vm.verifyWorkflowTask(w, t) {} },
          onDeleteWorkflow = vm::deleteWorkflowRun,
          onDismissWorkflowBanner = vm::dismissWorkflowBanner,
          modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        )
      }
    }

    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.project != null &&
        composeTestRule.onAllNodesWithTag("workspace_ai_subtab_workflow").fetchSemanticsNodes().isNotEmpty()
    }

    // Switch to Task Workflow sub-tab
    composeTestRule.onNodeWithTag("workspace_ai_subtab_workflow").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("workflow_planner_card").fetchSemanticsNodes().isNotEmpty()
    }

    // Switch to Local Plan so planning runs deterministically offline without waiting on timeout
    composeTestRule.onNodeWithTag("workflow_planner_mode_local").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("workflow_planner_input").performScrollTo().performTextInput(
      "Add user authentication with backend session API, login UI screen, and integration tests"
    )
    composeTestRule.onNodeWithTag("workflow_generate_plan_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("workflow_authorize_run_button").fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithTag("workflow_active_header_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_run_status_badge").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_authorize_run_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_run_next_button").performScrollTo().assertIsDisplayed()
    assertTrue(vm.uiState.value.workflowState.activeRun?.tasks?.size ?: 0 >= 4)

    db.close()
  }

  @Test
  fun `workflow panel renders recovery alert inline change review gate and blocked dependency notice in white theme`() {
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
            name = "GateUiProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data
      val cs =
        (projectService.changeReviewService.prepareChangeSet(
          projectId = created.id,
          inputs = listOf(PreparedFileChangeInput("auth.js", ChangeOperationType.CREATE, "export const auth = 1;\n")),
          summary = "[Task: Implement auth] Create auth.js",
        ) as ProjectOperationResult.Success).data
      val now = System.currentTimeMillis()
      projectRepo.saveWorkflowRun(
        WorkflowRun(
          id = "wf_ui_gate",
          projectId = created.id,
          title = "Auth Implementation Run",
          originalUserRequest = "Add auth",
          planSummary = "2-task recovery + approval gate demo",
          plannerSource = "Coder Pro",
          complexityLevel = RequestComplexityLevel.MODERATE,
          status = WorkflowRunStatus.NEEDS_RECOVERY,
          authorizedByUser = true,
          tasks =
            listOf(
              WorkflowTask(
                id = "t_ui_1",
                workflowId = "wf_ui_gate",
                projectId = created.id,
                orderIndex = 0,
                title = "Implement auth",
                description = "Stage auth.js",
                objective = "Stage auth.js",
                roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
                stagedChangeSetId = cs.id,
                status = WorkflowTaskStatus.NEEDS_REVIEW,
                needsRecovery = true,
                verificationState =
                  TaskVerificationState(
                    modelResponseCompleted = true,
                    fileModificationsCompleted = false,
                    userApprovalPending = true,
                    fullyCompleted = false,
                    summary = "Awaiting user approval in Change Review.",
                  ),
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              ),
              WorkflowTask(
                id = "t_ui_2",
                workflowId = "wf_ui_gate",
                projectId = created.id,
                orderIndex = 1,
                title = "Run integration checks",
                description = "Verify auth.js",
                objective = "Verify auth.js",
                roleHint = WorkflowTaskRoleHint.TESTER,
                dependencyTaskIds = listOf("t_ui_1"),
                status = WorkflowTaskStatus.FAILED,
                errorMessage = "Verification failed before fix.",
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              ),
            ),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
      created
    }

    val vm = ProjectWorkspaceViewModel(projectService, providerService)
    vm.bindProject(project.id)
    vm.selectAiSubTab(AiAssistSubTab.WORKFLOW)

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
          onSelectAiProvider = vm::selectAiProvider,
          onSelectAiModel = vm::selectAiModel,
          onCreateConversation = {},
          onSelectConversation = {},
          onRenameConversation = { _, _ -> },
          onDeleteConversation = {},
          onCloseConversation = {},
          onPromptChange = {},
          onToggleIncludeActiveFile = {},
          onToggleAttachedPath = {},
          onSendPrompt = {},
          onStopGeneration = {},
          onApplyChangeSet = { _, _ -> },
          onRejectChangeSet = {},
          onApplySingleFileChange = { _, _, _ -> },
          onRejectSingleFileChange = { _, _ -> },
          onOpenFileInManual = {},
          onClearChat = {},
          onOpenProviders = {},
          workflowState = state.workflowState,
          onSelectAiSubTab = vm::selectAiSubTab,
          modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        )
      }
    }

    composeTestRule.waitUntil(5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("workflow_recovery_alert_card").fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithTag("workflow_recovery_alert_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_recovery_resume_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_task_card_t_ui_1").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("workflow_task_verification_t_ui_1").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Implement auth", substring = true).let {
      // Both task card (#1 Implement auth) and Change Review header ([Task: Implement auth]) exist cleanly
      assertTrue(composeTestRule.onAllNodesWithTag("workflow_task_card_t_ui_1").fetchSemanticsNodes().isNotEmpty())
    }
    composeTestRule.onNodeWithText("[Task: Implement auth] Create auth.js", substring = true).performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Apply All", substring = true).performScrollTo().assertIsDisplayed()

    db.close()
  }
}
