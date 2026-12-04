package com.example.ui.state

import androidx.compose.ui.text.input.TextFieldValue
import com.example.data.workspace.ModelGenerationStatus
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.ActiveDeploymentStatus
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildRunnerMode
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentSafetyReport
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitCommitDetails
import com.example.domain.model.GitCommitSummary
import com.example.domain.model.GitConflictEntry
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.HostingAccount
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelSelectionDecision
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.ProjectPublishingSupport
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.PwaReadinessReport
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceDiagnosticsSnapshot
import com.example.domain.model.WorkspaceTaskType
import com.example.domain.model.WorkspaceToolTrace
import com.example.ui.components.projects.EditorUndoHistory

enum class AiAssistSubTab(val label: String) {
  CHAT("AI Chat"),
  WORKFLOW("Task Workflow"),
  TEAM("Team"),
}

data class WorkspaceWorkflowSnapshot(
  val subTab: AiAssistSubTab = AiAssistSubTab.CHAT,
  val runs: List<WorkflowRun> = emptyList(),
  val selectedWorkflowId: String? = null,
  val plannerPromptInput: String = "",
  val useExternalAiPlanner: Boolean = true,
  val isPlanning: Boolean = false,
  val isExecuting: Boolean = false,
  val activeTaskId: String? = null,
  val activeProgressDetail: String? = null,
  val lastStatusBanner: String? = null,
) {
  val activeRun: WorkflowRun?
    get() = selectedWorkflowId?.let { id -> runs.firstOrNull { it.id == id } } ?: runs.firstOrNull()
}

enum class WorkspaceMode(val label: String) {
  MANUAL("Manual Code"),
  AI_ASSIST("AI Assist"),
}

enum class WorkspaceTab(val label: String) {
  FILES("Code"),
  GIT("Git"),
  PREVIEW("Preview"),
  BUILD("Build"),
  PUBLISH("Publish"),
  DIAGNOSTICS("Diagnostics"),
  OVERVIEW("Overview"),
  ACTIVITY("Activity"),
  CONFIGURATION("Config"),
}

enum class AutosavePhase {
  IDLE,
  PENDING,
  SAVING,
  SAVED,
  ERROR,
}

data class AutosaveStatus(
  val phase: AutosavePhase = AutosavePhase.IDLE,
  val message: String? = null,
  val updatedAtEpochMs: Long = 0L,
)

/**
 * Per-tab isolated editor buffer state.
 * Preserves cursor selection, undo/redo history, fold regions, autosave status,
 * and external modification tracking independently per open file.
 */
data class OpenEditorTab(
  val file: ProjectFile,
  val textFieldValue: TextFieldValue,
  val savedContent: String,
  val diskSyncedAtEpochMs: Long,
  val undoHistory: EditorUndoHistory = EditorUndoHistory(),
  val foldedStartLines: Set<Int> = emptySet(),
  val autosaveStatus: AutosaveStatus = AutosaveStatus(),
  val externalConflictMessage: String? = null,
) {
  val path: String get() = file.path
  val isDirty: Boolean get() = textFieldValue.text != savedContent
  val canUndo: Boolean get() = undoHistory.canUndo
  val canRedo: Boolean get() = undoHistory.canRedo
}

data class AiProviderOption(
  val providerId: String,
  val providerName: String,
  val primaryAdapterType: ProviderAdapterType,
  val isSupportedForWorkspaceChat: Boolean,
  val isConnected: Boolean,
  val modelCount: Int,
)

data class AiModelOption(
  val providerId: String,
  val providerName: String,
  val configId: String,
  val configLabel: String,
  val adapterType: ProviderAdapterType,
  val modelId: String,
  val modelDisplayName: String,
  val isConnected: Boolean,
  val capabilities: List<ModelCapability> = emptyList(),
  val contextWindowTokens: Int? = null,
) {
  val key: String get() = "$configId::$modelId"
  val isSupportedForWorkspaceChat: Boolean
    get() = adapterType != ProviderAdapterType.UNSUPPORTED_CUSTOM
  val supportsStreaming: Boolean
    get() =
      adapterType.supportsStreaming &&
        (capabilities.isEmpty() || ModelCapability.STREAMING in capabilities)
  val supportsNativeToolCalling: Boolean
    get() =
      adapterType.supportsNativeToolCalling &&
        (capabilities.isEmpty() || ModelCapability.TOOLS in capabilities)
}

/**
 * Unified project workspace UI state shared cleanly between Manual Code and AI-Assisted coding.
 * Architectural extensibility note: kept agent/team-agnostic so future multi-model role teams
 * (Create Teams) can plug into the same project files, unsaved buffers, and change review gate.
 */
