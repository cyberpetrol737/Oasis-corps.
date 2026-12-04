package com.example.ui.state

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.build.AndroidBuildManager
import com.example.data.diagnostics.DiagnosticComparisonCalculator
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.ProjectTestRunnerService
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.projects.ProjectService
import com.example.data.providers.ModelRoutingEngine
import com.example.data.providers.ProviderService
import com.example.data.providers.UsageTrackingService
import com.example.data.publishing.ProjectPublishingService
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecurityAuditLogger
import com.example.data.skills.SkillActivationEngine
import com.example.data.storage.SkillRepository
import com.example.data.workspace.ContextBudgetManager
import com.example.data.workspace.ExternalModelWorkspaceBridge
import com.example.data.workspace.ModelGenerationPhase
import com.example.data.workspace.ModelGenerationStatus
import com.example.data.workspace.ProjectConfigSnapshot
import com.example.data.workspace.RoutedWorkspaceRequest
import com.example.data.workspace.ToolExecutionGateway
import com.example.data.workspace.WorkflowExecutionEngine
import com.example.data.workspace.WorkflowPlanningEngine
import com.example.data.workspace.WorkspaceAiOrchestrator
import com.example.data.workspace.WorkspaceOrchestrationRequest
import com.example.domain.model.AIProvider
import com.example.domain.model.ActiveDeploymentStatus
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkExportPreparation
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.ChangeSetApplyReport
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentSafetyReport
import com.example.domain.model.DetectedTestFramework
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.DiagnosticsScanStatus
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitCommitDetails
import com.example.domain.model.GitCommitSummary
import com.example.domain.model.GitConflictResolutionChoice
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.GitMergeResult
import com.example.domain.model.GitRemoteSyncResult
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.GitRestorePrecondition
import com.example.domain.model.GitRestoreResult
import com.example.domain.model.HostingAccount
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.PreviewViewportPreset
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.PublishingCallerContext
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.PwaReadinessReport
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.ReleaseSigningCredentials
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderModel
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceDiagnosticsSnapshot
import com.example.domain.model.WorkspaceToolTrace
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.ModelSelectionDecision
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkspaceTaskType
import com.example.ui.components.projects.CodeEditorTransform
import com.example.ui.components.projects.EditorUndoHistory
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val AUTO_SELECT_CONVERSATION = "__AUTO__"
private const val MAX_OPEN_TABS = 12
private const val MAX_RECENT_FILES = 15

private sealed interface ProjectLoadState {
  data object Idle : ProjectLoadState
  data object Loading : ProjectLoadState
  data class Loaded(val project: Project?) : ProjectLoadState
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectWorkspaceViewModel(
  private val projectService: ProjectService,
  private val providerService: ProviderService,
  private val autosaveDelayMs: Long = 1_100L,
  val previewManager: ProjectPreviewManager = ProjectPreviewManager(projectService),
  val buildManager: AndroidBuildManager =
    AndroidBuildManager(projectService.fileService.appContext, projectService),
  credentialVault: ProviderCredentialVault? = null,
  val gitService: GitRepositoryService =
    GitRepositoryService(projectService.repository, projectService.fileService),
  val gitHubAuthService: GitHubAuthService =
    GitHubAuthService(
      projectService.repository,
      credentialVault ?: AndroidKeystoreCredentialVault(projectService.fileService.appContext),
    ),
  val gitRemoteSyncService: GitRemoteSyncService =
    GitRemoteSyncService(
      projectService.repository,
      projectService.fileService,
      gitService,
      gitHubAuthService,
    ),
  val gitController: ProjectWorkspaceGitController =
    ProjectWorkspaceGitController(gitService, gitHubAuthService, gitRemoteSyncService),
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
  private val testRunnerService: ProjectTestRunnerService = ProjectTestRunnerService(),
  private val workflowPlanningEngine: WorkflowPlanningEngine =
    WorkflowPlanningEngine(projectService.repository, providerService),
  private val workflowExecutionEngine: WorkflowExecutionEngine =
    WorkflowExecutionEngine(
      projectService = projectService,
      providerService = providerService,
      diagnosticsEngine = diagnosticsEngine,
      testRunnerService = testRunnerService,
    ),
  publishingService: ProjectPublishingService? = null,
  val permissionEngine: PermissionAuthorizationEngine =
    projectService.permissionEngine ?: PermissionAuthorizationEngine(projectService.repository),
  val auditLogger: SecurityAuditLogger =
    projectService.auditLogger ?: permissionEngine.auditLogger,
  val toolGateway: ToolExecutionGateway =
    projectService.toolGateway ?: ToolExecutionGateway(permissionEngine, auditLogger),
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
  private val skillRepository: SkillRepository? = null,
  private val skillActivationEngine: SkillActivationEngine? = null,
) : ViewModel() {

  private val resolvedVault: ProviderCredentialVault =
    credentialVault ?: AndroidKeystoreCredentialVault(projectService.fileService.appContext)

  val motherManager: MotherInteractionManager?
    get() = mcpPresetManager?.motherManager

  fun pauseMotherAgent(agentId: String) {
    val mm = motherManager ?: return
    viewModelScope.launch {
      mm.markCursorState(
        agentId = agentId,
        state = com.example.domain.model.MotherActivityState.PAUSED,
        summary = "Paused from workspace overlay",
      )
    }
  }

  fun unregisterMotherAgent(agentId: String) {
    val mm = motherManager ?: return
    viewModelScope.launch {
      mm.unregisterAgent(agentId)
    }
  }

  init {
    viewModelScope.launch {
      mcpMothershipManager?.syncReadyServerToolsToGateway()
      mcpPresetManager?.syncAllPresetsToGateway()
    }
  }

  val publishingEngine: ProjectPublishingService =
    publishingService
      ?: ProjectPublishingService(
        projectService = projectService,
        buildManager = buildManager,
        gitService = gitService,
        credentialVault = resolvedVault,
        diagnosticsEngine = diagnosticsEngine,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
      )

  private val _projectId = MutableStateFlow<String?>(null)
  private val _activeMode = MutableStateFlow(WorkspaceMode.MANUAL)
  private val _activeTab = MutableStateFlow(WorkspaceTab.FILES)
  private val _expandedFolders = MutableStateFlow<Set<String>>(emptySet())
  private val _openTabs = MutableStateFlow<List<OpenEditorTab>>(emptyList())
  private val _activeTabPath = MutableStateFlow<String?>(null)
  private val _recentFilePaths = MutableStateFlow<List<String>>(emptyList())
  private val _isSavingFile = MutableStateFlow(false)
  private val _fileSearchQuery = MutableStateFlow("")

  private val _selectedProviderId = MutableStateFlow<String?>(null)
  private val _selectedModelKey = MutableStateFlow<String?>(null)
  private val _activeConversationId = MutableStateFlow<String?>(AUTO_SELECT_CONVERSATION)
  private val _aiPromptInput = MutableStateFlow("")
  private val _includeActiveFileInContext = MutableStateFlow(true)
  private val _attachedContextPaths = MutableStateFlow<Set<String>>(emptySet())
  private val _isAiSending = MutableStateFlow(false)
  private val _generationStatus = MutableStateFlow(ModelGenerationStatus())
  private val _streamingAssistantText = MutableStateFlow("")
  private val _liveToolTraces = MutableStateFlow<List<WorkspaceToolTrace>>(emptyList())
  private val _applyingChangeSetId = MutableStateFlow<String?>(null)
  private val _applyingMessageId = MutableStateFlow<String?>(null)
  private val _selectedTaskType = MutableStateFlow(WorkspaceTaskType.AUTO_DETECT)
  private val _lastFailoverHops = MutableStateFlow<List<FailoverHopRecord>>(emptyList())
  private val _lastFailoverBanner = MutableStateFlow<String?>(null)
  private val _lastTokenUsageRecord = MutableStateFlow<TokenUsageRecord?>(null)
  private val _liveContextBudget = MutableStateFlow<ContextBudgetBreakdown?>(null)
  private val _selectedWorkspaceSkillIds = MutableStateFlow<Set<String>>(emptySet())
  private val _lastActiveSkillSlugs = MutableStateFlow<List<String>>(emptyList())

  private val installedSkillsFlow = skillRepository?.observeInstalledSkills() ?: flowOf(emptyList())
  private val skillAssignmentsFlow = skillRepository?.observeAllAssignments() ?: flowOf(emptyList())

  private val _diagnosticsScanStatus = MutableStateFlow(DiagnosticsScanStatus.IDLE)
  private val _activeDiagnosticRun = MutableStateFlow<DiagnosticRunRecord?>(null)
  private val _selectedDiagnosticHistoryId = MutableStateFlow<String?>(null)
  private val _diagnosticsSeverityFilter = MutableStateFlow<DiagnosticSeverity?>(null)
  private val _diagnosticsCategoryFilter = MutableStateFlow<DiagnosticCategory?>(null)
  private val _detectedTestFrameworks = MutableStateFlow<List<DetectedTestFramework>>(emptyList())
  private val _diagnosticsStatusMessage =
    MutableStateFlow(
      "Run Diagnostics to analyze syntax, imports, dependencies, build readiness, runtime errors, and automated checks."
    )

  private var activeGenerationJob: Job? = null
  private var activeDiagnosticsJob: Job? = null
  private var activeWorkflowJob: Job? = null
  private val autosaveJobs = mutableMapOf<String, Job>()

  private val _workflowSubTab = MutableStateFlow(AiAssistSubTab.CHAT)
  private val _selectedWorkflowId = MutableStateFlow<String?>(null)
  private val _workflowPlannerInput = MutableStateFlow("")
  private val _workflowUseAiPlanner = MutableStateFlow(true)
  private val _isPlanningWorkflow = MutableStateFlow(false)
  private val _isExecutingWorkflow = MutableStateFlow(false)
  private val _activeWorkflowTaskId = MutableStateFlow<String?>(null)
  private val _activeWorkflowProgressDetail = MutableStateFlow<String?>(null)
  private val _workflowStatusBanner = MutableStateFlow<String?>(null)

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

  private val _pwaReport = MutableStateFlow<PwaReadinessReport?>(null)
  private val _safetyReport = MutableStateFlow<DeploymentSafetyReport?>(null)
  private val _isPublishingBusy = MutableStateFlow(false)
  private val _publishingInspectionNonce = MutableStateFlow(0)

  private val projectLoadFlow: Flow<ProjectLoadState> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(ProjectLoadState.Idle)
      else {
        projectService
          .observeProject(id)
          .map<Project?, ProjectLoadState> { ProjectLoadState.Loaded(it) }
          .onStart { emit(ProjectLoadState.Loading) }
      }
    }

