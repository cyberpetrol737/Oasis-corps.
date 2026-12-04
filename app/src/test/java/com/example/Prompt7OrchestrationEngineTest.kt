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
import com.example.data.workspace.ModelGenerationPhase
import com.example.data.workspace.WorkspaceContextAssembler
import com.example.data.workspace.WorkspaceOrchestrationRequest
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceToolTrace
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
class Prompt7OrchestrationEngineTest {

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerRepo: RoomProviderRepository
  private lateinit var fileService: ProjectFileService
  private lateinit var projectService: ProjectService
  private lateinit var providerService: ProviderService
  private lateinit var vault: InMemoryCredentialVault
  private var httpServer: HttpServer? = null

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
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @After
  fun tearDown() {
    httpServer?.stop(0)
    httpServer = null
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.getDatabasePath("migration_v4_v5_test.db").delete()
    Dispatchers.resetMain()
  }

  @Test
  fun `openai sse streaming and multi-step tool loop stages diffable changes without mutating disk`() =
    runTest {
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      httpServer = server
      val capturedBodies = mutableListOf<String>()
      val step = AtomicInteger(0)

      server.createContext("/v1/chat/completions") { exchange ->
        val reqBody = exchange.requestBody.bufferedReader().readText()
        capturedBodies += reqBody
        val currentStep = step.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, 0)
        exchange.responseBody.bufferedWriter().use { out ->
          when (currentStep) {
            1 -> {
              // Reasoning phase + tool call to read_file("index.html")
              out.write("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Checking index.html\"}}]}\n\n")
              out.write("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_read_1\",\"type\":\"function\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"index\"}}]}}]}\n\n")
              out.write("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\".html\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n")
              out.write("data: [DONE]\n\n")
            }
            2 -> {
              // Edit index.html and stage delete_file("script.js")
              val argsEdit = JSONObject().put("path", "index.html").put("content", "<h1>Updated by SSE Tool</h1>").toString()
              val chunkEdit =
                JSONObject()
                  .put(
                    "choices",
                    JSONArray().put(
                      JSONObject().put(
                        "delta",
                        JSONObject().put(
                          "tool_calls",
                          JSONArray().put(
                            JSONObject()
                              .put("index", 0)
                              .put("id", "call_edit_1")
                              .put("type", "function")
                              .put("function", JSONObject().put("name", "edit_file").put("arguments", argsEdit))
                          )
                        )
                      ).put("finish_reason", "tool_calls")
                    )
                  )
              out.write("data: $chunkEdit\n\n")
              out.write("data: [DONE]\n\n")
            }
            else -> {
              out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Updated \"}}]}\n\n")
              out.write("data: {\"choices\":[{\"delta\":{\"content\":\"index.html for review.\"},\"finish_reason\":\"stop\"}]}\n\n")
              out.write("data: [DONE]\n\n")
            }
          }
          out.flush()
        }
      }
      server.start()
      val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

      val project =
        (projectService.createProject(
          CreateProjectRequest(
            name = "SSE Web",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data
      val conv =
        (projectService.createConversation(project.id, "Tool Session") as ProjectOperationResult.Success)
          .data
      projectService.saveAiMessage(
        ProjectAiMessage(
          id = UUID.randomUUID().toString(),
          projectId = project.id,
          conversationId = conv.id,
          role = ProjectAiRole.USER,
          content = "Update index.html heading",
          createdAtEpochMs = System.currentTimeMillis(),
        )
      )

      val createdProvider =
        (providerService.createProvider(
          CreateProviderRequest(
            name = "Loopback OpenAI",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft =
              ApiConfigDraft(
                label = "Local",
                baseUrl = baseUrl,
                adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              ),
            rawApiKey = "sk-secret-openai-9999",
            models = listOf(DraftModelInput("gpt-4o-mini", "GPT-4o Mini", isDefault = true)),
          )
        ) as ProviderOperationResult.Success)
          .data

      val orchestrator = projectService.createAiOrchestrator(providerService)
      val seenPhases = mutableListOf<ModelGenerationPhase>()
      val seenDeltas = mutableListOf<String>()

      val result =
        orchestrator.runTurn(
          WorkspaceOrchestrationRequest(
            projectId = project.id,
            conversationId = conv.id,
            providerId = createdProvider.id,
            providerName = createdProvider.name,
            configId = createdProvider.primaryConfig!!.id,
            adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            modelId = "gpt-4o-mini",
            modelDisplayName = "GPT-4o Mini",
          )
        ) { progress ->
          seenPhases += progress.phase
          if (progress.streamingText.isNotEmpty()) seenDeltas += progress.streamingText
        }

      assertTrue(result.success)
      assertEquals("Updated index.html for review.", result.replyText)
      assertTrue(ModelGenerationPhase.THINKING in seenPhases)
      assertTrue(ModelGenerationPhase.EXECUTING_TOOLS in seenPhases)
      assertTrue(ModelGenerationPhase.STREAMING in seenPhases)
      assertTrue(seenDeltas.any { it.contains("Updated ") })
      assertEquals(2, result.toolTraces.size)
      assertEquals(ToolExecutionOutcome.READ, result.toolTraces[0].outcome)
      assertEquals(ToolExecutionOutcome.STAGED_CHANGE, result.toolTraces[1].outcome)

      // Disk file must NOT be modified prior to user applying the ChangeSet!
      val diskBefore = (fileService.readFile(project.id, "index.html") as ProjectOperationResult.Success).data.content
      assertFalse(diskBefore.orEmpty().contains("Updated by SSE Tool"))
      assertNotNull(result.changeSet)
      assertEquals(1, result.changeSet!!.entries.size)
      assertEquals("<h1>Updated by SSE Tool</h1>", result.changeSet!!.entries.first().proposedContent)

      // Secret key must never leak into any outgoing prompt or trace
      assertFalse(capturedBodies.any { it.contains("sk-secret-openai-9999") })
      // Step 2 payload must include tool result from read_file
      val step2Json = JSONObject(capturedBodies[1])
      val msgs2 = step2Json.getJSONArray("messages")
      assertTrue((0 until msgs2.length()).any { msgs2.getJSONObject(it).optString("role") == "tool" })
    }

  @Test
  fun `anthropic messages adapter handles tool_use, merged tool_result blocks, and sse streaming`() =
    runTest {
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      httpServer = server
      val capturedBodies = mutableListOf<String>()
      val step = AtomicInteger(0)

      server.createContext("/v1/messages") { exchange ->
        capturedBodies += exchange.requestBody.bufferedReader().readText()
        val s = step.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "text/event-stream")
        exchange.sendResponseHeaders(200, 0)
        exchange.responseBody.bufferedWriter().use { out ->
          if (s == 1) {
            out.write("event: content_block_start\n")
            out.write("data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"list_files\",\"input\":{}}}\n\n")
            out.write("event: message_delta\n")
            out.write("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}\n\n")
          } else {
            out.write("event: content_block_start\n")
            out.write("data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\"}}\n\n")
            out.write("event: content_block_delta\n")
            out.write("data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"Analyzing files\"}}\n\n")
            out.write("event: content_block_start\n")
            out.write("data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n")
            out.write("event: content_block_delta\n")
            out.write("data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":\"Inspected Python project.\"}}\n\n")
            out.write("event: message_delta\n")
            out.write("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n")
          }
          out.flush()
        }
      }
      server.start()

      val project =
        (projectService.createProject(
          CreateProjectRequest("Py Tool", "", type = ProjectType.PYTHON, framework = ProjectFramework.PYTHON_STANDARD)
        ) as ProjectOperationResult.Success).data
      val conv = (projectService.createConversation(project.id, "Anthropic") as ProjectOperationResult.Success).data
      projectService.saveAiMessage(
        ProjectAiMessage(UUID.randomUUID().toString(), project.id, conv.id, ProjectAiRole.USER, "List project files", createdAtEpochMs = 1L)
      )

      val prov =
        (providerService.createProvider(
          CreateProviderRequest(
            name = "Loopback Anthropic",
            preset = ProviderPreset.ANTHROPIC_COMPATIBLE,
            configDraft = ApiConfigDraft("Primary", "http://127.0.0.1:${server.address.port}", ProviderAdapterType.ANTHROPIC_MESSAGES),
            rawApiKey = "sk-ant-test",
            models = listOf(DraftModelInput("claude-sonnet-4", "Claude Sonnet 4", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data

      val result =
        projectService.createAiOrchestrator(providerService).runTurn(
          WorkspaceOrchestrationRequest(
            projectId = project.id,
            conversationId = conv.id,
            providerId = prov.id,
            providerName = prov.name,
            configId = prov.primaryConfig!!.id,
            adapterType = ProviderAdapterType.ANTHROPIC_MESSAGES,
            modelId = "claude-sonnet-4",
            modelDisplayName = "Claude Sonnet 4",
          )
        )

      assertTrue(result.success)
      assertEquals("Inspected Python project.", result.replyText)
      assertEquals(1, result.toolTraces.size)
      assertEquals(ToolExecutionOutcome.LISTED, result.toolTraces.first().outcome)

      // Verify step 2 request includes Anthropic tools array and tool_result block
      val req2 = JSONObject(capturedBodies[1])
      assertTrue(req2.has("tools"))
      val req2Msgs = req2.getJSONArray("messages")
      val lastUser = req2Msgs.getJSONObject(req2Msgs.length() - 1)
      assertEquals("user", lastUser.getString("role"))
      assertEquals("tool_result", lastUser.getJSONArray("content").getJSONObject(0).getString("type"))
    }

  @Test
  fun `gemini rest adapter handles functionCall, functionResponse, thought filtering, and sse streaming`() =
    runTest {
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      httpServer = server
      val capturedBodies = mutableListOf<String>()
      val step = AtomicInteger(0)

      server.createContext("/v1beta/models/") { exchange ->
        capturedBodies += exchange.requestBody.bufferedReader().readText()
        val s = step.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "text/event-stream")
        exchange.sendResponseHeaders(200, 0)
        exchange.responseBody.bufferedWriter().use { out ->
          if (s == 1) {
            val callResp =
              JSONObject().put(
                "candidates",
                JSONArray().put(
                  JSONObject().put(
                    "content",
                    JSONObject().put(
                      "parts",
                      JSONArray().put(
                        JSONObject().put(
                          "functionCall",
                          JSONObject().put("name", "inspect_project").put("args", JSONObject()),
                        )
                      )
                    )
                  )
                )
              )
            out.write("data: $callResp\n\n")
          } else {
            val thoughtChunk =
              """{"candidates":[{"content":{"parts":[{"thought":true,"text":"Internal reasoning should stay hidden"}]}}]}"""
            val answerChunk =
              """{"candidates":[{"content":{"parts":[{"text":"Gemini verified workspace."}]},"finishReason":"STOP"}]}"""
            out.write("data: $thoughtChunk\n\n")
            out.write("data: $answerChunk\n\n")
          }
          out.flush()
        }
      }
      server.start()

      val project =
        (projectService.createProject(
          CreateProjectRequest("Gemini App", "", type = ProjectType.JS_TS, framework = ProjectFramework.TS_MODULE)
        ) as ProjectOperationResult.Success).data
      val conv = (projectService.createConversation(project.id, "Gemini") as ProjectOperationResult.Success).data
      projectService.saveAiMessage(
        ProjectAiMessage(UUID.randomUUID().toString(), project.id, conv.id, ProjectAiRole.USER, "Inspect workspace", createdAtEpochMs = 1L)
      )

      val prov =
        (providerService.createProvider(
          CreateProviderRequest(
            name = "Loopback Gemini",
            preset = ProviderPreset.GOOGLE_GEMINI,
            configDraft = ApiConfigDraft("Gemini", "http://127.0.0.1:${server.address.port}/v1beta", ProviderAdapterType.GOOGLE_GEMINI),
            rawApiKey = "AIza-fake-test-key",
            models = listOf(DraftModelInput("gemini-2.5-flash", "Gemini 2.5 Flash", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data

      val result =
        projectService.createAiOrchestrator(providerService).runTurn(
          WorkspaceOrchestrationRequest(
            projectId = project.id,
            conversationId = conv.id,
            providerId = prov.id,
            providerName = prov.name,
            configId = prov.primaryConfig!!.id,
            adapterType = ProviderAdapterType.GOOGLE_GEMINI,
            modelId = "gemini-2.5-flash",
            modelDisplayName = "Gemini 2.5 Flash",
          )
        )

      assertTrue(result.success)
      assertEquals("Gemini verified workspace.", result.replyText)
      assertFalse(result.replyText.contains("Internal reasoning"))
      assertEquals(ToolExecutionOutcome.INSPECTED, result.toolTraces.first().outcome)

      val req2 = JSONObject(capturedBodies[1])
      assertTrue(req2.has("tools"))
      val contents2 = req2.getJSONArray("contents")
      val lastUserParts = contents2.getJSONObject(contents2.length() - 1).getJSONArray("parts")
      assertTrue(lastUserParts.getJSONObject(0).has("functionResponse"))
    }

  @Test
  fun `safeguards block path traversal, cap repeated failures, and stage rename and delete for review`() =
    runTest {
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      httpServer = server
      val step = AtomicInteger(0)

      server.createContext("/v1/chat/completions") { exchange ->
        exchange.requestBody.bufferedReader().readText()
        val s = step.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "application/json")
        val body =
          when (s) {
            1 -> {
              // Traversal attempt + rename_file + delete_file
              val toolCalls =
                JSONArray()
                  .put(
                    JSONObject()
                      .put("id", "c1")
                      .put("type", "function")
                      .put("function", JSONObject().put("name", "read_file").put("arguments", """{"path":"../../etc/passwd"}"""))
                  )
                  .put(
                    JSONObject()
                      .put("id", "c2")
                      .put("type", "function")
                      .put("function", JSONObject().put("name", "rename_file").put("arguments", """{"oldPath":"src/styles.css","newName":"theme.css"}"""))
                  )
                  .put(
                    JSONObject()
                      .put("id", "c3")
                      .put("type", "function")
                      .put("function", JSONObject().put("name", "delete_file").put("arguments", """{"path":"src/main.js"}"""))
                  )
              JSONObject()
                .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls", toolCalls))))
                .toString()
            }
            else ->
              JSONObject()
                .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", "Staged rename & delete; traversal blocked."))))
                .toString()
          }
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
      server.start()

      val project =
        (projectService.createProject(
          CreateProjectRequest("Guardrails", "", type = ProjectType.WEB_APP, framework = ProjectFramework.VANILLA_WEB)
        ) as ProjectOperationResult.Success).data
      val conv = (projectService.createConversation(project.id) as ProjectOperationResult.Success).data
      projectService.saveAiMessage(
        ProjectAiMessage(UUID.randomUUID().toString(), project.id, conv.id, ProjectAiRole.USER, "Test guardrails", createdAtEpochMs = 1L)
      )

      val prov =
        (providerService.createProvider(
          CreateProviderRequest(
            name = "Non-SSE OpenAI",
            preset = ProviderPreset.OPENAI_COMPATIBLE,
            configDraft = ApiConfigDraft("Fallback", "http://127.0.0.1:${server.address.port}/v1", ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
            rawApiKey = "sk-guard",
            models = listOf(DraftModelInput("model-json", "JSON Model", isDefault = true)),
          )
        ) as ProviderOperationResult.Success).data

      val result =
        projectService.createAiOrchestrator(providerService).runTurn(
          WorkspaceOrchestrationRequest(
            projectId = project.id,
            conversationId = conv.id,
            providerId = prov.id,
            providerName = prov.name,
            configId = prov.primaryConfig!!.id,
            adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            modelId = "model-json",
            modelDisplayName = "JSON Model",
          )
        )

      assertTrue(result.success)
      assertEquals(ToolExecutionOutcome.REJECTED, result.toolTraces[0].outcome)
      assertEquals(ToolExecutionOutcome.STAGED_CHANGE, result.toolTraces[1].outcome)
      assertEquals(ToolExecutionOutcome.STAGED_CHANGE, result.toolTraces[2].outcome)

      // Both rename (DELETE src/styles.css + CREATE src/theme.css) and delete (DELETE src/main.js) are staged, NOT written yet
      val cs = result.changeSet!!
      assertEquals(3, cs.entries.size)
      assertTrue(cs.entries.any { it.path == "src/styles.css" && it.operation == ChangeOperationType.DELETE })
      assertTrue(cs.entries.any { it.path == "src/theme.css" && it.operation == ChangeOperationType.CREATE })
      assertTrue(cs.entries.any { it.path == "src/main.js" && it.operation == ChangeOperationType.DELETE })
      assertTrue(fileService.readFile(project.id, "src/main.js") is ProjectOperationResult.Success)
      assertTrue(fileService.readFile(project.id, "src/styles.css") is ProjectOperationResult.Success)
    }

  @Test
  fun `orchestrator stops cleanly on repeated tool failures and surfaces honest auth or context errors`() =
    runTest {
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      httpServer = server

      server.createContext("/repeat/chat/completions") { exchange ->
        exchange.requestBody.bufferedReader().readText()
        exchange.responseHeaders.add("Content-Type", "application/json")
        val body =
          """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"missing.kt\"}"}}]}}]}"""
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
      server.createContext("/auth/chat/completions") { exchange ->
        exchange.requestBody.bufferedReader().readText()
        val body = """{"error":{"message":"Invalid API key provided."}}"""
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(401, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
      server.createContext("/ctx/chat/completions") { exchange ->
        exchange.requestBody.bufferedReader().readText()
        val body = """{"error":{"message":"This model's maximum context length is 8192 tokens."}}"""
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(400, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
      server.createContext("/notools/chat/completions") { exchange ->
        val reqJson = JSONObject(exchange.requestBody.bufferedReader().readText())
        if (reqJson.has("tools")) {
          val err = """{"error":{"message":"Tool use is not supported by this model."}}"""
          val bytes = err.toByteArray()
          exchange.sendResponseHeaders(400, bytes.size.toLong())
          exchange.responseBody.use { it.write(bytes) }
        } else {
          val ok = """{"choices":[{"message":{"role":"assistant","content":"Plain chat response without tools."}}]}"""
          val bytes = ok.toByteArray()
          exchange.sendResponseHeaders(200, bytes.size.toLong())
          exchange.responseBody.use { it.write(bytes) }
        }
      }
      server.start()
      val host = "http://127.0.0.1:${server.address.port}"

      val project =
        (projectService.createProject(
          CreateProjectRequest("Error Tests", "", type = ProjectType.BLANK, framework = ProjectFramework.NONE)
        ) as ProjectOperationResult.Success).data
      val conv = (projectService.createConversation(project.id) as ProjectOperationResult.Success).data
      projectService.saveAiMessage(
        ProjectAiMessage(UUID.randomUUID().toString(), project.id, conv.id, ProjectAiRole.USER, "Go", createdAtEpochMs = 1L)
      )

      suspend fun runAgainst(path: String): com.example.data.workspace.WorkspaceOrchestrationResult {
        val prov =
          (providerService.createProvider(
            CreateProviderRequest(
              name = "Test $path",
              preset = ProviderPreset.CUSTOM_GATEWAY,
              configDraft = ApiConfigDraft("Cfg", "$host$path", ProviderAdapterType.OPENAI_CHAT_COMPLETIONS),
              rawApiKey = "sk-test-secret",
              models = listOf(DraftModelInput("m1", "M1", isDefault = true)),
            )
          ) as ProviderOperationResult.Success).data
        return projectService.createAiOrchestrator(providerService).runTurn(
          WorkspaceOrchestrationRequest(
            projectId = project.id,
            conversationId = conv.id,
            providerId = prov.id,
            providerName = prov.name,
            configId = prov.primaryConfig!!.id,
            adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            modelId = "m1",
            modelDisplayName = "M1",
          )
        )
      }

      val repeatRes = runAgainst("/repeat")
      assertTrue(repeatRes.success)
      assertEquals(3, repeatRes.toolTraces.size)
      assertTrue(repeatRes.capabilityNotice.orEmpty().contains("repeated failures"))

      val authRes = runAgainst("/auth")
      assertFalse(authRes.success)
      assertEquals(ProviderErrorCategory.AUTHENTICATION, authRes.errorCategory)

      val ctxRes = runAgainst("/ctx")
      assertFalse(ctxRes.success)
      assertEquals(ProviderErrorCategory.CONTEXT_LENGTH, ctxRes.errorCategory)

      val noToolsRes = runAgainst("/notools")
      assertTrue(noToolsRes.success)
      assertEquals("Plain chat response without tools.", noToolsRes.replyText)
      assertTrue(noToolsRes.capabilityNotice.orEmpty().contains("native tool calling is unsupported"))
    }

  @Test
  fun `context assembler prioritizes manifests and unsaved buffers and summarizes older history`() =
    runTest {
      val project =
        (projectService.createProject(
          CreateProjectRequest("Context Priority", "", type = ProjectType.JS_TS, framework = ProjectFramework.TS_MODULE)
        ) as ProjectOperationResult.Success).data
      val files = projectRepo.getFilesForProject(project.id)
      val snap =
        (projectService.fileGatewayFor(project.id).inspectProjectConfig() as ProjectOperationResult.Success)
          .data

      val longHistory =
        (1..12).map { idx ->
          ProjectAiMessage(
            id = "m$idx",
            projectId = project.id,
            conversationId = "c1",
            role = if (idx % 2 == 1) ProjectAiRole.USER else ProjectAiRole.ASSISTANT,
            content = "Turn $idx discussion " + "x".repeat(400),
            createdAtEpochMs = idx * 1000L,
          )
        }

      val assembled =
        WorkspaceContextAssembler.assemble(
          config = snap,
          allFiles = files,
          explicitIncludedPaths = setOf("src/index.ts"),
          unsavedOverrides = mapOf("src/index.ts" to "// unsaved edit\nexport const x = 42;"),
          conversationHistory = longHistory,
          nativeToolsEnabled = true,
          contextWindowTokens = 8_000,
        )

      assertTrue("src/index.ts" in assembled.includedFilePaths)
      assertTrue(assembled.includedFilePaths.any { it == "package.json" || it == "tsconfig.json" })
      assertTrue(assembled.systemPrompt.contains("[UNSAVED EDITOR BUFFER]"))
      assertTrue(assembled.systemPrompt.contains("export const x = 42;"))
      assertTrue(assembled.systemPrompt.contains("PATH NAMES ONLY"))
      assertTrue(assembled.summarizedOlderCount > 0)
      assertTrue(assembled.systemPrompt.contains("Summary of Earlier Conversation Turns"))
    }

  @Test
  fun `room migration v4 to v5 preserves ai messages and adds toolCallsJson and capabilityNotice`() {
    val dbName = "migration_v4_v5_test.db"
    val helperFactory = FrameworkSQLiteOpenHelperFactory()
    val config =
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbName)
        .callback(
          object : SupportSQLiteOpenHelper.Callback(4) {
            override fun onCreate(db: SupportSQLiteDatabase) {
              db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `type` TEXT NOT NULL, `framework` TEXT NOT NULL, `runtime` TEXT NOT NULL, `buildTarget` TEXT NOT NULL, `buildCompatibility` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `category` TEXT NOT NULL, `templateId` TEXT NOT NULL, `rootPath` TEXT NOT NULL, `status` TEXT NOT NULL, `archived` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, `lastOpenedAtEpochMs` INTEGER, `version` INTEGER NOT NULL, `activeBranch` TEXT, PRIMARY KEY(`id`))")
              db.execSQL("CREATE TABLE IF NOT EXISTS `project_files` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `path` TEXT NOT NULL, `name` TEXT NOT NULL, `extension` TEXT NOT NULL, `isDirectory` INTEGER NOT NULL, `content` TEXT, `mimeType` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_files_projectId` ON `project_files` (`projectId`)")
              db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_project_files_projectId_path` ON `project_files` (`projectId`, `path`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `project_activity` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `type` TEXT NOT NULL, `summary` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_projectId` ON `project_activity` (`projectId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_activity_timestampEpochMs` ON `project_activity` (`timestampEpochMs`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `project_ai_conversations` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `selectedProviderId` TEXT, `selectedConfigId` TEXT, `selectedModelId` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_conversations_projectId` ON `project_ai_conversations` (`projectId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_conversations_projectId_updatedAtEpochMs` ON `project_ai_conversations` (`projectId`, `updatedAtEpochMs`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `project_ai_messages` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `conversationId` TEXT, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `providerName` TEXT, `modelId` TEXT, `proposedFilesJson` TEXT NOT NULL, `appliedPathsJson` TEXT NOT NULL, `changeSetId` TEXT, `isError` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId` ON `project_ai_messages` (`projectId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId_createdAtEpochMs` ON `project_ai_messages` (`projectId`, `createdAtEpochMs`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_conversationId` ON `project_ai_messages` (`conversationId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_ai_messages_conversationId_createdAtEpochMs` ON `project_ai_messages` (`conversationId`, `createdAtEpochMs`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `project_change_sets` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `conversationId` TEXT, `messageId` TEXT, `providerName` TEXT, `modelId` TEXT, `summary` TEXT NOT NULL, `status` TEXT NOT NULL, `entriesJson` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_change_sets_projectId` ON `project_change_sets` (`projectId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_change_sets_projectId_createdAtEpochMs` ON `project_change_sets` (`projectId`, `createdAtEpochMs`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `ai_providers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `preset` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
              db.execSQL("CREATE TABLE IF NOT EXISTS `provider_api_configs` (`id` TEXT NOT NULL, `providerId` TEXT NOT NULL, `label` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `adapterType` TEXT NOT NULL, `credentialId` TEXT NOT NULL, `hasApiKey` INTEGER NOT NULL, `maskedApiKey` TEXT, `organizationId` TEXT, `projectId` TEXT, `customHeadersJson` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `defaultModelId` TEXT, `connectionStatus` TEXT NOT NULL, `lastSuccessfulTestEpochMs` INTEGER, `lastFailedTestEpochMs` INTEGER, `lastErrorCategory` TEXT, `lastErrorMessage` TEXT, `lastLatencyMs` INTEGER, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_api_configs_providerId` ON `provider_api_configs` (`providerId`)")
              db.execSQL("CREATE TABLE IF NOT EXISTS `provider_models` (`id` TEXT NOT NULL, `providerId` TEXT NOT NULL, `configId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `origin` TEXT NOT NULL, `capabilitiesCsv` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `contextWindowTokens` INTEGER, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_models_providerId` ON `provider_models` (`providerId`)")
              db.execSQL("CREATE INDEX IF NOT EXISTS `index_provider_models_configId` ON `provider_models` (`configId`)")
              db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_provider_models_configId_modelId` ON `provider_models` (`configId`, `modelId`)")
              db.execSQL("INSERT INTO `projects` VALUES ('p1','Migrated','','WEB_APP','VANILLA_WEB','Browser','ANDROID_APK','WEB_WRAPPER_CANDIDATE','web','','web_vanilla','oasis_projects/p1','ACTIVE',0,100,100,100,1,NULL)")
              db.execSQL("INSERT INTO `project_ai_conversations` VALUES ('c1','p1','General',NULL,NULL,NULL,100,100)")
              db.execSQL("INSERT INTO `project_ai_messages` VALUES ('msg1','p1','c1','ASSISTANT','Legacy reply','OpenAI','gpt-4o','[]','[]',NULL,0,200)")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
          }
        )
        .build()

    helperFactory.create(config).writableDatabase.close()

    val migratedDb =
      Room.databaseBuilder(context, OasisDatabase::class.java, dbName)
        .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    try {
      runTest {
        val repo = RoomProjectRepository(migratedDb.projectDao())
        val existing = repo.getAiMessageById("msg1")
        assertNotNull(existing)
        assertEquals("Legacy reply", existing!!.content)
        assertTrue(existing.toolTraces.isEmpty())
        assertNull(existing.capabilityNotice)

        val trace =
          WorkspaceToolTrace(
            id = "t1",
            toolName = "read_file",
            argumentsSummary = "index.html",
            outcome = ToolExecutionOutcome.READ,
            summary = "Read index.html",
            timestampEpochMs = 300L,
          )
        repo.saveAiMessage(
          existing.copy(
            toolTraces = listOf(trace),
            capabilityNotice = "Streaming active",
          )
        )
        val reloaded = repo.getAiMessageById("msg1")!!
        assertEquals(1, reloaded.toolTraces.size)
        assertEquals("read_file", reloaded.toolTraces[0].toolName)
        assertEquals("Streaming active", reloaded.capabilityNotice)
      }
    } finally {
      migratedDb.close()
    }
  }
}
