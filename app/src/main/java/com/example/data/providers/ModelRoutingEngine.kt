package com.example.data.providers

import com.example.domain.model.AIProvider
import com.example.domain.model.ModelCapability
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.ModelSelectionCandidate
import com.example.domain.model.ModelSelectionDecision
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderApiConfig
import com.example.domain.model.ProviderApiKeyEntry
import com.example.domain.model.ProviderConnectionStatus
import com.example.domain.model.ProviderModel
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.TaskComplexity
import com.example.domain.model.WorkspaceTaskType
import java.util.Locale

data class TaskClassification(
  val taskType: WorkspaceTaskType,
  val complexity: TaskComplexity,
  val requiredCapabilities: List<ModelCapability>,
  val estimatedContextTokens: Int,
  val reason: String,
)

/**
 * Intelligent model selection and candidate ranking engine.
 * Never fabricates model capabilities, never probes unconfigured models, and cleanly supports
 * Manual, Automatic, Priority, and Task-Based routing plus future role-based team assignments.
 */
object ModelRoutingEngine {

  fun classifyTask(
    prompt: String,
    requestedTaskType: WorkspaceTaskType = WorkspaceTaskType.AUTO_DETECT,
    estimatedPromptChars: Int = prompt.length,
    includedFileCount: Int = 0,
    requiresWorkspaceTools: Boolean = false,
    policy: RoutingPolicyConfig = RoutingPolicyConfig(),
  ): TaskClassification {
    val normalized = prompt.trim().lowercase(Locale.US)
    val baseTokens = (estimatedPromptChars.coerceAtLeast(prompt.length) / 4).coerceAtLeast(1)
    val estimatedContextTokens = baseTokens + if (requiresWorkspaceTools) 800 else 0

    val resolvedTask =
      if (requestedTaskType != WorkspaceTaskType.AUTO_DETECT) {
        requestedTaskType
      } else {
        detectTaskType(
          normalizedPrompt = normalized,
          estimatedContextTokens = estimatedContextTokens,
          includedFileCount = includedFileCount,
        )
      }

    val complexity =
      when (resolvedTask) {
        WorkspaceTaskType.ARCHITECTURE_PLANNING,
        WorkspaceTaskType.LARGE_CONTEXT_ANALYSIS -> TaskComplexity.COMPLEX
        WorkspaceTaskType.BUG_DEBUGGING ->
          if (estimatedContextTokens >= 6_000 || includedFileCount >= 3 || prompt.length > 500) {
            TaskComplexity.COMPLEX
          } else {
            TaskComplexity.STANDARD
          }
        WorkspaceTaskType.CODE_GENERATION,
        WorkspaceTaskType.CODE_REVIEW ->
          if (estimatedContextTokens >= 10_000 || includedFileCount >= 4 || prompt.length > 800) {
            TaskComplexity.COMPLEX
          } else {
            TaskComplexity.STANDARD
          }
        WorkspaceTaskType.CODE_EXPLANATION,
        WorkspaceTaskType.GENERAL_CHAT ->
          if (prompt.length < 350 && includedFileCount <= 1 && estimatedContextTokens < 4_000) {
            TaskComplexity.SIMPLE
          } else {
            TaskComplexity.STANDARD
          }
        WorkspaceTaskType.AUTO_DETECT -> TaskComplexity.STANDARD
      }

    val configuredCaps = policy.taskPreferredCapabilities[resolvedTask].orEmpty()
    val requiredCaps =
      buildList {
        addAll(configuredCaps)
        if (requiresWorkspaceTools && ModelCapability.TOOLS !in this) {
          add(ModelCapability.TOOLS)
        }
        if (resolvedTask == WorkspaceTaskType.CODE_GENERATION && ModelCapability.CODING !in this) {
          add(ModelCapability.CODING)
        }
        if (
          (resolvedTask == WorkspaceTaskType.ARCHITECTURE_PLANNING ||
            resolvedTask == WorkspaceTaskType.BUG_DEBUGGING) &&
            ModelCapability.REASONING !in this
        ) {
          add(ModelCapability.REASONING)
        }
        if (
          resolvedTask == WorkspaceTaskType.CODE_EXPLANATION &&
            complexity == TaskComplexity.SIMPLE &&
            ModelCapability.FAST !in this &&
            configuredCaps.isEmpty()
        ) {
          add(ModelCapability.FAST)
        }
      }

    val sourceLabel =
      if (requestedTaskType == WorkspaceTaskType.AUTO_DETECT) "Auto-detected" else "Selected"
    val reason =
      "$sourceLabel ${resolvedTask.displayName} (${complexity.displayName}, ~${estimatedContextTokens} est. ctx tokens)"

    return TaskClassification(
      taskType = resolvedTask,
      complexity = complexity,
      requiredCapabilities = requiredCaps,
      estimatedContextTokens = estimatedContextTokens,
      reason = reason,
    )
  }

