package com.example.data.local

import com.example.domain.model.AgentContextCheckpoint
import com.example.domain.model.AnimationIntensity
import com.example.domain.model.DeliveryQualityLevel
import com.example.domain.model.FeaturePlanningMethod
import com.example.domain.model.InterfaceDensityPref
import com.example.domain.model.MasterLoopAdditionalPreferences
import com.example.domain.model.MasterLoopBudgetConfig
import com.example.domain.model.MasterLoopCompletionReport
import com.example.domain.model.MasterLoopCompletionStatus
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.MasterLoopCycleRecord
import com.example.domain.model.MasterLoopDevPreferences
import com.example.domain.model.MasterLoopHistoryEvent
import com.example.domain.model.MasterLoopHistoryType
import com.example.domain.model.MasterLoopMemberActivity
import com.example.domain.model.MasterLoopMilestoneNotice
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.MasterLoopQuotaSnapshot
import com.example.domain.model.MasterLoopRoadmap
import com.example.domain.model.MasterLoopSessionState
import com.example.domain.model.MasterLoopUiUxPreferences
import com.example.domain.model.OptimizationPriority
import com.example.domain.model.PlatformTargetPref
import com.example.domain.model.ResourceLimitKind
import com.example.domain.model.RoadmapFeatureItem
import com.example.domain.model.RoadmapFeatureOrigin
import com.example.domain.model.RoadmapFeatureStatus
import com.example.domain.model.RoadmapPhase
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.UiAppearanceMode
import com.example.domain.model.UiStylePreset
import com.example.domain.model.UserFeatureRequest
import com.example.domain.model.UserFeatureSeed
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for full Master Looping persistent state inside Room `team_sessions`.
 */
internal object MasterLoopEntityCodec {

  fun encode(state: MasterLoopSessionState): String =
    JSONObject()
      .put("config", encodeConfig(state.config))
      .put("phase", state.phase.name)
      .put("roadmap", state.roadmap?.let(::encodeRoadmap) ?: JSONObject.NULL)
      .put("cycles", JSONArray().apply { state.cycles.forEach { put(encodeCycle(it)) } })
      .put("pendingUserFeatures", JSONArray().apply { state.pendingUserFeatures.forEach { put(encodeUserFeatureReq(it)) } })
      .put("pendingUserInstructions", JSONArray(state.pendingUserInstructions))
      .put("quotaState", encodeQuota(state.quotaState))
      .put("completionStatus", state.completionStatus.name)
      .put("completionReport", state.completionReport?.let(::encodeCompletionReport) ?: JSONObject.NULL)
      .put("milestoneAwaitingReview", state.milestoneAwaitingReview?.let(::encodeMilestone) ?: JSONObject.NULL)
      .put("contextCheckpoints", JSONArray().apply { state.contextCheckpoints.forEach { put(encodeCheckpoint(it)) } })
      .put("history", JSONArray().apply { state.history.forEach { put(encodeHistory(it)) } })
      .put("memberActivities", JSONArray().apply { state.memberActivities.values.forEach { put(encodeMemberActivity(it)) } })
      .put("currentCycleSpendUsd", state.currentCycleSpendUsd)
      .put("dailySpendUsd", state.dailySpendUsd)
      .put("monthlySpendUsd", state.monthlySpendUsd)
      .put("estimatedRemainingCostUsd", state.estimatedRemainingCostUsd ?: JSONObject.NULL)
      .put("headUnavailableError", state.headUnavailableError ?: JSONObject.NULL)
      .put("currentPhaseName", state.currentPhaseName)
      .toString()

