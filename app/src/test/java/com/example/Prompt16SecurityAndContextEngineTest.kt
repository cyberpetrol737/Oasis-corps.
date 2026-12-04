package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.RemoteGradleBuildExecutor
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.git.GitRepositoryService
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.ProviderValidation
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.publishing.DeploymentSafetyChecker
import com.example.data.publishing.ProjectPublishingService
import com.example.data.publishing.PwaReadinessChecker
import com.example.data.security.CredentialInventoryService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.ContextBudgetManager
import com.example.data.workspace.GatewayToolResult
import com.example.data.workspace.ModelContextCatalog
import com.example.data.workspace.ProjectConfigSnapshot
import com.example.data.workspace.RegisteredToolDefinition
import com.example.data.workspace.RoutedWorkspaceRequest
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.data.workspace.ToolHandler
import com.example.data.workspace.WorkspaceAiOrchestrator
import com.example.domain.model.AuditOutcome
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ContextCompressionStage
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PriorityModelEntry
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceToolTrace
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt16SecurityAndContextEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var vault: InMemoryCredentialVault
  private lateinit var auditLogger: SecurityAuditLogger
  private lateinit var permissionEngine: PermissionAuthorizationEngine
  private lateinit var toolGateway: ToolExecutionGateway
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private val servers = mutableListOf<HttpServer>()

  private data class HttpResp(
    val code: Int,
    val body: String,
    val contentType: String = "application/json",
  )

  @OptIn(ExperimentalCoroutinesApi::class)
  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    context = ApplicationProvider.getApplicationContext()
    File(context.filesDir, "oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v12_v13_test.db").delete()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    vault = InMemoryCredentialVault()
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
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService =
      ProviderService(
        repository = providerRepo,
        credentialVault = vault,
        adapterRegistry = ProviderAdapterRegistry(),
        auditLogger = auditLogger,
      )
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
    db.close()
    File(context.filesDir, "oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v12_v13_test.db").delete()
    Dispatchers.resetMain()
  }

  private fun startLoopbackServer(
    handler: (path: String, headers: Map<String, String>, body: String) -> HttpResp,
  ): String {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val headers =
        exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
      val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val resp = handler(path, headers, body)
      val bytes = resp.body.toByteArray(Charsets.UTF_8)
      exchange.responseHeaders.add("Content-Type", resp.contentType)
      exchange.sendResponseHeaders(resp.code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    servers += server
    return "http://127.0.0.1:${server.address.port}"
  }

  private suspend fun createSampleProject(name: String): com.example.domain.model.Project {
    val res =
      projectService.createProject(
        CreateProjectRequest(
          name = name,
          description = "Constraint: always keep core logic pure Kotlin and secure.",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      )
    check(res is ProjectOperationResult.Success)
    return res.data
  }

  private suspend fun createOpenAiProvider(
    name: String,
    baseUrl: String,
    apiKey: String,
    modelId: String,
    displayName: String,
    contextWindowTokens: Int? = null,
  ): Triple<String, String, String> {
    val res =
      providerService.createProvider(
        CreateProviderRequest(
          name = name,
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Primary",
              baseUrl = baseUrl,
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = apiKey,
          models =
            listOf(
              DraftModelInput(
                modelId = modelId,
                displayName = displayName,
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
                contextWindowTokens = contextWindowTokens,
                isDefault = true,
              )
            ),
        )
      )
    check(res is ProviderOperationResult.Success)
    val prov = res.data
    val cfg = prov.configs.first()
    return Triple(prov.id, cfg.id, prov.models.first().modelId)
  }

  @Test
  fun unauthorizedCapabilityAndUnknownTools_areBlockedAndAuditLogged() = runBlocking {
    val project = createSampleProject("AuthBlockedApp")
    val aiPrincipal = CallerPrincipal.aiModel("p1", "c1", "gpt-test", "TestModel")
    val mcpPrincipal = CallerPrincipal(CallerPrincipalType.MCP_SERVER, "mcp_local", "MCP Server")

    assertTrue(
      permissionEngine.authorize(aiPrincipal, OasisCapability.ACCESS_MCP_TOOLS, project.id)
        is AuthorizationDecision.Denied
    )
    assertTrue(
      permissionEngine.authorize(aiPrincipal, OasisCapability.ANDROID_DEVICE_INTERACTION, project.id)
        is AuthorizationDecision.Denied
    )
    assertTrue(
      permissionEngine.authorize(aiPrincipal, OasisCapability.PERFORM_DEPLOYMENTS, project.id)
        is AuthorizationDecision.Denied
    )
    assertTrue(
      permissionEngine.authorize(mcpPrincipal, OasisCapability.MODIFY_PROJECT_FILES, project.id)
        is AuthorizationDecision.Denied
    )

    val gateway = projectService.fileGatewayFor(project.id)
    // Register a future-extension MCP tool via the unified registry
    toolGateway.registerTool(
      RegisteredToolDefinition(
        name = "mcp_probe",
        requiredCapability = OasisCapability.ACCESS_MCP_TOOLS,
        isSensitive = true,
        allowedParams = emptySet(),
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult = error("Should never execute without authorization")
          },
      )
    )

    val unregisteredRes =
      toolGateway.executeTool(
        call = ProviderToolCallRequest("call_1", "shell_exec", """{"cmd":"id"}"""),
        context = ToolExecutionContext(project.id, aiPrincipal, gateway),
      )
    assertTrue(unregisteredRes.wasPermissionDenied)
    assertEquals(ToolExecutionOutcome.REJECTED, unregisteredRes.trace.outcome)

    val mcpRes =
      toolGateway.executeTool(
        call = ProviderToolCallRequest("call_2", "mcp_probe", "{}"),
        context = ToolExecutionContext(project.id, aiPrincipal, gateway),
      )
    assertTrue(mcpRes.wasPermissionDenied)
    assertEquals(ToolExecutionOutcome.REJECTED, mcpRes.trace.outcome)

    val logs = auditLogger.getAuditLogs()
    assertTrue(logs.any { it.eventType == SecurityAuditEventType.PERMISSION_DENIED && it.toolName == "shell_exec" })
    assertTrue(logs.any { it.eventType == SecurityAuditEventType.PERMISSION_DENIED && it.toolName == "mcp_probe" })
  }

  @Test
  fun strictProjectIsolation_grantInProjectA_neverAppliesToProjectB() = runBlocking {
    val projectA = createSampleProject("IsolatedProjectA")
    val projectB = createSampleProject("IsolatedProjectB")

    check(fileService.createFile(projectA.id, ".env", "API_TOKEN=alpha_secret_token_111") is ProjectOperationResult.Success)
    check(fileService.createFile(projectB.id, ".env", "API_TOKEN=beta_secret_token_222") is ProjectOperationResult.Success)

    val aiPrincipal = CallerPrincipal.aiModel("prov1", "cfg1", "model-x", "Model X")

    // Grant READ_ENV_VARIABLES ONLY for Project A
    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = "model-x",
      capability = OasisCapability.READ_ENV_VARIABLES,
      scopeProjectId = projectA.id,
      level = PermissionDecisionLevel.ALLOW,
      note = "Only Project A",
    )

    assertTrue(
      permissionEngine.authorize(aiPrincipal, OasisCapability.READ_ENV_VARIABLES, projectA.id)
        is AuthorizationDecision.Allowed
    )
    assertTrue(
      permissionEngine.authorize(aiPrincipal, OasisCapability.READ_ENV_VARIABLES, projectB.id)
        is AuthorizationDecision.Denied
    )

    // ToolGateway reading .env in Project B MUST fail and log blocked exposure
    val resB =
      toolGateway.executeTool(
        call = ProviderToolCallRequest("c_b", "read_file", """{"path":".env"}"""),
        context =
          ToolExecutionContext(
            projectId = projectB.id,
            principal = aiPrincipal,
            gateway = projectService.fileGatewayFor(projectB.id),
            knownSecrets = listOf("beta_secret_token_222"),
          ),
      )
    assertTrue(resB.wasPermissionDenied)
    assertFalse(resB.resultJson.contains("beta_secret_token_222"))

    val logs = auditLogger.getAuditLogs()
    assertTrue(
      logs.any {
        it.projectId == projectB.id &&
          it.eventType == SecurityAuditEventType.CREDENTIAL_BLOCKED_LEAK
      }
    )
    assertFalse(logs.any { it.summary.contains("beta_secret_token_222") || it.details.contains("beta_secret_token_222") })
  }

  @Test
  fun revokingPermissionDuringInFlightExecution_immediatelyCancelsOperation() = runBlocking {
    val project = createSampleProject("RevokeInFlightProject")
    val mcpPrincipal = CallerPrincipal(CallerPrincipalType.MCP_SERVER, "mcp_worker", "MCP Worker")

    val grant =
      permissionEngine.grantPermission(
        principalType = CallerPrincipalType.MCP_SERVER,
        principalId = "mcp_worker",
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        scopeProjectId = project.id,
        level = PermissionDecisionLevel.ALLOW,
      )

    val started = CompletableDeferred<Unit>()
    toolGateway.registerTool(
      RegisteredToolDefinition(
        name = "long_mcp_sync",
        requiredCapability = OasisCapability.ACCESS_MCP_TOOLS,
        isSensitive = true,
        handler =
          object : ToolHandler {
            override suspend fun execute(
              call: ProviderToolCallRequest,
              args: JSONObject,
              context: ToolExecutionContext,
            ): GatewayToolResult {
              started.complete(Unit)
              awaitCancellation()
            }
          },
      )
    )

    val execDeferred =
      async(Dispatchers.Default) {
        toolGateway.executeTool(
          call = ProviderToolCallRequest("call_live", "long_mcp_sync", "{}"),
          context =
            ToolExecutionContext(
              projectId = project.id,
              principal = mcpPrincipal,
              gateway = projectService.fileGatewayFor(project.id),
            ),
        )
      }

    withTimeout(3_000) { started.await() }
    assertTrue(permissionEngine.revokePermission(grant.id))

    val result = withTimeout(3_000) { execDeferred.await() }
    assertTrue(result.wasCancelled)
    assertEquals(ToolExecutionOutcome.REJECTED, result.trace.outcome)
    assertTrue(
      permissionEngine.authorize(mcpPrincipal, OasisCapability.ACCESS_MCP_TOOLS, project.id)
        is AuthorizationDecision.Denied
    )
    val logs = auditLogger.getAuditLogs()
    assertTrue(logs.any { it.eventType == SecurityAuditEventType.PERMISSION_REVOKED })
    assertTrue(logs.any { it.eventType == SecurityAuditEventType.TOOL_CANCELLED })
  }

  @Test
  fun modelCannotBypassToolGateway_throughWorkspaceAiOrchestrator() = runBlocking {
    val project = createSampleProject("GatewayEnforcedProject")
    check(fileService.createFile(project.id, ".env", "STRIPE_KEY=sk_live_never_expose_444") is ProjectOperationResult.Success)

    val turnCount = AtomicInteger(0)
    val serverUrl =
      startLoopbackServer { _, _, body ->
        val callNum = turnCount.incrementAndGet()
        if (callNum == 1) {
          assertFalse("Prompt body must never contain .env secret!", body.contains("sk_live_never_expose_444"))
          HttpResp(
            200,
            JSONObject()
              .put("id", "chatcmpl_1")
              .put(
                "choices",
                JSONArray().put(
                  JSONObject()
                    .put("finish_reason", "tool_calls")
                    .put(
                      "message",
                      JSONObject()
                        .put("role", "assistant")
                        .put("content", "")
                        .put(
                          "tool_calls",
                          JSONArray()
                            .put(
                              JSONObject()
                                .put("id", "tc_1")
                                .put("type", "function")
                                .put(
                                  "function",
                                  JSONObject()
                                    .put("name", "unregistered_shell")
                                    .put("arguments", """{"cmd":"cat .env"}"""),
                                )
                            )
                            .put(
                              JSONObject()
                                .put("id", "tc_2")
                                .put("type", "function")
                                .put(
                                  "function",
                                  JSONObject()
                                    .put("name", "read_file")
                                    .put("arguments", """{"path":".env"}"""),
                                )
                            ),
                        ),
                    ),
                ),
              )
              .toString(),
          )
        } else {
          assertFalse("Tool response body must never expose secret!", body.contains("sk_live_never_expose_444"))
          HttpResp(
            200,
            JSONObject()
              .put("id", "chatcmpl_2")
              .put(
                "choices",
                JSONArray().put(
                  JSONObject()
                    .put("finish_reason", "stop")
                    .put(
                      "message",
                      JSONObject()
                        .put("role", "assistant")
                        .put("content", "Tools were blocked by Oasis security gateway."),
                    ),
                ),
              )
              .toString(),
          )
        }
      }

    val (_, cfgId, modelId) =
      createOpenAiProvider("Local", serverUrl, "sk-prov-secret-123456", "gpt-sec", "GPT Sec", 64_000)
    val orchestrator = projectService.createAiOrchestrator(providerService)
    val result =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = "conv_1",
          userPrompt = "Try running shell and reading .env",
          explicitManualConfigId = cfgId,
          explicitManualModelId = modelId,
        )
      )

    assertTrue("Expected success, got error: ${result.errorMessage}", result.success)
    assertEquals(2, result.toolTraces.size)
    assertTrue(result.toolTraces.all { it.outcome == ToolExecutionOutcome.REJECTED || it.outcome == ToolExecutionOutcome.FAILED })
    val logs = auditLogger.getAuditLogs()
    assertTrue(logs.any { it.toolName == "unregistered_shell" && it.eventType == SecurityAuditEventType.PERMISSION_DENIED })
    assertTrue(logs.any { it.eventType == SecurityAuditEventType.CREDENTIAL_BLOCKED_LEAK && it.summary.contains("tool:read_file") })
  }

  @Test
  fun secretLeakagePrevention_acrossExportsGitStagingDeployContextAndLogs() = runBlocking {
    val project = createSampleProject("SecretLeakProject")
    val apiSecret = "sk-oasis-test-key-abcdef1234567890"
    val ghToken = "ghp_OasisSecretGitHubToken99887766"
    val envSecret = "super_secret_db_password_98765"

    check(fileService.createFile(project.id, ".env", "DB_PASS=$envSecret\n") is ProjectOperationResult.Success)
    check(fileService.createFile(project.id, ".env.example", "DB_PASS=\n") is ProjectOperationResult.Success)
    check(fileService.createFile(project.id, "signing/release.jks", "KEYSTORE_BINARY_DATA") is ProjectOperationResult.Success)
    check(fileService.createFile(project.id, "app.html", "<html><body>Hello Oasis</body></html>") is ProjectOperationResult.Success)

    // 1. Audit logger & SensitiveDataRedactor redaction
    auditLogger.logEvent(
      eventType = SecurityAuditEventType.TOOL_FAILED,
      outcome = AuditOutcome.FAILED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = project.id,
      summary = "Failed with key $apiSecret and token $ghToken",
      details = "Raw secret leaked in exception: $envSecret",
      knownSecrets = listOf(apiSecret, ghToken, envSecret),
    )
    val storedAuditText =
      auditLogger.getAuditLogs().joinToString("\n") { "${it.summary}\n${it.details}" }
    assertFalse(storedAuditText.contains(apiSecret))
    assertFalse(storedAuditText.contains(ghToken))
    assertFalse(storedAuditText.contains(envSecret))
    assertTrue(ProviderValidation.sanitizeMessage("Error https://api.example.com?key=AIzaSyDummyTestKey123456789012345678").contains("[REDACTED"))

    // 2. ContextBudgetManager / AI context excludes .env and release.jks, retains .env.example
    val allFiles = projectRepo.getFilesForProject(project.id)
    val fitted =
      ContextBudgetManager.prepareAndFitBudget(
        config =
          ProjectConfigSnapshot(
            projectId = project.id,
            name = project.name,
            description = project.description,
            type = project.type,
            framework = project.framework,
            runtime = project.runtime,
            buildTarget = project.buildTarget,
            buildCompatibility = project.buildCompatibility,
            status = project.status,
            archived = false,
            category = project.category,
            activeBranch = "main",
            fileCount = allFiles.count { !it.isDirectory },
            directoryCount = allFiles.count { it.isDirectory },
          ),
        allFiles = allFiles,
        explicitIncludedPaths = setOf(".env", ".env.example", "signing/release.jks", "app.html"),
        unsavedOverrides = emptyMap(),
        conversationHistory = emptyList(),
        nativeToolsEnabled = true,
        tools = WorkspaceAiOrchestrator.defaultToolSpecs(),
        modelId = "hydrogen-4",
        modelDisplayName = "Hydrogen 4",
      )
    assertFalse(fitted.systemPrompt.contains(envSecret))
    assertFalse(fitted.systemPrompt.contains("KEYSTORE_BINARY_DATA"))
    assertTrue(fitted.includedFilePaths.contains("app.html"))
    assertTrue(fitted.includedFilePaths.contains(".env.example"))
    assertFalse(fitted.includedFilePaths.contains(".env"))
    assertTrue(fitted.breakdown.excludedSecretPathsCount >= 2)

    // 3. ZIP export excludes secret files while preserving .env.example & app.html
    val zipBytes = ByteArrayOutputStream()
    val exportRes = projectService.exportProjectToZip(project.id, zipBytes)
    assertTrue(exportRes is ProjectOperationResult.Success)
    val zipEntries = mutableSetOf<String>()
    ZipInputStream(ByteArrayInputStream(zipBytes.toByteArray())).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        zipEntries += entry.name
        entry = zis.nextEntry
      }
    }
    assertTrue(zipEntries.contains("app.html"))
    assertTrue(zipEntries.contains(".env.example"))
    assertFalse(zipEntries.contains(".env"))
    assertFalse(zipEntries.contains("signing/release.jks"))

    // 4. Git staging skips .env & release.jks and logs blocked exposure
    val gitService = GitRepositoryService(projectRepo, fileService, auditLogger = auditLogger)
    val initRes = gitService.initRepository(project.id, createInitialCommit = false)
    assertTrue(initRes is ProjectOperationResult.Success)
    val stageRes = gitService.stageAll(project.id)
    assertTrue(stageRes is ProjectOperationResult.Success)
    val gitState = (stageRes as ProjectOperationResult.Success).data
    assertTrue(gitState.stagedEntries.none { SecretFilePolicy.isSecretFilePath(it.path) })

    // 5. Web deploy payload collector omits .env & keystores
    val buildMgr =
      AndroidBuildManager(
        context,
        projectService,
        credentialVault = vault,
        executionBackend = RemoteGradleBuildExecutor(BuildArtifactStorage(context), projectService.archiveService),
      )
    val pubSvc =
      ProjectPublishingService(
        projectService = projectService,
        buildManager = buildMgr,
        gitService = gitService,
        credentialVault = vault,
        diagnosticsEngine = ProjectDiagnosticsEngine(),
        pwaChecker = PwaReadinessChecker(),
        safetyChecker = DeploymentSafetyChecker(),
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
      )
    val payloads =
      pubSvc.collectPublishablePayloads(
        projectRoot = fileService.projectDirectory(project.id),
        savedFiles = allFiles,
        unsavedOverrides = emptyMap(),
        outputDirectory = "",
      )
    assertTrue(payloads.any { it.deployPath == "app.html" })
    assertTrue(payloads.none { it.deployPath == ".env" })
    assertTrue(payloads.none { it.deployPath == "signing/release.jks" })

    // 6. Masked credential inventory exposes only masked values
    vault.saveApiKey("test_cred_1", apiSecret)
    val inventory =
      CredentialInventoryService(vault, providerRepo, projectRepo, auditLogger).listMaskedInventory()
    assertTrue(inventory.none { it.maskedPreview.contains("abcdef123456") })
  }

  @Test
  fun contextBudgetCatalog_supportsHydrogen4_1M_andConservativeFallback_andTracksAllBuckets() {
    val h4 = ModelContextCatalog.resolveLimit("hydrogen-4", null)
    assertEquals(1_000_000, h4.tokens)
    val h4Space = ModelContextCatalog.resolveLimit("Hydrogen 4 Ultra", null)
    assertEquals(1_000_000, h4Space.tokens)
    val unknown = ModelContextCatalog.resolveLimit("custom-local-unnamed-v0", null)
    assertEquals(ModelContextCatalog.CONSERVATIVE_FALLBACK_LIMIT, unknown.tokens)
    assertEquals(32_768, unknown.tokens)

    val project = runBlocking { createSampleProject("BudgetBucketsProject") }
    val allFiles = runBlocking { projectRepo.getFilesForProject(project.id) }
    val tools = WorkspaceAiOrchestrator.defaultToolSpecs()
    val history =
      listOf(
        ProjectAiMessage("m1", project.id, "c1", ProjectAiRole.USER, "Explain index.html", createdAtEpochMs = 1L),
        ProjectAiMessage("m2", project.id, "c1", ProjectAiRole.ASSISTANT, "It renders Hello Oasis.", createdAtEpochMs = 2L),
      )

    val fitted =
      ContextBudgetManager.prepareAndFitBudget(
        config =
          ProjectConfigSnapshot(
            projectId = project.id,
            name = project.name,
            description = project.description,
            type = project.type,
            framework = project.framework,
            runtime = project.runtime,
            buildTarget = project.buildTarget,
            buildCompatibility = project.buildCompatibility,
            status = project.status,
            archived = false,
            category = project.category,
            activeBranch = "main",
            fileCount = allFiles.size,
            directoryCount = 0,
          ),
        allFiles = allFiles,
        explicitIncludedPaths = setOf("index.html"),
        unsavedOverrides = emptyMap(),
        conversationHistory = history,
        nativeToolsEnabled = true,
        tools = tools,
        modelId = "hydrogen-4",
        modelDisplayName = "Hydrogen 4",
      )

    val b = fitted.breakdown
    assertEquals(1_000_000, b.modelContextLimit)
    assertFalse(b.exceedsLimit)
    assertTrue(b.systemInstructionsTokens > 0)
    assertTrue(b.projectInstructionsTokens > 0)
    assertTrue(b.toolSchemasTokens > 0)
    assertTrue(b.reservedOutputTokens > 0)
    assertTrue(b.safetyBufferTokens > 0)
    assertTrue(b.providerOverheadTokens > 0)
    assertEquals(
      b.totalInputTokens +
        b.toolSchemasTokens +
        b.providerOverheadTokens +
        b.reservedOutputTokens +
        b.safetyBufferTokens,
      b.totalRequiredTokens,
    )
    assertTrue(b.totalRequiredTokens <= b.modelContextLimit)
  }

  @Test
  fun compressionPreservesInstructionsManifestsDecisionsAndRecentTurns_whileTrimmingOldHistoryAndVerboseTools() = runBlocking {
    val project = createSampleProject("CompressionPreservationProject")
    check(
      fileService.writeFile(
        project.id,
        "package.json",
        """{"name":"oasis-app","version":"1.2.3","dependencies":{"preact":"10.0.0"}}""",
      ) is ProjectOperationResult.Success
    )
    val bigSource = "val item = 1\n".repeat(4_000)
    check(fileService.writeFile(project.id, "src/LargeModule.kt", bigSource) is ProjectOperationResult.Success)

    val history =
      (1..12).map { i ->
        val content =
          if (i == 2) "Decision: must always use deterministic SQLite transactions for persistence."
          else "Turn #$i analysis note: " + "lorem ipsum dolor sit amet ".repeat(18)
        ProjectAiMessage(
          id = "msg_$i",
          projectId = project.id,
          conversationId = "conv_cmp",
          role = if (i % 2 == 1) ProjectAiRole.USER else ProjectAiRole.ASSISTANT,
          content = content,
          createdAtEpochMs = i * 1_000L,
        )
      }

    val verboseToolLoop =
      listOf(
        ProviderChatMessage(role = "user", content = "Turn #12 analysis note: inspect LargeModule and list files."),
        ProviderChatMessage(
          role = "assistant",
          content = "",
          toolCalls =
            listOf(
              ProviderToolCallRequest("tc_old", "read_file", """{"path":"src/LargeModule.kt"}"""),
              ProviderToolCallRequest("tc_new", "list_files", "{}"),
            ),
        ),
        ProviderChatMessage(
          role = "tool",
          toolCallId = "tc_old",
          toolName = "read_file",
          content = JSONObject().put("path", "src/LargeModule.kt").put("content", "x".repeat(30_000)).toString(),
        ),
        ProviderChatMessage(
          role = "tool",
          toolCallId = "tc_new",
          toolName = "list_files",
          content = JSONObject().put("count", 3).put("content", "ok").toString(),
        ),
      )

    val allFiles = projectRepo.getFilesForProject(project.id)
    val fitted =
      ContextBudgetManager.prepareAndFitBudget(
        config =
          ProjectConfigSnapshot(
            projectId = project.id,
            name = project.name,
            description = project.description,
            type = project.type,
            framework = project.framework,
            runtime = project.runtime,
            buildTarget = project.buildTarget,
            buildCompatibility = project.buildCompatibility,
            status = project.status,
            archived = false,
            category = project.category,
            activeBranch = "main",
            fileCount = allFiles.size,
            directoryCount = 0,
          ),
        allFiles = allFiles,
        explicitIncludedPaths = linkedSetOf("package.json", "src/LargeModule.kt"),
        unsavedOverrides = emptyMap(),
        conversationHistory = history,
        liveLoopMessages = verboseToolLoop,
        nativeToolsEnabled = true,
        tools = WorkspaceAiOrchestrator.defaultToolSpecs(),
        modelId = "compact-16k",
        modelDisplayName = "Compact 16K",
        configuredContextWindowTokens = 16_384,
        aggressiveCompression = false,
      )

    val b = fitted.breakdown
    assertFalse(b.exceedsLimit)
    assertTrue(b.compressionApplied)
    assertTrue(b.summarizedOlderTurnCount > 0)
    assertTrue(fitted.systemPrompt.contains("deterministic SQLite transactions"))
    assertTrue(fitted.includedFilePaths.contains("package.json"))
    assertTrue(fitted.conversationMessages.any { it.content.contains("Turn #12") })
    assertTrue(
      b.compressedStages.contains(ContextCompressionStage.OLDER_HISTORY_SUMMARIZED) &&
        b.compressedStages.contains(ContextCompressionStage.TOOL_OUTPUTS_COMPRESSED)
    )
    val oldToolMsg = fitted.conversationMessages.firstOrNull { it.toolCallId == "tc_old" }
    assertNotNull(oldToolMsg)
    assertTrue(oldToolMsg!!.content.length < 1_000)
  }

  @Test
  fun failoverRecalculatesForSmallerModel_andOversizedIrreducibleBlockedBeforeHttp_andMaxOneContextRetry() = runBlocking {
    val project = createSampleProject("FailoverAndBlockProject")

    // Case A: Failover from 1M primary (503) to 16K secondary (200) -> fits inside 16K
    val failoverBodies = mutableListOf<Pair<String, String>>()
    val failoverServerUrl =
      startLoopbackServer { _, _, body ->
        val json = JSONObject(body)
        val model = json.optString("model")
        failoverBodies += model to body
        if (model == "primary-1m") {
          HttpResp(503, """{"error":{"message":"Service temporarily overloaded"}}""")
        } else {
          HttpResp(
            200,
            JSONObject()
              .put("id", "c_failover_ok")
              .put(
                "choices",
                JSONArray().put(
                  JSONObject()
                    .put("finish_reason", "stop")
                    .put("message", JSONObject().put("role", "assistant").put("content", "Handled via 16k failover.")),
                ),
              )
              .put("usage", JSONObject().put("prompt_tokens", 1200).put("completion_tokens", 20))
              .toString(),
          )
        }
      }

    val (primaryProvId, primaryCfgId, primaryModelId) =
      createOpenAiProvider("Primary1M", failoverServerUrl, "sk-p1-111111", "primary-1m", "Primary 1M", 1_000_000)
    val (secondaryProvId, secondaryCfgId, secondaryModelId) =
      createOpenAiProvider("Fallback16K", failoverServerUrl, "sk-p2-222222", "fallback-16k", "Fallback 16K", 16_384)

    providerService.saveRoutingPolicy(
      RoutingPolicyConfig(
        routingMode = ModelRoutingMode.PRIORITY,
        allowFailoverInAutomaticModes = true,
        priorityOrder =
          listOf(
            PriorityModelEntry(
              configId = primaryCfgId,
              modelId = primaryModelId,
              providerId = primaryProvId,
              displayLabel = "Primary 1M",
            ),
            PriorityModelEntry(
              configId = secondaryCfgId,
              modelId = secondaryModelId,
              providerId = secondaryProvId,
              displayLabel = "Fallback 16K",
            ),
          ),
      )
    )

    val orchestrator = projectService.createAiOrchestrator(providerService)
    val failoverRes =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = "conv_fo",
          userPrompt = "Summarize the project concisely.",
        )
      )
    assertTrue(failoverRes.success)
    assertTrue(failoverRes.fallbackOccurred)
    assertEquals("fallback-16k", failoverRes.modelUsed)
    assertEquals(16_384, failoverRes.finalContextBudget?.modelContextLimit)
    assertFalse(failoverRes.finalContextBudget?.exceedsLimit ?: true)

    // Case B: Oversized irreducible prompt is BLOCKED BEFORE any HTTP request!
    val tinyHttpCalls = AtomicInteger(0)
    val tinyServerUrl =
      startLoopbackServer { _, _, _ ->
        tinyHttpCalls.incrementAndGet()
        HttpResp(200, "{}")
      }
    val (_, tinyCfgId, tinyModelId) =
      createOpenAiProvider("TinyModelProv", tinyServerUrl, "sk-tiny-333333", "tiny-1k", "Tiny 1K", 1_024)
    providerService.saveRoutingPolicy(
      RoutingPolicyConfig(
        routingMode = ModelRoutingMode.MANUAL,
        allowManualModeFailover = false,
        preferredConfigId = tinyCfgId,
        preferredModelId = tinyModelId,
      )
    )
    val massiveIrreduciblePrompt = "A".repeat(12_000)
    val blockedRes =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = "conv_blocked",
          userPrompt = massiveIrreduciblePrompt,
          explicitManualConfigId = tinyCfgId,
          explicitManualModelId = tinyModelId,
        )
      )
    assertFalse(blockedRes.success)
    assertEquals(ProviderErrorCategory.CONTEXT_LENGTH, blockedRes.errorCategory)
    assertEquals(0, tinyHttpCalls.get())
    assertTrue(blockedRes.finalContextBudget?.exceedsLimit == true)

    // Case C: HTTP context_length_exceeded triggers AT MOST 1 bounded retry (max 2 requests)
    val retryCalls = AtomicInteger(0)
    val retryServerUrl =
      startLoopbackServer { _, _, _ ->
        retryCalls.incrementAndGet()
        HttpResp(
          400,
          """{"error":{"code":"context_length_exceeded","message":"This model's maximum context length exceeded"}}""",
        )
      }
    val (_, retryCfgId, retryModelId) =
      createOpenAiProvider("CtxRetryProv", retryServerUrl, "sk-retry-444444", "retry-32k", "Retry 32K", 32_768)
    providerService.saveRoutingPolicy(
      RoutingPolicyConfig(
        routingMode = ModelRoutingMode.MANUAL,
        allowManualModeFailover = false,
        preferredConfigId = retryCfgId,
        preferredModelId = retryModelId,
      )
    )
    val retryRes =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = "conv_retry",
          userPrompt = "Hello",
          explicitManualConfigId = retryCfgId,
          explicitManualModelId = retryModelId,
        )
      )
    assertFalse(retryRes.success)
    assertEquals(ProviderErrorCategory.CONTEXT_LENGTH, retryRes.errorCategory)
    assertEquals(2, retryCalls.get())
  }

  @Test
  fun roomMigration12To13_preservesExistingProjectsAndCreatesSecurityTables() = runBlocking {
    val dbName = "migration_v12_v13_test.db"
    val dbFile = context.getDatabasePath(dbName)
    dbFile.parentFile?.mkdirs()

    val v12Helper =
      FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : SupportSQLiteOpenHelper.Callback(12) {
              override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                  """
                  CREATE TABLE IF NOT EXISTS `projects` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `description` TEXT NOT NULL,
                    `type` TEXT NOT NULL,
                    `framework` TEXT NOT NULL,
                    `runtime` TEXT NOT NULL,
                    `buildTarget` TEXT NOT NULL,
                    `buildCompatibility` TEXT NOT NULL,
                    `iconKey` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `templateId` TEXT NOT NULL,
                    `rootPath` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `archived` INTEGER NOT NULL,
                    `createdAtEpochMs` INTEGER NOT NULL,
                    `updatedAtEpochMs` INTEGER NOT NULL,
                    `lastOpenedAtEpochMs` INTEGER,
                    `version` INTEGER NOT NULL,
                    `activeBranch` TEXT,
                    PRIMARY KEY(`id`)
                  )
                  """.trimIndent()
                )
                db.execSQL(
                  """
                  INSERT INTO `projects` VALUES (
                    'proj_v12', 'Legacy v12 Project', 'Survives migration', 'WEB_APP', 'VANILLA_WEB',
                    'Browser', 'ANDROID_APK', 'UNSUPPORTED', 'web', 'Web', 'tpl', 'oasis_projects/proj_v12',
                    'ACTIVE', 0, 1000, 1000, 1000, 1, 'main'
                  )
                  """.trimIndent()
                )
              }

              override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
          )
          .build()
      )
    val v12Db = v12Helper.writableDatabase
    try {
      OasisDatabaseMigrations.MIGRATION_12_13.migrate(v12Db)

      v12Db.query("SELECT `name` FROM `projects` WHERE `id` = 'proj_v12'").use { c ->
        assertTrue(c.moveToFirst())
        assertEquals("Legacy v12 Project", c.getString(0))
      }

      listOf("security_permission_grants", "security_audit_logs").forEach { table ->
        v12Db.query("SELECT COUNT(*) FROM `$table`").use { c ->
          assertTrue(c.moveToFirst())
          assertEquals(0, c.getInt(0))
        }
      }

      v12Db.execSQL(
        """
        INSERT INTO `security_permission_grants` VALUES (
          'grant_1', 'AI_MODEL', '*', 'MODIFY_PROJECT_FILES', 'proj_v12', NULL, 'ALLOW', 'migrated', 1000, 1000
        )
        """.trimIndent()
      )
      v12Db.execSQL(
        """
        INSERT INTO `security_audit_logs` VALUES (
          'log_1', 1000, 'PERMISSION_GRANTED', 'ALLOWED', 'WORKSPACE_USER', 'user', 'Workspace User',
          'proj_v12', 'MODIFY_PROJECT_FILES', NULL, NULL, 'Granted permission', ''
        )
        """.trimIndent()
      )
      v12Db.query("SELECT COUNT(*) FROM `security_permission_grants`").use { c ->
        assertTrue(c.moveToFirst())
        assertEquals(1, c.getInt(0))
      }
      v12Db.query("SELECT COUNT(*) FROM `security_audit_logs`").use { c ->
        assertTrue(c.moveToFirst())
        assertEquals(1, c.getInt(0))
      }
    } finally {
      v12Db.close()
      v12Helper.close()
      dbFile.delete()
    }
  }
}
