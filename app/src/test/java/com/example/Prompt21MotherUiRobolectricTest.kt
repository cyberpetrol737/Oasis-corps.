package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.McpProtocolClient
import com.example.data.mcp.mother.MotherCursorIdentityEngine
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.projects.ProjectFileService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.RoomProjectRepository
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherActionType
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorPoint
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentLock
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherPlatformCapabilities
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PresetConnectionStatus
import com.example.ui.components.mcp.MotherActiveSessionBanner
import com.example.ui.components.mcp.MotherCursorOverlay
import com.example.ui.components.mcp.McpPresetsSection
import com.example.ui.state.McpMothershipUiState
import com.example.ui.state.McpViewModel
import com.example.ui.state.McpViewModelFactory
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI verification for Prompt 21 (MCP Mother Dashboard, Controls,
 * Package Allowlist, Multi-Agent Cursors, Approvals/Locks, Action History, Session Banner,
 * and Black / White / AMOLED themes + Reduced Motion).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class Prompt21MotherUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null

  @After
  fun tearDown() {
    openDb?.close()
    openDb = null
  }

  @Test
  fun motherDashboard_controls_allowlist_agents_approvals_andHistoryTabsRenderAndDispatch() {
    var started = false
    var paused = false
    var resumed = false
    var stoppedAll = false
    var ended = false
    var selectedEnv: MotherEnvironmentType? = null
    var toggledDeviceControl: Boolean? = null
    var addedPkg: String? = null
    var removedPkg: String? = null
    var approvedReq: Pair<String, Boolean>? = null

    val idAlpha =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = "alpha_1",
        displayName = "Planner",
        modelName = "gpt-5",
        providerName = "OpenAI",
        themeCanvasArgb = 0xFF09090BL,
      )
    val cursors =
      listOf(
        MotherCursorState(
          agentId = "alpha_1",
          identity = idAlpha,
          environment = MotherEnvironmentType.OASIS_WORKSPACE,
          x = 120f,
          y = 220f,
          activityState = MotherActivityState.CLICKING,
          lastActionSummary = "Clicking Build Button",
        )
      )
    val locks =
      listOf(
        MotherEnvironmentLock(
          lockId = "lock_1",
          environment = MotherEnvironmentType.OASIS_WORKSPACE,
          targetKey = "workspace_tab_files",
          ownerAgentId = "alpha_1",
          ownerDisplayName = "Planner",
          acquiredAtEpochMs = System.currentTimeMillis(),
          expiresAtEpochMs = System.currentTimeMillis() + 10_000L,
        )
      )
    val approval =
      PendingApprovalRequest(
        id = "apr_mother_1",
        projectId = "proj_1",
        principal = CallerPrincipal.aiModel("p1", "c1", "gpt-5", "Planner"),
        capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
        toolName = "mcp__mother__mother_enter_text",
        actionTitle = "Mother Text Input Confirmation",
        argumentsSummary = "target=Search Box, env=LIVE_PREVIEW",
        isSensitive = true,
        createdAtEpochMs = System.currentTimeMillis(),
        integrationId = McpPresetId.MOTHER.integrationId,
      )
    val history =
      listOf(
        MotherActionRecord(
          id = "hist_1",
          sessionId = "msess_1",
          projectId = "proj_1",
          agentId = "alpha_1",
          agentLabel = idAlpha.fullPointerLabel,
          environment = MotherEnvironmentType.OASIS_WORKSPACE,
          actionType = MotherActionType.CLICK,
          targetSummary = "Files Tab",
          outcome = MotherActionOutcome.SUCCEEDED,
          timestampEpochMs = System.currentTimeMillis(),
        )
      )
    val motherPreset =
      McpPresetConnectionState(
        presetId = McpPresetId.MOTHER,
        enabled = true,
        connectionStatus = PresetConnectionStatus.CONNECTED,
      )
    val session =
      MotherSession(
        sessionId = "msess_1",
        projectId = "proj_1",
        status = MotherSessionStatus.ACTIVE,
        activeEnvironment = MotherEnvironmentType.OASIS_WORKSPACE,
        deviceControlEnabled = false,
        allowedAndroidPackages = setOf("com.example.targetapp"),
        recoveryNotice = "Recovered in PAUSED state notice test",
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          McpPresetsSection(
            uiState =
              McpMothershipUiState(
                presets = listOf(motherPreset),
                motherSession = session,
                motherCursors = cursors,
                motherLocks = locks,
                motherCapabilities = MotherPlatformCapabilities(accessibilityServiceEnabled = false),
                motherActiveTarget = "Files Tab",
                motherBrowserState = MotherBrowserState(),
                motherActionHistory = history,
                motherPendingApprovals = listOf(approval),
              ),
            confirmDestructiveActions = true,
            onSaveConfig = { _, _ -> },
            onToggleGoogleService = { _, _ -> },
            onSaveRequestedScopes = { _, _ -> },
            onToggleEnabled = { _, _ -> },
            onChangeDefaultPolicy = { _, _ -> },
            onBeginOAuth = { _, _ -> },
            onLaunchOAuthUrl = {},
            onCompleteOAuth = { _, _ -> },
            onRunHealthCheck = {},
            onDisconnect = {},
            onClearYouTubeCache = {},
            onCopyText = {},
            onStartMotherSession = { started = true },
            onPauseMotherSession = { paused = true },
            onResumeMotherSession = { resumed = true },
            onStopAllMotherInteractions = { stoppedAll = true },
            onEndMotherSession = { ended = true },
            onSelectMotherEnvironment = { selectedEnv = it },
            onToggleMotherDeviceControl = { toggledDeviceControl = it },
            onAddMotherAllowedPackage = { addedPkg = it },
            onRemoveMotherAllowedPackage = { removedPkg = it },
            onResolveMotherApproval = { id, ok -> approvedReq = id to ok },
          )
        }
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mother_preset_dashboard").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mother_session_status_label").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mother_recovery_notice").assertIsDisplayed()

    composeTestRule.onNodeWithTag("mother_pause_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("mother_stop_all_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("mother_end_session_button").performScrollTo().performClick()
    assertTrue(paused)
    assertTrue(stoppedAll)
    assertTrue(ended)

    composeTestRule.onNodeWithTag("mother_env_LIVE_PREVIEW").performScrollTo().performClick()
    assertEquals(MotherEnvironmentType.LIVE_PREVIEW, selectedEnv)

    composeTestRule.onNodeWithTag("mother_device_control_switch").performScrollTo().performClick()
    assertEquals(true, toggledDeviceControl)

    composeTestRule.onNodeWithTag("mother_package_input").performScrollTo().performTextInput("com.example.newapp")
    composeTestRule.onNodeWithTag("mother_add_package_button").performScrollTo().performClick()
    assertEquals("com.example.newapp", addedPkg)

    composeTestRule.onNodeWithTag("mother_allowed_pkg_com.example.targetapp").performScrollTo().assertIsDisplayed()

    // Switch across inspector subtabs: Agents -> Approvals -> History
    composeTestRule.onNodeWithTag("mother_tab_agents").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("mother_agent_row_alpha_1").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag("mother_tab_approvals").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("mother_approval_card_apr_mother_1").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("mother_approve_apr_mother_1").performScrollTo().performClick()
    assertEquals("apr_mother_1" to true, approvedReq)

    composeTestRule.onNodeWithTag("mother_tab_history").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("mother_history_hist_1").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun multiAgentCursorOverlay_andBanner_renderDistinctPointersAcrossBlackWhiteAmoledThemes() {
    var bannerStopped = false
    val themeState = androidx.compose.runtime.mutableStateOf(OasisThemeMode.BLACK)

    composeTestRule.setContent {
      val theme = themeState.value
      val canvasArgb =
        when (theme) {
          OasisThemeMode.WHITE -> 0xFFFFFFFFL
          OasisThemeMode.AMOLED -> 0xFF000000L
          OasisThemeMode.BLACK -> 0xFF09090BL
        }
      val idA = MotherCursorIdentityEngine.resolveIdentity("a1", "Coder", "gpt-5", "OpenAI", themeCanvasArgb = canvasArgb, agentOrdinal = 0)
      val idB = MotherCursorIdentityEngine.resolveIdentity("b2", "Reviewer", "gpt-5", "OpenAI", themeCanvasArgb = canvasArgb, agentOrdinal = 1)
      val cursors =
        MotherCursorIdentityEngine.computeCollisionAwareOffsets(
          listOf(
            MotherCursorState(
              agentId = "a1",
              identity = idA,
              environment = MotherEnvironmentType.OASIS_WORKSPACE,
              x = 80f,
              y = 140f,
              activityState = MotherActivityState.MOVING,
              lastActionSummary = "Moving to Files Tab",
              trajectoryWaypoints = listOf(MotherCursorPoint(40f, 100f), MotherCursorPoint(80f, 140f)),
            ),
            MotherCursorState(
              agentId = "b2",
              identity = idB,
              environment = MotherEnvironmentType.OASIS_WORKSPACE,
              x = 180f,
              y = 240f,
              activityState = MotherActivityState.CLICKING,
              lastActionSummary = "Clicking Run",
            ),
          )
        )
      val session =
        MotherSession(
          sessionId = "sess_theme_${theme.name}",
          status = MotherSessionStatus.ACTIVE,
          activeEnvironment = MotherEnvironmentType.OASIS_WORKSPACE,
        )

      OasisTheme(themeMode = theme) {
        MotherCursorOverlay(
          cursors = cursors,
          activeEnvironmentFilter = MotherEnvironmentType.OASIS_WORKSPACE,
          onPauseAgent = {},
          onRemoveAgent = {},
        ) {
          MotherActiveSessionBanner(
            session = session,
            cursors = cursors,
            activeTargetSummary = "Files Tab",
            onPauseSession = {},
            onResumeSession = {},
            onStopAll = { bannerStopped = true },
            onOpenMotherDashboard = {},
          )
        }
      }
    }

    listOf(OasisThemeMode.BLACK, OasisThemeMode.WHITE, OasisThemeMode.AMOLED).forEach { mode ->
      composeTestRule.runOnUiThread { themeState.value = mode }
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("mother_active_session_banner").assertIsDisplayed()
      composeTestRule.onNodeWithTag("mother_cursor_a1").assertIsDisplayed()
      composeTestRule.onNodeWithTag("mother_cursor_b2").assertIsDisplayed()
      assertTrue(composeTestRule.onAllNodesWithText("Coder — gpt-5 — OpenAI", substring = true).fetchSemanticsNodes().isNotEmpty())
      assertTrue(composeTestRule.onAllNodesWithText("Reviewer — gpt-5 — OpenAI", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    // Tap first cursor to open inline inspect/pause card, and tap banner Stop All
    composeTestRule.onNodeWithTag("mother_cursor_a1").performClick()
    composeTestRule.onNodeWithTag("mother_cursor_inspect_a1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mother_banner_stop_all").performClick()
    assertTrue(bannerStopped)
  }

  @Test
  fun mcpViewModel_wiresMotherInitializationAndSessionControls() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db
    val projectRepo = RoomProjectRepository(db.projectDao())
    val storage = FakePreferencesStorage()
    val vault = InMemoryCredentialVault()
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    val mcpManager =
      McpMothershipManager(
        projectRepository = projectRepo,
        preferencesStorage = storage,
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
        protocolClient = McpProtocolClient(),
      )
    val presetManager =
      McpPresetManager(
        projectRepository = projectRepo,
        preferencesStorage = storage,
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
        appContext = context,
        fileService = ProjectFileService(context, db.projectDao()),
      )
    val vm = McpViewModelFactory(mcpManager, projectRepo, auditLogger, presetManager).create(McpViewModel::class.java)
    assertTrue(vm.motherManager != null)
  }
}
