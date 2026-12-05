package com.example.ui.state

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.providers.ProviderService
import com.example.data.skills.AgentSkillStandardParser
import com.example.data.skills.InspectedSkillCandidatePackage
import com.example.data.skills.SkillDependencyAnalyzer
import com.example.data.skills.SkillLifecycleManager
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.AIProvider
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ModelCapability
import com.example.domain.model.Project
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.SkillCompatibilityReport
import com.example.domain.model.SkillDiffSummary
import com.example.domain.model.SkillExecutionHistoryEntry
import com.example.domain.model.SkillFrontmatter
import com.example.domain.model.SkillRegistryCatalogEntry
import com.example.domain.model.SkillSourceType
import com.example.domain.model.SkillTrustLevel
import com.example.domain.model.SkillVersionRecord
import com.example.domain.model.TeamDefinition
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SkillsUiTab(
  val label: String,
  val testTag: String,
) {
  LIBRARY("Library", "skills_tab_library"),
  DISCOVER("Discover & Import", "skills_tab_discover"),
  STUDIO("Skill Studio", "skills_tab_studio"),
  SCOPES("Scopes & Teams", "skills_tab_scopes"),
  HISTORY("History & Compat", "skills_tab_history"),
}

data class SkillModelPreviewChoice(
  val providerId: String,
  val providerName: String,
  val adapterType: ProviderAdapterType,
  val modelId: String,
  val displayName: String,
  val capabilities: Set<ModelCapability>,
  val contextWindowTokens: Int?,
) {
  val key: String get() = "$providerId::$modelId"
  val label: String get() = "$providerName · $displayName"
}

data class SkillStudioDraft(
  val editingSkillId: String? = null,
  val slug: String = "",
  val description: String = "",
  val license: String = "Apache-2.0",
  val author: String = "",
  val version: String = "1.0.0",
  val compatibility: String = "",
  val categoriesText: String = "",
  val allowedToolsText: String = "",
  val mcpServersText: String = "",
  val instructionsMarkdown: String = "",
  val supportingFiles: Map<String, String> = emptyMap(),
  val isGlobalDefault: Boolean = false,
  val rawMode: Boolean = false,
  val rawSkillMdText: String = "",
  val validationErrors: List<String> = emptyList(),
  val validationWarnings: List<String> = emptyList(),
)

data class SkillsUiState(
  val installedSkills: List<InstalledSkill> = emptyList(),
  val assignments: List<SkillAssignment> = emptyList(),
  val executionHistory: List<SkillExecutionHistoryEntry> = emptyList(),
  val projects: List<Project> = emptyList(),
  val teams: List<TeamDefinition> = emptyList(),
  val availableModels: List<SkillModelPreviewChoice> = emptyList(),
  val registeredTools: Set<String> = emptySet(),
  val connectedMcpIntegrations: Set<String> = emptySet(),
  val selectedTab: SkillsUiTab = SkillsUiTab.LIBRARY,
  val searchQuery: String = "",
  val categoryFilter: String? = null,
  val trustFilter: SkillTrustLevel? = null,
  val sourceFilter: SkillSourceType? = null,
  val selectedSkillId: String? = null,
  val gitUrlInput: String = "",
  val gitBranchInput: String = "",
  val gitSubpathInput: String = "",
  val localDirPathInput: String = "",
  val registryUrlInput: String = "",
  val registryCatalog: List<SkillRegistryCatalogEntry> = emptyList(),
  val discoveredCandidates: List<InspectedSkillCandidatePackage> = emptyList(),
  val activeInspectionCandidate: InspectedSkillCandidatePackage? = null,
  val activeInspectionCompat: SkillCompatibilityReport? = null,
  val pendingUpdateSkillId: String? = null,
  val pendingUpdateCandidate: InspectedSkillCandidatePackage? = null,
  val pendingUpdateDiff: SkillDiffSummary? = null,
  val versionHistorySkillId: String? = null,
  val versionHistory: List<SkillVersionRecord> = emptyList(),
  val compatibilityModalSkillId: String? = null,
  val compatibilityReport: SkillCompatibilityReport? = null,
  val forkModalSkillId: String? = null,
  val studioDraft: SkillStudioDraft = SkillStudioDraft(),
  val focusedProjectId: String? = null,
  val isBusy: Boolean = false,
  val statusBanner: String? = null,
  val statusIsError: Boolean = false,
) {
  val allCategories: List<String>
    get() = installedSkills.flatMap { it.categories }.distinct().sorted()

  val filteredSkills: List<InstalledSkill>
    get() {
      val q = searchQuery.trim().lowercase()
      return installedSkills.filter { skill ->
        val matchesQuery =
          q.isEmpty() ||
            skill.slug.lowercase().contains(q) ||
            skill.description.lowercase().contains(q) ||
            skill.author.orEmpty().lowercase().contains(q) ||
            skill.categories.any { it.lowercase().contains(q) }
        val matchesCat = categoryFilter == null || categoryFilter in skill.categories
        val matchesTrust = trustFilter == null || skill.trustLevel == trustFilter
        val matchesSource = sourceFilter == null || skill.sourceInfo.sourceType == sourceFilter
        matchesQuery && matchesCat && matchesTrust && matchesSource
      }
    }
}

