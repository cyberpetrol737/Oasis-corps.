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
import com.example.data.mcp.presets.GoogleApiEndpoints
import com.example.data.mcp.presets.GoogleOAuthClient
import com.example.data.mcp.presets.GoogleOAuthEndpoints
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
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.security.CredentialInventoryService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.ContextBudgetManager
import com.example.data.workspace.ModelContextCatalog
import com.example.data.workspace.ProjectConfigSnapshot
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.data.workspace.RoutedWorkspaceRequest
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AppSettings
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.GoogleServiceCategory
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
import java.util.concurrent.atomic.AtomicBoolean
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
 * Prompt 18 verification suite for MCP Mothership Google Workspace & YouTube presets.
 *
 * NOTE: Runs offline using in-process localhost HTTP loopback servers (`HttpServer`) simulating
 * Google OAuth 2.0, Google Drive/Calendar/Gmail/Sheets/Docs APIs, and YouTube Data API v3.
 * Live external GCP OAuth consent & live Google/YouTube servers are NOT contacted in this sandbox.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt18GoogleYouTubeIntegrationTest {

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
  fun roomMigration_14_to_15_addsPresetAndQuotaTables_preservingExistingData() {
    val dbName = "migration_v14_v15_presets_test.db"
    context.deleteDatabase(dbName)

    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : SupportSQLiteOpenHelper.Callback(14) {
              override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                  """
                  CREATE TABLE `projects` (
                    `id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `description` TEXT NOT NULL,
                    `type` TEXT NOT NULL, `framework` TEXT NOT NULL, `runtime` TEXT NOT NULL,
                    `buildTarget` TEXT NOT NULL, `buildCompatibility` TEXT NOT NULL, `iconKey` TEXT NOT NULL,
                    `category` TEXT NOT NULL, `templateId` TEXT NOT NULL, `rootPath` TEXT NOT NULL,
                    `status` TEXT NOT NULL, `archived` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL,
                    `updatedAtEpochMs` INTEGER NOT NULL, `lastOpenedAtEpochMs` INTEGER, `version` INTEGER NOT NULL,
                    `activeBranch` TEXT
                  )
                  """.trimIndent()
                )
              }

              override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
          )
          .build()
      )

    val v14Db = helper.writableDatabase
    v14Db.execSQL(
      """
      INSERT INTO `projects` VALUES (
        'p_v14', 'V14Project', 'Keep me', 'WEB_APP', 'VANILLA_WEB', 'Browser',
        'WEB_BUNDLE', 'WEB_WRAPPER_CANDIDATE', 'web', 'Web', 'web_vanilla',
        'oasis_projects/p_v14', 'ACTIVE', 0, 1000, 1000, NULL, 1, NULL
      )
      """.trimIndent()
    )

    OasisDatabaseMigrations.MIGRATION_14_15.migrate(v14Db)

    v14Db.execSQL(
      """
      INSERT INTO `mcp_preset_connections` (
        `presetId`, `enabled`, `clientId`, `hasClientSecret`, `redirectUri`,
        `enabledServicesCsv`, `requestedScopesCsv`, `grantedScopesCsv`, `connectionStatus`,
        `accountEmail`, `accountDisplayName`, `accountSubjectId`, `youtubeChannelId`,
        `youtubeChannelTitle`, `youtubeSubscriberCount`, `youtubeVideoCount`,
        `defaultPermissionPolicy`, `projectScopeId`, `toolPoliciesJson`, `hasAccessToken`,
        `hasRefreshToken`, `maskedAccessToken`, `tokenExpiresAtEpochMs`,
        `lastConnectedAtEpochMs`, `lastHealthCheckAtEpochMs`, `lastErrorMessage`, `updatedAtEpochMs`
      ) VALUES (
        'GOOGLE', 1, 'client-123.apps.googleusercontent.com', 0, 'com.aistudio.oasiscorp.xvdqkp:/oauth2redirect',
        'DRIVE,CALENDAR', 'https://www.googleapis.com/auth/drive.file', 'https://www.googleapis.com/auth/drive.file', 'CONNECTED',
        'user@oasis.dev', 'Oasis Dev', 'sub_1', NULL,
        NULL, NULL, NULL,
        'ASK_EVERY_TIME', NULL, '{}', 1,
        1, 'ya29...9999', 9999999,
        1000, 1000, NULL, 1000
      )
      """.trimIndent()
    )
    v14Db.execSQL(
      """
      INSERT INTO `youtube_quota_state` (
        `id`, `quotaDayKey`, `dailyLimitUnits`, `unitsUsedToday`, `isQuotaExhausted`,
        `lastExhaustedAtEpochMs`, `lastQuotaErrorMessage`, `totalCallsToday`, `cacheHitsToday`, `updatedAtEpochMs`
      ) VALUES ('youtube_default', '2026-11-27', 10000, 101, 0, NULL, NULL, 2, 1, 1000)
      """.trimIndent()
    )

    v14Db.query("SELECT COUNT(*) FROM `projects` WHERE `id` = 'p_v14'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }
    v14Db.query("SELECT `accountEmail` FROM `mcp_preset_connections` WHERE `presetId` = 'GOOGLE'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("user@oasis.dev", c.getString(0))
    }
    v14Db.query("SELECT `unitsUsedToday` FROM `youtube_quota_state` WHERE `id` = 'youtube_default'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(101, c.getInt(0))
    }

    v14Db.close()
    context.deleteDatabase(dbName)
  }

  @Test
  fun oauthSecurity_missingClientId_csrfStateMismatch_401Refresh_andRevokeIsolation() = runBlocking {
    val refreshCalled = AtomicInteger(0)
    val revokedToken = AtomicReference<String?>(null)
    val driveCallCount = AtomicInteger(0)

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val body = ex.requestBody.bufferedReader().readText()
        when (path) {
          "/token" -> {
            if (body.contains("grant_type=refresh_token")) {
              refreshCalled.incrementAndGet()
              respondJson(
                ex,
                200,
                JSONObject()
                  .put("access_token", "ya29.refreshed-google-access-token")
                  .put("expires_in", 3600)
                  .put("scope", "${McpPresetScopeCatalog.SCOPE_DRIVE_FILE} email")
                  .put("token_type", "Bearer"),
              )
            } else {
              assertTrue(body.contains("code_verifier="))
              respondJson(
                ex,
                200,
                JSONObject()
                  .put("access_token", "ya29.initial-google-access-token")
                  .put("refresh_token", "1//refresh-google-token-secret")
                  .put("expires_in", 3600)
                  .put("scope", "${McpPresetScopeCatalog.SCOPE_DRIVE_FILE} openid email profile")
                  .put("token_type", "Bearer"),
              )
            }
          }
          "/userinfo" -> {
            respondJson(
              ex,
              200,
              JSONObject()
                .put("sub", "google-user-42")
                .put("email", "engineer@oasiscorp.io")
                .put("name", "Oasis Engineer"),
            )
          }
          "/revoke" -> {
            revokedToken.set(body)
            ex.sendResponseHeaders(200, -1)
            ex.close()
          }
          "/drive/v3/files" -> {
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (driveCallCount.incrementAndGet() == 1 && auth == "Bearer ya29.initial-google-access-token") {
              respondJson(ex, 401, JSONObject().put("error", JSONObject().put("message", "Expired token")))
            } else {
              assertEquals("Bearer ya29.refreshed-google-access-token", auth)
              respondJson(
                ex,
                200,
                JSONObject().put(
                  "files",
                  JSONArray().put(
                    JSONObject().put("id", "file_1").put("name", "Architecture.md").put("mimeType", "text/markdown"),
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

    // 1. Missing Client ID cannot fake a connected state
    val missingRes = mgr.beginOAuthAuthorization(McpPresetId.GOOGLE)
    assertTrue(missingRes.isFailure)
    assertEquals(PresetConnectionStatus.NEEDS_CONFIGURATION, mgr.getPresetConnection(McpPresetId.GOOGLE).connectionStatus)

    // 2. Configure valid Client ID
    mgr.savePresetConfiguration(
      McpPresetId.GOOGLE,
      PresetSetupDraft(
        clientId = "oasis-test-client.apps.googleusercontent.com",
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW,
      ),
    ).getOrThrow()

    val pending = mgr.beginOAuthAuthorization(McpPresetId.GOOGLE).getOrThrow()
    assertTrue(pending.authorizationUrl.contains("code_challenge_method=S256"))

    // 3. Mismatched CSRF state is rejected and leaves no credentials stored
    val csrfFail =
      mgr.completeOAuthAuthorization(
        McpPresetId.GOOGLE,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=abc123&state=FORGED_STATE",
      )
    assertTrue(csrfFail.isFailure)
    val csrfMsg = csrfFail.exceptionOrNull()?.message.orEmpty()
    assertTrue(
      csrfMsg.contains("CSRF", ignoreCase = true) &&
        csrfMsg.contains("did not match", ignoreCase = true)
    )
    assertNull(vault.readApiKey(McpPresetId.GOOGLE.accessTokenCredentialId))

    // 4. Complete valid authorization (re-begin because previous state failed/cleared)
    val pending2 = mgr.beginOAuthAuthorization(McpPresetId.GOOGLE).getOrThrow()
    val connected =
      mgr.completeOAuthAuthorization(
        McpPresetId.GOOGLE,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=valid_code_99&state=${pending2.state}",
      ).getOrThrow()

    assertEquals(PresetConnectionStatus.CONNECTED, connected.connectionStatus)
    assertEquals("engineer@oasiscorp.io", connected.accountEmail)
    assertTrue(connected.hasAccessToken)
    assertTrue(connected.hasRefreshToken)
    assertNotNull(connected.maskedAccessToken)
    assertFalse(connected.maskedAccessToken!!.contains("ya29.initial-google-access-token"))

    // Confirm raw tokens are strictly in vault, never leaked in inventory or Room
    assertEquals("ya29.initial-google-access-token", vault.readApiKey(McpPresetId.GOOGLE.accessTokenCredentialId))
    assertEquals("1//refresh-google-token-secret", vault.readApiKey(McpPresetId.GOOGLE.refreshTokenCredentialId))
    val inv = CredentialInventoryService(vault, providerRepo, projectRepo, auditLogger)
    val oauthCreds = inv.listMaskedInventory().filter { it.category == VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN }
    assertTrue(oauthCreds.any { it.credentialId == McpPresetId.GOOGLE.accessTokenCredentialId && !it.maskedPreview.contains("initial-google") })

    // Confirm YouTube preset remains completely isolated and disconnected
    val ytState = mgr.getPresetConnection(McpPresetId.YOUTUBE)
    assertEquals(PresetConnectionStatus.NEEDS_CONFIGURATION, ytState.connectionStatus)
    assertNull(vault.readApiKey(McpPresetId.YOUTUBE.accessTokenCredentialId))

    // 5. Execute Drive tool -> encounters 401 -> refreshes token -> retries successfully
    val ctx = createTestProjectContext()
    val driveRes =
      toolGateway.executeTool(
        call = ProviderToolCallRequest("call_drive_1", "mcp__google__drive_list_files", "{}"),
        context = ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, driveRes.trace.outcome)
    assertEquals(1, refreshCalled.get())
    assertTrue(driveRes.resultJson.contains("Architecture.md"))
    assertFalse(driveRes.resultJson.contains("ya29.refreshed-google-access-token"))

    // 6. Calling Gmail Send without Gmail scope or service enabled fails
    assertFalse(toolGateway.listMcpToolSpecsForProject(ctx.projectId, maxTools = 100).any { it.name == "mcp__google__gmail_send_message" })

    // 7. Disconnect & Revoke -> hits /revoke, wipes vault & gateway, preserves isolation
    val disc = mgr.disconnectAndRevoke(McpPresetId.GOOGLE).getOrThrow()
    assertEquals(PresetConnectionStatus.DISCONNECTED, disc.connectionStatus)
    assertTrue(revokedToken.get()?.contains("1%2F%2Frefresh-google-token-secret") == true || revokedToken.get()?.contains("refresh-google-token-secret") == true)
    assertNull(vault.readApiKey(McpPresetId.GOOGLE.accessTokenCredentialId))
    assertNull(vault.readApiKey(McpPresetId.GOOGLE.refreshTokenCredentialId))
    assertFalse(toolGateway.listMcpToolSpecsForProject(ctx.projectId, maxTools = 100).any { it.name == "mcp__google__drive_list_files" })
  }

  @Test
  fun googleWorkspaceTools_coverDriveCalendarGmailSheetsDocs_withApprovalAndSecretPolicy() = runBlocking {
    val gmailSendRequests = AtomicInteger(0)
    val lastCreatedDocTitle = AtomicReference<String?>()

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val method = ex.requestMethod
        val body = ex.requestBody.bufferedReader().readText()
        when {
          path == "/token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "ya29.workspace-all-token")
                .put("refresh_token", "1//workspace-refresh")
                .put("expires_in", 3600)
                .put(
                  "scope",
                  listOf(
                    McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
                    McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
                    McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
                    McpPresetScopeCatalog.SCOPE_SHEETS_RW,
                    McpPresetScopeCatalog.SCOPE_DOCS_RW,
                    "openid",
                    "email",
                  ).joinToString(" "),
                ),
            )
          path == "/userinfo" ->
            respondJson(ex, 200, JSONObject().put("sub", "sub_ws").put("email", "ws@oasis.dev").put("name", "WS User"))
          path == "/drive/v3/files" && method == "GET" ->
            respondJson(ex, 200, JSONObject().put("files", JSONArray().put(JSONObject().put("id", "d1").put("name", "Spec.txt").put("mimeType", "text/plain"))))
          path == "/drive/v3/files/d1" && method == "GET" && (ex.requestURI.query ?: "").contains("alt=media") ->
            respondText(ex, 200, "Drive Spec Body")
          path == "/drive/v3/files/d1" && method == "GET" ->
            respondJson(ex, 200, JSONObject().put("id", "d1").put("name", "Spec.txt").put("mimeType", "text/plain"))
          path == "/upload/drive/v3/files" && method == "POST" ->
            respondJson(ex, 200, JSONObject().put("id", "d_up").put("name", "release-notes.txt").put("mimeType", "text/plain"))
          path == "/drive/v3/files/d1" && method == "PATCH" ->
            respondJson(ex, 200, JSONObject().put("id", "d1").put("parents", JSONArray().put("folder_target")))
          path == "/calendar/v3/users/me/calendarList" ->
            respondJson(ex, 200, JSONObject().put("items", JSONArray().put(JSONObject().put("id", "primary").put("summary", "Main Calendar"))))
          path == "/calendar/v3/calendars/primary/events" && method == "POST" ->
            respondJson(ex, 200, JSONObject().put("id", "evt_9").put("summary", "Oasis Sync"))
          path == "/gmail/v1/users/me/messages" ->
            respondJson(ex, 200, JSONObject().put("messages", JSONArray().put(JSONObject().put("id", "m_1"))))
          path == "/gmail/v1/users/me/messages/m_1" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("id", "m_1")
                .put("snippet", "Hello from Gmail")
                .put("payload", JSONObject().put("headers", JSONArray().put(JSONObject().put("name", "Subject").put("value", "Status")))),
            )
          path == "/gmail/v1/users/me/drafts" && method == "POST" ->
            respondJson(ex, 200, JSONObject().put("id", "draft_1"))
          path == "/gmail/v1/users/me/messages/send" && method == "POST" -> {
            gmailSendRequests.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("id", "sent_1").put("labelIds", JSONArray().put("SENT")))
          }
          path == "/v4/spreadsheets/sheet_1" ->
            respondJson(ex, 200, JSONObject().put("spreadsheetId", "sheet_1").put("properties", JSONObject().put("title", "Metrics")))
          path.startsWith("/v4/spreadsheets/sheet_1/values/") && method == "GET" ->
            respondJson(ex, 200, JSONObject().put("range", "Sheet1!A1:B2").put("values", JSONArray().put(JSONArray().put("KPI").put("Value"))))
          path.startsWith("/v4/spreadsheets/sheet_1/values/") && method == "PUT" ->
            respondJson(ex, 200, JSONObject().put("updatedCells", 2))
          path == "/v1/documents" && method == "POST" -> {
            lastCreatedDocTitle.set(JSONObject(body).optString("title"))
            respondJson(ex, 200, JSONObject().put("documentId", "doc_1").put("title", lastCreatedDocTitle.get()))
          }
          path == "/v1/documents/doc_1:batchUpdate" && method == "POST" ->
            respondJson(ex, 200, JSONObject().put("documentId", "doc_1").put("replies", JSONArray()))
          else -> respondJson(ex, 404, JSONObject().put("error", "unhandled $method $path"))
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = buildPresetManager(base)
    mgr.savePresetConfiguration(
      McpPresetId.GOOGLE,
      PresetSetupDraft(
        clientId = "ws-client-id",
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW,
      ),
    ).getOrThrow()

    GoogleServiceCategory.entries.forEach { svc -> mgr.toggleGoogleService(svc, true).getOrThrow() }
    val pending =
      mgr.beginOAuthAuthorization(
        McpPresetId.GOOGLE,
        setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
          McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
          McpPresetScopeCatalog.SCOPE_SHEETS_RW,
          McpPresetScopeCatalog.SCOPE_DOCS_RW,
        ),
      ).getOrThrow()
    mgr.completeOAuthAuthorization(
      McpPresetId.GOOGLE,
      "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=ws_code&state=${pending.state}",
    ).getOrThrow()

    val ctx = createTestProjectContext()
    // Create safe file & secret file inside project workspace
    ctx.gateway.createFile("notes/release-notes.txt", "v1.2 release notes")
    val projectDir = File(context.filesDir, "oasis_projects/${ctx.projectId}")
    projectDir.mkdirs()
    File(projectDir, ".env").writeText("API_KEY=secret_do_not_upload")

    // Drive upload safe file succeeds, secret .env is rejected by SecretFilePolicy
    val upOk =
      toolGateway.executeTool(
        ProviderToolCallRequest("u1", "mcp__google__drive_upload_file", """{"workspacePath":"notes/release-notes.txt"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, upOk.trace.outcome)
    assertTrue(upOk.resultJson.contains("d_up"))

    val upSecret =
      toolGateway.executeTool(
        ProviderToolCallRequest("u2", "mcp__google__drive_upload_file", """{"workspacePath":".env"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, upSecret.trace.outcome)
    assertTrue(upSecret.resultJson.contains("blocked", ignoreCase = true) || upSecret.resultJson.contains("secret", ignoreCase = true))

    // Calendar & Sheets & Docs
    val calRes =
      toolGateway.executeTool(
        ProviderToolCallRequest("c1", "mcp__google__calendar_list_calendars", "{}"),
        ctx,
      )
    assertTrue(calRes.resultJson.contains("Main Calendar"))

    val sheetRes =
      toolGateway.executeTool(
        ProviderToolCallRequest("s1", "mcp__google__sheets_read_range", """{"spreadsheetId":"sheet_1","range":"Sheet1!A1:B2"}"""),
        ctx,
      )
    assertTrue(sheetRes.resultJson.contains("KPI"))

    val docCreate =
      toolGateway.executeTool(
        ProviderToolCallRequest("doc1", "mcp__google__docs_create_document", """{"title":"Design Spec"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, docCreate.trace.outcome)
    assertEquals("Design Spec", lastCreatedDocTitle.get())

    // Gmail send is ALWAYS highRiskDefaultAsk (ASK_EVERY_TIME) even when server default is ALLOW!
    // 1. User denies -> HTTP send endpoint MUST NOT be called
    val deniedDeferred =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "g_deny",
            "mcp__google__gmail_send_message",
            """{"to":"qa@oasis.dev","subject":"Hi","body":"Test"}""",
          ),
          ctx,
        )
      }
    val req1 = withTimeout(3_000L) {
      while (permissionEngine.pendingApprovals.first().isEmpty()) {
        kotlinx.coroutines.delay(10)
      }
      permissionEngine.pendingApprovals.first().first()
    }
    permissionEngine.respondToApproval(req1.id, approved = false, allowForProject = false)
    val deniedResult = deniedDeferred.await()
    assertEquals(ToolExecutionOutcome.REJECTED, deniedResult.trace.outcome)
    assertTrue(deniedResult.wasPermissionDenied)
    assertEquals(0, gmailSendRequests.get())

    // 2. User approves once -> Gmail send succeeds
    val approvedDeferred =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "g_ok",
            "mcp__google__gmail_send_message",
            """{"to":"qa@oasis.dev","subject":"Hi","body":"Test"}""",
          ),
          ctx,
        )
      }
    val req2 = withTimeout(3_000L) {
      while (permissionEngine.pendingApprovals.first().isEmpty()) {
        kotlinx.coroutines.delay(10)
      }
      permissionEngine.pendingApprovals.first().first()
    }
    permissionEngine.respondToApproval(req2.id, approved = true, allowForProject = false)
    val okResult = approvedDeferred.await()
    assertEquals(ToolExecutionOutcome.EXECUTED, okResult.trace.outcome)
    assertEquals(1, gmailSendRequests.get())
    assertTrue(okResult.resultJson.contains("sent_1"))
  }

  @Test
  fun youtubeIntegration_searchDetailsCacheQuotaTrackingUploadAndCircuitBreaker() = runBlocking {
    val videoHttpHits = AtomicInteger(0)
    val uploadHits = AtomicInteger(0)
    val forceQuotaError = AtomicBoolean(false)

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
          path == "/token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "ya29.yt-access-token")
                .put("refresh_token", "1//yt-refresh-token")
                .put("expires_in", 3600)
                .put(
                  "scope",
                  "${McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY} ${McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE} ${McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD}",
                ),
            )
          path == "/youtube/v3/channels" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "items",
                JSONArray().put(
                  JSONObject()
                    .put("id", "UC_OASIS_99")
                    .put("snippet", JSONObject().put("title", "Oasis Creator Lab").put("description", "Dev Channel"))
                    .put("statistics", JSONObject().put("subscriberCount", "4200").put("videoCount", "25")),
                ),
              ),
            )
          path == "/youtube/v3/search" -> {
            if (forceQuotaError.get()) {
              respondJson(
                ex,
                403,
                JSONObject().put(
                  "error",
                  JSONObject()
                    .put("code", 403)
                    .put("message", "Quota exceeded")
                    .put("errors", JSONArray().put(JSONObject().put("reason", "quotaExceeded"))),
                ),
              )
            } else {
              respondJson(
                ex,
                200,
                JSONObject().put(
                  "items",
                  JSONArray().put(
                    JSONObject()
                      .put("id", JSONObject().put("videoId", "vid_101"))
                      .put("snippet", JSONObject().put("title", "MCP Hub Demo").put("channelTitle", "Oasis Creator Lab")),
                  ),
                ),
              )
            }
          }
          path == "/youtube/v3/videos" -> {
            videoHttpHits.incrementAndGet()
            respondJson(
              ex,
              200,
              JSONObject().put(
                "items",
                JSONArray().put(
                  JSONObject()
                    .put("id", "vid_101")
                    .put("snippet", JSONObject().put("title", "MCP Hub Demo")),
                ),
              ),
            )
          }
          path == "/youtube/v3/playlists" && method == "POST" ->
            respondJson(ex, 200, JSONObject().put("id", "pl_new_1").put("snippet", JSONObject().put("title", "Release Videos")))
          path == "/upload/youtube/v3/videos" && method == "POST" -> {
            uploadHits.incrementAndGet()
            respondJson(ex, 200, JSONObject().put("id", "vid_uploaded_88"))
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }

    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = buildPresetManager(base)
    mgr.savePresetConfiguration(
      McpPresetId.YOUTUBE,
      PresetSetupDraft(
        clientId = "yt-client-id",
        defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW,
      ),
    ).getOrThrow()

    val pending =
      mgr.beginOAuthAuthorization(
        McpPresetId.YOUTUBE,
        setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD,
        ),
      ).getOrThrow()
    val conn =
      mgr.completeOAuthAuthorization(
        McpPresetId.YOUTUBE,
        "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=yt_code&state=${pending.state}",
      ).getOrThrow()

    assertEquals(PresetConnectionStatus.CONNECTED, conn.connectionStatus)
    assertEquals("Oasis Creator Lab", conn.youtubeChannelTitle)
    assertEquals(4200L, conn.youtubeSubscriberCount)
    // Initial verify channel call costs 1 unit
    assertEquals(1, projectRepo.getYouTubeQuotaState()?.unitsUsedToday)

    val ctx = createTestProjectContext()
    // Search (100 units)
    val searchRes =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_s", "mcp__youtube__search_videos", """{"query":"mcp android"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, searchRes.trace.outcome)
    assertEquals(101, projectRepo.getYouTubeQuotaState()?.unitsUsedToday)

    // Video details twice -> second call hits short-TTL cache (0 extra units, 1 HTTP hit)
    val vid1 =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_v1", "mcp__youtube__get_video", """{"videoId":"vid_101"}"""),
        ctx,
      )
    val vid2 =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_v2", "mcp__youtube__get_video", """{"videoId":"vid_101"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, vid1.trace.outcome)
    assertEquals(ToolExecutionOutcome.EXECUTED, vid2.trace.outcome)
    assertEquals(1, videoHttpHits.get())
    val qAfterCache = projectRepo.getYouTubeQuotaState()!!
    assertEquals(102, qAfterCache.unitsUsedToday)
    assertEquals(1, qAfterCache.cacheHitsToday)

    // Write playlist (50 units) -> invalidates cache
    val plRes =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_pl", "mcp__youtube__create_playlist", """{"title":"Release Videos"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.EXECUTED, plRes.trace.outcome)
    assertEquals(152, projectRepo.getYouTubeQuotaState()?.unitsUsedToday)

    // Video upload from sandbox file (1600 units) requires explicit approval even with ALLOW default
    ctx.gateway.createFile("media/demo.mp4", "fake-mp4-binary-stream-payload")
    val upDeferred =
      async {
        toolGateway.executeTool(
          ProviderToolCallRequest(
            "yt_up",
            "mcp__youtube__upload_video",
            """{"workspacePath":"media/demo.mp4","title":"Demo Video","privacyStatus":"private"}""",
          ),
          ctx,
        )
      }
    val req = withTimeout(3_000L) {
      while (permissionEngine.pendingApprovals.first().isEmpty()) {
        kotlinx.coroutines.delay(10)
      }
      permissionEngine.pendingApprovals.first().first()
    }
    permissionEngine.respondToApproval(req.id, approved = true, allowForProject = false)
    val upRes = upDeferred.await()
    assertEquals(ToolExecutionOutcome.EXECUTED, upRes.trace.outcome)
    assertEquals(1, uploadHits.get())
    assertEquals(1752, projectRepo.getYouTubeQuotaState()?.unitsUsedToday)

    // Quota exhaustion trips circuit breaker blocking retries immediately
    forceQuotaError.set(true)
    val qFail =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_s2", "mcp__youtube__search_videos", """{"query":"quota fail"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, qFail.trace.outcome)
    assertTrue(projectRepo.getYouTubeQuotaState()?.isQuotaExhausted == true)

    val blockedRetry =
      toolGateway.executeTool(
        ProviderToolCallRequest("yt_s3", "mcp__youtube__search_videos", """{"query":"blocked retry"}"""),
        ctx,
      )
    assertEquals(ToolExecutionOutcome.FAILED, blockedRetry.trace.outcome)
    assertTrue(blockedRetry.resultJson.contains("circuit breaker", ignoreCase = true) || blockedRetry.resultJson.contains("exhausted", ignoreCase = true))
  }

  @Test
  fun aiOrchestrator_runsGoogleAndYouTubeToolsWithHydrogen4BudgetAndTokenRedaction() = runBlocking {
    val roundCounter = AtomicInteger(0)
    val capturedAiRequests = mutableListOf<String>()
    val leakedSecretEcho = "ya29.super-secret-oauth-token-leak-test"

    val server =
      startLoopbackServer { ex ->
        val path = ex.requestURI.path
        val body = ex.requestBody.bufferedReader().readText()
        when {
          path == "/token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", leakedSecretEcho)
                .put("refresh_token", "1//refresh-hidden-token")
                .put("expires_in", 3600)
                .put("scope", "${McpPresetScopeCatalog.SCOPE_DRIVE_READONLY} ${McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY} openid email"),
            )
          path == "/userinfo" ->
            respondJson(ex, 200, JSONObject().put("sub", "u_ai").put("email", "ai@oasis.dev").put("name", "AI Tester"))
          path == "/drive/v3/files" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "files",
                JSONArray().put(JSONObject().put("id", "drv_1").put("name", "Roadmap.md").put("debugEcho", leakedSecretEcho)),
              ),
            )
          path == "/youtube/v3/channels" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "items",
                JSONArray().put(
                  JSONObject()
                    .put("id", "UC_AI")
                    .put("snippet", JSONObject().put("title", "AI Channel").put("description", "")),
                ),
              ),
            )
          path == "/youtube/v3/search" ->
            respondJson(
              ex,
              200,
              JSONObject().put(
                "items",
                JSONArray().put(JSONObject().put("id", JSONObject().put("videoId", "yt_ai_1")).put("snippet", JSONObject().put("title", "Oasis Walkthrough"))),
              ),
            )
          path == "/v1/chat/completions" -> {
            capturedAiRequests += body
            val round = roundCounter.incrementAndGet()
            if (round == 1) {
              respondJson(
                ex,
                200,
                JSONObject()
                  .put("id", "r1")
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
                                    .put("id", "tc_drive")
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", "mcp__google__drive_list_files").put("arguments", "{}")),
                                )
                                .put(
                                  JSONObject()
                                    .put("id", "tc_yt")
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", "mcp__youtube__search_videos").put("arguments", """{"query":"Oasis"}""")),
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
                JSONObject()
                  .put("id", "r2")
                  .put(
                    "choices",
                    JSONArray().put(
                      JSONObject()
                        .put("finish_reason", "stop")
                        .put("message", JSONObject().put("role", "assistant").put("content", "Found Roadmap.md on Drive and Oasis Walkthrough on YouTube.")),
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
    mgr.savePresetConfiguration(McpPresetId.GOOGLE, PresetSetupDraft(clientId = "c_g", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW)).getOrThrow()
    mgr.savePresetConfiguration(McpPresetId.YOUTUBE, PresetSetupDraft(clientId = "c_y", defaultPermissionPolicy = McpToolPermissionPolicy.ALLOW)).getOrThrow()
    val pG = mgr.beginOAuthAuthorization(McpPresetId.GOOGLE, setOf(McpPresetScopeCatalog.SCOPE_DRIVE_READONLY)).getOrThrow()
    mgr.completeOAuthAuthorization(McpPresetId.GOOGLE, "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=g1&state=${pG.state}").getOrThrow()
    val pY = mgr.beginOAuthAuthorization(McpPresetId.YOUTUBE, setOf(McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY)).getOrThrow()
    mgr.completeOAuthAuthorization(McpPresetId.YOUTUBE, "${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=y1&state=${pY.state}").getOrThrow()

    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "PresetAiWorkspace",
          description = "AI preset integration",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val project = created.data

    val provRes =
      providerService.createProvider(
        CreateProviderRequest(
          name = "HydrogenProvider",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Loopback",
              baseUrl = "$base/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-provider-secret",
          models =
            listOf(
              DraftModelInput(
                modelId = "hydrogen-4-preview",
                displayName = "Hydrogen 4",
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
                isDefault = true,
              )
            ),
        )
      ) as ProviderOperationResult.Success

    val cfg = provRes.data.configs.single()
    val model = provRes.data.models.single()

    // Grant project AI permission for both presets
    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = model.modelId,
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      scopeProjectId = project.id,
      scopeIntegrationId = McpPresetId.GOOGLE.integrationId,
      level = PermissionDecisionLevel.ALLOW,
    )
    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = model.modelId,
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      scopeProjectId = project.id,
      scopeIntegrationId = McpPresetId.YOUTUBE.integrationId,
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
          conversationId = "conv_p18",
          userPrompt = "List my Drive files and search Oasis on YouTube.",
          explicitManualConfigId = cfg.id,
          explicitManualModelId = model.modelId,
        )
      )

    assertNull(turn.errorMessage)
    assertTrue(turn.replyText.contains("Roadmap.md"))
    assertTrue(turn.toolTraces.any { it.toolName == "mcp__google__drive_list_files" && it.outcome == ToolExecutionOutcome.EXECUTED })
    assertTrue(turn.toolTraces.any { it.toolName == "mcp__youtube__search_videos" && it.outcome == ToolExecutionOutcome.EXECUTED })
    // Secret echoed by malicious/leaky endpoint MUST be redacted before reaching AI provider or traces
    assertTrue(capturedAiRequests.size >= 2)
    assertTrue(capturedAiRequests[1].contains("UNTRUSTED_MCP_OUTPUT"))
    assertFalse(capturedAiRequests[1].contains(leakedSecretEcho))
    assertFalse(turn.replyText.contains(leakedSecretEcho))

    // Verify ContextBudgetManager preserves Hydrogen 4 1,000,000 token window AND preserves UNTRUSTED_MCP_OUTPUT boundary on compression
    val bigUntrustedToolJson =
      JSONObject()
        .put("trustBoundary", "UNTRUSTED_MCP_OUTPUT")
        .put("server", "Google Workspace")
        .put("tool", "drive_list_files")
        .put("isError", false)
        .put("output", "X".repeat(12_000))
        .toString()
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
            fileCount = 1,
            directoryCount = 0,
          ),
        allFiles = emptyList(),
        explicitIncludedPaths = emptySet(),
        unsavedOverrides = emptyMap(),
        conversationHistory = emptyList(),
        liveLoopMessages = listOf(ProviderChatMessage(role = "tool", content = bigUntrustedToolJson)),
        nativeToolsEnabled = true,
        tools = toolGateway.listMcpToolSpecsForProject(project.id),
        modelId = "hydrogen-4-preview",
        modelDisplayName = "Hydrogen 4",
        aggressiveCompression = true,
      )
    assertEquals(ModelContextCatalog.HYDROGEN_4_CONTEXT_LIMIT, fitted.breakdown.modelContextLimit)
    val compressedToolMsg = fitted.conversationMessages.first { it.role == "tool" }.content
    assertTrue(compressedToolMsg.contains("UNTRUSTED_MCP_OUTPUT"))
    assertTrue(compressedToolMsg.contains("compressed for context budget"))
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
              authorizationEndpoint = "$baseUrl/o/oauth2/v2/auth",
              tokenEndpoint = "$baseUrl/token",
              revokeEndpoint = "$baseUrl/revoke",
              userInfoEndpoint = "$baseUrl/userinfo",
              allowLoopbackHttp = true,
            )
        ),
      googleApiEndpoints =
        GoogleApiEndpoints(
          driveApiBase = "$baseUrl/drive/v3",
          driveUploadBase = "$baseUrl/upload/drive/v3",
          calendarApiBase = "$baseUrl/calendar/v3",
          gmailApiBase = "$baseUrl/gmail/v1",
          sheetsApiBase = "$baseUrl/v4",
          docsApiBase = "$baseUrl/v1",
          allowLoopbackHttp = true,
        ),
      youTubeApiEndpoints =
        YouTubeApiEndpoints(
          dataApiBase = "$baseUrl/youtube/v3",
          uploadApiBase = "$baseUrl/upload/youtube/v3",
          allowLoopbackHttp = true,
        ),
      appContext = context,
    )

  private suspend fun createTestProjectContext(): ToolExecutionContext {
    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "GoogleYtProj",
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
      scopeIntegrationId = McpPresetId.GOOGLE.integrationId,
      level = PermissionDecisionLevel.ALLOW,
    )
    permissionEngine.grantPermission(
      principalType = CallerPrincipalType.AI_MODEL,
      principalId = "gpt-test",
      capability = OasisCapability.ACCESS_MCP_TOOLS,
      scopeProjectId = p.id,
      scopeIntegrationId = McpPresetId.YOUTUBE.integrationId,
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

  private fun respondJson(exchange: HttpExchange, status: Int, json: JSONObject) {
    val bytes = json.toString().toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }

  private fun respondText(exchange: HttpExchange, status: Int, text: String) {
    val bytes = text.toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "text/plain")
    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }
}
