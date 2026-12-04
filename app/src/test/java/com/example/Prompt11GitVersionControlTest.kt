package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.data.git.GitHubApiClient
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.git.GitUrlValidator
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.projects.ProjectValidation
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitConflictResolutionChoice
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitMergeResult
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt11GitVersionControlTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var vault: InMemoryCredentialVault
  private lateinit var gitService: GitRepositoryService
  private lateinit var authService: GitHubAuthService
  private lateinit var remoteSyncService: GitRemoteSyncService

  private val tempDirs = mutableListOf<File>()
  private var httpServer: HttpServer? = null

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    File(context.filesDir, "oasis_projects").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    projectService = ProjectService(projectRepo, fileService)
    vault = InMemoryCredentialVault()
    gitService = GitRepositoryService(projectRepo, fileService)
    authService = GitHubAuthService(projectRepo, vault, GitHubApiClient())
    remoteSyncService = GitRemoteSyncService(projectRepo, fileService, gitService, authService)
  }

  @After
  fun tearDown() {
    httpServer?.stop(0)
    db.close()
    File(context.filesDir, "oasis_projects").deleteRecursively()
    tempDirs.forEach { it.deleteRecursively() }
  }

  private fun newTempDir(prefix: String): File =
    File(context.cacheDir, "${prefix}_${System.nanoTime()}").also {
      it.mkdirs()
      tempDirs += it
    }

  private fun createSampleProject(name: String): String = runBlocking {
    val res =
      projectService.createProject(
        CreateProjectRequest(
          name = name,
          description = "Test workspace for $name",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      )
    (res as ProjectOperationResult.Success).data.id
  }

  @Test
  fun gitInit_isProjectIsolated_andDotGitDirectoryIsProtectedFromTools() = runBlocking {
    val projectA = createSampleProject("Alpha Repo")
    val projectB = createSampleProject("Beta Repo")

    val initA = gitService.initRepository(projectA, initialBranch = "main", createInitialCommit = true)
    assertTrue(initA is ProjectOperationResult.Success)
    assertTrue((initA as ProjectOperationResult.Success).data.isInitialized)

    val stateB = (gitService.getRepositoryState(projectB) as ProjectOperationResult.Success).data
    assertFalse("Initializing Git in Project A must not affect Project B", stateB.isInitialized)

    // .git internal directory blocked in sandbox validation while .gitignore is allowed
    assertTrue(ProjectValidation.validateRelativePath(".git").isFailure)
    assertTrue(ProjectValidation.validateRelativePath(".git/config").isFailure)
    assertTrue(ProjectValidation.validateRelativePath(".git/HEAD").isFailure)
    assertTrue(ProjectValidation.validateRelativePath(".gitignore").isSuccess)
    assertTrue(ProjectValidation.validateRelativePath(".github/workflows/ci.yml").isSuccess)

    // AI workspace gateway blocks reading/modifying .git internals
    val fileGateway = ProjectWorkspaceFileGateway(projectA, projectRepo, fileService)
    val readDotGit = fileGateway.readFile(".git/config")
    assertTrue(readDotGit is ProjectOperationResult.Error)

    val writeGitIgnore =
      fileService.writeFile(projectA, ".gitignore", "build/\n*.tmp\n")
    assertTrue(writeGitIgnore is ProjectOperationResult.Success)
    val stateAfterIgnore = (gitService.getRepositoryState(projectA) as ProjectOperationResult.Success).data
    assertTrue(stateAfterIgnore.entries.any { it.path == ".gitignore" })
  }

  @Test
  fun localGitLifecycle_statusDiffPartialStageCommitHistoryAndSafeRestore() = runBlocking {
    val pid = createSampleProject("Offline Workflow")
    val init =
      (gitService.initRepository(pid, initialBranch = "main", createInitialCommit = true)
        as ProjectOperationResult.Success)
        .data
    assertEquals("main", init.currentBranch)
    assertTrue(init.hasInitialCommit)
    val initialCommitId = init.headCommitId!!

    // Modify existing file, add untracked file, delete a file
    val indexFile =
      projectRepo.getFilesForProject(pid).first { it.path == "index.html" }
    val originalIndex = indexFile.content.orEmpty()
    fileService.writeFile(pid, "index.html", "$originalIndex\n<!-- v2 -->\n")
    fileService.writeFile(pid, "src/notes.md", "# Release notes\nInitial notes\n")
    fileService.deleteFile(pid, "src/styles.css")

    val status = (gitService.getRepositoryState(pid) as ProjectOperationResult.Success).data
    assertEquals(GitChangeKind.MODIFIED, status.entries.first { it.path == "index.html" }.displayKind)
    assertEquals(GitChangeKind.UNTRACKED, status.entries.first { it.path == "src/notes.md" }.displayKind)
    assertEquals(GitChangeKind.DELETED, status.entries.first { it.path == "src/styles.css" }.displayKind)

    val diffs = (gitService.compareWorkingTreeToHead(pid) as ProjectOperationResult.Success).data
    assertTrue(diffs.any { it.path == "index.html" && it.addedLines >= 1 })

    // Partial staging: stage only index.html
    val partialStage =
      (gitService.stagePaths(pid, listOf("index.html")) as ProjectOperationResult.Success).data
    assertEquals(listOf("index.html"), partialStage.stagedEntries.map { it.path })
    assertTrue(partialStage.unstagedEntries.any { it.path == "src/notes.md" })

    // Empty commit message must be rejected
    val emptyCommit = gitService.commit(pid, "   ")
    assertTrue(emptyCommit is ProjectOperationResult.Error)

    // Commit staged index.html only
    val secondCommit =
      (gitService.commit(pid, "Update landing page markup") as ProjectOperationResult.Success).data
    assertEquals("Update landing page markup", secondCommit.shortMessage)

    val afterCommitState = (gitService.getRepositoryState(pid) as ProjectOperationResult.Success).data
    assertTrue(afterCommitState.stagedEntries.isEmpty())
    assertTrue(afterCommitState.unstagedEntries.any { it.path == "src/notes.md" })
    assertTrue(afterCommitState.unstagedEntries.any { it.path == "src/styles.css" })

    // Commit-to-commit diff & historical inspection
    val betweenDiff =
      (gitService.compareCommits(pid, initialCommitId, secondCommit.id) as ProjectOperationResult.Success)
        .data
    assertEquals(1, betweenDiff.size)
    assertEquals("index.html", betweenDiff.first().path)

    val historicalIndex =
      (gitService.inspectFileAtCommit(pid, initialCommitId, "index.html") as ProjectOperationResult.Success)
        .data
    assertEquals(originalIndex, historicalIndex)

    // Make unsaved/uncommitted edit to index.html, then verify restore precondition flags it & requires confirmation
    fileService.writeFile(pid, "index.html", "$originalIndex\n<!-- unsaved local edit -->\n")
    val precondition =
      (gitService.evaluateRestorePrecondition(pid, "v1", setOf("index.html"), setOf("index.html"))
        as ProjectOperationResult.Success)
        .data
    assertTrue(precondition.requiresConfirmation)
    assertTrue(precondition.hasUnsavedEditorEdits)
    assertTrue(precondition.hasUncommittedGitChanges)

    val unconfirmedRestore =
      gitService.restoreFileFromCommit(
        pid,
        initialCommitId,
        "index.html",
        unsavedTabPaths = setOf("index.html"),
        confirmed = false,
      )
    assertTrue(unconfirmedRestore is ProjectOperationResult.Error)

    // Confirmed restore with stash backup preserves uncommitted work & restores original index.html
    val restoreRes =
      (gitService.restoreFileFromCommit(
        projectId = pid,
        commitId = initialCommitId,
        path = "index.html",
        preserveDirtyInStash = true,
        confirmed = true,
      ) as ProjectOperationResult.Success).data
    assertNotNull("Expected safety stash commit ID when dirty files existed", restoreRes.backupStashCommitId)
    val restoredFile = (fileService.readFile(pid, "index.html") as ProjectOperationResult.Success).data
    assertEquals(originalIndex, restoredFile.content)

    // Unstage works even on unborn HEAD
    val unbornPid = createSampleProject("Unborn Repo")
    gitService.initRepository(unbornPid, initialBranch = "main", createInitialCommit = false)
    gitService.stageAll(unbornPid)
    val afterStage = (gitService.getRepositoryState(unbornPid) as ProjectOperationResult.Success).data
    assertTrue(afterStage.stagedEntries.isNotEmpty())
    val afterUnstage = (gitService.unstageAll(unbornPid) as ProjectOperationResult.Success).data
    assertTrue(afterUnstage.stagedEntries.isEmpty())
  }

  @Test
  fun approvedAiChangeSet_appearsAsUnstagedGitChanges_withoutAutoCommit() = runBlocking {
    val pid = createSampleProject("AI Git Integration")
    gitService.initRepository(pid, initialBranch = "main", createInitialCommit = true)
    val baselineCommits =
      (gitService.getCommitHistory(pid) as ProjectOperationResult.Success).data.size
    assertEquals(1, baselineCommits)

    val prepared =
      (projectService.changeReviewService.prepareChangeSet(
        projectId = pid,
        inputs =
          listOf(
            PreparedFileChangeInput(
              path = "ai_generated.js",
              operation = ChangeOperationType.CREATE,
              proposedContent = "console.log('AI change');\n",
            )
          ),
        summary = "Add AI helper script",
        providerName = "TestModel",
        modelId = "test-v1",
      ) as ProjectOperationResult.Success).data

    val applyReport =
      (projectService.changeReviewService.applyChangeSet(pid, prepared.id)
        as ProjectOperationResult.Success).data
    assertEquals(listOf("ai_generated.js"), applyReport.appliedPaths)

    val gitState = (gitService.getRepositoryState(pid) as ProjectOperationResult.Success).data
    assertTrue(gitState.hasUncommittedChanges)
    assertTrue(gitState.unstagedEntries.any { it.path == "ai_generated.js" })
    // Must NEVER auto-commit AI changes
    val commitsAfter = (gitService.getCommitHistory(pid) as ProjectOperationResult.Success).data
    assertEquals(1, commitsAfter.size)
  }

  @Test
  fun branchesAndMergeConflicts_supportOursTheirsCustomEditAndMarkerValidation() = runBlocking {
    val pid = createSampleProject("Conflict Repo")
    gitService.initRepository(pid, initialBranch = "main", createInitialCommit = true)

    // Branch out
    gitService.createBranch(pid, "feature/banner", checkout = true)
    fileService.writeFile(pid, "README.md", "# Project\nBanner Feature Line\n")
    gitService.stageAll(pid)
    gitService.commit(pid, "Feature banner update")

    // Switch back to main and make conflicting commit
    gitService.switchBranch(pid, "main")
    fileService.writeFile(pid, "README.md", "# Project\nMain Branch Header\n")
    gitService.stageAll(pid)
    gitService.commit(pid, "Main header update")

    val mergeOutcome =
      (gitService.mergeBranch(pid, "feature/banner") as ProjectOperationResult.Success).data
    assertTrue(mergeOutcome is GitMergeResult.Conflicts)
    val conflicts = (mergeOutcome as GitMergeResult.Conflicts).conflicts
    assertEquals(1, conflicts.size)
    val conflict = conflicts.first()
    assertEquals("README.md", conflict.path)
    assertTrue(conflict.oursContent!!.contains("Main Branch Header"))
    assertTrue(conflict.theirsContent!!.contains("Banner Feature Line"))
    assertNotNull(conflict.baseContent)

    // Custom edit with leftover markers must be rejected
    val badResolve =
      gitService.resolveConflict(
        pid,
        "README.md",
        GitConflictResolutionChoice.CUSTOM_EDIT,
        "<<<<<<< HEAD\nbroken\n=======\n>>>>>>>",
      )
    assertTrue(badResolve is ProjectOperationResult.Error)

    // Custom valid merged edit stages cleanly and allows merge commit finalization
    val resolvedState =
      (gitService.resolveConflict(
        pid,
        "README.md",
        GitConflictResolutionChoice.CUSTOM_EDIT,
        "# Project\nMain Branch Header + Banner Feature Line\n",
      ) as ProjectOperationResult.Success).data
    assertTrue(resolvedState.conflictingEntries.isEmpty())
    assertTrue(resolvedState.isMerging)

    val mergeCommit =
      (gitService.finalizeMergeCommit(pid, "Merge feature/banner cleanly")
        as ProjectOperationResult.Success).data
    assertEquals(2, mergeCommit.parentIds.size)
    val finalContent = (fileService.readFile(pid, "README.md") as ProjectOperationResult.Success).data.content
    assertTrue(finalContent!!.contains("Main Branch Header + Banner Feature Line"))
  }

  @Test
  fun githubAuth_deviceFlowPatAndHttpGitRemoteCloneFetchPullConflictAndPush() = runBlocking {
    val bareRepoDir = newTempDir("bare_remote")
    val bareRepo = FileRepositoryBuilder().setGitDir(bareRepoDir).setBare().build()
    bareRepo.create(true)
    // Seed initial commit into bare repo via temporary working clone
    val seedDir = newTempDir("seed_work")
    Git.init().setDirectory(seedDir).setInitialBranch("main").call().use { seedGit ->
      File(seedDir, "index.html").writeText("<html><body><h1>Seed v1</h1></body></html>\n")
      File(seedDir, "app.js").writeText("console.log('v1');\n")
      seedGit.add().addFilepattern(".").call()
      seedGit.commit().setAuthor("Remote Seed", "seed@example.com").setMessage("Initial seed").call()
      // Force push via bare repo receive or local remote
      val localTarget = bareRepo.directory.toURI().toString()
      seedGit.push().setRemote(localTarget).setPushAll().call()
    }
    bareRepo.exactRef("refs/heads/main")?.let { mainRef ->
      bareRepo.updateRef(Constants.HEAD).link("refs/heads/main")
    }

    var pollCount = 0
    var lastServerError: String? = null
    val expectedPat = "ghp_test_oasis_secret_token_12345"
    val expectedOAuthToken = "gho_test_device_token_98765"

    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    httpServer = server
    val port = server.address.port
    val baseUrl = "http://127.0.0.1:$port"

    server.createContext("/") { exchange ->
      try {
        val path = exchange.requestURI.path
        val query = exchange.requestURI.rawQuery.orEmpty()
        when {
          // GitHub Device Flow Step 1
          path == "/login/device/code" -> {
            exchange.requestBody.readBytes()
            val resp =
              JSONObject()
                .put("device_code", "dev_code_abc")
                .put("user_code", "ABCD-1234")
                .put("verification_uri", "$baseUrl/login/device")
                .put("expires_in", 900)
                .put("interval", 5)
                .toString()
            sendJson(exchange, 200, resp)
          }
          // GitHub Device Flow Step 2
          path == "/login/oauth/access_token" -> {
            exchange.requestBody.readBytes()
            pollCount++
            val resp =
              if (pollCount == 1) {
                JSONObject().put("error", "authorization_pending").toString()
              } else {
                JSONObject().put("access_token", expectedOAuthToken).put("scope", "repo read:user").toString()
              }
            sendJson(exchange, 200, resp)
          }
          // GitHub User Verification
          path == "/user" -> {
            exchange.requestBody.readBytes()
            val auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            if (auth == "Bearer $expectedPat" || auth == "Bearer $expectedOAuthToken") {
              val resp =
                JSONObject()
                  .put("login", "octo-oasis")
                  .put("name", "Octo Oasis")
                  .put("avatar_url", "https://avatars.example.com/u/1")
                  .toString()
              exchange.responseHeaders.add("X-OAuth-Scopes", "repo, read:user")
              sendJson(exchange, 200, resp)
            } else {
              sendJson(exchange, 401, JSONObject().put("message", "Bad credentials").toString())
            }
          }
          // GitHub User Repos
          path == "/user/repos" && exchange.requestMethod == "GET" -> {
            exchange.requestBody.readBytes()
            val arr =
              JSONArray().put(
                JSONObject()
                  .put("id", 42L)
                  .put("name", "oasis-demo")
                  .put("full_name", "octo-oasis/oasis-demo")
                  .put("owner", JSONObject().put("login", "octo-oasis"))
                  .put("description", "Loopback Git demo repo")
                  .put("private", true)
                  .put("default_branch", "main")
                  .put("clone_url", "$baseUrl/repos/oasis-demo.git")
                  .put("html_url", "$baseUrl/octo-oasis/oasis-demo")
                  .put("updated_at", "2026-11-20T00:00:00Z")
              )
            sendJson(exchange, 200, arr.toString())
          }
          // Create GitHub Repo
          path == "/user/repos" && exchange.requestMethod == "POST" -> {
            val reqJson = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            val createdName = reqJson.getString("name")
            val resp =
              JSONObject()
                .put("id", 99L)
                .put("name", createdName)
                .put("full_name", "octo-oasis/$createdName")
                .put("owner", JSONObject().put("login", "octo-oasis"))
                .put("description", reqJson.optString("description"))
                .put("private", reqJson.optBoolean("private", true))
                .put("default_branch", "main")
                .put("clone_url", "$baseUrl/repos/oasis-demo.git")
                .put("html_url", "$baseUrl/octo-oasis/$createdName")
                .put("updated_at", "2026-11-20T00:00:00Z")
            sendJson(exchange, 201, resp.toString())
          }
          // Smart HTTP Git endpoints backed by real JGit bare repository
          path == "/repos/oasis-demo.git/info/refs" -> {
            exchange.requestBody.readBytes()
            if (!hasValidBasicAuth(exchange, expectedPat)) {
              sendUnauthorized(exchange)
              return@createContext
            }
            val service = query.substringAfter("service=", "")
            val out = ByteArrayOutputStream()
            val pck = PacketLineOut(out)
            pck.writeString("# service=$service\n")
            pck.end()
            val advertiser = RefAdvertiser.PacketLineOutRefAdvertiser(pck)
            when (service) {
              "git-upload-pack" -> {
                val up = UploadPack(bareRepo)
                up.isBiDirectionalPipe = false
                up.sendAdvertisedRefs(advertiser)
                exchange.responseHeaders.add("Content-Type", "application/x-git-upload-pack-advertisement")
              }
              "git-receive-pack" -> {
                val rp = ReceivePack(bareRepo)
                rp.isBiDirectionalPipe = false
                rp.sendAdvertisedRefs(advertiser)
                exchange.responseHeaders.add("Content-Type", "application/x-git-receive-pack-advertisement")
              }
              else -> {
                val msg = "Unknown service".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(404, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
                return@createContext
              }
            }
            val bytes = out.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          path == "/repos/oasis-demo.git/git-upload-pack" -> {
            val reqBytes = readDecodedRequestBody(exchange)
            if (!hasValidBasicAuth(exchange, expectedPat)) {
              sendUnauthorized(exchange)
              return@createContext
            }
            val respOut = ByteArrayOutputStream()
            val up = UploadPack(bareRepo)
            up.isBiDirectionalPipe = false
            up.upload(reqBytes.inputStream(), respOut, null)
            val bytes = respOut.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-git-upload-pack-result")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          path == "/repos/oasis-demo.git/git-receive-pack" -> {
            val reqBytes = readDecodedRequestBody(exchange)
            if (!hasValidBasicAuth(exchange, expectedPat)) {
              sendUnauthorized(exchange)
              return@createContext
            }
            val respOut = ByteArrayOutputStream()
            val rp = ReceivePack(bareRepo)
            rp.isBiDirectionalPipe = false
            rp.receive(reqBytes.inputStream(), respOut, null)
            val bytes = respOut.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-git-receive-pack-result")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
          }
          else -> {
            exchange.requestBody.readBytes()
            val msg = "Not found".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(404, msg.size.toLong())
            exchange.responseBody.use { it.write(msg) }
          }
        }
      } catch (t: Throwable) {
        lastServerError = t.stackTraceToString()
        val errBytes = lastServerError!!.toByteArray(Charsets.UTF_8)
        exchange.sendResponseHeaders(500, errBytes.size.toLong())
        exchange.responseBody.use { it.write(errBytes) }
      }
    }
    server.start()

    // 1. Device Flow test against loopback server
    val prompt =
      (authService.startDeviceCodeFlow("client_123", authBaseUrl = baseUrl, apiBaseUrl = baseUrl)
        as ProjectOperationResult.Success).data
    assertEquals("ABCD-1234", prompt.userCode)
    val firstPoll =
      (authService.pollDeviceCodeAuthorization(prompt) as ProjectOperationResult.Success).data
    assertNull(firstPoll)
    val secondPoll =
      (authService.pollDeviceCodeAuthorization(prompt) as ProjectOperationResult.Success).data
    assertEquals("octo-oasis", secondPoll?.username)
    assertEquals(expectedOAuthToken, authService.readAccessTokenOrNull())

    // 2. Connect via Personal Access Token (overwrites active credential with expectedPat)
    val patSession =
      (authService.connectWithPersonalAccessToken(expectedPat, apiBaseUrl = baseUrl)
        as ProjectOperationResult.Success).data
    assertEquals("octo-oasis", patSession.username)
    assertEquals(expectedPat, authService.readAccessTokenOrNull())

    // Verify URL validator strips embedded credentials & enforces HTTPS except loopback HTTP
    assertTrue(GitUrlValidator.validateRemoteUrl("https://token@github.com/a/b.git").isFailure)
    assertTrue(GitUrlValidator.validateRemoteUrl("http://example.com/a/b.git").isFailure)
    assertTrue(GitUrlValidator.validateRemoteUrl("$baseUrl/repos/oasis-demo.git").isSuccess)

    // 3. List repositories from connected GitHub session
    val repos = (authService.listConnectedRepositories() as ProjectOperationResult.Success).data
    assertEquals(1, repos.size)
    assertEquals("octo-oasis/oasis-demo", repos.first().fullName)

    // 4. Clone repository into a fresh Oasis project via authenticated Smart HTTP Git
    val cloneRes =
      remoteSyncService.cloneRepositoryAsNewProject(
        rawRemoteUrl = "$baseUrl/repos/oasis-demo.git",
        requestedName = "Cloned Oasis App",
      )
    assertTrue(
      "${(cloneRes as? ProjectOperationResult.Error)?.message ?: ""}\nServerError=$lastServerError",
      cloneRes is ProjectOperationResult.Success,
    )
    val clonedProject = (cloneRes as ProjectOperationResult.Success).data
    assertEquals("main", clonedProject.activeBranch)

    // Token must NEVER appear in .git/config or Room remote binding!
    val gitConfigFile = File(gitService.gitDirFor(clonedProject.id), "config")
    assertTrue(gitConfigFile.exists())
    assertFalse(gitConfigFile.readText().contains(expectedPat))
    val binding = projectRepo.getProjectGitBinding(clonedProject.id)
    assertNotNull(binding)
    assertFalse(binding!!.remoteUrl.contains(expectedPat))

    // 5. Modify, stage, commit, and PUSH back to remote server
    fileService.writeFile(clonedProject.id, "app.js", "console.log('local_v2');\n")
    gitService.stageAll(clonedProject.id)
    gitService.commit(clonedProject.id, "Update app.js locally")
    val pushRes = (remoteSyncService.push(clonedProject.id) as ProjectOperationResult.Success).data
    assertEquals(0, pushRes.syncStatus.aheadCount)

    // 6. Simulate another collaborator pushing a conflicting commit to app.js on remote
    val peerDir = newTempDir("peer_clone")
    Git.cloneRepository()
      .setURI(bareRepo.directory.toURI().toString())
      .setDirectory(peerDir)
      .call().use { peerGit ->
        File(peerDir, "app.js").writeText("console.log('remote_collaborator_v3');\n")
        peerGit.add().addFilepattern("app.js").call()
        peerGit.commit().setAuthor("Peer", "peer@example.com").setMessage("Remote conflicting change").call()
        peerGit.push().call()
      }

    // Make a local diverging commit to app.js as well
    fileService.writeFile(clonedProject.id, "app.js", "console.log('local_diverged_v3');\n")
    gitService.stageAll(clonedProject.id)
    gitService.commit(clonedProject.id, "Local conflicting change")

    // Fetch & inspect ahead=1, behind=1
    val fetchRes = (remoteSyncService.fetch(clonedProject.id) as ProjectOperationResult.Success).data
    assertEquals(1, fetchRes.syncStatus.aheadCount)
    assertEquals(1, fetchRes.syncStatus.behindCount)

    // Pull triggers conflict detection cleanly
    val pullRes = (remoteSyncService.pull(clonedProject.id) as ProjectOperationResult.Success).data
    assertTrue(pullRes.hasConflicts)
    assertEquals("app.js", pullRes.conflicts.first().path)

    // Resolve conflict and finalize merge commit, then push!
    gitService.resolveConflict(
      clonedProject.id,
      "app.js",
      GitConflictResolutionChoice.CUSTOM_EDIT,
      "console.log('merged_v3');\n",
    )
    gitService.finalizeMergeCommit(clonedProject.id, "Merge remote collaborator update")
    val finalPush = (remoteSyncService.push(clonedProject.id) as ProjectOperationResult.Success).data
    assertEquals(0, finalPush.syncStatus.aheadCount)
    assertEquals(0, finalPush.syncStatus.behindCount)

    // Disconnect GitHub and verify token removed from vault & Room
    authService.disconnectGitHub()
    assertNull(authService.readAccessTokenOrNull())
    assertNull(authService.getSession())

    bareRepo.close()
  }

  @Test
  fun roomMigration7To8_createsGitTablesWithoutDataLoss() {
    val dbFile = newTempDir("mig_db").resolve("oasis_v7.db")
    val rawV7 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    rawV7.execSQL("CREATE TABLE IF NOT EXISTS projects (id TEXT PRIMARY KEY NOT NULL)")
    rawV7.execSQL("INSERT INTO projects (id) VALUES ('p1')")
    rawV7.version = 7
    rawV7.close()

    val config =
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbFile.absolutePath)
        .callback(
          object : SupportSQLiteOpenHelper.Callback(8) {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
            override fun onUpgrade(
              db: androidx.sqlite.db.SupportSQLiteDatabase,
              oldVersion: Int,
              newVersion: Int,
            ) {
              OasisDatabaseMigrations.MIGRATION_7_8.migrate(db)
            }
          }
        )
        .build()
    val helper = FrameworkSQLiteOpenHelperFactory().create(config)
    val migratedDb = helper.writableDatabase
    migratedDb.query("SELECT id FROM projects").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("p1", cursor.getString(0))
    }
    migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='git_author_settings'").use {
      assertTrue(it.moveToFirst())
    }
    migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='github_account_sessions'").use {
      assertTrue(it.moveToFirst())
    }
    migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='project_git_bindings'").use {
      assertTrue(it.moveToFirst())
    }
    helper.close()
  }

  private fun readDecodedRequestBody(exchange: HttpExchange): ByteArray {
    val raw = exchange.requestBody.readBytes()
    val encoding = exchange.requestHeaders.getFirst("Content-Encoding")?.lowercase().orEmpty()
    return if (encoding.contains("gzip") && raw.isNotEmpty()) {
      GZIPInputStream(raw.inputStream()).use { it.readBytes() }
    } else {
      raw
    }
  }

  private fun sendUnauthorized(exchange: HttpExchange) {
    val msg = "Unauthorized".toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("WWW-Authenticate", "Basic realm=\"OasisGit\"")
    exchange.sendResponseHeaders(401, msg.size.toLong())
    exchange.responseBody.use { it.write(msg) }
  }

  private fun sendJson(exchange: HttpExchange, code: Int, json: String) {
    val bytes = json.toByteArray(Charsets.UTF_8)
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(code, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }

  private fun hasValidBasicAuth(exchange: HttpExchange, expectedToken: String): Boolean {
    val auth = exchange.requestHeaders.getFirst("Authorization") ?: return false
    if (!auth.startsWith("Basic ")) return false
    val decoded = String(Base64.getDecoder().decode(auth.removePrefix("Basic ").trim()), Charsets.UTF_8)
    val parts = decoded.split(":", limit = 2)
    return parts.size == 2 && parts[1] == expectedToken
  }
}
