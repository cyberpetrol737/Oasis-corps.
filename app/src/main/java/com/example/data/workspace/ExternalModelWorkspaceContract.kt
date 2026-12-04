package com.example.data.workspace

import com.example.data.storage.ProjectRepository
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/**
 * Controlled tool contracts exposed by the Oasis Corp workspace to external AI models.
 * Decouples workspace operations from HTTP/provider adapters and does NOT implement any
 * autonomous execution loop or fabricated AI output.
 */
enum class WorkspaceToolName(val wireName: String, val mutatesFiles: Boolean) {
  LIST_FILES("list_files", false),
  READ_FILE("read_file", false),
  CREATE_FILE("create_file", true),
  EDIT_FILE("edit_file", true),
  RENAME_FILE("rename_file", true),
  MOVE_FILE("move_file", true),
  DELETE_FILE("delete_file", true),
  CREATE_DIRECTORY("create_directory", true),
  INSPECT_PROJECT("inspect_project", false),
  INSPECT_PROJECT_CONFIG("inspect_project_config", false),
  PREPARE_CHANGE_SET("prepare_change_set", false),
}

data class WorkspaceToolDefinition(
  val tool: WorkspaceToolName,
  val description: String,
  val requiredParameters: List<String>,
)

data class WorkspaceToolCall(
  val callId: String,
  val tool: WorkspaceToolName,
  val arguments: Map<String, String> = emptyMap(),
  val changeInputs: List<PreparedFileChangeInput> = emptyList(),
)

data class WorkspaceToolExecutionResult(
  val callId: String,
  val tool: WorkspaceToolName,
  val success: Boolean,
  val summary: String,
  val payloadJson: String? = null,
  val errorMessage: String? = null,
)

data class ModelWorkspaceContext(
  val projectConfig: ProjectConfigSnapshot,
  val fileTreePaths: List<String>,
  val includedFiles: List<ProjectFile>,
  val conversationId: String,
  val recentMessages: List<ProjectAiMessage>,
)

enum class ModelGenerationPhase(val label: String) {
  IDLE("Ready"),
  PREPARING_CONTEXT("Preparing project context"),
  WAITING_ON_PROVIDER("Waiting on configured AI provider"),
  THINKING("Model reasoning"),
  STREAMING("Streaming response"),
  EXECUTING_TOOLS("Executing workspace tools"),
  STOPPED("Generation stopped by user"),
  COMPLETED("Response received"),
  FAILED("Request failed"),
}

data class ModelGenerationStatus(
  val phase: ModelGenerationPhase = ModelGenerationPhase.IDLE,
  val providerId: String? = null,
  val providerName: String? = null,
  val modelId: String? = null,
  val activeToolName: String? = null,
  val detail: String? = null,
)

interface ModelGenerationControl {
  fun cancelGeneration(reason: String = "Stopped by user.")
  fun isCancelled(): Boolean
}

class StandardGenerationControl(
  private val onCancelRequested: (String) -> Unit = {},
) : ModelGenerationControl {
  private val cancelled = AtomicBoolean(false)

  override fun cancelGeneration(reason: String) {
    if (cancelled.compareAndSet(false, true)) {
      onCancelRequested(reason)
    }
  }

  override fun isCancelled(): Boolean = cancelled.get()
}

interface ExternalModelWorkspaceBridge {
  val projectId: String

  fun availableTools(): List<WorkspaceToolDefinition>

  suspend fun buildContext(
    conversationId: String,
    includedPaths: Set<String>,
    unsavedOverrides: Map<String, String> = emptyMap(),
  ): ProjectOperationResult<ModelWorkspaceContext>

  suspend fun executeToolCall(
    call: WorkspaceToolCall,
    unsavedOverrides: Map<String, String> = emptyMap(),
    conversationId: String? = null,
    providerName: String? = null,
    modelId: String? = null,
  ): WorkspaceToolExecutionResult
}

/**
 * Default project-scoped implementation connecting external AI model tool requests
 * directly to WorkspaceFileGateway and WorkspaceChangeReviewService.
 */
