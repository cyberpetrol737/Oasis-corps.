package com.example.ui.state

import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitCommitDetails
import com.example.domain.model.GitCommitSummary
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitConflictResolutionChoice
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.GitMergeResult
import com.example.domain.model.GitRemoteSyncResult
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.GitRestorePrecondition
import com.example.domain.model.GitRestoreResult
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.ProjectOperationResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

data class WorkspaceGitUiSlice(
  val gitState: GitRepositoryState = GitRepositoryState(),
  val commits: List<GitCommitSummary> = emptyList(),
  val conflicts: List<GitConflictEntry> = emptyList(),
  val workingDiffs: List<GitChangedFileDiff> = emptyList(),
  val selectedCommitDetails: GitCommitDetails? = null,
  val commitCompareDiffs: List<GitChangedFileDiff> = emptyList(),
  val commitCompareLabel: String? = null,
  val commitMessageInput: String = "",
  val githubRepositories: List<GitHubRepositorySummary> = emptyList(),
  val activeDevicePrompt: GitHubDeviceCodePrompt? = null,
  val isGitBusy: Boolean = false,
)

/**
 * Modular Git & GitHub state coordinator used by ProjectWorkspaceViewModel so
 * all version-control workflows stay isolated from the 2k-line editor VM.
 */
