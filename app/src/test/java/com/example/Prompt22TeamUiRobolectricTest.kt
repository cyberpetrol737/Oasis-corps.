package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.DataStorePreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.teams.TeamOrchestrationEngine
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.DiffLine
import com.example.domain.model.DiffLineType
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.domain.model.TeamFileConflict
import com.example.domain.model.TeamFinalReport
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamUsageSummary
import com.example.domain.model.TeamVerificationFinding
import com.example.domain.model.TeamVerificationSummary
import com.example.ui.components.teams.TeamFilesAndConflictsPanel
import com.example.ui.components.teams.TeamUsageAndReportPanel
import com.example.ui.screens.CreateTeamsScreen
import com.example.ui.state.TeamUiTab
import com.example.ui.state.TeamViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Robolectric Compose UI verification for Prompt 22 (Create Teams Builder,
 * exact 2-member default template, multi-role + duplicate-model member creation,
 * pre-run cost confirmation, conflict resolution UI, verification/final report,
 * and Black / White / AMOLED themes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class Prompt22TeamUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerService: ProviderService
  private lateinit var projectService: ProjectService
  private lateinit var engine: TeamOrchestrationEngine
  private lateinit var teamViewModel: TeamViewModel

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    projectService =
      ProjectService(
        repository = projectRepo,
        fileService = fileService,
        archiveService = ProjectArchiveService(),
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
      )
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    val presetManager =
      McpPresetManager(
        projectRepository = projectRepo,
        preferencesStorage = DataStorePreferencesStorage(context),
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
        appContext = context,
        fileService = fileService,
      )
    engine =
      TeamOrchestrationEngine(
        projectRepository = projectRepo,
        fileService = fileService,
        changeReviewService = projectService.changeReviewService,
        providerService = providerService,
        permissionEngine = permissionEngine,
        toolGateway = toolGateway,
        motherManager = presetManager.motherManager,
        auditLogger = auditLogger,
      )

    runBlocking {
      providerService.createProvider(
        CreateProviderRequest(
          name = "TestAI",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Primary",
              baseUrl = "https://api.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              enabled = true,
            ),
          rawApiKey = "sk-ui-test",
          models =
            listOf(
              DraftModelInput(
                modelId = "hydrogen-4",
                displayName = "Hydrogen 4",
                isDefault = true,
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.CODING, ModelCapability.REASONING),
                inputCostPer1MTokensUsd = 2.0,
                outputCostPer1MTokensUsd = 6.0,
              )
            ),
        )
      )
      projectService.createProject(
        CreateProjectRequest(
          name = "OasisDemo",
          description = "Demo project",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      )
      engine.ensureDefaultTeam()
    }

    teamViewModel =
      TeamViewModel(
        teamEngine = engine,
        projectRepository = projectRepo,
        providerService = providerService,
        mcpMothershipManager = null,
        mcpPresetManager = presetManager,
      )
  }

  @After
  fun tearDown() {
    teamViewModel.cancelForTest()
    ShadowLooper.idleMainLooper()
    runBlocking {
      engine.shutdownAndAwait()
    }
    ShadowLooper.idleMainLooper()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  @Test
  fun createTeamsScreen_rendersExactTwoDefaultMembers_addsMultiRoleMember_andPreparesCostConfirmation() {
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        CreateTeamsScreen(
          teamViewModel = teamViewModel,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onOpenProjectWorkspace = {},
          onOpenProviders = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_create_teams").assertIsDisplayed()
    composeTestRule.onNodeWithTag("team_builder_panel").assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("Team Members (2)").fetchSemanticsNodes().isNotEmpty())

    // Add a multi-role member reusing the same Hydrogen 4 model
    composeTestRule.onNodeWithTag("teams_add_member_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("team_member_editor_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("member_editor_name_input").performTextInput("Sec + Plan")
    composeTestRule.onNodeWithTag("member_role_chip_planner").performClick()
    composeTestRule.onNodeWithTag("member_role_chip_pentester").performClick()
    composeTestRule.onNodeWithTag("member_editor_save_button").performClick()
    composeTestRule.waitForIdle()

    assertTrue(composeTestRule.onAllNodesWithText("Team Members (3)").fetchSemanticsNodes().isNotEmpty())

    // Switch to Run & Board tab, enter prompt, prepare run -> shows Pre-Run Cost Confirmation card
    composeTestRule.onNodeWithTag(TeamUiTab.MONITOR.testTag).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("teams_goal_prompt_input").performTextInput("Build accessible counter")
    composeTestRule.onNodeWithTag("teams_prepare_run_button").performScrollTo().performClick()
    try {
      composeTestRule.waitUntil(timeoutMillis = 5_000L) {
        ShadowLooper.idleMainLooper()
        teamViewModel.uiState.value.activeSession?.status == TeamSessionStatus.AWAITING_APPROVAL &&
          !teamViewModel.uiState.value.isBusy
      }
    } catch (e: Throwable) {
      val s = teamViewModel.uiState.value
      throw AssertionError(
        "Timed out waiting for AWAITING_APPROVAL. busy=${s.isBusy}, banner=${s.statusBanner}, err=${s.statusIsError}, prompt='${s.promptInput}', activeStatus=${s.activeSession?.status}, sessions=${s.sessionsForProject.size}, team=${s.selectedTeam?.id}, members=${s.selectedTeam?.members?.size}, proj=${s.selectedProject?.id}",
        e,
      )
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("teams_cost_confirm_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("teams_confirm_launch_button").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun conflictsAndReportPanels_renderAcrossWhiteAndAmoledThemes_andDispatchConflictResolution() {
    var resolvedChoice: com.example.domain.model.TeamConflictResolution? = null
    val session =
      TeamSession(
        id = "sess_ui_1",
        teamId = "team_1",
        teamName = "Audit Squad",
        projectId = "proj_ui_1",
        userPrompt = "Fix bugs cleanly",
        status = TeamSessionStatus.COMPLETED,
        conflicts =
          listOf(
            TeamFileConflict(
              id = "conf_1",
              sessionId = "sess_ui_1",
              projectId = "proj_ui_1",
              path = "src/App.kt",
              taskId = "t1",
              proposingMemberId = "m1",
              proposingMemberName = "Coder",
              baseContentHash = "oldhash",
              currentWorkspaceHash = "newhash",
              currentWorkspaceContent = "val x = 1",
              proposedContent = "val x = 2",
              operation = ChangeOperationType.MODIFY,
              reason = "Concurrent edit detected",
              diffLines =
                listOf(
                  DiffLine(DiffLineType.REMOVED, "val x = 1", 1, null),
                  DiffLine(DiffLineType.ADDED, "val x = 2", null, 1),
                ),
            )
          ),
        verificationSummary =
          TeamVerificationSummary(
            implementerCompleted = true,
            debuggerReviewed = true,
            debuggerPassed = true,
            independentPeerVerification = true,
            findings =
              listOf(
                TeamVerificationFinding(
                  id = "f1",
                  taskId = "t2",
                  reviewerMemberId = "m2",
                  reviewerName = "Debugger",
                  reviewerRole = TeamRole.DEBUGGER,
                  passed = true,
                  severityLabel = "PASSED",
                  isVerifiedEvidence = true,
                  summary = "Independent diagnostics passed",
                )
              ),
          ),
        usageSummary = TeamUsageSummary(totalRequests = 3, totalActualTokens = 450L),
        finalReport =
          TeamFinalReport(
            sessionId = "sess_ui_1",
            projectId = "proj_ui_1",
            headline = "Audit Squad completed 2/2 tasks",
            userGoalSummary = "Fix bugs cleanly",
            completedTaskCount = 2,
            totalTaskCount = 2,
            modifiedFiles = listOf("src/App.kt"),
            honestyNotes = listOf("Staged changes require Change Review acceptance."),
          ),
      )

    var showReportPanel by mutableStateOf(false)
    composeTestRule.setContent {
      if (!showReportPanel) {
        OasisTheme(themeMode = OasisThemeMode.WHITE) {
          TeamFilesAndConflictsPanel(
            activeSession = session,
            onResolveConflict = { _, res -> resolvedChoice = res },
            onOpenProjectWorkspace = {},
          )
        }
      } else {
        OasisTheme(themeMode = OasisThemeMode.AMOLED) {
          TeamUsageAndReportPanel(activeSession = session)
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("team_conflict_card_conf_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("conflict_keep_conf_1").performScrollTo().performClick()
    assertEquals(com.example.domain.model.TeamConflictResolution.KEEP_CURRENT, resolvedChoice)

    showReportPanel = true
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("teams_verification_summary_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("teams_final_report_card").assertIsDisplayed()
    composeTestRule.onNodeWithText("Audit Squad completed 2/2 tasks").assertIsDisplayed()
  }
}