  fun decode(raw: String?): MasterLoopSessionState {
    if (raw.isNullOrBlank() || raw == "{}") return MasterLoopSessionState()
    return runCatching {
      val obj = JSONObject(raw)
      val cyclesArr = obj.optJSONArray("cycles") ?: JSONArray()
      val cycles = (0 until cyclesArr.length()).mapNotNull { cyclesArr.optJSONObject(it)?.let(::decodeCycle) }
      val pendingArr = obj.optJSONArray("pendingUserFeatures") ?: JSONArray()
      val pendingFeat = (0 until pendingArr.length()).mapNotNull { pendingArr.optJSONObject(it)?.let(::decodeUserFeatureReq) }
      val cpArr = obj.optJSONArray("contextCheckpoints") ?: JSONArray()
      val checkpoints = (0 until cpArr.length()).mapNotNull { cpArr.optJSONObject(it)?.let(::decodeCheckpoint) }
      val histArr = obj.optJSONArray("history") ?: JSONArray()
      val history = (0 until histArr.length()).mapNotNull { histArr.optJSONObject(it)?.let(::decodeHistory) }
      val actArr = obj.optJSONArray("memberActivities") ?: JSONArray()
      val actMap = linkedMapOf<String, MasterLoopMemberActivity>()
      for (i in 0 until actArr.length()) {
        actArr.optJSONObject(i)?.let(::decodeMemberActivity)?.let { actMap[it.memberId] = it }
      }
      MasterLoopSessionState(
        config = obj.optJSONObject("config")?.let(::decodeConfig) ?: MasterLoopConfig(),
        phase = enumOrDefault(obj.optString("phase"), MasterLoopPhase.IDLE),
        roadmap = if (obj.isNull("roadmap")) null else obj.optJSONObject("roadmap")?.let(::decodeRoadmap),
        cycles = cycles,
        pendingUserFeatures = pendingFeat,
        pendingUserInstructions = decodeStrings(obj.optJSONArray("pendingUserInstructions")),
        quotaState = obj.optJSONObject("quotaState")?.let(::decodeQuota) ?: MasterLoopQuotaSnapshot(),
        completionStatus = enumOrDefault(obj.optString("completionStatus"), MasterLoopCompletionStatus.NOT_STARTED),
        completionReport = if (obj.isNull("completionReport")) null else obj.optJSONObject("completionReport")?.let(::decodeCompletionReport),
        milestoneAwaitingReview = if (obj.isNull("milestoneAwaitingReview")) null else obj.optJSONObject("milestoneAwaitingReview")?.let(::decodeMilestone),
        contextCheckpoints = checkpoints,
        history = history,
        memberActivities = actMap,
        currentCycleSpendUsd = obj.optDouble("currentCycleSpendUsd", 0.0),
        dailySpendUsd = obj.optDouble("dailySpendUsd", 0.0),
        monthlySpendUsd = obj.optDouble("monthlySpendUsd", 0.0),
        estimatedRemainingCostUsd = if (obj.isNull("estimatedRemainingCostUsd")) null else obj.optDouble("estimatedRemainingCostUsd"),
        headUnavailableError = if (obj.isNull("headUnavailableError")) null else obj.optString("headUnavailableError"),
        currentPhaseName = obj.optString("currentPhaseName", "Initialization"),
      )
    }.getOrDefault(MasterLoopSessionState())
  }

