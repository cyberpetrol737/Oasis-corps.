package com.example.ui.components.git

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.git.GitUrlValidator
import com.example.data.projects.ProjectValidation
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubAuthMethod
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun GitHubAuthCard(
  authorSettings: GitAuthorSettings,
  githubSession: GitHubAccountSession?,
  activeDevicePrompt: GitHubDeviceCodePrompt?,
  isBusy: Boolean,
  confirmDestructiveActions: Boolean,
  onSaveAuthor: (name: String, email: String, clientId: String) -> Unit,
  onConnectToken: (token: String, apiBaseUrl: String) -> Unit,
  onStartDeviceFlow: (clientId: String) -> Unit,
  onPollDeviceFlow: () -> Unit,
  onDismissDevicePrompt: () -> Unit,
  onDisconnectGitHub: () -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  var authorName by remember(authorSettings.authorName) { mutableStateOf(authorSettings.authorName) }
  var authorEmail by remember(authorSettings.authorEmail) { mutableStateOf(authorSettings.authorEmail) }
  var clientId by remember(authorSettings.githubClientId) { mutableStateOf(authorSettings.githubClientId) }

  var selectedAuthMethod by remember { mutableStateOf(GitHubAuthMethod.PERSONAL_ACCESS_TOKEN) }
  var tokenInput by remember { mutableStateOf("") }
  var showToken by remember { mutableStateOf(false) }
  var apiBaseUrl by remember(githubSession?.apiBaseUrl) {
    mutableStateOf(githubSession?.apiBaseUrl ?: GitHubAccountSession.DEFAULT_GITHUB_API_URL)
  }
  var showDisconnectConfirm by remember { mutableStateOf(false) }

  OasisSurfacePanel(modifier = modifier.fillMaxWidth().testTag("git_github_identity_card")) {
    Text(
      text = "Git Author & GitHub Account",
      style = MaterialTheme.typography.titleMedium,
      color = colors.textPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = "Local Git works offline without GitHub. Connect GitHub only if you want to clone private repos or push/pull.",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )

    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = authorName,
      onValueChange = { authorName = it },
      label = "Git Commit Author Name",
      placeholder = "Oasis Developer",
      inputTestTag = "git_author_name_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = authorEmail,
      onValueChange = { authorEmail = it },
      label = "Git Commit Author Email",
      placeholder = "developer@example.com",
      inputTestTag = "git_author_email_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = clientId,
      onValueChange = { clientId = it },
      label = "GitHub OAuth App Client ID (Optional, for Browser Device Flow)",
      placeholder = "Ov23li...",
      inputTestTag = "github_client_id_input",
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = { onSaveAuthor(authorName, authorEmail, clientId) },
      enabled = !isBusy && authorName.isNotBlank() && authorEmail.isNotBlank(),
      style = OasisButtonStyle.Secondary,
      modifier = Modifier.fillMaxWidth().testTag("git_save_author_button"),
    ) {
      Text("Save Git Author Identity", fontWeight = FontWeight.SemiBold)
    }

    Spacer(Modifier.height(OasisSpacing.md))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.md))

    if (githubSession != null) {
      val okShape = RoundedCornerShape(OasisRadii.sm)
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(okShape)
            .background(colors.statusSuccessSurface, okShape)
            .border(1.dp, colors.statusSuccess, okShape)
            .padding(OasisSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = colors.statusSuccess)
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Connected as @${githubSession.username}",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            modifier = Modifier.testTag("github_connected_username"),
          )
          Text(
            text = "${githubSession.authMethod.label} · Token encrypted in credential vault",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
          if (githubSession.scopes.isNotBlank()) {
            Text(
              text = "Scopes: ${githubSession.scopes}",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }
        }
      }
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisButton(
        onClick = {
          if (confirmDestructiveActions) {
            showDisconnectConfirm = true
          } else {
            onDisconnectGitHub()
          }
        },
        enabled = !isBusy,
        style = OasisButtonStyle.Destructive,
        modifier = Modifier.fillMaxWidth().testTag("github_disconnect_button"),
      ) {
        Text("Disconnect GitHub Account", fontWeight = FontWeight.SemiBold)
      }
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisPillChip(
          label = "Access Token",
          selected = selectedAuthMethod == GitHubAuthMethod.PERSONAL_ACCESS_TOKEN,
          leadingIcon = Icons.Outlined.Key,
          onClick = { selectedAuthMethod = GitHubAuthMethod.PERSONAL_ACCESS_TOKEN },
          modifier = Modifier.weight(1f).testTag("github_method_pat_chip"),
        )
        OasisPillChip(
          label = "OAuth Browser",
          selected = selectedAuthMethod == GitHubAuthMethod.DEVICE_FLOW,
          leadingIcon = Icons.Outlined.Link,
          onClick = { selectedAuthMethod = GitHubAuthMethod.DEVICE_FLOW },
          modifier = Modifier.weight(1f).testTag("github_method_oauth_chip"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.sm))

      if (selectedAuthMethod == GitHubAuthMethod.PERSONAL_ACCESS_TOKEN) {
        OasisTextField(
          value = tokenInput,
          onValueChange = { tokenInput = it },
          label = "Scoped Personal Access Token",
          placeholder = "ghp_... or github_pat_...",
          visualTransformation =
            if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
          supportingText = "Stored encrypted via Android Keystore / EncryptedSharedPreferences; never written to .git/config.",
          inputTestTag = "github_pat_input",
          trailingContent = {
            IconButton(
              onClick = { showToken = !showToken },
              modifier = Modifier.size(40.dp),
            ) {
              Icon(
                imageVector = if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = if (showToken) "Hide token" else "Show token",
                tint = colors.textSecondary,
              )
            }
          },
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = apiBaseUrl,
          onValueChange = { apiBaseUrl = it },
          label = "GitHub API Base URL",
          placeholder = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
          inputTestTag = "github_api_base_input",
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisButton(
          onClick = {
            val submitted = tokenInput
            tokenInput = ""
            onConnectToken(submitted, apiBaseUrl)
          },
          enabled = !isBusy && tokenInput.isNotBlank(),
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("github_connect_pat_button"),
        ) {
          Text("Verify & Connect GitHub", fontWeight = FontWeight.SemiBold)
        }
      } else {
        if (activeDevicePrompt == null) {
          Text(
            text = "Device Flow opens GitHub in your browser so you never enter a GitHub password inside Oasis Corp.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisButton(
            onClick = {
              onSaveAuthor(authorName, authorEmail, clientId)
              onStartDeviceFlow(clientId)
            },
            enabled = !isBusy && clientId.isNotBlank(),
            style = OasisButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().testTag("github_start_device_flow_button"),
          ) {
            Text(
              text =
                if (clientId.isBlank()) "Enter OAuth Client ID Above First"
                else "Start GitHub Browser Sign-In",
              fontWeight = FontWeight.SemiBold,
            )
          }
        } else {
          val promptShape = RoundedCornerShape(OasisRadii.md)
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(promptShape)
                .background(colors.codeSurface, promptShape)
                .border(1.dp, colors.borderStrong, promptShape)
                .padding(OasisSpacing.sm)
                .testTag("github_device_code_panel"),
            verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            Text(
              text = "Step 1: Copy your one-time verification code",
              style = MaterialTheme.typography.labelMedium,
              color = colors.textSecondary,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = activeDevicePrompt.userCode,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.testTag("github_device_user_code"),
              )
              OasisButton(
                onClick = {
                  clipboard.setText(AnnotatedString(activeDevicePrompt.userCode))
                  onShowToast("Copied code ${activeDevicePrompt.userCode}", OasisToastTone.INFO)
                },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.testTag("github_copy_device_code_button"),
              ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy")
              }
            }
            Text(
              text = "Step 2: Approve access at ${activeDevicePrompt.verificationUri}",
              style = MaterialTheme.typography.labelMedium,
              color = colors.textSecondary,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            ) {
              OasisButton(
                onClick = {
                  runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(activeDevicePrompt.verificationUri))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                  }.onFailure {
                    onShowToast("Open ${activeDevicePrompt.verificationUri} in your browser.", OasisToastTone.INFO)
                  }
                },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.weight(1f).testTag("github_open_browser_button"),
              ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Open Browser")
              }
              OasisButton(
                onClick = onPollDeviceFlow,
                enabled = !isBusy,
                style = OasisButtonStyle.Primary,
                modifier = Modifier.weight(1f).testTag("github_poll_device_flow_button"),
              ) {
                Text("Complete Sign-In", fontWeight = FontWeight.SemiBold)
              }
            }
            OasisButton(
              onClick = onDismissDevicePrompt,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Cancel Request")
            }
          }
        }
      }
    }
  }

  if (showDisconnectConfirm) {
    OasisConfirmationDialog(
      title = "Disconnect GitHub?",
      message = "Clears your stored GitHub token and session metadata. Local Git repositories remain intact offline.",
      confirmLabel = "Disconnect",
      destructive = true,
      onConfirm = {
        showDisconnectConfirm = false
        onDisconnectGitHub()
      },
      onDismiss = { showDisconnectConfirm = false },
    )
  }
}

