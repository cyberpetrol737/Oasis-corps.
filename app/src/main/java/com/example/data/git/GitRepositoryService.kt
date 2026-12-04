package com.example.data.git

import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitBranchInfo
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitCommitDetails
import com.example.domain.model.GitCommitSummary
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitConflictResolutionChoice
import com.example.domain.model.GitMergeResult
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.GitRestorePrecondition
import com.example.domain.model.GitRestoreResult
import com.example.domain.model.GitSyncStatus
import com.example.domain.model.GitWorkingTreeEntry
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectOperationResult
import java.io.File
import java.util.Date
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.MergeCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.treewalk.TreeWalk

/**
 * Genuine per-project Git engine powered by Eclipse JGit operating directly inside
 * `filesDir/oasis_projects/<projectId>/` with `.git` strictly confined to each project.
 *
 * Never stores fake commits in Room; all history, branches, staging, diffs, and 3-way
 * merge conflicts come directly from the real `.git` repository on disk.
 */
class GitRepositoryService(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  val workspaceSync: GitWorkspaceSync = GitWorkspaceSync(projectRepository, fileService),
  private val auditLogger: SecurityAuditLogger? = null,
) {

  fun gitDirFor(projectId: String): File = File(fileService.projectDirectory(projectId), ".git")

  fun isGitRepository(projectId: String): Boolean {
    val gitDir = gitDirFor(projectId)
    return gitDir.isDirectory && File(gitDir, "HEAD").isFile
  }

  suspend fun initRepository(
    projectId: String,
    initialBranch: String = "main",
    createInitialCommit: Boolean = false,
    author: GitAuthorSettings? = null,
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val project =
        projectRepository.getProjectById(projectId)
          ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val rootDir = fileService.projectDirectory(projectId)
      if (!rootDir.exists() && !rootDir.mkdirs()) {
        return@withContext ProjectOperationResult.Error("Unable to access project directory.")
      }
      val cleanBranch = initialBranch.trim().ifBlank { "main" }
      if (!Repository.isValidRefName("refs/heads/$cleanBranch")) {
        return@withContext ProjectOperationResult.Error("Invalid initial branch name: $cleanBranch")
      }

      try {
        val blockedSecrets = mutableListOf<String>()
        if (!isGitRepository(projectId)) {
          Git.init()
            .setDirectory(rootDir)
            .setInitialBranch(cleanBranch)
            .call()
            .use { git ->
              applyAuthorConfig(git.repository, author)
              if (createInitialCommit) {
                blockedSecrets += stageAllInternal(git)
                val status = git.status().call()
                if (status.added.isNotEmpty() || status.changed.isNotEmpty()) {
                  val ident = buildIdent(author)
                  git.commit()
                    .setAuthor(ident)
                    .setCommitter(ident)
                    .setMessage("Initial commit")
                    .call()
                }
              }
            }
          blockedSecrets.forEach { secretPath ->
            auditLogger?.logCredentialBlockedLeak(
              principal = CallerPrincipal.workspaceUser(),
              projectId = projectId,
              surface = "git:init_initial_commit",
              blockedTarget = secretPath,
            )
          }
          recordGitActivity(
            projectId = projectId,
            type = ProjectActivityType.GIT_INITIALIZED,
            summary =
              if (createInitialCommit) "Initialized Git repository on '$cleanBranch' with initial commit"
              else "Initialized Git repository on branch '$cleanBranch'",
          )
        }
        val state = buildState(projectId, unsavedTabPaths = emptySet())
        workspaceSync.updateActiveBranchMetadata(project.id, state.currentBranch)
        ProjectOperationResult.Success(state)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to initialize Git: ${e.message ?: "repository error"}")
      }
    }

  suspend fun getRepositoryState(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      if (projectRepository.getProjectById(projectId) == null) {
        return@withContext ProjectOperationResult.Error("Project not found.")
      }
      try {
        val state = buildState(projectId, unsavedTabPaths)
        if (state.isInitialized) {
          workspaceSync.updateActiveBranchMetadata(projectId, state.currentBranch)
        }
        ProjectOperationResult.Success(state)
      } catch (e: Exception) {
        ProjectOperationResult.Error("Failed to inspect Git status: ${e.message ?: "repository error"}")
      }
    }

  suspend fun stagePaths(
    projectId: String,
    paths: Collection<String>,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      if (paths.isEmpty()) return@withContext getRepositoryState(projectId, unsavedTabPaths)
      val blockedSecrets = mutableListOf<String>()
      val result =
        withOpenGit(projectId) { git ->
          val workTree = git.repository.workTree
          val toAdd = mutableListOf<String>()
          val toRemove = mutableListOf<String>()
          for (raw in paths) {
            val valid = ProjectValidation.validateRelativePath(raw).getOrElse { return@withOpenGit Result.failure(it) }
            if (SecretFilePolicy.isSecretFilePath(valid)) {
              blockedSecrets += valid
              continue
            }
            val target = File(workTree, valid)
            if (target.exists()) toAdd += valid else toRemove += valid
          }
          if (blockedSecrets.isNotEmpty()) {
            return@withOpenGit Result.failure(
              SecurityException(SecretFilePolicy.secretBlockReason(blockedSecrets.first()))
            )
          }
          if (toAdd.isNotEmpty()) {
            val addCmd = git.add()
            toAdd.forEach { addCmd.addFilepattern(it) }
            addCmd.call()
          }
          if (toRemove.isNotEmpty()) {
            val rmCmd = git.rm()
            toRemove.forEach { rmCmd.addFilepattern(it) }
            rmCmd.call()
          }
          Result.success(Unit)
        }
      blockedSecrets.forEach { secretPath ->
        auditLogger?.logCredentialBlockedLeak(
          principal = CallerPrincipal.workspaceUser(),
          projectId = projectId,
          surface = "git:stage",
          blockedTarget = secretPath,
        )
      }
      result.fold(
        onSuccess = { getRepositoryState(projectId, unsavedTabPaths) },
        onFailure = { ProjectOperationResult.Error(it.message ?: "Failed to stage files.") },
      )
    }

  suspend fun stageAll(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val blockedSecrets = mutableListOf<String>()
      val outcome =
        withOpenGit(projectId) { git ->
          blockedSecrets += stageAllInternal(git)
          Result.success(Unit)
        }
      blockedSecrets.forEach { secretPath ->
        auditLogger?.logCredentialBlockedLeak(
          principal = CallerPrincipal.workspaceUser(),
          projectId = projectId,
          surface = "git:stage_all",
          blockedTarget = secretPath,
        )
      }
      outcome.fold(
        onSuccess = { getRepositoryState(projectId, unsavedTabPaths) },
        onFailure = { ProjectOperationResult.Error("Failed to stage changes: ${it.message}") },
      )
    }

  suspend fun unstagePaths(
    projectId: String,
    paths: Collection<String>,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      if (paths.isEmpty()) return@withContext getRepositoryState(projectId, unsavedTabPaths)
      withOpenGit(projectId) { git ->
        val validPaths =
          paths.map { raw ->
            ProjectValidation.validateRelativePath(raw).getOrElse { return@withOpenGit Result.failure(it) }
          }
        val hasHead = git.repository.resolve(Constants.HEAD) != null
        if (hasHead) {
          val reset = git.reset()
          validPaths.forEach { reset.addPath(it) }
          reset.call()
        } else {
          val rm = git.rm().setCached(true)
          validPaths.forEach { rm.addFilepattern(it) }
          rm.call()
        }
        Result.success(Unit)
      }.fold(
        onSuccess = { getRepositoryState(projectId, unsavedTabPaths) },
        onFailure = { ProjectOperationResult.Error("Failed to unstage files: ${it.message}") },
      )
    }

  suspend fun unstageAll(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val hasHead = git.repository.resolve(Constants.HEAD) != null
        if (hasHead) {
          git.reset().call()
        } else {
          val status = git.status().call()
          val staged = (status.added + status.changed + status.removed).distinct()
          if (staged.isNotEmpty()) {
            val rm = git.rm().setCached(true)
            staged.forEach { rm.addFilepattern(it) }
            rm.call()
          }
        }
        Result.success(Unit)
      }.fold(
        onSuccess = { getRepositoryState(projectId, unsavedTabPaths) },
        onFailure = { ProjectOperationResult.Error("Failed to unstage changes: ${it.message}") },
      )
    }

  fun suggestCommitMessage(state: GitRepositoryState): String {
    if (!state.isInitialized) return "Initial commit"
    val targets =
      state.stagedEntries.ifEmpty { state.unstagedEntries }
    if (targets.isEmpty()) return "Update project files"
    if (!state.hasInitialCommit) {
      return "Initial project commit (${targets.size} files)"
    }
    if (targets.size == 1) {
      val single = targets.first()
      val fileName = single.path.substringAfterLast('/')
      val verb =
        when (single.stagedKind ?: single.unstagedKind) {
          GitChangeKind.ADDED, GitChangeKind.UNTRACKED -> "Add"
          GitChangeKind.DELETED -> "Remove"
          GitChangeKind.CONFLICTING -> "Resolve conflict in"
          else -> "Update"
        }
      return "$verb $fileName"
    }
    val added = targets.count { (it.stagedKind ?: it.unstagedKind) in setOf(GitChangeKind.ADDED, GitChangeKind.UNTRACKED) }
    val deleted = targets.count { (it.stagedKind ?: it.unstagedKind) == GitChangeKind.DELETED }
    val modified = targets.size - added - deleted
    val parts = mutableListOf<String>()
    if (modified > 0) parts += "update $modified"
    if (added > 0) parts += "add $added"
    if (deleted > 0) parts += "remove $deleted"
    val firstFile = targets.first().path.substringAfterLast('/')
    return "Changes (${parts.joinToString(", ")}): $firstFile +${targets.size - 1}"
  }

  suspend fun commit(
    projectId: String,
    message: String,
    author: GitAuthorSettings? = null,
  ): ProjectOperationResult<GitCommitSummary> =
    withContext(Dispatchers.IO) {
      val cleanMessage = message.trim()
      if (cleanMessage.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Commit message is required.")
      }
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val status = git.status().call()
        if (status.conflicting.isNotEmpty()) {
          return@withOpenGit Result.failure(
            IllegalStateException("Resolve all merge conflicts before committing (${status.conflicting.size} remaining).")
          )
        }
        val hasStaged =
          status.added.isNotEmpty() || status.changed.isNotEmpty() || status.removed.isNotEmpty()
        if (!hasStaged) {
          return@withOpenGit Result.failure(
            IllegalStateException("No staged changes to commit. Stage modified, added, or deleted files first.")
          )
        }
        applyAuthorConfig(repo, author)
        val ident = buildIdent(author)
        val revCommit =
          git.commit()
            .setAuthor(ident)
            .setCommitter(ident)
            .setMessage(cleanMessage)
            .call()
        Result.success(revCommit.toSummary())
      }.fold(
        onSuccess = { summary ->
          recordGitActivity(
            projectId = projectId,
            type = ProjectActivityType.GIT_COMMITTED,
            summary = "Committed ${summary.shortId}: ${summary.shortMessage}",
          )
          ProjectOperationResult.Success(summary)
        },
        onFailure = { ProjectOperationResult.Error(it.message ?: "Commit failed.") },
      )
    }

  suspend fun getCommitHistory(
    projectId: String,
    maxCount: Int = 60,
    branchName: String? = null,
  ): ProjectOperationResult<List<GitCommitSummary>> =
    withContext(Dispatchers.IO) {
      if (!isGitRepository(projectId)) {
        return@withContext ProjectOperationResult.Success(emptyList())
      }
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val targetId =
          if (branchName.isNullOrBlank()) repo.resolve(Constants.HEAD)
          else repo.resolve("refs/heads/$branchName") ?: repo.resolve(branchName)
        if (targetId == null) {
          return@withOpenGit Result.success(emptyList())
        }
        val list =
          git.log()
            .add(targetId)
            .setMaxCount(maxCount.coerceIn(1, 200))
            .call()
            .map { it.toSummary() }
        Result.success(list)
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to read commit history: ${it.message}") },
      )
    }

  suspend fun getCommitDetails(
    projectId: String,
    commitId: String,
  ): ProjectOperationResult<GitCommitDetails> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val oid =
          repo.resolve(commitId)
            ?: return@withOpenGit Result.failure(IllegalArgumentException("Commit not found: $commitId"))
        RevWalk(repo).use { rw ->
          val commit = rw.parseCommit(oid)
          val parent = commit.parents.firstOrNull()?.let { rw.parseCommit(it.id) }
          val diffs = GitDiffHelper.diffCommits(repo, parent, commit)
          Result.success(GitCommitDetails(summary = commit.toSummary(), changedFiles = diffs))
        }
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to load commit details: ${it.message}") },
      )
    }

  suspend fun compareWorkingTreeToHead(
    projectId: String,
    filterPath: String? = null,
  ): ProjectOperationResult<List<GitChangedFileDiff>> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val status = git.status().call()
        Result.success(GitDiffHelper.diffWorkingTreeToHead(git.repository, status, filterPath))
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to compute diff: ${it.message}") },
      )
    }

  suspend fun compareCommits(
    projectId: String,
    baseCommitId: String,
    targetCommitId: String,
  ): ProjectOperationResult<List<GitChangedFileDiff>> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val baseOid =
          repo.resolve(baseCommitId)
            ?: return@withOpenGit Result.failure(IllegalArgumentException("Base commit not found: $baseCommitId"))
        val targetOid =
          repo.resolve(targetCommitId)
            ?: return@withOpenGit Result.failure(IllegalArgumentException("Target commit not found: $targetCommitId"))
        RevWalk(repo).use { rw ->
          val oldCommit = rw.parseCommit(baseOid)
          val newCommit = rw.parseCommit(targetOid)
          Result.success(GitDiffHelper.diffCommits(repo, oldCommit, newCommit))
        }
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to compare commits: ${it.message}") },
      )
    }

  suspend fun inspectFileAtCommit(
    projectId: String,
    commitId: String,
    path: String,
  ): ProjectOperationResult<String?> =
    withContext(Dispatchers.IO) {
      val validPath =
        ProjectValidation.validateRelativePath(path).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val oid =
          repo.resolve(commitId)
            ?: return@withOpenGit Result.failure(IllegalArgumentException("Commit not found: $commitId"))
        RevWalk(repo).use { rw ->
          val commit = rw.parseCommit(oid)
          Result.success(GitDiffHelper.readFileAtCommit(repo, commit, validPath))
        }
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Unable to read historical file: ${it.message}") },
      )
    }

  suspend fun evaluateRestorePrecondition(
    projectId: String,
    targetLabel: String,
    targetPaths: Set<String>? = null,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRestorePrecondition> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val status = git.status().call()
        val dirtyGit =
          (status.modified +
            status.changed +
            status.added +
            status.removed +
            status.missing +
            status.untracked +
            status.conflicting)
            .distinct()
            .sorted()
        val matchingDirty =
          if (targetPaths == null) dirtyGit else dirtyGit.filter { it in targetPaths }
        val matchingUnsaved =
          if (targetPaths == null) unsavedTabPaths.sorted()
          else unsavedTabPaths.filter { it in targetPaths }.sorted()
        Result.success(
          GitRestorePrecondition(
            targetLabel = targetLabel,
            hasUnsavedEditorEdits = matchingUnsaved.isNotEmpty(),
            unsavedEditorPaths = matchingUnsaved,
            hasUncommittedGitChanges = matchingDirty.isNotEmpty(),
            uncommittedPaths = matchingDirty,
          )
        )
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to inspect restore preconditions: ${it.message}") },
      )
    }

  suspend fun restoreFileFromCommit(
    projectId: String,
    commitId: String,
    path: String,
    unsavedTabPaths: Set<String> = emptySet(),
    preserveDirtyInStash: Boolean = true,
    confirmed: Boolean = false,
  ): ProjectOperationResult<GitRestoreResult> =
    withContext(Dispatchers.IO) {
      val validPath =
        ProjectValidation.validateRelativePath(path).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      val pre =
        when (val res = evaluateRestorePrecondition(projectId, "$validPath @ ${commitId.take(7)}", setOf(validPath), unsavedTabPaths)) {
          is ProjectOperationResult.Success -> res.data
          is ProjectOperationResult.Error -> return@withContext res
        }
      if (pre.requiresConfirmation && !confirmed) {
        return@withContext ProjectOperationResult.Error(
          "Confirmation required: $validPath has uncommitted or unsaved edits."
        )
      }

      val outcome =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          val oid =
            repo.resolve(commitId)
              ?: return@withOpenGit Result.failure(IllegalArgumentException("Commit not found: $commitId"))
          val stashId =
            if (preserveDirtyInStash && !git.status().call().isClean && repo.resolve(Constants.HEAD) != null) {
              git.stashCreate()
                .setIncludeUntracked(true)
                .setWorkingDirectoryMessage("Oasis safety backup before restoring $validPath")
                .call()
                ?.name
            } else {
              null
            }

          RevWalk(repo).use { rw ->
            val commit = rw.parseCommit(oid)
            val tw = TreeWalk.forPath(repo, validPath, commit.tree)
            val diskTarget =
              ProjectValidation.resolveConfinedFile(repo.workTree, validPath).getOrElse {
                return@withOpenGit Result.failure(it)
              }
            if (tw == null) {
              if (diskTarget.exists()) diskTarget.delete()
              Result.success(
                GitRestoreResult(
                  restoredPaths = emptyList(),
                  deletedPaths = listOf(validPath),
                  backupStashCommitId = stashId,
                  summary = "Removed $validPath (absent in ${commitId.take(7)})",
                )
              )
            } else {
              tw.use { walk ->
                val loader = repo.open(walk.getObjectId(0))
                diskTarget.parentFile?.mkdirs()
                diskTarget.writeBytes(loader.bytes)
              }
              Result.success(
                GitRestoreResult(
                  restoredPaths = listOf(validPath),
                  deletedPaths = emptyList(),
                  backupStashCommitId = stashId,
                  summary = "Restored $validPath from commit ${commitId.take(7)}",
                )
              )
            }
          }
        }

      when {
        outcome.isSuccess -> {
          val res = outcome.getOrThrow()
          workspaceSync.syncDiskToProjectStore(projectId)
          recordGitActivity(projectId, ProjectActivityType.GIT_RESTORED, res.summary)
          ProjectOperationResult.Success(res)
        }
        else -> ProjectOperationResult.Error(outcome.exceptionOrNull()?.message ?: "Restore failed.")
      }
    }

  suspend fun restoreProjectToCommit(
    projectId: String,
    commitId: String,
    unsavedTabPaths: Set<String> = emptySet(),
    preserveDirtyInStash: Boolean = true,
    confirmed: Boolean = false,
  ): ProjectOperationResult<GitRestoreResult> =
    withContext(Dispatchers.IO) {
      val pre =
        when (val res = evaluateRestorePrecondition(projectId, "commit ${commitId.take(7)}", null, unsavedTabPaths)) {
          is ProjectOperationResult.Success -> res.data
          is ProjectOperationResult.Error -> return@withContext res
        }
      if (pre.requiresConfirmation && !confirmed) {
        return@withContext ProjectOperationResult.Error(
          "Confirmation required: workspace has unsaved or uncommitted changes."
        )
      }

      val outcome =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          val oid =
            repo.resolve(commitId)
              ?: return@withOpenGit Result.failure(IllegalArgumentException("Commit not found: $commitId"))
          val stashId =
            if (preserveDirtyInStash && !git.status().call().isClean && repo.resolve(Constants.HEAD) != null) {
              git.stashCreate()
                .setIncludeUntracked(true)
                .setWorkingDirectoryMessage("Oasis safety backup before restoring commit ${commitId.take(7)}")
                .call()
                ?.name
            } else {
              null
            }

          RevWalk(repo).use { rw ->
            val targetCommit = rw.parseCommit(oid)
            val targetEntries = GitDiffHelper.listFilesAtCommit(repo, targetCommit)
            val existingWorkspacePaths =
              GitWorkspaceSync.scanWorkspaceFiles(projectId, repo.workTree)
                .filter { !it.isDirectory }
                .map { it.path }
                .toSet()

            val deletedPaths = mutableListOf<String>()
            for (path in existingWorkspacePaths) {
              if (!targetEntries.containsKey(path)) {
                val disk = File(repo.workTree, path)
                if (disk.exists() && disk.delete()) {
                  deletedPaths += path
                }
              }
            }
            pruneEmptyDirs(repo.workTree)

            val restoredPaths = mutableListOf<String>()
            for ((path, blobId) in targetEntries) {
              val diskTarget =
                ProjectValidation.resolveConfinedFile(repo.workTree, path).getOrElse {
                  return@withOpenGit Result.failure(it)
                }
              diskTarget.parentFile?.mkdirs()
              diskTarget.writeBytes(repo.open(blobId).bytes)
              restoredPaths += path
            }

            Result.success(
              GitRestoreResult(
                restoredPaths = restoredPaths.sorted(),
                deletedPaths = deletedPaths.sorted(),
                backupStashCommitId = stashId,
                summary =
                  buildString {
                    append("Restored ${restoredPaths.size} file(s) from ${commitId.take(7)}")
                    if (stashId != null) append(" (uncommitted edits stashed cleanly)")
                  },
              )
            )
          }
        }

      when {
        outcome.isSuccess -> {
          val res = outcome.getOrThrow()
          workspaceSync.syncDiskToProjectStore(projectId)
          recordGitActivity(projectId, ProjectActivityType.GIT_RESTORED, res.summary)
          ProjectOperationResult.Success(res)
        }
        else -> ProjectOperationResult.Error(outcome.exceptionOrNull()?.message ?: "Restore failed.")
      }
    }

  suspend fun discardWorkingTreeFileChanges(
    projectId: String,
    path: String,
    confirmed: Boolean = false,
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      if (!confirmed) {
        return@withContext ProjectOperationResult.Error("Confirmation required before discarding changes.")
      }
      val validPath =
        ProjectValidation.validateRelativePath(path).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }
      val res =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          val status = git.status().call()
          if (validPath in status.untracked) {
            val disk = ProjectValidation.resolveConfinedFile(repo.workTree, validPath).getOrElse {
              return@withOpenGit Result.failure(it)
            }
            if (disk.exists()) disk.delete()
            pruneEmptyDirs(repo.workTree)
          } else if (repo.resolve(Constants.HEAD) != null) {
            git.checkout().addPath(validPath).call()
          } else {
            return@withOpenGit Result.failure(
              IllegalStateException("Cannot discard tracked file before an initial commit exists.")
            )
          }
          Result.success(Unit)
        }
      if (res.isFailure) {
        return@withContext ProjectOperationResult.Error(
          res.exceptionOrNull()?.message ?: "Failed to discard changes."
        )
      }
      workspaceSync.syncDiskToProjectStore(projectId)
      getRepositoryState(projectId)
    }

  suspend fun listBranches(projectId: String): ProjectOperationResult<List<GitBranchInfo>> =
    withContext(Dispatchers.IO) {
      if (!isGitRepository(projectId)) {
        return@withContext ProjectOperationResult.Success(emptyList())
      }
      withOpenGit(projectId) { git ->
        Result.success(readBranchesInternal(git))
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to list branches: ${it.message}") },
      )
    }

  suspend fun createBranch(
    projectId: String,
    branchName: String,
    checkout: Boolean = true,
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val cleanName = branchName.trim()
      if (cleanName.isEmpty() || !Repository.isValidRefName("refs/heads/$cleanName")) {
        return@withContext ProjectOperationResult.Error("Invalid branch name: \"$branchName\".")
      }
      val res =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          if (repo.resolve(Constants.HEAD) == null) {
            return@withOpenGit Result.failure(
              IllegalStateException("Create an initial commit before creating new branches.")
            )
          }
          if (repo.findRef("refs/heads/$cleanName") != null) {
            return@withOpenGit Result.failure(
              IllegalStateException("Branch \"$cleanName\" already exists.")
            )
          }
          git.branchCreate().setName(cleanName).call()
          if (checkout) {
            git.checkout().setName(cleanName).call()
          }
          Result.success(Unit)
        }
      if (res.isFailure) {
        return@withContext ProjectOperationResult.Error(
          res.exceptionOrNull()?.message ?: "Failed to create branch."
        )
      }
      if (checkout) {
        workspaceSync.updateActiveBranchMetadata(projectId, cleanName)
      }
      recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GIT_BRANCH_CREATED,
        summary =
          if (checkout) "Created and switched to branch '$cleanName'"
          else "Created branch '$cleanName'",
      )
      getRepositoryState(projectId)
    }

  suspend fun switchBranch(
    projectId: String,
    branchName: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val cleanName = branchName.trim()
      if (unsavedTabPaths.isNotEmpty()) {
        return@withContext ProjectOperationResult.Error(
          "Save or discard unsaved editor tabs before switching branches: ${unsavedTabPaths.joinToString(", ")}"
        )
      }
      val outcome =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          if (repo.repositoryState == RepositoryState.MERGING || repo.repositoryState == RepositoryState.MERGING_RESOLVED) {
            return@withOpenGit Result.failure(
              IllegalStateException("Complete or resolve active merge conflicts before switching branches.")
            )
          }
          if (repo.branch == cleanName) {
            return@withOpenGit Result.success(Unit)
          }
          val isLocalBranch = repo.findRef("refs/heads/$cleanName") != null
          try {
            if (isLocalBranch) {
              git.checkout().setName(cleanName).call()
            } else {
              val remoteRef = repo.findRef("refs/remotes/origin/$cleanName")
                ?: return@withOpenGit Result.failure(
                  IllegalArgumentException("Branch not found: $cleanName")
                )
              git.checkout()
                .setCreateBranch(true)
                .setName(cleanName)
                .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                .setStartPoint(remoteRef.name)
                .call()
            }
            Result.success(Unit)
          } catch (conflict: CheckoutConflictException) {
            val paths = conflict.conflictingPaths?.joinToString(", ").orEmpty()
            Result.failure(
              IllegalStateException(
                "Uncommitted changes would be overwritten ($paths). Commit or stash them before switching to '$cleanName'."
              )
            )
          }
        }
      if (outcome.isFailure) {
        return@withContext ProjectOperationResult.Error(
          outcome.exceptionOrNull()?.message ?: "Failed to switch branch."
        )
      }
      workspaceSync.syncDiskToProjectStore(projectId, activeBranch = cleanName)
      recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GIT_BRANCH_SWITCHED,
        summary = "Switched active branch to '$cleanName'",
      )
      getRepositoryState(projectId)
    }

  suspend fun deleteBranch(
    projectId: String,
    branchName: String,
    force: Boolean = false,
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val cleanName = branchName.trim()
      val outcome =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          if (repo.branch == cleanName) {
            return@withOpenGit Result.failure(
              IllegalStateException("Cannot delete the currently active branch '$cleanName'. Switch branches first.")
            )
          }
          git.branchDelete().setBranchNames(cleanName).setForce(force).call()
          Result.success(Unit)
        }
      if (outcome.isFailure) {
        return@withContext ProjectOperationResult.Error(
          outcome.exceptionOrNull()?.message ?: "Failed to delete branch."
        )
      }
      recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GIT_BRANCH_DELETED,
        summary = "Deleted branch '$cleanName'",
      )
      getRepositoryState(projectId)
    }

  suspend fun mergeBranch(
    projectId: String,
    sourceBranch: String,
    author: GitAuthorSettings? = null,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitMergeResult> =
    withContext(Dispatchers.IO) {
      if (unsavedTabPaths.isNotEmpty()) {
        return@withContext ProjectOperationResult.Error(
          "Save or discard unsaved editor tabs before merging: ${unsavedTabPaths.joinToString(", ")}"
        )
      }
      val cleanSource = sourceBranch.trim()
      val outcome =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          applyAuthorConfig(repo, author)
          val targetRef =
            repo.findRef("refs/heads/$cleanSource")
              ?: repo.findRef("refs/remotes/$cleanSource")
              ?: repo.findRef(cleanSource)
              ?: return@withOpenGit Result.failure(IllegalArgumentException("Source branch not found: $cleanSource"))

          val statusBefore = git.status().call()
          if (statusBefore.conflicting.isNotEmpty() || repo.repositoryState == RepositoryState.MERGING) {
            return@withOpenGit Result.failure(
              IllegalStateException("Resolve existing merge conflicts before starting another merge.")
            )
          }

          val mergeResult =
            git.merge()
              .include(targetRef)
              .setFastForward(MergeCommand.FastForwardMode.FF)
              .setCommit(true)
              .call()

          when (mergeResult.mergeStatus) {
            MergeResult.MergeStatus.CONFLICTING -> {
              val conflicts = GitDiffHelper.readConflictsFromIndex(repo, repo.workTree)
              Result.success(
                GitMergeResult.Conflicts(
                  sourceBranch = cleanSource,
                  conflicts = conflicts,
                  summary = "Merge with '$cleanSource' produced ${conflicts.size} conflict(s).",
                )
              )
            }
            MergeResult.MergeStatus.FAILED, MergeResult.MergeStatus.NOT_SUPPORTED -> {
              val detail =
                mergeResult.failingPaths?.entries?.joinToString(", ") { "${it.key} (${it.value})" }
                  ?: mergeResult.mergeStatus.toString()
              Result.failure(
                IllegalStateException(
                  "Merge blocked by local uncommitted modifications: $detail. Commit or stash changes first."
                )
              )
            }
            else -> {
              val ff = mergeResult.mergeStatus == MergeResult.MergeStatus.FAST_FORWARD ||
                mergeResult.mergeStatus == MergeResult.MergeStatus.FAST_FORWARD_SQUASHED
              val upToDate = mergeResult.mergeStatus == MergeResult.MergeStatus.ALREADY_UP_TO_DATE
              Result.success(
                GitMergeResult.CleanMerge(
                  sourceBranch = cleanSource,
                  mergeCommitId = mergeResult.newHead?.name,
                  fastForward = ff,
                  alreadyUpToDate = upToDate,
                  updatedPaths = emptyList(),
                  summary =
                    when {
                      upToDate -> "Already up to date with '$cleanSource'."
                      ff -> "Fast-forwarded onto '$cleanSource'."
                      else -> "Merged '$cleanSource' cleanly."
                    },
                )
              )
            }
          }
        }

      when {
        outcome.isSuccess -> {
          val mergeRes = outcome.getOrThrow()
          workspaceSync.syncDiskToProjectStore(projectId)
          val activitySummary =
            when (mergeRes) {
              is GitMergeResult.CleanMerge -> mergeRes.summary
              is GitMergeResult.Conflicts -> mergeRes.summary
            }
          recordGitActivity(projectId, ProjectActivityType.GIT_MERGED, activitySummary)
          ProjectOperationResult.Success(mergeRes)
        }
        else -> ProjectOperationResult.Error(outcome.exceptionOrNull()?.message ?: "Merge failed.")
      }
    }

  suspend fun getConflicts(projectId: String): ProjectOperationResult<List<GitConflictEntry>> =
    withContext(Dispatchers.IO) {
      if (!isGitRepository(projectId)) {
        return@withContext ProjectOperationResult.Success(emptyList())
      }
      withOpenGit(projectId) { git ->
        Result.success(GitDiffHelper.readConflictsFromIndex(git.repository, git.repository.workTree))
      }.fold(
        onSuccess = { ProjectOperationResult.Success(it) },
        onFailure = { ProjectOperationResult.Error("Failed to inspect conflicts: ${it.message}") },
      )
    }

  suspend fun resolveConflict(
    projectId: String,
    path: String,
    choice: GitConflictResolutionChoice,
    customContent: String? = null,
    stageAfterResolve: Boolean = true,
  ): ProjectOperationResult<GitRepositoryState> =
    withContext(Dispatchers.IO) {
      val validPath =
        ProjectValidation.validateRelativePath(path).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid file path.")
        }

      val res =
        withOpenGit(projectId) { git ->
          val repo = git.repository
          val conflicts = GitDiffHelper.readConflictsFromIndex(repo, repo.workTree)
          val entry = conflicts.firstOrNull { it.path == validPath }
            ?: return@withOpenGit Result.failure(IllegalArgumentException("No active conflict for $validPath"))

          val resolvedText: String? =
            when (choice) {
              GitConflictResolutionChoice.KEEP_OURS -> entry.oursContent
              GitConflictResolutionChoice.KEEP_THEIRS -> entry.theirsContent
              GitConflictResolutionChoice.CUSTOM_EDIT -> {
                if (customContent == null) {
                  return@withOpenGit Result.failure(IllegalArgumentException("Custom merged text cannot be null."))
                }
                if (hasUnresolvedConflictMarkers(customContent)) {
                  return@withOpenGit Result.failure(
                    IllegalArgumentException("Remove all <<<<<<<, =======, and >>>>>>> conflict markers before saving.")
                  )
                }
                customContent
              }
            }

          val diskTarget =
            ProjectValidation.resolveConfinedFile(repo.workTree, validPath).getOrElse {
              return@withOpenGit Result.failure(it)
            }

          if (resolvedText == null) {
            if (diskTarget.exists()) diskTarget.delete()
            if (stageAfterResolve) {
              git.rm().addFilepattern(validPath).call()
            }
          } else {
            diskTarget.parentFile?.mkdirs()
            diskTarget.writeText(resolvedText)
            if (stageAfterResolve) {
              git.add().addFilepattern(validPath).call()
            }
          }
          Result.success(Unit)
        }

      if (res.isFailure) {
        return@withContext ProjectOperationResult.Error(
          res.exceptionOrNull()?.message ?: "Failed to resolve conflict."
        )
      }
      workspaceSync.syncDiskToProjectStore(projectId)
      recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GIT_CONFLICT_RESOLVED,
        summary = "Resolved conflict in $validPath (${choice.label})",
      )
      getRepositoryState(projectId)
    }

  suspend fun finalizeMergeCommit(
    projectId: String,
    message: String? = null,
    author: GitAuthorSettings? = null,
  ): ProjectOperationResult<GitCommitSummary> =
    withContext(Dispatchers.IO) {
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val status = git.status().call()
        if (status.conflicting.isNotEmpty()) {
          return@withOpenGit Result.failure(
            IllegalStateException("Resolve all conflicting files before completing merge commit.")
          )
        }
        applyAuthorConfig(repo, author)
        val ident = buildIdent(author)
        val defaultMsg =
          runCatching { repo.readMergeCommitMsg() }.getOrNull()?.trim().orEmpty()
            .ifBlank { "Merge branch changes into ${repo.branch}" }
        val finalMsg = message?.trim()?.takeIf { it.isNotEmpty() } ?: defaultMsg
        val revCommit =
          git.commit()
            .setAuthor(ident)
            .setCommitter(ident)
            .setMessage(finalMsg)
            .call()
        Result.success(revCommit.toSummary())
      }.fold(
        onSuccess = { summary ->
          recordGitActivity(
            projectId = projectId,
            type = ProjectActivityType.GIT_COMMITTED,
            summary = "Completed merge commit ${summary.shortId}: ${summary.shortMessage}",
          )
          ProjectOperationResult.Success(summary)
        },
        onFailure = { ProjectOperationResult.Error(it.message ?: "Failed to complete merge commit.") },
      )
    }

  internal suspend fun buildState(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): GitRepositoryState {
    if (!isGitRepository(projectId)) {
      return GitRepositoryState(
        projectId = projectId,
        isInitialized = false,
      )
    }
    val binding = projectRepository.getProjectGitBinding(projectId)
    val outcome =
      withOpenGit(projectId) { git ->
        val repo = git.repository
        val headId = repo.resolve(Constants.HEAD)
        val currentBranch = runCatching { repo.branch }.getOrNull()?.ifBlank { "main" } ?: "main"
        val isDetached = headId != null && runCatching { ObjectId.isId(repo.fullBranch) }.getOrDefault(false)
        val status = git.status().call()

        val allPaths =
          sortedSetOf<String>().apply {
            addAll(status.conflicting)
            addAll(status.added)
            addAll(status.changed)
            addAll(status.removed)
            addAll(status.modified)
            addAll(status.missing)
            addAll(status.untracked)
          }

        val entries =
          allPaths.mapNotNull { path ->
            val validPath = ProjectValidation.validateRelativePath(path).getOrNull() ?: return@mapNotNull null
            val hasConflict = path in status.conflicting
            val stagedKind =
              when {
                path in status.added -> GitChangeKind.ADDED
                path in status.changed -> GitChangeKind.MODIFIED
                path in status.removed -> GitChangeKind.DELETED
                else -> null
              }
            val unstagedKind =
              when {
                hasConflict -> GitChangeKind.CONFLICTING
                path in status.modified -> GitChangeKind.MODIFIED
                path in status.missing -> GitChangeKind.DELETED
                path in status.untracked -> GitChangeKind.UNTRACKED
                else -> null
              }
            GitWorkingTreeEntry(
              path = validPath,
              stagedKind = stagedKind,
              unstagedKind = unstagedKind,
              hasStaged = stagedKind != null,
              hasUnstaged = unstagedKind != null,
              hasConflict = hasConflict,
              hasUnsavedEditorEdits = validPath in unsavedTabPaths,
            )
          }

        val branches = readBranchesInternal(git)
        val remoteConfigUrl =
          repo.config.getString("remote", "origin", "url") ?: binding?.remoteUrl
        val tracking =
          if (!isDetached && headId != null) {
            runCatching { BranchTrackingStatus.of(repo, currentBranch) }.getOrNull()
          } else {
            null
          }
        val syncStatus =
          GitSyncStatus(
            hasRemote = !remoteConfigUrl.isNullOrBlank(),
            remoteName = "origin",
            remoteUrl = remoteConfigUrl,
            repoFullName = binding?.repoFullName ?: remoteConfigUrl?.let { GitUrlValidator.extractRepoFullName(it) },
            trackedBranch = tracking?.remoteTrackingBranch?.removePrefix("refs/remotes/"),
            aheadCount = tracking?.aheadCount ?: 0,
            behindCount = tracking?.behindCount ?: 0,
            lastFetchEpochMs = binding?.lastFetchEpochMs,
            lastPushEpochMs = binding?.lastPushEpochMs,
          )

        val repoState = repo.repositoryState
        val isMerging =
          repoState == RepositoryState.MERGING ||
            repoState == RepositoryState.MERGING_RESOLVED ||
            entries.any { it.hasConflict }

        Result.success(
          GitRepositoryState(
            projectId = projectId,
            isInitialized = true,
            currentBranch = currentBranch,
            headCommitId = headId?.name,
            headShortId = headId?.name?.take(7),
            hasInitialCommit = headId != null,
            isDetachedHead = isDetached,
            isMerging = isMerging,
            entries = entries,
            branches = branches,
            syncStatus = syncStatus,
          )
        )
      }
    return outcome.getOrThrow()
  }

  private fun readBranchesInternal(git: Git): List<GitBranchInfo> {
    val repo = git.repository
    val currentFull = runCatching { repo.fullBranch }.getOrNull()
    val refs = git.branchList().setListMode(ListBranchCommand.ListMode.ALL).call()
    val localRefs = refs.filter { it.name.startsWith("refs/heads/") }
    return localRefs.map { ref ->
      val shortName = Repository.shortenRefName(ref.name)
      val tracking = runCatching { BranchTrackingStatus.of(repo, shortName) }.getOrNull()
      GitBranchInfo(
        name = shortName,
        fullRefName = ref.name,
        isCurrent = ref.name == currentFull,
        commitId = ref.objectId?.name,
        shortCommitId = ref.objectId?.name?.take(7),
        upstreamRef = tracking?.remoteTrackingBranch?.removePrefix("refs/remotes/"),
        aheadCount = tracking?.aheadCount ?: 0,
        behindCount = tracking?.behindCount ?: 0,
      )
    }
  }

  private fun stageAllInternal(git: Git): List<String> {
    val status = git.status().call()
    val blockedSecrets = mutableListOf<String>()
    val candidatesToAdd =
      (status.modified + status.untracked + status.changed + status.conflicting).distinct()
    val safeToAdd =
      candidatesToAdd.filter { path ->
        if (SecretFilePolicy.isSecretFilePath(path)) {
          blockedSecrets += path
          false
        } else {
          true
        }
      }
    if (safeToAdd.isNotEmpty()) {
      val addCmd = git.add()
      safeToAdd.forEach { addCmd.addFilepattern(it) }
      addCmd.call()
    }
    val removedOrMissing = (status.missing + status.removed).distinct()
    if (removedOrMissing.isNotEmpty()) {
      val rmCmd = git.rm()
      removedOrMissing.forEach { rmCmd.addFilepattern(it) }
      rmCmd.call()
    }
    return blockedSecrets
  }

  internal fun <T> withOpenGit(
    projectId: String,
    block: (Git) -> Result<T>,
  ): Result<T> {
    val rootDir = fileService.projectDirectory(projectId)
    val gitDir = File(rootDir, ".git")
    if (!gitDir.isDirectory || !File(gitDir, "HEAD").isFile) {
      return Result.failure(IllegalStateException("Git repository is not initialized for this project."))
    }
    return try {
      val repo =
        FileRepositoryBuilder()
          .setGitDir(gitDir)
          .setWorkTree(rootDir)
          .setMustExist(true)
          .build()
      Git(repo).use { git -> block(git) }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  internal fun applyAuthorConfig(repo: Repository, author: GitAuthorSettings?) {
    val name = author?.authorName?.trim()?.takeIf { it.isNotEmpty() } ?: "Oasis Developer"
    val email = author?.authorEmail?.trim()?.takeIf { it.isNotEmpty() } ?: "developer@oasis.local"
    val cfg = repo.config
    val existingName = cfg.getString("user", null, "name")
    val existingEmail = cfg.getString("user", null, "email")
    var changed = false
    if (existingName != name) {
      cfg.setString("user", null, "name", name)
      changed = true
    }
    if (existingEmail != email) {
      cfg.setString("user", null, "email", email)
      changed = true
    }
    if (cfg.getString("core", null, "autocrlf") == null) {
      cfg.setString("core", null, "autocrlf", "false")
      changed = true
    }
    if (changed) {
      cfg.save()
    }
  }

  private fun buildIdent(author: GitAuthorSettings?): PersonIdent {
    val name = author?.authorName?.trim()?.takeIf { it.isNotEmpty() } ?: "Oasis Developer"
    val email = author?.authorEmail?.trim()?.takeIf { it.isNotEmpty() } ?: "developer@oasis.local"
    return PersonIdent(name, email, Date(), TimeZone.getDefault())
  }

  private fun RevCommit.toSummary(): GitCommitSummary =
    GitCommitSummary(
      id = name,
      shortId = name.take(7),
      message = fullMessage.trimEnd(),
      shortMessage = shortMessage.ifBlank { "(no message)" },
      authorName = authorIdent?.name ?: "Oasis Developer",
      authorEmail = authorIdent?.emailAddress ?: "",
      timestampEpochMs = commitTime.toLong() * 1000L,
      parentIds = parents.map { it.name },
    )

  internal suspend fun recordGitActivity(
    projectId: String,
    type: ProjectActivityType,
    summary: String,
  ) {
    val project = projectRepository.getProjectById(projectId) ?: return
    val now = System.currentTimeMillis()
    runCatching {
      projectRepository.updateProject(
        project = project.copy(updatedAtEpochMs = now),
        activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            type = type,
            summary = summary,
            timestampEpochMs = now,
          ),
      )
    }
  }

  private fun pruneEmptyDirs(rootDir: File) {
    fun walkPrune(dir: File): Boolean {
      if (dir.name.equals(".git", ignoreCase = true)) return false
      val children = dir.listFiles() ?: return true
      var allEmpty = true
      for (child in children) {
        if (child.isDirectory) {
          if (child.name.equals(".git", ignoreCase = true)) {
            allEmpty = false
          } else {
            val childEmpty = walkPrune(child)
            if (childEmpty) child.delete() else allEmpty = false
          }
        } else {
          allEmpty = false
        }
      }
      return allEmpty
    }
    walkPrune(rootDir)
  }

  private fun hasUnresolvedConflictMarkers(content: String): Boolean {
    return content.lines().any { line ->
      line.startsWith("<<<<<<<") || line.startsWith("=======") || line.startsWith(">>>>>>>")
    }
  }
}
