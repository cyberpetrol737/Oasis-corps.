package com.example.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.InspectedProjectArchive
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.ProviderService
import com.example.data.providers.UsageTrackingService
import com.example.data.providers.adapters.ProviderDiscoveryResult
import com.example.data.providers.adapters.ProviderTestResult
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.CredentialInventoryService
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.ProviderCredentialVault
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.PreferencesStorage
import com.example.domain.model.AIProvider
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.AppSettings
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubDeviceCodePrompt
import com.example.domain.model.GitHubRepositorySummary
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PriorityModelEntry
import com.example.domain.model.Project
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.ProjectFilter
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectSortOrder
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderOperationResult
import com.example.domain.model.ProviderPreset
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.StartupDestination
import com.example.domain.model.VaultCredentialSummary
import com.example.ui.theme.OasisThemeMode
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProjectsUiState(
  val searchQuery: String = "",
  val sortOrder: ProjectSortOrder = ProjectSortOrder.RECENTLY_MODIFIED,
  val filter: ProjectFilter = ProjectFilter.ALL,
  val displayMode: ProjectDisplayMode = ProjectDisplayMode.LIST,
  val allProjects: List<Project> = emptyList(),
  val filteredProjects: List<Project> = emptyList(),
  val isBusy: Boolean = false,
  val githubSession: GitHubAccountSession? = null,
  val githubRepositories: List<GitHubRepositorySummary> = emptyList(),
  val isLoadingGitHubRepos: Boolean = false,
)

