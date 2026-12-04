package com.example.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.providers.ProviderService
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.ProjectRepository
import com.example.data.storage.SkillRepository
import com.example.data.teams.TeamOrchestrationEngine
import com.example.domain.model.AIProvider
import com.example.domain.model.AppSettings
import com.example.domain.model.InstalledSkill
import com.example.domain.model.MasterLoopBudgetConfig
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.McpPresetId
import com.example.domain.model.Project
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionMode
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.UserFeatureSeed
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TeamUiTab(
  val label: String,
  val testTag: String,
) {
  BUILDER("Team Builder", "teams_tab_builder"),
  MONITOR("Run & Board", "teams_tab_monitor"),
  LOOP_DASHBOARD("Master Loop", "teams_tab_master_loop"),
  CONFLICTS("Files & Conflicts", "teams_tab_conflicts"),
  USAGE_REPORT("Usage & Report", "teams_tab_report"),
}

data class TeamModelChoice(
  val providerId: String,
  val providerName: String,
  val configId: String,
  val configLabel: String,
  val adapterType: ProviderAdapterType,
  val modelId: String,
  val modelDisplayName: String,
  val isConnected: Boolean,
  val contextWindowTokens: Int? = null,
) {
  val key: String get() = "$configId::$modelId"
  val label: String get() = "$providerName · $modelDisplayName ($configLabel)"
}

data class TeamMcpChoice(
  val integrationId: String,
  val displayName: String,
  val isMother: Boolean,
  val isConnected: Boolean,
)

data class CreateTeamsUiState(
  val teams: List<TeamDefinition> = emptyList(),
  val selectedTeamId: String? = null,
  val projects: List<Project> = emptyList(),
  val selectedProjectId: String? = null,
  val availableModels: List<TeamModelChoice> = emptyList(),
  val availableMcpIntegrations: List<TeamMcpChoice> = emptyList(),
  val sessionsForProject: List<TeamSession> = emptyList(),
  val activeSession: TeamSession? = null,
  val selectedTab: TeamUiTab = TeamUiTab.BUILDER,
  val promptInput: String = "",
  val isBusy: Boolean = false,
  val statusBanner: String? = null,
  val statusIsError: Boolean = false,
  val installedSkills: List<InstalledSkill> = emptyList(),
  val skillAssignments: List<SkillAssignment> = emptyList(),
  val masterLoopEnabledGlobal: Boolean = true,
  val masterLoopConfigDraft: MasterLoopConfig = MasterLoopConfig(),
) {
  val selectedTeam: TeamDefinition?
    get() =
      selectedTeamId?.let { id -> teams.firstOrNull { it.id == id } }
        ?: teams.firstOrNull { it.id == TeamDefinition.DEFAULT_TEAM_ID }
        ?: teams.firstOrNull()

  val selectedProject: Project?
    get() =
      selectedProjectId?.let { id -> projects.firstOrNull { it.id == id } }
        ?: projects.firstOrNull { !it.archived }
        ?: projects.firstOrNull()

  val pendingConflictCount: Int
    get() = activeSession?.pendingConflictCount ?: 0

  val isMasterLoopActiveForSelectedTeam: Boolean
    get() =
      when (selectedTeam?.executionMode ?: TeamExecutionMode.FOLLOW_GLOBAL) {
        TeamExecutionMode.STANDARD_ONE_SHOT -> false
        TeamExecutionMode.MASTER_LOOPING -> true
        TeamExecutionMode.FOLLOW_GLOBAL -> masterLoopEnabledGlobal
      }
}

private data class TeamUiControlState(
  val selectedTeamId: String? = null,
  val selectedProjectId: String? = null,
  val selectedSessionId: String? = null,
  val selectedTab: TeamUiTab = TeamUiTab.BUILDER,
  val promptInput: String = "",
  val isBusy: Boolean = false,
  val statusBanner: String? = null,
  val statusIsError: Boolean = false,
  val masterLoopConfigDraft: MasterLoopConfig = MasterLoopConfig(),
)

