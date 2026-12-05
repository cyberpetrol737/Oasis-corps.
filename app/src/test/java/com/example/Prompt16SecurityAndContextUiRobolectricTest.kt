package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.CredentialInventoryService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.DataStorePreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AppSettings
import com.example.domain.model.AppVersionInfo
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ModelCapability
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.SystemReadiness
import com.example.ui.components.projects.ProjectAiAssistPanel
import com.example.ui.screens.SettingsScreen
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [36], qualifiers = "w400dp-h840dp")
class Prompt16SecurityAndContextUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @After
  fun tearDown() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
  }

  private fun settleUi() {
    composeTestRule.waitForIdle()
    shadowOf(Looper.getMainLooper()).idle()
    composeTestRule.waitForIdle()
  }

  @Test
  fun settingsSecurityHub_managesPermissionsCredentialsAuditLogs_withZeroPlaintextExposureAcrossThemes() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val vault = InMemoryCredentialVault()
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    val projectService =
      ProjectService(projectRepo, fileService, ProjectArchiveService(), permissionEngine, auditLogger, toolGateway)
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    val inventoryService = CredentialInventoryService(vault, providerRepo, projectRepo, auditLogger)

    val rawKey = "sk-ui-secret-key-9876543210"
    val rotatedKey = "sk-rotated-key-1122334455"

    runBlocking {
      projectService.createProject(
        CreateProjectRequest("SecSettingsProj", "desc", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      )
      val provRes =
        providerService.createProvider(
          CreateProviderRequest(
            name = "TestEndpoint",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft = ApiConfigDraft("Main", "http://127.0.0.1:9999", ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
            rawApiKey = rawKey,
            models = listOf(DraftModelInput("hydrogen-4", "Hydrogen 4", isDefault = true)),
          )
        )
      check(provRes is ProviderOperationResult.Success)
    }

    val prefs = DataStorePreferencesStorage(context)
    val settingsVm =
      SettingsViewModel(
        preferencesStorage = prefs,
        gitHubAuthService = null,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        credentialInventoryService = inventoryService,
        projectService = projectService,
      )

    composeTestRule.setContent {
      val settings by settingsVm.settings.collectAsState()
      val grants by settingsVm.permissionGrants.collectAsState()
      val creds by settingsVm.credentialInventory.collectAsState()
      val logs by settingsVm.auditLogs.collectAsState()
      val projects by settingsVm.availableProjects.collectAsState()
      val busy by settingsVm.isSecurityBusy.collectAsState()

      OasisTheme(themeMode = settings.themeMode) {
        SettingsScreen(
          settings = settings,
          versionInfo = AppVersionInfo("1.0", 1, "com.aistudio.oasiscorp.xvdqkp"),
          readiness = SystemReadiness(storageReady = true, configuredProvidersCount = 1, projectCount = 1),
          showResetConfirmation = false,
          bottomContentPadding = androidx.compose.ui.unit.Dp.Hairline,
          onSelectTheme = { settingsVm.setThemeMode(it) },
          onToggleCompactDensity = {},
          onToggleConfirmDestructive = {},
          onSelectStartupDestination = {},
          onRequestReset = {},
          onDismissReset = {},
          onConfirmReset = {},
          permissionGrants = grants,
          credentialInventory = creds,
          securityAuditLogs = logs,
          availableProjects = projects,
          vaultBackingLabel = settingsVm.vaultBackingLabel,
          isSecurityBusy = busy,
          onGrantOrUpdatePermission = { pt, pid, cap, projId, lvl, note ->
            settingsVm.grantOrUpdateScopedPermission(pt, pid, cap, projId, level = lvl, note = note)
          },
          onRevokePermission = { settingsVm.revokeScopedPermission(it) },
          onRefreshCredentials = { settingsVm.refreshCredentialInventory() },
          onRotateCredential = { sum, sec -> settingsVm.rotateVaultCredential(sum, sec) },
          onDeleteCredential = { settingsVm.deleteVaultCredential(it) },
          onClearSecurityAuditLogs = { settingsVm.clearSecurityAuditLogs() },
        )
      }
    }

    settleUi()

    // Verify all 3 themes switch cleanly with Security Hub present
    composeTestRule.onNodeWithTag("theme_chip_white").performScrollTo().performClick()
    settleUi()
    composeTestRule.onNodeWithTag("theme_chip_amoled").performScrollTo().performClick()
    settleUi()
    composeTestRule.onNodeWithTag("theme_chip_black").performScrollTo().performClick()
    settleUi()

    // Scroll LazyColumn to Security Hub & Add Rule
    composeTestRule.onNodeWithTag("screen_settings").performScrollToNode(hasTestTag("security_add_rule_button"))
    settleUi()
    composeTestRule.onNodeWithTag("security_add_rule_button").performClick()
    settleUi()
    composeTestRule.onNodeWithTag("security_add_rule_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("security_rule_save").performClick()
    settleUi()

    // Rule created and rendered
    assertTrue(composeTestRule.onAllNodesWithText("Modify Project Files").fetchSemanticsNodes().isNotEmpty())

    // Switch to Credentials tab and verify raw key never appears in UI
    composeTestRule.onNodeWithTag("screen_settings").performScrollToNode(hasTestTag("security_tab_credentials"))
    composeTestRule.onNodeWithTag("security_tab_credentials").performClick()
    settleUi()
    assertTrue(composeTestRule.onAllNodesWithText(rawKey, substring = true).fetchSemanticsNodes().isEmpty())
    assertTrue(composeTestRule.onAllNodesWithText("TestEndpoint", substring = true).fetchSemanticsNodes().isNotEmpty())

    // Rotate credential via dialog
    val credId = settingsVm.credentialInventory.value.first().credentialId
    composeTestRule.onNodeWithTag("screen_settings").performScrollToNode(hasTestTag("security_credential_rotate_$credId"))
    composeTestRule.onNodeWithTag("security_credential_rotate_$credId").performClick()
    settleUi()
    composeTestRule.onNodeWithTag("security_rotate_secret_input").performTextInput(rotatedKey)
    composeTestRule.onNodeWithTag("security_rotate_confirm").performClick()
    settleUi()
    assertTrue(composeTestRule.onAllNodesWithText(rotatedKey, substring = true).fetchSemanticsNodes().isEmpty())
    assertEquals(rotatedKey, runBlocking { vault.readApiKey(credId) })

    // Switch to Audit Log tab and verify logged events
    composeTestRule.onNodeWithTag("screen_settings").performScrollToNode(hasTestTag("security_tab_audit"))
    composeTestRule.onNodeWithTag("security_tab_audit").performClick()
    settleUi()
    assertTrue(composeTestRule.onAllNodesWithText("Credential", substring = true).fetchSemanticsNodes().isNotEmpty())

    db.close()
  }

  @Test
  fun workspaceAiAssist_displaysHydrogen4ContextBudgetBreakdown_andInteractiveApprovalPrompt() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val vault = InMemoryCredentialVault()
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    val projectService =
      ProjectService(projectRepo, fileService, ProjectArchiveService(), permissionEngine, auditLogger, toolGateway)
    val providerService =
      ProviderService(RoomProviderRepository(db.providerDao(), vault), vault, ProviderAdapterRegistry(), auditLogger)

    val project =
      runBlocking {
        val created =
          projectService.createProject(
            CreateProjectRequest("BudgetUiProj", "App", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
          ) as ProjectOperationResult.Success
        providerService.createProvider(
          CreateProviderRequest(
            name = "HydrogenProvider",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft = ApiConfigDraft("Main", "http://127.0.0.1:9999", ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
            rawApiKey = "sk-h4-ui-123456",
            models =
              listOf(
                DraftModelInput(
                  modelId = "hydrogen-4",
                  displayName = "Hydrogen 4",
                  capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
                  contextWindowTokens = 1_000_000,
                  isDefault = true,
                )
              ),
          )
        )
        created.data
      }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
      )
    vm.bindProject(project.id)

    composeTestRule.setContent {
      val uiState by vm.uiState.collectAsState()
      val activeProj = uiState.project
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        if (activeProj != null) {
          androidx.compose.foundation.layout.Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
          ) {
            ProjectAiAssistPanel(
              project = activeProj,
              files = uiState.files,
              selectedFile = uiState.selectedFile,
              aiProviders = uiState.aiProviders,
              selectedAiProvider = uiState.selectedAiProvider,
              aiModelsForProvider = uiState.aiModelsForProvider,
              selectedAiModel = uiState.selectedAiModel,
              conversations = uiState.conversations,
              activeConversation = uiState.activeConversation,
              aiMessages = uiState.aiMessages,
              changeSets = uiState.changeSets,
              promptInput = uiState.aiPromptInput,
              includeActiveFileInContext = uiState.includeActiveFileInContext,
              attachedContextPaths = uiState.attachedContextPaths,
              isSending = uiState.isAiSending,
              generationStatus = uiState.generationStatus,
              onSelectAiProvider = vm::selectAiProvider,
              onSelectAiModel = vm::selectAiModel,
              onCreateConversation = { vm.createConversation(it) {} },
              onSelectConversation = vm::selectConversation,
              onRenameConversation = { id, t -> vm.renameConversation(id, t) {} },
              onDeleteConversation = { vm.deleteConversation(it) {} },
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
              routingPolicy = uiState.routingPolicy,
              selectedTaskType = uiState.selectedTaskType,
              activeRoutingDecision = uiState.activeRoutingDecision,
              contextBudget = uiState.contextBudget,
              pendingApprovals = uiState.pendingApprovals,
              onApprovePendingAction = vm::approvePendingAction,
              onDenyPendingAction = vm::denyPendingAction,
            )
          }
        }
      }
    }

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.project != null && vm.uiState.value.contextBudget != null
    }
    settleUi()

    // 1. Verify 1M Context Budget bar renders & opens itemized modal
    composeTestRule.onNodeWithTag("workspace_ai_context_budget_bar").performScrollTo().assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("/ 1M", substring = true).fetchSemanticsNodes().isNotEmpty())
    composeTestRule.onNodeWithTag("workspace_ai_context_budget_bar").performClick()
    settleUi()
    composeTestRule.onNodeWithTag("workspace_ai_context_budget_modal").assertIsDisplayed()
    composeTestRule.onNodeWithText("Reserved Output Completion", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_context_budget_modal_close").performClick()
    settleUi()

    // 2. Interactive Pending Approval Card: request approval, approve for project, verify persisted grant
    val aiPrincipal = CallerPrincipal.aiModel("prov", "cfg", "hydrogen-4", "Hydrogen 4")
    val approvalDeferred =
      kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).async {
        permissionEngine.requestUserApproval(
          projectId = project.id,
          principal = aiPrincipal,
          capability = OasisCapability.DELETE_PROJECT_FILES,
          toolName = "delete_file",
          actionTitle = "Stage deletion of old.js",
          argumentsSummary = "path=old.js",
        )
      }

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      shadowOf(Looper.getMainLooper()).idle()
      vm.uiState.value.pendingApprovals.isNotEmpty()
    }
    settleUi()
    val reqId = vm.uiState.value.pendingApprovals.first().id
    composeTestRule.onNodeWithTag("workspace_pending_approval_card_$reqId").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("approval_allow_project_$reqId").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      approvalDeferred.isCompleted
    }

    val approved = runBlocking { approvalDeferred.await() }
    assertTrue(approved)
    runBlocking {
      val decision = permissionEngine.authorize(aiPrincipal, OasisCapability.DELETE_PROJECT_FILES, project.id)
      assertTrue(decision is AuthorizationDecision.Allowed)
    }

    db.close()
  }
}
