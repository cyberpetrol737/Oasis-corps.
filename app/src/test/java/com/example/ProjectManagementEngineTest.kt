package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.storage.ProjectRepository
import com.example.data.storage.RoomProjectRepository
import com.example.domain.model.BuildCompatibility
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFilter
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectSortOrder
import com.example.domain.model.ProjectStatus
import com.example.domain.model.ProjectType
import com.example.ui.state.ProjectsViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProjectManagementEngineTest {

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
    Dispatchers.resetMain()
  }

  @Test
  fun `creating android, web, and blank projects initializes unique workspaces in room and disk`() =
    runTest {
      val androidRes =
        projectService.createProject(
          CreateProjectRequest(
            name = "Mobile Wallet",
            description = "Compose app",
            type = ProjectType.ANDROID_APP,
            framework = ProjectFramework.KOTLIN_COMPOSE,
          )
        )
      val webRes =
        projectService.createProject(
          CreateProjectRequest(
            name = "Landing Portal",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.REACT_TS,
          )
        )
      val blankRes =
        projectService.createProject(
          CreateProjectRequest(
            name = "Scratch Pad",
            type = ProjectType.BLANK,
            framework = ProjectFramework.NONE,
          )
        )

      val androidProject = (androidRes as ProjectOperationResult.Success).data
      val webProject = (webRes as ProjectOperationResult.Success).data
      val blankProject = (blankRes as ProjectOperationResult.Success).data

      assertEquals(3, setOf(androidProject.id, webProject.id, blankProject.id).size)
      assertEquals(BuildCompatibility.NATIVE_ANDROID_APK, androidProject.buildCompatibility)
      assertEquals(BuildCompatibility.WEB_WRAPPER_CANDIDATE, webProject.buildCompatibility)
      assertEquals(BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN, blankProject.buildCompatibility)

      val androidFiles = repository.getFilesForProject(androidProject.id)
      assertTrue(androidFiles.any { it.path == "app/build.gradle.kts" })
      assertTrue(fileService.projectDirectory(androidProject.id).resolve("app/build.gradle.kts").exists())

      val webFiles = repository.getFilesForProject(webProject.id)
      assertTrue(webFiles.any { it.path == "src/App.tsx" })
      assertTrue(fileService.projectDirectory(webProject.id).resolve("src/App.tsx").exists())

      val blankFiles = repository.getFilesForProject(blankProject.id)
      assertTrue(blankFiles.any { it.path == "oasis.project.json" })
      assertTrue(fileService.projectDirectory(blankProject.id).resolve("README.md").exists())

      // Persistence check through a fresh repository wrapper over the same Room DB
      val freshRepo = RoomProjectRepository(db.projectDao())
      val persisted = freshRepo.projects.first()
      assertEquals(3, persisted.size)
    }

  @Test
  fun `atomic rollback removes disk sandbox if repository insert fails`() = runTest {
    val failingRepo =
      object : ProjectRepository by repository {
        override suspend fun insertProjectGraph(
          project: Project,
          files: List<ProjectFile>,
          initialActivity: ProjectActivityEvent,
        ) {
          throw IllegalStateException("Simulated SQLite write failure")
        }
      }
    val failingService = ProjectService(failingRepo, fileService)

    val result =
      failingService.createProject(
        CreateProjectRequest(
          name = "Failing Project",
          type = ProjectType.PYTHON,
          framework = ProjectFramework.PYTHON_STANDARD,
        )
      )

    assertTrue(result is ProjectOperationResult.Error)
    val leftoverDirs = fileService.sandboxRoot().listFiles().orEmpty()
    assertTrue(leftoverDirs.isEmpty())
  }

  @Test
  fun `rename, metadata update, duplicate, archive, restore, and delete work cleanly`() = runTest {
    val created =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Alpha",
          description = "Initial",
          type = ProjectType.GAME,
          framework = ProjectFramework.WEB_GAME,
        )
      ) as ProjectOperationResult.Success)
        .data

    val renamed =
      (projectService.renameProject(created.id, "Alpha Prime") as ProjectOperationResult.Success).data
    assertEquals("Alpha Prime", renamed.name)

    val updated =
      (projectService.updateProjectMetadata(created.id, "Alpha Prime", "Updated summary", "Arcade")
        as ProjectOperationResult.Success)
        .data
    assertEquals("Updated summary", updated.description)
    assertEquals("Arcade", updated.category)

    val duplicated =
      (projectService.duplicateProject(created.id) as ProjectOperationResult.Success).data
    assertNotEquals(created.id, duplicated.id)
    assertTrue(duplicated.name.contains("Alpha Prime"))
    assertTrue(fileService.projectDirectory(duplicated.id).resolve("game.js").exists())

    // Modifying duplicate does not mutate original
    fileService.writeFile(duplicated.id, "game.js", "// modified copy")
    val originalRead =
      (fileService.readFile(created.id, "game.js") as ProjectOperationResult.Success).data
    assertFalse(originalRead.content.orEmpty().contains("modified copy"))

    val archived =
      (projectService.archiveProject(created.id) as ProjectOperationResult.Success).data
    assertTrue(archived.archived)
    assertEquals(ProjectStatus.ARCHIVED, archived.status)

    val restored =
      (projectService.restoreProject(created.id) as ProjectOperationResult.Success).data
    assertFalse(restored.archived)
    assertEquals(ProjectStatus.ACTIVE, restored.status)

    val activity = repository.observeProjectActivity(created.id).first()
    assertTrue(activity.any { it.type == ProjectActivityType.CREATED })
    assertTrue(activity.any { it.type == ProjectActivityType.RENAMED })
    assertTrue(activity.any { it.type == ProjectActivityType.ARCHIVED })
    assertTrue(activity.any { it.type == ProjectActivityType.RESTORED })

    // Delete permanently clears Room & disk sandbox
    val deleted = projectService.deleteProject(created.id)
    assertTrue(deleted is ProjectOperationResult.Success)
    assertFalse(fileService.projectDirectory(created.id).exists())
    assertEquals(null, repository.getProjectById(created.id))
  }

  @Test
  fun `file service enforces project confinement and supports crud`() = runTest {
    val project =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Scoped Sandbox",
          type = ProjectType.JS_TS,
          framework = ProjectFramework.TS_MODULE,
        )
      ) as ProjectOperationResult.Success)
        .data

    // Path traversal / unsafe paths rejected
    assertTrue(fileService.createFile(project.id, "../escape.txt", "x") is ProjectOperationResult.Error)
    assertTrue(fileService.createFile(project.id, "/etc/passwd", "x") is ProjectOperationResult.Error)
    assertTrue(fileService.readFile(project.id, "src/../../secret") is ProjectOperationResult.Error)
    assertTrue(fileService.createDirectory(project.id, "C:\\windows") is ProjectOperationResult.Error)

    // Create, read, write, rename, delete inside sandbox
    val createdFile =
      (fileService.createFile(project.id, "src/utils/math.ts", "export const add = (a: number, b: number) => a + b;")
        as ProjectOperationResult.Success)
        .data
    assertEquals("src/utils/math.ts", createdFile.path)

    val renamed =
      (fileService.renameFile(project.id, "src/utils/math.ts", "calc.ts")
        as ProjectOperationResult.Success)
        .data
    assertEquals("src/utils/calc.ts", renamed.path)
    assertTrue(fileService.projectDirectory(project.id).resolve("src/utils/calc.ts").exists())

    val matches =
      (fileService.searchFiles(project.id, "add") as ProjectOperationResult.Success).data
    assertTrue(matches.any { it.path == "src/utils/calc.ts" })

    assertTrue(fileService.deleteFile(project.id, "src/utils/calc.ts") is ProjectOperationResult.Success)
    assertFalse(fileService.projectDirectory(project.id).resolve("src/utils/calc.ts").exists())
  }

  @Test
  fun `archive service exports valid zip, imports with unwrapping, and rejects zip-slip`() = runTest {
    val project =
      (projectService.createProject(
        CreateProjectRequest(
          name = "Exportable App",
          type = ProjectType.WEBSITE,
          framework = ProjectFramework.STATIC_SITE,
        )
      ) as ProjectOperationResult.Success)
        .data

    val zipOut = ByteArrayOutputStream()
    val exportRes = projectService.exportProjectToZip(project.id, zipOut)
    assertTrue(exportRes is ProjectOperationResult.Success)

    val zipBytes = zipOut.toByteArray()
    assertTrue(zipBytes.isNotEmpty())

    val inspected =
      (projectService.inspectZipArchive(ByteArrayInputStream(zipBytes), "exportable.zip")
        as ProjectOperationResult.Success)
        .data
    assertEquals("Exportable App", inspected.suggestedName)
    assertEquals(ProjectType.WEBSITE, inspected.inferredType)

    val imported =
      (projectService.importInspectedArchive(inspected, "Exportable Import", "From zip")
        as ProjectOperationResult.Success)
        .data
    assertNotEquals(project.id, imported.id)
    assertTrue(fileService.projectDirectory(imported.id).resolve("index.html").exists())

    // Craft malicious Zip-Slip archive
    val evilZip = ByteArrayOutputStream()
    ZipOutputStream(evilZip).use { zos ->
      zos.putNextEntry(ZipEntry("../../evil.sh"))
      zos.write("echo pwn".toByteArray())
      zos.closeEntry()
    }
    val evilResult =
      projectService.inspectZipArchive(ByteArrayInputStream(evilZip.toByteArray()), "evil.zip")
    assertTrue(evilResult is ProjectOperationResult.Error)

    // Corrupted / empty archive fails gracefully
    val corruptedResult =
      projectService.inspectZipArchive(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)), "bad.zip")
    assertTrue(corruptedResult is ProjectOperationResult.Error)
  }

  @Test
  fun `projects viewmodel filters, sorts, searches, and toggles persisted display mode`() =
    runBlocking {
      withTimeout(5_000L) {
        val storage = FakePreferencesStorage()
        val vm = ProjectsViewModel(projectService, storage)

        val p1 =
          (projectService.createProject(
            CreateProjectRequest(
              name = "Zeta Android",
              type = ProjectType.ANDROID_APP,
              framework = ProjectFramework.KOTLIN_COMPOSE,
            )
          ) as ProjectOperationResult.Success)
            .data
        val p2 =
          (projectService.createProject(
            CreateProjectRequest(
              name = "Alpha Web",
              type = ProjectType.WEB_APP,
              framework = ProjectFramework.VANILLA_WEB,
            )
          ) as ProjectOperationResult.Success)
            .data
        projectService.archiveProject(p2.id)

        suspend fun <T> awaitCondition(
          flow: kotlinx.coroutines.flow.StateFlow<T>,
          predicate: (T) -> Boolean,
        ): T {
          while (!predicate(flow.value)) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(15)
          }
          return flow.value
        }

        // Start active collection on uiState so WhileSubscribed(5_000) activates
        vm.onFilterChange(ProjectFilter.ALL)
        val collector = launch { vm.uiState.collect {} }

        try {
          val allActive = awaitCondition(vm.uiState) { it.allProjects.size == 2 }
          assertEquals(listOf(p1.id), allActive.filteredProjects.map { it.id })

          vm.onFilterChange(ProjectFilter.ARCHIVED)
          val archivedState =
            awaitCondition(vm.uiState) {
              it.filter == ProjectFilter.ARCHIVED && it.filteredProjects.size == 1
            }
          assertEquals(listOf(p2.id), archivedState.filteredProjects.map { it.id })

          projectService.restoreProject(p2.id)
          vm.onFilterChange(ProjectFilter.ALL)
          vm.onSortOrderChange(ProjectSortOrder.ALPHABETICAL)
          val sorted =
            awaitCondition(vm.uiState) {
              it.sortOrder == ProjectSortOrder.ALPHABETICAL && it.filteredProjects.size == 2
            }
          assertEquals(listOf("Alpha Web", "Zeta Android"), sorted.filteredProjects.map { it.name })

          vm.onSearchQueryChange("Zeta")
          val searched =
            awaitCondition(vm.uiState) {
              it.searchQuery == "Zeta" && it.filteredProjects.size == 1
            }
          assertNotNull(searched.filteredProjects.firstOrNull { it.id == p1.id })

          vm.toggleDisplayMode()
          val toggled =
            awaitCondition(vm.uiState) { it.displayMode == ProjectDisplayMode.GRID }
          assertEquals(ProjectDisplayMode.GRID, toggled.displayMode)
        } finally {
          collector.cancel()
        }
      }
    }

  @Test
  fun `ai coding helper parses oasis-file blocks, rejects unsafe paths, and builds scoped prompt`() =
    runTest {
      val created =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Helper Target",
            description = "Scoped AI project",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data
      val files = repository.getFilesForProject(created.id)
      val indexFile = files.first { it.path == "index.html" }

      val systemPrompt =
        com.example.data.projects.ProjectAiCodingHelper.buildSystemPrompt(
          project = created,
          allFiles = files,
          contextFiles = listOf(indexFile),
        )
      assertTrue(systemPrompt.contains("Helper Target"))
      assertTrue(systemPrompt.contains("=== FILE: index.html ==="))
      assertTrue(systemPrompt.contains("oasis-file:"))

      val rawReply =
        """
        Updated the landing page and added a utility module.

        ```oasis-file:../etc/passwd
        root:x:0:0
        ```

        ```oasis-file:index.html
        <!doctype html>
        <html><body><h1>AI Updated</h1></body></html>
        ```

        ```oasis-file:src/utils.js
        export const greet = () => "hello";
        ```

        ```oasis-file:src/utils.js
        export const greet = () => "hello world";
        ```
        """.trimIndent()

      val parsed = com.example.data.projects.ProjectAiCodingHelper.parseResponse(rawReply)
      assertEquals(2, parsed.proposedChanges.size)
      assertFalse(parsed.proposedChanges.any { it.path.contains("passwd") })
      assertEquals("index.html", parsed.proposedChanges[0].path)
      assertTrue(parsed.proposedChanges[0].content.contains("AI Updated"))
      assertEquals("src/utils.js", parsed.proposedChanges[1].path)
      assertTrue(parsed.proposedChanges[1].content.contains("hello world"))
      assertTrue(parsed.cleanMessage.contains("[Proposed update: index.html]"))

      // Apply parsed edits through ProjectFileService & record activity
      for (change in parsed.proposedChanges) {
        assertTrue(fileService.writeFile(created.id, change.path, change.content) is ProjectOperationResult.Success)
      }
      projectService.recordAiChangesApplied(
        projectId = created.id,
        appliedPaths = parsed.proposedChanges.map { it.path },
        modelId = "Oasis · test-model",
      )
      val activity = repository.observeProjectActivity(created.id).first()
      assertTrue(activity.any { it.type == ProjectActivityType.AI_ASSIST_APPLIED })
      assertTrue(fileService.projectDirectory(created.id).resolve("src/utils.js").exists())
    }
}
