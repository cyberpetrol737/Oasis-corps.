package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.local.OasisDatabaseMigrations
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.storage.RoomProjectRepository
import com.example.data.workspace.WorkspaceDiffEngine
import com.example.data.workspace.WorkspaceToolCall
import com.example.data.workspace.WorkspaceToolName
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DiffLineType
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class Prompt6WorkspaceInfrastructureTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var repository: RoomProjectRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService

  @OptIn(ExperimentalCoroutinesApi::class)
  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    repository = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    projectService = ProjectService(repository, fileService, ProjectArchiveService())
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v3_v4_test.db").delete()
    Dispatchers.resetMain()
  }

  @Test
  fun `workspace file gateway supports all scoped operations and rejects traversal or cross project access`() =
    runTest {
      val projectA =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Project Alpha",
            description = "Primary workspace",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data
      val projectB =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Project Beta",
            description = "Isolated peer",
            type = ProjectType.PYTHON,
            framework = ProjectFramework.PYTHON_STANDARD,
          )
        ) as ProjectOperationResult.Success)
          .data

      val gatewayA = projectService.fileGatewayFor(projectA.id)
      val gatewayB = projectService.fileGatewayFor(projectB.id)

      // 1. Inspect sanitized config (no host paths, matching projectA only)
      val configA = (gatewayA.inspectProjectConfig() as ProjectOperationResult.Success).data
      assertEquals(projectA.id, configA.projectId)
      assertEquals("Project Alpha", configA.name)
      assertEquals(ProjectType.WEB_APP, configA.type)

      // 2. Create directory & file inside Project Alpha
      assertTrue(gatewayA.createDirectory("src/components") is ProjectOperationResult.Success)
      assertTrue(
        gatewayA.createFile("src/components/header.js", "export const title = 'Alpha';")
          is ProjectOperationResult.Success
      )

      // Project Beta's gateway cannot see Project Alpha's file
      assertTrue(gatewayB.readFile("src/components/header.js") is ProjectOperationResult.Error)
      val listB = (gatewayB.listAllFiles() as ProjectOperationResult.Success).data
      assertFalse(listB.any { it.path.contains("header.js") })

      // 3. Edit, read, rename, move, list, delete inside Project Alpha
      assertTrue(
        gatewayA.editFile("src/components/header.js", "export const title = 'Alpha v2';")
          is ProjectOperationResult.Success
      )
      val readAfterEdit = (gatewayA.readFile("src/components/header.js") as ProjectOperationResult.Success).data
      assertTrue(readAfterEdit.content.orEmpty().contains("Alpha v2"))

      // Edit refuses non-existent files (must use createFile)
      assertTrue(gatewayA.editFile("src/missing.js", "x") is ProjectOperationResult.Error)

      val renamed =
        (gatewayA.renameFile("src/components/header.js", "nav.js") as ProjectOperationResult.Success).data
      assertEquals("src/components/nav.js", renamed.path)

      val moved =
        (gatewayA.moveFile("src/components/nav.js", "src/nav.js") as ProjectOperationResult.Success).data
      assertEquals("src/nav.js", moved.path)

      val srcChildren = (gatewayA.listFiles("src") as ProjectOperationResult.Success).data
      assertTrue(srcChildren.any { it.path == "src/nav.js" })

      assertTrue(gatewayA.deleteFile("src/nav.js") is ProjectOperationResult.Success)
      assertTrue(gatewayA.readFile("src/nav.js") is ProjectOperationResult.Error)

      // Traversal paths rejected at gateway boundary
      assertTrue(gatewayA.readFile("../${projectB.id}/main.py") is ProjectOperationResult.Error)
      assertTrue(gatewayA.createFile("/etc/hosts", "bad") is ProjectOperationResult.Error)
      assertTrue(gatewayA.deleteFile("../../escape") is ProjectOperationResult.Error)
    }

  @Test
  fun `diff engine and change review support partial apply, reject, disk conflict, and unsaved editor conflict`() =
    runTest {
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Diff Review App",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data

      // SHA-256 distinguishes null vs empty vs text
      assertNotEquals(WorkspaceDiffEngine.sha256(null), WorkspaceDiffEngine.sha256(""))
      assertNotEquals(WorkspaceDiffEngine.sha256("a"), WorkspaceDiffEngine.sha256("b"))

      // Diff computes context, added, and removed lines cleanly
      val diff = WorkspaceDiffEngine.computeLineDiff("line1\nline2", "line1\nline2_updated\nline3")
      assertTrue(diff.any { it.type == DiffLineType.CONTEXT && it.content == "line1" })
      assertTrue(diff.any { it.type == DiffLineType.REMOVED && it.content == "line2" })
      assertTrue(diff.any { it.type == DiffLineType.ADDED && it.content == "line2_updated" })
      assertTrue(diff.any { it.type == DiffLineType.ADDED && it.content == "line3" })

      // Prepare invalid paths rejected
      assertTrue(
        projectService.changeReviewService.prepareChangeSet(
          projectId = project.id,
          inputs = listOf(PreparedFileChangeInput("../bad.txt", ChangeOperationType.CREATE, "nope")),
          summary = "Bad path",
        ) is ProjectOperationResult.Error
      )

      // Prepare valid multi-file change set: modify index.html, create src/new_util.js, rejectable src/skip.js
      val changeSet =
        (projectService.changeReviewService.prepareChangeSet(
          projectId = project.id,
          inputs =
            listOf(
              PreparedFileChangeInput(
                path = "index.html",
                operation = ChangeOperationType.MODIFY,
                proposedContent = "<!doctype html><html><body><h1>Reviewed</h1></body></html>",
              ),
              PreparedFileChangeInput(
                path = "src/new_util.js",
                operation = ChangeOperationType.CREATE,
                proposedContent = "export const ok = true;",
              ),
              PreparedFileChangeInput(
                path = "src/skip.js",
                operation = ChangeOperationType.CREATE,
                proposedContent = "// reject me",
              ),
            ),
          summary = "Multi-file refactor",
          providerName = "TestGateway",
          modelId = "model-a",
        ) as ProjectOperationResult.Success)
          .data

      assertEquals(ChangeSetStatus.PENDING, changeSet.status)
      assertEquals(3, changeSet.entries.size)
      assertEquals(ChangeOperationType.MODIFY, changeSet.entries[0].operation)
      assertEquals(ChangeOperationType.CREATE, changeSet.entries[1].operation)

      // Reject src/skip.js individually
      val afterReject =
        (projectService.changeReviewService.rejectSingleFileChange(
          project.id,
          changeSet.id,
          "src/skip.js",
        ) as ProjectOperationResult.Success)
          .data
      assertEquals(
        FileChangeDecision.REJECTED,
        afterReject.entries.first { it.path == "src/skip.js" }.decision,
      )
      assertFalse(fileService.projectDirectory(project.id).resolve("src/skip.js").exists())

      // Apply src/new_util.js individually -> PARTIALLY_APPLIED
      val partialApply =
        (projectService.changeReviewService.applySingleFileChange(
          project.id,
          changeSet.id,
          "src/new_util.js",
        ) as ProjectOperationResult.Success)
          .data
      assertEquals(ChangeSetStatus.PARTIALLY_APPLIED, partialApply.changeSet.status)
      assertTrue(fileService.projectDirectory(project.id).resolve("src/new_util.js").exists())

      // Simulate unsaved editor buffer conflict on index.html -> apply must block & flag CONFLICT
      val unsavedConflict =
        projectService.changeReviewService.applySingleFileChange(
          projectId = project.id,
          changeSetId = changeSet.id,
          path = "index.html",
          forceOverwriteConflicts = false,
          unsavedEditorFiles = mapOf("index.html" to "<h1>User Unsaved Draft</h1>"),
        )
      assertTrue(unsavedConflict is ProjectOperationResult.Error)

      val liveEvaluatedUnsaved =
        projectService.changeReviewService.evaluateConflicts(
          changeSet = projectService.getChangeSetById(changeSet.id)!!,
          currentFiles = repository.getFilesForProject(project.id),
          unsavedEditorFiles = mapOf("index.html" to "<h1>User Unsaved Draft</h1>"),
        )
      assertEquals(ChangeSetStatus.CONFLICT, liveEvaluatedUnsaved.status)
      assertEquals(
        FileChangeDecision.CONFLICT,
        liveEvaluatedUnsaved.entries.first { it.path == "index.html" }.decision,
      )

      // Simulate saved manual edit on disk after prepare -> apply without force rejects overwrite
      fileService.writeFile(project.id, "index.html", "<h1>Manual Disk Edit</h1>")
      val diskConflictRes =
        projectService.changeReviewService.applyChangeSet(
          projectId = project.id,
          changeSetId = changeSet.id,
          forceOverwriteConflicts = false,
        )
      assertTrue(diskConflictRes is ProjectOperationResult.Error)
      assertEquals(
        "<h1>Manual Disk Edit</h1>",
        fileService.projectDirectory(project.id).resolve("index.html").readText(),
      )

      // Explicit force overwrite succeeds and marks all non-rejected entries APPLIED -> PARTIALLY_APPLIED (1 rejected, 2 applied)
      val forcedRes =
        (projectService.changeReviewService.applySingleFileChange(
          projectId = project.id,
          changeSetId = changeSet.id,
          path = "index.html",
          forceOverwriteConflicts = true,
        ) as ProjectOperationResult.Success)
          .data
      assertEquals(listOf("index.html"), forcedRes.appliedPaths)
      assertEquals(
        "<!doctype html><html><body><h1>Reviewed</h1></body></html>",
        fileService.projectDirectory(project.id).resolve("index.html").readText(),
      )

      val activity = repository.observeProjectActivity(project.id).first()
      assertTrue(activity.any { it.type == ProjectActivityType.CHANGE_SET_PREPARED })
      assertTrue(activity.any { it.type == ProjectActivityType.CHANGE_SET_REJECTED })
      assertTrue(activity.any { it.type == ProjectActivityType.CHANGE_SET_APPLIED })
    }

  @Test
  fun `external workspace bridge executes controlled tool calls and builds unsaved aware context`() =
    runTest {
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Bridge Target",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.TS_MODULE,
          )
        ) as ProjectOperationResult.Success)
          .data
      val conv =
        (projectService.createConversation(project.id, "Tool Session") as ProjectOperationResult.Success)
          .data

      val bridge = projectService.workspaceBridgeFor(project.id)
      val tools = bridge.availableTools()
      assertTrue(tools.any { it.tool == WorkspaceToolName.PREPARE_CHANGE_SET })
      assertTrue(tools.any { it.tool == WorkspaceToolName.INSPECT_PROJECT_CONFIG })

      // Build context with unsaved override on src/index.ts
      val ctx =
        (bridge.buildContext(
          conversationId = conv.id,
          includedPaths = setOf("src/index.ts"),
          unsavedOverrides = mapOf("src/index.ts" to "export const live = 'unsaved_buffer';"),
        ) as ProjectOperationResult.Success)
          .data
      assertEquals("Bridge Target", ctx.projectConfig.name)
      assertEquals(1, ctx.includedFiles.size)
      assertEquals("export const live = 'unsaved_buffer';", ctx.includedFiles.first().content)

      // Execute controlled tool call: PREPARE_CHANGE_SET
      val toolResult =
        bridge.executeToolCall(
          WorkspaceToolCall(
            callId = "call-1",
            tool = WorkspaceToolName.PREPARE_CHANGE_SET,
            arguments = mapOf("summary" to "Add banner function"),
            changeInputs =
              listOf(
                PreparedFileChangeInput(
                  path = "src/banner.ts",
                  operation = ChangeOperationType.CREATE,
                  proposedContent = "export const banner = () => 'Oasis';",
                )
              ),
          ),
          conversationId = conv.id,
          providerName = "BridgeModel",
          modelId = "coder-1",
        )
      assertTrue(toolResult.success)
      assertTrue(toolResult.payloadJson.orEmpty().contains("changeSetId"))

      val persistedSets = repository.getChangeSetsForProject(project.id)
      assertEquals(1, persistedSets.size)
      assertEquals("Add banner function", persistedSets.first().summary)
      assertFalse(fileService.projectDirectory(project.id).resolve("src/banner.ts").exists())

      // Inspect project config tool call never exposes host filesystem rootPath
      val cfgTool =
        bridge.executeToolCall(
          WorkspaceToolCall(callId = "call-2", tool = WorkspaceToolName.INSPECT_PROJECT_CONFIG)
        )
      assertTrue(cfgTool.success)
      assertFalse(cfgTool.payloadJson.orEmpty().contains("oasis_projects"))
    }

  @Test
  fun `multi conversations remain isolated across projects and v3 to v4 migration preserves legacy messages`() =
    runTest {
      val project1 =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Repo One",
            type = ProjectType.BLANK,
            framework = ProjectFramework.NONE,
          )
        ) as ProjectOperationResult.Success)
          .data
      val project2 =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Repo Two",
            type = ProjectType.BLANK,
            framework = ProjectFramework.NONE,
          )
        ) as ProjectOperationResult.Success)
          .data

      val c1 = (projectService.createConversation(project1.id, "UI Thread") as ProjectOperationResult.Success).data
      val c2 = (projectService.createConversation(project1.id, "API Thread") as ProjectOperationResult.Success).data
      val c3 = (projectService.createConversation(project2.id, "Peer Thread") as ProjectOperationResult.Success).data

      projectService.saveAiMessage(
        ProjectAiMessage(
          id = UUID.randomUUID().toString(),
          projectId = project1.id,
          conversationId = c1.id,
          role = ProjectAiRole.USER,
          content = "Message only in UI Thread",
          createdAtEpochMs = 100L,
        )
      )
      projectService.saveAiMessage(
        ProjectAiMessage(
          id = UUID.randomUUID().toString(),
          projectId = project1.id,
          conversationId = c2.id,
          role = ProjectAiRole.USER,
          content = "Message only in API Thread",
          createdAtEpochMs = 200L,
        )
      )
      projectService.saveAiMessage(
        ProjectAiMessage(
          id = UUID.randomUUID().toString(),
          projectId = project2.id,
          conversationId = c3.id,
          role = ProjectAiRole.USER,
          content = "Message only in Repo Two",
          createdAtEpochMs = 300L,
        )
      )

      val c1Msgs = repository.getAiMessagesForConversation(c1.id)
      val c2Msgs = repository.getAiMessagesForConversation(c2.id)
      val c3Msgs = repository.getAiMessagesForConversation(c3.id)
      assertEquals(listOf("Message only in UI Thread"), c1Msgs.map { it.content })
      assertEquals(listOf("Message only in API Thread"), c2Msgs.map { it.content })
      assertEquals(listOf("Message only in Repo Two"), c3Msgs.map { it.content })

      // Deleting c1 deletes only c1 messages without touching c2 or project1 files
      projectService.deleteConversation(c1.id)
      assertEquals(0, repository.getAiMessagesForConversation(c1.id).size)
      assertEquals(1, repository.getAiMessagesForConversation(c2.id).size)
      assertTrue(repository.getFilesForProject(project1.id).isNotEmpty())

      // Verify explicit v3 -> v4 SQLite migration backfills legacy messages into General Session
      val dbFile = context.getDatabasePath("migration_v3_v4_test.db")
      dbFile.delete()
      val v3Helper =
        FrameworkSQLiteOpenHelperFactory()
          .create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
              .name(dbFile.name)
              .callback(
                object : SupportSQLiteOpenHelper.Callback(3) {
                  override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `type` TEXT NOT NULL, `framework` TEXT NOT NULL, `runtime` TEXT NOT NULL, `buildTarget` TEXT NOT NULL, `buildCompatibility` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `category` TEXT NOT NULL, `templateId` TEXT NOT NULL, `rootPath` TEXT NOT NULL, `status` TEXT NOT NULL, `archived` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, `lastOpenedAtEpochMs` INTEGER, `version` INTEGER NOT NULL, `activeBranch` TEXT)"
                    )
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `project_files` (`id` TEXT NOT NULL PRIMARY KEY, `projectId` TEXT NOT NULL, `path` TEXT NOT NULL, `name` TEXT NOT NULL, `extension` TEXT NOT NULL, `isDirectory` INTEGER NOT NULL, `content` TEXT, `mimeType` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_files_projectId` ON `project_files` (`projectId`)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_project_files_projectId_path` ON `project_files` (`projectId`, `path`)")
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `project_activity` (`id` TEXT NOT NULL PRIMARY KEY, `projectId` TEXT NOT NULL, `type` TEXT NOT NULL, `summary` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_projectId` ON `project_activity` (`projectId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_timestampEpochMs` ON `project_activity` (`timestampEpochMs`)")
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `project_ai_messages` (`id` TEXT NOT NULL PRIMARY KEY, `projectId` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `providerName` TEXT, `modelId` TEXT, `proposedFilesJson` TEXT NOT NULL, `appliedPathsJson` TEXT NOT NULL, `isError` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId` ON `project_ai_messages` (`projectId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId_createdAtEpochMs` ON `project_ai_messages` (`projectId`, `createdAtEpochMs`)")
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `ai_providers` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `preset` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `provider_api_configs` (`id` TEXT NOT NULL PRIMARY KEY, `providerId` TEXT NOT NULL, `label` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `adapterType` TEXT NOT NULL, `credentialId` TEXT NOT NULL, `hasApiKey` INTEGER NOT NULL, `maskedApiKey` TEXT, `organizationId` TEXT, `projectId` TEXT, `customHeadersJson` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `defaultModelId` TEXT, `connectionStatus` TEXT NOT NULL, `lastSuccessfulTestEpochMs` INTEGER, `lastFailedTestEpochMs` INTEGER, `lastErrorCategory` TEXT, `lastErrorMessage` TEXT, `lastLatencyMs` INTEGER, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_api_configs_providerId` ON `provider_api_configs` (`providerId`)")
                    db.execSQL(
                      "CREATE TABLE IF NOT EXISTS `provider_models` (`id` TEXT NOT NULL PRIMARY KEY, `providerId` TEXT NOT NULL, `configId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `origin` TEXT NOT NULL, `capabilitiesCsv` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `contextWindowTokens` INTEGER, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_models_providerId` ON `provider_models` (`providerId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_models_configId` ON `provider_models` (`configId`)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_provider_models_configId_modelId` ON `provider_models` (`configId`, `modelId`)")

                    // Seed a v3 project + legacy message
                    db.execSQL(
                      "INSERT INTO `projects` VALUES ('proj_v3', 'Legacy App', '', 'BLANK', 'NONE', 'Workspace', 'SOURCE_WORKSPACE', 'SOURCE_ONLY_REQUIRES_TOOLCHAIN', 'folder', '', 'blank', 'oasis_projects/proj_v3', 'ACTIVE', 0, 1000, 1000, 1000, 1, NULL)"
                    )
                    db.execSQL(
                      "INSERT INTO `project_ai_messages` VALUES ('msg_v3', 'proj_v3', 'USER', 'Legacy prompt', 'OpenAI', 'gpt-4o', '[]', '[]', 0, 1500)"
                    )
                  }

                  override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }
              )
              .build()
          )
      v3Helper.writableDatabase.close()
      v3Helper.close()

      val upgraded =
        Room.databaseBuilder(context, OasisDatabase::class.java, dbFile.name)
          .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
          .allowMainThreadQueries()
          .build()
      val convs = upgraded.projectDao().getConversationsForProject("proj_v3")
      assertEquals(1, convs.size)
      assertEquals("General Session", convs.first().title)
      val migratedMsgs = upgraded.projectDao().getAiMessagesForConversation(convs.first().id)
      assertEquals(1, migratedMsgs.size)
      assertEquals("Legacy prompt", migratedMsgs.first().content)
      assertNull(migratedMsgs.first().changeSetId)
      assertNotNull(upgraded.projectDao().getChangeSetsForProject("proj_v3"))
      upgraded.close()
    }
}
