package com.example.data.git

import com.example.data.projects.ImportedArchiveEntry
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.storage.ProjectRepository
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitRemoteSyncResult
import com.example.domain.model.GitSyncStatus
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectStatus
import com.example.domain.model.TargetPlatform
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.MergeCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.lib.ConfigConstants
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

/**
 * Coordinates genuine remote Git operations (clone, link remote, fetch, pull, push)
 * using Eclipse JGit HTTP transport with runtime-only CredentialsProvider injection.
 * Tokens are NEVER written into `.git/config`, Room DB, or logs.
 */
class GitRemoteSyncService(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val gitService: GitRepositoryService,
  private val authService: GitHubAuthService,
  private val archiveService: ProjectArchiveService = ProjectArchiveService(),
) {

  suspend fun linkRemoteRepository(
    projectId: String,
    rawRemoteUrl: String,
    defaultBranch: String = "main",
  ): ProjectOperationResult<ProjectGitRemoteBinding> =
    withContext(Dispatchers.IO) {
      val validUrl =
        GitUrlValidator.validateRemoteUrl(rawRemoteUrl).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid repository URL.")
        }
      if (projectRepository.getProjectById(projectId) == null) {
        return@withContext ProjectOperationResult.Error("Project not found.")
      }

      if (!gitService.isGitRepository(projectId)) {
        val author = authService.getAuthorSettings()
        val initRes =
          gitService.initRepository(
            projectId = projectId,
            initialBranch = defaultBranch.ifBlank { "main" },
            createInitialCommit = false,
            author = author,
          )
        if (initRes is ProjectOperationResult.Error) {
          return@withContext initRes
        }
      }

      val res =
        gitService.withOpenGit(projectId) { git ->
          val cfg = git.repository.config
          val uri = URIish(validUrl)
          val remoteExists = cfg.getSubsections("remote").contains("origin")
          if (remoteExists) {
            git.remoteSetUrl().setRemoteName("origin").setRemoteUri(uri).call()
          } else {
            git.remoteAdd().setName("origin").setUri(uri).call()
          }
          cfg.setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
          cfg.save()
          Result.success(Unit)
        }

      if (res.isFailure) {
        return@withContext ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(res.exceptionOrNull()?.message ?: "Failed to configure remote.")
        )
      }

      val repoSlug = GitUrlValidator.extractRepoFullName(validUrl)
      val now = System.currentTimeMillis()
      val binding =
        ProjectGitRemoteBinding(
          projectId = projectId,
          remoteName = "origin",
          remoteUrl = validUrl,
          repoFullName = repoSlug,
          defaultBranch = defaultBranch.ifBlank { "main" },
          updatedAtEpochMs = now,
        )
      projectRepository.saveProjectGitBinding(binding)
      gitService.recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GITHUB_REPO_LINKED,
        summary = "Linked remote repository ${repoSlug ?: validUrl}",
      )
      ProjectOperationResult.Success(binding)
    }

  suspend fun unlinkRemote(projectId: String): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      if (gitService.isGitRepository(projectId)) {
        gitService.withOpenGit(projectId) { git ->
          val cfg = git.repository.config
          cfg.unsetSection("remote", "origin")
          val branch = runCatching { git.repository.branch }.getOrNull()
          if (!branch.isNullOrBlank()) {
            cfg.unset("branch", branch, "remote")
            cfg.unset("branch", branch, "merge")
          }
          cfg.save()
          Result.success(Unit)
        }
      }
      projectRepository.clearProjectGitBinding(projectId)
      ProjectOperationResult.Success(Unit)
    }

  suspend fun createGitHubRepoAndLink(
    projectId: String,
    repoName: String,
    description: String,
    isPrivate: Boolean,
  ): ProjectOperationResult<ProjectGitRemoteBinding> =
    withContext(Dispatchers.IO) {
      when (val created = authService.createGitHubRepository(repoName, description, isPrivate)) {
        is ProjectOperationResult.Error -> ProjectOperationResult.Error(created.message)
        is ProjectOperationResult.Success ->
          linkRemoteRepository(
            projectId = projectId,
            rawRemoteUrl = created.data.cloneUrl,
            defaultBranch = created.data.defaultBranch,
          )
      }
    }

  suspend fun cloneRepositoryAsNewProject(
    rawRemoteUrl: String,
    requestedName: String = "",
    description: String = "",
    branch: String? = null,
  ): ProjectOperationResult<Project> =
    withContext(Dispatchers.IO) {
      val validUrl =
        GitUrlValidator.validateRemoteUrl(rawRemoteUrl).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid repository URL.")
        }

      val suggestedName =
        requestedName.trim().ifBlank { GitUrlValidator.sanitizeRepositoryNameFromUrl(validUrl) }
      val cleanName =
        ProjectValidation.validateProjectName(suggestedName).getOrElse {
          return@withContext ProjectOperationResult.Error(it.message ?: "Invalid project name.")
        }

      val projectId = UUID.randomUUID().toString()
      val rootDir = fileService.projectDirectory(projectId)
      if (rootDir.exists()) {
        rootDir.deleteRecursively()
      }

      val token = authService.readAccessTokenOrNull()
      val secrets = listOfNotNull(token)
      val author = authService.getAuthorSettings()

      try {
        val cloneCmd =
          Git.cloneRepository()
            .setURI(validUrl)
            .setDirectory(rootDir)
            .setRemote("origin")
        if (!branch.isNullOrBlank()) {
          cloneCmd.setBranch(branch.trim())
        }
        token?.let { tok ->
          cloneCmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", tok))
        }

        val activeBranch: String
        cloneCmd.call().use { git ->
          gitService.applyAuthorConfig(git.repository, author)
          activeBranch = runCatching { git.repository.branch }.getOrNull()?.ifBlank { "main" } ?: "main"
        }

        val now = System.currentTimeMillis()
        val files = GitWorkspaceSync.scanWorkspaceFiles(projectId, rootDir, nowEpochMs = now)
        val archiveEntries =
          files.map { file ->
            ImportedArchiveEntry(
              path = file.path,
              isDirectory = file.isDirectory,
              content = file.content,
            )
          }
        val (inferredType, inferredFramework) = archiveService.inferProjectStructure(archiveEntries)
        val slug = GitUrlValidator.extractRepoFullName(validUrl)

        val project =
          Project(
            id = projectId,
            name = cleanName,
            description =
              description.trim().ifBlank {
                slug?.let { "Cloned from $it" } ?: "Cloned Git repository"
              },
            type = inferredType,
            framework = inferredFramework,
            runtime = inferredFramework.runtimeName,
            buildTarget = TargetPlatform.ANDROID_APK,
            buildCompatibility = inferredFramework.buildCompatibility,
            iconKey = inferredType.defaultIconKey,
            category = "Cloned Repo",
            templateId = "git_clone",
            rootPath = "oasis_projects/$projectId",
            status = ProjectStatus.ACTIVE,
            archived = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            lastOpenedAtEpochMs = now,
            version = 1,
            activeBranch = activeBranch,
          )

        val activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            type = ProjectActivityType.GITHUB_CLONED,
            summary = "Cloned ${slug ?: validUrl} on branch '$activeBranch' (${files.count { !it.isDirectory }} files)",
            timestampEpochMs = now,
          )

        projectRepository.insertProjectGraph(project, files, activity)
        projectRepository.saveProjectGitBinding(
          ProjectGitRemoteBinding(
            projectId = projectId,
            remoteName = "origin",
            remoteUrl = validUrl,
            repoFullName = slug,
            defaultBranch = activeBranch,
            lastFetchEpochMs = now,
            updatedAtEpochMs = now,
          )
        )
        ProjectOperationResult.Success(project)
      } catch (e: Exception) {
        rootDir.deleteRecursively()
        val msg = GitUrlValidator.redactSecrets(e.message ?: "Clone failed.", secrets)
        ProjectOperationResult.Error("Failed to clone repository: $msg")
      }
    }

  suspend fun fetch(projectId: String): ProjectOperationResult<GitRemoteSyncResult> =
    withContext(Dispatchers.IO) {
      val token = authService.readAccessTokenOrNull()
      val secrets = listOfNotNull(token)
      val fetchRes =
        gitService.withOpenGit(projectId) { git ->
          val remoteUrl =
            resolveAndValidateOriginUrl(git.repository).getOrElse {
              return@withOpenGit Result.failure(it)
            }
          val cmd =
            git.fetch()
              .setRemote("origin")
              .setRemoveDeletedRefs(true)
              .setRefSpecs(RefSpec("+refs/heads/*:refs/remotes/origin/*"))
          token?.let { tok ->
            cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", tok))
          }
          val res = cmd.call()
          val count = res.trackingRefUpdates.size
          Result.success(remoteUrl to count)
        }

      if (fetchRes.isFailure) {
        return@withContext ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(
            fetchRes.exceptionOrNull()?.message ?: "Fetch failed.",
            secrets,
          )
        )
      }

      val (remoteUrl, refCount) = fetchRes.getOrThrow()
      val now = System.currentTimeMillis()
      updateBindingTimestamps(projectId, remoteUrl, fetchTime = now)
      val state = gitService.buildState(projectId)
      ProjectOperationResult.Success(
        GitRemoteSyncResult(
          summary =
            buildString {
              append("Fetched origin")
              if (refCount > 0) append(" ($refCount tracking ref update(s))")
              if (state.syncStatus.behindCount > 0 || state.syncStatus.aheadCount > 0) {
                append(" · ${state.syncStatus.aheadCount} ahead, ${state.syncStatus.behindCount} behind")
              }
            },
          syncStatus = state.syncStatus,
        )
      )
    }

  suspend fun pull(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ): ProjectOperationResult<GitRemoteSyncResult> =
    withContext(Dispatchers.IO) {
      if (unsavedTabPaths.isNotEmpty()) {
        return@withContext ProjectOperationResult.Error(
          "Save or discard unsaved editor edits before pulling: ${unsavedTabPaths.joinToString(", ")}"
        )
      }

      val fetchFirst = fetch(projectId)
      if (fetchFirst is ProjectOperationResult.Error) {
        return@withContext fetchFirst
      }

      val author = authService.getAuthorSettings()
      var capturedConflicts: List<GitConflictEntry> = emptyList()
      var summaryMessage = "Pulled updates from origin."
      var resolvedUrl: String? = null

      val mergeRes =
        gitService.withOpenGit(projectId) { git ->
          val repo = git.repository
          gitService.applyAuthorConfig(repo, author)
          resolvedUrl = repo.config.getString("remote", "origin", "url")
          val branch = runCatching { repo.branch }.getOrNull()?.ifBlank { "main" } ?: "main"
          val remoteRef =
            repo.findRef("refs/remotes/origin/$branch")
              ?: return@withOpenGit Result.success("No remote tracking branch origin/$branch yet.")

          val headId = repo.resolve(Constants.HEAD)
          if (headId == null) {
            git.checkout()
              .setCreateBranch(true)
              .setName(branch)
              .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
              .setStartPoint(remoteRef.name)
              .setForced(true)
              .call()
            return@withOpenGit Result.success("Checked out initial remote branch origin/$branch.")
          }

          // Ensure local branch tracks origin/<branch> so ahead/behind reports accurately
          val cfg = repo.config
          if (cfg.getString(ConfigConstants.CONFIG_BRANCH_SECTION, branch, "remote").isNullOrBlank()) {
            cfg.setString(ConfigConstants.CONFIG_BRANCH_SECTION, branch, "remote", "origin")
            cfg.setString(ConfigConstants.CONFIG_BRANCH_SECTION, branch, "merge", "refs/heads/$branch")
            cfg.save()
          }

          val mergeResult =
            git.merge()
              .include(remoteRef)
              .setFastForward(MergeCommand.FastForwardMode.FF)
              .setCommit(true)
              .call()

          when (mergeResult.mergeStatus) {
            MergeResult.MergeStatus.CONFLICTING -> {
              capturedConflicts = GitDiffHelper.readConflictsFromIndex(repo, repo.workTree)
              Result.success(
                "Pull produced ${capturedConflicts.size} merge conflict(s). Resolve them before committing or pushing."
              )
            }
            MergeResult.MergeStatus.FAILED, MergeResult.MergeStatus.NOT_SUPPORTED -> {
              val failing =
                mergeResult.failingPaths?.keys?.joinToString(", ") ?: mergeResult.mergeStatus.toString()
              Result.failure(
                IllegalStateException(
                  "Pull blocked by uncommitted local modifications ($failing). Commit or stash changes before pulling."
                )
              )
            }
            MergeResult.MergeStatus.ALREADY_UP_TO_DATE ->
              Result.success("Already up to date with origin/$branch.")
            MergeResult.MergeStatus.FAST_FORWARD, MergeResult.MergeStatus.FAST_FORWARD_SQUASHED ->
              Result.success("Fast-forwarded '$branch' to match origin/$branch.")
            else ->
              Result.success("Merged remote updates from origin/$branch.")
          }
        }

      if (mergeRes.isFailure) {
        return@withContext ProjectOperationResult.Error(
          mergeRes.exceptionOrNull()?.message ?: "Pull failed."
        )
      }

      summaryMessage = mergeRes.getOrThrow()
      gitService.workspaceSync.syncDiskToProjectStore(projectId)
      updateBindingTimestamps(projectId, resolvedUrl, fetchTime = System.currentTimeMillis())
      gitService.recordGitActivity(
        projectId = projectId,
        type = ProjectActivityType.GITHUB_PULLED,
        summary = summaryMessage,
      )
      val state = gitService.buildState(projectId)
      ProjectOperationResult.Success(
        GitRemoteSyncResult(
          summary = summaryMessage,
          conflicts = capturedConflicts,
          syncStatus = state.syncStatus,
        )
      )
    }

  suspend fun push(
    projectId: String,
    force: Boolean = false,
  ): ProjectOperationResult<GitRemoteSyncResult> =
    withContext(Dispatchers.IO) {
      val token = authService.readAccessTokenOrNull()
      val secrets = listOfNotNull(token)
      var pushedUrl: String? = null
      var branchName = "main"

      val pushOutcome =
        gitService.withOpenGit(projectId) { git ->
          val repo = git.repository
          val remoteUrl =
            resolveAndValidateOriginUrl(repo).getOrElse {
              return@withOpenGit Result.failure(it)
            }
          pushedUrl = remoteUrl
          val status = git.status().call()
          if (status.conflicting.isNotEmpty()) {
            return@withOpenGit Result.failure(
              IllegalStateException("Resolve merge conflicts before pushing.")
            )
          }
          if (repo.resolve(Constants.HEAD) == null) {
            return@withOpenGit Result.failure(
              IllegalStateException("Create at least one local commit before pushing to remote.")
            )
          }
          branchName = runCatching { repo.branch }.getOrNull()?.ifBlank { "main" } ?: "main"

          val cfg = repo.config
          cfg.setString(ConfigConstants.CONFIG_BRANCH_SECTION, branchName, "remote", "origin")
          cfg.setString(ConfigConstants.CONFIG_BRANCH_SECTION, branchName, "merge", "refs/heads/$branchName")
          cfg.save()

          val pushCmd =
            git.push()
              .setRemote("origin")
              .setRefSpecs(RefSpec("refs/heads/$branchName:refs/heads/$branchName"))
              .setForce(force)
          token?.let { tok ->
            pushCmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", tok))
          }
          val results = pushCmd.call().toList()
          val updates = results.flatMap { it.remoteUpdates }
          val rejected =
            updates.firstOrNull {
              it.status != RemoteRefUpdate.Status.OK &&
                it.status != RemoteRefUpdate.Status.UP_TO_DATE
            }
          if (rejected != null) {
            val reason =
              when (rejected.status) {
                RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD ->
                  "Push rejected: remote '$branchName' contains newer commits. Pull and resolve conflicts first."
                RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED ->
                  "Push rejected because remote ref changed concurrently."
                else -> rejected.message?.takeIf { it.isNotBlank() }
                  ?: "Push rejected by remote (${rejected.status})."
              }
            return@withOpenGit Result.failure(IllegalStateException(reason))
          }
          val upToDateOnly = updates.isNotEmpty() && updates.all { it.status == RemoteRefUpdate.Status.UP_TO_DATE }
          Result.success(upToDateOnly)
        }

      if (pushOutcome.isFailure) {
        return@withContext ProjectOperationResult.Error(
          GitUrlValidator.redactSecrets(
            pushOutcome.exceptionOrNull()?.message ?: "Push failed.",
            secrets,
          )
        )
      }

      val wasUpToDate = pushOutcome.getOrThrow()
      val now = System.currentTimeMillis()
      updateBindingTimestamps(projectId, pushedUrl, pushTime = now)
      val state = gitService.buildState(projectId)
      val msg =
        if (wasUpToDate) "Remote origin/$branchName is already up to date."
        else "Pushed '$branchName' commits to origin."
      if (!wasUpToDate) {
        gitService.recordGitActivity(projectId, ProjectActivityType.GITHUB_PUSHED, msg)
      }
      ProjectOperationResult.Success(
        GitRemoteSyncResult(
          summary = msg,
          syncStatus = state.syncStatus,
        )
      )
    }

  private fun resolveAndValidateOriginUrl(repo: Repository): Result<String> {
    val rawUrl =
      repo.config.getString("remote", "origin", "url")?.trim().orEmpty()
    if (rawUrl.isEmpty()) {
      return Result.failure(
        IllegalStateException("No Git remote 'origin' linked yet. Link or create a GitHub repository first.")
      )
    }
    return GitUrlValidator.validateRemoteUrl(rawUrl)
  }

  private suspend fun updateBindingTimestamps(
    projectId: String,
    remoteUrl: String?,
    fetchTime: Long? = null,
    pushTime: Long? = null,
  ) {
    val existing = projectRepository.getProjectGitBinding(projectId)
    val url = remoteUrl ?: existing?.remoteUrl ?: return
    val now = System.currentTimeMillis()
    val next =
      (existing
        ?: ProjectGitRemoteBinding(
          projectId = projectId,
          remoteUrl = url,
          repoFullName = GitUrlValidator.extractRepoFullName(url),
        ))
        .copy(
          remoteUrl = url,
          repoFullName = existing?.repoFullName ?: GitUrlValidator.extractRepoFullName(url),
          lastFetchEpochMs = fetchTime ?: existing?.lastFetchEpochMs,
          lastPushEpochMs = pushTime ?: existing?.lastPushEpochMs,
          updatedAtEpochMs = now,
        )
    projectRepository.saveProjectGitBinding(next)
  }
}