class OasisWorkspaceBridge(
  private val fileGateway: WorkspaceFileGateway,
  private val changeReviewService: WorkspaceChangeReviewService,
  private val projectRepository: ProjectRepository,
) : ExternalModelWorkspaceBridge {

  override val projectId: String
    get() = fileGateway.projectId

  override fun availableTools(): List<WorkspaceToolDefinition> =
    listOf(
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.LIST_FILES,
        description = "List project files and directories inside the active workspace.",
        requiredParameters = emptyList(),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.READ_FILE,
        description = "Read UTF-8 text content of a single file in the active project.",
        requiredParameters = listOf("path"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.CREATE_FILE,
        description = "Create a new file in the active project.",
        requiredParameters = listOf("path", "content"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.EDIT_FILE,
        description = "Update contents of an existing file in the active project.",
        requiredParameters = listOf("path", "content"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.RENAME_FILE,
        description = "Rename a file or directory within its parent folder.",
        requiredParameters = listOf("oldPath", "newName"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.MOVE_FILE,
        description = "Move a file or directory to another path inside the active project.",
        requiredParameters = listOf("sourcePath", "targetPath"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.DELETE_FILE,
        description = "Delete a file or directory inside the active project.",
        requiredParameters = listOf("path"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.CREATE_DIRECTORY,
        description = "Create a directory path inside the active project.",
        requiredParameters = listOf("path"),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.INSPECT_PROJECT_CONFIG,
        description = "Inspect sanitized project metadata (framework, runtime, build compatibility).",
        requiredParameters = emptyList(),
      ),
      WorkspaceToolDefinition(
        tool = WorkspaceToolName.PREPARE_CHANGE_SET,
        description = "Prepare a reviewable multi-file diff change set with conflict checks before modifying files.",
        requiredParameters = listOf("summary"),
      ),
    )

  override suspend fun buildContext(
    conversationId: String,
    includedPaths: Set<String>,
    unsavedOverrides: Map<String, String>,
  ): ProjectOperationResult<ModelWorkspaceContext> {
    val configResult = fileGateway.inspectProjectConfig()
    if (configResult is ProjectOperationResult.Error) return configResult
    val config = (configResult as ProjectOperationResult.Success).data

    val allFilesResult = fileGateway.listAllFiles()
    if (allFilesResult is ProjectOperationResult.Error) return allFilesResult
    val allFiles = (allFilesResult as ProjectOperationResult.Success).data

    val byPath = allFiles.associateBy { it.path }
    val includedFiles =
      includedPaths.mapNotNull { path ->
        val overrideContent = unsavedOverrides[path]
        val existing = byPath[path]
        when {
          existing != null && !existing.isDirectory && overrideContent != null ->
            existing.copy(content = overrideContent)
          existing != null && !existing.isDirectory ->
            when (val read = fileGateway.readFile(path)) {
              is ProjectOperationResult.Success -> read.data
              is ProjectOperationResult.Error -> existing
            }
          else -> null
        }
      }

    val history =
      projectRepository
        .getAiMessagesForConversation(conversationId)
        .filter { !it.isError }
        .takeLast(16)

    return ProjectOperationResult.Success(
      ModelWorkspaceContext(
        projectConfig = config,
        fileTreePaths = allFiles.sortedBy { it.path.lowercase() }.map { entry ->
          if (entry.isDirectory) "${entry.path}/" else entry.path
        },
        includedFiles = includedFiles,
        conversationId = conversationId,
        recentMessages = history,
      )
    )
  }

  override suspend fun executeToolCall(
    call: WorkspaceToolCall,
    unsavedOverrides: Map<String, String>,
    conversationId: String?,
    providerName: String?,
    modelId: String?,
  ): WorkspaceToolExecutionResult {
    return when (call.tool) {
      WorkspaceToolName.LIST_FILES -> {
        val dir = call.arguments["directoryPath"].orEmpty()
        val result =
          if (dir.isBlank()) fileGateway.listAllFiles() else fileGateway.listFiles(dir)
        when (result) {
          is ProjectOperationResult.Success -> {
            val arr = JSONArray()
            result.data.forEach { file ->
              arr.put(
                JSONObject()
                  .put("path", file.path)
                  .put("isDirectory", file.isDirectory)
                  .put("sizeBytes", file.sizeBytes)
              )
            }
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Listed ${result.data.size} workspace entries.",
              payloadJson = JSONObject().put("entries", arr).toString(),
            )
          }
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.READ_FILE -> {
        val path = call.arguments["path"].orEmpty()
        if (unsavedOverrides.containsKey(path)) {
          val liveContent = unsavedOverrides[path].orEmpty()
          WorkspaceToolExecutionResult(
            callId = call.callId,
            tool = call.tool,
            success = true,
            summary = "Read unsaved editor buffer for $path.",
            payloadJson =
              JSONObject()
                .put("path", path)
                .put("content", liveContent)
                .put("unsaved", true)
                .toString(),
          )
        } else {
          when (val result = fileGateway.readFile(path)) {
            is ProjectOperationResult.Success ->
              WorkspaceToolExecutionResult(
                callId = call.callId,
                tool = call.tool,
                success = true,
                summary = "Read ${result.data.path}.",
                payloadJson =
                  JSONObject()
                    .put("path", result.data.path)
                    .put("content", result.data.content.orEmpty())
                    .toString(),
              )
            is ProjectOperationResult.Error -> failure(call, result.message)
          }
        }
      }

      WorkspaceToolName.CREATE_FILE -> {
        val path = call.arguments["path"].orEmpty()
        val content = call.arguments["content"].orEmpty()
        when (val result = fileGateway.createFile(path, content)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Created ${result.data.path}.",
              payloadJson = JSONObject().put("path", result.data.path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.EDIT_FILE -> {
        val path = call.arguments["path"].orEmpty()
        val content = call.arguments["content"].orEmpty()
        when (val result = fileGateway.editFile(path, content)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Updated ${result.data.path}.",
              payloadJson = JSONObject().put("path", result.data.path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.RENAME_FILE -> {
        val oldPath = call.arguments["oldPath"].orEmpty()
        val newName = call.arguments["newName"].orEmpty()
        when (val result = fileGateway.renameFile(oldPath, newName)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Renamed to ${result.data.path}.",
              payloadJson = JSONObject().put("path", result.data.path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.MOVE_FILE -> {
        val source = call.arguments["sourcePath"].orEmpty()
        val target = call.arguments["targetPath"].orEmpty()
        when (val result = fileGateway.moveFile(source, target)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Moved $source to ${result.data.path}.",
              payloadJson = JSONObject().put("path", result.data.path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.DELETE_FILE -> {
        val path = call.arguments["path"].orEmpty()
        when (val result = fileGateway.deleteFile(path)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Deleted $path.",
              payloadJson = JSONObject().put("deleted", path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.CREATE_DIRECTORY -> {
        val path = call.arguments["path"].orEmpty()
        when (val result = fileGateway.createDirectory(path)) {
          is ProjectOperationResult.Success ->
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Created directory ${result.data.path}.",
              payloadJson = JSONObject().put("path", result.data.path).toString(),
            )
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.INSPECT_PROJECT,
      WorkspaceToolName.INSPECT_PROJECT_CONFIG -> {
        when (val result = fileGateway.inspectProjectConfig()) {
          is ProjectOperationResult.Success -> {
            val snap = result.data
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Inspected config for ${snap.name}.",
              payloadJson =
                JSONObject()
                  .put("projectId", snap.projectId)
                  .put("name", snap.name)
                  .put("description", snap.description)
                  .put("type", snap.type.name)
                  .put("framework", snap.framework.name)
                  .put("runtime", snap.runtime)
                  .put("buildCompatibility", snap.buildCompatibility.name)
                  .put("status", snap.status.name)
                  .put("fileCount", snap.fileCount)
                  .toString(),
            )
          }
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }

      WorkspaceToolName.PREPARE_CHANGE_SET -> {
        val summary = call.arguments["summary"].orEmpty()
        when (
          val result =
            changeReviewService.prepareChangeSet(
              projectId = projectId,
              inputs = call.changeInputs,
              summary = summary,
              conversationId = conversationId,
              providerName = providerName,
              modelId = modelId,
              unsavedEditorFiles = unsavedOverrides,
            )
        ) {
          is ProjectOperationResult.Success -> {
            val cs = result.data
            WorkspaceToolExecutionResult(
              callId = call.callId,
              tool = call.tool,
              success = true,
              summary = "Prepared change set ${cs.id} with ${cs.entries.size} file(s).",
              payloadJson =
                JSONObject()
                  .put("changeSetId", cs.id)
                  .put("status", cs.status.name)
                  .put("entryCount", cs.entries.size)
                  .toString(),
            )
          }
          is ProjectOperationResult.Error -> failure(call, result.message)
        }
      }
    }
  }

  private fun failure(call: WorkspaceToolCall, message: String): WorkspaceToolExecutionResult =
    WorkspaceToolExecutionResult(
      callId = call.callId,
      tool = call.tool,
      success = false,
      summary = message,
      errorMessage = message,
    )
}
