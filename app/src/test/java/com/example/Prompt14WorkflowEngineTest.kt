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
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.workspace.WorkflowDependencyResolver
import com.example.data.workspace.WorkflowExecutionEngine
import com.example.data.workspace.WorkflowPlanningEngine
import com.example.domain.model.AIProvider
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RequestComplexityLevel
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskRoleHint
import com.example.domain.model.WorkflowTaskStatus
import com.example.domain.model.WorkflowVerificationMode
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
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
class Prompt14WorkflowEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private lateinit var planningEngine: WorkflowPlanningEngine
  private lateinit var executionEngine: WorkflowExecutionEngine
  private lateinit var vault: InMemoryCredentialVault
  private val servers = mutableListOf<HttpServer>()

  private data class HttpResponseSpec(
    val status: Int,
    val body: String,
    val contentType: String = "application/json",
  )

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
    projectRepo = RoomProjectRepository(db.projectDao())
    fileService = ProjectFileService(context, db.projectDao())
    projectService = ProjectService(projectRepo, fileService, ProjectArchiveService())
    vault = InMemoryCredentialVault()
    providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
    planningEngine = WorkflowPlanningEngine(projectRepo, providerService)
    executionEngine = WorkflowExecutionEngine(projectService, providerService)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    servers.forEach { it.stop(0) }
    servers.clear()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v10_v11_test.db").delete()
    Dispatchers.resetMain()
  }

  private fun startHttpServer(
    handler: (path: String, body: String) -> HttpResponseSpec,
  ): String {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val path = exchange.requestURI.path
      val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
      val spec = handler(path, body)
      exchange.responseHeaders.add("Content-Type", spec.contentType)
      val bytes = spec.body.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(spec.status, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    servers += server
    return "http://127.0.0.1:${server.address.port}"
  }

  private suspend fun seedProvider(
    name: String,
    baseUrl: String,
    models: List<DraftModelInput>,
  ): AIProvider {
    val res =
      providerService.createProvider(
        CreateProviderRequest(
          name = name,
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "$name Main",
              baseUrl = baseUrl,
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              enabled = true,
            ),
          rawApiKey = "sk-test-workflow-secret",
          models = models,
        )
      ) as ProviderOperationResult.Success
    return res.data
  }

  @Test
  fun `simple vs complex planning sizing compact metadata prompt and transparent local fallback`() =
    runTest {
      val capturedBodies = CopyOnWriteArrayList<String>()
      var returnMalformed = false
      val serverUrl = startHttpServer { _, body ->
        capturedBodies += body
        if (returnMalformed) {
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":"NOT_VALID_JSON_PLAN"}}],"usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}""",
          )
        } else {
          val planJson =
            """{"title":"Auth Feature Workflow","planSummary":"Structured auth pipeline","tasks":[{"key":"arch","title":"Analyze auth requirements","description":"Inspect workspace layout","objective":"Map entry points","roleHint":"SOFTWARE_ARCHITECT","dependsOn":[],"contextPaths":["app.js"],"expectedOutputs":[],"verificationMode":"NONE"},{"key":"impl","title":"Implement auth session module","description":"Add session token logic","objective":"Build session helper","roleHint":"BACKEND_DEVELOPER","dependsOn":["arch"],"contextPaths":["app.js"],"expectedOutputs":["auth.js"],"verificationMode":"FILE_EXISTENCE_AND_DIAGNOSTICS"},{"key":"ui","title":"Build login form","description":"Add login inputs","objective":"Create login UI","roleHint":"FRONTEND_DEVELOPER","dependsOn":["arch"],"contextPaths":["index.html"],"expectedOutputs":["login.js"],"verificationMode":"FILE_EXISTENCE_AND_DIAGNOSTICS"},{"key":"test","title":"Verify integration","description":"Run diagnostics and checks","objective":"Run final checks","roleHint":"TESTER","dependsOn":["impl","ui"],"contextPaths":["app.js"],"expectedOutputs":[],"verificationMode":"DIAGNOSTICS_AND_TESTS"}]}"""
          val escaped = org.json.JSONObject.quote(planJson)
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":$escaped}}],"usage":{"prompt_tokens":120,"completion_tokens":90,"total_tokens":210}}""",
          )
        }
      }

      val prov =
        seedProvider(
          name = "PlannerProv",
          baseUrl = "$serverUrl/v1",
          models =
            listOf(
              DraftModelInput(
                modelId = "planner-reasoning",
                displayName = "Planner Reasoning",
                isDefault = true,
                capabilities =
                  listOf(ModelCapability.CHAT, ModelCapability.REASONING, ModelCapability.CODING),
                inputCostPer1MTokensUsd = 1.0,
                outputCostPer1MTokensUsd = 2.0,
              )
            ),
        )
      providerService.saveRoutingPolicy(
        RoutingPolicyConfig(routingMode = ModelRoutingMode.TASK_BASED)
      )

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "WebAuthApp",
            description = "Web demo",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success).data
      fileService.createFile(project.id, "app.js", "const FULL_BODY_CANARY_SHOULD_NOT_SENT_TO_PLANNER = 1;")
      fileService.createFile(project.id, "index.html", "<html><body>Hi</body></html>")
      val files = projectRepo.getFilesForProject(project.id)

      // 1. Complex external AI plan uses compact metadata only & records real request history
      val complexOutcome =
        planningEngine.createWorkflowPlan(
          project = project,
          files = files,
          userRequest = "Add user authentication with backend session API, database schema, login UI screen, and integration tests",
          useExternalAiPlanner = true,
        )
      assertTrue(complexOutcome.usedExternalAiPlanner)
      assertEquals(RequestComplexityLevel.COMPLEX, complexOutcome.workflowRun.complexityLevel)
      assertEquals(WorkflowRunStatus.DRAFT_PLAN, complexOutcome.workflowRun.status)
      assertEquals(4, complexOutcome.workflowRun.tasks.size)
      assertEquals(WorkflowTaskStatus.READY, complexOutcome.workflowRun.tasks[0].status)
      assertEquals(WorkflowTaskStatus.WAITING, complexOutcome.workflowRun.tasks[1].status)
      assertEquals(WorkflowTaskStatus.WAITING, complexOutcome.workflowRun.tasks[2].status)
      assertEquals(WorkflowTaskStatus.WAITING, complexOutcome.workflowRun.tasks[3].status)

      // Compact planning prompt must NOT leak full file bodies!
      assertEquals(1, capturedBodies.size)
      assertTrue(capturedBodies[0].contains("app.js"))
      assertFalse(capturedBodies[0].contains("FULL_BODY_CANARY_SHOULD_NOT_SENT_TO_PLANNER"))
      assertEquals(1, providerService.requestHistory.first().size)
      assertEquals(210, complexOutcome.workflowRun.actualTokensTotal.toInt())

      // 2. Simple request stays concise (1-2 tasks, never bloated)
      val simpleOutcome =
        planningEngine.createWorkflowPlan(
          project = project,
          files = files,
          userRequest = "Fix typo in button label",
          useExternalAiPlanner = false,
        )
      assertFalse(simpleOutcome.usedExternalAiPlanner)
      assertEquals(RequestComplexityLevel.SIMPLE, simpleOutcome.workflowRun.complexityLevel)
      assertTrue(simpleOutcome.workflowRun.tasks.size in 1..2)

      // 3. Invalid AI JSON transparently falls back to Heuristic Task Planner
      returnMalformed = true
      val fallbackOutcome =
        planningEngine.createWorkflowPlan(
          project = project,
          files = files,
          userRequest = "Add user authentication with backend session API and login UI",
          useExternalAiPlanner = true,
        )
      assertFalse(fallbackOutcome.usedExternalAiPlanner)
      assertEquals("Heuristic Task Planner", fallbackOutcome.workflowRun.plannerSource)
      assertTrue(fallbackOutcome.workflowRun.tasks.size >= 4)
    }

  @Test
  fun `dependency enforcement blocks out of order execution failure cascade and independent detection`() =
    runTest {
      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "DagProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data

      val now = System.currentTimeMillis()
      val tA =
        WorkflowTask(
          id = "task_a",
          workflowId = "wf_dag",
          projectId = project.id,
          orderIndex = 0,
          title = "Inspect architecture",
          description = "Arch",
          objective = "Arch",
          roleHint = WorkflowTaskRoleHint.SOFTWARE_ARCHITECT,
          verificationMode = WorkflowVerificationMode.NONE,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tB =
        WorkflowTask(
          id = "task_b",
          workflowId = "wf_dag",
          projectId = project.id,
          orderIndex = 1,
          title = "Backend auth",
          description = "Backend",
          objective = "Backend",
          roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
          dependencyTaskIds = listOf("task_a"),
          expectedOutputs = listOf("src/auth.js"),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tC =
        WorkflowTask(
          id = "task_c",
          workflowId = "wf_dag",
          projectId = project.id,
          orderIndex = 2,
          title = "Frontend login",
          description = "Frontend",
          objective = "Frontend",
          roleHint = WorkflowTaskRoleHint.FRONTEND_DEVELOPER,
          dependencyTaskIds = listOf("task_a"),
          expectedOutputs = listOf("src/login.js"),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tCOverlap =
        WorkflowTask(
          id = "task_c_overlap",
          workflowId = "wf_dag",
          projectId = project.id,
          orderIndex = 3,
          title = "Auth config tweak",
          description = "Config",
          objective = "Config",
          roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
          dependencyTaskIds = listOf("task_a"),
          expectedOutputs = listOf("src/auth.js"), // Overlaps with task_b!
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tD =
        WorkflowTask(
          id = "task_d",
          workflowId = "wf_dag",
          projectId = project.id,
          orderIndex = 4,
          title = "Integrate auth and login",
          description = "Integrate",
          objective = "Integrate",
          roleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
          dependencyTaskIds = listOf("task_b", "task_c"),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )

      val reconciled =
        WorkflowDependencyResolver.reconcileTaskStatuses(listOf(tA, tB, tC, tCOverlap, tD))
      projectRepo.saveWorkflowRun(
        WorkflowRun(
          id = "wf_dag",
          projectId = project.id,
          title = "DAG Run",
          originalUserRequest = "DAG",
          planSummary = "DAG",
          plannerSource = "Test",
          complexityLevel = RequestComplexityLevel.COMPLEX,
          status = WorkflowRunStatus.DRAFT_PLAN,
          tasks = reconciled,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )

      // Out-of-order execution MUST be blocked
      val outOfOrder = executionEngine.executeTask("wf_dag", "task_b")
      assertTrue(outOfOrder is ProjectOperationResult.Error)

      // Simulate task_a completion -> B, C, COverlap become READY; D stays WAITING
      val afterA =
        WorkflowDependencyResolver.reconcileTaskStatuses(
          reconciled.map { if (it.id == "task_a") it.copy(status = WorkflowTaskStatus.COMPLETED) else it }
        )
      val afterAMap = afterA.associateBy { it.id }
      assertEquals(WorkflowTaskStatus.READY, afterAMap["task_b"]?.status)
      assertEquals(WorkflowTaskStatus.READY, afterAMap["task_c"]?.status)
      assertEquals(WorkflowTaskStatus.READY, afterAMap["task_c_overlap"]?.status)
      assertEquals(WorkflowTaskStatus.WAITING, afterAMap["task_d"]?.status)

      // Non-overlapping independent tasks B & C are identified; conflicting task_c_overlap is excluded
      val independent = WorkflowDependencyResolver.identifyIndependentReadyTasks(afterA)
      assertEquals(listOf("task_b", "task_c"), independent.map { it.id })

      // Failure cascade: if task_b fails, task_d stays WAITING and reports failed upstream blocker
      val afterBFail =
        WorkflowDependencyResolver.reconcileTaskStatuses(
          afterA.map { if (it.id == "task_b") it.copy(status = WorkflowTaskStatus.FAILED) else it }
        )
      val failMap = afterBFail.associateBy { it.id }
      assertEquals(WorkflowTaskStatus.WAITING, failMap["task_d"]?.status)
      val blockers = WorkflowDependencyResolver.blockedByFailedDependencies(failMap.getValue("task_d"), failMap)
      assertEquals(listOf("task_b"), blockers.map { it.id })
    }

  @Test
  fun `scoped execution stages change review gate unlocks downstream after user approval and verifies`() =
    runTest {
      val capturedBodies = CopyOnWriteArrayList<String>()
      val serverUrl = startHttpServer { _, body ->
        capturedBodies += body
        val isToolFollowUp = body.contains("\"role\":\"tool\"") || body.contains("\"role\": \"tool\"")
        if (!isToolFollowUp && body.contains("Title: STEP_IMPLEMENT")) {
          HttpResponseSpec(
            200,
            """{
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": "Preparing edit to app.js",
                  "tool_calls": [{
                    "id": "call_edit_app",
                    "type": "function",
                    "function": {
                      "name": "edit_file",
                      "arguments": "{\"path\":\"app.js\",\"content\":\"export const greeting = 'Hello Oasis';\\n\"}"
                    }
                  }]
                }
              }],
              "usage": {"prompt_tokens": 90, "completion_tokens": 45, "total_tokens": 135}
            }""",
          )
        } else if (isToolFollowUp) {
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":"Staged update to app.js for review."}}],"usage":{"prompt_tokens":40,"completion_tokens":15,"total_tokens":55}}""",
          )
        } else {
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":"Inspected app.js and confirmed integration point."}}],"usage":{"prompt_tokens":50,"completion_tokens":20,"total_tokens":70}}""",
          )
        }
      }

      val prov =
        seedProvider(
          name = "CoderProv",
          baseUrl = "$serverUrl/v1",
          models =
            listOf(
              DraftModelInput(
                modelId = "coder-model",
                displayName = "Coder Model",
                isDefault = true,
                capabilities =
                  listOf(ModelCapability.CHAT, ModelCapability.CODING, ModelCapability.TOOLS),
              )
            ),
        )
      providerService.saveRoutingPolicy(
        RoutingPolicyConfig(
          routingMode = ModelRoutingMode.MANUAL,
          preferredConfigId = prov.configs.first().id,
          preferredModelId = "coder-model",
        )
      )

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "ScopedProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data
      fileService.createFile(project.id, "app.js", "export const greeting = 'Old';\n")
      fileService.createFile(
        project.id,
        "unrelated_huge.js",
        "const UNRELATED_CONTENT_CANARY_999 = 'should not auto-inline';\n",
      )

      val now = System.currentTimeMillis()
      val tCode =
        WorkflowTask(
          id = "task_code",
          workflowId = "wf_gate",
          projectId = project.id,
          orderIndex = 0,
          title = "STEP_IMPLEMENT app greeting",
          description = "Modify app.js greeting constant.",
          objective = "Modify app.js to export greeting 'Hello Oasis'.",
          roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
          requiredContextPaths = listOf("app.js"),
          expectedOutputs = listOf("app.js"),
          verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
          status = WorkflowTaskStatus.READY,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tFollowup =
        WorkflowTask(
          id = "task_followup",
          workflowId = "wf_gate",
          projectId = project.id,
          orderIndex = 1,
          title = "Final verification review",
          description = "Verify project after greeting update.",
          objective = "Inspect and confirm greeting change.",
          roleHint = WorkflowTaskRoleHint.TESTER,
          requiredContextPaths = listOf("app.js"),
          dependencyTaskIds = listOf("task_code"),
          verificationMode = WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS,
          status = WorkflowTaskStatus.WAITING,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )

      projectRepo.saveWorkflowRun(
        WorkflowRun(
          id = "wf_gate",
          projectId = project.id,
          title = "Scoped Change Gate",
          originalUserRequest = "Update greeting in app.js and verify",
          planSummary = "2-task gated workflow",
          plannerSource = "Test",
          complexityLevel = RequestComplexityLevel.MODERATE,
          status = WorkflowRunStatus.DRAFT_PLAN,
          tasks = WorkflowDependencyResolver.reconcileTaskStatuses(listOf(tCode, tFollowup)),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )

      // Run workflow until review gate
      val gateRes = executionEngine.runWorkflowUntilGate("wf_gate")
      assertTrue(gateRes is ProjectOperationResult.Success)
      val gatedRun = (gateRes as ProjectOperationResult.Success).data
      assertEquals(
        "Expected AWAITING_REVIEW; calls=${capturedBodies.size}; tasks=${gatedRun.tasks.map { "${it.id}:${it.status}:cs=${it.stagedChangeSetId}:${it.completionSummary}" }}",
        WorkflowRunStatus.AWAITING_REVIEW,
        gatedRun.status,
      )

      val gatedTask = gatedRun.tasks.first { it.id == "task_code" }
      assertEquals(WorkflowTaskStatus.NEEDS_REVIEW, gatedTask.status)
      assertTrue(gatedTask.verificationState.modelResponseCompleted)
      assertTrue(gatedTask.verificationState.userApprovalPending)
      assertFalse(gatedTask.verificationState.fileModificationsCompleted)
      assertFalse(gatedTask.verificationState.fullyCompleted)
      assertNotNull(gatedTask.stagedChangeSetId)

      // Disk file MUST remain untouched before user approves Change Review
      val diskBefore = (fileService.readFile(project.id, "app.js") as ProjectOperationResult.Success).data.content
      assertEquals("export const greeting = 'Old';\n", diskBefore)

      // Scoped prompt did NOT inline unrelated_huge.js body into initial context
      assertFalse(capturedBodies.first().contains("UNRELATED_CONTENT_CANARY_999"))

      // Dependent task stays blocked while task_code is NEEDS_REVIEW
      val afterBlocked = executionEngine.executeTask("wf_gate", "task_followup")
      assertTrue(afterBlocked is ProjectOperationResult.Error)

      // Apply ChangeSet through WorkspaceChangeReviewService + notify executionEngine
      val csId = gatedTask.stagedChangeSetId!!
      val applyRes = projectService.changeReviewService.applyChangeSet(project.id, csId)
      assertTrue(applyRes is ProjectOperationResult.Success)
      executionEngine.onChangeSetResolved(project.id, csId)

      // Disk updated AND genuine verification completed task_code AND unlocked task_followup!
      val diskAfter = (fileService.readFile(project.id, "app.js") as ProjectOperationResult.Success).data.content
      assertTrue(diskAfter.orEmpty().contains("Hello Oasis"))

      val updatedRun = projectRepo.getWorkflowRun("wf_gate")!!
      val doneCode = updatedRun.tasks.first { it.id == "task_code" }
      val readyFollowup = updatedRun.tasks.first { it.id == "task_followup" }
      assertEquals(WorkflowTaskStatus.COMPLETED, doneCode.status)
      assertEquals(true, doneCode.verificationState.verificationPassed)
      assertTrue(doneCode.verificationState.fullyCompleted)
      assertNotNull(doneCode.verificationState.diagnosticRunId)
      assertEquals(WorkflowTaskStatus.READY, readyFollowup.status)

      // Complete second task
      val finishRes = executionEngine.runWorkflowUntilGate("wf_gate")
      assertTrue(finishRes is ProjectOperationResult.Success)
      val finalRun = projectRepo.getWorkflowRun("wf_gate")!!
      assertEquals(WorkflowTaskStatus.COMPLETED, finalRun.tasks.first { it.id == "task_followup" }.status)
      assertTrue(
        finalRun.status == WorkflowRunStatus.COMPLETED ||
          finalRun.status == WorkflowRunStatus.COMPLETED_WITH_WARNINGS
      )
    }

  @Test
  fun `verification blocks completion on real syntax errors and completes only after fix`() = runTest {
    val project =
      (projectService.createProject(
        CreateProjectRequest(
          name = "VerifyFailProj",
          description = "Desc",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      ) as ProjectOperationResult.Success).data
    fileService.createFile(project.id, "config.json", """{"ok": true}""")

    // Stage a ChangeSet containing INVALID JSON
    val csRes =
      projectService.changeReviewService.prepareChangeSet(
        projectId = project.id,
        inputs =
          listOf(
            PreparedFileChangeInput(
              path = "config.json",
              operation = ChangeOperationType.MODIFY,
              proposedContent = """{"ok": BROKEN_JSON""",
            )
          ),
        summary = "Invalid JSON edit",
      ) as ProjectOperationResult.Success

    val now = System.currentTimeMillis()
    val tVerify =
      WorkflowTask(
        id = "task_verify_json",
        workflowId = "wf_verify",
        projectId = project.id,
        orderIndex = 0,
        title = "Update config.json",
        description = "Update JSON config",
        objective = "Update JSON config",
        roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
        requiredContextPaths = listOf("config.json"),
        expectedOutputs = listOf("config.json"),
        relatedFiles = listOf("config.json"),
        stagedChangeSetId = csRes.data.id,
        status = WorkflowTaskStatus.NEEDS_REVIEW,
        verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    val tNext =
      WorkflowTask(
        id = "task_after_json",
        workflowId = "wf_verify",
        projectId = project.id,
        orderIndex = 1,
        title = "Build dependent config",
        description = "Follow-up",
        objective = "Follow-up",
        roleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
        dependencyTaskIds = listOf("task_verify_json"),
        status = WorkflowTaskStatus.WAITING,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    projectRepo.saveWorkflowRun(
      WorkflowRun(
        id = "wf_verify",
        projectId = project.id,
        title = "Verify Gate",
        originalUserRequest = "Update config.json",
        planSummary = "2 tasks",
        plannerSource = "Test",
        complexityLevel = RequestComplexityLevel.SIMPLE,
        status = WorkflowRunStatus.AWAITING_REVIEW,
        authorizedByUser = true,
        tasks = listOf(tVerify, tNext),
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    )

    // User applies the broken edit -> real verification MUST fail and block downstream task
    projectService.changeReviewService.applyChangeSet(project.id, csRes.data.id)
    executionEngine.onChangeSetResolved(project.id, csRes.data.id)

    val failedRun = projectRepo.getWorkflowRun("wf_verify")!!
    val failedTask = failedRun.tasks.first { it.id == "task_verify_json" }
    val blockedNext = failedRun.tasks.first { it.id == "task_after_json" }
    assertEquals(WorkflowTaskStatus.FAILED, failedTask.status)
    assertEquals(false, failedTask.verificationState.verificationPassed)
    assertFalse(failedTask.verificationState.fullyCompleted)
    assertTrue(failedTask.verificationState.diagnosticErrorCount > 0)
    assertNotNull(failedTask.verificationState.diagnosticRunId)
    assertEquals(WorkflowTaskStatus.WAITING, blockedNext.status)

    // Fix config.json on disk & re-verify -> now MUST pass and unlock task_after_json
    fileService.writeFile(project.id, "config.json", """{"ok": true, "fixed": 1}""")
    val reverifyRes = executionEngine.verifyTaskOutput("wf_verify", "task_verify_json")
    assertTrue(reverifyRes is ProjectOperationResult.Success)
    val passedRun = (reverifyRes as ProjectOperationResult.Success).data
    assertEquals(WorkflowTaskStatus.COMPLETED, passedRun.tasks.first { it.id == "task_verify_json" }.status)
    assertEquals(true, passedRun.tasks.first { it.id == "task_verify_json" }.verificationState.verificationPassed)
    assertEquals(WorkflowTaskStatus.READY, passedRun.tasks.first { it.id == "task_after_json" }.status)
  }

  @Test
  fun `crash recovery prevents duplicate change sets supports pause resume skip cancel team seam and migration v10 to v11`() =
    runTest {
      val serverUrl = startHttpServer { _, body ->
        val isToolFollowUp = body.contains("\"role\":\"tool\"") || body.contains("\"role\": \"tool\"")
        if (!isToolFollowUp) {
          HttpResponseSpec(
            200,
            """{
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": "Creating recovered.js",
                  "tool_calls": [{
                    "id": "call_rec_create",
                    "type": "function",
                    "function": {
                      "name": "create_file",
                      "arguments": "{\"path\":\"recovered.js\",\"content\":\"export const ok = true;\\n\"}"
                    }
                  }]
                }
              }],
              "usage": {"prompt_tokens": 40, "completion_tokens": 20, "total_tokens": 60}
            }""",
          )
        } else {
          HttpResponseSpec(
            200,
            """{"choices":[{"message":{"role":"assistant","content":"Created recovered.js for review."}}],"usage":{"prompt_tokens":20,"completion_tokens":10,"total_tokens":30}}""",
          )
        }
      }
      val prov =
        seedProvider(
          name = "TeamSeamProv",
          baseUrl = "$serverUrl/v1",
          models =
            listOf(
              DraftModelInput("default-model", "Default Model", isDefault = true, capabilities = listOf(ModelCapability.TOOLS, ModelCapability.CODING)),
              DraftModelInput("specialist-model", "Specialist Model", isDefault = false, capabilities = listOf(ModelCapability.TOOLS, ModelCapability.CODING)),
            ),
        )

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "RecoveryProj",
            description = "Desc",
            type = ProjectType.JS_TS,
            framework = ProjectFramework.JS_MODULE,
          )
        ) as ProjectOperationResult.Success).data

      // Stale pending change set from interrupted prior attempt
      val staleCs =
        (projectService.changeReviewService.prepareChangeSet(
          projectId = project.id,
          inputs = listOf(PreparedFileChangeInput("recovered.js", ChangeOperationType.CREATE, "// stale")),
          summary = "Stale unapplied change",
        ) as ProjectOperationResult.Success).data

      val now = System.currentTimeMillis()
      val tInterrupted =
        WorkflowTask(
          id = "task_rec_1",
          workflowId = "wf_rec",
          projectId = project.id,
          orderIndex = 0,
          title = "Generate module",
          description = "Create recovered.js",
          objective = "Create recovered.js",
          roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
          stagedChangeSetId = staleCs.id,
          status = WorkflowTaskStatus.RUNNING,
          attemptCount = 1,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      val tSecond =
        WorkflowTask(
          id = "task_rec_2",
          workflowId = "wf_rec",
          projectId = project.id,
          orderIndex = 1,
          title = "Optional check",
          description = "Optional check",
          objective = "Optional",
          roleHint = WorkflowTaskRoleHint.TESTER,
          dependencyTaskIds = listOf("task_rec_1"),
          status = WorkflowTaskStatus.WAITING,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      projectRepo.saveWorkflowRun(
        WorkflowRun(
          id = "wf_rec",
          projectId = project.id,
          title = "Interrupted Run",
          originalUserRequest = "Create module",
          planSummary = "Interrupted",
          plannerSource = "Test",
          complexityLevel = RequestComplexityLevel.MODERATE,
          status = WorkflowRunStatus.RUNNING,
          authorizedByUser = true,
          currentTaskId = "task_rec_1",
          tasks = listOf(tInterrupted, tSecond),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )

      // 1. Reconcile interrupted workflow after app restart
      val recoveredCount = executionEngine.reconcileInterruptedWorkflows(project.id)
      assertEquals(1, recoveredCount)
      val recRun = projectRepo.getWorkflowRun("wf_rec")!!
      assertEquals(WorkflowRunStatus.NEEDS_RECOVERY, recRun.status)
      assertNull(recRun.currentTaskId)
      val recTask = recRun.tasks.first { it.id == "task_rec_1" }
      assertEquals(WorkflowTaskStatus.WAITING, recTask.status)
      assertTrue(recTask.needsRecovery)

      // 2. Test Create Teams seam: assign specialist-model override specifically to task_rec_1
      executionEngine.assignModelOverrideToTask(
        workflowId = "wf_rec",
        taskId = "task_rec_1",
        configId = prov.configs.first().id,
        modelId = "specialist-model",
      )

      // 3. Retry recovery task -> supersedes stale change set (REJECTED) & honors specialist-model override
      val retryRes =
        executionEngine.executeTask(
          workflowId = "wf_rec",
          taskId = "task_rec_1",
          isRetryOrRecovery = true,
        )
      assertTrue(retryRes is ProjectOperationResult.Success)
      val retriedRun = (retryRes as ProjectOperationResult.Success).data
      val retriedTask = retriedRun.tasks.first { it.id == "task_rec_1" }
      assertEquals("specialist-model", retriedTask.assignedModelId)
      assertEquals(1, retriedTask.retryCount)
      assertEquals(2, retriedTask.attemptCount)

      val staleAfter = projectRepo.getChangeSetById(staleCs.id)!!
      assertEquals(ChangeSetStatus.REJECTED, staleAfter.status)
      assertNotNull(retriedTask.stagedChangeSetId)
      assertFalse(retriedTask.stagedChangeSetId == staleCs.id)

      // 4. Pause / Resume / Skip / Cancel lifecycle
      val pauseRes = executionEngine.pauseWorkflow("wf_rec")
      assertTrue(pauseRes is ProjectOperationResult.Success)
      assertEquals(WorkflowRunStatus.PAUSED, (pauseRes as ProjectOperationResult.Success).data.status)

      val skipRes = executionEngine.skipTask("wf_rec", "task_rec_2")
      assertTrue(skipRes is ProjectOperationResult.Success)
      assertEquals(WorkflowTaskStatus.SKIPPED, (skipRes as ProjectOperationResult.Success).data.tasks.first { it.id == "task_rec_2" }.status)

      val cancelRes = executionEngine.cancelWorkflow("wf_rec")
      assertTrue(cancelRes is ProjectOperationResult.Success)
      assertEquals(WorkflowRunStatus.CANCELLED, (cancelRes as ProjectOperationResult.Success).data.status)

      // 5. Genuine SQLite Room v10 -> v11 migration check
      val dbFile = context.getDatabasePath("migration_v10_v11_test.db")
      dbFile.delete()
      val helper =
        FrameworkSQLiteOpenHelperFactory().create(
          SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.name)
            .callback(
              object : SupportSQLiteOpenHelper.Callback(10) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `projects` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `name` TEXT NOT NULL,
                      `description` TEXT NOT NULL,
                      `type` TEXT NOT NULL,
                      `framework` TEXT NOT NULL,
                      `runtime` TEXT NOT NULL,
                      `buildTarget` TEXT NOT NULL,
                      `buildCompatibility` TEXT NOT NULL,
                      `iconKey` TEXT NOT NULL,
                      `category` TEXT NOT NULL,
                      `templateId` TEXT NOT NULL,
                      `rootPath` TEXT NOT NULL,
                      `status` TEXT NOT NULL,
                      `archived` INTEGER NOT NULL,
                      `createdAtEpochMs` INTEGER NOT NULL,
                      `updatedAtEpochMs` INTEGER NOT NULL,
                      `lastOpenedAtEpochMs` INTEGER,
                      `version` INTEGER NOT NULL,
                      `activeBranch` TEXT
                    )
                    """.trimIndent()
                  )
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `project_files` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `projectId` TEXT NOT NULL,
                      `path` TEXT NOT NULL,
                      `name` TEXT NOT NULL,
                      `extension` TEXT NOT NULL,
                      `isDirectory` INTEGER NOT NULL,
                      `content` TEXT,
                      `mimeType` TEXT NOT NULL,
                      `sizeBytes` INTEGER NOT NULL,
                      `createdAtEpochMs` INTEGER NOT NULL,
                      `updatedAtEpochMs` INTEGER NOT NULL,
                      FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                  )
                  db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_files_projectId` ON `project_files` (`projectId`)")
                  db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_project_files_projectId_path` ON `project_files` (`projectId`, `path`)")
                  db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `project_activity` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `projectId` TEXT NOT NULL,
                      `type` TEXT NOT NULL,
                      `summary` TEXT NOT NULL,
                      `timestampEpochMs` INTEGER NOT NULL,
                      FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                  )
                  db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_projectId` ON `project_activity` (`projectId`)")
                  db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_timestampEpochMs` ON `project_activity` (`timestampEpochMs`)")
                  OasisDatabaseMigrations.MIGRATION_1_2.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_2_3.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_3_4.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_4_5.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_5_6.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_6_7.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_7_8.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_8_9.migrate(db)
                  OasisDatabaseMigrations.MIGRATION_9_10.migrate(db)
                  db.execSQL(
                    """
                    INSERT INTO `projects` VALUES (
                      'proj_v10','Legacy V10 Project','Migrated','WEB_APP','VANILLA_WEB','BROWSER','WEB','BROWSER_ONLY','code','Web','blank','/tmp/p','ACTIVE',0,100,100,100,1,NULL
                    )
                    """.trimIndent()
                  )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
              }
            )
            .build()
        )
      helper.writableDatabase.close()
      helper.close()

      val migratedDb =
        Room.databaseBuilder(context, OasisDatabase::class.java, dbFile.name)
          .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
          .allowMainThreadQueries()
          .build()
      try {
        val migratedProjectRepo = RoomProjectRepository(migratedDb.projectDao())
        val existingProj = migratedProjectRepo.getProjectById("proj_v10")
        assertNotNull(existingProj)
        migratedProjectRepo.saveWorkflowRun(
          WorkflowRun(
            id = "wf_migrated",
            projectId = "proj_v10",
            title = "Post Migration Plan",
            originalUserRequest = "Test",
            planSummary = "Works after v10->v11 migration",
            plannerSource = "Heuristic",
            complexityLevel = RequestComplexityLevel.SIMPLE,
            status = WorkflowRunStatus.DRAFT_PLAN,
            tasks =
              listOf(
                WorkflowTask(
                  id = "t_mig_1",
                  workflowId = "wf_migrated",
                  projectId = "proj_v10",
                  orderIndex = 0,
                  title = "Step 1",
                  description = "Desc",
                  objective = "Obj",
                  roleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
                  status = WorkflowTaskStatus.READY,
                  createdAtEpochMs = now,
                  updatedAtEpochMs = now,
                )
              ),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        )
        val loaded = migratedProjectRepo.getWorkflowRun("wf_migrated")
        assertNotNull(loaded)
        assertEquals(1, loaded?.tasks?.size)
      } finally {
        migratedDb.close()
      }
    }
}
