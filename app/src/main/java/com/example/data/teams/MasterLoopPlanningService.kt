package com.example.data.teams

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.security.SecretFilePolicy
import com.example.domain.model.AIProvider
import com.example.domain.model.FeaturePlanningMethod
import com.example.domain.model.InstalledSkill
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.MasterLoopRoadmap
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.ProviderUsageMetadata
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.RoadmapPhase
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import com.example.domain.model.UserFeatureRequest
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

sealed interface HeadPlanOutcome {
  data class Success(
    val roadmap: MasterLoopRoadmap,
    val headMember: TeamMemberConfig,
    val headModeLabel: String,
    val isExplicitHead: Boolean,
    val usage: ProviderUsageMetadata?,
    val promptChars: Int,
    val completionChars: Int,
  ) : HeadPlanOutcome

  data class Failure(
    val errorMessage: String,
    val errorCategory: ProviderErrorCategory? = null,
    val headMember: TeamMemberConfig? = null,
  ) : HeadPlanOutcome
}

data class HeadResolutionResult(
  val member: TeamMemberConfig?,
  val isExplicitHead: Boolean,
  val headModeLabel: String,
  val unavailableError: String? = null,
)

/**
 * Handles Head-only Master Looping initialization, structured roadmap design (Options 1 & 2),
 * mid-loop roadmap revisions, and tailored per-member brief generation so non-Head teammates
 * never independently receive the raw initial user prompt.
 */