  private fun detectTaskType(
    normalizedPrompt: String,
    estimatedContextTokens: Int,
    includedFileCount: Int,
  ): WorkspaceTaskType {
    if (estimatedContextTokens >= 24_000 || includedFileCount >= 6) {
      return WorkspaceTaskType.LARGE_CONTEXT_ANALYSIS
    }
    if (
      containsAny(
        normalizedPrompt,
        "architecture",
        "design system",
        "refactor",
        "migration",
        "multi-module",
        "plan out",
        "system design",
      )
    ) {
      return WorkspaceTaskType.ARCHITECTURE_PLANNING
    }
    if (
      containsAny(
        normalizedPrompt,
        "bug",
        "fix",
        "crash",
        "error",
        "exception",
        "stack trace",
        "failing test",
        "debug",
        "broken",
      )
    ) {
      return WorkspaceTaskType.BUG_DEBUGGING
    }
    if (
      containsAny(
        normalizedPrompt,
        "review",
        "audit",
        "security check",
        "code quality",
        "inspect changes",
      )
    ) {
      return WorkspaceTaskType.CODE_REVIEW
    }
    if (
      containsAny(
        normalizedPrompt,
        "explain",
        "what does",
        "how does",
        "summarize",
        "summary",
        "walk me through",
      )
    ) {
      return WorkspaceTaskType.CODE_EXPLANATION
    }
    if (
      containsAny(
        normalizedPrompt,
        "implement",
        "create ",
        "write ",
        "generate",
        "add ",
        "build ",
        "update ",
        "modify ",
        "screen",
        "component",
      )
    ) {
      return WorkspaceTaskType.CODE_GENERATION
    }
    return WorkspaceTaskType.GENERAL_CHAT
  }