  private fun encodeConfig(c: MasterLoopConfig): JSONObject =
    JSONObject()
      .put("featurePlanningMethod", c.featurePlanningMethod.name)
      .put("userDefinedFeatures", JSONArray().apply {
        c.userDefinedFeatures.forEach { f ->
          put(JSONObject().put("id", f.id).put("title", f.title).put("description", f.description).put("priority", f.priority.name))
        }
      })
      .put("uiUxPreferences", JSONObject()
        .put("stylePreset", c.uiUxPreferences.stylePreset.name)
        .put("customDesignDirection", c.uiUxPreferences.customDesignDirection)
        .put("appearanceMode", c.uiUxPreferences.appearanceMode.name)
        .put("colorPaletteNotes", c.uiUxPreferences.colorPaletteNotes)
        .put("typographyPreferences", c.uiUxPreferences.typographyPreferences)
        .put("animationIntensity", c.uiUxPreferences.animationIntensity.name)
        .put("interfaceDensity", c.uiUxPreferences.interfaceDensity.name)
        .put("platformTarget", c.uiUxPreferences.platformTarget.name)
        .put("accessibilityPriorities", c.uiUxPreferences.accessibilityPriorities)
        .put("customDesignBrief", c.uiUxPreferences.customDesignBrief)
        .put("referenceAssetPaths", JSONArray(c.uiUxPreferences.referenceAssetPaths)))
      .put("devPreferences", JSONObject()
        .put("preferredLanguages", c.devPreferences.preferredLanguages)
        .put("preferredFrameworks", c.devPreferences.preferredFrameworks)
        .put("architecturePreference", c.devPreferences.architecturePreference)
        .put("projectStructureNotes", c.devPreferences.projectStructureNotes)
        .put("databasePreference", c.devPreferences.databasePreference)
        .put("testingExpectations", c.devPreferences.testingExpectations)
        .put("documentationRequirements", c.devPreferences.documentationRequirements)
        .put("codeQualityStandards", c.devPreferences.codeQualityStandards)
        .put("performancePriorities", c.devPreferences.performancePriorities)
        .put("compatibilityTargets", c.devPreferences.compatibilityTargets)
        .put("respectExistingTechStack", c.devPreferences.respectExistingTechStack))
      .put("budgetConfig", JSONObject()
        .put("maxTotalBudgetUsd", c.budgetConfig.maxTotalBudgetUsd ?: JSONObject.NULL)
        .put("maxCycleBudgetUsd", c.budgetConfig.maxCycleBudgetUsd ?: JSONObject.NULL)
        .put("maxDailyBudgetUsd", c.budgetConfig.maxDailyBudgetUsd ?: JSONObject.NULL)
        .put("maxMonthlyBudgetUsd", c.budgetConfig.maxMonthlyBudgetUsd ?: JSONObject.NULL)
        .put("preferredProviderIds", JSONArray(c.budgetConfig.preferredProviderIds))
        .put("allowedModelKeys", JSONArray(c.budgetConfig.allowedModelKeys))
        .put("maxTeamMemberCount", c.budgetConfig.maxTeamMemberCount)
        .put("maxParallelTasks", c.budgetConfig.maxParallelTasks)
        .put("maxRetriesPerTask", c.budgetConfig.maxRetriesPerTask)
        .put("maxExecutionSecondsPerTask", c.budgetConfig.maxExecutionSecondsPerTask)
        .put("maxContextUsageFraction", c.budgetConfig.maxContextUsageFraction.toDouble())
        .put("autoResumeAfterQuotaReset", c.budgetConfig.autoResumeAfterQuotaReset))
      .put("additionalPreferences", JSONObject()
        .put("targetCompletionCriteria", c.additionalPreferences.targetCompletionCriteria)
        .put("desiredDeliveryQuality", c.additionalPreferences.desiredDeliveryQuality.name)
        .put("optimizationPriority", c.additionalPreferences.optimizationPriority.name)
        .put("allowHeadProposeAdditionalFeatures", c.additionalPreferences.allowHeadProposeAdditionalFeatures)
        .put("allowHeadModifyArchitecture", c.additionalPreferences.allowHeadModifyArchitecture)
        .put("prioritizeTestsAndDocs", c.additionalPreferences.prioritizeTestsAndDocs)
        .put("pauseForUserReviewAtMilestones", c.additionalPreferences.pauseForUserReviewAtMilestones))

