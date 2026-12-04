package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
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
import com.example.data.teams.MasterLoopResourceAndRecoveryCoordinator
import com.example.data.teams.PreRequestResourceDecision
import com.example.data.teams.TeamContextAndBudgetCoordinator
import com.example.data.teams.TeamOrchestrationEngine
import com.example.data.workspace.ModelContextCatalog
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AIProvider
import com.example.domain.model.AgentContextCheckpoint
import com.example.domain.model.FeaturePlanningMethod
import com.example.domain.model.MasterLoopAdditionalPreferences
import com.example.domain.model.MasterLoopBudgetConfig
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.MasterLoopCycleRecord
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.MasterLoopQuotaSnapshot
import com.example.domain.model.MasterLoopRoadmap
import com.example.domain.model.MasterLoopSessionState
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.ResourceLimitKind
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.RoadmapPhase
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionMode
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import com.example.domain.model.TeamUsageSummary
import com.example.domain.model.UserFeatureSeed
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prompt 24 — Master Looping Verification Suite (Tests A–L + Room v20->v21 Migration).
 * Uses real Oasis services, Room DB, DataStore Preferences, and local loopback HTTP servers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt24MasterLoopingEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var permissionEngine: PermissionAuthorizationEngine
  private lateinit var auditLogger: SecurityAuditLogger
  private lateinit var toolGateway: ToolExecutionGateway
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private lateinit var presetManager: McpPresetManager
  private lateinit var prefs: DataStorePreferencesStorage
  private lateinit var teamEngine: TeamOrchestrationEngine
  private val servers = mutableListOf<HttpServer>()

  private data class HttpResponseSpec(
    val status: Int,
    val body: String,
    val contentType: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
  )

  @OptIn(ExperimentalCoroutinesApi::class)
  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.filesDir.resolve("datastore").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    auditLogger = SecurityAuditLogger(projectRepo)
    permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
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
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    prefs = DataStorePreferencesStorage(context)
    presetManager =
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
    teamEngine =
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
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    runBlocking { teamEngine.shutdownAndAwait() }
    servers.forEach { it.stop(0) }
    servers.clear()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.filesDir.resolve("datastore").deleteRecursively()
    context.getDatabasePath("migration_v20_v21_test.db").delete()
    Dispatchers.resetMain()
  }

  private fun startHttpServer(
    handler: (path: String, body: String) -> HttpResponseSpec,
  ): String {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val spec = handler(path, body)
      exchange.responseHeaders.add("Content-Type", spec.contentType)
      spec.headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
      val bytes = spec.body.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(spec.status, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    servers += server
    return "http://127.0.0.1:${server.address.port}"
  }

  private fun openAiChatJson(
    content: String,
    promptTokens: Int = 120,
    completionTokens: Int = 80,
  ): String =
    JSONObject()
      .put("id", "chatcmpl_${System.nanoTime()}")
      .put("object", "chat.completion")
      .put(
        "choices",
        org.json.JSONArray()
          .put(
            JSONObject()
              .put("index", 0)
              .put("message", JSONObject().put("role", "assistant").put("content", content))
              .put("finish_reason", "stop"),
          ),
      )
      .put(
        "usage",
        JSONObject()
          .put("prompt_tokens", promptTokens)
          .put("completion_tokens", completionTokens)
          .put("total_tokens", promptTokens + completionTokens),
      )
      .toString()

  private suspend fun seedProvider(
    name: String,
    baseUrl: String,
    models: List<DraftModelInput>,
  ): AIProvider {
    val res =
      providerService.createProvider(
        CreateProviderRequest(
          name = name,
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "$name Config",
              baseUrl = baseUrl,
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              enabled = true,
            ),
          rawApiKey = "sk-test-ml-secret",
          models = models,
        ),
      ) as ProviderOperationResult.Success
    return res.data
  }

  private suspend fun seedProject(name: String = "MasterLoopApp"): String {
    val projRes =
      projectService.createProject(
        CreateProjectRequest(
          name = name,
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        ),
      ) as ProjectOperationResult.Success
    return projRes.data.id
  }

  private fun buildThreeMemberTeam(
    provider: AIProvider,
    executionMode: TeamExecutionMode = TeamExecutionMode.FOLLOW_GLOBAL,
  ): TeamDefinition {
    val cfg = provider.configs.first()
    val model = provider.models.first()
    return TeamDefinition(
      id = "team_ml_test_${System.nanoTime()}",
      name = "Master Loop Squad",
      description = "Head + Implementer + Debugger",
      executionMode = executionMode,
      executionPolicy = TeamExecutionPolicy(concurrencyLimit = 2, maxOrchestrationCycles = 4, requirePreRunConfirmation = false),
      members =
        listOf(
          TeamMemberConfig(
            memberId = "mbr_head",
            customName = "Head Architect",
            providerId = provider.id,
            providerName = provider.name,
            configId = cfg.id,
            configLabel = cfg.label,
            modelId = model.modelId,
            modelDisplayName = model.displayName,
            roles = setOf(TeamRole.HEAD, TeamRole.PLANNER),
            canEditFiles = false,
            orderIndex = 0,
          ),
          TeamMemberConfig(
            memberId = "mbr_impl",
            customName = "Implementer",
            providerId = provider.id,
            providerName = provider.name,
            configId = cfg.id,
            configLabel = cfg.label,
            modelId = model.modelId,
            modelDisplayName = model.displayName,
            roles = setOf(TeamRole.IMPLEMENTER),
            canEditFiles = true,
            orderIndex = 1,
          ),
          TeamMemberConfig(
            memberId = "mbr_dbg",
            customName = "Debugger",
            providerId = provider.id,
            providerName = provider.name,
            configId = cfg.id,
            configLabel = cfg.label,
            modelId = model.modelId,
            modelDisplayName = model.displayName,
            roles = setOf(TeamRole.DEBUGGER, TeamRole.TESTER),
            canEditFiles = false,
            orderIndex = 2,
          ),
        ),
    )
  }

  private suspend fun waitUntilTerminalOrPaused(
    sessionId: String,
    timeoutMs: Long = 8000L,
  ): TeamSession {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      val s = projectRepo.getTeamSession(sessionId)
      if (s != null &&
        s.status in
          setOf(
            TeamSessionStatus.COMPLETED,
            TeamSessionStatus.FAILED,
            TeamSessionStatus.STOPPED,
            TeamSessionStatus.PAUSED,
            TeamSessionStatus.PAUSED_QUOTA_WAIT,
            TeamSessionStatus.AWAITING_MILESTONE_REVIEW,
            TeamSessionStatus.RECOVERED_PAUSED,
          )
      ) {
        return s
      }
      withContext(Dispatchers.Default) { delay(30L) }
    }
    return projectRepo.getTeamSession(sessionId)!!
  }

  @Test
  fun `room migration 20 to 21 upgrades team tables cleanly`() {
    val dbName = "migration_v20_v21_test.db"
    val helperConfig =
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbName)
        .callback(
          object : SupportSQLiteOpenHelper.Callback(20) {
            override fun onCreate(db: SupportSQLiteDatabase) {
              db.execSQL(
                "CREATE TABLE team_definitions (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL, projectScopeId TEXT, membersJson TEXT NOT NULL, policyJson TEXT NOT NULL, isDefaultTemplate INTEGER NOT NULL, createdAtEpochMs INTEGER NOT NULL, updatedAtEpochMs INTEGER NOT NULL)",
              )
              db.execSQL(
                "CREATE TABLE team_sessions (id TEXT PRIMARY KEY NOT NULL, teamId TEXT NOT NULL, teamName TEXT NOT NULL, projectId TEXT NOT NULL, userPrompt TEXT NOT NULL, status TEXT NOT NULL, membersSnapshotJson TEXT NOT NULL, policyJson TEXT NOT NULL, headMemberId TEXT, headModeLabel TEXT NOT NULL, activeLocksJson TEXT NOT NULL, conflictsJson TEXT NOT NULL, messagesJson TEXT NOT NULL, decisionsJson TEXT NOT NULL, usageJson TEXT NOT NULL, costEstimateJson TEXT, verificationJson TEXT, finalReportJson TEXT, pauseOrStopReason TEXT, lastErrorMessage TEXT, activeCycleCount INTEGER NOT NULL, wasRunningBeforeExit INTEGER NOT NULL, startedAtEpochMs INTEGER, completedAtEpochMs INTEGER, updatedAtEpochMs INTEGER NOT NULL)",
              )
              db.execSQL(
                "CREATE TABLE team_tasks (id TEXT PRIMARY KEY NOT NULL, sessionId TEXT NOT NULL, projectId TEXT NOT NULL, orderIndex INTEGER NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, requiredRole TEXT NOT NULL, priority TEXT NOT NULL, assignedMemberId TEXT, status TEXT NOT NULL, dependencyIdsJson TEXT NOT NULL, relevantFilesJson TEXT NOT NULL, stagedChangeSetId TEXT, outputSummary TEXT, verificationSummary TEXT, errorMessage TEXT, retryCount INTEGER NOT NULL, attemptLogJson TEXT NOT NULL, startedAtEpochMs INTEGER, completedAtEpochMs INTEGER, updatedAtEpochMs INTEGER NOT NULL)",
              )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
          },
        )
        .build()
    val rawHelper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
    val sqldb = rawHelper.writableDatabase
    OasisDatabaseMigrations.MIGRATION_20_21.migrate(sqldb)

    val cursor = sqldb.query("PRAGMA table_info(team_sessions)")
    val cols = mutableSetOf<String>()
    while (cursor.moveToNext()) cols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
    cursor.close()
    rawHelper.close()

    assertTrue(cols.contains("isMasterLooping"))
    assertTrue(cols.contains("masterLoopPhase"))
    assertTrue(cols.contains("masterLoopJson"))
  }

  @Test
  fun `Test A default setting enabled and toggle off plus per-team override preserves standard one-shot`() =
    runTest {
      // Enabled by default in DataStorePreferencesStorage
      val initialSettings = prefs.settings.first()
      assertTrue(initialSettings.masterLoopingEnabled)

      val url =
        startHttpServer { _, _ ->
          HttpResponseSpec(200, openAiChatJson("DONE"))
        }
      val prov =
        seedProvider(
          "Alpha",
          url,
          listOf(DraftModelInput("alpha-1", "Alpha 1", isDefault = true, capabilities = listOf(ModelCapability.CODING))),
        )
      val projectId = seedProject("TestAProj")

      // 1. Toggle global setting OFF -> FOLLOW_GLOBAL team runs Standard One-Shot (no roadmap gate)
      prefs.setMasterLoopingEnabled(false)
      assertFalse(prefs.settings.first().masterLoopingEnabled)

      val followTeam = buildThreeMemberTeam(prov, TeamExecutionMode.FOLLOW_GLOBAL)
      projectRepo.saveTeamDefinition(followTeam)
      val stdSession =
        (teamEngine.prepareTeamSession(projectId, followTeam, "Build helper utility") as ProjectOperationResult.Success)
          .data
      assertFalse(stdSession.isMasterLooping)
      assertEquals(TeamSessionStatus.IDLE, stdSession.status)

      // 2. Per-team MASTER_LOOPING override still uses Master Looping even when global setting is false
      val forcedLoopTeam = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(forcedLoopTeam)
      val loopSession =
        (teamEngine.prepareTeamSession(projectId, forcedLoopTeam, "Build full tracker app") as ProjectOperationResult.Success)
          .data
      assertTrue(loopSession.isMasterLooping)
      assertEquals(TeamSessionStatus.AWAITING_ROADMAP_REVIEW, loopSession.status)

      // 3. Global ON + per-team STANDARD_ONE_SHOT uses one-shot
      prefs.setMasterLoopingEnabled(true)
      val oneShotTeam = buildThreeMemberTeam(prov, TeamExecutionMode.STANDARD_ONE_SHOT)
      projectRepo.saveTeamDefinition(oneShotTeam)
      val forcedStd =
        (teamEngine.prepareTeamSession(projectId, oneShotTeam, "Quick one-shot") as ProjectOperationResult.Success)
          .data
      assertFalse(forcedStd.isMasterLooping)
    }

  @Test
  fun `Test B and D initial vision goes exclusively to Head and teammates receive tailored briefs`() =
    runTest {
      val capturedBodies = CopyOnWriteArrayList<String>()
      val secretVisionPhrase = "SECRET_VISION_TOKEN_ONLY_FOR_HEAD_9912"
      val url =
        startHttpServer { _, body ->
          capturedBodies += body
          val resp =
            if (body.contains(secretVisionPhrase)) {
              """{"objective":"Secure Tasks App","requirementsInterpretation":"Clean task app","features":[{"title":"Task List UI","description":"Implement reactive list","origin":"USER_REQUESTED","phaseIndex":1,"priority":"HIGH","acceptanceCriteria":["Renders items cleanly"]}],"phases":[{"phaseIndex":1,"name":"Phase 1","goal":"Core","exitCriteria":"All green"}],"testingStrategy":"Unit tests","knownRisks":[],"headCapabilityNotes":"Head online"}"""
            } else {
              "Implemented tailored module cleanly. VERIFICATION_PASSED"
            }
          HttpResponseSpec(200, openAiChatJson(resp))
        }
      val prov =
        seedProvider(
          "HeadIsolated",
          url,
          listOf(DraftModelInput("hl-1", "HL 1", isDefault = true, capabilities = listOf(ModelCapability.CODING))),
        )
      val projectId = seedProject("IsolationProj")
      val team = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(team)

      // Prepare -> ONLY Head called so far
      val prepared =
        (teamEngine.prepareTeamSession(projectId, team, "Build app: $secretVisionPhrase") as ProjectOperationResult.Success)
          .data
      assertEquals(1, capturedBodies.size)
      assertTrue(capturedBodies.first().contains(secretVisionPhrase))
      assertEquals(TeamSessionStatus.AWAITING_ROADMAP_REVIEW, prepared.status)
      assertTrue(prepared.tasks.isEmpty())

      // Clear recorded traffic, approve roadmap & run Cycle 1
      capturedBodies.clear()
      teamEngine.approveRoadmapAndStart(prepared.id, launchImmediately = true)
      val done = waitUntilTerminalOrPaused(prepared.id)
      assertEquals(TeamSessionStatus.COMPLETED, done.status)
      assertTrue(done.tasks.isNotEmpty())
      assertTrue(done.tasks.all { !it.headGeneratedBrief.isNullOrBlank() })

      // Verify NO non-Head request body ever contained the raw initial user prompt phrase
      val nonHeadBodies = capturedBodies.filterNot { it.contains("Master Looping Head Supervisor") }
      assertTrue(nonHeadBodies.isNotEmpty())
      assertFalse(
        "Non-Head requests must never receive raw initial user prompt",
        nonHeadBodies.any { it.contains(secretVisionPhrase) },
      )
    }

  @Test
  fun `Test C user-defined vs Head-designed modes, review gate, and roadmap revision before execution`() =
    runTest {
      val url =
        startHttpServer { _, _ ->
          HttpResponseSpec(
            200,
            openAiChatJson(
              """{"objective":"Tracker","requirementsInterpretation":"User features + optional Head ideas","features":[{"title":"Auth Gate","description":"Login screen","origin":"USER_REQUESTED","phaseIndex":1,"priority":"CRITICAL"},{"title":"Offline Backup","description":"Head extra recommendation","origin":"HEAD_RECOMMENDED","phaseIndex":2,"priority":"MEDIUM"}],"phases":[{"phaseIndex":1,"name":"Core","goal":"Auth"}],"testingStrategy":"Compose UI tests"}""",
            ),
          )
        }
      val prov =
        seedProvider(
          "Option1",
          url,
          listOf(DraftModelInput("op-1", "Op 1", isDefault = true, capabilities = listOf(ModelCapability.CODING))),
        )
      val projectId = seedProject("Option1Proj")
      val team = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(team)

      val cfg =
        MasterLoopConfig(
          featurePlanningMethod = FeaturePlanningMethod.USER_DEFINED,
          userDefinedFeatures = listOf(UserFeatureSeed("uf_1", "Auth Gate", "Email/Google login", TeamTaskPriority.CRITICAL)),
          additionalPreferences = MasterLoopAdditionalPreferences(allowHeadProposeAdditionalFeatures = true),
        )
      val prepared =
        (teamEngine.prepareTeamSession(projectId, team, "Build auth tracker", masterLoopConfig = cfg) as ProjectOperationResult.Success)
          .data
      assertEquals(TeamSessionStatus.AWAITING_ROADMAP_REVIEW, prepared.status)
      val roadmap = prepared.masterLoopState.roadmap!!
      assertTrue(roadmap.features.any { it.origin == RoadmapFeatureOrigin.USER_REQUESTED && it.title == "Auth Gate" })
      assertTrue(roadmap.features.any { it.origin == RoadmapFeatureOrigin.HEAD_RECOMMENDED && it.title == "Offline Backup" })
      assertEquals(false, roadmap.approvedByUser)

      // Revise roadmap before starting
      val revised =
        (teamEngine.reviseMasterRoadmap(prepared.id, feedback = "Keep Auth Gate top priority") as ProjectOperationResult.Success)
          .data
      assertEquals(2, revised.masterLoopState.roadmap?.revision)
      assertEquals("Keep Auth Gate top priority", revised.masterLoopState.roadmap?.revisionFeedback)
      assertEquals(TeamSessionStatus.AWAITING_ROADMAP_REVIEW, revised.status)
    }

  @Test
  fun `Test E and F multi-cycle reassessment on failures and Head failure safety halts cleanly`() =
    runTest {
      var callCounter = 0
      val url =
        startHttpServer { _, body ->
          callCounter++
          if (body.contains("Analyze user vision and design")) {
            HttpResponseSpec(200, openAiChatJson("Designed roadmap"))
          } else if (callCounter == 2 && body.contains("Role: Implementer")) {
            // Simulate Cycle 1 first attempt failure so reassessment schedules remediation in Cycle 2
            HttpResponseSpec(500, """{"error":{"message":"Transient compile mismatch"}}""")
          } else {
            HttpResponseSpec(200, openAiChatJson("Fixed cleanly and verified"))
          }
        }
      val prov =
        seedProvider(
          "MultiCycle",
          url,
          listOf(DraftModelInput("mc-1", "MC 1", isDefault = true, capabilities = listOf(ModelCapability.CODING))),
        )
      val projectId = seedProject("MultiCycleProj")
      val team = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(team)

      val prepared =
        (teamEngine.prepareTeamSession(projectId, team, "Build resilient sync") as ProjectOperationResult.Success)
          .data
      teamEngine.approveRoadmapAndStart(prepared.id, launchImmediately = true)
      val finished = waitUntilTerminalOrPaused(prepared.id)

      assertEquals(TeamSessionStatus.COMPLETED, finished.status)
      assertTrue(finished.activeCycleCount >= 1)
      assertTrue(finished.masterLoopState.cycles.isNotEmpty())
      assertNotNull(finished.masterLoopState.completionReport)

      // Head failure safety test (Section 7): cancelling Head halts cleanly without orphaned running tasks
      val session2 =
        (teamEngine.prepareTeamSession(projectId, team, "Head fail check") as ProjectOperationResult.Success)
          .data
      val cancelled = teamEngine.cancelMember(session2.id, "mbr_head", removeFromRoster = false)
      assertNotNull(cancelled)
      assertEquals(TeamSessionStatus.FAILED, cancelled!!.status)
      assertNotNull(cancelled.masterLoopState.headUnavailableError)
      assertTrue(cancelled.tasks.none { it.status == TeamTaskStatus.IN_PROGRESS })
    }

  @Test
  fun `Test G crash restart recovery preserves roadmap, completed tasks, checkpoints, and pauses safely`() =
    runTest {
      val projectId = seedProject("RecoveryProj")
      val session =
        TeamSession(
          id = "sess_ml_recover",
          teamId = "team_r",
          teamName = "Recover Team",
          projectId = projectId,
          userPrompt = "Build dashboard",
          status = TeamSessionStatus.RUNNING,
          wasRunningBeforeExit = true,
          activeCycleCount = 2,
          isMasterLooping = true,
          membersSnapshot = emptyList(),
          tasks =
            listOf(
              TeamTask(
                id = "t_done",
                sessionId = "sess_ml_recover",
                projectId = projectId,
                orderIndex = 0,
                title = "Done Step",
                description = "Completed",
                assignedMemberId = "mbr_1",
                requiredRole = TeamRole.IMPLEMENTER,
                status = TeamTaskStatus.COMPLETED,
                headGeneratedBrief = "Done brief",
              ),
              TeamTask(
                id = "t_active",
                sessionId = "sess_ml_recover",
                projectId = projectId,
                orderIndex = 1,
                title = "Interrupted Step",
                description = "Working",
                assignedMemberId = "mbr_1",
                requiredRole = TeamRole.DEBUGGER,
                status = TeamTaskStatus.IN_PROGRESS,
                headGeneratedBrief = "Continue brief",
              ),
            ),
          masterLoopState =
            MasterLoopSessionState(
              phase = MasterLoopPhase.EXECUTE,
              roadmap =
                MasterLoopRoadmap(
                  revision = 3,
                  projectObjective = "Recovered Dashboard",
                  requirementsInterpretation = "Clean dashboard",
                  approvedByUser = true,
                ),
              cycles = listOf(MasterLoopCycleRecord(cycleNumber = 1, summary = "Cycle 1 ok")),
              contextCheckpoints =
                listOf(
                  AgentContextCheckpoint(
                    id = "ckpt_1",
                    memberId = "mbr_1",
                    memberName = "Implementer",
                    cycleNumber = 2,
                    utilizationFraction = 0.88f,
                    summarizedWork = "Saved state",
                  ),
                ),
            ),
        )
      projectRepo.saveTeamSession(session)

      teamEngine.reconcileInterruptedSessionsOnStartup(projectId)
      val recovered = projectRepo.getTeamSession("sess_ml_recover")!!
      assertEquals(TeamSessionStatus.RECOVERED_PAUSED, recovered.status)
      assertFalse(recovered.wasRunningBeforeExit)
      assertEquals(TeamTaskStatus.COMPLETED, recovered.tasks.first { it.id == "t_done" }.status)
      assertEquals(TeamTaskStatus.READY, recovered.tasks.first { it.id == "t_active" }.status)
      assertEquals(3, recovered.masterLoopState.roadmap?.revision)
      assertEquals(1, recovered.masterLoopState.contextCheckpoints.size)
    }

  @Test
  fun `Test H quota, budget caps, honest reset timestamps, failover guard, and opt-in auto-resume`() =
    runTest {
      val coordinator = MasterLoopResourceAndRecoveryCoordinator(projectRepo)
      val projectId = seedProject("BudgetProj")
      val url = startHttpServer { _, _ -> HttpResponseSpec(200, openAiChatJson("OK")) }
      val prov =
        seedProvider(
          "BudgetProv",
          url,
          listOf(
            DraftModelInput(
              modelId = "cheap-1",
              displayName = "Cheap 1",
              isDefault = true,
              inputCostPer1MTokensUsd = 1.0,
              outputCostPer1MTokensUsd = 2.0,
            ),
            DraftModelInput(
              modelId = "expensive-9",
              displayName = "Expensive 9",
              inputCostPer1MTokensUsd = 50.0,
              outputCostPer1MTokensUsd = 100.0,
            ),
          ),
        )
      val team = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(team)

      // 1. Oasis total budget cap check
      val overBudgetSession =
        TeamSession(
          id = "sess_over_budget",
          teamId = team.id,
          teamName = team.name,
          projectId = projectId,
          userPrompt = "Goal",
          status = TeamSessionStatus.RUNNING,
          isMasterLooping = true,
          usageSummary = TeamUsageSummary(estimatedCostUsd = 5.50),
          masterLoopState =
            MasterLoopSessionState(
              config =
                MasterLoopConfig(
                  budgetConfig = MasterLoopBudgetConfig(maxTotalBudgetUsd = 5.00),
                ),
            ),
        )
      val decision =
        coordinator.checkLimitsBeforeRequest(
          session = overBudgetSession,
          member = team.members[1],
          providers = providerService.providers.first(),
        )
      assertTrue(decision is PreRequestResourceDecision.LimitReached)
      assertEquals(
        ResourceLimitKind.OASIS_TOTAL_BUDGET,
        (decision as PreRequestResourceDecision.LimitReached).quotaSnapshot.limitKind,
      )

      // 2. Pricier model failover guard
      val budgetCfg = MasterLoopBudgetConfig(preferredProviderIds = listOf(prov.id))
      assertFalse(
        coordinator.isModelAllowedByBudget(
          budget = budgetCfg,
          providerId = prov.id,
          configId = prov.configs.first().id,
          modelId = "expensive-9",
          modelCost = 150.0,
          originalMaxCost = 3.0,
        ),
      )

      // 3. Honest error classification (never fabricates fake reset timestamp)
      val credSnap =
        coordinator.classifyProviderFailureToQuotaSnapshot(
          provider = prov,
          config = prov.configs.first(),
          modelId = "cheap-1",
          errorCategory = ProviderErrorCategory.RATE_LIMIT,
          errorMessage = "You exceeded your current quota and billing credits.",
          autoResumeEnabled = true,
        )
      assertNotNull(credSnap)
      assertFalse(credSnap!!.resetTimeReliable)
      assertNull(credSnap.resetEpochMs)

      // 4. Opt-in auto-resume waits before reset and resumes after reset
      val futureReset = System.currentTimeMillis() + 60_000L
      val quotaWaitSession =
        TeamSession(
          id = "sess_quota_wait",
          teamId = team.id,
          teamName = team.name,
          projectId = projectId,
          userPrompt = "Resume test",
          status = TeamSessionStatus.PAUSED_QUOTA_WAIT,
          isMasterLooping = true,
          membersSnapshot = team.members,
          masterLoopState =
            MasterLoopSessionState(
              config =
                MasterLoopConfig(
                  budgetConfig = MasterLoopBudgetConfig(autoResumeAfterQuotaReset = true),
                ),
              quotaState =
                MasterLoopQuotaSnapshot(
                  limitKind = ResourceLimitKind.RATE_LIMIT,
                  affectedProviderId = prov.id,
                  affectedProviderName = prov.name,
                  resetEpochMs = futureReset,
                  resetTimeReliable = true,
                  pausedDueToLimit = true,
                  awaitingAutoResume = true,
                ),
            ),
        )
      projectRepo.saveTeamSession(quotaWaitSession)

      val tooEarly = teamEngine.attemptAutoResumeQuotaWaitSessions(nowMs = futureReset - 10_000L)
      assertTrue(tooEarly.isEmpty())

      val resumedList = teamEngine.attemptAutoResumeQuotaWaitSessions(nowMs = futureReset + 5_000L)
      assertEquals(1, resumedList.size)
    }

  @Test
  fun `Test I context exhaustion checkpointing and strict 1M token hard ceiling for Hydrogen 4`() =
    runTest {
      val budgetCoord = TeamContextAndBudgetCoordinator(projectRepo)
      val resourceCoord = MasterLoopResourceAndRecoveryCoordinator(projectRepo)

      // Strict 1,000,000 ceiling even if misconfigured higher
      val resolvedCatalog = ModelContextCatalog.resolveLimit("hydrogen-4", configuredContextWindowTokens = 2_500_000)
      assertTrue(resolvedCatalog.tokens <= 1_000_000)
      val (strictLimit, _) = resourceCoord.resolveStrictContextLimit("hydrogen-4", 3_000_000)
      assertEquals(1_000_000, strictLimit)

      val hydrogenMember =
        TeamMemberConfig(
          memberId = "m_h4",
          customName = "Hydrogen Implementer",
          providerId = "p1",
          providerName = "Oasis AI",
          configId = "c1",
          configLabel = "Primary",
          modelId = "hydrogen-4",
          modelDisplayName = "Hydrogen 4",
          roles = setOf(TeamRole.IMPLEMENTER),
        )
      val giantHistory = "x".repeat(3_600_000)
      val task =
        TeamTask(
          id = "t_h4",
          sessionId = "s_h4",
          projectId = "proj_h4",
          orderIndex = 0,
          title = "Large Module",
          description = "Build feature",
          assignedMemberId = hydrogenMember.memberId,
          requiredRole = TeamRole.IMPLEMENTER,
          headGeneratedBrief = "Implement cleanly: $giantHistory",
        )
      val h4ProjId = seedProject("H4Proj")
      val projCfg =
        (com.example.data.workspace.ProjectWorkspaceFileGateway(
          h4ProjId,
          projectRepo,
          fileService,
        ).inspectProjectConfig() as ProjectOperationResult.Success).data
      val payload =
        budgetCoord.buildMemberTaskPayload(
          config = projCfg,
          allFiles = emptyList(),
          unsavedOverrides = emptyMap(),
          member = hydrogenMember,
          roleForTask = TeamRole.IMPLEMENTER,
          task = task,
          session =
            TeamSession(
              id = "s_h4",
              teamId = "t1",
              teamName = "H4 Team",
              projectId = h4ProjId,
              userPrompt = "Goal",
              isMasterLooping = true,
              membersSnapshot = listOf(hydrogenMember),
            ),
          liveLoopMessages = emptyList(),
          tools = emptyList(),
          modelId = "hydrogen-4",
          modelDisplayName = "Hydrogen 4",
          configuredContextWindowTokens = 2_000_000,
        )
      assertTrue(payload.breakdown.modelContextLimit <= 1_000_000)
      assertTrue(
        resourceCoord.isApproachingContextCeiling(
          payload.breakdown,
          MasterLoopBudgetConfig(maxContextUsageFraction = 0.80f),
        ),
      )

      val checkpoint =
        resourceCoord.buildContextCheckpoint(
          session = TeamSession(id = "s_h4", teamId = "t1", teamName = "H4 Team", projectId = "proj_h4", userPrompt = "Goal"),
          member = hydrogenMember,
          task = task,
          utilizationFraction = 0.92f,
          reason = "Exceeded 80% threshold",
        )
      assertTrue(checkpoint.newSessionStarted)
      assertTrue(checkpoint.summarizedWork.contains("92%"))
    }

  @Test
  fun `Test J K L mid-loop interventions, post-completion add feature restart, and honest completion reports`() =
    runTest {
      val url =
        startHttpServer { _, _ ->
          HttpResponseSpec(200, openAiChatJson("Completed feature cleanly"))
        }
      val prov =
        seedProvider(
          "MidLoop",
          url,
          listOf(DraftModelInput("ml-1", "ML 1", isDefault = true, capabilities = listOf(ModelCapability.CODING))),
        )
      val projectId = seedProject("MidLoopProj")
      val team = buildThreeMemberTeam(prov, TeamExecutionMode.MASTER_LOOPING)
      projectRepo.saveTeamDefinition(team)

      val prepared =
        (teamEngine.prepareTeamSession(projectId, team, "Build notes app") as ProjectOperationResult.Success)
          .data
      teamEngine.approveRoadmapAndStart(prepared.id, launchImmediately = true)
      val completed = waitUntilTerminalOrPaused(prepared.id)
      assertEquals(TeamSessionStatus.COMPLETED, completed.status)
      assertEquals(MasterLoopCompletionStatus.COMPLETED, completed.masterLoopState.completionStatus)
      assertNotNull(completed.masterLoopState.completionReport)

      // Post-completion Add More Features + overriding instruction -> cleanly restarts paused loop ready to resume
      val withAdded =
        (teamEngine.addFeatureToSession(completed.id, "Markdown Export", "Export .md notes", TeamTaskPriority.HIGH)
          as ProjectOperationResult.Success).data
      assertEquals(TeamSessionStatus.PAUSED, withAdded.status)
      assertTrue(withAdded.masterLoopState.roadmap!!.features.any { it.title == "Markdown Export" })

      val withInstruction =
        (teamEngine.sendUserInstructionToHead(completed.id, "Ensure dark mode contrast")
          as ProjectOperationResult.Success).data
      assertTrue(withInstruction.masterLoopState.pendingUserInstructions.any { it.contains("dark mode contrast") })

      val featToDefer = withInstruction.masterLoopState.roadmap!!.features.first { it.title == "Markdown Export" }
      val deferred =
        (teamEngine.deferOrRemoveFeature(completed.id, featToDefer.id) as ProjectOperationResult.Success).data
      assertEquals(
        RoadmapFeatureStatus.DEFERRED,
        deferred.masterLoopState.roadmap!!.features.first { it.id == featToDefer.id }.status,
      )
    }
}
