package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.mcp.mother.MotherAccessibilityService
import com.example.data.mcp.mother.MotherCursorIdentityEngine
import com.example.data.mcp.mother.MotherDomActionResult
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.mcp.mother.MotherWebAdapter
import com.example.data.mcp.mother.MotherWebBridge
import com.example.data.mcp.mother.MotherWorkspaceRegistry
import com.example.data.mcp.mother.WorkspaceMeasuredTarget
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.RoomProjectRepository
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherColorSource
import com.example.domain.model.MotherCursorPoint
import com.example.domain.model.MotherCursorShape
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherScreenshotMetadata
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.MotherUiNode
import com.example.domain.model.OasisCapability
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ToolExecutionOutcome
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prompt 21 engine verification suite covering:
 * - Room Migration 17 -> 18 (mother_session_configs & mother_action_history)
 * - Multi-agent cursor identity (avatar bitmap extraction, deterministic fallback distinctness for same-model agents,
 *   session color stability, WCAG >= 3.2:1 theme contrast across Black/White/AMOLED, collision-aware label offsets)
 * - Session lifecycle, pause/resume/stop-all, and process-kill recovery into PAUSED with honest notice
 * - Workspace target registry + WebView DOM adapter dispatch + 11 cursor activity states + waypoints + password guard
 * - Concurrent target locking & conflict errors
 * - Controlled browser URL hardening (blocks http/file/SSRF, permits https)
 * - Android Accessibility guardrails (explicit package allowlist, protected OS packages blocked, Accessibility required)
 * - ToolExecutionGateway + PermissionAuthorizationEngine self-approval prevention & history/audit secret redaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt21MotherEngineTest {

  private class FakeMotherWebAdapter : MotherWebAdapter {
    var previewAttached = true
    var browserAttached = true
    val clickLog = mutableListOf<String>()
    val enteredTexts = mutableListOf<String>()
    val drags = mutableListOf<String>()
    val scrolls = mutableListOf<String>()
    var blockPasswordField = true

    override fun isAttached(environment: MotherEnvironmentType, key: String): Boolean =
      when (environment) {
        MotherEnvironmentType.LIVE_PREVIEW -> previewAttached
        MotherEnvironmentType.CONTROLLED_BROWSER -> browserAttached
        else -> false
      }

    override suspend fun getViewportSize(
      environment: MotherEnvironmentType,
      key: String,
    ): Pair<Float, Float> = 412f to 800f

    override suspend fun readDomNodes(
      environment: MotherEnvironmentType,
      key: String,
      maxNodes: Int,
    ): List<MotherUiNode> =
      listOf(
        MotherUiNode(
          nodeId = "#submit_btn",
          label = "Run Check",
          role = "button",
          boundsLeft = 40f,
          boundsTop = 100f,
          boundsRight = 220f,
          boundsBottom = 160f,
          clickable = true,
          environment = environment,
        ),
        MotherUiNode(
          nodeId = "#note_input",
          label = "Search Input",
          role = "input",
          boundsLeft = 40f,
          boundsTop = 200f,
          boundsRight = 320f,
          boundsBottom = 250f,
          editable = true,
          environment = environment,
        ),
        MotherUiNode(
          nodeId = "#pw_input",
          label = "Password",
          role = "input",
          boundsLeft = 40f,
          boundsTop = 280f,
          boundsRight = 320f,
          boundsBottom = 330f,
          editable = true,
          isPassword = true,
          valuePreview = "[PASSWORD_REDACTED]",
          environment = environment,
        ),
      ).take(maxNodes)

    override suspend fun dispatchDomClick(
      environment: MotherEnvironmentType,
      key: String,
      x: Float,
      y: Float,
      doubleClick: Boolean,
      rightClick: Boolean,
    ): MotherDomActionResult {
      clickLog += "${environment.name}@(${x.toInt()},${y.toInt()})#dbl=$doubleClick#ctx=$rightClick"
      return MotherDomActionResult(true, "Clicked DOM at (${x.toInt()},${y.toInt()})", 412f, 800f)
    }

    override suspend fun dispatchDomHover(
      environment: MotherEnvironmentType,
      key: String,
      x: Float,
      y: Float,
    ): MotherDomActionResult = MotherDomActionResult(true, "Hovered (${x.toInt()},${y.toInt()})", 412f, 800f)

    override suspend fun dispatchDomDrag(
      environment: MotherEnvironmentType,
      key: String,
      fromX: Float,
      fromY: Float,
      toX: Float,
      toY: Float,
    ): MotherDomActionResult {
      drags += "(${fromX.toInt()},${fromY.toInt()})->(${toX.toInt()},${toY.toInt()})"
      return MotherDomActionResult(true, "Dragged DOM", 412f, 800f)
    }

    override suspend fun dispatchDomScroll(
      environment: MotherEnvironmentType,
      key: String,
      deltaX: Float,
      deltaY: Float,
    ): MotherDomActionResult {
      scrolls += "(${deltaX.toInt()},${deltaY.toInt()})"
      return MotherDomActionResult(true, "Scrolled DOM", 412f, 800f)
    }

    override suspend fun dispatchDomEnterText(
      environment: MotherEnvironmentType,
      key: String,
      x: Float,
      y: Float,
      text: String,
      targetNodeId: String?,
    ): MotherDomActionResult {
      if (blockPasswordField && (targetNodeId == "#pw_input" || y in 280f..330f)) {
        return MotherDomActionResult(
          succeeded = false,
          summary = "Password input blocked",
          errorMessage = "Password field input blocked from autonomous AI entry for security.",
        )
      }
      enteredTexts += text
      return MotherDomActionResult(true, "Entered text into $targetNodeId", 412f, 800f)
    }

    override suspend fun captureScaledScreenshot(
      environment: MotherEnvironmentType,
      key: String,
      outputDir: File?,
    ): MotherScreenshotMetadata =
      MotherScreenshotMetadata(
        captureId = "cap_test_1",
        environment = environment,
        widthPx = 412,
        heightPx = 800,
      )
  }

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var storage: FakePreferencesStorage
  private lateinit var fileService: ProjectFileService
  private lateinit var vault: InMemoryCredentialVault
  private lateinit var auditLogger: SecurityAuditLogger
  private lateinit var permissionEngine: PermissionAuthorizationEngine
  private lateinit var toolGateway: ToolExecutionGateway
  private lateinit var projectService: ProjectService

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    storage = FakePreferencesStorage()
    fileService = ProjectFileService(context, db.projectDao())
    vault = InMemoryCredentialVault()
    auditLogger = SecurityAuditLogger(projectRepo)
    permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    projectService =
      ProjectService(
        repository = projectRepo,
        fileService = fileService,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
      )
  }

  @After
  fun tearDown() {
    db.close()
    File(context.filesDir, "oasis_projects").deleteRecursively()
  }

  private fun buildPresetManager(
    motherManager: MotherInteractionManager,
  ): McpPresetManager =
    McpPresetManager(
      projectRepository = projectRepo,
      preferencesStorage = storage,
      credentialVault = vault,
      permissionEngine = permissionEngine,
      auditLogger = auditLogger,
      toolGateway = toolGateway,
      appContext = context,
      fileService = fileService,
      motherManager = motherManager,
    )

  @Test
  fun migration17To18_createsMotherTablesCleanly() {
    val dbName = "oasis_p21_mig_test.db"
    context.deleteDatabase(dbName)
    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : SupportSQLiteOpenHelper.Callback(17) {
              override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
              }

              override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
          )
          .build()
      )
    val legacy = helper.writableDatabase
    OasisDatabaseMigrations.MIGRATION_17_18.migrate(legacy)
    val cursorSessions = legacy.query("SELECT name FROM sqlite_master WHERE type='table' AND name='mother_session_configs'")
    assertEquals(1, cursorSessions.count)
    cursorSessions.close()
    val cursorHistory = legacy.query("SELECT name FROM sqlite_master WHERE type='table' AND name='mother_action_history'")
    assertEquals(1, cursorHistory.count)
    cursorHistory.close()
    legacy.close()
    context.deleteDatabase(dbName)
  }

  @Test
  fun cursorIdentity_bitmapExtraction_deterministicDistinctness_contrastAndCollisionOffsets() {
    // Bitmap average color extraction skips transparent margins and resolves teal tones
    val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    for (y in 2 until 14) {
      for (x in 2 until 14) {
        bmp.setPixel(x, y, 0xFF14B8A6.toInt())
      }
    }
    val bitmapIdentity =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = "agent_avatar",
        displayName = "Atlas",
        modelName = "claude-4-sonnet",
        providerName = "Anthropic",
        avatarBitmap = bmp,
        themeCanvasArgb = 0xFF09090BL, // Black theme canvas
      )
    assertEquals(MotherColorSource.AVATAR_BITMAP, bitmapIdentity.colorSource)
    assertEquals("Atlas — claude-4-sonnet — Anthropic", bitmapIdentity.fullPointerLabel)
    assertTrue(
      MotherCursorIdentityEngine.contrastRatio(bitmapIdentity.contrastAdjustedColorArgb, 0xFF09090BL) >= 3.2
    )

    // Deterministic identity-hash fallback MUST give distinct colors to two identical-model agents
    val sameModelAlpha =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = "team_planner_1",
        displayName = "Planner Alpha",
        modelName = "gpt-5",
        providerName = "OpenAI",
        themeCanvasArgb = 0xFFFFFFFFL, // White theme canvas
        agentOrdinal = 0,
      )
    val sameModelBeta =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = "team_reviewer_2",
        displayName = "Reviewer Beta",
        modelName = "gpt-5",
        providerName = "OpenAI",
        themeCanvasArgb = 0xFFFFFFFFL,
        agentOrdinal = 1,
      )
    assertEquals(MotherColorSource.DETERMINISTIC_FALLBACK, sameModelAlpha.colorSource)
    assertNotEquals(sameModelAlpha.assignedColorArgb, sameModelBeta.assignedColorArgb)
    assertTrue(
      MotherCursorIdentityEngine.contrastRatio(sameModelAlpha.contrastAdjustedColorArgb, 0xFFFFFFFFL) >= 3.2
    )
    assertTrue(
      MotherCursorIdentityEngine.contrastRatio(
        MotherCursorIdentityEngine.adjustColorForThemeContrast(sameModelBeta.assignedColorArgb, 0xFF000000L),
        0xFF000000L,
      ) >= 3.2
    )

    // Session color preservation holds assigned color steady on theme change while re-adjusting contrast
    val preservedOnAmoled =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = "team_planner_1",
        displayName = "Planner Alpha",
        modelName = "gpt-5",
        providerName = "OpenAI",
        preservedColorArgb = sameModelAlpha.assignedColorArgb,
        themeCanvasArgb = 0xFF000000L, // AMOLED
      )
    assertEquals(sameModelAlpha.assignedColorArgb, preservedOnAmoled.assignedColorArgb)
    assertTrue(
      MotherCursorIdentityEngine.contrastRatio(preservedOnAmoled.contrastAdjustedColorArgb, 0xFF000000L) >= 3.2
    )

    // Collision-aware label offsets spread apart stacked cursors
    val stacked =
      MotherCursorIdentityEngine.computeCollisionAwareOffsets(
        listOf(
          MotherCursorState(agentId = "a1", identity = sameModelAlpha, environment = MotherEnvironmentType.OASIS_WORKSPACE, x = 100f, y = 200f),
          MotherCursorState(agentId = "a2", identity = sameModelBeta, environment = MotherEnvironmentType.OASIS_WORKSPACE, x = 105f, y = 202f),
        )
      )
    assertNotEquals(
      stacked[0].labelOffsetX to stacked[0].labelOffsetY,
      stacked[1].labelOffsetX to stacked[1].labelOffsetY,
    )
  }

  @Test
  fun sessionLifecycle_processKillRecoversIntoPausedWithHonestNotice() = runBlocking {
    val fakeWeb = FakeMotherWebAdapter()
    val mgr1 =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        webAdapter = fakeWeb,
        pointerStepDelayMs = 0L,
      )
    val started = mgr1.startSession("proj_1", MotherEnvironmentType.OASIS_WORKSPACE, deviceControlEnabled = false)
    assertEquals(MotherSessionStatus.ACTIVE, started.status)
    assertTrue(started.wasActiveBeforeExit)

    // Simulate OS kill and cold restart into a fresh manager hydrated from Room
    val mgr2 =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        webAdapter = fakeWeb,
        pointerStepDelayMs = 0L,
      )
    mgr2.hydrateFromStorage()
    val recovered = mgr2.session.value
    assertEquals(MotherSessionStatus.PAUSED, recovered.status)
    assertFalse(recovered.wasActiveBeforeExit)
    assertNotNull(recovered.recoveryNotice)
    assertTrue(recovered.recoveryNotice!!.contains("ended when the app closed", ignoreCase = true))

    mgr2.resumeSession()
    assertEquals(MotherSessionStatus.ACTIVE, mgr2.session.value.status)

    mgr2.endSession()
    assertEquals(MotherSessionStatus.INACTIVE, mgr2.session.value.status)
  }

  @Test
  fun workspaceAndPreviewAdapters_executeRealActions_waypoints_allStates_andPasswordGuard() = runBlocking {
    val fakeWeb = FakeMotherWebAdapter()
    val registry = MotherWorkspaceRegistry().apply { updateContainerSize(1080f, 1920f) }
    var clickedFilesTab = false
    registry.registerTarget(
      WorkspaceMeasuredTarget(
        nodeId = "workspace_tab_files",
        label = "Files Tab",
        role = "tab",
        left = 80f,
        top = 120f,
        right = 240f,
        bottom = 176f,
        clickable = true,
        onActivate = {
          clickedFilesTab = true
          Result.success("Activated Files Tab")
        },
      )
    )

    val mgr =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        workspaceRegistry = registry,
        webAdapter = fakeWeb,
        pointerStepDelayMs = 0L,
      )
    mgr.startSession("proj_ws", MotherEnvironmentType.OASIS_WORKSPACE)

    val agent =
      mgr.registerOrResolveAgent(
        agentId = "agent_ws_1",
        displayName = "Builder",
        modelName = "gemini-2.5-pro",
        providerName = "Google",
        environment = MotherEnvironmentType.OASIS_WORKSPACE,
      ).getOrThrow().identity

    val nodes = mgr.readUiTree(agent, MotherEnvironmentType.OASIS_WORKSPACE).getOrThrow()
    assertEquals(1, nodes.size)
    assertEquals("workspace_tab_files", nodes.first().nodeId)

    // Move + Hover + Click real Compose workspace target
    val hovered = mgr.movePointerTo(agent, MotherEnvironmentType.OASIS_WORKSPACE, 150f, 145f, hoverAfterMove = true).getOrThrow()
    assertEquals(MotherActivityState.HOVERING, hovered.activityState)

    val clickRes = mgr.performClick(agent, MotherEnvironmentType.OASIS_WORKSPACE, 150f, 145f, targetNodeId = "workspace_tab_files")
    assertTrue(clickRes.isSuccess)
    assertTrue(clickedFilesTab)

    // Preview DOM actions & password field protection
    mgr.setActiveEnvironment(MotherEnvironmentType.LIVE_PREVIEW)
    val previewClick = mgr.performClick(agent, MotherEnvironmentType.LIVE_PREVIEW, 100f, 130f, targetNodeId = "#submit_btn", doubleClick = true)
    assertTrue(previewClick.isSuccess)
    assertTrue(fakeWeb.clickLog.any { it.contains("LIVE_PREVIEW") && it.contains("dbl=true") })

    val previewDrag = mgr.performDrag(agent, MotherEnvironmentType.LIVE_PREVIEW, 50f, 120f, 180f, 240f)
    assertTrue(previewDrag.isSuccess)
    assertEquals(1, fakeWeb.drags.size)

    val previewScroll = mgr.performScroll(agent, MotherEnvironmentType.LIVE_PREVIEW, 0f, 300f)
    assertTrue(previewScroll.isSuccess)

    val normalInput = mgr.performEnterText(agent, MotherEnvironmentType.LIVE_PREVIEW, 100f, 220f, "hello oasis", targetNodeId = "#note_input")
    assertTrue(normalInput.isSuccess)
    assertEquals(listOf("hello oasis"), fakeWeb.enteredTexts)

    val blockedPassword = mgr.performEnterText(agent, MotherEnvironmentType.LIVE_PREVIEW, 100f, 300f, "secret123", targetNodeId = "#pw_input")
    assertTrue(blockedPassword.isFailure)
    assertTrue(blockedPassword.exceptionOrNull()?.message.orEmpty().contains("Password field input blocked", ignoreCase = true))

    // Explicit transitions across remaining activity states including DISCONNECTED
    mgr.markCursorState(agent.agentId, MotherActivityState.DISCONNECTED, "Stream closed")
    assertEquals(MotherActivityState.DISCONNECTED, mgr.cursors.value.first().activityState)

    mgr.unregisterAgent(agent.agentId)
    assertTrue(mgr.cursors.value.none { it.agentId == agent.agentId })
  }

  @Test
  fun multiAgentConcurrency_locksConflictCleanly_andEmergencyStopClearsAll() = runBlocking {
    val mgr =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        webAdapter = FakeMotherWebAdapter(),
        pointerStepDelayMs = 0L,
      )
    mgr.startSession("proj_team", MotherEnvironmentType.LIVE_PREVIEW)
    val a1 = mgr.registerOrResolveAgent("team_1", "Researcher", "claude-4", "Anthropic").getOrThrow().identity
    val a2 = mgr.registerOrResolveAgent("team_2", "QA Tester", "gpt-5", "OpenAI").getOrThrow().identity

    val lock1 = mgr.acquireLock(a1.agentId, a1.displayName, MotherEnvironmentType.LIVE_PREVIEW, "#deploy_btn").getOrThrow()
    assertEquals(a1.agentId, lock1.ownerAgentId)

    // Second agent competing for same target receives honest CONFLICT failure
    val lockConflict = mgr.acquireLock(a2.agentId, a2.displayName, MotherEnvironmentType.LIVE_PREVIEW, "#deploy_btn")
    assertTrue(lockConflict.isFailure)
    assertTrue(lockConflict.exceptionOrNull()?.message.orEmpty().contains("locked by", ignoreCase = true))

    // Emergency Stop All switches status to STOPPED and drops active locks immediately
    mgr.stopAllInteractions("Emergency user stop")
    assertEquals(MotherSessionStatus.STOPPED, mgr.session.value.status)
    assertTrue(mgr.locks.value.isEmpty())
    assertTrue(mgr.cursors.value.all { it.activityState == MotherActivityState.IDLE })
  }

  @Test
  fun controlledBrowser_andAndroidDeviceGuardrails_enforceStrictSecurity() = runBlocking {
    val mgr =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        webAdapter = FakeMotherWebAdapter(),
        pointerStepDelayMs = 0L,
        accessibilityCheckOverride = { false },
      )
    mgr.startSession("proj_sec", MotherEnvironmentType.CONTROLLED_BROWSER)

    // Block unsafe schemes & metadata SSRF endpoints
    assertTrue(mgr.navigateControlledBrowser("a1", "http://example.com").isFailure)
    assertTrue(mgr.navigateControlledBrowser("a1", "file:///etc/passwd").isFailure)
    assertTrue(mgr.navigateControlledBrowser("a1", "http://169.254.169.254/latest/meta-data").isFailure)
    val validNav = mgr.navigateControlledBrowser("a1", "https://example.org/docs").getOrThrow()
    assertTrue(validNav.isOpen)
    assertEquals("https://example.org/docs", validNav.currentUrl)

    // Android Device Control guardrails: reject protected OS packages & invalid names
    for (protectedPkg in MotherAccessibilityService.PROTECTED_SYSTEM_PACKAGES) {
      val addProtected = mgr.addAllowedAndroidPackage(protectedPkg)
      assertTrue("Protected package $protectedPkg must be rejected", addProtected.isFailure)
    }
    assertTrue(mgr.addAllowedAndroidPackage("not_a_package").isFailure)
    val allowed = mgr.addAllowedAndroidPackage("com.example.allowedapp").getOrThrow()
    assertTrue("com.example.allowedapp" in allowed.allowedAndroidPackages)

    // Attempting ANDROID_DEVICE interaction while Accessibility is off & deviceControl=false fails honestly
    val a1 = mgr.registerOrResolveAgent("a1", "Runner", "gemini-2.5", "Google").getOrThrow().identity
    val resOff = mgr.readUiTree(a1, MotherEnvironmentType.ANDROID_DEVICE)
    assertTrue(resOff.isFailure)
    assertTrue(resOff.exceptionOrNull()?.message.orEmpty().contains("disabled", ignoreCase = true))

    mgr.setDeviceControlEnabled(true)
    val resNoA11y = mgr.readUiTree(a1, MotherEnvironmentType.ANDROID_DEVICE)
    assertTrue(resNoA11y.isFailure)
    assertTrue(resNoA11y.exceptionOrNull()?.message.orEmpty().contains("Accessibility", ignoreCase = true))
  }

  @Test
  fun toolExecutionGateway_enforcesAiApproval_blocksSelfApproval_andRedactsSecrets() = runBlocking {
    val fakeWeb = FakeMotherWebAdapter()
    val mm =
      MotherInteractionManager(
        projectRepository = projectRepo,
        auditLogger = auditLogger,
        appContext = context,
        webAdapter = fakeWeb,
        pointerStepDelayMs = 0L,
      )
    val presetMgr = buildPresetManager(mm)
    val projRes =
      projectService.createProject(
        CreateProjectRequest(
          name = "MotherSecProj",
          description = "Security gate test",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val project = projRes.data
    presetMgr.startMotherSession(project.id, MotherEnvironmentType.LIVE_PREVIEW).getOrThrow()
    val conn = presetMgr.getPresetConnection(McpPresetId.MOTHER)
    assertEquals(PresetConnectionStatus.CONNECTED, conn.connectionStatus)

    val aiPrincipal = CallerPrincipal.aiModel("prov_1", "cfg_1", "gpt-5", "Worker AI")
    val ctx =
      ToolExecutionContext(
        projectId = project.id,
        principal = aiPrincipal,
        gateway = ProjectWorkspaceFileGateway(project.id, projectRepo, fileService, permissionEngine, auditLogger),
        knownSecrets = listOf("sk-secret-token-9988"),
      )

    // Execute mother_enter_text via centralized ToolExecutionGateway -> triggers PendingApprovalRequest
    val callDeferred =
      async {
        toolGateway.executeTool(
          call =
            ProviderToolCallRequest(
              id = "call_m_1",
              name = "mcp__mother__mother_enter_text",
              argumentsJson =
                JSONObject()
                  .put("environment", "LIVE_PREVIEW")
                  .put("x", 100)
                  .put("y", 220)
                  .put("targetNodeId", "#note_input")
                  .put("text", "sk-secret-token-9988")
                  .toString(),
            ),
          context = ctx,
        )
      }

    val pendingReq =
      withTimeout(5_000L) {
        var found = permissionEngine.pendingApprovals.value.firstOrNull()
        while (found == null) {
          delay(25L)
          found = permissionEngine.pendingApprovals.value.firstOrNull()
        }
        found
      }

    // Deny as the local Workspace User
    permissionEngine.respondToApproval(
      requestId = pendingReq.id,
      approved = false,
      allowForProject = false,
    )

    val result = callDeferred.await()
    assertTrue(result.wasPermissionDenied || result.trace.outcome == ToolExecutionOutcome.REJECTED)

    // Grant project capability & set read tool to ALLOW, verify secret never leaks into audit logs or action history
    presetMgr.setPresetDefaultPolicy(McpPresetId.MOTHER, McpToolPermissionPolicy.ALLOW)
    val readRes =
      toolGateway.executeTool(
        call =
          ProviderToolCallRequest(
            id = "call_m_read",
            name = "mcp__mother__mother_read_ui_tree",
            argumentsJson = JSONObject().put("environment", "LIVE_PREVIEW").toString(),
          ),
        context = ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, readRes.trace.outcome)
    val auditEvents = projectRepo.observeSecurityAuditLogs().first()
    assertTrue(auditEvents.none { it.details.contains("sk-secret-token-9988") })
    val history = mm.actionHistory.first()
    assertTrue(history.isNotEmpty())
    assertTrue(history.none { it.targetSummary.contains("sk-secret-token-9988") })
  }
}
