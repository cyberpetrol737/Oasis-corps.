package com.example.ui.components.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.GitBranchInfo
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitCommitSummary
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.GitWorkingTreeEntry
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.screens.InfoKeyValueRow
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
internal fun GitChangesSubPanel(
  gitState: GitRepositoryState,
  workingDiffs: List<GitChangedFileDiff>,
  dirtyTabPaths: Set<String>,
  commitMessage: String,
  isBusy: Boolean,
  onCommitMessageChange: (String) -> Unit,
  onSuggestCommitMessage: () -> Unit,
  onCommitStaged: () -> Unit,
  onStagePath: (String) -> Unit,
  onStageAll: () -> Unit,
  onUnstagePath: (String) -> Unit,
  onUnstageAll: () -> Unit,
  onRequestDiscardFile: (String) -> Unit,
  onOpenFileInEditor: (String) -> Unit,
  onOpenConflictResolver: (String?) -> Unit,
) {
  val colors = OasisTheme.colors
  val staged = gitState.stagedEntries
  val unstaged = gitState.unstagedEntries
  val canCommit =
    !isBusy &&
      staged.isNotEmpty() &&
      commitMessage.isNotBlank() &&
      gitState.conflictingEntries.isEmpty()

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    if (dirtyTabPaths.isNotEmpty()) {
      val warnShape = RoundedCornerShape(OasisRadii.sm)
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(OasisSpacing.sm)
            .testTag("git_unsaved_editor_notice"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.statusWarning)
        Text(
          text = "${dirtyTabPaths.size} file(s) have unsaved editor edits (${dirtyTabPaths.joinToString(", ")}). Save in Code tab before staging.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
          modifier = Modifier.weight(1f),
        )
      }
    }

    // Commit Composer
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Commit Staged Changes (${staged.size})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        OasisButton(
          onClick = onSuggestCommitMessage,
          enabled = !isBusy && gitState.hasUncommittedChanges,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("git_suggest_commit_msg_button"),
        ) {
          Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Suggest")
        }
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisTextField(
        value = commitMessage,
        onValueChange = onCommitMessageChange,
        label = "Commit Message (Required)",
        placeholder = "Describe the changes you are committing…",
        singleLine = false,
        minLines = 2,
        maxLines = 4,
        inputTestTag = "git_commit_message_input",
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisButton(
        onClick = onCommitStaged,
        enabled = canCommit,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("git_commit_button"),
      ) {
        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
          text =
            when {
              gitState.conflictingEntries.isNotEmpty() -> "Resolve Conflicts First"
              staged.isEmpty() -> "Stage Changes to Commit"
              else -> "Commit (${staged.size} Staged)"
            },
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    // Staged Section
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Staged Changes (${staged.size})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        if (staged.isNotEmpty()) {
          OasisButton(
            onClick = onUnstageAll,
            enabled = !isBusy,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("git_unstage_all_button"),
          ) {
            Text("Unstage All")
          }
        }
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      if (staged.isEmpty()) {
        Text(
          text = "Nothing staged yet. Stage files below before committing.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          staged.forEach { entry ->
            WorkingTreeEntryRow(
              entry = entry,
              kind = entry.stagedKind ?: entry.displayKind,
              isStagedSection = true,
              isBusy = isBusy,
              onPrimaryAction = { onUnstagePath(entry.path) },
              onDiscard = null,
              onOpenFile = { onOpenFileInEditor(entry.path) },
              onResolveConflict = null,
            )
          }
        }
      }
    }

    // Unstaged & Untracked Section
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Working Tree (${unstaged.size})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        if (unstaged.isNotEmpty() && gitState.conflictingEntries.isEmpty()) {
          OasisButton(
            onClick = onStageAll,
            enabled = !isBusy,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("git_stage_all_button"),
          ) {
            Text("Stage All")
          }
        }
      }
      Spacer(Modifier.height(OasisSpacing.xs))
      if (unstaged.isEmpty()) {
        Text(
          text =
            if (staged.isEmpty()) "Working tree is clean."
            else "All detected changes are staged.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          unstaged.forEach { entry ->
            WorkingTreeEntryRow(
              entry = entry,
              kind = entry.unstagedKind ?: entry.displayKind,
              isStagedSection = false,
              isBusy = isBusy,
              onPrimaryAction = {
                if (entry.hasConflict) onOpenConflictResolver(entry.path)
                else onStagePath(entry.path)
              },
              onDiscard = if (!entry.hasConflict) { { onRequestDiscardFile(entry.path) } } else null,
              onOpenFile = { onOpenFileInEditor(entry.path) },
              onResolveConflict = if (entry.hasConflict) { { onOpenConflictResolver(entry.path) } } else null,
            )
          }
        }
      }
    }

    if (workingDiffs.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = "Working Tree Diffs vs HEAD (${workingDiffs.size})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          workingDiffs.forEach { diff ->
            GitChangedFileDiffCard(diff = diff, initiallyExpanded = workingDiffs.size == 1)
          }
        }
      }
    }
  }
}

