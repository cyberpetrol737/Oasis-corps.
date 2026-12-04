package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.git.GitHubApiClient
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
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
import com.example.domain.model.AppVersionInfo
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitConflictResolutionChoice
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.SystemReadiness
import com.example.ui.components.git.GitConflictResolverDialog
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.PacketLineOut
import org.eclipse.jgit.transport.ReceivePack
import org.eclipse.jgit.transport.RefAdvertiser
import org.eclipse.jgit.transport.UploadPack
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp")
class Prompt11GitUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var httpServer: HttpServer? = null
  private val tempDirs = mutableListOf<File>()

  @After
  fun tearDown() {
    httpServer?.stop(0)
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    File(ctx.filesDir, "oasis_projects").deleteRecursively()
    tempDirs.forEach { it.deleteRecursively() }
  }

  @Test
  fun workspaceGitTab_initModifyStageCommitHistoryDetailAndBranchFlow() {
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
    val gitService = GitRepositoryService(projectRepo, fileService)
    val authService = GitHubAuthService(projectRepo, vault, GitHubApiClient())
    val remoteSyncService = GitRemoteSyncService(projectRepo, fileService, gitService, authService)

    val created = runBlocking {
      projectService.createProject(
        CreateProjectRequest(
          name = "GitUiStudio",
          description = "Git UI test app",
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
        buildManager = AndroidBuildManager(context, projectService, vault),
        credentialVault = vault,
        gitService = gitService,
        gitHubAuthService = authService,
        gitRemoteSyncService = remoteSyncService,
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
      composeTestRule.onAllNodesWithTag("workspace_tab_git").fetchSemanticsNodes().isNotEmpty()
    }

    // Open Git tab and initialize repository
    composeTestRule.onNodeWithTag("workspace_tab_git").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_init_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_init_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_current_branch_label").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_current_branch_label").assertTextContains("main")
    composeTestRule.onNodeWithTag("git_status_summary").assertTextContains("Clean working tree")

    // Modify file in workspace, refresh Git tab, stage all, and commit
    runBlocking {
      fileService.writeFile(
        created.data.id,
        "index.html",
        "<!doctype html><html><body><h1>Updated Git UI</h1></body></html>\n",
      )
    }
    composeTestRule.onNodeWithTag("git_refresh_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_stage_all_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_stage_all_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_unstage_all_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_commit_message_input").performScrollTo().performTextInput("Update headline in index.html")
    composeTestRule.onNodeWithTag("git_commit_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      runCatching {
        composeTestRule.onNodeWithTag("git_status_summary").assertTextContains("Clean working tree")
        true
      }.getOrDefault(false)
    }

    // Scroll LazyColumn back to top (offset 0 of item 0), then switch to History subtab
    composeTestRule.onNodeWithTag("workspace_body_list").performScrollToIndex(0)
    composeTestRule.onNodeWithTag("git_subtab_history").performScrollTo().performClick()
    val commits = runBlocking {
      (gitService.getCommitHistory(created.data.id) as ProjectOperationResult.Success).data
    }
    assertEquals(2, commits.size)
    val latestShortId = commits.first().shortId

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_commit_item_$latestShortId").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_body_list").performTouchInput { swipeUp() }
    composeTestRule.onNodeWithTag("git_commit_item_$latestShortId").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_commit_detail_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_restore_snapshot_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("git_commit_detail_close").performScrollTo().performClick()

    // Switch to Branches subtab and create + switch branch
    composeTestRule.onNodeWithTag("workspace_body_list").performScrollToIndex(0)
    composeTestRule.onNodeWithTag("git_subtab_branches").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("git_new_branch_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("git_new_branch_input").performScrollTo().performTextInput("feature/ui")
    composeTestRule.onNodeWithTag("git_create_branch_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      runCatching {
        composeTestRule.onNodeWithTag("git_current_branch_label").assertTextContains("feature/ui")
        true
      }.getOrDefault(false)
    }
    db.close()
  }

  @Test
  fun conflictResolverDialog_blocksMarkersAndAllowsCleanMergeResolution() {
    var resolvedChoice: GitConflictResolutionChoice? = null
    var resolvedCustom: String? = null
    var finalizedMsg: String? = null

    val sampleConflict =
      GitConflictEntry(
        path = "src/main.js",
        oursLabel = "Current (main)",
        theirsLabel = "Incoming (feature)",
        baseContent = "console.log('base');\n",
        oursContent = "console.log('main');\n",
        theirsContent = "console.log('feature');\n",
        workingTreeContent = "<<<<<<< HEAD\nconsole.log('main');\n=======\nconsole.log('feature');\n>>>>>>> feature\n",
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        GitConflictResolverDialog(
          conflicts = listOf(sampleConflict),
          isMerging = true,
          isBusy = false,
          initialPath = "src/main.js",
          onResolveConflict = { _, choice, custom ->
            resolvedChoice = choice
            resolvedCustom = custom
          },
          onFinalizeMerge = { msg -> finalizedMsg = msg },
          onOpenInEditor = {},
          onDismiss = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("git_conflict_resolver_dialog").assertIsDisplayed()
    // Save Custom Edit button must stay disabled while <<<<<<< / ======= / >>>>>>> markers are present
    composeTestRule.onNodeWithTag("conflict_save_custom_button").performScrollTo().assertIsNotEnabled()

    // Replace with clean merged text and confirm enabled + resolves
    composeTestRule.onNodeWithTag("conflict_custom_editor_input").performScrollTo().performTextClearance()
    composeTestRule.onNodeWithTag("conflict_custom_editor_input").performTextInput("console.log('merged');")
    composeTestRule.onNodeWithTag("conflict_save_custom_button").performScrollTo().assertIsEnabled()
    composeTestRule.onNodeWithTag("conflict_save_custom_button").performClick()

    assertEquals(GitConflictResolutionChoice.CUSTOM_EDIT, resolvedChoice)
    assertEquals("console.log('merged');", resolvedCustom)
    assertNull(finalizedMsg)
  }

  @Test
  fun projectsScreen_cloneRepoDialog_clonesFromLoopbackServerInAmoledTheme() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val gitService = GitRepositoryService(projectRepo, fileService)
    val authService = GitHubAuthService(projectRepo, vault, GitHubApiClient())
    val remoteSyncService = GitRemoteSyncService(projectRepo, fileService, gitService, authService)

    val bareRepoDir =
      File(context.cacheDir, "ui_bare_${System.nanoTime()}").also {
        it.mkdirs()
        tempDirs += it
      }
    val bareRepo = FileRepositoryBuilder().setGitDir(bareRepoDir).setBare().build()
    bareRepo.create(true)
    val seedDir =
      File(context.cacheDir, "ui_seed_${System.nanoTime()}").also {
        it.mkdirs()
        tempDirs += it
      }
    Git.init().setDirectory(seedDir).setInitialBranch("main").call().use { seedGit ->
      File(seedDir, "index.html").writeText("<html><body>Cloned App</body></html>\n")
      seedGit.add().addFilepattern(".").call()
      seedGit.commit().setAuthor("Seed", "seed@example.com").setMessage("Seed commit").call()
      seedGit.push().setRemote(bareRepo.directory.toURI().toString()).setPushAll().call()
    }
    bareRepo.updateRef(Constants.HEAD).link("refs/heads/main")

    val pat = "ghp_ui_clone_secret_1234"
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server
    val baseUrl = "http://127.0.0.1:${server.address.port}"
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val query = exchange.requestURI.rawQuery.orEmpty()
      try {
        when {
          path == "/user" -> {
            exchange.requestBody.readBytes()
            val resp = JSONObject().put("login", "octo-ui").put("name", "Octo UI").toString()
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          path == "/user/repos" -> {
            exchange.requestBody.readBytes()
            val arr =
              JSONArray().put(
                JSONObject()
                  .put("id", 7L)
                  .put("name", "oasis-ui-demo")
                  .put("full_name", "octo-ui/oasis-ui-demo")
                  .put("owner", JSONObject().put("login", "octo-ui"))
                  .put("description", "Demo cloned repo")
                  .put("private", false)
                  .put("default_branch", "main")
                  .put("clone_url", "$baseUrl/repos/oasis-ui-demo.git")
                  .put("html_url", "$baseUrl/octo-ui/oasis-ui-demo")
                  .put("updated_at", "2026-11-20T00:00:00Z")
              )
            val bytes = arr.toString().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          path == "/repos/oasis-ui-demo.git/info/refs" -> {
            exchange.requestBody.readBytes()
            val service = query.substringAfter("service=", "")
            val out = ByteArrayOutputStream()
            val pck = PacketLineOut(out)
            pck.writeString("# service=$service\n")
            pck.end()
            val advertiser = RefAdvertiser.PacketLineOutRefAdvertiser(pck)
            val up = UploadPack(bareRepo)
            up.isBiDirectionalPipe = false
            up.sendAdvertisedRefs(advertiser)
            val bytes = out.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-git-upload-pack-advertisement")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          path == "/repos/oasis-ui-demo.git/git-upload-pack" -> {
            val raw = exchange.requestBody.readBytes()
            val enc = exchange.requestHeaders.getFirst("Content-Encoding")?.lowercase().orEmpty()
            val reqBytes =
              if (enc.contains("gzip") && raw.isNotEmpty()) GZIPInputStream(raw.inputStream()).use { it.readBytes() }
              else raw
            val respOut = ByteArrayOutputStream()
            val up = UploadPack(bareRepo)
            up.isBiDirectionalPipe = false
            up.upload(reqBytes.inputStream(), respOut, null)
            val bytes = respOut.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-git-upload-pack-result")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          else -> {
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(404, 0)
            exchange.responseBody.close()
          }
        }
      } catch (t: Throwable) {
        val err = t.stackTraceToString().toByteArray(Charsets.UTF_8)
        exchange.sendResponseHeaders(500, err.size.toLong())
        exchange.responseBody.use { it.write(err) }
      }
    }
    server.start()

    runBlocking {
      authService.connectWithPersonalAccessToken(pat, apiBaseUrl = baseUrl)
    }

    val projectsVm =
      ProjectsViewModel(
        projectService = projectService,
        preferencesStorage = FakePreferencesStorage(),
        gitHubAuthService = authService,
        gitRemoteSyncService = remoteSyncService,
      )
    var openedClonedProjectId: String? = null
    var lastToast: String? = null
    var lastToastTone: com.example.ui.components.OasisToastTone? = null

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        val uiState by projectsVm.uiState.collectAsStateWithLifecycle()
        ProjectsScreen(
          uiState = uiState,
          projectsViewModel = projectsVm,
          compactDensity = false,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onCreateProjectClick = {},
          onOpenProject = { id -> openedClonedProjectId = id },
          onShowToast = { msg, tone ->
            lastToast = msg
            lastToastTone = tone
          },
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("projects_clone_repo_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("projects_clone_repo_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("clone_repository_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    // Verify connected GitHub repositories load inside the clone dialog and tap the repo to autofill fields
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("octo-ui/oasis-ui-demo").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("clone_repo_confirm_button").performScrollTo()
    composeTestRule.onNodeWithText("octo-ui/oasis-ui-demo").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("clone_repo_url_input").assertTextContains("oasis-ui-demo.git", substring = true)
    composeTestRule.onNodeWithTag("clone_repo_confirm_button").performScrollTo().assertIsEnabled()
    composeTestRule.onNodeWithTag("clone_repo_confirm_button").performScrollTo().performClick()

    composeTestRule.waitUntil(10_000L) {
      val dialogClosed =
        composeTestRule.onAllNodesWithTag("clone_repository_dialog").fetchSemanticsNodes().isEmpty()
      if (lastToastTone == com.example.ui.components.OasisToastTone.ERROR) {
        throw AssertionError("Clone failed in UI: $lastToast")
      }
      dialogClosed && openedClonedProjectId != null
    }
    val cloned = runBlocking { projectRepo.getProjectById(openedClonedProjectId!!) }
    assertNotNull("Expected cloned project (lastToast=$lastToast)", cloned)
    assertEquals("main", cloned?.activeBranch)
    bareRepo.close()
    db.close()
  }

  @Test
  fun settingsScreen_gitAuthorAndGitHubPatSignInAndDisconnectFlow() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val projectRepo = RoomProjectRepository(db.projectDao())
    val vault = InMemoryCredentialVault()
    val authService = GitHubAuthService(projectRepo, vault, GitHubApiClient())

    val expectedPat = "ghp_settings_pat_998877"
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server
    val baseUrl = "http://127.0.0.1:${server.address.port}"
    server.createContext("/") { exchange ->
      exchange.requestBody.readBytes()
      if (exchange.requestURI.path == "/user" &&
        exchange.requestHeaders.getFirst("Authorization") == "Bearer $expectedPat"
      ) {
        val json =
          JSONObject()
            .put("login", "octo-settings")
            .put("name", "Octo Settings")
            .toString()
            .toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.responseHeaders.add("X-OAuth-Scopes", "repo, read:user")
        exchange.sendResponseHeaders(200, json.size.toLong())
        exchange.responseBody.use { it.write(json) }
      } else {
        val bytes = "{}".toByteArray()
        exchange.sendResponseHeaders(401, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
    }
    server.start()

    val settingsVm =
      SettingsViewModel(
        preferencesStorage = FakePreferencesStorage(),
        gitHubAuthService = authService,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        val appSettings by settingsVm.settings.collectAsStateWithLifecycle()
        val gitAuthor by settingsVm.gitAuthorSettings.collectAsStateWithLifecycle()
        val githubSession by settingsVm.githubSession.collectAsStateWithLifecycle()
        val activePrompt by settingsVm.activeDevicePrompt.collectAsStateWithLifecycle()
        val isGitAuthBusy by settingsVm.isGitAuthBusy.collectAsStateWithLifecycle()

        SettingsScreen(
          settings = appSettings,
          versionInfo = AppVersionInfo("1.0", 1, "com.aistudio.oasiscorp.xvdqkp"),
          readiness = SystemReadiness(storageReady = true),
          showResetConfirmation = false,
          bottomContentPadding = 0.dp,
          onSelectTheme = settingsVm::setThemeMode,
          onToggleCompactDensity = settingsVm::setCompactDensity,
          onToggleConfirmDestructive = settingsVm::setConfirmDestructiveActions,
          onSelectStartupDestination = settingsVm::setStartupDestination,
          onRequestReset = {},
          onDismissReset = {},
          onConfirmReset = {},
          gitAuthorSettings = gitAuthor,
          githubSession = githubSession,
          activeDevicePrompt = activePrompt,
          isGitAuthBusy = isGitAuthBusy,
          onSaveGitAuthor = { n, e, c -> settingsVm.saveGitAuthorSettings(n, e, c) },
          onConnectGitHubToken = { t, url -> settingsVm.connectGitHubWithToken(t, url) },
          onStartGitHubDeviceFlow = { c -> settingsVm.startGitHubDeviceFlow(c) },
          onPollGitHubDeviceFlow = { settingsVm.pollGitHubDeviceFlow() },
          onDismissGitHubDevicePrompt = settingsVm::clearGitHubDevicePrompt,
          onDisconnectGitHub = { settingsVm.disconnectGitHub() },
          onShowToast = { _, _ -> },
        )
      }
    }

    composeTestRule.onNodeWithTag("screen_settings")
      .performScrollToNode(hasTestTag("git_github_identity_card"))

    // Save Git author identity
    composeTestRule.onNodeWithTag("git_author_name_input").performScrollTo().performTextClearance()
    composeTestRule.onNodeWithTag("git_author_name_input").performTextInput("Ada Lovelace")
    composeTestRule.onNodeWithTag("git_author_email_input").performScrollTo().performTextClearance()
    composeTestRule.onNodeWithTag("git_author_email_input").performTextInput("ada@oasis.dev")
    composeTestRule.onNodeWithTag("git_save_author_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      runBlocking { authService.getAuthorSettings().authorName == "Ada Lovelace" }
    }

    // Connect GitHub PAT
    composeTestRule.onNodeWithTag("github_pat_input").performScrollTo().performTextInput(expectedPat)
    composeTestRule.onNodeWithTag("github_api_base_input").performScrollTo().performTextClearance()
    composeTestRule.onNodeWithTag("github_api_base_input").performTextInput(baseUrl)
    composeTestRule.onNodeWithTag("github_connect_pat_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("github_connected_username").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("github_connected_username").assertTextContains("@octo-settings", substring = true)

    // Disconnect via confirmation dialog
    composeTestRule.onNodeWithTag("github_disconnect_button").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("confirm_dialog_accept").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("confirm_dialog_accept").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("github_pat_input").fetchSemanticsNodes().isNotEmpty()
    }
    assertNull(runBlocking { authService.getSession() })
    assertNull(runBlocking { authService.readAccessTokenOrNull() })
    db.close()
  }
}
