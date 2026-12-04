package com.example.ui.components.git

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Refresh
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
import com.example.data.git.GitUrlValidator
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubRepositorySummary
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun CloneRepositoryDialog(
  githubSession: GitHubAccountSession?,
  githubRepositories: List<GitHubRepositorySummary>,
  isLoadingRepos: Boolean,
  isBusy: Boolean,
  onRefreshGitHubRepos: () -> Unit,
  onConfirmClone: (remoteUrl: String, projectName: String, description: String, branch: String?) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var remoteUrl by remember { mutableStateOf("") }
  var projectName by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var branch by remember { mutableStateOf("") }

  val urlValidation = remember(remoteUrl) {
    if (remoteUrl.isBlank()) null else GitUrlValidator.validateRemoteUrl(remoteUrl)
  }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Clone Git Repository",
    modifier = Modifier.testTag("clone_repository_dialog"),
  ) {
    OasisTextField(
      value = remoteUrl,
      onValueChange = { remoteUrl = it },
      label = "HTTPS Repository URL",
      placeholder = "https://github.com/owner/project.git",
      isError = urlValidation?.isFailure == true,
      supportingText =
        urlValidation?.exceptionOrNull()?.message
          ?: "Clones directly into an isolated Oasis project workspace.",
      inputTestTag = "clone_repo_url_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = projectName,
      onValueChange = { projectName = it },
      label = "Project Name (Optional)",
      placeholder = "Auto-detected from repository",
      inputTestTag = "clone_repo_name_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = branch,
      onValueChange = { branch = it },
      label = "Branch (Optional)",
      placeholder = "Default remote branch",
      inputTestTag = "clone_repo_branch_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = description,
      onValueChange = { description = it },
      label = "Description (Optional)",
      placeholder = "Imported via Git clone",
      inputTestTag = "clone_repo_desc_input",
    )

    if (githubSession != null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "GitHub (${githubSession.username})",
          style = MaterialTheme.typography.labelLarge,
          color = colors.textPrimary,
        )
        OasisButton(
          onClick = onRefreshGitHubRepos,
          enabled = !isLoadingRepos && !isBusy,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("clone_refresh_github_repos"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(if (isLoadingRepos) "Loading…" else "Browse Repos")
        }
      }

      if (githubRepositories.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        val listShape = RoundedCornerShape(OasisRadii.sm)
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(max = 150.dp)
              .clip(listShape)
              .border(1.dp, colors.borderSubtle, listShape)
              .verticalScroll(rememberScrollState()),
        ) {
          githubRepositories.forEach { repo ->
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .defaultMinSize(minHeight = 48.dp)
                  .clickable(role = Role.Button) {
                    remoteUrl = repo.cloneUrl
                    if (projectName.isBlank()) projectName = repo.name
                    if (description.isBlank()) description = repo.description
                    if (branch.isBlank()) branch = repo.defaultBranch
                  }
                  .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = repo.fullName,
                  style = OasisCodeTypography.codeSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = colors.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "${if (repo.isPrivate) "Private" else "Public"} · ${repo.defaultBranch}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textMuted,
                )
              }
            }
            HorizontalDivider(color = colors.divider)
          }
        }
      }
    } else {
      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = "Public HTTPS repositories work immediately. Connect GitHub in Settings to browse or clone private repositories.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    }

    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = {
          onConfirmClone(
            remoteUrl.trim(),
            projectName.trim(),
            description.trim(),
            branch.trim().ifBlank { null },
          )
        },
        enabled = !isBusy && urlValidation?.isSuccess == true,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("clone_repo_confirm_button"),
      ) {
        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(if (isBusy) "Cloning…" else "Clone Project", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
