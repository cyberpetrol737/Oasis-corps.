package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.build.ApkVerificationResult
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.RemoteGradleBuildExecutor
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.publishing.DeploymentSafetyChecker
import com.example.data.publishing.ProjectPublishingService
import com.example.data.publishing.PwaReadinessChecker
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildStage
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentStage
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.GitWorkingTreeEntry
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.ProjectType
import com.example.domain.model.PublishingCallerContext
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.ReleaseType
import com.example.domain.model.SafetyCheckSeverity
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [36])
class Prompt15PublishingEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var repository: RoomProjectRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var credentialVault: InMemoryCredentialVault
  private lateinit var buildManager: AndroidBuildManager
  private lateinit var publishingService: ProjectPublishingService
  private val servers = mutableListOf<HttpServer>()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    repository = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    projectService = ProjectService(repository, fileService)
    credentialVault = InMemoryCredentialVault()
    buildManager =
      AndroidBuildManager(
        context = context,
        projectService = projectService,
        credentialVault = credentialVault,
        executionBackend =
          RemoteGradleBuildExecutor(
            artifactStorage = BuildArtifactStorage(context),
            archiveService = projectService.archiveService,
          ),
      )
    publishingService =
      ProjectPublishingService(
        projectService = projectService,
        buildManager = buildManager,
        gitService =
          com.example.data.git.GitRepositoryService(repository, fileService),
        credentialVault = credentialVault,
        diagnosticsEngine = ProjectDiagnosticsEngine(),
        pwaChecker = PwaReadinessChecker(),
        safetyChecker = DeploymentSafetyChecker(),
      )
  }

  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
    db.close()
    File(context.filesDir, "oasis_projects").deleteRecursively()
    File(context.filesDir, "oasis_builds").deleteRecursively()
  }

  @Test
  fun projectTypeClassification_assignsAuthenticPublishingMethods() = runBlocking {
    val android =
      (projectService.createProject(
        CreateProjectRequest("DroidApp", type = ProjectType.ANDROID_APP, framework = ProjectFramework.KOTLIN_COMPOSE)
      ) as ProjectOperationResult.Success).data
    val web =
      (projectService.createProject(
        CreateProjectRequest("WebSite", type = ProjectType.WEBSITE, framework = ProjectFramework.STATIC_SITE)
      ) as ProjectOperationResult.Success).data
    val python =
      (projectService.createProject(
        CreateProjectRequest("PyTool", type = ProjectType.PYTHON, framework = ProjectFramework.PYTHON_SCRIPT)
      ) as ProjectOperationResult.Success).data
    val webGame =
      (projectService.createProject(
        CreateProjectRequest("CanvasGame", type = ProjectType.GAME, framework = ProjectFramework.WEB_GAME)
      ) as ProjectOperationResult.Success).data

    val androidSupport = publishingService.determinePublishingSupport(android)
    assertTrue(androidSupport.supportsAndroidApk)
    assertFalse(androidSupport.supportsWebDeployment)
    assertEquals(
      listOf(PublishingMethod.ANDROID_APK_RELEASE, PublishingMethod.SOURCE_ARCHIVE_ZIP),
      androidSupport.supportedMethods,
    )

    val webSupport = publishingService.determinePublishingSupport(web)
    assertTrue(webSupport.supportsWebDeployment)
    assertTrue(webSupport.supportsPwa)
    assertFalse(webSupport.supportsAndroidApk)

    val pySupport = publishingService.determinePublishingSupport(python)
    assertEquals(listOf(PublishingMethod.SOURCE_ARCHIVE_ZIP), pySupport.supportedMethods)

    val gameSupport = publishingService.determinePublishingSupport(webGame)
    assertTrue(gameSupport.supportsWebDeployment)
    assertTrue(gameSupport.supportsPwa)
  }

  @Test
  fun pwaReadinessChecker_detectsGapsAndValidatesCompletePwaFiles() = runBlocking {
    val web =
      (projectService.createProject(
        CreateProjectRequest("PwaApp", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      ) as ProjectOperationResult.Success).data

    val projectDir = fileService.projectDirectory(web.id)
    val initialFiles = repository.getFilesForProject(web.id)
    val cfg =
      ProjectPublishingConfig(
        projectId = web.id,
        preferredMethod = PublishingMethod.PWA_HOSTING,
        selectedProviderKind = PublishingProviderKind.NETLIFY,
        targetSiteOrRepo = "site-123",
      )

    val checker = PwaReadinessChecker()
    val incomplete = checker.inspect(web, projectDir, initialFiles, emptyMap(), cfg)
    assertTrue(incomplete.isApplicable)
    assertFalse(incomplete.isInstallableReady)
    assertTrue(incomplete.missingItems.isNotEmpty())

    fileService.createFile(web.id, "icons/icon-192.png", "png192")
    fileService.createFile(web.id, "icons/icon-512.png", "png512")
    fileService.createFile(
      web.id,
      "manifest.webmanifest",
      """
      {
        "name": "PwaApp",
        "short_name": "PwaApp",
        "start_url": "/",
        "display": "standalone",
        "icons": [
          {"src": "/icons/icon-192.png", "sizes": "192x192", "type": "image/png"},
          {"src": "/icons/icon-512.png", "sizes": "512x512", "type": "image/png"}
        ]
      }
      """.trimIndent(),
    )
    fileService.createFile(
      web.id,
      "sw.js",
      """
      self.addEventListener('install', (e) => e.waitUntil(caches.open('oasis-v1')));
      self.addEventListener('fetch', (e) => e.respondWith(caches.match(e.request)));
      """.trimIndent(),
    )
    fileService.writeFile(
      web.id,
      "index.html",
      """
      <!doctype html>
      <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <link rel="manifest" href="/manifest.webmanifest">
          <title>PwaApp</title>
        </head>
        <body>
          <h1>PwaApp</h1>
          <script>navigator.serviceWorker.register('/sw.js');</script>
        </body>
      </html>
      """.trimIndent(),
    )

    val completeFiles = repository.getFilesForProject(web.id)
    val complete = checker.inspect(web, projectDir, completeFiles, emptyMap(), cfg)
    assertTrue(complete.isInstallableReady)
    assertTrue(complete.offlineReady)
    assertTrue(complete.httpsReady)
    assertEquals(0, complete.missingItems.size)
  }

  @Test
  fun safetyChecker_blocksHardcodedSecretsAndGitConflicts() = runBlocking {
    val web =
      (projectService.createProject(
        CreateProjectRequest("SafeSite", type = ProjectType.WEBSITE, framework = ProjectFramework.STATIC_SITE)
      ) as ProjectOperationResult.Success).data

    fileService.writeFile(
      web.id,
      "index.html",
      "<html><body><script>const k = 'ghp_1234567890abcdefghijklmnopqrstuvwx';</script></body></html>",
    )
    val files = repository.getFilesForProject(web.id)

    val (secretReport, _) =
      publishingService.evaluatePwaAndSafety(
        project = web,
        savedFiles = files,
        unsavedOverrides = emptyMap(),
        config = null,
        hostingAccounts = emptyList(),
        hasGitHubSessionFallback = false,
        envVariables = emptyList(),
        gitState = GitRepositoryState(),
        androidCompatibility = null,
        latestVerifiedBuild = null,
        isApkFreshForSnapshot = false,
        knownSecrets = emptyList(),
      )
    assertTrue(secretReport.hasBlockers)
    assertTrue(secretReport.exposedSecretCount >= 1)

    // Fix secret, add unresolved git conflict -> must still block
    fileService.writeFile(web.id, "index.html", "<html><body><h1>Clean</h1></body></html>")
    val cleanFiles = repository.getFilesForProject(web.id)
    val (conflictReport, _) =
      publishingService.evaluatePwaAndSafety(
        project = web,
        savedFiles = cleanFiles,
        unsavedOverrides = emptyMap(),
        config = null,
        hostingAccounts = emptyList(),
        hasGitHubSessionFallback = false,
        envVariables = emptyList(),
        gitState =
          GitRepositoryState(
            isInitialized = true,
            currentBranch = "main",
            entries = listOf(GitWorkingTreeEntry(path = "index.html", hasConflict = true)),
          ),
        androidCompatibility = null,
        latestVerifiedBuild = null,
        isApkFreshForSnapshot = false,
        knownSecrets = emptyList(),
      )
    assertTrue(conflictReport.hasBlockers)
    assertTrue(
      conflictReport.checks.any {
        it.id == "git_conflicts" && it.severity == SafetyCheckSeverity.BLOCKER
      }
    )
  }

  @Test
  fun envVariables_isolateEnvironmentsAndStoreSecretsOnlyInVault() = runBlocking {
    val web =
      (projectService.createProject(
        CreateProjectRequest("EnvSite", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      ) as ProjectOperationResult.Success).data

    val devRes =
      publishingService.saveEnvVariable(
        projectId = web.id,
        environment = DeploymentEnvironment.DEVELOPMENT,
        key = "DEV_API_SECRET",
        value = "dev-top-secret-998877",
        isSecret = true,
      ) as ProjectOperationResult.Success
    assertNull(devRes.data.plainValue)
    assertTrue(devRes.data.isSecret)

    publishingService.saveEnvVariable(
      projectId = web.id,
      environment = DeploymentEnvironment.PRODUCTION,
      key = "PUBLIC_BASE_URL",
      value = "https://api.prod.example",
      isSecret = false,
    )

    val storedRows = repository.getEnvVariables(web.id)
    val devRow = storedRows.first { it.key == "DEV_API_SECRET" }
    assertNull(devRow.plainValue)
    assertEquals("dev-top-secret-998877", credentialVault.readApiKey(devRow.credentialId!!))

    val prodMap =
      publishingService.resolveEnvironmentVariablesMap(web.id, DeploymentEnvironment.PRODUCTION)
    assertEquals(mapOf("PUBLIC_BASE_URL" to "https://api.prod.example"), prodMap)
    assertFalse("DEV_API_SECRET" in prodMap)
  }

  @Test
  fun customWorkerDeploy_requiresAuthorization_uploadsFilesExcludingDotEnv_andRecordsRelease() =
    runBlocking {
      val web =
        (projectService.createProject(
          CreateProjectRequest("DeploySite", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
        ) as ProjectOperationResult.Success).data
      fileService.createFile(web.id, ".env", "LOCAL_SECRET=must_not_upload")
      fileService.createFile(web.id, "dist/index.html", "<!doctype html><html><body><h1>Dist</h1></body></html>")

      val capturedEnv = AtomicReference<JSONObject?>()
      val capturedFiles = AtomicReference<List<String>>(emptyList())
      val pollCounter = AtomicInteger(0)

      val server =
        startLoopbackServer { exchange ->
          val path = exchange.requestURI.path
          when {
            exchange.requestMethod == "GET" && path == "/health" -> {
              respondJson(exchange, 200, JSONObject().put("workerName", "Local Oasis Worker"))
            }
            exchange.requestMethod == "POST" && path == "/v1/deploys" -> {
              val body = JSONObject(exchange.requestBody.bufferedReader().readText())
              capturedEnv.set(body.optJSONObject("env"))
              val filesArr = body.optJSONArray("files") ?: JSONArray()
              val paths = mutableListOf<String>()
              for (i in 0 until filesArr.length()) {
                paths += filesArr.getJSONObject(i).getString("path")
              }
              capturedFiles.set(paths)
              respondJson(
                exchange,
                200,
                JSONObject()
                  .put("id", "wrk_dep_1")
                  .put("stage", "BUILDING")
                  .put("progressPercent", 50)
                  .put("logs", JSONArray().put("Received upload").put("Building site")),
              )
            }
            exchange.requestMethod == "GET" && path == "/v1/deploys/wrk_dep_1" -> {
              val n = pollCounter.incrementAndGet()
              if (n == 1) {
                respondJson(
                  exchange,
                  200,
                  JSONObject()
                    .put("id", "wrk_dep_1")
                    .put("stage", "SUCCESSFUL")
                    .put("progressPercent", 100)
                    .put("publishedUrl", "https://deploysite.oasis.example")
                    .put("logs", JSONArray().put("Received upload").put("Published live")),
                )
              } else {
                respondJson(exchange, 404, JSONObject().put("error", "not found"))
              }
            }
            else -> respondJson(exchange, 404, JSONObject().put("error", "unknown"))
          }
        }
      val workerUrl = "http://127.0.0.1:${server.address.port}"

      val accRes =
        publishingService.connectAndSaveHostingAccount(
          providerKind = PublishingProviderKind.CUSTOM_WEBHOOK_WORKER,
          label = "Worker 1",
          apiBaseUrl = workerUrl,
          rawToken = "worker-secret-token-xyz",
        ) as ProjectOperationResult.Success

      publishingService.saveEnvVariable(
        projectId = web.id,
        environment = DeploymentEnvironment.DEVELOPMENT,
        key = "DEV_ONLY_TOKEN",
        value = "dev-secret-never-prod",
        isSecret = true,
      )
      publishingService.saveEnvVariable(
        projectId = web.id,
        environment = DeploymentEnvironment.PRODUCTION,
        key = "PROD_FLAG",
        value = "enabled",
        isSecret = false,
      )

      val files = repository.getFilesForProject(web.id)

      // Verify publishing '.' with an exposed .env file inside public output is blocked by safety gate
      val unsafeReport =
        publishingService.evaluatePwaAndSafety(
          project = web,
          savedFiles = files,
          unsavedOverrides = emptyMap(),
          config =
            ProjectPublishingConfig(
              projectId = web.id,
              preferredMethod = PublishingMethod.WEB_HOSTING,
              selectedEnvironment = DeploymentEnvironment.PRODUCTION,
              selectedProviderKind = PublishingProviderKind.CUSTOM_WEBHOOK_WORKER,
              selectedHostingAccountId = accRes.data.id,
              targetSiteOrRepo = workerUrl,
              outputDirectory = ".",
            ),
          hostingAccounts = listOf(accRes.data),
          hasGitHubSessionFallback = false,
          envVariables = emptyList(),
          gitState = GitRepositoryState(),
          androidCompatibility = null,
          latestVerifiedBuild = null,
          isApkFreshForSnapshot = false,
          knownSecrets = emptyList(),
        ).first
      assertTrue(unsafeReport.hasBlockers)

      publishingService.savePublishingConfig(
        web,
        ProjectPublishingConfig(
          projectId = web.id,
          preferredMethod = PublishingMethod.WEB_HOSTING,
          selectedEnvironment = DeploymentEnvironment.PRODUCTION,
          selectedProviderKind = PublishingProviderKind.CUSTOM_WEBHOOK_WORKER,
          selectedHostingAccountId = accRes.data.id,
          targetSiteOrRepo = workerUrl,
          outputDirectory = "dist",
        ),
      )

      // 1. Unauthorized caller MUST be rejected
      val deniedFuture = CompletableFuture<ProjectOperationResult<DeploymentRecord>>()
      publishingService.authorizeAndDeployWeb(
        project = web,
        savedFiles = files,
        unsavedOverrides = emptyMap(),
        caller = PublishingCallerContext("future_team_role", "release_bot", userExplicitlyAuthorized = false),
        gitState = GitRepositoryState(),
      ) { deniedFuture.complete(it) }
      val deniedRes = deniedFuture.get(5, TimeUnit.SECONDS)
      assertTrue(deniedRes is ProjectOperationResult.Error)

      // 2. Authorized user deploy succeeds cleanly from dist/
      val okFuture = CompletableFuture<ProjectOperationResult<DeploymentRecord>>()
      publishingService.authorizeAndDeployWeb(
        project = web,
        savedFiles = files,
        unsavedOverrides = emptyMap(),
        caller = PublishingCallerContext("user_workspace", "owner", userExplicitlyAuthorized = true),
        gitState = GitRepositoryState(isInitialized = true, currentBranch = "main", headShortId = "abc1234"),
        knownSecrets = listOf("worker-secret-token-xyz", "dev-secret-never-prod"),
      ) { okFuture.complete(it) }
      val okRes = okFuture.get(15, TimeUnit.SECONDS) as ProjectOperationResult.Success
      assertEquals(DeploymentStage.SUCCESSFUL, okRes.data.stage)
      assertEquals("https://deploysite.oasis.example", okRes.data.publishedUrl)
      assertFalse(".env" in capturedFiles.get())
      assertTrue("index.html" in capturedFiles.get())
      assertEquals("enabled", capturedEnv.get()?.optString("PROD_FLAG"))
      assertFalse(capturedEnv.get()?.has("DEV_ONLY_TOKEN") == true)

      val releases = repository.getReleases(web.id)
      assertEquals(1, releases.size)
      assertEquals(ReleaseType.WEB_DEPLOYMENT, releases.first().releaseType)
      assertEquals("https://deploysite.oasis.example", releases.first().publishedUrl)
      assertEquals("abc1234", releases.first().gitCommitShortHash)

      val activities = repository.observeProjectActivity(web.id).first()
      assertTrue(activities.any { it.type == ProjectActivityType.WEB_DEPLOYED })
    }

  @Test
  fun netlifyAndVercelAdapters_executeRealProtocolEndpointsOverHttp() = runBlocking {
    val netlifyUploadedPaths = mutableListOf<String>()
    val netlifyServer =
      startLoopbackServer { exchange ->
        val path = exchange.requestURI.path
        when {
          exchange.requestMethod == "GET" && path == "/user" ->
            respondJson(exchange, 200, JSONObject().put("email", "dev@oasis.app"))
          exchange.requestMethod == "POST" && path == "/sites/my-site/deploys" -> {
            val reqJson = JSONObject(exchange.requestBody.bufferedReader().readText())
            val filesObj = reqJson.getJSONObject("files")
            val indexDigest = filesObj.getString("/index.html")
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("id", "nl_123")
                .put("state", "uploading")
                .put("required", JSONArray().put(indexDigest)),
            )
          }
          exchange.requestMethod == "PUT" && path.startsWith("/deploys/nl_123/files/") -> {
            netlifyUploadedPaths += path.removePrefix("/deploys/nl_123/files/")
            respondJson(exchange, 200, JSONObject().put("ok", true))
          }
          exchange.requestMethod == "GET" && path == "/deploys/nl_123" ->
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("id", "nl_123")
                .put("state", "ready")
                .put("deploy_ssl_url", "https://my-site.netlify.app"),
            )
          else -> respondJson(exchange, 404, JSONObject())
        }
      }

    val web =
      (projectService.createProject(
        CreateProjectRequest("NlProj", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
      ) as ProjectOperationResult.Success).data
    val nlBase = "http://127.0.0.1:${netlifyServer.address.port}"
    val nlAcc =
      (publishingService.connectAndSaveHostingAccount(
        providerKind = PublishingProviderKind.NETLIFY,
        label = "Netlify Test",
        apiBaseUrl = nlBase,
        rawToken = "nl_pat_12345678",
      ) as ProjectOperationResult.Success).data

    publishingService.savePublishingConfig(
      web,
      ProjectPublishingConfig(
        projectId = web.id,
        preferredMethod = PublishingMethod.WEB_HOSTING,
        selectedEnvironment = DeploymentEnvironment.PRODUCTION,
        selectedProviderKind = PublishingProviderKind.NETLIFY,
        selectedHostingAccountId = nlAcc.id,
        targetSiteOrRepo = "my-site",
      ),
    )

    val nlFuture = CompletableFuture<ProjectOperationResult<DeploymentRecord>>()
    publishingService.authorizeAndDeployWeb(
      project = web,
      savedFiles = repository.getFilesForProject(web.id),
      unsavedOverrides = emptyMap(),
      caller = PublishingCallerContext("user_workspace", "user", true),
      gitState = GitRepositoryState(),
    ) { nlFuture.complete(it) }
    val nlOut = nlFuture.get(15, TimeUnit.SECONDS) as ProjectOperationResult.Success
    assertEquals("https://my-site.netlify.app", nlOut.data.publishedUrl)
    assertTrue("index.html" in netlifyUploadedPaths)

    // Vercel protocol verification
    val vercelServer =
      startLoopbackServer { exchange ->
        val path = exchange.requestURI.path
        when {
          exchange.requestMethod == "GET" && path == "/v2/user" ->
            respondJson(exchange, 200, JSONObject().put("user", JSONObject().put("username", "oasis-dev")))
          exchange.requestMethod == "POST" && path == "/v13/deployments" ->
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("id", "dpl_v1")
                .put("readyState", "READY")
                .put("url", "nlproj.vercel.app"),
            )
          else -> respondJson(exchange, 404, JSONObject())
        }
      }
    val vcBase = "http://127.0.0.1:${vercelServer.address.port}"
    val vcAcc =
      (publishingService.connectAndSaveHostingAccount(
        providerKind = PublishingProviderKind.VERCEL,
        label = "Vercel Test",
        apiBaseUrl = vcBase,
        rawToken = "vc_token_123456",
      ) as ProjectOperationResult.Success).data
    publishingService.savePublishingConfig(
      web,
      ProjectPublishingConfig(
        projectId = web.id,
        preferredMethod = PublishingMethod.WEB_HOSTING,
        selectedEnvironment = DeploymentEnvironment.PRODUCTION,
        selectedProviderKind = PublishingProviderKind.VERCEL,
        selectedHostingAccountId = vcAcc.id,
        targetSiteOrRepo = "nlproj",
      ),
    )
    val vcFuture = CompletableFuture<ProjectOperationResult<DeploymentRecord>>()
    publishingService.authorizeAndDeployWeb(
      project = web,
      savedFiles = repository.getFilesForProject(web.id),
      unsavedOverrides = emptyMap(),
      caller = PublishingCallerContext("user_workspace", "user", true),
      gitState = GitRepositoryState(),
    ) { vcFuture.complete(it) }
    val vcOut = vcFuture.get(15, TimeUnit.SECONDS) as ProjectOperationResult.Success
    assertEquals("https://nlproj.vercel.app", vcOut.data.publishedUrl)
  }

  @Test
  fun androidApkRelease_andSourceZipRelease_storeVerifiedArtifactsHonestly() = runBlocking {
    val android =
      (projectService.createProject(
        CreateProjectRequest("DroidRel", type = ProjectType.ANDROID_APP, framework = ProjectFramework.KOTLIN_COMPOSE)
      ) as ProjectOperationResult.Success).data

    val storage = BuildArtifactStorage(context)
    val apkBytes = Prompt10AndroidBuildPipelineTest.createMinimalValidApkBytes("DroidRel")
    val apkFile = storage.allocateArtifactFile(android.id, "bld_verified_1", "DroidRel-debug.apk")
    apkFile.writeBytes(apkBytes)
    val verified = storage.verifyApkFile(apkFile) as ApkVerificationResult.Valid

    repository.saveBuildRecord(
      AndroidBuildRecord(
        id = "bld_verified_1",
        projectId = android.id,
        variant = AndroidBuildVariant.DEBUG,
        signatureKind = ApkSignatureKind.DEBUG_SIGNED,
        stage = BuildStage.SUCCEEDED,
        applicationId = "com.oasis.droidrel",
        versionName = "1.2.0",
        versionCode = 12,
        apkFileName = apkFile.name,
        artifactPath = apkFile.absolutePath,
        apkSizeBytes = verified.sizeBytes,
        apkSha256 = verified.sha256,
        isVerifiedApk = true,
        startedAtEpochMs = System.currentTimeMillis() - 1000L,
        finishedAtEpochMs = System.currentTimeMillis(),
      )
    )

    val relRes =
      publishingService.createAndroidApkRelease(
        project = android,
        buildRecordId = "bld_verified_1",
        releaseName = "DroidRel Beta 1",
        releaseNotes = "Compiled and verified debug APK.",
        gitState = GitRepositoryState(isInitialized = true, currentBranch = "main", headShortId = "deadbeef"),
        caller = PublishingCallerContext("user_workspace", "owner", true),
      ) as ProjectOperationResult.Success

    // Debug APK MUST be recorded honestly as ANDROID_DEBUG_APK, never RELEASE_APK
    assertEquals(ReleaseType.ANDROID_DEBUG_APK, relRes.data.releaseType)
    assertEquals(verified.sha256, relRes.data.artifactSha256)
    assertEquals("deadbeef", relRes.data.gitCommitShortHash)

    // Source ZIP exports a genuine .zip and records SOURCE_ZIP_ARCHIVE
    val zipOut = ByteArrayOutputStream()
    val zipRel =
      publishingService.exportAndRecordSourceZipRelease(
        project = android,
        outputStream = zipOut,
        fileName = "droidrel.zip",
        releaseNotes = "Source snapshot.",
        gitState = GitRepositoryState(),
        caller = PublishingCallerContext("user_workspace", "owner", true),
      ) as ProjectOperationResult.Success
    assertEquals(ReleaseType.SOURCE_ZIP_ARCHIVE, zipRel.data.releaseType)

    val entries = mutableListOf<String>()
    ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
      while (true) {
        val e = zis.nextEntry ?: break
        entries += e.name
      }
    }
    assertTrue(entries.any { it.contains("AndroidManifest.xml") })
  }

  @Test
  fun migration11To12_preservesExistingProjectsAndCreatesPublishingTables() {
    val dbName = "prompt15_mig_test.db"
    context.deleteDatabase(dbName)
    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(11) {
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

    val v11Db = helper.writableDatabase
    v11Db.execSQL(
      """
      INSERT INTO `projects` VALUES (
        'p_v11', 'LegacyWeb', 'Desc', 'WEB_APP', 'VANILLA_WEB', 'Browser',
        'WEB_BUNDLE', 'WEB_WRAPPER_CANDIDATE', 'web', 'Web', 'web_vanilla_starter',
        'oasis_projects/p_v11', 'ACTIVE', 0, 1000, 1000, NULL, 1, NULL
      )
      """.trimIndent()
    )
    OasisDatabaseMigrations.MIGRATION_11_12.migrate(v11Db)

    listOf(
      "hosting_accounts",
      "project_publishing_configs",
      "project_env_vars",
      "project_deployments",
      "project_releases",
    ).forEach { table ->
      v11Db.query("SELECT COUNT(*) FROM `$table`").use { c ->
        assertTrue(c.moveToFirst())
        assertEquals(0, c.getInt(0))
      }
    }
    v11Db.query("SELECT `name` FROM `projects` WHERE `id` = 'p_v11'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("LegacyWeb", c.getString(0))
    }
    v11Db.close()
    context.deleteDatabase(dbName)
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