  private fun decodeConfig(obj: JSONObject): MasterLoopConfig {
    val udfArr = obj.optJSONArray("userDefinedFeatures") ?: JSONArray()
    val userFeats = (0 until udfArr.length()).mapNotNull { idx ->
      udfArr.optJSONObject(idx)?.let { f ->
        UserFeatureSeed(
          id = f.optString("id"),
          title = f.optString("title"),
          description = f.optString("description"),
          priority = enumOrDefault(f.optString("priority"), TeamTaskPriority.HIGH),
        )
      }
    }
    val ui = obj.optJSONObject("uiUxPreferences") ?: JSONObject()
    val dev = obj.optJSONObject("devPreferences") ?: JSONObject()
    val bud = obj.optJSONObject("budgetConfig") ?: JSONObject()
    val add = obj.optJSONObject("additionalPreferences") ?: JSONObject()
    return MasterLoopConfig(
      featurePlanningMethod = enumOrDefault(obj.optString("featurePlanningMethod"), FeaturePlanningMethod.HEAD_DESIGNED),
      userDefinedFeatures = userFeats,
      uiUxPreferences = MasterLoopUiUxPreferences(
        stylePreset = enumOrDefault(ui.optString("stylePreset"), UiStylePreset.MODERN),
        customDesignDirection = ui.optString("customDesignDirection"),
        appearanceMode = enumOrDefault(ui.optString("appearanceMode"), UiAppearanceMode.DARK),
        colorPaletteNotes = ui.optString("colorPaletteNotes"),
        typographyPreferences = ui.optString("typographyPreferences"),
        animationIntensity = enumOrDefault(ui.optString("animationIntensity"), AnimationIntensity.SUBTLE),
        interfaceDensity = enumOrDefault(ui.optString("interfaceDensity"), InterfaceDensityPref.COMFORTABLE),
        platformTarget = enumOrDefault(ui.optString("platformTarget"), PlatformTargetPref.MOBILE_FIRST),
        accessibilityPriorities = ui.optString("accessibilityPriorities"),
        customDesignBrief = ui.optString("customDesignBrief"),
        referenceAssetPaths = decodeStrings(ui.optJSONArray("referenceAssetPaths")),
      ),
      devPreferences = MasterLoopDevPreferences(
        preferredLanguages = dev.optString("preferredLanguages"),
        preferredFrameworks = dev.optString("preferredFrameworks"),
        architecturePreference = dev.optString("architecturePreference"),
        projectStructureNotes = dev.optString("projectStructureNotes"),
        databasePreference = dev.optString("databasePreference"),
        testingExpectations = dev.optString("testingExpectations"),
        documentationRequirements = dev.optString("documentationRequirements"),
        codeQualityStandards = dev.optString("codeQualityStandards"),
        performancePriorities = dev.optString("performancePriorities"),
        compatibilityTargets = dev.optString("compatibilityTargets"),
        respectExistingTechStack = dev.optBoolean("respectExistingTechStack", true),
      ),
      budgetConfig = MasterLoopBudgetConfig(
        maxTotalBudgetUsd = if (bud.isNull("maxTotalBudgetUsd")) null else bud.optDouble("maxTotalBudgetUsd"),
        maxCycleBudgetUsd = if (bud.isNull("maxCycleBudgetUsd")) null else bud.optDouble("maxCycleBudgetUsd"),
        maxDailyBudgetUsd = if (bud.isNull("maxDailyBudgetUsd")) null else bud.optDouble("maxDailyBudgetUsd"),
        maxMonthlyBudgetUsd = if (bud.isNull("maxMonthlyBudgetUsd")) null else bud.optDouble("maxMonthlyBudgetUsd"),
        preferredProviderIds = decodeStrings(bud.optJSONArray("preferredProviderIds")),
        allowedModelKeys = decodeStrings(bud.optJSONArray("allowedModelKeys")),
        maxTeamMemberCount = bud.optInt("maxTeamMemberCount", 8),
        maxParallelTasks = bud.optInt("maxParallelTasks", 2),
        maxRetriesPerTask = bud.optInt("maxRetriesPerTask", 2),
        maxExecutionSecondsPerTask = bud.optInt("maxExecutionSecondsPerTask", 180),
        maxContextUsageFraction = bud.optDouble("maxContextUsageFraction", 0.85).toFloat(),
        autoResumeAfterQuotaReset = bud.optBoolean("autoResumeAfterQuotaReset", false),
      ),
      additionalPreferences = MasterLoopAdditionalPreferences(
        targetCompletionCriteria = add.optString("targetCompletionCriteria"),
        desiredDeliveryQuality = enumOrDefault(add.optString("desiredDeliveryQuality"), DeliveryQualityLevel.PRODUCTION),
        optimizationPriority = enumOrDefault(add.optString("optimizationPriority"), OptimizationPriority.BALANCED),
        allowHeadProposeAdditionalFeatures = add.optBoolean("allowHeadProposeAdditionalFeatures", true),
        allowHeadModifyArchitecture = add.optBoolean("allowHeadModifyArchitecture", false),
        prioritizeTestsAndDocs = add.optBoolean("prioritizeTestsAndDocs", true),
        pauseForUserReviewAtMilestones = add.optBoolean("pauseForUserReviewAtMilestones", false),
      ),
    )
  }