  fun selectModel(
    providers: List<AIProvider>,
    policy: RoutingPolicyConfig,
    taskClassification: TaskClassification,
    explicitManualConfigId: String? = null,
    explicitManualModelId: String? = null,
    excludedConfigModels: Set<Pair<String, String>> = emptySet(),
    excludedKeyIds: Set<String> = emptySet(),
    nowEpochMs: Long = System.currentTimeMillis(),
  ): ModelSelectionDecision {
    val allEntries = collectConfiguredModels(providers)
    if (allEntries.isEmpty()) {
      return ModelSelectionDecision(
        routingMode = policy.routingMode,
        detectedTaskType = taskClassification.taskType,
        complexity = taskClassification.complexity,
        estimatedContextTokens = taskClassification.estimatedContextTokens,
        primaryCandidate = null,
        fallbackCandidates = emptyList(),
        selectionReason = "No enabled providers or models are configured.",
        blockedReason = "Add and enable an AI provider with at least one model in Providers.",
      )
    }

    if (policy.routingMode == ModelRoutingMode.MANUAL) {
      return selectManual(
        allEntries = allEntries,
        policy = policy,
        taskClassification = taskClassification,
        explicitManualConfigId = explicitManualConfigId,
        explicitManualModelId = explicitManualModelId,
        excludedConfigModels = excludedConfigModels,
        excludedKeyIds = excludedKeyIds,
        nowEpochMs = nowEpochMs,
      )
    }

    val eligible =
      filterEligibleEntries(
        allEntries = allEntries,
        taskClassification = taskClassification,
        excludedConfigModels = excludedConfigModels,
        excludedKeyIds = excludedKeyIds,
        nowEpochMs = nowEpochMs,
      )

    if (eligible.candidates.isEmpty()) {
      return ModelSelectionDecision(
        routingMode = policy.routingMode,
        detectedTaskType = taskClassification.taskType,
        complexity = taskClassification.complexity,
        estimatedContextTokens = taskClassification.estimatedContextTokens,
        primaryCandidate = null,
        fallbackCandidates = emptyList(),
        selectionReason = "No healthy eligible model matched routing rules.",
        blockedReason = eligible.diagnosticBlockReason
          ?: "All configured models are disabled, cooling down from rate limits, have invalid keys, or lack required context length.",
      )
    }

    val ranked: List<ModelSelectionCandidate> =
      when (policy.routingMode) {
        ModelRoutingMode.PRIORITY ->
          rankPriorityMode(
            candidates = eligible.candidates,
            policy = policy,
          )
        ModelRoutingMode.AUTOMATIC ->
          rankAutomaticMode(
            candidates = eligible.candidates,
            taskClassification = taskClassification,
          )
        ModelRoutingMode.TASK_BASED ->
          rankTaskBasedMode(
            candidates = eligible.candidates,
            taskClassification = taskClassification,
          )
        ModelRoutingMode.MANUAL -> emptyList()
      }

    val primary = ranked.firstOrNull()
    val fallbacks =
      if (policy.allowFailoverInAutomaticModes && ranked.size > 1) {
        ranked.drop(1)
      } else {
        emptyList()
      }

    if (primary == null) {
      val reason =
        if (policy.routingMode == ModelRoutingMode.PRIORITY && policy.priorityOrder.isNotEmpty()) {
          "None of the models in your Priority Queue are currently healthy and available."
        } else {
          "No eligible model available for ${policy.routingMode.displayName}."
        }
      return ModelSelectionDecision(
        routingMode = policy.routingMode,
        detectedTaskType = taskClassification.taskType,
        complexity = taskClassification.complexity,
        estimatedContextTokens = taskClassification.estimatedContextTokens,
        primaryCandidate = null,
        fallbackCandidates = emptyList(),
        selectionReason = reason,
        blockedReason = reason,
      )
    }

    return ModelSelectionDecision(
      routingMode = policy.routingMode,
      detectedTaskType = taskClassification.taskType,
      complexity = taskClassification.complexity,
      estimatedContextTokens = taskClassification.estimatedContextTokens,
      primaryCandidate = primary,
      fallbackCandidates = fallbacks,
      selectionReason = primary.reason,
      blockedReason = null,
    )
  }

  /**
   * Clean reusable entrypoint for future role-based multi-agent workflows (e.g. Create Teams),
   * reusing Oasis Corp's exact configured providers, capabilities, health, and priority metadata.
   */
  fun selectModelForRole(
    roleName: String,
    roleDescription: String,
    requiredCapabilities: List<ModelCapability>,
    estimatedContextTokens: Int,
    providers: List<AIProvider>,
    policy: RoutingPolicyConfig,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): ModelSelectionDecision {
    val classification =
      TaskClassification(
        taskType =
          when {
            ModelCapability.REASONING in requiredCapabilities -> WorkspaceTaskType.ARCHITECTURE_PLANNING
            ModelCapability.CODING in requiredCapabilities -> WorkspaceTaskType.CODE_GENERATION
            ModelCapability.FAST in requiredCapabilities -> WorkspaceTaskType.CODE_EXPLANATION
            else -> WorkspaceTaskType.GENERAL_CHAT
          },
        complexity =
          if (ModelCapability.REASONING in requiredCapabilities || estimatedContextTokens >= 12_000) {
            TaskComplexity.COMPLEX
          } else {
            TaskComplexity.STANDARD
          },
        requiredCapabilities = requiredCapabilities,
        estimatedContextTokens = estimatedContextTokens.coerceAtLeast(1),
        reason = "Role \"$roleName\" ($roleDescription)",
      )
    return selectModel(
      providers = providers,
      policy = policy.copy(routingMode = ModelRoutingMode.TASK_BASED),
      taskClassification = classification,
      nowEpochMs = nowEpochMs,
    )
  }

