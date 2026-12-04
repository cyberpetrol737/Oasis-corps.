package com.example.domain.model

enum class GitChangeKind(val label: String, val badgeCode: String) {
  MODIFIED("Modified", "M"),
  ADDED("Added", "A"),
  DELETED("Deleted", "D"),
  UNTRACKED("Untracked", "U"),
  CONFLICTING("Conflict", "!"),
  RENAMED("Renamed", "R"),
}

data class GitWorkingTreeEntry(
  val path: String,
  val stagedKind: GitChangeKind? = null,
  val unstagedKind: GitChangeKind? = null,
  val hasStaged: Boolean = false,
  val hasUnstaged: Boolean = false,
  val hasConflict: Boolean = false,
  val hasUnsavedEditorEdits: Boolean = false,
) {
  val displayKind: GitChangeKind
    get() =
      when {
        hasConflict -> GitChangeKind.CONFLICTING
        unstagedKind != null -> unstagedKind
        stagedKind != null -> stagedKind
        else -> GitChangeKind.MODIFIED
      }
}

data class GitBranchInfo(
  val name: String,
  val fullRefName: String,
  val isCurrent: Boolean,
  val commitId: String? = null,
  val shortCommitId: String? = null,
  val upstreamRef: String? = null,
  val aheadCount: Int = 0,
  val behindCount: Int = 0,
)

data class GitSyncStatus(
  val hasRemote: Boolean = false,
  val remoteName: String = "origin",
  val remoteUrl: String? = null,
  val repoFullName: String? = null,
  val trackedBranch: String? = null,
  val aheadCount: Int = 0,
  val behindCount: Int = 0,
  val lastFetchEpochMs: Long? = null,
  val lastPushEpochMs: Long? = null,
  val lastSyncError: String? = null,
)

data class GitRepositoryState(
  val projectId: String = "",
  val isInitialized: Boolean = false,
  val currentBranch: String = "main",
  val headCommitId: String? = null,
  val headShortId: String? = null,
  val hasInitialCommit: Boolean = false,
  val isDetachedHead: Boolean = false,
  val isMerging: Boolean = false,
  val entries: List<GitWorkingTreeEntry> = emptyList(),
  val branches: List<GitBranchInfo> = emptyList(),
  val syncStatus: GitSyncStatus = GitSyncStatus(),
  val statusMessage: String? = null,
) {
  val stagedEntries: List<GitWorkingTreeEntry>
    get() = entries.filter { it.hasStaged }

  val unstagedEntries: List<GitWorkingTreeEntry>
    get() = entries.filter { it.hasUnstaged || it.hasConflict }

  val conflictingEntries: List<GitWorkingTreeEntry>
    get() = entries.filter { it.hasConflict }

  val hasUncommittedChanges: Boolean
    get() = entries.isNotEmpty()

  val totalChangesCount: Int
    get() = entries.size
}

data class GitCommitSummary(
  val id: String,
  val shortId: String,
  val message: String,
  val shortMessage: String,
  val authorName: String,
  val authorEmail: String,
  val timestampEpochMs: Long,
  val parentIds: List<String> = emptyList(),
)

data class GitChangedFileDiff(
  val path: String,
  val changeKind: GitChangeKind,
  val oldContent: String?,
  val newContent: String?,
  val diffLines: List<DiffLine>,
  val addedLines: Int,
  val removedLines: Int,
)

data class GitCommitDetails(
  val summary: GitCommitSummary,
  val changedFiles: List<GitChangedFileDiff>,
)

data class GitConflictEntry(
  val path: String,
  val baseContent: String?,
  val oursContent: String?,
  val theirsContent: String?,
  val workingTreeContent: String?,
  val oursLabel: String = "Current (Ours)",
  val theirsLabel: String = "Incoming (Theirs)",
)

enum class GitConflictResolutionChoice(val label: String) {
  KEEP_OURS("Keep Current (Ours)"),
  KEEP_THEIRS("Keep Incoming (Theirs)"),
  CUSTOM_EDIT("Save Merged Edit"),
}

data class GitRestorePrecondition(
  val targetLabel: String,
  val hasUnsavedEditorEdits: Boolean,
  val unsavedEditorPaths: List<String>,
  val hasUncommittedGitChanges: Boolean,
  val uncommittedPaths: List<String>,
) {
  val requiresConfirmation: Boolean
    get() = hasUnsavedEditorEdits || hasUncommittedGitChanges
}

data class GitRestoreResult(
  val restoredPaths: List<String>,
  val deletedPaths: List<String>,
  val backupStashCommitId: String? = null,
  val summary: String,
)

sealed interface GitMergeResult {
  data class CleanMerge(
    val sourceBranch: String,
    val mergeCommitId: String?,
    val fastForward: Boolean,
    val alreadyUpToDate: Boolean,
    val updatedPaths: List<String>,
    val summary: String,
  ) : GitMergeResult

  data class Conflicts(
    val sourceBranch: String,
    val conflicts: List<GitConflictEntry>,
    val summary: String,
  ) : GitMergeResult
}

data class GitRemoteSyncResult(
  val summary: String,
  val updatedPaths: List<String> = emptyList(),
  val conflicts: List<GitConflictEntry> = emptyList(),
  val syncStatus: GitSyncStatus = GitSyncStatus(),
) {
  val hasConflicts: Boolean
    get() = conflicts.isNotEmpty()
}

data class GitAuthorSettings(
  val id: String = "default",
  val authorName: String = "Oasis Developer",
  val authorEmail: String = "developer@oasis.local",
  val githubClientId: String = "",
  val updatedAtEpochMs: Long = 0L,
)

enum class GitHubAuthMethod(val label: String) {
  DEVICE_FLOW("GitHub OAuth (Device Flow)"),
  PERSONAL_ACCESS_TOKEN("GitHub Access Token"),
}

data class GitHubAccountSession(
  val id: String = "default",
  val username: String,
  val displayName: String,
  val avatarUrl: String? = null,
  val apiBaseUrl: String = DEFAULT_GITHUB_API_URL,
  val authMethod: GitHubAuthMethod = GitHubAuthMethod.PERSONAL_ACCESS_TOKEN,
  val scopes: String = "",
  val connectedAtEpochMs: Long = 0L,
) {
  companion object {
    const val DEFAULT_GITHUB_API_URL = "https://api.github.com"
    const val DEFAULT_GITHUB_WEB_URL = "https://github.com"
  }
}

data class GitHubDeviceCodePrompt(
  val deviceCode: String,
  val userCode: String,
  val verificationUri: String,
  val expiresInSeconds: Int,
  val intervalSeconds: Int,
  val authBaseUrl: String,
  val apiBaseUrl: String,
  val clientId: String,
)

data class GitHubRepositorySummary(
  val id: Long,
  val name: String,
  val fullName: String,
  val ownerLogin: String,
  val description: String,
  val isPrivate: Boolean,
  val defaultBranch: String,
  val cloneUrl: String,
  val htmlUrl: String,
  val updatedAtIso: String,
)

data class ProjectGitRemoteBinding(
  val projectId: String,
  val remoteName: String = "origin",
  val remoteUrl: String,
  val repoFullName: String? = null,
  val defaultBranch: String = "main",
  val lastFetchEpochMs: Long? = null,
  val lastPushEpochMs: Long? = null,
  val updatedAtEpochMs: Long = 0L,
)
