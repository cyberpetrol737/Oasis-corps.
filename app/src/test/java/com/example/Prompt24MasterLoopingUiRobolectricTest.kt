package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.example.domain.model.AppSettings
import com.example.domain.model.AppVersionInfo
import com.example.domain.model.MasterLoopCompletionReport
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.MasterLoopRoadmap
import com.example.domain.model.MasterLoopSessionState
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.SystemReadiness
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTaskPriority
import com.example.ui.components.teams.MasterLoopDashboardPanel
import com.example.ui.screens.CreateTeamsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.state.TeamUiTab
import com.example.ui.state.TeamViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Robolectric Compose UI verification for Prompt 24 (Settings Master Looping toggle,
 * TeamExecutionMode chips, MasterLoopConfigPanel 3A-3E, Roadmap Review Gate,
 * Master Loop Dashboard, mid-loop steering, and Black / White / AMOLED theme coverage).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class Prompt24MasterLoopingUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var prefs: DataStorePreferencesStorage
  private lateinit var engine: TeamOrchestrationEngine
  private lateinit var teamViewModel: TeamViewModel

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.filesDir.resolve("datastore").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    val projectService =
      ProjectService(
        repository = projectRepo,
        fileService = fileService,
        archiveService = ProjectArchiveService(),
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
      )
    val vault = InMemoryCredentialVault()
    val providerService =
      ProviderService(RoomProviderRepository(db.providerDao(), vault), vault, ProviderAdapterRegistry(), auditLogger)
    prefs = DataStorePreferencesStorage(context)
    val presetManager =
      McpPresetManager(
        projectRepository = projectRepo,
        preferencesStorage = prefs,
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
        preferencesStorage = prefs,
      )

    runBlocking {
      providerService.createProvider(
        CreateProviderRequest(
          name = "TestML",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Primary",
              baseUrl = "https://api.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              enabled = true,
            ),
          rawApiKey = "sk-ui-ml",
          models =
            listOf(
              DraftModelInput(
                modelId = "hydrogen-4",
                displayName = "Hydrogen 4",
                isDefault = true,
                capabilities = listOf(ModelCapability.CODING),
              ),
            ),
        ),
      )
      projectService.createProject(
        CreateProjectRequest(
          name = "LoopProject",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        ),
      )
      engine.ensureDefaultTeam()
    }

    teamViewModel =
      TeamViewModel(
        teamEngine = engine,
        projectRepository = projectRepo,
        providerService = providerService,
        mcpPresetManager = presetManager,
        preferencesStorage = prefs,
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
    context.filesDir.resolve("datastore").deleteRecursively()
  }

  @Test
  fun `settings screen shows Master Looping enabled by default and toggles cleanly`() {
    var latestValue = true
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        SettingsScreen(
          settings = AppSettings(masterLoopingEnabled = true),
          versionInfo = AppVersionInfo("1.0", 1, "com.example.oasis"),
          readiness = SystemReadiness(storageReady = true),
          showResetConfirmation = false,
          bottomContentPadding = 0.dp,
          onSelectTheme = {},
          onToggleCompactDensity = {},
          onToggleConfirmDestructive = {},
          onSelectStartupDestination = {},
          onRequestReset = {},
          onDismissReset = {},
          onConfirmReset = {},
          onToggleMasterLooping = { latestValue = it },
        )
      }
    }

    composeTestRule.onNodeWithTag("settings_master_looping_switch").performScrollTo().assertIsDisplayed().assertIsOn()
    composeTestRule.onNodeWithTag("settings_master_looping_switch").performClick()
    composeTestRule.waitForIdle()
    assertFalse(latestValue)
  }

  @Test
  fun `create teams screen displays execution mode chips and MasterLoopConfigPanel with Option 1 feature seeding`() {
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        CreateTeamsScreen(
          teamViewModel = teamViewModel,
          confirmDestructiveActions = false,
          bottomContentPadding = 0.dp,
          onOpenProjectWorkspace = {},
          onOpenProviders = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("team_execution_mode_selector").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("team_mode_chip_standard_one_shot").assertIsDisplayed()
    composeTestRule.onNodeWithTag("team_mode_chip_master_looping").assertIsDisplayed()

    // Switch to Run & Board tab -> MasterLoopConfigPanel should be displayed since Master Looping is enabled by default
    composeTestRule.onNodeWithTag("teams_tab_monitor").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ml_config_panel").performScrollTo().assertIsDisplayed()

    // Switch to User-Defined planning and add a feature seed
    composeTestRule.onNodeWithTag("ml_planning_method_user_defined").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ml_add_feature_input").performScrollTo().performTextInput("Offline Queue")
    composeTestRule.onNodeWithTag("ml_add_feature_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    assertTrue(teamViewModel.uiState.value.masterLoopConfigDraft.userDefinedFeatures.any { it.title == "Offline Queue" })
  }

  @Test
  fun `master loop dashboard renders roadmap, completion report, and mid-loop controls on AMOLED theme`() {
    val session =
      TeamSession(
        id = "sess_dash_ui",
        teamId = "t1",
        teamName = "Alpha Squad",
        projectId = "p1",
        userPrompt = "Build notes",
        status = TeamSessionStatus.COMPLETED,
        activeCycleCount = 2,
        isMasterLooping = true,
        masterLoopState =
          MasterLoopSessionState(
            phase = MasterLoopPhase.COMPLETED,
            completionStatus = MasterLoopCompletionStatus.COMPLETED,
            roadmap =
              MasterLoopRoadmap(
                revision = 1,
                projectObjective = "Build notes",
                requirementsInterpretation = "Clean notes app",
                approvedByUser = true,
                features =
                  listOf(
                    RoadmapFeatureItem(
                      id = "f_ui_1",
                      title = "Rich Note Editor",
                      description = "Markdown editing",
                      origin = RoadmapFeatureOrigin.USER_REQUESTED,
                      status = RoadmapFeatureStatus.COMPLETED,
                    ),
                  ),
              ),
            completionReport =
              MasterLoopCompletionReport(
                completionStatus = MasterLoopCompletionStatus.COMPLETED,
                headline = "All planned features verified and complete.",
                verifiedCriteria = listOf("Unit tests passed"),
              ),
          ),
      )

    var addedTitle = ""
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        androidx.compose.foundation.lazy.LazyColumn {
          item {
            MasterLoopDashboardPanel(
              activeSession = session,
              onPauseSession = {},
              onResumeSession = {},
              onStopAll = {},
              onAddMidLoopFeature = { t, _, _ -> addedTitle = t },
              onDeferFeature = {},
              onSendHeadInstruction = {},
              onApproveAndStartRoadmap = {},
              onReviseRoadmap = { _, _ -> },
              onApproveMilestone = {},
              onToggleAutoResume = { _, _ -> },
            )
          }
        }
      }
    }

    composeTestRule.onNodeWithTag("master_loop_dashboard_panel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ml_overview_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ml_completion_report_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ml_feature_roadmap_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ml_mid_loop_controls_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("ml_midloop_add_feature_input").performScrollTo().performTextInput("Tags Filter")
    composeTestRule.onNodeWithTag("ml_midloop_add_feature_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(addedTitle == "Tags Filter")
  }
}
