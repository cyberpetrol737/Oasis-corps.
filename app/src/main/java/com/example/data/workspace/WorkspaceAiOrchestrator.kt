package com.example.data.workspace

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.projects.ProjectAiCodingHelper
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.providers.ModelRoutingEngine
import com.example.data.providers.ProviderService
import com.example.data.providers.ProviderValidation
import com.example.data.providers.TaskClassification
import com.example.data.providers.UsageTrackingService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderChatResult
import com.example.data.providers.adapters.ProviderStreamPhase
import com.example.data.providers.adapters.ProviderToolCallRequest
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.skills.SkillActivationEngine
import com.example.data.skills.SkillToolRegistrar
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.ModelSelectionCandidate
import com.example.domain.model.ModelSelectionDecision
import com.example.domain.model.OasisCapability
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProposedFileChange
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderUsageMetadata
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.SkillActivationStatus
import com.example.domain.model.SkillProgressiveContextPlan
import com.example.domain.model.TokenCountSource
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceTaskType
import com.example.domain.model.WorkspaceToolTrace
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class WorkspaceOrchestrationRequest(
  val projectId: String,
  val conversationId: String,
  val providerId: String,
  val providerName: String,
  val configId: String,
  val adapterType: ProviderAdapterType,
  val modelId: String,
  val modelDisplayName: String,
  val modelCapabilities: List<ModelCapability> = emptyList(),
  val contextWindowTokens: Int? = null,
  val includedPaths: Set<String> = emptySet(),
  val unsavedOverrides: Map<String, String> = emptyMap(),
)

data class RoutedWorkspaceRequest(
  val projectId: String,
  val projectName: String? = null,
  val conversationId: String,
  val userPrompt: String,
  val explicitManualConfigId: String? = null,
  val explicitManualModelId: String? = null,
  val requestedTaskType: WorkspaceTaskType = WorkspaceTaskType.AUTO_DETECT,
  val policyOverride: RoutingPolicyConfig? = null,
  val includedPaths: Set<String> = emptySet(),
  val unsavedOverrides: Map<String, String> = emptyMap(),
  val recordHistory: Boolean = true,
  val explicitSelectedSkillIds: Set<String> = emptySet(),
)

data class WorkspaceOrchestrationProgress(
  val phase: ModelGenerationPhase,
  val streamingText: String = "",
  val activeToolName: String? = null,
  val toolTraces: List<WorkspaceToolTrace> = emptyList(),
  val detail: String? = null,
  val activeProviderName: String? = null,
  val activeModelLabel: String? = null,
  val activeKeyLabel: String? = null,
  val selectionReason: String? = null,
  val failoverNotice: String? = null,
  val contextBudget: ContextBudgetBreakdown? = null,
)

data class WorkspaceOrchestrationResult(
  val success: Boolean,
  val replyText: String = "",
  val proposedFiles: List<ProposedFileChange> = emptyList(),
  val changeSet: WorkspaceChangeSet? = null,
  val assistantMessageId: String = UUID.randomUUID().toString(),
  val toolTraces: List<WorkspaceToolTrace> = emptyList(),
  val capabilityNotice: String? = null,
  val errorMessage: String? = null,
  val errorCategory: ProviderErrorCategory? = null,
  val modelUsed: String = "",
  val providerIdUsed: String? = null,
  val providerNameUsed: String? = null,
  val configIdUsed: String? = null,
  val configLabelUsed: String? = null,
  val apiKeyIdUsed: String? = null,
  val apiKeyLabelUsed: String? = null,
  val routingDecision: ModelSelectionDecision? = null,
  val failoverHops: List<FailoverHopRecord> = emptyList(),
  val fallbackOccurred: Boolean = false,
  val fallbackSummary: String? = null,
  val aggregatedUsage: ProviderUsageMetadata? = null,
  val tokenUsageRecord: TokenUsageRecord = TokenUsageRecord(),
  val durationMs: Long = 0L,
  val finalContextBudget: ContextBudgetBreakdown? = null,
  val activeSkillSlugs: List<String> = emptyList(),
  val skillCompatibilitySummary: String? = null,
)

/**
 * Orchestrates external AI model turns against a controlled, single-project Oasis workspace:
 * - Integrates ModelRoutingEngine (Manual, Automatic, Priority, Task-Based), bounded failover,
 *   multi-key handling, and real usage/rate-based cost tracking.
 * - Enforces ContextBudgetManager limits before every HTTP call & across model failover switches.
 * - Routes 100% of model tool calls through the non-bypassable [ToolExecutionGateway].
 * - Stages file mutations (create/edit/rename/delete) as diffable WorkspaceChangeSets for user review.
 */
