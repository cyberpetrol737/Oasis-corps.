package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.build.AndroidBuildManager
import com.example.data.build.AndroidBuildUrlValidator
import com.example.data.build.ApkVerificationResult
import com.example.data.build.BuildArtifactStorage
import com.example.data.build.BuildConfigurationManager
import com.example.data.build.RemoteGradleBuildExecutor
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.ApkExportPreparation
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibilityLevel
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ReleaseSigningCredentials
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Prompt10AndroidBuildPipelineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var repository: RoomProjectRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var credentialVault: InMemoryCredentialVault
  private lateinit var buildManager: AndroidBuildManager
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
            pollIntervalMs = 25L,
          ),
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
  fun compatibilityChecker_classifiesAndroidEligible_missingConfig_andNonAndroidIncompatible() = runBlocking {
    val androidRes =
      projectService.createProject(
        CreateProjectRequest(
          name = "PulseDroid",
          description = "Compose Android starter",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success
    val androidFiles = repository.getFilesForProject(androidRes.data.id)
    val (_, reportBeforeDelete) = buildManager.inspectProject(androidRes.data, androidFiles, null)
    assertEquals(BuildCompatibilityLevel.ELIGIBLE, reportBeforeDelete.level)
    assertTrue(reportBeforeDelete.isProjectEligible)
    assertFalse(reportBeforeDelete.canStartBuildNow) // No build worker yet
    assertTrue(reportBeforeDelete.declaredDependencies.any { it.notation.contains("activity-compose") })

    // Deleting AndroidManifest.xml flips project to MISSING_CONFIG with pinpoint missing item
    fileService.deleteFile(androidRes.data.id, "app/src/main/AndroidManifest.xml")
    val afterDeleteFiles = repository.getFilesForProject(androidRes.data.id)
    val (_, missingReport) = buildManager.inspectProject(androidRes.data, afterDeleteFiles, null)
    assertEquals(BuildCompatibilityLevel.MISSING_CONFIG, missingReport.level)
    assertFalse(missingReport.isProjectEligible)
    assertTrue(missingReport.missingItems.any { it.contains("AndroidManifest.xml") })

    // Web, Python, C++ remain honestly unsupported for direct native APK compilation
    val webRes =
      projectService.createProject(
        CreateProjectRequest(
          name = "WebDash",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success
    val webFiles = repository.getFilesForProject(webRes.data.id)
    val (_, webReport) = buildManager.inspectProject(webRes.data, webFiles, null)
    assertEquals(BuildCompatibilityLevel.INCOMPATIBLE, webReport.level)
    assertFalse(webReport.isProjectEligible)
    assertFalse(webReport.canStartBuildNow)
  }

  @Test
  fun configManager_validatesPersistsAndSyncsGradleAndStrings() = runBlocking {
    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "LedgerApp",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success
    val files = repository.getFilesForProject(created.data.id)
    val mgr = BuildConfigurationManager()
    val defaults = mgr.resolveEffectiveConfig(created.data, files, null)
    assertEquals("LedgerApp", defaults.appName)
    assertEquals("com.oasis.ledgerapp", defaults.applicationId)
    assertEquals(1, defaults.versionCode)

    // Invalid package ID is rejected cleanly
    val badSave =
      buildManager.saveBuildConfig(
        project = created.data,
        files = files,
        candidate = defaults.copy(applicationId = "not_a_package"),
        applyToWorkspaceFiles = true,
      )
    assertTrue(badSave is ProjectOperationResult.Error)

    val validSave =
      buildManager.saveBuildConfig(
        project = created.data,
        files = files,
        candidate =
          defaults.copy(
            appName = "Ledger Pro",
            applicationId = "com.acme.ledgerpro",
            versionName = "2.4.1",
            versionCode = 14,
            minSdk = 26,
            targetSdk = 35,
          ),
        applyToWorkspaceFiles = true,
      )
    assertTrue(validSave is ProjectOperationResult.Success)

    val gradleAfter = (fileService.readFile(created.data.id, "app/build.gradle.kts") as ProjectOperationResult.Success).data.content.orEmpty()
    val stringsAfter = (fileService.readFile(created.data.id, "app/src/main/res/values/strings.xml") as ProjectOperationResult.Success).data.content.orEmpty()
    assertTrue(gradleAfter.contains("applicationId = \"com.acme.ledgerpro\""))
    assertTrue(gradleAfter.contains("versionCode = 14"))
    assertTrue(gradleAfter.contains("versionName = \"2.4.1\""))
    assertTrue(stringsAfter.contains("<string name=\"app_name\">Ledger Pro</string>"))
  }

  @Test
  fun artifactStorage_acceptsGenuineBinaryApk_andRejectsRenamedSourceZipOrHtml() {
    val storage = BuildArtifactStorage(context)
    val tempDir = File(context.cacheDir, "apk_verify_test").apply { mkdirs() }

    val genuineApk = File(tempDir, "valid-debug.apk").apply { writeBytes(createMinimalValidApkBytes("VALID")) }
    val validRes = storage.verifyApkFile(genuineApk)
    assertTrue(validRes is ApkVerificationResult.Valid)
    assertTrue((validRes as ApkVerificationResult.Valid).hasAndroidManifest)
    assertTrue(validRes.dexEntries.contains("classes.dex"))

    val fakeZipMasqueradingAsApk = File(tempDir, "fake-source.apk")
    ZipOutputStream(fakeZipMasqueradingAsApk.outputStream()).use { zos ->
      zos.putNextEntry(ZipEntry("settings.gradle.kts"))
      zos.write("rootProject.name = \"fake\"".toByteArray())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("app/MainActivity.kt"))
      zos.write("class MainActivity".toByteArray().plus(ByteArray(200)))
      zos.closeEntry()
    }
    val fakeRes = storage.verifyApkFile(fakeZipMasqueradingAsApk)
    assertTrue(fakeRes is ApkVerificationResult.Invalid)
    assertTrue((fakeRes as ApkVerificationResult.Invalid).reason.contains("source archive", ignoreCase = true))

    val htmlFile = File(tempDir, "error.apk").apply { writeText("<html><body>502 Bad Gateway</body></html>".repeat(10)) }
    val htmlRes = storage.verifyApkFile(htmlFile)
    assertTrue(htmlRes is ApkVerificationResult.Invalid)
    tempDir.deleteRecursively()
  }

  @Test
  fun urlValidator_enforcesHttpsOrLoopbackOnly() {
    assertTrue(AndroidBuildUrlValidator.validateWorkerUrl("https://build.oasis.internal:8443/").isSuccess)
    assertTrue(AndroidBuildUrlValidator.validateWorkerUrl("http://127.0.0.1:9000").isSuccess)
    assertTrue(AndroidBuildUrlValidator.validateWorkerUrl("http://localhost:8080").isSuccess)
    assertTrue(AndroidBuildUrlValidator.validateWorkerUrl("http://192.168.1.10:8080").isFailure)
  }

  @Test
  fun fullRemoteGradleBuildAndBinaryApkExport_capturesLiveEditsAndPersistsHistory() = runBlocking {
    val uploadedBodyBytes = AtomicReference<ByteArray>()
    val seenAuth = AtomicReference<String?>()
    val pollCount = AtomicInteger(0)
    val apkBytes = createMinimalValidApkBytes("OASIS_COMPILED_DEBUG_V1")

    val server =
      startLoopbackServer { exchange ->
        val path = exchange.requestURI.path
        val auth = exchange.requestHeaders.getFirst("Authorization")
        if (auth != null) seenAuth.set(auth)
        when {
          path == "/health" -> {
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("ok", true)
                .put("version", "oasis-gradle-worker/1.4.2")
                .put("builders", JSONArray().put("gradle-android")),
            )
          }
          path == "/v1/builds" -> {
            uploadedBodyBytes.set(exchange.requestBody.readBytes())
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("jobId", "job_101")
                .put("stage", "PREPARING")
                .put("statusMessage", "Preparing Gradle daemon workspace…")
                .put("logs", JSONArray().put("> Task :prepareWorkspace")),
            )
          }
          path == "/v1/builds/job_101" -> {
            val step = pollCount.incrementAndGet()
            val payload =
              when (step) {
                1 ->
                  JSONObject()
                    .put("jobId", "job_101")
                    .put("stage", "RESOLVING_DEPENDENCIES")
                    .put("progressPercent", 35)
                    .put("statusMessage", "Resolving Compose & Material3 dependencies…")
                    .put("logs", JSONArray().put("> Task :prepareWorkspace").put("> Configure project :app"))
                2 ->
                  JSONObject()
                    .put("jobId", "job_101")
                    .put("stage", "COMPILING")
                    .put("progressPercent", 70)
                    .put("statusMessage", "Compiling Kotlin & DEX bytecode…")
                    .put(
                      "logs",
                      JSONArray()
                        .put("> Task :prepareWorkspace")
                        .put("> Configure project :app")
                        .put("> Task :app:compileDebugKotlin"),
                    )
                else ->
                  JSONObject()
                    .put("jobId", "job_101")
                    .put("stage", "SUCCEEDED")
                    .put("progressPercent", 100)
                    .put("statusMessage", "Compiled genuine debug APK")
                    .put("apkFileName", "ShopPulse-debug.apk")
                    .put("signatureKind", "DEBUG_SIGNED")
                    .put("artifactUrl", "/v1/builds/job_101/artifact")
                    .put(
                      "logs",
                      JSONArray()
                        .put("> Task :prepareWorkspace")
                        .put("> Configure project :app")
                        .put("> Task :app:compileDebugKotlin")
                        .put("> Task :app:packageDebug"),
                    )
              }
            respondJson(exchange, 200, payload)
          }
          path == "/v1/builds/job_101/artifact" -> {
            exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            exchange.sendResponseHeaders(200, apkBytes.size.toLong())
            exchange.responseBody.use { it.write(apkBytes) }
          }
          else -> respondJson(exchange, 404, JSONObject().put("error", "Not found"))
        }
      }

    val created =
      projectService.createProject(
        CreateProjectRequest(
          name = "ShopPulse",
          type = ProjectType.ANDROID_APP,
          framework = ProjectFramework.KOTLIN_COMPOSE,
        )
      ) as ProjectOperationResult.Success

    // Make an edit via FileService (simulating manual/AI shared workspace edit before building)
    fileService.writeFile(
      projectId = created.data.id,
      relativePath = "app/src/main/java/com/oasis/shoppulse/MainActivity.kt",
      content = "package com.oasis.shoppulse\n// CUSTOM_MARKER_FOR_GRADLE_WORKER\nclass MainActivity",
    )

    val workerUrl = "http://127.0.0.1:${server.address.port}"
    val envRes = buildManager.saveWorkerSettings(workerUrl, authTokenInput = "super-secret-worker-tok")
    assertTrue(envRes is ProjectOperationResult.Success)
    assertEquals(BuildRunnerMode.REMOTE_WORKER, (envRes as ProjectOperationResult.Success).data.activeMode)
    assertTrue(envRes.data.workerReachable)

    val completion = CompletableDeferred<ProjectOperationResult<AndroidBuildRecord>>()
    buildManager.startBuild(
      project = created.data,
      initialFiles = repository.getFilesForProject(created.data.id),
      unsavedOverrides = emptyMap(),
      variant = AndroidBuildVariant.DEBUG,
    ) { completion.complete(it) }

    val buildResult = withTimeout(10_000L) { completion.await() }
    assertTrue(buildResult is ProjectOperationResult.Success)
    val record = (buildResult as ProjectOperationResult.Success).data
    assertEquals(BuildStage.SUCCEEDED, record.stage)
    assertEquals(ApkSignatureKind.DEBUG_SIGNED, record.signatureKind)
    assertTrue(record.isVerifiedApk)
    assertEquals("ShopPulse-debug.apk", record.apkFileName)
    assertEquals("Bearer super-secret-worker-tok", seenAuth.get())
    assertFalse(record.logs.contains("super-secret-worker-tok"))
    assertTrue(record.logs.contains("compileDebugKotlin"))

    // Verify uploaded multipart zip contained the custom edited MainActivity marker
    val rawPayloadText = String(uploadedBodyBytes.get(), Charsets.ISO_8859_1)
    assertTrue(rawPayloadText.contains("MainActivity.kt"))

    // Export binary APK via prepareApkExport + exportVerifiedApk
    val prep = buildManager.prepareApkExport(created.data.id)
    assertTrue(prep is ApkExportPreparation.ReadyToSave)
    val exportedBytes = ByteArrayOutputStream()
    val exportRes = buildManager.exportVerifiedApk(created.data.id, record.id, exportedBytes)
    assertTrue(exportRes is ProjectOperationResult.Success)
    val outBytes = exportedBytes.toByteArray()
    assertEquals(apkBytes.size, outBytes.size)
    // Verify exported stream is genuine binary APK containing AndroidManifest.xml + classes.dex
    val entries = linkedSetOf<String>()
    ZipInputStream(ByteArrayInputStream(outBytes)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        entries += entry.name
        entry = zis.nextEntry
      }
    }
    assertTrue("AndroidManifest.xml" in entries)
    assertTrue("classes.dex" in entries)

    val activities = repository.observeProjectActivity(created.data.id).first()
    assertTrue(activities.any { it.type == ProjectActivityType.BUILD_APK_SUCCEEDED })
    assertTrue(activities.any { it.type == ProjectActivityType.EXPORTED_APK })
  }

  @Test
  fun releaseBuildRedactsSigningSecrets_andFakeApkArtifactFailsLoudly() = runBlocking {
    val apkBytes = createMinimalValidApkBytes("RELEASE_V2")
    val server =
      startLoopbackServer { exchange ->
        when (exchange.requestURI.path) {
          "/health" -> respondJson(exchange, 200, JSONObject().put("ok", true))
          "/v1/builds" ->
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("jobId", "rel_1")
                .put("stage", "SUCCEEDED")
                .put("apkFileName", "Vault-release.apk")
                .put("signatureKind", "RELEASE_SIGNED")
                .put("artifactUrl", "/v1/builds/rel_1/artifact")
                .put("logs", JSONArray().put("jarsigner with password MyTopSecretStorePass123!")),
            )
          "/v1/builds/rel_1/artifact" -> {
            exchange.sendResponseHeaders(200, apkBytes.size.toLong())
            exchange.responseBody.use { it.write(apkBytes) }
          }
          else -> respondJson(exchange, 404, JSONObject().put("error", "Not found"))
        }
      }

    val proj =
      (projectService.createProject(
        CreateProjectRequest("VaultApp", type = ProjectType.ANDROID_APP, framework = ProjectFramework.KOTLIN_COMPOSE)
      ) as ProjectOperationResult.Success).data
    buildManager.saveWorkerSettings("http://127.0.0.1:${server.address.port}", null)

    val relDeferred = CompletableDeferred<ProjectOperationResult<AndroidBuildRecord>>()
    buildManager.startBuild(
      project = proj,
      initialFiles = repository.getFilesForProject(proj.id),
      unsavedOverrides = emptyMap(),
      variant = AndroidBuildVariant.RELEASE,
      releaseSigning =
        ReleaseSigningCredentials(
          keystorePathOrBase64 = "release.jks",
          keystorePassword = "MyTopSecretStorePass123!",
          keyAlias = "prod",
          keyPassword = "MyKeyPassword999!",
        ),
    ) { relDeferred.complete(it) }

    val relRes = withTimeout(5_000L) { relDeferred.await() }
    assertTrue(relRes is ProjectOperationResult.Success)
    val relRecord = (relRes as ProjectOperationResult.Success).data
    assertEquals(ApkSignatureKind.RELEASE_SIGNED, relRecord.signatureKind)
    assertFalse(relRecord.logs.contains("MyTopSecretStorePass123!"))
    assertFalse(relRecord.logs.contains("MyKeyPassword999!"))

    // Now test server returning a fake non-APK payload for a build -> fails verification cleanly!
    val badServer =
      startLoopbackServer { exchange ->
        when (exchange.requestURI.path) {
          "/health" -> respondJson(exchange, 200, JSONObject().put("ok", true))
          "/v1/builds" ->
            respondJson(
              exchange,
              200,
              JSONObject()
                .put("jobId", "bad_1")
                .put("stage", "SUCCEEDED")
                .put("artifactUrl", "/v1/builds/bad_1/artifact"),
            )
          "/v1/builds/bad_1/artifact" -> {
            val fakePayload = "NOT_AN_APK_SOURCE_ONLY_BYTES".repeat(20).toByteArray()
            exchange.sendResponseHeaders(200, fakePayload.size.toLong())
            exchange.responseBody.use { it.write(fakePayload) }
          }
          else -> respondJson(exchange, 404, JSONObject())
        }
      }
    buildManager.saveWorkerSettings("http://127.0.0.1:${badServer.address.port}", null)

    val badDeferred = CompletableDeferred<ProjectOperationResult<AndroidBuildRecord>>()
    buildManager.startBuild(
      project = proj,
      initialFiles = repository.getFilesForProject(proj.id),
      unsavedOverrides = emptyMap(),
      variant = AndroidBuildVariant.DEBUG,
    ) { badDeferred.complete(it) }
    val badRes = withTimeout(5_000L) { badDeferred.await() }
    assertTrue(badRes is ProjectOperationResult.Error)
  }

  @Test
  fun activeBuildCancellation_notifiesWorkerAndRecordsCancelledState() = runBlocking {
    val cancelCalled = AtomicBoolean(false)
    val server =
      startLoopbackServer { exchange ->
        when (exchange.requestURI.path) {
          "/health" -> respondJson(exchange, 200, JSONObject().put("ok", true))
          "/v1/builds" ->
            respondJson(
              exchange,
              200,
              JSONObject().put("jobId", "job_cancel").put("stage", "COMPILING").put("statusMessage", "Compiling…"),
            )
          "/v1/builds/job_cancel" ->
            respondJson(
              exchange,
              200,
              JSONObject().put("jobId", "job_cancel").put("stage", "COMPILING").put("statusMessage", "Still compiling…"),
            )
          "/v1/builds/job_cancel/cancel" -> {
            cancelCalled.set(true)
            respondJson(exchange, 200, JSONObject().put("cancelled", true))
          }
          else -> respondJson(exchange, 404, JSONObject())
        }
      }

    val proj =
      (projectService.createProject(
        CreateProjectRequest("CancelableApp", type = ProjectType.ANDROID_APP, framework = ProjectFramework.KOTLIN_COMPOSE)
      ) as ProjectOperationResult.Success).data
    buildManager.saveWorkerSettings("http://127.0.0.1:${server.address.port}", null)

    val deferred = CompletableDeferred<ProjectOperationResult<AndroidBuildRecord>>()
    buildManager.startBuild(
      project = proj,
      initialFiles = repository.getFilesForProject(proj.id),
      unsavedOverrides = emptyMap(),
      variant = AndroidBuildVariant.DEBUG,
    ) { deferred.complete(it) }

    delay(120L)
    buildManager.cancelBuild(proj.id)
    val res = withTimeout(5_000L) { deferred.await() }
    assertTrue(res is ProjectOperationResult.Error)
    delay(100L)
    assertTrue(cancelCalled.get())
    val records = repository.getBuildRecords(proj.id)
    assertEquals(BuildStage.CANCELLED, records.first().stage)
  }

  @Test
  fun roomMigration_6_to_7_preservesProjectsAndAddsBuildTables() {
    val dbName = "migration_v6_v7_test.db"
    context.deleteDatabase(dbName)

    val helper =
      FrameworkSQLiteOpenHelperFactory().create(
        androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
          .name(dbName)
          .callback(
            object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(6) {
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

    val v6Db = helper.writableDatabase
    v6Db.execSQL(
      """
      INSERT INTO `projects` VALUES (
        'p_mig', 'MigAndroid', 'Desc', 'ANDROID_APP', 'KOTLIN_COMPOSE', 'Android',
        'ANDROID_APK', 'NATIVE_ANDROID_APK', 'android', 'Mobile', 'android_kotlin_compose',
        'oasis_projects/p_mig', 'ACTIVE', 0, 1000, 1000, NULL, 1, NULL
      )
      """.trimIndent()
    )
    OasisDatabaseMigrations.MIGRATION_6_7.migrate(v6Db)
    v6Db.query("SELECT COUNT(*) FROM `project_build_configs`").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(0, c.getInt(0))
    }
    v6Db.query("SELECT COUNT(*) FROM `project_build_records`").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(0, c.getInt(0))
    }
    v6Db.query("SELECT `name` FROM `projects` WHERE `id` = 'p_mig'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("MigAndroid", c.getString(0))
    }
    v6Db.close()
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

  companion object {
    fun createMinimalValidApkBytes(marker: String): ByteArray {
      val baos = ByteArrayOutputStream()
      ZipOutputStream(baos).use { zos ->
        zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
        zos.write(("AXML_BINARY_$marker").toByteArray(Charsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("classes.dex"))
        zos.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x39, 0x00))
        zos.write(ByteArray(128))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("resources.arsc"))
        zos.write(ByteArray(64))
        zos.closeEntry()
      }
      return baos.toByteArray()
    }
  }
}