  private fun encodeRoadmap(r: MasterLoopRoadmap): JSONObject =
    JSONObject()
      .put("revision", r.revision)
      .put("projectObjective", r.projectObjective)
      .put("requirementsInterpretation", r.requirementsInterpretation)
      .put("features", JSONArray().apply {
        r.features.forEach { f ->
          put(JSONObject()
            .put("id", f.id)
            .put("title", f.title)
            .put("description", f.description)
            .put("origin", f.origin.name)
            .put("phaseIndex", f.phaseIndex)
            .put("priority", f.priority.name)
            .put("dependencyFeatureIds", JSONArray(f.dependencyFeatureIds))
            .put("acceptanceCriteria", JSONArray(f.acceptanceCriteria))
            .put("requiredSkillSlugs", JSONArray(f.requiredSkillSlugs))
            .put("assignedMemberIds", JSONArray(f.assignedMemberIds))
            .put("estimatedEffortNotes", f.estimatedEffortNotes)
            .put("status", f.status.name)
            .put("reviewNotes", f.reviewNotes))
        }
      })
      .put("phases", JSONArray().apply {
        r.phases.forEach { p ->
          put(JSONObject()
            .put("phaseIndex", p.phaseIndex)
            .put("name", p.name)
            .put("goal", p.goal)
            .put("exitCriteria", p.exitCriteria))
        }
      })
      .put("testingStrategy", r.testingStrategy)
      .put("resourceEstimateSummary", r.resourceEstimateSummary)
      .put("estimatedCostUsd", r.estimatedCostUsd ?: JSONObject.NULL)
      .put("completionCriteria", JSONArray(r.completionCriteria))
      .put("knownRisksAndLimitations", JSONArray(r.knownRisksAndLimitations))
      .put("headCapabilityNotes", r.headCapabilityNotes)
      .put("approvedByUser", r.approvedByUser)
      .put("revisionFeedback", r.revisionFeedback)
      .put("createdAtEpochMs", r.createdAtEpochMs)
      .put("updatedAtEpochMs", r.updatedAtEpochMs)

  private fun decodeRoadmap(obj: JSONObject): MasterLoopRoadmap {
    val fArr = obj.optJSONArray("features") ?: JSONArray()
    val features = (0 until fArr.length()).mapNotNull { i ->
      fArr.optJSONObject(i)?.let { f ->
        RoadmapFeatureItem(
          id = f.optString("id"),
          title = f.optString("title"),
          description = f.optString("description"),
          origin = enumOrDefault(f.optString("origin"), RoadmapFeatureOrigin.USER_REQUESTED),
          phaseIndex = f.optInt("phaseIndex", 1),
          priority = enumOrDefault(f.optString("priority"), TeamTaskPriority.HIGH),
          dependencyFeatureIds = decodeStrings(f.optJSONArray("dependencyFeatureIds")),
          acceptanceCriteria = decodeStrings(f.optJSONArray("acceptanceCriteria")),
          requiredSkillSlugs = decodeStrings(f.optJSONArray("requiredSkillSlugs")),
          assignedMemberIds = decodeStrings(f.optJSONArray("assignedMemberIds")),
          estimatedEffortNotes = f.optString("estimatedEffortNotes"),
          status = enumOrDefault(f.optString("status"), RoadmapFeatureStatus.PLANNED),
          reviewNotes = f.optString("reviewNotes"),
        )
      }
    }
    val pArr = obj.optJSONArray("phases") ?: JSONArray()
    val phases = (0 until pArr.length()).mapNotNull { i ->
      pArr.optJSONObject(i)?.let { p ->
        RoadmapPhase(
          phaseIndex = p.optInt("phaseIndex", i + 1),
          name = p.optString("name"),
          goal = p.optString("goal"),
          exitCriteria = p.optString("exitCriteria"),
        )
      }
    }
    return MasterLoopRoadmap(
      revision = obj.optInt("revision", 1),
      projectObjective = obj.optString("projectObjective"),
      requirementsInterpretation = obj.optString("requirementsInterpretation"),
      features = features,
      phases = phases,
      testingStrategy = obj.optString("testingStrategy"),
      resourceEstimateSummary = obj.optString("resourceEstimateSummary"),
      estimatedCostUsd = if (obj.isNull("estimatedCostUsd")) null else obj.optDouble("estimatedCostUsd"),
      completionCriteria = decodeStrings(obj.optJSONArray("completionCriteria")),
      knownRisksAndLimitations = decodeStrings(obj.optJSONArray("knownRisksAndLimitations")),
      headCapabilityNotes = obj.optString("headCapabilityNotes"),
      approvedByUser = obj.optBoolean("approvedByUser", false),
      revisionFeedback = obj.optString("revisionFeedback"),
      createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
      updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
    )
  }

