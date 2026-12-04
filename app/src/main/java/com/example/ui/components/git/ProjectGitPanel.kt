package com.example.ui.components.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.example.domain.model.Project
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.ProjectOperationResult
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class GitSubTab(val label: String, val icon: ImageVector) {
  CHANGES("Changes", Icons.Outlined.Commit),
  HISTORY("History", Icons.Outlined.History),
  BRANCHES("Branches", Icons.Outlined.AccountTree),
  REMOTE("Remote", Icons.Outlined.CloudSync),
}

private sealed interface PendingRestoreTarget {
  data class SingleFile(val commitId: String, val path: String, val precondition: GitRestorePrecondition) :
    PendingRestoreTarget
  data class ProjectSnapshot(val commitId: String, val precondition: GitRestorePrecondition) :
    PendingRestoreTarget
}

private data class InspectedHistoricalFile(
  val commitId: String,
  val commitShortId: String,
  val path: String,
  val content: String?,
)

@Composable
fun ProjectGitPanel(
  project: Project,
  gitState: GitRepositoryState,
  commits: List<GitCommitSummary>,
  conflicts: List<GitConflictEntry>,
  workingDiffs: List<GitChangedFileDiff>,
  selectedCommitDetails: GitCommitDetails?,
  compareDiffs: List<GitChangedFileDiff>,
  compareLabel: String?,
  commitMessageInput: String,
  dirtyTabPaths: Set<String>,
  authorSettings: GitAuthorSettings,
  githubSession: GitHubAccountSession?,
  githubRepositories: List<GitHubRepositorySummary>,
  activeDevicePrompt: GitHubDeviceCodePrompt?,
  isBusy: Boolean,
  confirmDestructiveActions: Boolean,
  onRefreshGit: () -> Unit,
  onInitRepository: (initialBranch: String, createInitialCommit: Boolean, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onCommitMessageChange: (String) -> Unit,
  onSuggestCommitMessage: () -> Unit,
  onStagePaths: (Collection<String>, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onStageAll: ((ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onUnstagePaths: (Collection<String>, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onUnstageAll: ((ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onCommitStaged: ((ProjectOperationResult<GitCommitSummary>) -> Unit) -> Unit,
  onDiscardFileChanges: (path: String, confirmed: Boolean, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onLoadCommitDetails: (commitId: String, (ProjectOperationResult<GitCommitDetails>) -> Unit) -> Unit,
  onClearCommitDetails: () -> Unit,
  onCompareCommits: (base: GitCommitSummary, target: GitCommitSummary, (ProjectOperationResult<List<GitChangedFileDiff>>) -> Unit) -> Unit,
  onClearComparison: () -> Unit,
  onInspectHistoricalFile: (commitId: String, path: String, (ProjectOperationResult<String?>) -> Unit) -> Unit,
  onEvaluateRestorePrecondition: (targetLabel: String, targetPaths: Set<String>?, (ProjectOperationResult<GitRestorePrecondition>) -> Unit) -> Unit,
  onRestoreFileFromCommit: (commitId: String, path: String, preserveDirtyInStash: Boolean, confirmed: Boolean, (ProjectOperationResult<GitRestoreResult>) -> Unit) -> Unit,
  onRestoreProjectToCommit: (commitId: String, preserveDirtyInStash: Boolean, confirmed: Boolean, (ProjectOperationResult<GitRestoreResult>) -> Unit) -> Unit,
  onCreateBranch: (name: String, checkout: Boolean, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onSwitchBranch: (name: String, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onDeleteBranch: (name: String, force: Boolean, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onMergeBranch: (sourceBranch: String, (ProjectOperationResult<GitMergeResult>) -> Unit) -> Unit,
  onResolveConflict: (path: String, choice: GitConflictResolutionChoice, customContent: String?, (ProjectOperationResult<GitRepositoryState>) -> Unit) -> Unit,
  onFinalizeMerge: (message: String?, (ProjectOperationResult<GitCommitSummary>) -> Unit) -> Unit,
  onLinkRemote: (url: String, defaultBranch: String, (ProjectOperationResult<ProjectGitRemoteBinding>) -> Unit) -> Unit,
  onUnlinkRemote: ((ProjectOperationResult<Unit>) -> Unit) -> Unit,
  onCreateGitHubRepo: (name: String, description: String, isPrivate: Boolean, (ProjectOperationResult<ProjectGitRemoteBinding>) -> Unit) -> Unit,
  onFetchRemote: ((ProjectOperationResult<GitRemoteSyncResult>) -> Unit) -> Unit,
  onPullRemote: ((ProjectOperationResult<GitRemoteSyncResult>) -> Unit) -> Unit,
  onPushRemote: ((ProjectOperationResult<GitRemoteSyncResult>) -> Unit) -> Unit,
  onRefreshGitHubRepos: ((ProjectOperationResult<List<GitHubRepositorySummary>>) -> Unit) -> Unit,
  onSaveGitAuthor: (name: String, email: String, clientId: String, (ProjectOperationResult<GitAuthorSettings>) -> Unit) -> Unit,
  onConnectToken: (token: String, apiBaseUrl: String, (ProjectOperationResult<GitHubAccountSession>) -> Unit) -> Unit,
  onStartDeviceFlow: (clientId: String, (ProjectOperationResult<GitHubDeviceCodePrompt>) -> Unit) -> Unit,
  onPollDeviceFlow: ((ProjectOperationResult<GitHubAccountSession?>) -> Unit) -> Unit,
  onDismissDevicePrompt: () -> Unit,
  onDisconnectGitHub: ((ProjectOperationResult<Unit>) -> Unit) -> Unit,
  onOpenFileInEditor: (String) -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var activeSubTab by rememberSaveable(project.id) { mutableStateOf(GitSubTab.CHANGES) }

  var pendingDiscardPath by remember { mutableStateOf<String?>(null) }
  var pendingDeleteBranch by remember { mutableStateOf<String?>(null) }
  var showUnlinkRemoteConfirm by remember { mutableStateOf(false) }
  var pendingRestoreTarget by remember { mutableStateOf<PendingRestoreTarget?>(null) }
  var inspectedHistoricalFile by remember { mutableStateOf<InspectedHistoricalFile?>(null) }
  var showConflictResolver by remember { mutableStateOf(false) }
  var conflictInitialPath by remember { mutableStateOf<String?>(null) }
  var showLinkRemoteDialog by remember { mutableStateOf(false) }
  var showCreateRepoDialog by remember { mutableStateOf(false) }
  var showGitHubAuthDialog by remember { mutableStateOf(false) }

  if (!gitState.isInitialized) {
    GitOnboardingCard(
      project = project,
      isBusy = isBusy,
      onInitRepository = { branch, initialCommit ->
        onInitRepository(branch, initialCommit) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Initialized Git repository on branch ${res.data.currentBranch}", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      modifier = modifier,
    )
    return
  }

  Column(
    modifier = modifier.fillMaxWidth().testTag("project_git_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    if (isBusy) {
      LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth(),
        color = colors.textPrimary,
        trackColor = colors.borderSubtle,
      )
    }

    // Repository Summary Card
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              Icons.Outlined.AccountTree,
              contentDescription = null,
              tint = colors.textPrimary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = gitState.currentBranch,
              style = MaterialTheme.typography.titleMedium,
              color = colors.textPrimary,
              modifier = Modifier.testTag("git_current_branch_label"),
            )
            if (gitState.headShortId != null) {
              Text(
                text = gitState.headShortId,
                style = OasisCodeTypography.codeSmall,
                color = colors.textMuted,
              )
            }
          }
          Spacer(Modifier.height(2.dp))
          val summaryLine =
            buildString {
              append(
                when {
                  gitState.conflictingEntries.isNotEmpty() -> "${gitState.conflictingEntries.size} merge conflict(s)"
                  gitState.isMerging -> "Merge ready to commit"
                  gitState.totalChangesCount == 0 -> "Clean working tree"
                  else -> "${gitState.stagedEntries.size} staged · ${gitState.unstagedEntries.size} unstaged"
                }
              )
              if (gitState.syncStatus.hasRemote) {
                append(" · ↑${gitState.syncStatus.aheadCount} ↓${gitState.syncStatus.behindCount}")
              }
            }
          Text(
            text = summaryLine,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.testTag("git_status_summary"),
          )
        }
        OasisIconButton(
          onClick = onRefreshGit,
          icon = Icons.Outlined.Refresh,
          contentDescription = "Refresh Git status",
          modifier = Modifier.testTag("git_refresh_button"),
        )
      }
    }

    if (gitState.isMerging || conflicts.isNotEmpty()) {
      val warnShape = RoundedCornerShape(OasisRadii.md)
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(OasisSpacing.sm)
            .testTag("git_merge_state_banner"),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.statusWarning)
          Text(
            text =
              if (conflicts.isNotEmpty()) "Merge conflict in ${conflicts.size} file(s). Resolve all conflicts before committing."
              else "All merge conflicts resolved. Finalize the merge commit.",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
          )
        }
        OasisButton(
          onClick = {
            conflictInitialPath = conflicts.firstOrNull()?.path
            showConflictResolver = true
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("git_open_conflict_resolver_button"),
        ) {
          Text(
            text = if (conflicts.isNotEmpty()) "Resolve Conflicts (${conflicts.size})" else "Complete Merge Commit",
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }

    // Sub-tabs
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      GitSubTab.entries.forEach { tab ->
        val label =
          when {
            tab == GitSubTab.CHANGES && gitState.totalChangesCount > 0 -> "${tab.label} (${gitState.totalChangesCount})"
            tab == GitSubTab.HISTORY && commits.isNotEmpty() -> "${tab.label} (${commits.size})"
            else -> tab.label
          }
        OasisPillChip(
          label = label,
          selected = activeSubTab == tab,
          leadingIcon = tab.icon,
          onClick = { activeSubTab = tab },
          modifier = Modifier.testTag("git_subtab_${tab.name.lowercase()}"),
        )
      }
    }

    when (activeSubTab) {
      GitSubTab.CHANGES -> {
        GitChangesSubPanel(
          gitState = gitState,
          workingDiffs = workingDiffs,
          dirtyTabPaths = dirtyTabPaths,
          commitMessage = commitMessageInput,
          isBusy = isBusy,
          onCommitMessageChange = onCommitMessageChange,
          onSuggestCommitMessage = onSuggestCommitMessage,
          onCommitStaged = {
            onCommitStaged { res ->
              when (res) {
                is ProjectOperationResult.Success ->
                  onShowToast("Committed ${res.data.shortId}: ${res.data.shortMessage}", OasisToastTone.SUCCESS)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onStagePath = { path ->
            onStagePaths(listOf(path)) { res ->
              if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
            }
          },
          onStageAll = {
            onStageAll { res ->
              when (res) {
                is ProjectOperationResult.Success -> onShowToast("Staged all changes", OasisToastTone.INFO)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onUnstagePath = { path ->
            onUnstagePaths(listOf(path)) { res ->
              if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
            }
          },
          onUnstageAll = {
            onUnstageAll { res ->
              when (res) {
                is ProjectOperationResult.Success -> onShowToast("Unstaged all changes", OasisToastTone.INFO)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onRequestDiscardFile = { path -> pendingDiscardPath = path },
          onOpenFileInEditor = onOpenFileInEditor,
          onOpenConflictResolver = { path ->
            conflictInitialPath = path
            showConflictResolver = true
          },
        )
      }

      GitSubTab.HISTORY -> {
        GitHistorySubPanel(
          commits = commits,
          compareDiffs = compareDiffs,
          compareLabel = compareLabel,
          isBusy = isBusy,
          onSelectCommit = { commit ->
            onLoadCommitDetails(commit.id) { res ->
              if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
            }
          },
          onCompareCommits = { base, target ->
            onCompareCommits(base, target) { res ->
              if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
            }
          },
          onClearComparison = onClearComparison,
        )
      }

      GitSubTab.BRANCHES -> {
        GitBranchesSubPanel(
          gitState = gitState,
          isBusy = isBusy,
          onCreateBranch = { name, checkout ->
            onCreateBranch(name, checkout) { res ->
              when (res) {
                is ProjectOperationResult.Success ->
                  onShowToast("Created branch $name", OasisToastTone.SUCCESS)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onSwitchBranch = { name ->
            onSwitchBranch(name) { res ->
              when (res) {
                is ProjectOperationResult.Success ->
                  onShowToast("Switched to branch $name", OasisToastTone.SUCCESS)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onMergeBranch = { source ->
            onMergeBranch(source) { res ->
              when (res) {
                is ProjectOperationResult.Success -> {
                  when (val merge = res.data) {
                    is GitMergeResult.CleanMerge -> {
                      onShowToast(merge.summary, OasisToastTone.SUCCESS)
                      activeSubTab = GitSubTab.HISTORY
                    }
                    is GitMergeResult.Conflicts -> {
                      onShowToast(merge.summary, OasisToastTone.ERROR)
                      conflictInitialPath = merge.conflicts.firstOrNull()?.path
                      showConflictResolver = true
                    }
                  }
                }
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onRequestDeleteBranch = { branch -> pendingDeleteBranch = branch },
        )
      }

      GitSubTab.REMOTE -> {
        GitRemoteSubPanel(
          gitState = gitState,
          githubSession = githubSession,
          isBusy = isBusy,
          onOpenGitHubAuth = { showGitHubAuthDialog = true },
          onOpenLinkRemote = {
            if (githubSession != null) {
              onRefreshGitHubRepos {}
            }
            showLinkRemoteDialog = true
          },
          onOpenCreateGitHubRepo = { showCreateRepoDialog = true },
          onFetch = {
            onFetchRemote { res ->
              when (res) {
                is ProjectOperationResult.Success -> onShowToast(res.data.summary, OasisToastTone.SUCCESS)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onPull = {
            onPullRemote { res ->
              when (res) {
                is ProjectOperationResult.Success -> {
                  if (res.data.hasConflicts) {
                    onShowToast(res.data.summary, OasisToastTone.ERROR)
                    conflictInitialPath = res.data.conflicts.firstOrNull()?.path
                    showConflictResolver = true
                  } else {
                    onShowToast(res.data.summary, OasisToastTone.SUCCESS)
                  }
                }
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onPush = {
            onPushRemote { res ->
              when (res) {
                is ProjectOperationResult.Success -> onShowToast(res.data.summary, OasisToastTone.SUCCESS)
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          },
          onRequestUnlinkRemote = {
            if (confirmDestructiveActions) {
              showUnlinkRemoteConfirm = true
            } else {
              onUnlinkRemote { res ->
                when (res) {
                  is ProjectOperationResult.Success -> onShowToast("Unlinked remote repository", OasisToastTone.INFO)
                  is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            }
          },
        )
      }
    }
  }

  // Confirmation & Inspection Modals
  pendingDiscardPath?.let { path ->
    OasisConfirmationDialog(
      title = "Discard local changes?",
      message = "Reverts uncommitted changes to \"$path\" (or deletes it if untracked). This cannot be undone.",
      confirmLabel = "Discard Changes",
      destructive = true,
      onConfirm = {
        pendingDiscardPath = null
        onDiscardFileChanges(path, true) { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast("Discarded changes in $path", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { pendingDiscardPath = null },
    )
  }

  pendingDeleteBranch?.let { branchName ->
    OasisConfirmationDialog(
      title = "Delete branch \"$branchName\"?",
      message = "Removes the local branch \"$branchName\" if it has already been merged.",
      confirmLabel = "Delete Branch",
      destructive = true,
      onConfirm = {
        pendingDeleteBranch = null
        onDeleteBranch(branchName, false) { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast("Deleted branch $branchName", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { pendingDeleteBranch = null },
    )
  }

  if (showUnlinkRemoteConfirm) {
    OasisConfirmationDialog(
      title = "Unlink remote repository?",
      message = "Removes the origin remote configuration from this project. Local Git history stays intact.",
      confirmLabel = "Unlink",
      destructive = true,
      onConfirm = {
        showUnlinkRemoteConfirm = false
        onUnlinkRemote { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast("Unlinked remote repository", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { showUnlinkRemoteConfirm = false },
    )
  }

  selectedCommitDetails?.let { details ->
    GitCommitDetailDialog(
      details = details,
      isBusy = isBusy,
      onInspectFile = { commitId, path ->
        onInspectHistoricalFile(commitId, path) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              inspectedHistoricalFile =
                InspectedHistoricalFile(commitId, details.summary.shortId, path, res.data)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onRequestRestoreFile = { commitId, path ->
        onEvaluateRestorePrecondition("Restore $path from ${details.summary.shortId}", setOf(path)) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              pendingRestoreTarget = PendingRestoreTarget.SingleFile(commitId, path, res.data)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onRequestRestoreProject = { commitId ->
        onEvaluateRestorePrecondition("Restore project snapshot ${details.summary.shortId}", null) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              pendingRestoreTarget = PendingRestoreTarget.ProjectSnapshot(commitId, res.data)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = onClearCommitDetails,
    )
  }

  inspectedHistoricalFile?.let { hist ->
    GitHistoricalFileDialog(
      commitShortId = hist.commitShortId,
      path = hist.path,
      content = hist.content,
      onRestoreFile = {
        inspectedHistoricalFile = null
        onEvaluateRestorePrecondition("Restore ${hist.path} from ${hist.commitShortId}", setOf(hist.path)) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              pendingRestoreTarget = PendingRestoreTarget.SingleFile(hist.commitId, hist.path, res.data)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { inspectedHistoricalFile = null },
    )
  }

  pendingRestoreTarget?.let { target ->
    val precondition =
      when (target) {
        is PendingRestoreTarget.SingleFile -> target.precondition
        is PendingRestoreTarget.ProjectSnapshot -> target.precondition
      }
    GitRestoreConfirmationDialog(
      precondition = precondition,
      onConfirm = { preserveStash ->
        pendingRestoreTarget = null
        when (target) {
          is PendingRestoreTarget.SingleFile -> {
            onRestoreFileFromCommit(target.commitId, target.path, preserveStash, true) { res ->
              when (res) {
                is ProjectOperationResult.Success -> {
                  onClearCommitDetails()
                  onShowToast(res.data.summary, OasisToastTone.SUCCESS)
                }
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          }
          is PendingRestoreTarget.ProjectSnapshot -> {
            onRestoreProjectToCommit(target.commitId, preserveStash, true) { res ->
              when (res) {
                is ProjectOperationResult.Success -> {
                  onClearCommitDetails()
                  onShowToast(res.data.summary, OasisToastTone.SUCCESS)
                }
                is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
              }
            }
          }
        }
      },
      onDismiss = { pendingRestoreTarget = null },
    )
  }

  if (showConflictResolver) {
    GitConflictResolverDialog(
      conflicts = conflicts,
      isMerging = gitState.isMerging,
      isBusy = isBusy,
      initialPath = conflictInitialPath,
      onResolveConflict = { path, choice, customContent ->
        onResolveConflict(path, choice, customContent) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Resolved and staged $path", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onFinalizeMerge = { message ->
        onFinalizeMerge(message) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              showConflictResolver = false
              onShowToast("Created merge commit ${res.data.shortId}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onOpenInEditor = onOpenFileInEditor,
      onDismiss = { showConflictResolver = false },
    )
  }

  if (showLinkRemoteDialog) {
    LinkRemoteRepositoryDialog(
      initialUrl = gitState.syncStatus.remoteUrl.orEmpty(),
      initialBranch = gitState.currentBranch,
      githubSession = githubSession,
      githubRepositories = githubRepositories,
      isBusy = isBusy,
      onRefreshGitHubRepos = {
        onRefreshGitHubRepos { res ->
          if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
        }
      },
      onConfirmLink = { url, branch ->
        onLinkRemote(url, branch) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              showLinkRemoteDialog = false
              onShowToast("Linked remote ${res.data.remoteUrl}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { showLinkRemoteDialog = false },
    )
  }

  if (showCreateRepoDialog) {
    CreateGitHubRepoDialog(
      suggestedName = project.name,
      suggestedDescription = project.description,
      isBusy = isBusy,
      onConfirmCreate = { name, desc, isPrivate ->
        onCreateGitHubRepo(name, desc, isPrivate) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              showCreateRepoDialog = false
              onShowToast("Created & linked ${res.data.repoFullName ?: res.data.remoteUrl}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { showCreateRepoDialog = false },
    )
  }

  if (showGitHubAuthDialog) {
    GitHubConnectionDialog(
      authorSettings = authorSettings,
      githubSession = githubSession,
      activeDevicePrompt = activeDevicePrompt,
      isBusy = isBusy,
      confirmDestructiveActions = confirmDestructiveActions,
      onSaveAuthor = { name, email, clientId ->
        onSaveGitAuthor(name, email, clientId) { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast("Saved Git author identity", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onConnectToken = { token, apiBase ->
        onConnectToken(token, apiBase) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Connected GitHub as @${res.data.username}", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onStartDeviceFlow = { clientId ->
        onStartDeviceFlow(clientId) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Code ${res.data.userCode} ready. Approve in browser.", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onPollDeviceFlow = {
        onPollDeviceFlow { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              val session = res.data
              if (session == null) {
                onShowToast("Still waiting for GitHub browser approval…", OasisToastTone.INFO)
              } else {
                onShowToast("Connected GitHub as @${session.username}", OasisToastTone.SUCCESS)
              }
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismissDevicePrompt = onDismissDevicePrompt,
      onDisconnectGitHub = {
        onDisconnectGitHub { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast("Disconnected GitHub", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onShowToast = onShowToast,
      onDismiss = { showGitHubAuthDialog = false },
    )
  }
}

@Composable
private fun GitOnboardingCard(
  project: Project,
  isBusy: Boolean,
  onInitRepository: (initialBranch: String, createInitialCommit: Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var initialBranch by remember(project.id) { mutableStateOf("main") }
  var createInitialCommit by remember(project.id) { mutableStateOf(true) }

  OasisSurfacePanel(modifier = modifier.fillMaxWidth().testTag("git_onboarding_card")) {
    Text(
      text = "Initialize Version Control",
      style = MaterialTheme.typography.titleMedium,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = "Create a real local Git repository inside \"${project.name}\". Both Manual Code and AI Assist edits share this same workspace and appear cleanly in Git status. Works 100% offline without GitHub.",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = initialBranch,
      onValueChange = { initialBranch = it },
      label = "Initial Branch Name",
      placeholder = "main",
      inputTestTag = "git_init_branch_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisSwitchRow(
      title = "Create initial commit of current project files",
      description = "Stages existing workspace files into an initial baseline commit.",
      checked = createInitialCommit,
      onCheckedChange = { createInitialCommit = it },
      modifier = Modifier.testTag("git_init_commit_switch"),
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = { onInitRepository(initialBranch.trim().ifBlank { "main" }, createInitialCommit) },
      enabled = !isBusy && initialBranch.isNotBlank(),
      style = OasisButtonStyle.Primary,
      modifier = Modifier.fillMaxWidth().testTag("git_init_button"),
    ) {
      Icon(Icons.Outlined.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(if (isBusy) "Initializing…" else "Initialize Git Repository", fontWeight = FontWeight.SemiBold)
    }
  }
}