@Composable
private fun WorkingTreeEntryRow(
  entry: GitWorkingTreeEntry,
  kind: GitChangeKind,
  isStagedSection: Boolean,
  isBusy: Boolean,
  onPrimaryAction: () -> Unit,
  onDiscard: (() -> Unit)?,
  onOpenFile: () -> Unit,
  onResolveConflict: (() -> Unit)?,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  val tagPrefix = if (isStagedSection) "git_staged_item" else "git_unstaged_item"

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(
          width = 1.dp,
          color = if (entry.hasConflict) colors.statusWarning else colors.borderSubtle,
          shape = shape,
        )
        .padding(OasisSpacing.xs)
        .testTag("${tagPrefix}_${entry.path}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      GitChangeKindBadge(kind = kind)
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = entry.path,
          style = OasisCodeTypography.codeSmall,
          fontWeight = FontWeight.SemiBold,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val subtitle =
          buildString {
            append(kind.label)
            if (entry.hasUnsavedEditorEdits) {
              append(" · Unsaved editor edits")
            }
          }
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = if (entry.hasUnsavedEditorEdits) colors.statusWarning else colors.textMuted,
        )
      }
    }
    Spacer(Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(
        onClick = onOpenFile,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("git_open_file_${entry.path}"),
      ) {
        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text("Open")
      }
      if (onDiscard != null) {
        OasisButton(
          onClick = onDiscard,
          enabled = !isBusy,
          style = OasisButtonStyle.Destructive,
          modifier = Modifier.testTag("git_discard_button_${entry.path}"),
        ) {
          Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Discard")
        }
      }
      if (onResolveConflict != null) {
        OasisButton(
          onClick = onResolveConflict,
          enabled = !isBusy,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("git_resolve_conflict_button_${entry.path}"),
        ) {
          Text("Resolve", fontWeight = FontWeight.SemiBold)
        }
      } else {
        OasisButton(
          onClick = onPrimaryAction,
          enabled = !isBusy,
          style = OasisButtonStyle.Primary,
          modifier =
            Modifier.testTag(
              if (isStagedSection) "git_unstage_button_${entry.path}"
              else "git_stage_button_${entry.path}"
            ),
        ) {
          Text(if (isStagedSection) "Unstage" else "Stage", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
internal fun GitHistorySubPanel(
  commits: List<GitCommitSummary>,
  compareDiffs: List<GitChangedFileDiff>,
  compareLabel: String?,
  isBusy: Boolean,
  onSelectCommit: (GitCommitSummary) -> Unit,
  onCompareCommits: (base: GitCommitSummary, target: GitCommitSummary) -> Unit,
  onClearComparison: () -> Unit,
) {
  val colors = OasisTheme.colors

  if (commits.isEmpty()) {
    OasisEmptyState(
      icon = Icons.Outlined.History,
      title = "No commits yet",
      description = "Stage files in the Changes tab and create your first commit to start tracking history.",
    )
    return
  }

  var baseCommitId by remember(commits) {
    mutableStateOf(commits.getOrNull(1)?.id ?: commits.first().id)
  }
  var targetCommitId by remember(commits) { mutableStateOf(commits.first().id) }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    if (commits.size >= 2) {
      val baseCommit = commits.firstOrNull { it.id == baseCommitId } ?: commits[1]
      val targetCommit = commits.firstOrNull { it.id == targetCommitId } ?: commits[0]

      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = "Compare Two Commits",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisDropdownSelector(
          label = "Base Commit",
          selectedOption = baseCommit,
          options = commits,
          optionLabel = { "${it.shortId} · ${it.shortMessage}" },
          onSelectOption = { baseCommitId = it.id },
          modifier = Modifier.testTag("git_compare_base_selector"),
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisDropdownSelector(
          label = "Target Commit",
          selectedOption = targetCommit,
          options = commits,
          optionLabel = { "${it.shortId} · ${it.shortMessage}" },
          onSelectOption = { targetCommitId = it.id },
          modifier = Modifier.testTag("git_compare_target_selector"),
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = { onCompareCommits(baseCommit, targetCommit) },
            enabled = !isBusy && baseCommit.id != targetCommit.id,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("git_compare_run_button"),
          ) {
            Icon(Icons.AutoMirrored.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Compare", fontWeight = FontWeight.SemiBold)
          }
          if (compareLabel != null) {
            OasisButton(
              onClick = onClearComparison,
              style = OasisButtonStyle.Secondary,
            ) {
              Text("Clear")
            }
          }
        }
      }
    }

    if (compareLabel != null) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("git_compare_results_card")) {
        Text(
          text = "Comparison: $compareLabel (${compareDiffs.size} file(s))",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        if (compareDiffs.isEmpty()) {
          Text(
            text = "No differences between the selected commits.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
          )
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
            compareDiffs.forEach { diff ->
              GitChangedFileDiffCard(diff = diff, initiallyExpanded = compareDiffs.size == 1)
            }
          }
        }
      }
    }

    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Commit History (${commits.size})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        commits.forEach { commit ->
          val itemShape = RoundedCornerShape(OasisRadii.sm)
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clip(itemShape)
                .background(colors.codeSurface, itemShape)
                .border(1.dp, colors.borderSubtle, itemShape)
                .clickable(role = Role.Button) { onSelectCommit(commit) }
                .padding(OasisSpacing.sm)
                .testTag("git_commit_item_${commit.shortId}"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = commit.shortId,
                style = OasisCodeTypography.codeSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
              )
              Text(
                text = formatRelativeTimestamp(commit.timestampEpochMs),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = commit.shortMessage,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
              color = colors.textPrimary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = "${commit.authorName} · Tap to inspect diff or restore",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun GitBranchesSubPanel(
  gitState: GitRepositoryState,
  isBusy: Boolean,
  onCreateBranch: (name: String, checkout: Boolean) -> Unit,
  onSwitchBranch: (name: String) -> Unit,
  onMergeBranch: (sourceBranch: String) -> Unit,
  onRequestDeleteBranch: (branchName: String) -> Unit,
) {
  val colors = OasisTheme.colors
  var newBranchName by remember { mutableStateOf("") }
  var checkoutNew by remember { mutableStateOf(true) }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Create Branch",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisTextField(
        value = newBranchName,
        onValueChange = { newBranchName = it },
        label = "New Branch Name",
        placeholder = "feature/auth-flow",
        inputTestTag = "git_new_branch_input",
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisSwitchRow(
        title = "Switch to new branch immediately",
        checked = checkoutNew,
        onCheckedChange = { checkoutNew = it },
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisButton(
        onClick = {
          val target = newBranchName.trim()
          newBranchName = ""
          onCreateBranch(target, checkoutNew)
        },
        enabled = !isBusy && newBranchName.isNotBlank() && gitState.hasInitialCommit,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("git_create_branch_button"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
          text =
            if (!gitState.hasInitialCommit) "Create an Initial Commit First"
            else "Create Branch",
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Local Branches (${gitState.branches.size})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      if (gitState.branches.isEmpty()) {
        Text(
          text = "Active unborn branch: ${gitState.currentBranch}. Make a commit to materialize this branch.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          gitState.branches.forEach { branch ->
            BranchRowCard(
              branch = branch,
              currentBranch = gitState.currentBranch,
              isBusy = isBusy,
              onSwitch = { onSwitchBranch(branch.name) },
              onMerge = { onMergeBranch(branch.name) },
              onDelete = { onRequestDeleteBranch(branch.name) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun BranchRowCard(
  branch: GitBranchInfo,
  currentBranch: String,
  isBusy: Boolean,
  onSwitch: () -> Unit,
  onMerge: () -> Unit,
  onDelete: () -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(
          width = 1.dp,
          color = if (branch.isCurrent) colors.statusSuccess else colors.borderSubtle,
          shape = shape,
        )
        .padding(OasisSpacing.sm)
        .testTag("git_branch_item_${branch.name}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = branch.name + if (branch.isCurrent) " (Current)" else "",
          style = OasisCodeTypography.codeBody,
          fontWeight = if (branch.isCurrent) FontWeight.Bold else FontWeight.Medium,
          color = if (branch.isCurrent) colors.statusSuccess else colors.textPrimary,
        )
        Text(
          text =
            buildString {
              append(branch.shortCommitId ?: "unborn")
              if (!branch.upstreamRef.isNullOrBlank()) {
                append(" · tracks ${branch.upstreamRef}")
                if (branch.aheadCount > 0 || branch.behindCount > 0) {
                  append(" (↑${branch.aheadCount} ↓${branch.behindCount})")
                }
              }
            },
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
        )
      }
    }
    if (!branch.isCurrent) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = onDelete,
          enabled = !isBusy,
          style = OasisButtonStyle.Destructive,
          modifier = Modifier.testTag("git_delete_branch_${branch.name}"),
        ) {
          Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Delete")
        }
        OasisButton(
          onClick = onMerge,
          enabled = !isBusy,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("git_merge_branch_${branch.name}"),
        ) {
          Icon(Icons.AutoMirrored.Outlined.CallMerge, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Merge into $currentBranch")
        }
        OasisButton(
          onClick = onSwitch,
          enabled = !isBusy,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("git_switch_branch_${branch.name}"),
        ) {
          Text("Switch", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
internal fun GitRemoteSubPanel(
  gitState: GitRepositoryState,
  githubSession: GitHubAccountSession?,
  isBusy: Boolean,
  onOpenGitHubAuth: () -> Unit,
  onOpenLinkRemote: () -> Unit,
  onOpenCreateGitHubRepo: () -> Unit,
  onFetch: () -> Unit,
  onPull: () -> Unit,
  onPush: () -> Unit,
  onRequestUnlinkRemote: () -> Unit,
) {
  val colors = OasisTheme.colors
  val sync = gitState.syncStatus

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "GitHub Account (Optional)",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          if (githubSession != null) {
            "Signed in as @${githubSession.username} (${githubSession.authMethod.label})."
          } else {
            "Not connected. Local Git works offline; connect GitHub to create repos or sync private repositories."
          },
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisButton(
        onClick = onOpenGitHubAuth,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth().testTag("git_open_github_auth_button"),
      ) {
        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
          text = if (githubSession != null) "Manage GitHub Session" else "Connect GitHub Account",
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Remote Repository (${sync.remoteName})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))

      if (!sync.hasRemote || sync.remoteUrl.isNullOrBlank()) {
        Text(
          text = "No remote repository linked yet. Link an HTTPS repository URL or create a new GitHub repository.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onOpenLinkRemote,
            enabled = !isBusy,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("git_link_remote_button"),
          ) {
            Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Link Remote", fontWeight = FontWeight.SemiBold)
          }
          if (githubSession != null) {
            OasisButton(
              onClick = onOpenCreateGitHubRepo,
              enabled = !isBusy,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.weight(1f).testTag("git_create_github_repo_button"),
            ) {
              Text("New GitHub Repo")
            }
          }
        }
      } else {
        InfoKeyValueRow("Remote URL", sync.remoteUrl)
        Spacer(Modifier.height(4.dp))
        if (!sync.repoFullName.isNullOrBlank()) {
          InfoKeyValueRow("Repository", sync.repoFullName)
          Spacer(Modifier.height(4.dp))
        }
        InfoKeyValueRow("Tracked Branch", sync.trackedBranch ?: gitState.currentBranch)
        Spacer(Modifier.height(4.dp))
        InfoKeyValueRow("Sync State", "Ahead ${sync.aheadCount} · Behind ${sync.behindCount}")
        sync.lastFetchEpochMs?.let {
          Spacer(Modifier.height(4.dp))
          InfoKeyValueRow("Last Fetch", formatRelativeTimestamp(it))
        }
        sync.lastPushEpochMs?.let {
          Spacer(Modifier.height(4.dp))
          InfoKeyValueRow("Last Push", formatRelativeTimestamp(it))
        }
        if (!sync.lastSyncError.isNullOrBlank()) {
          Spacer(Modifier.height(6.dp))
          Text(
            text = "Last sync error: ${sync.lastSyncError}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusError,
          )
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(OasisSpacing.sm))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onFetch,
            enabled = !isBusy,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f).testTag("git_fetch_button"),
          ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Fetch")
          }
          OasisButton(
            onClick = onPull,
            enabled = !isBusy,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f).testTag("git_pull_button"),
          ) {
            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pull")
          }
          OasisButton(
            onClick = onPush,
            enabled = !isBusy,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("git_push_button"),
          ) {
            Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Push", fontWeight = FontWeight.SemiBold)
          }
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisButton(
          onClick = onRequestUnlinkRemote,
          enabled = !isBusy,
          style = OasisButtonStyle.Destructive,
          modifier = Modifier.fillMaxWidth().testTag("git_unlink_remote_button"),
        ) {
          Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Unlink Remote")
        }
      }
    }
  }
}
