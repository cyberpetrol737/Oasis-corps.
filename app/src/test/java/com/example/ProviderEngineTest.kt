package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.ProviderValidation
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.ProviderCredentialVault
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelOrigin
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
@Config(sdk = [36])
class ProviderEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var vault: AndroidKeystoreCredentialVault
  private lateinit var repository: RoomProviderRepository
  private lateinit var service: ProviderService
  private var httpServer: HttpServer? = null

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    vault = AndroidKeystoreCredentialVault(context)
    repository = RoomProviderRepository(db.providerDao(), vault)
    service = ProviderService(repository, vault, ProviderAdapterRegistry())
  }

  @After
  fun tearDown() {
    httpServer?.stop(0)
    httpServer = null
    db.close()
    context.filesDir.resolve("oasis_vault").deleteRecursively()
  }

  private fun startServer(
    handler: (path: String, method: String, headers: Map<String, String>, body: String) -> Pair<Int, String>,
  ): String {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val method = exchange.requestMethod
      val headers =
        exchange.requestHeaders.entries.associate { (k, v) ->
          k.lowercase() to v.joinToString(",")
        }
      val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val (status, responseBody) = handler(path, method, headers, body)
      val bytes = responseBody.toByteArray(Charsets.UTF_8)
      exchange.responseHeaders.add("Content-Type", "application/json")
      exchange.sendResponseHeaders(status, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    httpServer = server
    return "http://127.0.0.1:${server.address.port}"
  }

  @Test
  fun `openai compatible adapter authenticates with bearer org project custom headers and discovers models`() =
    runTest {
      var capturedAuth = ""
      var capturedOrg = ""
      var capturedProject = ""
      var capturedCustom = ""

      val baseUrl =
        startServer { path, method, headers, body ->
          capturedAuth = headers["authorization"].orEmpty()
          capturedOrg = headers["openai-organization"].orEmpty()
          capturedProject = headers["openai-project"].orEmpty()
          capturedCustom = headers["x-gateway-route"].orEmpty()
          when {
            path == "/v1/chat/completions" && method == "POST" -> {
              assertTrue(body.contains("\"model\":\"custom-llama-70b\""))
              200 to """{"id":"cmpl-1","choices":[{"message":{"role":"assistant","content":"ok"}}]}"""
            }
            path == "/v1/models" && method == "GET" ->
              200 to
                """{"data":[{"id":"custom-llama-70b","context_length":128000},{"id":"mixtral-8x7b"}]}"""
            else -> 404 to """{"error":{"message":"Not found"}}"""
          }
        }

      val created =
        service.createProvider(
          CreateProviderRequest(
            name = "Custom Gateway",
            preset = ProviderPreset.CUSTOM_GATEWAY,
            configDraft =
              ApiConfigDraft(
                label = "Primary Route",
                baseUrl = "$baseUrl/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
                organizationId = "org-oasis",
                projectId = "proj-1",
                customHeaders = mapOf("X-Gateway-Route" to "canary"),
              ),
            rawApiKey = "sk-secret-value-9876",
            models =
              listOf(
                DraftModelInput(
                  modelId = "custom-llama-70b",
                  displayName = "Llama 70B Manual",
                  origin = ModelOrigin.MANUAL,
                  isDefault = true,
                )
              ),
          )
        )
      assertTrue(created is ProviderOperationResult.Success)
      val provider = (created as ProviderOperationResult.Success).data
      val configId = provider.configs.first().id

      val testResult = service.testConfigConnection(configId)
      assertEquals(ProviderConnectionStatus.CONNECTED, testResult.status)
      assertEquals("Bearer sk-secret-value-9876", capturedAuth)
      assertEquals("org-oasis", capturedOrg)
      assertEquals("proj-1", capturedProject)
      assertEquals("canary", capturedCustom)

      val discovery = service.discoverModelsForConfig(configId)
      assertTrue(discovery.success)
      assertEquals(2, discovery.models.size)

      val reloaded = repository.getProviderById(provider.id)!!
      assertEquals(2, reloaded.models.size)
      // Existing manual model preserves MANUAL origin & avoids duplicate
      val manualModel = reloaded.models.first { it.modelId == "custom-llama-70b" }
      assertEquals(ModelOrigin.MANUAL, manualModel.origin)
      assertEquals(128000, manualModel.contextWindowTokens)
      val discoveredModel = reloaded.models.first { it.modelId == "mixtral-8x7b" }
      assertEquals(ModelOrigin.DISCOVERED, discoveredModel.origin)
      assertEquals("••••9876", reloaded.configs.first().maskedApiKey)
      assertEquals(ProviderConnectionStatus.CONNECTED, reloaded.configs.first().connectionStatus)
      assertNotNull(reloaded.configs.first().diagnostics.lastSuccessfulTestEpochMs)
    }

  @Test
  fun `anthropic and gemini adapters send protocol headers and extract model capabilities`() =
    runTest {
      var seenAnthropicKey = ""
      var seenAnthropicVer = ""
      var seenGeminiKey = ""

      val baseUrl =
        startServer { path, method, headers, _ ->
          when {
            path == "/v1/messages" && method == "POST" -> {
              seenAnthropicKey = headers["x-api-key"].orEmpty()
              seenAnthropicVer = headers["anthropic-version"].orEmpty()
              200 to """{"id":"msg_1","content":[{"type":"text","text":"hi"}]}"""
            }
            path == "/v1beta/models/gemini-2.5-flash:generateContent" && method == "POST" -> {
              seenGeminiKey = headers["x-goog-api-key"].orEmpty()
              200 to """{"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"""
            }
            path == "/v1beta/models" && method == "GET" -> {
              200 to
                """{"models":[{"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","inputTokenLimit":1048576,"supportedGenerationMethods":["generateContent","streamGenerateContent"]}]}"""
            }
            else -> 404 to """{"error":{"message":"unknown path"}}"""
          }
        }

      val ant =
        (service.createProvider(
          CreateProviderRequest(
            name = "Anthropic Endpoint",
            preset = ProviderPreset.ANTHROPIC_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Claude Key",
                baseUrl = baseUrl,
                adapterType = ProviderAdapterType.ANTHROPIC_MESSAGES,
              ),
            rawApiKey = "sk-ant-api03-1122",
            models = listOf(DraftModelInput("claude-sonnet-4-20250514", "Claude Sonnet 4", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data

      val antTest = service.testConfigConnection(ant.configs.first().id)
      assertEquals(ProviderConnectionStatus.CONNECTED, antTest.status)
      assertEquals("sk-ant-api03-1122", seenAnthropicKey)
      assertEquals("2023-06-01", seenAnthropicVer)

      val gem =
        (service.createProvider(
          CreateProviderRequest(
            name = "Google Gemini",
            preset = ProviderPreset.GOOGLE_GEMINI,
            configDraft =
              ApiConfigDraft(
                label = "Studio Key",
                baseUrl = "$baseUrl/v1beta",
                adapterType = ProviderAdapterType.GOOGLE_GEMINI,
              ),
            rawApiKey = "AIzaSyGeminiSecret7788",
          )
        ) as ProviderOperationResult.Success).data

      val gemDiscovery = service.discoverModelsForConfig(gem.configs.first().id)
      assertTrue(gemDiscovery.success)
      assertEquals(1, gemDiscovery.models.size)
      assertTrue(ModelCapability.CHAT in gemDiscovery.models.first().capabilities)
      assertTrue(ModelCapability.STREAMING in gemDiscovery.models.first().capabilities)

      val gemTest = service.testConfigConnection(gem.configs.first().id)
      assertEquals(ProviderConnectionStatus.CONNECTED, gemTest.status)
      assertEquals("AIzaSyGeminiSecret7788", seenGeminiKey)
    }

  @Test
  fun `http failure normalization handles auth rate limit unavailable invalid model and redacts secret`() =
    runTest {
      var mode = 401
      val secret = "sk-super-secret-leaktest-9999"
      val baseUrl =
        startServer { _, _, _, _ ->
          when (mode) {
            401 -> 401 to """{"error":{"message":"Invalid key $secret provided"}}"""
            429 -> 429 to """{"error":{"message":"Quota exceeded"}}"""
            503 -> 503 to """{"error":{"message":"Upstream overloaded"}}"""
            404 -> 404 to """{"error":{"message":"The model 'missing-model' does not exist"}}"""
            else -> 200 to """not json"""
          }
        }

      val created =
        (service.createProvider(
          CreateProviderRequest(
            name = "Error Probe",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Default",
                baseUrl = "$baseUrl/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = secret,
            models = listOf(DraftModelInput("missing-model", "Missing Model", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data
      val cfgId = created.configs.first().id

      mode = 401
      val authErr = service.testConfigConnection(cfgId)
      assertEquals(ProviderConnectionStatus.AUTH_ERROR, authErr.status)
      assertEquals(ProviderErrorCategory.AUTHENTICATION, authErr.errorCategory)
      assertFalse(authErr.message.contains(secret))

      mode = 429
      val rateErr = service.testConfigConnection(cfgId)
      assertEquals(ProviderConnectionStatus.RATE_LIMITED, rateErr.status)

      mode = 503
      val downErr = service.testConfigConnection(cfgId)
      assertEquals(ProviderConnectionStatus.UNAVAILABLE, downErr.status)

      mode = 404
      val modelErr = service.testConfigConnection(cfgId)
      assertEquals(ProviderConnectionStatus.MODEL_UNAVAILABLE, modelErr.status)

      // Closed port -> CONNECTION_ERROR
      val closedPort = ServerSocket(0).use { it.localPort }
      val closedRes =
        service.testDraftConnection(
          ApiConfigDraft(
            label = "Dead",
            baseUrl = "http://127.0.0.1:$closedPort/v1",
            adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
          ),
          "",
          "gpt-4o-mini",
        )
      assertEquals(ProviderConnectionStatus.CONNECTION_ERROR, closedRes.status)

      // Unsupported protocol -> UNSUPPORTED_PROTOCOL
      val unsupportedRes =
        service.testDraftConnection(
          ApiConfigDraft(
            label = "Custom",
            baseUrl = "https://custom.example.com",
            adapterType = ProviderAdapterType.UNSUPPORTED_CUSTOM,
          ),
          "",
          null,
        )
      assertEquals(ProviderConnectionStatus.UNSUPPORTED_PROTOCOL, unsupportedRes.status)
    }

  @Test
  fun `multiple api configs, credential replacement, removal, and provider deletion clean vault`() =
    runTest {
      val created =
        (service.createProvider(
          CreateProviderRequest(
            name = "MultiKey Provider",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Key One",
                baseUrl = "https://api.example.com/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = "sk-first-key-1111",
          )
        ) as ProviderOperationResult.Success).data

      val cfg1 = created.configs.first()
      assertTrue(vault.hasApiKey(cfg1.credentialId))

      val cfg2 =
        (service.addApiConfig(
          providerId = created.id,
          draft =
            ApiConfigDraft(
              label = "Key Two",
              baseUrl = "https://backup.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-second-key-2222",
        ) as ProviderOperationResult.Success).data

      assertEquals(2, repository.getProviderById(created.id)!!.configs.size)
      assertEquals("••••2222", cfg2.maskedApiKey)

      // Replace key on cfg1
      val replaced =
        (service.updateApiConfig(
          configId = cfg1.id,
          draft =
            ApiConfigDraft(
              label = cfg1.label,
              baseUrl = cfg1.baseUrl,
              adapterType = cfg1.adapterType,
            ),
          replacementApiKey = "sk-rotated-key-3333",
        ) as ProviderOperationResult.Success).data
      assertEquals("••••3333", replaced.maskedApiKey)
      assertEquals("sk-rotated-key-3333", vault.readApiKey(cfg1.credentialId))

      // Remove key on cfg1
      val removedKey =
        (service.updateApiConfig(
          configId = cfg1.id,
          draft =
            ApiConfigDraft(
              label = cfg1.label,
              baseUrl = cfg1.baseUrl,
              adapterType = cfg1.adapterType,
            ),
          removeExistingKey = true,
        ) as ProviderOperationResult.Success).data
      assertFalse(removedKey.hasApiKey)
      assertNull(removedKey.maskedApiKey)
      assertFalse(vault.hasApiKey(cfg1.credentialId))

      // Delete provider cleans remaining vault secret
      service.deleteProvider(created.id)
      assertFalse(vault.hasApiKey(cfg2.credentialId))
      assertTrue(repository.providers.first().isEmpty())
    }

  @Test
  fun `validation rejects malformed urls, newline headers, and migrates db v1 to v2 cleanly`() {
    assertTrue(ProviderValidation.validateAndNormalizeBaseUrl("ftp://bad.host").isFailure)
    assertTrue(ProviderValidation.validateAndNormalizeBaseUrl("not a url").isFailure)
    assertEquals(
      "https://api.example.com/v1",
      ProviderValidation.validateAndNormalizeBaseUrl("https://api.example.com/v1/").getOrThrow(),
    )
    assertTrue(
      ProviderValidation.validateCustomHeaders(mapOf("X-Test" to "abc\r\nInjected: 1")).isFailure
    )

    // Verify MIGRATION_1_2 creates provider tables on a v1 database without crashing
    val fileDb = context.getDatabasePath("migration_test_v1_v2.db")
    fileDb.delete()
    val v1Helper =
      FrameworkSQLiteOpenHelperFactory()
        .create(
          SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(fileDb.name)
            .callback(
              object : SupportSQLiteOpenHelper.Callback(1) {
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
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
              }
            )
            .build()
        )
    v1Helper.writableDatabase.close()
    v1Helper.close()

    val migratedDb =
      Room.databaseBuilder(context, OasisDatabase::class.java, fileDb.name)
        .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    // Ensure provider, conversation, AI message, and change-set tables (v1 -> v2 -> v3 -> v4) work cleanly
    runTest {
      assertTrue(migratedDb.providerDao().observeProvidersWithRelations().first().isEmpty())
      assertTrue(migratedDb.projectDao().observeAiMessagesForProject("missing").first().isEmpty())
      assertTrue(migratedDb.projectDao().observeConversationsForProject("missing").first().isEmpty())
      assertTrue(migratedDb.projectDao().observeChangeSetsForProject("missing").first().isEmpty())
    }
    migratedDb.close()
    fileDb.delete()
  }

  @Test
  fun `sendProjectChat dispatches real completions for openai, anthropic, and gemini and redacts secrets`() =
    runTest {
      val leakSecret = "sk-chat-secret-4242"
      var failWithAuthError = false
      val baseUrl =
        startServer { path, method, headers, body ->
          if (failWithAuthError) {
            return@startServer 401 to """{"error":{"message":"Bad token $leakSecret"}}"""
          }
          when {
            path == "/v1/chat/completions" && method == "POST" -> {
              assertTrue(headers["authorization"] == "Bearer $leakSecret")
              assertTrue(body.contains("project context"))
              200 to
                """{"id":"c1","choices":[{"message":{"role":"assistant","content":"Done\n```oasis-file:index.html\n<h1>Hi</h1>\n```"}}]}"""
            }
            path == "/v1/messages" && method == "POST" -> {
              assertTrue(headers["x-api-key"] == leakSecret)
              assertTrue(body.contains("project context"))
              200 to """{"id":"m1","content":[{"type":"text","text":"Claude reply"}]}"""
            }
            path == "/v1beta/models/gemini-2.5-flash:generateContent" && method == "POST" -> {
              assertTrue(headers["x-goog-api-key"] == leakSecret)
              assertTrue(body.contains("systemInstruction"))
              200 to """{"candidates":[{"content":{"parts":[{"text":"Gemini reply"}]}}]}"""
            }
            else -> 404 to """{"error":{"message":"Not found"}}"""
          }
        }

      val openAi =
        (service.createProvider(
          CreateProviderRequest(
            name = "OpenAI Chat",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Primary",
                baseUrl = "$baseUrl/v1",
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = leakSecret,
            models = listOf(DraftModelInput("gpt-4o-mini", "GPT-4o mini", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data

      val chatMessages =
        listOf(com.example.data.providers.adapters.ProviderChatMessage("user", "Edit index.html"))
      val openAiRes =
        service.sendProjectChat(
          configId = openAi.configs.first().id,
          modelId = "gpt-4o-mini",
          systemPrompt = "You have project context",
          messages = chatMessages,
        )
      assertTrue(openAiRes.success)
      assertTrue(openAiRes.replyText.contains("oasis-file:index.html"))

      val ant =
        (service.createProvider(
          CreateProviderRequest(
            name = "Claude Chat",
            preset = ProviderPreset.ANTHROPIC_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Claude",
                baseUrl = baseUrl,
                adapterType = ProviderAdapterType.ANTHROPIC_MESSAGES,
              ),
            rawApiKey = leakSecret,
            models = listOf(DraftModelInput("claude-sonnet-4-20250514", "Sonnet 4", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data
      val antRes =
        service.sendProjectChat(
          configId = ant.configs.first().id,
          modelId = "claude-sonnet-4-20250514",
          systemPrompt = "You have project context",
          messages = chatMessages,
        )
      assertTrue(antRes.success)
      assertEquals("Claude reply", antRes.replyText)

      val gem =
        (service.createProvider(
          CreateProviderRequest(
            name = "Gemini Chat",
            preset = ProviderPreset.GOOGLE_GEMINI,
            configDraft =
              ApiConfigDraft(
                label = "Gemini",
                baseUrl = "$baseUrl/v1beta",
                adapterType = ProviderAdapterType.GOOGLE_GEMINI,
              ),
            rawApiKey = leakSecret,
            models = listOf(DraftModelInput("gemini-2.5-flash", "Gemini 2.5 Flash", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data
      val gemRes =
        service.sendProjectChat(
          configId = gem.configs.first().id,
          modelId = "gemini-2.5-flash",
          systemPrompt = "You have project context",
          messages = chatMessages,
        )
      assertTrue(gemRes.success)
      assertEquals("Gemini reply", gemRes.replyText)

      // Error responses must redact raw API secret
      failWithAuthError = true
      val errRes =
        service.sendProjectChat(
          configId = openAi.configs.first().id,
          modelId = "gpt-4o-mini",
          systemPrompt = "You have project context",
          messages = chatMessages,
        )
      assertFalse(errRes.success)
      assertEquals(ProviderConnectionStatus.AUTH_ERROR, errRes.status)
      assertFalse(errRes.errorMessage.orEmpty().contains(leakSecret))
    }

  @Test
  fun `masking utility hides sensitive prefix across key lengths`() {
    assertNull(ProviderCredentialVault.maskApiKey("   "))
    assertEquals("••••", ProviderCredentialVault.maskApiKey("abc"))
    assertEquals("••••56", ProviderCredentialVault.maskApiKey("123456"))
    assertEquals("••••wxyz", ProviderCredentialVault.maskApiKey("sk-live-abcdefwxyz"))
  }
}