class ProjectsViewModel(
  private val projectService: ProjectService,
  private val preferencesStorage: PreferencesStorage,
  private val gitHubAuthService: GitHubAuthService? = null,
  private val gitRemoteSyncService: GitRemoteSyncService? = null,
) : ViewModel() {

  private val resolvedGitService by lazy {
    GitRepositoryService(projectService.repository, projectService.fileService)
  }
  private val resolvedAuthService by lazy {
    gitHubAuthService
      ?: GitHubAuthService(
        projectService.repository,
        AndroidKeystoreCredentialVault(projectService.fileService.appContext),
      )
  }
  private val resolvedRemoteSync by lazy {
    gitRemoteSyncService
      ?: GitRemoteSyncService(
        projectService.repository,
        projectService.fileService,
        resolvedGitService,
        resolvedAuthService,
      )
  }

  private val _searchQuery = MutableStateFlow("")
  private val _sortOrder = MutableStateFlow(ProjectSortOrder.RECENTLY_MODIFIED)
  private val _filter = MutableStateFlow(ProjectFilter.ALL)
  private val _isBusy = MutableStateFlow(false)
  private val _githubRepos = MutableStateFlow<List<GitHubRepositorySummary>>(emptyList())
  private val _isLoadingGitHubRepos = MutableStateFlow(false)

  val uiState: StateFlow<ProjectsUiState> =
    combine(
        projectService.projects,
        _searchQuery,
        _sortOrder,
        _filter,
        preferencesStorage.settings,
      ) { projects, query, sortOrder, filter, settings ->
        val normalized = query.trim()

        val byFilter =
          projects.filter { project ->
            when (filter) {
              ProjectFilter.ALL -> !project.archived
              ProjectFilter.ANDROID -> !project.archived && project.type == ProjectType.ANDROID_APP
              ProjectFilter.WEB ->
                !project.archived &&
                  (project.type == ProjectType.WEB_APP ||
                    project.type == ProjectType.WEBSITE ||
                    project.type == ProjectType.JS_TS)
              ProjectFilter.GAMES -> !project.archived && project.type == ProjectType.GAME
              ProjectFilter.PYTHON -> !project.archived && project.type == ProjectType.PYTHON
              ProjectFilter.CPP -> !project.archived && project.type == ProjectType.CPP
              ProjectFilter.ARCHIVED -> project.archived
            }
          }

        val bySearch =
          if (normalized.isEmpty()) byFilter
          else {
            byFilter.filter {
              it.name.contains(normalized, ignoreCase = true) ||
                it.description.contains(normalized, ignoreCase = true) ||
                it.type.displayName.contains(normalized, ignoreCase = true) ||
                it.framework.displayName.contains(normalized, ignoreCase = true) ||
                it.category.contains(normalized, ignoreCase = true)
            }
          }

        val sorted =
          when (sortOrder) {
            ProjectSortOrder.RECENTLY_OPENED ->
              bySearch.sortedByDescending { it.lastOpenedAtEpochMs ?: it.updatedAtEpochMs }
            ProjectSortOrder.RECENTLY_MODIFIED ->
              bySearch.sortedByDescending { it.updatedAtEpochMs }
            ProjectSortOrder.RECENTLY_CREATED ->
              bySearch.sortedByDescending { it.createdAtEpochMs }
            ProjectSortOrder.ALPHABETICAL ->
              bySearch.sortedBy { it.name.lowercase() }
          }

        ProjectsUiState(
          searchQuery = query,
          sortOrder = sortOrder,
          filter = filter,
          displayMode = settings.projectDisplayMode,
          allProjects = projects,
          filteredProjects = sorted,
          isBusy = _isBusy.value,
        )
      }
      .combine(
        combine(
          _isBusy,
          resolvedAuthService.observeSession(),
          _githubRepos,
          _isLoadingGitHubRepos,
        ) { busy, session, repos, loadingRepos ->
          listOf(busy, session, repos, loadingRepos)
        }
      ) { state, extra ->
        @Suppress("UNCHECKED_CAST")
        state.copy(
          isBusy = extra[0] as Boolean,
          githubSession = extra[1] as GitHubAccountSession?,
          githubRepositories = extra[2] as List<GitHubRepositorySummary>,
          isLoadingGitHubRepos = extra[3] as Boolean,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProjectsUiState(),
      )

  fun onSearchQueryChange(query: String) {
    _searchQuery.value = query
  }

  fun onSortOrderChange(order: ProjectSortOrder) {
    _sortOrder.value = order
  }

  fun onFilterChange(filter: ProjectFilter) {
    _filter.value = filter
  }

  fun toggleDisplayMode() {
    val next =
      if (uiState.value.displayMode == ProjectDisplayMode.LIST) ProjectDisplayMode.GRID
      else ProjectDisplayMode.LIST
    viewModelScope.launch { preferencesStorage.setProjectDisplayMode(next) }
  }

  fun createProject(
    request: CreateProjectRequest,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.createProject(request)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun renameProject(
    projectId: String,
    newName: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.renameProject(projectId, newName)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun updateProjectDescription(
    project: Project,
    newDescription: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res =
        projectService.updateProjectMetadata(
          projectId = project.id,
          name = project.name,
          description = newDescription,
          category = project.category,
        )
      _isBusy.value = false
      onResult(res)
    }
  }

  fun duplicateProject(
    projectId: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.duplicateProject(projectId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun archiveProject(
    projectId: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.archiveProject(projectId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun restoreProject(
    projectId: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.restoreProject(projectId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun deleteProject(
    projectId: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.deleteProject(projectId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun exportProject(
    projectId: String,
    outputStream: OutputStream,
    onResult: (ProjectOperationResult<Int>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.exportProjectToZip(projectId, outputStream)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun inspectZipArchive(
    inputStream: InputStream,
    fallbackName: String,
    onResult: (ProjectOperationResult<InspectedProjectArchive>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.inspectZipArchive(inputStream, fallbackName)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun importArchive(
    archive: InspectedProjectArchive,
    projectName: String,
    description: String,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = projectService.importInspectedArchive(archive, projectName, description)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun refreshGitHubRepositoriesForClone(
    onResult: (ProjectOperationResult<List<GitHubRepositorySummary>>) -> Unit = {},
  ) {
    viewModelScope.launch {
      _isLoadingGitHubRepos.value = true
      val res = resolvedAuthService.listConnectedRepositories()
      if (res is ProjectOperationResult.Success) {
        _githubRepos.value = res.data
      }
      _isLoadingGitHubRepos.value = false
      onResult(res)
    }
  }

  fun cloneGitRepository(
    remoteUrl: String,
    projectName: String = "",
    description: String = "",
    branch: String? = null,
    onResult: (ProjectOperationResult<Project>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res =
        resolvedRemoteSync.cloneRepositoryAsNewProject(
          rawRemoteUrl = remoteUrl,
          requestedName = projectName,
          description = description,
          branch = branch,
        )
      _isBusy.value = false
      onResult(res)
    }
  }
}

data class ProvidersUiState(
  val providers: List<AIProvider> = emptyList(),
  val vaultBackingLabel: String = "",
  val testingConfigIds: Set<String> = emptySet(),
  val testingKeyIds: Set<String> = emptySet(),
  val discoveringConfigIds: Set<String> = emptySet(),
  val isBusy: Boolean = false,
  val routingPolicy: RoutingPolicyConfig = RoutingPolicyConfig(),
  val requestHistory: List<AiRequestHistoryRecord> = emptyList(),
  val filteredRequestHistory: List<AiRequestHistoryRecord> = emptyList(),
  val usageSummary: AggregatedUsageSummary = AggregatedUsageSummary(),
  val historyProjectFilter: String? = null,
  val historyProviderFilter: String? = null,
  val historyStatusFilter: RequestExecutionStatus? = null,
)

class ProvidersViewModel(
  private val providerService: ProviderService,
) : ViewModel() {

  private val _testingConfigIds = MutableStateFlow<Set<String>>(emptySet())
  private val _testingKeyIds = MutableStateFlow<Set<String>>(emptySet())
  private val _discoveringConfigIds = MutableStateFlow<Set<String>>(emptySet())
  private val _isBusy = MutableStateFlow(false)
  private val _historyProjectFilter = MutableStateFlow<String?>(null)
  private val _historyProviderFilter = MutableStateFlow<String?>(null)
  private val _historyStatusFilter = MutableStateFlow<RequestExecutionStatus?>(null)

  private val historyFiltersFlow =
    combine(
      _historyProjectFilter,
      _historyProviderFilter,
      _historyStatusFilter,
    ) { proj, prov, status ->
      Triple(proj, prov, status)
    }

  private val busyAndTestingFlow =
    combine(
      _testingConfigIds,
      _testingKeyIds,
      _discoveringConfigIds,
      _isBusy,
    ) { testCfg, testKey, disc, busy ->
      listOf(testCfg, testKey, disc, busy)
    }

  @Suppress("UNCHECKED_CAST")
  val uiState: StateFlow<ProvidersUiState> =
    combine(
        providerService.providers,
        providerService.routingPolicy,
        providerService.requestHistory,
        busyAndTestingFlow,
        historyFiltersFlow,
      ) { providers, policy, history, busyFlags, filters ->
        val filtered =
          history.filter { rec ->
            (filters.first == null || rec.projectId == filters.first) &&
              (filters.second == null || rec.providerId == filters.second) &&
              (filters.third == null || rec.status == filters.third)
          }
        val usageSummary = UsageTrackingService.aggregateUsage(history, policy)
        ProvidersUiState(
          providers = providers,
          vaultBackingLabel = providerService.vaultBackingLabel,
          testingConfigIds = busyFlags[0] as Set<String>,
          testingKeyIds = busyFlags[1] as Set<String>,
          discoveringConfigIds = busyFlags[2] as Set<String>,
          isBusy = busyFlags[3] as Boolean,
          routingPolicy = policy,
          requestHistory = history,
          filteredRequestHistory = filtered,
          usageSummary = usageSummary,
          historyProjectFilter = filters.first,
          historyProviderFilter = filters.second,
          historyStatusFilter = filters.third,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProvidersUiState(vaultBackingLabel = providerService.vaultBackingLabel),
      )

  fun createProvider(
    request: CreateProviderRequest,
    onResult: (ProviderOperationResult<AIProvider>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.createProvider(request)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun updateProviderMetadata(
    providerId: String,
    name: String,
    preset: ProviderPreset,
    enabled: Boolean,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.updateProviderMetadata(providerId, name, preset, enabled)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun toggleProviderEnabled(
    providerId: String,
    enabled: Boolean,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.toggleProviderEnabled(providerId, enabled)
      onResult(res)
    }
  }

  fun deleteProvider(
    providerId: String,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.deleteProvider(providerId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun addApiConfig(
    providerId: String,
    draft: ApiConfigDraft,
    rawApiKey: String,
    onResult: (ProviderOperationResult<ProviderApiConfig>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.addApiConfig(providerId, draft, rawApiKey)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun updateApiConfig(
    configId: String,
    draft: ApiConfigDraft,
    replacementApiKey: String? = null,
    removeExistingKey: Boolean = false,
    onResult: (ProviderOperationResult<ProviderApiConfig>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.updateApiConfig(configId, draft, replacementApiKey, removeExistingKey)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun toggleConfigEnabled(
    configId: String,
    enabled: Boolean,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.toggleConfigEnabled(configId, enabled)
      onResult(res)
    }
  }

  fun deleteApiConfig(
    configId: String,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.deleteApiConfig(configId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun addManualModel(
    providerId: String,
    configId: String,
    modelId: String,
    displayName: String,
    setAsDefault: Boolean,
    capabilities: List<ModelCapability> = emptyList(),
    contextWindowTokens: Int? = null,
    enabled: Boolean = true,
    priorityOrder: Int = 100,
    inputCostPer1MTokensUsd: Double? = null,
    outputCostPer1MTokensUsd: Double? = null,
    onResult: (ProviderOperationResult<ProviderModel>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res =
        providerService.addManualModel(
          providerId = providerId,
          configId = configId,
          modelId = modelId,
          displayName = displayName,
          setAsDefault = setAsDefault,
          capabilities = capabilities,
          contextWindowTokens = contextWindowTokens,
          priorityOrder = priorityOrder,
          inputCostPer1MTokensUsd = inputCostPer1MTokensUsd,
          outputCostPer1MTokensUsd = outputCostPer1MTokensUsd,
        )
      val finalRes =
        if (res is ProviderOperationResult.Success && !enabled) {
          providerService.toggleModelEnabled(res.data.id, false)
          ProviderOperationResult.Success(res.data.copy(enabled = false))
        } else {
          res
        }
      _isBusy.value = false
      onResult(finalRes)
    }
  }

  fun updateModel(
    modelRecordId: String,
    modelId: String,
    displayName: String,
    onResult: (ProviderOperationResult<ProviderModel>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.updateModel(modelRecordId, modelId, displayName)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun deleteModel(
    modelRecordId: String,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      val res = providerService.deleteModel(modelRecordId)
      onResult(res)
    }
  }

  fun setDefaultModel(
    configId: String,
    modelId: String,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      val res = providerService.setDefaultModel(configId, modelId)
      onResult(res)
    }
  }

  fun testConfigConnection(
    configId: String,
    explicitModelId: String? = null,
    onResult: (ProviderTestResult) -> Unit,
  ) {
    viewModelScope.launch {
      _testingConfigIds.update { it + configId }
      val result = providerService.testConfigConnection(configId, explicitModelId)
      _testingConfigIds.update { it - configId }
      onResult(result)
    }
  }

  fun discoverModelsForConfig(
    configId: String,
    onResult: (ProviderDiscoveryResult) -> Unit,
  ) {
    viewModelScope.launch {
      _discoveringConfigIds.update { it + configId }
      val result = providerService.discoverModelsForConfig(configId)
      _discoveringConfigIds.update { it - configId }
      onResult(result)
    }
  }

  fun testDraftConnection(
    draft: ApiConfigDraft,
    rawApiKey: String,
    modelId: String?,
    onResult: (ProviderTestResult) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val result = providerService.testDraftConnection(draft, rawApiKey, modelId)
      _isBusy.value = false
      onResult(result)
    }
  }

  fun discoverModelsForDraft(
    draft: ApiConfigDraft,
    rawApiKey: String,
    onResult: (ProviderDiscoveryResult) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val result = providerService.discoverModelsForDraft(draft, rawApiKey)
      _isBusy.value = false
      onResult(result)
    }
  }

  fun setRoutingMode(mode: ModelRoutingMode) {
    viewModelScope.launch {
      val current = providerService.getRoutingPolicy()
      providerService.saveRoutingPolicy(current.copy(routingMode = mode))
    }
  }

  fun saveRoutingPolicy(
    policy: RoutingPolicyConfig,
    onResult: (ProviderOperationResult<RoutingPolicyConfig>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.saveRoutingPolicy(policy)
      onResult(res)
    }
  }

  fun addPriorityEntry(entry: PriorityModelEntry) {
    viewModelScope.launch {
      val current = providerService.getRoutingPolicy()
      if (current.priorityOrder.any { it.key == entry.key }) return@launch
      providerService.saveRoutingPolicy(
        current.copy(priorityOrder = current.priorityOrder + entry)
      )
    }
  }

  fun movePriorityEntry(entryKey: String, directionDelta: Int) {
    viewModelScope.launch {
      val current = providerService.getRoutingPolicy()
      val list = current.priorityOrder.toMutableList()
      val index = list.indexOfFirst { it.key == entryKey }
      if (index < 0) return@launch
      val target = (index + directionDelta).coerceIn(0, list.lastIndex)
      if (target == index) return@launch
      val item = list.removeAt(index)
      list.add(target, item)
      providerService.saveRoutingPolicy(current.copy(priorityOrder = list))
    }
  }

  fun removePriorityEntry(entryKey: String) {
    viewModelScope.launch {
      val current = providerService.getRoutingPolicy()
      providerService.saveRoutingPolicy(
        current.copy(priorityOrder = current.priorityOrder.filterNot { it.key == entryKey })
      )
    }
  }

  fun addApiKey(
    configId: String,
    label: String,
    rawApiKey: String,
    onResult: (ProviderOperationResult<ProviderApiKeyEntry>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = providerService.addApiKey(configId, label, rawApiKey)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun removeApiKey(
    keyId: String,
    onResult: (ProviderOperationResult<Unit>) -> Unit,
  ) {
    viewModelScope.launch {
      val res = providerService.removeApiKey(keyId)
      onResult(res)
    }
  }

  fun toggleApiKeyEnabled(
    keyId: String,
    enabled: Boolean,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.toggleApiKeyEnabled(keyId, enabled)
      onResult(res)
    }
  }

  fun moveApiKeyPriority(
    keyId: String,
    directionDelta: Int,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.moveApiKeyPriority(keyId, directionDelta)
      onResult(res)
    }
  }

  fun testApiKey(
    keyId: String,
    explicitModelId: String? = null,
    onResult: (ProviderTestResult) -> Unit,
  ) {
    viewModelScope.launch {
      _testingKeyIds.update { it + keyId }
      val result = providerService.testApiKey(keyId, explicitModelId)
      _testingKeyIds.update { it - keyId }
      onResult(result)
    }
  }

  fun updateModelMetadata(
    modelRecordId: String,
    modelId: String,
    displayName: String,
    capabilities: List<ModelCapability>,
    contextWindowTokens: Int?,
    enabled: Boolean,
    priorityOrder: Int,
    inputCostPer1MTokensUsd: Double?,
    outputCostPer1MTokensUsd: Double?,
    onResult: (ProviderOperationResult<ProviderModel>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res =
        providerService.updateModelMetadata(
          modelRecordId = modelRecordId,
          modelId = modelId,
          displayName = displayName,
          capabilities = capabilities,
          contextWindowTokens = contextWindowTokens,
          enabled = enabled,
          priorityOrder = priorityOrder,
          inputCostPer1MTokensUsd = inputCostPer1MTokensUsd,
          outputCostPer1MTokensUsd = outputCostPer1MTokensUsd,
        )
      _isBusy.value = false
      onResult(res)
    }
  }

  fun toggleModelEnabled(
    modelRecordId: String,
    enabled: Boolean,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = providerService.toggleModelEnabled(modelRecordId, enabled)
      onResult(res)
    }
  }

  fun setHistoryProjectFilter(projectId: String?) {
    _historyProjectFilter.value = projectId
  }

  fun setHistoryProviderFilter(providerId: String?) {
    _historyProviderFilter.value = providerId
  }

  fun setHistoryStatusFilter(status: RequestExecutionStatus?) {
    _historyStatusFilter.value = status
  }

  fun clearRequestHistory(
    projectId: String? = null,
    onResult: (ProviderOperationResult<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      providerService.clearRequestHistory(projectId)
      onResult(ProviderOperationResult.Success(Unit))
    }
  }
}

class SettingsViewModel(
  private val preferencesStorage: PreferencesStorage,
  private val gitHubAuthService: GitHubAuthService? = null,
  private val permissionEngine: PermissionAuthorizationEngine? = null,
  private val auditLogger: SecurityAuditLogger? = permissionEngine?.auditLogger,
  private val credentialInventoryService: CredentialInventoryService? = null,
  private val projectService: ProjectService? = null,
) : ViewModel() {

  val settings: StateFlow<AppSettings> =
    preferencesStorage.settings.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = AppSettings(),
    )

  val gitAuthorSettings: StateFlow<GitAuthorSettings> =
    (gitHubAuthService?.observeAuthorSettings() ?: kotlinx.coroutines.flow.flowOf(GitAuthorSettings()))
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GitAuthorSettings(),
      )

  val githubSession: StateFlow<GitHubAccountSession?> =
    (gitHubAuthService?.observeSession() ?: kotlinx.coroutines.flow.flowOf(null))
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
      )

  private val _activeDevicePrompt = MutableStateFlow<GitHubDeviceCodePrompt?>(null)
  val activeDevicePrompt: StateFlow<GitHubDeviceCodePrompt?> = _activeDevicePrompt.asStateFlow()

  private val _isGitAuthBusy = MutableStateFlow(false)
  val isGitAuthBusy: StateFlow<Boolean> = _isGitAuthBusy.asStateFlow()

  private val _showResetConfirmation = MutableStateFlow(false)
  val showResetConfirmation: StateFlow<Boolean> = _showResetConfirmation.asStateFlow()

  val permissionGrants: StateFlow<List<ScopedPermissionGrant>> =
    (permissionEngine?.observeGrants() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
      )

  val auditLogs: StateFlow<List<SecurityAuditEvent>> =
    (auditLogger?.observeAuditLogs() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
      )

  val availableProjects: StateFlow<List<Project>> =
    (projectService?.projects ?: kotlinx.coroutines.flow.flowOf(emptyList()))
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
      )

  private val _credentialInventory = MutableStateFlow<List<VaultCredentialSummary>>(emptyList())
  val credentialInventory: StateFlow<List<VaultCredentialSummary>> =
    _credentialInventory.asStateFlow()

  private val _isSecurityBusy = MutableStateFlow(false)
  val isSecurityBusy: StateFlow<Boolean> = _isSecurityBusy.asStateFlow()

  val vaultBackingLabel: String
    get() = credentialInventoryService?.vaultBackingLabel ?: "Android Keystore Encrypted Vault"

  init {
    refreshCredentialInventory()
  }

  fun refreshCredentialInventory() {
    val svc = credentialInventoryService ?: return
    viewModelScope.launch {
      _credentialInventory.value = svc.listMaskedInventory()
    }
  }

  fun grantOrUpdateScopedPermission(
    principalType: CallerPrincipalType,
    principalId: String,
    capability: OasisCapability,
    scopeProjectId: String?,
    scopeIntegrationId: String? = null,
    level: PermissionDecisionLevel,
    note: String = "",
    onResult: (ProjectOperationResult<ScopedPermissionGrant>) -> Unit = {},
  ) {
    val engine = permissionEngine ?: return
    viewModelScope.launch {
      _isSecurityBusy.value = true
      val grant =
        engine.grantPermission(
          principalType = principalType,
          principalId = principalId,
          capability = capability,
          scopeProjectId = scopeProjectId,
          scopeIntegrationId = scopeIntegrationId,
          level = level,
          note = note,
        )
      _isSecurityBusy.value = false
      onResult(ProjectOperationResult.Success(grant))
    }
  }

  fun revokeScopedPermission(
    grantId: String,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val engine = permissionEngine ?: return
    viewModelScope.launch {
      _isSecurityBusy.value = true
      val removed = engine.revokePermission(grantId)
      _isSecurityBusy.value = false
      if (removed) onResult(ProjectOperationResult.Success(Unit))
      else onResult(ProjectOperationResult.Error("Permission grant not found."))
    }
  }

  fun rotateVaultCredential(
    summary: VaultCredentialSummary,
    newSecret: String,
    onResult: (ProjectOperationResult<String>) -> Unit = {},
  ) {
    val svc = credentialInventoryService ?: return
    viewModelScope.launch {
      _isSecurityBusy.value = true
      val res = svc.rotateSecret(summary, newSecret)
      _credentialInventory.value = svc.listMaskedInventory()
      _isSecurityBusy.value = false
      res.fold(
        onSuccess = { masked -> onResult(ProjectOperationResult.Success(masked)) },
        onFailure = { err ->
          onResult(ProjectOperationResult.Error(err.message ?: "Unable to rotate credential."))
        },
      )
    }
  }

  fun deleteVaultCredential(
    summary: VaultCredentialSummary,
    onResult: (ProjectOperationResult<Unit>) -> Unit = {},
  ) {
    val svc = credentialInventoryService ?: return
    viewModelScope.launch {
      _isSecurityBusy.value = true
      svc.deleteCredential(summary)
      _credentialInventory.value = svc.listMaskedInventory()
      _isSecurityBusy.value = false
      onResult(ProjectOperationResult.Success(Unit))
    }
  }

  fun clearSecurityAuditLogs(onResult: () -> Unit = {}) {
    val logger = auditLogger ?: return
    viewModelScope.launch {
      logger.clearAuditLogs()
      onResult()
    }
  }

  fun setThemeMode(mode: OasisThemeMode) {
    viewModelScope.launch { preferencesStorage.setThemeMode(mode) }
  }

  fun setCompactDensity(enabled: Boolean) {
    viewModelScope.launch { preferencesStorage.setCompactDensity(enabled) }
  }

  fun setConfirmDestructiveActions(enabled: Boolean) {
    viewModelScope.launch { preferencesStorage.setConfirmDestructiveActions(enabled) }
  }

  fun setStartupDestination(destination: StartupDestination) {
    viewModelScope.launch { preferencesStorage.setStartupDestination(destination) }
  }

  fun setMasterLoopingEnabled(enabled: Boolean) {
    viewModelScope.launch { preferencesStorage.setMasterLoopingEnabled(enabled) }
  }

  fun saveGitAuthorSettings(
    authorName: String,
    authorEmail: String,
    githubClientId: String,
    onResult: (ProjectOperationResult<GitAuthorSettings>) -> Unit = {},
  ) {
    val auth = gitHubAuthService ?: return
    viewModelScope.launch {
      _isGitAuthBusy.value = true
      val res = auth.saveAuthorSettings(authorName, authorEmail, githubClientId)
      _isGitAuthBusy.value = false
      onResult(res)
    }
  }

  fun connectGitHubWithToken(
    token: String,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
    onResult: (ProjectOperationResult<GitHubAccountSession>) -> Unit = {},
  ) {
    val auth = gitHubAuthService ?: return
    viewModelScope.launch {
      _isGitAuthBusy.value = true
      val res = auth.connectWithPersonalAccessToken(token, apiBaseUrl)
      _isGitAuthBusy.value = false
      onResult(res)
    }
  }

  fun startGitHubDeviceFlow(
    clientId: String,
    authBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_WEB_URL,
    apiBaseUrl: String = GitHubAccountSession.DEFAULT_GITHUB_API_URL,
    onResult: (ProjectOperationResult<GitHubDeviceCodePrompt>) -> Unit = {},
  ) {
    val auth = gitHubAuthService ?: return
    viewModelScope.launch {
      _isGitAuthBusy.value = true
      val res = auth.startDeviceCodeFlow(clientId, authBaseUrl, apiBaseUrl)
      if (res is ProjectOperationResult.Success) {
        _activeDevicePrompt.value = res.data
      }
      _isGitAuthBusy.value = false
      onResult(res)
    }
  }

  fun pollGitHubDeviceFlow(
    onResult: (ProjectOperationResult<GitHubAccountSession?>) -> Unit = {},
  ) {
    val auth = gitHubAuthService ?: return
    val prompt = _activeDevicePrompt.value ?: run {
      onResult(ProjectOperationResult.Error("No active GitHub authorization request."))
      return
    }
    viewModelScope.launch {
      _isGitAuthBusy.value = true
      val res = auth.pollDeviceCodeAuthorization(prompt)
      if (res is ProjectOperationResult.Success && res.data != null) {
        _activeDevicePrompt.value = null
      }
      _isGitAuthBusy.value = false
      onResult(res)
    }
  }

  fun clearGitHubDevicePrompt() {
    _activeDevicePrompt.value = null
  }

  fun disconnectGitHub(onResult: (ProjectOperationResult<Unit>) -> Unit = {}) {
    val auth = gitHubAuthService ?: return
    viewModelScope.launch {
      _isGitAuthBusy.value = true
      val res = auth.disconnectGitHub()
      _activeDevicePrompt.value = null
      _isGitAuthBusy.value = false
      onResult(res)
    }
  }

  fun requestResetPreferences(onDirectResetComplete: () -> Unit) {
    if (settings.value.confirmDestructiveActions) {
      _showResetConfirmation.value = true
    } else {
      viewModelScope.launch {
        preferencesStorage.resetToDefaults()
        onDirectResetComplete()
      }
    }
  }

  fun dismissResetConfirmation() {
    _showResetConfirmation.value = false
  }

  fun confirmResetPreferences(onResetComplete: () -> Unit) {
    _showResetConfirmation.value = false
    viewModelScope.launch {
      preferencesStorage.resetToDefaults()
      onResetComplete()
    }
  }
}

class OasisFeatureViewModelFactory(
  private val preferencesStorage: PreferencesStorage,
  private val projectService: ProjectService,
  private val providerService: ProviderService,
  private val credentialVault: ProviderCredentialVault? = null,
  private val permissionEngine: PermissionAuthorizationEngine? = projectService.permissionEngine,
  private val auditLogger: SecurityAuditLogger? =
    projectService.auditLogger ?: permissionEngine?.auditLogger,
  private val credentialInventoryService: CredentialInventoryService? = null,
  private val gitHubAuthService: GitHubAuthService =
    GitHubAuthService(
      projectService.repository,
      credentialVault ?: AndroidKeystoreCredentialVault(projectService.fileService.appContext),
      auditLogger = auditLogger,
    ),
  private val gitRemoteSyncService: GitRemoteSyncService =
    GitRemoteSyncService(
      projectService.repository,
      projectService.fileService,
      GitRepositoryService(projectService.repository, projectService.fileService, auditLogger = auditLogger),
      gitHubAuthService,
    ),
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T =
    when {
      modelClass.isAssignableFrom(ProjectsViewModel::class.java) ->
        ProjectsViewModel(projectService, preferencesStorage, gitHubAuthService, gitRemoteSyncService) as T
      modelClass.isAssignableFrom(ProvidersViewModel::class.java) ->
        ProvidersViewModel(providerService) as T
      modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
        val resolvedVault =
          credentialVault ?: AndroidKeystoreCredentialVault(projectService.fileService.appContext)
        val resolvedPerm = permissionEngine ?: PermissionAuthorizationEngine(projectService.repository)
        val resolvedAudit = auditLogger ?: resolvedPerm.auditLogger
        val resolvedInventory =
          credentialInventoryService
            ?: CredentialInventoryService(
              credentialVault = resolvedVault,
              providerRepository = null,
              projectRepository = projectService.repository,
              auditLogger = resolvedAudit,
              providersFlow = providerService.providers,
            )
        SettingsViewModel(
          preferencesStorage = preferencesStorage,
          gitHubAuthService = gitHubAuthService,
          permissionEngine = resolvedPerm,
          auditLogger = resolvedAudit,
          credentialInventoryService = resolvedInventory,
          projectService = projectService,
        ) as T
      }
      else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
