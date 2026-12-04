package com.example.domain.model

enum class PublishingMethod(
  val label: String,
  val shortLabel: String,
) {
  WEB_HOSTING("Web Hosting Deployment", "Web Deploy"),
  PWA_HOSTING("Progressive Web App (PWA)", "PWA Publish"),
  ANDROID_APK_RELEASE("Android APK Release", "APK Release"),
  SOURCE_ARCHIVE_ZIP("Source Archive (ZIP)", "Source ZIP"),
}

enum class PublishingProviderKind(
  val displayName: String,
  val defaultApiBaseUrl: String,
  val authRequirementSummary: String,
  val targetFieldLabel: String,
  val targetPlaceholder: String,
  val supportsServerBuildCommand: Boolean,
) {
  NETLIFY(
    displayName = "Netlify",
    defaultApiBaseUrl = "https://api.netlify.com/api/v1",
    authRequirementSummary =
      "Requires a Netlify Personal Access Token (saved encrypted in Oasis Vault) and an existing Site ID or site slug.",
    targetFieldLabel = "Netlify Site ID",
    targetPlaceholder = "e.g. a1b2c3d4-... or my-site.netlify.app",
    supportsServerBuildCommand = false,
  ),
  VERCEL(
    displayName = "Vercel",
    defaultApiBaseUrl = "https://api.vercel.com",
    authRequirementSummary =
      "Requires a Vercel Access Token (saved encrypted in Oasis Vault) and a Vercel project name.",
    targetFieldLabel = "Vercel Project Name",
    targetPlaceholder = "e.g. my-oasis-web-app",
    supportsServerBuildCommand = true,
  ),
  GITHUB_PAGES(
    displayName = "GitHub Pages",
    defaultApiBaseUrl = "https://api.github.com",
    authRequirementSummary =
      "Uses your connected GitHub session or a GitHub Personal Access Token (repo + pages write scope) and owner/repo.",
    targetFieldLabel = "Repository (owner/repo)",
    targetPlaceholder = "e.g. octocat/my-site",
    supportsServerBuildCommand = false,
  ),
  CUSTOM_WEBHOOK_WORKER(
    displayName = "Custom Deploy Worker",
    defaultApiBaseUrl = "",
    authRequirementSummary =
      "Connects to an HTTPS or loopback (127.0.0.1 / localhost) deployment worker implementing POST /v1/deploys.",
    targetFieldLabel = "Worker Base URL / Target",
    targetPlaceholder = "https://deploy.example.com or http://127.0.0.1:8080",
    supportsServerBuildCommand = true,
  );

  companion object {
    fun fromStorageKey(raw: String?): PublishingProviderKind? =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
  }
}

enum class DeploymentEnvironment(
  val storageKey: String,
  val displayName: String,
) {
  DEVELOPMENT("development", "Development"),
  STAGING("staging", "Staging"),
  PRODUCTION("production", "Production");

  companion object {
    fun fromStorageKey(raw: String?): DeploymentEnvironment =
      entries.firstOrNull {
        it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
      } ?: PRODUCTION
  }
}

enum class DeploymentStage(
  val label: String,
  val isTerminal: Boolean,
) {
  PENDING("Pending", false),
  PREPARING("Preparing", false),
  BUILDING("Building", false),
  UPLOADING("Uploading", false),
  PUBLISHING("Publishing", false),
  SUCCESSFUL("Successful", true),
  FAILED("Failed", true),
  CANCELLED("Cancelled", true);

  companion object {
    fun fromStorageKey(raw: String?): DeploymentStage =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FAILED
  }
}

enum class ReleaseType(val label: String) {
  ANDROID_DEBUG_APK("Android Debug APK"),
  ANDROID_RELEASE_APK("Android Release APK"),
  WEB_DEPLOYMENT("Web Deployment"),
  PWA_DEPLOYMENT("PWA Release"),
  SOURCE_ZIP_ARCHIVE("Source ZIP Archive");

  companion object {
    fun fromStorageKey(raw: String?): ReleaseType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SOURCE_ZIP_ARCHIVE
  }
}

enum class ReleaseStatus(val label: String) {
  IN_PROGRESS("In Progress"),
  PUBLISHED("Published"),
  FAILED("Failed"),
  CANCELLED("Cancelled");

  companion object {
    fun fromStorageKey(raw: String?): ReleaseStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FAILED
  }
}