class WorkspaceAiOrchestrator(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val changeReviewService: WorkspaceChangeReviewService,
  private val providerService: ProviderService,
  private val permissionEngine: PermissionAuthorizationEngine = PermissionAuthorizationEngine(projectRepository),
  private val auditLogger: SecurityAuditLogger = permissionEngine.auditLogger,
  private val toolGateway: ToolExecutionGateway = ToolExecutionGateway(permissionEngine, auditLogger),
  private val maxMcpToolsInContext: suspend () -> Int = { 24 },
  private val collectExtraSecrets: suspend () -> List<String> = { emptyList() },
  private val skillActivationEngine: SkillActivationEngine? = null,
) {

  suspend fun runTurn(
    request: WorkspaceOrchestrationRequest,
    onProgress: suspend (WorkspaceOrchestrationProgress) -> Unit = {},
  ): WorkspaceOrchestrationResult {
    if (request.adapterType == ProviderAdapterType.UNSUPPORTED_CUSTOM) {
      return WorkspaceOrchestrationResult(
        success = false,
        errorMessage =
          "Selected provider uses an unsupported protocol adapter and cannot run workspace AI orchestration.",
        errorCategory = ProviderErrorCategory.UNSUPPORTED_PROTOCOL,
        modelUsed = request.modelId,
        providerIdUsed = request.providerId,
        providerNameUsed = request.providerName,
        configIdUsed = request.configId,
      )
    }

    val routedEquivalent =
      RoutedWorkspaceRequest(
        projectId = request.projectId,
        conversationId = request.conversationId,
        userPrompt = "",
        explicitManualConfigId = request.configId,
        explicitManualModelId = request.modelId,
        requestedTaskType = WorkspaceTaskType.GENERAL_CHAT,
        policyOverride =
          RoutingPolicyConfig(
            routingMode = ModelRoutingMode.MANUAL,
            preferredConfigId = request.configId,
            preferredModelId = request.modelId,
            allowFailoverInAutomaticModes = false,
            allowManualModeFailover = false,
            allowKeyFailover = true,
            maxFailoverAttempts = 2,
          ),
        includedPaths = request.includedPaths,
        unsavedOverrides = request.unsavedOverrides,
        recordHistory = false,
      )

    return executeOrchestration(
      routedRequest = routedEquivalent,
      legacyFallbackRequest = request,
      onProgress = onProgress,
    )
  }

  suspend fun runRoutedTurn(
    request: RoutedWorkspaceRequest,
    onProgress: suspend (WorkspaceOrchestrationProgress) -> Unit = {},
  ): WorkspaceOrchestrationResult =
    executeOrchestration(
      routedRequest = request,
      legacyFallbackRequest = null,
      onProgress = onProgress,
    )

  private suspend fun executeOrchestration(
    routedRequest: RoutedWorkspaceRequest,
    legacyFallbackRequest: WorkspaceOrchestrationRequest?,
    onProgress: suspend (WorkspaceOrchestrationProgress) -> Unit,
  ): WorkspaceOrchestrationResult {
    val startedAtMs = System.currentTimeMillis()
    val policy = routedRequest.policyOverride ?: providerService.getRoutingPolicy()
    val knownSecrets =
      (providerService.collectStoredSecretsForRedaction() + collectExtraSecrets()).distinct()
    val gateway =
      ProjectWorkspaceFileGateway(
        projectId = routedRequest.projectId,
        projectRepository = projectRepository,
        fileService = fileService,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        callerPrincipal = CallerPrincipal.workspaceUser(),
      )

    val configSnap =
      when (val res = gateway.inspectProjectConfig()) {
        is ProjectOperationResult.Success -> res.data
        is ProjectOperationResult.Error ->
          return WorkspaceOrchestrationResult(
            success = false,
            errorMessage = SensitiveDataRedactor.redact(res.message, knownSecrets),
            errorCategory = ProviderErrorCategory.VALIDATION,
            modelUsed = routedRequest.explicitManualModelId.orEmpty(),
          )
      }

    val allFiles =
      when (val res = gateway.listAllFiles()) {
        is ProjectOperationResult.Success -> res.data
        is ProjectOperationResult.Error ->
          return WorkspaceOrchestrationResult(
            success = false,
            errorMessage = SensitiveDataRedactor.redact(res.message, knownSecrets),
            errorCategory = ProviderErrorCategory.VALIDATION,
            modelUsed = routedRequest.explicitManualModelId.orEmpty(),
          )
      }

    val loadedHistory =
      projectRepository
        .getAiMessagesForConversation(routedRequest.conversationId)
        .filter { !it.isError }
    val rawHistory =
      if (routedRequest.userPrompt.isNotBlank() &&
        loadedHistory.lastOrNull { it.role == ProjectAiRole.USER }?.content?.trim() !=
          routedRequest.userPrompt.trim()
      ) {
        loadedHistory +
          ProjectAiMessage(
            id = "ephemeral_${UUID.randomUUID()}",
            projectId = routedRequest.projectId,
            conversationId = routedRequest.conversationId,
            role = ProjectAiRole.USER,
            content = routedRequest.userPrompt,
            createdAtEpochMs = startedAtMs,
          )
      } else {
        loadedHistory
      }

    val preloadedContents = mutableMapOf<String, String>()
    allFiles
      .filter {
        !it.isDirectory &&
          !SecretFilePolicy.isSecretFilePath(it.path) &&
          (it.path in routedRequest.includedPaths || isManifestPath(it.path))
      }
      .forEach { file ->
        if (!routedRequest.unsavedOverrides.containsKey(file.path)) {
          val read = gateway.readFile(file.path)
          if (read is ProjectOperationResult.Success) {
            preloadedContents[file.path] = read.data.content.orEmpty()
          }
        }
      }

    val readSafeFile: (String) -> String? = { path ->
      if (SecretFilePolicy.isSecretFilePath(path)) {
        null
      } else {
        preloadedContents[path] ?: allFiles.firstOrNull { it.path == path && !it.isDirectory }?.content
      }
    }

    val probeTools = buildWorkspaceToolSpecs(routedRequest.projectId)
    val initialProbeContext =
      WorkspaceContextAssembler.assemble(
        config = configSnap,
        allFiles = allFiles,
        explicitIncludedPaths = routedRequest.includedPaths,
        unsavedOverrides = routedRequest.unsavedOverrides,
        conversationHistory = rawHistory,
        nativeToolsEnabled = true,
        tools = probeTools,
        contextWindowTokens = legacyFallbackRequest?.contextWindowTokens,
        modelId = routedRequest.explicitManualModelId ?: policy.preferredModelId.orEmpty(),
        readFileContent = readSafeFile,
      )

    val totalProbeChars =
      initialProbeContext.systemPrompt.length +
        initialProbeContext.conversationMessages.sumOf { it.content.length }

    val effectivePromptForClassify =
      routedRequest.userPrompt.ifBlank {
        rawHistory.lastOrNull { it.role.name.equals("USER", ignoreCase = true) }?.content.orEmpty()
      }
    val taskClassification: TaskClassification =
      ModelRoutingEngine.classifyTask(
        prompt = effectivePromptForClassify,
        requestedTaskType = routedRequest.requestedTaskType,
        estimatedPromptChars = totalProbeChars,
        includedFileCount = routedRequest.includedPaths.size,
        requiresWorkspaceTools = true,
        policy = policy,
      )

    val providers = providerService.providers.first()
    val excludedConfigModels = mutableSetOf<Pair<String, String>>()
    val excludedKeyIds = mutableSetOf<String>()

    var decision =
      ModelRoutingEngine.selectModel(
        providers = providers,
        policy = policy,
        taskClassification = taskClassification,
        explicitManualConfigId = routedRequest.explicitManualConfigId,
        explicitManualModelId = routedRequest.explicitManualModelId,
        excludedConfigModels = excludedConfigModels,
        excludedKeyIds = excludedKeyIds,
      )

    var activeCandidate = decision.primaryCandidate
    if (activeCandidate == null && legacyFallbackRequest != null) {
      val resolvedConfig = providers.flatMap { it.configs }.firstOrNull { it.id == legacyFallbackRequest.configId }
      val resolvedProvider = providers.firstOrNull { it.id == legacyFallbackRequest.providerId }
      val resolvedModel =
        providers.flatMap { it.models }.firstOrNull {
          it.configId == legacyFallbackRequest.configId && it.modelId == legacyFallbackRequest.modelId
        }
      if (resolvedProvider != null && resolvedConfig != null && resolvedModel != null) {
        val keyRes = ModelRoutingEngine.selectHealthyKeyForConfig(resolvedConfig, excludedKeyIds)
        if (keyRes.hasHealthyAccess) {
          activeCandidate =
            ModelSelectionCandidate(
              provider = resolvedProvider,
              config = resolvedConfig,
              model = resolvedModel,
              apiKey = keyRes.key,
              score = 100.0,
              reason = "Manual selection: ${resolvedProvider.name} · ${resolvedModel.displayName}",
            )
          decision = decision.copy(primaryCandidate = activeCandidate, blockedReason = null)
        }
      }
    }

    val initialCandidate =
      activeCandidate ?: run {
        val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
        val errMsg = SensitiveDataRedactor.redact(decision.blockedReason ?: decision.selectionReason, knownSecrets)
        return WorkspaceOrchestrationResult(
          success = false,
          errorMessage = errMsg,
          errorCategory = ProviderErrorCategory.VALIDATION,
          modelUsed = routedRequest.explicitManualModelId ?: policy.preferredModelId.orEmpty(),
          routingDecision = decision,
          durationMs = duration,
          finalContextBudget = initialProbeContext.breakdown,
        )
      }

    val failoverHops = mutableListOf<FailoverHopRecord>()
    val notices = mutableListOf<String>()
    var activeToolsEnabled = false
    var activeStreamingEnabled = false
    var latestBudgetBreakdown: ContextBudgetBreakdown? = initialProbeContext.breakdown
    var latestSkillPlan: SkillProgressiveContextPlan? = null
    var lastExactInputTokens: Int? = null
    var forceAggressiveForStep = false

    suspend fun resolveCandidateWindow(candidate: ModelSelectionCandidate): Int? {
      val modelMeta =
        providerService.resolveModelMetadata(candidate.config.id, candidate.model.modelId)
          ?: candidate.model
      return modelMeta.contextWindowTokens ?: legacyFallbackRequest?.contextWindowTokens
    }

    suspend fun fitBudgetForCandidate(
      candidate: ModelSelectionCandidate,
      liveLoopMsgs: List<ProviderChatMessage>,
      toolsEnabled: Boolean,
      aggressive: Boolean,
    ): Pair<FittedContextPayload, List<ProviderToolSpec>> {
      val effectiveWindow = resolveCandidateWindow(candidate)
      val modelMeta =
        providerService.resolveModelMetadata(candidate.config.id, candidate.model.modelId)
          ?: candidate.model
      val caps =
        modelMeta.capabilities.ifEmpty { legacyFallbackRequest?.modelCapabilities.orEmpty() }.toSet()

      val skillPlan =
        skillActivationEngine?.planContextForAgent(
          projectId = routedRequest.projectId,
          projectConfig = configSnap,
          userPrompt = effectivePromptForClassify,
          taskType = taskClassification.taskType,
          explicitSelectedSkillIds = routedRequest.explicitSelectedSkillIds,
          providerName = candidate.provider.name,
          adapterType = candidate.config.adapterType,
          modelId = candidate.model.modelId,
          modelCapabilities = caps,
          configuredContextWindowTokens = effectiveWindow,
          nativeToolsEnabled = toolsEnabled,
          registeredTools = toolGateway.registeredToolNames(),
          connectedMcpIntegrations = toolGateway.listConnectedMcpIntegrationIds(routedRequest.projectId),
          knownSecrets = knownSecrets,
        )
      latestSkillPlan = skillPlan

      val stepTools =
        if (toolsEnabled) {
          buildWorkspaceToolSpecs(
            projectId = routedRequest.projectId,
            includeSkillTools = skillPlan != null && skillPlan.exposedCatalogSkillIds.isNotEmpty(),
            includeSkillScriptTool = skillPlan?.scriptExecutionNotices?.isNotEmpty() == true,
          )
        } else {
          emptyList()
        }

      val activeSlugs =
        skillPlan?.activations
          ?.filter { it.skillId in skillPlan.activatedSkillIds }
          ?.map { it.skillSlug }
          .orEmpty()

      val fitted =
        ContextBudgetManager.prepareAndFitBudget(
          config = configSnap,
          allFiles = allFiles,
          explicitIncludedPaths = routedRequest.includedPaths,
          unsavedOverrides = routedRequest.unsavedOverrides,
          conversationHistory = rawHistory,
          liveLoopMessages = liveLoopMsgs,
          nativeToolsEnabled = toolsEnabled,
          tools = stepTools,
          modelId = candidate.model.modelId,
          modelDisplayName = candidate.model.displayName,
          configuredContextWindowTokens = effectiveWindow,
          exactProviderInputTokens = lastExactInputTokens,
          aggressiveCompression = aggressive,
          skillsCatalogText = skillPlan?.metadataCatalogText.orEmpty(),
          activeSkillsText = skillPlan?.activeInstructionsText.orEmpty(),
          activeSkillSlugs = activeSlugs,
          readFileContent = readSafeFile,
        )
      return fitted to stepTools
    }

    suspend fun configureForCandidate(candidate: ModelSelectionCandidate) {
      val modelMeta =
        providerService.resolveModelMetadata(candidate.config.id, candidate.model.modelId)
          ?: candidate.model
      val effectiveCapabilities =
        modelMeta.capabilities.ifEmpty { legacyFallbackRequest?.modelCapabilities.orEmpty() }

      activeToolsEnabled =
        candidate.config.adapterType.supportsNativeToolCalling &&
          (effectiveCapabilities.isEmpty() || ModelCapability.TOOLS in effectiveCapabilities)
      activeStreamingEnabled =
        candidate.config.adapterType.supportsStreaming &&
          (effectiveCapabilities.isEmpty() || ModelCapability.STREAMING in effectiveCapabilities)

      if (!activeToolsEnabled) {
        notices +=
          "Native tool calling is disabled by model metadata; using context-prompt mode (fenced file proposals remain supported)."
      }
      if (!activeStreamingEnabled) {
        notices += "Streaming is disabled by model metadata; waiting for full completion response."
      }
    }

    configureForCandidate(initialCandidate)

    val turnMessages = mutableListOf<ProviderChatMessage>()
    var inToolLoop = false
    val stagedChanges = linkedMapOf<String, PreparedFileChangeInput>()
    val toolTraces = mutableListOf<WorkspaceToolTrace>()
    val failureSignatures = mutableMapOf<String, Int>()
    var totalToolCalls = 0
    val narrativeAccumulator = StringBuilder()

    var accumulatedUsage: ProviderUsageMetadata? = null
    var promptCharsCount = 0
    var completionCharsCount = 0
    var failoverAttempts = 0
    var currentCandidate: ModelSelectionCandidate = initialCandidate

    try {
      for (iteration in 1..MAX_ITERATIONS) {
        currentCoroutineContext().ensureActive()

        var stepSucceeded = false
        var finalStepResult: ProviderChatResult? = null
        var contextRecoveryAttemptedForCandidate = false

        while (true) {
          currentCoroutineContext().ensureActive()
          val candidate = currentCandidate
          val streamingBuffer = StringBuilder()
          val failoverBanner =
            failoverHops.lastOrNull()?.let { hop ->
              "Switched from ${hop.fromProviderName} (${hop.fromModelId}) -> ${candidate.provider.name} (${candidate.model.displayName}): ${hop.reason}"
            }

          val (fitted, stepTools) =
            fitBudgetForCandidate(
              candidate = candidate,
              liveLoopMsgs = if (inToolLoop) turnMessages else emptyList(),
              toolsEnabled = activeToolsEnabled,
              aggressive = forceAggressiveForStep,
            )
          latestBudgetBreakdown = fitted.breakdown

          // Keep working loop synchronized with compressed messages when in loop
          if (!inToolLoop) {
            turnMessages.clear()
            turnMessages.addAll(fitted.conversationMessages)
          } else {
            turnMessages.clear()
            turnMessages.addAll(fitted.conversationMessages)
          }

          onProgress(
            WorkspaceOrchestrationProgress(
              phase = ModelGenerationPhase.WAITING_ON_PROVIDER,
              streamingText = narrativeAccumulator.toString(),
              toolTraces = toolTraces.toList(),
              detail =
                if (iteration == 1) "Contacting ${candidate.provider.name} (${candidate.model.displayName})…"
                else "Sending tool results to ${candidate.model.displayName} (step $iteration/$MAX_ITERATIONS)…",
              activeProviderName = candidate.provider.name,
              activeModelLabel = candidate.model.displayName,
              activeKeyLabel = candidate.apiKey?.label,
              selectionReason = decision.selectionReason,
              failoverNotice = failoverBanner,
              contextBudget = latestBudgetBreakdown,
            )
          )

          var stepResult: ProviderChatResult
          if (fitted.breakdown.exceedsLimit) {
            val blockedMsg =
              "Blocked pre-flight: prompt and reserved reserves require ~${fitted.breakdown.totalRequiredTokens} tokens, exceeding ${candidate.model.displayName}'s ${fitted.breakdown.modelContextLimit} token context window even after compression."
            notices += blockedMsg
            stepResult =
              ProviderChatResult(
                success = false,
                status = ProviderConnectionStatus.CONNECTION_ERROR,
                errorCategory = ProviderErrorCategory.CONTEXT_LENGTH,
                errorMessage = blockedMsg,
                modelUsed = candidate.model.modelId,
              )
          } else {
            promptCharsCount +=
              fitted.systemPrompt.length + turnMessages.sumOf { it.content.length }

            stepResult =
              providerService.streamProjectChat(
                configId = candidate.config.id,
                modelId = candidate.model.modelId,
                systemPrompt = fitted.systemPrompt,
                messages = turnMessages,
                tools = stepTools,
                preferStreaming = activeStreamingEnabled,
                apiKeyId = candidate.apiKey?.id,
                onPhase = { streamPhase ->
                  val mapped =
                    when (streamPhase) {
                      ProviderStreamPhase.THINKING -> ModelGenerationPhase.THINKING
                      ProviderStreamPhase.RESPONDING -> ModelGenerationPhase.STREAMING
                      ProviderStreamPhase.TOOL_CALLING -> ModelGenerationPhase.EXECUTING_TOOLS
                    }
                  onProgress(
                    WorkspaceOrchestrationProgress(
                      phase = mapped,
                      streamingText = buildCombinedPreview(narrativeAccumulator, streamingBuffer),
                      toolTraces = toolTraces.toList(),
                      detail = "${mapped.label} · ${candidate.model.displayName}",
                      activeProviderName = candidate.provider.name,
                      activeModelLabel = candidate.model.displayName,
                      activeKeyLabel = candidate.apiKey?.label,
                      selectionReason = decision.selectionReason,
                      failoverNotice = failoverBanner,
                      contextBudget = latestBudgetBreakdown,
                    )
                  )
                },
                onTextDelta = { delta ->
                  streamingBuffer.append(delta)
                  onProgress(
                    WorkspaceOrchestrationProgress(
                      phase = ModelGenerationPhase.STREAMING,
                      streamingText = buildCombinedPreview(narrativeAccumulator, streamingBuffer),
                      toolTraces = toolTraces.toList(),
                      detail = "Streaming from ${candidate.model.displayName}…",
                      activeProviderName = candidate.provider.name,
                      activeModelLabel = candidate.model.displayName,
                      activeKeyLabel = candidate.apiKey?.label,
                      selectionReason = decision.selectionReason,
                      failoverNotice = failoverBanner,
                      contextBudget = latestBudgetBreakdown,
                    )
                  )
                },
              )

            currentCoroutineContext().ensureActive()

            if (!stepResult.success && activeToolsEnabled && stepResult.unsupportedToolCalling) {
              activeToolsEnabled = false
              notices +=
                "Provider reported native tool calling is unsupported for ${candidate.model.modelId}; retried in plain chat mode."
              val (plainFitted, _) =
                fitBudgetForCandidate(
                  candidate = candidate,
                  liveLoopMsgs = if (inToolLoop) turnMessages else emptyList(),
                  toolsEnabled = false,
                  aggressive = forceAggressiveForStep,
                )
              latestBudgetBreakdown = plainFitted.breakdown
              if (!plainFitted.breakdown.exceedsLimit) {
                stepResult =
                  providerService.streamProjectChat(
                    configId = candidate.config.id,
                    modelId = candidate.model.modelId,
                    systemPrompt = plainFitted.systemPrompt,
                    messages = plainFitted.conversationMessages,
                    tools = emptyList(),
                    preferStreaming = activeStreamingEnabled,
                    apiKeyId = candidate.apiKey?.id,
                    onTextDelta = { delta ->
                      streamingBuffer.clear()
                      streamingBuffer.append(delta)
                      onProgress(
                        WorkspaceOrchestrationProgress(
                          phase = ModelGenerationPhase.STREAMING,
                          streamingText = buildCombinedPreview(narrativeAccumulator, streamingBuffer),
                          toolTraces = toolTraces.toList(),
                          detail = "Streaming from ${candidate.model.displayName}…",
                          activeProviderName = candidate.provider.name,
                          activeModelLabel = candidate.model.displayName,
                          activeKeyLabel = candidate.apiKey?.label,
                          selectionReason = decision.selectionReason,
                          failoverNotice = failoverBanner,
                          contextBudget = latestBudgetBreakdown,
                        )
                      )
                    },
                  )
              }
            }

            if (!stepResult.success && activeStreamingEnabled && stepResult.unsupportedStreaming) {
              activeStreamingEnabled = false
              notices +=
                "Provider rejected SSE streaming for ${candidate.model.modelId}; fell back to non-streaming completion."
              stepResult =
                providerService.streamProjectChat(
                  configId = candidate.config.id,
                  modelId = candidate.model.modelId,
                  systemPrompt = fitted.systemPrompt,
                  messages = turnMessages,
                  tools = stepTools,
                  preferStreaming = false,
                  apiKeyId = candidate.apiKey?.id,
                )
            }
          }

          if (stepResult.success) {
            stepResult.usage?.let { stepUsage ->
              accumulatedUsage = accumulatedUsage?.plus(stepUsage) ?: stepUsage
              val reportedIn = stepUsage.inputTokens
              if (reportedIn != null && reportedIn > 0) {
                lastExactInputTokens = reportedIn
                val totalReq =
                  reportedIn +
                    fitted.breakdown.toolSchemasTokens +
                    fitted.breakdown.reservedOutputTokens +
                    fitted.breakdown.safetyBufferTokens +
                    fitted.breakdown.providerOverheadTokens
                val rem = (fitted.breakdown.modelContextLimit - totalReq).coerceAtLeast(0)
                val util =
                  if (fitted.breakdown.modelContextLimit > 0) {
                    (totalReq.toFloat() / fitted.breakdown.modelContextLimit.toFloat()).coerceIn(0f, 1.5f)
                  } else 1f
                latestBudgetBreakdown =
                  fitted.breakdown.copy(
                    tokenCountSource = TokenCountSource.EXACT_PROVIDER,
                    totalInputTokens = reportedIn,
                    totalRequiredTokens = totalReq,
                    remainingTokens = rem,
                    utilizationFraction = util,
                  )
              }
            }
            completionCharsCount += stepResult.replyText.length + stepResult.toolCalls.sumOf { it.argumentsJson.length }
            forceAggressiveForStep = false
            finalStepResult = stepResult
            stepSucceeded = true
            break
          }

          // Bounded 1-attempt recovery on HTTP CONTEXT_LENGTH before failing over / aborting
          val errCat = stepResult.errorCategory ?: ProviderErrorCategory.UNKNOWN
          if (errCat == ProviderErrorCategory.CONTEXT_LENGTH &&
            !fitted.breakdown.exceedsLimit &&
            !contextRecoveryAttemptedForCandidate
          ) {
            contextRecoveryAttemptedForCandidate = true
            val (compressedAttempt, _) =
              fitBudgetForCandidate(
                candidate = candidate,
                liveLoopMsgs = if (inToolLoop) turnMessages else emptyList(),
                toolsEnabled = activeToolsEnabled,
                aggressive = true,
              )
            latestBudgetBreakdown = compressedAttempt.breakdown
            if (!compressedAttempt.breakdown.exceedsLimit) {
              forceAggressiveForStep = true
              notices +=
                "Model reported CONTEXT_LENGTH; applied bounded context compression (${compressedAttempt.breakdown.totalRequiredTokens}/${compressedAttempt.breakdown.modelContextLimit} tokens) and retried once."
              continue
            }
          }

          // Failure path: determine whether controlled failover (key or fallback candidate) is permitted
          val errMsg =
            SensitiveDataRedactor.redact(
              stepResult.errorMessage ?: "External AI request failed.",
              knownSecrets,
            )
          candidate.apiKey?.id?.let { excludedKeyIds += it }

          val canAttemptKeyFailover =
            policy.allowKeyFailover &&
              (errCat == ProviderErrorCategory.AUTHENTICATION ||
                errCat == ProviderErrorCategory.RATE_LIMIT ||
                errCat == ProviderErrorCategory.PROVIDER_UNAVAILABLE ||
                errCat == ProviderErrorCategory.NETWORK)

          val canAttemptModelFailover =
            when (decision.routingMode) {
              ModelRoutingMode.MANUAL -> policy.allowManualModeFailover
              ModelRoutingMode.AUTOMATIC,
              ModelRoutingMode.PRIORITY,
              ModelRoutingMode.TASK_BASED -> policy.allowFailoverInAutomaticModes
            } &&
              (errCat == ProviderErrorCategory.RATE_LIMIT ||
                errCat == ProviderErrorCategory.PROVIDER_UNAVAILABLE ||
                errCat == ProviderErrorCategory.NETWORK ||
                errCat == ProviderErrorCategory.MODEL_UNAVAILABLE ||
                errCat == ProviderErrorCategory.CONTEXT_LENGTH ||
                errCat == ProviderErrorCategory.AUTHENTICATION)

          var nextCandidate: ModelSelectionCandidate? = null
          var hopReason = ""

          if (failoverAttempts < policy.maxFailoverAttempts) {
            val refreshedProviders = providerService.providers.first()
            val refreshedConfig =
              refreshedProviders.flatMap { it.configs }.firstOrNull { it.id == candidate.config.id }

            if (canAttemptKeyFailover && refreshedConfig != null) {
              val nextKeyRes =
                ModelRoutingEngine.selectHealthyKeyForConfig(refreshedConfig, excludedKeyIds)
              if (nextKeyRes.hasHealthyAccess && nextKeyRes.key != null && nextKeyRes.key.id != candidate.apiKey?.id) {
                nextCandidate = candidate.copy(config = refreshedConfig, apiKey = nextKeyRes.key)
                hopReason =
                  "Key \"${candidate.apiKey?.label ?: "Primary"}\" failed (${errCat.name}); switched to \"${nextKeyRes.key.label}\""
              }
            }

            if (nextCandidate == null && canAttemptModelFailover) {
              excludedConfigModels += (candidate.config.id to candidate.model.modelId)
              val nextDecision =
                ModelRoutingEngine.selectModel(
                  providers = refreshedProviders,
                  policy = policy,
                  taskClassification = taskClassification,
                  explicitManualConfigId = routedRequest.explicitManualConfigId,
                  explicitManualModelId = routedRequest.explicitManualModelId,
                  excludedConfigModels = excludedConfigModels,
                  excludedKeyIds = excludedKeyIds,
                )
              val fallback = nextDecision.primaryCandidate
              if (fallback != null) {
                nextCandidate = fallback
                hopReason =
                  "${candidate.provider.name} (${candidate.model.modelId}) returned ${errCat.name}; failed over to ${fallback.provider.name} (${fallback.model.displayName})"
              }
            }
          }

          if (nextCandidate == null) {
            val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
            val combinedSummary = buildFailoverSummary(failoverHops)
            val terminalNotice =
              SensitiveDataRedactor.redact(
                when {
                  failoverHops.isNotEmpty() ->
                    "$errMsg (Tried ${failoverHops.size} failover step(s), no further healthy fallback available.)"
                  errCat == ProviderErrorCategory.AUTHENTICATION && !canAttemptModelFailover ->
                    "$errMsg (Invalid API key rejected; did not retry failed credential.)"
                  !canAttemptModelFailover && decision.routingMode == ModelRoutingMode.MANUAL ->
                    "$errMsg (Silent model switching is disabled in Manual mode.)"
                  else -> errMsg
                },
                knownSecrets,
              )
            val modelMeta =
              providerService.resolveModelMetadata(candidate.config.id, candidate.model.modelId)
                ?: candidate.model
            val usageRec =
              UsageTrackingService.buildTokenUsageRecord(
                model = modelMeta,
                providerUsage = accumulatedUsage,
                promptCharsEstimate = promptCharsCount,
                completionCharsEstimate = completionCharsCount,
                requestSucceeded = false,
              )

            recordHistoryIfEnabled(
              enabled = routedRequest.recordHistory,
              request = routedRequest,
              candidate = candidate,
              routingMode = decision.routingMode,
              taskClassification = taskClassification,
              selectionReason = decision.selectionReason,
              fallbackOccurred = failoverHops.isNotEmpty(),
              fallbackSummary = combinedSummary,
              status = RequestExecutionStatus.FAILED,
              errorCategory = errCat,
              errorMessage = terminalNotice,
              durationMs = duration,
              tokenUsage = usageRec,
            )

            return WorkspaceOrchestrationResult(
              success = false,
              toolTraces = toolTraces.toList(),
              capabilityNotice =
                SensitiveDataRedactor.redact(notices.distinct().joinToString(" "), knownSecrets)
                  .takeIf { it.isNotBlank() },
              errorMessage = terminalNotice,
              errorCategory = errCat,
              modelUsed = stepResult.modelUsed.ifBlank { candidate.model.modelId },
              providerIdUsed = candidate.provider.id,
              providerNameUsed = candidate.provider.name,
              configIdUsed = candidate.config.id,
              configLabelUsed = candidate.config.label,
              apiKeyIdUsed = candidate.apiKey?.id,
              apiKeyLabelUsed = candidate.apiKey?.label,
              routingDecision = decision,
              failoverHops = failoverHops.toList(),
              fallbackOccurred = failoverHops.isNotEmpty(),
              fallbackSummary = combinedSummary,
              aggregatedUsage = accumulatedUsage,
              tokenUsageRecord = usageRec,
              durationMs = duration,
              finalContextBudget = latestBudgetBreakdown,
            )
          }

          failoverAttempts++
          failoverHops +=
            FailoverHopRecord(
              fromProviderName = candidate.provider.name,
              fromConfigId = candidate.config.id,
              fromModelId = candidate.model.modelId,
              fromKeyLabel = candidate.apiKey?.label,
              errorCategory = errCat,
              errorMessage = errMsg,
              toProviderName = nextCandidate.provider.name,
              toConfigId = nextCandidate.config.id,
              toModelId = nextCandidate.model.modelId,
              toKeyLabel = nextCandidate.apiKey?.label,
              reason = hopReason,
            )
          notices += hopReason
          currentCandidate = nextCandidate
          contextRecoveryAttemptedForCandidate = false
          forceAggressiveForStep = false
          lastExactInputTokens = null
          configureForCandidate(nextCandidate)
        }

        if (!stepSucceeded || finalStepResult == null) break
        val stepResult = finalStepResult

        if (activeStreamingEnabled && !stepResult.streamingUsed && iteration == 1) {
          notices += "Endpoint returned a single JSON response instead of SSE deltas."
        }

        if (stepResult.toolCalls.isEmpty()) {
          val combinedText = buildCombinedPreview(narrativeAccumulator, StringBuilder(stepResult.replyText))
          return finalizeAndRecord(
            routedRequest = routedRequest,
            candidate = currentCandidate,
            decision = decision,
            taskClassification = taskClassification,
            failoverHops = failoverHops,
            accumulatedUsage = accumulatedUsage,
            promptCharsCount = promptCharsCount,
            completionCharsCount = completionCharsCount,
            startedAtMs = startedAtMs,
            rawReplyText = combinedText,
            stagedChanges = stagedChanges,
            toolTraces = toolTraces,
            notices = notices,
            modelUsed = stepResult.modelUsed.ifBlank { currentCandidate.model.modelId },
            knownSecrets = knownSecrets,
            finalBudget = latestBudgetBreakdown,
            skillPlan = latestSkillPlan,
          )
        }

        if (stepResult.replyText.isNotBlank()) {
          if (narrativeAccumulator.isNotEmpty()) narrativeAccumulator.append("\n\n")
          narrativeAccumulator.append(stepResult.replyText.trim())
        }

        inToolLoop = true
        turnMessages +=
          ProviderChatMessage(
            role = "assistant",
            content = stepResult.replyText,
            toolCalls = stepResult.toolCalls,
          )

        val modelPrincipal =
          CallerPrincipal.aiModel(
            providerId = currentCandidate.provider.id,
            configId = currentCandidate.config.id,
            modelId = currentCandidate.model.modelId,
            displayName = currentCandidate.model.displayName,
          )
        val modelFileGateway =
          ProjectWorkspaceFileGateway(
            projectId = routedRequest.projectId,
            projectRepository = projectRepository,
            fileService = fileService,
            permissionEngine = permissionEngine,
            auditLogger = auditLogger,
            callerPrincipal = modelPrincipal,
          )

        var stopDueToRepeatedFailures = false
        for (toolCall in stepResult.toolCalls) {
          currentCoroutineContext().ensureActive()
          totalToolCalls++
          if (totalToolCalls > MAX_TOTAL_TOOL_CALLS) {
            val trace =
              WorkspaceToolTrace(
                id = UUID.randomUUID().toString(),
                toolName = toolCall.name,
                argumentsSummary = ToolExecutionGateway.summarizeArgs(toolCall.argumentsJson),
                outcome = ToolExecutionOutcome.REJECTED,
                summary = "Stopped: exceeded safety cap of $MAX_TOTAL_TOOL_CALLS tool calls per turn.",
                timestampEpochMs = System.currentTimeMillis(),
              )
            toolTraces += trace
            notices += "Tool execution stopped after reaching $MAX_TOTAL_TOOL_CALLS calls."
            return finalizeAndRecord(
              routedRequest = routedRequest,
              candidate = currentCandidate,
              decision = decision,
              taskClassification = taskClassification,
              failoverHops = failoverHops,
              accumulatedUsage = accumulatedUsage,
              promptCharsCount = promptCharsCount,
              completionCharsCount = completionCharsCount,
              startedAtMs = startedAtMs,
              rawReplyText =
                narrativeAccumulator.toString().ifBlank {
                  "Stopped after reaching the per-turn tool execution limit ($MAX_TOTAL_TOOL_CALLS calls). Please continue in a follow-up prompt."
                },
              stagedChanges = stagedChanges,
              toolTraces = toolTraces,
              notices = notices,
              modelUsed = stepResult.modelUsed.ifBlank { currentCandidate.model.modelId },
              knownSecrets = knownSecrets,
              finalBudget = latestBudgetBreakdown,
              skillPlan = latestSkillPlan,
            )
          }

          onProgress(
            WorkspaceOrchestrationProgress(
              phase = ModelGenerationPhase.EXECUTING_TOOLS,
              streamingText = narrativeAccumulator.toString(),
              activeToolName = toolCall.name,
              toolTraces = toolTraces.toList(),
              detail = "Running ${toolCall.name} via security gateway…",
              activeProviderName = currentCandidate.provider.name,
              activeModelLabel = currentCandidate.model.displayName,
              activeKeyLabel = currentCandidate.apiKey?.label,
              selectionReason = decision.selectionReason,
              failoverNotice = failoverHops.lastOrNull()?.reason,
              contextBudget = latestBudgetBreakdown,
            )
          )

          // Non-bypassable single ToolExecutionGateway invocation
          val execOutcome =
            toolGateway.executeTool(
              call = toolCall,
              context =
                ToolExecutionContext(
                  projectId = routedRequest.projectId,
                  principal = modelPrincipal,
                  gateway = modelFileGateway,
                  unsavedOverrides = routedRequest.unsavedOverrides,
                  stagedChanges = stagedChanges,
                  knownSecrets = knownSecrets,
                ),
            )

          toolTraces += execOutcome.trace
          turnMessages +=
            ProviderChatMessage(
              role = "tool",
              content = execOutcome.resultJson,
              toolCallId = toolCall.id,
              toolName = toolCall.name,
            )

          onProgress(
            WorkspaceOrchestrationProgress(
              phase = ModelGenerationPhase.EXECUTING_TOOLS,
              streamingText = narrativeAccumulator.toString(),
              activeToolName = toolCall.name,
              toolTraces = toolTraces.toList(),
              detail = execOutcome.trace.summary,
              activeProviderName = currentCandidate.provider.name,
              activeModelLabel = currentCandidate.model.displayName,
              activeKeyLabel = currentCandidate.apiKey?.label,
              selectionReason = decision.selectionReason,
              failoverNotice = failoverHops.lastOrNull()?.reason,
              contextBudget = latestBudgetBreakdown,
            )
          )

          if (
            execOutcome.trace.outcome == ToolExecutionOutcome.FAILED ||
              execOutcome.trace.outcome == ToolExecutionOutcome.REJECTED
          ) {
            val sig = "${toolCall.name}:${execOutcome.trace.summary}"
            val count = (failureSignatures[sig] ?: 0) + 1
            failureSignatures[sig] = count
            if (count >= MAX_REPEATED_FAILURES) {
              stopDueToRepeatedFailures = true
              notices +=
                "Stopped tool loop after $MAX_REPEATED_FAILURES repeated failures on ${toolCall.name}."
              break
            }
          }
        }

        if (stopDueToRepeatedFailures) {
          return finalizeAndRecord(
            routedRequest = routedRequest,
            candidate = currentCandidate,
            decision = decision,
            taskClassification = taskClassification,
            failoverHops = failoverHops,
            accumulatedUsage = accumulatedUsage,
            promptCharsCount = promptCharsCount,
            completionCharsCount = completionCharsCount,
            startedAtMs = startedAtMs,
            rawReplyText =
              narrativeAccumulator.toString().ifBlank {
                "Model repeated an invalid workspace tool call $MAX_REPEATED_FAILURES times. Review tool trace details below."
              },
            stagedChanges = stagedChanges,
            toolTraces = toolTraces,
            notices = notices,
            modelUsed = stepResult.modelUsed.ifBlank { currentCandidate.model.modelId },
            knownSecrets = knownSecrets,
            finalBudget = latestBudgetBreakdown,
            skillPlan = latestSkillPlan,
          )
        }
      }

      notices += "Reached maximum orchestration step limit ($MAX_ITERATIONS iterations)."
      return finalizeAndRecord(
        routedRequest = routedRequest,
        candidate = currentCandidate,
        decision = decision,
        taskClassification = taskClassification,
        failoverHops = failoverHops,
        accumulatedUsage = accumulatedUsage,
        promptCharsCount = promptCharsCount,
        completionCharsCount = completionCharsCount,
        startedAtMs = startedAtMs,
        rawReplyText =
          narrativeAccumulator.toString().ifBlank {
            "Completed $MAX_ITERATIONS workspace tool steps. Review staged changes below or continue with a follow-up message."
          },
        stagedChanges = stagedChanges,
        toolTraces = toolTraces,
        notices = notices,
        modelUsed = currentCandidate.model.modelId,
        knownSecrets = knownSecrets,
        finalBudget = latestBudgetBreakdown,
        skillPlan = latestSkillPlan,
      )
    } catch (ce: CancellationException) {
      val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
      withContext(NonCancellable) {
        val usageRec =
          UsageTrackingService.buildTokenUsageRecord(
            model = currentCandidate.model,
            providerUsage = accumulatedUsage,
            promptCharsEstimate = promptCharsCount,
            completionCharsEstimate = completionCharsCount,
            requestSucceeded = false,
          )
        recordHistoryIfEnabled(
          enabled = routedRequest.recordHistory,
          request = routedRequest,
          candidate = currentCandidate,
          routingMode = decision.routingMode,
          taskClassification = taskClassification,
          selectionReason = decision.selectionReason,
          fallbackOccurred = failoverHops.isNotEmpty(),
          fallbackSummary = buildFailoverSummary(failoverHops),
          status = RequestExecutionStatus.CANCELLED,
          errorCategory = null,
          errorMessage = "Cancelled by user or permission revocation.",
          durationMs = duration,
          tokenUsage = usageRec,
        )
      }
      throw ce
    }
  }

  private suspend fun finalizeAndRecord(
    routedRequest: RoutedWorkspaceRequest,
    candidate: ModelSelectionCandidate,
    decision: ModelSelectionDecision,
    taskClassification: TaskClassification,
    failoverHops: List<FailoverHopRecord>,
    accumulatedUsage: ProviderUsageMetadata?,
    promptCharsCount: Int,
    completionCharsCount: Int,
    startedAtMs: Long,
    rawReplyText: String,
    stagedChanges: Map<String, PreparedFileChangeInput>,
    toolTraces: List<WorkspaceToolTrace>,
    notices: List<String>,
    modelUsed: String,
    knownSecrets: List<String>,
    finalBudget: ContextBudgetBreakdown?,
    skillPlan: SkillProgressiveContextPlan? = null,
  ): WorkspaceOrchestrationResult {
    val parsedInline = ProjectAiCodingHelper.parseResponse(rawReplyText)
    val mergedChanges = linkedMapOf<String, PreparedFileChangeInput>()
    parsedInline.proposedChanges.forEach { change ->
      if (!SecretFilePolicy.isSecretFilePath(change.path)) {
        mergedChanges[change.path] =
          PreparedFileChangeInput(
            path = change.path,
            operation = ChangeOperationType.MODIFY,
            proposedContent = change.content,
          )
      }
    }
    stagedChanges.forEach { (path, input) -> mergedChanges[path] = input }

    val assistantMsgId = UUID.randomUUID().toString()
    val changeInputs = mergedChanges.values.toList()
    var stagingErrorNotice: String? = null
    val preparedChangeSet =
      if (changeInputs.isNotEmpty()) {
        when (
          val prep =
            changeReviewService.prepareChangeSet(
              projectId = routedRequest.projectId,
              inputs = changeInputs,
              summary = "Changes proposed by ${candidate.provider.name} (${candidate.model.displayName})",
              conversationId = routedRequest.conversationId,
              messageId = assistantMsgId,
              providerName = candidate.provider.name,
              modelId = modelUsed,
              unsavedEditorFiles = emptyMap(),
            )
        ) {
          is ProjectOperationResult.Success -> prep.data
          is ProjectOperationResult.Error -> {
            stagingErrorNotice = "\n\n[Note: Could not stage proposed change set: ${prep.message}]"
            null
          }
        }
      } else {
        null
      }

    val cleanMessage =
      SensitiveDataRedactor.redact(
        (parsedInline.cleanMessage.ifBlank {
          if (changeInputs.isNotEmpty()) {
            "Prepared ${changeInputs.size} workspace change(s) for review."
          } else {
            "Completed workspace request."
          }
        }) + stagingErrorNotice.orEmpty(),
        knownSecrets,
      )

    val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
    val latestModelMeta =
      providerService.resolveModelMetadata(candidate.config.id, modelUsed) ?: candidate.model
    val usageRecord =
      UsageTrackingService.buildTokenUsageRecord(
        model = latestModelMeta,
        providerUsage = accumulatedUsage,
        promptCharsEstimate = promptCharsCount,
        completionCharsEstimate = completionCharsCount,
        requestSucceeded = true,
      )
    val fallbackSummary = buildFailoverSummary(failoverHops)

    recordHistoryIfEnabled(
      enabled = routedRequest.recordHistory,
      request = routedRequest,
      candidate = candidate,
      routingMode = decision.routingMode,
      taskClassification = taskClassification,
      selectionReason = decision.selectionReason,
      fallbackOccurred = failoverHops.isNotEmpty(),
      fallbackSummary = fallbackSummary,
      status = RequestExecutionStatus.SUCCEEDED,
      errorCategory = null,
      errorMessage = null,
      durationMs = duration,
      tokenUsage = usageRecord,
    )

    if (skillActivationEngine != null && skillPlan != null) {
      skillActivationEngine.recordPlanTelemetry(
        plan = skillPlan,
        projectId = routedRequest.projectId,
        teamSessionId = null,
        agentId = "workspace_ai",
        agentLabel = "${candidate.provider.name} · ${candidate.model.displayName}",
        modelId = modelUsed,
        providerName = candidate.provider.name,
        taskSummary = routedRequest.userPrompt.ifBlank { "Workspace AI turn" },
        mcpToolsUsed = toolTraces.filter { it.toolName.startsWith("mcp__") }.map { it.toolName }.distinct(),
        knownSecrets = knownSecrets,
      )
    }

    val activeSkillSlugs =
      finalBudget?.activeSkillSlugs?.takeIf { it.isNotEmpty() }
        ?: skillPlan?.activations?.filter { it.skillId in skillPlan.activatedSkillIds }?.map { it.skillSlug }.orEmpty()

    return WorkspaceOrchestrationResult(
      success = true,
      replyText = cleanMessage,
      proposedFiles =
        changeInputs.map { ProposedFileChange(it.path, it.proposedContent.orEmpty()) },
      changeSet = preparedChangeSet,
      assistantMessageId = assistantMsgId,
      toolTraces = toolTraces,
      capabilityNotice =
        SensitiveDataRedactor.redact(notices.distinct().joinToString(" "), knownSecrets)
          .takeIf { it.isNotBlank() },
      modelUsed = modelUsed,
      providerIdUsed = candidate.provider.id,
      providerNameUsed = candidate.provider.name,
      configIdUsed = candidate.config.id,
      configLabelUsed = candidate.config.label,
      apiKeyIdUsed = candidate.apiKey?.id,
      apiKeyLabelUsed = candidate.apiKey?.label,
      routingDecision = decision,
      failoverHops = failoverHops.toList(),
      fallbackOccurred = failoverHops.isNotEmpty(),
      fallbackSummary = fallbackSummary,
      aggregatedUsage = accumulatedUsage,
      tokenUsageRecord = usageRecord,
      durationMs = duration,
      finalContextBudget = finalBudget,
      activeSkillSlugs = activeSkillSlugs,
      skillCompatibilitySummary = skillPlan?.activeCompatibilitySummary,
    )
  }

  private suspend fun recordHistoryIfEnabled(
    enabled: Boolean,
    request: RoutedWorkspaceRequest,
    candidate: ModelSelectionCandidate,
    routingMode: ModelRoutingMode,
    taskClassification: TaskClassification,
    selectionReason: String,
    fallbackOccurred: Boolean,
    fallbackSummary: String?,
    status: RequestExecutionStatus,
    errorCategory: ProviderErrorCategory?,
    errorMessage: String?,
    durationMs: Long,
    tokenUsage: TokenUsageRecord,
  ) {
    if (!enabled) return
    val resolvedProjectName =
      request.projectName?.takeIf { it.isNotBlank() }
        ?: projectRepository.getProjectById(request.projectId)?.name
    providerService.recordRequestHistory(
      AiRequestHistoryRecord(
        id = UUID.randomUUID().toString(),
        projectId = request.projectId,
        projectName = resolvedProjectName,
        conversationId = request.conversationId,
        providerId = candidate.provider.id,
        providerName = candidate.provider.name,
        configId = candidate.config.id,
        configLabel = candidate.config.label,
        modelId = candidate.model.modelId,
        apiKeyId = candidate.apiKey?.id,
        apiKeyLabel = candidate.apiKey?.label,
        routingMode = routingMode,
        taskType = taskClassification.taskType,
        selectionReason = ProviderValidation.sanitizeMessage(selectionReason, null),
        fallbackOccurred = fallbackOccurred,
        fallbackSummary = fallbackSummary,
        status = status,
        errorCategory = errorCategory,
        errorMessage = errorMessage?.let { ProviderValidation.sanitizeMessage(it, null) },
        durationMs = durationMs,
        inputTokens = tokenUsage.inputTokens,
        outputTokens = tokenUsage.outputTokens,
        totalTokens = tokenUsage.totalTokens,
        cachedTokens = tokenUsage.cachedTokens,
        usageSource = tokenUsage.usageSource,
        estimatedCostUsd = tokenUsage.estimatedCostUsd,
        costSource = tokenUsage.costSource,
        createdAtEpochMs = System.currentTimeMillis(),
      )
    )
  }

  private fun buildFailoverSummary(hops: List<FailoverHopRecord>): String? =
    if (hops.isEmpty()) null
    else hops.joinToString(" -> ") { "${it.fromProviderName}/${it.fromModelId} (${it.errorCategory.name}) -> ${it.toProviderName ?: ""}/${it.toModelId ?: ""}" }

  private fun buildCombinedPreview(narrative: StringBuilder, currentBuffer: StringBuilder): String {
    val prev = narrative.toString().trim()
    val curr = currentBuffer.toString()
    return when {
      prev.isEmpty() -> curr
      curr.isBlank() -> prev
      else -> "$prev\n\n$curr"
    }
  }

  private fun isManifestPath(path: String): Boolean = ToolExecutionGateway.isManifestPath(path)

  private suspend fun buildWorkspaceToolSpecs(
    projectId: String,
    includeSkillTools: Boolean = false,
    includeSkillScriptTool: Boolean = false,
  ): List<ProviderToolSpec> {
    val mcpCap = maxMcpToolsInContext().coerceIn(0, 64)
    val mcpTools = toolGateway.listMcpToolSpecsForProject(projectId, maxTools = mcpCap)
    val skillTools =
      if (includeSkillTools) {
        SkillToolRegistrar.skillToolSpecs(includeScriptTool = includeSkillScriptTool)
          .filter { toolGateway.isToolRegistered(it.name) }
      } else {
        emptyList()
      }
    return defaultToolSpecs() + mcpTools + skillTools
  }

  companion object {
    const val MAX_ITERATIONS = 8
    const val MAX_TOTAL_TOOL_CALLS = 20
    const val MAX_REPEATED_FAILURES = 3
    const val MAX_FILE_READ_CHARS = 32_768
    const val MAX_TOOL_ARGS_CHARS = 128_000

    fun defaultToolSpecs(): List<ProviderToolSpec> =
      listOf(
        ProviderToolSpec(
          name = "inspect_project",
          description =
            "Inspect active project metadata, framework, runtime, build compatibility, and detected dependency manifests.",
          parametersJsonSchema =
            """{"type":"object","properties":{}}""",
        ),
        ProviderToolSpec(
          name = "list_files",
          description =
            "List files and directories inside the active Oasis project. Leave directoryPath empty to list all files.",
          parametersJsonSchema =
            """{"type":"object","properties":{"directoryPath":{"type":"string","description":"Optional relative directory path within the project."}}}""",
        ),
        ProviderToolSpec(
          name = "read_file",
          description =
            "Read the UTF-8 contents of a file inside the active Oasis project. Reflects unsaved editor changes when present.",
          parametersJsonSchema =
            """{"type":"object","properties":{"path":{"type":"string","description":"Relative file path inside the project."}},"required":["path"]}""",
        ),
        ProviderToolSpec(
          name = "create_file",
          description =
            "Propose creating a new file in the active project. Staged in Oasis Change Review diff for user approval before writing to disk.",
          parametersJsonSchema =
            """{"type":"object","properties":{"path":{"type":"string","description":"Relative path for the new file."},"content":{"type":"string","description":"Complete UTF-8 file contents."}},"required":["path","content"]}""",
        ),
        ProviderToolSpec(
          name = "edit_file",
          description =
            "Propose updating an existing file in the active project with full replacement content. Staged in Oasis Change Review diff for user approval.",
          parametersJsonSchema =
            """{"type":"object","properties":{"path":{"type":"string","description":"Relative path of the existing file."},"content":{"type":"string","description":"Complete updated UTF-8 file contents."}},"required":["path","content"]}""",
        ),
        ProviderToolSpec(
          name = "rename_file",
          description =
            "Propose renaming a single file within its directory. Staged in Oasis Change Review for user approval.",
          parametersJsonSchema =
            """{"type":"object","properties":{"oldPath":{"type":"string","description":"Current relative path of the file."},"newName":{"type":"string","description":"New filename without directory separators."}},"required":["oldPath","newName"]}""",
        ),
        ProviderToolSpec(
          name = "delete_file",
          description =
            "Propose deleting a single file from the active project. Staged in Oasis Change Review for explicit user confirmation.",
          parametersJsonSchema =
            """{"type":"object","properties":{"path":{"type":"string","description":"Relative path of the file to delete."}},"required":["path"]}""",
        ),
        ProviderToolSpec(
          name = "create_directory",
          description =
            "Create an empty directory inside the active project workspace.",
          parametersJsonSchema =
            """{"type":"object","properties":{"path":{"type":"string","description":"Relative directory path to create."}},"required":["path"]}""",
        ),
      )
  }
}
