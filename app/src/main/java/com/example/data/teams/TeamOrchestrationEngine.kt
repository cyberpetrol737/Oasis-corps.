package com.example.data.teams

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.projects.ProjectAiCodingHelper
import com.example.data.projects.ProjectFileService
import com.example.data.providers.ModelRoutingEngine
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderChatResult
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.skills.SkillActivationEngine
import com.example.data.skills.SkillToolRegistrar
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.FittedContextPayload
import com.example.data.workspace.ProjectWorkspaceFileGateway
import com.example.data.workspace.ToolExecutionContext
import com.example.data.workspace.ToolExecutionGateway
import com.example.data.workspace.WorkspaceAiOrchestrator
import com.example.data.workspace.WorkspaceChangeReviewService
import com.example.domain.model.AIProvider
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.MasterLoopBudgetConfig
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.MasterLoopHistoryEvent
import com.example.domain.model.MasterLoopHistoryType
import com.example.domain.model.MasterLoopMilestoneNotice
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.MasterLoopQuotaSnapshot
import com.example.domain.model.MasterLoopSessionState
import com.example.domain.model.ModelCapability
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ResourceLimitKind
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.SkillProgressiveContextPlan
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamCostEstimate
import com.example.domain.model.TeamDecisionRecord
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionMode
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamInternalMessage
import com.example.domain.model.TeamInternalMessageType
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import com.example.domain.model.UserFeatureRequest
import com.example.domain.model.WorkspaceTaskType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Multi-Model AI Team Orchestration Engine for Oasis Corp (Prompt 22 + Prompt 24 Master Looping).
 *
 * Supports both:
 * - Standard One-Shot mode (original prompt distributed across roles once)
 * - Master Looping mode (Head-only initialization & structured planning, user review gate,
 *   tailored per-member prompts, continuous Plan->Delegate->Execute->Review->Verify->Reassess loops,
 *   budget/quota pause + opt-in auto-resume, context checkpointing, and live user steering).
 */