private data class SkillsControlState(
  val selectedTab: SkillsUiTab = SkillsUiTab.LIBRARY,
  val searchQuery: String = "",
  val categoryFilter: String? = null,
  val trustFilter: SkillTrustLevel? = null,
  val sourceFilter: SkillSourceType? = null,
  val selectedSkillId: String? = null,
  val gitUrlInput: String = "",
  val gitBranchInput: String = "",
  val gitSubpathInput: String = "",
  val localDirPathInput: String = "",
  val registryUrlInput: String = "",
  val registryCatalog: List<SkillRegistryCatalogEntry> = emptyList(),
  val discoveredCandidates: List<InspectedSkillCandidatePackage> = emptyList(),
  val activeInspectionCandidate: InspectedSkillCandidatePackage? = null,
  val activeInspectionCompat: SkillCompatibilityReport? = null,
  val pendingUpdateSkillId: String? = null,
  val pendingUpdateCandidate: InspectedSkillCandidatePackage? = null,
  val pendingUpdateDiff: SkillDiffSummary? = null,
  val versionHistorySkillId: String? = null,
  val versionHistory: List<SkillVersionRecord> = emptyList(),
  val compatibilityModalSkillId: String? = null,
  val compatibilityReport: SkillCompatibilityReport? = null,
  val forkModalSkillId: String? = null,
  val studioDraft: SkillStudioDraft = SkillStudioDraft(),
  val focusedProjectId: String? = null,
  val isBusy: Boolean = false,
  val statusBanner: String? = null,
  val statusIsError: Boolean = false,
)

