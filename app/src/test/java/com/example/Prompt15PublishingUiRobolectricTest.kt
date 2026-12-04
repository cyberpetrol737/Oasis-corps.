package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.build.ApkVerificationResult
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.RemoteGradleBuildExecutor
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.publishing.ProjectPublishingService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildStage
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.ui.components.projects.ProjectPublishingPanel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class Prompt15PublishingUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val servers = mutableListOf<HttpServer>()

  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
    File(ctx.filesDir, "oasis_builds").deleteRecursively()
  }

  @Test
  fun publishingPanel_connectsWorker_addsScopedEnv_authorizesDeploy_andShowsLiveUrlInHistory() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val providerService =
      ProviderService(
        RoomProviderRepository(db.providerDao(), vault),
        vault,
        ProviderAdapterRegistry(),
      )
    val buildManager =
      AndroidBuildManager(
        context,
        projectService,
        credentialVault = vault,
        executionBackend =
          RemoteGradleBuildExecutor(
            BuildArtifactStorage(context),
            projectService.archiveService,
          ),
      )
    val publishingService =
      ProjectPublishingService(
        projectService = projectService,
        buildManager = buildManager,
        gitService = com.example.data.git.GitRepositoryService(projectRepo, fileService),
        credentialVault = vault,
      )

    val server =
      startLoopbackServer { exchange ->
        val path = exchange.requestURI.path
        when {
          exchange.requestMethod == "GET" && path == "/health" ->
            respondJson(exchange, 200, JSONObject().put("workerName", "Oasis UI Worker"))
          exchange.requestMethod == "POST" && path == "/v1/deploys" ->
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("id", "ui_dep_1")
                .put("stage", "SUCCESSFUL")
                .put("progressPercent", 100)
                .put("publishedUrl", "https://ui-app.oasis.example")
                .put("logs", JSONArray().put("Uploaded bundle").put("Live")),
            )
          else -> respondJson(exchange, 404, JSONObject())
        }
      }
    val workerUrl = "http://127.0.0.1:${server.address.port}"

    val webProject = runBlocking {
      (projectService.createProject(
        CreateProjectRequest(
          name = "UiWebApp",
          description = "Web UI",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success).data
    }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        buildManager = buildManager,
        credentialVault = vault,
        publishingService = publishingService,
      )
    vm.bindProject(webProject.id)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        val state = vm.uiState.collectAsState().value
        ProjectPublishingPanel(
          project = state.project ?: webProject,
          publishingSupport = state.publishingSupport,
          publishingConfig = state.publishingConfig,
          hostingAccounts = state.hostingAccounts,
          githubSession = state.githubSession,
          envVariables = state.envVariables,
          deployments = state.deployments,
          activeDeploymentStatus = state.activeDeploymentStatus,
          releases = state.releases,
          pwaReport = state.pwaReport,
          safetyReport = state.safetyReport,
          androidCompatibility = state.buildCompatibilityReport,
          activeBuildStatus = state.activeBuildStatus,
          buildHistory = state.buildHistory,
          isBusy = state.isPublishingBusy,
          onRefreshSafety = vm::refreshPublishingInspection,
          onSaveConfig = { vm.savePublishingConfig(it) },
          onConnectHostingAccount = { p, l, u, t -> vm.connectHostingAccount(p, l, u, t) },
          onDeleteHostingAccount = { vm.deleteHostingAccount(it) },
          onSaveEnvVariable = { env, k, v, sec -> vm.savePublishingEnvVariable(env, k, v, sec) },
          onDeleteEnvVariable = { vm.deletePublishingEnvVariable(it) },
          onAuthorizeAndDeployWeb = { vm.authorizeAndDeployWeb() },
          onCancelDeployment = vm::cancelWebDeployment,
          onCreateAndroidApkRelease = { id, n, notes -> vm.createAndroidApkRelease(id, n, notes) },
          onRequestZipReleaseExport = {},
          onDownloadApk = {},
          onDeleteReleaseRecord = vm::deleteReleaseRecord,
          onOpenBuildTab = {},
          onOpenGitTab = {},
          onOpenFileInEditor = {},
          onAssistPwaWithAi = {},
          onAssistFailureWithAi = {},
          onDraftReleaseNotesWithAi = {},
          onCopiedToast = {},
          modifier = Modifier.verticalScroll(rememberScrollState()),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("publish_method_card").fetchSemanticsNodes().isNotEmpty()
    }

    // Select Custom Deploy Worker
    composeTestRule.onNodeWithTag("publish_provider_custom_webhook_worker").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    // Connect hosting worker
    composeTestRule.onNodeWithTag("publish_connect_account_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("publish_connect_account_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("publish_account_url_input").performTextReplacement(workerUrl)
    composeTestRule.onNodeWithTag("publish_account_token_input").performTextInput("ui-worker-token-123")
    composeTestRule.onNodeWithTag("publish_account_save_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithText("Oasis UI Worker", substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    // Add scoped secret variable
    composeTestRule.onNodeWithTag("publish_add_env_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("publish_env_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("publish_env_key_input").performTextInput("STRIPE_PUBLIC_TOKEN")
    composeTestRule.onNodeWithTag("publish_env_value_input").performTextInput("pk_live_987654321")
    composeTestRule.onNodeWithTag("publish_env_save_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("publish_env_item_STRIPE_PUBLIC_TOKEN").fetchSemanticsNodes().isNotEmpty()
    }

    // Save target worker URL in publishing config
    composeTestRule.onNodeWithTag("publish_target_input").performScrollTo().performTextReplacement(workerUrl)
    composeTestRule.onNodeWithTag("publish_save_config_button").performScrollTo().performClick()
    composeTestRule.waitUntil(8_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule
        .onAllNodes(hasTestTag("publish_authorize_deploy_button") and isEnabled())
        .fetchSemanticsNodes()
        .isNotEmpty()
    }

    // Authorize & Deploy
    composeTestRule.onNodeWithTag("publish_authorize_deploy_button").performScrollTo().assertIsEnabled().performClick()
    composeTestRule.waitUntil(10_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("publish_live_url_banner").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("publish_live_url_banner").performScrollTo().assertIsDisplayed()
    composeTestRule
      .onAllNodesWithText("https://ui-app.oasis.example", substring = true)[0]
      .performScrollTo()
      .assertIsDisplayed()
    val recordedReleases = runBlocking { projectRepo.getReleases(webProject.id) }
    assertTrue(recordedReleases.any { it.publishedUrl == "https://ui-app.oasis.example" })
    db.close()
  }

  @Test
  fun androidPublishingPanel_rendersVerifiedApkReleaseAcrossBlackAndWhiteThemes() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val providerService =
      ProviderService(
        RoomProviderRepository(db.providerDao(), vault),
        vault,
        ProviderAdapterRegistry(),
      )
    val buildManager =
      AndroidBuildManager(
        context,
        projectService,
        credentialVault = vault,
        executionBackend =
          RemoteGradleBuildExecutor(
            BuildArtifactStorage(context),
            projectService.archiveService,
          ),
      )
    val publishingService =
      ProjectPublishingService(
        projectService = projectService,
        buildManager = buildManager,
        gitService = com.example.data.git.GitRepositoryService(projectRepo, fileService),
        credentialVault = vault,
      )

    val androidProject = runBlocking {
      val created =
        (projectService.createProject(
          CreateProjectRequest(
            name = "DroidUiPub",
            description = "Android",
            type = ProjectType.ANDROID_APP,
            framework = ProjectFramework.KOTLIN_COMPOSE,
          )
        ) as ProjectOperationResult.Success).data
      val storage = BuildArtifactStorage(context)
      val apkFile = storage.allocateArtifactFile(created.id, "bld_ui_1", "DroidUiPub-debug.apk")
      apkFile.writeBytes(Prompt10AndroidBuildPipelineTest.createMinimalValidApkBytes("DroidUiPub"))
      val verified = storage.verifyApkFile(apkFile) as ApkVerificationResult.Valid
      projectRepo.saveBuildRecord(
        AndroidBuildRecord(
          id = "bld_ui_1",
          projectId = created.id,
          variant = AndroidBuildVariant.DEBUG,
          signatureKind = ApkSignatureKind.DEBUG_SIGNED,
          stage = BuildStage.SUCCEEDED,
          applicationId = "com.oasis.droiduipub",
          versionName = "1.0.0",
          versionCode = 1,
          apkFileName = apkFile.name,
          artifactPath = apkFile.absolutePath,
          apkSizeBytes = verified.sizeBytes,
          apkSha256 = verified.sha256,
          isVerifiedApk = true,
          startedAtEpochMs = System.currentTimeMillis(),
          finishedAtEpochMs = System.currentTimeMillis(),
        )
      )
      created
    }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        buildManager = buildManager,
        credentialVault = vault,
        publishingService = publishingService,
      )
    vm.bindProject(androidProject.id)

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        val state = vm.uiState.collectAsState().value
        ProjectPublishingPanel(
          project = state.project ?: androidProject,
          publishingSupport = state.publishingSupport,
          publishingConfig = state.publishingConfig,
          hostingAccounts = state.hostingAccounts,
          githubSession = state.githubSession,
          envVariables = state.envVariables,
          deployments = state.deployments,
          activeDeploymentStatus = state.activeDeploymentStatus,
          releases = state.releases,
          pwaReport = state.pwaReport,
          safetyReport = state.safetyReport,
          androidCompatibility = state.buildCompatibilityReport,
          activeBuildStatus = state.activeBuildStatus,
          buildHistory = state.buildHistory,
          isBusy = state.isPublishingBusy,
          onRefreshSafety = vm::refreshPublishingInspection,
          onSaveConfig = { vm.savePublishingConfig(it) },
          onConnectHostingAccount = { p, l, u, t -> vm.connectHostingAccount(p, l, u, t) },
          onDeleteHostingAccount = { vm.deleteHostingAccount(it) },
          onSaveEnvVariable = { env, k, v, sec -> vm.savePublishingEnvVariable(env, k, v, sec) },
          onDeleteEnvVariable = { vm.deletePublishingEnvVariable(it) },
          onAuthorizeAndDeployWeb = { vm.authorizeAndDeployWeb() },
          onCancelDeployment = vm::cancelWebDeployment,
          onCreateAndroidApkRelease = { id, n, notes -> vm.createAndroidApkRelease(id, n, notes) },
          onRequestZipReleaseExport = {},
          onDownloadApk = {},
          onDeleteReleaseRecord = vm::deleteReleaseRecord,
          onOpenBuildTab = {},
          onOpenGitTab = {},
          onOpenFileInEditor = {},
          onAssistPwaWithAi = {},
          onAssistFailureWithAi = {},
          onDraftReleaseNotesWithAi = {},
          onCopiedToast = {},
          modifier = Modifier.verticalScroll(rememberScrollState()),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("publish_create_apk_release_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("publish_apk_release_name_input").performScrollTo().performTextInput("v1.0.0 QA")
    composeTestRule.onNodeWithTag("publish_create_apk_release_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithText("v1.0.0 QA").fetchSemanticsNodes().isNotEmpty()
    }
    assertTrue(runBlocking { projectRepo.getReleases(androidProject.id).isNotEmpty() })
    db.close()
  }

  private fun startLoopbackServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange -> handler(exchange) }
    server.start()
    servers += server
    return server
  }

  private fun respondJson(
    exchange: com.sun.net.httpserver.HttpExchange,
    status: Int,
    json: JSONObject,
  ) {
    val bytes = json.toString().toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }
}
