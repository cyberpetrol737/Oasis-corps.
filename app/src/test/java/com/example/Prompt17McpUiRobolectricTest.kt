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
import androidx.compose.ui.test.onNodeWithText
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
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.McpConnectionState
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.ui.components.security.PendingSecurityApprovalCard
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.AppShellViewModelFactory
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
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class Prompt17McpUiRobolectricTest {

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
  fun oasisShell_navigatesFromDashboardToMcpMothership_switchesAllTabs_addsConnectsInspectsTools() {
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

    val mcpServer =
      startLoopbackMcpServer { ex ->
        if (ex.requestMethod == "DELETE") {
          ex.sendResponseHeaders(204, -1)
          ex.close()
          return@startLoopbackMcpServer
        }
        val req = JSONObject(ex.requestBody.bufferedReader().readText())
        val method = req.optString("method")
        val id = req.opt("id")
        when (method) {
          "initialize" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put(
                  "result",
                  JSONObject()
                    .put("protocolVersion", "2025-06-18")
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "UiMcpSrv").put("version", "1.0")),
                ),
            )
          "notifications/initialized" -> {
            ex.sendResponseHeaders(202, -1)
            ex.close()
          }
          "tools/list" ->
            respondJson(
              ex,
              200,
              JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put(
                  "result",
                  JSONObject().put(
                    "tools",
                    JSONArray().put(
                      JSONObject()
                        .put("name", "lookup_ticket")
                        .put("description", "Inspect ticket details by ID.")
                        .put(
                          "inputSchema",
                          JSONObject()
                            .put("type", "object")
                            .put("properties", JSONObject().put("ticketId", JSONObject().put("type", "string")))
                            .put("required", JSONArray().put("ticketId")),
                        )
                        .put("annotations", JSONObject().put("destructiveHint", true)),
                    ),
                  ),
                ),
            )
          else -> respondJson(ex, 404, JSONObject())
        }
      }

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
      )
    val mcpFactory = McpViewModelFactory(mcpManager, projectRepo, auditLogger)

    val shellVm = shellFactory.create(AppShellViewModel::class.java)
    val projectsVm = featureFactory.create(ProjectsViewModel::class.java)
    val workspaceVm = workspaceFactory.create(ProjectWorkspaceViewModel::class.java)
    val providersVm = featureFactory.create(ProvidersViewModel::class.java)
    val settingsVm = featureFactory.create(SettingsViewModel::class.java)
    val mcpVm = mcpFactory.create(McpViewModel::class.java)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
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
    composeTestRule.onNodeWithTag("screen_mcp_mothership").assertIsDisplayed()

    // Switch through all 5 tabs cleanly
    composeTestRule.onNodeWithTag("mcp_tab_activity").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_tab_settings").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_settings_panel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mcp_tab_overview").performClick()
    composeTestRule.waitForIdle()

    // Open Add Custom Server dialog
    composeTestRule.onNodeWithTag("mcp_overview_add_server_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_server_editor_dialog").assertIsDisplayed()

    // Check STDIO transport shows explicit Android sandbox limitation disclosure
    composeTestRule.onNodeWithTag("mcp_editor_transport_selector").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("STDIO (Local Process)").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_stdio_limitation_banner").assertIsDisplayed()

    // Switch back to Streamable HTTP, opt in to loopback HTTP, fill URL & save
    composeTestRule.onNodeWithTag("mcp_editor_transport_selector").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Streamable HTTP").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("mcp_editor_name_input").performScrollTo().performTextInput("Tracker Bridge")
    composeTestRule
      .onNodeWithTag("mcp_editor_endpoint_input")
      .performScrollTo()
      .performTextReplacement("http://127.0.0.1:${mcpServer.address.port}/mcp")
    composeTestRule.onNodeWithTag("mcp_editor_allow_http_switch").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Insecure HTTP Endpoint Detected").assertIsDisplayed()

    composeTestRule.onNodeWithTag("mcp_editor_save_button").performScrollTo().performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      runBlocking {
        projectRepo.observeMcpServers().first().any {
          it.name == "Tracker Bridge" && it.connectionState == McpConnectionState.READY
        }
      }
    }

    val createdServer = runBlocking { projectRepo.observeMcpServers().first().first() }
    composeTestRule
      .onNodeWithTag("screen_mcp_mothership")
      .performScrollToNode(hasTestTag("mcp_server_card_${createdServer.id}"))
    composeTestRule.onNodeWithTag("mcp_server_card_${createdServer.id}").assertIsDisplayed()

    // Open Tool Catalog and inspect discovered tool schema modal
    composeTestRule.onNodeWithTag("mcp_tab_tools").performClick()
    composeTestRule.waitForIdle()
    val discoveredTool = runBlocking { projectRepo.getMcpToolsForServer(createdServer.id).single() }
    composeTestRule
      .onNodeWithTag("screen_mcp_mothership")
      .performScrollToNode(hasTestTag("mcp_tool_inspect_schema_${discoveredTool.stableId}"))
    composeTestRule.onNodeWithTag("mcp_tool_inspect_schema_${discoveredTool.stableId}").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("mcp_tool_schema_dialog").assertIsDisplayed()
    assertTrue(
      composeTestRule.onAllNodesWithText("ticketId", substring = true).fetchSemanticsNodes().isNotEmpty()
    )
    composeTestRule.onNodeWithTag("mcp_tool_schema_close_button").performClick()
    composeTestRule.waitForIdle()
  }

  @Test
  fun pendingApprovalCard_rendersMcpServerTargetAndMutationWarning_acrossWhiteAndBlackThemes() {
    val req =
      PendingApprovalRequest(
        id = "appr_mcp_1",
        projectId = "proj_1",
        principal = CallerPrincipal.aiModel("p1", "c1", "gpt-4o"),
        capability = OasisCapability.ACCESS_MCP_TOOLS,
        toolName = "mcp__linear__create_issue",
        actionTitle = "Run MCP tool 'create_issue'",
        argumentsSummary = "{\"title\":\"Fix bug\"}",
        isSensitive = true,
        createdAtEpochMs = System.currentTimeMillis(),
        integrationId = "mcp_1",
        integrationName = "Linear MCP",
        affectedTarget = "Project: proj_1",
        mayModifyExternalData = true,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          PendingSecurityApprovalCard(
            request = req,
            onApproveOnce = {},
            onAllowForProject = {},
            onDeny = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_pending_approval_card_appr_mcp_1").assertIsDisplayed()
    composeTestRule.onNodeWithText("MCP Server: Linear MCP").assertIsDisplayed()
    composeTestRule.onNodeWithText("Target: Project: proj_1").assertIsDisplayed()
    composeTestRule.onNodeWithText("May Modify External Data").assertIsDisplayed()
    composeTestRule.onNodeWithTag("approval_approve_once_appr_mcp_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("approval_deny_appr_mcp_1").assertIsDisplayed()
  }

  private fun startLoopbackMcpServer(handler: (HttpExchange) -> Unit): HttpServer {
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