data class HostingAccount(
  val id: String,
  val providerKind: PublishingProviderKind,
  val label: String,
  val accountIdentifier: String = "",
  val apiBaseUrl: String,
  val credentialId: String,
  val hasToken: Boolean = false,
  val maskedToken: String? = null,
  val scopes: String = "",
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

data class ProjectPublishingConfig(
  val projectId: String,
  val preferredMethod: PublishingMethod = PublishingMethod.SOURCE_ARCHIVE_ZIP,
  val selectedEnvironment: DeploymentEnvironment = DeploymentEnvironment.PRODUCTION,
  val selectedProviderKind: PublishingProviderKind? = null,
  val selectedHostingAccountId: String? = null,
  val targetSiteOrRepo: String = "",
  val branchOrChannel: String = "gh-pages",
  val outputDirectory: String = ".",
  val buildCommand: String = "",
  val pwaEnabled: Boolean = false,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Per-environment configuration variable.
 * When [isSecret] is true, [plainValue] is ALWAYS null in persistence/UI;
 * the raw secret stays isolated inside ProviderCredentialVault under [credentialId].
 */
data class ProjectEnvVariable(
  val id: String,
  val projectId: String,
  val environment: DeploymentEnvironment,
  val key: String,
  val isSecret: Boolean,
  val credentialId: String? = null,
  val plainValue: String? = null,
  val maskedValue: String = "",
  val updatedAtEpochMs: Long,
)

data class PwaCheckItem(
  val id: String,
  val label: String,
  val passed: Boolean,
  val requiredForInstall: Boolean = true,
  val detail: String,
  val filePath: String? = null,
)

data class PwaReadinessReport(
  val isApplicable: Boolean,
  val isInstallableReady: Boolean,
  val isPublishable: Boolean,
  val manifestPath: String? = null,
  val serviceWorkerPath: String? = null,
  val iconPathsFound: List<String> = emptyList(),
  val httpsReady: Boolean = false,
  val offlineReady: Boolean = false,
  val checks: List<PwaCheckItem> = emptyList(),
  val missingItems: List<String> = emptyList(),
  val summary: String,
)

enum class SafetyCheckSeverity(val label: String) {
  BLOCKER("Blocker"),
  WARNING("Warning"),
  PASS("Ready"),
}

data class DeploymentSafetyCheckItem(
  val id: String,
  val label: String,
  val severity: SafetyCheckSeverity,
  val detail: String,
  val filePath: String? = null,
)

data class DeploymentSafetyReport(
  val method: PublishingMethod,
  val environment: DeploymentEnvironment,
  val hasBlockers: Boolean,
  val warningCount: Int,
  val checks: List<DeploymentSafetyCheckItem>,
  val exposedSecretCount: Int = 0,
  val requiresExplicitAuthorization: Boolean = true,
  val summary: String,
) {
  val canAuthorize: Boolean get() = !hasBlockers
}

data class DeploymentRecord(
  val id: String,
  val projectId: String,
  val releaseId: String? = null,
  val providerKind: PublishingProviderKind,
  val hostingAccountId: String? = null,
  val environment: DeploymentEnvironment,
  val method: PublishingMethod,
  val stage: DeploymentStage,
  val progressPercent: Int? = null,
  val targetIdentifier: String,
  val outputDirectory: String,
  val publishedUrl: String? = null,
  val providerDeploymentId: String? = null,
  val logs: List<String> = emptyList(),
  val errorMessage: String? = null,
  val gitCommitShortHash: String? = null,
  val gitBranch: String? = null,
  val startedAtEpochMs: Long,
  val finishedAtEpochMs: Long? = null,
)

data class ActiveDeploymentStatus(
  val projectId: String = "",
  val deploymentId: String? = null,
  val providerKind: PublishingProviderKind? = null,
  val stage: DeploymentStage = DeploymentStage.PENDING,
  val isActive: Boolean = false,
  val progressPercent: Int? = null,
  val statusMessage: String = "",
  val logs: List<String> = emptyList(),
  val publishedUrl: String? = null,
  val errorMessage: String? = null,
  val canCancel: Boolean = false,
)

data class ReleaseRecord(
  val id: String,
  val projectId: String,
  val releaseName: String,
  val versionLabel: String,
  val releaseType: ReleaseType,
  val status: ReleaseStatus,
  val environment: DeploymentEnvironment? = null,
  val gitCommitHash: String? = null,
  val gitCommitShortHash: String? = null,
  val gitBranch: String? = null,
  val publishedUrl: String? = null,
  val deploymentId: String? = null,
  val buildRecordId: String? = null,
  val artifactFileName: String? = null,
  val artifactPath: String? = null,
  val artifactSizeBytes: Long? = null,
  val artifactSha256: String? = null,
  val signatureKind: ApkSignatureKind? = null,
  val releaseNotes: String = "",
  val logsSummary: String = "",
  val createdAtEpochMs: Long,
  val completedAtEpochMs: Long? = null,
)

/**
 * Architectural seam for future Create Teams & MCP Mothership callers.
 * Any external/delegated caller MUST pass a [PublishingAuthorizationGrant] issued from
 * explicit user confirmation — publishing never executes silently.
 */
data class PublishingCallerContext(
  val callerType: String, // "user_workspace" | "future_team_role" | "future_mcp_connector"
  val callerId: String,
  val userExplicitlyAuthorized: Boolean,
)

data class ProjectPublishingSupport(
  val supportedMethods: List<PublishingMethod>,
  val recommendedMethod: PublishingMethod,
  val supportsWebDeployment: Boolean,
  val supportsPwa: Boolean,
  val supportsAndroidApk: Boolean,
  val supportsZipArchive: Boolean,
  val explanation: String,
)