  private fun encodeCycle(c: MasterLoopCycleRecord): JSONObject =
    JSONObject()
      .put("cycleNumber", c.cycleNumber)
      .put("summary", c.summary)
      .put("focusedFeatureIds", JSONArray(c.focusedFeatureIds))
      .put("assignedTaskIds", JSONArray(c.assignedTaskIds))
      .put("completedTaskIds", JSONArray(c.completedTaskIds))
      .put("failedTaskIds", JSONArray(c.failedTaskIds))
      .put("reviewSummary", c.reviewSummary)
      .put("verificationSummary", c.verificationSummary)
      .put("reassessmentDecision", c.reassessmentDecision)
      .put("cycleCostUsd", c.cycleCostUsd ?: JSONObject.NULL)
      .put("cycleTokens", c.cycleTokens)
      .put("startedAtEpochMs", c.startedAtEpochMs)
      .put("completedAtEpochMs", c.completedAtEpochMs ?: JSONObject.NULL)

  private fun decodeCycle(o: JSONObject): MasterLoopCycleRecord =
    MasterLoopCycleRecord(
      cycleNumber = o.optInt("cycleNumber", 1),
      summary = o.optString("summary"),
      focusedFeatureIds = decodeStrings(o.optJSONArray("focusedFeatureIds")),
      assignedTaskIds = decodeStrings(o.optJSONArray("assignedTaskIds")),
      completedTaskIds = decodeStrings(o.optJSONArray("completedTaskIds")),
      failedTaskIds = decodeStrings(o.optJSONArray("failedTaskIds")),
      reviewSummary = o.optString("reviewSummary"),
      verificationSummary = o.optString("verificationSummary"),
      reassessmentDecision = o.optString("reassessmentDecision"),
      cycleCostUsd = if (o.isNull("cycleCostUsd")) null else o.optDouble("cycleCostUsd"),
      cycleTokens = o.optLong("cycleTokens", 0L),
      startedAtEpochMs = o.optLong("startedAtEpochMs", 0L),
      completedAtEpochMs = if (o.isNull("completedAtEpochMs")) null else o.optLong("completedAtEpochMs"),
    )

  private fun encodeUserFeatureReq(f: UserFeatureRequest): JSONObject =
    JSONObject()
      .put("id", f.id)
      .put("title", f.title)
      .put("description", f.description)
      .put("priority", f.priority.name)
      .put("addedAtEpochMs", f.addedAtEpochMs)

  private fun decodeUserFeatureReq(o: JSONObject): UserFeatureRequest =
    UserFeatureRequest(
      id = o.optString("id"),
      title = o.optString("title"),
      description = o.optString("description"),
      priority = enumOrDefault(o.optString("priority"), TeamTaskPriority.HIGH),
      addedAtEpochMs = o.optLong("addedAtEpochMs", 0L),
    )

  private fun encodeQuota(q: MasterLoopQuotaSnapshot): JSONObject =
    JSONObject()
      .put("limitKind", q.limitKind.name)
      .put("affectedProviderId", q.affectedProviderId ?: JSONObject.NULL)
      .put("affectedProviderName", q.affectedProviderName ?: JSONObject.NULL)
      .put("affectedModelId", q.affectedModelId ?: JSONObject.NULL)
      .put("remainingRequests", q.remainingRequests ?: JSONObject.NULL)
      .put("remainingTokens", q.remainingTokens ?: JSONObject.NULL)
      .put("resetEpochMs", q.resetEpochMs ?: JSONObject.NULL)
      .put("resetTimeReliable", q.resetTimeReliable)
      .put("statusMessage", q.statusMessage)
      .put("pausedDueToLimit", q.pausedDueToLimit)
      .put("awaitingAutoResume", q.awaitingAutoResume)