class ProjectWorkspaceGitController(
  val gitService: GitRepositoryService,
  val authService: GitHubAuthService,
  val remoteSyncService: GitRemoteSyncService,
) {
  private val _gitSlice = MutableStateFlow(WorkspaceGitUiSlice())
  val gitSlice: StateFlow<WorkspaceGitUiSlice> = _gitSlice.asStateFlow()

  val gitMetaFlow =
    combine(
      _gitSlice,
      authService.observeAuthorSettings(),
      authService.observeSession(),
    ) { slice, author, session ->
      Triple(slice, author, session)
    }

  fun onCommitMessageChange(value: String) {
    _gitSlice.update { it.copy(commitMessageInput = value) }
  }

  fun suggestCommitMessage() {
    val suggestion = gitService.suggestCommitMessage(_gitSlice.value.gitState)
    _gitSlice.update { it.copy(commitMessageInput = suggestion) }
  }

  fun clearSelectedCommitDetails() {
    _gitSlice.update { it.copy(selectedCommitDetails = null) }
  }

  fun clearCommitComparison() {
    _gitSlice.update { it.copy(commitCompareDiffs = emptyList(), commitCompareLabel = null) }
  }

  fun clearDevicePrompt() {
    _gitSlice.update { it.copy(activeDevicePrompt = null) }
  }

  suspend fun refresh(
    projectId: String,
    unsavedTabPaths: Set<String> = emptySet(),
  ) {
    val stateRes = gitService.getRepositoryState(projectId, unsavedTabPaths)
    val state = (stateRes as? ProjectOperationResult.Success)?.data ?: GitRepositoryState(projectId = projectId)
    val commits =
      if (state.isInitialized) {
        (gitService.getCommitHistory(projectId) as? ProjectOperationResult.Success)?.data.orEmpty()
      } else emptyList()
    val conflicts =
      if (state.isInitialized && (state.isMerging || state.conflictingEntries.isNotEmpty())) {
        (gitService.getConflicts(projectId) as? ProjectOperationResult.Success)?.data.orEmpty()
      } else emptyList()
    val workingDiffs =
      if (state.isInitialized && state.hasUncommittedChanges) {
        (gitService.compareWorkingTreeToHead(projectId) as? ProjectOperationResult.Success)?.data.orEmpty()
      } else emptyList()

    _gitSlice.update { cur ->
      cur.copy(
        gitState = state,
        commits = commits,
        conflicts = conflicts,
        workingDiffs = workingDiffs,
      )
    }
  }

  suspend fun initRepository(
    projectId: String,
    initialBranch: String,
    createInitialCommit: Boolean,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> {
    return runBusy {
      val author = authService.getAuthorSettings()
      val res = gitService.initRepository(projectId, initialBranch, createInitialCommit, author)
      refresh(projectId, unsavedTabPaths)
      res
    }
  }

  suspend fun stagePaths(
    projectId: String,
    paths: Collection<String>,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.stagePaths(projectId, paths, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun stageAll(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.stageAll(projectId, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun unstagePaths(
    projectId: String,
    paths: Collection<String>,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.unstagePaths(projectId, paths, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun unstageAll(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.unstageAll(projectId, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun commit(
    projectId: String,
    explicitMessage: String?,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitCommitSummary> =
    runBusy {
      val msg = explicitMessage ?: _gitSlice.value.commitMessageInput
      val author = authService.getAuthorSettings()
      val res = gitService.commit(projectId, msg, author)
      if (res is ProjectOperationResult.Success) {
        _gitSlice.update { it.copy(commitMessageInput = "") }
      }
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun loadCommitDetails(projectId: String, commitId: String): ProjectOperationResult<GitCommitDetails> =
    runBusy {
      val res = gitService.getCommitDetails(projectId, commitId)
      if (res is ProjectOperationResult.Success) {
        _gitSlice.update { it.copy(selectedCommitDetails = res.data) }
      }
      res
    }

  suspend fun compareCommits(
    projectId: String,
    baseCommit: GitCommitSummary,
    targetCommit: GitCommitSummary,
  ): ProjectOperationResult<List<GitChangedFileDiff>> =
    runBusy {
      val res = gitService.compareCommits(projectId, baseCommit.id, targetCommit.id)
      if (res is ProjectOperationResult.Success) {
        _gitSlice.update {
          it.copy(
            commitCompareDiffs = res.data,
            commitCompareLabel = "${baseCommit.shortId} → ${targetCommit.shortId}",
          )
        }
      }
      res
    }

  suspend fun inspectFileAtCommit(
    projectId: String,
    commitId: String,
    path: String,
  ): ProjectOperationResult<String?> = gitService.inspectFileAtCommit(projectId, commitId, path)

  suspend fun evaluateRestorePrecondition(
    projectId: String,
    targetLabel: String,
    targetPaths: Set<String>?,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRestorePrecondition> =
    gitService.evaluateRestorePrecondition(projectId, targetLabel, targetPaths, unsavedTabPaths)

  suspend fun restoreFileFromCommit(
    projectId: String,
    commitId: String,
    path: String,
    unsavedTabPaths: Set<String>,
    preserveDirtyInStash: Boolean,
    confirmed: Boolean,
  ): ProjectOperationResult<GitRestoreResult> =
    runBusy {
      val res =
        gitService.restoreFileFromCommit(
          projectId = projectId,
          commitId = commitId,
          path = path,
          unsavedTabPaths = unsavedTabPaths,
          preserveDirtyInStash = preserveDirtyInStash,
          confirmed = confirmed,
        )
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun restoreProjectToCommit(
    projectId: String,
    commitId: String,
    unsavedTabPaths: Set<String>,
    preserveDirtyInStash: Boolean,
    confirmed: Boolean,
  ): ProjectOperationResult<GitRestoreResult> =
    runBusy {
      val res =
        gitService.restoreProjectToCommit(
          projectId = projectId,
          commitId = commitId,
          unsavedTabPaths = unsavedTabPaths,
          preserveDirtyInStash = preserveDirtyInStash,
          confirmed = confirmed,
        )
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun discardFileChanges(
    projectId: String,
    path: String,
    unsavedTabPaths: Set<String>,
    confirmed: Boolean,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.discardWorkingTreeFileChanges(projectId, path, confirmed)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun createBranch(
    projectId: String,
    branchName: String,
    checkout: Boolean,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.createBranch(projectId, branchName, checkout)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun switchBranch(
    projectId: String,
    branchName: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.switchBranch(projectId, branchName, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun deleteBranch(
    projectId: String,
    branchName: String,
    force: Boolean,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.deleteBranch(projectId, branchName, force)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun mergeBranch(
    projectId: String,
    sourceBranch: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitMergeResult> =
    runBusy {
      val author = authService.getAuthorSettings()
      val res = gitService.mergeBranch(projectId, sourceBranch, author, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun resolveConflict(
    projectId: String,
    path: String,
    choice: GitConflictResolutionChoice,
    customContent: String?,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRepositoryState> =
    runBusy {
      val res = gitService.resolveConflict(projectId, path, choice, customContent, stageAfterResolve = true)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun finalizeMergeCommit(
    projectId: String,
    message: String?,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitCommitSummary> =
    runBusy {
      val author = authService.getAuthorSettings()
      val res = gitService.finalizeMergeCommit(projectId, message, author)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun linkRemote(
    projectId: String,
    remoteUrl: String,
    defaultBranch: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<ProjectGitRemoteBinding> =
    runBusy {
      val res = remoteSyncService.linkRemoteRepository(projectId, remoteUrl, defaultBranch)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun unlinkRemote(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<Unit> =
    runBusy {
      val res = remoteSyncService.unlinkRemote(projectId)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun createGitHubRepoAndLink(
    projectId: String,
    repoName: String,
    description: String,
    isPrivate: Boolean,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<ProjectGitRemoteBinding> =
    runBusy {
      val res = remoteSyncService.createGitHubRepoAndLink(projectId, repoName, description, isPrivate)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun fetchRemote(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRemoteSyncResult> =
    runBusy {
      val res = remoteSyncService.fetch(projectId)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun pullRemote(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRemoteSyncResult> =
    runBusy {
      val res = remoteSyncService.pull(projectId, unsavedTabPaths)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun pushRemote(
    projectId: String,
    unsavedTabPaths: Set<String>,
  ): ProjectOperationResult<GitRemoteSyncResult> =
    runBusy {
      val res = remoteSyncService.push(projectId)
      refresh(projectId, unsavedTabPaths)
      res
    }

  suspend fun refreshGitHubRepositories(): ProjectOperationResult<List<GitHubRepositorySummary>> =
    runBusy {
      val res = authService.listConnectedRepositories()
      if (res is ProjectOperationResult.Success) {
        _gitSlice.update { it.copy(githubRepositories = res.data) }
      }
      res
    }

  suspend fun saveGitAuthor(
    name: String,
    email: String,
    githubClientId: String,
  ): ProjectOperationResult<GitAuthorSettings> =
    runBusy { authService.saveAuthorSettings(name, email, githubClientId) }

  suspend fun connectWithToken(
    token: String,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
  ): ProjectOperationResult<GitHubAccountSession> =
    runBusy { authService.connectWithPersonalAccessToken(token, apiBaseUrl) }

  suspend fun startDeviceFlow(
    clientId: String,
    authBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_WEB_URL,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
  ): ProjectOperationResult<GitHubDeviceCodePrompt> =
    runBusy {
      val res = authService.startDeviceCodeFlow(clientId, authBaseUrl, apiBaseUrl)
      if (res is ProjectOperationResult.Success) {
        _gitSlice.update { it.copy(activeDevicePrompt = res.data) }
      }
      res
    }

  suspend fun pollDeviceFlow(): ProjectOperationResult<GitHubAccountSession?> {
    val prompt =
      _gitSlice.value.activeDevicePrompt
        ?: return ProjectOperationResult.Error("No active GitHub authorization request.")
    return runBusy {
      val res = authService.pollDeviceCodeAuthorization(prompt)
      if (res is ProjectOperationResult.Success && res.data != null) {
        _gitSlice.update { it.copy(activeDevicePrompt = null) }
      }
      res
    }
  }

  suspend fun disconnectGitHub(): ProjectOperationResult<Unit> =
    runBusy {
      val res = authService.disconnectGitHub()
      _gitSlice.update { it.copy(githubRepositories = emptyList(), activeDevicePrompt = null) }
      res
    }

  private inline fun <T> runBusy(block: () -> T): T {
    _gitSlice.update { it.copy(isGitBusy = true) }
    return try {
      block()
    } finally {
      _gitSlice.update { it.copy(isGitBusy = false) }
    }
  }
}