class MasterLoopPlanningService(
  private val providerService: ProviderService,
) {

  fun resolveHeadMember(members: List<TeamMemberConfig>): HeadResolutionResult {
    val configuredHeads = members.filter { TeamRole.HEAD in it.roles }
    if (configuredHeads.isNotEmpty()) {
      val activeHead =
        configuredHeads.firstOrNull { it.enabled && it.configId.isNotBlank() && it.modelId.isNotBlank() }
          ?: return HeadResolutionResult(
            member = null,
            isExplicitHead = true,
            headModeLabel = "Head Unavailable",
            unavailableError =
              "Assigned Head member (${configuredHeads.first().customName}) is disabled or missing a configured model.",
          )
      return HeadResolutionResult(
        member = activeHead,
        isExplicitHead = true,
        headModeLabel = "Head: ${activeHead.customName} (${activeHead.modelDisplayName})",
      )
    }

    val acting =
      members.firstOrNull { it.enabled && it.configId.isNotBlank() && it.modelId.isNotBlank() && TeamRole.PLANNER in it.roles }
        ?: members.firstOrNull { it.enabled && it.configId.isNotBlank() && it.modelId.isNotBlank() }
        ?: return HeadResolutionResult(
          member = null,
          isExplicitHead = false,
          headModeLabel = "No Active Head",
          unavailableError = "No enabled team member with a valid provider/model can act as Head.",
        )

    return HeadResolutionResult(
      member = acting,
      isExplicitHead = false,
      headModeLabel = "Acting Head: ${acting.customName} (${acting.modelDisplayName})",
    )
  }

  suspend fun generateInitialRoadmap(
    project: Project,
    team: TeamDefinition,
    userPrompt: String,
    config: MasterLoopConfig,
    projectFiles: List<ProjectFile>,
    providers: List<AIProvider>,
    installedSkills: List<InstalledSkill> = emptyList(),
    knownSecrets: List<String> = emptyList(),
  ): HeadPlanOutcome {
    val headResolution = resolveHeadMember(team.members)
    val head = headResolution.member
      ?: return HeadPlanOutcome.Failure(
        errorMessage = headResolution.unavailableError ?: "No Head member available for Master Looping.",
      )

    val safePaths =
      projectFiles
        .filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
        .map { it.path }
        .sorted()

    val systemPrompt =
      buildHeadPlanningSystemPrompt(
        project = project,
        team = team,
        head = head,
        config = config,
        safePaths = safePaths,
        installedSkills = installedSkills,
      )
    val headUserMessage =
      buildHeadPlanningUserMessage(
        userPrompt = userPrompt,
        config = config,
        team = team,
        safePaths = safePaths,
      )

    val callResult =
      providerService.streamProjectChat(
        configId = head.configId,
        modelId = head.modelId,
        systemPrompt = systemPrompt,
        messages = listOf(ProviderChatMessage(role = "user", content = headUserMessage)),
        tools = emptyList(),
        preferStreaming = false,
      )

    if (!callResult.success) {
      val safeErr =
        SensitiveDataRedactor.redact(
          callResult.errorMessage ?: "Head failed to generate Master Looping roadmap.",
          knownSecrets,
        )
      return HeadPlanOutcome.Failure(
        errorMessage = safeErr,
        errorCategory = callResult.errorCategory,
        headMember = head,
      )
    }

    val roadmap =
      parseOrConstructRoadmap(
        rawReply = callResult.replyText,
        userPrompt = userPrompt,
        config = config,
        team = team,
        head = head,
        providers = providers,
      )

    return HeadPlanOutcome.Success(
      roadmap = roadmap,
      headMember = head,
      headModeLabel = headResolution.headModeLabel,
      isExplicitHead = headResolution.isExplicitHead,
      usage = callResult.usage,
      promptChars = systemPrompt.length + headUserMessage.length,
      completionChars = callResult.replyText.length,
    )
  }

  fun reviseRoadmapWithUserChanges(
    currentRoadmap: MasterLoopRoadmap,
    config: MasterLoopConfig,
    feedback: String = "",
    updatedFeatures: List<RoadmapFeatureItem>? = null,
    pendingUserFeatures: List<UserFeatureRequest> = emptyList(),
    pendingUserInstructions: List<String> = emptyList(),
  ): MasterLoopRoadmap {
    val now = System.currentTimeMillis()
    val baseFeatures = (updatedFeatures ?: currentRoadmap.features).toMutableList()

    // Ensure user-requested features added mid-loop are incorporated and clearly labeled USER_REQUESTED
    pendingUserFeatures.forEach { req ->
      val exists = baseFeatures.any { it.id == req.id || it.title.equals(req.title, ignoreCase = true) }
      if (!exists) {
        val nextPhase = currentRoadmap.phases.maxOfOrNull { it.phaseIndex } ?: 1
        baseFeatures +=
          RoadmapFeatureItem(
            id = req.id,
            title = req.title.trim(),
            description = req.description.trim().ifBlank { req.title.trim() },
            origin = RoadmapFeatureOrigin.USER_REQUESTED,
            phaseIndex = nextPhase,
            priority = req.priority,
            acceptanceCriteria =
              listOf(
                "Implement '${req.title.trim()}' cleanly within project conventions.",
                "Verify with diagnostics/tests and independent review.",
              ),
            status = RoadmapFeatureStatus.READY,
          )
      }
    }

    val mergedInterpretation =
      buildString {
        append(currentRoadmap.requirementsInterpretation)
        if (pendingUserInstructions.isNotEmpty()) {
          append("\nLatest overriding user instructions: ")
          append(pendingUserInstructions.joinToString(" | "))
        }
      }.trim()

    val basePhases =
      if (currentRoadmap.phases.isEmpty()) {
        listOf(
          RoadmapPhase(
            phaseIndex = 1,
            name = "Phase 1 · Core Delivery",
            goal = "Implement, verify, and validate approved features.",
            exitCriteria = config.additionalPreferences.targetCompletionCriteria,
          )
        )
      } else currentRoadmap.phases

    return currentRoadmap.copy(
      revision = currentRoadmap.revision + 1,
      requirementsInterpretation = mergedInterpretation,
      features = baseFeatures,
      phases = basePhases,
      revisionFeedback = feedback.trim().ifBlank { currentRoadmap.revisionFeedback },
      updatedAtEpochMs = now,
    )
  }

  /**
   * Converts currently actionable roadmap features for a cycle into role-tailored [TeamTask] items.
   * Each task carries a [TeamTask.headGeneratedBrief] so teammates receive focused, role-specific
   * guidance instead of the raw original user prompt.
   */
  fun buildCycleTasksForRoadmap(
    session: TeamSession,
    verificationCoordinator: TeamVerificationCoordinator,
    projectFiles: List<ProjectFile>,
    cycleNumber: Int,
  ): List<TeamTask> {
    val roadmap = session.masterLoopState.roadmap ?: return emptyList()
    val config = session.masterLoopState.config
    val activeMembers =
      session.membersSnapshot
        .filter { it.enabled && it.modelId.isNotBlank() && it.configId.isNotBlank() }
        .take(config.budgetConfig.maxTeamMemberCount.coerceAtLeast(1))
    if (activeMembers.isEmpty()) return emptyList()

    val nonDirPaths =
      projectFiles
        .filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
        .map { it.path }
        .sorted()

    val completedFeatureIds =
      roadmap.features
        .filter { it.status == RoadmapFeatureStatus.COMPLETED }
        .map { it.id }
        .toSet()

    val alreadyOpenFeatureIds =
      session.tasks
        .filter { !it.status.isTerminal && it.featureId != null }
        .mapNotNull { it.featureId }
        .toSet()

    val actionableFeatures =
      roadmap.features.filter { feat ->
        feat.status != RoadmapFeatureStatus.COMPLETED &&
          feat.status != RoadmapFeatureStatus.DEFERRED &&
          feat.id !in alreadyOpenFeatureIds &&
          feat.dependencyFeatureIds.all { dep -> dep in completedFeatureIds }
      }

    if (actionableFeatures.isEmpty()) return emptyList()

    val implementers = activeMembers.filter { TeamRole.IMPLEMENTER in it.roles }
    val planners = activeMembers.filter { TeamRole.PLANNER in it.roles }
    val polishers = activeMembers.filter { TeamRole.POLISHER in it.roles }
    val producerIds = implementers.map { it.memberId }.toSet()
    val debugger = verificationCoordinator.selectIndependentVerifier(TeamRole.DEBUGGER, activeMembers, producerIds)
    val tester = verificationCoordinator.selectIndependentVerifier(TeamRole.TESTER, activeMembers, producerIds)
    val pentester = verificationCoordinator.selectIndependentVerifier(TeamRole.PENTESTER, activeMembers, producerIds)

    val now = System.currentTimeMillis()
    var nextOrder = (session.tasks.maxOfOrNull { it.orderIndex } ?: -1) + 1
    val createdTasks = mutableListOf<TeamTask>()
    val implTaskIds = mutableListOf<String>()

    // Pick top batch of ready features per cycle (respecting parallel budget cleanly)
    val featuresThisCycle =
      actionableFeatures
        .sortedWith(compareBy<RoadmapFeatureItem> { it.phaseIndex }.thenByDescending { it.priority.weight })
        .take(config.budgetConfig.maxParallelTasks.coerceIn(1, 6))

    featuresThisCycle.forEachIndexed { idx, feature ->
      val preferredAssignee =
        feature.assignedMemberIds
          .mapNotNull { id -> activeMembers.firstOrNull { it.memberId == id } }
          .firstOrNull { TeamRole.IMPLEMENTER in it.roles || it.canEditFiles }
          ?: implementers.getOrNull(idx % implementers.size.coerceAtLeast(1))
          ?: planners.firstOrNull()
          ?: activeMembers.first()

      val roleForFeature =
        if (TeamRole.IMPLEMENTER in preferredAssignee.roles) TeamRole.IMPLEMENTER
        else preferredAssignee.primaryRole

      val focusFiles =
        extractFeatureRelevantFiles(feature, nonDirPaths, idx, nonDirPaths.take(4))

      val acceptanceText =
        feature.acceptanceCriteria.ifEmpty {
          listOf(config.additionalPreferences.targetCompletionCriteria)
        }.joinToString("\n- ", prefix = "- ")

      val brief =
        buildTailoredMemberBrief(
          feature = feature,
          member = preferredAssignee,
          role = roleForFeature,
          config = config,
          focusFiles = focusFiles,
          pendingOverrides = session.masterLoopState.pendingUserInstructions,
          cycleNumber = cycleNumber,
        )

      val implTaskId = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}"
      implTaskIds += implTaskId
      createdTasks +=
        TeamTask(
          id = implTaskId,
          sessionId = session.id,
          projectId = session.projectId,
          orderIndex = nextOrder++,
          title = "[F${idx + 1}] ${feature.title}",
          description = feature.description,
          assignedMemberId = preferredAssignee.memberId,
          requiredRole = roleForFeature,
          priority = feature.priority,
          dependencyTaskIds = emptyList(),
          status = TeamTaskStatus.READY,
          relevantFiles = focusFiles,
          cycleCount = cycleNumber,
          featureId = feature.id,
          acceptanceCriteria = acceptanceText,
          assignedTests = config.devPreferences.testingExpectations,
          headGeneratedBrief = brief,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    val verifyDeps = implTaskIds.toMutableList()
    if (polishers.isNotEmpty() && isUiScopePresent(config, featuresThisCycle, nonDirPaths)) {
      val polisher = polishers.first()
      val polishId = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}"
      verifyDeps += polishId
      createdTasks +=
        TeamTask(
          id = polishId,
          sessionId = session.id,
          projectId = session.projectId,
          orderIndex = nextOrder++,
          title = "Cycle $cycleNumber · UI/UX & Accessibility Polish",
          description = "Refine layout polish, theme tokens, accessibility descriptions, and responsive fit for cycle $cycleNumber deliverables.",
          assignedMemberId = polisher.memberId,
          requiredRole = TeamRole.POLISHER,
          priority = TeamTaskPriority.MEDIUM,
          dependencyTaskIds = implTaskIds,
          status = TeamTaskStatus.PLANNED,
          relevantFiles = createdTasks.flatMap { it.relevantFiles }.distinct().ifEmpty { nonDirPaths.take(4) },
          cycleCount = cycleNumber,
          acceptanceCriteria =
            "Style: ${config.uiUxPreferences.stylePreset.label}; Density: ${config.uiUxPreferences.interfaceDensity.label}; Accessibility: ${config.uiUxPreferences.accessibilityPriorities}",
          headGeneratedBrief =
            buildPolishBrief(config, featuresThisCycle, cycleNumber),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    val allFilesInCycle = createdTasks.flatMap { it.relevantFiles }.distinct().ifEmpty { nonDirPaths.take(4) }
    val cycleAcceptance =
      featuresThisCycle.joinToString("\n") { f ->
        "* ${f.title}: ${f.acceptanceCriteria.joinToString("; ").ifBlank { "Complete and verified" }}"
      }

    if (debugger != null) {
      createdTasks +=
        TeamTask(
          id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
          sessionId = session.id,
          projectId = session.projectId,
          orderIndex = nextOrder++,
          title = "Cycle $cycleNumber · Independent Debugger Verification",
          description = "Verify cycle $cycleNumber changes against feature acceptance criteria, diagnostics, and tests.",
          assignedMemberId = debugger.memberId,
          requiredRole = TeamRole.DEBUGGER,
          priority = TeamTaskPriority.CRITICAL,
          dependencyTaskIds = verifyDeps,
          status = TeamTaskStatus.PLANNED,
          relevantFiles = allFilesInCycle,
          cycleCount = cycleNumber,
          acceptanceCriteria = cycleAcceptance,
          assignedTests = config.devPreferences.testingExpectations,
          headGeneratedBrief =
            buildVerifierBrief(TeamRole.DEBUGGER, featuresThisCycle, config, cycleNumber),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    if (tester != null) {
      createdTasks +=
        TeamTask(
          id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
          sessionId = session.id,
          projectId = session.projectId,
          orderIndex = nextOrder++,
          title = "Cycle $cycleNumber · Edge-Case & Functional Testing",
          description = "Test boundary cases, error handling, and functional behavior for cycle $cycleNumber features.",
          assignedMemberId = tester.memberId,
          requiredRole = TeamRole.TESTER,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = verifyDeps,
          status = TeamTaskStatus.PLANNED,
          relevantFiles = allFilesInCycle,
          cycleCount = cycleNumber,
          acceptanceCriteria = cycleAcceptance,
          assignedTests = config.devPreferences.testingExpectations,
          headGeneratedBrief =
            buildVerifierBrief(TeamRole.TESTER, featuresThisCycle, config, cycleNumber),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    if (pentester != null) {
      createdTasks +=
        TeamTask(
          id = "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}",
          sessionId = session.id,
          projectId = session.projectId,
          orderIndex = nextOrder++,
          title = "Cycle $cycleNumber · Security & Scope Audit",
          description = "Verify auth boundaries, secret safety, and validation across cycle $cycleNumber changes.",
          assignedMemberId = pentester.memberId,
          requiredRole = TeamRole.PENTESTER,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = verifyDeps,
          status = TeamTaskStatus.PLANNED,
          relevantFiles = allFilesInCycle,
          cycleCount = cycleNumber,
          acceptanceCriteria = cycleAcceptance,
          headGeneratedBrief =
            buildVerifierBrief(TeamRole.PENTESTER, featuresThisCycle, config, cycleNumber),
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    return createdTasks
  }

  private fun buildTailoredMemberBrief(
    feature: RoadmapFeatureItem,
    member: TeamMemberConfig,
    role: TeamRole,
    config: MasterLoopConfig,
    focusFiles: List<String>,
    pendingOverrides: List<String>,
    cycleNumber: Int,
  ): String = buildString {
    appendLine("HEAD-ISSUED BRIEF · CYCLE $cycleNumber")
    appendLine("Assigned Member: ${member.customName} (${role.displayName})")
    appendLine("Feature [${feature.origin.label}]: ${feature.title} (${feature.priority.displayName})")
    appendLine()
    appendLine("FEATURE SPECIFICATION:")
    appendLine(feature.description.trim())
    appendLine()
    if (feature.acceptanceCriteria.isNotEmpty()) {
      appendLine("ACCEPTANCE CRITERIA:")
      feature.acceptanceCriteria.forEach { appendLine("- $it") }
      appendLine()
    }
    appendLine("ARCHITECTURE & DEV CONSTRAINTS:")
    if (config.devPreferences.respectExistingTechStack) {
      appendLine("- Respect existing project frameworks, dependencies, and directory conventions.")
    }
    if (config.devPreferences.preferredLanguages.isNotBlank()) {
      appendLine("- Languages: ${config.devPreferences.preferredLanguages}")
    }
    if (config.devPreferences.preferredFrameworks.isNotBlank()) {
      appendLine("- Frameworks: ${config.devPreferences.preferredFrameworks}")
    }
    if (config.devPreferences.architecturePreference.isNotBlank()) {
      appendLine("- Architecture: ${config.devPreferences.architecturePreference}")
    }
    if (config.devPreferences.testingExpectations.isNotBlank()) {
      appendLine("- Testing expectation: ${config.devPreferences.testingExpectations}")
    }
    if (!config.additionalPreferences.allowHeadModifyArchitecture) {
      appendLine("- Do NOT alter core project architecture without explicit Head/User approval.")
    }
    appendLine()
    appendLine("UI/UX CONSTRAINTS:")
    appendLine(
      "- Style: ${config.uiUxPreferences.stylePreset.label}, Appearance: ${config.uiUxPreferences.appearanceMode.label}, Target: ${config.uiUxPreferences.platformTarget.label}, Density: ${config.uiUxPreferences.interfaceDensity.label}, Animation: ${config.uiUxPreferences.animationIntensity.label}",
    )
    if (config.uiUxPreferences.accessibilityPriorities.isNotBlank()) {
      appendLine("- Accessibility: ${config.uiUxPreferences.accessibilityPriorities}")
    }
    if (config.uiUxPreferences.customDesignBrief.isNotBlank()) {
      appendLine("- Design brief: ${config.uiUxPreferences.customDesignBrief}")
    }
    if (focusFiles.isNotEmpty()) {
      appendLine()
      appendLine("TARGET WORKSPACE FILES: ${focusFiles.joinToString(", ")}")
    }
    if (feature.requiredSkillSlugs.isNotEmpty()) {
      appendLine("RELEVANT SKILLS: ${feature.requiredSkillSlugs.joinToString(", ")}")
    }
    if (pendingOverrides.isNotEmpty()) {
      appendLine()
      appendLine("RECENT OVERRIDING USER DIRECTIONS:")
      pendingOverrides.takeLast(3).forEach { appendLine("- $it") }
    }
  }.trim()

  private fun buildPolishBrief(
    config: MasterLoopConfig,
    features: List<RoadmapFeatureItem>,
    cycleNumber: Int,
  ): String = buildString {
    appendLine("HEAD POLISH BRIEF · CYCLE $cycleNumber")
    appendLine("Scope features: ${features.joinToString("; ") { it.title }}")
    appendLine("UI Preset: ${config.uiUxPreferences.stylePreset.label} | ${config.uiUxPreferences.appearanceMode.label}")
    appendLine("Platform target: ${config.uiUxPreferences.platformTarget.label} | Density: ${config.uiUxPreferences.interfaceDensity.label}")
    appendLine("Accessibility: ${config.uiUxPreferences.accessibilityPriorities}")
    if (config.uiUxPreferences.customDesignDirection.isNotBlank()) {
      appendLine("Direction: ${config.uiUxPreferences.customDesignDirection}")
    }
  }.trim()

  private fun buildVerifierBrief(
    role: TeamRole,
    features: List<RoadmapFeatureItem>,
    config: MasterLoopConfig,
    cycleNumber: Int,
  ): String = buildString {
    appendLine("HEAD VERIFICATION BRIEF (${role.shortLabel.uppercase(Locale.US)}) · CYCLE $cycleNumber")
    appendLine("Delivery Quality Bar: ${config.additionalPreferences.desiredDeliveryQuality.label}")
    appendLine("Verify each feature independently against its acceptance criteria and actual files:")
    features.forEach { f ->
      appendLine("- [${f.origin.label}] ${f.title}: ${f.acceptanceCriteria.joinToString("; ").ifBlank { f.description.take(140) }}")
    }
    if (config.devPreferences.testingExpectations.isNotBlank()) {
      appendLine("Required test checks: ${config.devPreferences.testingExpectations}")
    }
  }.trim()

  private fun buildHeadPlanningSystemPrompt(
    project: Project,
    team: TeamDefinition,
    head: TeamMemberConfig,
    config: MasterLoopConfig,
    safePaths: List<String>,
    installedSkills: List<InstalledSkill>,
  ): String = buildString {
    appendLine("YOU ARE THE MASTER LOOPING HEAD SUPERVISOR FOR OASIS CORP.")
    appendLine("Member: ${head.customName} (${head.modelDisplayName})")
    appendLine("Project: ${project.name} (${project.framework.displayName}, ${project.type.displayName})")
    appendLine()
    appendLine("YOUR RESPONSIBILITY:")
    appendLine("ONLY you have received the user's original project vision and preferences.")
    appendLine("Produce a clean, balanced, dependency-ordered Master Project Roadmap BEFORE execution starts.")
    appendLine("Be honest about risks, limits, and missing prerequisites. Distinguish user-requested features ('USER_REQUESTED') from your own recommendations ('HEAD_RECOMMENDED').")
    appendLine()
    appendLine("AVAILABLE TEAM ROSTER:")
    team.members.filter { it.enabled }.take(config.budgetConfig.maxTeamMemberCount).forEach { m ->
      appendLine("- id='${m.memberId}', name='${m.customName}', roles=${m.roles.map { it.name }}, model='${m.modelDisplayName}', canEdit=${m.canEditFiles}")
    }
    if (installedSkills.any { it.enabled }) {
      appendLine("AVAILABLE SKILLS: ${installedSkills.filter { it.enabled }.joinToString(", ") { it.slug }}")
    }
    appendLine("WORKSPACE FILES (${safePaths.size}): ${safePaths.take(25).joinToString(", ")}")
    appendLine()
    appendLine("OUTPUT FORMAT: Return a single JSON object (optionally inside ```json fences) with keys:")
    appendLine("projectObjective, requirementsInterpretation, testingStrategy, resourceEstimateSummary, headCapabilityNotes,")
    appendLine("completionCriteria (string[]), knownRisksAndLimitations (string[]),")
    appendLine("phases ([{phaseIndex, name, goal, exitCriteria}]),")
    appendLine("features ([{id, title, description, origin ('USER_REQUESTED'|'HEAD_RECOMMENDED'), phaseIndex, priority ('CRITICAL'|'HIGH'|'MEDIUM'|'LOW'), dependencyFeatureIds, acceptanceCriteria, requiredSkillSlugs, assignedMemberIds, estimatedEffortNotes}]).")
  }.trim()

  private fun buildHeadPlanningUserMessage(
    userPrompt: String,
    config: MasterLoopConfig,
    team: TeamDefinition,
    safePaths: List<String>,
  ): String = buildString {
    appendLine("ORIGINAL USER VISION:")
    appendLine(userPrompt.trim())
    appendLine()
    appendLine("PLANNING METHOD: ${config.featurePlanningMethod.label}")
    if (config.featurePlanningMethod == FeaturePlanningMethod.USER_DEFINED && config.userDefinedFeatures.isNotEmpty()) {
      appendLine("USER-DEFINED FEATURES (must all be preserved as USER_REQUESTED):")
      config.userDefinedFeatures.forEachIndexed { idx, seed ->
        appendLine("${idx + 1}. [id=${seed.id}] ${seed.title} (${seed.priority.displayName}): ${seed.description}")
      }
      if (config.additionalPreferences.allowHeadProposeAdditionalFeatures) {
        appendLine("You may also propose necessary supporting features, strictly marked origin='HEAD_RECOMMENDED'.")
      } else {
        appendLine("Do NOT add extra unsolicited features outside the user's list.")
      }
    } else {
      appendLine("Head should propose a focused, practical feature roadmap suited to the team & project scope.")
    }
    appendLine()
    appendLine("UI/UX PREFERENCES:")
    appendLine("Style=${config.uiUxPreferences.stylePreset.label}, Appearance=${config.uiUxPreferences.appearanceMode.label}, Animation=${config.uiUxPreferences.animationIntensity.label}, Density=${config.uiUxPreferences.interfaceDensity.label}, Target=${config.uiUxPreferences.platformTarget.label}")
    if (config.uiUxPreferences.colorPaletteNotes.isNotBlank()) appendLine("Colors: ${config.uiUxPreferences.colorPaletteNotes}")
    if (config.uiUxPreferences.typographyPreferences.isNotBlank()) appendLine("Typography: ${config.uiUxPreferences.typographyPreferences}")
    if (config.uiUxPreferences.accessibilityPriorities.isNotBlank()) appendLine("Accessibility: ${config.uiUxPreferences.accessibilityPriorities}")
    if (config.uiUxPreferences.customDesignBrief.isNotBlank()) appendLine("Brief: ${config.uiUxPreferences.customDesignBrief}")
    if (config.uiUxPreferences.referenceAssetPaths.isNotEmpty()) appendLine("References: ${config.uiUxPreferences.referenceAssetPaths.joinToString(", ")}")
    appendLine()
    appendLine("DEV PREFERENCES:")
    appendLine("Respect existing stack=${config.devPreferences.respectExistingTechStack}; Languages=${config.devPreferences.preferredLanguages.ifBlank { "Auto" }}; Frameworks=${config.devPreferences.preferredFrameworks.ifBlank { "Auto" }}")
    if (config.devPreferences.architecturePreference.isNotBlank()) appendLine("Architecture: ${config.devPreferences.architecturePreference}")
    if (config.devPreferences.databasePreference.isNotBlank()) appendLine("Database: ${config.devPreferences.databasePreference}")
    appendLine("Testing: ${config.devPreferences.testingExpectations}; Docs: ${config.devPreferences.documentationRequirements}")
    appendLine()
    appendLine("BUDGET & QUALITY:")
    appendLine("Quality=${config.additionalPreferences.desiredDeliveryQuality.label}; Priority=${config.additionalPreferences.optimizationPriority.label}; MaxReqs=${team.executionPolicy.maxTotalRequests}; MaxTotalUSD=${config.budgetConfig.maxTotalBudgetUsd ?: "None"}; MaxCycleUSD=${config.budgetConfig.maxCycleBudgetUsd ?: "None"}")
    appendLine("Completion criteria: ${config.additionalPreferences.targetCompletionCriteria}")
    if (safePaths.isNotEmpty()) appendLine("Existing files count: ${safePaths.size}")
  }.trim()

  private fun parseOrConstructRoadmap(
    rawReply: String,
    userPrompt: String,
    config: MasterLoopConfig,
    team: TeamDefinition,
    head: TeamMemberConfig,
    providers: List<AIProvider>,
  ): MasterLoopRoadmap {
    val parsedJson = extractJsonObject(rawReply)
    val now = System.currentTimeMillis()
    val defaultImpl =
      team.members.firstOrNull { it.enabled && TeamRole.IMPLEMENTER in it.roles }
        ?: team.members.firstOrNull { it.enabled && it.canEditFiles }
        ?: head

    val features = mutableListOf<RoadmapFeatureItem>()
    if (parsedJson != null) {
      val fArr = parsedJson.optJSONArray("features")
      if (fArr != null) {
        for (i in 0 until fArr.length()) {
          val fo = fArr.optJSONObject(i) ?: continue
          val title = fo.optString("title").trim()
          if (title.isEmpty()) continue
          val origin =
            runCatching { RoadmapFeatureOrigin.valueOf(fo.optString("origin")) }
              .getOrDefault(
                if (config.featurePlanningMethod == FeaturePlanningMethod.USER_DEFINED) {
                  RoadmapFeatureOrigin.USER_REQUESTED
                } else {
                  RoadmapFeatureOrigin.HEAD_RECOMMENDED
                }
              )
          val id = fo.optString("id").trim().ifBlank { "feat_${i + 1}_${UUID.randomUUID().toString().take(4)}" }
          val acArr = fo.optJSONArray("acceptanceCriteria") ?: JSONArray()
          val depsArr = fo.optJSONArray("dependencyFeatureIds") ?: JSONArray()
          val skillArr = fo.optJSONArray("requiredSkillSlugs") ?: JSONArray()
          val memArr = fo.optJSONArray("assignedMemberIds") ?: JSONArray()
          features +=
            RoadmapFeatureItem(
              id = id,
              title = title,
              description = fo.optString("description").trim().ifBlank { title },
              origin = origin,
              phaseIndex = fo.optInt("phaseIndex", 1).coerceAtLeast(1),
              priority = runCatching { TeamTaskPriority.valueOf(fo.optString("priority")) }.getOrDefault(TeamTaskPriority.HIGH),
              dependencyFeatureIds = (0 until depsArr.length()).mapNotNull { depsArr.optString(it).takeIf(String::isNotBlank) },
              acceptanceCriteria = (0 until acArr.length()).mapNotNull { acArr.optString(it).takeIf(String::isNotBlank) },
              requiredSkillSlugs = (0 until skillArr.length()).mapNotNull { skillArr.optString(it).takeIf(String::isNotBlank) },
              assignedMemberIds =
                (0 until memArr.length()).mapNotNull { memArr.optString(it).takeIf(String::isNotBlank) }
                  .ifEmpty { listOf(defaultImpl.memberId) },
              estimatedEffortNotes = fo.optString("estimatedEffortNotes"),
              status = RoadmapFeatureStatus.PLANNED,
            )
        }
      }
    }

    // Guarantee Option 1 user-defined features are ALWAYS present as USER_REQUESTED
    if (config.featurePlanningMethod == FeaturePlanningMethod.USER_DEFINED && config.userDefinedFeatures.isNotEmpty()) {
      val existingByTitle = features.associateBy { it.title.lowercase(Locale.US) }.toMutableMap()
      config.userDefinedFeatures.forEachIndexed { idx, seed ->
        val key = seed.title.trim().lowercase(Locale.US)
        if (!existingByTitle.containsKey(key)) {
          val item =
            RoadmapFeatureItem(
              id = seed.id.ifBlank { "ufeat_${idx + 1}" },
              title = seed.title.trim(),
              description = seed.description.trim().ifBlank { seed.title.trim() },
              origin = RoadmapFeatureOrigin.USER_REQUESTED,
              phaseIndex = 1,
              priority = seed.priority,
              acceptanceCriteria =
                listOf("Implement '${seed.title.trim()}' according to dev/UI preferences and verify cleanly."),
              assignedMemberIds = listOf(defaultImpl.memberId),
              status = RoadmapFeatureStatus.PLANNED,
            )
          features.add(0, item)
          existingByTitle[key] = item
        } else {
          val curIdx = features.indexOfFirst { it.title.equals(seed.title.trim(), ignoreCase = true) }
          if (curIdx >= 0) {
            features[curIdx] = features[curIdx].copy(origin = RoadmapFeatureOrigin.USER_REQUESTED)
          }
        }
      }
      if (!config.additionalPreferences.allowHeadProposeAdditionalFeatures) {
        features.removeAll { it.origin == RoadmapFeatureOrigin.HEAD_RECOMMENDED }
      }
    } else if (features.isEmpty()) {
      // Option 2 fallback: build focused core features from Head prose or user vision
      val summarySentences =
        rawReply
          .lineSequence()
          .map { it.trim().trimStart('-', '*', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '.', ')').trim() }
          .filter { it.length in 10..140 && !it.startsWith("{") && !it.startsWith("```") }
          .distinct()
          .take(3)
          .toList()
      if (summarySentences.isNotEmpty()) {
        summarySentences.forEachIndexed { idx, line ->
          features +=
            RoadmapFeatureItem(
              id = "hfeat_${idx + 1}",
              title = line.take(72),
              description = line,
              origin = RoadmapFeatureOrigin.HEAD_RECOMMENDED,
              phaseIndex = idx + 1,
              priority = if (idx == 0) TeamTaskPriority.CRITICAL else TeamTaskPriority.HIGH,
              acceptanceCriteria = listOf("Verified against diagnostics, tests, and user goal."),
              assignedMemberIds = listOf(defaultImpl.memberId),
              status = RoadmapFeatureStatus.PLANNED,
            )
        }
      } else {
        features +=
          RoadmapFeatureItem(
            id = "hfeat_1",
            title = "Core Solution Implementation",
            description = "Implement core functionality aligned with Head roadmap milestones and workspace architecture.",
            origin = RoadmapFeatureOrigin.HEAD_RECOMMENDED,
            phaseIndex = 1,
            priority = TeamTaskPriority.CRITICAL,
            acceptanceCriteria = listOf(config.additionalPreferences.targetCompletionCriteria),
            assignedMemberIds = listOf(defaultImpl.memberId),
            status = RoadmapFeatureStatus.PLANNED,
          )
      }
    }

    val phases =
      buildList {
        val pArr = parsedJson?.optJSONArray("phases")
        if (pArr != null) {
          for (i in 0 until pArr.length()) {
            val po = pArr.optJSONObject(i) ?: continue
            val name = po.optString("name").trim()
            if (name.isEmpty()) continue
            add(
              RoadmapPhase(
                phaseIndex = po.optInt("phaseIndex", i + 1).coerceAtLeast(1),
                name = name,
                goal = po.optString("goal").trim().ifBlank { "Deliver milestone objectives" },
                exitCriteria = po.optString("exitCriteria").trim(),
              )
            )
          }
        }
        if (isEmpty()) {
          val maxPhase = features.maxOfOrNull { it.phaseIndex } ?: 1
          for (p in 1..maxPhase) {
            add(
              RoadmapPhase(
                phaseIndex = p,
                name = "Phase $p · ${if (p == 1) "Foundation & Core Features" else "Verification & Refinement"}",
                goal = "Complete and independently verify Phase $p features.",
                exitCriteria = config.additionalPreferences.targetCompletionCriteria,
              )
            )
          }
        }
      }

    val compArr = parsedJson?.optJSONArray("completionCriteria")
    val completionCriteria =
      if (compArr != null && compArr.length() > 0) {
        (0 until compArr.length()).mapNotNull { compArr.optString(it).takeIf(String::isNotBlank) }
      } else {
        listOf(config.additionalPreferences.targetCompletionCriteria)
      }

    val risksArr = parsedJson?.optJSONArray("knownRisksAndLimitations")
    val knownRisks =
      if (risksArr != null && risksArr.length() > 0) {
        (0 until risksArr.length()).mapNotNull { risksArr.optString(it).takeIf(String::isNotBlank) }
      } else {
        buildList {
          if (providers.none { it.enabled }) add("No enabled AI providers detected.")
          if (config.budgetConfig.maxTotalBudgetUsd != null) {
            add(
              String.format(
                Locale.US,
                "Execution bounded by $%.2f USD total budget cap.",
                config.budgetConfig.maxTotalBudgetUsd,
              )
            )
          }
        }
      }

    val objective =
      parsedJson?.optString("projectObjective")?.trim()?.takeIf { it.isNotBlank() }
        ?: parsedJson?.optString("objective")?.trim()?.takeIf { it.isNotBlank() }
        ?: "Structured ${config.featurePlanningMethod.label} Delivery Plan"
    val interpretation =
      parsedJson?.optString("requirementsInterpretation")?.trim()?.takeIf { it.isNotBlank() }
        ?: "Head analyzed project vision under ${config.featurePlanningMethod.label} (${config.additionalPreferences.desiredDeliveryQuality.label} bar)."
    val testingStrategy =
      parsedJson?.optString("testingStrategy")?.trim()?.takeIf { it.isNotBlank() }
        ?: config.devPreferences.testingExpectations
    val resourceEstimate =
      parsedJson?.optString("resourceEstimateSummary")?.trim()?.takeIf { it.isNotBlank() }
        ?: "${team.members.count { it.enabled }} active member(s), ${features.size} feature(s), max ${team.executionPolicy.maxTotalRequests} requests."
    val capabilityNotes =
      parsedJson?.optString("headCapabilityNotes")?.trim()?.takeIf { it.isNotBlank() }
        ?: "Planned by ${head.customName} (${head.modelDisplayName}) aligned to team roles."

    return MasterLoopRoadmap(
      revision = 1,
      projectObjective = objective,
      requirementsInterpretation = interpretation,
      features = features,
      phases = phases,
      testingStrategy = testingStrategy,
      resourceEstimateSummary = resourceEstimate,
      completionCriteria = completionCriteria,
      knownRisksAndLimitations = knownRisks,
      headCapabilityNotes = capabilityNotes,
      approvedByUser = false,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  private fun extractJsonObject(raw: String): JSONObject? {
    val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.trim()
    val candidate =
      fenced ?: run {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) raw.substring(start, end + 1) else null
      } ?: return null
    return runCatching { JSONObject(candidate) }.getOrNull()
  }

  private fun extractFeatureRelevantFiles(
    feature: RoadmapFeatureItem,
    nonDirPaths: List<String>,
    featureIdx: Int,
    fallback: List<String>,
  ): List<String> {
    val combined = "${feature.title} ${feature.description}"
    val matched =
      nonDirPaths.filter { path ->
        val fileName = path.substringAfterLast('/')
        combined.contains(path, ignoreCase = true) ||
          (fileName.length >= 4 && combined.contains(fileName, ignoreCase = true))
      }
    if (matched.isNotEmpty()) return matched
    if (nonDirPaths.isEmpty()) return emptyList()
    val picked = nonDirPaths[featureIdx % nonDirPaths.size]
    return listOf(picked).ifEmpty { fallback }
  }

  private fun isUiScopePresent(
    config: MasterLoopConfig,
    features: List<RoadmapFeatureItem>,
    paths: List<String>,
  ): Boolean {
    if (config.uiUxPreferences.customDesignBrief.isNotBlank() || config.uiUxPreferences.customDesignDirection.isNotBlank()) {
      return true
    }
    val uiKeywords = listOf("ui", "ux", "screen", "layout", "theme", "design", "compose", "button", "dashboard", "responsive", "accessibility", "html", "css")
    if (features.any { f -> uiKeywords.any { kw -> "${f.title} ${f.description}".contains(kw, ignoreCase = true) } }) {
      return true
    }
    return paths.any { p ->
      p.endsWith(".html", ignoreCase = true) ||
        p.endsWith(".css", ignoreCase = true) ||
        p.endsWith(".tsx", ignoreCase = true) ||
        p.contains("/ui/", ignoreCase = true)
    }
  }
}