  private fun selectManual(
    allEntries: List<RawEntry>,
    policy: RoutingPolicyConfig,
    taskClassification: TaskClassification,
    explicitManualConfigId: String?,
    explicitManualModelId: String?,
    excludedConfigModels: Set<Pair<String, String>>,
    excludedKeyIds: Set<String>,
    nowEpochMs: Long,
  ): ModelSelectionDecision {
    val targetConfigId = explicitManualConfigId ?: policy.preferredConfigId
    val targetModelId = explicitManualModelId ?: policy.preferredModelId

    val exactEntry =
      if (!targetConfigId.isNullOrBlank() && !targetModelId.isNullOrBlank()) {
        allEntries.firstOrNull {
          it.config.id == targetConfigId && it.model.modelId == targetModelId
        }
      } else {
        null
      }

    if (exactEntry == null) {
      return ModelSelectionDecision(
        routingMode = ModelRoutingMode.MANUAL,
        detectedTaskType = taskClassification.taskType,
        complexity = taskClassification.complexity,
        estimatedContextTokens = taskClassification.estimatedContextTokens,
        primaryCandidate = null,
        fallbackCandidates = emptyList(),
        selectionReason = "Manual mode requires a selected provider and model.",
        blockedReason = "Select a valid provider and model, or switch Routing Mode to Automatic / Priority / Task-Based.",
      )
    }

    val isExcluded = (exactEntry.config.id to exactEntry.model.modelId) in excludedConfigModels
    val healthyKey =
      if (!isExcluded) {
        selectHealthyKeyForConfig(exactEntry.config, excludedKeyIds, nowEpochMs)
      } else {
        KeyResolutionResult(key = null, hasHealthyAccess = false, blockReason = "Excluded after failure.")
      }

    val primary =
      if (!isExcluded && healthyKey.hasHealthyAccess) {
        ModelSelectionCandidate(
          provider = exactEntry.provider,
          config = exactEntry.config,
          model = exactEntry.model,
          apiKey = healthyKey.key,
          score = 100.0,
          reason =
            buildString {
              append("Manual selection: ${exactEntry.provider.name} · ${exactEntry.model.displayName}")
              healthyKey.key?.let { append(" (${it.label})") }
            },
        )
      } else {
        null
      }

    val fallbacks =
      if (policy.allowManualModeFailover) {
        val eligibleOthers =
          filterEligibleEntries(
            allEntries = allEntries,
            taskClassification = taskClassification,
            excludedConfigModels =
              excludedConfigModels + (exactEntry.config.id to exactEntry.model.modelId),
            excludedKeyIds = excludedKeyIds,
            nowEpochMs = nowEpochMs,
          )
        rankAutomaticMode(eligibleOthers.candidates, taskClassification)
      } else {
        emptyList()
      }

    if (primary == null) {
      if (policy.allowManualModeFailover && fallbacks.isNotEmpty()) {
        val promoted = fallbacks.first()
        return ModelSelectionDecision(
          routingMode = ModelRoutingMode.MANUAL,
          detectedTaskType = taskClassification.taskType,
          complexity = taskClassification.complexity,
          estimatedContextTokens = taskClassification.estimatedContextTokens,
          primaryCandidate =
            promoted.copy(
              reason = "Manual model unavailable (${healthyKey.blockReason ?: "unhealthy"}); failover enabled -> ${promoted.model.displayName}"
            ),
          fallbackCandidates = fallbacks.drop(1),
          selectionReason =
            "Manual target unavailable (${healthyKey.blockReason ?: "error"}); using failover target ${promoted.provider.name} · ${promoted.model.displayName}.",
          blockedReason = null,
        )
      }

      return ModelSelectionDecision(
        routingMode = ModelRoutingMode.MANUAL,
        detectedTaskType = taskClassification.taskType,
        complexity = taskClassification.complexity,
        estimatedContextTokens = taskClassification.estimatedContextTokens,
        primaryCandidate = null,
        fallbackCandidates = emptyList(),
        selectionReason =
          "Manual selection \"${exactEntry.model.displayName}\" is currently unavailable.",
        blockedReason =
          healthyKey.blockReason
            ?: "Selected manual model cannot run right now (Manual failover is disabled to prevent silent model switching).",
      )
    }

    return ModelSelectionDecision(
      routingMode = ModelRoutingMode.MANUAL,
      detectedTaskType = taskClassification.taskType,
      complexity = taskClassification.complexity,
      estimatedContextTokens = taskClassification.estimatedContextTokens,
      primaryCandidate = primary,
      fallbackCandidates = fallbacks,
      selectionReason = primary.reason,
      blockedReason = null,
    )
  }

