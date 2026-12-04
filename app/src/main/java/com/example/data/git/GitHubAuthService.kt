package com.example.data.git

import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubAuthMethod
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SecurityAuditEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Manages optional GitHub authentication & local Git author identity.
 * - GitHub tokens are stored ONLY inside ProviderCredentialVault (Android Keystore AES-256-GCM).
 * - Room stores only non-secret session display metadata (username, scopes, API base URL).
 * - Never mandatory for local Git operations.
 */
class GitHubAuthService(
  private val projectRepository: ProjectRepository,
  private val credentialVault: ProviderCredentialVault,
  private val apiClient: GitHubApiClient = GitHubApiClient(),
  private val auditLogger: SecurityAuditLogger? = null,
) {

  fun observeAuthorSettings(): Flow<GitAuthorSettings> =
    projectRepository.observeGitAuthorSettings().map { it ?: GitAuthorSettings() }

  suspend fun getAuthorSettings(): GitAuthorSettings =
    withContext(Dispatchers.IO) {
      projectRepository.getGitAuthorSettings() ?: GitAuthorSettings()
    }

  suspend fun saveAuthorSettings(
    authorName: String,
    authorEmail: String,
    githubClientId: String,
  ): ProjectOperationResult<GitAuthorSettings> =
    withContext(Dispatchers.IO) {
      val cleanName = authorName.trim()
      val cleanEmail = authorEmail.trim()
      if (cleanName.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Git author name cannot be empty.")
      }
      if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
        return@withContext ProjectOperationResult.Error("Enter a valid Git author email address.")
      }
      val updated =
        GitAuthorSettings(
          id = "default",
          authorName = cleanName.take(80),
          authorEmail = cleanEmail.take(120),
          githubClientId = githubClientId.trim().take(120),
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      projectRepository.saveGitAuthorSettings(updated)
      ProjectOperationResult.Success(updated)
    }

  fun observeSession(): Flow<GitHubAccountSession?> =
    projectRepository.observeGitHubAccountSession()

  suspend fun getSession(): GitHubAccountSession? =
    withContext(Dispatchers.IO) {
      projectRepository.getGitHubAccountSession()
    }

  suspend fun hasStoredAccessToken(): Boolean =
    withContext(Dispatchers.IO) {
      !credentialVault.readApiKey(GITHUB_TOKEN_CREDENTIAL_ID).isNullOrBlank()
    }

  suspend fun readAccessTokenOrNull(): String? =
    withContext(Dispatchers.IO) {
      credentialVault.readApiKey(GITHUB_TOKEN_CREDENTIAL_ID)?.trim()?.takeIf { it.isNotEmpty() }
    }

  suspend fun connectWithPersonalAccessToken(
    rawToken: String,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
  ): ProjectOperationResult<GitHubAccountSession> =
    withContext(Dispatchers.IO) {
      val cleanToken = rawToken.trim()
      if (cleanToken.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Enter a scoped GitHub Personal Access Token.")
      }
      when (
        val userRes =
          apiClient.fetchCurrentUser(
            apiBaseUrl = apiBaseUrl,
            token = cleanToken,
            authMethod = GitHubAuthMethod.PERSONAL_ACCESS_TOKEN,
          )
      ) {
        is ProjectOperationResult.Error -> ProjectOperationResult.Error(userRes.message)
        is ProjectOperationResult.Success -> {
          saveVerifiedSession(userRes.data.session, cleanToken)
          ProjectOperationResult.Success(userRes.data.session)
        }
      }
    }

  suspend fun startDeviceCodeFlow(
    clientId: String,
    authBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_WEB_URL,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
  ): ProjectOperationResult<GitHubDeviceCodePrompt> =
    withContext(Dispatchers.IO) {
      val currentSettings = getAuthorSettings()
      val effectiveClientId = clientId.trim().ifBlank { currentSettings.githubClientId.trim() }
      val res =
        apiClient.requestDeviceCode(
          authBaseUrl = authBaseUrl,
          apiBaseUrl = apiBaseUrl,
          clientId = effectiveClientId,
        )
      if (res is ProjectOperationResult.Success && effectiveClientId != currentSettings.githubClientId) {
        projectRepository.saveGitAuthorSettings(
          currentSettings.copy(
            githubClientId = effectiveClientId,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        )
      }
      res
    }

  suspend fun pollDeviceCodeAuthorization(
    prompt: GitHubDeviceCodePrompt,
  ): ProjectOperationResult<GitHubAccountSession?> =
    withContext(Dispatchers.IO) {
      when (val poll = apiClient.pollDeviceAccessToken(prompt)) {
        is DeviceFlowPollOutcome.Pending -> ProjectOperationResult.Success(null)
        is DeviceFlowPollOutcome.SlowDown -> ProjectOperationResult.Success(null)
        is DeviceFlowPollOutcome.Failed -> ProjectOperationResult.Error(poll.message)
        is DeviceFlowPollOutcome.Authorized -> {
          when (
            val userRes =
              apiClient.fetchCurrentUser(
                apiBaseUrl = prompt.apiBaseUrl,
                token = poll.accessToken,
                authMethod = GitHubAuthMethod.DEVICE_FLOW,
                fallbackScopes = poll.scopes,
              )
          ) {
            is ProjectOperationResult.Error -> ProjectOperationResult.Error(userRes.message)
            is ProjectOperationResult.Success -> {
              saveVerifiedSession(userRes.data.session, poll.accessToken)
              ProjectOperationResult.Success(userRes.data.session)
            }
          }
        }
      }
    }

  suspend fun disconnectGitHub(): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val prev = projectRepository.getGitHubAccountSession()
      credentialVault.deleteApiKey(GITHUB_TOKEN_CREDENTIAL_ID)
      projectRepository.clearGitHubAccountSession()
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_DISCONNECTED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        integrationId = "github",
        summary = "Disconnected GitHub account${prev?.username?.let { " (@$it)" } ?: ""} and deleted token",
      )
      ProjectOperationResult.Success(Unit)
    }

  suspend fun listConnectedRepositories(): ProjectOperationResult<List<GitHubRepositorySummary>> =
    withContext(Dispatchers.IO) {
      val session =
        projectRepository.getGitHubAccountSession()
          ?: return@withContext ProjectOperationResult.Error("Connect your GitHub account first.")
      val token =
        readAccessTokenOrNull()
          ?: return@withContext ProjectOperationResult.Error("GitHub access token is missing; please reconnect.")
      apiClient.listUserRepositories(session.apiBaseUrl, token)
    }

  suspend fun createGitHubRepository(
    name: String,
    description: String,
    isPrivate: Boolean,
  ): ProjectOperationResult<GitHubRepositorySummary> =
    withContext(Dispatchers.IO) {
      val session =
        projectRepository.getGitHubAccountSession()
          ?: return@withContext ProjectOperationResult.Error("Connect your GitHub account first.")
      val token =
        readAccessTokenOrNull()
          ?: return@withContext ProjectOperationResult.Error("GitHub access token is missing; please reconnect.")
      apiClient.createRepository(
        apiBaseUrl = session.apiBaseUrl,
        token = token,
        name = name,
        description = description,
        isPrivate = isPrivate,
      )
    }

  private suspend fun saveVerifiedSession(
    session: GitHubAccountSession,
    token: String,
  ) {
    credentialVault.saveApiKey(GITHUB_TOKEN_CREDENTIAL_ID, token)
    projectRepository.saveGitHubAccountSession(session)
    auditLogger?.logEvent(
      eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      integrationId = "github",
      summary = "Connected GitHub account (@${session.username}) via ${session.authMethod.name}",
      details = "Token masked=${ProviderCredentialVault.maskApiKey(token) ?: "set"}; scopes=${session.scopes}",
      knownSecrets = listOf(token),
    )

    // Helpful default: adopt GitHub display name into local Git author if still using placeholder defaults
    val curAuthor = getAuthorSettings()
    if (curAuthor.authorName == "Oasis Developer" && curAuthor.authorEmail == "developer@oasis.local") {
      projectRepository.saveGitAuthorSettings(
        curAuthor.copy(
          authorName = session.displayName.ifBlank { session.username },
          authorEmail = "${session.username}@users.noreply.github.com",
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
    }
  }

  companion object {
    const val GITHUB_TOKEN_CREDENTIAL_ID = "oasis_github_access_token"
  }
}
