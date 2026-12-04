package com.example.data.workspace

import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AuthorizationDecision
import com.example.domain.model.BuildCompatibility
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.OasisCapability
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectStatus
import com.example.domain.model.ProjectType
import com.example.domain.model.TargetPlatform

/**
 * Sanitized project configuration exposed to external AI models via the workspace gateway.
 * Deliberately excludes host filesystem paths and any credential metadata.
 */
data class ProjectConfigSnapshot(
  val projectId: String,
  val name: String,
  val description: String,
  val type: ProjectType,
  val framework: ProjectFramework,
  val runtime: String,
  val buildTarget: TargetPlatform,
  val buildCompatibility: BuildCompatibility,
  val status: ProjectStatus,
  val archived: Boolean,
  val category: String,
  val activeBranch: String?,
  val fileCount: Int,
  val directoryCount: Int,
)

/**
 * Controlled, project-scoped file access boundary used by workspace consumers and
 * external AI model bridges. Every method operates strictly within one bound projectId.
 */
interface WorkspaceFileGateway {
  val projectId: String

  suspend fun listFiles(directoryPath: String = ""): ProjectOperationResult<List<ProjectFile>>

  suspend fun listAllFiles(): ProjectOperationResult<List<ProjectFile>>

  suspend fun readFile(relativePath: String): ProjectOperationResult<ProjectFile>

  suspend fun createFile(relativePath: String, content: String): ProjectOperationResult<ProjectFile>

  suspend fun editFile(relativePath: String, content: String): ProjectOperationResult<ProjectFile>

  suspend fun renameFile(oldPath: String, newName: String): ProjectOperationResult<ProjectFile>

  suspend fun moveFile(sourcePath: String, targetPath: String): ProjectOperationResult<ProjectFile>

  suspend fun deleteFile(relativePath: String): ProjectOperationResult<Unit>

  suspend fun createDirectory(relativePath: String): ProjectOperationResult<ProjectFile>

  suspend fun inspectProjectConfig(): ProjectOperationResult<ProjectConfigSnapshot>
}

fun interface WorkspaceFileGatewayFactory {
  fun forProject(projectId: String): WorkspaceFileGateway
}

class ProjectWorkspaceFileGateway(
  override val projectId: String,
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val permissionEngine: PermissionAuthorizationEngine? = null,
  private val auditLogger: SecurityAuditLogger? = permissionEngine?.auditLogger,
  private val callerPrincipal: CallerPrincipal = CallerPrincipal.workspaceUser(),
) : WorkspaceFileGateway {

  override suspend fun listFiles(directoryPath: String): ProjectOperationResult<List<ProjectFile>> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    return fileService.listDirectory(projectId, directoryPath)
  }

  override suspend fun listAllFiles(): ProjectOperationResult<List<ProjectFile>> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    projectRepository.getProjectById(projectId)
      ?: return ProjectOperationResult.Error("Project not found: $projectId")
    return ProjectOperationResult.Success(projectRepository.getFilesForProject(projectId))
  }

  override suspend fun readFile(relativePath: String): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    val validPath =
      ProjectValidation.validateRelativePath(relativePath).getOrElse {
        return ProjectOperationResult.Error(it.message ?: "Invalid relative path.")
      }
    if (SecretFilePolicy.isSecretFilePath(validPath)) {
      val decision =
        permissionEngine?.authorize(
          principal = callerPrincipal,
          capability = OasisCapability.READ_ENV_VARIABLES,
          projectId = projectId,
        )
      if (decision !is AuthorizationDecision.Allowed) {
        auditLogger?.logCredentialBlockedLeak(
          principal = callerPrincipal,
          projectId = projectId,
          surface = "file_gateway:readFile",
          blockedTarget = validPath,
        )
        return ProjectOperationResult.Error(SecretFilePolicy.secretBlockReason(validPath))
      }
    }
    return fileService.readFile(projectId, validPath)
  }

  override suspend fun createFile(
    relativePath: String,
    content: String,
  ): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    ProjectValidation.validateRelativePath(relativePath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid relative path.")
    }
    return fileService.createFile(projectId, relativePath, content)
  }

  override suspend fun editFile(
    relativePath: String,
    content: String,
  ): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    val validPath =
      ProjectValidation.validateRelativePath(relativePath).getOrElse {
        return ProjectOperationResult.Error(it.message ?: "Invalid relative path.")
      }
    val existing = projectRepository.getFilesForProject(projectId).firstOrNull { it.path == validPath }
      ?: return ProjectOperationResult.Error("File not found for editing: $validPath")
    if (existing.isDirectory) {
      return ProjectOperationResult.Error("Cannot edit directory contents: $validPath")
    }
    return fileService.writeFile(projectId, validPath, content)
  }

  override suspend fun renameFile(
    oldPath: String,
    newName: String,
  ): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    ProjectValidation.validateRelativePath(oldPath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid source path.")
    }
    return fileService.renameFile(projectId, oldPath, newName)
  }

  override suspend fun moveFile(
    sourcePath: String,
    targetPath: String,
  ): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    ProjectValidation.validateRelativePath(sourcePath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid source path.")
    }
    ProjectValidation.validateRelativePath(targetPath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid target path.")
    }
    return fileService.moveFile(projectId, sourcePath, targetPath)
  }

  override suspend fun deleteFile(relativePath: String): ProjectOperationResult<Unit> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    ProjectValidation.validateRelativePath(relativePath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid path.")
    }
    return fileService.deleteFile(projectId, relativePath)
  }

  override suspend fun createDirectory(relativePath: String): ProjectOperationResult<ProjectFile> {
    if (projectId.isBlank()) {
      return ProjectOperationResult.Error("Workspace scope requires a valid projectId.")
    }
    ProjectValidation.validateRelativePath(relativePath).getOrElse {
      return ProjectOperationResult.Error(it.message ?: "Invalid directory path.")
    }
    return fileService.createDirectory(projectId, relativePath)
  }

  override suspend fun inspectProjectConfig(): ProjectOperationResult<ProjectConfigSnapshot> {
    val project =
      projectRepository.getProjectById(projectId)
        ?: return ProjectOperationResult.Error("Project not found: $projectId")
    val entries = projectRepository.getFilesForProject(projectId)
    return ProjectOperationResult.Success(
      ProjectConfigSnapshot(
        projectId = project.id,
        name = project.name,
        description = project.description,
        type = project.type,
        framework = project.framework,
        runtime = project.runtime,
        buildTarget = project.buildTarget,
        buildCompatibility = project.buildCompatibility,
        status = project.status,
        archived = project.archived,
        category = project.category,
        activeBranch = project.activeBranch,
        fileCount = entries.count { !it.isDirectory },
        directoryCount = entries.count { it.isDirectory },
      )
    )
  }
}
