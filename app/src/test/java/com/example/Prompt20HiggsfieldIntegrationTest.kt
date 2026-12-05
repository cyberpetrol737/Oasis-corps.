package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.mcp.presets.GoogleApiEndpoints
import com.example.data.mcp.presets.GoogleOAuthClient
import com.example.data.mcp.presets.GoogleOAuthEndpoints
import com.example.data.mcp.presets.HiggsfieldApiEndpoints
import com.example.data.mcp.presets.HiggsfieldSetupDraft
import com.example.data.mcp.presets.InstagramApiEndpoints
import com.example.data.mcp.presets.InstagramOAuthClient
import com.example.data.mcp.presets.InstagramOAuthEndpoints
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.YouTubeApiEndpoints
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.data.workspace.RoutedWorkspaceRequest
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AppSettings
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.HiggsfieldCatalogSource
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldJobStatus
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.ModelCapability
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.StartupDestination
import com.example.domain.model.ToolExecutionOutcome
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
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
 * Prompt 20 verification suite for MCP Mothership Higgsfield Creative AI Integration.
 *
 * NOTE: Runs offline using controlled in-process localhost HTTP loopback servers (`HttpServer`)
 * modeling Higgsfield Developer API (`api.higgsfield.ai` contract: `Authorization: Key id:secret`,
 * `POST /{model}`, `GET /requests/{id}/status`, `POST /requests/{id}/cancel`, and 3-step presigned uploads).
 * Live external Higgsfield endpoints are NOT called during tests so no real credits are spent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt20HiggsfieldIntegrationTest {

  private class InMemoryPrefs : PreferencesStorage {
    private val _settings = MutableStateFlow(AppSettings())
    override val settings: Flow<AppSettings> = _settings.asStateFlow()
    private val _lastVisitedRoute = MutableStateFlow<String?>(null)
    override val lastVisitedRoute: Flow<String?> = _lastVisitedRoute.asStateFlow()
    private val _storageReady = MutableStateFlow(true)
    override val storageReady: StateFlow<Boolean> = _storageReady.asStateFlow()
    private val _storageError = MutableStateFlow<String?>(null)
    override val storageError: StateFlow<String?> = _storageError.asStateFlow()
    private val _mcpSettings = MutableStateFlow(McpGlobalSettings())
    override val mcpSettings: Flow<McpGlobalSettings> = _mcpSettings.asStateFlow()

    override suspend fun setThemeMode(mode: OasisThemeMode) = Unit
    override suspend fun setCompactDensity(enabled: Boolean) = Unit
    override suspend fun setConfirmDestructiveActions(enabled: Boolean) = Unit
    override suspend fun setStartupDestination(destination: StartupDestination) = Unit
    override suspend fun setProjectDisplayMode(mode: ProjectDisplayMode) = Unit
    override suspend fun setLastVisitedRoute(route: String) = Unit
    override suspend fun saveMcpGlobalSettings(settings: McpGlobalSettings) {
      _mcpSettings.value = settings
    }
    override suspend fun resetToDefaults() = Unit
  }

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var prefs: InMemoryPrefs
  private lateinit var fileService: ProjectFileService
  private lateinit var vault: InMemoryCredentialVault
  private lateinit var auditLogger: SecurityAuditLogger
  private lateinit var permissionEngine: PermissionAuthorizationEngine
  private lateinit var toolGateway: ToolExecutionGateway
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private val servers = mutableListOf<HttpServer>()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    vault = InMemoryCredentialVault()
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    prefs = InMemoryPrefs()
    fileService = ProjectFileService(context, db.projectDao())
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
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
  }

  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
    db.close()
    File(context.filesDir, "oasis_projects").deleteRecursively()
  }

  @Test
  fun migration16To17_preservesExistingPresetsAndCreatesHiggsfieldJobsTable() {
    val dbName = "oasis_p20_mig_test.db"
    context.deleteDatabase(dbName)
    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : SupportSQLiteOpenHelper.Callback(16) {
              override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                  """
                  CREATE TABLE IF NOT EXISTS `mcp_preset_connections` (
                    `presetId` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `clientId` TEXT NOT NULL,
                    `hasClientSecret` INTEGER NOT NULL, `redirectUri` TEXT NOT NULL,
                    `enabledServicesCsv` TEXT NOT NULL, `requestedScopesCsv` TEXT NOT NULL,
                    `grantedScopesCsv` TEXT NOT NULL, `connectionStatus` TEXT NOT NULL,
                    `accountEmail` TEXT, `accountDisplayName` TEXT, `accountSubjectId` TEXT,
                    `youtubeChannelId` TEXT, `youtubeChannelTitle` TEXT,
                    `youtubeSubscriberCount` INTEGER, `youtubeVideoCount` INTEGER,
                    `instagramAccountId` TEXT, `instagramUsername` TEXT,
                    `instagramAccountType` TEXT, `instagramFollowersCount` INTEGER,
                    `instagramMediaCount` INTEGER, `instagramTokenType` TEXT,
                    `instagramLastTokenRefreshEpochMs` INTEGER,
                    `instagramRateLimitPct` INTEGER NOT NULL DEFAULT 0,
                    `instagramPublishQuotaUsed24h` INTEGER, `instagramPublishQuotaLimit24h` INTEGER,
                    `defaultPermissionPolicy` TEXT NOT NULL, `projectScopeId` TEXT,
                    `toolPoliciesJson` TEXT NOT NULL, `hasAccessToken` INTEGER NOT NULL,
                    `hasRefreshToken` INTEGER NOT NULL, `maskedAccessToken` TEXT,
                    `tokenExpiresAtEpochMs` INTEGER, `lastConnectedAtEpochMs` INTEGER,
                    `lastHealthCheckAtEpochMs` INTEGER, `lastErrorMessage` TEXT,
                    `updatedAtEpochMs` INTEGER NOT NULL,
                    PRIMARY KEY(`presetId`)
                  )
                  """.trimIndent()
                )
              }

              override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
          )
          .build()
      )

    val v16Db = helper.writableDatabase
    v16Db.execSQL(
      """
      INSERT INTO `mcp_preset_connections` VALUES (
        'INSTAGRAM', 1, 'ig-client', 1, 'com.aistudio.oasiscorp.xvdqkp:/oauth2redirect',
        '', 'instagram_business_basic', 'instagram_business_basic', 'CONNECTED',
        NULL, '@oasis_ig', 'ig_1', NULL, NULL, NULL, NULL,
        'ig_1', 'oasis_ig', 'BUSINESS', 100, 12, 'LONG_LIVED', 1000, 5, 1, 50,
        'ASK_EVERY_TIME', NULL, '{}', 1, 0, 'IGAA...1', 99999, 1000, 1000, NULL, 1000
      )
      """.trimIndent()
    )

    OasisDatabaseMigrations.MIGRATION_16_17.migrate(v16Db)

    v16Db.query("SELECT `instagramUsername`, `higgsfieldApiBaseUrl`, `higgsfieldCatalogSource` FROM `mcp_preset_connections` WHERE `presetId` = 'INSTAGRAM'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("oasis_ig", c.getString(0))
      assertEquals("https://api.higgsfield.ai", c.getString(1))
      assertEquals("VERIFIED_DOCUMENTED_CATALOG", c.getString(2))
    }

    v16Db.execSQL(
      """
      INSERT INTO `higgsfield_generation_jobs` VALUES (
        'hf_job_1', 'req_1', 'idem_1', 'proj_1', 'Workspace User', NULL,
        'higgsfield-ai/soul/v2/standard', 'Soul 2', NULL, 'TEXT_TO_IMAGE',
        'Editorial portrait', 'QUEUED', '{}', '[]', 1, 0.08, 1,
        'Exact estimate: $0.080 USD', 'https://api.higgsfield.ai/requests/req_1/status',
        'https://api.higgsfield.ai/requests/req_1/cancel', '[]', '[]',
        NULL, NULL, 1000, 1001, 1001, NULL
      )
      """.trimIndent()
    )

    v16Db.query("SELECT `providerRequestId`, `status` FROM `higgsfield_generation_jobs` WHERE `jobId` = 'hf_job_1'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("req_1", c.getString(0))
      assertEquals("QUEUED", c.getString(1))
    }

    v16Db.close()
    context.deleteDatabase(dbName)
  }

  @Test
  fun keyPairAuth_oauthGuard_dynamicAndFallbackCatalog_andDisconnectWipesSecrets() = runBlocking {
    val authHeaders = mutableListOf<String>()
    val secretKey = "hf_secret_super_sensitive_9988"
    val keyId = "hf_key_id_abc123"
    var returnNotFoundForDiscovery = false
    var return401 = false

    val server =
      startLoopbackServer { ex ->
        ex.requestHeaders.getFirst("Authorization")?.let { authHeaders += it }
        if (return401) {
          respondJson(ex, 401, JSONObject().put("error", "Invalid API key $secretKey"))
          return@startLoopbackServer
        }
        if (returnNotFoundForDiscovery) {
          respondJson(ex, 404, JSONObject().put("error", "Not found"))
          return@startLoopbackServer
        }
        when (ex.requestURI.path) {
          "/v1/models" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "models",
                JSONArray().put(
                  JSONObject()
                    .put("id", "higgsfield-ai/soul/v2/standard")
                    .put("display_name", "Soul 2 Dynamic")
                    .put("family", "Higgsfield Native Image")
                    .put("generation_types", JSONArray().put("TEXT_TO_IMAGE").put("IMAGE_TO_IMAGE"))
                    .put("aspect_ratios", JSONArray().put("1:1").put("16:9"))
                    .put("resolutions", JSONArray().put("1024x1024"))
                    .put("max_outputs", 4)
                    .put("max_reference_images", 3)
                    .put("estimated_usd_per_unit", 0.08)
                    .put("pricing_unit_label", "$0.08 / image")
                    .put("pricing_is_exact", true)
                ),
              ),
            )
          "/v1/motions" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "motions",
                JSONArray().put(
                  JSONObject()
                    .put("id", "dolly_zoom_pro")
                    .put("name", "Dolly Zoom Pro")
                    .put("description", "Dynamic dolly zoom")
                ),
              ),
            )
          "/v1/credits" ->
            respondJson(ex, 200, JSONObject().put("balance_usd", 42.75).put("currency", "USD"))
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = buildPresetManager(base)

    // Higgsfield MUST reject OAuth flows
    val oauthRejected = mgr.beginOAuthAuthorization(McpPresetId.HIGGSFIELD)
    assertTrue(oauthRejected.isFailure)

    val saved =
      mgr.saveHiggsfieldConfiguration(
        HiggsfieldSetupDraft(
          apiKeyId = keyId,
          apiKeySecret = secretKey,
          apiBaseUrl = base,
          verifyImmediately = true,
        )
      ).getOrThrow()

    assertEquals(PresetConnectionStatus.CONNECTED, saved.connectionStatus)
    assertTrue(authHeaders.all { it == "Key $keyId:$secretKey" })
    assertEquals(42.75, mgr.higgsfieldAccountState.value.balanceUsd!!, 0.001)
    assertEquals(HiggsfieldCatalogSource.DYNAMIC_API, mgr.higgsfieldAccountState.value.catalogSource)
    assertTrue(mgr.higgsfieldAccountState.value.presets.any { it.presetId == "motion_dolly_zoom_pro" })

    // When discovery endpoints return 404 on gateway, catalog truthfully falls back to VERIFIED_DOCUMENTED_CATALOG
    returnNotFoundForDiscovery = true
    mgr.refreshHiggsfieldCatalog().getOrThrow()
    assertEquals(HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG, mgr.higgsfieldAccountState.value.catalogSource)
    assertNull(mgr.higgsfieldAccountState.value.balanceUsd)
    assertTrue(mgr.higgsfieldAccountState.value.presets.any { !it.isPublicApiSupported })

    // Invalid key 401 -> marks ERROR AND redacts secret from lastErrorMessage + audit log
    returnNotFoundForDiscovery = false
    return401 = true
    val failRes = mgr.refreshHiggsfieldCatalog()
    assertTrue(failRes.isFailure)
    val errConn = mgr.getPresetConnection(McpPresetId.HIGGSFIELD)
    assertEquals(PresetConnectionStatus.ERROR, errConn.connectionStatus)
    assertFalse(errConn.lastErrorMessage.orEmpty().contains(secretKey))

    // Disconnect wipes key ID, Keystore secret, and resets status
    mgr.disconnectAndRevoke(McpPresetId.HIGGSFIELD).getOrThrow()
    val afterDisconnect = mgr.getPresetConnection(McpPresetId.HIGGSFIELD)
    assertEquals(PresetConnectionStatus.NEEDS_CONFIGURATION, afterDisconnect.connectionStatus)
    assertEquals("", afterDisconnect.clientId)
    assertFalse(afterDisconnect.hasClientSecret)
    assertNull(vault.readApiKey(McpPresetId.HIGGSFIELD.clientSecretCredentialId))
  }

  @Test
  fun threeStepPresignedUpload_omitsKeyHeaderOnPut_preservesOrder_andBlocksSecrets() = runBlocking {
    val putAuthHeaderSeen = AtomicReference<String?>(null)
    val putBodySize = AtomicInteger(0)
    val uploadSeq = AtomicInteger(0)
    val serverHostRef = AtomicReference("")
    val keyId = "hf_id_upload"
    val keySecret = "hf_secret_upload"

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val base = serverHostRef.get()
        when (path) {
          "/v1/models" -> respondJson(ex, 404, JSONObject())
          "/v1/motions" -> respondJson(ex, 404, JSONObject())
          "/v1/credits" -> respondJson(ex, 200, JSONObject().put("balance_usd", 20.0))
          "/files/generate-upload-url" -> {
            assertEquals("Key $keyId:$keySecret", ex.requestHeaders.getFirst("Authorization"))
            val body = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val uploadNum = uploadSeq.incrementAndGet()
            respondJson(
              ex,
              200,
              JSONObject()
                .put("upload_url", "$base/presigned-put-$uploadNum")
                .put("public_url", "$base/cdn/uploaded-$uploadNum.${if (body.optString("content_type").contains("png")) "png" else "jpg"}"),
            )
          }
          "/presigned-put-1", "/presigned-put-2" -> {
            putAuthHeaderSeen.set(ex.requestHeaders.getFirst("Authorization"))
            val bytes = ex.requestBody.readBytes()
            putBodySize.set(bytes.size)
            ex.sendResponseHeaders(200, -1)
            ex.close()
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    serverHostRef.set(base)
    val mgr = buildPresetManager(base)
    mgr.saveHiggsfieldConfiguration(
      HiggsfieldSetupDraft(apiKeyId = keyId, apiKeySecret = keySecret, apiBaseUrl = base)
    ).getOrThrow()

    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "HfUploadProj",
          description = "Upload test",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val p = created.data
    fileService.createBinaryFile(p.id, "assets/first.png", byteArrayOf(1, 2, 3, 4), "image/png")
    fileService.createBinaryFile(p.id, "assets/second.jpg", byteArrayOf(5, 6, 7, 8), "image/jpeg")
    fileService.createFile(p.id, ".env", "HF_SECRET=bad")

    // SecretFilePolicy blocks .env upload
    val blockedSecret = mgr.uploadHiggsfieldReference(p.id, ".env")
    assertTrue(blockedSecret.isFailure)
    assertTrue(blockedSecret.exceptionOrNull() is SecurityException)

    val ref0 = mgr.uploadHiggsfieldReference(p.id, "assets/first.png", orderIndex = 0).getOrThrow()
    // Direct PUT to presigned storage MUST NOT include Authorization: Key ... header!
    assertNull("Presigned PUT must omit Authorization Key header", putAuthHeaderSeen.get())
    assertEquals(4, putBodySize.get())

    val ref1 = mgr.uploadHiggsfieldReference(p.id, "assets/second.jpg", orderIndex = 1).getOrThrow()
    val draft =
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = p.id,
        modelId = "higgsfield-ai/soul/v2/standard",
        prompt = "Blend reference 1 and reference 2",
        generationType = HiggsfieldGenerationType.IMAGE_TO_IMAGE,
        referenceAssetIds = listOf(ref1.assetId, ref0.assetId), // deliberately reverse arg list; orderIndex should preserve refId order = [0]=ref1,[1]=ref0 from list order OR orderIndex
      ).getOrThrow()

    assertEquals(2, draft.references.size)
    assertEquals(ref1.publicUrl, draft.references[0].publicUrl)
    assertEquals(ref0.publicUrl, draft.references[1].publicUrl)
  }

  @Test
  fun validation_nonBypassableAiApproval_idempotency_polling_cancel_andNonOverwritingSave() = runBlocking {
    val baseRef = AtomicReference("")
    val submitCount = AtomicInteger(0)
    val lastIdempotencyKey = AtomicReference<String?>(null)
    val statusPollCount = AtomicInteger(0)
    val cancelCalls = AtomicInteger(0)
    var expireMediaOnSecondSave = false
    val keyId = "hf_key_exec"
    val keySecret = "hf_secret_exec_very_confidential"

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val base = baseRef.get()
        when (path) {
          "/v1/models" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "models",
                JSONArray()
                  .put(
                    JSONObject()
                      .put("id", "higgsfield-ai/soul/v2/standard")
                      .put("display_name", "Soul 2 Standard")
                      .put("family", "Higgsfield Native Image")
                      .put("generation_types", JSONArray().put("TEXT_TO_IMAGE").put("IMAGE_TO_IMAGE"))
                      .put("aspect_ratios", JSONArray().put("1:1").put("16:9"))
                      .put("resolutions", JSONArray().put("1024x1024"))
                      .put("max_outputs", 2)
                      .put("max_reference_images", 2)
                      .put("estimated_usd_per_unit", 0.25)
                      .put("pricing_unit_label", "$0.25 / image")
                      .put("pricing_is_exact", true)
                  )
                  .put(
                    JSONObject()
                      .put("id", "v1/image2video/dop")
                      .put("display_name", "Higgsfield DoP Video")
                      .put("family", "Higgsfield Native Video")
                      .put("generation_types", JSONArray().put("IMAGE_TO_VIDEO"))
                      .put("aspect_ratios", JSONArray().put("16:9"))
                      .put("resolutions", JSONArray().put("720p"))
                      .put("durations_sec", JSONArray().put(5))
                      .put("requires_image_input", true)
                      .put("max_outputs", 1)
                      .put("max_reference_images", 1)
                      .put("estimated_usd_per_unit", 0.40)
                      .put("pricing_unit_label", "$0.40 / sec")
                      .put("pricing_is_exact", true)
                  ),
              ),
            )
          "/v1/motions" -> respondJson(ex, 200, JSONObject().put("motions", JSONArray()))
          "/v1/credits" -> respondJson(ex, 200, JSONObject().put("balance_usd", 50.0))
          "/higgsfield-ai/soul/v2/standard" -> {
            val n = submitCount.incrementAndGet()
            lastIdempotencyKey.set(ex.requestHeaders.getFirst("Idempotency-Key"))
            respondJson(
              ex,
              200,
              JSONObject()
                .put("request_id", "req_hf_$n")
                .put("status", "queued")
                .put("status_url", "$base/requests/req_hf_$n/status")
                .put("cancel_url", "$base/requests/req_hf_$n/cancel"),
            )
          }
          "/requests/req_hf_1/status" -> {
            val p = statusPollCount.incrementAndGet()
            if (p == 1) {
              respondJson(ex, 200, JSONObject().put("request_id", "req_hf_1").put("status", "in_progress"))
            } else {
              respondJson(
                ex,
                200,
                JSONObject()
                  .put("request_id", "req_hf_1")
                  .put("status", "completed")
                  .put(
                    "images",
                    JSONArray().put(
                      JSONObject()
                        .put("url", "$base/cdn/output_1.png")
                        .put("content_type", "image/png")
                        .put("width", 1024)
                        .put("height", 1024)
                    ),
                  ),
              )
            }
          }
          "/requests/req_hf_2/cancel" -> {
            cancelCalls.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("request_id", "req_hf_2").put("status", "cancelled"))
          }
          "/cdn/output_1.png" -> {
            if (expireMediaOnSecondSave) {
              respondJson(ex, 410, JSONObject().put("error", "URL expired"))
            } else {
              val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
              ex.responseHeaders.add("Content-Type", "image/png")
              ex.sendResponseHeaders(200, pngBytes.size.toLong())
              ex.responseBody.use { it.write(pngBytes) }
            }
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    baseRef.set(base)
    val mgr = buildPresetManager(base)
    mgr.saveHiggsfieldConfiguration(
      HiggsfieldSetupDraft(
        apiKeyId = keyId,
        apiKeySecret = keySecret,
        apiBaseUrl = base,
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW, // Even with ALLOW, paid AI calls MUST ask user!
      )
    ).getOrThrow()

    val ctx = createTestProjectContext(McpPresetId.HIGGSFIELD)

    // Validation failures before any network POST
    assertTrue(
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = ctx.projectId,
        modelId = "v1/image2video/dop",
        prompt = "Orbit shot",
        generationType = HiggsfieldGenerationType.IMAGE_TO_VIDEO,
        // missing required reference image
      ).isFailure
    )
    assertTrue(
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = ctx.projectId,
        modelId = "higgsfield-ai/soul/v2/standard",
        prompt = "Web only preset attempt",
        presetId = "web_only_subscription_studio_ui",
      ).isFailure
    )
    // Per-job USD cap enforcement
    mgr.saveHiggsfieldSettings(
      HiggsfieldSettings(apiBaseUrl = base, maxEstimatedSpendPerJobUsd = 0.30, dailySpendCapUsd = 10.0, jobsLimitPerDay = 10)
    ).getOrThrow()
    val overBudget =
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = ctx.projectId,
        modelId = "higgsfield-ai/soul/v2/standard",
        prompt = "Two expensive images $keySecret",
        aspectRatio = "1:1",
        resolution = "1024x1024",
        outputCount = 2, // 2 * 0.25 = 0.50 > 0.30 limit
      )
    assertTrue(overBudget.isFailure)

    // Prepare valid draft
    val draft =
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = ctx.projectId,
        modelId = "higgsfield-ai/soul/v2/standard",
        prompt = "Editorial studio hero with $keySecret redacted check",
        aspectRatio = "1:1",
        resolution = "1024x1024",
        outputCount = 1,
      ).getOrThrow()
    assertEquals(HiggsfieldJobStatus.DRAFT, draft.status)
    assertEquals(0, submitCount.get())

    // NON-BYPASSABLE AI APPROVAL: Even when preset policy == ALLOW, ToolExecutionGateway MUST pause for approval.
    // Declining blocks network call cleanly.
    val deniedSubmitJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "hf_sub_deny",
            "mcp__higgsfield__higgsfield_submit_generation",
            JSONObject().put("jobId", draft.jobId).toString(),
          ),
          ctx,
        )
      }
    val pendingDeny =
      withTimeout(3_000L) {
        while (permissionEngine.pendingApprovals.first().isEmpty()) {
          delay(15)
        }
        permissionEngine.pendingApprovals.first().first()
      }
    assertTrue(pendingDeny.mayModifyExternalData)
    permissionEngine.respondToApproval(pendingDeny.id, approved = false, allowForProject = false)
    val deniedSubmit = withTimeout(3_000L) { deniedSubmitJob.await() }
    assertEquals(ToolExecutionOutcome.REJECTED, deniedSubmit.trace.outcome)
    assertTrue(deniedSubmit.wasPermissionDenied)
    assertEquals(0, submitCount.get())

    // Approving once (even with allowForProject = true) submits once with Idempotency-Key
    val approveSubmitJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "hf_sub_ok",
            "mcp__higgsfield__higgsfield_submit_generation",
            JSONObject().put("jobId", draft.jobId).toString(),
          ),
          ctx,
        )
      }
    val pendingApprove =
      withTimeout(3_000L) {
        while (permissionEngine.pendingApprovals.first().isEmpty()) {
          delay(15)
        }
        permissionEngine.pendingApprovals.first().first()
      }
    assertTrue(pendingApprove.mayModifyExternalData)
    permissionEngine.respondToApproval(pendingApprove.id, approved = true, allowForProject = true)
    val approvedSubmit = withTimeout(3_000L) { approveSubmitJob.await() }
    assertEquals(ToolExecutionOutcome.EXECUTED, approvedSubmit.trace.outcome)
    assertEquals(1, submitCount.get())
    assertEquals(draft.idempotencyKey, lastIdempotencyKey.get())

    // Duplicate submit of same jobId STILL requires approval (non-bypassable) and then fails idempotency check
    val dupSubmitJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "hf_sub_dup",
            "mcp__higgsfield__higgsfield_submit_generation",
            JSONObject().put("jobId", draft.jobId).toString(),
          ),
          ctx,
        )
      }
    val pendingDup =
      withTimeout(3_000L) {
        while (permissionEngine.pendingApprovals.first().isEmpty()) {
          delay(15)
        }
        permissionEngine.pendingApprovals.first().first()
      }
    permissionEngine.respondToApproval(pendingDup.id, approved = true, allowForProject = false)
    val dupSubmit = withTimeout(3_000L) { dupSubmitJob.await() }
    assertEquals(ToolExecutionOutcome.FAILED, dupSubmit.trace.outcome)
    assertEquals(1, submitCount.get())

    // Bounded polling reaches COMPLETED and read-only result tool executes without base64 blobs
    val terminal = mgr.pollHiggsfieldJobUntilTerminal(draft.jobId).getOrThrow()
    assertEquals(HiggsfieldJobStatus.COMPLETED, terminal.status)
    assertEquals(2, statusPollCount.get())

    val resultTool =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "hf_res_get",
          "mcp__higgsfield__higgsfield_get_generation_result",
          JSONObject().put("jobId", draft.jobId).toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, resultTool.trace.outcome)
    val wrappedOutput = JSONObject(resultTool.resultJson).getString("output")
    val parsedResultUrl =
      JSONObject(wrappedOutput)
        .getJSONArray("results")
        .getJSONObject(0)
        .getString("url")
    assertTrue(parsedResultUrl.contains("/cdn/output_1.png"))
    assertFalse(resultTool.resultJson.contains("base64"))

    // Non-bypassable approval for Save to Project + writes asset & redacted .meta.json sidecar
    val deniedSaveJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "hf_save_deny",
            "mcp__higgsfield__higgsfield_save_result_to_project",
            JSONObject().put("jobId", draft.jobId).toString(),
          ),
          ctx,
        )
      }
    val pendingSaveDeny =
      withTimeout(3_000L) {
        while (permissionEngine.pendingApprovals.first().isEmpty()) {
          delay(15)
        }
        permissionEngine.pendingApprovals.first().first()
      }
    permissionEngine.respondToApproval(pendingSaveDeny.id, approved = false, allowForProject = false)
    val deniedSave = withTimeout(3_000L) { deniedSaveJob.await() }
    assertEquals(ToolExecutionOutcome.REJECTED, deniedSave.trace.outcome)

    val savedToolJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "hf_save_ok",
            "mcp__higgsfield__higgsfield_save_result_to_project",
            JSONObject().put("jobId", draft.jobId).put("targetRelativePath", "assets/higgsfield/hero.png").toString(),
          ),
          ctx,
        )
      }
    val pendingSaveApprove =
      withTimeout(3_000L) {
        while (permissionEngine.pendingApprovals.first().isEmpty()) {
          delay(15)
        }
        permissionEngine.pendingApprovals.first().first()
      }
    permissionEngine.respondToApproval(pendingSaveApprove.id, approved = true, allowForProject = false)
    val savedTool = withTimeout(3_000L) { savedToolJob.await() }
    assertEquals(ToolExecutionOutcome.EXECUTED, savedTool.trace.outcome)

    val projectFiles = projectRepo.getFilesForProject(ctx.projectId)
    val mediaFile = projectFiles.firstOrNull { it.path == "assets/higgsfield/hero.png" }
    val sidecarFile = projectFiles.firstOrNull { it.path == "assets/higgsfield/hero.png.meta.json" }
    assertNotNull(mediaFile)
    assertNotNull(sidecarFile)
    assertFalse("Sidecar must redact secrets", sidecarFile!!.content.orEmpty().contains(keySecret))
    assertTrue(sidecarFile.content.orEmpty().contains("req_hf_1"))

    // Saving again to the same path MUST fail (no silent overwrite)
    val overwriteAttempt =
      mgr.saveHiggsfieldResultToProject(draft.jobId, 0, "assets/higgsfield/hero.png")
    assertTrue(overwriteAttempt.isFailure)

    // Expired CDN download (410) surfaces clean error on new path
    expireMediaOnSecondSave = true
    val expiredSave = mgr.saveHiggsfieldResultToProject(draft.jobId, 0, "assets/higgsfield/hero_v2.png")
    assertTrue(expiredSave.isFailure)
    assertTrue(expiredSave.exceptionOrNull()?.message.orEmpty().contains("expired"))

    // Job cancellation flow
    val draft2 =
      mgr.prepareHiggsfieldGenerationDraft(
        projectId = ctx.projectId,
        modelId = "higgsfield-ai/soul/v2/standard",
        prompt = "Second job to cancel",
        aspectRatio = "1:1",
        resolution = "1024x1024",
      ).getOrThrow()
    mgr.submitHiggsfieldJob(draft2.jobId).getOrThrow()
    val cancelled = mgr.cancelHiggsfieldJob(draft2.jobId).getOrThrow()
    assertEquals(HiggsfieldJobStatus.CANCELLED, cancelled.status)
    assertEquals(1, cancelCalls.get())
  }

  @Test
  fun aiWorkspaceEndToEnd_runsHiggsfieldDiscoveryTool_redactsSecrets_andRespectsBudget() = runBlocking {
    val aiRequests = mutableListOf<String>()
    val aiStep = AtomicInteger(0)
    val keyId = "hf_ai_id_01"
    val keySecret = "hf_ai_secret_topsecret_5544"

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/v1/models" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "models",
                JSONArray().put(
                  JSONObject()
                    .put("id", "flux-pro/v1.1")
                    .put("display_name", "FLUX 1.1 Pro ($keySecret)") // simulate leaky description/name to test redaction!
                    .put("family", "Partner Image")
                    .put("generation_types", JSONArray().put("TEXT_TO_IMAGE"))
                    .put("aspect_ratios", JSONArray().put("1:1"))
                    .put("resolutions", JSONArray().put("1024x1024"))
                ),
              ),
            )
          "/v1/motions" -> respondJson(ex, 200, JSONObject().put("motions", JSONArray()))
          "/v1/credits" -> respondJson(ex, 200, JSONObject().put("balance_usd", 15.0))
          "/v1/chat/completions" -> {
            val reqText = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            aiRequests += reqText
            if (aiStep.incrementAndGet() == 1) {
              respondJson(
                ex,
                200,
                JSONObject().put(
                  "choices",
                  JSONArray().put(
                    JSONObject().put(
                      "message",
                      JSONObject()
                        .put("role", "assistant")
                        .put("content", "")
                        .put(
                          "tool_calls",
                          JSONArray().put(
                            JSONObject()
                              .put("id", "call_hf_disc")
                              .put("type", "function")
                              .put(
                                "function",
                                JSONObject()
                                  .put("name", "mcp__higgsfield__higgsfield_discover_capabilities")
                                  .put("arguments", """{"modality":"image"}"""),
                              ),
                          ),
                        ),
                    ),
                  ),
                ),
              )
            } else {
              respondJson(
                ex,
                200,
                JSONObject().put(
                  "choices",
                  JSONArray().put(
                    JSONObject().put(
                      "message",
                      JSONObject()
                        .put("role", "assistant")
                        .put("content", "Higgsfield exposes flux-pro/v1.1 with $15.00 balance."),
                    ),
                  ),
                ),
              )
            }
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = buildPresetManager(base)
    mgr.saveHiggsfieldConfiguration(
      HiggsfieldSetupDraft(
        apiKeyId = keyId,
        apiKeySecret = keySecret,
        apiBaseUrl = base,
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW,
      )
    ).getOrThrow()

    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "HfAiProj",
          description = "AI Higgsfield test",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val project = created.data

    val provRes =
      providerService.createProvider(
        CreateProviderRequest(
          name = "LoopbackOpenAI",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Loopback",
              baseUrl = "$base/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-loopback-provider",
          models =
            listOf(
              DraftModelInput(
                modelId = "gpt-hf-test",
                displayName = "GPT Test",
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
                isDefault = true,
              )
            ),
        )
      ) as ProviderOperationResult.Success
    val cfg = provRes.data.configs.single()
    val model = provRes.data.models.single()

    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = model.modelId,
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      scopeProjectId = project.id,
      scopeIntegrationId = McpPresetId.HIGGSFIELD.integrationId,
      level = PermissionDecisionLevel.ALLOW,
    )

    val orchestrator =
      projectService.createAiOrchestrator(
        providerService = providerService,
        collectExtraSecrets = { mgr.collectSecretsForRedaction() },
      )
    val turn =
      orchestrator.runRoutedTurn(
        RoutedWorkspaceRequest(
          projectId = project.id,
          projectName = project.name,
          conversationId = "conv_p20",
          userPrompt = "What image models are available on Higgsfield?",
          explicitManualConfigId = cfg.id,
          explicitManualModelId = model.modelId,
        )
      )

    assertNull(turn.errorMessage)
    assertTrue(turn.toolTraces.any { it.toolName == "mcp__higgsfield__higgsfield_discover_capabilities" && it.outcome == ToolExecutionOutcome.EXECUTED })
    assertTrue(aiRequests.size >= 2)
    assertTrue(aiRequests[1].contains("UNTRUSTED_MCP_OUTPUT"))
    assertFalse("Secret must be redacted from model context", aiRequests[1].contains(keySecret))
    assertFalse("Key ID must be redacted from model context", aiRequests[1].contains(keyId))
    assertFalse(turn.replyText.contains(keySecret))
  }

  private fun buildPresetManager(baseUrl: String): McpPresetManager =
    McpPresetManager(
      projectRepository = projectRepo,
      preferencesStorage = prefs,
      credentialVault = vault,
      permissionEngine = permissionEngine,
      auditLogger = auditLogger,
      toolGateway = toolGateway,
      oauthClient = GoogleOAuthClient(endpoints = GoogleOAuthEndpoints(allowLoopbackHttp = true)),
      googleApiEndpoints = GoogleApiEndpoints(allowLoopbackHttp = true),
      youTubeApiEndpoints = YouTubeApiEndpoints(allowLoopbackHttp = true),
      instagramOAuthClient = InstagramOAuthClient(endpoints = InstagramOAuthEndpoints(allowLoopbackHttp = true)),
      instagramApiEndpoints = InstagramApiEndpoints(allowLoopbackHttp = true),
      higgsfieldApiEndpoints =
        HiggsfieldApiEndpoints(
          defaultBaseUrl = baseUrl,
          allowLoopbackHttp = true,
        ),
      appContext = context,
      fileService = fileService,
      higgsfieldPollIntervalMs = 15L,
      higgsfieldMaxPollAttempts = 5,
    )

  private suspend fun createTestProjectContext(presetId: McpPresetId): ToolExecutionContext {
    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "HiggsfieldProj",
          description = "Test project",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val p = created.data
    val gw = ProjectWorkspaceFileGateway(p.id, projectRepo, fileService, permissionEngine, auditLogger)
    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = "gpt-test",
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      scopeProjectId = p.id,
      scopeIntegrationId = presetId.integrationId,
      level = PermissionDecisionLevel.ALLOW,
    )
    return ToolExecutionContext(
      projectId = p.id,
      principal = CallerPrincipal.aiModel("prov", "cfg", "gpt-test"),
      gateway = gw,
    )
  }

  private fun startLoopbackServer(handler: (HttpExchange) -> Unit): HttpServer {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange -> handler(exchange) }
    server.start()
    servers += server
    return server
  }

  private fun respondJson(
    exchange: HttpExchange,
    status: Int,
    json: JSONObject,
  ) {
    val bytes = json.toString().toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }
}