  private val filesFlow =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.observeFiles(id)
    }

  private val activityFlow =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.observeActivity(id)
    }

  private val conversationsFlow =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.observeConversations(id)
    }

  private val changeSetsFlow =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.observeChangeSets(id)
    }

  private val previewConfigFlow: Flow<ProjectPreviewConfig> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(ProjectPreviewConfig(projectId = ""))
      else {
        projectService.observePreviewConfig(id).map { stored ->
          stored ?: ProjectPreviewConfig(projectId = id)
        }
      }
    }

  private val previewSessionFlow: Flow<PreviewSessionSnapshot> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(PreviewSessionSnapshot())
      else previewManager.observeSession(id)
    }

  private val buildConfigFlow: Flow<ProjectBuildConfig?> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(null) else buildManager.observeBuildConfig(id)
    }

  private val buildRecordsFlow: Flow<List<AndroidBuildRecord>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else buildManager.observeBuildRecords(id)
    }

  private val activeBuildFlow: Flow<ActiveBuildStatus> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(ActiveBuildStatus()) else buildManager.observeActiveBuild(id)
    }

  private val buildRunnerSettingsFlow: Flow<BuildRunnerSettings> =
    buildManager.observeBuildRunnerSettings().map { it ?: BuildRunnerSettings() }

  private val diagnosticHistoryFlow: Flow<List<DiagnosticRunRecord>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.observeDiagnosticRuns(id)
    }

  private val workflowRunsFlow: Flow<List<WorkflowRun>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else projectService.repository.observeWorkflowRuns(id)
    }

  private val hostingAccountsFlow: Flow<List<HostingAccount>> =
    publishingEngine.observeHostingAccounts()

  private val publishingConfigFlow: Flow<ProjectPublishingConfig?> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(null) else publishingEngine.observePublishingConfig(id)
    }

  private val envVariablesFlow: Flow<List<ProjectEnvVariable>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else publishingEngine.observeEnvVariables(id)
    }

  private val deploymentsFlow: Flow<List<DeploymentRecord>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else publishingEngine.observeDeployments(id)
    }

  private val activeDeploymentFlow: Flow<ActiveDeploymentStatus> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(ActiveDeploymentStatus()) else publishingEngine.observeActiveDeployment(id)
    }

  private val releasesFlow: Flow<List<ReleaseRecord>> =
    _projectId.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else publishingEngine.observeReleases(id)
    }

  private data class PublishingSlice(
    val accounts: List<HostingAccount>,
    val storedConfig: ProjectPublishingConfig?,
    val envVars: List<ProjectEnvVariable>,
    val deployments: List<DeploymentRecord>,
    val activeDeployment: ActiveDeploymentStatus,
    val releases: List<ReleaseRecord>,
    val pwaReport: PwaReadinessReport?,
    val safetyReport: DeploymentSafetyReport?,
    val isBusy: Boolean,
  )

  @Suppress("UNCHECKED_CAST")
  private val publishingSliceFlow: Flow<PublishingSlice> =
    combine(
      combine(
        hostingAccountsFlow,
        publishingConfigFlow,
        envVariablesFlow,
        deploymentsFlow,
        activeDeploymentFlow,
      ) { accounts, cfg, envVars, deployments, active ->
        listOf(accounts, cfg, envVars, deployments, active)
      },
      combine(
        releasesFlow,
        _pwaReport,
        _safetyReport,
        _isPublishingBusy,
      ) { releases, pwa, safety, busy ->
        listOf(releases, pwa, safety, busy)
      },
    ) { first, second ->
      PublishingSlice(
        accounts = first[0] as List<HostingAccount>,
        storedConfig = first[1] as ProjectPublishingConfig?,
        envVars = first[2] as List<ProjectEnvVariable>,
        deployments = first[3] as List<DeploymentRecord>,
        activeDeployment = first[4] as ActiveDeploymentStatus,
        releases = second[0] as List<ReleaseRecord>,
        pwaReport = second[1] as PwaReadinessReport?,
        safetyReport = second[2] as DeploymentSafetyReport?,
        isBusy = second[3] as Boolean,
      )
    }

  @Suppress("UNCHECKED_CAST")
  private val workflowSliceFlow: Flow<WorkspaceWorkflowSnapshot> =
    combine(
      combine(
        _workflowSubTab,
        workflowRunsFlow,
        _selectedWorkflowId,
        _workflowPlannerInput,
        _workflowUseAiPlanner,
      ) { subTab, runs, selectedId, promptInput, useAi ->
        listOf(subTab, runs, selectedId, promptInput, useAi)
      },
      combine(
        _isPlanningWorkflow,
        _isExecutingWorkflow,
        _activeWorkflowTaskId,
        _activeWorkflowProgressDetail,
        _workflowStatusBanner,
      ) { planning, executing, taskId, detail, banner ->
        listOf(planning, executing, taskId, detail, banner)
      },
    ) { firstGroup, secondGroup ->
      WorkspaceWorkflowSnapshot(
        subTab = firstGroup[0] as AiAssistSubTab,
        runs = firstGroup[1] as List<WorkflowRun>,
        selectedWorkflowId = firstGroup[2] as String?,
        plannerPromptInput = firstGroup[3] as String,
        useExternalAiPlanner = firstGroup[4] as Boolean,
        isPlanning = secondGroup[0] as Boolean,
        isExecuting = secondGroup[1] as Boolean,
        activeTaskId = secondGroup[2] as String?,
        activeProgressDetail = secondGroup[3] as String?,
        lastStatusBanner = secondGroup[4] as String?,
      )
    }

  private val diagnosticsControlFlow =
    combine(
      _diagnosticsScanStatus,
      _activeDiagnosticRun,
      _selectedDiagnosticHistoryId,
      _diagnosticsSeverityFilter,
      _diagnosticsCategoryFilter,
    ) { status, activeRun, selectedHistoryId, sevFilter, catFilter ->
      listOf(status, activeRun, selectedHistoryId, sevFilter, catFilter)
    }

  @Suppress("UNCHECKED_CAST")
  private val diagnosticsSliceFlow: Flow<WorkspaceDiagnosticsSnapshot> =
    combine(
      diagnosticsControlFlow,
      diagnosticHistoryFlow,
      _detectedTestFrameworks,
      _diagnosticsStatusMessage,
    ) { ctrl, history, frameworks, statusMsg ->
      val status = ctrl[0] as DiagnosticsScanStatus
      val activeRun = ctrl[1] as DiagnosticRunRecord?
      val selectedHistoryId = ctrl[2] as String?
      val sevFilter = ctrl[3] as DiagnosticSeverity?
      val catFilter = ctrl[4] as DiagnosticCategory?
      val displayed =
        selectedHistoryId?.let { target -> history.firstOrNull { it.id == target } }
          ?: activeRun
          ?: history.firstOrNull()
      val previousForCompare =
        if (displayed == null) {
          null
        } else {
          val idx = history.indexOfFirst { it.id == displayed.id }
          if (idx >= 0) history.getOrNull(idx + 1)
          else history.firstOrNull { it.id != displayed.id }
        }
      WorkspaceDiagnosticsSnapshot(
        scanStatus = status,
        activeRun = activeRun,
        selectedHistoryRunId = selectedHistoryId,
        history = history,
        comparison = displayed?.let { DiagnosticComparisonCalculator.compare(previousForCompare, it) },
        severityFilter = sevFilter,
        categoryFilter = catFilter,
        detectedFrameworks = frameworks,
        statusMessage = statusMsg,
      )
    }

  private data class PreviewSyncTrigger(
    val project: Project,
    val files: List<ProjectFile>,
    val config: ProjectPreviewConfig,
    val hasUnsavedEdits: Boolean,
  )

  init {
    viewModelScope.launch {
      buildManager.refreshEnvironment()
    }
    combine(
      projectLoadFlow,
      filesFlow,
      previewConfigFlow,
      _openTabs.map { tabs -> tabs.any { it.isDirty } }.distinctUntilChanged(),
    ) { loadState, files, config, hasDirty ->
      val proj = (loadState as? ProjectLoadState.Loaded)?.project
      if (proj != null && config.projectId == proj.id) {
        PreviewSyncTrigger(proj, files, config, hasDirty)
      } else {
        null
      }
    }
      .distinctUntilChanged()
      .onEach { trigger ->
        if (trigger != null) {
          previewManager.synchronizeWorkspace(
            project = trigger.project,
            files = trigger.files,
            config = trigger.config,
            hasUnsavedEditorEdits = trigger.hasUnsavedEdits,
          )
        }
      }
      .launchIn(viewModelScope)

    combine(
      _projectId,
      filesFlow,
      _openTabs.map { tabs -> tabs.filter { it.isDirty }.map { it.path }.toSet() }.distinctUntilChanged(),
    ) { pid, files, dirtyPaths ->
      if (pid != null) Triple(pid, files.size to files.maxOfOrNull { it.updatedAtEpochMs }, dirtyPaths) else null
    }
      .distinctUntilChanged()
      .onEach { item ->
        if (item != null) {
          gitController.refresh(item.first, item.third)
        }
      }
      .launchIn(viewModelScope)

    combine(
      projectLoadFlow,
      filesFlow,
      publishingConfigFlow,
      hostingAccountsFlow,
      combine(
        envVariablesFlow,
        gitController.gitMetaFlow,
        buildRecordsFlow,
        _publishingInspectionNonce,
      ) { envVars, gitMeta, builds, nonce ->
        listOf(envVars, gitMeta, builds, nonce)
      },
    ) { loadState, files, storedPubCfg, accounts, tail ->
      val project = (loadState as? ProjectLoadState.Loaded)?.project ?: return@combine null
      @Suppress("UNCHECKED_CAST")
      val envVars = tail[0] as List<ProjectEnvVariable>
      @Suppress("UNCHECKED_CAST")
      val gitMeta = tail[1] as Triple<WorkspaceGitUiSlice, GitAuthorSettings, GitHubAccountSession?>
      @Suppress("UNCHECKED_CAST")
      val builds = tail[2] as List<AndroidBuildRecord>
      Triple(project to files, storedPubCfg to accounts, Triple(envVars, gitMeta, builds))
    }
      .onEach { bundle ->
        if (bundle == null) {
          _pwaReport.value = null
          _safetyReport.value = null
        } else {
          try {
            val (project, files) = bundle.first
            val (storedCfg, accounts) = bundle.second
            val (envVars, gitMeta, builds) = bundle.third
            val currentState = uiState.value
            val unsaved = currentUnsavedMap(currentState)
            val latestVerified =
              builds.firstOrNull { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
            val storedBuildCfg = projectService.repository.getBuildConfig(project.id)
            val (effBuildCfg, androidCompat) =
              buildManager.inspectProject(
                project = project,
                files = files,
                storedConfig = storedBuildCfg,
                envReport = buildManager.environmentReport.value,
                unsavedOverrides = unsaved,
              )
            val currentHash = buildManager.configManager.computeSnapshotVersion(files, effBuildCfg, unsaved)
            val isApkFresh =
              latestVerified != null &&
                currentHash.isNotEmpty() &&
                latestVerified.snapshotVersion == currentHash &&
                unsaved.isEmpty()

            val (safety, pwa) =
              publishingEngine.evaluatePwaAndSafety(
                project = project,
                savedFiles = files,
                unsavedOverrides = unsaved,
                config = storedCfg,
                hostingAccounts = accounts,
                hasGitHubSessionFallback = gitMeta.third != null,
                envVariables = envVars,
                gitState = gitMeta.first.gitState,
                androidCompatibility = androidCompat,
                latestVerifiedBuild = latestVerified,
                isApkFreshForSnapshot = isApkFresh,
                knownSecrets = collectKnownSecrets(),
              )
            _safetyReport.value = safety
            _pwaReport.value = pwa
          } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
          } catch (_: IllegalStateException) {
            // Room connection pool closed during test/session teardown
          }
        }
      }
      .launchIn(viewModelScope)
  }

  private val resolvedConversationFlow: Flow<ProjectAiConversation?> =
    combine(conversationsFlow, _activeConversationId) { conversations, requestedId ->
      when (requestedId) {
        null -> null
        AUTO_SELECT_CONVERSATION -> conversations.firstOrNull()
        else -> conversations.firstOrNull { it.id == requestedId } ?: conversations.firstOrNull()
      }
    }

  private val aiMessagesFlow: Flow<List<ProjectAiMessage>> =
    resolvedConversationFlow.flatMapLatest { conv ->
      if (conv == null) flowOf(emptyList())
      else projectService.observeAiMessagesForConversation(conv.id)
    }

  private val providerCatalogFlow =
    providerService.providers.map { providers -> buildProviderCatalog(providers) }

  private data class EditorSlice(
    val openTabs: List<OpenEditorTab>,
    val activeTabPath: String?,
    val recentFilePaths: List<String>,
    val isSavingFile: Boolean,
    val fileSearchQuery: String,
  )

  private data class AiSelectionSlice(
    val catalog: Pair<List<AiProviderOption>, Map<String, List<AiModelOption>>>,
    val selectedProviderId: String?,
    val selectedModelKey: String?,
    val conversations: List<ProjectAiConversation>,
    val activeConversation: ProjectAiConversation?,
  )

  private data class AiRuntimeSlice(
    val messages: List<ProjectAiMessage>,
    val changeSets: List<WorkspaceChangeSet>,
    val promptInput: String,
    val includeActiveFile: Boolean,
    val attachedPaths: Set<String>,
    val isSending: Boolean,
    val generationStatus: ModelGenerationStatus,
    val streamingText: String,
    val liveToolTraces: List<WorkspaceToolTrace>,
    val applyingChangeSetId: String?,
    val applyingMessageId: String?,
  )

  private val editorSliceFlow =
    combine(
      _openTabs,
      _activeTabPath,
      _recentFilePaths,
      _isSavingFile,
      _fileSearchQuery,
    ) { tabs, activePath, recents, saving, query ->
      EditorSlice(tabs, activePath, recents, saving, query)
    }

  private val aiSelectionSliceFlow =
    combine(
      providerCatalogFlow,
      _selectedProviderId,
      _selectedModelKey,
      conversationsFlow,
      resolvedConversationFlow,
    ) { catalog, provId, modelKey, convs, activeConv ->
      AiSelectionSlice(catalog, provId, modelKey, convs, activeConv)
    }

  private val aiRuntimeBaseFlow =
    combine(
      aiMessagesFlow,
      changeSetsFlow,
      _aiPromptInput,
      _includeActiveFileInContext,
      _attachedContextPaths,
    ) { messages, changeSets, prompt, includeActive, attached ->
      AiRuntimeSlice(
        messages = messages,
        changeSets = changeSets,
        promptInput = prompt,
        includeActiveFile = includeActive,
        attachedPaths = attached,
        isSending = false,
        generationStatus = ModelGenerationStatus(),
        streamingText = "",
        liveToolTraces = emptyList(),
        applyingChangeSetId = null,
        applyingMessageId = null,
      )
    }

  private val aiLiveStreamFlow =
    combine(
      _isAiSending,
      _generationStatus,
      _streamingAssistantText,
      _liveToolTraces,
    ) { sending, status, streamText, traces ->
      listOf(sending, status, streamText, traces)
    }

  @Suppress("UNCHECKED_CAST")
  private val aiRuntimeSliceFlow =
    combine(
      aiRuntimeBaseFlow,
      aiLiveStreamFlow,
      _applyingChangeSetId,
      _applyingMessageId,
    ) { base, live, applyingCs, applyingMsg ->
      base.copy(
        isSending = live[0] as Boolean,
        generationStatus = live[1] as ModelGenerationStatus,
        streamingText = live[2] as String,
        liveToolTraces = live[3] as List<WorkspaceToolTrace>,
        applyingChangeSetId = applyingCs,
        applyingMessageId = applyingMsg,
      )
    }

  private val coreWorkspaceFlow =
    combine(
      projectLoadFlow,
      filesFlow,
      activityFlow,
      _activeMode,
      _activeTab,
    ) { loadState, files, activity, mode, tab ->
      listOf(loadState, files, activity, mode, tab)
    }

  private data class PreviewSlice(
    val session: PreviewSessionSnapshot,
    val config: ProjectPreviewConfig,
  )

  private val previewSliceFlow =
    combine(previewSessionFlow, previewConfigFlow) { session, config ->
      PreviewSlice(session = session, config = config)
    }

  private data class BuildSlice(
    val storedConfig: ProjectBuildConfig?,
    val records: List<AndroidBuildRecord>,
    val activeStatus: ActiveBuildStatus,
    val runnerSettings: BuildRunnerSettings,
    val envReport: AndroidEnvironmentReport,
  )

  private val buildSliceFlow: Flow<BuildSlice> =
    combine(
      buildConfigFlow,
      buildRecordsFlow,
      activeBuildFlow,
      buildRunnerSettingsFlow,
      buildManager.environmentReport,
    ) { cfg, records, active, runner, env ->
      BuildSlice(cfg, records, active, runner, env)
    }

  private val explorerAndPreviewFlow =
    combine(
      _expandedFolders,
      previewSliceFlow,
      buildSliceFlow,
      gitController.gitMetaFlow,
      diagnosticsSliceFlow,
    ) { expanded, preview, buildSlice, gitMeta, diagSnapshot ->
      listOf(expanded, preview, buildSlice, gitMeta, diagSnapshot)
    }

  @Suppress("UNCHECKED_CAST")
  val uiState: StateFlow<ProjectWorkspaceUiState> =
    combine(
        coreWorkspaceFlow,
        explorerAndPreviewFlow,
        editorSliceFlow,
        aiSelectionSliceFlow,
        aiRuntimeSliceFlow,
      ) { core, expAndPrevAndBuild, editor, aiSel, aiRun ->
        val expanded = expAndPrevAndBuild[0] as Set<String>
        val previewSlice = expAndPrevAndBuild[1] as PreviewSlice
        val buildSlice = expAndPrevAndBuild[2] as BuildSlice
        val gitMeta =
          expAndPrevAndBuild[3] as Triple<WorkspaceGitUiSlice, GitAuthorSettings, GitHubAccountSession?>
        val diagSnapshot = expAndPrevAndBuild[4] as WorkspaceDiagnosticsSnapshot
        val loadState = core[0] as ProjectLoadState
        val files = core[1] as List<ProjectFile>
        val activity = core[2] as List<ProjectActivityEvent>
        val mode = core[3] as WorkspaceMode
        val tab = core[4] as WorkspaceTab

        val project = (loadState as? ProjectLoadState.Loaded)?.project
        val loading = loadState is ProjectLoadState.Loading || loadState is ProjectLoadState.Idle

        val (providerOptions, modelsByProvider) = aiSel.catalog
        val selectedProvider =
          providerOptions.firstOrNull { it.providerId == aiSel.selectedProviderId }
            ?: providerOptions.firstOrNull()
        val providerModels =
          selectedProvider?.let { modelsByProvider[it.providerId].orEmpty() } ?: emptyList()
        val selectedModel =
          providerModels.firstOrNull { it.key == aiSel.selectedModelKey }
            ?: providerModels.firstOrNull()

        val filesByPath = files.associateBy { it.path }
        val resolvedTabs =
          editor.openTabs.map { openTab ->
            val diskMatch = filesByPath[openTab.path]
            if (diskMatch == null || diskMatch.isDirectory) {
              openTab
            } else if (!openTab.isDirty &&
              diskMatch.updatedAtEpochMs > openTab.diskSyncedAtEpochMs &&
              diskMatch.content != null &&
              diskMatch.content != openTab.savedContent
            ) {
              val newText = diskMatch.content
              val clampedPos = openTab.textFieldValue.selection.start.coerceIn(0, newText.length)
              openTab.copy(
                file = diskMatch,
                textFieldValue = TextFieldValue(newText, TextRange(clampedPos)),
                savedContent = newText,
                diskSyncedAtEpochMs = diskMatch.updatedAtEpochMs,
                externalConflictMessage = null,
              )
            } else if (openTab.isDirty &&
              diskMatch.updatedAtEpochMs > openTab.diskSyncedAtEpochMs &&
              diskMatch.content != null &&
              diskMatch.content != openTab.savedContent
            ) {
              openTab.copy(
                file = diskMatch,
                externalConflictMessage =
                  "External disk update detected while you have unsaved edits.",
              )
            } else {
              openTab.copy(file = diskMatch)
            }
          }

        val resolvedActivePath =
          editor.activeTabPath?.takeIf { path -> resolvedTabs.any { it.path == path } }
            ?: resolvedTabs.lastOrNull()?.path
        val activeTab = resolvedActivePath?.let { path -> resolvedTabs.firstOrNull { it.path == path } }

        val existingPaths = files.filter { !it.isDirectory }.map { it.path }.toSet()
        val validRecent = editor.recentFilePaths.filter { it in existingPaths }

        val unsavedMap =
          resolvedTabs
            .filter { it.isDirty && !it.file.isDirectory }
            .associate { it.path to it.textFieldValue.text }

        val evaluatedChangeSets =
          aiRun.changeSets.map { cs ->
            projectService.changeReviewService.evaluateConflicts(cs, files, unsavedMap)
          }

        val (effectiveBuildConfig, compatibilityReport) =
          if (project != null) {
            buildManager.inspectProject(
              project = project,
              files = files,
              storedConfig = buildSlice.storedConfig,
              envReport = buildSlice.envReport,
            )
          } else {
            null to null
          }

        val latestVerifiedRecord =
          buildSlice.records.firstOrNull { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
        val currentSnapshotHash =
          if (project != null && effectiveBuildConfig != null) {
            buildManager.configManager.computeSnapshotVersion(files, effectiveBuildConfig)
          } else {
            ""
          }
        val isArtifactFresh =
          latestVerifiedRecord != null &&
            currentSnapshotHash.isNotEmpty() &&
            latestVerifiedRecord.snapshotVersion == currentSnapshotHash &&
            !resolvedTabs.any { it.isDirty }

        val resolvedBuildStatus =
          buildSlice.activeStatus.let { active ->
            val artifactToShow = active.latestArtifact ?: latestVerifiedRecord
            active.copy(
              latestArtifact = artifactToShow,
              isArtifactUpToDateForSnapshot = isArtifactFresh,
            )
          }

        ProjectWorkspaceUiState(
          project = project,
          isLoading = loading,
          activeMode = mode,
          activeTab = tab,
          files = files,
          activity = activity,
          expandedFolders = expanded,
          openTabs = resolvedTabs,
          activeTabPath = resolvedActivePath,
          recentFilePaths = validRecent,
          selectedFile = activeTab?.file,
          editorContent = activeTab?.textFieldValue?.text.orEmpty(),
          savedEditorContent = activeTab?.savedContent.orEmpty(),
          isSavingFile =
            editor.isSavingFile || activeTab?.autosaveStatus?.phase == AutosavePhase.SAVING,
          autosaveStatus = activeTab?.autosaveStatus ?: AutosaveStatus(),
          fileSearchQuery = editor.fileSearchQuery,
          aiProviders = providerOptions,
          selectedAiProvider = selectedProvider,
          aiModelsForProvider = providerModels,
          selectedAiModel = selectedModel,
          conversations = aiSel.conversations,
          activeConversation = aiSel.activeConversation,
          aiMessages = aiRun.messages,
          changeSets = evaluatedChangeSets,
          aiPromptInput = aiRun.promptInput,
          includeActiveFileInContext = aiRun.includeActiveFile,
          attachedContextPaths = aiRun.attachedPaths,
          isAiSending = aiRun.isSending,
          generationStatus = aiRun.generationStatus,
          streamingAssistantText = aiRun.streamingText,
          liveToolTraces = aiRun.liveToolTraces,
          applyingChangeSetId = aiRun.applyingChangeSetId,
          applyingMessageId = aiRun.applyingMessageId,
          previewSession = previewSlice.session,
          previewConfig = previewSlice.config,
          buildCompatibilityReport = compatibilityReport,
          buildEnvironmentReport = buildSlice.envReport,
          buildConfig = effectiveBuildConfig,
          buildRunnerSettings = buildSlice.runnerSettings,
          activeBuildStatus = resolvedBuildStatus,
          buildHistory = buildSlice.records,
          gitState = gitMeta.first.gitState,
          gitCommits = gitMeta.first.commits,
          gitConflicts = gitMeta.first.conflicts,
          gitWorkingDiffs = gitMeta.first.workingDiffs,
          selectedGitCommitDetails = gitMeta.first.selectedCommitDetails,
          gitCompareDiffs = gitMeta.first.commitCompareDiffs,
          gitCompareLabel = gitMeta.first.commitCompareLabel,
          gitCommitMessageInput = gitMeta.first.commitMessageInput,
          gitAuthorSettings = gitMeta.second,
          githubSession = gitMeta.third,
          githubRepositories = gitMeta.first.githubRepositories,
          activeDevicePrompt = gitMeta.first.activeDevicePrompt,
          isGitBusy = gitMeta.first.isGitBusy,
          diagnosticsState = diagSnapshot,
          isDiagnosticsBusy =
            diagSnapshot.scanStatus == DiagnosticsScanStatus.SCANNING ||
              diagSnapshot.scanStatus == DiagnosticsScanStatus.RUNNING_TESTS,
        )
      }
      .combine(
        combine(
          providerService.providers,
          providerService.routingPolicy,
          providerService.requestHistory,
          combine(
            _selectedTaskType,
            _lastFailoverHops,
            _lastFailoverBanner,
            _lastTokenUsageRecord,
          ) { taskType, hops, banner, lastUsage ->
            listOf(taskType, hops, banner, lastUsage)
          },
        ) { providers, policy, history, extras ->
          listOf(providers, policy, history, extras)
        }
      ) { state, routingBundle ->
        @Suppress("UNCHECKED_CAST")
        val providers = routingBundle[0] as List<AIProvider>
        val policy = routingBundle[1] as RoutingPolicyConfig
        @Suppress("UNCHECKED_CAST")
        val history = routingBundle[2] as List<AiRequestHistoryRecord>
        @Suppress("UNCHECKED_CAST")
        val extras = routingBundle[3] as List<Any?>
        val taskType = extras[0] as WorkspaceTaskType
        @Suppress("UNCHECKED_CAST")
        val hops = extras[1] as List<FailoverHopRecord>
        val banner = extras[2] as String?
        val lastUsage = extras[3] as TokenUsageRecord?

        val includedCount =
          state.attachedContextPaths.size +
            (if (state.includeActiveFileInContext && state.selectedFile != null && !state.selectedFile.isDirectory) 1 else 0)
        val estimatedChars =
          state.aiPromptInput.length +
            (state.selectedFile?.takeIf { !it.isDirectory && state.includeActiveFileInContext }?.content?.length ?: 0)
        val classification =
          ModelRoutingEngine.classifyTask(
            prompt = state.aiPromptInput,
            requestedTaskType = taskType,
            estimatedPromptChars = estimatedChars,
            includedFileCount = includedCount,
            requiresWorkspaceTools = true,
            policy = policy,
          )
        val decision =
          ModelRoutingEngine.selectModel(
            providers = providers,
            policy = policy,
            taskClassification = classification,
            explicitManualConfigId = state.selectedAiModel?.configId ?: policy.preferredConfigId,
            explicitManualModelId = state.selectedAiModel?.modelId ?: policy.preferredModelId,
          )
        val projectId = state.project?.id
        val projectHistory =
          if (projectId == null) emptyList() else history.filter { it.projectId == projectId }
        val projectSummary = UsageTrackingService.aggregateUsage(history, policy, projectId)
        val globalSummary = UsageTrackingService.aggregateUsage(history, policy)

        state.copy(
          routingPolicy = policy,
          selectedTaskType = taskType,
          activeRoutingDecision = decision,
          lastFailoverHops = hops,
          lastFailoverBanner = banner,
          lastTokenUsageRecord = lastUsage,
          projectRequestHistory = projectHistory,
          projectUsageSummary = projectSummary,
          globalUsageSummary = globalSummary,
        )
      }
      .combine(workflowSliceFlow) { state, workflowSnapshot ->
        state.copy(workflowState = workflowSnapshot)
      }
      .combine(publishingSliceFlow) { state, pubSlice ->
        val project = state.project
        val support = project?.let { publishingEngine.determinePublishingSupport(it) }
        val effConfig = project?.let { publishingEngine.resolveEffectiveConfig(it, pubSlice.storedConfig) }
        state.copy(
          publishingSupport = support,
          publishingConfig = effConfig,
          hostingAccounts = pubSlice.accounts,
          envVariables = pubSlice.envVars,
          deployments = pubSlice.deployments,
          activeDeploymentStatus = pubSlice.activeDeployment,
          releases = pubSlice.releases,
          pwaReport = pubSlice.pwaReport,
          safetyReport = pubSlice.safetyReport,
          isPublishingBusy = pubSlice.isBusy,
        )
      }
      .combine(
        combine(
          _liveContextBudget,
          permissionEngine.pendingApprovals,
        ) { liveBudget, approvals ->
          liveBudget to approvals
        }
      ) { state, secPair ->
        val (liveBudget, allApprovals) = secPair
        val proj = state.project
        val candidate = state.activeRoutingDecision?.primaryCandidate
        val effModelId =
          candidate?.model?.modelId ?: state.selectedAiModel?.modelId ?: ""
        val effModelName =
          candidate?.model?.displayName ?: state.selectedAiModel?.modelDisplayName ?: effModelId
        val effWindow =
          candidate?.model?.contextWindowTokens ?: state.selectedAiModel?.contextWindowTokens
        val nativeTools =
          candidate?.let {
            it.config.adapterType.supportsNativeToolCalling &&
              (it.model.capabilities.isEmpty() ||
                com.example.domain.model.ModelCapability.TOOLS in it.model.capabilities)
          } ?: (state.selectedAiModel?.supportsNativeToolCalling ?: true)

        val computedBudget =
          if (state.isAiSending && liveBudget != null) {
            liveBudget
          } else if (
            liveBudget != null &&
              state.aiPromptInput.isBlank() &&
              (effModelId.isBlank() || liveBudget.modelId == effModelId)
          ) {
            liveBudget
          } else if (proj != null) {
            val includedPaths = buildSet {
              val sel = state.selectedFile
              if (state.includeActiveFileInContext && sel != null && !sel.isDirectory) {
                add(sel.path)
              }
              addAll(state.attachedContextPaths)
            }
            val unsaved = currentUnsavedMap(state)
            val previewMessages =
              if (state.aiPromptInput.isNotBlank()) {
                state.aiMessages +
                  ProjectAiMessage(
                    id = "draft_preview",
                    projectId = proj.id,
                    conversationId = state.activeConversation?.id ?: "",
                    role = ProjectAiRole.USER,
                    content = state.aiPromptInput,
                    createdAtEpochMs = System.currentTimeMillis(),
                  )
              } else {
                state.aiMessages
              }
            ContextBudgetManager.prepareAndFitBudget(
              config =
                ProjectConfigSnapshot(
                  projectId = proj.id,
                  name = proj.name,
                  description = proj.description,
                  type = proj.type,
                  framework = proj.framework,
                  runtime = proj.runtime,
                  buildTarget = proj.buildTarget,
                  buildCompatibility = proj.buildCompatibility,
                  status = proj.status,
                  archived = proj.archived,
                  category = proj.category,
                  activeBranch = state.gitState.currentBranch,
                  fileCount = state.files.count { !it.isDirectory },
                  directoryCount = state.files.count { it.isDirectory },
                ),
              allFiles = state.files,
              explicitIncludedPaths = includedPaths,
              unsavedOverrides = unsaved,
              conversationHistory = previewMessages,
              nativeToolsEnabled = nativeTools,
              tools =
                if (nativeTools) {
                  WorkspaceAiOrchestrator.defaultToolSpecs() +
                    toolGateway.listMcpToolSpecsForProject(proj.id)
                } else {
                  emptyList()
                },
              modelId = effModelId,
              modelDisplayName = effModelName.ifBlank { "Selected Model" },
              configuredContextWindowTokens = effWindow,
            ).breakdown
          } else {
            null
          }

        val scopedApprovals =
          allApprovals.filter { req -> req.projectId == null || req.projectId == proj?.id }

        state.copy(
          contextBudget = computedBudget,
          pendingApprovals = scopedApprovals,
        )
      }
      .combine(
        combine(
          installedSkillsFlow,
          skillAssignmentsFlow,
          _selectedWorkspaceSkillIds,
          _lastActiveSkillSlugs,
        ) { skills, assignments, selectedIds, activeSlugs ->
          listOf(skills, assignments, selectedIds, activeSlugs)
        }
      ) { state, skillBundle ->
        @Suppress("UNCHECKED_CAST")
        val allSkills = skillBundle[0] as List<com.example.domain.model.InstalledSkill>
        @Suppress("UNCHECKED_CAST")
        val allAssignments = skillBundle[1] as List<SkillAssignment>
        @Suppress("UNCHECKED_CAST")
        val selectedIds = skillBundle[2] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val activeSlugs = skillBundle[3] as List<String>
        val pid = state.project?.id
        val projAssigned =
          if (pid == null) emptySet()
          else {
            allAssignments
              .filter { it.enabled && it.scope == SkillAssignmentScope.PROJECT && it.targetId == pid }
              .map { it.skillId }
              .toSet()
          }
        state.copy(
          installedSkills = allSkills,
          projectAssignedSkillIds = projAssigned,
          selectedWorkspaceSkillIds = selectedIds,
          lastActiveSkillSlugs = activeSlugs,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProjectWorkspaceUiState(),
      )

  fun toggleWorkspaceSkillSelection(skillId: String) {
    val cur = _selectedWorkspaceSkillIds.value
    _selectedWorkspaceSkillIds.value =
      if (skillId in cur) cur - skillId else cur + skillId
  }

  fun toggleProjectSkillAssignment(skillId: String) {
    val repo = skillRepository ?: return
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val existing =
        repo.getAssignmentsForSkill(skillId).firstOrNull {
          it.scope == SkillAssignmentScope.PROJECT && it.targetId == pid
        }
      if (existing != null) {
        repo.deleteAssignment(existing.id)
        _selectedWorkspaceSkillIds.value = _selectedWorkspaceSkillIds.value - skillId
      } else {
        repo.saveAssignment(
          SkillAssignment(
            id = "sasgn_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            skillId = skillId,
            scope = SkillAssignmentScope.PROJECT,
            targetId = pid,
            priority = 10,
            enabled = true,
            autoActivate = true,
            assignedAtEpochMs = System.currentTimeMillis(),
          )
        )
      }
    }
  }

  fun approvePendingAction(
    requestId: String,
    allowForProject: Boolean = false,
  ) {
    viewModelScope.launch {
      permissionEngine.respondToApproval(
        requestId = requestId,
        approved = true,
        allowForProject = allowForProject,
      )
    }
  }

  fun denyPendingAction(requestId: String) {
    viewModelScope.launch {
      permissionEngine.respondToApproval(
        requestId = requestId,
        approved = false,
        allowForProject = false,
      )
    }
  }

  fun bindProject(
    projectId: String,
    initialTab: WorkspaceTab = WorkspaceTab.FILES,
  ) {
    if (_projectId.value != projectId) {
      activeGenerationJob?.cancel()
      activeGenerationJob = null
      activeDiagnosticsJob?.cancel()
      activeDiagnosticsJob = null
      activeWorkflowJob?.cancel()
      activeWorkflowJob = null
      autosaveJobs.values.forEach { it.cancel() }
      autosaveJobs.clear()
      _projectId.value = projectId
      _activeMode.value = WorkspaceMode.MANUAL
      _activeTab.value = initialTab
      _workflowSubTab.value = AiAssistSubTab.CHAT
      _selectedWorkflowId.value = null
      _workflowPlannerInput.value = ""
      _isPlanningWorkflow.value = false
      _isExecutingWorkflow.value = false
      _activeWorkflowTaskId.value = null
      _activeWorkflowProgressDetail.value = null
      _workflowStatusBanner.value = null
      _expandedFolders.value = emptySet()
      _openTabs.value = emptyList()
      _activeTabPath.value = null
      _recentFilePaths.value = emptyList()
      _isSavingFile.value = false
      _fileSearchQuery.value = ""
      _activeConversationId.value = AUTO_SELECT_CONVERSATION
      _lastFailoverHops.value = emptyList()
      _lastFailoverBanner.value = null
      _lastTokenUsageRecord.value = null
      _liveContextBudget.value = null
      _aiPromptInput.value = ""
      _attachedContextPaths.value = emptySet()
      _isAiSending.value = false
      _streamingAssistantText.value = ""
      _liveToolTraces.value = emptyList()
      _generationStatus.value = ModelGenerationStatus()
      _diagnosticsScanStatus.value = DiagnosticsScanStatus.IDLE
      _activeDiagnosticRun.value = null
      _selectedDiagnosticHistoryId.value = null
      _diagnosticsSeverityFilter.value = null
      _diagnosticsCategoryFilter.value = null
      _detectedTestFrameworks.value = emptyList()
      _diagnosticsStatusMessage.value =
        "Run Diagnostics to analyze syntax, imports, dependencies, build readiness, runtime errors, and automated checks."
      viewModelScope.launch {
        projectService.openProject(projectId)
        buildManager.refreshEnvironment()
        gitController.refresh(projectId)
        val recovered = workflowExecutionEngine.reconcileInterruptedWorkflows(projectId)
        if (recovered > 0) {
          _workflowStatusBanner.value =
            "$recovered interrupted workflow(s) marked for safe recovery."
        }
      }
    } else if (initialTab != WorkspaceTab.FILES) {
      _activeMode.value = WorkspaceMode.MANUAL
      _activeTab.value = initialTab
      if (initialTab == WorkspaceTab.GIT) {
        viewModelScope.launch {
          gitController.refresh(projectId, uiState.value.dirtyTabPaths)
        }
      }
    }
  }

  fun selectMode(mode: WorkspaceMode) {
    _activeMode.value = mode
  }

  fun selectTab(tab: WorkspaceTab) {
    _activeMode.value = WorkspaceMode.MANUAL
    _activeTab.value = tab
    if (tab == WorkspaceTab.GIT) {
      val pid = _projectId.value ?: return
      viewModelScope.launch { gitController.refresh(pid, uiState.value.dirtyTabPaths) }
    } else if (tab == WorkspaceTab.PUBLISH) {
      refreshPublishingInspection()
    }
  }

  fun runPreview(onResult: (ProjectOperationResult<PreviewSessionSnapshot>) -> Unit = {}) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      val cfg = projectService.getPreviewConfig(project.id)
      val latestFiles = projectService.fileService.projectDirectory(project.id).let { state.files }
      val result =
        previewManager.startPreview(
          project = project,
          files = latestFiles,
          config = cfg,
          hasUnsavedEditorEdits = state.anyTabHasUnsavedChanges,
        )
      if (result.state == PreviewLifecycleState.RUNNING) {
        onResult(ProjectOperationResult.Success(result))
      } else {
        onResult(ProjectOperationResult.Error(result.statusMessage))
      }
    }
  }

  fun stopPreview() {
    val project = uiState.value.project ?: return
    viewModelScope.launch {
      val cfg = projectService.getPreviewConfig(project.id)
      previewManager.stopPreview(project.id, cfg)
    }
  }

  fun reloadPreview(onResult: (ProjectOperationResult<PreviewSessionSnapshot>) -> Unit = {}) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      val cfg = projectService.getPreviewConfig(project.id)
      val result =
        previewManager.reloadPreview(
          project = project,
          files = state.files,
          config = cfg,
          hasUnsavedEditorEdits = state.anyTabHasUnsavedChanges,
        )
      if (result.state == PreviewLifecycleState.RUNNING) {
        onResult(ProjectOperationResult.Success(result))
      } else {
        onResult(ProjectOperationResult.Error(result.statusMessage))
      }
    }
  }

  fun inspectOrAttemptDependencyInstall(onResult: (ProjectOperationResult<String>) -> Unit = {}) {
    val state = uiState.value
    val project = state.project ?: return
    val report = state.previewSession.dependencyReport
    viewModelScope.launch {
      if (report == null || report.items.isEmpty()) {
        previewManager.synchronizeWorkspace(
          project = project,
          files = state.files,
          config = projectService.getPreviewConfig(project.id),
          hasUnsavedEditorEdits = state.anyTabHasUnsavedChanges,
        )
        onResult(ProjectOperationResult.Success("Workspace configuration inspected; no missing packages."))
      } else if (report.missingCount == 0) {
        onResult(ProjectOperationResult.Success(report.summary))
      } else {
        val message =
          "Controlled install unavailable in Android sandbox: ${report.missingCount} missing package(s) in ${report.manifestPath ?: "manifest"}. Build dist/ output or satisfy local modules without modifying lockfiles."
        previewManager.appendDiagnostic(
          project.id,
          RuntimeDiagnostic(
            id = UUID.randomUUID().toString(),
            severity = RuntimeDiagnosticSeverity.WARNING,
            category = RuntimeDiagnosticCategory.MISSING_DEPENDENCY,
            message = message,
            filePath = report.manifestPath,
            lineNumber = 1,
          ),
        )
        onResult(ProjectOperationResult.Error(message))
      }
    }
  }

  fun setPreviewEntryOverride(entryPath: String?) {
    val pid = _projectId.value ?: return
    val cleaned = entryPath?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() }
    viewModelScope.launch {
      val current = projectService.getPreviewConfig(pid)
      val updated = current.copy(entryPathOverride = cleaned, updatedAtEpochMs = System.currentTimeMillis())
      projectService.savePreviewConfig(updated)
    }
  }

  fun setPreviewRequestedPort(port: Int?) {
    val pid = _projectId.value ?: return
    val normalized = port?.takeIf { it in 1024..65535 }
    viewModelScope.launch {
      val current = projectService.getPreviewConfig(pid)
      val updated = current.copy(requestedPort = normalized, updatedAtEpochMs = System.currentTimeMillis())
      projectService.savePreviewConfig(updated)
    }
  }

  fun setPreviewAutoReload(enabled: Boolean) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val current = projectService.getPreviewConfig(pid)
      val updated = current.copy(autoReloadEnabled = enabled, updatedAtEpochMs = System.currentTimeMillis())
      projectService.savePreviewConfig(updated)
    }
  }

  fun setPreviewViewportPreset(preset: PreviewViewportPreset) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val current = projectService.getPreviewConfig(pid)
      val updated = current.copy(viewportPreset = preset, updatedAtEpochMs = System.currentTimeMillis())
      projectService.savePreviewConfig(updated)
    }
  }

  fun reportPreviewWebDiagnostic(
    severity: RuntimeDiagnosticSeverity,
    category: RuntimeDiagnosticCategory,
    message: String,
    filePath: String? = null,
    lineNumber: Int? = null,
  ) {
    val pid = _projectId.value ?: return
    previewManager.appendDiagnostic(
      projectId = pid,
      diagnostic =
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = severity,
          category = category,
          message = message,
          filePath = filePath,
          lineNumber = lineNumber,
        ),
    )
  }

  fun clearPreviewDiagnostics() {
    val pid = _projectId.value ?: return
    previewManager.clearDiagnostics(pid)
  }

  override fun onCleared() {
    super.onCleared()
    previewManager.stopAll()
  }

  fun toggleFolder(path: String) {
    val current = _expandedFolders.value
    _expandedFolders.value = if (path in current) current - path else current + path
  }

  fun selectEditorTab(path: String) {
    val existing = _openTabs.value.firstOrNull { it.path == path } ?: return
    _activeTabPath.value = existing.path
    recordRecentFile(existing.path)
    expandParents(existing.path)
  }

  /**
   * Closes an open editor tab.
   * Returns true if closed immediately, or false if the tab has unsaved edits and needs confirmation.
   */
  fun closeEditorTab(path: String, forceDiscard: Boolean = false): Boolean {
    val target = _openTabs.value.firstOrNull { it.path == path } ?: return true
    if (target.isDirty && !forceDiscard) {
      return false
    }
    autosaveJobs.remove(path)?.cancel()
    val updated = _openTabs.value.filterNot { it.path == path }
    val idx = _openTabs.value.indexOfFirst { it.path == path }
    _openTabs.value = updated
    if (_activeTabPath.value == path) {
      _activeTabPath.value =
        updated.getOrNull(idx.coerceAtMost(updated.lastIndex))?.path
    }
    return true
  }

  fun saveAndCloseTab(
    path: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit = {},
  ) {
    saveTab(path = path, isAutosave = false, forceOverwrite = false) { res ->
      if (res is ProjectOperationResult.Success) {
        closeEditorTab(path, forceDiscard = true)
      }
      onResult(res)
    }
  }

  fun selectFile(file: ProjectFile?) {
    if (file == null) {
      _activeTabPath.value = null
      return
    }
    if (file.isDirectory) {
      toggleFolder(file.path)
      return
    }
    val existingTab = _openTabs.value.firstOrNull { it.path == file.path }
    if (existingTab != null) {
      _activeTabPath.value = existingTab.path
      recordRecentFile(existingTab.path)
      expandParents(existingTab.path)
      return
    }

    val pid = _projectId.value ?: return
    viewModelScope.launch {
      when (val res = projectService.fileService.readFile(pid, file.path)) {
        is ProjectOperationResult.Success -> openOrFocusLoadedFile(res.data)
        is ProjectOperationResult.Error -> openOrFocusLoadedFile(file)
      }
    }
  }

  fun openFileByPath(relativePath: String) {
    openFileAtLine(relativePath = relativePath, lineNumber = 1, columnNumber = 1)
  }

  fun openFileAtLine(
    relativePath: String,
    lineNumber: Int = 1,
    columnNumber: Int = 1,
  ) {
    val pid = _projectId.value ?: return
    val cleanedPath = relativePath.trim().trimStart('/')
    if (cleanedPath.isEmpty()) return

    _activeMode.value = WorkspaceMode.MANUAL
    _activeTab.value = WorkspaceTab.FILES
    expandParents(cleanedPath)

    val existingTab = _openTabs.value.firstOrNull { it.path == cleanedPath }
    if (existingTab != null) {
      val offset = offsetForLineColumn(existingTab.textFieldValue.text, lineNumber, columnNumber)
      updateTab(cleanedPath) { tab ->
        tab.copy(
          textFieldValue = tab.textFieldValue.copy(selection = TextRange(offset)),
          foldedStartLines = emptySet(),
        )
      }
      _activeTabPath.value = existingTab.path
      recordRecentFile(existingTab.path)
      return
    }

    viewModelScope.launch {
      when (val res = projectService.fileService.readFile(pid, cleanedPath)) {
        is ProjectOperationResult.Success ->
          openOrFocusLoadedFile(res.data, targetLine = lineNumber, targetColumn = columnNumber)
        is ProjectOperationResult.Error -> Unit
      }
    }
  }

  private fun openOrFocusLoadedFile(
    loaded: ProjectFile,
    targetLine: Int = 1,
    targetColumn: Int = 1,
  ) {
    val existing = _openTabs.value.firstOrNull { it.path == loaded.path }
    if (existing != null) {
      if (targetLine > 1 || targetColumn > 1) {
        val offset = offsetForLineColumn(existing.textFieldValue.text, targetLine, targetColumn)
        updateTab(existing.path) { tab ->
          tab.copy(
            textFieldValue = tab.textFieldValue.copy(selection = TextRange(offset)),
            foldedStartLines = emptySet(),
          )
        }
      }
      _activeTabPath.value = existing.path
      recordRecentFile(loaded.path)
      expandParents(loaded.path)
      return
    }
    val text = loaded.content.orEmpty()
    val initialOffset =
      if (targetLine > 1 || targetColumn > 1) offsetForLineColumn(text, targetLine, targetColumn)
      else 0
    val newTab =
      OpenEditorTab(
        file = loaded,
        textFieldValue = TextFieldValue(text = text, selection = TextRange(initialOffset)),
        savedContent = text,
        diskSyncedAtEpochMs = loaded.updatedAtEpochMs,
      )
    val currentTabs = _openTabs.value
    val nextTabs =
      if (currentTabs.size >= MAX_OPEN_TABS) {
        val evictCandidate = currentTabs.firstOrNull { !it.isDirty }
        if (evictCandidate != null) (currentTabs - evictCandidate) + newTab
        else currentTabs + newTab
      } else {
        currentTabs + newTab
      }
    _openTabs.value = nextTabs
    _activeTabPath.value = loaded.path
    recordRecentFile(loaded.path)
    expandParents(loaded.path)
  }

  private fun offsetForLineColumn(text: String, lineNumber: Int, columnNumber: Int): Int {
    if (text.isEmpty()) return 0
    val starts = CodeEditorTransform.lineStartOffsets(text)
    val lineIdx = (lineNumber - 1).coerceIn(0, starts.lastIndex)
    val lineStart = starts[lineIdx]
    val lineEnd =
      if (lineIdx + 1 < starts.size) (starts[lineIdx + 1] - 1).coerceAtLeast(lineStart)
      else text.length
    val colOffset = (columnNumber - 1).coerceAtLeast(0)
    return (lineStart + colOffset).coerceIn(lineStart, lineEnd)
  }

  private fun recordRecentFile(path: String) {
    _recentFilePaths.value =
      listOf(path) + _recentFilePaths.value.filterNot { it == path }.take(MAX_RECENT_FILES - 1)
  }

  fun onEditorContentChange(newContent: String) {
    val active = activeTabOrNull() ?: return
    val oldText = active.textFieldValue.text
    if (oldText == newContent) return
    val nextSel = newContent.length
    onEditorTextFieldValueChange(
      rawNext = TextFieldValue(text = newContent, selection = TextRange(nextSel)),
      applySmartTransforms = false,
      forceUndoBoundary = true,
    )
  }

  fun onEditorTextFieldValueChange(
    rawNext: TextFieldValue,
    applySmartTransforms: Boolean = true,
    forceUndoBoundary: Boolean = false,
  ) {
    val active = activeTabOrNull() ?: return
    val previous = active.textFieldValue

    val transformed =
      if (applySmartTransforms) CodeEditorTransform.applySmartEdit(previous, rawNext)
      else rawNext

    if (transformed == previous) return

    val textChanged = transformed.text != previous.text
    val now = System.currentTimeMillis()
    val nextHistory =
      if (textChanged) {
        active.undoHistory.recordEdit(previous, transformed, now, forceBoundary = forceUndoBoundary)
      } else {
        active.undoHistory
      }

    val isDirtyAfterEdit = transformed.text != active.savedContent
    val nextStatus =
      if (!textChanged) active.autosaveStatus
      else if (isDirtyAfterEdit) AutosaveStatus(AutosavePhase.PENDING, "Unsaved edits", now)
      else AutosaveStatus(AutosavePhase.IDLE, null, now)

    updateTab(active.path) { tab ->
      tab.copy(
        textFieldValue = transformed,
        undoHistory = nextHistory,
        autosaveStatus = nextStatus,
      )
    }

    if (textChanged && isDirtyAfterEdit) {
      scheduleDebouncedAutosave(active.path)
    } else if (textChanged && !isDirtyAfterEdit) {
      autosaveJobs.remove(active.path)?.cancel()
    }
  }

  fun replaceActiveTabText(
    newText: String,
    newSelection: TextRange,
    forceUndoBoundary: Boolean = true,
  ) {
    onEditorTextFieldValueChange(
      rawNext = TextFieldValue(text = newText, selection = newSelection),
      applySmartTransforms = false,
      forceUndoBoundary = forceUndoBoundary,
    )
  }

  fun applyEditorSnippet(
    snippet: String,
    cursorOffsetWithinSnippet: Int = snippet.length,
  ) {
    val active = activeTabOrNull() ?: return
    val updated = CodeEditorTransform.insertSnippet(active.textFieldValue, snippet, cursorOffsetWithinSnippet)
    onEditorTextFieldValueChange(
      rawNext = updated,
      applySmartTransforms = false,
      forceUndoBoundary = true,
    )
  }

  fun indentActiveSelection() {
    val active = activeTabOrNull() ?: return
    val updated = CodeEditorTransform.indentSelection(active.textFieldValue)
    onEditorTextFieldValueChange(updated, applySmartTransforms = false, forceUndoBoundary = true)
  }

  fun outdentActiveSelection() {
    val active = activeTabOrNull() ?: return
    val updated = CodeEditorTransform.outdentSelection(active.textFieldValue)
    onEditorTextFieldValueChange(updated, applySmartTransforms = false, forceUndoBoundary = true)
  }

  fun selectAllActiveTab() {
    val active = activeTabOrNull() ?: return
    val selected = CodeEditorTransform.selectAll(active.textFieldValue)
    updateTab(active.path) { it.copy(textFieldValue = selected) }
  }

  fun undoActiveTab(): Boolean {
    val active = activeTabOrNull() ?: return false
    val (restoredValue, nextHistory) = active.undoHistory.undo(active.textFieldValue) ?: return false
    applyHistoryTransition(active, restoredValue, nextHistory)
    return true
  }

  fun redoActiveTab(): Boolean {
    val active = activeTabOrNull() ?: return false
    val (restoredValue, nextHistory) = active.undoHistory.redo(active.textFieldValue) ?: return false
    applyHistoryTransition(active, restoredValue, nextHistory)
    return true
  }

  private fun applyHistoryTransition(
    active: OpenEditorTab,
    restoredValue: TextFieldValue,
    nextHistory: EditorUndoHistory,
  ) {
    val isDirty = restoredValue.text != active.savedContent
    val now = System.currentTimeMillis()
    updateTab(active.path) { tab ->
      tab.copy(
        textFieldValue = restoredValue,
        undoHistory = nextHistory,
        autosaveStatus =
          if (isDirty) AutosaveStatus(AutosavePhase.PENDING, "Unsaved edits", now)
          else AutosaveStatus(AutosavePhase.IDLE, null, now),
      )
    }
    if (isDirty) {
      scheduleDebouncedAutosave(active.path)
    } else {
      autosaveJobs.remove(active.path)?.cancel()
    }
  }

  fun toggleFoldBlock(startLine: Int) {
    val active = activeTabOrNull() ?: return
    val nextFolds =
      if (startLine in active.foldedStartLines) active.foldedStartLines - startLine
      else active.foldedStartLines + startLine
    updateTab(active.path) { it.copy(foldedStartLines = nextFolds) }
  }

  fun expandAllFolds() {
    val active = activeTabOrNull() ?: return
    if (active.foldedStartLines.isEmpty()) return
    updateTab(active.path) { it.copy(foldedStartLines = emptySet()) }
  }

  fun discardSelectedFileChanges() {
    val path = _activeTabPath.value ?: return
    discardTabChanges(path)
  }

  fun discardTabChanges(path: String) {
    autosaveJobs.remove(path)?.cancel()
    updateTab(path) { tab ->
      tab.copy(
        textFieldValue = TextFieldValue(tab.savedContent, TextRange(0)),
        autosaveStatus = AutosaveStatus(AutosavePhase.IDLE, null, System.currentTimeMillis()),
        externalConflictMessage = null,
      )
    }
  }

  fun reloadTabFromDisk(
    path: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    autosaveJobs.remove(path)?.cancel()
    viewModelScope.launch {
      when (val res = projectService.fileService.readFile(pid, path)) {
        is ProjectOperationResult.Success -> {
          val disk = res.data
          val content = disk.content.orEmpty()
          updateTab(path) { tab ->
            val clamped = tab.textFieldValue.selection.start.coerceIn(0, content.length)
            tab.copy(
              file = disk,
              textFieldValue = TextFieldValue(content, TextRange(clamped)),
              savedContent = content,
              diskSyncedAtEpochMs = disk.updatedAtEpochMs,
              autosaveStatus = AutosaveStatus(AutosavePhase.IDLE, "Reloaded from disk", System.currentTimeMillis()),
              externalConflictMessage = null,
            )
          }
          onResult(res)
        }
        is ProjectOperationResult.Error -> onResult(res)
      }
    }
  }

  fun saveSelectedFile(
    forceOverwrite: Boolean = false,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit,
  ) {
    val path = _activeTabPath.value ?: return
    saveTab(path = path, isAutosave = false, forceOverwrite = forceOverwrite, onResult = onResult)
  }

  fun saveTab(
    path: String,
    isAutosave: Boolean = false,
    forceOverwrite: Boolean = false,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    val tab = _openTabs.value.firstOrNull { it.path == path } ?: return
    autosaveJobs.remove(path)?.cancel()

    val contentToSave = tab.textFieldValue.text
    if (contentToSave == tab.savedContent && tab.autosaveStatus.phase != AutosavePhase.ERROR) {
      updateTab(path) {
        it.copy(autosaveStatus = AutosaveStatus(AutosavePhase.SAVED, "Saved", System.currentTimeMillis()))
      }
      onResult(ProjectOperationResult.Success(tab.file))
      return
    }

    viewModelScope.launch {
      if (!isAutosave) _isSavingFile.value = true
      updateTab(path) {
        it.copy(autosaveStatus = AutosaveStatus(AutosavePhase.SAVING, "Saving…", System.currentTimeMillis()))
      }

      // Check for external disk modification before clobbering
      if (!forceOverwrite) {
        val currentDisk = projectService.fileService.readFile(pid, path)
        if (currentDisk is ProjectOperationResult.Success) {
          val diskFile = currentDisk.data
          val diskContent = diskFile.content.orEmpty()
          if (diskFile.updatedAtEpochMs > tab.diskSyncedAtEpochMs && diskContent != tab.savedContent) {
            if (!isAutosave) _isSavingFile.value = false
            val conflictMsg =
              "Disk version changed externally. Review or choose Overwrite Save."
            updateTab(path) {
              it.copy(
                externalConflictMessage = conflictMsg,
                autosaveStatus = AutosaveStatus(AutosavePhase.ERROR, conflictMsg, System.currentTimeMillis()),
              )
            }
            onResult(ProjectOperationResult.Error(conflictMsg))
            return@launch
          }
        }
      }

      val res =
        projectService.fileService.writeFile(
          projectId = pid,
          relativePath = path,
          content = contentToSave,
          recordActivity = !isAutosave,
        )
      if (!isAutosave) _isSavingFile.value = false

      when (res) {
        is ProjectOperationResult.Success -> {
          val savedFile = res.data
          val now = System.currentTimeMillis()
          updateTab(path) { current ->
            val stillMatchesSaved = current.textFieldValue.text == contentToSave
            current.copy(
              file = savedFile,
              savedContent = contentToSave,
              diskSyncedAtEpochMs = savedFile.updatedAtEpochMs,
              externalConflictMessage = null,
              autosaveStatus =
                if (stillMatchesSaved) {
                  AutosaveStatus(
                    phase = AutosavePhase.SAVED,
                    message = if (isAutosave) "Autosaved" else "Saved",
                    updatedAtEpochMs = now,
                  )
                } else {
                  AutosaveStatus(AutosavePhase.PENDING, "Unsaved edits", now)
                },
            )
          }
          onResult(res)
        }
        is ProjectOperationResult.Error -> {
          // Preserve unsaved edits strictly on error
          updateTab(path) {
            it.copy(
              autosaveStatus =
                AutosaveStatus(
                  phase = AutosavePhase.ERROR,
                  message = res.message,
                  updatedAtEpochMs = System.currentTimeMillis(),
                ),
            )
          }
          onResult(res)
        }
      }
    }
  }

  private fun scheduleDebouncedAutosave(path: String) {
    val pid = _projectId.value ?: return
    autosaveJobs.remove(path)?.cancel()
    autosaveJobs[path] =
      viewModelScope.launch {
        delay(autosaveDelayMs)
        if (_projectId.value != pid) return@launch
        val current = _openTabs.value.firstOrNull { it.path == path } ?: return@launch
        if (current.isDirty && current.externalConflictMessage == null) {
          saveTab(path = path, isAutosave = true, forceOverwrite = false)
        }
      }
  }

  fun onFileSearchQueryChange(query: String) {
    _fileSearchQuery.value = query
  }

  fun createFile(
    relativePath: String,
    content: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_isBusy.value) return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.fileService.createFile(pid, relativePath, content)
      _isBusy.value = false
      if (res is ProjectOperationResult.Success) {
        expandParents(relativePath)
        openOrFocusLoadedFile(res.data.copy(content = content))
      }
      onResult(res)
    }
  }

  fun createDirectory(
    relativePath: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_isBusy.value) return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.fileService.createDirectory(pid, relativePath)
      _isBusy.value = false
      if (res is ProjectOperationResult.Success) {
        expandParents(relativePath)
      }
      onResult(res)
    }
  }

  fun renameFileOrFolder(
    oldPath: String,
    newName: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_isBusy.value) return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.fileService.renameFile(pid, oldPath, newName)
      _isBusy.value = false
      if (res is ProjectOperationResult.Success) {
        migratePathsAfterMoveOrRename(oldPath, res.data)
      }
      onResult(res)
    }
  }

  fun moveFileOrFolder(
    sourcePath: String,
    targetPath: String,
    onResult: (ProjectOperationResult<ProjectFile>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_isBusy.value) return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.fileService.moveFile(pid, sourcePath, targetPath)
      _isBusy.value = false
      if (res is ProjectOperationResult.Success) {
        migratePathsAfterMoveOrRename(sourcePath, res.data)
      }
      onResult(res)
    }
  }

  private fun migratePathsAfterMoveOrRename(oldPath: String, movedEntry: ProjectFile) {
    val newPath = movedEntry.path
    autosaveJobs.remove(oldPath)?.let { job ->
      autosaveJobs[newPath] = job
    }
    _openTabs.value =
      _openTabs.value.map { tab ->
        when {
          tab.path == oldPath ->
            tab.copy(file = movedEntry.copy(content = tab.textFieldValue.text))
          movedEntry.isDirectory && tab.path.startsWith("$oldPath/") -> {
            val migrated = newPath + tab.path.removePrefix(oldPath)
            val newName = migrated.substringAfterLast('/')
            tab.copy(
              file = tab.file.copy(path = migrated, name = newName),
            )
          }
          else -> tab
        }
      }
    _activeTabPath.value?.let { active ->
      when {
        active == oldPath -> _activeTabPath.value = newPath
        movedEntry.isDirectory && active.startsWith("$oldPath/") ->
          _activeTabPath.value = newPath + active.removePrefix(oldPath)
      }
    }
    _recentFilePaths.value =
      _recentFilePaths.value.map { recent ->
        when {
          recent == oldPath -> newPath
          movedEntry.isDirectory && recent.startsWith("$oldPath/") ->
            newPath + recent.removePrefix(oldPath)
          else -> recent
        }
      }
    _attachedContextPaths.value =
      _attachedContextPaths.value
        .map { attached ->
          when {
            attached == oldPath -> newPath
            movedEntry.isDirectory && attached.startsWith("$oldPath/") ->
              newPath + attached.removePrefix(oldPath)
            else -> attached
          }
        }
        .toSet()
    expandParents(newPath)
  }

  fun deleteFile(
    relativePath: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_isBusy.value) return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.fileService.deleteFile(pid, relativePath)
      _isBusy.value = false
      if (res is ProjectOperationResult.Success) {
        val removed =
          _openTabs.value.filter { it.path == relativePath || it.path.startsWith("$relativePath/") }
        removed.forEach { autosaveJobs.remove(it.path)?.cancel() }
        val remaining =
          _openTabs.value.filterNot { it.path == relativePath || it.path.startsWith("$relativePath/") }
        _openTabs.value = remaining
        val active = _activeTabPath.value
        if (active == relativePath || active?.startsWith("$relativePath/") == true) {
          _activeTabPath.value = remaining.lastOrNull()?.path
        }
        _recentFilePaths.value =
          _recentFilePaths.value.filterNot { it == relativePath || it.startsWith("$relativePath/") }
        _attachedContextPaths.value =
          _attachedContextPaths.value
            .filterNot { it == relativePath || it.startsWith("$relativePath/") }
            .toSet()
      }
      onResult(res)
    }
  }

  fun selectAiProvider(providerOption: AiProviderOption) {
    _selectedProviderId.value = providerOption.providerId
    _selectedModelKey.value = null
    val activeConv = uiState.value.activeConversation
    if (activeConv != null) {
      viewModelScope.launch {
        projectService.updateConversationBinding(
          conversationId = activeConv.id,
          providerId = providerOption.providerId,
          configId = null,
          modelId = null,
        )
      }
    }
  }

  fun selectAiModel(modelOption: AiModelOption) {
    _selectedProviderId.value = modelOption.providerId
    _selectedModelKey.value = modelOption.key
    val activeConv = uiState.value.activeConversation
    viewModelScope.launch {
      if (activeConv != null) {
        projectService.updateConversationBinding(
          conversationId = activeConv.id,
          providerId = modelOption.providerId,
          configId = modelOption.configId,
          modelId = modelOption.modelId,
        )
      }
      val policy = providerService.getRoutingPolicy()
      if (policy.routingMode == ModelRoutingMode.MANUAL) {
        providerService.saveRoutingPolicy(
          policy.copy(
            preferredConfigId = modelOption.configId,
            preferredModelId = modelOption.modelId,
          )
        )
      }
    }
  }

  fun setRoutingMode(mode: ModelRoutingMode) {
    val current = uiState.value
    viewModelScope.launch {
      val policy = providerService.getRoutingPolicy()
      val updated =
        if (mode == ModelRoutingMode.MANUAL) {
          policy.copy(
            routingMode = mode,
            preferredConfigId = current.selectedAiModel?.configId ?: policy.preferredConfigId,
            preferredModelId = current.selectedAiModel?.modelId ?: policy.preferredModelId,
          )
        } else {
          policy.copy(routingMode = mode)
        }
      providerService.saveRoutingPolicy(updated)
    }
  }

  fun selectTaskType(taskType: WorkspaceTaskType) {
    _selectedTaskType.value = taskType
  }

  fun dismissFailoverBanner() {
    _lastFailoverBanner.value = null
  }

  fun clearProjectRequestHistory() {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      providerService.clearRequestHistory(pid)
    }
  }

  fun createConversation(
    title: String? = null,
    onResult: (ProjectOperationResult<ProjectAiConversation>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    val current = uiState.value
    viewModelScope.launch {
      val res =
        projectService.createConversation(
          projectId = pid,
          title = title,
          selectedProviderId = current.selectedAiProvider?.providerId,
          selectedConfigId = current.selectedAiModel?.configId,
          selectedModelId = current.selectedAiModel?.modelId,
        )
      if (res is ProjectOperationResult.Success) {
        _activeConversationId.value = res.data.id
      }
      onResult(res)
    }
  }

  fun selectConversation(conversation: ProjectAiConversation) {
    _activeConversationId.value = conversation.id
    if (!conversation.selectedProviderId.isNullOrBlank()) {
      _selectedProviderId.value = conversation.selectedProviderId
    }
    if (!conversation.selectedConfigId.isNullOrBlank() &&
      !conversation.selectedModelId.isNullOrBlank()
    ) {
      _selectedModelKey.value = "${conversation.selectedConfigId}::${conversation.selectedModelId}"
    }
  }

  fun closeActiveConversation() {
    _activeConversationId.value = null
  }

  fun renameConversation(
    conversationId: String,
    newTitle: String,
    onResult: (ProjectOperationResult<ProjectAiConversation>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = projectService.renameConversation(conversationId, newTitle)
      onResult(res)
    }
  }

  fun deleteConversation(
    conversationId: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val remaining = uiState.value.conversations.filterNot { it.id == conversationId }
      if (_activeConversationId.value == conversationId ||
        uiState.value.activeConversation?.id == conversationId
      ) {
        _activeConversationId.value = remaining.firstOrNull()?.id
      }
      val res = projectService.deleteConversation(conversationId)
      onResult(res)
    }
  }

  fun onAiPromptChange(text: String) {
    _aiPromptInput.value = text
  }

  fun toggleIncludeActiveFile(enabled: Boolean) {
    _includeActiveFileInContext.value = enabled
  }

  fun toggleAttachedContextFile(path: String) {
    val current = _attachedContextPaths.value
    _attachedContextPaths.value = if (path in current) current - path else current + path
  }

  fun stopAiGeneration() {
    if (!_isAiSending.value && activeGenerationJob == null) return
    val hadPartialOutput =
      _streamingAssistantText.value.isNotEmpty() || _liveToolTraces.value.isNotEmpty()
    activeGenerationJob?.cancel()
    activeGenerationJob = null
    _isAiSending.value = false
    _streamingAssistantText.value = ""
    _liveToolTraces.value = emptyList()
    val current = uiState.value
    _generationStatus.value =
      ModelGenerationStatus(
        phase = ModelGenerationPhase.STOPPED,
        providerId = current.selectedAiProvider?.providerId,
        providerName = current.selectedAiProvider?.providerName,
        modelId = current.selectedAiModel?.modelId,
        detail =
          if (hadPartialOutput) "Generation stopped by user."
          else "Generation stopped before receiving a provider response.",
      )
  }

  fun sendAiPrompt(onResult: (ProjectOperationResult<Unit>) -> Unit) {
    val pid = _projectId.value ?: return
    val currentState = uiState.value
    val project = currentState.project ?: return
    val prompt = _aiPromptInput.value.trim()

    if (_isAiSending.value) return
    if (prompt.isEmpty()) {
      onResult(ProjectOperationResult.Error("Enter an instruction for the AI model."))
      return
    }

    val routingMode = currentState.routingPolicy.routingMode
    val routedCandidate = currentState.activeRoutingDecision?.primaryCandidate
    val manualProvider = currentState.selectedAiProvider
    val manualModel = currentState.selectedAiModel

    if (routingMode == ModelRoutingMode.MANUAL) {
      if (manualProvider == null && routedCandidate == null) {
        onResult(ProjectOperationResult.Error("Select or configure an enabled AI provider first."))
        return
      }
      if (manualModel == null && routedCandidate == null) {
        onResult(
          ProjectOperationResult.Error(
            "No model configured for ${manualProvider?.providerName ?: "selected provider"}. Add a model in Providers first."
          )
        )
        return
      }
      if (manualModel != null && !manualModel.isSupportedForWorkspaceChat) {
        onResult(
          ProjectOperationResult.Error(
            "\"${manualProvider?.providerName ?: "Provider"}\" uses an unsupported custom protocol. Select a compatible provider."
          )
        )
        return
      }
      if (routedCandidate == null && currentState.activeRoutingDecision?.blockedReason != null) {
        onResult(ProjectOperationResult.Error(currentState.activeRoutingDecision.blockedReason))
        return
      }
    } else if (routedCandidate == null) {
      val reason =
        currentState.activeRoutingDecision?.blockedReason
          ?: currentState.activeRoutingDecision?.selectionReason
          ?: "No healthy AI provider model available for ${routingMode.displayName}."
      onResult(ProjectOperationResult.Error(reason))
      return
    }

    val initialProviderId = routedCandidate?.provider?.id ?: manualProvider?.providerId.orEmpty()
    val initialProviderName = routedCandidate?.provider?.name ?: manualProvider?.providerName.orEmpty()
    val initialConfigId = routedCandidate?.config?.id ?: manualModel?.configId
    val initialModelId = routedCandidate?.model?.modelId ?: manualModel?.modelId.orEmpty()

    activeGenerationJob?.cancel()
    activeGenerationJob =
      viewModelScope.launch {
        _isAiSending.value = true
        _streamingAssistantText.value = ""
        _liveToolTraces.value = emptyList()
        _lastFailoverHops.value = emptyList()
        _lastFailoverBanner.value = null
        _generationStatus.value =
          ModelGenerationStatus(
            phase = ModelGenerationPhase.PREPARING_CONTEXT,
            providerId = initialProviderId,
            providerName = initialProviderName,
            modelId = initialModelId,
            detail =
              currentState.activeRoutingDecision?.selectionReason
                ?: "Preparing project context via workspace gateway…",
          )

        try {
          val conversation =
            currentState.activeConversation
              ?: when (
                val created =
                  projectService.createConversation(
                    projectId = pid,
                    title = prompt.take(36),
                    selectedProviderId = initialProviderId.ifBlank { null },
                    selectedConfigId = initialConfigId,
                    selectedModelId = initialModelId.ifBlank { null },
                  )
              ) {
                is ProjectOperationResult.Success -> {
                  _activeConversationId.value = created.data.id
                  created.data
                }
                is ProjectOperationResult.Error -> {
                  _isAiSending.value = false
                  _generationStatus.value =
                    ModelGenerationStatus(ModelGenerationPhase.FAILED, detail = created.message)
                  onResult(ProjectOperationResult.Error(created.message))
                  return@launch
                }
              }

          val userMsgTime = System.currentTimeMillis()
          val userMsg =
            ProjectAiMessage(
              id = UUID.randomUUID().toString(),
              projectId = pid,
              conversationId = conversation.id,
              role = ProjectAiRole.USER,
              content = prompt,
              providerName = initialProviderName,
              modelId = initialModelId,
              createdAtEpochMs = userMsgTime,
            )
          projectService.saveAiMessage(userMsg)
          _aiPromptInput.value = ""

          val pathsToInclude = linkedSetOf<String>()
          val selFile = currentState.selectedFile
          if (currentState.includeActiveFileInContext && selFile != null && !selFile.isDirectory) {
            pathsToInclude += selFile.path
          }
          pathsToInclude += currentState.attachedContextPaths

          val unsavedOverrides = currentUnsavedMap(currentState)

          val orchestrator =
            projectService.createAiOrchestrator(
              providerService = providerService,
              permissionEngineOverride = permissionEngine,
              auditLoggerOverride = auditLogger,
              toolGatewayOverride = toolGateway,
              maxMcpToolsInContext = {
                mcpMothershipManager?.getGlobalSettings()?.maxExposedToolsInContext ?: 24
              },
              collectExtraSecrets = {
                mcpMothershipManager?.collectMcpSecretsForRedaction().orEmpty() +
                  mcpPresetManager?.collectSecretsForRedaction().orEmpty()
              },
              skillActivationEngine = skillActivationEngine,
            )
          val orchestrationResult =
            orchestrator.runRoutedTurn(
              request =
                RoutedWorkspaceRequest(
                  projectId = pid,
                  projectName = project.name,
                  conversationId = conversation.id,
                  userPrompt = prompt,
                  explicitManualConfigId = initialConfigId,
                  explicitManualModelId = initialModelId.ifBlank { null },
                  requestedTaskType = currentState.selectedTaskType,
                  includedPaths = pathsToInclude,
                  unsavedOverrides = unsavedOverrides,
                  explicitSelectedSkillIds = currentState.selectedWorkspaceSkillIds,
                ),
              onProgress = { progress ->
                _streamingAssistantText.value = progress.streamingText
                _liveToolTraces.value = progress.toolTraces
                progress.contextBudget?.let { _liveContextBudget.value = it }
                if (!progress.failoverNotice.isNullOrBlank()) {
                  _lastFailoverBanner.value = progress.failoverNotice
                }
                _generationStatus.value =
                  ModelGenerationStatus(
                    phase = progress.phase,
                    providerId = initialProviderId,
                    providerName = progress.activeProviderName ?: initialProviderName,
                    modelId = progress.activeModelLabel ?: initialModelId,
                    activeToolName = progress.activeToolName,
                    detail = progress.failoverNotice ?: progress.detail ?: progress.phase.label,
                  )
              },
            )
          currentCoroutineContext().ensureActive()

          val replyTime = System.currentTimeMillis()
          _streamingAssistantText.value = ""
          _liveToolTraces.value = emptyList()
          _lastFailoverHops.value = orchestrationResult.failoverHops
          _lastTokenUsageRecord.value = orchestrationResult.tokenUsageRecord
          _lastActiveSkillSlugs.value = orchestrationResult.activeSkillSlugs
          orchestrationResult.finalContextBudget?.let { _liveContextBudget.value = it }
          if (orchestrationResult.fallbackOccurred) {
            _lastFailoverBanner.value =
              orchestrationResult.failoverHops.lastOrNull()?.reason
                ?: orchestrationResult.fallbackSummary
          }

          val effectiveProviderName =
            orchestrationResult.providerNameUsed?.ifBlank { null } ?: initialProviderName
          val effectiveModelId =
            orchestrationResult.modelUsed.ifBlank { initialModelId }

          if (orchestrationResult.success) {
            val assistantMsg =
              ProjectAiMessage(
                id = orchestrationResult.assistantMessageId,
                projectId = pid,
                conversationId = conversation.id,
                role = ProjectAiRole.ASSISTANT,
                content = orchestrationResult.replyText,
                providerName = effectiveProviderName,
                modelId = effectiveModelId,
                proposedFiles = orchestrationResult.proposedFiles,
                appliedPaths = emptySet(),
                changeSetId = orchestrationResult.changeSet?.id,
                toolTraces = orchestrationResult.toolTraces,
                capabilityNotice = orchestrationResult.capabilityNotice,
                isError = false,
                createdAtEpochMs = replyTime,
              )
            projectService.saveAiMessage(assistantMsg)
            _isAiSending.value = false
            _generationStatus.value =
              ModelGenerationStatus(
                phase = ModelGenerationPhase.COMPLETED,
                providerId = orchestrationResult.providerIdUsed ?: initialProviderId,
                providerName = effectiveProviderName,
                modelId = effectiveModelId,
                detail =
                  if (orchestrationResult.fallbackOccurred) {
                    "Completed via failover to $effectiveProviderName ($effectiveModelId)."
                  } else {
                    "Response saved to conversation."
                  },
              )
            onResult(ProjectOperationResult.Success(Unit))
          } else {
            val errText = orchestrationResult.errorMessage ?: "AI provider request failed."
            val errMsg =
              ProjectAiMessage(
                id = UUID.randomUUID().toString(),
                projectId = pid,
                conversationId = conversation.id,
                role = ProjectAiRole.ASSISTANT,
                content = errText,
                providerName = effectiveProviderName,
                modelId = effectiveModelId,
                toolTraces = orchestrationResult.toolTraces,
                capabilityNotice = orchestrationResult.capabilityNotice,
                isError = true,
                createdAtEpochMs = replyTime,
              )
            projectService.saveAiMessage(errMsg)
            _isAiSending.value = false
            _generationStatus.value =
              ModelGenerationStatus(
                phase = ModelGenerationPhase.FAILED,
                providerId = orchestrationResult.providerIdUsed ?: initialProviderId,
                providerName = effectiveProviderName,
                modelId = effectiveModelId,
                detail = errText,
              )
            onResult(ProjectOperationResult.Error(errText))
          }
        } catch (ce: CancellationException) {
          _isAiSending.value = false
          _streamingAssistantText.value = ""
          _liveToolTraces.value = emptyList()
          if (_generationStatus.value.phase != ModelGenerationPhase.STOPPED) {
            _generationStatus.value =
              ModelGenerationStatus(
                phase = ModelGenerationPhase.STOPPED,
                providerId = initialProviderId,
                providerName = initialProviderName,
                modelId = initialModelId,
                detail = "Generation stopped by user.",
              )
          }
          throw ce
        }
      }
  }

  /**
   * Prepares a reviewed change set directly through the project's workspace infrastructure
   * (used by external workspace bridges/tools without requiring hardcoded fake AI chat responses).
   */
  fun prepareChangeSet(
    inputs: List<PreparedFileChangeInput>,
    summary: String,
    providerName: String? = uiState.value.selectedAiProvider?.providerName,
    modelId: String? = uiState.value.selectedAiModel?.modelId,
    onResult: (ProjectOperationResult<WorkspaceChangeSet>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    val convId = uiState.value.activeConversation?.id
    viewModelScope.launch {
      val res =
        projectService.changeReviewService.prepareChangeSet(
          projectId = pid,
          inputs = inputs,
          summary = summary,
          conversationId = convId,
          providerName = providerName,
          modelId = modelId,
        )
      onResult(res)
    }
  }

  fun applyChangeSet(
    changeSetId: String,
    forceOverwriteConflicts: Boolean = false,
    onResult: (ProjectOperationResult<ChangeSetApplyReport>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_applyingChangeSetId.value != null) return
    val current = uiState.value
    val unsavedMap = currentUnsavedMap(current)

    viewModelScope.launch {
      _applyingChangeSetId.value = changeSetId
      val res =
        projectService.changeReviewService.applyChangeSet(
          projectId = pid,
          changeSetId = changeSetId,
          forceOverwriteConflicts = forceOverwriteConflicts,
          unsavedEditorFiles = unsavedMap,
        )
      _applyingChangeSetId.value = null
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorAfterChangeSet(pid, res.data.appliedPaths, forceOverwriteConflicts)
        recordWorkspaceDecisionNote(
          projectId = pid,
          conversationId = res.data.changeSet.conversationId ?: current.activeConversation?.id,
          summary = "Applied changes to: ${res.data.appliedPaths.joinToString(", ")}",
        )
        workflowExecutionEngine.onChangeSetResolved(pid, changeSetId, currentUnsavedMap(uiState.value))
      }
      onResult(res)
    }
  }

  fun applySingleFileChange(
    changeSetId: String,
    path: String,
    forceOverwriteConflicts: Boolean = false,
    onResult: (ProjectOperationResult<ChangeSetApplyReport>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    if (_applyingChangeSetId.value != null) return
    val current = uiState.value
    val unsavedMap = currentUnsavedMap(current)

    viewModelScope.launch {
      _applyingChangeSetId.value = changeSetId
      val res =
        projectService.changeReviewService.applySingleFileChange(
          projectId = pid,
          changeSetId = changeSetId,
          path = path,
          forceOverwriteConflicts = forceOverwriteConflicts,
          unsavedEditorFiles = unsavedMap,
        )
      _applyingChangeSetId.value = null
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorAfterChangeSet(pid, res.data.appliedPaths, forceOverwriteConflicts)
        recordWorkspaceDecisionNote(
          projectId = pid,
          conversationId = res.data.changeSet.conversationId ?: current.activeConversation?.id,
          summary = "Applied change to $path",
        )
        workflowExecutionEngine.onChangeSetResolved(pid, changeSetId, currentUnsavedMap(uiState.value))
      }
      onResult(res)
    }
  }

  fun rejectSingleFileChange(
    changeSetId: String,
    path: String,
    onResult: (ProjectOperationResult<WorkspaceChangeSet>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    val current = uiState.value
    viewModelScope.launch {
      val res = projectService.changeReviewService.rejectSingleFileChange(pid, changeSetId, path)
      if (res is ProjectOperationResult.Success) {
        recordWorkspaceDecisionNote(
          projectId = pid,
          conversationId = res.data.conversationId ?: current.activeConversation?.id,
          summary = "Rejected proposed change for $path",
        )
        workflowExecutionEngine.onChangeSetResolved(pid, changeSetId, currentUnsavedMap(uiState.value))
      }
      onResult(res)
    }
  }

  fun rejectChangeSet(
    changeSetId: String,
    onResult: (ProjectOperationResult<WorkspaceChangeSet>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    val current = uiState.value
    viewModelScope.launch {
      val res = projectService.changeReviewService.rejectChangeSet(pid, changeSetId)
      if (res is ProjectOperationResult.Success) {
        recordWorkspaceDecisionNote(
          projectId = pid,
          conversationId = res.data.conversationId ?: current.activeConversation?.id,
          summary = "Rejected change set (${res.data.entries.joinToString(", ") { it.path }})",
        )
        workflowExecutionEngine.onChangeSetResolved(pid, changeSetId, currentUnsavedMap(uiState.value))
      }
      onResult(res)
    }
  }

  fun clearAiConversation(onComplete: () -> Unit = {}) {
    val convId = uiState.value.activeConversation?.id
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      if (convId != null) {
        projectService.clearAiMessagesForConversation(convId)
      } else {
        projectService.clearAiMessages(pid)
      }
      onComplete()
    }
  }

  fun selectAiSubTab(tab: AiAssistSubTab) {
    _workflowSubTab.value = tab
  }

  fun onWorkflowPromptChange(text: String) {
    _workflowPlannerInput.value = text
  }

  fun toggleWorkflowUseExternalAiPlanner(enabled: Boolean) {
    _workflowUseAiPlanner.value = enabled
  }

  fun selectWorkflowRun(workflowId: String?) {
    _selectedWorkflowId.value = workflowId
  }

  fun dismissWorkflowBanner() {
    _workflowStatusBanner.value = null
  }

  fun planWorkflow(
    promptOverride: String? = null,
    switchToWorkflowTab: Boolean = true,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    val goal = (promptOverride ?: state.workflowState.plannerPromptInput.ifBlank { state.aiPromptInput }).trim()
    if (goal.isEmpty()) {
      onResult(ProjectOperationResult.Error("Describe the feature or task you want to plan."))
      return
    }
    if (_isPlanningWorkflow.value) return

    viewModelScope.launch {
      _isPlanningWorkflow.value = true
      if (switchToWorkflowTab) {
        _activeMode.value = WorkspaceMode.AI_ASSIST
        _workflowSubTab.value = AiAssistSubTab.WORKFLOW
      }
      try {
        val outcome =
          workflowPlanningEngine.createWorkflowPlan(
            project = project,
            files = projectService.repository.getFilesForProject(project.id),
            userRequest = goal,
            useExternalAiPlanner = _workflowUseAiPlanner.value,
            conversationId = state.activeConversation?.id,
            explicitManualConfigId = state.selectedAiModel?.configId,
            explicitManualModelId = state.selectedAiModel?.modelId,
          )
        _selectedWorkflowId.value = outcome.workflowRun.id
        _workflowPlannerInput.value = ""
        _workflowStatusBanner.value = outcome.plannerNote
        onResult(ProjectOperationResult.Success(outcome.workflowRun))
      } catch (e: Exception) {
        val msg = e.message ?: "Failed to build workflow plan."
        _workflowStatusBanner.value = msg
        onResult(ProjectOperationResult.Error(msg))
      } finally {
        _isPlanningWorkflow.value = false
      }
    }
  }

  fun authorizeAndRunWorkflow(
    workflowId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    if (_isExecutingWorkflow.value) return
    val currentState = uiState.value
    activeWorkflowJob?.cancel()
    activeWorkflowJob =
      viewModelScope.launch {
        _isExecutingWorkflow.value = true
        _activeWorkflowProgressDetail.value = "Authorizing and starting workflow…"
        try {
          val res =
            workflowExecutionEngine.runWorkflowUntilGate(
              workflowId = workflowId,
              unsavedOverridesProvider = { currentUnsavedMap(uiState.value) },
              fallbackManualConfigId = currentState.selectedAiModel?.configId,
              fallbackManualModelId = currentState.selectedAiModel?.modelId,
              onProgress = { task, progress ->
                _activeWorkflowTaskId.value = task.id
                _activeWorkflowProgressDetail.value =
                  "${task.title}: ${progress.detail ?: progress.phase.label}"
              },
            )
          if (res is ProjectOperationResult.Success) {
            _workflowStatusBanner.value = "Workflow status: ${res.data.status.label}."
          } else if (res is ProjectOperationResult.Error) {
            _workflowStatusBanner.value = res.message
          }
          onResult(res)
        } finally {
          _isExecutingWorkflow.value = false
          _activeWorkflowTaskId.value = null
          _activeWorkflowProgressDetail.value = null
        }
      }
  }

  fun runNextWorkflowTask(
    workflowId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    if (_isExecutingWorkflow.value) return
    val currentState = uiState.value
    activeWorkflowJob?.cancel()
    activeWorkflowJob =
      viewModelScope.launch {
        _isExecutingWorkflow.value = true
        _activeWorkflowProgressDetail.value = "Running next ready task…"
        try {
          val res =
            workflowExecutionEngine.executeNextReadyTask(
              workflowId = workflowId,
              unsavedOverrides = currentUnsavedMap(currentState),
              fallbackManualConfigId = currentState.selectedAiModel?.configId,
              fallbackManualModelId = currentState.selectedAiModel?.modelId,
              onProgress = { task, progress ->
                _activeWorkflowTaskId.value = task.id
                _activeWorkflowProgressDetail.value =
                  "${task.title}: ${progress.detail ?: progress.phase.label}"
              },
            )
          if (res is ProjectOperationResult.Error) {
            _workflowStatusBanner.value = res.message
          }
          onResult(res)
        } finally {
          _isExecutingWorkflow.value = false
          _activeWorkflowTaskId.value = null
          _activeWorkflowProgressDetail.value = null
        }
      }
  }

  fun runSpecificWorkflowTask(
    workflowId: String,
    taskId: String,
    isRetry: Boolean = false,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    if (_isExecutingWorkflow.value) return
    val currentState = uiState.value
    activeWorkflowJob?.cancel()
    activeWorkflowJob =
      viewModelScope.launch {
        _isExecutingWorkflow.value = true
        _activeWorkflowTaskId.value = taskId
        _activeWorkflowProgressDetail.value = if (isRetry) "Retrying task…" else "Executing task…"
        try {
          val res =
            workflowExecutionEngine.executeTask(
              workflowId = workflowId,
              taskId = taskId,
              unsavedOverrides = currentUnsavedMap(currentState),
              isRetryOrRecovery = isRetry,
              fallbackManualConfigId = currentState.selectedAiModel?.configId,
              fallbackManualModelId = currentState.selectedAiModel?.modelId,
              onProgress = { task, progress ->
                _activeWorkflowTaskId.value = task.id
                _activeWorkflowProgressDetail.value =
                  "${task.title}: ${progress.detail ?: progress.phase.label}"
              },
            )
          if (res is ProjectOperationResult.Error) {
            _workflowStatusBanner.value = res.message
          }
          onResult(res)
        } finally {
          _isExecutingWorkflow.value = false
          _activeWorkflowTaskId.value = null
          _activeWorkflowProgressDetail.value = null
        }
      }
  }

  fun pauseWorkflow(
    workflowId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    activeWorkflowJob?.cancel()
    activeWorkflowJob = null
    viewModelScope.launch {
      val res = workflowExecutionEngine.pauseWorkflow(workflowId)
      _isExecutingWorkflow.value = false
      _activeWorkflowTaskId.value = null
      _activeWorkflowProgressDetail.value = null
      if (res is ProjectOperationResult.Error) {
        _workflowStatusBanner.value = res.message
      } else {
        _workflowStatusBanner.value = "Workflow paused cleanly."
      }
      onResult(res)
    }
  }

  fun resumeWorkflow(
    workflowId: String,
    runUntilGate: Boolean = true,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val resumed = workflowExecutionEngine.resumeWorkflow(workflowId)
      if (resumed is ProjectOperationResult.Error) {
        _workflowStatusBanner.value = resumed.message
        onResult(resumed)
        return@launch
      }
      if (runUntilGate) {
        authorizeAndRunWorkflow(workflowId, onResult)
      } else {
        onResult(resumed)
      }
    }
  }

  fun cancelWorkflow(
    workflowId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    activeWorkflowJob?.cancel()
    activeWorkflowJob = null
    viewModelScope.launch {
      val res = workflowExecutionEngine.cancelWorkflow(workflowId)
      _isExecutingWorkflow.value = false
      _activeWorkflowTaskId.value = null
      _activeWorkflowProgressDetail.value = null
      if (res is ProjectOperationResult.Error) {
        _workflowStatusBanner.value = res.message
      } else {
        _workflowStatusBanner.value = "Workflow cancelled."
      }
      onResult(res)
    }
  }

  fun skipWorkflowTask(
    workflowId: String,
    taskId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = workflowExecutionEngine.skipTask(workflowId, taskId)
      if (res is ProjectOperationResult.Error) {
        _workflowStatusBanner.value = res.message
      }
      onResult(res)
    }
  }

  fun verifyWorkflowTask(
    workflowId: String,
    taskId: String,
    onResult: (ProjectOperationResult<WorkflowRun>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res =
        workflowExecutionEngine.verifyTaskOutput(
          workflowId = workflowId,
          taskId = taskId,
          unsavedOverrides = currentUnsavedMap(uiState.value),
        )
      if (res is ProjectOperationResult.Error) {
        _workflowStatusBanner.value = res.message
      }
      onResult(res)
    }
  }

  fun deleteWorkflowRun(workflowId: String) {
    viewModelScope.launch {
      projectService.repository.deleteWorkflowRunById(workflowId)
      if (_selectedWorkflowId.value == workflowId) {
        _selectedWorkflowId.value = null
      }
    }
  }

  fun workspaceBridge(): ExternalModelWorkspaceBridge? =
    _projectId.value?.let { projectService.workspaceBridgeFor(it) }

  fun saveConfiguration(
    name: String,
    description: String,
    category: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.updateProjectMetadata(pid, name, description, category)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun exportProject(
    outputStream: OutputStream,
    onResult: (ProjectOperationResult<Int>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.exportProjectToZip(pid, outputStream)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun refreshBuildEnvironment(onResult: (AndroidEnvironmentReport) -> Unit = {}) {
    viewModelScope.launch {
      val report = buildManager.refreshEnvironment()
      onResult(report)
    }
  }

  fun saveBuildWorkerSettings(
    workerUrl: String,
    authTokenInput: String?,
    clearAuthToken: Boolean = false,
    onResult: (ProjectOperationResult<AndroidEnvironmentReport>) -> Unit,
  ) {
    viewModelScope.launch {
      val res = buildManager.saveWorkerSettings(workerUrl, authTokenInput, clearAuthToken)
      onResult(res)
    }
  }

  fun saveBuildConfiguration(
    candidate: ProjectBuildConfig,
    applyToWorkspaceFiles: Boolean = true,
    onResult: (ProjectOperationResult<ProjectBuildConfig>) -> Unit,
  ) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      val res =
        buildManager.saveBuildConfig(
          project = project,
          files = state.files,
          candidate = candidate,
          applyToWorkspaceFiles = applyToWorkspaceFiles,
        )
      onResult(res)
    }
  }

  fun startApkBuild(
    variant: AndroidBuildVariant,
    releaseSigning: ReleaseSigningCredentials? = null,
    onResult: (ProjectOperationResult<AndroidBuildRecord>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    val unsavedMap = currentUnsavedMap(state)
    buildManager.startBuild(
      project = project,
      initialFiles = state.files,
      unsavedOverrides = unsavedMap,
      variant = variant,
      releaseSigning = releaseSigning,
      onComplete = { result ->
        viewModelScope.launch { onResult(result) }
      },
    )
  }

  fun cancelApkBuild() {
    val pid = _projectId.value ?: return
    buildManager.cancelBuild(pid)
  }

  fun prepareApkExport(
    preferredBuildId: String? = null,
    onResult: (ApkExportPreparation) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val prep = buildManager.prepareApkExport(pid, preferredBuildId)
      onResult(prep)
    }
  }

  fun exportApkArchive(
    buildId: String,
    outputStream: OutputStream,
    onResult: (ProjectOperationResult<AndroidBuildRecord>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = buildManager.exportVerifiedApk(pid, buildId, outputStream)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun deleteBuildRecord(buildId: String) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      buildManager.deleteBuildRecord(pid, buildId)
    }
  }

  fun refreshGitState() {
    val pid = _projectId.value ?: return
    viewModelScope.launch { gitController.refresh(pid, uiState.value.dirtyTabPaths) }
  }

  fun onGitCommitMessageChange(value: String) {
    gitController.onCommitMessageChange(value)
  }

  fun suggestGitCommitMessage() {
    gitController.suggestCommitMessage()
  }

  fun clearGitCommitDetails() {
    gitController.clearSelectedCommitDetails()
  }

  fun clearGitComparison() {
    gitController.clearCommitComparison()
  }

  fun clearGitHubDevicePrompt() {
    gitController.clearDevicePrompt()
  }

  fun initGitRepository(
    initialBranch: String = "main",
    createInitialCommit: Boolean = false,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.initRepository(pid, initialBranch, createInitialCommit, uiState.value.dirtyTabPaths))
    }
  }

  fun stageGitPaths(
    paths: Collection<String>,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.stagePaths(pid, paths, uiState.value.dirtyTabPaths))
    }
  }

  fun stageAllGitChanges(onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.stageAll(pid, uiState.value.dirtyTabPaths))
    }
  }

  fun unstageGitPaths(
    paths: Collection<String>,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.unstagePaths(pid, paths, uiState.value.dirtyTabPaths))
    }
  }

  fun unstageAllGitChanges(onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.unstageAll(pid, uiState.value.dirtyTabPaths))
    }
  }

  fun commitStagedChanges(
    explicitMessage: String? = null,
    onResult: (ProjectOperationResult<GitCommitSummary>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.commit(pid, explicitMessage, uiState.value.dirtyTabPaths))
    }
  }

  fun loadGitCommitDetails(
    commitId: String,
    onResult: (ProjectOperationResult<GitCommitDetails>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch { onResult(gitController.loadCommitDetails(pid, commitId)) }
  }

  fun compareGitCommits(
    baseCommit: GitCommitSummary,
    targetCommit: GitCommitSummary,
    onResult: (ProjectOperationResult<List<GitChangedFileDiff>>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch { onResult(gitController.compareCommits(pid, baseCommit, targetCommit)) }
  }

  fun inspectHistoricalFileVersion(
    commitId: String,
    path: String,
    onResult: (ProjectOperationResult<String?>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch { onResult(gitController.inspectFileAtCommit(pid, commitId, path)) }
  }

  fun evaluateGitRestorePrecondition(
    targetLabel: String,
    targetPaths: Set<String>? = null,
    onResult: (ProjectOperationResult<GitRestorePrecondition>) -> Unit,
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(
        gitController.evaluateRestorePrecondition(pid, targetLabel, targetPaths, uiState.value.dirtyTabPaths)
      )
    }
  }

  fun restoreFileFromCommit(
    commitId: String,
    path: String,
    preserveDirtyInStash: Boolean = true,
    confirmed: Boolean = false,
    onResult: (ProjectOperationResult<GitRestoreResult>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val dirty = uiState.value.dirtyTabPaths
      val res = gitController.restoreFileFromCommit(pid, commitId, path, dirty, preserveDirtyInStash, confirmed)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, setOf(path), forceOverwrite = confirmed)
      }
      onResult(res)
    }
  }

  fun restoreProjectToCommit(
    commitId: String,
    preserveDirtyInStash: Boolean = true,
    confirmed: Boolean = false,
    onResult: (ProjectOperationResult<GitRestoreResult>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val dirty = uiState.value.dirtyTabPaths
      val res = gitController.restoreProjectToCommit(pid, commitId, dirty, preserveDirtyInStash, confirmed)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, affectedPaths = null, forceOverwrite = confirmed)
      }
      onResult(res)
    }
  }

  fun discardGitFileChanges(
    path: String,
    confirmed: Boolean = false,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val res = gitController.discardFileChanges(pid, path, uiState.value.dirtyTabPaths, confirmed)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, setOf(path), forceOverwrite = true)
      }
      onResult(res)
    }
  }

  fun createGitBranch(
    branchName: String,
    checkout: Boolean = true,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.createBranch(pid, branchName, checkout, uiState.value.dirtyTabPaths))
    }
  }

  fun switchGitBranch(
    branchName: String,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val res = gitController.switchBranch(pid, branchName, uiState.value.dirtyTabPaths)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, affectedPaths = null, forceOverwrite = false)
      }
      onResult(res)
    }
  }

  fun deleteGitBranch(
    branchName: String,
    force: Boolean = false,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.deleteBranch(pid, branchName, force, uiState.value.dirtyTabPaths))
    }
  }

  fun mergeGitBranch(
    sourceBranch: String,
    onResult: (ProjectOperationResult<GitMergeResult>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val res = gitController.mergeBranch(pid, sourceBranch, uiState.value.dirtyTabPaths)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, affectedPaths = null, forceOverwrite = false)
      }
      onResult(res)
    }
  }

  fun resolveGitConflict(
    path: String,
    choice: GitConflictResolutionChoice,
    customContent: String? = null,
    onResult: (ProjectOperationResult<GitRepositoryState>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val res = gitController.resolveConflict(pid, path, choice, customContent, uiState.value.dirtyTabPaths)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, setOf(path), forceOverwrite = true)
      }
      onResult(res)
    }
  }

  fun finalizeGitMergeCommit(
    message: String? = null,
    onResult: (ProjectOperationResult<GitCommitSummary>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.finalizeMergeCommit(pid, message, uiState.value.dirtyTabPaths))
    }
  }

  fun linkGitRemote(
    remoteUrl: String,
    defaultBranch: String = "main",
    onResult: (ProjectOperationResult<ProjectGitRemoteBinding>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.linkRemote(pid, remoteUrl, defaultBranch, uiState.value.dirtyTabPaths))
    }
  }

  fun unlinkGitRemote(onResult: (ProjectOperationResult<Unit>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(gitController.unlinkRemote(pid, uiState.value.dirtyTabPaths))
    }
  }

  fun createGitHubRepoAndLink(
    repoName: String,
    description: String,
    isPrivate: Boolean,
    onResult: (ProjectOperationResult<ProjectGitRemoteBinding>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      onResult(
        gitController.createGitHubRepoAndLink(
          pid,
          repoName,
          description,
          isPrivate,
          uiState.value.dirtyTabPaths,
        )
      )
    }
  }

  fun fetchGitRemote(onResult: (ProjectOperationResult<GitRemoteSyncResult>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch { onResult(gitController.fetchRemote(pid, uiState.value.dirtyTabPaths)) }
  }

  fun pullGitRemote(onResult: (ProjectOperationResult<GitRemoteSyncResult>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      val res = gitController.pullRemote(pid, uiState.value.dirtyTabPaths)
      if (res is ProjectOperationResult.Success) {
        syncOpenEditorsAfterDiskUpdate(pid, affectedPaths = null, forceOverwrite = false)
      }
      onResult(res)
    }
  }

  fun pushGitRemote(onResult: (ProjectOperationResult<GitRemoteSyncResult>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch { onResult(gitController.pushRemote(pid, uiState.value.dirtyTabPaths)) }
  }

  fun refreshGitHubRepositories(
    onResult: (ProjectOperationResult<List<GitHubRepositorySummary>>) -> Unit = {},
  ) {
    viewModelScope.launch { onResult(gitController.refreshGitHubRepositories()) }
  }

  fun saveGitAuthorSettings(
    name: String,
    email: String,
    githubClientId: String,
    onResult: (ProjectOperationResult<GitAuthorSettings>) -> Unit = {},
  ) {
    viewModelScope.launch { onResult(gitController.saveGitAuthor(name, email, githubClientId)) }
  }

  fun connectGitHubWithToken(
    token: String,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
    onResult: (ProjectOperationResult<GitHubAccountSession>) -> Unit = {},
  ) {
    viewModelScope.launch { onResult(gitController.connectWithToken(token, apiBaseUrl)) }
  }

  fun startGitHubDeviceFlow(
    clientId: String,
    authBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_WEB_URL,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
    onResult: (ProjectOperationResult<GitHubDeviceCodePrompt>) -> Unit = {},
  ) {
    viewModelScope.launch {
      onResult(gitController.startDeviceFlow(clientId, authBaseUrl, apiBaseUrl))
    }
  }

  fun pollGitHubDeviceFlow(
    onResult: (ProjectOperationResult<GitHubAccountSession?>) -> Unit = {},
  ) {
    viewModelScope.launch { onResult(gitController.pollDeviceFlow()) }
  }

  fun disconnectGitHub(onResult: (ProjectOperationResult<Unit>) -> Unit = {}) {
    viewModelScope.launch { onResult(gitController.disconnectGitHub()) }
  }

  fun setDiagnosticsSeverityFilter(severity: DiagnosticSeverity?) {
    _diagnosticsSeverityFilter.value = severity
  }

  fun setDiagnosticsCategoryFilter(category: DiagnosticCategory?) {
    _diagnosticsCategoryFilter.value = category
  }

  fun selectDiagnosticHistoryRun(runId: String?) {
    _selectedDiagnosticHistoryId.value = runId
  }

  fun cancelDiagnostics() {
    val job = activeDiagnosticsJob ?: return
    job.cancel()
    activeDiagnosticsJob = null
    _diagnosticsScanStatus.value = DiagnosticsScanStatus.CANCELLED
    _diagnosticsStatusMessage.value = "Diagnostics run cancelled by user."
  }

  fun clearDiagnosticsHistory(onResult: (ProjectOperationResult<Unit>) -> Unit = {}) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      projectService.clearDiagnosticRuns(pid)
      _activeDiagnosticRun.value = null
      _selectedDiagnosticHistoryId.value = null
      _diagnosticsScanStatus.value = DiagnosticsScanStatus.IDLE
      _diagnosticsStatusMessage.value = "Diagnostic history cleared."
      onResult(ProjectOperationResult.Success(Unit))
    }
  }

  fun runAutomatedTests(
    onResult: (ProjectOperationResult<DiagnosticRunRecord>) -> Unit = {},
  ) {
    runDiagnostics(
      includeTests = true,
      triggerLabel = "Automated Tests",
      onResult = onResult,
    )
  }

  fun runDiagnostics(
    includeTests: Boolean = false,
    triggerLabel: String = if (includeTests) "Diagnostics + Tests" else "Diagnostics Scan",
    onResult: (ProjectOperationResult<DiagnosticRunRecord>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    val currentState = uiState.value
    val project = currentState.project ?: return

    activeDiagnosticsJob?.cancel()
    activeDiagnosticsJob =
      viewModelScope.launch {
        val startedAt = System.currentTimeMillis()
        _selectedDiagnosticHistoryId.value = null
        _diagnosticsScanStatus.value =
          if (includeTests) DiagnosticsScanStatus.RUNNING_TESTS else DiagnosticsScanStatus.SCANNING
        _diagnosticsStatusMessage.value =
          if (includeTests) "Running workspace diagnostics and automated test checks…"
          else "Scanning workspace files, imports, build configs, and runtime logs…"

        try {
          val knownSecrets = collectKnownSecrets()
          val savedFiles = projectService.repository.getFilesForProject(pid)
          val unsavedMap = currentUnsavedMap(uiState.value)
          val projectRoot = projectService.fileService.projectDirectory(pid)

          val effectiveFiles = diagnosticsEngine.buildEffectiveFiles(projectRoot, savedFiles, unsavedMap)
          val (frameworks, _) = testRunnerService.detectTestFrameworks(project, effectiveFiles)
          _detectedTestFrameworks.value = frameworks

          val analysisResult =
            diagnosticsEngine.analyzeWorkspace(
              project = project,
              projectRoot = projectRoot,
              savedFiles = savedFiles,
              unsavedOverrides = unsavedMap,
              previewSession = uiState.value.previewSession,
              buildCompatibilityReport = uiState.value.buildCompatibilityReport,
              latestBuildRecord = uiState.value.buildHistory.firstOrNull(),
              activeBuildStatus = uiState.value.activeBuildStatus,
              knownSecrets = knownSecrets,
            )

          val testReport =
            if (includeTests) {
              testRunnerService.runTests(
                project = project,
                projectRoot = projectRoot,
                savedFiles = savedFiles,
                unsavedOverrides = unsavedMap,
                effectiveFiles = effectiveFiles,
                staticIssues = analysisResult.issues,
                knownSecrets = knownSecrets,
              )
            } else {
              null
            }

          val duration = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
          val errCount = analysisResult.issues.count { it.severity == DiagnosticSeverity.ERROR }
          val warnCount = analysisResult.issues.count { it.severity == DiagnosticSeverity.WARNING }
          val infoCount = analysisResult.issues.count { it.severity == DiagnosticSeverity.INFO }

          val latestBuild = uiState.value.buildHistory.firstOrNull()
          val gitInfo = uiState.value.gitState
          val summary =
            buildString {
              append("$errCount error(s), $warnCount warning(s)")
              if (infoCount > 0) append(", $infoCount info")
              if (testReport != null) {
                append(" · Tests: ${testReport.summary}")
              }
              if (analysisResult.timedOut) {
                append(" (partial scan — timeout guard reached)")
              }
            }

          val record =
            DiagnosticRunRecord(
              id = UUID.randomUUID().toString(),
              projectId = pid,
              timestampEpochMs = System.currentTimeMillis(),
              durationMs = duration,
              triggerLabel = triggerLabel,
              branchName = gitInfo.currentBranch,
              commitShortHash = gitInfo.headShortId,
              errorCount = errCount,
              warningCount = warnCount,
              infoCount = infoCount,
              issues = analysisResult.issues,
              testReport = testReport,
              buildRecordId = latestBuild?.id,
              runtimeStateLabel = uiState.value.previewSession.state.label,
              summary = summary,
            )

          projectService.saveDiagnosticRun(
            record = record,
            activitySummary = "$triggerLabel: $summary",
          )
          _activeDiagnosticRun.value = record
          _diagnosticsScanStatus.value = DiagnosticsScanStatus.COMPLETED
          _diagnosticsStatusMessage.value = summary
          onResult(ProjectOperationResult.Success(record))
        } catch (ce: CancellationException) {
          _diagnosticsScanStatus.value = DiagnosticsScanStatus.CANCELLED
          _diagnosticsStatusMessage.value = "Diagnostics run cancelled."
          throw ce
        } catch (e: Exception) {
          val safeMsg = SensitiveDataRedactor.redact(e.message ?: "Diagnostics failed unexpectedly.", collectKnownSecrets())
          _diagnosticsScanStatus.value = DiagnosticsScanStatus.IDLE
          _diagnosticsStatusMessage.value = safeMsg
          onResult(ProjectOperationResult.Error(safeMsg))
        } finally {
          activeDiagnosticsJob = null
        }
      }
  }

  fun investigateDiagnosticWithAi(
    issue: ProjectDiagnosticIssue,
    autoSend: Boolean = true,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      val knownSecrets = collectKnownSecrets()
      val safeTitle = SensitiveDataRedactor.redact(issue.title, knownSecrets)
      val safeExplanation = SensitiveDataRedactor.redact(issue.explanation, knownSecrets)
      val safeSuggestion = SensitiveDataRedactor.redact(issue.suggestedResolution, knownSecrets)
      val safeSnippet = issue.codeSnippet?.let { SensitiveDataRedactor.redact(it, knownSecrets) }

      val prompt =
        buildString {
          appendLine("Investigate and propose a minimal, safe fix for this ${issue.severity.label.lowercase()} in project \"${project.name}\" (${project.framework.displayName}):")
          appendLine()
          appendLine("- Category: ${issue.category.label} (${issue.sourceLabel})")
          appendLine("- Issue: $safeTitle")
          if (!issue.filePath.isNullOrBlank()) {
            appendLine("- Location: ${issue.locationLabel}")
          }
          appendLine("- Details: $safeExplanation")
          if (safeSuggestion.isNotBlank()) {
            appendLine("- Initial hint: $safeSuggestion")
          }
          if (!safeSnippet.isNullOrBlank()) {
            appendLine()
            appendLine("Relevant code excerpt:")
            appendLine("```")
            appendLine(safeSnippet)
            appendLine("```")
          }
          appendLine()
          append("Inspect the relevant workspace file(s), explain the root cause, and stage proposed edits in a WorkspaceChangeSet for review without assuming automatic application.")
        }.trim()

      val targetPath = issue.filePath?.takeIf { path ->
        state.files.any { !it.isDirectory && it.path == path }
      }
      if (targetPath != null) {
        _attachedContextPaths.value = _attachedContextPaths.value + targetPath
      }

      _activeMode.value = WorkspaceMode.AI_ASSIST
      _aiPromptInput.value = prompt

      val provider = state.selectedAiProvider
      val model = state.selectedAiModel
      val hasRoutedCandidate =
        state.routingPolicy.routingMode != ModelRoutingMode.MANUAL &&
          state.activeRoutingDecision?.primaryCandidate != null
      if (autoSend && (hasRoutedCandidate || (provider != null && model != null && model.isSupportedForWorkspaceChat))) {
        sendAiPrompt(onResult)
      } else {
        val notice =
          if (!hasRoutedCandidate && (provider == null || model == null)) {
            "Prepared diagnostic context in AI Assist. Select an AI provider/model and press Send."
          } else {
            "Prepared diagnostic context in AI Assist."
          }
        onResult(
          if (autoSend) ProjectOperationResult.Error(notice)
          else ProjectOperationResult.Success(Unit)
        )
      }
    }
  }

  private suspend fun collectKnownSecrets(): List<String> {
    val secrets = mutableListOf<String>()
    try {
      val providers = providerService.providers.firstOrNull().orEmpty()
      providers.forEach { prov ->
        prov.configs.forEach { cfg ->
          resolvedVault.readApiKey(cfg.credentialId)?.let { secrets += it }
          cfg.customHeaders.values.forEach { headerVal ->
            if (headerVal.length >= 8) secrets += headerVal
          }
        }
      }
      resolvedVault.readApiKey(BuildRunnerSettings.WORKER_TOKEN_CREDENTIAL_KEY)?.let { secrets += it }
      resolvedVault.readApiKey(com.example.data.git.GitHubAuthService.GITHUB_TOKEN_CREDENTIAL_ID)?.let { secrets += it }
      projectService.repository.getHostingAccounts().forEach { acc ->
        resolvedVault.readApiKey(acc.credentialId)?.let { secrets += it }
      }
      _projectId.value?.let { pid ->
        projectService.repository.getEnvVariables(pid).forEach { envVar ->
          if (envVar.isSecret && !envVar.credentialId.isNullOrBlank()) {
            resolvedVault.readApiKey(envVar.credentialId)?.let { secrets += it }
          }
        }
      }
    } catch (ce: kotlinx.coroutines.CancellationException) {
      throw ce
    } catch (_: IllegalStateException) {
      // Room connection pool closed during test/session teardown
    }
    auditLogger.registerKnownSecrets(secrets)
    return secrets
  }

  fun refreshPublishingInspection() {
    _publishingInspectionNonce.value = _publishingInspectionNonce.value + 1
  }

  fun savePublishingConfig(
    candidate: ProjectPublishingConfig,
    onResult: (ProjectOperationResult<ProjectPublishingConfig>) -> Unit = {},
  ) {
    val project = uiState.value.project ?: return
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res = publishingEngine.savePublishingConfig(project, candidate)
      _isPublishingBusy.value = false
      refreshPublishingInspection()
      onResult(res)
    }
  }

  fun connectHostingAccount(
    providerKind: PublishingProviderKind,
    label: String,
    apiBaseUrl: String,
    rawToken: String,
    existingAccountId: String? = null,
    onResult: (ProjectOperationResult<HostingAccount>) -> Unit = {},
  ) {
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res =
        publishingEngine.connectAndSaveHostingAccount(
          providerKind = providerKind,
          label = label,
          apiBaseUrl = apiBaseUrl,
          rawToken = rawToken,
          existingAccountId = existingAccountId,
          knownSecrets = collectKnownSecrets(),
        )
      if (res is ProjectOperationResult.Success) {
        val state = uiState.value
        val curCfg = state.publishingConfig
        val project = state.project
        if (project != null && curCfg != null) {
          val resolvedTarget =
            if (providerKind == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER &&
              curCfg.targetSiteOrRepo.isBlank()
            ) {
              res.data.apiBaseUrl
            } else {
              curCfg.targetSiteOrRepo
            }
          publishingEngine.savePublishingConfig(
            project,
            curCfg.copy(
              selectedProviderKind = providerKind,
              selectedHostingAccountId = res.data.id,
              targetSiteOrRepo = resolvedTarget,
            ),
          )
        }
      }
      _isPublishingBusy.value = false
      refreshPublishingInspection()
      onResult(res)
    }
  }

  fun deleteHostingAccount(
    accountId: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res = publishingEngine.deleteHostingAccount(accountId)
      _isPublishingBusy.value = false
      refreshPublishingInspection()
      onResult(res)
    }
  }

  fun savePublishingEnvVariable(
    environment: DeploymentEnvironment,
    key: String,
    value: String,
    isSecret: Boolean,
    existingId: String? = null,
    onResult: (ProjectOperationResult<ProjectEnvVariable>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res =
        publishingEngine.saveEnvVariable(
          projectId = pid,
          environment = environment,
          key = key,
          value = value,
          isSecret = isSecret,
          existingId = existingId,
        )
      _isPublishingBusy.value = false
      refreshPublishingInspection()
      onResult(res)
    }
  }

  fun deletePublishingEnvVariable(
    variableId: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res = publishingEngine.deleteEnvVariable(pid, variableId)
      _isPublishingBusy.value = false
      refreshPublishingInspection()
      onResult(res)
    }
  }

  fun authorizeAndDeployWeb(
    onResult: (ProjectOperationResult<DeploymentRecord>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    val unsavedMap = currentUnsavedMap(state)
    viewModelScope.launch {
      val secrets = collectKnownSecrets()
      publishingEngine.authorizeAndDeployWeb(
        project = project,
        savedFiles = state.files,
        unsavedOverrides = unsavedMap,
        caller =
          PublishingCallerContext(
            callerType = "user_workspace",
            callerId = "workspace_user",
            userExplicitlyAuthorized = true,
          ),
        gitState = state.gitState,
        knownSecrets = secrets,
        onComplete = { res ->
          viewModelScope.launch {
            refreshPublishingInspection()
            onResult(res)
          }
        },
      )
    }
  }

  fun cancelWebDeployment() {
    val pid = _projectId.value ?: return
    publishingEngine.cancelDeployment(pid)
  }

  fun createAndroidApkRelease(
    buildRecordId: String?,
    releaseName: String? = null,
    releaseNotes: String = "",
    onResult: (ProjectOperationResult<ReleaseRecord>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res =
        publishingEngine.createAndroidApkRelease(
          project = project,
          buildRecordId = buildRecordId,
          releaseName = releaseName,
          releaseNotes = releaseNotes,
          gitState = state.gitState,
          caller =
            PublishingCallerContext(
              callerType = "user_workspace",
              callerId = "workspace_user",
              userExplicitlyAuthorized = true,
            ),
        )
      _isPublishingBusy.value = false
      onResult(res)
    }
  }

  fun exportSourceZipWithRelease(
    outputStream: OutputStream,
    fileName: String,
    releaseNotes: String = "",
    onResult: (ProjectOperationResult<ReleaseRecord>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      _isPublishingBusy.value = true
      val res =
        publishingEngine.exportAndRecordSourceZipRelease(
          project = project,
          outputStream = outputStream,
          fileName = fileName,
          releaseNotes = releaseNotes,
          gitState = state.gitState,
          caller =
            PublishingCallerContext(
              callerType = "user_workspace",
              callerId = "workspace_user",
              userExplicitlyAuthorized = true,
            ),
        )
      _isPublishingBusy.value = false
      onResult(res)
    }
  }

  fun deleteReleaseRecord(releaseId: String) {
    val pid = _projectId.value ?: return
    viewModelScope.launch {
      publishingEngine.deleteReleaseRecord(pid, releaseId)
    }
  }

  fun assistPublishingPwaGapsWithAi(
    autoSend: Boolean = true,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    val pwa = state.pwaReport ?: return
    val outDir = state.publishingConfig?.outputDirectory?.trim()?.trim('/')?.ifBlank { "." } ?: "."
    val prompt =
      buildString {
        appendLine("Prepare PWA installability files for project \"${project.name}\" (${project.framework.displayName}).")
        appendLine("Target publish directory: $outDir")
        if (pwa.missingItems.isNotEmpty()) {
          appendLine("Missing/incomplete PWA checks:")
          pwa.missingItems.forEach { appendLine("- $it") }
        }
        appendLine()
        append("Propose clean edits in a WorkspaceChangeSet (do NOT publish automatically): add or update manifest.webmanifest, link it in index.html, and add/register an offline service worker sw.js with Cache Storage handling.")
      }.trim()
    routePublishingPromptToAiAssist(prompt, autoSend, onResult)
  }

  fun assistDeploymentFailureWithAi(
    deployment: DeploymentRecord,
    autoSend: Boolean = true,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    viewModelScope.launch {
      val secrets = collectKnownSecrets()
      val safeErr = SensitiveDataRedactor.redact(deployment.errorMessage.orEmpty(), secrets)
      val safeLogs = deployment.logs.takeLast(12).joinToString("\n") { SensitiveDataRedactor.redact(it, secrets) }
      val prompt =
        buildString {
          appendLine("Diagnose why ${deployment.providerKind.displayName} deployment failed for \"${project.name}\" (${deployment.environment.displayName}):")
          appendLine("- Method: ${deployment.method.label}")
          appendLine("- Output directory: ${deployment.outputDirectory}")
          if (safeErr.isNotBlank()) appendLine("- Error: $safeErr")
          if (safeLogs.isNotBlank()) {
            appendLine()
            appendLine("Deployment logs:")
            appendLine("```")
            appendLine(safeLogs)
            appendLine("```")
          }
          appendLine()
          append("Inspect the project files and stage minimal fixes in a WorkspaceChangeSet for review without deploying automatically.")
        }.trim()
      routePublishingPromptToAiAssist(prompt, autoSend, onResult)
    }
  }

  fun draftReleaseNotesWithAi(
    autoSend: Boolean = true,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val state = uiState.value
    val project = state.project ?: return
    val recentCommits = state.gitCommits.take(8)
    val recentReleases = state.releases.take(3)
    val prompt =
      buildString {
        appendLine("Draft concise, accurate release notes for \"${project.name}\" (${project.type.displayName}).")
        if (state.gitState.isInitialized) {
          appendLine("Branch: ${state.gitState.currentBranch} ${state.gitState.headShortId?.let { "($it)" }.orEmpty()}")
        }
        if (recentCommits.isNotEmpty()) {
          appendLine("Recent Git commits:")
          recentCommits.forEach { appendLine("- ${it.shortId}: ${it.shortMessage}") }
        }
        if (recentReleases.isNotEmpty()) {
          appendLine("Previous releases:")
          recentReleases.forEach { appendLine("- ${it.releaseName} (${it.versionLabel} · ${it.releaseType.label})") }
        }
        appendLine()
        append("Write clear release notes (What Changed, Highlights, Distribution Notes) based strictly on the real commits and workspace state.")
      }.trim()
    routePublishingPromptToAiAssist(prompt, autoSend, onResult)
  }

  private fun routePublishingPromptToAiAssist(
    prompt: String,
    autoSend: Boolean,
    onResult: (ProjectOperationResult<Unit>) -> Unit,
  ) {
    val state = uiState.value
    _activeMode.value = WorkspaceMode.AI_ASSIST
    _workflowSubTab.value = AiAssistSubTab.CHAT
    _aiPromptInput.value = prompt

    val provider = state.selectedAiProvider
    val model = state.selectedAiModel
    val hasRoutedCandidate =
      state.routingPolicy.routingMode != ModelRoutingMode.MANUAL &&
        state.activeRoutingDecision?.primaryCandidate != null
    if (autoSend && (hasRoutedCandidate || (provider != null && model != null && model.isSupportedForWorkspaceChat))) {
      sendAiPrompt(onResult)
    } else {
      val notice =
        if (!hasRoutedCandidate && (provider == null || model == null)) {
          "Prepared publishing prompt in AI Assist. Select an AI provider/model and press Send."
        } else {
          "Prepared publishing prompt in AI Assist."
        }
      onResult(
        if (autoSend) ProjectOperationResult.Error(notice)
        else ProjectOperationResult.Success(Unit)
      )
    }
  }

  private suspend fun syncOpenEditorsAfterDiskUpdate(
    projectId: String,
    affectedPaths: Set<String>?,
    forceOverwrite: Boolean,
  ) {
    val tabsToCheck =
      _openTabs.value.filter { affectedPaths == null || it.path in affectedPaths }
    for (tab in tabsToCheck) {
      when (val reloaded = projectService.fileService.readFile(projectId, tab.path)) {
        is ProjectOperationResult.Success -> {
          val text = reloaded.data.content.orEmpty()
          if (!tab.isDirty || forceOverwrite) {
            autosaveJobs.remove(tab.path)?.cancel()
            updateTab(tab.path) { cur ->
              val clamped = cur.textFieldValue.selection.start.coerceIn(0, text.length)
              cur.copy(
                file = reloaded.data,
                textFieldValue = TextFieldValue(text, TextRange(clamped)),
                savedContent = text,
                diskSyncedAtEpochMs = reloaded.data.updatedAtEpochMs,
                externalConflictMessage = null,
                autosaveStatus =
                  AutosaveStatus(
                    AutosavePhase.IDLE,
                    "Synced with Git workspace",
                    System.currentTimeMillis(),
                  ),
              )
            }
          } else {
            updateTab(tab.path) { cur ->
              cur.copy(
                file = reloaded.data,
                externalConflictMessage = "Workspace updated by Git while unsaved edits exist.",
              )
            }
          }
        }
        is ProjectOperationResult.Error -> {
          closeEditorTab(tab.path, forceDiscard = true)
        }
      }
    }
  }

  private fun activeTabOrNull(): OpenEditorTab? {
    val path = _activeTabPath.value ?: return null
    return _openTabs.value.firstOrNull { it.path == path }
  }

  private inline fun updateTab(path: String, transform: (OpenEditorTab) -> OpenEditorTab) {
    _openTabs.value =
      _openTabs.value.map { tab ->
        if (tab.path == path) transform(tab) else tab
      }
  }

  private fun currentUnsavedMap(state: ProjectWorkspaceUiState): Map<String, String> =
    state.openTabs
      .filter { it.isDirty && !it.file.isDirectory }
      .associate { it.path to it.textFieldValue.text }

  private suspend fun recordWorkspaceDecisionNote(
    projectId: String,
    conversationId: String?,
    summary: String,
  ) {
    val convId = conversationId ?: return
    projectService.saveAiMessage(
      ProjectAiMessage(
        id = UUID.randomUUID().toString(),
        projectId = projectId,
        conversationId = convId,
        role = ProjectAiRole.SYSTEM,
        content = summary,
        createdAtEpochMs = System.currentTimeMillis(),
      )
    )
  }

  private suspend fun syncOpenEditorAfterChangeSet(
    projectId: String,
    appliedPaths: List<String>,
    forceOverwriteConflicts: Boolean,
  ) {
    appliedPaths.forEach { expandParents(it) }
    val appliedSet = appliedPaths.toSet()
    val matchingTabs = _openTabs.value.filter { it.path in appliedSet }
    for (tab in matchingTabs) {
      when (val reloaded = projectService.fileService.readFile(projectId, tab.path)) {
        is ProjectOperationResult.Success -> {
          val text = reloaded.data.content.orEmpty()
          if (!tab.isDirty || forceOverwriteConflicts) {
            autosaveJobs.remove(tab.path)?.cancel()
            updateTab(tab.path) { cur ->
              val clamped = cur.textFieldValue.selection.start.coerceIn(0, text.length)
              cur.copy(
                file = reloaded.data,
                textFieldValue = TextFieldValue(text, TextRange(clamped)),
                savedContent = text,
                diskSyncedAtEpochMs = reloaded.data.updatedAtEpochMs,
                externalConflictMessage = null,
                autosaveStatus =
                  AutosaveStatus(
                    AutosavePhase.IDLE,
                    "Synced with AI change",
                    System.currentTimeMillis(),
                  ),
              )
            }
          } else {
            updateTab(tab.path) { cur ->
              cur.copy(
                file = reloaded.data,
                externalConflictMessage =
                  "Disk updated by AI while manual edits exist in this tab.",
              )
            }
          }
        }
        is ProjectOperationResult.Error -> {
          // File was deleted by AI change
          closeEditorTab(tab.path, forceDiscard = true)
        }
      }
    }
  }

  private fun expandParents(path: String) {
    val parts = path.split('/')
    if (parts.size <= 1) return
    val additions = mutableSetOf<String>()
    var acc = ""
    for (i in 0 until parts.size - 1) {
      acc = if (acc.isEmpty()) parts[i] else "$acc/${parts[i]}"
      additions += acc
    }
    _expandedFolders.value = _expandedFolders.value + additions
  }

  private fun buildProviderCatalog(
    providers: List<AIProvider>,
  ): Pair<List<AiProviderOption>, Map<String, List<AiModelOption>>> {
    val providerList = mutableListOf<AiProviderOption>()
    val modelsMap = linkedMapOf<String, List<AiModelOption>>()

    providers
      .filter { it.enabled }
      .forEach { provider ->
        val enabledConfigs = provider.configs.filter { it.enabled }
        if (enabledConfigs.isEmpty()) return@forEach

        val collectedModels = mutableListOf<AiModelOption>()
        enabledConfigs.forEach { config ->
          val configModels = provider.models.filter { it.configId == config.id }
          val fallbackDefault = config.defaultModelId?.trim()?.takeIf { it.isNotEmpty() }
          val resolved =
            if (configModels.isNotEmpty()) {
              configModels.sortedByDescending { it.isDefault }
            } else if (fallbackDefault != null) {
              listOf(
                ProviderModel(
                  id = "default_${config.id}",
                  providerId = provider.id,
                  configId = config.id,
                  modelId = fallbackDefault,
                  displayName = fallbackDefault,
                  isDefault = true,
                )
              )
            } else {
              emptyList()
            }

          resolved.forEach { model ->
            collectedModels +=
              AiModelOption(
                providerId = provider.id,
                providerName = provider.name,
                configId = config.id,
                configLabel = config.label,
                adapterType = config.adapterType,
                modelId = model.modelId,
                modelDisplayName = model.displayName,
                isConnected = config.connectionStatus.isHealthy(),
                capabilities = model.capabilities,
                contextWindowTokens = model.contextWindowTokens,
              )
          }
        }

        val primaryAdapter = enabledConfigs.first().adapterType
        providerList +=
          AiProviderOption(
            providerId = provider.id,
            providerName = provider.name,
            primaryAdapterType = primaryAdapter,
            isSupportedForWorkspaceChat =
              enabledConfigs.any { it.adapterType != ProviderAdapterType.UNSUPPORTED_CUSTOM },
            isConnected = enabledConfigs.any { it.connectionStatus.isHealthy() },
            modelCount = collectedModels.size,
          )
        modelsMap[provider.id] = collectedModels
      }

    return providerList to modelsMap
  }
}