data class ProjectWorkspaceUiState(
  val project: Project? = null,
  val isLoading: Boolean = true,
  val activeMode: WorkspaceMode = WorkspaceMode.MANUAL,
  val activeTab: WorkspaceTab = WorkspaceTab.FILES,
  val files: List<ProjectFile> = emptyList(),
  val activity: List<ProjectActivityEvent> = emptyList(),
  val expandedFolders: Set<String> = emptySet(),
  val openTabs: List<OpenEditorTab> = emptyList(),
  val activeTabPath: String? = null,
  val recentFilePaths: List<String> = emptyList(),
  val selectedFile: ProjectFile? = null,
  val editorContent: String = "",
  val savedEditorContent: String = "",
  val isSavingFile: Boolean = false,
  val autosaveStatus: AutosaveStatus = AutosaveStatus(),
  val fileSearchQuery: String = "",
  val aiProviders: List<AiProviderOption> = emptyList(),
  val selectedAiProvider: AiProviderOption? = null,
  val aiModelsForProvider: List<AiModelOption> = emptyList(),
  val selectedAiModel: AiModelOption? = null,
  val conversations: List<ProjectAiConversation> = emptyList(),
  val activeConversation: ProjectAiConversation? = null,
  val aiMessages: List<ProjectAiMessage> = emptyList(),
  val changeSets: List<WorkspaceChangeSet> = emptyList(),
  val aiPromptInput: String = "",
  val includeActiveFileInContext: Boolean = true,
  val attachedContextPaths: Set<String> = emptySet(),
  val isAiSending: Boolean = false,
  val generationStatus: ModelGenerationStatus = ModelGenerationStatus(),
  val streamingAssistantText: String = "",
  val liveToolTraces: List<WorkspaceToolTrace> = emptyList(),
  val applyingChangeSetId: String? = null,
  val applyingMessageId: String? = null,
  val previewSession: PreviewSessionSnapshot = PreviewSessionSnapshot(),
  val previewConfig: ProjectPreviewConfig = ProjectPreviewConfig(projectId = ""),
  val buildCompatibilityReport: BuildCompatibilityReport? = null,
  val buildEnvironmentReport: AndroidEnvironmentReport =
    AndroidEnvironmentReport(
      activeMode = BuildRunnerMode.UNAVAILABLE,
      isOnDeviceGradleAvailable = false,
      remoteWorkerUrl = "",
      hasWorkerAuthToken = false,
      summary = "Checking Android build environment…",
    ),
  val buildConfig: ProjectBuildConfig? = null,
  val buildRunnerSettings: BuildRunnerSettings = BuildRunnerSettings(),
  val activeBuildStatus: ActiveBuildStatus = ActiveBuildStatus(),
  val buildHistory: List<AndroidBuildRecord> = emptyList(),
  val gitState: GitRepositoryState = GitRepositoryState(),
  val gitCommits: List<GitCommitSummary> = emptyList(),
  val gitConflicts: List<GitConflictEntry> = emptyList(),
  val gitWorkingDiffs: List<GitChangedFileDiff> = emptyList(),
  val selectedGitCommitDetails: GitCommitDetails? = null,
  val gitCompareDiffs: List<GitChangedFileDiff> = emptyList(),
  val gitCompareLabel: String? = null,
  val gitCommitMessageInput: String = "",
  val gitAuthorSettings: GitAuthorSettings = GitAuthorSettings(),
  val githubSession: GitHubAccountSession? = null,
  val githubRepositories: List<GitHubRepositorySummary> = emptyList(),
  val activeDevicePrompt: GitHubDeviceCodePrompt? = null,
  val isGitBusy: Boolean = false,
  val diagnosticsState: WorkspaceDiagnosticsSnapshot = WorkspaceDiagnosticsSnapshot(),
  val isDiagnosticsBusy: Boolean = false,
  val routingPolicy: RoutingPolicyConfig = RoutingPolicyConfig(),
  val selectedTaskType: WorkspaceTaskType = WorkspaceTaskType.AUTO_DETECT,
  val activeRoutingDecision: ModelSelectionDecision? = null,
  val lastFailoverHops: List<FailoverHopRecord> = emptyList(),
  val lastFailoverBanner: String? = null,
  val lastTokenUsageRecord: TokenUsageRecord? = null,
  val projectRequestHistory: List<AiRequestHistoryRecord> = emptyList(),
  val projectUsageSummary: AggregatedUsageSummary = AggregatedUsageSummary(),
  val globalUsageSummary: AggregatedUsageSummary = AggregatedUsageSummary(),
  val workflowState: WorkspaceWorkflowSnapshot = WorkspaceWorkflowSnapshot(),
  val publishingSupport: ProjectPublishingSupport? = null,
  val publishingConfig: ProjectPublishingConfig? = null,
  val hostingAccounts: List<HostingAccount> = emptyList(),
  val envVariables: List<ProjectEnvVariable> = emptyList(),
  val deployments: List<DeploymentRecord> = emptyList(),
  val activeDeploymentStatus: ActiveDeploymentStatus = ActiveDeploymentStatus(),
  val releases: List<ReleaseRecord> = emptyList(),
  val pwaReport: PwaReadinessReport? = null,
  val safetyReport: DeploymentSafetyReport? = null,
  val isPublishingBusy: Boolean = false,
  val contextBudget: ContextBudgetBreakdown? = null,
  val pendingApprovals: List<PendingApprovalRequest> = emptyList(),
  val installedSkills: List<InstalledSkill> = emptyList(),
  val projectAssignedSkillIds: Set<String> = emptySet(),
  val selectedWorkspaceSkillIds: Set<String> = emptySet(),
  val lastActiveSkillSlugs: List<String> = emptyList(),
) {
  val activeEditorTab: OpenEditorTab?
    get() = activeTabPath?.let { path -> openTabs.firstOrNull { it.path == path } }

  val hasUnsavedChanges: Boolean
    get() = activeEditorTab?.isDirty ?: (selectedFile != null && !selectedFile.isDirectory && editorContent != savedEditorContent)

  val dirtyTabPaths: Set<String>
    get() = openTabs.filter { it.isDirty }.map { it.path }.toSet()

  val anyTabHasUnsavedChanges: Boolean
    get() = openTabs.any { it.isDirty }
}

internal fun ProviderConnectionStatus.isHealthy(): Boolean =
  this == ProviderConnectionStatus.CONNECTED