  private fun rankPriorityMode(
    candidates: List<BuiltCandidate>,
    policy: RoutingPolicyConfig,
  ): List<ModelSelectionCandidate> {
    if (policy.priorityOrder.isEmpty()) {
      return candidates
        .sortedWith(
          compareBy<BuiltCandidate> { it.entry.model.priorityOrder }
            .thenByDescending { it.entry.model.isDefault }
            .thenBy { it.entry.model.displayName.lowercase(Locale.US) }
        )
        .mapIndexed { idx, item ->
          item.toSelectionCandidate(
            score = (1000 - idx).toDouble(),
            reason =
              "Priority #${idx + 1} (model order): ${item.entry.provider.name} · ${item.entry.model.displayName}" +
                (item.key?.let { " [${it.label}]" } ?: ""),
          )
        }
    }

    val candidateByKey = candidates.associateBy { "${it.entry.config.id}::${it.entry.model.modelId}" }
    val ordered = mutableListOf<ModelSelectionCandidate>()
    policy.priorityOrder.forEachIndexed { index, pref ->
      val match = candidateByKey[pref.key] ?: return@forEachIndexed
      ordered +=
        match.toSelectionCandidate(
          score = (1000 - index).toDouble(),
          reason =
            "Priority #${index + 1}: ${match.entry.provider.name} · ${match.entry.model.displayName}" +
              (match.key?.let { " [${it.label}]" } ?: ""),
        )
    }
    return ordered
  }

  private fun rankAutomaticMode(
    candidates: List<BuiltCandidate>,
    taskClassification: TaskClassification,
  ): List<ModelSelectionCandidate> {
    return candidates
      .map { item ->
        val config = item.entry.config
        val model = item.entry.model
        val key = item.key
        val effectiveStatus = key?.connectionStatus ?: config.connectionStatus
        val effectiveLatency = key?.lastLatencyMs ?: config.diagnostics.lastLatencyMs
        val failures = key?.consecutiveFailures ?: config.diagnostics.consecutiveFailures

        var score = 0.0
        score +=
          when (effectiveStatus) {
            ProviderConnectionStatus.CONNECTED -> 45.0
            ProviderConnectionStatus.NOT_TESTED -> 20.0
            ProviderConnectionStatus.RATE_LIMITED,
            ProviderConnectionStatus.UNAVAILABLE,
            ProviderConnectionStatus.CONNECTION_ERROR -> 5.0
            ProviderConnectionStatus.AUTH_ERROR,
            ProviderConnectionStatus.DISABLED,
            ProviderConnectionStatus.INVALID_ENDPOINT,
            ProviderConnectionStatus.UNSUPPORTED_PROTOCOL,
            ProviderConnectionStatus.MODEL_UNAVAILABLE -> -200.0
          }
        score -= (failures.coerceAtMost(5) * 15.0)
        score += (20 - model.priorityOrder.coerceIn(0, 10) * 2).toDouble()
        if (model.isDefault) score += 8.0

        if (effectiveLatency != null && effectiveLatency > 0L) {
          score += (15.0 * (1.0 - (effectiveLatency.coerceAtMost(5000L) / 5000.0)))
        }
        val ctx = model.contextWindowTokens
        if (ctx != null && ctx >= taskClassification.estimatedContextTokens * 2) {
          score += 8.0
        }
        if (
          ModelCapability.TOOLS in taskClassification.requiredCapabilities &&
            ModelCapability.TOOLS in model.capabilities
        ) {
          score += 10.0
        }

        val reasonParts = mutableListOf<String>()
        if (effectiveStatus == ProviderConnectionStatus.CONNECTED) reasonParts += "healthy"
        if (effectiveLatency != null && effectiveLatency > 0L) reasonParts += "${effectiveLatency}ms"
        if (model.priorityOrder > 0) reasonParts += "priority ${model.priorityOrder}"
        else if (model.isDefault) reasonParts += "default"
        key?.let { reasonParts += it.label }

        item.toSelectionCandidate(
          score = score,
          reason =
            "Auto-selected ${item.entry.provider.name} · ${model.displayName}" +
              if (reasonParts.isNotEmpty()) " (${reasonParts.joinToString(", ")})" else "",
        )
      }
      .sortedByDescending { it.score }
  }