class ProjectWorkspaceViewModelFactory(
  private val projectService: ProjectService,
  private val providerService: ProviderService,
  private val previewManager: ProjectPreviewManager = ProjectPreviewManager(projectService),
  private val buildManager: AndroidBuildManager =
    AndroidBuildManager(projectService.fileService.appContext, projectService),
  private val credentialVault: ProviderCredentialVault? = null,
  private val gitService: GitRepositoryService =
    GitRepositoryService(projectService.repository, projectService.fileService),
  private val gitHubAuthService: GitHubAuthService =
    GitHubAuthService(
      projectService.repository,
      credentialVault ?: AndroidKeystoreCredentialVault(projectService.fileService.appContext),
    ),
  private val gitRemoteSyncService: GitRemoteSyncService =
    GitRemoteSyncService(
      projectService.repository,
      projectService.fileService,
      gitService,
      gitHubAuthService,
    ),
  private val publishingService: ProjectPublishingService? = null,
  private val permissionEngine: PermissionAuthorizationEngine? = null,
  private val auditLogger: SecurityAuditLogger? = null,
  private val toolGateway: ToolExecutionGateway? = null,
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
  private val skillRepository: SkillRepository? = null,
  private val skillActivationEngine: SkillActivationEngine? = null,
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(ProjectWorkspaceViewModel::class.java)) {
      val resolvedPerm =
        permissionEngine
          ?: projectService.permissionEngine
          ?: PermissionAuthorizationEngine(projectService.repository)
      val resolvedAudit =
        auditLogger
          ?: projectService.auditLogger
          ?: resolvedPerm.auditLogger
      val resolvedGateway =
        toolGateway
          ?: projectService.toolGateway
          ?: ToolExecutionGateway(resolvedPerm, resolvedAudit)
      return ProjectWorkspaceViewModel(
        projectService = projectService,
        providerService = providerService,
        previewManager = previewManager,
        buildManager = buildManager,
        credentialVault = credentialVault,
        gitService = gitService,
        gitHubAuthService = gitHubAuthService,
        gitRemoteSyncService = gitRemoteSyncService,
        publishingService = publishingService,
        permissionEngine = resolvedPerm,
        auditLogger = resolvedAudit,
        toolGateway = resolvedGateway,
        mcpMothershipManager = mcpMothershipManager,
        mcpPresetManager = mcpPresetManager,
        skillRepository = skillRepository,
        skillActivationEngine = skillActivationEngine,
      ) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