  private fun decodeQuota(o: JSONObject): MasterLoopQuotaSnapshot =
    MasterLoopQuotaSnapshot(
      limitKind = enumOrDefault(o.optString("limitKind"), ResourceLimitKind.NONE),
      affectedProviderId = if (o.isNull("affectedProviderId")) null else o.optString("affectedProviderId"),
      affectedProviderName = if (o.isNull("affectedProviderName")) null else o.optString("affectedProviderName"),
      affectedModelId = if (o.isNull("affectedModelId")) null else o.optString("affectedModelId"),
      remainingRequests = if (o.isNull("remainingRequests")) null else o.optInt("remainingRequests"),
      remainingTokens = if (o.isNull("remainingTokens")) null else o.optInt("remainingTokens"),
      resetEpochMs = if (o.isNull("resetEpochMs")) null else o.optLong("resetEpochMs"),
      resetTimeReliable = o.optBoolean("resetTimeReliable", false),
      statusMessage = o.optString("statusMessage"),
      pausedDueToLimit = o.optBoolean("pausedDueToLimit", false),
      awaitingAutoResume = o.optBoolean("awaitingAutoResume", false),
    )

  private fun encodeCompletionReport(r: MasterLoopCompletionReport): JSONObject =
    JSONObject()
      .put("completionStatus", r.completionStatus.name)
      .put("headline", r.headline)
      .put("verifiedCriteria", JSONArray(r.verifiedCriteria))
      .put("unmetCriteria", JSONArray(r.unmetCriteria))
      .put("completedFeatures", JSONArray(r.completedFeatures))
      .put("remainingFeatures", JSONArray(r.remainingFeatures))
      .put("optionalRecommendations", JSONArray(r.optionalRecommendations))
      .put("totalCyclesRun", r.totalCyclesRun)
      .put("totalSpendUsd", r.totalSpendUsd ?: JSONObject.NULL)
      .put("estimatedRemainingCostUsd", r.estimatedRemainingCostUsd ?: JSONObject.NULL)
      .put("generatedAtEpochMs", r.generatedAtEpochMs)

  private fun decodeCompletionReport(o: JSONObject): MasterLoopCompletionReport =
    MasterLoopCompletionReport(
      completionStatus = enumOrDefault(o.optString("completionStatus"), MasterLoopCompletionStatus.COMPLETED),
      headline = o.optString("headline"),
      verifiedCriteria = decodeStrings(o.optJSONArray("verifiedCriteria")),
      unmetCriteria = decodeStrings(o.optJSONArray("unmetCriteria")),
      completedFeatures = decodeStrings(o.optJSONArray("completedFeatures")),
      remainingFeatures = decodeStrings(o.optJSONArray("remainingFeatures")),
      optionalRecommendations = decodeStrings(o.optJSONArray("optionalRecommendations")),
      totalCyclesRun = o.optInt("totalCyclesRun", 0),
      totalSpendUsd = if (o.isNull("totalSpendUsd")) null else o.optDouble("totalSpendUsd"),
      estimatedRemainingCostUsd = if (o.isNull("estimatedRemainingCostUsd")) null else o.optDouble("estimatedRemainingCostUsd"),
      generatedAtEpochMs = o.optLong("generatedAtEpochMs", 0L),
    )

  private fun encodeMilestone(m: MasterLoopMilestoneNotice): JSONObject =
    JSONObject()
      .put("phaseName", m.phaseName)
      .put("summary", m.summary)
      .put("completedFeatureCount", m.completedFeatureCount)
      .put("totalFeatureCount", m.totalFeatureCount)
      .put("requiresArchitecturalApproval", m.requiresArchitecturalApproval)

  private fun decodeMilestone(o: JSONObject): MasterLoopMilestoneNotice =
    MasterLoopMilestoneNotice(
      phaseName = o.optString("phaseName"),
      summary = o.optString("summary"),
      completedFeatureCount = o.optInt("completedFeatureCount", 0),
      totalFeatureCount = o.optInt("totalFeatureCount", 0),
      requiresArchitecturalApproval = o.optBoolean("requiresArchitecturalApproval", false),
    )

