package com.example.data.workspace

import com.example.data.providers.ModelRoutingEngine
import com.example.data.providers.ProviderService
import com.example.data.providers.ProviderValidation
import com.example.data.providers.TaskClassification
import com.example.data.providers.UsageTrackingService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AIProvider
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.RequestComplexityLevel
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskRoleHint
import com.example.domain.model.WorkflowTaskStatus
import com.example.domain.model.WorkflowVerificationMode
import com.example.domain.model.WorkspaceTaskType
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

data class WorkflowPlanGenerationOutcome(
  val workflowRun: WorkflowRun,
  val usedExternalAiPlanner: Boolean,
  val plannerNote: String,
)

/**
 * Dependency DAG validator, readiness reconciler, and conflict-free independent task detector.
 */
object WorkflowDependencyResolver {

  fun validateAcyclicAndNormalize(tasks: List<WorkflowTask>): List<WorkflowTask> {
    val ordered = tasks.sortedBy { it.orderIndex }
    val validIds = ordered.map { it.id }.toSet()
    val indexById = ordered.withIndex().associate { (idx, task) -> task.id to idx }
    val normalizedDepsById = mutableMapOf<String, List<String>>()

    ordered.forEachIndexed { idx, task ->
      val cleanDeps =
        task.dependencyTaskIds
          .asSequence()
          .distinct()
          .filter { depId ->
            depId != task.id &&
              depId in validIds &&
              (indexById[depId] ?: Int.MAX_VALUE) < idx
          }
          .toList()
      normalizedDepsById[task.id] = cleanDeps
    }

    return ordered.mapIndexed { idx, task ->
      task.copy(
        orderIndex = idx,
        dependencyTaskIds = normalizedDepsById[task.id].orEmpty(),
      )
    }
  }

  fun blockedByFailedDependencies(task: WorkflowTask, tasksById: Map<String, WorkflowTask>): List<WorkflowTask> {
    if (task.status.isTerminalOrStopped || task.status == WorkflowTaskStatus.RUNNING || task.status == WorkflowTaskStatus.NEEDS_REVIEW) {
      return emptyList()
    }
    return task.dependencyTaskIds
      .mapNotNull { tasksById[it] }
      .filter { it.status == WorkflowTaskStatus.FAILED || it.status == WorkflowTaskStatus.CANCELLED }
  }

  fun unfinishedDependencies(task: WorkflowTask, tasksById: Map<String, WorkflowTask>): List<WorkflowTask> =
    task.dependencyTaskIds
      .mapNotNull { tasksById[it] }
      .filter { !it.status.isTerminalSuccessOrSkipped }

  fun reconcileTaskStatuses(tasks: List<WorkflowTask>): List<WorkflowTask> {
    val normalized = validateAcyclicAndNormalize(tasks)
    val byId = normalized.associateBy { it.id }.toMutableMap()
    val result = mutableListOf<WorkflowTask>()

    for (task in normalized) {
      val updated =
        when (task.status) {
          WorkflowTaskStatus.PLANNED,
          WorkflowTaskStatus.WAITING -> {
            if (task.needsRecovery) {
              task.copy(status = WorkflowTaskStatus.WAITING)
            } else {
              val deps = task.dependencyTaskIds.mapNotNull { byId[it] }
              val hasUpstreamFailure =
                deps.any { it.status == WorkflowTaskStatus.FAILED || it.status == WorkflowTaskStatus.CANCELLED }
              val allDepsSatisfied = deps.all { it.status.isTerminalSuccessOrSkipped }
              when {
                hasUpstreamFailure -> task.copy(status = WorkflowTaskStatus.WAITING)
                allDepsSatisfied -> task.copy(status = WorkflowTaskStatus.READY)
                else -> task.copy(status = WorkflowTaskStatus.WAITING)
              }
            }
          }
          else -> task
        }
      byId[updated.id] = updated
      result += updated
    }
    return result
  }

  /**
   * Identifies READY tasks that do not overlap on file outputs/targets with currently RUNNING tasks
   * and have all upstream dependencies satisfied.
   */
  fun identifyIndependentReadyTasks(tasks: List<WorkflowTask>): List<WorkflowTask> {
    val runningScopes =
      tasks
        .filter { it.status == WorkflowTaskStatus.RUNNING || it.status == WorkflowTaskStatus.NEEDS_REVIEW }
        .flatMap { taskFileScope(it) }
        .toSet()

    val ready = tasks.filter { it.status == WorkflowTaskStatus.READY && !it.needsRecovery }
    val selected = mutableListOf<WorkflowTask>()
    val claimedScopes = runningScopes.toMutableSet()

    for (candidate in ready) {
      val scope = taskFileScope(candidate)
      if (scope.isEmpty() || scope.none { it in claimedScopes }) {
        selected += candidate
        claimedScopes += scope
      }
    }
    return selected
  }