private data class TeamDataSnapshot(
  val teams: List<TeamDefinition>,
  val projects: List<Project>,
  val providers: List<AIProvider>,
  val persistedSessions: List<TeamSession>,
  val liveSessions: Map<String, TeamSession>,
  val mcpChoices: List<TeamMcpChoice>,
)

class TeamViewModel(
  val teamEngine: TeamOrchestrationEngine,
  private val projectRepository: ProjectRepository,
  private val providerService: ProviderService,
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
  private val skillRepository: SkillRepository? = null,
  private val preferencesStorage: PreferencesStorage? = null,
) : ViewModel() {

  private val controlState = MutableStateFlow(TeamUiControlState())
  private val optimisticTeams = MutableStateFlow<Map<String, TeamDefinition>>(emptyMap())
  private val installedSkillsFlow = skillRepository?.observeInstalledSkills() ?: flowOf(emptyList())
  private val skillAssignmentsFlow = skillRepository?.observeAllAssignments() ?: flowOf(emptyList())
  private val settingsFlow = preferencesStorage?.settings ?: flowOf(AppSettings(masterLoopingEnabled = false))

  private val mcpChoicesFlow =
    combine(
      mcpMothershipManager?.servers ?: flowOf(emptyList()),
      mcpPresetManager?.presetConnections ?: flowOf(emptyList()),
    ) { servers, presets ->
      buildList {
        presets.forEach { preset ->
          add(
            TeamMcpChoice(
              integrationId = preset.presetId.integrationId,
              displayName = preset.presetId.displayName,
              isMother = preset.presetId == McpPresetId.MOTHER,
              isConnected = preset.connectionStatus.isOperational,
            ),
          )
        }
        servers.forEach { srv ->
          add(
            TeamMcpChoice(
              integrationId = srv.id,
              displayName = srv.name,
              isMother = false,
              isConnected = srv.enabled,
            ),
          )
        }
      }
    }

  private val baseDataFlow =
    combine(
      projectRepository.observeTeamDefinitions(),
      projectRepository.projects,
      providerService.providers,
      projectRepository.observeAllTeamSessions(),
      teamEngine.liveSessions,
      mcpChoicesFlow,
    ) { values ->
      @Suppress("UNCHECKED_CAST")
      TeamDataSnapshot(
        teams = values[0] as List<TeamDefinition>,
        projects = values[1] as List<Project>,
        providers = values[2] as List<AIProvider>,
        persistedSessions = values[3] as List<TeamSession>,
        liveSessions = values[4] as Map<String, TeamSession>,
        mcpChoices = values[5] as List<TeamMcpChoice>,
      )
    }

  private val dataFlow =
    combine(baseDataFlow, optimisticTeams) { base, optimistic ->
      if (optimistic.isEmpty()) base
      else {
        val mergedById = linkedMapOf<String, TeamDefinition>()
        base.teams.forEach { mergedById[it.id] = it }
        optimistic.forEach { (id, team) ->
          val existing = mergedById[id]
          if (existing == null || team.updatedAtEpochMs >= existing.updatedAtEpochMs) {
            mergedById[id] = team
          }
        }
        base.copy(teams = mergedById.values.toList())
      }
    }

  private val skillsBundleFlow =
    combine(installedSkillsFlow, skillAssignmentsFlow, settingsFlow) { skills, assignments, settings ->
      Triple(skills, assignments, settings)
    }

  val uiState: StateFlow<CreateTeamsUiState> =
    combine(dataFlow, controlState, skillsBundleFlow) { data, ctrl, extra ->
      val activeProjects = data.projects.filter { !it.archived }.ifEmpty { data.projects }
      val resolvedProjectId =
        ctrl.selectedProjectId?.takeIf { id -> data.projects.any { it.id == id } }
          ?: activeProjects.firstOrNull()?.id

      val resolvedTeamId =
        ctrl.selectedTeamId?.takeIf { id -> data.teams.any { it.id == id } }
          ?: data.teams.firstOrNull { it.id == TeamDefinition.DEFAULT_TEAM_ID }?.id
          ?: data.teams.firstOrNull()?.id

      val mergedById = linkedMapOf<String, TeamSession>()
      data.persistedSessions.forEach { mergedById[it.id] = it }
      data.liveSessions.forEach { (id, live) ->
        val existing = mergedById[id]
        if (existing == null || live.updatedAtEpochMs >= existing.updatedAtEpochMs) {
          mergedById[id] = live
        }
      }

      val sessionsForProject =
        mergedById.values
          .filter { resolvedProjectId == null || it.projectId == resolvedProjectId }
          .sortedByDescending { it.updatedAtEpochMs }

      val activeSession =
        ctrl.selectedSessionId?.let { id -> sessionsForProject.firstOrNull { it.id == id } }
          ?: sessionsForProject.firstOrNull()

      val availableModels = extractModelChoices(data.providers)

      CreateTeamsUiState(
        teams = data.teams,
        selectedTeamId = resolvedTeamId,
        projects = data.projects,
        selectedProjectId = resolvedProjectId,
        availableModels = availableModels,
        availableMcpIntegrations = data.mcpChoices,
        sessionsForProject = sessionsForProject,
        activeSession = activeSession,
        selectedTab = ctrl.selectedTab,
        promptInput = ctrl.promptInput,
        isBusy = ctrl.isBusy,
        statusBanner = ctrl.statusBanner,
        statusIsError = ctrl.statusIsError,
        installedSkills = extra.first,
        skillAssignments = extra.second,
        masterLoopEnabledGlobal = extra.third.masterLoopingEnabled,
        masterLoopConfigDraft = ctrl.masterLoopConfigDraft,
      )
    }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CreateTeamsUiState(),
      )

  init {
    viewModelScope.launch {
      teamEngine.ensureDefaultTeam()
      teamEngine.reconcileInterruptedSessionsOnStartup()
    }
    viewModelScope.launch {
      while (isActive) {
        delay(10_000L)
        val waiting =
          uiState.value.sessionsForProject.any {
            it.status == TeamSessionStatus.PAUSED_QUOTA_WAIT &&
              it.masterLoopState.quotaState.awaitingAutoResume
          }
        if (waiting) {
          teamEngine.attemptAutoResumeQuotaWaitSessions()
        }
      }
    }
  }

  fun bindProject(projectId: String?) {
    if (projectId.isNullOrBlank()) return
    controlState.value =
      controlState.value.copy(
        selectedProjectId = projectId,
        selectedSessionId = null,
      )
    viewModelScope.launch {
      teamEngine.reconcileInterruptedSessionsOnStartup(projectId)
    }
  }

  fun selectTeam(teamId: String) {
    controlState.value = controlState.value.copy(selectedTeamId = teamId)
  }

  fun selectProject(projectId: String) {
    controlState.value =
      controlState.value.copy(
        selectedProjectId = projectId,
        selectedSessionId = null,
      )
  }

  fun selectSession(sessionId: String?) {
    controlState.value = controlState.value.copy(selectedSessionId = sessionId)
  }

  fun selectTab(tab: TeamUiTab) {
    controlState.value = controlState.value.copy(selectedTab = tab)
  }

  fun onPromptChange(text: String) {
    controlState.value = controlState.value.copy(promptInput = text)
  }

  fun dismissStatusBanner() {
    controlState.value = controlState.value.copy(statusBanner = null, statusIsError = false)
  }

  fun updateMasterLoopConfigDraft(transform: (MasterLoopConfig) -> MasterLoopConfig) {
    controlState.value =
      controlState.value.copy(
        masterLoopConfigDraft = transform(controlState.value.masterLoopConfigDraft),
      )
  }

  fun addUserDefinedFeatureSeed(
    title: String,
    description: String = "",
    priority: TeamTaskPriority = TeamTaskPriority.HIGH,
  ) {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return
    val seed =
      UserFeatureSeed(
        id = "uf_${UUID.randomUUID().toString().replace("-", "").take(6)}",
        title = cleanTitle,
        description = description.trim(),
        priority = priority,
      )
    updateMasterLoopConfigDraft { cfg ->
      cfg.copy(userDefinedFeatures = cfg.userDefinedFeatures + seed)
    }
  }

  fun removeUserDefinedFeatureSeed(seedId: String) {
    updateMasterLoopConfigDraft { cfg ->
      cfg.copy(userDefinedFeatures = cfg.userDefinedFeatures.filterNot { it.id == seedId })
    }
  }

  fun updateTeamExecutionMode(mode: TeamExecutionMode) {
    val team = uiState.value.selectedTeam ?: return
    saveTeam(
      team.copy(executionMode = mode, updatedAtEpochMs = System.currentTimeMillis()),
      "Updated team orchestration mode to ${mode.label}.",
    )
  }

  fun createNewTeamFromDefault(
    name: String = "New Dev Team",
    projectScopeId: String? = null,
  ) {
    val models = uiState.value.availableModels
    val first = models.firstOrNull()
    val now = System.currentTimeMillis()
    val newId = "team_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    val created =
      TeamDefinition.createDefaultTeam(
        id = newId,
        name = name.trim().ifBlank { "New Dev Team" },
        projectScopeId = projectScopeId,
        implementerProviderId = first?.providerId.orEmpty(),
        implementerProviderName = first?.providerName ?: "Unassigned Provider",
        implementerConfigId = first?.configId.orEmpty(),
        implementerConfigLabel = first?.configLabel ?: "Select config",
        implementerModelId = first?.modelId.orEmpty(),
        implementerModelDisplayName = first?.modelDisplayName ?: "Select model",
        nowMs = now,
      )
    viewModelScope.launch {
      projectRepository.saveTeamDefinition(created)
      controlState.value =
        controlState.value.copy(
          selectedTeamId = created.id,
          statusBanner = "Created \"${created.name}\" with default Implementer + Debugger.",
          statusIsError = false,
        )
    }
  }

  fun duplicateSelectedTeam(newName: String? = null) {
    val source = uiState.value.selectedTeam ?: return
    val now = System.currentTimeMillis()
    val dupId = "team_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    val duplicated =
      source.copy(
        id = dupId,
        name = newName?.trim()?.takeIf { it.isNotBlank() } ?: "${source.name} Copy",
        isDefaultTemplate = false,
        members =
          source.members.mapIndexed { idx, m ->
            m.copy(
              memberId = "${dupId}_mbr_${idx}_${UUID.randomUUID().toString().take(4)}",
              orderIndex = idx,
            )
          },
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    viewModelScope.launch {
      projectRepository.saveTeamDefinition(duplicated)
      controlState.value =
        controlState.value.copy(
          selectedTeamId = duplicated.id,
          statusBanner = "Duplicated team as \"${duplicated.name}\".",
          statusIsError = false,
        )
    }
  }

  fun deleteTeam(teamId: String) {
    viewModelScope.launch {
      projectRepository.deleteTeamDefinitionById(teamId)
      if (teamId == TeamDefinition.DEFAULT_TEAM_ID) {
        teamEngine.ensureDefaultTeam()
      }
      controlState.value =
        controlState.value.copy(
          selectedTeamId = null,
          statusBanner = "Removed team template.",
          statusIsError = false,
        )
    }
  }

  fun updateTeamMeta(
    name: String,
    description: String,
    projectScopeId: String? = uiState.value.selectedTeam?.projectScopeId,
  ) {
    val team = uiState.value.selectedTeam ?: return
    val cleanName = name.trim()
    if (cleanName.isEmpty()) {
      setStatus("Team name cannot be blank.", isError = true)
      return
    }
    val updated =
      team.copy(
        name = cleanName,
        description = description.trim(),
        projectScopeId = projectScopeId,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    saveTeam(updated, "Saved team details for \"$cleanName\".")
  }

  fun updateExecutionPolicy(policy: TeamExecutionPolicy) {
    val team = uiState.value.selectedTeam ?: return
    val sanitized =
      policy.copy(
        concurrencyLimit = policy.concurrencyLimit.coerceIn(1, 8),
        maxTotalRequests = policy.maxTotalRequests.coerceIn(1, 500),
        maxTaskDurationSec = policy.maxTaskDurationSec.coerceIn(15, 3600),
        maxRetries = policy.maxRetries.coerceIn(0, 5),
        maxOrchestrationCycles = policy.maxOrchestrationCycles.coerceIn(1, 10),
      )
    saveTeam(team.copy(executionPolicy = sanitized, updatedAtEpochMs = System.currentTimeMillis()), "Updated team execution & budget policy.")
  }

  fun addMember(
    customName: String,
    modelChoice: TeamModelChoice?,
    roles: Set<TeamRole>,
    customInstructions: String = "",
    canEditFiles: Boolean = roles.any { it.defaultCanEditFiles },
    canUseMcp: Boolean = false,
    canUseMother: Boolean = false,
    allowedMcpIntegrationIds: Set<String> = emptySet(),
    maxMemberRequests: Int? = null,
    maxMemberSpendUsd: Double? = null,
  ) {
    val team = uiState.value.selectedTeam ?: return
    val effectiveRoles = roles.ifEmpty { setOf(TeamRole.IMPLEMENTER) }
    val uniqueMemberId = "mbr_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    val fallbackLabel =
      customName.trim().ifBlank {
        "${effectiveRoles.first().shortLabel} #${team.members.size + 1}"
      }
    val newMember =
      TeamMemberConfig(
        memberId = uniqueMemberId,
        customName = fallbackLabel,
        providerId = modelChoice?.providerId.orEmpty(),
        providerName = modelChoice?.providerName ?: "Unassigned Provider",
        configId = modelChoice?.configId.orEmpty(),
        configLabel = modelChoice?.configLabel ?: "Select config",
        modelId = modelChoice?.modelId.orEmpty(),
        modelDisplayName = modelChoice?.modelDisplayName ?: "Select model",
        roles = effectiveRoles,
        customInstructions = customInstructions.trim(),
        canEditFiles = canEditFiles,
        canUseMcp = canUseMcp,
        canUseMother = canUseMother,
        allowedMcpIntegrationIds = allowedMcpIntegrationIds,
        maxMemberRequests = maxMemberRequests,
        maxMemberSpendUsd = maxMemberSpendUsd,
        orderIndex = team.members.size,
        enabled = true,
      )
    val updated =
      team.copy(
        members = team.members + newMember,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    saveTeam(updated, "Added member \"${newMember.customName}\" (${newMember.effectiveRolesLabel}).")
  }

  fun updateMember(member: TeamMemberConfig) {
    val team = uiState.value.selectedTeam ?: return
    val updatedMembers =
      team.members.map { existing ->
        if (existing.memberId == member.memberId) member else existing
      }
    saveTeam(
      team.copy(members = updatedMembers, updatedAtEpochMs = System.currentTimeMillis()),
      "Updated member \"${member.customName}\".",
    )
  }

  fun removeMember(memberId: String) {
    val team = uiState.value.selectedTeam ?: return
    if (team.members.size <= 1) {
      setStatus("A team must retain at least one member.", isError = true)
      return
    }
    val removed = team.members.firstOrNull { it.memberId == memberId }
    val nextMembers =
      team.members
        .filterNot { it.memberId == memberId }
        .mapIndexed { idx, m -> m.copy(orderIndex = idx) }
    saveTeam(
      team.copy(members = nextMembers, updatedAtEpochMs = System.currentTimeMillis()),
      "Removed ${removed?.customName ?: "member"} from team.",
    )
  }

  fun moveMember(memberId: String, delta: Int) {
    val team = uiState.value.selectedTeam ?: return
    val sorted = team.members.sortedBy { it.orderIndex }.toMutableList()
    val idx = sorted.indexOfFirst { it.memberId == memberId }
    if (idx < 0) return
    val targetIdx = (idx + delta).coerceIn(0, sorted.lastIndex)
    if (targetIdx == idx) return
    val moved = sorted.removeAt(idx)
    sorted.add(targetIdx, moved)
    val reindexed = sorted.mapIndexed { i, m -> m.copy(orderIndex = i) }
    saveTeam(team.copy(members = reindexed, updatedAtEpochMs = System.currentTimeMillis()))
  }

  fun prepareAndMaybeStartRun(
    unsavedEditorFiles: Map<String, String> = emptyMap(),
    onResult: (ProjectOperationResult<TeamSession>) -> Unit = {},
  ) {
    val snapshot = uiState.value
    val project = snapshot.selectedProject
    val team = snapshot.selectedTeam
    if (project == null) {
      val err = ProjectOperationResult.Error("Select a target project before launching a team.")
      setStatus(err.message, isError = true)
      onResult(err)
      return
    }
    if (team == null) {
      val err = ProjectOperationResult.Error("Create or select a team before launching.")
      setStatus(err.message, isError = true)
      onResult(err)
      return
    }
    val prompt = snapshot.promptInput.trim()
    if (prompt.isEmpty()) {
      val err = ProjectOperationResult.Error("Enter the development goal or task prompt for the team.")
      setStatus(err.message, isError = true)
      onResult(err)
      return
    }

    viewModelScope.launch {
      controlState.value = controlState.value.copy(isBusy = true, statusBanner = null, statusIsError = false)
      val prepared =
        teamEngine.prepareTeamSession(
          projectId = project.id,
          team = team,
          userPrompt = prompt,
          unsavedEditorFiles = unsavedEditorFiles,
          masterLoopConfig = snapshot.masterLoopConfigDraft,
        )
      when (prepared) {
        is ProjectOperationResult.Success -> {
          val session = prepared.data
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              selectedSessionId = session.id,
              selectedTab = TeamUiTab.MONITOR,
            )
          when (session.status) {
            TeamSessionStatus.IDLE -> {
              teamEngine.launchSession(session.id, unsavedEditorFiles)
              setStatus("Team \"${team.name}\" started on ${project.name}.")
            }
            TeamSessionStatus.AWAITING_ROADMAP_REVIEW -> {
              setStatus("Head created Master Roadmap v1. Review and approve before execution begins.")
            }
            else -> {
              setStatus("Review the pre-run cost and role plan before starting \"${team.name}\".")
            }
          }
          onResult(prepared)
        }
        is ProjectOperationResult.Error -> {
          controlState.value =
            controlState.value.copy(
              isBusy = false,
              statusBanner = prepared.message,
              statusIsError = true,
            )
          onResult(prepared)
        }
      }
    }
  }

  fun confirmAndLaunchSession(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ) {
    viewModelScope.launch {
      val current = uiState.value.sessionsForProject.firstOrNull { it.id == sessionId }
      if (current?.isMasterLooping == true && current.status == TeamSessionStatus.AWAITING_ROADMAP_REVIEW) {
        teamEngine.approveRoadmapAndStart(sessionId, unsavedEditorFiles, launchImmediately = true)
        controlState.value =
          controlState.value.copy(
            selectedSessionId = sessionId,
            selectedTab = TeamUiTab.LOOP_DASHBOARD,
            statusBanner = "Approved Master Roadmap. Continuous development loop running…",
            statusIsError = false,
          )
      } else {
        controlState.value =
          controlState.value.copy(
            selectedSessionId = sessionId,
            selectedTab = TeamUiTab.MONITOR,
            statusBanner = "Confirmed budget & permissions. Team session running…",
            statusIsError = false,
          )
        teamEngine.launchSession(sessionId, unsavedEditorFiles)
      }
    }
  }

  fun reviseMasterRoadmap(
    sessionId: String,
    feedback: String = "",
    updatedFeatures: List<RoadmapFeatureItem>? = null,
    updatedBudget: MasterLoopBudgetConfig? = null,
  ) {
    viewModelScope.launch {
      when (val res = teamEngine.reviseMasterRoadmap(sessionId, feedback, updatedFeatures, updatedBudget)) {
        is ProjectOperationResult.Success ->
          setStatus("Updated Master Roadmap to v${res.data.masterLoopState.roadmap?.revision ?: 1}.")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun addMidLoopFeature(
    title: String,
    description: String = "",
    priority: TeamTaskPriority = TeamTaskPriority.HIGH,
  ) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      when (val res = teamEngine.addFeatureToSession(session.id, title, description, priority)) {
        is ProjectOperationResult.Success ->
          setStatus("Added \"$title\" to Master Looping roadmap.")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun deferMidLoopFeature(featureId: String) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      when (val res = teamEngine.deferOrRemoveFeature(session.id, featureId)) {
        is ProjectOperationResult.Success -> setStatus("Deferred feature from active Master Looping cycles.")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun sendHeadInstruction(instruction: String) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      when (val res = teamEngine.sendUserInstructionToHead(session.id, instruction)) {
        is ProjectOperationResult.Success -> setStatus("Sent new overriding direction to Head.")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun approveMilestone(sessionId: String) {
    viewModelScope.launch {
      when (val res = teamEngine.approveMilestoneAndContinue(sessionId, launchImmediately = true)) {
        is ProjectOperationResult.Success -> setStatus("Milestone approved. Continuing Master Looping…")
        is ProjectOperationResult.Error -> setStatus(res.message, isError = true)
      }
    }
  }

  fun toggleSessionAutoResume(sessionId: String, enabled: Boolean) {
    viewModelScope.launch {
      teamEngine.setAutoResumeAfterQuotaReset(sessionId, enabled)
      setStatus(
        if (enabled) "Enabled opt-in auto-resume after verified quota reset."
        else "Disabled auto-resume; manual approval required on reset.",
      )
    }
  }

  fun resumeSession(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ) {
    controlState.value =
      controlState.value.copy(
        selectedSessionId = sessionId,
        selectedTab = TeamUiTab.MONITOR,
        statusBanner = "Resuming team session…",
        statusIsError = false,
      )
    teamEngine.launchSession(sessionId, unsavedEditorFiles)
  }

  fun pauseActiveSession(reason: String = "Paused by user") {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      teamEngine.pauseSession(session.id, reason)
      setStatus("Paused team session.")
    }
  }

  fun stopActiveSession(reason: String = "Stopped by user") {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      teamEngine.stopSession(session.id, reason)
      setStatus("Stopped all team execution and released locks.")
    }
  }

  fun cancelOrRemoveLiveMember(
    memberId: String,
    removeFromRoster: Boolean = false,
  ) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      teamEngine.cancelMember(session.id, memberId, removeFromRoster = removeFromRoster)
      setStatus(if (removeFromRoster) "Removed member from active session." else "Cancelled member in active session.")
    }
  }

  fun reassignLiveTask(taskId: String, newMemberId: String) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      teamEngine.reassignTask(session.id, taskId, newMemberId)
      setStatus("Reassigned task to selected member.")
    }
  }

  fun updateLiveMemberInstructions(memberId: String, newInstructions: String) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      teamEngine.updateMemberInstructions(session.id, memberId, newInstructions)
      setStatus("Updated member instructions for active session.")
    }
  }

  fun resolveConflict(
    conflictId: String,
    resolution: TeamConflictResolution,
  ) {
    val session = uiState.value.activeSession ?: return
    viewModelScope.launch {
      when (val res = teamEngine.resolveConflict(session.id, conflictId, resolution)) {
        is ProjectOperationResult.Success ->
          setStatus("Conflict resolved (${resolution.label}).")
        is ProjectOperationResult.Error ->
          setStatus(res.message, isError = true)
      }
    }
  }

  fun toggleTeamSkillAssignment(skillId: String, teamId: String) {
    toggleScopedSkillAssignment(skillId, SkillAssignmentScope.TEAM, teamId)
  }

  fun toggleMemberSkillAssignment(skillId: String, memberId: String) {
    toggleScopedSkillAssignment(skillId, SkillAssignmentScope.TEAM_MEMBER, memberId)
  }

  private fun toggleScopedSkillAssignment(
    skillId: String,
    scope: SkillAssignmentScope,
    targetId: String,
  ) {
    val repo = skillRepository ?: return
    viewModelScope.launch {
      val existing =
        repo.getAssignmentsForSkill(skillId).firstOrNull {
          it.scope == scope && it.targetId == targetId
        }
      if (existing != null) {
        repo.deleteAssignment(existing.id)
        setStatus("Removed skill assignment (${scope.label}).")
      } else {
        repo.saveAssignment(
          SkillAssignment(
            id = "sasgn_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            skillId = skillId,
            scope = scope,
            targetId = targetId,
            priority = if (scope == SkillAssignmentScope.TEAM_MEMBER) 20 else 10,
            enabled = true,
            autoActivate = true,
            assignedAtEpochMs = System.currentTimeMillis(),
          ),
        )
        setStatus("Assigned skill to ${scope.label}.")
      }
    }
  }

  fun deleteSession(sessionId: String) {
    viewModelScope.launch {
      projectRepository.deleteTeamSessionById(sessionId)
      if (controlState.value.selectedSessionId == sessionId) {
        controlState.value = controlState.value.copy(selectedSessionId = null)
      }
      setStatus("Deleted team run record.")
    }
  }

  private fun saveTeam(team: TeamDefinition, successBanner: String? = null) {
    optimisticTeams.value = optimisticTeams.value + (team.id to team)
    if (successBanner != null) {
      setStatus(successBanner)
    }
    viewModelScope.launch {
      projectRepository.saveTeamDefinition(team)
    }
  }

  fun cancelForTest() {
    viewModelScope.coroutineContext[Job]?.cancelChildren()
  }

  private fun setStatus(message: String, isError: Boolean = false) {
    controlState.value = controlState.value.copy(statusBanner = message, statusIsError = isError)
  }

  private fun extractModelChoices(providers: List<AIProvider>): List<TeamModelChoice> =
    providers
      .filter { it.enabled }
      .flatMap { provider ->
        val configById = provider.configs.filter { it.enabled }.associateBy { it.id }
        provider.models
          .filter { model ->
            model.enabled &&
              configById[model.configId]?.let { cfg ->
                cfg.adapterType != ProviderAdapterType.UNSUPPORTED_CUSTOM
              } == true
          }
          .map { model ->
            val cfg = configById.getValue(model.configId)
            TeamModelChoice(
              providerId = provider.id,
              providerName = provider.name,
              configId = cfg.id,
              configLabel = cfg.label,
              adapterType = cfg.adapterType,
              modelId = model.modelId,
              modelDisplayName = model.displayName,
              isConnected = cfg.connectionStatus == ProviderConnectionStatus.CONNECTED,
              contextWindowTokens = model.contextWindowTokens,
            )
          }
      }
}

class TeamViewModelFactory(
  private val teamEngine: TeamOrchestrationEngine,
  private val projectRepository: ProjectRepository,
  private val providerService: ProviderService,
  private val mcpMothershipManager: McpMothershipManager? = null,
  private val mcpPresetManager: McpPresetManager? = null,
  private val skillRepository: SkillRepository? = null,
  private val preferencesStorage: PreferencesStorage? = null,
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(TeamViewModel::class.java)) {
      return TeamViewModel(
        teamEngine = teamEngine,
        projectRepository = projectRepository,
        providerService = providerService,
        mcpMothershipManager = mcpMothershipManager,
        mcpPresetManager = mcpPresetManager,
        skillRepository = skillRepository,
        preferencesStorage = preferencesStorage,
      ) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
