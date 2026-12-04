package com.example.data.projects

import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.ExternalModelWorkspaceBridge
import com.example.data.workspace.OasisWorkspaceBridge
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.data.workspace.ToolExecutionGateway
import com.example.data.workspace.WorkspaceChangeReviewService
import com.example.data.workspace.WorkspaceFileGateway
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectStatus
import com.example.domain.model.ProjectType
import com.example.domain.model.TargetPlatform
import com.example.domain.model.WorkspaceChangeSet
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class CreateProjectRequest(
  val name: String,
  val description: String = "",
  val category: String = "",
  val iconKey: String = "",
  val type: ProjectType,
  val framework: ProjectFramework,
)

/**
 * Primary Project Management Service for Oasis Corp.
 * Coordinates project creation, atomic file-sandbox initialization, duplication,
 * metadata updates, archiving, deletion, ZIP export/import, controlled workspace
 * gateways, multi-conversation persistence, and change review.
 */
class ProjectService(
  val repository: ProjectRepository,
  val fileService: ProjectFileService,
  val archiveService: ProjectArchiveService = ProjectArchiveService(),
  val permissionEngine: PermissionAuthorizationEngine? = null,
  val auditLogger: SecurityAuditLogger? = permissionEngine?.auditLogger,
  val toolGateway: ToolExecutionGateway? = null,
) {
  private val projectRepository: ProjectRepository
    get() = repository

  val changeReviewService: WorkspaceChangeReviewService by lazy {
    WorkspaceChangeReviewService(projectRepository, fileService)
  }

  val projects: Flow<List<Project>> = projectRepository.projects

  fun fileGatewayFor(projectId: String): WorkspaceFileGateway =
    ProjectWorkspaceFileGateway(
      projectId = projectId,
      projectRepository = projectRepository,
      fileService = fileService,
      permissionEngine = permissionEngine,
      auditLogger = auditLogger,
    )

  fun workspaceBridgeFor(projectId: String): ExternalModelWorkspaceBridge =
    OasisWorkspaceBridge(
      fileGateway = fileGatewayFor(projectId),
      changeReviewService = changeReviewService,
      projectRepository = projectRepository,
    )

  fun createAiOrchestrator(
    providerService: com.example.data.providers.ProviderService,
    permissionEngineOverride: PermissionAuthorizationEngine? = null,
    auditLoggerOverride: SecurityAuditLogger? = null,
    toolGatewayOverride: ToolExecutionGateway? = null,
    maxMcpToolsInContext: suspend () -> Int = { 24 },
    collectExtraSecrets: suspend () -> List<String> = { emptyList() },
    skillActivationEngine: com.example.data.skills.SkillActivationEngine? = null,
  ): com.example.data.workspace.WorkspaceAiOrchestrator {
    val effectivePermEngine =
      permissionEngineOverride ?: permissionEngine ?: PermissionAuthorizationEngine(projectRepository)
    val effectiveAudit = auditLoggerOverride ?: auditLogger ?: effectivePermEngine.auditLogger
    val effectiveGateway =
      toolGatewayOverride ?: toolGateway ?: ToolExecutionGateway(effectivePermEngine, effectiveAudit)
    return com.example.data.workspace.WorkspaceAiOrchestrator(
      projectRepository = projectRepository,
      fileService = fileService,
      changeReviewService = changeReviewService,
      providerService = providerService,
      permissionEngine = effectivePermEngine,
      auditLogger = effectiveAudit,
      toolGateway = effectiveGateway,
      maxMcpToolsInContext = maxMcpToolsInContext,
      collectExtraSecrets = collectExtraSecrets,
      skillActivationEngine = skillActivationEngine,
    )
  }

  fun observeProject(projectId: String): Flow<Project?> =
    projectRepository.observeProject(projectId)

  fun observeFiles(projectId: String): Flow<List<ProjectFile>> =
    projectRepository.observeProjectFiles(projectId)

  fun observeActivity(projectId: String): Flow<List<ProjectActivityEvent>> =
    projectRepository.observeProjectActivity(projectId)

  fun observeConversations(projectId: String): Flow<List<ProjectAiConversation>> =
    projectRepository.observeConversations(projectId)

  fun observePreviewConfig(projectId: String): Flow<ProjectPreviewConfig?> =
    projectRepository.observePreviewConfig(projectId)

  suspend fun getPreviewConfig(projectId: String): ProjectPreviewConfig =
    withContext(Dispatchers.IO) {
      projectRepository.getPreviewConfig(projectId) ?: ProjectPreviewConfig(projectId = projectId)
    }

  suspend fun savePreviewConfig(config: ProjectPreviewConfig) {
    withContext(Dispatchers.IO) {
      projectRepository.savePreviewConfig(config)
    }
  }

  fun observeDiagnosticRuns(projectId: String): Flow<List<DiagnosticRunRecord>> =
    projectRepository.observeDiagnosticRuns(projectId)

  suspend fun getDiagnosticRuns(projectId: String): List<DiagnosticRunRecord> =
    withContext(Dispatchers.IO) { projectRepository.getDiagnosticRuns(projectId) }

  suspend fun saveDiagnosticRun(record: DiagnosticRunRecord, activitySummary: String? = null) {
    withContext(Dispatchers.IO) {
      projectRepository.saveDiagnosticRun(record)
      val existing = projectRepository.getProjectById(record.projectId)
      if (existing != null && !activitySummary.isNullOrBlank()) {
        val type =
          if (record.testReport != null) ProjectActivityType.TESTS_RUN
          else ProjectActivityType.DIAGNOSTICS_RUN
        projectRepository.updateProject(
          project = existing,
          activity =
            ProjectActivityEvent(
              id = UUID.randomUUID().toString(),
              projectId = record.projectId,
              type = type,
              summary = activitySummary,
              timestampEpochMs = record.timestampEpochMs,
            ),
        )
      }
    }
  }

  suspend fun clearDiagnosticRuns(projectId: String) {
    withContext(Dispatchers.IO) {
      projectRepository.clearDiagnosticRunsForProject(projectId)
    }
  }

  suspend fun createConversation(
    projectId: String,
    title: String? = null,
    selectedProviderId: String? = null,
    selectedConfigId: String? = null,
    selectedModelId: String? = null,
  ): ProjectOperationResult<ProjectAiConversation> =
    withContext(Dispatchers.IO) {
      projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val existing = projectRepository.getConversations(projectId)
      val cleanTitle =
        title?.trim()?.takeIf { it.isNotEmpty() } ?: "Session ${existing.size + 1}"
      val now = System.currentTimeMillis()
      val conversation =
        ProjectAiConversation(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          title = cleanTitle.take(60),
          selectedProviderId = selectedProviderId,
          selectedConfigId = selectedConfigId,
          selectedModelId = selectedModelId,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      projectRepository.saveConversation(conversation)
      ProjectOperationResult.Success(conversation)
    }

  suspend fun renameConversation(
    conversationId: String,
    newTitle: String,
  ): ProjectOperationResult<ProjectAiConversation> =
    withContext(Dispatchers.IO) {
      val clean = newTitle.trim()
      if (clean.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Conversation title cannot be empty.")
      }
      val existing =
        projectRepository.getConversationById(conversationId)
          ?: return@withContext ProjectOperationResult.Error("Conversation not found.")
      val updated =
        existing.copy(title = clean.take(60), updatedAtEpochMs = System.currentTimeMillis())
      projectRepository.saveConversation(updated)
      ProjectOperationResult.Success(updated)
    }

  suspend fun updateConversationBinding(
    conversationId: String,
    providerId: String?,
    configId: String?,
    modelId: String?,
  ) {
    withContext(Dispatchers.IO) {
      val existing = projectRepository.getConversationById(conversationId) ?: return@withContext
      val updated =
        existing.copy(
          selectedProviderId = providerId,
          selectedConfigId = configId,
          selectedModelId = modelId,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveConversation(updated)
    }
  }

  suspend fun deleteConversation(conversationId: String): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      projectRepository.deleteConversation(conversationId)
      ProjectOperationResult.Success(Unit)
    }

  fun observeAiMessages(projectId: String): Flow<List<ProjectAiMessage>> =
    projectRepository.observeAiMessages(projectId)

  fun observeAiMessagesForConversation(conversationId: String): Flow<List<ProjectAiMessage>> =
    projectRepository.observeAiMessagesForConversation(conversationId)

  suspend fun saveAiMessage(message: ProjectAiMessage) {
    withContext(Dispatchers.IO) {
      projectRepository.saveAiMessage(message)
      val convId = message.conversationId
      if (convId != null) {
        val conv = projectRepository.getConversationById(convId)
        if (conv != null) {
          projectRepository.saveConversation(conv.copy(updatedAtEpochMs = message.createdAtEpochMs))
        }
      }
    }
  }

  suspend fun getAiMessageById(messageId: String): ProjectAiMessage? =
    withContext(Dispatchers.IO) { projectRepository.getAiMessageById(messageId) }

  suspend fun clearAiMessages(projectId: String) {
    withContext(Dispatchers.IO) {
      projectRepository.clearAiMessages(projectId)
    }
  }

  suspend fun clearAiMessagesForConversation(conversationId: String) {
    withContext(Dispatchers.IO) {
      projectRepository.clearAiMessagesForConversation(conversationId)
    }
  }

  fun observeChangeSets(projectId: String): Flow<List<WorkspaceChangeSet>> =
    projectRepository.observeChangeSets(projectId)

  suspend fun getChangeSetById(changeSetId: String): WorkspaceChangeSet? =
    withContext(Dispatchers.IO) { projectRepository.getChangeSetById(changeSetId) }

  suspend fun recordAiChangesApplied(
    projectId: String,
    appliedPaths: List<String>,
    modelId: String?,
  ) {
    withContext(Dispatchers.IO) {
      val existing = projectRepository.getProjectById(projectId) ?: return@withContext
      val now = System.currentTimeMillis()
      val summary =
        buildString {
          append("Applied AI edits to ${appliedPaths.size} file(s): ")
          append(appliedPaths.joinToString(", "))
          if (!modelId.isNullOrBlank()) append(" [$modelId]")
        }
      projectRepository.updateProject(
        project = existing.copy(updatedAtEpochMs = now),
        activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            type = ProjectActivityType.AI_ASSIST_APPLIED,
            summary = summary,
            timestampEpochMs = now,
          ),
      )
    }
  }

  suspend fun createProject(request: CreateProjectRequest): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val cleanName =
        ProjectValidation.validateProjectName(request.name).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid project name.")
        }

      if (request.type !in request.framework.supportedTypes) {
        return@withContext ProjectOperationResult.Error(
          "Selected framework is not compatible with ${request.type.displayName}."
        )
      }

      val template = ProjectTemplateRegistry.findForFramework(request.framework)
      val projectId = UUID.randomUUID().toString()
      val now = System.currentTimeMillis()
      val rootDir = fileService.projectDirectory(projectId)

      val project =
        Project(
          id = projectId,
          name = cleanName,
          description = request.description.trim(),
          type = request.type,
          framework = request.framework,
          runtime = template.runtimeName,
          buildTarget = TargetPlatform.ANDROID_APK,
          buildCompatibility = template.buildCompatibility,
          iconKey = request.iconKey.ifBlank { request.type.defaultIconKey },
          category = request.category.trim(),
          templateId = template.templateId,
          rootPath = "oasis_projects/$projectId",
          status = ProjectStatus.ACTIVE,
          archived = false,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
          lastOpenedAtEpochMs = now,
          version = 1,
        )

      val templateEntries = template.generateEntries(cleanName, project.description, projectId)
      val fileEntities =
        templateEntries.map { entry ->
          val entryName = entry.path.substringAfterLast('/')
          val contentBytes = entry.content?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L
          ProjectFile(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = entry.path,
            name = entryName,
            extension = if (entry.isDirectory) "" else ProjectValidation.extractExtension(entryName),
            isDirectory = entry.isDirectory,
            content = entry.content,
            mimeType = ProjectValidation.inferMimeType(entryName, entry.isDirectory),
            sizeBytes = contentBytes,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        }

      val initialActivity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          type = ProjectActivityType.CREATED,
          summary = "Created ${request.type.displayName} (${request.framework.displayName})",
          timestampEpochMs = now,
        )

      try {
        writeEntriesAtomically(rootDir, fileEntities)
        projectRepository.insertProjectGraph(project, fileEntities, initialActivity)
        ProjectOperationResult.Success(project)
      } catch (e: Exception) {
        rootDir.deleteRecursively()
        ProjectOperationResult.Error(
          "Project initialization failed: ${e.message ?: "storage error"}"
        )
      }
    }

  suspend fun openProject(projectId: String): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val existing = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val updated = existing.copy(lastOpenedAtEpochMs = System.currentTimeMillis())
      try {
        projectRepository.updateProject(updated, activity = null)
        ProjectOperationResult.Success(updated)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Could not open project.")
      }
    }

  suspend fun renameProject(
    projectId: String,
    newName: String,
  ): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val cleanName =
        ProjectValidation.validateProjectName(newName).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid project name.")
        }
      val existing = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      if (existing.name == cleanName) {
        return@withContext ProjectOperationResult.Success(existing)
      }
      val now = System.currentTimeMillis()
      val updated = existing.copy(name = cleanName, updatedAtEpochMs = now)
      val activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          type = ProjectActivityType.RENAMED,
          summary = "Renamed from \"${existing.name}\" to \"$cleanName\"",
          timestampEpochMs = now,
        )
      try {
        projectRepository.updateProject(updated, activity)
        ProjectOperationResult.Success(updated)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to rename project.")
      }
    }

  suspend fun updateProjectMetadata(
    projectId: String,
    name: String,
    description: String,
    category: String,
  ): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val cleanName =
        ProjectValidation.validateProjectName(name).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid project name.")
        }
      val existing = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")

      val now = System.currentTimeMillis()
      val updated =
        existing.copy(
          name = cleanName,
          description = description.trim(),
          category = category.trim(),
          updatedAtEpochMs = now,
        )
      val activityType =
        if (existing.name != cleanName) ProjectActivityType.RENAMED
        else ProjectActivityType.METADATA_UPDATED
      val summary =
        if (existing.name != cleanName) "Renamed to \"$cleanName\" and updated metadata"
        else "Updated project description and metadata"

      val activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          type = activityType,
          summary = summary,
          timestampEpochMs = now,
        )
      try {
        projectRepository.updateProject(updated, activity)
        ProjectOperationResult.Success(updated)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to update project metadata.")
      }
    }

  suspend fun duplicateProject(projectId: String): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val source = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Source project not found.")
      val sourceFiles = projectRepository.getFilesForProject(projectId)

      val newId = UUID.randomUUID().toString()
      val now = System.currentTimeMillis()
      val candidateName = "${source.name} (Copy)".take(60)
      val newDir = fileService.projectDirectory(newId)

      val duplicatedProject =
        source.copy(
          id = newId,
          name = candidateName,
          rootPath = "oasis_projects/$newId",
          archived = false,
          status = ProjectStatus.ACTIVE,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
          lastOpenedAtEpochMs = null,
        )

      val duplicatedFiles =
        sourceFiles.map { file ->
          file.copy(
            id = UUID.randomUUID().toString(),
            projectId = newId,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        }

      val activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = newId,
          type = ProjectActivityType.DUPLICATED,
          summary = "Duplicated from \"${source.name}\"",
          timestampEpochMs = now,
        )

      try {
        writeEntriesAtomically(newDir, duplicatedFiles)
        projectRepository.insertProjectGraph(duplicatedProject, duplicatedFiles, activity)
        ProjectOperationResult.Success(duplicatedProject)
      } catch (e: Exception) {
        newDir.deleteRecursively()
        ProjectOperationResult.Error("Failed to duplicate project: ${e.message ?: "storage error"}")
      }
    }

  suspend fun archiveProject(projectId: String): ProjectOperationResult<Project> =
    updateArchiveState(projectId, archived = true)

  suspend fun restoreProject(projectId: String): ProjectOperationResult<Project> =
    updateArchiveState(projectId, archived = false)

  private suspend fun updateArchiveState(
    projectId: String,
    archived: Boolean,
  ): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val existing = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val now = System.currentTimeMillis()
      val updated =
        existing.copy(
          archived = archived,
          status = if (archived) ProjectStatus.ARCHIVED else ProjectStatus.ACTIVE,
          updatedAtEpochMs = now,
        )
      val activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          type = if (archived) ProjectActivityType.ARCHIVED else ProjectActivityType.RESTORED,
          summary = if (archived) "Archived project" else "Restored project from archive",
          timestampEpochMs = now,
        )
      try {
        projectRepository.updateProject(updated, activity)
        ProjectOperationResult.Success(updated)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to update archive state.")
      }
    }

  suspend fun deleteProject(projectId: String): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      try {
        projectRepository.deleteProjectById(projectId)
        val rootDir = fileService.projectDirectory(projectId)
        if (rootDir.exists()) {
          rootDir.deleteRecursively()
        }
        val buildDir = File(fileService.appContext.filesDir, "oasis_builds/$projectId")
        if (buildDir.exists()) {
          buildDir.deleteRecursively()
        }
        ProjectOperationResult.Success(Unit)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to delete project: ${e.message ?: "storage error"}")
      }
    }

  suspend fun exportProjectToZip(
    projectId: String,
    outputStream: OutputStream,
  ): ProjectOperationResult<Int> =
    withContext(Dispatchers.IO) {
      val project = projectRepository.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val files = projectRepository.getFilesForProject(projectId)
      val result =
        archiveService.exportProjectToZip(
          project = project,
          files = files,
          outputStream = outputStream,
          excludeSecretFiles = true,
          onSecretFilesSkipped = { skipped ->
            skipped.forEach { secretPath ->
              auditLogger?.logCredentialBlockedLeak(
                principal = CallerPrincipal.workspaceUser(),
                projectId = projectId,
                surface = "zip:export",
                blockedTarget = secretPath,
              )
            }
          },
        )
      if (result is ProjectOperationResult.Success) {
        val now = System.currentTimeMillis()
        runCatching {
          projectRepository.updateProject(
            project = project.copy(updatedAtEpochMs = now),
            activity =
              ProjectActivityEvent(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                type = ProjectActivityType.EXPORTED,
                summary = "Exported ${result.data} files to ZIP archive",
                timestampEpochMs = now,
              ),
          )
        }
      }
      result
    }

  suspend fun inspectZipArchive(
    inputStream: InputStream,
    fallbackName: String,
  ): ProjectOperationResult<InspectedProjectArchive> =
    archiveService.inspectZipArchive(inputStream, fallbackName)

  suspend fun importInspectedArchive(
    archive: InspectedProjectArchive,
    projectName: String,
    description: String,
  ): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val cleanName =
        ProjectValidation.validateProjectName(projectName).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid project name.")
        }

      val projectId = UUID.randomUUID().toString()
      val now = System.currentTimeMillis()
      val rootDir = fileService.projectDirectory(projectId)

      val project =
        Project(
          id = projectId,
          name = cleanName,
          description = description.trim(),
          type = archive.inferredType,
          framework = archive.inferredFramework,
          runtime = archive.inferredFramework.runtimeName,
          buildTarget = TargetPlatform.ANDROID_APK,
          buildCompatibility = archive.inferredFramework.buildCompatibility,
          iconKey = archive.inferredType.defaultIconKey,
          category = "Imported",
          templateId = "imported_zip",
          rootPath = "oasis_projects/$projectId",
          status = ProjectStatus.ACTIVE,
          archived = false,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
          lastOpenedAtEpochMs = now,
          version = 1,
        )

      val fileRecords =
        archive.entries.map { entry ->
          val entryName = entry.path.substringAfterLast('/')
          val size = entry.content?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L
          ProjectFile(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = entry.path,
            name = entryName,
            extension = if (entry.isDirectory) "" else ProjectValidation.extractExtension(entryName),
            isDirectory = entry.isDirectory,
            content = entry.content,
            mimeType = ProjectValidation.inferMimeType(entryName, entry.isDirectory),
            sizeBytes = size,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        }

      val activity =
        ProjectActivityEvent(
          id = UUID.randomUUID().toString(),
          projectId = projectId,
          type = ProjectActivityType.IMPORTED,
          summary = "Imported ${archive.fileCount} files from ZIP archive",
          timestampEpochMs = now,
        )

      try {
        writeEntriesAtomically(rootDir, fileRecords)
        projectRepository.insertProjectGraph(project, fileRecords, activity)
        ProjectOperationResult.Success(project)
      } catch (e: Exception) {
        rootDir.deleteRecursively()
        ProjectOperationResult.Error(
          "Failed to import project archive: ${e.message ?: "storage error"}"
        )
      }
    }

  private fun writeEntriesAtomically(rootDir: File, files: List<ProjectFile>) {
    if (rootDir.exists()) {
      rootDir.deleteRecursively()
    }
    if (!rootDir.mkdirs() && !rootDir.isDirectory) {
      throw IllegalStateException("Unable to initialize project directory.")
    }
    for (entry in files) {
      val resolved =
        ProjectValidation.resolveConfinedFile(rootDir, entry.path).getOrThrow()
      if (entry.isDirectory) {
        resolved.mkdirs()
      } else {
        resolved.parentFile?.mkdirs()
        resolved.writeText(entry.content ?: "")
      }
    }
  }
}