  private fun encodeCheckpoint(c: AgentContextCheckpoint): JSONObject =
    JSONObject()
      .put("id", c.id)
      .put("memberId", c.memberId)
      .put("memberName", c.memberName)
      .put("taskId", c.taskId ?: JSONObject.NULL)
      .put("cycleNumber", c.cycleNumber)
      .put("utilizationFraction", c.utilizationFraction.toDouble())
      .put("summarizedWork", c.summarizedWork)
      .put("settledDecisions", JSONArray(c.settledDecisions))
      .put("unresolvedIssues", JSONArray(c.unresolvedIssues))
      .put("restoredInstructions", c.restoredInstructions)
      .put("newSessionStarted", c.newSessionStarted)
      .put("createdAtEpochMs", c.createdAtEpochMs)

  private fun decodeCheckpoint(o: JSONObject): AgentContextCheckpoint =
    AgentContextCheckpoint(
      id = o.optString("id"),
      memberId = o.optString("memberId"),
      memberName = o.optString("memberName"),
      taskId = if (o.isNull("taskId")) null else o.optString("taskId"),
      cycleNumber = o.optInt("cycleNumber", 1),
      utilizationFraction = o.optDouble("utilizationFraction", 0.0).toFloat(),
      summarizedWork = o.optString("summarizedWork"),
      settledDecisions = decodeStrings(o.optJSONArray("settledDecisions")),
      unresolvedIssues = decodeStrings(o.optJSONArray("unresolvedIssues")),
      restoredInstructions = o.optString("restoredInstructions"),
      newSessionStarted = o.optBoolean("newSessionStarted", true),
      createdAtEpochMs = o.optLong("createdAtEpochMs", 0L),
    )

  private fun encodeHistory(h: MasterLoopHistoryEvent): JSONObject =
    JSONObject()
      .put("id", h.id)
      .put("cycleNumber", h.cycleNumber)
      .put("type", h.type.name)
      .put("title", h.title)
      .put("details", h.details)
      .put("actorLabel", h.actorLabel)
      .put("timestampEpochMs", h.timestampEpochMs)

  private fun decodeHistory(o: JSONObject): MasterLoopHistoryEvent =
    MasterLoopHistoryEvent(
      id = o.optString("id"),
      cycleNumber = o.optInt("cycleNumber", 0),
      type = enumOrDefault(o.optString("type"), MasterLoopHistoryType.PLANNING_DECISION),
      title = o.optString("title"),
      details = o.optString("details"),
      actorLabel = o.optString("actorLabel", "Head"),
      timestampEpochMs = o.optLong("timestampEpochMs", 0L),
    )

  private fun encodeMemberActivity(a: MasterLoopMemberActivity): JSONObject =
    JSONObject()
      .put("memberId", a.memberId)
      .put("memberName", a.memberName)
      .put("rolesLabel", a.rolesLabel)
      .put("currentTaskId", a.currentTaskId ?: JSONObject.NULL)
      .put("currentTaskTitle", a.currentTaskTitle ?: JSONObject.NULL)
      .put("statusLabel", a.statusLabel)
      .put("activeSkillSlugs", JSONArray(a.activeSkillSlugs))
      .put("lastResultSummary", a.lastResultSummary ?: JSONObject.NULL)
      .put("isWaitingOrBlocked", a.isWaitingOrBlocked)
      .put("blockerReason", a.blockerReason ?: JSONObject.NULL)
      .put("updatedAtEpochMs", a.updatedAtEpochMs)

  private fun decodeMemberActivity(o: JSONObject): MasterLoopMemberActivity =
    MasterLoopMemberActivity(
      memberId = o.optString("memberId"),
      memberName = o.optString("memberName"),
      rolesLabel = o.optString("rolesLabel"),
      currentTaskId = if (o.isNull("currentTaskId")) null else o.optString("currentTaskId"),
      currentTaskTitle = if (o.isNull("currentTaskTitle")) null else o.optString("currentTaskTitle"),
      statusLabel = o.optString("statusLabel", "Idle"),
      activeSkillSlugs = decodeStrings(o.optJSONArray("activeSkillSlugs")),
      lastResultSummary = if (o.isNull("lastResultSummary")) null else o.optString("lastResultSummary"),
      isWaitingOrBlocked = o.optBoolean("isWaitingOrBlocked", false),
      blockerReason = if (o.isNull("blockerReason")) null else o.optString("blockerReason"),
      updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L),
    )

  private fun decodeStrings(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
  }

  private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, fallback: T): T =
    runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
}
