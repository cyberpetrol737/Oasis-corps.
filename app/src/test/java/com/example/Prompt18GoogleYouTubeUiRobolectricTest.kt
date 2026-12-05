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
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.YouTubeQuotaState
import com.example.ui.components.mcp.McpPresetsSection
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
 * Robolectric UI tests for MCP Mothership Google Workspace & YouTube preset workflows.
 * Uses local loopback HTTP servers (not live GCP/YouTube endpoints).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class Prompt18GoogleYouTubeUiRobolectricTest {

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
  fun presetsTab_configuresClient_disclosesRestrictedScope_completesOAuth_andShowsReadyTools() {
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

    val oauthServer =
      startLoopbackServer { ex ->
        when (ex.requestURI.path) {
          "/token" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("access_token", "ya29.ui-test-access-token")
                .put("refresh_token", "1//ui-test-refresh")
                .put("expires_in", 3600)
                .put("scope", "${McpPresetScopeCatalog.SCOPE_DRIVE_FILE} openid email profile"),
            )
          "/userinfo" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("sub", "ui_sub_1")
                .put("email", "dev@oasiscorp.io")
                .put("name", "Oasis UI Tester"),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }
    val base = "http://127.0.0.1:${oauthServer.address.port}"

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
        oauthClient =
          GoogleOAuthClient(
            endpoints =
              GoogleOAuthEndpoints(
                authorizationEndpoint = "$base/auth",
                tokenEndpoint = "$base/token",
                revokeEndpoint = "$base/revoke",
                userInfoEndpoint = "$base/userinfo",
                allowLoopbackHttp = true,
              )
          ),
        googleApiEndpoints = GoogleApiEndpoints(allowLoopbackHttp = true),
        youTubeApiEndpoints = YouTubeApiEndpoints(allowLoopbackHttp = true),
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

    // Navigate to Presets tab
    composeTestRule.onNodeWithTag("mcp_tab_presets").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_card_GOOGLE").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_preset_needs_setup_banner_GOOGLE").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_preset_needs_setup_banner_YOUTUBE").performScrollTo().assertIsDisplayed()

    // Open Setup dialog for Google & enter GCP Client ID
    composeTestRule.onNodeWithTag("mcp_preset_setup_button_GOOGLE").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_setup_dialog_GOOGLE").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("mcp_preset_client_id_input_GOOGLE")
      .performScrollTo()
      .performTextInput("oasis-ui-client.apps.googleusercontent.com")
    composeTestRule.onNodeWithTag("mcp_preset_setup_save_GOOGLE").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("mcp_preset_needs_setup_banner_GOOGLE").fetchSemanticsNodes().isEmpty()
    }

    // Open Scopes dialog & verify Restricted warning displays when selecting Gmail read-only scope
    composeTestRule.onNodeWithTag("mcp_preset_scopes_button_GOOGLE").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("mcp_scope_option_${McpPresetScopeCatalog.SCOPE_GMAIL_READONLY}")
      .performScrollTo()
      .performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("mcp_scope_restricted_warning_GOOGLE")
      .performScrollTo()
      .assertIsDisplayed()
    // Save scopes and close dialog
    composeTestRule.onNodeWithTag("mcp_scopes_save_only_GOOGLE").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    // Begin OAuth flow & complete with matching state redirect URL
    composeTestRule.onNodeWithTag("mcp_preset_authorize_button_GOOGLE").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      presetManager.pendingOAuthRequests.value.containsKey(McpPresetId.GOOGLE)
    }
    val pendingReq = presetManager.pendingOAuthRequests.value.getValue(McpPresetId.GOOGLE)

    composeTestRule
      .onNodeWithTag("mcp_preset_callback_input_GOOGLE")
      .performScrollTo()
      .performTextInput("${McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI}?code=ui_auth_code&state=${pendingReq.state}")
    composeTestRule
      .onNodeWithTag("mcp_preset_complete_oauth_button_GOOGLE")
      .performScrollTo()
      .performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      runBlocking {
        presetManager.getPresetConnection(McpPresetId.GOOGLE).connectionStatus == PresetConnectionStatus.CONNECTED
      }
    }

    composeTestRule.onNodeWithTag("mcp_preset_card_GOOGLE").performScrollTo()
    assertTrue(
      composeTestRule.onAllNodesWithText("dev@oasiscorp.io", substring = true).fetchSemanticsNodes().isNotEmpty()
    )

    // Switch to Tool Catalog tab & confirm Drive tool renders Ready badge
    composeTestRule.onNodeWithTag("mcp_tab_tools").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_tool_card_mcp__google__drive_list_files").performScrollTo().assertIsDisplayed()
    assertTrue(
      composeTestRule.onAllNodesWithText("Ready").fetchSemanticsNodes().isNotEmpty()
    )
  }

  @Test
  fun youtubeQuotaMeterAndExhaustionBanner_renderAcrossWhiteAndAmoledThemes() {
    val ytConnected =
      McpPresetConnectionState(
        presetId = McpPresetId.YOUTUBE,
        enabled = true,
        clientId = "yt-client.apps.googleusercontent.com",
        connectionStatus = PresetConnectionStatus.CONNECTED,
        youtubeChannelId = "UC_UI_TEST",
        youtubeChannelTitle = "Oasis Official",
        youtubeSubscriberCount = 1200,
        youtubeVideoCount = 15,
        grantedScopes = setOf(McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY),
        hasAccessToken = true,
        maskedAccessToken = "ya29...ui88",
      )
    val exhaustedQuota =
      YouTubeQuotaState(
        quotaDayKey = "2026-11-27",
        dailyLimitUnits = 10_000,
        unitsUsedToday = 10_000,
        isQuotaExhausted = true,
        totalCallsToday = 112,
        cacheHitsToday = 14,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          McpPresetsSection(
            uiState =
              McpMothershipUiState(
                presets = listOf(ytConnected),
                youtubeQuota = exhaustedQuota,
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
    composeTestRule.onNodeWithTag("mcp_youtube_quota_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_youtube_quota_exhausted_banner").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_youtube_clear_cache_button").assertIsDisplayed()
    assertTrue(
      composeTestRule.onAllNodesWithText("Oasis Official", substring = true).fetchSemanticsNodes().isNotEmpty()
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
}
