package com.example.data.git

import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.storage.ProjectRepository
import com.example.domain.model.ProjectFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps the Room `project_files` mirror and `Project.activeBranch` synchronized with
 * the single underlying project workspace directory on disk (`filesDir/oasis_projects/<projectId>/`),
 * strictly excluding `.git` internal repository metadata.
 */
class GitWorkspaceSync(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
) {

  suspend fun syncDiskToProjectStore(
    projectId: String,
    activeBranch: String? = null,
    updatedAtEpochMs: Long = System.currentTimeMillis(),
  ): List<ProjectFile> =
    withContext(Dispatchers.IO) {
      val rootDir = fileService.projectDirectory(projectId)
      val existingByPath = projectRepository.getFilesForProject(projectId).associateBy { it.path }
      val scanned = scanWorkspaceFiles(projectId, rootDir, existingByPath, updatedAtEpochMs)
      projectRepository.replaceFilesForProject(projectId, scanned)

      val project = projectRepository.getProjectById(projectId)
      if (project != null) {
        val nextBranch = activeBranch ?: project.activeBranch
        if (nextBranch != project.activeBranch || updatedAtEpochMs > project.updatedAtEpochMs) {
          projectRepository.updateProject(
            project =
              project.copy(
                activeBranch = nextBranch,
                updatedAtEpochMs = updatedAtEpochMs,
              ),
            activity = null,
          )
        }
      }
      scanned
    }

  suspend fun updateActiveBranchMetadata(
    projectId: String,
    branchName: String?,
  ) {
    withContext(Dispatchers.IO) {
      val project = projectRepository.getProjectById(projectId) ?: return@withContext
      if (project.activeBranch != branchName) {
        projectRepository.updateProject(
          project =
            project.copy(
              activeBranch = branchName,
              updatedAtEpochMs = System.currentTimeMillis(),
            ),
          activity = null,
        )
      }
    }
  }

  companion object {
    private const val MAX_TEXT_READ_BYTES = 1_500_000L

    fun scanWorkspaceFiles(
      projectId: String,
      rootDir: File,
      existingByPath: Map<String, ProjectFile> = emptyMap(),
      nowEpochMs: Long = System.currentTimeMillis(),
    ): List<ProjectFile> {
      if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
      val rootPath = rootDir.canonicalFile.toPath()
      val collected = mutableListOf<ProjectFile>()

      fun walk(dir: File) {
        val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
        for (child in children) {
          if (child.name.equals(".git", ignoreCase = true)) {
            continue
          }
          val rel = rootPath.relativize(child.canonicalFile.toPath()).toString().replace('\\', '/')
          if (rel.isBlank()) continue
          // Ensure validated workspace path
          val validPath = ProjectValidation.validateRelativePath(rel).getOrNull() ?: continue
          val existing = existingByPath[validPath]

          if (child.isDirectory) {
            collected +=
              ProjectFile(
                id = existing?.id ?: UUID.randomUUID().toString(),
                projectId = projectId,
                path = validPath,
                name = child.name,
                extension = "",
                isDirectory = true,
                content = null,
                mimeType = "inode/directory",
                sizeBytes = 0L,
                createdAtEpochMs = existing?.createdAtEpochMs ?: nowEpochMs,
                updatedAtEpochMs = child.lastModified().takeIf { it > 0L } ?: nowEpochMs,
              )
            walk(child)
          } else if (child.isFile) {
            val size = child.length()
            val textContent = readTextIfSupported(child, size)
            collected +=
              ProjectFile(
                id = existing?.id ?: UUID.randomUUID().toString(),
                projectId = projectId,
                path = validPath,
                name = child.name,
                extension = ProjectValidation.extractExtension(child.name),
                isDirectory = false,
                content = textContent,
                mimeType = ProjectValidation.inferMimeType(child.name, isDirectory = false),
                sizeBytes = size,
                createdAtEpochMs = existing?.createdAtEpochMs ?: nowEpochMs,
                updatedAtEpochMs = child.lastModified().takeIf { it > 0L } ?: nowEpochMs,
              )
          }
        }
      }

      walk(rootDir)
      return collected.sortedWith(compareByDescending<ProjectFile> { it.isDirectory }.thenBy { it.path })
    }

    private fun readTextIfSupported(file: File, sizeBytes: Long): String? {
      if (sizeBytes > MAX_TEXT_READ_BYTES) return null
      val ext = ProjectValidation.extractExtension(file.name)
      if (ext in BINARY_EXTENSIONS) return null
      return runCatching {
        val bytes = file.readBytes()
        if (bytes.any { it == 0.toByte() }) null else bytes.toString(Charsets.UTF_8)
      }.getOrNull()
    }

    private val BINARY_EXTENSIONS =
      setOf(
        "png", "jpg", "jpeg", "webp", "gif", "ico", "bmp", "ttf", "otf",
        "woff", "woff2", "apk", "aab", "jar", "zip", "tar", "gz", "so",
        "dex", "class", "keystore", "jks", "pdf", "mp3", "mp4", "wav",
      )
  }
}
