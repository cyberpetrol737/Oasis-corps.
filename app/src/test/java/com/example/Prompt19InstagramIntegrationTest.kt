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
import com.example.data.mcp.presets.InstagramApiEndpoints
import com.example.data.mcp.presets.InstagramOAuthClient
import com.example.data.mcp.presets.InstagramOAuthEndpoints
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.PresetSetupDraft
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
import com.example.data.security.CredentialInventoryService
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
import com.example.domain.model.InstagramAccountType
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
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
import com.example.domain.model.VaultCredentialCategory
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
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
 * Prompt 19 verification suite for MCP Mothership Instagram Integration.
 *
 * NOTE: Runs offline using controlled in-process localhost HTTP loopback servers (`HttpServer`)
 * conforming to Meta's "Instagram API with Instagram Login" (`api.instagram.com` + `graph.instagram.com/v21.0`).
 * Live external Meta/Instagram OAuth consent & live Meta servers are NOT contacted in this sandbox.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt19InstagramIntegrationTest {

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
  fun migration15To16_preservesExistingPresetsAndAddsInstagramMetadataColumns() {
    val dbName = "oasis_p19_mig_test.db"
    context.deleteDatabase(dbName)
    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : SupportSQLiteOpenHelper.Callback(15) {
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

    val v15Db = helper.writableDatabase
    v15Db.execSQL(
      """
      INSERT INTO `mcp_preset_connections` VALUES (
        'GOOGLE', 1, 'google-client', 0, 'com.aistudio.oasiscorp.xvdqkp:/oauth2redirect',
        'DRIVE', 'https://www.googleapis.com/auth/drive.file', 'https://www.googleapis.com/auth/drive.file', 'CONNECTED',
        'keep@oasis.dev', 'Keep User', 'sub_keep',
        NULL, NULL, NULL, NULL,
        'ASK_EVERY_TIME', NULL, '{}', 1,
        1, 'ya29...keep', 9999999, 1000, 1000, NULL, 1000
      )
      """.trimIndent()
    )

    OasisDatabaseMigrations.MIGRATION_15_16.migrate(v15Db)

    v15Db.execSQL(
      """
      INSERT INTO `mcp_preset_connections` (
        `presetId`, `enabled`, `clientId`, `hasClientSecret`, `redirectUri`,
        `enabledServicesCsv`, `requestedScopesCsv`, `grantedScopesCsv`, `connectionStatus`,
        `accountEmail`, `accountDisplayName`, `accountSubjectId`, `youtubeChannelId`, `youtubeChannelTitle`,
        `youtubeSubscriberCount`, `youtubeVideoCount`, `instagramAccountId`, `instagramUsername`,
        `instagramAccountType`, `instagramFollowersCount`, `instagramMediaCount`, `instagramTokenType`,
        `instagramLastTokenRefreshEpochMs`, `instagramRateLimitPct`, `instagramPublishQuotaUsed24h`,
        `instagramPublishQuotaLimit24h`, `defaultPermissionPolicy`, `projectScopeId`, `toolPoliciesJson`,
        `hasAccessToken`, `hasRefreshToken`, `maskedAccessToken`, `tokenExpiresAtEpochMs`,
        `lastConnectedAtEpochMs`, `lastHealthCheckAtEpochMs`, `lastErrorMessage`, `updatedAtEpochMs`
      ) VALUES (
        'INSTAGRAM', 1, 'meta-app-1', 1, 'com.aistudio.oasiscorp.xvdqkp:/oauth2redirect',
        '', 'instagram_business_basic', 'instagram_business_basic', 'CONNECTED',
        NULL, '@oasis_creator', 'ig_1784', NULL, NULL,
        NULL, NULL, 'ig_1784', 'oasis_creator',
        'MEDIA_CREATOR', 12400, 88, 'LONG_LIVED',
        2000, 14, 3,
        50, 'ASK_EVERY_TIME', NULL, '{}',
        1, 0, 'IGAA...7890', 8888888,
        2000, 2000, NULL, 2000
      )
      """.trimIndent()
    )

    v15Db.query("SELECT `accountEmail` FROM `mcp_preset_connections` WHERE `presetId` = 'GOOGLE'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("keep@oasis.dev", c.getString(0))
    }
    v15Db.query("SELECT `instagramUsername`, `instagramAccountType`, `instagramRateLimitPct` FROM `mcp_preset_connections` WHERE `presetId` = 'INSTAGRAM'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("oasis_creator", c.getString(0))
      assertEquals("MEDIA_CREATOR", c.getString(1))
      assertEquals(14, c.getInt(2))
    }

    v15Db.close()
    context.deleteDatabase(dbName)
  }

  @Test
  fun instagramOAuth_requiresSecret_validatesCsrf_exchangesLongLived_refreshes_andDisconnects() = runBlocking {
    val shortExchangeCalls = AtomicInteger(0)
    val longExchangeCalls = AtomicInteger(0)
    val refreshCalls = AtomicInteger(0)

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val query = ex.requestURI.rawQuery.orEmpty()
        when (path) {
          "/oauth/access_token" -> {
            shortExchangeCalls.incrementAndGet()
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            assertTrue("client_secret must be sent in confidential short-lived exchange", body.contains("client_secret=meta-app-secret-xyz"))
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_lived_token_123456")
                .put("user_id", "17841400999")
                .put(
                  "permissions",
                  "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_PUBLISH}",
                ),
            )
          }
          "/access_token" -> {
            longExchangeCalls.incrementAndGet()
            assertTrue(query.contains("grant_type=ig_exchange_token"))
            assertTrue(query.contains("client_secret=meta-app-secret-xyz"))
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_long_lived_token_abcdef7890")
                .put("token_type", "bearer")
                .put("expires_in", 5_184_000L),
            )
          }
          "/refresh_access_token" -> {
            refreshCalls.incrementAndGet()
            assertTrue(query.contains("grant_type=ig_refresh_token"))
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_refreshed_long_token_xyz999")
                .put("token_type", "bearer")
                .put("expires_in", 5_184_000L),
            )
          }
          "/v21.0/me" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("id", "scoped_1")
                .put("user_id", "17841400999")
                .put("username", "oasis_studio")
                .put("name", "Oasis Studio")
                .put("account_type", "BUSINESS")
                .put("followers_count", 4200L)
                .put("media_count", 37L),
            )
          "/v21.0/17841400999/content_publishing_limit" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray().put(
                  JSONObject()
                    .put("quota_usage", 4)
                    .put("config", JSONObject().put("quota_total", 50))
                ),
              ),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = buildPresetManager(base)

    // Missing App Secret rejected
    mgr.savePresetConfiguration(McpPresetId.INSTAGRAM, PresetSetupDraft(clientId = "meta_app_id_1")).getOrThrow()
    val missingSecretRes = mgr.beginOAuthAuthorization(McpPresetId.INSTAGRAM)
    assertTrue(missingSecretRes.isFailure)
    assertEquals(PresetConnectionStatus.NEEDS_CONFIGURATION, mgr.getPresetConnection(McpPresetId.INSTAGRAM).connectionStatus)

    // Save App ID + App Secret -> verify Keystore vault & inventory masking
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "meta_app_id_1", clientSecret = "meta-app-secret-xyz"),
    ).getOrThrow()
    assertEquals("meta-app-secret-xyz", vault.readApiKey(McpPresetId.INSTAGRAM.clientSecretCredentialId))

    val pending =
      mgr.beginOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_PUBLISH),
      ).getOrThrow()
    assertTrue(pending.authorizationUrl.contains("enable_fb_login=0"))
    assertTrue(pending.authorizationUrl.contains("scope=instagram_business_basic%2Cinstagram_business_content_publish"))

    // CSRF mismatch rejected
    val badCsrf =
      mgr.completeOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=ig_code&state=tampered#_ ",
      )
    assertTrue(badCsrf.isFailure)
    assertNull(vault.readApiKey(McpPresetId.INSTAGRAM.accessTokenCredentialId))

    // Valid state + Meta `#_` code suffix stripped -> short-lived -> 60-day long-lived -> /me verified
    val pending2 =
      mgr.beginOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_PUBLISH),
      ).getOrThrow()
    val connected =
      mgr.completeOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=valid_ig_code&state=${pending2.state}#_",
      ).getOrThrow()

    assertEquals(1, shortExchangeCalls.get())
    assertEquals(1, longExchangeCalls.get())
    assertEquals(PresetConnectionStatus.CONNECTED, connected.connectionStatus)
    assertEquals("oasis_studio", connected.instagramUsername)
    assertEquals("BUSINESS", connected.instagramAccountType)
    assertEquals("LONG_LIVED", connected.instagramTokenType)
    assertEquals(4, connected.instagramPublishQuotaUsed24h)
    assertEquals(50, connected.instagramPublishQuotaLimit24h)
    assertEquals("IGAA_long_lived_token_abcdef7890", vault.readApiKey(McpPresetId.INSTAGRAM.accessTokenCredentialId))

    // Inventory hides raw token & secret while tracking OAUTH_INTEGRATION_TOKEN items
    val inventory = CredentialInventoryService(vault, providerRepo, projectRepo, auditLogger).listMaskedInventory()
    assertTrue(
      inventory.any {
        it.category == VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN &&
          it.credentialId == McpPresetId.INSTAGRAM.accessTokenCredentialId &&
          !it.maskedPreview.contains("abcdef7890") &&
          it.subtitle.contains("@oasis_studio")
      }
    )

    // Forced token refresh uses ig_refresh_token endpoint & replaces token in vault
    val refreshedTok = mgr.resolveValidAccessToken(McpPresetId.INSTAGRAM, forceRefresh = true).getOrThrow()
    assertEquals(1, refreshCalls.get())
    assertEquals("IGAA_refreshed_long_token_xyz999", refreshedTok)
    assertEquals("IGAA_refreshed_long_token_xyz999", vault.readApiKey(McpPresetId.INSTAGRAM.accessTokenCredentialId))

    // Google & YouTube presets stay untouched
    assertNull(vault.readApiKey(McpPresetId.GOOGLE.accessTokenCredentialId))
    assertNull(vault.readApiKey(McpPresetId.YOUTUBE.accessTokenCredentialId))

    // Disconnect & Revoke purges token, clears gateway tools, emits audit event & honest external revoke guidance
    val disc = mgr.disconnectAndRevoke(McpPresetId.INSTAGRAM).getOrThrow()
    assertEquals(PresetConnectionStatus.DISCONNECTED, disc.connectionStatus)
    assertNull(vault.readApiKey(McpPresetId.INSTAGRAM.accessTokenCredentialId))
    assertNull(disc.instagramUsername)
    assertTrue(toolGateway.registeredToolNames().none { it.startsWith("mcp__instagram__") })
    assertTrue(disc.lastErrorMessage.orEmpty().contains("Apps and websites", ignoreCase = true))
  }

  @Test
  fun personalInstagramAccount_isRejectedWithClearEligibilityError_andToolsStayLocked() = runBlocking {
    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_personal")
                .put("user_id", "ig_personal_1")
                .put("permissions", McpPresetScopeCatalog.SCOPE_IG_BASIC),
            )
          "/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_long_personal")
                .put("expires_in", 5_184_000L),
            )
          "/v21.0/me" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("user_id", "ig_personal_1")
                .put("username", "personal_user")
                .put("account_type", "PERSONAL"),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val mgr = buildPresetManager("http://127.0.0.1:${server.address.port}")
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "app_1", clientSecret = "sec_1"),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(McpPresetId.INSTAGRAM, setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC)).getOrThrow()
    val res =
      mgr.completeOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=pc1&state=${req.state}",
      )

    assertTrue(res.isFailure)
    assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("Business or Creator", ignoreCase = true))
    val state = mgr.getPresetConnection(McpPresetId.INSTAGRAM)
    assertEquals(PresetConnectionStatus.ERROR, state.connectionStatus)
    assertEquals("PERSONAL", state.instagramAccountType)
    assertFalse(state.isInstagramProfessionalEligible)

    val tools = mgr.presetTools.first().filter { it.serverId == McpPresetId.INSTAGRAM.integrationId }
    assertTrue(tools.isNotEmpty())
    assertTrue(tools.all { !it.available })
    assertTrue(tools.first().schemaIssues.orEmpty().contains("Personal", ignoreCase = true))

    val audits = auditLogger.observeAuditLogs().first()
    assertTrue(audits.any { it.outcome == AuditOutcome.BLOCKED && it.summary.contains("Personal") })
  }

  @Test
  fun insightsMediaSearchAndCaching_distinguishUnavailableMetricsFromZero() = runBlocking {
    val mediaCalls = AtomicInteger(0)
    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_creator")
                .put("user_id", "ig_creator_9")
                .put(
                  "permissions",
                  "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_INSIGHTS}",
                ),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", "IGAA_long_creator").put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("user_id", "ig_creator_9")
                .put("username", "creator_oasis")
                .put("account_type", "MEDIA_CREATOR")
                .put("followers_count", 85L),
            )
          "/v21.0/me/media" -> {
            mediaCalls.incrementAndGet()
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray()
                  .put(
                    JSONObject()
                      .put("id", "m_1")
                      .put("caption", "Oasis release launch post")
                      .put("media_type", "IMAGE")
                      .put("media_product_type", "FEED")
                      .put("timestamp", "2026-11-26T10:00:00+0000")
                      .put("like_count", 42),
                  )
                  .put(
                    JSONObject()
                      .put("id", "m_2")
                      .put("caption", "Behind the scenes reel")
                      .put("media_type", "VIDEO")
                      .put("media_product_type", "REELS")
                      .put("timestamp", "2026-11-27T12:00:00+0000")
                      .put("like_count", 19),
                  ),
              ),
            )
          }
          "/v21.0/m_1" ->
            respondJson(
              ex,
              200,
              JSONObject().put("id", "m_1").put("caption", "Oasis release launch post").put("media_type", "IMAGE"),
            )
          "/v21.0/ig_creator_9/insights" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray()
                  .put(
                    JSONObject()
                      .put("name", "reach")
                      .put("period", "day")
                      .put("total_value", JSONObject().put("value", 0)),
                  ),
              ),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val mgr = buildPresetManager("http://127.0.0.1:${server.address.port}")
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(
        clientId = "app_creator",
        clientSecret = "sec_creator",
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW,
      ),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_INSIGHTS),
    ).getOrThrow()
    mgr.completeOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=cc1&state=${req.state}",
    ).getOrThrow()
    val ctx = createTestProjectContext()

    // Read cache hit check
    val list1 = toolGateway.executeTool(ProviderToolCallRequest("c1", "mcp__instagram__list_media", "{}"), ctx)
    assertEquals(ToolExecutionOutcome.EXECUTED, list1.trace.outcome)
    val list2 = toolGateway.executeTool(ProviderToolCallRequest("c2", "mcp__instagram__list_media", "{}"), ctx)
    assertEquals(ToolExecutionOutcome.EXECUTED, list2.trace.outcome)
    assertEquals(1, mediaCalls.get())
    val list2Out = JSONObject(list2.resultJson).getString("output")
    assertTrue(list2Out.contains("\"_cached\":true"))

    // Search/filter media by keyword & type
    val searchRes =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "c3",
          "mcp__instagram__search_media",
          JSONObject().put("query", "launch").put("mediaType", "IMAGE").toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, searchRes.trace.outcome)
    assertTrue(searchRes.resultJson.contains("m_1"))
    assertFalse(searchRes.resultJson.contains("m_2"))

    // Insights keeps metric=0 distinct from unavailable metric (views wasn't returned for object -> unavailableMetrics)
    val insightsRes =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "c4",
          "mcp__instagram__get_account_insights",
          JSONObject().put("metrics", JSONArray().put("reach").put("views")).toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, insightsRes.trace.outcome)
    val outer = JSONObject(insightsRes.resultJson)
    val outJson = JSONObject(outer.getString("output"))
    assertEquals(0, outJson.getJSONObject("metrics").getJSONObject("reach").getInt("value"))
    assertTrue(outJson.getJSONObject("unavailableMetrics").has("views"))
  }

  @Test
  fun commentsAndModeration_areApprovalGated_andInvalidateCache() = runBlocking {
    val replyCount = AtomicInteger(0)
    val hideCount = AtomicInteger(0)
    val commentFetches = AtomicInteger(0)

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_mod")
                .put("user_id", "ig_mod_1")
                .put("permissions", "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_COMMENTS}"),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", "IGAA_long_mod").put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(ex, 200, JSONObject().put("user_id", "ig_mod_1").put("username", "oasis_mod").put("account_type", "BUSINESS"))
          "/v21.0/m_99/comments" -> {
            commentFetches.incrementAndGet()
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray().put(JSONObject().put("id", "cmt_1").put("text", "Nice app!").put("hidden", false)),
              ),
            )
          }
          "/v21.0/cmt_1/replies" -> {
            replyCount.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("id", "reply_1"))
          }
          "/v21.0/cmt_1" -> {
            hideCount.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("success", true))
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val mgr = buildPresetManager("http://127.0.0.1:${server.address.port}")
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "app_mod", clientSecret = "sec_mod", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_COMMENTS),
    ).getOrThrow()
    mgr.completeOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=mc1&state=${req.state}",
    ).getOrThrow()
    val ctx = createTestProjectContext()

    // Initial comment read primes cache
    assertEquals(
      ToolExecutionOutcome.EXECUTED,
      toolGateway.executeTool(
        ProviderToolCallRequest("r1", "mcp__instagram__list_comments", JSONObject().put("mediaId", "m_99").toString()),
        ctx,
      ).trace.outcome,
    )
    assertEquals(1, commentFetches.get())

    // Reply comment pauses cleanly for user approval even when preset policy is ALLOW (highRiskDefaultAsk = true)
    val pendingJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "w1",
            "mcp__instagram__reply_comment",
            JSONObject().put("commentId", "cmt_1").put("message", "Thanks for testing!").toString(),
          ),
          ctx,
        )
      }

    val pending = withTimeout(3_000L) {
      while (permissionEngine.pendingApprovals.first().isEmpty()) {
        kotlinx.coroutines.delay(15)
      }
      permissionEngine.pendingApprovals.first().first()
    }
    assertEquals("Instagram (@oasis_mod)", pending.integrationName)
    assertTrue(pending.mayModifyExternalData)
    permissionEngine.respondToApproval(pending.id, approved = true, allowForProject = false)

    val replyRes = withTimeout(3_000L) { pendingJob.await() }
    assertEquals(ToolExecutionOutcome.EXECUTED, replyRes.trace.outcome)
    assertEquals(1, replyCount.get())

    // Write invalidated cached comments list so next read fetches fresh data
    toolGateway.executeTool(
      ProviderToolCallRequest("r2", "mcp__instagram__list_comments", JSONObject().put("mediaId", "m_99").toString()),
      ctx,
    )
    assertEquals(2, commentFetches.get())

    // Rejecting hide moderation blocks network call cleanly
    val deniedJob =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "w2",
            "mcp__instagram__moderate_comment",
            JSONObject().put("commentId", "cmt_1").put("action", "hide").toString(),
          ),
          ctx,
        )
      }
    val deniedPending = withTimeout(3_000L) {
      while (permissionEngine.pendingApprovals.first().isEmpty()) {
        kotlinx.coroutines.delay(15)
      }
      permissionEngine.pendingApprovals.first().first()
    }
    permissionEngine.respondToApproval(deniedPending.id, approved = false, allowForProject = false)
    val deniedRes = withTimeout(3_000L) { deniedJob.await() }
    assertEquals(ToolExecutionOutcome.REJECTED, deniedRes.trace.outcome)
    assertTrue(deniedRes.wasPermissionDenied)
    assertEquals(0, hideCount.get())
  }

  @Test
  fun publishingPipeline_validatesMediaUrl_pollsContainer_blocksDuplicates_andHandles2207042Limit() = runBlocking {
    val containerCreations = AtomicInteger(0)
    val publishCalls = AtomicInteger(0)
    val statusPollCount = AtomicInteger(0)
    var quotaExhaustedOnNextPublish = false

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_pub")
                .put("user_id", "ig_pub_1")
                .put("permissions", "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_PUBLISH}"),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", "IGAA_long_pub").put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(ex, 200, JSONObject().put("user_id", "ig_pub_1").put("username", "oasis_pub").put("account_type", "BUSINESS"))
          "/v21.0/ig_pub_1/content_publishing_limit" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray().put(
                  JSONObject()
                    .put("quota_usage", if (quotaExhaustedOnNextPublish) 50 else 1)
                    .put("config", JSONObject().put("quota_total", 50))
                ),
              ),
            )
          "/v21.0/ig_pub_1/media" -> {
            containerCreations.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("id", "cont_101"))
          }
          "/v21.0/cont_101" -> {
            val poll = statusPollCount.incrementAndGet()
            respondJson(
              ex,
              200,
              JSONObject()
                .put("id", "cont_101")
                .put("status_code", if (poll == 1) "IN_PROGRESS" else "FINISHED"),
            )
          }
          "/v21.0/ig_pub_1/media_publish" -> {
            publishCalls.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("id", "pub_media_777"))
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val mgr = buildPresetManager("http://127.0.0.1:${server.address.port}")
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "app_pub", clientSecret = "sec_pub", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_PUBLISH),
    ).getOrThrow()
    mgr.completeOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=pc1&state=${req.state}",
    ).getOrThrow()
    val ctx = createTestProjectContext()

    // Override publish_post & create_media_container to ALLOW in unit test so validation paths test cleanly without repeating dialog boilerplate
    mgr.setPresetToolPolicy("mcp__instagram__publish_post", McpToolPermissionPolicy.ALLOW).getOrThrow()
    mgr.setPresetToolPolicy("mcp__instagram__create_media_container", McpToolPermissionPolicy.ALLOW).getOrThrow()

    // Local content:// URI rejected before hitting network
    val localUriRes =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "p1",
          "mcp__instagram__publish_post",
          JSONObject().put("mediaType", "IMAGE").put("mediaUrl", "content://media/external/images/1").toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, localUriRes.trace.outcome)
    assertTrue(localUriRes.resultJson.contains("publicly reachable HTTPS URL"))
    assertEquals(0, containerCreations.get())

    // Unsupported .gif format rejected cleanly
    val gifRes =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "p2",
          "mcp__instagram__publish_post",
          JSONObject().put("mediaType", "IMAGE").put("mediaUrl", "https://cdn.example.com/anim.gif").toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, gifRes.trace.outcome)
    assertTrue(gifRes.resultJson.contains("JPEG or PNG"))

    // Valid feed image container creation -> poll IN_PROGRESS -> FINISHED -> publish
    val validArgs =
      JSONObject()
        .put("mediaType", "IMAGE")
        .put("mediaUrl", "http://127.0.0.1:${server.address.port}/cdn/photo.jpg")
        .put("caption", "Hello Oasis #android")
        .toString()
    val okPublish = toolGateway.executeTool(ProviderToolCallRequest("p3", "mcp__instagram__publish_post", validArgs), ctx)
    assertEquals(ToolExecutionOutcome.EXECUTED, okPublish.trace.outcome)
    assertTrue(okPublish.resultJson.contains("pub_media_777"))
    assertEquals(1, containerCreations.get())
    assertEquals(2, statusPollCount.get())
    assertEquals(1, publishCalls.get())

    // Duplicate publish with identical payload immediately blocked before hitting /media again
    val dupPublish = toolGateway.executeTool(ProviderToolCallRequest("p4", "mcp__instagram__publish_post", validArgs), ctx)
    assertEquals(ToolExecutionOutcome.FAILED, dupPublish.trace.outcome)
    assertTrue(dupPublish.resultJson.contains("duplicate Instagram publish"))
    assertEquals(1, containerCreations.get())

    // Rolling 24h cap exhausted (50/50) blocks new post cleanly
    quotaExhaustedOnNextPublish = true
    val capPublish =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "p5",
          "mcp__instagram__publish_post",
          JSONObject()
            .put("mediaType", "IMAGE")
            .put("mediaUrl", "http://127.0.0.1:${server.address.port}/cdn/photo2.jpg")
            .toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, capPublish.trace.outcome)
    assertTrue(capPublish.resultJson.contains("Rolling 24-hour"))
  }

  @Test
  fun rateLimitBackoff_onlyRetriesSafeGets_andDirectMessaging24hWindow() = runBlocking {
    val mediaAttempts = AtomicInteger(0)
    val dmSendAttempts = AtomicInteger(0)

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_dm")
                .put("user_id", "ig_dm_1")
                .put(
                  "permissions",
                  "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_MESSAGES}",
                ),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", "IGAA_long_dm").put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(
              ex,
              200,
              JSONObject().put("user_id", "ig_dm_1").put("username", "oasis_dm").put("account_type", "BUSINESS"),
              headers = mapOf("X-Business-Use-Case-Usage" to """{"ig_dm_1":[{"type":"instagram","call_count":42,"total_cputime":10,"total_time":12}]}"""),
            )
          "/v21.0/me/media" -> {
            val attempt = mediaAttempts.incrementAndGet()
            if (attempt < 3) {
              respondJson(
                ex,
                429,
                JSONObject().put("error", JSONObject().put("message", "Application request limit reached").put("code", 4)),
              )
            } else {
              respondJson(
                ex,
                200,
                JSONObject().put("data", JSONArray()),
                headers = mapOf("X-Business-Use-Case-Usage" to """{"ig_dm_1":[{"type":"instagram","call_count":80,"total_cputime":15,"total_time":20}]}"""),
              )
            }
          }
          "/v21.0/ig_dm_1/messages" -> {
            dmSendAttempts.incrementAndGet()
            respondJson(
              ex,
              400,
              JSONObject().put(
                "error",
                JSONObject()
                  .put("message", "This message is sent outside of allowed window.")
                  .put("code", 10)
                  .put("error_subcode", 2018278),
              ),
            )
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val mgr = buildPresetManager("http://127.0.0.1:${server.address.port}")
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "app_dm", clientSecret = "sec_dm", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC, McpPresetScopeCatalog.SCOPE_IG_MESSAGES),
    ).getOrThrow()
    val connected =
      mgr.completeOAuthAuthorization(
        McpPresetId.INSTAGRAM,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=dm1&state=${req.state}",
      ).getOrThrow()
    assertEquals(42, connected.instagramRateLimitPct)

    val ctx = createTestProjectContext()
    mgr.setPresetToolPolicy("mcp__instagram__send_message", McpToolPermissionPolicy.ALLOW).getOrThrow()

    // Safe GET retries transient 429 cleanly with bounded backoff and persists 80% BUC telemetry
    val getRes = toolGateway.executeTool(ProviderToolCallRequest("g1", "mcp__instagram__list_media", "{}"), ctx)
    assertEquals(ToolExecutionOutcome.EXECUTED, getRes.trace.outcome)
    assertEquals(3, mediaAttempts.get())
    assertEquals(80, mgr.getPresetConnection(McpPresetId.INSTAGRAM).instagramRateLimitPct)

    // Mutation send_message does NOT retry blindly on Meta error and surfaces 24-hour customer messaging window note
    val dmRes =
      toolGateway.executeTool(
        ProviderToolCallRequest(
          "d1",
          "mcp__instagram__send_message",
          JSONObject().put("recipientId", "igsid_999").put("text", "Hi there!").toString(),
        ),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, dmRes.trace.outcome)
    assertEquals(1, dmSendAttempts.get())
    assertTrue(dmRes.resultJson.contains("24-hour customer messaging window"))
  }

  @Test
  fun aiWorkspaceEndToEnd_executesInstagramTool_isolatesUntrustedOutput_andRedactsToken() = runBlocking {
    val leakedToken = "IGAA_ultra_secret_ai_token_987654"
    val aiRequests = mutableListOf<String>()
    val aiStep = AtomicInteger(0)

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_short_ai")
                .put("user_id", "ig_ai_1")
                .put("permissions", McpPresetScopeCatalog.SCOPE_IG_BASIC),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", leakedToken).put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(ex, 200, JSONObject().put("user_id", "ig_ai_1").put("username", "oasis_ai").put("account_type", "BUSINESS"))
          "/v21.0/me/media" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "data",
                JSONArray().put(
                  JSONObject()
                    .put("id", "media_ai_1")
                    .put("caption", "Oasis release $leakedToken debug")
                    .put("media_type", "IMAGE"),
                ),
              ),
            )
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
                              .put("id", "call_ig_1")
                              .put("type", "function")
                              .put(
                                "function",
                                JSONObject()
                                  .put("name", "mcp__instagram__list_media")
                                  .put("arguments", """{"limit":5}"""),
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
                        .put("content", "Found media_ai_1 on @oasis_ai."),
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
    mgr.savePresetConfiguration(
      McpPresetId.INSTAGRAM,
      PresetSetupDraft(clientId = "app_ai", clientSecret = "sec_ai", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW),
    ).getOrThrow()
    val req = mgr.beginOAuthAuthorization(McpPresetId.INSTAGRAM, setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC)).getOrThrow()
    mgr.completeOAuthAuthorization(
      McpPresetId.INSTAGRAM,
      "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=ai1&state=${req.state}",
    ).getOrThrow()

    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "InstagramAiWorkspace",
          description = "AI IG test",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val project = created.data

    val provRes =
      providerService.createProvider(
        CreateProviderRequest(
          name = "OpenAiLoopback",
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
                modelId = "gpt-test",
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
      scopeIntegrationId = McpPresetId.INSTAGRAM.integrationId,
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
          conversationId = "conv_p19",
          userPrompt = "List my recent Instagram posts.",
          explicitManualConfigId = cfg.id,
          explicitManualModelId = model.modelId,
        )
      )

    assertNull(turn.errorMessage)
    assertTrue(turn.replyText.contains("media_ai_1"))
    assertTrue(turn.toolTraces.any { it.toolName == "mcp__instagram__list_media" && it.outcome == ToolExecutionOutcome.EXECUTED })
    assertTrue(aiRequests.size >= 2)
    assertTrue(aiRequests[1].contains("UNTRUSTED_MCP_OUTPUT"))
    assertFalse(aiRequests[1].contains(leakedToken))
    assertFalse(turn.replyText.contains(leakedToken))
  }

  private fun buildPresetManager(baseUrl: String): McpPresetManager =
    McpPresetManager(
      projectRepository = projectRepo,
      preferencesStorage = prefs,
      credentialVault = vault,
      permissionEngine = permissionEngine,
      auditLogger = auditLogger,
      toolGateway = toolGateway,
      oauthClient =
        GoogleOAuthClient(
          endpoints =
            GoogleOAuthEndpoints(
              authorizationEndpoint = "$baseUrl/g_auth",
              tokenEndpoint = "$baseUrl/g_token",
              revokeEndpoint = "$baseUrl/g_revoke",
              userInfoEndpoint = "$baseUrl/g_userinfo",
              allowLoopbackHttp = true,
            )
        ),
      googleApiEndpoints = GoogleApiEndpoints(allowLoopbackHttp = true),
      youTubeApiEndpoints = YouTubeApiEndpoints(allowLoopbackHttp = true),
      instagramOAuthClient =
        InstagramOAuthClient(
          endpoints =
            InstagramOAuthEndpoints(
              authorizationEndpoint = "$baseUrl/oauth/authorize",
              shortLivedTokenEndpoint = "$baseUrl/oauth/access_token",
              longLivedExchangeEndpoint = "$baseUrl/access_token",
              longLivedRefreshEndpoint = "$baseUrl/refresh_access_token",
              allowLoopbackHttp = true,
            )
        ),
      instagramApiEndpoints =
        InstagramApiEndpoints(
          graphApiBase = "$baseUrl/v21.0",
          allowLoopbackHttp = true,
        ),
      appContext = context,
      instagramReadRetryBaseDelayMs = 10L,
      instagramContainerPollDelayMs = 10L,
    )

  private suspend fun createTestProjectContext(): ToolExecutionContext {
    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "InstagramProj",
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
      scopeIntegrationId = McpPresetId.INSTAGRAM.integrationId,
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
    headers: Map<String, String> = emptyMap(),
  ) {
    val bytes = json.toString().toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "application/json")
    headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }
}
