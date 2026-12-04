package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ModelRoutingEngine
import com.example.data.providers.ProviderService
import com.example.data.providers.UsageTrackingService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.RoutedWorkspaceRequest
import com.example.data.workspace.WorkspaceAiOrchestrator
import com.example.domain.model.AIProvider
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.PriorityModelEntry
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.ProviderUsageMetadata
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkspaceTaskType
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt13RoutingAndUsageEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private lateinit var vault: InMemoryCredentialVault
  private val servers = mutableListOf<HttpServer>()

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
    projectService = ProjectService(projectRepo, fileService, ProjectArchiveService())
    vault = InMemoryCredentialVault()
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    servers.forEach { it.stop(0) }
    servers.clear()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v9_v10_test.db").delete()
    Dispatchers.resetMain()
  }

  private fun startHttpServer(
    handler: (path: String, headers: Map<String, String>, body: String) -> HttpResponseSpec,
  ): String {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val headers =
        exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
      val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val spec = handler(path, headers, body)
      spec.headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
      exchange.responseHeaders.add("Content-Type", spec.contentType)
      val bytes = spec.body.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(spec.status, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    servers += server
    return "http://127.0.0.1:${server.address.port}"
  }

  private data class HttpResponseSpec(
    val status: Int,
    val body: String,
    val contentType: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
  )

  private suspend fun createSeedProvider(
    name: String,
    baseUrl: String,
    adapterType: ProviderAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
    rawApiKey: String = "sk-test-secret-1234",
    models: List<DraftModelInput>,
  ): AIProvider {
    val res =
      providerService.createProvider(
        CreateProviderRequest(
          name = name,
          preset =
            when (adapterType) {
              ProviderAdapterType.ANTHROPIC_MESSAGES -> ProviderPreset.ANTHROPIC_COMPATIBLE
              ProviderAdapterType.GOOGLE_GEMINI -> ProviderPreset.GOOGLE_GEMINI
              else -> ProviderPreset.OPENAI_COMPATIBLE
            },
          configDraft =
            ApiConfigDraft(
              label = "$name Config",
              baseUrl = baseUrl,
              adapterType = adapterType,
              enabled = true,
            ),
          rawApiKey = rawApiKey,
          models = models,
        )
      )
    return (res as ProviderOperationResult.Success).data
  }

  @Test
  fun `manual selection prevents silent model switching and honors explicit selection`() = runTest {
    val serverA = startHttpServer { _, _, _ ->
      HttpResponseSpec(401, """{"error":{"message":"Invalid key for A"}}""")
    }
    val serverBCalls = AtomicInteger(0)
    val serverB = startHttpServer { _, _, _ ->
      serverBCalls.incrementAndGet()
      HttpResponseSpec(
        200,
        """{"choices":[{"message":{"role":"assistant","content":"From B"}}]}""",
      )
    }

    val provA =
      createSeedProvider(
        name = "Alpha",
        baseUrl = "$serverA/v1",
        rawApiKey = "sk-alpha-bad-secret-1111",
        models = listOf(DraftModelInput("alpha-model", "Alpha Model", isDefault = true)),
      )
    val provB =
      createSeedProvider(
        name = "Beta",
        baseUrl = "$serverB/v1",
        rawApiKey = "sk-beta-good-secret-2222",
        models = listOf(DraftModelInput("beta-model", "Beta Model", isDefault = true)),
      )

    val project =
      (projectService.createProject(
        CreateProjectRequest(
          name = "ManualTestProj",
          description = "Desc",
          type = ProjectType.JS_TS,
          framework = ProjectFramework.JS_MODULE,
        )
      ) as ProjectOperationResult.Success).data
    val conv =
      (projectService.createConversation(project.id, "Session") as ProjectOperationResult.Success)
        .data

    val orchestrator = projectService.createAiOrchestrator(providerService)
    val res =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = conv.id,
          userPrompt = "Help with main.js",
          explicitManualConfigId = provA.configs.first().id,
          explicitManualModelId = "alpha-model",
          policyOverride =
            RoutingPolicyConfig(
              routingMode = ModelRoutingMode.MANUAL,
              allowManualModeFailover = false,
            ),
        )
      )

    assertFalse("Manual mode without failover enabled must not silently switch to Beta", res.success)
    assertEquals(0, serverBCalls.get())
    assertTrue(res.errorMessage.orEmpty().contains("Manual", ignoreCase = true) || res.errorMessage.orEmpty().contains("Invalid", ignoreCase = true))
    assertEquals(ProviderConnectionStatus.AUTH_ERROR, providerService.providers.first().first { it.id == provA.id }.configs.first().apiKeys.first().connectionStatus)
  }

  @Test
  fun `automatic priority and task-based routing select right candidates and explain why`() = runTest {
    val fastUrl = startHttpServer { _, _, _ -> HttpResponseSpec(200, """{"data":[]}""") }
    val proUrl = startHttpServer { _, _, _ -> HttpResponseSpec(200, """{"data":[]}""") }

    val fastProv =
      createSeedProvider(
        name = "FastProvider",
        baseUrl = "$fastUrl/v1",
        rawApiKey = "sk-fast-1234",
        models =
          listOf(
            DraftModelInput(
              modelId = "mini-fast",
              displayName = "Mini Fast",
              isDefault = true,
              capabilities = listOf(ModelCapability.CHAT, ModelCapability.FAST, ModelCapability.TOOLS),
            )
          ),
      )
    val proProv =
      createSeedProvider(
        name = "ProProvider",
        baseUrl = "$proUrl/v1",
        rawApiKey = "sk-pro-5678",
        models =
          listOf(
            DraftModelInput(
              modelId = "pro-architect",
              displayName = "Pro Architect",
              isDefault = true,
              capabilities =
                listOf(
                  ModelCapability.CHAT,
                  ModelCapability.CODING,
                  ModelCapability.REASONING,
                  ModelCapability.TOOLS,
                ),
            )
          ),
      )

    // Configure context windows & priority/costs explicitly
    val fastModel = fastProv.models.first()
    providerService.updateModelMetadata(
      modelRecordId = fastModel.id,
      modelId = fastModel.modelId,
      displayName = fastModel.displayName,
      capabilities = listOf(ModelCapability.CHAT, ModelCapability.FAST, ModelCapability.TOOLS),
      contextWindowTokens = 8_000,
      enabled = true,
      priorityOrder = 10,
      inputCostPer1MTokensUsd = 0.15,
      outputCostPer1MTokensUsd = 0.60,
    )
    val proModel = proProv.models.first()
    providerService.updateModelMetadata(
      modelRecordId = proModel.id,
      modelId = proModel.modelId,
      displayName = proModel.displayName,
      capabilities =
        listOf(
          ModelCapability.CHAT,
          ModelCapability.CODING,
          ModelCapability.REASONING,
          ModelCapability.TOOLS,
        ),
      contextWindowTokens = 200_000,
      enabled = true,
      priorityOrder = 20,
      inputCostPer1MTokensUsd = 3.0,
      outputCostPer1MTokensUsd = 15.0,
    )

    val providers = providerService.providers.first()

    // 1. TASK_BASED simple explanation -> routes to Mini Fast
    val explainClassify =
      ModelRoutingEngine.classifyTask(
        prompt = "Explain what this helper function does.",
        requestedTaskType = WorkspaceTaskType.AUTO_DETECT,
        estimatedPromptChars = 200,
        includedFileCount = 1,
        requiresWorkspaceTools = true,
      )
    assertEquals(WorkspaceTaskType.CODE_EXPLANATION, explainClassify.taskType)
    val explainDecision =
      ModelRoutingEngine.selectModel(
        providers = providers,
        policy = RoutingPolicyConfig(routingMode = ModelRoutingMode.TASK_BASED),
        taskClassification = explainClassify,
      )
    assertEquals("mini-fast", explainDecision.primaryCandidate?.model?.modelId)
    assertTrue(explainDecision.selectionReason.contains("Mini Fast"))

    // 2. TASK_BASED architecture planning with large context -> excludes 8k Mini Fast, picks 200k Pro Architect
    val archClassify =
      ModelRoutingEngine.classifyTask(
        prompt = "Refactor and plan the multi-module architecture design.",
        requestedTaskType = WorkspaceTaskType.AUTO_DETECT,
        estimatedPromptChars = 60_000, // ~15,800 tokens -> exceeds 8k context window of Mini Fast!
        includedFileCount = 4,
        requiresWorkspaceTools = true,
      )
    assertEquals(WorkspaceTaskType.ARCHITECTURE_PLANNING, archClassify.taskType)
    val archDecision =
      ModelRoutingEngine.selectModel(
        providers = providers,
        policy = RoutingPolicyConfig(routingMode = ModelRoutingMode.TASK_BASED),
        taskClassification = archClassify,
      )
    assertEquals("pro-architect", archDecision.primaryCandidate?.model?.modelId)

    // 3. PRIORITY mode follows explicit queue order regardless of rank
    val priorityDecision =
      ModelRoutingEngine.selectModel(
        providers = providers,
        policy =
          RoutingPolicyConfig(
            routingMode = ModelRoutingMode.PRIORITY,
            priorityOrder =
              listOf(
                PriorityModelEntry(proProv.configs.first().id, "pro-architect", proProv.id, "Pro"),
                PriorityModelEntry(fastProv.configs.first().id, "mini-fast", fastProv.id, "Mini"),
              ),
          ),
        taskClassification = explainClassify,
      )
    assertEquals("pro-architect", priorityDecision.primaryCandidate?.model?.modelId)
    assertEquals("mini-fast", priorityDecision.fallbackCandidates.firstOrNull()?.model?.modelId)

    // 4. Reusable future Create Teams role selection seam
    val architectRoleDecision =
      ModelRoutingEngine.selectModelForRole(
        roleName = "Architect",
        roleDescription = "Plans system boundaries and multi-module architecture",
        requiredCapabilities = listOf(ModelCapability.REASONING, ModelCapability.CODING),
        estimatedContextTokens = 16_000,
        providers = providers,
        policy = RoutingPolicyConfig(routingMode = ModelRoutingMode.TASK_BASED),
      )
    assertEquals("pro-architect", architectRoleDecision.primaryCandidate?.model?.modelId)
    assertTrue(architectRoleDecision.selectionReason.contains("Architect"))
  }

  @Test
  fun `temporary 429 rate limit triggers bounded failover preserving tool loop and recording cooldown`() =
    runTest {
      val primaryServer = startHttpServer { _, _, _ ->
        HttpResponseSpec(
          status = 429,
          body = """{"error":{"message":"Rate limit hit"}}""",
          headers =
            mapOf(
              "Retry-After" to "12",
              "x-ratelimit-remaining-requests" to "0",
            ),
        )
      }

      val backupStep = AtomicInteger(0)
      val backupServer = startHttpServer { path, _, _ ->
        assertEquals("/v1/chat/completions", path)
        val step = backupStep.incrementAndGet()
        if (step == 1) {
          HttpResponseSpec(
            status = 200,
            body =
              """{"choices":[{"message":{"role":"assistant","content":"","tool_calls":[{"id":"call_1","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"app.js\"}"}}]}}],"usage":{"prompt_tokens":120,"completion_tokens":30,"total_tokens":150}}""",
          )
        } else {
          HttpResponseSpec(
            status = 200,
            body =
              """{"choices":[{"message":{"role":"assistant","content":"Read app.js cleanly after failover."}}],"usage":{"prompt_tokens":180,"completion_tokens":40,"total_tokens":220}}""",
          )
        }
      }

      val primaryProv =
        createSeedProvider(
          name = "PrimaryRateLimited",
          baseUrl = "$primaryServer/v1",
          rawApiKey = "sk-primary-limit-111",
          models = listOf(DraftModelInput("primary-model", "Primary Model", isDefault = true)),
        )
      val backupProv =
        createSeedProvider(
          name = "BackupHealthy",
          baseUrl = "$backupServer/v1",
          rawApiKey = "sk-backup-ok-222",
          models = listOf(DraftModelInput("backup-model", "Backup Model", isDefault = true)),
        )
      providerService.updateModelMetadata(
        modelRecordId = backupProv.models.first().id,
        modelId = "backup-model",
        displayName = "Backup Model",
        capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
        contextWindowTokens = 64_000,
        enabled = true,
        priorityOrder = 2,
        inputCostPer1MTokensUsd = 1.0,
        outputCostPer1MTokensUsd = 2.0,
      )

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "FailoverProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data
      fileService.writeFile(project.id, "app.js", "console.log('oasis');")
      val conv =
        (projectService.createConversation(project.id, "Session") as ProjectOperationResult.Success)
          .data

      val orchestrator = projectService.createAiOrchestrator(providerService)
      val res =
        orchestrator.runRoutedTurn(
          RoutedWorkspaceRequest(
            projectId = project.id,
            projectName = project.name,
            conversationId = conv.id,
            userPrompt = "Inspect app.js",
            policyOverride =
              RoutingPolicyConfig(
                routingMode = ModelRoutingMode.PRIORITY,
                priorityOrder =
                  listOf(
                    PriorityModelEntry(primaryProv.configs.first().id, "primary-model", primaryProv.id, "Primary"),
                    PriorityModelEntry(backupProv.configs.first().id, "backup-model", backupProv.id, "Backup"),
                  ),
                allowFailoverInAutomaticModes = true,
                maxFailoverAttempts = 3,
              ),
          )
        )

      assertTrue("Turn must succeed after failover to healthy backup", res.success)
      assertTrue(res.fallbackOccurred)
      assertEquals(1, res.failoverHops.size)
      assertEquals(ProviderErrorCategory.RATE_LIMIT, res.failoverHops.first().errorCategory)
      assertEquals("backup-model", res.modelUsed)
      assertTrue(res.toolTraces.any { it.toolName == "read_file" })
      assertEquals(370, res.tokenUsageRecord?.totalTokens)
      assertEquals(UsageSource.ACTUAL_REPORTED, res.tokenUsageRecord?.usageSource)
      assertEquals(CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES, res.tokenUsageRecord?.costSource)

      val updatedPrimary = providerService.providers.first().first { it.id == primaryProv.id }
      val primaryCfg = updatedPrimary.configs.first()
      assertEquals(ProviderConnectionStatus.RATE_LIMITED, primaryCfg.connectionStatus)
      assertNotNull(primaryCfg.diagnostics.rateLimitResetEpochMs)
      assertEquals(0, primaryCfg.diagnostics.rateLimitRemainingRequests)

      val history = providerService.requestHistory.first()
      assertEquals(1, history.size)
      assertTrue(history.first().fallbackOccurred)
      assertEquals("backup-model", history.first().modelId)
      assertEquals(RequestExecutionStatus.SUCCEEDED, history.first().status)
    }

  @Test
  fun `multiple api keys management handles auth rotation once without retrying invalid key endlessly`() =
    runTest {
      val authAttemptsForBadKey = AtomicInteger(0)
      val authAttemptsForGoodKey = AtomicInteger(0)
      val serverUrl = startHttpServer { _, headers, _ ->
        val auth = headers["authorization"].orEmpty()
        if (auth.contains("sk-key1-invalid")) {
          authAttemptsForBadKey.incrementAndGet()
          HttpResponseSpec(401, """{"error":{"message":"Invalid key 1"}}""")
        } else {
          authAttemptsForGoodKey.incrementAndGet()
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":"Key 2 succeeded"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""",
          )
        }
      }

      val prov =
        createSeedProvider(
          name = "MultiKeyProv",
          baseUrl = "$serverUrl/v1",
          rawApiKey = "sk-key1-invalid-1111",
          models = listOf(DraftModelInput("gpt-test", "GPT Test", isDefault = true)),
        )
      val cfgId = prov.configs.first().id
      val addedKeyRes =
        providerService.addApiKey(cfgId, "Backup Key", "sk-key2-valid-9999")
      assertTrue(addedKeyRes is ProviderOperationResult.Success)
      val backupKey = (addedKeyRes as ProviderOperationResult.Success).data
      assertTrue(backupKey.maskedKey.orEmpty().endsWith("9999"))
      assertFalse(backupKey.maskedKey.orEmpty().contains("sk-key2-valid"))

      // Test priority swap and revert so Key 1 runs first initially
      providerService.moveApiKeyPriority(backupKey.id, -1)
      var keysOrdered = providerService.providers.first().first().configs.first().apiKeys.sortedBy { it.priority }
      assertEquals(backupKey.id, keysOrdered.first().id)
      // Move Key 2 back to index 1 so Key 1 (invalid) is attempted first
      providerService.moveApiKeyPriority(backupKey.id, 1)

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "KeyRotateProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data
      val conv =
        (projectService.createConversation(project.id, "Session") as ProjectOperationResult.Success)
          .data

      val orchestrator = projectService.createAiOrchestrator(providerService)
      val res =
        orchestrator.runRoutedTurn(
          RoutedWorkspaceRequest(
            projectId = project.id,
            conversationId = conv.id,
            userPrompt = "Ping",
            policyOverride =
              RoutingPolicyConfig(
                routingMode = ModelRoutingMode.AUTOMATIC,
                allowKeyFailover = true,
              ),
          )
        )

      assertTrue(res.success)
      assertEquals(1, authAttemptsForBadKey.get())
      assertEquals(1, authAttemptsForGoodKey.get())
      assertEquals(backupKey.id, res.apiKeyIdUsed)
      keysOrdered = providerService.providers.first().first().configs.first().apiKeys.sortedBy { it.priority }
      val key1 = keysOrdered.first { it.id != backupKey.id }
      val key2 = keysOrdered.first { it.id == backupKey.id }
      assertEquals(ProviderConnectionStatus.AUTH_ERROR, key1.connectionStatus)
      assertEquals(ProviderConnectionStatus.CONNECTED, key2.connectionStatus)

      // Next request immediately skips AUTH_ERROR Key 1 and goes straight to Key 2
      val res2 =
        orchestrator.runRoutedTurn(
          RoutedWorkspaceRequest(
            projectId = project.id,
            conversationId = conv.id,
            userPrompt = "Second ping",
            policyOverride = RoutingPolicyConfig(routingMode = ModelRoutingMode.AUTOMATIC),
          )
        )
      assertTrue(res2.success)
      assertEquals("Key 1 must NOT be retried once marked AUTH_ERROR", 1, authAttemptsForBadKey.get())
      assertEquals(2, authAttemptsForGoodKey.get())

      // Deleting key cleans up credential vault entry
      val vaultCredId = key2.credentialId
      assertNotNull(vault.readApiKey(vaultCredId))
      providerService.removeApiKey(key2.id)
      assertNull(vault.readApiKey(vaultCredId))
    }

  @Test
  fun `adapters extract real usage across openai anthropic gemini and distinguish actual estimated unavailable and budget alerts`() =
    runTest {
      // 1. Anthropic SSE stream usage merging message_start + message_delta
      val anthropicServer = startHttpServer { _, _, _ ->
        HttpResponseSpec(
          status = 200,
          contentType = "text/event-stream",
          body =
            listOf(
              """data: {"type":"message_start","message":{"usage":{"input_tokens":140,"cache_read_input_tokens":20}}}""",
              """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Anthropic reply"}}""",
              """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":55}}""",
              """data: {"type":"message_stop"}""",
            ).joinToString("\n\n") + "\n\n",
        )
      }
      val anthProv =
        createSeedProvider(
          name = "AnthropicTest",
          baseUrl = anthropicServer,
          adapterType = ProviderAdapterType.ANTHROPIC_MESSAGES,
          rawApiKey = "sk-ant-test-1234",
          models = listOf(DraftModelInput("claude-sonnet", "Claude Sonnet", isDefault = true)),
        )
      val anthResult =
        providerService.streamProjectChat(
          configId = anthProv.configs.first().id,
          modelId = "claude-sonnet",
          systemPrompt = "sys",
          messages = listOf(ProviderChatMessage("user", "hi")),
          preferStreaming = true,
        )
      assertTrue(anthResult.success)
      assertEquals(140, anthResult.usage?.inputTokens)
      assertEquals(55, anthResult.usage?.outputTokens)
      assertEquals(195, anthResult.usage?.totalTokens)
      assertEquals(20, anthResult.usage?.cachedTokens)

      // 2. Gemini usageMetadata extraction
      val geminiServer = startHttpServer { _, _, _ ->
        HttpResponseSpec(
          status = 200,
          body =
            """{"candidates":[{"content":{"parts":[{"text":"Gemini reply"}]}}],"usageMetadata":{"promptTokenCount":88,"candidatesTokenCount":22,"totalTokenCount":110,"cachedContentTokenCount":10}}""",
        )
      }
      val gemProv =
        createSeedProvider(
          name = "GeminiTest",
          baseUrl = geminiServer,
          adapterType = ProviderAdapterType.GOOGLE_GEMINI,
          rawApiKey = "AIzaTestKey1234",
          models = listOf(DraftModelInput("gemini-2.5-flash", "Gemini Flash", isDefault = true)),
        )
      val gemResult =
        providerService.streamProjectChat(
          configId = gemProv.configs.first().id,
          modelId = "gemini-2.5-flash",
          systemPrompt = "sys",
          messages = listOf(ProviderChatMessage("user", "hi")),
          preferStreaming = false,
        )
      assertTrue(gemResult.success)
      assertEquals(88, gemResult.usage?.inputTokens)
      assertEquals(22, gemResult.usage?.outputTokens)
      assertEquals(110, gemResult.usage?.totalTokens)
      assertEquals(10, gemResult.usage?.cachedTokens)

      // 3. UsageSource & CostEstimationSource explicit separation + Budget alerts
      val pricedModel =
        anthProv.models.first().copy(inputCostPer1MTokensUsd = 2.0, outputCostPer1MTokensUsd = 10.0)
      val unpricedModel = gemProv.models.first()

      val actualPriced =
        UsageTrackingService.buildTokenUsageRecord(
          model = pricedModel,
          providerUsage = ProviderUsageMetadata(inputTokens = 1_000_000, outputTokens = 500_000, totalTokens = 1_500_000),
          promptCharsEstimate = 40,
          completionCharsEstimate = 40,
          requestSucceeded = true,
        )
      assertEquals(UsageSource.ACTUAL_REPORTED, actualPriced.usageSource)
      assertEquals(CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES, actualPriced.costSource)
      assertEquals(7.0, actualPriced.estimatedCostUsd!!, 0.0001)

      val estimatedUnpriced =
        UsageTrackingService.buildTokenUsageRecord(
          model = unpricedModel,
          providerUsage = null,
          promptCharsEstimate = 400,
          completionCharsEstimate = 200,
          requestSucceeded = true,
        )
      assertEquals(UsageSource.ESTIMATED, estimatedUnpriced.usageSource)
      assertEquals(CostEstimationSource.UNAVAILABLE, estimatedUnpriced.costSource)
      assertNull(estimatedUnpriced.estimatedCostUsd)

      val unavailableFailed =
        UsageTrackingService.buildTokenUsageRecord(
          model = unpricedModel,
          providerUsage = null,
          promptCharsEstimate = 400,
          completionCharsEstimate = 0,
          requestSucceeded = false,
        )
      assertEquals(UsageSource.UNAVAILABLE, unavailableFailed.usageSource)
      assertNull(unavailableFailed.totalTokens)

      val summary =
        UsageTrackingService.aggregateUsage(
          history =
            listOf(
              AiRequestHistoryRecord(
                id = "h1",
                projectId = "p1",
                projectName = "P1",
                providerId = anthProv.id,
                providerName = anthProv.name,
                configId = anthProv.configs.first().id,
                configLabel = "Cfg",
                modelId = "claude-sonnet",
                totalTokens = actualPriced.totalTokens,
                usageSource = actualPriced.usageSource,
                estimatedCostUsd = actualPriced.estimatedCostUsd,
                costSource = actualPriced.costSource,
              ),
              AiRequestHistoryRecord(
                id = "h2",
                projectId = "p1",
                projectName = "P1",
                providerId = gemProv.id,
                providerName = gemProv.name,
                configId = gemProv.configs.first().id,
                configLabel = "Cfg2",
                modelId = "gemini-2.5-flash",
                totalTokens = estimatedUnpriced.totalTokens,
                usageSource = estimatedUnpriced.usageSource,
                estimatedCostUsd = null,
                costSource = CostEstimationSource.UNAVAILABLE,
              ),
            ),
          policy =
            RoutingPolicyConfig(
              tokenWarningThreshold = 100_000L,
              estimatedSpendWarningUsd = 5.0,
            ),
        )
      assertTrue(summary.budgetAlert.hasTokenWarning)
      assertTrue(summary.budgetAlert.hasCostWarning)
      assertEquals(1_500_000L, summary.actualTokensTotal)
      assertEquals(150L, summary.estimatedTokensTotal)
    }

  @Test
  fun `request history stores zero prompts code or raw keys and migration 9 to 10 backfills existing configs`() =
    runTest {
      val serverUrl = startHttpServer { _, _, _ ->
        HttpResponseSpec(
          status = 200,
          body = """{"choices":[{"message":{"role":"assistant","content":"PRIVATE_CODE_OUTPUT_CANARY"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""",
        )
      }
      val prov =
        createSeedProvider(
          name = "PrivacyProv",
          baseUrl = "$serverUrl/v1",
          rawApiKey = "sk-secret-canary-do-not-leak-9999",
          models = listOf(DraftModelInput("priv-model", "Privacy Model", isDefault = true)),
        )
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "PrivProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data
      fileService.writeFile(project.id, "secret_file.js", "const SECRET_CODE_CANARY = 'hidden';")
      val conv =
        (projectService.createConversation(project.id, "Session") as ProjectOperationResult.Success)
          .data

      val orchestrator = projectService.createAiOrchestrator(providerService)
      val res =
        orchestrator.runRoutedTurn(
          RoutedWorkspaceRequest(
            projectId = project.id,
            projectName = project.name,
            conversationId = conv.id,
            userPrompt = "PRIVATE_USER_PROMPT_CANARY",
            explicitManualConfigId = prov.configs.first().id,
            explicitManualModelId = "priv-model",
          )
        )
      assertTrue(res.success)

      val history = providerService.requestHistory.first()
      assertEquals(1, history.size)
      val dumped = history.first().toString()
      assertFalse(dumped.contains("PRIVATE_USER_PROMPT_CANARY"))
      assertFalse(dumped.contains("SECRET_CODE_CANARY"))
      assertFalse(dumped.contains("PRIVATE_CODE_OUTPUT_CANARY"))
      assertFalse(dumped.contains("sk-secret-canary-do-not-leak"))

      // Also verify genuine SQLite Room v9 -> v10 migration preserves pre-existing configs/models & backfills keys
      val dbFile = context.getDatabasePath("migration_v9_v10_test.db")
      dbFile.delete()
      val helper =
        FrameworkSQLiteOpenHelperFactory().create(
          SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.name)
            .callback(
              object : SupportSQLiteOpenHelper.Callback(9) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `projects` (
                      `id` TEXT NOT NULL PRIMARY KEY,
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
                      `activeBranch` TEXT
                    )
                    """.trimIndent()
                  )
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `project_files` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `projectId` TEXT NOT NULL,
                      `path` TEXT NOT NULL,
                      `name` TEXT NOT NULL,
                      `extension` TEXT NOT NULL,
                      `isDirectory` INTEGER NOT NULL,
                      `content` TEXT,
                      `mimeType` TEXT NOT NULL,
                      `sizeBytes` INTEGER NOT NULL,
                      `createdAtEpochMs` INTEGER NOT NULL,
                      `updatedAtEpochMs` INTEGER NOT NULL,
                      FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                  )
                  db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_project_files_projectId` ON `project_files` (`projectId`)"
                  )
                  db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_project_files_projectId_path` ON `project_files` (`projectId`, `path`)"
                  )
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `project_activity` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `projectId` TEXT NOT NULL,
                      `type` TEXT NOT NULL,
                      `summary` TEXT NOT NULL,
                      `timestampEpochMs` INTEGER NOT NULL,
                      FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                  )
                  db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_project_activity_projectId` ON `project_activity` (`projectId`)"
                  )
                  db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_project_activity_timestampEpochMs` ON `project_activity` (`timestampEpochMs`)"
                  )
                  OasisDatabaseMigrations.MIGRATION_1_2.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_2_3.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_3_4.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_4_5.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_5_6.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_6_7.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_7_8.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_8_9.migrate(db)
                  db.execSQL(
                    "INSERT INTO `ai_providers` VALUES ('p_legacy','Legacy OpenAI','OPENAI_COMPATIBLE',1,100,100)"
                  )
                  db.execSQL(
                    """
                    INSERT INTO `provider_api_configs` VALUES (
                      'c_legacy','p_legacy','Main','https://api.openai.com/v1','OPENAI_CHAT_COMPLETIONS',
                      'cred_legacy',1,'sk-l...1234',NULL,NULL,'{}',1,'gpt-4o','CONNECTED',100,NULL,NULL,NULL,120,100,100
                    )
                    """.trimIndent()
                  )
                  db.execSQL(
                    """
                    INSERT INTO `provider_models` VALUES (
                      'm_legacy','p_legacy','c_legacy','gpt-4o','GPT-4o','MANUAL','CHAT,TOOLS',1,128000,100,100
                    )
                    """.trimIndent()
                  )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
              }
            )
            .build()
        )
      helper.writableDatabase.close()
      helper.close()

      val migratedDb =
        Room.databaseBuilder(context, OasisDatabase::class.java, dbFile.name)
          .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
          .allowMainThreadQueries()
          .build()
      try {
        val migratedRepo = RoomProviderRepository(migratedDb.providerDao(), vault)
        val migratedProviders = migratedRepo.providers.first()
        assertEquals(1, migratedProviders.size)
        val legCfg = migratedProviders.first().configs.first()
        assertEquals("c_legacy", legCfg.id)
        assertEquals(1, legCfg.apiKeys.size)
        assertEquals("cred_legacy", legCfg.apiKeys.first().credentialId)
        assertEquals(1, migratedProviders.first().models.size)
        assertEquals("gpt-4o", migratedProviders.first().models.first().modelId)
      } finally {
        migratedDb.close()
      }
    }
}
