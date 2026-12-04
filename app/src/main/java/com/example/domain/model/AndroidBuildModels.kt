package com.example.domain.model

enum class BuildStage(
  val label: String,
  val isTerminal: Boolean,
) {
  IDLE("Ready", true),
  PREPARING("Preparing", false),
  RESOLVING_DEPENDENCIES("Resolving dependencies", false),
  COMPILING("Compiling", false),
  PACKAGING("Packaging", false),
  SUCCEEDED("Build successful", true),
  FAILED("Build failed", true),
  CANCELLED("Cancelled", true);

  companion object {
    fun fromStorageKey(raw: String?): BuildStage =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: IDLE
  }
}

enum class AndroidBuildVariant(
  val storageKey: String,
  val displayName: String,
  val requiresReleaseSigning: Boolean,
) {
  DEBUG("debug", "Debug APK", false),
  RELEASE("release", "Release APK", true);

  companion object {
    fun fromStorageKey(raw: String?): AndroidBuildVariant =
      entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
        ?: DEBUG
  }
}

enum class ApkSignatureKind(val label: String) {
  DEBUG_SIGNED("Debug-signed APK"),
  RELEASE_SIGNED("Release-signed APK"),
  UNSIGNED("Unsigned APK");

  companion object {
    fun fromStorageKey(raw: String?): ApkSignatureKind =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEBUG_SIGNED
  }
}

enum class BuildCompatibilityLevel(val badgeLabel: String) {
  ELIGIBLE("Eligible for APK Build"),
  MISSING_CONFIG("Missing Android Config"),
  INCOMPATIBLE("Unsupported for APK"),
}

enum class BuildRunnerMode(val label: String) {
  REMOTE_WORKER("Remote Android Build Worker"),
  LOCAL_HOST_TOOLCHAIN("Host Android SDK / Gradle"),
  UNAVAILABLE("No Build Runner Available"),
}

data class BuildRunnerSettings(
  val id: String = DEFAULT_ID,
  val workerUrl: String = "",
  val hasAuthToken: Boolean = false,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
  companion object {
    const val DEFAULT_ID = "default"
    const val WORKER_TOKEN_CREDENTIAL_KEY = "oasis_android_build_worker_token"
  }
}

data class AndroidEnvironmentReport(
  val activeMode: BuildRunnerMode,
  val isOnDeviceGradleAvailable: Boolean,
  val remoteWorkerUrl: String,
  val hasWorkerAuthToken: Boolean,
  val workerReachable: Boolean = false,
  val workerVersion: String? = null,
  val supportedBuilders: List<String> = emptyList(),
  val missingTools: List<String> = emptyList(),
  val summary: String,
)

data class BuildCheckItem(
  val label: String,
  val passed: Boolean,
  val detail: String,
  val filePath: String? = null,
)

data class DeclaredAndroidDependency(
  val notation: String,
  val configuration: String,
)

data class BuildCompatibilityReport(
  val projectId: String,
  val level: BuildCompatibilityLevel,
  val isProjectEligible: Boolean,
  val canStartBuildNow: Boolean,
  val adapterId: String,
  val adapterName: String,
  val requiredTools: List<String>,
  val checks: List<BuildCheckItem>,
  val declaredDependencies: List<DeclaredAndroidDependency>,
  val missingItems: List<String>,
  val summary: String,
)

data class ProjectBuildConfig(
  val projectId: String,
  val appName: String,
  val applicationId: String,
  val versionName: String = "1.0",
  val versionCode: Int = 1,
  val minSdk: Int = 24,
  val targetSdk: Int = 35,
  val iconKey: String = "android",
  val variant: AndroidBuildVariant = AndroidBuildVariant.DEBUG,
  val releaseKeystoreAlias: String? = null,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Ephemeral in-memory release signing material. Never written to Room or logs.
 */
data class ReleaseSigningCredentials(
  val keystorePathOrBase64: String,
  val keystorePassword: String,
  val keyAlias: String,
  val keyPassword: String,
)

data class AndroidBuildRecord(
  val id: String,
  val projectId: String,
  val variant: AndroidBuildVariant,
  val signatureKind: ApkSignatureKind,
  val stage: BuildStage,
  val applicationId: String,
  val versionName: String,
  val versionCode: Int,
  val apkFileName: String? = null,
  val artifactPath: String? = null,
  val apkSizeBytes: Long? = null,
  val apkSha256: String? = null,
  val isVerifiedApk: Boolean = false,
  val logs: String = "",
  val errorMessage: String? = null,
  val startedAtEpochMs: Long,
  val finishedAtEpochMs: Long? = null,
  val snapshotVersion: String = "",
)

data class ActiveBuildStatus(
  val projectId: String = "",
  val buildId: String? = null,
  val stage: BuildStage = BuildStage.IDLE,
  val progressPercent: Int? = null,
  val statusMessage: String = "Inspect compatibility and build configuration before starting an APK build.",
  val logs: List<String> = emptyList(),
  val latestArtifact: AndroidBuildRecord? = null,
  val isArtifactUpToDateForSnapshot: Boolean = false,
  val errorMessage: String? = null,
  val canCancel: Boolean = false,
) {
  val isRunning: Boolean get() = !stage.isTerminal
}

sealed interface ApkExportPreparation {
  data class ReadyToSave(
    val record: AndroidBuildRecord,
    val suggestedFileName: String,
  ) : ApkExportPreparation

  data class NeedsBuildOrOpenBuildTab(
    val reason: String,
  ) : ApkExportPreparation

  data class Blocked(
    val reason: String,
  ) : ApkExportPreparation
}
