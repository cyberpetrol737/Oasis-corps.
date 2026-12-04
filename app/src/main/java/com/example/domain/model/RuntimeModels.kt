package com.example.domain.model

enum class PreviewLifecycleState(val label: String) {
  NOT_STARTED("Not started"),
  PREPARING("Preparing"),
  STARTING("Starting"),
  RUNNING("Running"),
  STOPPED("Stopped"),
  FAILED("Build / Runtime Failed"),
  UNSUPPORTED("Unsupported"),
}

enum class RuntimeDiagnosticSeverity {
  ERROR,
  WARNING,
  INFO,
}

enum class RuntimeDiagnosticCategory(val label: String) {
  STARTUP_ERROR("Startup Error"),
  BUILD_ERROR("Build Error"),
  JAVASCRIPT_ERROR("JavaScript Error"),
  PREVIEW_LOAD_ERROR("Preview Load Error"),
  MISSING_DEPENDENCY("Missing Dependency"),
  MISSING_ENTRY_POINT("Missing Entry Point"),
  PORT_CONFLICT("Port Conflict"),
  RUNTIME_CRASH("Runtime Crash"),
  SECURITY_VIOLATION("Security"),
  WARNING("Warning"),
  INFO("Runtime"),
}

data class RuntimeDiagnostic(
  val id: String,
  val severity: RuntimeDiagnosticSeverity,
  val category: RuntimeDiagnosticCategory,
  val message: String,
  val filePath: String? = null,
  val lineNumber: Int? = null,
  val timestampEpochMs: Long = System.currentTimeMillis(),
) {
  fun formattedCopyText(): String =
    buildString {
      append("[${category.label}]")
      if (!filePath.isNullOrBlank()) {
        append(" $filePath")
        if (lineNumber != null && lineNumber > 0) append(":$lineNumber")
      }
      append(" — $message")
    }
}

enum class DependencyInstallState(val label: String) {
  SATISFIED("Installed"),
  MISSING("Missing"),
  TOOL_UNAVAILABLE("Bundler unavailable"),
  NOT_APPLICABLE("Not required"),
}

data class DependencyItemStatus(
  val name: String,
  val declaredSpec: String,
  val isDevDependency: Boolean = false,
  val state: DependencyInstallState,
  val detail: String? = null,
)

data class DependencyInspectionReport(
  val packageManager: String? = null,
  val manifestPath: String? = null,
  val lockfilePath: String? = null,
  val hasPrebuiltDist: Boolean = false,
  val items: List<DependencyItemStatus> = emptyList(),
  val missingCount: Int = 0,
  val canInstallInSandbox: Boolean = false,
  val summary: String = "No external dependencies declared.",
  val checkedAtEpochMs: Long = System.currentTimeMillis(),
)

enum class PreviewViewportPreset(
  val storageKey: String,
  val label: String,
  val widthDp: Int?,
) {
  FIT("fit", "Fit", null),
  MOBILE("mobile_390", "Mobile 390", 390),
  TABLET("tablet_768", "Tablet 768", 768);

  companion object {
    fun fromStorageKey(raw: String?): PreviewViewportPreset =
      entries.firstOrNull { it.storageKey == raw } ?: FIT
  }
}

data class ProjectPreviewConfig(
  val projectId: String,
  val entryPathOverride: String? = null,
  val requestedPort: Int? = null,
  val autoReloadEnabled: Boolean = true,
  val viewportPreset: PreviewViewportPreset = PreviewViewportPreset.FIT,
  val wasRunningBeforeExit: Boolean = false,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

data class PreviewSessionSnapshot(
  val projectId: String = "",
  val sessionToken: String? = null,
  val adapterId: String = "",
  val adapterName: String = "Pending",
  val runtimeName: String = "",
  val isRuntimeSupported: Boolean = false,
  val state: PreviewLifecycleState = PreviewLifecycleState.NOT_STARTED,
  val entryPath: String? = null,
  val detectedEntryCandidates: List<String> = emptyList(),
  val previewUrl: String? = null,
  val boundPort: Int? = null,
  val statusMessage: String = "Press Run to start project preview.",
  val unsupportedReason: String? = null,
  val dependencyReport: DependencyInspectionReport? = null,
  val diagnostics: List<RuntimeDiagnostic> = emptyList(),
  val servedSnapshotVersion: String? = null,
  val latestSnapshotVersion: String? = null,
  val isBehindSavedChanges: Boolean = false,
  val hasUnsavedEditorEdits: Boolean = false,
  val reloadRevision: Int = 0,
  val recoveryNotice: String? = null,
  val startedAtEpochMs: Long? = null,
  val lastReloadEpochMs: Long? = null,
)
