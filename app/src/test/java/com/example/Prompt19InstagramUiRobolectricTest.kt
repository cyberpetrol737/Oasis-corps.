package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.local.OasisDatabase
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.McpProtocolClient
import com.example.data.mcp.presets.GoogleApiEndpoints
import com.example.data.mcp.presets.GoogleOAuthClient
import com.example.data.mcp.presets.GoogleOAuthEndpoints
import com.example.data.mcp.presets.InstagramApiEndpoints
import com.example.data.mcp.presets.InstagramOAuthClient
import com.example.data.mcp.presets.InstagramOAuthEndpoints
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.YouTubeApiEndpoints
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.security.CredentialInventoryService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.SecurityAuditEventType
import com.example.ui.components.mcp.McpPresetsSection
import com.example.ui.components.security.PendingSecurityApprovalCard
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.AppShellViewModelFactory
import com.example.ui.state.McpMothershipUiState
import com.example.ui.state.McpViewModel
import com.example.ui.state.McpViewModelFactory
import com.example.ui.state.OasisFeatureViewModelFactory
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectWorkspaceViewModelFactory
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI tests for Prompt 19 (Instagram Preset & Overview/Account/Tools/Activity UI).
 * Uses local loopback HTTP servers (not live Meta/Instagram servers).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class Prompt19InstagramUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null
  private val servers = mutableListOf<HttpServer>()

  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
    openDb?.close()
    openDb = null
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
  }

  @Test
  fun instagramPreset_setupAppSecret_scopesReview_connects_andRendersInspectorTabs() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db

    val storage = FakePreferencesStorage()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    val fileService = ProjectFileService(context, db.projectDao())
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    val projectService = ProjectService(projectRepo, fileService, permissionEngine = permissionEngine, auditLogger = auditLogger, toolGateway = toolGateway)
    val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    val inventoryService = CredentialInventoryService(vault, providerRepo, projectRepo, auditLogger)
    val gitService = GitRepositoryService(projectRepo, fileService, auditLogger = auditLogger)
    val gitHubAuth = GitHubAuthService(projectRepo, vault, auditLogger = auditLogger)
    val gitSync = GitRemoteSyncService(projectRepo, fileService, gitService, gitHubAuth)
    val previewMgr = ProjectPreviewManager(projectService)
    val buildMgr = AndroidBuildManager(context, projectService, vault)

    val server =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/oauth/access_token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "IGAA_ui_short")
                .put("user_id", "ig_ui_99")
                .put("permissions", "${McpPresetScopeCatalog.SCOPE_IG_BASIC},${McpPresetScopeCatalog.SCOPE_IG_MESSAGES}"),
            )
          "/access_token" ->
            respondJson(ex, 200, JSONObject().put("access_token", "IGAA_ui_long").put("expires_in", 5_184_000L))
          "/v21.0/me" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("user_id", "ig_ui_99")
                .put("username", "oasis_ui_creator")
                .put("name", "Oasis Creator")
                .put("account_type", "MEDIA_CREATOR")
                .put("followers_count", 15400L)
                .put("media_count", 64L),
            )
          "/v21.0/ig_ui_99/content_publishing_limit" ->
            respondJson(
              ex,
              200,
              JSONObject().put("data", JSONArray().put(JSONObject().put("quota_usage", 2).put("config", JSONObject().put("quota_total", 50)))),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }
    val base = "http://127.0.0.1:${server.address.port}"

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
        oauthClient = GoogleOAuthClient(endpoints = GoogleOAuthEndpoints(allowLoopbackHttp = true)),
        googleApiEndpoints = GoogleApiEndpoints(allowLoopbackHttp = true),
        youTubeApiEndpoints = YouTubeApiEndpoints(allowLoopbackHttp = true),
        instagramOAuthClient =
          InstagramOAuthClient(
            endpoints =
              InstagramOAuthEndpoints(
                authorizationEndpoint = "$base/oauth/authorize",
                shortLivedTokenEndpoint = "$base/oauth/access_token",
                longLivedExchangeEndpoint = "$base/access_token",
                longLivedRefreshEndpoint = "$base/refresh_access_token",
                allowLoopbackHttp = true,
              )
          ),
        instagramApiEndpoints = InstagramApiEndpoints(graphApiBase = "$base/v21.0", allowLoopbackHttp = true),
        appContext = context,
      )

    val shellFactory = AppShellViewModelFactory(storage, projectRepo, providerRepo)
    val featureFactory =
      OasisFeatureViewModelFactory(
        preferencesStorage = storage,
        projectService = projectService,
        providerService = providerService,
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        credentialInventoryService = inventoryService,
        gitHubAuthService = gitHubAuth,
        gitRemoteSyncService = gitSync,
      )
    val workspaceFactory =
      ProjectWorkspaceViewModelFactory(
        projectService = projectService,
        providerService = providerService,
        previewManager = previewMgr,
        buildManager = buildMgr,
        credentialVault = vault,
        gitService = gitService,
        gitHubAuthService = gitHubAuth,
        gitRemoteSyncService = gitSync,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
        mcpMothershipManager = mcpManager,
        mcpPresetManager = presetManager,
      )
    val mcpFactory = McpViewModelFactory(mcpManager, projectRepo, auditLogger, presetManager)

    val shellVm = shellFactory.create(AppShellViewModel::class.java)
    val projectsVm = featureFactory.create(ProjectsViewModel::class.java)
    val workspaceVm = workspaceFactory.create(ProjectWorkspaceViewModel::class.java)
    val providersVm = featureFactory.create(ProvidersViewModel::class.java)
    val settingsVm = featureFactory.create(SettingsViewModel::class.java)
    val mcpVm = mcpFactory.create(McpViewModel::class.java)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        OasisAppShell(
          appShellViewModel = shellVm,
          projectsViewModel = projectsVm,
          projectWorkspaceViewModel = workspaceVm,
          providersViewModel = providersVm,
          settingsViewModel = settingsVm,
          mcpViewModel = mcpVm,
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("screen_dashboard").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("screen_dashboard").performScrollToNode(hasTestTag("quick_access_mcp"))
    composeTestRule.onNodeWithTag("quick_access_mcp").performClick()
    composeTestRule.waitForIdle()

    // Navigate to Presets tab and scroll to Instagram card
    composeTestRule.onNodeWithTag("mcp_tab_presets").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_needs_setup_banner_INSTAGRAM").performScrollTo().assertIsDisplayed()

    // Open Setup dialog, enter Meta App ID & Meta App Secret, and save
    composeTestRule.onNodeWithTag("mcp_preset_setup_button_INSTAGRAM").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_setup_dialog_INSTAGRAM").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_preset_client_id_input_INSTAGRAM").performScrollTo().performTextInput("9876543210")
    composeTestRule.onNodeWithTag("mcp_preset_client_secret_input_INSTAGRAM").performScrollTo().performTextInput("ig_secret_abc")
    composeTestRule.onNodeWithTag("mcp_preset_setup_save_INSTAGRAM").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("mcp_preset_needs_setup_banner_INSTAGRAM").fetchSemanticsNodes().isEmpty()
    }

    // Open Scopes dialog & verify Restricted notice when selecting Messaging scope
    composeTestRule.onNodeWithTag("mcp_preset_scopes_button_INSTAGRAM").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("mcp_scope_option_${McpPresetScopeCatalog.SCOPE_IG_MESSAGES}")
      .performScrollTo()
      .performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_scope_restricted_warning_INSTAGRAM").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_scopes_save_only_INSTAGRAM").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    // Begin OAuth and complete with matching state redirect
    composeTestRule.onNodeWithTag("mcp_preset_authorize_button_INSTAGRAM").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      presetManager.pendingOAuthRequests.value.containsKey(McpPresetId.INSTAGRAM)
    }
    val pendingReq = presetManager.pendingOAuthRequests.value.getValue(McpPresetId.INSTAGRAM)
    composeTestRule
      .onNodeWithTag("mcp_preset_callback_input_INSTAGRAM")
      .performScrollTo()
      .performTextInput("${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=ig_ui_code&state=${pendingReq.state}")
    composeTestRule
      .onNodeWithTag("mcp_preset_complete_oauth_button_INSTAGRAM")
      .performScrollTo()
      .performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      runBlocking {
        presetManager.getPresetConnection(McpPresetId.INSTAGRAM).connectionStatus == PresetConnectionStatus.CONNECTED
      }
    }

    // Verify Overview, Account, Tools, Activity sub-tabs on Instagram Inspector
    composeTestRule.onNodeWithTag("instagram_overview_panel").performScrollTo().assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("@oasis_ui_creator", substring = true).fetchSemanticsNodes().isNotEmpty())

    composeTestRule.onNodeWithTag("instagram_subtab_account").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("instagram_account_panel").performScrollTo().assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("15400", substring = true).fetchSemanticsNodes().isNotEmpty())

    composeTestRule.onNodeWithTag("instagram_subtab_activity").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("instagram_activity_panel").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("instagram_activity_filter_failures").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("instagram_subtab_tools").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("instagram_tools_panel").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("instagram_tool_item_mcp__instagram__publish_post").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun personalAccountWarning_approvalCard_andThemes_renderCleanly() {
    val personalPreset =
      McpPresetConnectionState(
        presetId = McpPresetId.INSTAGRAM,
        enabled = true,
        clientId = "app_1",
        hasClientSecret = true,
        connectionStatus = PresetConnectionStatus.ERROR,
        instagramAccountId = "ig_p_1",
        instagramUsername = "oasis_personal",
        instagramAccountType = "PERSONAL",
        grantedScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC),
        hasAccessToken = true,
      )
    val igEvent =
      SecurityAuditEvent(
        id = "ev_ig_1",
        timestampEpochMs = System.currentTimeMillis(),
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.BLOCKED,
        principalType = CallerPrincipalType.USER_WORKSPACE,
        principalId = "user",
        principalDisplayName = "Workspace User",
        projectId = null,
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        integrationId = McpPresetId.INSTAGRAM.integrationId,
        toolName = "mcp__instagram__publish_post",
        summary = "Rejected Personal Instagram account @oasis_personal",
      )
    val approvalReq =
      PendingApprovalRequest(
        id = "apr_ig_1",
        projectId = "p1",
        principal = CallerPrincipal.aiModel("prov", "cfg", "gpt-5", "GPT-5"),
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        toolName = "mcp__instagram__publish_post",
        actionTitle = "Instagram · Publish Post / Reel",
        argumentsSummary = "mediaType=IMAGE, caption=Launch day!",
        isSensitive = true,
        createdAtEpochMs = System.currentTimeMillis(),
        integrationId = McpPresetId.INSTAGRAM.integrationId,
        integrationName = "Instagram (@oasis_brand)",
        affectedTarget = "@oasis_brand",
        mayModifyExternalData = true,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          PendingSecurityApprovalCard(
            request = approvalReq,
            onApproveOnce = {},
            onAllowForProject = {},
            onDeny = {},
          )
          McpPresetsSection(
            uiState =
              McpMothershipUiState(
                presets = listOf(personalPreset),
                activityLogs = listOf(igEvent),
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
          )
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_pending_approval_card_apr_ig_1").assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("Instagram (@oasis_brand)", substring = true).fetchSemanticsNodes().isNotEmpty())
    assertTrue(composeTestRule.onAllNodesWithText("May Modify External Data", substring = true).fetchSemanticsNodes().isNotEmpty())
    composeTestRule.onNodeWithTag("instagram_overview_warnings").performScrollTo().assertIsDisplayed()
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
}
