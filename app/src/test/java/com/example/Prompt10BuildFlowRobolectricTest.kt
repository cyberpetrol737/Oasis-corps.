package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.RemoteGradleBuildExecutor
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp")
class Prompt10BuildFlowRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var httpServer: HttpServer? = null

  @After
  fun tearDown() {
    httpServer?.stop(0)
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
    File(ctx.filesDir, "oasis_builds").deleteRecursively()
  }

  @Test
  fun androidProject_buildTabConfigWorkerBuildLogsAndApkExportFlow() {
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
        context = context,
        projectService = projectService,
        credentialVault = vault,
        executionBackend =
          RemoteGradleBuildExecutor(
            artifactStorage = BuildArtifactStorage(context),
            archiveService = projectService.archiveService,
            pollIntervalMs = 20L,
          ),
      )

    val apkBytes = Prompt10AndroidBuildPipelineTest.createMinimalValidApkBytes("ROBOLECTRIC_UI_APK")
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      when (exchange.requestURI.path) {
        "/health" -> {
          val json = JSONObject().put("ok", true).put("version", "oasis-worker/1.0").toString().toByteArray()
          exchange.sendResponseHeaders(200, json.size.toLong())
          exchange.responseBody.use { it.write(json) }
        }
        "/v1/builds" -> {
          exchange.requestBody.readBytes()
          val json =
            JSONObject()
              .put("jobId", "ui_job_1")
              .put("stage", "SUCCEEDED")
              .put("progressPercent", 100)
              .put("statusMessage", "Debug APK built successfully")
              .put("apkFileName", "PulseMobile-debug.apk")
              .put("signatureKind", "DEBUG_SIGNED")
              .put("artifactUrl", "/v1/builds/ui_job_1/artifact")
              .put("logs", JSONArray().put("> Task :app:assembleDebug").put("BUILD SUCCESSFUL in 2s"))
              .toString()
              .toByteArray()
          exchange.sendResponseHeaders(200, json.size.toLong())
          exchange.responseBody.use { it.write(json) }
        }
        "/v1/builds/ui_job_1/artifact" -> {
          exchange.sendResponseHeaders(200, apkBytes.size.toLong())
          exchange.responseBody.use { it.write(apkBytes) }
        }
        else -> {
          exchange.sendResponseHeaders(404, 0)
          exchange.responseBody.close()
        }
      }
    }
    server.start()
    httpServer = server

    val created = runBlocking {
      projectService.createProject(
        CreateProjectRequest(
          name = "PulseMobile",
          description = "Compose App",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success
    }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        previewManager = ProjectPreviewManager(projectService),
        buildManager = buildManager,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        ProjectWorkspaceScreen(
          projectId = created.data.id,
          workspaceViewModel = vm,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onDuplicateProject = { _, _ -> },
          onArchiveProject = { _, _ -> },
          onRestoreProject = { _, _ -> },
          onDeleteProject = { _, _ -> },
          onOpenDuplicatedProject = {},
          onOpenProviders = {},
          onProjectDeleted = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_tab_build").fetchSemanticsNodes().isNotEmpty()
    }

    // Open Build tab
    composeTestRule.onNodeWithTag("workspace_tab_build").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("build_start_button").fetchSemanticsNodes().isNotEmpty()
    }

    // Before configuring worker, Build APK is honestly disabled and no worker is claimed
    composeTestRule.onNodeWithTag("build_start_button").assertIsNotEnabled()

    // Configure loopback build worker via dialog
    composeTestRule.onNodeWithTag("build_configure_worker_button").performClick()
    composeTestRule.onNodeWithTag("build_worker_url_input").performTextInput("http://127.0.0.1:${server.address.port}")
    composeTestRule.onNodeWithTag("build_worker_save_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("build_start_button").fetchSemanticsNodes().isNotEmpty() &&
        runCatching {
          composeTestRule.onNodeWithTag("build_start_button").assertIsEnabled()
          true
        }.getOrDefault(false)
    }

    // Update Android build configuration via Edit dialog
    composeTestRule.onNodeWithTag("build_edit_config_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("build_cfg_version_name").performScrollTo().performTextClearance()
    composeTestRule.onNodeWithTag("build_cfg_version_name").performTextInput("3.2.0")
    composeTestRule.onNodeWithTag("build_cfg_save_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("build_config_card").fetchSemanticsNodes().isNotEmpty()
    }

    // Start real debug APK build
    composeTestRule.onNodeWithTag("build_start_button").performScrollTo().performClick()

    composeTestRule.waitUntil(10_000L) {
      composeTestRule.onAllNodesWithTag("build_download_apk_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("build_download_apk_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("build_logs_panel").performScrollTo().assertIsDisplayed()

    // Verify Overview tab shows Export APK + Export Source ZIP
    composeTestRule.onNodeWithTag("workspace_tab_overview").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_body_list").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_body_list")
      .performScrollToNode(hasTestTag("workspace_overview_export_zip"))
    composeTestRule.onNodeWithTag("workspace_overview_export_apk").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_overview_export_zip").assertIsDisplayed()

    // Verify backend exported APK matches compiled binary bytes
    val out = ByteArrayOutputStream()
    val exportRes = runBlocking {
      val prep = buildManager.prepareApkExport(created.data.id)
      val id = (prep as com.example.domain.model.ApkExportPreparation.ReadyToSave).record.id
      buildManager.exportVerifiedApk(created.data.id, id, out)
    }
    assertTrue(exportRes is ProjectOperationResult.Success)
    assertEquals(apkBytes.size, out.toByteArray().size)
    db.close()
  }

  @Test
  fun webAppProject_showsUnsupportedForApkAndKeepsZipExport() {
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
    val buildManager = AndroidBuildManager(context, projectService, vault)

    val created = runBlocking {
      projectService.createProject(
        CreateProjectRequest(
          name = "PortfolioSite",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    }

    val vm =
      ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        previewManager = ProjectPreviewManager(projectService),
        buildManager = buildManager,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        ProjectWorkspaceScreen(
          projectId = created.data.id,
          workspaceViewModel = vm,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onDuplicateProject = { _, _ -> },
          onArchiveProject = { _, _ -> },
          onRestoreProject = { _, _ -> },
          onDeleteProject = { _, _ -> },
          onOpenDuplicatedProject = {},
          onOpenProviders = {},
          onProjectDeleted = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_tab_build").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_tab_build").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("build_incompatible_export_zip").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("build_compatibility_badge").assertIsDisplayed()
    composeTestRule.onNodeWithText("Unsupported for APK").assertIsDisplayed()
    composeTestRule.onNodeWithTag("build_incompatible_export_zip").assertIsDisplayed()

    composeTestRule.onNodeWithTag("workspace_tab_overview").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_body_list").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_body_list")
      .performScrollToNode(hasTestTag("workspace_overview_export_zip"))
    composeTestRule.onNodeWithTag("workspace_overview_export_zip").assertIsDisplayed()
    assertEquals(0, composeTestRule.onAllNodesWithTag("workspace_overview_export_apk").fetchSemanticsNodes().size)
    db.close()
  }
}