  private fun rankTaskBasedMode(
    candidates: List<BuiltCandidate>,
    taskClassification: TaskClassification,
  ): List<ModelSelectionCandidate> {
    return candidates
      .map { item ->
        val config = item.entry.config
        val model = item.entry.model
        val key = item.key
        val effectiveStatus = key?.connectionStatus ?: config.connectionStatus
        val effectiveLatency = key?.lastLatencyMs ?: config.diagnostics.lastLatencyMs
        val failures = key?.consecutiveFailures ?: config.diagnostics.consecutiveFailures

        var score = 0.0
        val matchedCaps =
          taskClassification.requiredCapabilities.filter { it in model.capabilities }
        score += matchedCaps.size * 30.0

        if (
          ModelCapability.TOOLS in taskClassification.requiredCapabilities &&
            model.capabilities.isNotEmpty() &&
            ModelCapability.TOOLS !in model.capabilities
        ) {
          score -= 45.0
        }

        when (taskClassification.complexity) {
          TaskComplexity.SIMPLE -> {
            if (ModelCapability.FAST in model.capabilities) score += 20.0
            val outRate = model.outputCostPer1MTokensUsd
            if (outRate != null && outRate <= 2.0) score += 10.0
          }
          TaskComplexity.STANDARD -> {
            if (ModelCapability.CODING in model.capabilities) score += 12.0
            if (ModelCapability.CHAT in model.capabilities) score += 6.0
          }
          TaskComplexity.COMPLEX -> {
            if (ModelCapability.REASONING in model.capabilities) score += 22.0
            if (ModelCapability.CODING in model.capabilities) score += 12.0
            val ctx = model.contextWindowTokens ?: 0
            if (ctx >= 100_000) score += 15.0
            else if (ctx >= 32_000) score += 8.0
          }
        }

        score +=
          when (effectiveStatus) {
            ProviderConnectionStatus.CONNECTED -> 25.0
            ProviderConnectionStatus.NOT_TESTED -> 10.0
            else -> 0.0
          }
        score -= (failures.coerceAtMost(5) * 12.0)
        score += (10 - model.priorityOrder.coerceIn(0, 10)).toDouble()
        if (effectiveLatency != null && effectiveLatency > 0L) {
          score += (8.0 * (1.0 - (effectiveLatency.coerceAtMost(5000L) / 5000.0)))
        }

        val reasonTags = mutableListOf<String>()
        reasonTags += taskClassification.taskType.shortLabel
        if (matchedCaps.isNotEmpty()) {
          reasonTags += "matched ${matchedCaps.joinToString("+") { it.displayLabel }}"
        }
        model.contextWindowTokens?.let { reasonTags += "${it / 1000}k ctx" }
        key?.let { reasonTags += it.label }

        item.toSelectionCandidate(
          score = score,
          reason =
            "Task-routed to ${item.entry.provider.name} · ${model.displayName} (${reasonTags.joinToString(" · ")})",
        )
      }
      .sortedByDescending { it.score }
  }

  private fun filterEligibleEntries(
    allEntries: List<RawEntry>,
    taskClassification: TaskClassification,
    excludedConfigModels: Set<Pair<String, String>>,
    excludedKeyIds: Set<String>,
    nowEpochMs: Long,
  ): FilterOutcome {
    val candidates = mutableListOf<BuiltCandidate>()
    var lastBlockReason: String? = null

    for (entry in allEntries) {
      if ((entry.config.id to entry.model.modelId) in excludedConfigModels) continue
      val ctx = entry.model.contextWindowTokens
      if (ctx != null && ctx < taskClassification.estimatedContextTokens) {
        lastBlockReason =
          "${entry.model.displayName} context window (${ctx}) is smaller than estimated request (${taskClassification.estimatedContextTokens} tokens)."
        continue
      }
      val keyResolution = selectHealthyKeyForConfig(entry.config, excludedKeyIds, nowEpochMs)
      if (!keyResolution.hasHealthyAccess) {
        lastBlockReason = keyResolution.blockReason
        continue
      }
      candidates += BuiltCandidate(entry = entry, key = keyResolution.key)
    }

    return FilterOutcome(candidates = candidates, diagnosticBlockReason = lastBlockReason)
  }