@Composable
fun GitHubConnectionDialog(
  authorSettings: GitAuthorSettings,
  githubSession: GitHubAccountSession?,
  activeDevicePrompt: GitHubDeviceCodePrompt?,
  isBusy: Boolean,
  confirmDestructiveActions: Boolean,
  onSaveAuthor: (name: String, email: String, clientId: String) -> Unit,
  onConnectToken: (token: String, apiBaseUrl: String) -> Unit,
  onStartDeviceFlow: (clientId: String) -> Unit,
  onPollDeviceFlow: () -> Unit,
  onDismissDevicePrompt: () -> Unit,
  onDisconnectGitHub: () -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  onDismiss: () -> Unit,
) {
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "GitHub Connection",
    modifier = Modifier.testTag("github_connection_dialog"),
  ) {
    GitHubAuthCard(
      authorSettings = authorSettings,
      githubSession = githubSession,
      activeDevicePrompt = activeDevicePrompt,
      isBusy = isBusy,
      confirmDestructiveActions = confirmDestructiveActions,
      onSaveAuthor = onSaveAuthor,
      onConnectToken = onConnectToken,
      onStartDeviceFlow = onStartDeviceFlow,
      onPollDeviceFlow = onPollDeviceFlow,
      onDismissDevicePrompt = onDismissDevicePrompt,
      onDisconnectGitHub = onDisconnectGitHub,
      onShowToast = onShowToast,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = onDismiss,
      style = OasisButtonStyle.Secondary,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Close")
    }
  }
}