class TeamOrchestrationEngine(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val changeReviewService: WorkspaceChangeReviewService,
  private val providerService: ProviderService,
  private val permissionEngine: PermissionAuthorizationEngine,
  private val toolGateway: ToolExecutionGateway,
  private val motherManager: MotherInteractionManager,
  private val auditLogger: SecurityAuditLogger = permissionEngine.auditLogger,
  private val verificationCoordinator: TeamVerificationCoordinator =
    TeamVerificationCoordinator(projectRepository, fileService),
  private val fileCoordinator: TeamFileCoordinator =
    TeamFileCoordinator(projectRepository, fileService, changeReviewService),
  private val budgetCoordinator: TeamContextAndBudgetCoordinator =
    TeamContextAndBudgetCoordinator(projectRepository),
  private val collectExtraSecrets: suspend () -> List<String> = { emptyList() },
  private val skillActivationEngine: SkillActivationEngine? = null,
  private val preferencesStorage: PreferencesStorage? = null,
) {
  private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val stateMutex = Mutex()
  private val activeSessionJobs = ConcurrentHashMap<String, Job>()
  private val activeMemberJobs = ConcurrentHashMap<String, MutableMap<String, Job>>()
  private val skippedRolesBySession = ConcurrentHashMap<String, Map<TeamRole, String>>()
  private val unsavedBuffersByProject = ConcurrentHashMap<String, Map<String, String>>()

  private val masterPlanningService = MasterLoopPlanningService(providerService)
  private val resourceCoordinator = MasterLoopResourceAndRecoveryCoordinator(projectRepository)
  private val masterSupervisor =
    MasterLoopCycleSupervisor(providerService, masterPlanningService, verificationCoordinator)

  private val _liveSessions = MutableStateFlow<Map<String, TeamSession>>(emptyMap())
  val liveSessions: StateFlow<Map<String, TeamSession>> = _liveSessions.asStateFlow()

  suspend fun shutdownAndAwait() {
    activeSessionJobs.values.toList().forEach { it.cancel() }
    activeSessionJobs.clear()
    activeMemberJobs.clear()
    engineScope.coroutineContext[Job]?.cancelAndJoin()
  }

  suspend fun ensureDefaultTeam(): TeamDefinition {
    val providers = runCatching { providerService.providers.first() }.getOrDefault(emptyList())
    return budgetCoordinator.ensureDefaultTeamExists(providers)
  }

  suspend fun resolveEffectiveMasterLooping(
    team: TeamDefinition,
    explicitOverride: Boolean? = null,
  ): Boolean {
    if (explicitOverride != null) return explicitOverride
    return when (team.executionMode) {
      TeamExecutionMode.STANDARD_ONE_SHOT -> false
      TeamExecutionMode.MASTER_LOOPING -> true
      TeamExecutionMode.FOLLOW_GLOBAL -> {
        preferencesStorage?.settings?.first()?.masterLoopingEnabled ?: false
      }
    }
  }

  /**
   * Reconciles interrupted sessions after process death / restart.
   * Never auto-resumes consequential edits or external tool operations automatically.
   */
  suspend fun reconcileInterruptedSessionsOnStartup(projectId: String? = null) {
    val targets =
      if (!projectId.isNullOrBlank()) {
        projectRepository.getTeamSessionsForProject(projectId)
      } else {
        projectRepository.observeAllTeamSessions().first()
      }
    val now = System.currentTimeMillis()
    targets.forEach { session ->
      val shouldRecover =
        session.wasRunningBeforeExit ||
          session.status == TeamSessionStatus.RUNNING ||
          session.status == TeamSessionStatus.ESTIMATING ||
          (!session.isMasterLooping && session.status.isActiveExecution)
      if (shouldRecover) {
        val pausedTasks =
          session.tasks.map { task ->
            if (task.status == TeamTaskStatus.IN_PROGRESS || task.status == TeamTaskStatus.ASSIGNED) {
              task.copy(status = TeamTaskStatus.READY, updatedAtEpochMs = now)
            } else task
          }
        val nextMasterState =
          if (session.isMasterLooping) {
            session.masterLoopState.copy(
              phase = MasterLoopPhase.PAUSED,
              completionStatus = MasterLoopCompletionStatus.PAUSED,
              history =
                session.masterLoopState.history +
                  masterSupervisor.buildHistoryEvent(
                    cycleNumber = session.activeCycleCount,
                    type = MasterLoopHistoryType.PAUSED,
                    title = "Recovered paused after app restart",
                    details = "Completed tasks (${pausedTasks.count { it.status == TeamTaskStatus.COMPLETED }}) and roadmap checkpoints preserved.",
                    actorLabel = "System Recovery",
                  ),
            )
          } else {
            session.masterLoopState
          }
        val recovered =
          session.copy(
            status = TeamSessionStatus.RECOVERED_PAUSED,
            wasRunningBeforeExit = false,
            activeLocks = emptyList(),
            tasks = pausedTasks,
            masterLoopState = nextMasterState,
            pauseOrStopReason =
              "Previous team session was interrupted when the app closed. Review status and resume explicitly.",
            updatedAtEpochMs = now,
          )
        projectRepository.saveTeamSession(recovered)
        updateLiveSession(recovered)
        permissionEngine.revokeProjectScope(session.projectId, CallerPrincipalType.TEAM_MEMBER)
      }
    }
  }

  suspend fun prepareTeamSession(
    projectId: String,
    team: TeamDefinition,
    userPrompt: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
    masterLoopConfig: MasterLoopConfig = MasterLoopConfig(),
    masterLoopOverride: Boolean? = null,
  ): ProjectOperationResult<TeamSession> {
    val trimmedPrompt = userPrompt.trim()
    if (trimmedPrompt.isEmpty()) {
      return ProjectOperationResult.Error("Enter a goal or task prompt for the team.")
    }
    val project =
      projectRepository.getProjectById(projectId)
        ?: return ProjectOperationResult.Error("Project not found: $projectId")
    val enabledMembers =
      team.members.filter { it.enabled && it.modelId.isNotBlank() && it.configId.isNotBlank() }
    if (enabledMembers.isEmpty()) {
      return ProjectOperationResult.Error("Assign a valid provider and model to at least one enabled team member.")
    }

    val useMasterLoop = resolveEffectiveMasterLooping(team, masterLoopOverride)
    val providers = runCatching { providerService.providers.first() }.getOrDefault(emptyList())
    val files = projectRepository.getFilesForProject(projectId)
    val sessionId = "tsess_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    val now = System.currentTimeMillis()
    unsavedBuffersByProject[projectId] = unsavedEditorFiles

    if (!useMasterLoop) {
      val plan =
        TeamTaskPlannerAndReportBuilder.buildInitialPlan(
          sessionId = sessionId,
          projectId = projectId,
          userPrompt = trimmedPrompt,
          team = team,
          projectFiles = files,
          verificationCoordinator = verificationCoordinator,
        )
      val costEstimate: TeamCostEstimate =
        budgetCoordinator.estimateTeamCost(team, project, files, trimmedPrompt, providers)
      val initialStatus =
        if (costEstimate.requiresConfirmation) TeamSessionStatus.AWAITING_APPROVAL
        else TeamSessionStatus.IDLE

      skippedRolesBySession[sessionId] = plan.skippedRolesWithReasons

      val session =
        TeamSession(
          id = sessionId,
          teamId = team.id,
          teamName = team.name,
          projectId = projectId,
          userPrompt = trimmedPrompt,
          status = initialStatus,
          membersSnapshot = team.members.sortedBy { it.orderIndex },
          executionPolicy = team.executionPolicy,
          headMemberId = plan.headMemberId,
          headModeLabel = plan.headModeLabel,
          tasks = plan.tasks,
          costEstimate = costEstimate,
          isMasterLooping = false,
          updatedAtEpochMs = now,
        )
      projectRepository.saveTeamSession(session)
      updateLiveSession(session)
      return ProjectOperationResult.Success(session)
    }

    // Master Looping Initialization: Original prompt goes ONLY to Head member
    val knownSecrets =
      (providerService.collectStoredSecretsForRedaction() + collectExtraSecrets()).distinct()
    val effectivePolicy =
      team.executionPolicy.copy(
        concurrencyLimit = masterLoopConfig.budgetConfig.maxParallelTasks.coerceIn(1, 8),
        maxRetries = masterLoopConfig.budgetConfig.maxRetriesPerTask.coerceIn(0, 10),
        maxTaskDurationSec = masterLoopConfig.budgetConfig.maxExecutionSecondsPerTask.coerceAtLeast(15),
        maxTotalSpendUsd = masterLoopConfig.budgetConfig.maxTotalBudgetUsd ?: team.executionPolicy.maxTotalSpendUsd,
      )
    val boundedTeam =
      team.copy(
        members =
          team.members
            .sortedBy { it.orderIndex }
            .take(masterLoopConfig.budgetConfig.maxTeamMemberCount.coerceAtLeast(1)),
        executionPolicy = effectivePolicy,
      )

    val planOutcome =
      masterPlanningService.generateInitialRoadmap(
        project = project,
        team = boundedTeam,
        userPrompt = trimmedPrompt,
        config = masterLoopConfig,
        projectFiles = files,
        providers = providers,
        knownSecrets = knownSecrets,
      )

    when (planOutcome) {
      is HeadPlanOutcome.Failure -> {
        return ProjectOperationResult.Error(planOutcome.errorMessage)
      }
      is HeadPlanOutcome.Success -> {
        val costEstimate =
          budgetCoordinator.estimateTeamCost(boundedTeam, project, files, trimmedPrompt, providers)
        val headMeta =
          resourceCoordinator.resolveModelMeta(
            providers,
            planOutcome.headMember.configId,
            planOutcome.headMember.modelId,
          )
        val initialUsage =
          budgetCoordinator.recordMemberUsage(
            summary = com.example.domain.model.TeamUsageSummary(),
            member = planOutcome.headMember,
            modelMeta = headMeta,
            providerUsage = planOutcome.usage,
            promptChars = planOutcome.promptChars,
            completionChars = planOutcome.completionChars,
            succeeded = true,
            statusMessage = "Planned Master Roadmap v1",
          )
        val roadmapWithCost =
          planOutcome.roadmap.copy(
            estimatedCostUsd = costEstimate.estimatedCostUsd,
          )
        val initEvent =
          masterSupervisor.buildHistoryEvent(
            cycleNumber = 0,
            type = MasterLoopHistoryType.PLANNING_DECISION,
            title = "Head designed Master Roadmap v1",
            details = "${roadmapWithCost.features.size} feature(s) across ${roadmapWithCost.phases.size} phase(s) awaiting user review.",
            actorLabel = planOutcome.headMember.customName,
          )
        val initialMasterState =
          MasterLoopSessionState(
            config = masterLoopConfig,
            phase = MasterLoopPhase.AWAITING_ROADMAP_APPROVAL,
            roadmap = roadmapWithCost,
            completionStatus = MasterLoopCompletionStatus.NOT_STARTED,
            history = listOf(initEvent),
            estimatedRemainingCostUsd = costEstimate.estimatedCostUsd,
            currentPhaseName = "Roadmap Approval",
          )
        val session =
          TeamSession(
            id = sessionId,
            teamId = boundedTeam.id,
            teamName = boundedTeam.name,
            projectId = projectId,
            userPrompt = trimmedPrompt,
            status = TeamSessionStatus.AWAITING_ROADMAP_REVIEW,
            membersSnapshot = boundedTeam.members.sortedBy { it.orderIndex },
            executionPolicy = effectivePolicy,
            headMemberId = planOutcome.headMember.memberId,
            headModeLabel = planOutcome.headModeLabel,
            tasks = emptyList(),
            usageSummary = initialUsage,
            costEstimate = costEstimate,
            isMasterLooping = true,
            masterLoopState = initialMasterState,
            updatedAtEpochMs = now,
          )
        projectRepository.saveTeamSession(session)
        updateLiveSession(session)
        return ProjectOperationResult.Success(session)
      }
    }
  }

  suspend fun approveRoadmapAndStart(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
    launchImmediately: Boolean = true,
  ): ProjectOperationResult<TeamSession> {
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    if (!current.isMasterLooping) {
      if (launchImmediately) launchSession(sessionId, unsavedEditorFiles)
      return ProjectOperationResult.Success(current)
    }
    val roadmap =
      current.masterLoopState.roadmap
        ?: return ProjectOperationResult.Error("No Master Looping roadmap available to approve.")
    val now = System.currentTimeMillis()
    val approvedRoadmap =
      roadmap.copy(
        approvedByUser = true,
        updatedAtEpochMs = now,
      )
    val files = projectRepository.getFilesForProject(current.projectId)
    val nextCycle = (current.activeCycleCount).coerceAtLeast(0) + 1
    val cycleTasks =
      if (current.tasks.any { !it.status.isTerminal }) {
        current.tasks
      } else {
        masterPlanningService.buildCycleTasksForRoadmap(
          session =
            current.copy(
              masterLoopState = current.masterLoopState.copy(roadmap = approvedRoadmap),
            ),
          verificationCoordinator = verificationCoordinator,
          projectFiles = files,
          cycleNumber = nextCycle,
        )
      }

    val updated =
      current.copy(
        status = TeamSessionStatus.IDLE,
        activeCycleCount = nextCycle,
        tasks = cycleTasks,
        masterLoopState =
          current.masterLoopState.copy(
            phase = MasterLoopPhase.DELEGATE,
            roadmap = approvedRoadmap,
            completionStatus = MasterLoopCompletionStatus.IN_PROGRESS,
            currentPhaseName = approvedRoadmap.phases.firstOrNull()?.name ?: "Cycle $nextCycle",
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = nextCycle,
                  type = MasterLoopHistoryType.PLANNING_DECISION,
                  title = "User approved Master Roadmap v${approvedRoadmap.revision}",
                  details = "Queued ${cycleTasks.size} tailored task(s) for Cycle $nextCycle.",
                  actorLabel = "User / Head",
                ),
          ),
        updatedAtEpochMs = now,
      )
    persistSession(updated)
    if (launchImmediately) {
      launchSession(sessionId, unsavedEditorFiles)
    }
    return ProjectOperationResult.Success(updated)
  }

  suspend fun reviseMasterRoadmap(
    sessionId: String,
    feedback: String = "",
    updatedFeatures: List<RoadmapFeatureItem>? = null,
    updatedBudget: MasterLoopBudgetConfig? = null,
  ): ProjectOperationResult<TeamSession> {
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val roadmap =
      current.masterLoopState.roadmap
        ?: return ProjectOperationResult.Error("No Master Looping roadmap found.")
    val nextConfig =
      if (updatedBudget != null) current.masterLoopState.config.copy(budgetConfig = updatedBudget)
      else current.masterLoopState.config
    val revised =
      masterPlanningService.reviseRoadmapWithUserChanges(
        currentRoadmap = roadmap,
        config = nextConfig,
        feedback = feedback,
        updatedFeatures = updatedFeatures,
        pendingUserFeatures = current.masterLoopState.pendingUserFeatures,
        pendingUserInstructions = current.masterLoopState.pendingUserInstructions,
      )
    val clearQuotaPause =
      updatedBudget != null &&
        current.status == TeamSessionStatus.PAUSED_QUOTA_WAIT &&
        current.masterLoopState.quotaState.limitKind in
          setOf(
            ResourceLimitKind.OASIS_TOTAL_BUDGET,
            ResourceLimitKind.OASIS_CYCLE_BUDGET,
            ResourceLimitKind.OASIS_DAILY_BUDGET,
            ResourceLimitKind.OASIS_MONTHLY_BUDGET,
          )
    val nextQuota =
      if (clearQuotaPause) MasterLoopQuotaSnapshot(statusMessage = "Budget updated by user")
      else current.masterLoopState.quotaState

    val nextSession =
      current.copy(
        status =
          when {
            clearQuotaPause -> TeamSessionStatus.PAUSED
            current.status == TeamSessionStatus.COMPLETED -> TeamSessionStatus.PAUSED
            else -> current.status
          },
        executionPolicy =
          if (updatedBudget != null) {
            current.executionPolicy.copy(
              concurrencyLimit = updatedBudget.maxParallelTasks.coerceIn(1, 8),
              maxRetries = updatedBudget.maxRetriesPerTask.coerceIn(0, 10),
              maxTotalSpendUsd = updatedBudget.maxTotalBudgetUsd,
            )
          } else {
            current.executionPolicy
          },
        masterLoopState =
          current.masterLoopState.copy(
            config = nextConfig,
            roadmap = revised,
            quotaState = nextQuota,
            pendingUserFeatures = emptyList(),
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = current.activeCycleCount,
                  type = MasterLoopHistoryType.FEATURE_UPDATED,
                  title = "Updated roadmap (v${revised.revision})",
                  details = feedback.trim().ifBlank { "Updated features or budget limits cleanly." },
                  actorLabel = "User / Head",
                ),
          ),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    persistSession(nextSession)
    return ProjectOperationResult.Success(nextSession)
  }

  suspend fun addFeatureToSession(
    sessionId: String,
    title: String,
    description: String = "",
    priority: TeamTaskPriority = TeamTaskPriority.HIGH,
  ): ProjectOperationResult<TeamSession> {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return ProjectOperationResult.Error("Enter a feature title.")
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val req =
      UserFeatureRequest(
        id = "ufeat_${UUID.randomUUID().toString().replace("-", "").take(8)}",
        title = cleanTitle,
        description = description.trim().ifBlank { cleanTitle },
        priority = priority,
      )
    val roadmap = current.masterLoopState.roadmap
    val revisedRoadmap =
      if (roadmap != null) {
        masterPlanningService.reviseRoadmapWithUserChanges(
          currentRoadmap = roadmap,
          config = current.masterLoopState.config,
          pendingUserFeatures = listOf(req),
        )
      } else null

    val wasDone = current.status == TeamSessionStatus.COMPLETED || current.status == TeamSessionStatus.STOPPED
    val nextSession =
      current.copy(
        status = if (wasDone) TeamSessionStatus.PAUSED else current.status,
        completedAtEpochMs = if (wasDone) null else current.completedAtEpochMs,
        masterLoopState =
          current.masterLoopState.copy(
            roadmap = revisedRoadmap,
            completionStatus =
              if (wasDone) MasterLoopCompletionStatus.IN_PROGRESS
              else current.masterLoopState.completionStatus,
            pendingUserFeatures =
              if (revisedRoadmap == null) current.masterLoopState.pendingUserFeatures + req
              else current.masterLoopState.pendingUserFeatures,
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = current.activeCycleCount,
                  type = MasterLoopHistoryType.FEATURE_ADDED,
                  title = "Added feature: $cleanTitle",
                  details = description.trim().ifBlank { "User-requested addition incorporated into roadmap." },
                  actorLabel = "User",
                ),
          ),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    persistSession(nextSession)
    return ProjectOperationResult.Success(nextSession)
  }

  suspend fun deferOrRemoveFeature(
    sessionId: String,
    featureId: String,
  ): ProjectOperationResult<TeamSession> {
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val roadmap =
      current.masterLoopState.roadmap
        ?: return ProjectOperationResult.Error("No roadmap found.")
    val target = roadmap.features.firstOrNull { it.id == featureId }
      ?: return ProjectOperationResult.Error("Feature not found.")
    val updatedFeatures =
      roadmap.features.map { f ->
        if (f.id == featureId) f.copy(status = RoadmapFeatureStatus.DEFERRED, reviewNotes = "Deferred by user")
        else f
      }
    val now = System.currentTimeMillis()
    val updatedTasks =
      current.tasks.map { t ->
        if (t.featureId == featureId && !t.status.isTerminal) {
          t.copy(status = TeamTaskStatus.CANCELLED, errorMessage = "Feature deferred by user", updatedAtEpochMs = now)
        } else t
      }
    val nextSession =
      current.copy(
        tasks = updatedTasks,
        masterLoopState =
          current.masterLoopState.copy(
            roadmap = roadmap.copy(features = updatedFeatures, revision = roadmap.revision + 1, updatedAtEpochMs = now),
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = current.activeCycleCount,
                  type = MasterLoopHistoryType.FEATURE_UPDATED,
                  title = "Deferred '${target.title}'",
                  details = "Feature removed from active cycles while preserving completed history.",
                  actorLabel = "User",
                ),
          ),
        updatedAtEpochMs = now,
      )
    persistSession(nextSession)
    return ProjectOperationResult.Success(nextSession)
  }

  suspend fun sendUserInstructionToHead(
    sessionId: String,
    instruction: String,
  ): ProjectOperationResult<TeamSession> {
    val clean = instruction.trim()
    if (clean.isEmpty()) return ProjectOperationResult.Error("Enter instructions for the Head member.")
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val roadmap = current.masterLoopState.roadmap
    val revisedRoadmap =
      roadmap?.let {
        masterPlanningService.reviseRoadmapWithUserChanges(
          currentRoadmap = it,
          config = current.masterLoopState.config,
          pendingUserInstructions = listOf(clean),
        )
      }
    val nextSession =
      current.copy(
        masterLoopState =
          current.masterLoopState.copy(
            roadmap = revisedRoadmap,
            pendingUserInstructions = (current.masterLoopState.pendingUserInstructions + clean).takeLast(6),
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = current.activeCycleCount,
                  type = MasterLoopHistoryType.USER_INTERVENTION,
                  title = "User sent overriding direction to Head",
                  details = clean,
                  actorLabel = "User",
                ),
          ),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    persistSession(nextSession)
    return ProjectOperationResult.Success(nextSession)
  }

  suspend fun approveMilestoneAndContinue(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
    launchImmediately: Boolean = true,
  ): ProjectOperationResult<TeamSession> {
    val current =
      loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val now = System.currentTimeMillis()
    val nextSession =
      current.copy(
        status = TeamSessionStatus.PAUSED,
        masterLoopState =
          current.masterLoopState.copy(
            phase = MasterLoopPhase.REASSESS,
            milestoneAwaitingReview = null,
            history =
              current.masterLoopState.history +
                masterSupervisor.buildHistoryEvent(
                  cycleNumber = current.activeCycleCount,
                  type = MasterLoopHistoryType.MILESTONE,
                  title = "User approved milestone",
                  details = "Continuing Master Looping into next cycle.",
                  actorLabel = "User",
                ),
          ),
        updatedAtEpochMs = now,
      )
    persistSession(nextSession)
    if (launchImmediately) {
      launchSession(sessionId, unsavedEditorFiles)
    }
    return ProjectOperationResult.Success(nextSession)
  }

  suspend fun setAutoResumeAfterQuotaReset(
    sessionId: String,
    enabled: Boolean,
  ): TeamSession? {
    val current = loadSession(sessionId) ?: return null
    val nextConfig =
      current.masterLoopState.config.copy(
        budgetConfig = current.masterLoopState.config.budgetConfig.copy(autoResumeAfterQuotaReset = enabled),
      )
    val nextQuota =
      current.masterLoopState.quotaState.copy(
        awaitingAutoResume = enabled && current.status == TeamSessionStatus.PAUSED_QUOTA_WAIT,
      )
    val next =
      current.copy(
        masterLoopState =
          current.masterLoopState.copy(
            config = nextConfig,
            quotaState = nextQuota,
          ),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    persistSession(next)
    return next
  }

  suspend fun attemptAutoResumeQuotaWaitSessions(
    nowMs: Long = System.currentTimeMillis(),
  ): List<TeamSession> {
    val providers = runCatching { providerService.providers.first() }.getOrDefault(emptyList())
    val allSessions =
      (_liveSessions.value.values + projectRepository.observeAllTeamSessions().first())
        .associateBy { it.id }
        .values
    val resumed = mutableListOf<TeamSession>()
    for (session in allSessions) {
      if (resourceCoordinator.canAutoResumeQuotaPausedSession(session, providers, nowMs)) {
        val next =
          session.copy(
            status = TeamSessionStatus.PAUSED,
            pauseOrStopReason = null,
            masterLoopState =
              session.masterLoopState.copy(
                phase = MasterLoopPhase.REASSESS,
                completionStatus = MasterLoopCompletionStatus.IN_PROGRESS,
                quotaState = MasterLoopQuotaSnapshot(statusMessage = "Quota/reset verified; auto-resumed"),
                history =
                  session.masterLoopState.history +
                    masterSupervisor.buildHistoryEvent(
                      cycleNumber = session.activeCycleCount,
                      type = MasterLoopHistoryType.RESUMED,
                      title = "Opt-in Auto-Resume triggered",
                      details = "Verified quota reset & budget allowance before resuming.",
                      actorLabel = "Resource Coordinator",
                    ),
              ),
            updatedAtEpochMs = nowMs,
          )
        persistSession(next)
        resumed += next
        launchSession(next.id)
      }
    }
    return resumed
  }

  fun launchSession(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): Job {
    activeSessionJobs[sessionId]?.cancel()
    val job =
      engineScope.launch {
        runSessionLoop(sessionId = sessionId, unsavedEditorFiles = unsavedEditorFiles)
      }
    activeSessionJobs[sessionId] = job
    return job
  }

  suspend fun runSessionBlocking(
    sessionId: String,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): TeamSession? {
    runSessionLoop(sessionId = sessionId, unsavedEditorFiles = unsavedEditorFiles)
    return _liveSessions.value[sessionId] ?: projectRepository.getTeamSession(sessionId)
  }

  suspend fun pauseSession(
    sessionId: String,
    reason: String = "Paused by user",
  ): TeamSession? {
    activeSessionJobs.remove(sessionId)?.cancel()
    activeMemberJobs.remove(sessionId)?.values?.forEach { it.cancel() }
    val current = loadSession(sessionId) ?: return null
    val now = System.currentTimeMillis()
    val pausedTasks =
      current.tasks.map { t ->
        if (t.status == TeamTaskStatus.IN_PROGRESS || t.status == TeamTaskStatus.ASSIGNED) {
          t.copy(status = TeamTaskStatus.READY, updatedAtEpochMs = now)
        } else t
      }
    var updated =
      current.copy(
        status = TeamSessionStatus.PAUSED,
        wasRunningBeforeExit = false,
        tasks = pausedTasks,
        activeLocks = emptyList(),
        pauseOrStopReason = reason,
        updatedAtEpochMs = now,
      )
    if (updated.isMasterLooping) {
      val mState =
        updated.masterLoopState.copy(
          phase = MasterLoopPhase.PAUSED,
          completionStatus = MasterLoopCompletionStatus.PAUSED,
          memberActivities = masterSupervisor.buildMemberActivitySnapshot(updated),
          history =
            updated.masterLoopState.history +
              masterSupervisor.buildHistoryEvent(
                cycleNumber = updated.activeCycleCount,
                type = MasterLoopHistoryType.PAUSED,
                title = "Session paused cleanly",
                details = reason,
                actorLabel = "User / Guard",
              ),
        )
      updated = updated.copy(masterLoopState = mState)
      updated =
        updated.copy(
          masterLoopState =
            updated.masterLoopState.copy(
              completionReport = masterSupervisor.buildCompletionReport(updated),
            ),
        )
    }
    updated =
      updated.copy(
        finalReport =
          TeamTaskPlannerAndReportBuilder.buildFinalReport(
            updated,
            skippedRolesBySession[sessionId].orEmpty(),
          ),
      )
    cleanupSessionResources(updated)
    persistSession(updated)
    return updated
  }

  private suspend fun pauseForQuotaOrBudget(
    sessionId: String,
    quotaSnapshot: MasterLoopQuotaSnapshot,
    reason: String,
  ): TeamSession? {
    activeMemberJobs.remove(sessionId)?.values?.forEach { it.cancel() }
    val current = loadSession(sessionId) ?: return null
    val now = System.currentTimeMillis()
    val preservedTasks =
      current.tasks.map { t ->
        if (t.status == TeamTaskStatus.IN_PROGRESS || t.status == TeamTaskStatus.ASSIGNED) {
          t.copy(status = TeamTaskStatus.READY, updatedAtEpochMs = now)
        } else t
      }
    var updated =
      current.copy(
        status = TeamSessionStatus.PAUSED_QUOTA_WAIT,
        wasRunningBeforeExit = false,
        tasks = preservedTasks,
        activeLocks = emptyList(),
        pauseOrStopReason = reason,
        updatedAtEpochMs = now,
      )
    val nextMasterState =
      updated.masterLoopState.copy(
        phase = MasterLoopPhase.PAUSED,
        completionStatus = MasterLoopCompletionStatus.PAUSED,
        quotaState = quotaSnapshot,
        memberActivities = masterSupervisor.buildMemberActivitySnapshot(updated),
        history =
          updated.masterLoopState.history +
            masterSupervisor.buildHistoryEvent(
              cycleNumber = updated.activeCycleCount,
              type = MasterLoopHistoryType.QUOTA_OR_BUDGET_EVENT,
              title = "${quotaSnapshot.limitKind.label} reached",
              details = reason,
              actorLabel = "Resource Guard",
            ),
      )
    updated = updated.copy(masterLoopState = nextMasterState)
    updated =
      updated.copy(
        masterLoopState =
          updated.masterLoopState.copy(
            completionReport = masterSupervisor.buildCompletionReport(updated),
          ),
        finalReport =
          TeamTaskPlannerAndReportBuilder.buildFinalReport(
            updated,
            skippedRolesBySession[sessionId].orEmpty(),
          ),
      )
    cleanupSessionResources(updated)
    persistSession(updated)
    return updated
  }

  suspend fun stopSession(
    sessionId: String,
    reason: String = "Stopped by user",
  ): TeamSession? {
    activeSessionJobs.remove(sessionId)?.cancel()
    activeMemberJobs.remove(sessionId)?.values?.forEach { it.cancel() }
    val current = loadSession(sessionId) ?: return null
    val now = System.currentTimeMillis()
    val stoppedTasks =
      current.tasks.map { t ->
        if (!t.status.isTerminal) {
          t.copy(status = TeamTaskStatus.CANCELLED, errorMessage = reason, updatedAtEpochMs = now)
        } else t
      }
    var updated =
      current.copy(
        status = TeamSessionStatus.STOPPED,
        wasRunningBeforeExit = false,
        tasks = stoppedTasks,
        activeLocks = emptyList(),
        pauseOrStopReason = reason,
        completedAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    if (updated.isMasterLooping) {
      val mState =
        updated.masterLoopState.copy(
          phase = MasterLoopPhase.PAUSED,
          memberActivities = masterSupervisor.buildMemberActivitySnapshot(updated),
          history =
            updated.masterLoopState.history +
              masterSupervisor.buildHistoryEvent(
                cycleNumber = updated.activeCycleCount,
                type = MasterLoopHistoryType.PAUSED,
                title = "Stopped by user",
                details = reason,
                actorLabel = "User",
              ),
        )
      updated = updated.copy(masterLoopState = mState)
      updated =
        updated.copy(
          masterLoopState =
            updated.masterLoopState.copy(
              completionStatus = masterSupervisor.evaluateCompletionStatus(updated),
              completionReport = masterSupervisor.buildCompletionReport(updated),
            ),
        )
    }
    updated =
      updated.copy(
        finalReport =
          TeamTaskPlannerAndReportBuilder.buildFinalReport(
            updated,
            skippedRolesBySession[sessionId].orEmpty(),
          ),
      )
    cleanupSessionResources(updated)
    persistSession(updated)
    return updated
  }

  suspend fun cancelMember(
    sessionId: String,
    memberId: String,
    removeFromRoster: Boolean = false,
  ): TeamSession? {
    activeMemberJobs[sessionId]?.remove(memberId)?.cancel()
    val current = loadSession(sessionId) ?: return null
    val now = System.currentTimeMillis()
    val member = current.membersSnapshot.firstOrNull { it.memberId == memberId }
    if (member != null) {
      revokePermissionsForMember(current.projectId, member)
      motherManager.unregisterAgent(motherAgentIdFor(member))
    }

    val nextMembers =
      if (removeFromRoster) current.membersSnapshot.filterNot { it.memberId == memberId }
      else current.membersSnapshot.map { if (it.memberId == memberId) it.copy(enabled = false) else it }

    val nextTasks =
      current.tasks.map { task ->
        if (task.assignedMemberId == memberId && !task.status.isTerminal) {
          task.copy(
            status = TeamTaskStatus.CANCELLED,
            errorMessage = "${member?.customName ?: "Member"} was ${if (removeFromRoster) "removed" else "cancelled"} by user.",
            updatedAtEpochMs = now,
          )
        } else task
      }

    val nextUsage =
      if (member != null) {
        budgetCoordinator.markMemberStatus(
          summary = current.usageSummary,
          member = member,
          statusMessage = if (removeFromRoster) "Removed" else "Cancelled",
          isCancelled = true,
        )
      } else current.usageSummary

    val headCancelled =
      current.isMasterLooping &&
        member != null &&
        (member.memberId == current.headMemberId || TeamRole.HEAD in member.roles) &&
        nextMembers.none { it.enabled && (it.memberId == current.headMemberId || TeamRole.HEAD in it.roles) }

    var cleaned =
      fileCoordinator.releaseLocksForMemberOrTask(
        session =
          current.copy(
            membersSnapshot = nextMembers,
            tasks = nextTasks,
            usageSummary = nextUsage,
            updatedAtEpochMs = now,
          ),
        memberId = memberId,
      )
    if (headCancelled) {
      val errMsg = "Head supervisor (${member?.customName}) became unavailable; execution halted safely without orphaned tasks."
      cleaned =
        cleaned.copy(
          status = TeamSessionStatus.FAILED,
          wasRunningBeforeExit = false,
          lastErrorMessage = errMsg,
          completedAtEpochMs = now,
          masterLoopState =
            cleaned.masterLoopState.copy(
              phase = MasterLoopPhase.FAILED,
              completionStatus = MasterLoopCompletionStatus.FAILED,
              headUnavailableError = errMsg,
              history =
                cleaned.masterLoopState.history +
                  masterSupervisor.buildHistoryEvent(
                    cycleNumber = cleaned.activeCycleCount,
                    type = MasterLoopHistoryType.TASK_FAILED,
                    title = "Head unavailable",
                    details = errMsg,
                    actorLabel = "Safety Guard",
                  ),
            ),
        )
    }
    persistSession(cleaned)
    return cleaned
  }

  suspend fun reassignTask(
    sessionId: String,
    taskId: String,
    newMemberId: String,
  ): TeamSession? {
    val current = loadSession(sessionId) ?: return null
    val targetMember =
      current.membersSnapshot.firstOrNull { it.memberId == newMemberId && it.enabled } ?: return current
    val now = System.currentTimeMillis()
    val updatedTasks =
      current.tasks.map { t ->
        if (t.id == taskId && !t.status.isTerminal) {
          t.copy(
            assignedMemberId = newMemberId,
            status = if (t.status == TeamTaskStatus.BLOCKED || t.status == TeamTaskStatus.ASSIGNED) TeamTaskStatus.READY else t.status,
            updatedAtEpochMs = now,
          )
        } else t
      }
    val msg =
      TeamInternalMessage(
        id = newMessageId(),
        sessionId = sessionId,
        taskId = taskId,
        type = TeamInternalMessageType.TASK_ASSIGNMENT,
        fromMemberId = current.headMemberId ?: "oasis_head",
        fromMemberName = "User / Head",
        fromRole = TeamRole.HEAD,
        toMemberId = targetMember.memberId,
        toMemberName = targetMember.customName,
        summary = "Task reassigned to ${targetMember.customName}",
        timestampEpochMs = now,
      )
    val next = current.copy(tasks = updatedTasks, messages = current.messages + msg, updatedAtEpochMs = now)
    persistSession(next)
    return next
  }

  suspend fun updateMemberInstructions(
    sessionId: String,
    memberId: String,
    newInstructions: String,
  ): TeamSession? {
    val current = loadSession(sessionId) ?: return null
    val now = System.currentTimeMillis()
    val updatedMembers =
      current.membersSnapshot.map { m ->
        if (m.memberId == memberId) m.copy(customInstructions = newInstructions.trim()) else m
      }
    val next = current.copy(membersSnapshot = updatedMembers, updatedAtEpochMs = now)
    persistSession(next)
    return next
  }

  suspend fun resolveConflict(
    sessionId: String,
    conflictId: String,
    resolution: TeamConflictResolution,
  ): ProjectOperationResult<TeamSession> {
    val current = loadSession(sessionId) ?: return ProjectOperationResult.Error("Session not found.")
    val res = fileCoordinator.resolveConflict(current, conflictId, resolution, resolvedBy = "User")
    if (res is ProjectOperationResult.Success) {
      updateLiveSession(res.data)
    }
    return res
  }

  private suspend fun runSessionLoop(
    sessionId: String,
    unsavedEditorFiles: Map<String, String>,
  ) {
    val initial = loadSession(sessionId) ?: return
    if (unsavedEditorFiles.isNotEmpty()) {
      unsavedBuffersByProject[initial.projectId] = unsavedEditorFiles
    }
    if (initial.isMasterLooping) {
      runMasterLoopSession(sessionId, unsavedEditorFiles)
      return
    }
    runStandardOneShotSession(sessionId)
  }

  private suspend fun runStandardOneShotSession(sessionId: String) {
    val initial = loadSession(sessionId) ?: return
    val now = System.currentTimeMillis()
    var session =
      initial.copy(
        status = TeamSessionStatus.RUNNING,
        wasRunningBeforeExit = true,
        startedAtEpochMs = initial.startedAtEpochMs ?: now,
        pauseOrStopReason = null,
        lastErrorMessage = null,
        updatedAtEpochMs = now,
      )
    persistSession(session)

    grantTeamPermissions(session)
    registerMotherCursorsIfEnabled(session)

    try {
      val semaphore = Semaphore(session.executionPolicy.concurrencyLimit.coerceIn(1, 8))
      val knownSecrets =
        (providerService.collectStoredSecretsForRedaction() + collectExtraSecrets()).distinct()

      while (true) {
        currentCoroutineContext().ensureActive()
        session = loadSession(sessionId) ?: break
        if (session.status != TeamSessionStatus.RUNNING) break

        promoteReadyTasks(sessionId, session)?.let { session = it }

        val readyBatch =
          session.tasks
            .filter { it.status == TeamTaskStatus.READY }
            .sortedByDescending { it.priority.weight }
            .take(session.executionPolicy.concurrencyLimit.coerceIn(1, 8))

        if (readyBatch.isEmpty()) break

        val memberMap = session.membersSnapshot.associateBy { it.memberId }
        val jobMap = activeMemberJobs.getOrPut(sessionId) { ConcurrentHashMap() }
        val executedAny =
          coroutineScope {
            val jobs =
              readyBatch.map { task ->
                launch {
                  semaphore.withPermit {
                    val member = task.assignedMemberId?.let { memberMap[it] }
                    if (member == null || !member.enabled) {
                      updateTaskState(sessionId, task.id) { cur ->
                        cur.copy(
                          status = TeamTaskStatus.BLOCKED,
                          errorMessage = "Assigned team member is unavailable or disabled.",
                          updatedAtEpochMs = System.currentTimeMillis(),
                        )
                      }
                      return@withPermit
                    }
                    executeSingleTask(
                      sessionId = sessionId,
                      task = task,
                      member = member,
                      knownSecrets = knownSecrets,
                    )
                  }
                }.also { childJob ->
                  task.assignedMemberId?.let { mId -> jobMap[mId] = childJob }
                }
              }
            jobs.forEach { it.join() }
            readyBatch.isNotEmpty()
          }
        if (!executedAny) break
      }

      session = loadSession(sessionId) ?: return
      if (session.status == TeamSessionStatus.RUNNING) {
        val finalNow = System.currentTimeMillis()
        val hasFailures = session.tasks.any { it.status == TeamTaskStatus.FAILED || it.status == TeamTaskStatus.BLOCKED }
        val finalStatus =
          if (hasFailures && session.completedTaskCount == 0) TeamSessionStatus.FAILED
          else TeamSessionStatus.COMPLETED
        var finalized =
          session.copy(
            status = finalStatus,
            wasRunningBeforeExit = false,
            activeLocks = emptyList(),
            completedAtEpochMs = finalNow,
            updatedAtEpochMs = finalNow,
          )
        finalized =
          finalized.copy(
            finalReport =
              TeamTaskPlannerAndReportBuilder.buildFinalReport(
                finalized,
                skippedRolesBySession[sessionId].orEmpty(),
              ),
          )
        persistSession(finalized)
      }
    } catch (ce: CancellationException) {
      val current = loadSession(sessionId)
      if (current != null && current.status == TeamSessionStatus.RUNNING) {
        val paused =
          current.copy(
            status = TeamSessionStatus.PAUSED,
            wasRunningBeforeExit = false,
            pauseOrStopReason = ce.message ?: "Execution paused",
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        persistSession(paused)
      }
    } catch (e: Exception) {
      val current = loadSession(sessionId)
      if (current != null) {
        val failed =
          current.copy(
            status = TeamSessionStatus.FAILED,
            wasRunningBeforeExit = false,
            lastErrorMessage = SensitiveDataRedactor.redact(e.message ?: "Team execution failed."),
            completedAtEpochMs = System.currentTimeMillis(),
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        persistSession(failed)
      }
    } finally {
      loadSession(sessionId)?.let { cleanupSessionResources(it) }
    }
  }

  private suspend fun runMasterLoopSession(
    sessionId: String,
    @Suppress("UNUSED_PARAMETER")
    unsavedEditorFiles: Map<String, String>,
  ) {
    val initial = loadSession(sessionId) ?: return
    val now = System.currentTimeMillis()
    var session =
      initial.copy(
        status = TeamSessionStatus.RUNNING,
        wasRunningBeforeExit = true,
        startedAtEpochMs = initial.startedAtEpochMs ?: now,
        pauseOrStopReason = null,
        lastErrorMessage = null,
        masterLoopState =
          initial.masterLoopState.copy(
            phase = MasterLoopPhase.EXECUTE,
            completionStatus = MasterLoopCompletionStatus.IN_PROGRESS,
            headUnavailableError = null,
            currentPhaseName = "Cycle ${initial.activeCycleCount.coerceAtLeast(1)}",
          ),
        updatedAtEpochMs = now,
      )
    persistSession(session)
    grantTeamPermissions(session)
    registerMotherCursorsIfEnabled(session)

    try {
      val knownSecrets =
        (providerService.collectStoredSecretsForRedaction() + collectExtraSecrets()).distinct()
      var noProgressCycles = 0

      // Continuous Master Looping cycle guard (prevents infinite empty cycles)
      while (noProgressCycles < 3) {
        currentCoroutineContext().ensureActive()
        session = loadSession(sessionId) ?: break
        if (session.status != TeamSessionStatus.RUNNING) break

        // Ensure Head member is still alive & enabled
        val headResolution = masterPlanningService.resolveHeadMember(session.membersSnapshot)
        val headMember = headResolution.member
        if (headMember == null) {
          val err = headResolution.unavailableError ?: "Head member unavailable during Master Looping."
          val failed =
            session.copy(
              status = TeamSessionStatus.FAILED,
              wasRunningBeforeExit = false,
              lastErrorMessage = err,
              completedAtEpochMs = System.currentTimeMillis(),
              masterLoopState =
                session.masterLoopState.copy(
                  phase = MasterLoopPhase.FAILED,
                  completionStatus = MasterLoopCompletionStatus.FAILED,
                  headUnavailableError = err,
                  history =
                    session.masterLoopState.history +
                      masterSupervisor.buildHistoryEvent(
                        cycleNumber = session.activeCycleCount,
                        type = MasterLoopHistoryType.TASK_FAILED,
                        title = "Head unavailable",
                        details = err,
                        actorLabel = "Safety Guard",
                      ),
                ),
            )
          persistSession(
            failed.copy(
              masterLoopState =
                failed.masterLoopState.copy(
                  completionReport = masterSupervisor.buildCompletionReport(failed),
                ),
            )
          )
          break
        }

        // Incorporate pending user-added features or instructions before scheduling
        if (session.masterLoopState.pendingUserFeatures.isNotEmpty() ||
          session.masterLoopState.pendingUserInstructions.isNotEmpty()
        ) {
          val currentRoadmap = session.masterLoopState.roadmap
          if (currentRoadmap != null) {
            val revised =
              masterPlanningService.reviseRoadmapWithUserChanges(
                currentRoadmap = currentRoadmap,
                config = session.masterLoopState.config,
                pendingUserFeatures = session.masterLoopState.pendingUserFeatures,
                pendingUserInstructions = session.masterLoopState.pendingUserInstructions,
              )
            session =
              session.copy(
                masterLoopState =
                  session.masterLoopState.copy(
                    roadmap = revised,
                    pendingUserFeatures = emptyList(),
                  ),
              )
            persistSession(session)
          }
        }

        val currentCycle = session.activeCycleCount.coerceAtLeast(1)
        val hasOpenTasks = session.tasks.any { !it.status.isTerminal }
        if (!hasOpenTasks) {
          val files = projectRepository.getFilesForProject(session.projectId)
          val newTasks =
            masterPlanningService.buildCycleTasksForRoadmap(
              session = session,
              verificationCoordinator = verificationCoordinator,
              projectFiles = files,
              cycleNumber = currentCycle,
            )
          if (newTasks.isNotEmpty()) {
            session =
              session.copy(
                tasks = session.tasks + newTasks,
                masterLoopState =
                  session.masterLoopState.copy(
                    phase = MasterLoopPhase.DELEGATE,
                    currentCycleSpendUsd = 0.0,
                    history =
                      session.masterLoopState.history +
                        masterSupervisor.buildHistoryEvent(
                          cycleNumber = currentCycle,
                          type = MasterLoopHistoryType.TASK_ASSIGNMENT,
                          title = "Head delegated Cycle $currentCycle (${newTasks.size} task(s))",
                          details = newTasks.joinToString("; ") { it.title },
                          actorLabel = headMember.customName,
                        ),
                  ),
              )
            persistSession(session)
          }
        }

        // Execute all ready/planned tasks in this cycle
        val semaphore = Semaphore(session.executionPolicy.concurrencyLimit.coerceIn(1, 8))
        val completedBeforeCycle = session.tasks.count { it.status == TeamTaskStatus.COMPLETED }

        while (true) {
          currentCoroutineContext().ensureActive()
          session = loadSession(sessionId) ?: break
          if (session.status != TeamSessionStatus.RUNNING) break

          promoteReadyTasks(sessionId, session)?.let { session = it }

          val readyBatch =
            session.tasks
              .filter { it.status == TeamTaskStatus.READY }
              .sortedByDescending { it.priority.weight }
              .take(session.executionPolicy.concurrencyLimit.coerceIn(1, 8))

          if (readyBatch.isEmpty()) break

          updateSessionState(sessionId) { cur ->
            cur.copy(
              masterLoopState =
                cur.masterLoopState.copy(
                  phase = MasterLoopPhase.EXECUTE,
                  memberActivities = masterSupervisor.buildMemberActivitySnapshot(cur),
                )
            )
          }

          val memberMap = session.membersSnapshot.associateBy { it.memberId }
          val jobMap = activeMemberJobs.getOrPut(sessionId) { ConcurrentHashMap() }
          coroutineScope {
            val jobs =
              readyBatch.map { task ->
                launch {
                  semaphore.withPermit {
                    val member = task.assignedMemberId?.let { memberMap[it] }
                    if (member == null || !member.enabled) {
                      updateTaskState(sessionId, task.id) { cur ->
                        cur.copy(
                          status = TeamTaskStatus.BLOCKED,
                          errorMessage = "Assigned team member is unavailable or disabled.",
                          updatedAtEpochMs = System.currentTimeMillis(),
                        )
                      }
                      return@withPermit
                    }
                    executeSingleTask(
                      sessionId = sessionId,
                      task = task,
                      member = member,
                      knownSecrets = knownSecrets,
                    )
                  }
                }.also { childJob ->
                  task.assignedMemberId?.let { mId -> jobMap[mId] = childJob }
                }
              }
            jobs.forEach { it.join() }
          }
        }

        session = loadSession(sessionId) ?: break
        if (session.status != TeamSessionStatus.RUNNING) break

        val completedAfterCycle = session.tasks.count { it.status == TeamTaskStatus.COMPLETED }
        if (completedAfterCycle <= completedBeforeCycle && session.tasks.none { !it.status.isTerminal }) {
          noProgressCycles++
        } else {
          noProgressCycles = 0
        }

        // REVIEW -> VERIFY -> REASSESS stage led by Head
        updateSessionState(sessionId) { cur ->
          cur.copy(
            masterLoopState =
              cur.masterLoopState.copy(
                phase = MasterLoopPhase.REVIEW,
                memberActivities = masterSupervisor.buildMemberActivitySnapshot(cur),
              )
          )
        }

        session = loadSession(sessionId) ?: break
        val providers = runCatching { providerService.providers.first() }.getOrDefault(emptyList())
        val unsaved = unsavedBuffersByProject[session.projectId].orEmpty()

        // Enforce Head budget before calling Head review
        val headBudgetDecision =
          resourceCoordinator.checkLimitsBeforeRequest(session, headMember, providers)
        if (headBudgetDecision is PreRequestResourceDecision.LimitReached) {
          pauseForQuotaOrBudget(sessionId, headBudgetDecision.quotaSnapshot, headBudgetDecision.message)
          break
        }

        val outcome =
          masterSupervisor.reviewAndReassessCycle(
            session = session,
            headMember = headMember,
            providers = providers,
            unsavedOverrides = unsaved,
            knownSecrets = knownSecrets,
          )

        session = loadSession(sessionId) ?: break
        val cycleTasks = session.tasks.filter { it.cycleCount == currentCycle }
        val cycleRecord =
          masterSupervisor.buildCycleRecord(
            cycleNumber = currentCycle,
            tasksInCycle = cycleTasks,
            reviewSummary =
              when (outcome) {
                is HeadReassessmentOutcome.Complete -> outcome.summary
                is HeadReassessmentOutcome.ContinueNextCycle -> outcome.summary
                is HeadReassessmentOutcome.PauseForMilestone -> outcome.summary
                is HeadReassessmentOutcome.Blocked -> outcome.summary
                is HeadReassessmentOutcome.HeadFailed -> outcome.errorMessage
              },
            verificationSummary =
              "Debugger=${session.verificationSummary.debuggerPassed ?: "N/A"}, Errors=${session.verificationSummary.diagnosticErrorCount}, FailedTests=${session.verificationSummary.testFailedCount}",
            reassessmentDecision =
              when (outcome) {
                is HeadReassessmentOutcome.Complete -> "COMPLETED"
                is HeadReassessmentOutcome.ContinueNextCycle -> "CONTINUE_NEXT_CYCLE"
                is HeadReassessmentOutcome.PauseForMilestone -> "MILESTONE_REVIEW"
                is HeadReassessmentOutcome.Blocked -> "BLOCKED"
                is HeadReassessmentOutcome.HeadFailed -> "HEAD_FAILED"
              },
            usageSummary = session.usageSummary,
          )

        when (outcome) {
          is HeadReassessmentOutcome.HeadFailed -> {
            val headProv = providers.firstOrNull { it.id == headMember.providerId }
            val headCfg = headProv?.configs?.firstOrNull { it.id == headMember.configId }
            val quotaSnap =
              resourceCoordinator.classifyProviderFailureToQuotaSnapshot(
                provider = headProv,
                config = headCfg,
                modelId = headMember.modelId,
                errorCategory = outcome.category,
                errorMessage = outcome.errorMessage,
                autoResumeEnabled = session.masterLoopState.config.budgetConfig.autoResumeAfterQuotaReset,
              )
            if (quotaSnap != null) {
              pauseForQuotaOrBudget(sessionId, quotaSnap, quotaSnap.statusMessage)
            } else {
              val failedNow = System.currentTimeMillis()
              var failed =
                session.copy(
                  status = TeamSessionStatus.FAILED,
                  wasRunningBeforeExit = false,
                  lastErrorMessage = outcome.errorMessage,
                  completedAtEpochMs = failedNow,
                  masterLoopState =
                    session.masterLoopState.copy(
                      phase = MasterLoopPhase.FAILED,
                      completionStatus = MasterLoopCompletionStatus.FAILED,
                      headUnavailableError = outcome.errorMessage,
                      cycles = session.masterLoopState.cycles + cycleRecord,
                      memberActivities = masterSupervisor.buildMemberActivitySnapshot(session),
                      history =
                        session.masterLoopState.history +
                          masterSupervisor.buildHistoryEvent(
                            cycleNumber = currentCycle,
                            type = MasterLoopHistoryType.TASK_FAILED,
                            title = "Head supervisor review failed",
                            details = outcome.errorMessage,
                            actorLabel = headMember.customName,
                          ),
                    ),
                )
              failed =
                failed.copy(
                  masterLoopState =
                    failed.masterLoopState.copy(
                      completionReport = masterSupervisor.buildCompletionReport(failed),
                    ),
                  finalReport =
                    TeamTaskPlannerAndReportBuilder.buildFinalReport(
                      failed,
                      skippedRolesBySession[sessionId].orEmpty(),
                    ),
                )
              persistSession(failed)
            }
            break
          }

          is HeadReassessmentOutcome.Blocked -> {
            var blocked =
              session.copy(
                status = TeamSessionStatus.BLOCKED,
                wasRunningBeforeExit = false,
                pauseOrStopReason = outcome.summary,
                masterLoopState =
                  session.masterLoopState.copy(
                    phase = MasterLoopPhase.BLOCKED,
                    roadmap = outcome.roadmap,
                    completionStatus = MasterLoopCompletionStatus.BLOCKED,
                    cycles = session.masterLoopState.cycles + cycleRecord,
                    memberActivities = masterSupervisor.buildMemberActivitySnapshot(session),
                    history =
                      session.masterLoopState.history +
                        masterSupervisor.buildHistoryEvent(
                          cycleNumber = currentCycle,
                          type = MasterLoopHistoryType.REVIEW_RESULT,
                          title = "Blocked in Cycle $currentCycle",
                          details = outcome.summary,
                          actorLabel = headMember.customName,
                        ),
                  ),
              )
            blocked =
              blocked.copy(
                masterLoopState =
                  blocked.masterLoopState.copy(
                    completionReport = masterSupervisor.buildCompletionReport(blocked),
                  ),
                finalReport =
                  TeamTaskPlannerAndReportBuilder.buildFinalReport(
                    blocked,
                    skippedRolesBySession[sessionId].orEmpty(),
                  ),
              )
            persistSession(blocked)
            break
          }

          is HeadReassessmentOutcome.PauseForMilestone -> {
            val doneCount = outcome.roadmap.features.count { it.status == RoadmapFeatureStatus.COMPLETED }
            var milestone =
              session.copy(
                status = TeamSessionStatus.AWAITING_MILESTONE_REVIEW,
                wasRunningBeforeExit = false,
                activeCycleCount = currentCycle + 1,
                pauseOrStopReason = outcome.summary,
                masterLoopState =
                  session.masterLoopState.copy(
                    phase = MasterLoopPhase.AWAITING_MILESTONE_REVIEW,
                    roadmap = outcome.roadmap,
                    cycles = session.masterLoopState.cycles + cycleRecord,
                    milestoneAwaitingReview =
                      MasterLoopMilestoneNotice(
                        phaseName = outcome.phaseName,
                        summary = outcome.summary,
                        completedFeatureCount = doneCount,
                        totalFeatureCount = outcome.roadmap.features.size,
                      ),
                    memberActivities = masterSupervisor.buildMemberActivitySnapshot(session),
                    history =
                      session.masterLoopState.history +
                        masterSupervisor.buildHistoryEvent(
                          cycleNumber = currentCycle,
                          type = MasterLoopHistoryType.MILESTONE,
                          title = "Milestone review: ${outcome.phaseName}",
                          details = outcome.summary,
                          actorLabel = headMember.customName,
                        ),
                  ),
              )
            milestone =
              milestone.copy(
                masterLoopState =
                  milestone.masterLoopState.copy(
                    completionReport = masterSupervisor.buildCompletionReport(milestone),
                  ),
              )
            persistSession(milestone)
            break
          }

          is HeadReassessmentOutcome.Complete -> {
            val doneNow = System.currentTimeMillis()
            var completed =
              session.copy(
                status = TeamSessionStatus.COMPLETED,
                wasRunningBeforeExit = false,
                activeLocks = emptyList(),
                completedAtEpochMs = doneNow,
                masterLoopState =
                  session.masterLoopState.copy(
                    phase = MasterLoopPhase.COMPLETED,
                    roadmap = outcome.roadmap,
                    cycles = session.masterLoopState.cycles + cycleRecord,
                    pendingUserInstructions = emptyList(),
                    memberActivities = masterSupervisor.buildMemberActivitySnapshot(session),
                    history =
                      session.masterLoopState.history +
                        masterSupervisor.buildHistoryEvent(
                          cycleNumber = currentCycle,
                          type = MasterLoopHistoryType.REVIEW_RESULT,
                          title = "Master Looping completed all verified goals",
                          details = outcome.summary,
                          actorLabel = headMember.customName,
                        ),
                  ),
                updatedAtEpochMs = doneNow,
              )
            completed =
              completed.copy(
                masterLoopState =
                  completed.masterLoopState.copy(
                    completionStatus = masterSupervisor.evaluateCompletionStatus(completed),
                    completionReport = masterSupervisor.buildCompletionReport(completed),
                  ),
                finalReport =
                  TeamTaskPlannerAndReportBuilder.buildFinalReport(
                    completed,
                    skippedRolesBySession[sessionId].orEmpty(),
                  ),
              )
            persistSession(completed)
            break
          }

          is HeadReassessmentOutcome.ContinueNextCycle -> {
            val nextCycleNum = currentCycle + 1
            val files = projectRepository.getFilesForProject(session.projectId)
            val updatedWithRoadmap =
              session.copy(
                activeCycleCount = nextCycleNum,
                tasks = session.tasks + outcome.followUpTasks,
                masterLoopState =
                  session.masterLoopState.copy(
                    phase = MasterLoopPhase.REASSESS,
                    roadmap = outcome.roadmap,
                    cycles = session.masterLoopState.cycles + cycleRecord,
                    currentPhaseName = "Cycle $nextCycleNum",
                    memberActivities = masterSupervisor.buildMemberActivitySnapshot(session),
                    history =
                      session.masterLoopState.history +
                        masterSupervisor.buildHistoryEvent(
                          cycleNumber = currentCycle,
                          type = MasterLoopHistoryType.REVIEW_RESULT,
                          title = "Cycle $currentCycle verified -> Advancing to Cycle $nextCycleNum",
                          details = outcome.summary,
                          actorLabel = headMember.customName,
                        ),
                  ),
              )
            val nextBatch =
              if (outcome.followUpTasks.isNotEmpty()) emptyList()
              else {
                masterPlanningService.buildCycleTasksForRoadmap(
                  session = updatedWithRoadmap,
                  verificationCoordinator = verificationCoordinator,
                  projectFiles = files,
                  cycleNumber = nextCycleNum,
                )
              }
            if (nextBatch.isEmpty() && outcome.followUpTasks.isEmpty() && noProgressCycles >= 2) {
              var partial =
                updatedWithRoadmap.copy(
                  status = TeamSessionStatus.BLOCKED,
                  wasRunningBeforeExit = false,
                  pauseOrStopReason = "Stopped loop: no remaining actionable tasks made forward progress.",
                )
              partial =
                partial.copy(
                  masterLoopState =
                    partial.masterLoopState.copy(
                      phase = MasterLoopPhase.BLOCKED,
                      completionStatus = masterSupervisor.evaluateCompletionStatus(partial),
                      completionReport = masterSupervisor.buildCompletionReport(partial),
                    ),
                )
              persistSession(partial)
              break
            }
            val nextSession =
              updatedWithRoadmap.copy(
                tasks = updatedWithRoadmap.tasks + nextBatch,
              )
            persistSession(nextSession)
          }
        }
      }
    } catch (ce: CancellationException) {
      val current = loadSession(sessionId)
      if (current != null && current.status == TeamSessionStatus.RUNNING) {
        val paused =
          current.copy(
            status = TeamSessionStatus.PAUSED,
            wasRunningBeforeExit = false,
            pauseOrStopReason = ce.message ?: "Execution paused",
            masterLoopState =
              current.masterLoopState.copy(
                phase = MasterLoopPhase.PAUSED,
                completionStatus = MasterLoopCompletionStatus.PAUSED,
              ),
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        persistSession(paused)
      }
    } catch (e: Exception) {
      val current = loadSession(sessionId)
      if (current != null) {
        val safeMsg = SensitiveDataRedactor.redact(e.message ?: "Master Looping execution failed.")
        val failed =
          current.copy(
            status = TeamSessionStatus.FAILED,
            wasRunningBeforeExit = false,
            lastErrorMessage = safeMsg,
            completedAtEpochMs = System.currentTimeMillis(),
            masterLoopState =
              current.masterLoopState.copy(
                phase = MasterLoopPhase.FAILED,
                completionStatus = MasterLoopCompletionStatus.FAILED,
                headUnavailableError = safeMsg,
              ),
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        persistSession(failed)
      }
    } finally {
      loadSession(sessionId)?.let { cleanupSessionResources(it) }
    }
  }

  private suspend fun promoteReadyTasks(sessionId: String, session: TeamSession): TeamSession? {
    val completedIds = session.tasks.filter { it.status == TeamTaskStatus.COMPLETED }.map { it.id }.toSet()
    val failedOrCancelledIds =
      session.tasks.filter { it.status == TeamTaskStatus.FAILED || it.status == TeamTaskStatus.CANCELLED }.map { it.id }.toSet()

    val promoted =
      session.tasks.map { task ->
        when {
          task.status == TeamTaskStatus.PLANNED && task.dependencyTaskIds.all { it in completedIds } ->
            task.copy(status = TeamTaskStatus.READY, updatedAtEpochMs = System.currentTimeMillis())
          task.status == TeamTaskStatus.PLANNED && task.dependencyTaskIds.any { it in failedOrCancelledIds } ->
            task.copy(
              status = TeamTaskStatus.BLOCKED,
              errorMessage = "Blocked because a dependency task failed or was cancelled.",
              updatedAtEpochMs = System.currentTimeMillis(),
            )
          else -> task
        }
      }
    return if (promoted != session.tasks) {
      session.copy(tasks = promoted, updatedAtEpochMs = System.currentTimeMillis()).also {
        persistSession(it)
      }
    } else null
  }

  private suspend fun executeSingleTask(
    sessionId: String,
    task: TeamTask,
    member: TeamMemberConfig,
    knownSecrets: List<String>,
  ) {
    var session = loadSession(sessionId) ?: return
    val policy = session.executionPolicy
    val providersSnapshot = runCatching { providerService.providers.first() }.getOrDefault(emptyList())

    if (session.isMasterLooping) {
      val resDecision = resourceCoordinator.checkLimitsBeforeRequest(session, member, providersSnapshot)
      if (resDecision is PreRequestResourceDecision.LimitReached) {
        pauseForQuotaOrBudget(sessionId, resDecision.quotaSnapshot, resDecision.message)
        return
      }
    } else {
      val budgetStop =
        budgetCoordinator.checkBudgetBeforeRequest(member, session.usageSummary, policy)
      if (budgetStop != null) {
        pauseSession(sessionId, budgetStop)
        return
      }
    }

    val startedNow = System.currentTimeMillis()
    updateTaskState(sessionId, task.id) {
      it.copy(
        status = TeamTaskStatus.IN_PROGRESS,
        startedAtEpochMs = it.startedAtEpochMs ?: startedNow,
        attemptCount = it.attemptCount + 1,
        updatedAtEpochMs = startedNow,
      )
    }

    updateSessionState(sessionId) { cur ->
      cur.copy(
        messages =
          cur.messages +
            TeamInternalMessage(
              id = newMessageId(),
              sessionId = sessionId,
              taskId = task.id,
              type = TeamInternalMessageType.TASK_ASSIGNMENT,
              fromMemberId = cur.headMemberId ?: "oasis_head",
              fromMemberName = cur.headModeLabel,
              fromRole = TeamRole.HEAD,
              toMemberId = member.memberId,
              toMemberName = member.customName,
              summary = "Started [${task.requiredRole.shortLabel}] '${task.title}'",
              referencedFiles = task.relevantFiles,
              timestampEpochMs = startedNow,
            ),
        usageSummary =
          budgetCoordinator.markMemberStatus(
            cur.usageSummary,
            member,
            "Running ${task.requiredRole.shortLabel}: ${task.title.take(40)}",
          ),
      )
    }

    val motherId = motherAgentIdFor(member)
    markMotherStateIfActive(motherId, MotherActivityState.WAITING, "${member.customName}: ${task.title}")

    val unsaved = unsavedBuffersByProject[session.projectId].orEmpty()
    var acquiredHashes = emptyMap<String, String>()
    if (member.canEditFiles && task.requiredRole.defaultCanEditFiles && task.relevantFiles.isNotEmpty()) {
      session = loadSession(sessionId) ?: return
      when (val lockRes = fileCoordinator.acquireFileLocks(session, member, task.id, task.relevantFiles, unsaved)) {
        is FileLockAcquireResult.Acquired -> {
          acquiredHashes = lockRes.baseHashes
          persistSession(lockRes.session)
        }
        is FileLockAcquireResult.LockedByTeammate -> {
          updateTaskState(sessionId, task.id) {
            it.copy(
              status = TeamTaskStatus.BLOCKED,
              errorMessage = lockRes.reason,
              updatedAtEpochMs = System.currentTimeMillis(),
            )
          }
          updateSessionState(sessionId) { cur ->
            cur.copy(
              messages =
                cur.messages +
                  TeamInternalMessage(
                    id = newMessageId(),
                    sessionId = sessionId,
                    taskId = task.id,
                    type = TeamInternalMessageType.BLOCKER_REPORT,
                    fromMemberId = member.memberId,
                    fromMemberName = member.customName,
                    fromRole = task.requiredRole,
                    summary = lockRes.reason,
                    timestampEpochMs = System.currentTimeMillis(),
                  ),
            )
          }
          return
        }
      }
    }

    try {
      val gateway =
        ProjectWorkspaceFileGateway(
          projectId = session.projectId,
          projectRepository = projectRepository,
          fileService = fileService,
          permissionEngine = permissionEngine,
          auditLogger = auditLogger,
          callerPrincipal = member.toCallerPrincipal(),
        )
      val configSnap =
        (gateway.inspectProjectConfig() as? ProjectOperationResult.Success)?.data ?: return
      val allFiles =
        (gateway.listAllFiles() as? ProjectOperationResult.Success)?.data ?: emptyList()

      val providers = providerService.providers.first()
      var activeProvider = providers.firstOrNull { it.id == member.providerId }
      var activeConfig =
        activeProvider?.configs?.firstOrNull { it.id == member.configId }
          ?: providers.flatMap { it.configs }.firstOrNull { it.id == member.configId }
      var activeModel = budgetCoordinator.resolveConfiguredModel(providers, member)
      var activeKey =
        activeConfig?.let { ModelRoutingEngine.selectHealthyKeyForConfig(it, emptySet()).key }

      if (activeConfig == null || activeProvider == null) {
        updateTaskState(sessionId, task.id) {
          it.copy(
            status = TeamTaskStatus.FAILED,
            errorMessage = "Configured provider or config (${member.providerName}) was not found.",
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        }
        return
      }

      var stepTools: List<ProviderToolSpec>
      val stagedToolChanges = linkedMapOf<String, PreparedFileChangeInput>()
      val liveLoopMsgs = mutableListOf<ProviderChatMessage>()
      var finalReply = ""
      var lastFailoverHop: FailoverHopRecord? = null
      var retriesUsed = 0
      var mcpCallsMade = 0
      val executedMcpTools = mutableListOf<String>()
      var latestSkillPlan: SkillProgressiveContextPlan? = null
      var forceAggressiveCompression = false

      for (step in 1..3) {
        currentCoroutineContext().ensureActive()
        session = loadSession(sessionId) ?: return
        if (session.status != TeamSessionStatus.RUNNING) return

        val budgetStopLoop =
          if (session.isMasterLooping) {
            val dec = resourceCoordinator.checkLimitsBeforeRequest(session, member, providers)
            if (dec is PreRequestResourceDecision.LimitReached) {
              pauseForQuotaOrBudget(sessionId, dec.quotaSnapshot, dec.message)
              return
            }
            null
          } else {
            budgetCoordinator.checkBudgetBeforeRequest(member, session.usageSummary, policy)
          }
        if (budgetStopLoop != null) {
          pauseSession(sessionId, budgetStopLoop)
          return
        }

        val currentModelId = activeModel?.modelId ?: member.modelId
        val currentModelName = activeModel?.displayName ?: member.modelDisplayName
        val currentAdapterType = activeConfig?.adapterType ?: ProviderAdapterType.OPENAI_CHAT_COMPLETIONS
        val currentCaps = activeModel?.capabilities?.toSet().orEmpty()
        val nativeToolsEnabled =
          currentAdapterType.supportsNativeToolCalling &&
            (currentCaps.isEmpty() || ModelCapability.TOOLS in currentCaps)

        // Strict isolation in Master Looping: pass task brief/description to non-Head instead of raw userPrompt
        val skillPromptInput =
          if (session.isMasterLooping && task.requiredRole != TeamRole.HEAD) {
            "${task.headGeneratedBrief ?: task.title}\n${task.description}"
          } else {
            "${session.userPrompt}\n${task.description}"
          }

        val skillPlan =
          skillActivationEngine?.planContextForAgent(
            projectId = session.projectId,
            projectConfig = configSnap,
            userPrompt = skillPromptInput,
            taskType =
              if (task.requiredRole.isVerificationRole) WorkspaceTaskType.BUG_DEBUGGING
              else WorkspaceTaskType.CODE_GENERATION,
            teamId = session.teamId,
            memberId = member.memberId,
            teamRole = task.requiredRole,
            providerName = activeProvider?.name ?: member.providerName,
            adapterType = currentAdapterType,
            modelId = currentModelId,
            modelCapabilities = currentCaps,
            configuredContextWindowTokens = activeModel?.contextWindowTokens,
            nativeToolsEnabled = nativeToolsEnabled,
            registeredTools = toolGateway.registeredToolNames(),
            connectedMcpIntegrations = toolGateway.listConnectedMcpIntegrationIds(session.projectId),
            memberMcpAllowed = member.canUseMcp,
            memberAllowedMcpIds = member.allowedMcpIntegrationIds,
            knownSecrets = knownSecrets,
          )
        latestSkillPlan = skillPlan

        stepTools =
          if (nativeToolsEnabled) {
            buildScopedMemberTools(
              projectId = session.projectId,
              member = member,
              role = task.requiredRole,
              includeSkillTools = skillPlan != null && skillPlan.exposedCatalogSkillIds.isNotEmpty(),
              includeSkillScriptTool = skillPlan?.scriptExecutionNotices?.isNotEmpty() == true,
            )
          } else {
            emptyList()
          }

        val activeSkillSlugs =
          skillPlan?.activations
            ?.filter { it.skillId in skillPlan.activatedSkillIds }
            ?.map { it.skillSlug }
            .orEmpty()

        var fitted =
          budgetCoordinator.buildMemberTaskPayload(
            config = configSnap,
            allFiles = allFiles,
            unsavedOverrides = unsaved,
            member = member,
            roleForTask = task.requiredRole,
            task = task,
            session = session,
            liveLoopMessages = liveLoopMsgs,
            tools = stepTools,
            modelId = currentModelId,
            modelDisplayName = currentModelName,
            configuredContextWindowTokens = activeModel?.contextWindowTokens,
            aggressiveCompression = forceAggressiveCompression,
            skillsCatalogText = skillPlan?.metadataCatalogText.orEmpty(),
            activeSkillsText = skillPlan?.activeInstructionsText.orEmpty(),
            activeSkillSlugs = activeSkillSlugs,
          )

        // Context exhaustion & checkpointing in Master Looping
        if (session.isMasterLooping &&
          resourceCoordinator.isApproachingContextCeiling(fitted.breakdown, session.masterLoopState.config.budgetConfig) &&
          !forceAggressiveCompression
        ) {
          forceAggressiveCompression = true
          liveLoopMsgs.clear()
          val checkpoint =
            resourceCoordinator.buildContextCheckpoint(
              session = session,
              member = member,
              task = task,
              utilizationFraction = fitted.breakdown.utilizationFraction,
              reason = "Threshold ${(session.masterLoopState.config.budgetConfig.maxContextUsageFraction * 100).toInt()}% reached (${fitted.breakdown.totalRequiredTokens}/${fitted.breakdown.modelContextLimit} tokens).",
            )
          updateSessionState(sessionId) { cur ->
            cur.copy(
              masterLoopState =
                cur.masterLoopState.copy(
                  contextCheckpoints = (cur.masterLoopState.contextCheckpoints + checkpoint).takeLast(20),
                  history =
                    cur.masterLoopState.history +
                      masterSupervisor.buildHistoryEvent(
                        cycleNumber = cur.activeCycleCount,
                        type = MasterLoopHistoryType.CONTEXT_CHECKPOINT,
                        title = "Context checkpoint saved for ${member.customName}",
                        details = checkpoint.summarizedWork,
                        actorLabel = member.customName,
                      ),
                ),
            )
          }
          session = loadSession(sessionId) ?: return
          fitted =
            budgetCoordinator.buildMemberTaskPayload(
              config = configSnap,
              allFiles = allFiles,
              unsavedOverrides = unsaved,
              member = member,
              roleForTask = task.requiredRole,
              task = task,
              session = session,
              liveLoopMessages = emptyList(),
              tools = stepTools,
              modelId = currentModelId,
              modelDisplayName = currentModelName,
              configuredContextWindowTokens = activeModel?.contextWindowTokens,
              aggressiveCompression = true,
              skillsCatalogText = skillPlan?.metadataCatalogText.orEmpty(),
              activeSkillsText = skillPlan?.activeInstructionsText.orEmpty(),
              activeSkillSlugs = activeSkillSlugs,
            )
        }

        if (fitted.breakdown.exceedsLimit) {
          val msg =
            "Blocked pre-flight: context requires ${fitted.breakdown.totalRequiredTokens} tokens, exceeding $currentModelName's ${fitted.breakdown.modelContextLimit} token window."
          if (session.isMasterLooping) {
            val ckpt =
              resourceCoordinator.buildContextCheckpoint(
                session = session,
                member = member,
                task = task,
                utilizationFraction = fitted.breakdown.utilizationFraction,
                reason = msg,
              )
            updateSessionState(sessionId) { cur ->
              cur.copy(
                masterLoopState =
                  cur.masterLoopState.copy(
                    contextCheckpoints = (cur.masterLoopState.contextCheckpoints + ckpt).takeLast(20),
                  ),
              )
            }
          }
          updateTaskState(sessionId, task.id) {
            it.copy(status = TeamTaskStatus.FAILED, errorMessage = msg, updatedAtEpochMs = System.currentTimeMillis())
          }
          return
        }

        val messagesForCall = if (liveLoopMsgs.isEmpty()) fitted.conversationMessages else liveLoopMsgs
        val promptChars = fitted.systemPrompt.length + messagesForCall.sumOf { it.content.length }
        val stepResult =
          executeWithFailover(
            member = member,
            providers = providers,
            initialProvider = activeProvider!!,
            initialConfig = activeConfig!!,
            initialModelId = currentModelId,
            initialKeyId = activeKey?.id,
            systemPrompt = fitted.systemPrompt,
            messages = messagesForCall,
            tools = stepTools,
            policy = policy,
            masterLoopBudget = if (session.isMasterLooping) session.masterLoopState.config.budgetConfig else null,
            onSwitched = { newProv, newCfg, newModId, newKeyId, hop ->
              activeProvider = newProv
              activeConfig = newCfg
              activeModel = newProv.models.firstOrNull { it.configId == newCfg.id && it.modelId == newModId }
              activeKey = newCfg.apiKeys.firstOrNull { it.id == newKeyId }
              lastFailoverHop = hop
              retriesUsed++
            },
          )

        val completionChars = stepResult.replyText.length + stepResult.toolCalls.sumOf { it.argumentsJson.length }
        var stepCostDelta = 0.0
        updateSessionState(sessionId) { cur ->
          val prevUsd = cur.usageSummary.estimatedCostUsd ?: 0.0
          val nextUsage =
            budgetCoordinator.recordMemberUsage(
              summary = cur.usageSummary,
              member = member,
              modelMeta = activeModel,
              providerUsage = stepResult.usage,
              promptChars = promptChars,
              completionChars = completionChars,
              succeeded = stepResult.success,
              retryDelta = retriesUsed,
              mcpCallDelta = mcpCallsMade,
              budgetBreakdown = fitted.breakdown,
              failoverHop = lastFailoverHop,
              statusMessage = if (stepResult.success) "Completed step $step" else "Error: ${stepResult.errorMessage}",
              activeModelIdOverride = activeModel?.modelId ?: member.modelId,
              activeModelNameOverride = activeModel?.displayName ?: member.modelDisplayName,
              activeProviderNameOverride = activeProvider?.name ?: member.providerName,
            )
          val newUsd = nextUsage.estimatedCostUsd ?: 0.0
          stepCostDelta = (newUsd - prevUsd).coerceAtLeast(0.0)
          cur.copy(
            usageSummary = nextUsage,
            masterLoopState =
              if (cur.isMasterLooping) {
                cur.masterLoopState.copy(
                  currentCycleSpendUsd = cur.masterLoopState.currentCycleSpendUsd + stepCostDelta,
                  dailySpendUsd = cur.masterLoopState.dailySpendUsd + stepCostDelta,
                  monthlySpendUsd = cur.masterLoopState.monthlySpendUsd + stepCostDelta,
                )
              } else cur.masterLoopState,
          )
        }
        lastFailoverHop = null
        retriesUsed = 0
        mcpCallsMade = 0

        if (!stepResult.success) {
          val safeErr = SensitiveDataRedactor.redact(stepResult.errorMessage ?: "Model call failed.", knownSecrets)
          if (session.isMasterLooping) {
            val latestSession = loadSession(sessionId)
            val quotaSnap =
              resourceCoordinator.classifyProviderFailureToQuotaSnapshot(
                provider = activeProvider,
                config = activeConfig,
                modelId = activeModel?.modelId ?: member.modelId,
                errorCategory = stepResult.errorCategory,
                errorMessage = safeErr,
                autoResumeEnabled = latestSession?.masterLoopState?.config?.budgetConfig?.autoResumeAfterQuotaReset == true,
              )
            if (quotaSnap != null && quotaSnap.limitKind != ResourceLimitKind.CONTEXT_WINDOW_EXHAUSTION) {
              pauseForQuotaOrBudget(sessionId, quotaSnap, quotaSnap.statusMessage)
              return
            }
          }
          updateTaskState(sessionId, task.id) {
            it.copy(
              status = TeamTaskStatus.FAILED,
              errorMessage = safeErr,
              retryCount = it.retryCount + 1,
              updatedAtEpochMs = System.currentTimeMillis(),
            )
          }
          markMotherStateIfActive(motherId, MotherActivityState.ERROR, safeErr, safeErr)
          return
        }

        finalReply = stepResult.replyText
        if (stepResult.toolCalls.isEmpty()) break

        if (liveLoopMsgs.isEmpty()) {
          liveLoopMsgs.addAll(fitted.conversationMessages)
        }
        liveLoopMsgs +=
          ProviderChatMessage(
            role = "assistant",
            content = stepResult.replyText,
            toolCalls = stepResult.toolCalls,
          )

        for (tc in stepResult.toolCalls) {
          val isMcpCall = tc.name.startsWith("mcp__")
          if (isMcpCall) {
            mcpCallsMade++
            executedMcpTools += tc.name
          }
          val gatewayOutcome =
            toolGateway.executeTool(
              call = tc,
              context =
                ToolExecutionContext(
                  projectId = session.projectId,
                  principal = member.toCallerPrincipal(),
                  gateway = gateway,
                  unsavedOverrides = unsaved,
                  stagedChanges = stagedToolChanges,
                  knownSecrets = knownSecrets,
                ),
            )
          liveLoopMsgs +=
            ProviderChatMessage(
              role = "tool",
              content = gatewayOutcome.resultJson,
              toolCallId = tc.id,
              toolName = tc.name,
            )
        }
      }

      if (skillActivationEngine != null && latestSkillPlan != null) {
        skillActivationEngine.recordPlanTelemetry(
          plan = latestSkillPlan,
          projectId = session.projectId,
          teamSessionId = session.id,
          agentId = member.memberId,
          agentLabel = "${member.customName} (${task.requiredRole.shortLabel})",
          modelId = activeModel?.modelId ?: member.modelId,
          providerName = activeProvider?.name ?: member.providerName,
          taskSummary = task.title,
          mcpToolsUsed = executedMcpTools.distinct(),
          knownSecrets = knownSecrets,
        )
      }

      if (member.canEditFiles) {
        val parsed = ProjectAiCodingHelper.parseResponse(finalReply)
        parsed.proposedChanges.forEach { prop ->
          if (!stagedToolChanges.containsKey(prop.path) && !SecretFilePolicy.isSecretFilePath(prop.path)) {
            val exists = allFiles.any { it.path == prop.path && !it.isDirectory }
            stagedToolChanges[prop.path] =
              PreparedFileChangeInput(
                path = prop.path,
                operation = if (exists) ChangeOperationType.MODIFY else ChangeOperationType.CREATE,
                proposedContent = prop.content,
              )
          }
        }
      }

      var stagedChangeSetId: String? = null
      if (stagedToolChanges.isNotEmpty() && member.canEditFiles) {
        session = loadSession(sessionId) ?: return
        val stageRes =
          fileCoordinator.stageMemberChangesWithConflictCheck(
            session = session,
            projectId = session.projectId,
            member = member,
            task = task,
            inputs = stagedToolChanges.values.toList(),
            summary = task.title,
            baseHashes = acquiredHashes,
            unsavedEditorFiles = unsaved,
          )
        persistSession(stageRes.session)
        stagedChangeSetId = stageRes.changeSet?.id
        if (stageRes.conflicts.isNotEmpty()) {
          updateSessionState(sessionId) { cur ->
            cur.copy(
              messages =
                cur.messages +
                  TeamInternalMessage(
                    id = newMessageId(),
                    sessionId = sessionId,
                    taskId = task.id,
                    type = TeamInternalMessageType.BLOCKER_REPORT,
                    fromMemberId = member.memberId,
                    fromMemberName = member.customName,
                    fromRole = task.requiredRole,
                    summary = "Conflict blocked silent overwrite on ${stageRes.conflicts.joinToString(", ") { it.path }}",
                    referencedFiles = stageRes.conflicts.map { it.path },
                    timestampEpochMs = System.currentTimeMillis(),
                  ),
            )
          }
        }
      }

      val completedNow = System.currentTimeMillis()
      val updatedFilePaths = (task.relevantFiles + stagedToolChanges.keys).distinct()

      when (task.requiredRole) {
        TeamRole.PLANNER -> {
          val planHints = TeamTaskPlannerAndReportBuilder.parsePlannerTasksHint(finalReply)
          updateTaskState(sessionId, task.id) {
            it.copy(
              status = TeamTaskStatus.COMPLETED,
              completionEvidence = finalReply.take(800),
              completedAtEpochMs = completedNow,
              updatedAtEpochMs = completedNow,
            )
          }
          if (planHints.isNotEmpty()) {
            updateSessionState(sessionId) { cur ->
              cur.copy(
                decisions =
                  cur.decisions +
                    TeamDecisionRecord(
                      id = "tdec_${UUID.randomUUID().toString().take(8)}",
                      sessionId = sessionId,
                      actorMemberId = member.memberId,
                      actorLabel = member.customName,
                      decisionTitle = "Planner decomposed ${planHints.size} workstream(s)",
                      rationale = planHints.joinToString("; ") { it.first }.take(280),
                      timestampEpochMs = completedNow,
                    ),
              )
            }
          }
        }

        TeamRole.DEBUGGER,
        TeamRole.TESTER,
        TeamRole.PENTESTER -> {
          val autoChecks =
            verificationCoordinator.runWorkspaceDiagnosticsAndTests(
              projectId = session.projectId,
              unsavedOverrides = unsaved,
              knownSecrets = knownSecrets,
            )
          val passed =
            verificationCoordinator.parseVerificationVerdict(
              replyText = finalReply,
              automatedErrorsCount = autoChecks?.errorIssues?.size ?: 0,
              automatedFailedTestsCount = autoChecks?.testReport?.failedCount ?: 0,
            )
          val finding =
            verificationCoordinator.buildFinding(
              task = task,
              reviewer = member,
              role = task.requiredRole,
              passed = passed,
              replyText = finalReply,
              automatedChecks = autoChecks,
            )

          updateTaskState(sessionId, task.id) {
            it.copy(
              status = TeamTaskStatus.COMPLETED,
              completionEvidence = finalReply.take(800),
              verificationSummary = finding.summary,
              completedAtEpochMs = completedNow,
              updatedAtEpochMs = completedNow,
            )
          }

          updateSessionState(sessionId) { cur ->
            val producerIds =
              cur.tasks
                .filter { it.requiredRole == TeamRole.IMPLEMENTER || it.requiredRole == TeamRole.POLISHER }
                .mapNotNull { it.assignedMemberId }
                .toSet()
            val allFindings = cur.verificationSummary.findings + finding
            val isIndependent =
              verificationCoordinator.isIndependentPeer(member.memberId, producerIds)
            val nextSummary =
              verificationCoordinator.summarizeVerification(
                implementerCompleted = cur.tasks.any { it.requiredRole == TeamRole.IMPLEMENTER && it.status == TeamTaskStatus.COMPLETED },
                polisherApplied = cur.tasks.any { it.requiredRole == TeamRole.POLISHER && it.status == TeamTaskStatus.COMPLETED },
                findings = allFindings,
                automatedChecks = autoChecks,
                independentPeerVerification = cur.verificationSummary.independentPeerVerification || isIndependent,
                unresolvedConflictCount = cur.pendingConflictCount,
              )

            val shouldSpawnFixCycle =
              !passed &&
                cur.activeCycleCount < cur.executionPolicy.maxOrchestrationCycles &&
                cur.membersSnapshot.any { it.enabled && TeamRole.IMPLEMENTER in it.roles && it.modelId.isNotBlank() }

            val extraTasks =
              if (shouldSpawnFixCycle) {
                val implMember = cur.membersSnapshot.first { it.enabled && TeamRole.IMPLEMENTER in it.roles && it.modelId.isNotBlank() }
                val fixTask =
                  TeamTask(
                    id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                    sessionId = sessionId,
                    projectId = cur.projectId,
                    orderIndex = cur.tasks.size,
                    title = "Fix ${task.requiredRole.shortLabel} findings (Cycle ${cur.activeCycleCount + 1})",
                    description = "Address verified issue(s) reported by ${member.customName}: ${finding.summary}",
                    assignedMemberId = implMember.memberId,
                    requiredRole = TeamRole.IMPLEMENTER,
                    priority = TeamTaskPriority.CRITICAL,
                    status = TeamTaskStatus.READY,
                    relevantFiles = updatedFilePaths,
                    cycleCount = if (cur.isMasterLooping) cur.activeCycleCount else cur.activeCycleCount + 1,
                    featureId = task.featureId,
                    headGeneratedBrief =
                      if (cur.isMasterLooping) "HEAD FIX BRIEF: Remediate verified finding: ${finding.summary}" else null,
                    createdAtEpochMs = completedNow,
                    updatedAtEpochMs = completedNow,
                  )
                val reverifyTask =
                  TeamTask(
                    id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                    sessionId = sessionId,
                    projectId = cur.projectId,
                    orderIndex = cur.tasks.size + 1,
                    title = "Re-verify fix (${task.requiredRole.shortLabel})",
                    description = "Independently re-verify remediation from cycle ${cur.activeCycleCount + 1}.",
                    assignedMemberId = member.memberId,
                    requiredRole = task.requiredRole,
                    priority = TeamTaskPriority.CRITICAL,
                    dependencyTaskIds = listOf(fixTask.id),
                    status = TeamTaskStatus.PLANNED,
                    relevantFiles = updatedFilePaths,
                    cycleCount = if (cur.isMasterLooping) cur.activeCycleCount else cur.activeCycleCount + 1,
                    featureId = task.featureId,
                    headGeneratedBrief =
                      if (cur.isMasterLooping) "HEAD REVERIFY BRIEF: Independently verify remediation of: ${finding.summary}" else null,
                    createdAtEpochMs = completedNow,
                    updatedAtEpochMs = completedNow,
                  )
                listOf(fixTask, reverifyTask)
              } else emptyList()

            cur.copy(
              activeCycleCount = if (!cur.isMasterLooping && extraTasks.isNotEmpty()) cur.activeCycleCount + 1 else cur.activeCycleCount,
              tasks = cur.tasks + extraTasks,
              verificationSummary = nextSummary,
              messages =
                cur.messages +
                  TeamInternalMessage(
                    id = newMessageId(),
                    sessionId = sessionId,
                    taskId = task.id,
                    type = TeamInternalMessageType.VERIFICATION_RESULT,
                    fromMemberId = member.memberId,
                    fromMemberName = member.customName,
                    fromRole = task.requiredRole,
                    summary = "${task.requiredRole.shortLabel}: ${if (passed) "PASSED" else "FAILED"} — ${finding.summary}",
                    details = finding.details.take(400),
                    referencedFiles = updatedFilePaths,
                    timestampEpochMs = completedNow,
                  ),
            )
          }
        }

        else -> {
          updateTaskState(sessionId, task.id) {
            it.copy(
              status = TeamTaskStatus.COMPLETED,
              relevantFiles = updatedFilePaths,
              stagedChangeSetId = stagedChangeSetId ?: it.stagedChangeSetId,
              completionEvidence = finalReply.take(800).ifBlank { "Task completed." },
              completedAtEpochMs = completedNow,
              updatedAtEpochMs = completedNow,
            )
          }
          updateSessionState(sessionId) { cur ->
            val msgType =
              if (stagedChangeSetId != null) TeamInternalMessageType.CODE_CHANGE_NOTIFICATION
              else TeamInternalMessageType.TASK_COMPLETION
            cur.copy(
              verificationSummary =
                cur.verificationSummary.copy(
                  implementerCompleted = cur.verificationSummary.implementerCompleted || task.requiredRole == TeamRole.IMPLEMENTER,
                  polisherApplied = cur.verificationSummary.polisherApplied || task.requiredRole == TeamRole.POLISHER,
                ),
              messages =
                cur.messages +
                  TeamInternalMessage(
                    id = newMessageId(),
                    sessionId = sessionId,
                    taskId = task.id,
                    type = msgType,
                    fromMemberId = member.memberId,
                    fromMemberName = member.customName,
                    fromRole = task.requiredRole,
                    summary = "${member.customName} finished '${task.title}'",
                    details = finalReply.take(360),
                    referencedFiles = updatedFilePaths,
                    timestampEpochMs = completedNow,
                  ),
            )
          }
        }
      }
      markMotherStateIfActive(motherId, MotherActivityState.IDLE, "${member.customName} finished ${task.requiredRole.shortLabel}")
    } finally {
      updateSessionState(sessionId) { cur ->
        fileCoordinator.releaseLocksForMemberOrTask(cur, taskId = task.id)
      }
    }
  }

  private suspend fun executeWithFailover(
    member: TeamMemberConfig,
    providers: List<AIProvider>,
    initialProvider: AIProvider,
    initialConfig: ProviderApiConfig,
    initialModelId: String,
    initialKeyId: String?,
    systemPrompt: String,
    messages: List<ProviderChatMessage>,
    tools: List<ProviderToolSpec>,
    policy: TeamExecutionPolicy,
    masterLoopBudget: MasterLoopBudgetConfig? = null,
    onSwitched: (
      AIProvider,
      ProviderApiConfig,
      String,
      String?,
      FailoverHopRecord,
    ) -> Unit,
  ): ProviderChatResult {
    var result =
      providerService.streamProjectChat(
        configId = initialConfig.id,
        modelId = initialModelId,
        systemPrompt = systemPrompt,
        messages = messages,
        tools = tools,
        preferStreaming = false,
        apiKeyId = initialKeyId,
      )

    if (result.success || !policy.allowFailoverAcrossConfigs) {
      return result
    }

    val errCat = result.errorCategory ?: ProviderErrorCategory.UNKNOWN
    if (errCat == ProviderErrorCategory.VALIDATION || errCat == ProviderErrorCategory.UNSUPPORTED_PROTOCOL) {
      return result
    }

    val originalModel =
      initialProvider.models.firstOrNull { it.configId == initialConfig.id && it.modelId == initialModelId }
    val originalMaxCost =
      (originalModel?.inputCostPer1MTokensUsd ?: 0.0) + (originalModel?.outputCostPer1MTokensUsd ?: 0.0)

    val fallbackCandidates =
      providers
        .filter { it.enabled }
        .flatMap { prov ->
          prov.configs
            .filter { it.enabled && it.id != initialConfig.id }
            .flatMap { cfg ->
              prov.models
                .filter { it.configId == cfg.id && it.enabled }
                .map { mod -> Triple(prov, cfg, mod) }
            }
        }
        .filter { (candProv, candCfg, candMod) ->
          val candCost = (candMod.inputCostPer1MTokensUsd ?: 0.0) + (candMod.outputCostPer1MTokensUsd ?: 0.0)
          val policyOk =
            if (!policy.allowFailoverToLowerOrEqualCostOnly || originalMaxCost <= 0.0) true
            else candCost <= originalMaxCost
          val budgetOk =
            masterLoopBudget == null ||
              resourceCoordinator.isModelAllowedByBudget(
                budget = masterLoopBudget,
                providerId = candProv.id,
                configId = candCfg.id,
                modelId = candMod.modelId,
                modelCost = candCost,
                originalMaxCost = originalMaxCost,
              )
          policyOk && budgetOk
        }
        .take(policy.maxRetries.coerceIn(1, 3))

    for ((fbProv, fbCfg, fbMod) in fallbackCandidates) {
      val fbKey = ModelRoutingEngine.selectHealthyKeyForConfig(fbCfg, emptySet()).key
      val hop =
        FailoverHopRecord(
          fromProviderName = initialProvider.name,
          fromConfigId = initialConfig.id,
          fromModelId = initialModelId,
          fromKeyLabel = initialConfig.apiKeys.firstOrNull { it.id == initialKeyId }?.label,
          errorCategory = errCat,
          errorMessage = result.errorMessage ?: "Failed",
          toProviderName = fbProv.name,
          toConfigId = fbCfg.id,
          toModelId = fbMod.modelId,
          toKeyLabel = fbKey?.label,
          reason = "${member.customName} failover on ${errCat.name}",
        )
      onSwitched(fbProv, fbCfg, fbMod.modelId, fbKey?.id, hop)
      result =
        providerService.streamProjectChat(
          configId = fbCfg.id,
          modelId = fbMod.modelId,
          systemPrompt = systemPrompt,
          messages = messages,
          tools = tools,
          preferStreaming = false,
          apiKeyId = fbKey?.id,
        )
      if (result.success) break
    }
    return result
  }

  private fun buildScopedMemberTools(
    projectId: String,
    member: TeamMemberConfig,
    role: TeamRole,
    includeSkillTools: Boolean = false,
    includeSkillScriptTool: Boolean = false,
  ): List<ProviderToolSpec> {
    val allBuiltin = WorkspaceAiOrchestrator.defaultToolSpecs()
    val canEdit = member.canEditFiles && (role.defaultCanEditFiles || role == TeamRole.PLANNER || role == TeamRole.HEAD)
    val workspaceTools =
      allBuiltin.filter { spec ->
        spec.name in setOf("inspect_project", "list_files", "read_file") || canEdit
      }
    val mcpTools =
      toolGateway.listMcpToolSpecsFiltered(
        projectId = projectId,
        allowMcp = member.canUseMcp,
        allowMother = member.canUseMother,
        allowedIntegrationIds = member.allowedMcpIntegrationIds,
        maxTools = 16,
      )
    val skillTools =
      if (includeSkillTools) {
        SkillToolRegistrar.skillToolSpecs(includeScriptTool = includeSkillScriptTool)
          .filter { toolGateway.isToolRegistered(it.name) }
      } else {
        emptyList()
      }
    return workspaceTools + mcpTools + skillTools
  }

  private suspend fun grantTeamPermissions(session: TeamSession) {
    session.membersSnapshot.filter { it.enabled }.forEach { member ->
      permissionEngine.grantPermission(
        principalType = CallerPrincipalType.TEAM_MEMBER,
        principalId = member.memberId,
        capability = OasisCapability.READ_PROJECT_FILES,
        scopeProjectId = session.projectId,
        level = PermissionDecisionLevel.ALLOW,
        note = "Team session ${session.id}",
      )
      if (member.canEditFiles) {
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.TEAM_MEMBER,
          principalId = member.memberId,
          capability = OasisCapability.CREATE_PROJECT_FILES,
          scopeProjectId = session.projectId,
          level = PermissionDecisionLevel.ALLOW,
          note = "Team session ${session.id}",
        )
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.TEAM_MEMBER,
          principalId = member.memberId,
          capability = OasisCapability.MODIFY_PROJECT_FILES,
          scopeProjectId = session.projectId,
          level = PermissionDecisionLevel.ALLOW,
          note = "Team session ${session.id}",
        )
      }
      if (member.canUseMcp) {
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.TEAM_MEMBER,
          principalId = member.memberId,
          capability = OasisCapability.ACCESS_MCP_TOOLS,
          scopeProjectId = session.projectId,
          level = PermissionDecisionLevel.ASK_EVERY_TIME,
          note = "Team MCP access requires user approval (${session.id})",
        )
      }
      if (member.canUseMother) {
        permissionEngine.grantPermission(
          principalType = CallerPrincipalType.TEAM_MEMBER,
          principalId = member.memberId,
          capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
          scopeProjectId = session.projectId,
          level = PermissionDecisionLevel.ASK_EVERY_TIME,
          note = "Team Mother interaction requires approval (${session.id})",
        )
      }
      permissionEngine.grantPermission(
        principalType = CallerPrincipalType.TEAM_MEMBER,
        principalId = member.memberId,
        capability = OasisCapability.READ_ENV_VARIABLES,
        scopeProjectId = session.projectId,
        level = PermissionDecisionLevel.DENY,
        note = "Team members never read raw secrets",
      )
    }
  }

  private suspend fun revokePermissionsForMember(projectId: String, member: TeamMemberConfig) {
    val grants =
      permissionEngine.getGrants().filter {
        it.principalType == CallerPrincipalType.TEAM_MEMBER &&
          it.principalId == member.memberId &&
          it.scopeProjectId == projectId
      }
    grants.forEach { permissionEngine.revokePermission(it.id) }
  }

  private suspend fun registerMotherCursorsIfEnabled(session: TeamSession) {
    if (!session.executionPolicy.enableMotherCursors) return
    val motherStatus = motherManager.session.value.status
    val anyMotherCapable = session.membersSnapshot.any { it.enabled && it.canUseMother }
    if (motherStatus == MotherSessionStatus.INACTIVE && !anyMotherCapable) return

    session.membersSnapshot.filter { it.enabled }.take(motherManager.session.value.maxConcurrentAgents).forEach { member ->
      motherManager.registerOrResolveAgent(
        agentId = motherAgentIdFor(member),
        displayName = member.customName,
        modelName = member.modelDisplayName,
        providerName = member.providerName,
        providerId = member.providerId,
        configId = member.configId,
        teamMemberId = member.memberId,
        role = member.primaryRole.shortLabel,
        environment = MotherEnvironmentType.OASIS_WORKSPACE,
      )
    }
  }

  private suspend fun markMotherStateIfActive(
    agentId: String,
    state: MotherActivityState,
    summary: String,
    err: String? = null,
  ) {
    if (motherManager.cursors.value.any { it.agentId == agentId }) {
      motherManager.markCursorState(agentId, state, summary, err)
    }
  }

  private suspend fun cleanupSessionResources(session: TeamSession) {
    withContext(NonCancellable) {
      runCatching {
        permissionEngine.revokeProjectScope(session.projectId, CallerPrincipalType.TEAM_MEMBER)
        session.membersSnapshot.forEach { member ->
          motherManager.unregisterAgent(motherAgentIdFor(member))
        }
        auditLogger.logEvent(
          eventType = SecurityAuditEventType.TOOL_COMPLETED,
          outcome = AuditOutcome.COMPLETED,
          principal = CallerPrincipal.workspaceUser(),
          projectId = session.projectId,
          summary = "Team session ${session.id} cleaned up (${session.status.label})",
        )
      }
    }
  }

  private suspend fun loadSession(sessionId: String): TeamSession? =
    _liveSessions.value[sessionId] ?: projectRepository.getTeamSession(sessionId)

  private suspend fun persistSession(session: TeamSession) {
    stateMutex.withLock {
      _liveSessions.update { it + (session.id to session) }
      projectRepository.saveTeamSession(session)
    }
  }

  private suspend fun updateSessionState(
    sessionId: String,
    transform: (TeamSession) -> TeamSession,
  ) {
    stateMutex.withLock {
      val cur = _liveSessions.value[sessionId] ?: projectRepository.getTeamSession(sessionId) ?: return@withLock
      val next = transform(cur).copy(updatedAtEpochMs = System.currentTimeMillis())
      _liveSessions.update { it + (next.id to next) }
      projectRepository.saveTeamSession(next)
    }
  }

  private suspend fun updateTaskState(
    sessionId: String,
    taskId: String,
    transform: (TeamTask) -> TeamTask,
  ) {
    updateSessionState(sessionId) { cur ->
      cur.copy(tasks = cur.tasks.map { if (it.id == taskId) transform(it) else it })
    }
  }

  private fun updateLiveSession(session: TeamSession) {
    _liveSessions.update { it + (session.id to session) }
  }

  private fun motherAgentIdFor(member: TeamMemberConfig): String =
    "team_${member.memberId}"

  private fun newMessageId(): String =
    "tmsg_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}