  private fun taskFileScope(task: WorkflowTask): Set<String> =
    (task.expectedOutputs + task.relatedFiles)
      .map { it.trim().trimStart('/') }
      .filter { it.isNotEmpty() }
      .toSet()
}

/**
 * Generates dependency-aware structured development workflow plans using either:
 * 1) The user's configured external AI provider (via ModelRoutingEngine.selectModelForRole + compact metadata prompt), or
 * 2) A transparent deterministic structural planner (without inventing AI output).
 */
class WorkflowPlanningEngine(
  private val projectRepository: ProjectRepository,
  private val providerService: ProviderService,
) {

  fun assessComplexity(request: String, files: List<ProjectFile>): RequestComplexityLevel {
    val normalized = request.trim().lowercase(Locale.US)
    val wordCount = normalized.split(Regex("""\s+""")).count { it.isNotBlank() }

    val multiSystemSignals =
      listOf(
        "authentication", "auth", "login", "signup", "oauth", "database", "schema",
        "backend", "frontend", "api", "endpoint", "navigation", "dashboard", "crud",
        "architecture", "refactor", "migration", "full stack", "full-stack", "pipeline",
        "multi-", "integration", "and test", "with tests", "diagnostics", "workflow",
      ).count { it in normalized }

    val simpleVerbSignals =
      listOf("explain", "what is", "summarize", "rename", "typo", "comment", "color", "font size", "fix typo")
        .any { it in normalized }

    return when {
      multiSystemSignals >= 2 || wordCount >= 22 || (wordCount >= 14 && normalized.contains(" and ")) ->
        RequestComplexityLevel.COMPLEX
      simpleVerbSignals && wordCount <= 12 && multiSystemSignals == 0 ->
        RequestComplexityLevel.SIMPLE
      wordCount <= 8 && multiSystemSignals == 0 && !normalized.contains(",") ->
        RequestComplexityLevel.SIMPLE
      files.size <= 3 && wordCount <= 11 && multiSystemSignals == 0 ->
        RequestComplexityLevel.SIMPLE
      else -> RequestComplexityLevel.MODERATE
    }
  }

  suspend fun createWorkflowPlan(
    project: Project,
    files: List<ProjectFile>,
    userRequest: String,
    useExternalAiPlanner: Boolean = true,
    conversationId: String? = null,
    explicitManualConfigId: String? = null,
    explicitManualModelId: String? = null,
  ): WorkflowPlanGenerationOutcome {
    val cleanRequest = userRequest.trim()
    val complexity = assessComplexity(cleanRequest, files)
    val policy = providerService.getRoutingPolicy()
    val providers = providerService.providers.first()

    if (useExternalAiPlanner) {
      val aiAttempt =
        attemptExternalAiPlan(
          project = project,
          files = files,
          userRequest = cleanRequest,
          complexity = complexity,
          conversationId = conversationId,
          providers = providers,
          policy = policy,
          explicitManualConfigId = explicitManualConfigId,
          explicitManualModelId = explicitManualModelId,
        )
      if (aiAttempt != null) {
        projectRepository.saveWorkflowRun(aiAttempt.workflowRun)
        return aiAttempt
      }
    }

    val fallbackNotice =
      if (useExternalAiPlanner) {
        "External AI planner was unavailable or returned invalid JSON; generated structured local heuristic plan."
      } else {
        "Generated structured local heuristic plan."
      }
    val heuristicRun =
      buildHeuristicPlan(
        project = project,
        files = files,
        userRequest = cleanRequest,
        complexity = complexity,
        conversationId = conversationId,
        plannerNote = fallbackNotice,
      )
    projectRepository.saveWorkflowRun(heuristicRun)
    return WorkflowPlanGenerationOutcome(
      workflowRun = heuristicRun,
      usedExternalAiPlanner = false,
      plannerNote = fallbackNotice,
    )
  }

  private suspend fun attemptExternalAiPlan(
    project: Project,
    files: List<ProjectFile>,
    userRequest: String,
    complexity: RequestComplexityLevel,
    conversationId: String?,
    providers: List<AIProvider>,
    policy: RoutingPolicyConfig,
    explicitManualConfigId: String?,
    explicitManualModelId: String?,
  ): WorkflowPlanGenerationOutcome? {
    val nonDirPaths = files.filter { !it.isDirectory }.map { it.path }.sorted()
    val systemPrompt = buildPlannerSystemPrompt(complexity)
    val userPrompt = buildPlannerUserPrompt(project, nonDirPaths, userRequest, complexity)
    val estTokens = ((systemPrompt.length + userPrompt.length) / 4).coerceAtLeast(300)

    val decision =
      if (policy.routingMode == ModelRoutingMode.MANUAL &&
        !explicitManualConfigId.isNullOrBlank() &&
        !explicitManualModelId.isNullOrBlank()
      ) {
        ModelRoutingEngine.selectModel(
          providers = providers,
          policy = policy,
          taskClassification =
            TaskClassification(
              taskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
              complexity =
                if (complexity == RequestComplexityLevel.SIMPLE) com.example.domain.model.TaskComplexity.SIMPLE
                else com.example.domain.model.TaskComplexity.COMPLEX,
              requiredCapabilities = listOf(ModelCapability.CHAT),
              estimatedContextTokens = estTokens,
              reason = "Manual Planner selection",
            ),
          explicitManualConfigId = explicitManualConfigId,
          explicitManualModelId = explicitManualModelId,
        )
      } else {
        ModelRoutingEngine.selectModelForRole(
          roleName = WorkflowTaskRoleHint.PLANNER.displayName,
          roleDescription = "Decompose development request into ordered dependency tasks",
          requiredCapabilities = WorkflowTaskRoleHint.PLANNER.defaultCapabilities,
          estimatedContextTokens = estTokens,
          providers = providers,
          policy = policy,
        )
      }

    val candidate = decision.primaryCandidate ?: return null
    val startedAt = System.currentTimeMillis()
    val chatResult =
      providerService.sendProjectChat(
        configId = candidate.config.id,
        modelId = candidate.model.modelId,
        systemPrompt = systemPrompt,
        messages = listOf(ProviderChatMessage(role = "user", content = userPrompt)),
        tools = emptyList(),
        apiKeyId = candidate.apiKey?.id,
      )
    val duration = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
    val modelMeta =
      providerService.resolveModelMetadata(candidate.config.id, candidate.model.modelId)
        ?: candidate.model
    val usageRecord =
      UsageTrackingService.buildTokenUsageRecord(
        model = modelMeta,
        providerUsage = chatResult.usage,
        promptCharsEstimate = systemPrompt.length + userPrompt.length,
        completionCharsEstimate = chatResult.replyText.length,
        requestSucceeded = chatResult.success,
      )

    providerService.recordRequestHistory(
      AiRequestHistoryRecord(
        id = UUID.randomUUID().toString(),
        projectId = project.id,
        projectName = project.name,
        conversationId = conversationId,
        providerId = candidate.provider.id,
        providerName = candidate.provider.name,
        configId = candidate.config.id,
        configLabel = candidate.config.label,
        modelId = chatResult.modelUsed.ifBlank { candidate.model.modelId },
        apiKeyId = candidate.apiKey?.id,
        apiKeyLabel = candidate.apiKey?.label,
        routingMode = decision.routingMode,
        taskType = WorkspaceTaskType.ARCHITECTURE_PLANNING,
        selectionReason = ProviderValidation.sanitizeMessage("Workflow Planner · ${decision.selectionReason}", null),
        fallbackOccurred = false,
        status = if (chatResult.success) RequestExecutionStatus.SUCCEEDED else RequestExecutionStatus.FAILED,
        errorCategory = chatResult.errorCategory,
        errorMessage = chatResult.errorMessage,
        durationMs = duration,
        inputTokens = usageRecord.inputTokens,
        outputTokens = usageRecord.outputTokens,
        totalTokens = usageRecord.totalTokens,
        cachedTokens = usageRecord.cachedTokens,
        usageSource = usageRecord.usageSource,
        estimatedCostUsd = usageRecord.estimatedCostUsd,
        costSource = usageRecord.costSource,
        createdAtEpochMs = System.currentTimeMillis(),
      )
    )

    if (!chatResult.success || chatResult.replyText.isBlank()) {
      return null
    }

    val parsedRun =
      parseAiPlanJson(
        rawText = chatResult.replyText,
        project = project,
        nonDirPaths = nonDirPaths,
        userRequest = userRequest,
        complexity = complexity,
        conversationId = conversationId,
        plannerLabel = "${candidate.provider.name} · ${candidate.model.displayName}",
        plannerActualTokens =
          if (usageRecord.usageSource == UsageSource.ACTUAL_REPORTED) usageRecord.totalTokens?.toLong() ?: 0L else 0L,
        plannerEstTokens =
          if (usageRecord.usageSource == UsageSource.ESTIMATED) usageRecord.totalTokens?.toLong() ?: 0L else 0L,
        plannerCostUsd = usageRecord.estimatedCostUsd,
        plannerCostSource = usageRecord.costSource,
        failed = false,
      ) ?: return null

    return WorkflowPlanGenerationOutcome(
      workflowRun = parsedRun,
      usedExternalAiPlanner = true,
      plannerNote = "Planned by ${candidate.provider.name} (${candidate.model.displayName}).",
    )
  }

  internal fun parseAiPlanJson(
    rawText: String,
    project: Project,
    nonDirPaths: List<String>,
    userRequest: String,
    complexity: RequestComplexityLevel,
    conversationId: String?,
    plannerLabel: String,
    plannerActualTokens: Long = 0L,
    plannerEstTokens: Long = 0L,
    plannerCostUsd: Double? = null,
    plannerCostSource: CostEstimationSource = CostEstimationSource.UNAVAILABLE,
    failed: Boolean = false,
  ): WorkflowRun? {
    val jsonObject = extractJsonObject(rawText) ?: return null
    val tasksJson = jsonObject.optJSONArray("tasks") ?: return null
    if (tasksJson.length() == 0) return null

    val workflowId = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    val knownSet = nonDirPaths.toSet()

    val maxTasks = if (complexity == RequestComplexityLevel.SIMPLE) 2 else 8
    val itemCount = tasksJson.length().coerceAtMost(maxTasks)
    val idByKey = linkedMapOf<String, String>()
    val rawObjects = mutableListOf<JSONObject>()

    for (i in 0 until itemCount) {
      val obj = tasksJson.optJSONObject(i) ?: continue
      val key = obj.optString("key").trim().ifBlank { "step_${i + 1}" }
      idByKey[key] = UUID.randomUUID().toString()
      rawObjects += obj
    }
    if (rawObjects.isEmpty()) return null

    val builtTasks =
      rawObjects.mapIndexed { idx, obj ->
        val key = obj.optString("key").trim().ifBlank { "step_${idx + 1}" }
        val taskId = idByKey.getValue(key)
        val depIds =
          parseStringArray(obj.optJSONArray("dependsOn"))
            .mapNotNull { depKey -> idByKey[depKey] }
            .distinct()
        val rawRole = obj.optString("roleHint").trim().uppercase(Locale.US)
        val role =
          WorkflowTaskRoleHint.entries.firstOrNull { it.name == rawRole }
            ?: inferRoleFromTitle(obj.optString("title"))
        val rawVerify = obj.optString("verificationMode").trim().uppercase(Locale.US)
        val verifyMode =
          WorkflowVerificationMode.entries.firstOrNull { it.name == rawVerify }
            ?: defaultVerificationForRole(role)

        val contextPaths =
          parseStringArray(obj.optJSONArray("contextPaths"))
            .filter { it in knownSet }
            .ifEmpty { selectTargetedPaths(nonDirPaths, role, userRequest) }
        val expectedOutputs =
          parseStringArray(obj.optJSONArray("expectedOutputs"))

        val title = obj.optString("title").trim().ifBlank { "Task ${idx + 1}" }
        val description = obj.optString("description").trim().ifBlank { title }
        val objective = obj.optString("objective").trim().ifBlank { description }

        WorkflowTask(
          id = taskId,
          workflowId = workflowId,
          projectId = project.id,
          orderIndex = idx,
          title = title.take(100),
          description = description,
          objective = objective,
          roleHint = role,
          preferredTaskType = role.defaultTaskType,
          requiredCapabilities = role.defaultCapabilities,
          requiredContextPaths = contextPaths,
          dependencyTaskIds = depIds,
          status = WorkflowTaskStatus.PLANNED,
          expectedOutputs = expectedOutputs,
          verificationMode = verifyMode,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      }

    val reconciledTasks = WorkflowDependencyResolver.reconcileTaskStatuses(builtTasks)
    val runTitle =
      jsonObject.optString("title").trim().takeIf { it.isNotEmpty() }
        ?: deriveWorkflowTitle(userRequest)
    val summary =
      jsonObject.optString("planSummary").trim().ifBlank {
        "Structured ${reconciledTasks.size}-task workflow plan for \"${project.name}\"."
      }

    return WorkflowRun(
      id = workflowId,
      projectId = project.id,
      conversationId = conversationId,
      title = runTitle.take(80),
      originalUserRequest = userRequest,
      planSummary = summary,
      plannerSource = plannerLabel,
      complexityLevel = complexity,
      status = WorkflowRunStatus.DRAFT_PLAN,
      requiresUserAuthorization = true,
      authorizedByUser = false,
      tasks = reconciledTasks,
      totalModelRequests = if (failed) 0 else 1,
      failedModelRequests = if (failed) 1 else 0,
      modelsUsed = listOf(plannerLabel),
      actualTokensTotal = plannerActualTokens,
      estimatedTokensTotal = plannerEstTokens,
      estimatedCostUsd = plannerCostUsd,
      costSource = plannerCostSource,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  /**
   * Builds a grounded, dependency-aware structural workflow tailored to the actual workspace files
   * and request scope — avoiding unnecessary fragmentation on simple requests.
   */
  fun buildHeuristicPlan(
    project: Project,
    files: List<ProjectFile>,
    userRequest: String,
    complexity: RequestComplexityLevel = assessComplexity(userRequest, files),
    conversationId: String? = null,
    plannerNote: String = "Structured local heuristic plan",
  ): WorkflowRun {
    val workflowId = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    val nonDirPaths = files.filter { !it.isDirectory }.map { it.path }.sorted()
    val lowerReq = userRequest.lowercase(Locale.US)

    val tasks: List<WorkflowTask> =
      when (complexity) {
        RequestComplexityLevel.SIMPLE -> {
          val isExplanationOnly =
            listOf("explain", "what does", "how does", "summarize", "review").any { it in lowerReq }
          val targetPaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.GENERAL_ENGINEER, userRequest)
          if (isExplanationOnly) {
            listOf(
              WorkflowTask(
                id = UUID.randomUUID().toString(),
                workflowId = workflowId,
                projectId = project.id,
                orderIndex = 0,
                title = "Analyze & answer request",
                description = "Inspect targeted files and answer concisely without modifying project files.",
                objective = userRequest,
                roleHint = WorkflowTaskRoleHint.CODE_REVIEWER,
                requiredContextPaths = targetPaths,
                verificationMode = WorkflowVerificationMode.NONE,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              )
            )
          } else {
            val t1 = UUID.randomUUID().toString()
            val t2 = UUID.randomUUID().toString()
            listOf(
              WorkflowTask(
                id = t1,
                workflowId = workflowId,
                projectId = project.id,
                orderIndex = 0,
                title = "Implement focused change",
                description = "Apply the requested change concisely using only targeted workspace files.",
                objective = userRequest,
                roleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
                requiredContextPaths = targetPaths,
                verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              ),
              WorkflowTask(
                id = t2,
                workflowId = workflowId,
                projectId = project.id,
                orderIndex = 1,
                title = "Verify syntax & diagnostics",
                description = "Run workspace diagnostics to ensure the edit introduced no broken syntax or imports.",
                objective = "Validate workspace health after applying \"$userRequest\".",
                roleHint = WorkflowTaskRoleHint.TESTER,
                requiredContextPaths = targetPaths,
                dependencyTaskIds = listOf(t1),
                verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              ),
            )
          }
        }

        RequestComplexityLevel.MODERATE -> {
          val tInspect = UUID.randomUUID().toString()
          val tImplement = UUID.randomUUID().toString()
          val tVerify = UUID.randomUUID().toString()
          val entryPaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.SOFTWARE_ARCHITECT, userRequest)
          val codePaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.BACKEND_DEVELOPER, userRequest)
          listOf(
            WorkflowTask(
              id = tInspect,
              workflowId = workflowId,
              projectId = project.id,
              orderIndex = 0,
              title = "Inspect architecture & affected files",
              description = "Map existing entry points, state structures, and dependencies relevant to this request.",
              objective = "Inspect workspace structure and identify exact integration points for: $userRequest",
              roleHint = WorkflowTaskRoleHint.SOFTWARE_ARCHITECT,
              requiredContextPaths = entryPaths,
              verificationMode = WorkflowVerificationMode.NONE,
              createdAtEpochMs = now,
              updatedAtEpochMs = now,
            ),
            WorkflowTask(
              id = tImplement,
              workflowId = workflowId,
              projectId = project.id,
              orderIndex = 1,
              title = "Implement requested feature updates",
              description = "Stage minimal, idiomatic edits implementing the requested feature cleanly.",
              objective = "Implement: $userRequest using the integration points discovered in inspection.",
              roleHint = inferRoleFromRequest(lowerReq),
              requiredContextPaths = (entryPaths + codePaths).distinct(),
              dependencyTaskIds = listOf(tInspect),
              verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
              createdAtEpochMs = now,
              updatedAtEpochMs = now,
            ),
            WorkflowTask(
              id = tVerify,
              workflowId = workflowId,
              projectId = project.id,
              orderIndex = 2,
              title = "Run diagnostics & verification checks",
              description = "Verify modified files parse cleanly, imports resolve, and automated workspace checks pass.",
              objective = "Verify syntax, imports, and automated checks after implementation.",
              roleHint = WorkflowTaskRoleHint.TESTER,
              requiredContextPaths = codePaths,
              dependencyTaskIds = listOf(tImplement),
              verificationMode = WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS,
              createdAtEpochMs = now,
              updatedAtEpochMs = now,
            ),
          )
        }

        RequestComplexityLevel.COMPLEX -> {
          buildComplexWorkflowTasks(
            workflowId = workflowId,
            project = project,
            nonDirPaths = nonDirPaths,
            userRequest = userRequest,
            lowerReq = lowerReq,
            now = now,
          )
        }
      }

    val reconciled = WorkflowDependencyResolver.reconcileTaskStatuses(tasks)
    val summaryPrefix =
      if (complexity == RequestComplexityLevel.SIMPLE) {
        "Focused ${reconciled.size}-step workflow (you can also run this directly in AI Chat). "
      } else {
        "Dependency-ordered ${reconciled.size}-task ${complexity.label.lowercase(Locale.US)}. "
      }

    return WorkflowRun(
      id = workflowId,
      projectId = project.id,
      conversationId = conversationId,
      title = deriveWorkflowTitle(userRequest),
      originalUserRequest = userRequest,
      planSummary = "$summaryPrefix$plannerNote",
      plannerSource = "Heuristic Task Planner",
      complexityLevel = complexity,
      status = WorkflowRunStatus.DRAFT_PLAN,
      requiresUserAuthorization = true,
      authorizedByUser = false,
      tasks = reconciled,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  private fun buildComplexWorkflowTasks(
    workflowId: String,
    project: Project,
    nonDirPaths: List<String>,
    userRequest: String,
    lowerReq: String,
    now: Long,
  ): List<WorkflowTask> {
    val tAnalyze = UUID.randomUUID().toString()
    val tBackend = UUID.randomUUID().toString()
    val tFrontend = UUID.randomUUID().toString()
    val tIntegrate = UUID.randomUUID().toString()
    val tTest = UUID.randomUUID().toString()

    val isAuth = "auth" in lowerReq || "login" in lowerReq || "sign" in lowerReq
    val isDbOrApi = "database" in lowerReq || "api" in lowerReq || "backend" in lowerReq || "storage" in lowerReq
    val archPaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.SOFTWARE_ARCHITECT, userRequest)
    val backendPaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.BACKEND_DEVELOPER, userRequest)
    val frontendPaths = selectTargetedPaths(nonDirPaths, WorkflowTaskRoleHint.FRONTEND_DEVELOPER, userRequest)

    val domainBackendTitle =
      when {
        isAuth -> "Implement authentication service & session state"
        isDbOrApi -> "Implement data models, persistence & API layer"
        else -> "Implement core logic & state layer"
      }
    val domainFrontendTitle =
      when {
        isAuth -> "Build login / registration UI & validation states"
        else -> "Implement UI components & screen states"
      }

    return listOf(
      WorkflowTask(
        id = tAnalyze,
        workflowId = workflowId,
        projectId = project.id,
        orderIndex = 0,
        title = "Analyze architecture & required components",
        description = "Inspect existing manifests, entry points, and architecture in ${project.name} before proposing changes.",
        objective = "Analyze ${project.framework.displayName} workspace structure and enumerate required components for: $userRequest",
        roleHint = WorkflowTaskRoleHint.SOFTWARE_ARCHITECT,
        requiredContextPaths = archPaths,
        verificationMode = WorkflowVerificationMode.NONE,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      ),
      WorkflowTask(
        id = tBackend,
        workflowId = workflowId,
        projectId = project.id,
        orderIndex = 1,
        title = domainBackendTitle,
        description = "Stage core service/data/model modules in the shared workspace according to the architecture plan.",
        objective = "Implement backend/state/service layer for: $userRequest",
        roleHint = WorkflowTaskRoleHint.BACKEND_DEVELOPER,
        requiredContextPaths = backendPaths,
        dependencyTaskIds = listOf(tAnalyze),
        verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      ),
      WorkflowTask(
        id = tFrontend,
        workflowId = workflowId,
        projectId = project.id,
        orderIndex = 2,
        title = domainFrontendTitle,
        description = "Stage UI components, forms, and visual feedback aligned with existing design tokens.",
        objective = "Implement UI/frontend layer for: $userRequest",
        roleHint = WorkflowTaskRoleHint.FRONTEND_DEVELOPER,
        requiredContextPaths = frontendPaths,
        dependencyTaskIds = listOf(tAnalyze),
        verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      ),
      WorkflowTask(
        id = tIntegrate,
        workflowId = workflowId,
        projectId = project.id,
        orderIndex = 3,
        title = "Integrate modules & wire navigation/entry points",
        description = "Connect service logic, UI state, and entry points cleanly without leaving broken imports.",
        objective = "Wire backend and UI components together for: $userRequest",
        roleHint = WorkflowTaskRoleHint.GENERAL_ENGINEER,
        requiredContextPaths = (archPaths + backendPaths + frontendPaths).distinct().take(6),
        dependencyTaskIds = listOf(tBackend, tFrontend),
        verificationMode = WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      ),
      WorkflowTask(
        id = tTest,
        workflowId = workflowId,
        projectId = project.id,
        orderIndex = 4,
        title = "Run diagnostics, review & automated checks",
        description = "Validate syntax, imports, security checks, and automated test suite across all modified files.",
        objective = "Run final diagnostics and verification tests covering: $userRequest",
        roleHint = WorkflowTaskRoleHint.TESTER,
        requiredContextPaths = (backendPaths + frontendPaths).distinct().take(6),
        dependencyTaskIds = listOf(tIntegrate),
        verificationMode = WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      ),
    )
  }

  private fun buildPlannerSystemPrompt(complexity: RequestComplexityLevel): String =
    buildString {
      appendLine("You are Oasis Corp's Development Workflow Planner.")
      appendLine("Break the user's development request into a concise, accurate, dependency-aware JSON plan.")
      appendLine("Rules:")
      if (complexity == RequestComplexityLevel.SIMPLE) {
        appendLine("- This appears to be a SIMPLE request. Return 1 or at most 2 concise tasks; NEVER over-fragment.")
      } else {
        appendLine("- Return between 3 and 7 cohesive, logical tasks with clear dependencies (no circular edges).")
      }
      appendLine("- Include targeted 'contextPaths' only from existing workspace paths (never invent existing paths) and 'expectedOutputs' for newly created or modified files.")
      appendLine("- Assign an accurate 'roleHint' from: PLANNER, SOFTWARE_ARCHITECT, BACKEND_DEVELOPER, FRONTEND_DEVELOPER, UI_DESIGNER, CODE_REVIEWER, TESTER, DEBUGGING_SPECIALIST, GENERAL_ENGINEER.")
      appendLine("- Assign 'verificationMode' from: NONE, FILE_EXISTENCE_AND_DIAGNOSTICS, DIAGNOSTICS_AND_TESTS.")
      appendLine("- Output ONLY raw JSON matching this schema:")
      append(
        """{"title":"...","planSummary":"...","tasks":[{"key":"step_1","title":"...","description":"...","objective":"...","roleHint":"SOFTWARE_ARCHITECT","dependsOn":[],"contextPaths":[],"expectedOutputs":[],"verificationMode":"FILE_EXISTENCE_AND_DIAGNOSTICS"}]}"""
      )
    }

  private fun buildPlannerUserPrompt(
    project: Project,
    nonDirPaths: List<String>,
    userRequest: String,
    complexity: RequestComplexityLevel,
  ): String =
    buildString {
      appendLine("Project: ${project.name}")
      appendLine("Type: ${project.type.displayName} | Framework: ${project.framework.displayName}")
      appendLine("Estimated Request Scope: ${complexity.label}")
      appendLine("Workspace Files (${nonDirPaths.size} total, showing up to 60):")
      nonDirPaths.take(60).forEach { appendLine("- $it") }
      appendLine()
      appendLine("User Request:")
      append(userRequest)
    }

  private fun extractJsonObject(raw: String): JSONObject? {
    val trimmed = raw.trim()
    val candidate =
      when {
        trimmed.startsWith("{") -> trimmed
        trimmed.contains("```") -> {
          val match = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE).find(trimmed)
          match?.groupValues?.getOrNull(1)?.trim() ?: trimmed
        }
        else -> {
          val start = trimmed.indexOf('{')
          val end = trimmed.lastIndexOf('}')
          if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
        }
      }
    return runCatching { JSONObject(candidate) }.getOrNull()
  }

  private fun parseStringArray(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val v = arr.optString(i).trim()
        if (v.isNotEmpty()) add(v)
      }
    }.distinct()
  }

  private fun selectTargetedPaths(
    allPaths: List<String>,
    role: WorkflowTaskRoleHint,
    userRequest: String,
  ): List<String> {
    if (allPaths.isEmpty()) return emptyList()
    val keywords =
      userRequest.lowercase(Locale.US)
        .split(Regex("""[^a-z0-9]+"""))
        .filter { it.length >= 4 }
        .toSet()

    val keywordMatches =
      allPaths.filter { path ->
        val lower = path.lowercase(Locale.US)
        keywords.any { kw -> kw in lower }
      }
    if (keywordMatches.isNotEmpty()) {
      return keywordMatches.take(4)
    }

    val manifestPaths =
      allPaths.filter { path ->
        val name = path.substringAfterLast('/').lowercase(Locale.US)
        name in setOf("package.json", "index.html", "main.py", "build.gradle.kts", "app/build.gradle.kts", "androidmanifest.xml", "tsconfig.json", "cmakelists.txt", "readme.md")
      }

    val rolePaths =
      when (role) {
        WorkflowTaskRoleHint.FRONTEND_DEVELOPER,
        WorkflowTaskRoleHint.UI_DESIGNER ->
          allPaths.filter {
            it.endsWith(".html") || it.endsWith(".css") || it.endsWith(".tsx") || it.endsWith(".jsx") || it.contains("ui/") || it.contains("screen", ignoreCase = true)
          }
        WorkflowTaskRoleHint.BACKEND_DEVELOPER ->
          allPaths.filter {
            it.contains("data/") || it.contains("api/") || it.contains("server") || it.endsWith(".py") || it.endsWith(".ts") || it.endsWith(".kt")
          }
        WorkflowTaskRoleHint.TESTER ->
          allPaths.filter { it.contains("test", ignoreCase = true) || it.contains("spec", ignoreCase = true) }
        else -> emptyList()
      }

    return (manifestPaths + rolePaths).ifEmpty { allPaths.take(3) }.distinct().take(4)
  }

  private fun inferRoleFromRequest(lowerReq: String): WorkflowTaskRoleHint =
    when {
      "debug" in lowerReq || "fix" in lowerReq || "bug" in lowerReq || "error" in lowerReq ->
        WorkflowTaskRoleHint.DEBUGGING_SPECIALIST
      "test" in lowerReq || "verify" in lowerReq ->
        WorkflowTaskRoleHint.TESTER
      "ui" in lowerReq || "screen" in lowerReq || "layout" in lowerReq || "button" in lowerReq || "css" in lowerReq ->
        WorkflowTaskRoleHint.FRONTEND_DEVELOPER
      "api" in lowerReq || "database" in lowerReq || "auth" in lowerReq || "storage" in lowerReq ->
        WorkflowTaskRoleHint.BACKEND_DEVELOPER
      "review" in lowerReq || "audit" in lowerReq ->
        WorkflowTaskRoleHint.CODE_REVIEWER
      else -> WorkflowTaskRoleHint.GENERAL_ENGINEER
    }

  private fun inferRoleFromTitle(title: String): WorkflowTaskRoleHint =
    inferRoleFromRequest(title.lowercase(Locale.US))

  private fun defaultVerificationForRole(role: WorkflowTaskRoleHint): WorkflowVerificationMode =
    when (role) {
      WorkflowTaskRoleHint.PLANNER,
      WorkflowTaskRoleHint.SOFTWARE_ARCHITECT,
      WorkflowTaskRoleHint.CODE_REVIEWER -> WorkflowVerificationMode.NONE
      WorkflowTaskRoleHint.TESTER -> WorkflowVerificationMode.DIAGNOSTICS_AND_TESTS
      else -> WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS
    }

  private fun deriveWorkflowTitle(request: String): String {
    val clean = request.trim().replace(Regex("""\s+"""), " ")
    return if (clean.length <= 56) clean else clean.take(53) + "…"
  }
}