@Composable
fun LinkRemoteRepositoryDialog(
  initialUrl: String,
  initialBranch: String,
  githubSession: GitHubAccountSession?,
  githubRepositories: List<GitHubRepositorySummary>,
  isBusy: Boolean,
  onRefreshGitHubRepos: () -> Unit,
  onConfirmLink: (remoteUrl: String, defaultBranch: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var url by remember(initialUrl) { mutableStateOf(initialUrl) }
  var defaultBranch by remember(initialBranch) { mutableStateOf(initialBranch.ifBlank { "main" }) }
  val urlValidation = remember(url) {
    if (url.isBlank()) null else GitUrlValidator.validateRemoteUrl(url)
  }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Link Git Remote (origin)",
    modifier = Modifier.testTag("link_remote_dialog"),
  ) {
    OasisTextField(
      value = url,
      onValueChange = { url = it },
      label = "HTTPS Repository URL",
      placeholder = "https://github.com/owner/repo.git",
      isError = urlValidation?.isFailure == true,
      supportingText =
        urlValidation?.exceptionOrNull()?.message
          ?: "Authentication uses your secure credential vault at sync time; never embed tokens in the URL.",
      inputTestTag = "link_remote_url_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = defaultBranch,
      onValueChange = { defaultBranch = it },
      label = "Default Tracking Branch",
      placeholder = "main",
      inputTestTag = "link_remote_branch_input",
    )

    if (githubSession != null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Your GitHub Repositories",
          style = MaterialTheme.typography.labelLarge,
          color = colors.textPrimary,
        )
        OasisButton(
          onClick = onRefreshGitHubRepos,
          enabled = !isBusy,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("link_remote_refresh_repos_button"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Load")
        }
      }
      if (githubRepositories.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        val listShape = RoundedCornerShape(OasisRadii.sm)
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(max = 160.dp)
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
                    url = repo.cloneUrl
                    defaultBranch = repo.defaultBranch
                  }
                  .padding(horizontal = OasisSpacing.sm, vertical = OasisSpacing.xs),
              horizontalArrangement = Arrangement.SpaceBetween,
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
        onClick = { onConfirmLink(url.trim(), defaultBranch.trim().ifBlank { "main" }) },
        enabled = !isBusy && urlValidation?.isSuccess == true,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("link_remote_confirm_button"),
      ) {
        Text("Link Remote", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
fun CreateGitHubRepoDialog(
  suggestedName: String,
  suggestedDescription: String,
  isBusy: Boolean,
  onConfirmCreate: (name: String, description: String, isPrivate: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  var repoName by remember(suggestedName) {
    mutableStateOf(ProjectValidation.sanitizePackageSegment(suggestedName))
  }
  var description by remember(suggestedDescription) { mutableStateOf(suggestedDescription) }
  var isPrivate by remember { mutableStateOf(true) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Create GitHub Repository",
    modifier = Modifier.testTag("create_github_repo_dialog"),
  ) {
    OasisTextField(
      value = repoName,
      onValueChange = { repoName = it },
      label = "Repository Name",
      placeholder = "my-oasis-project",
      inputTestTag = "create_github_repo_name_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = description,
      onValueChange = { description = it },
      label = "Description (Optional)",
      placeholder = "Built with Oasis Corp",
      inputTestTag = "create_github_repo_desc_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisSwitchRow(
      title = "Private repository",
      description = "Restrict access on GitHub to your account and explicit collaborators.",
      checked = isPrivate,
      onCheckedChange = { isPrivate = it },
      modifier = Modifier.testTag("create_github_repo_private_switch"),
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = { onConfirmCreate(repoName.trim(), description.trim(), isPrivate) },
        enabled = !isBusy && repoName.isNotBlank(),
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("create_github_repo_confirm_button"),
      ) {
        Text("Create & Link", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
