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
import androidx.compose.ui.test.performTextReplacement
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
import com.example.data.mcp.presets.HiggsfieldApiEndpoints
import com.example.data.mcp.presets.InstagramApiEndpoints
import com.example.data.mcp.presets.InstagramOAuthClient
import com.example.data.mcp.presets.InstagramOAuthEndpoints
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.YouTubeApiEndpoints
import com.example.data.projects.CreateProjectRequest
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
import com.example.domain.model.HiggsfieldCatalogSource
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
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
import java.util.concurrent.atomic.AtomicReference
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
 * Robolectric Compose UI tests for Prompt 20 (Higgsfield Preset Setup, Inspector Tabs, Cost Modal,
 * Generation History Card, Save-to-Project Modal, and Non-Bypassable Approval Card).
 * Uses local loopback HTTP servers (never contacts live api.higgsfield.ai).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class Prompt20HiggsfieldUiRobolectricTest {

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
  fun higgsfieldPreset_keySetup_tabs_costConfirmation_jobPolling_andSaveAssetFlow() {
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

    val project =
      runBlocking {
        (projectService.createProject(
          CreateProjectRequest(
            name = "HfUiStudio",
            description = "UI studio test",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      }

    val baseRef = AtomicReference("")
    val server =
      startLoopbackServer { ex ->
        val base = baseRef.get()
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
                    .put("display_name", "Soul 2 UI Test")
                    .put("family", "Higgsfield Native Image")
                    .put("generation_types", JSONArray().put("TEXT_TO_IMAGE"))
                    .put("aspect_ratios", JSONArray().put("1:1").put("16:9"))
                    .put("resolutions", JSONArray().put("1024x1024"))
                    .put("max_outputs", 2)
                    .put("estimated_usd_per_unit", 0.09)
                    .put("pricing_unit_label", "$0.09 / image")
                    .put("pricing_is_exact", true)
                ),
              ),
            )
          "/v1/motions" -> respondJson(ex, 200, JSONObject().put("motions", JSONArray()))
          "/v1/credits" -> respondJson(ex, 200, JSONObject().put("balance_usd", 31.50).put("currency", "USD"))
          "/higgsfield-ai/soul/v2/standard" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("request_id", "req_ui_hf_1")
                .put("status", "queued")
                .put("status_url", "$base/requests/req_ui_hf_1/status")
                .put("cancel_url", "$base/requests/req_ui_hf_1/cancel"),
            )
          "/requests/req_ui_hf_1/status" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("request_id", "req_ui_hf_1")
                .put("status", "completed")
                .put(
                  "images",
                  JSONArray().put(
                    JSONObject()
                      .put("url", "$base/cdn/ui_generated.png")
                      .put("content_type", "image/png")
                      .put("width", 1024)
                      .put("height", 1024)
                  ),
                ),
            )
          "/cdn/ui_generated.png" -> {
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, png.size.toLong())
            ex.responseBody.use { it.write(png) }
          }
          else -> respondJson(ex, 404, JSONObject())
        }
      }
    val base = "http://127.0.0.1:${server.address.port}"
    baseRef.set(base)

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
        instagramOAuthClient = InstagramOAuthClient(endpoints = InstagramOAuthEndpoints(allowLoopbackHttp = true)),
        instagramApiEndpoints = InstagramApiEndpoints(allowLoopbackHttp = true),
        higgsfieldApiEndpoints = HiggsfieldApiEndpoints(defaultBaseUrl = base, allowLoopbackHttp = true),
        appContext = context,
        fileService = fileService,
        higgsfieldPollIntervalMs = 15L,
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

    // Navigate to Presets tab & confirm OAuth buttons are hidden on Higgsfield card
    composeTestRule.onNodeWithTag("mcp_tab_presets").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_needs_setup_banner_HIGGSFIELD").performScrollTo().assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithTag("mcp_preset_scopes_button_HIGGSFIELD").fetchSemanticsNodes().isEmpty())
    assertTrue(composeTestRule.onAllNodesWithTag("mcp_preset_authorize_button_HIGGSFIELD").fetchSemanticsNodes().isEmpty())

    // Configure Key ID, Key Secret & loopback Base URL via HiggsfieldPresetSetupDialog
    composeTestRule.onNodeWithTag("mcp_preset_setup_button_HIGGSFIELD").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_preset_setup_dialog_HIGGSFIELD").assertIsDisplayed()
    composeTestRule.onNodeWithTag("higgsfield_api_key_id_input").performScrollTo().performTextInput("hf_ui_key_id")
    composeTestRule.onNodeWithTag("higgsfield_api_key_secret_input").performScrollTo().performTextInput("hf_ui_key_secret")
    composeTestRule.onNodeWithTag("higgsfield_api_base_url_input").performScrollTo().performTextReplacement(base)
    composeTestRule.onNodeWithTag("mcp_preset_setup_save_HIGGSFIELD").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      runBlocking {
        presetManager.getPresetConnection(McpPresetId.HIGGSFIELD).connectionStatus == PresetConnectionStatus.CONNECTED
      }
    }

    // Verify Overview, Models, Presets, Settings, and Generate & Jobs sub-tabs
    composeTestRule.onNodeWithTag("higgsfield_overview_panel").performScrollTo().assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("$31.50", substring = true).fetchSemanticsNodes().isNotEmpty())

    composeTestRule.onNodeWithTag("higgsfield_subtab_models").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("higgsfield_models_panel").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("higgsfield_model_card_higgsfield-ai/soul/v2/standard").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag("higgsfield_subtab_presets").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("higgsfield_presets_panel").performScrollTo().assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("higgsfield_preset_unsupported_web_only_subscription_studio_ui")
      .performScrollTo()
      .assertIsDisplayed()

    composeTestRule.onNodeWithTag("higgsfield_subtab_settings").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("higgsfield_settings_panel").performScrollTo().assertIsDisplayed()

    // Open Generate & Jobs studio, compose, review cost confirmation dialog, submit & poll
    composeTestRule.onNodeWithTag("higgsfield_subtab_jobs").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("higgsfield_jobs_panel").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("higgsfield_prompt_input").performScrollTo().performTextInput("Minimalist product poster on slate stone")
    composeTestRule.onNodeWithTag("higgsfield_review_generate_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("higgsfield_confirm_generation_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("higgsfield_confirm_spend_button").performClick()

    composeTestRule.waitUntil(6_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      val jobs = mcpVm.uiState.value.higgsfieldJobs
      jobs.any { it.results.isNotEmpty() }
    }
    val completedJob = mcpVm.uiState.value.higgsfieldJobs.first { it.results.isNotEmpty() }

    composeTestRule
      .onNodeWithTag("higgsfield_open_save_dialog_${completedJob.jobId}_0")
      .performScrollTo()
      .performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("higgsfield_save_result_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("higgsfield_confirm_save_asset_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      runBlocking {
        projectRepo.getFilesForProject(project.id).any { it.path.endsWith(".meta.json") }
      }
    }
  }

  @Test
  fun higgsfieldApprovalCard_andWhiteThemeRenderCleanly() {
    val preset =
      McpPresetConnectionState(
        presetId = McpPresetId.HIGGSFIELD,
        enabled = true,
        clientId = "hf_key_theme",
        hasClientSecret = true,
        connectionStatus = PresetConnectionStatus.CONNECTED,
        higgsfieldCatalogSource = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG.name,
      )
    val event =
      SecurityAuditEvent(
        id = "ev_hf_1",
        timestampEpochMs = System.currentTimeMillis(),
        eventType = SecurityAuditEventType.TOOL_COMPLETED,
        outcome = AuditOutcome.COMPLETED,
        principalType = CallerPrincipalType.USER_WORKSPACE,
        principalId = "user",
        principalDisplayName = "Workspace User",
        projectId = "p1",
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        integrationId = McpPresetId.HIGGSFIELD.integrationId,
        toolName = "mcp__higgsfield__higgsfield_submit_generation",
        summary = "Submitted Higgsfield job req_theme_1",
      )
    val approvalReq =
      PendingApprovalRequest(
        id = "apr_hf_1",
        projectId = "p1",
        principal = CallerPrincipal.aiModel("prov", "cfg", "gpt-5", "GPT-5"),
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        toolName = "mcp__higgsfield__higgsfield_submit_generation",
        actionTitle = "Higgsfield · Submit Paid Generation Job",
        argumentsSummary = "jobId=hf_job_99, confirmedPaidAction=true",
        isSensitive = true,
        createdAtEpochMs = System.currentTimeMillis(),
        integrationId = McpPresetId.HIGGSFIELD.integrationId,
        integrationName = "Higgsfield Creative AI",
        affectedTarget = "open.higgsfield.ai prepaid USD balance",
        mayModifyExternalData = true,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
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
                presets = listOf(preset),
                activityLogs = listOf(event),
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
    composeTestRule.onNodeWithTag("workspace_pending_approval_card_apr_hf_1").assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("Higgsfield Creative AI", substring = true).fetchSemanticsNodes().isNotEmpty())
    composeTestRule.onNodeWithTag("higgsfield_overview_panel").performScrollTo().assertIsDisplayed()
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