class SkillsViewModel(
  val lifecycleManager: SkillLifecycleManager,
  private val projectRepository: ProjectRepository,
  private val providerService: ProviderService,
  private val toolGateway: ToolExecutionGateway? = null,
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
) : ViewModel() {

  private val controlState = MutableStateFlow(SkillsControlState())

  private val coreDataFlow =
    combine(
      lifecycleManager.observeInstalledSkills(),
      lifecycleManager.observeAssignments(),
      lifecycleManager.observeExecutionHistory(),
      projectRepository.projects,
      projectRepository.observeTeamDefinitions(),
      providerService.providers,
      mcpMothershipManager?.servers ?: flowOf(emptyList()),
      mcpPresetManager?.presetConnections ?: flowOf(emptyList()),
    ) { arr ->
      @Suppress("UNCHECKED_CAST")
      val skills = arr[0] as List<InstalledSkill>
      @Suppress("UNCHECKED_CAST")
      val assignments = arr[1] as List<SkillAssignment>
      @Suppress("UNCHECKED_CAST")
      val history = arr[2] as List<SkillExecutionHistoryEntry>
      @Suppress("UNCHECKED_CAST")
      val projects = arr[3] as List<Project>
      @Suppress("UNCHECKED_CAST")
      val teams = arr[4] as List<TeamDefinition>
      @Suppress("UNCHECKED_CAST")
      val providers = arr[5] as List<AIProvider>
      @Suppress("UNCHECKED_CAST")
      val mcpServers = arr[6] as List<com.example.domain.model.McpServerConfig>
      @Suppress("UNCHECKED_CAST")
      val mcpPresets = arr[7] as List<com.example.domain.model.McpPresetConnectionState>

      val models = extractModels(providers)
      val connectedMcp =
        buildSet {
          mcpServers.filter { it.enabled }.forEach {
            add(it.id.lowercase())
            add(it.name.lowercase())
          }
          mcpPresets.filter { it.connectionStatus.isOperational }.forEach {
            add(it.presetId.integrationId.lowercase())
            add(it.presetId.displayName.lowercase())
          }
          toolGateway?.listConnectedMcpIntegrationIds("global")?.let { addAll(it) }
        }
      CoreDataBundle(skills, assignments, history, projects, teams, models, connectedMcp)
    }

  val uiState: StateFlow<SkillsUiState> =
    combine(coreDataFlow, controlState) { core, ctrl ->
      SkillsUiState(
        installedSkills = core.skills,
        assignments = core.assignments,
        executionHistory = core.history,
        projects = core.projects,
        teams = core.teams,
        availableModels = core.models,
        registeredTools = toolGateway?.registeredToolNames().orEmpty(),
        connectedMcpIntegrations = core.connectedMcp,
        selectedTab = ctrl.selectedTab,
        searchQuery = ctrl.searchQuery,
        categoryFilter = ctrl.categoryFilter,
        trustFilter = ctrl.trustFilter,
        sourceFilter = ctrl.sourceFilter,
        selectedSkillId = ctrl.selectedSkillId,
        gitUrlInput = ctrl.gitUrlInput,
        gitBranchInput = ctrl.gitBranchInput,
        gitSubpathInput = ctrl.gitSubpathInput,
        localDirPathInput = ctrl.localDirPathInput,
        registryUrlInput = ctrl.registryUrlInput,
        registryCatalog = ctrl.registryCatalog,
        discoveredCandidates = ctrl.discoveredCandidates,
        activeInspectionCandidate = ctrl.activeInspectionCandidate,
        activeInspectionCompat = ctrl.activeInspectionCompat,
        pendingUpdateSkillId = ctrl.pendingUpdateSkillId,
        pendingUpdateCandidate = ctrl.pendingUpdateCandidate,
        pendingUpdateDiff = ctrl.pendingUpdateDiff,
        versionHistorySkillId = ctrl.versionHistorySkillId,
        versionHistory = ctrl.versionHistory,
        compatibilityModalSkillId = ctrl.compatibilityModalSkillId,
        compatibilityReport = ctrl.compatibilityReport,
        forkModalSkillId = ctrl.forkModalSkillId,
        studioDraft = ctrl.studioDraft,
        focusedProjectId = ctrl.focusedProjectId,
        isBusy = ctrl.isBusy,
        statusBanner = ctrl.statusBanner,
        statusIsError = ctrl.statusIsError,
      )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SkillsUiState())

  fun bindProjectContext(projectId: String?) {
    controlState.value = controlState.value.copy(focusedProjectId = projectId?.takeIf { it.isNotBlank() })
  }

  fun selectTab(tab: SkillsUiTab) {
    controlState.value = controlState.value.copy(selectedTab = tab)
  }

  fun setSearchQuery(q: String) {
    controlState.value = controlState.value.copy(searchQuery = q)
  }

  fun setCategoryFilter(cat: String?) {
    controlState.value = controlState.value.copy(categoryFilter = cat)
  }

  fun setTrustFilter(trust: SkillTrustLevel?) {
    controlState.value = controlState.value.copy(trustFilter = trust)
  }

  fun setSourceFilter(source: SkillSourceType?) {
    controlState.value = controlState.value.copy(sourceFilter = source)
  }

  fun selectSkill(skillId: String?) {
    controlState.value = controlState.value.copy(selectedSkillId = skillId)
  }

  fun updateGitInputs(url: String? = null, branch: String? = null, subpath: String? = null) {
    val cur = controlState.value
    controlState.value = cur.copy(
      gitUrlInput = url ?: cur.gitUrlInput,
      gitBranchInput = branch ?: cur.gitBranchInput,
      gitSubpathInput = subpath ?: cur.gitSubpathInput,
    )
  }

  fun updateLocalDirPathInput(path: String) {
    controlState.value = controlState.value.copy(localDirPathInput = path)
  }

  fun updateRegistryUrlInput(url: String) {
    controlState.value = controlState.value.copy(registryUrlInput = url)
  }

  fun dismissStatusBanner() {
    controlState.value = controlState.value.copy(statusBanner = null, statusIsError = false)
  }

  fun inspectGitRepository(
    urlOverride: String? = null,
    branchOverride: String? = null,
    subpathOverride: String? = null,
  ) {
    val cur = controlState.value
    val url = (urlOverride ?: cur.gitUrlInput).trim()
    val branch = (branchOverride ?: cur.gitBranchInput).trim().takeIf { it.isNotEmpty() }
    val subpath = (subpathOverride ?: cur.gitSubpathInput).trim().takeIf { it.isNotEmpty() }
    if (url.isBlank()) {
      setStatus("Enter an HTTPS Git repository URL to inspect.", isError = true)
      return
    }
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      val res = lifecycleManager.sourceAdapters.gitAdapter.inspectGitRepository(url, branch, subpath)
      handleDiscoveredCandidatesResult(res, "Git repository")
    }
  }

  fun inspectZipUri(uri: Uri) {
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      val appCtx = lifecycleManager.storage.appContext
      val label = lifecycleManager.sourceAdapters.localDirAdapter.resolveDisplayName(uri)
      val stream: InputStream? = runCatching { appCtx.contentResolver.openInputStream(uri) }.getOrNull()
      if (stream == null) {
        controlState.value = controlState.value.copy(isBusy = false)
        setStatus("Could not open selected archive.", isError = true)
        return@launch
      }
      val res = stream.use { lifecycleManager.sourceAdapters.zipAdapter.inspectZipStream(it, label) }
      handleDiscoveredCandidatesResult(res, label)
    }
  }

  fun inspectZipStream(stream: InputStream, sourceLabel: String) {
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      val res = lifecycleManager.sourceAdapters.zipAdapter.inspectZipStream(stream, sourceLabel)
      handleDiscoveredCandidatesResult(res, sourceLabel)
    }
  }

  fun inspectLocalDirectory(dirPath: String? = null) {
    val path = (dirPath ?: controlState.value.localDirPathInput).trim()
    if (path.isBlank()) {
      setStatus("Enter a local directory path containing SKILL.md.", isError = true)
      return
    }
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      val res = lifecycleManager.sourceAdapters.localDirAdapter.inspectDirectory(File(path))
      handleDiscoveredCandidatesResult(res, path)
    }
  }

  fun fetchRegistryCatalog(urlOverride: String? = null) {
    val url = (urlOverride ?: controlState.value.registryUrlInput).trim()
    if (url.isBlank()) {
      setStatus("Enter an HTTPS compatible skill registry JSON endpoint.", isError = true)
      return
    }
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      when (val res = lifecycleManager.sourceAdapters.registryAdapter.fetchCatalog(url)) {
        is ProjectOperationResult.Success -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              registryCatalog = res.data,
              statusBanner = "Loaded ${res.data.size} skill(s) from registry.",
              statusIsError = false,
            )
        }
        is ProjectOperationResult.Error -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              registryCatalog = emptyList(),
              statusBanner = res.message,
              statusIsError = true,
            )
        }
      }
    }
  }

  fun inspectRegistryEntry(entry: SkillRegistryCatalogEntry) {
    inspectGitRepository(urlOverride = entry.sourceUrl, subpathOverride = entry.subpath)
  }

  fun selectDiscoveredCandidate(candidatePkg: InspectedSkillCandidatePackage) {
    val compat = evaluateCompatForCandidate(candidatePkg)
    controlState.value =
      controlState.value.copy(
        activeInspectionCandidate = candidatePkg,
        activeInspectionCompat = compat,
      )
  }

  fun clearDiscoveredCandidates() {
    controlState.value =
      controlState.value.copy(
        discoveredCandidates = emptyList(),
        activeInspectionCandidate = null,
        activeInspectionCompat = null,
      )
  }

  fun dismissInspectionModal() {
    controlState.value =
      controlState.value.copy(
        activeInspectionCandidate = null,
        activeInspectionCompat = null,
      )
  }

  fun confirmInstallInspectedCandidate(
    enableImmediately: Boolean = true,
    isGlobalDefault: Boolean = false,
    allowOverwrite: Boolean = false,
    onResult: (ProjectOperationResult<InstalledSkill>) -> Unit = {},
  ) {
    val candidate = controlState.value.activeInspectionCandidate ?: return
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true)
      val res =
        lifecycleManager.installInspectedCandidate(
          candidatePkg = candidate,
          enableImmediately = enableImmediately,
          isGlobalDefault = isGlobalDefault,
          allowOverwrite = allowOverwrite,
        )
      when (res) {
        is ProjectOperationResult.Success -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              activeInspectionCandidate = null,
              activeInspectionCompat = null,
              selectedSkillId = res.data.id,
              selectedTab = SkillsUiTab.LIBRARY,
              statusBanner = "Installed skill '${res.data.slug}' (${res.data.versionLabel}).",
              statusIsError = false,
            )
        }
        is ProjectOperationResult.Error -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              statusBanner = res.message,
              statusIsError = true,
            )
        }
      }
      onResult(res)
    }
  }

  fun toggleSkillEnabled(skillId: String, enabled: Boolean) {
    viewModelScope.launch {
      when (val res = lifecycleManager.setSkillEnabled(skillId, enabled)) {
        is ProjectOperationResult.Success ->
          setStatus(
            if (enabled) "Enabled skill '${res.data.slug}'." else "Disabled skill '${res.data.slug}'."
          )
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun toggleGlobalAssignment(skillId: String, assign: Boolean) {
    viewModelScope.launch {
      if (assign) {
        lifecycleManager.assignSkill(skillId, SkillAssignmentScope.GLOBAL, "global")
        setStatus("Assigned skill globally to workspace and teams.")
      } else {
        lifecycleManager.unassignSkill(skillId, SkillAssignmentScope.GLOBAL, "global")
        setStatus("Removed global default assignment.")
      }
    }
  }

  fun toggleScopedAssignment(skillId: String, scope: SkillAssignmentScope, targetId: String, assign: Boolean) {
    viewModelScope.launch {
      val res =
        if (assign) lifecycleManager.assignSkill(skillId, scope, targetId)
        else lifecycleManager.unassignSkill(skillId, scope, targetId)
      if (res is ProjectOperationResult.Error) {
        setStatus(res.message, isError = true)
      } else {
        setStatus(if (assign) "Assigned skill (${scope.label})." else "Removed ${scope.label} assignment.")
      }
    }
  }

  fun checkSkillUpdate(skillId: String) {
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null)
      when (val res = lifecycleManager.checkRemoteGitUpdate(skillId)) {
        is ProjectOperationResult.Success -> {
          val pair = res.data
          if (pair == null) {
            controlState.value =
              controlState.value.copy(
                isBusy = false,
                statusBanner = "Skill is already up to date with its source repository.",
                statusIsError = false,
              )
          } else {
            controlState.value =
              controlState.value.copy(
                isBusy = false,
                pendingUpdateSkillId = skillId,
                pendingUpdateCandidate = pair.first,
                pendingUpdateDiff = pair.second,
              )
          }
        }
        is ProjectOperationResult.Error -> {
          controlState.value =
            controlState.value.copy(isBusy = false, statusBanner = res.message, statusIsError = true)
        }
      }
    }
  }

  fun applyPendingUpdate() {
    val skillId = controlState.value.pendingUpdateSkillId ?: return
    val cand = controlState.value.pendingUpdateCandidate ?: return
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true)
      when (val res = lifecycleManager.applyPendingOrCandidateUpdate(skillId, cand)) {
        is ProjectOperationResult.Success ->
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              pendingUpdateSkillId = null,
              pendingUpdateCandidate = null,
              pendingUpdateDiff = null,
              statusBanner = "Updated '${res.data.slug}' to ${res.data.versionLabel}.",
              statusIsError = false,
            )
        is ProjectOperationResult.Error ->
          controlState.value =
            controlState.value.copy(isBusy = false, statusBanner = res.message, statusIsError = true)
      }
    }
  }

  fun dismissUpdateModal() {
    controlState.value =
      controlState.value.copy(
        pendingUpdateSkillId = null,
        pendingUpdateCandidate = null,
        pendingUpdateDiff = null,
      )
  }

  fun openVersionHistory(skillId: String) {
    viewModelScope.launch {
      val versions = lifecycleManager.repository.getVersionsForSkill(skillId)
      controlState.value =
        controlState.value.copy(versionHistorySkillId = skillId, versionHistory = versions)
    }
  }

  fun dismissVersionHistory() {
    controlState.value = controlState.value.copy(versionHistorySkillId = null, versionHistory = emptyList())
  }

  fun rollbackSkillToVersion(skillId: String, versionId: String) {
    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true)
      when (val res = lifecycleManager.rollbackToVersion(skillId, versionId)) {
        is ProjectOperationResult.Success ->
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              versionHistorySkillId = null,
              versionHistory = emptyList(),
              statusBanner = "Rolled back '${res.data.slug}' to ${res.data.versionLabel}.",
              statusIsError = false,
            )
        is ProjectOperationResult.Error ->
          controlState.value =
            controlState.value.copy(isBusy = false, statusBanner = res.message, statusIsError = true)
      }
    }
  }

  fun openForkModal(skillId: String?) {
    controlState.value = controlState.value.copy(forkModalSkillId = skillId)
  }

  fun confirmForkSkill(skillId: String, newSlug: String) {
    viewModelScope.launch {
      when (val res = lifecycleManager.duplicateOrForkSkill(skillId, newSlug)) {
        is ProjectOperationResult.Success ->
          controlState.value =
            controlState.value.copy(
              forkModalSkillId = null,
              selectedSkillId = res.data.id,
              statusBanner = "Created personal fork '${res.data.slug}'.",
              statusIsError = false,
            )
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun uninstallSkill(skillId: String) {
    viewModelScope.launch {
      when (val res = lifecycleManager.uninstallSkill(skillId)) {
        is ProjectOperationResult.Success ->
          controlState.value =
            controlState.value.copy(
              selectedSkillId = if (controlState.value.selectedSkillId == skillId) null else controlState.value.selectedSkillId,
              statusBanner = "Uninstalled skill.",
              statusIsError = false,
            )
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun exportSkillToZip(skillId: String, outputStream: OutputStream) {
    viewModelScope.launch {
      when (val res = lifecycleManager.exportSkillToZip(skillId, outputStream)) {
        is ProjectOperationResult.Success ->
          setStatus("Exported portable Agent Skill ZIP (${res.data} file(s)).")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun exportSkillToDirectory(skillId: String, destinationParentDir: File) {
    viewModelScope.launch {
      when (val res = lifecycleManager.exportSkillToDirectory(skillId, destinationParentDir)) {
        is ProjectOperationResult.Success ->
          setStatus("Exported skill directory to ${res.data.absolutePath}")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun openCompatibilityModal(skillId: String) {
    val state = uiState.value
    val skill = state.installedSkills.firstOrNull { it.id == skillId } ?: return
    val firstModel = state.availableModels.firstOrNull()
    val report =
      if (firstModel != null) {
        SkillDependencyAnalyzer.evaluateCompatibility(
          skill = skill,
          providerName = firstModel.providerName,
          adapterType = firstModel.adapterType,
          modelId = firstModel.modelId,
          modelCapabilities = firstModel.capabilities,
          registeredTools = state.registeredTools,
          connectedMcpIntegrations = state.connectedMcpIntegrations,
        )
      } else {
        null
      }
    controlState.value =
      controlState.value.copy(
        compatibilityModalSkillId = skillId,
        compatibilityReport = report,
      )
  }

  fun previewCompatibilityForModel(skillId: String, model: SkillModelPreviewChoice) {
    val state = uiState.value
    val skill = state.installedSkills.firstOrNull { it.id == skillId } ?: return
    val report =
      SkillDependencyAnalyzer.evaluateCompatibility(
        skill = skill,
        providerName = model.providerName,
        adapterType = model.adapterType,
        modelId = model.modelId,
        modelCapabilities = model.capabilities,
        registeredTools = state.registeredTools,
        connectedMcpIntegrations = state.connectedMcpIntegrations,
      )
    controlState.value = controlState.value.copy(compatibilityReport = report)
  }

  fun dismissCompatibilityModal() {
    controlState.value =
      controlState.value.copy(compatibilityModalSkillId = null, compatibilityReport = null)
  }

  fun startNewStudioSkill() {
    val draft =
      validateDraft(
        SkillStudioDraft(
          slug = "my-custom-skill",
          description = "Specialized workflow guidance for project tasks.",
          license = "Apache-2.0",
          version = "1.0.0",
          instructionsMarkdown = "# Overview\nDescribe exact standards, checklists, and tool expectations.\n",
        )
      )
    controlState.value =
      controlState.value.copy(studioDraft = draft, selectedTab = SkillsUiTab.STUDIO)
  }

  fun editSkillInStudio(skill: InstalledSkill) {
    val fileMap = lifecycleManager.readSkillFilesMap(skill.id)
    val supporting =
      fileMap.entries
        .filter { it.key != "SKILL.md" }
        .associate { (k, v) -> k to v.toString(Charsets.UTF_8) }
    val draft =
      validateDraft(
        SkillStudioDraft(
          editingSkillId = skill.id,
          slug = skill.slug,
          description = skill.description,
          license = skill.license.orEmpty(),
          author = skill.author.orEmpty(),
          version = skill.versionLabel,
          compatibility = skill.frontmatter.compatibility.orEmpty(),
          categoriesText = skill.categories.joinToString(", "),
          allowedToolsText = skill.frontmatter.allowedTools.joinToString(" "),
          mcpServersText = skill.frontmatter.metadata["mcp"].orEmpty(),
          instructionsMarkdown = skill.instructionsMarkdown,
          supportingFiles = supporting,
          isGlobalDefault = skill.isGlobalDefault,
          rawMode = false,
          rawSkillMdText = skill.rawSkillMd,
        )
      )
    controlState.value =
      controlState.value.copy(studioDraft = draft, selectedTab = SkillsUiTab.STUDIO)
  }

  fun updateStudioDraft(transform: (SkillStudioDraft) -> SkillStudioDraft) {
    val updated = validateDraft(transform(controlState.value.studioDraft))
    controlState.value = controlState.value.copy(studioDraft = updated)
  }

  fun toggleStudioRawMode(rawMode: Boolean) {
    val cur = controlState.value.studioDraft
    if (rawMode == cur.rawMode) return
    val next =
      if (rawMode) {
        val rendered = renderDraftSkillMd(cur)
        cur.copy(rawMode = true, rawSkillMdText = rendered)
      } else {
        val parsed = AgentSkillStandardParser.parseSkillMdText(cur.rawSkillMdText, cur.slug, false)
        cur.copy(
          rawMode = false,
          slug = parsed.frontmatter.name.ifBlank { cur.slug },
          description = parsed.frontmatter.description.ifBlank { cur.description },
          license = parsed.frontmatter.license.orEmpty(),
          author = parsed.frontmatter.author.orEmpty(),
          version = parsed.frontmatter.version ?: cur.version,
          compatibility = parsed.frontmatter.compatibility.orEmpty(),
          categoriesText = parsed.frontmatter.categories.joinToString(", "),
          allowedToolsText = parsed.frontmatter.allowedTools.joinToString(" "),
          mcpServersText = parsed.frontmatter.metadata["mcp"].orEmpty(),
          instructionsMarkdown = parsed.instructionsMarkdown,
        )
      }
    controlState.value = controlState.value.copy(studioDraft = validateDraft(next))
  }

  fun saveStudioSkill(onSaved: (ProjectOperationResult<InstalledSkill>) -> Unit = {}) {
    val draft = controlState.value.studioDraft
    val parsedFromRaw =
      if (draft.rawMode) {
        AgentSkillStandardParser.parseSkillMdText(draft.rawSkillMdText, draft.slug, false)
      } else {
        null
      }
    val slugToSave =
      parsedFromRaw?.frontmatter?.name?.ifBlank { draft.slug } ?: draft.slug
    val frontmatter =
      parsedFromRaw?.frontmatter ?: buildFrontmatterFromDraft(draft)
    val instructions =
      parsedFromRaw?.instructionsMarkdown ?: draft.instructionsMarkdown

    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true)
      val res =
        lifecycleManager.createOrUpdateStudioSkill(
          existingSkillId = draft.editingSkillId,
          slugInput = slugToSave,
          frontmatter = frontmatter,
          instructionsMarkdown = instructions,
          supportingTextFiles = draft.supportingFiles,
          isGlobalDefault = draft.isGlobalDefault,
        )
      when (res) {
        is ProjectOperationResult.Success -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              selectedSkillId = res.data.id,
              selectedTab = SkillsUiTab.LIBRARY,
              studioDraft = draft.copy(editingSkillId = res.data.id, slug = res.data.slug),
              statusBanner = "Saved skill '${res.data.slug}' (${res.data.versionLabel}) to Oasis library.",
              statusIsError = false,
            )
        }
        is ProjectOperationResult.Error -> {
          controlState.value =
            controlState.value.copy(isBusy = false, statusBanner = res.message, statusIsError = true)
        }
      }
      onSaved(res)
    }
  }

  fun clearExecutionHistory() {
    viewModelScope.launch {
      lifecycleManager.repository.clearExecutionHistory()
      setStatus("Cleared skill execution telemetry log.")
    }
  }

  fun readSkillRelativeText(skillId: String, relativePath: String): String? =
    (lifecycleManager.storage.readSkillRelativeText(skillId, relativePath) as? ProjectOperationResult.Success)?.data

  private fun handleDiscoveredCandidatesResult(
    res: ProjectOperationResult<List<InspectedSkillCandidatePackage>>,
    sourceLabel: String,
  ) {
    when (res) {
      is ProjectOperationResult.Success -> {
        val list = res.data
        if (list.size == 1) {
          val only = list.first()
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              discoveredCandidates = list,
              activeInspectionCandidate = only,
              activeInspectionCompat = evaluateCompatForCandidate(only),
              statusBanner = "Inspected '${only.candidate.parsedPackage.frontmatter.name}' from $sourceLabel.",
              statusIsError = false,
            )
        } else {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              discoveredCandidates = list,
              activeInspectionCandidate = null,
              statusBanner = "Discovered ${list.size} skill(s) in $sourceLabel. Select one to inspect & install.",
              statusIsError = false,
            )
        }
      }
      is ProjectOperationResult.Error -> {
        controlState.value =
          controlState.value.copy(
            isBusy = false,
            discoveredCandidates = emptyList(),
            activeInspectionCandidate = null,
            statusBanner = res.message,
            statusIsError = true,
          )
      }
    }
  }

  private fun evaluateCompatForCandidate(candidatePkg: InspectedSkillCandidatePackage): SkillCompatibilityReport? {
    val state = uiState.value
    val model = state.availableModels.firstOrNull() ?: return null
    val parsed = candidatePkg.candidate.parsedPackage
    val syntheticSkill =
      InstalledSkill(
        id = "preview",
        slug = parsed.frontmatter.name,
        frontmatter = parsed.frontmatter,
        instructionsMarkdown = parsed.instructionsMarkdown,
        rawSkillMd = parsed.rawSkillMd,
        resources = parsed.resources,
        categories = parsed.frontmatter.categories,
        dependencies = candidatePkg.candidate.dependencies,
        securityInspection = candidatePkg.candidate.securityInspection,
        sourceInfo = candidatePkg.candidate.sourceInfo,
        activeVersionId = "preview",
        versionLabel = parsed.frontmatter.version ?: "1.0.0",
        contentHash = "",
        storagePath = "",
        installedAtEpochMs = 0L,
        updatedAtEpochMs = 0L,
      )
    return SkillDependencyAnalyzer.evaluateCompatibility(
      skill = syntheticSkill,
      providerName = model.providerName,
      adapterType = model.adapterType,
      modelId = model.modelId,
      modelCapabilities = model.capabilities,
      registeredTools = state.registeredTools,
      connectedMcpIntegrations = state.connectedMcpIntegrations,
    )
  }

  private fun buildFrontmatterFromDraft(draft: SkillStudioDraft): SkillFrontmatter {
    val meta = linkedMapOf<String, String>()
    if (draft.author.isNotBlank()) meta["author"] = draft.author.trim()
    if (draft.version.isNotBlank()) meta["version"] = draft.version.trim()
    if (draft.categoriesText.isNotBlank()) meta["categories"] = draft.categoriesText.trim()
    if (draft.mcpServersText.isNotBlank()) meta["mcp"] = draft.mcpServersText.trim()
    val allowed =
      draft.allowedToolsText
        .split(Regex("[\\s,]+"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    return SkillFrontmatter(
      name = draft.slug.trim(),
      description = draft.description.trim(),
      license = draft.license.trim().takeIf { it.isNotEmpty() },
      compatibility = draft.compatibility.trim().takeIf { it.isNotEmpty() },
      metadata = meta,
      allowedTools = allowed,
    )
  }

  private fun renderDraftSkillMd(draft: SkillStudioDraft): String =
    AgentSkillStandardParser.renderSkillMd(buildFrontmatterFromDraft(draft), draft.instructionsMarkdown)

  private fun validateDraft(draft: SkillStudioDraft): SkillStudioDraft {
    val raw = if (draft.rawMode) draft.rawSkillMdText else renderDraftSkillMd(draft)
    val parsed = AgentSkillStandardParser.parseSkillMdText(raw, draft.slug.trim(), false)
    return draft.copy(
      validationErrors = parsed.validationErrors,
      validationWarnings = parsed.validationWarnings,
    )
  }

  private fun setStatus(message: String, isError: Boolean = false) {
    controlState.value = controlState.value.copy(statusBanner = message, statusIsError = isError)
  }

  private fun extractModels(providers: List<AIProvider>): List<SkillModelPreviewChoice> =
    providers
      .filter { it.enabled }
      .flatMap { p ->
        val configs = p.configs.filter { it.enabled }.associateBy { it.id }
        p.models
          .filter { it.enabled && configs[it.configId] != null }
          .map { m ->
            val cfg = configs.getValue(m.configId)
            SkillModelPreviewChoice(
              providerId = p.id,
              providerName = p.name,
              adapterType = cfg.adapterType,
              modelId = m.modelId,
              displayName = m.displayName,
              capabilities = m.capabilities.toSet(),
              contextWindowTokens = m.contextWindowTokens,
            )
          }
      }

  private data class CoreDataBundle(
    val skills: List<InstalledSkill>,
    val assignments: List<SkillAssignment>,
    val history: List<SkillExecutionHistoryEntry>,
    val projects: List<Project>,
    val teams: List<TeamDefinition>,
    val models: List<SkillModelPreviewChoice>,
    val connectedMcp: Set<String>,
  )
}

class SkillsViewModelFactory(
  private val lifecycleManager: SkillLifecycleManager,
  private val projectRepository: ProjectRepository,
  private val providerService: ProviderService,
  private val toolGateway: ToolExecutionGateway? = null,
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(SkillsViewModel::class.java)) {
      return SkillsViewModel(
        lifecycleManager = lifecycleManager,
        projectRepository = projectRepository,
        providerService = providerService,
        toolGateway = toolGateway,
        mcpMothershipManager = mcpMothershipManager,
        mcpPresetManager = mcpPresetManager,
      ) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