  fun selectHealthyKeyForConfig(
    config: ProviderApiConfig,
    excludedKeyIds: Set<String>,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): KeyResolutionResult {
    if (config.apiKeys.isNotEmpty()) {
      val enabledKeys = config.enabledApiKeys
      if (enabledKeys.isEmpty()) {
        return KeyResolutionResult(
          key = null,
          hasHealthyAccess = false,
          blockReason = "${config.label}: all API keys are disabled.",
        )
      }
      var cooldownWaitSec: Long? = null
      var hadAuthError = false
      for (key in enabledKeys) {
        if (key.id in excludedKeyIds) continue
        if (key.connectionStatus == ProviderConnectionStatus.AUTH_ERROR) {
          hadAuthError = true
          continue
        }
        val resetAt = key.rateLimitResetEpochMs
        if (resetAt != null && resetAt > nowEpochMs) {
          cooldownWaitSec = ((resetAt - nowEpochMs) / 1000L).coerceAtLeast(1L)
          continue
        }
        return KeyResolutionResult(key = key, hasHealthyAccess = true, blockReason = null)
      }
      val reason =
        when {
          cooldownWaitSec != null ->
            "${config.label}: API key(s) rate-limited (~${cooldownWaitSec}s cooldown remaining)."
          hadAuthError ->
            "${config.label}: configured API key(s) failed authentication (401/403)."
          else ->
            "${config.label}: no eligible API key remaining for this request."
        }
      return KeyResolutionResult(key = null, hasHealthyAccess = false, blockReason = reason)
    }

    // Legacy single-credential config without explicit apiKeys rows
    if (config.connectionStatus == ProviderConnectionStatus.AUTH_ERROR) {
      return KeyResolutionResult(
        key = null,
        hasHealthyAccess = false,
        blockReason = "${config.label}: credential failed authentication.",
      )
    }
    val cfgReset = config.diagnostics.rateLimitResetEpochMs
    if (cfgReset != null && cfgReset > nowEpochMs) {
      val waitSec = ((cfgReset - nowEpochMs) / 1000L).coerceAtLeast(1L)
      return KeyResolutionResult(
        key = null,
        hasHealthyAccess = false,
        blockReason = "${config.label}: rate-limited (~${waitSec}s cooldown remaining).",
      )
    }
    return KeyResolutionResult(key = null, hasHealthyAccess = true, blockReason = null)
  }

  private fun collectConfiguredModels(providers: List<AIProvider>): List<RawEntry> {
    val out = mutableListOf<RawEntry>()
    providers
      .filter { it.enabled }
      .forEach { provider ->
        val configById = provider.configs.associateBy { it.id }
        provider.models.forEach { model ->
          if (!model.enabled) return@forEach
          val config = configById[model.configId] ?: return@forEach
          if (!config.enabled) return@forEach
          if (config.adapterType == ProviderAdapterType.UNSUPPORTED_CUSTOM) return@forEach
          out += RawEntry(provider = provider, config = config, model = model)
        }
      }
    return out
  }

  private fun containsAny(text: String, vararg needles: String): Boolean =
    needles.any { text.contains(it) }

  private data class RawEntry(
    val provider: AIProvider,
    val config: ProviderApiConfig,
    val model: ProviderModel,
  )

  private data class BuiltCandidate(
    val entry: RawEntry,
    val key: ProviderApiKeyEntry?,
  ) {
    fun toSelectionCandidate(score: Double, reason: String): ModelSelectionCandidate =
      ModelSelectionCandidate(
        provider = entry.provider,
        config = entry.config,
        model = entry.model,
        apiKey = key,
        score = score,
        reason = reason,
      )
  }

  private data class FilterOutcome(
    val candidates: List<BuiltCandidate>,
    val diagnosticBlockReason: String?,
  )

  data class KeyResolutionResult(
    val key: ProviderApiKeyEntry?,
    val hasHealthyAccess: Boolean,
    val blockReason: String?,
  )
}
