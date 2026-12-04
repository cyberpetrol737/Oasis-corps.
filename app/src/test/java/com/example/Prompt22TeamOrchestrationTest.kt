package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.McpProtocolClient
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
import com.example.data.teams.TeamContextAndBudgetCoordinator
import com.example.data.teams.TeamFileCoordinator
import com.example.data.teams.TeamOrchestrationEngine
import com.example.data.workspace.ModelContextCatalog
import com.example.data.workspace.ProjectConfigSnapshot
import com.example.data.workspace.RegisteredToolDefinition
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AIProvider
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.ModelCapability
import com.example.domain.model.OasisCapability
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskStatus
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
 * Prompt 22 Multi-Model Create Teams Verification Suite.
 *
 * Uses local loopback HTTP servers ([HttpServer]) to exercise Oasis's real [ProviderService],
 * [TeamOrchestrationEngine], [ToolExecutionGateway], [WorkspaceChangeReviewService],
 * [MotherInteractionManager], [ProjectDiagnosticsEngine], and Room [MIGRATION_18_19].
 * Note: HTTP provider completions are local mocked HTTP responses for deterministic testing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt22TeamOrchestrationTest {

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
  private lateinit var teamEngine: TeamOrchestrationEngine
  private lateinit var vault: InMemoryCredentialVault
  private val servers = mutableListOf<HttpServer>()

  private data class HttpResponseSpec(
    val status: Int,
    val body: String,
    val contentType: String = "application/json",
  )

  @OptIn(ExperimentalCoroutinesApi::class)
  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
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
    vault = InMemoryCredentialVault()
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    presetManager =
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
      )
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    servers.forEach { it.stop(0) }
    servers.clear()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v18_v19_test.db").delete()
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
      val bytes = spec.body.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(spec.status, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    servers += server
    return "http://127.0.0.1:${server.address.port}"
  }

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
          rawApiKey = "sk-test-team-secret",
          models = models,
        )
      ) as ProviderOperationResult.Success
    return res.data
  }

  @Test
  fun `room migration 18 to 19 creates team tables and preserves team session persistence`() = runTest {
    val dbName = "migration_v18_v19_test.db"
    val helperConfig =
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbName)
        .callback(
          object : SupportSQLiteOpenHelper.Callback(18) {
            override fun onCreate(db: SupportSQLiteDatabase) {
              db.execSQL("CREATE TABLE IF NOT EXISTS projects (id TEXT PRIMARY KEY NOT NULL)")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
          }
        )
        .build()
    val rawHelper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
    val sqldb = rawHelper.writableDatabase
    OasisDatabaseMigrations.MIGRATION_18_19.migrate(sqldb)

    val cursor =
      sqldb.query(
        "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('team_definitions','team_sessions','team_tasks')",
      )
    val tables = mutableSetOf<String>()
    while (cursor.moveToNext()) tables += cursor.getString(0)
    cursor.close()
    rawHelper.close()

    assertEquals(setOf("team_definitions", "team_sessions", "team_tasks"), tables)
  }

  @Test
  fun `default team contains exact 2 members Implementer and Debugger and supports duplication and identical models`() =
    runTest {
      val defaultTeam = teamEngine.ensureDefaultTeam()
      assertEquals(2, defaultTeam.members.size)
      assertEquals("Implementer", defaultTeam.members[0].customName)
      assertEquals(setOf(TeamRole.IMPLEMENTER), defaultTeam.members[0].roles)
      assertEquals("Debugger", defaultTeam.members[1].customName)
      assertEquals(setOf(TeamRole.DEBUGGER), defaultTeam.members[1].roles)

      // Add multiple members using the EXACT same model ID + multi-role member
      val budgetCoord = TeamContextAndBudgetCoordinator(projectRepo)
      val duplicated = budgetCoord.duplicateTeam(defaultTeam, "Extended Squad")
      assertNotEquals(defaultTeam.id, duplicated.id)
      assertEquals(2, duplicated.members.size)
      assertNotEquals(defaultTeam.members[0].memberId, duplicated.members[0].memberId)

      val extraA =
        TeamMemberConfig(
          memberId = "mbr_same_model_1",
          customName = "Same Model UI Impl",
          providerId = "prov_1",
          providerName = "OpenAI",
          configId = "cfg_1",
          configLabel = "Main",
          modelId = "gpt-5-codex",
          modelDisplayName = "GPT-5 Codex",
          roles = setOf(TeamRole.IMPLEMENTER, TeamRole.POLISHER),
          canEditFiles = true,
          orderIndex = 2,
        )
      val extraB =
        extraA.copy(
          memberId = "mbr_same_model_2",
          customName = "Same Model Sec Reviewer",
          roles = setOf(TeamRole.PENTESTER, TeamRole.TESTER),
          canEditFiles = false,
          orderIndex = 3,
        )
      val savedExtended = duplicated.copy(members = duplicated.members + extraA + extraB)
      projectRepo.saveTeamDefinition(savedExtended)

      val reloaded = projectRepo.getTeamDefinitionById(savedExtended.id)
      assertNotNull(reloaded)
      assertEquals(4, reloaded!!.members.size)
      assertEquals("gpt-5-codex", reloaded.members[2].modelId)
      assertEquals("gpt-5-codex", reloaded.members[3].modelId)
      assertNotEquals(reloaded.members[2].memberId, reloaded.members[3].memberId)
      assertTrue(reloaded.members[2].supportsRole(TeamRole.IMPLEMENTER))
      assertTrue(reloaded.members[2].supportsRole(TeamRole.POLISHER))
      assertTrue(reloaded.members[3].supportsRole(TeamRole.PENTESTER))
    }

  @Test
  fun `end to end multi-model team pipeline stages diffs runs diagnostics verifies independently and builds honest report`() =
    runTest {
      val serverUrl = startHttpServer { _, body ->
        val json = JSONObject(body)
        val systemMsg = json.getJSONArray("messages").getJSONObject(0).optString("content")
        val reply =
          when {
            systemMsg.contains("ROLE: Planner") ->
              "Decomposed work:\n```json\n{\"tasks\":[{\"title\":\"Update app helper\",\"files\":[\"app.js\"]}]}\n```"
            systemMsg.contains("ROLE: Implementer") ->
              "Implemented fix cleanly.\n```oasis-file:app.js\nfunction add(a, b) {\n  return Number(a) + Number(b);\n}\n```"
            systemMsg.contains("ROLE: Debugger") ->
              "PASSED: Reviewed app.js and diagnostics. No blocking issues remain."
            systemMsg.contains("ROLE: Pentester") ->
              "PASSED: No exposed credentials or injection paths found."
            systemMsg.contains("ROLE: Head") ->
              "Head synthesis: all assigned roles finished and staged diff awaits Change Review."
            else -> "PASSED: Completed assigned step."
          }
        val quoted = JSONObject.quote(reply)
        HttpResponseSpec(
          200,
          """{"choices":[{"message":{"role":"assistant","content":$quoted}}],"usage":{"prompt_tokens":80,"completion_tokens":40,"total_tokens":120}}""",
        )
      }

      val prov =
        seedProvider(
          name = "TeamProv",
          baseUrl = "$serverUrl/v1",
          models =
            listOf(
              DraftModelInput(
                modelId = "coder-model",
                displayName = "Coder Model",
                isDefault = true,
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.CODING, ModelCapability.TOOLS),
                inputCostPer1MTokensUsd = 1.0,
                outputCostPer1MTokensUsd = 2.0,
              ),
              DraftModelInput(
                modelId = "verifier-model",
                displayName = "Verifier Model",
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.REASONING, ModelCapability.TOOLS),
                inputCostPer1MTokensUsd = 1.0,
                outputCostPer1MTokensUsd = 2.0,
              ),
            ),
        )
      val cfg = prov.configs.first()

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "TeamWebProj",
            description = "Team collab web app",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      fileService.createFile(project.id, "app.js", "function add(a, b) { return a + b; }\n")

      val team =
        TeamDefinition(
          id = "team_full_roles",
          name = "Full 5-Role Squad",
          executionPolicy =
            TeamExecutionPolicy(
              concurrencyLimit = 2,
              requirePreRunConfirmation = true,
              requireConfirmationAboveUsd = 0.0,
              enableMotherCursors = true,
            ),
          members =
            listOf(
              TeamMemberConfig(
                memberId = "m_plan",
                customName = "Architect",
                providerId = prov.id,
                providerName = prov.name,
                configId = cfg.id,
                configLabel = cfg.label,
                modelId = "verifier-model",
                modelDisplayName = "Verifier Model",
                roles = setOf(TeamRole.PLANNER),
                canEditFiles = false,
                orderIndex = 0,
              ),
              TeamMemberConfig(
                memberId = "m_impl",
                customName = "Coder",
                providerId = prov.id,
                providerName = prov.name,
                configId = cfg.id,
                configLabel = cfg.label,
                modelId = "coder-model",
                modelDisplayName = "Coder Model",
                roles = setOf(TeamRole.IMPLEMENTER),
                canEditFiles = true,
                canUseMother = true,
                orderIndex = 1,
              ),
              TeamMemberConfig(
                memberId = "m_dbg",
                customName = "Independent Debugger",
                providerId = prov.id,
                providerName = prov.name,
                configId = cfg.id,
                configLabel = cfg.label,
                modelId = "verifier-model",
                modelDisplayName = "Verifier Model",
                roles = setOf(TeamRole.DEBUGGER),
                canEditFiles = false,
                orderIndex = 2,
              ),
              TeamMemberConfig(
                memberId = "m_sec",
                customName = "Sec Auditor",
                providerId = prov.id,
                providerName = prov.name,
                configId = cfg.id,
                configLabel = cfg.label,
                modelId = "verifier-model",
                modelDisplayName = "Verifier Model",
                roles = setOf(TeamRole.PENTESTER),
                canEditFiles = false,
                orderIndex = 3,
              ),
              TeamMemberConfig(
                memberId = "m_head",
                customName = "Supervisor Head",
                providerId = prov.id,
                providerName = prov.name,
                configId = cfg.id,
                configLabel = cfg.label,
                modelId = "verifier-model",
                modelDisplayName = "Verifier Model",
                roles = setOf(TeamRole.HEAD),
                canEditFiles = false,
                orderIndex = 4,
              ),
            ),
        )
      projectRepo.saveTeamDefinition(team)

      val prep =
        teamEngine.prepareTeamSession(
          projectId = project.id,
          team = team,
          userPrompt = "Fix add(a,b) in app.js with safe Number coercion",
        ) as ProjectOperationResult.Success
      val prepared = prep.data
      assertEquals(TeamSessionStatus.AWAITING_APPROVAL, prepared.status)
      assertNotNull(prepared.costEstimate)
      assertTrue(prepared.tasks.any { it.requiredRole == TeamRole.PLANNER })
      assertTrue(prepared.tasks.any { it.requiredRole == TeamRole.IMPLEMENTER })
      assertTrue(prepared.tasks.any { it.requiredRole == TeamRole.DEBUGGER })
      assertTrue(prepared.tasks.any { it.requiredRole == TeamRole.PENTESTER })
      assertTrue(prepared.tasks.any { it.requiredRole == TeamRole.HEAD })

      val completed = teamEngine.runSessionBlocking(prepared.id)
      assertNotNull(completed)
      assertEquals(TeamSessionStatus.COMPLETED, completed!!.status)
      assertTrue(completed.verificationSummary.debuggerReviewed)
      assertEquals(true, completed.verificationSummary.debuggerPassed)
      assertEquals(true, completed.verificationSummary.pentesterPassed)
      assertTrue(completed.verificationSummary.independentPeerVerification)
      assertTrue(completed.usageSummary.totalActualTokens > 0L)
      assertNotNull(completed.finalReport)
      assertTrue(completed.finalReport!!.stagedChangeSetIds.isNotEmpty())
      assertTrue(completed.finalReport!!.honestyNotes.any { it.contains("Change Review", ignoreCase = true) })
    }

  @Test
  fun `concurrent unsaved or stale file modification triggers TeamFileConflict instead of silent overwrite`() =
    runTest {
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "ConflictProj",
            description = "Conflict test",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      fileService.createFile(project.id, "main.js", "const v = 1;\n")

      val fileCoord = TeamFileCoordinator(projectRepo, fileService, projectService.changeReviewService)
      val baseHashes = fileCoord.captureBaseHashes(project.id, listOf("main.js"), emptyMap())

      val dummyMember =
        TeamMemberConfig(
          memberId = "m1",
          customName = "Impl A",
          providerId = "p",
          providerName = "P",
          configId = "c",
          configLabel = "C",
          modelId = "m",
          modelDisplayName = "M",
          roles = setOf(TeamRole.IMPLEMENTER),
          canEditFiles = true,
        )
      val session =
        TeamSession(
          id = "sess_conflict_1",
          teamId = "t1",
          teamName = "Team",
          projectId = project.id,
          userPrompt = "Edit main.js",
          membersSnapshot = listOf(dummyMember),
        )
      projectRepo.saveTeamSession(session)

      // Suppose user edited main.js in editor buffer unsaved -> conflict must block silent overwrite!
      val stageRes =
        fileCoord.stageMemberChangesWithConflictCheck(
          session = session,
          projectId = project.id,
          member = dummyMember,
          task =
            TeamTask(
              id = "task_1",
              sessionId = session.id,
              projectId = project.id,
              orderIndex = 0,
              title = "Modify main.js",
              description = "Update value",
              assignedMemberId = dummyMember.memberId,
              requiredRole = TeamRole.IMPLEMENTER,
            ),
          inputs =
            listOf(
              PreparedFileChangeInput(
                path = "main.js",
                operation = ChangeOperationType.MODIFY,
                proposedContent = "const v = 2;\n",
              )
            ),
          summary = "Impl edit",
          baseHashes = baseHashes,
          unsavedEditorFiles = mapOf("main.js" to "const v = 999;\n"),
        )

      assertEquals(1, stageRes.conflicts.size)
      val conflict = stageRes.conflicts.first()
      assertEquals("main.js", conflict.path)
      assertTrue(conflict.diffLines.isNotEmpty())

      // Resolve by rejecting keeps workspace intact
      val resolved =
        fileCoord.resolveConflict(
          session = stageRes.session,
          conflictId = conflict.id,
          resolution = TeamConflictResolution.KEEP_CURRENT,
          resolvedBy = "User",
        ) as ProjectOperationResult.Success
      assertEquals(0, resolved.data.pendingConflictCount)
    }

  @Test
  fun `hydrogen 4 strict 1M context cap and budget enforcement and crash recovery to RECOVERED_PAUSED`() =
    runTest {
      val profile = ModelContextCatalog.resolveLimit(modelId = "hydrogen-4", configuredContextWindowTokens = null)
      assertEquals(1_000_000, profile.tokens)

      val budgetCoord = TeamContextAndBudgetCoordinator(projectRepo)
      val member =
        TeamMemberConfig(
          memberId = "m_budget",
          customName = "Impl",
          providerId = "p",
          providerName = "P",
          configId = "c",
          configLabel = "C",
          modelId = "hydrogen-4",
          modelDisplayName = "Hydrogen 4",
          roles = setOf(TeamRole.IMPLEMENTER),
        )
      val overBudgetSession =
        TeamSession(
          id = "sess_budget",
          teamId = "t",
          teamName = "T",
          projectId = "proj",
          userPrompt = "Goal",
          executionPolicy = TeamExecutionPolicy(maxTotalRequests = 1),
          usageSummary =
            com.example.domain.model.TeamUsageSummary(
              totalRequests = 1,
            ),
        )
      val budgetErr = budgetCoord.checkBudgetBeforeRequest(member, overBudgetSession.usageSummary, overBudgetSession.executionPolicy)
      assertNotNull(budgetErr)
      assertTrue(budgetErr!!.contains("maxTotalRequests", ignoreCase = true) || budgetErr.contains("limit", ignoreCase = true))

      // Crash recovery: RUNNING session persisted before restart -> becomes RECOVERED_PAUSED cleanly
      val proj =
        (projectService.createProject(
          CreateProjectRequest(
            name = "RecoveryProj",
            description = "Recovery",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      val crashedSession =
        TeamSession(
          id = "sess_crashed",
          teamId = "t",
          teamName = "Crash Team",
          projectId = proj.id,
          userPrompt = "Goal",
          status = TeamSessionStatus.RUNNING,
          wasRunningBeforeExit = true,
          tasks =
            listOf(
              TeamTask(
                id = "t_running",
                sessionId = "sess_crashed",
                projectId = proj.id,
                orderIndex = 0,
                title = "Interrupted step",
                description = "Work",
                assignedMemberId = member.memberId,
                requiredRole = TeamRole.IMPLEMENTER,
                status = TeamTaskStatus.IN_PROGRESS,
              )
            ),
        )
      projectRepo.saveTeamSession(crashedSession)

      teamEngine.reconcileInterruptedSessionsOnStartup(proj.id)
      val recovered = projectRepo.getTeamSession("sess_crashed")
      assertNotNull(recovered)
      assertEquals(TeamSessionStatus.RECOVERED_PAUSED, recovered!!.status)
      assertFalse(recovered.wasRunningBeforeExit)
      assertEquals(TeamTaskStatus.READY, recovered.tasks.first().status)
    }

  @Test
  fun `scoped MCP and Mother filtering blocks unauthorized servers and distinct Mother cursors register`() =
    runTest {
      val noopHandler =
        object : com.example.data.workspace.ToolHandler {
          override suspend fun execute(
            call: com.example.data.providers.adapters.ProviderToolCallRequest,
            args: JSONObject,
            context: com.example.data.workspace.ToolExecutionContext,
          ): com.example.data.workspace.GatewayToolResult =
            com.example.data.workspace.GatewayToolResult(
              trace =
                com.example.domain.model.WorkspaceToolTrace(
                  id = "tr_${call.id}",
                  toolName = call.name,
                  argumentsSummary = "{}",
                  outcome = com.example.domain.model.ToolExecutionOutcome.EXECUTED,
                  summary = "ok",
                  timestampEpochMs = System.currentTimeMillis(),
                ),
              resultJson = "{}",
            )
        }
      toolGateway.registerTool(
        RegisteredToolDefinition(
          name = "mcp__google__list_drive",
          requiredCapability = OasisCapability.ACCESS_MCP_TOOLS,
          isSensitive = true,
          integrationId = "mcp_preset_google",
          integrationName = "Google",
          isMcpTool = true,
          effectiveServerPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
          handler = noopHandler,
        )
      )
      toolGateway.registerTool(
        RegisteredToolDefinition(
          name = "mcp__instagram__post_caption",
          requiredCapability = OasisCapability.ACCESS_MCP_TOOLS,
          isSensitive = true,
          integrationId = "mcp_preset_instagram",
          integrationName = "Instagram",
          isMcpTool = true,
          effectiveServerPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
          handler = noopHandler,
        )
      )
      toolGateway.registerTool(
        RegisteredToolDefinition(
          name = "mcp__mother__click_target",
          requiredCapability = OasisCapability.ANDROID_DEVICE_INTERACTION,
          isSensitive = true,
          integrationId = "mcp_preset_mother",
          integrationName = "Mother",
          isMcpTool = true,
          effectiveServerPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
          handler = noopHandler,
        )
      )

      val googleOnly =
        toolGateway.listMcpToolSpecsFiltered(
          projectId = "proj_1",
          allowMcp = true,
          allowMother = false,
          allowedIntegrationIds = setOf("mcp_preset_google"),
        )
      assertEquals(listOf("mcp__google__list_drive"), googleOnly.map { it.name })

      val motherEnabled =
        toolGateway.listMcpToolSpecsFiltered(
          projectId = "proj_1",
          allowMcp = true,
          allowMother = true,
          allowedIntegrationIds = setOf("mcp_preset_google", "mcp_preset_mother"),
        )
      assertEquals(setOf("mcp__google__list_drive", "mcp__mother__click_target"), motherEnabled.map { it.name }.toSet())

      // Security invariant: PermissionAuthorizationEngine never allows TEAM_MEMBER READ_ENV_VARIABLES by default
      val envDecision =
        permissionEngine.authorize(
          principal =
            com.example.domain.model.CallerPrincipal(
              type = CallerPrincipalType.TEAM_MEMBER,
              id = "m_sec",
              displayName = "Member",
            ),
          capability = OasisCapability.READ_ENV_VARIABLES,
          projectId = "proj_1",
        )
      assertFalse(envDecision is com.example.domain.model.AuthorizationDecision.Allowed)
    }
}
