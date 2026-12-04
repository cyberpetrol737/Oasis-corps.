package com.example.data.security

import com.example.data.build.AndroidBuildManager
import com.example.data.git.GitHubAuthService
import com.example.data.storage.ProjectRepository
import com.example.data.storage.ProviderRepository
import com.example.domain.model.AIProvider
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.McpPresetId
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.VaultCredentialCategory
import com.example.domain.model.VaultCredentialSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Unified masked inventory service across all encrypted credentials stored in [ProviderCredentialVault]:
 * AI Provider API keys, GitHub OAuth/PAT tokens, Hosting tokens, Build Worker tokens, and Secret Env Vars.
 * Never returns plaintext secret material.
 */
class CredentialInventoryService(
  private val credentialVault: ProviderCredentialVault,
  private val providerRepository: ProviderRepository? = null,
  private val projectRepository: ProjectRepository? = null,
  private val auditLogger: SecurityAuditLogger? = null,
  private val providersFlow: Flow<List<AIProvider>>? = providerRepository?.providers,
) {

  val vaultBackingLabel: String
    get() = credentialVault.vaultBackingLabel

  suspend fun listMaskedInventory(): List<VaultCredentialSummary> {
    val backing = credentialVault.vaultBackingLabel
    val items = mutableListOf<VaultCredentialSummary>()

    val effectiveProvidersFlow = providersFlow ?: providerRepository?.providers
    if (effectiveProvidersFlow != null) {
      val providers = effectiveProvidersFlow.first()
      providers.forEach { provider ->
        provider.configs.forEach { config ->
          if (config.apiKeys.isNotEmpty()) {
            config.apiKeys.forEach { key ->
              if (key.hasSecret && credentialVault.hasApiKey(key.credentialId)) {
                items +=
                  VaultCredentialSummary(
                    credentialId = key.credentialId,
                    category = VaultCredentialCategory.AI_PROVIDER_KEY,
                    ownerId = key.id,
                    label = "${provider.name} · ${key.label}",
                    subtitle = config.label,
                    maskedPreview = key.maskedKey ?: "••••",
                    backingLabel = backing,
                    updatedAtEpochMs = key.updatedAtEpochMs,
                    rotatable = true,
                  )
              }
            }
          } else if (config.hasApiKey && credentialVault.hasApiKey(config.credentialId)) {
            items +=
              VaultCredentialSummary(
                credentialId = config.credentialId,
                category = VaultCredentialCategory.AI_PROVIDER_KEY,
                ownerId = config.id,
                label = "${provider.name} · Primary Key",
                subtitle = config.label,
                maskedPreview = config.maskedApiKey ?: "••••",
                backingLabel = backing,
                updatedAtEpochMs = config.updatedAtEpochMs,
                rotatable = true,
              )
          }
        }
      }
    }

    if (projectRepository != null) {
      val gh = projectRepository.getGitHubAccountSession()
      if (gh != null && credentialVault.hasApiKey(GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID)) {
        val raw = credentialVault.readApiKey(GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID)
        items +=
          VaultCredentialSummary(
            credentialId = GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID,
            category = VaultCredentialCategory.GITHUB_TOKEN,
            ownerId = gh.id,
            label = "GitHub (@${gh.username})",
            subtitle = "${gh.authMethod.name} · ${gh.apiBaseUrl}",
            maskedPreview = ProviderCredentialVault.maskApiKey(raw) ?: "••••",
            backingLabel = backing,
            updatedAtEpochMs = gh.connectedAtEpochMs,
            rotatable = false,
          )
      }

      val runner = projectRepository.getBuildRunnerSettings()
      if (runner != null && credentialVault.hasApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)) {
        val raw = credentialVault.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)
        items +=
          VaultCredentialSummary(
            credentialId = BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY,
            category = VaultCredentialCategory.BUILD_WORKER_TOKEN,
            ownerId = runner.id,
            label = "Android Build Worker Token",
            subtitle = runner.workerUrl.ifBlank { "Custom remote worker" },
            maskedPreview = ProviderCredentialVault.maskApiKey(raw) ?: "••••",
            backingLabel = backing,
            updatedAtEpochMs = runner.updatedAtEpochMs,
            rotatable = true,
          )
      }

      projectRepository.getHostingAccounts().forEach { acct ->
        if (acct.hasToken && credentialVault.hasApiKey(acct.credentialId)) {
          items +=
            VaultCredentialSummary(
              credentialId = acct.credentialId,
              category = VaultCredentialCategory.HOSTING_TOKEN,
              ownerId = acct.id,
              label = "${acct.providerKind.displayName} · ${acct.label}",
              subtitle = acct.accountIdentifier.ifBlank { acct.apiBaseUrl },
              maskedPreview = acct.maskedToken ?: "••••",
              backingLabel = backing,
              updatedAtEpochMs = acct.updatedAtEpochMs,
              rotatable = true,
            )
        }
      }

      val allProjects = projectRepository.projects.first()
      allProjects.forEach { proj ->
        projectRepository.getEnvVariables(proj.id).filter { it.isSecret && !it.credentialId.isNullOrBlank() }
          .forEach { envVar ->
            val cid = envVar.credentialId!!
            if (credentialVault.hasApiKey(cid)) {
              items +=
                VaultCredentialSummary(
                  credentialId = cid,
                  category = VaultCredentialCategory.ENV_SECRET,
                  ownerId = envVar.id,
                  projectId = proj.id,
                  label = "${proj.name} · ${envVar.key}",
                  subtitle = "${envVar.environment.displayName} environment secret",
                  maskedPreview = envVar.maskedValue,
                  backingLabel = backing,
                  updatedAtEpochMs = envVar.updatedAtEpochMs,
                  rotatable = true,
                )
            }
          }
      }

      projectRepository.getMcpServers().forEach { server ->
        if (server.hasCredentials && credentialVault.hasApiKey(server.credentialId)) {
          val raw = credentialVault.readApiKey(server.credentialId)
          items +=
            VaultCredentialSummary(
              credentialId = server.credentialId,
              category = VaultCredentialCategory.MCP_SERVER_TOKEN,
              ownerId = server.id,
              projectId = server.projectScopeId,
              label = "MCP · ${server.name}",
              subtitle = "${server.authMethod.label} · ${server.endpointUrl.ifBlank { server.transportType.label }}",
              maskedPreview = server.maskedCredential ?: ProviderCredentialVault.maskApiKey(raw) ?: "••••",
              backingLabel = backing,
              updatedAtEpochMs = server.updatedAtEpochMs,
              rotatable = true,
            )
        }
      }

      projectRepository.getMcpPresetConnections().forEach { preset ->
        if (preset.hasAccessToken && credentialVault.hasApiKey(preset.presetId.accessTokenCredentialId)) {
          val raw = credentialVault.readApiKey(preset.presetId.accessTokenCredentialId)
          items +=
            VaultCredentialSummary(
              credentialId = preset.presetId.accessTokenCredentialId,
              category = VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN,
              ownerId = "${preset.presetId.storageKey}:access",
              projectId = preset.projectScopeId,
              label = "${preset.presetId.displayName} · OAuth Token",
              subtitle =
                preset.youtubeChannelTitle
                  ?: preset.instagramUsername?.let { "@$it" }
                  ?: preset.accountEmail
                  ?: "${preset.grantedScopes.size} scope(s) granted",
              maskedPreview = preset.maskedAccessToken ?: ProviderCredentialVault.maskApiKey(raw) ?: "••••",
              backingLabel = backing,
              updatedAtEpochMs = preset.updatedAtEpochMs,
              rotatable = false,
            )
        }
        if (preset.hasRefreshToken && credentialVault.hasApiKey(preset.presetId.refreshTokenCredentialId)) {
          val raw = credentialVault.readApiKey(preset.presetId.refreshTokenCredentialId)
          items +=
            VaultCredentialSummary(
              credentialId = preset.presetId.refreshTokenCredentialId,
              category = VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN,
              ownerId = "${preset.presetId.storageKey}:refresh",
              projectId = preset.projectScopeId,
              label = "${preset.presetId.displayName} · Refresh Token",
              subtitle =
                preset.accountEmail
                  ?: preset.youtubeChannelTitle
                  ?: preset.instagramUsername?.let { "@$it" }
                  ?: "OAuth offline refresh",
              maskedPreview = ProviderCredentialVault.maskApiKey(raw) ?: "••••",
              backingLabel = backing,
              updatedAtEpochMs = preset.updatedAtEpochMs,
              rotatable = false,
            )
        }
        if (preset.hasClientSecret && credentialVault.hasApiKey(preset.presetId.clientSecretCredentialId)) {
          val raw = credentialVault.readApiKey(preset.presetId.clientSecretCredentialId)
          items +=
            VaultCredentialSummary(
              credentialId = preset.presetId.clientSecretCredentialId,
              category = VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN,
              ownerId = "${preset.presetId.storageKey}:client_secret",
              projectId = preset.projectScopeId,
              label =
                when (preset.presetId) {
                  McpPresetId.HIGGSFIELD -> "Higgsfield Creative AI · API Key Secret"
                  McpPresetId.INSTAGRAM -> "Instagram · App Secret"
                  else -> "${preset.presetId.displayName} · OAuth Client Secret"
                },
              subtitle =
                when (preset.presetId) {
                  McpPresetId.HIGGSFIELD ->
                    "Developer API Key auth (${preset.higgsfieldApiBaseUrl})"
                  McpPresetId.INSTAGRAM -> "Meta Instagram App Secret (token exchange)"
                  else -> "Optional confidential OAuth client secret"
                },
              maskedPreview = ProviderCredentialVault.maskApiKey(raw) ?: "••••",
              backingLabel = backing,
              updatedAtEpochMs = preset.updatedAtEpochMs,
              rotatable = true,
            )
        }
      }
    }

    return items.sortedByDescending { it.updatedAtEpochMs }
  }

  suspend fun rotateSecret(
    summary: VaultCredentialSummary,
    newSecret: String,
  ): Result<String> {
    val clean = newSecret.trim()
    if (clean.isEmpty()) {
      return Result.failure(IllegalArgumentException("Replacement credential cannot be blank."))
    }
    val maskedRes = credentialVault.saveApiKey(summary.credentialId, clean)
    if (maskedRes.isFailure) return maskedRes
    val masked = maskedRes.getOrNull() ?: "••••"

    // Synchronize masked metadata if applicable
    if (summary.category == VaultCredentialCategory.HOSTING_TOKEN && projectRepository != null) {
      projectRepository.getHostingAccountById(summary.ownerId)?.let { acct ->
        projectRepository.saveHostingAccount(
          acct.copy(maskedToken = masked, hasToken = true, updatedAtEpochMs = System.currentTimeMillis())
        )
      }
    } else if (summary.category == VaultCredentialCategory.ENV_SECRET && projectRepository != null && summary.projectId != null) {
      projectRepository.getEnvVariables(summary.projectId).firstOrNull { it.id == summary.ownerId }?.let { env ->
        projectRepository.saveEnvVariable(
          env.copy(maskedValue = masked, updatedAtEpochMs = System.currentTimeMillis())
        )
      }
    } else if (summary.category == VaultCredentialCategory.MCP_SERVER_TOKEN && projectRepository != null) {
      projectRepository.getMcpServerById(summary.ownerId)?.let { server ->
        projectRepository.saveMcpServer(
          server.copy(
            maskedCredential = masked,
            hasCredentials = true,
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        )
      }
    } else if (summary.category == VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN && projectRepository != null) {
      val presetKey = summary.ownerId.substringBefore(':')
      val presetId = com.example.domain.model.McpPresetId.fromStorageKey(presetKey)
      projectRepository.getMcpPresetConnection(presetId)?.let { conn ->
        projectRepository.saveMcpPresetConnection(
          conn.copy(updatedAtEpochMs = System.currentTimeMillis())
        )
      }
    }

    auditLogger?.logCredentialEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_UPDATED,
      label = summary.label,
      categoryLabel = summary.category.label,
      projectId = summary.projectId,
    )
    return Result.success(masked)
  }

  suspend fun deleteCredential(summary: VaultCredentialSummary) {
    credentialVault.deleteApiKey(summary.credentialId)
    if (projectRepository != null) {
      when (summary.category) {
        VaultCredentialCategory.GITHUB_TOKEN -> projectRepository.clearGitHubAccountSession()
        VaultCredentialCategory.HOSTING_TOKEN -> projectRepository.deleteHostingAccountById(summary.ownerId)
        VaultCredentialCategory.ENV_SECRET -> projectRepository.deleteEnvVariableById(summary.ownerId)
        VaultCredentialCategory.BUILD_WORKER_TOKEN -> {
          projectRepository.getBuildRunnerSettings()?.let { cur ->
            projectRepository.saveBuildRunnerSettings(cur.copy(hasAuthToken = false))
          }
        }
        VaultCredentialCategory.MCP_SERVER_TOKEN -> {
          projectRepository.getMcpServerById(summary.ownerId)?.let { server ->
            projectRepository.saveMcpServer(
              server.copy(
                hasCredentials = false,
                maskedCredential = null,
                updatedAtEpochMs = System.currentTimeMillis(),
              )
            )
          }
        }
        VaultCredentialCategory.OAUTH_INTEGRATION_TOKEN -> {
          val presetKey = summary.ownerId.substringBefore(':')
          val kind = summary.ownerId.substringAfter(':', "")
          val presetId = com.example.domain.model.McpPresetId.fromStorageKey(presetKey)
          projectRepository.getMcpPresetConnection(presetId)?.let { conn ->
            val updated =
              when (kind) {
                "access" ->
                  conn.copy(
                    hasAccessToken = false,
                    maskedAccessToken = null,
                    connectionStatus = com.example.domain.model.PresetConnectionStatus.DISCONNECTED,
                    updatedAtEpochMs = System.currentTimeMillis(),
                  )
                "refresh" ->
                  conn.copy(hasRefreshToken = false, updatedAtEpochMs = System.currentTimeMillis())
                "client_secret" ->
                  conn.copy(
                    hasClientSecret = false,
                    maskedAccessToken = if (conn.isApiKeyPreset) null else conn.maskedAccessToken,
                    connectionStatus =
                      if (conn.isApiKeyPreset) com.example.domain.model.PresetConnectionStatus.NEEDS_CONFIGURATION
                      else conn.connectionStatus,
                    updatedAtEpochMs = System.currentTimeMillis(),
                  )
                else -> conn
              }
            projectRepository.saveMcpPresetConnection(updated)
          }
        }
        VaultCredentialCategory.AI_PROVIDER_KEY -> Unit
      }
    }
    auditLogger?.logCredentialEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_DELETED,
      label = summary.label,
      categoryLabel = summary.category.label,
      projectId = summary.projectId,
    )
  }
}
