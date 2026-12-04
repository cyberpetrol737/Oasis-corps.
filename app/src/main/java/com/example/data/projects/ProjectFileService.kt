package com.example.data.projects

import android.content.Context
import com.example.data.local.ProjectActivityEntity
import com.example.data.local.ProjectDao
import com.example.data.local.ProjectFileEntity
import com.example.data.local.toDomain
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Isolated, project-scoped file management service.
 * Enforces strict projectId ownership and canonical sandbox confinement on every operation
 * so future AI coding agents and the code editor cannot escape a project's workspace.
 */
class ProjectFileService(
  private val context: Context,
  private val projectDao: ProjectDao,
) {
  val appContext: Context
    get() = context.applicationContext

  fun sandboxRoot(): File = File(context.filesDir, "oasis_projects")

  fun projectDirectory(projectId: String): File = File(sandboxRoot(), projectId)

  fun observeFiles(projectId: String): Flow<List<ProjectFile>> =
    projectDao.observeFilesForProject(projectId).map { list -> list.map { it.toDomain() } }

  suspend fun listDirectory(
    projectId: String,
    directoryPath: String = "",
  ): ProjectOperationResult<List<ProjectFile>> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")

      val normalizedDir =
        if (directoryPath.isBlank()) ""
        else ProjectValidation.validateRelativePath(directoryPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid directory path.")
        }

      val files = projectDao.getFilesForProject(project.id).map { it.toDomain() }
      val children =
        files.filter { file ->
          val parent = file.path.substringBeforeLast('/', missingDelimiterValue = "")
          parent == normalizedDir
        }
      ProjectOperationResult.Success(children)
    }

  suspend fun readFile(
    projectId: String,
    relativePath: String,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      val entity = projectDao.getFileByPath(projectId, validPath)
        ?: return@withContext ProjectOperationResult.Error("File not found: $validPath")
      if (entity.isDirectory) {
        return@withContext ProjectOperationResult.Error("Cannot read directory as text: $validPath")
      }
      val diskFile =
        ProjectValidation.resolveConfinedFile(projectDirectory(projectId), validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security error.")
        }
      val content =
        if (diskFile.exists() && diskFile.isFile) {
          runCatching { diskFile.readText() }.getOrElse { entity.content }
        } else {
          entity.content
        }
      ProjectOperationResult.Success(entity.toDomain().copy(content = content))
    }

  suspend fun createFile(
    projectId: String,
    relativePath: String,
    initialContent: String = "",
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      if (projectDao.getFileByPath(projectId, validPath) != null) {
        return@withContext ProjectOperationResult.Error("A file or folder already exists at $validPath.")
      }
      val projectRoot = projectDirectory(projectId)
      val diskTarget =
        ProjectValidation.resolveConfinedFile(projectRoot, validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
        }

      try {
        ensureParentDirectoriesRecorded(projectId, validPath, projectRoot)
        diskTarget.parentFile?.mkdirs()
        diskTarget.writeText(initialContent)

        val now = System.currentTimeMillis()
        val name = validPath.substringAfterLast('/')
        val entity =
          ProjectFileEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = validPath,
            name = name,
            extension = ProjectValidation.extractExtension(name),
            isDirectory = false,
            content = initialContent,
            mimeType = ProjectValidation.inferMimeType(name, isDirectory = false),
            sizeBytes = initialContent.toByteArray().size.toLong(),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        projectDao.upsertFile(entity)
        projectDao.updateProjectAndRecordActivity(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEntity(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.FILE_CREATED.name,
              summary = "Created file $validPath",
              timestampEpochMs = now,
            ),
        )
        ProjectOperationResult.Success(entity.toDomain())
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to create file: ${e.message ?: "storage error"}")
      }
    }

  suspend fun createBinaryFile(
    projectId: String,
    relativePath: String,
    bytes: ByteArray,
    mimeTypeOverride: String? = null,
    activitySummary: String? = null,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      if (projectDao.getFileByPath(projectId, validPath) != null) {
        return@withContext ProjectOperationResult.Error("A file or folder already exists at $validPath (refusing to overwrite existing asset).")
      }
      val projectRoot = projectDirectory(projectId)
      val diskTarget =
        ProjectValidation.resolveConfinedFile(projectRoot, validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
        }

      try {
        ensureParentDirectoriesRecorded(projectId, validPath, projectRoot)
        diskTarget.parentFile?.mkdirs()
        diskTarget.writeBytes(bytes)

        val now = System.currentTimeMillis()
        val name = validPath.substringAfterLast('/')
        val resolvedMime =
          mimeTypeOverride?.takeIf { it.isNotBlank() }
            ?: ProjectValidation.inferMimeType(name, isDirectory = false)
        val entity =
          ProjectFileEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = validPath,
            name = name,
            extension = ProjectValidation.extractExtension(name),
            isDirectory = false,
            content = null,
            mimeType = resolvedMime,
            sizeBytes = bytes.size.toLong(),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        projectDao.upsertFile(entity)
        projectDao.updateProjectAndRecordActivity(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEntity(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.FILE_CREATED.name,
              summary = activitySummary ?: "Saved asset $validPath (${bytes.size} bytes)",
              timestampEpochMs = now,
            ),
        )
        ProjectOperationResult.Success(entity.toDomain())
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to save binary file: ${e.message ?: "storage error"}")
      }
    }

  suspend fun createDirectory(
    projectId: String,
    relativePath: String,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid folder path.")
        }
      if (projectDao.getFileByPath(projectId, validPath) != null) {
        return@withContext ProjectOperationResult.Error("Folder already exists at $validPath.")
      }
      val projectRoot = projectDirectory(projectId)
      val diskTarget =
        ProjectValidation.resolveConfinedFile(projectRoot, validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
        }

      try {
        ensureParentDirectoriesRecorded(projectId, validPath, projectRoot)
        diskTarget.mkdirs()
        val now = System.currentTimeMillis()
        val name = validPath.substringAfterLast('/')
        val entity =
          ProjectFileEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = validPath,
            name = name,
            extension = "",
            isDirectory = true,
            content = null,
            mimeType = "inode/directory",
            sizeBytes = 0L,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
        projectDao.upsertFile(entity)
        projectDao.updateProjectAndRecordActivity(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEntity(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.DIRECTORY_CREATED.name,
              summary = "Created folder $validPath",
              timestampEpochMs = now,
            ),
        )
        ProjectOperationResult.Success(entity.toDomain())
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to create folder: ${e.message ?: "storage error"}")
      }
    }

  suspend fun writeFile(
    projectId: String,
    relativePath: String,
    content: String,
    recordActivity: Boolean = true,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      val existing = projectDao.getFileByPath(projectId, validPath)
        ?: return@withContext createFile(projectId, validPath, content)
      if (existing.isDirectory) {
        return@withContext ProjectOperationResult.Error("Cannot write text content to directory $validPath.")
      }

      val diskTarget =
        ProjectValidation.resolveConfinedFile(projectDirectory(projectId), validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
        }
      try {
        diskTarget.parentFile?.mkdirs()
        diskTarget.writeText(content)
        val now = System.currentTimeMillis()
        val updated =
          existing.copy(
            content = content,
            sizeBytes = content.toByteArray().size.toLong(),
            updatedAtEpochMs = now,
          )
        projectDao.upsertFile(updated)
        if (recordActivity) {
          projectDao.updateProjectAndRecordActivity(
            project = project.copy(updatedAtEpochMs = now),
            activity =
              ProjectActivityEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                type = ProjectActivityType.FILE_UPDATED.name,
                summary = "Updated $validPath",
                timestampEpochMs = now,
              ),
          )
        } else {
          projectDao.updateProject(project.copy(updatedAtEpochMs = now))
        }
        ProjectOperationResult.Success(updated.toDomain())
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to write file: ${e.message ?: "storage error"}")
      }
    }

  suspend fun renameFile(
    projectId: String,
    oldPath: String,
    newName: String,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val validOld =
        ProjectValidation.validateRelativePath(oldPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid source path.")
        }
      val cleanName =
        ProjectValidation.validateProjectName(newName).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid target name.")
        }
      val parent = validOld.substringBeforeLast('/', missingDelimiterValue = "")
      val targetPath = if (parent.isEmpty()) cleanName else "$parent/$cleanName"
      moveFile(projectId, validOld, targetPath)
    }

  suspend fun moveFile(
    projectId: String,
    sourcePath: String,
    targetPath: String,
  ): ProjectOperationResult<ProjectFile> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validSource =
        ProjectValidation.validateRelativePath(sourcePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid source path.")
        }
      val validTarget =
        ProjectValidation.validateRelativePath(targetPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid target path.")
        }
      val existing = projectDao.getFileByPath(projectId, validSource)
        ?: return@withContext ProjectOperationResult.Error("Source not found: $validSource")
      if (projectDao.getFileByPath(projectId, validTarget) != null) {
        return@withContext ProjectOperationResult.Error("Destination already exists: $validTarget")
      }
      if (existing.isDirectory && validTarget.startsWith("$validSource/")) {
        return@withContext ProjectOperationResult.Error("Cannot move a folder into itself.")
      }

      val root = projectDirectory(projectId)
      val sourceDisk = ProjectValidation.resolveConfinedFile(root, validSource).getOrElse {
        return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
      }
      val targetDisk = ProjectValidation.resolveConfinedFile(root, validTarget).getOrElse {
        return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
      }

      try {
        ensureParentDirectoriesRecorded(projectId, validTarget, root)
        targetDisk.parentFile?.mkdirs()
        if (sourceDisk.exists()) {
          sourceDisk.copyRecursively(targetDisk, overwrite = true)
          sourceDisk.deleteRecursively()
        }

        val now = System.currentTimeMillis()
        val allFiles = projectDao.getFilesForProject(projectId)
        val updatedEntities =
          allFiles.mapNotNull { entry ->
            when {
              entry.path == validSource -> {
                val newName = validTarget.substringAfterLast('/')
                entry.copy(
                  path = validTarget,
                  name = newName,
                  extension = if (entry.isDirectory) "" else ProjectValidation.extractExtension(newName),
                  updatedAtEpochMs = now,
                )
              }
              existing.isDirectory && entry.path.startsWith("$validSource/") -> {
                val suffix = entry.path.removePrefix(validSource)
                val movedPath = "$validTarget$suffix"
                entry.copy(path = movedPath, updatedAtEpochMs = now)
              }
              else -> null
            }
          }

        projectDao.deleteFileOrDirectoryPrefix(projectId, validSource, "$validSource/%")
        projectDao.insertFiles(updatedEntities)
        projectDao.updateProjectAndRecordActivity(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEntity(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.FILE_RENAMED.name,
              summary = "Moved $validSource to $validTarget",
              timestampEpochMs = now,
            ),
        )
        val resultEntity = updatedEntities.first { it.path == validTarget }
        ProjectOperationResult.Success(resultEntity.toDomain())
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to move path: ${e.message ?: "storage error"}")
      }
    }

  suspend fun deleteFile(
    projectId: String,
    relativePath: String,
  ): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val project = projectDao.getProjectById(projectId)
        ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val validPath =
        ProjectValidation.validateRelativePath(relativePath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid path.")
        }
      val existing = projectDao.getFileByPath(projectId, validPath)
        ?: return@withContext ProjectOperationResult.Error("Path not found: $validPath")
      val diskTarget =
        ProjectValidation.resolveConfinedFile(projectDirectory(projectId), validPath).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Path security violation.")
        }
      try {
        if (diskTarget.exists()) {
          diskTarget.deleteRecursively()
        }
        projectDao.deleteFileOrDirectoryPrefix(projectId, validPath, "$validPath/%")
        val now = System.currentTimeMillis()
        projectDao.updateProjectAndRecordActivity(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEntity(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.FILE_DELETED.name,
              summary =
                if (existing.isDirectory) "Deleted folder $validPath"
                else "Deleted file $validPath",
              timestampEpochMs = now,
            ),
        )
        ProjectOperationResult.Success(Unit)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to delete path: ${e.message ?: "storage error"}")
      }
    }

  suspend fun searchFiles(
    projectId: String,
    query: String,
  ): ProjectOperationResult<List<ProjectFile>> =
    withContext(Dispatchers.IO) {
      val cleanQuery = query.trim()
      val files = projectDao.getFilesForProject(projectId).map { it.toDomain() }
      val matches =
        if (cleanQuery.isEmpty()) files
        else {
          files.filter { file ->
            file.path.contains(cleanQuery, ignoreCase = true) ||
              (!file.isDirectory && file.content?.contains(cleanQuery, ignoreCase = true) == true)
          }
        }
      ProjectOperationResult.Success(matches)
    }

  private suspend fun ensureParentDirectoriesRecorded(
    projectId: String,
    validPath: String,
    projectRoot: File,
  ) {
    val parts = validPath.split('/')
    if (parts.size <= 1) return
    val now = System.currentTimeMillis()
    val toInsert = mutableListOf<ProjectFileEntity>()
    var current = ""
    for (i in 0 until parts.size - 1) {
      current = if (current.isEmpty()) parts[i] else "$current/${parts[i]}"
      if (projectDao.getFileByPath(projectId, current) == null) {
        File(projectRoot, current).mkdirs()
        toInsert +=
          ProjectFileEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            path = current,
            name = parts[i],
            extension = "",
            isDirectory = true,
            content = null,
            mimeType = "inode/directory",
            sizeBytes = 0L,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
      }
    }
    if (toInsert.isNotEmpty()) {
      projectDao.insertFiles(toInsert)
    }
  }
}
