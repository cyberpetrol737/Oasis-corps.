package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.ContextCompressionStage
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.DiffLineType
import com.example.domain.model.FailoverHopRecord
import com.example.domain.model.MasterLoopPhase
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamCostEstimate
import com.example.domain.model.TeamDecisionRecord
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionMode
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamFileConflict
import com.example.domain.model.TeamFileLock
import com.example.domain.model.TeamFinalReport
import com.example.domain.model.TeamInternalMessage
import com.example.domain.model.TeamInternalMessageType
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamMemberUsage
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import com.example.domain.model.TeamUsageSummary
import com.example.domain.model.TeamVerificationFinding
import com.example.domain.model.TeamVerificationSummary
import com.example.domain.model.TokenCountSource
import com.example.domain.model.DiffLine
import com.example.domain.model.UsageSource
import org.json.JSONArray
import org.json.JSONObject

@Entity(
  tableName = "team_definitions",
  indices = [
    Index(value = ["updatedAtEpochMs"]),
    Index(value = ["projectScopeId"]),
  ],
)
data class TeamDefinitionEntity(
  @PrimaryKey val id: String,
  val name: String,
  val description: String,
  val projectScopeId: String? = null,
  val isDefaultTemplate: Boolean = false,
  val membersJson: String,
  val executionPolicyJson: String,
  val executionMode: String = TeamExecutionMode.FOLLOW_GLOBAL.name,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "team_sessions",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId", "updatedAtEpochMs"]),
    Index(value = ["teamId"]),
  ],
)
data class TeamSessionEntity(
  @PrimaryKey val id: String,
  val teamId: String,
  val teamName: String,
  val projectId: String,
  val userPrompt: String,
  val status: String,
  val membersSnapshotJson: String,
  val executionPolicyJson: String,
  val headMemberId: String? = null,
  val headModeLabel: String,
  val messagesJson: String,
  val decisionsJson: String,
  val activeLocksJson: String,
  val conflictsJson: String,
  val verificationSummaryJson: String,
  val usageSummaryJson: String,
  val costEstimateJson: String? = null,
  val finalReportJson: String? = null,
  val activeCycleCount: Int = 0,
  val isMasterLooping: Boolean = false,
  val masterLoopPhase: String = MasterLoopPhase.IDLE.name,
  val masterLoopJson: String = "{}",
  val wasRunningBeforeExit: Boolean = false,
  val pauseOrStopReason: String? = null,
  val lastErrorMessage: String? = null,
  val startedAtEpochMs: Long? = null,
  val completedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "team_tasks",
  foreignKeys =
    [
      ForeignKey(
        entity = TeamSessionEntity::class,
        parentColumns = ["id"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["sessionId", "orderIndex"]),
    Index(value = ["projectId"]),
  ],
)
data class TeamTaskEntity(
  @PrimaryKey val id: String,
  val sessionId: String,
  val projectId: String,
  val orderIndex: Int,
  val title: String,
  val description: String,
  val assignedMemberId: String? = null,
  val supportingMemberIdsJson: String,
  val requiredRole: String,
  val priority: String,
  val dependencyTaskIdsJson: String,
  val status: String,
  val relevantFilesJson: String,
  val stagedChangeSetId: String? = null,
  val completionEvidence: String? = null,
  val verificationSummary: String? = null,
  val errorMessage: String? = null,
  val attemptCount: Int = 0,
  val retryCount: Int = 0,
  val cycleCount: Int = 0,
  val featureId: String? = null,
  val acceptanceCriteria: String? = null,
  val assignedTests: String? = null,
  val headGeneratedBrief: String? = null,
  val createdAtEpochMs: Long,
  val startedAtEpochMs: Long? = null,
  val completedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long,
)

internal object TeamEntityCodec {

  fun encodeMembers(members: List<TeamMemberConfig>): String {
    val arr = JSONArray()
    members.forEach { m ->
      arr.put(
        JSONObject()
          .put("memberId", m.memberId)
          .put("customName", m.customName)
          .put("providerId", m.providerId)
          .put("providerName", m.providerName)
          .put("configId", m.configId)
          .put("configLabel", m.configLabel)
          .put("modelId", m.modelId)
          .put("modelDisplayName", m.modelDisplayName)
          .put("roles", JSONArray(m.roles.map { it.name }))
          .put("customInstructions", m.customInstructions)
          .put("canEditFiles", m.canEditFiles)
          .put("canUseMcp", m.canUseMcp)
          .put("canUseMother", m.canUseMother)
          .put("allowedMcpIntegrationIds", JSONArray(m.allowedMcpIntegrationIds.sorted()))
          .put("maxMemberRequests", m.maxMemberRequests ?: JSONObject.NULL)
          .put("maxMemberSpendUsd", m.maxMemberSpendUsd ?: JSONObject.NULL)
          .put("orderIndex", m.orderIndex)
          .put("enabled", m.enabled)
      )
    }
    return arr.toString()
  }

  fun decodeMembers(raw: String): List<TeamMemberConfig> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val rolesArr = obj.optJSONArray("roles") ?: JSONArray()
          val roles =
            buildSet {
              for (r in 0 until rolesArr.length()) {
                runCatching { TeamRole.valueOf(rolesArr.optString(r)) }.getOrNull()?.let { add(it) }
              }
            }.ifEmpty { setOf(TeamRole.IMPLEMENTER) }
          val mcpArr = obj.optJSONArray("allowedMcpIntegrationIds") ?: JSONArray()
          val mcpIds =
            buildSet {
              for (j in 0 until mcpArr.length()) {
                val s = mcpArr.optString(j).trim()
                if (s.isNotEmpty()) add(s)
              }
            }
          add(
            TeamMemberConfig(
              memberId = obj.optString("memberId"),
              customName = obj.optString("customName"),
              providerId = obj.optString("providerId"),
              providerName = obj.optString("providerName"),
              configId = obj.optString("configId"),
              configLabel = obj.optString("configLabel"),
              modelId = obj.optString("modelId"),
              modelDisplayName = obj.optString("modelDisplayName"),
              roles = roles,
              customInstructions = obj.optString("customInstructions"),
              canEditFiles = obj.optBoolean("canEditFiles", roles.any { it.defaultCanEditFiles }),
              canUseMcp = obj.optBoolean("canUseMcp", false),
              canUseMother = obj.optBoolean("canUseMother", false),
              allowedMcpIntegrationIds = mcpIds,
              maxMemberRequests = if (obj.isNull("maxMemberRequests")) null else obj.optInt("maxMemberRequests"),
              maxMemberSpendUsd = if (obj.isNull("maxMemberSpendUsd")) null else obj.optDouble("maxMemberSpendUsd"),
              orderIndex = obj.optInt("orderIndex", i),
              enabled = obj.optBoolean("enabled", true),
            )
          )
        }
      }.sortedBy { it.orderIndex }
    }.getOrDefault(emptyList())

  fun encodePolicy(p: TeamExecutionPolicy): String =
    JSONObject()
      .put("concurrencyLimit", p.concurrencyLimit)
      .put("maxTotalRequests", p.maxTotalRequests)
      .put("maxTotalSpendUsd", p.maxTotalSpendUsd ?: JSONObject.NULL)
      .put("maxTaskDurationSec", p.maxTaskDurationSec)
      .put("maxRetries", p.maxRetries)
      .put("maxOrchestrationCycles", p.maxOrchestrationCycles)
      .put("allowFailoverAcrossConfigs", p.allowFailoverAcrossConfigs)
      .put("allowFailoverToLowerOrEqualCostOnly", p.allowFailoverToLowerOrEqualCostOnly)
      .put("requirePreRunConfirmation", p.requirePreRunConfirmation)
      .put("requireConfirmationAboveUsd", p.requireConfirmationAboveUsd)
      .put("enableMotherCursors", p.enableMotherCursors)
      .put("allowHeadGitOperations", p.allowHeadGitOperations)
      .put("allowHeadDeploymentOperations", p.allowHeadDeploymentOperations)
      .toString()

  fun decodePolicy(raw: String): TeamExecutionPolicy =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      TeamExecutionPolicy(
        concurrencyLimit = obj.optInt("concurrencyLimit", 2).coerceIn(1, 8),
        maxTotalRequests = obj.optInt("maxTotalRequests", 40).coerceAtLeast(1),
        maxTotalSpendUsd = if (obj.isNull("maxTotalSpendUsd")) null else obj.optDouble("maxTotalSpendUsd"),
        maxTaskDurationSec = obj.optInt("maxTaskDurationSec", 180).coerceAtLeast(15),
        maxRetries = obj.optInt("maxRetries", 2).coerceIn(0, 10),
        maxOrchestrationCycles = obj.optInt("maxOrchestrationCycles", 4).coerceIn(1, 10),
        allowFailoverAcrossConfigs = obj.optBoolean("allowFailoverAcrossConfigs", true),
        allowFailoverToLowerOrEqualCostOnly = obj.optBoolean("allowFailoverToLowerOrEqualCostOnly", true),
        requirePreRunConfirmation = obj.optBoolean("requirePreRunConfirmation", true),
        requireConfirmationAboveUsd = obj.optDouble("requireConfirmationAboveUsd", 0.05),
        enableMotherCursors = obj.optBoolean("enableMotherCursors", true),
        allowHeadGitOperations = obj.optBoolean("allowHeadGitOperations", false),
        allowHeadDeploymentOperations = obj.optBoolean("allowHeadDeploymentOperations", false),
      )
    }.getOrDefault(TeamExecutionPolicy())

  fun encodeStringList(items: List<String>): String = JSONArray(items).toString()

  fun decodeStringList(raw: String): List<String> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
    }.getOrDefault(emptyList())

  fun encodeMessages(messages: List<TeamInternalMessage>): String {
    val arr = JSONArray()
    messages.forEach { msg ->
      arr.put(
        JSONObject()
          .put("id", msg.id)
          .put("sessionId", msg.sessionId)
          .put("taskId", msg.taskId ?: JSONObject.NULL)
          .put("type", msg.type.name)
          .put("fromMemberId", msg.fromMemberId)
          .put("fromMemberName", msg.fromMemberName)
          .put("fromRole", msg.fromRole?.name ?: JSONObject.NULL)
          .put("toMemberId", msg.toMemberId ?: JSONObject.NULL)
          .put("toMemberName", msg.toMemberName ?: JSONObject.NULL)
          .put("summary", msg.summary)
          .put("details", msg.details)
          .put("referencedFiles", JSONArray(msg.referencedFiles))
          .put("timestampEpochMs", msg.timestampEpochMs)
      )
    }
    return arr.toString()
  }

  fun decodeMessages(raw: String): List<TeamInternalMessage> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val type = runCatching { TeamInternalMessageType.valueOf(obj.optString("type")) }.getOrDefault(TeamInternalMessageType.TASK_ASSIGNMENT)
          val role = if (obj.isNull("fromRole")) null else runCatching { TeamRole.valueOf(obj.optString("fromRole")) }.getOrNull()
          add(
            TeamInternalMessage(
              id = obj.optString("id"),
              sessionId = obj.optString("sessionId"),
              taskId = if (obj.isNull("taskId")) null else obj.optString("taskId"),
              type = type,
              fromMemberId = obj.optString("fromMemberId"),
              fromMemberName = obj.optString("fromMemberName"),
              fromRole = role,
              toMemberId = if (obj.isNull("toMemberId")) null else obj.optString("toMemberId"),
              toMemberName = if (obj.isNull("toMemberName")) null else obj.optString("toMemberName"),
              summary = obj.optString("summary"),
              details = obj.optString("details"),
              referencedFiles = decodeStringList(obj.optJSONArray("referencedFiles")?.toString() ?: "[]"),
              timestampEpochMs = obj.optLong("timestampEpochMs", 0L),
            )
          )
        }
      }
    }.getOrDefault(emptyList())

  fun encodeDecisions(decisions: List<TeamDecisionRecord>): String {
    val arr = JSONArray()
    decisions.forEach { d ->
      arr.put(
        JSONObject()
          .put("id", d.id)
          .put("sessionId", d.sessionId)
          .put("actorMemberId", d.actorMemberId)
          .put("actorLabel", d.actorLabel)
          .put("decisionTitle", d.decisionTitle)
          .put("rationale", d.rationale)
          .put("affectedTaskIds", JSONArray(d.affectedTaskIds))
          .put("timestampEpochMs", d.timestampEpochMs)
      )
    }
    return arr.toString()
  }

  fun decodeDecisions(raw: String): List<TeamDecisionRecord> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          add(
            TeamDecisionRecord(
              id = obj.optString("id"),
              sessionId = obj.optString("sessionId"),
              actorMemberId = obj.optString("actorMemberId"),
              actorLabel = obj.optString("actorLabel"),
              decisionTitle = obj.optString("decisionTitle"),
              rationale = obj.optString("rationale"),
              affectedTaskIds = decodeStringList(obj.optJSONArray("affectedTaskIds")?.toString() ?: "[]"),
              timestampEpochMs = obj.optLong("timestampEpochMs", 0L),
            )
          )
        }
      }
    }.getOrDefault(emptyList())

  fun encodeLocks(locks: List<TeamFileLock>): String {
    val arr = JSONArray()
    locks.forEach { l ->
      arr.put(
        JSONObject()
          .put("path", l.path)
          .put("ownerMemberId", l.ownerMemberId)
          .put("ownerMemberName", l.ownerMemberName)
          .put("taskId", l.taskId)
          .put("baseContentHash", l.baseContentHash)
          .put("acquiredAtEpochMs", l.acquiredAtEpochMs)
      )
    }
    return arr.toString()
  }

  fun decodeLocks(raw: String): List<TeamFileLock> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          add(
            TeamFileLock(
              path = obj.optString("path"),
              ownerMemberId = obj.optString("ownerMemberId"),
              ownerMemberName = obj.optString("ownerMemberName"),
              taskId = obj.optString("taskId"),
              baseContentHash = obj.optString("baseContentHash"),
              acquiredAtEpochMs = obj.optLong("acquiredAtEpochMs", 0L),
            )
          )
        }
      }
    }.getOrDefault(emptyList())

  fun encodeConflicts(conflicts: List<TeamFileConflict>): String {
    val arr = JSONArray()
    conflicts.forEach { c ->
      val diffArr = JSONArray()
      c.diffLines.forEach { line ->
        diffArr.put(
          JSONObject()
            .put("type", line.type.name)
            .put("oldLineNumber", line.oldLineNumber ?: JSONObject.NULL)
            .put("newLineNumber", line.newLineNumber ?: JSONObject.NULL)
            .put("content", line.content)
        )
      }
      arr.put(
        JSONObject()
          .put("id", c.id)
          .put("sessionId", c.sessionId)
          .put("projectId", c.projectId)
          .put("path", c.path)
          .put("taskId", c.taskId)
          .put("proposingMemberId", c.proposingMemberId)
          .put("proposingMemberName", c.proposingMemberName)
          .put("baseContentHash", c.baseContentHash)
          .put("currentWorkspaceHash", c.currentWorkspaceHash)
          .put("currentWorkspaceContent", c.currentWorkspaceContent ?: JSONObject.NULL)
          .put("proposedContent", c.proposedContent ?: JSONObject.NULL)
          .put("operation", c.operation.name)
          .put("reason", c.reason)
          .put("diffLines", diffArr)
          .put("resolution", c.resolution.name)
          .put("resolvedBy", c.resolvedBy ?: JSONObject.NULL)
          .put("createdAtEpochMs", c.createdAtEpochMs)
          .put("resolvedAtEpochMs", c.resolvedAtEpochMs ?: JSONObject.NULL)
      )
    }
    return arr.toString()
  }

  fun decodeConflicts(raw: String): List<TeamFileConflict> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val diffArr = obj.optJSONArray("diffLines") ?: JSONArray()
          val diffs =
            buildList {
              for (d in 0 until diffArr.length()) {
                val dl = diffArr.optJSONObject(d) ?: continue
                add(
                  DiffLine(
                    type = runCatching { DiffLineType.valueOf(dl.optString("type")) }.getOrDefault(DiffLineType.CONTEXT),
                    content = dl.optString("content", dl.optString("text")),
                    oldLineNumber = if (dl.isNull("oldLineNumber")) null else dl.optInt("oldLineNumber"),
                    newLineNumber = if (dl.isNull("newLineNumber")) null else dl.optInt("newLineNumber"),
                  )
                )
              }
            }
          add(
            TeamFileConflict(
              id = obj.optString("id"),
              sessionId = obj.optString("sessionId"),
              projectId = obj.optString("projectId"),
              path = obj.optString("path"),
              taskId = obj.optString("taskId"),
              proposingMemberId = obj.optString("proposingMemberId"),
              proposingMemberName = obj.optString("proposingMemberName"),
              baseContentHash = obj.optString("baseContentHash"),
              currentWorkspaceHash = obj.optString("currentWorkspaceHash"),
              currentWorkspaceContent = if (obj.isNull("currentWorkspaceContent")) null else obj.optString("currentWorkspaceContent"),
              proposedContent = if (obj.isNull("proposedContent")) null else obj.optString("proposedContent"),
              operation = runCatching { ChangeOperationType.valueOf(obj.optString("operation")) }.getOrDefault(ChangeOperationType.MODIFY),
              reason = obj.optString("reason"),
              diffLines = diffs,
              resolution = runCatching { TeamConflictResolution.valueOf(obj.optString("resolution")) }.getOrDefault(TeamConflictResolution.PENDING),
              resolvedBy = if (obj.isNull("resolvedBy")) null else obj.optString("resolvedBy"),
              createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
              resolvedAtEpochMs = if (obj.isNull("resolvedAtEpochMs")) null else obj.optLong("resolvedAtEpochMs"),
            )
          )
        }
      }
    }.getOrDefault(emptyList())

  fun encodeVerificationSummary(v: TeamVerificationSummary): String {
    val findingsArr = JSONArray()
    v.findings.forEach { f ->
      findingsArr.put(
        JSONObject()
          .put("id", f.id)
          .put("taskId", f.taskId)
          .put("reviewerMemberId", f.reviewerMemberId)
          .put("reviewerName", f.reviewerName)
          .put("reviewerRole", f.reviewerRole.name)
          .put("passed", f.passed)
          .put("severityLabel", f.severityLabel)
          .put("isVerifiedEvidence", f.isVerifiedEvidence)
          .put("summary", f.summary)
          .put("details", f.details)
          .put("affectedFiles", JSONArray(f.affectedFiles))
          .put("timestampEpochMs", f.timestampEpochMs)
      )
    }
    return JSONObject()
      .put("implementerCompleted", v.implementerCompleted)
      .put("debuggerReviewed", v.debuggerReviewed)
      .put("debuggerPassed", v.debuggerPassed ?: JSONObject.NULL)
      .put("testerPassed", v.testerPassed ?: JSONObject.NULL)
      .put("pentesterReviewed", v.pentesterReviewed)
      .put("pentesterPassed", v.pentesterPassed ?: JSONObject.NULL)
      .put("polisherApplied", v.polisherApplied)
      .put("automatedDiagnosticsPassed", v.automatedDiagnosticsPassed ?: JSONObject.NULL)
      .put("automatedTestsPassed", v.automatedTestsPassed ?: JSONObject.NULL)
      .put("diagnosticErrorCount", v.diagnosticErrorCount)
      .put("diagnosticWarningCount", v.diagnosticWarningCount)
      .put("testPassedCount", v.testPassedCount)
      .put("testFailedCount", v.testFailedCount)
      .put("testNotExecutedCount", v.testNotExecutedCount)
      .put("independentPeerVerification", v.independentPeerVerification)
      .put("unresolvedIssueCount", v.unresolvedIssueCount)
      .put("findings", findingsArr)
      .toString()
  }

  fun decodeVerificationSummary(raw: String): TeamVerificationSummary =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      val fArr = obj.optJSONArray("findings") ?: JSONArray()
      val findings =
        buildList {
          for (i in 0 until fArr.length()) {
            val fo = fArr.optJSONObject(i) ?: continue
            add(
              TeamVerificationFinding(
                id = fo.optString("id"),
                taskId = fo.optString("taskId"),
                reviewerMemberId = fo.optString("reviewerMemberId"),
                reviewerName = fo.optString("reviewerName"),
                reviewerRole = runCatching { TeamRole.valueOf(fo.optString("reviewerRole")) }.getOrDefault(TeamRole.DEBUGGER),
                passed = fo.optBoolean("passed", false),
                severityLabel = fo.optString("severityLabel", "INFO"),
                isVerifiedEvidence = fo.optBoolean("isVerifiedEvidence", true),
                summary = fo.optString("summary"),
                details = fo.optString("details"),
                affectedFiles = decodeStringList(fo.optJSONArray("affectedFiles")?.toString() ?: "[]"),
                timestampEpochMs = fo.optLong("timestampEpochMs", 0L),
              )
            )
          }
        }
      TeamVerificationSummary(
        implementerCompleted = obj.optBoolean("implementerCompleted", false),
        debuggerReviewed = obj.optBoolean("debuggerReviewed", false),
        debuggerPassed = if (obj.isNull("debuggerPassed")) null else obj.optBoolean("debuggerPassed"),
        testerPassed = if (obj.isNull("testerPassed")) null else obj.optBoolean("testerPassed"),
        pentesterReviewed = obj.optBoolean("pentesterReviewed", false),
        pentesterPassed = if (obj.isNull("pentesterPassed")) null else obj.optBoolean("pentesterPassed"),
        polisherApplied = obj.optBoolean("polisherApplied", false),
        automatedDiagnosticsPassed = if (obj.isNull("automatedDiagnosticsPassed")) null else obj.optBoolean("automatedDiagnosticsPassed"),
        automatedTestsPassed = if (obj.isNull("automatedTestsPassed")) null else obj.optBoolean("automatedTestsPassed"),
        diagnosticErrorCount = obj.optInt("diagnosticErrorCount", 0),
        diagnosticWarningCount = obj.optInt("diagnosticWarningCount", 0),
        testPassedCount = obj.optInt("testPassedCount", 0),
        testFailedCount = obj.optInt("testFailedCount", 0),
        testNotExecutedCount = obj.optInt("testNotExecutedCount", 0),
        independentPeerVerification = obj.optBoolean("independentPeerVerification", false),
        unresolvedIssueCount = obj.optInt("unresolvedIssueCount", 0),
        findings = findings,
      )
    }.getOrDefault(TeamVerificationSummary())

  private fun encodeBudget(b: ContextBudgetBreakdown?): JSONObject? {
    if (b == null) return null
    return JSONObject()
      .put("modelId", b.modelId)
      .put("modelDisplayName", b.modelDisplayName)
      .put("modelContextLimit", b.modelContextLimit)
      .put("contextLimitSourceLabel", b.contextLimitSourceLabel)
      .put("tokenCountSource", b.tokenCountSource.name)
      .put("totalInputTokens", b.totalInputTokens)
      .put("totalRequiredTokens", b.totalRequiredTokens)
      .put("remainingTokens", b.remainingTokens)
      .put("utilizationFraction", b.utilizationFraction.toDouble())
      .put("exceedsLimit", b.exceedsLimit)
      .put("compressionApplied", b.compressionApplied)
      .put("compressionSummary", b.compressionSummary ?: JSONObject.NULL)
  }

  private fun decodeBudget(obj: JSONObject?): ContextBudgetBreakdown? {
    if (obj == null) return null
    return ContextBudgetBreakdown(
      modelId = obj.optString("modelId"),
      modelDisplayName = obj.optString("modelDisplayName"),
      modelContextLimit = obj.optInt("modelContextLimit", 32_768),
      contextLimitSourceLabel = obj.optString("contextLimitSourceLabel"),
      tokenCountSource = runCatching { TokenCountSource.valueOf(obj.optString("tokenCountSource")) }.getOrDefault(TokenCountSource.ESTIMATED),
      totalInputTokens = obj.optInt("totalInputTokens", 0),
      totalRequiredTokens = obj.optInt("totalRequiredTokens", 0),
      remainingTokens = obj.optInt("remainingTokens", 0),
      utilizationFraction = obj.optDouble("utilizationFraction", 0.0).toFloat(),
      exceedsLimit = obj.optBoolean("exceedsLimit", false),
      compressionApplied = obj.optBoolean("compressionApplied", false),
      compressionSummary = if (obj.isNull("compressionSummary")) null else obj.optString("compressionSummary"),
    )
  }

  fun encodeUsageSummary(u: TeamUsageSummary): String {
    val membersArr = JSONArray()
    u.memberUsages.values.forEach { mu ->
      val hopsArr = JSONArray()
      mu.failoverHops.forEach { hop ->
        hopsArr.put(
          JSONObject()
            .put("fromProviderName", hop.fromProviderName)
            .put("fromConfigId", hop.fromConfigId)
            .put("fromModelId", hop.fromModelId)
            .put("fromKeyLabel", hop.fromKeyLabel ?: JSONObject.NULL)
            .put("errorCategory", hop.errorCategory.name)
            .put("errorMessage", hop.errorMessage)
            .put("toProviderName", hop.toProviderName ?: JSONObject.NULL)
            .put("toConfigId", hop.toConfigId ?: JSONObject.NULL)
            .put("toModelId", hop.toModelId ?: JSONObject.NULL)
            .put("toKeyLabel", hop.toKeyLabel ?: JSONObject.NULL)
            .put("reason", hop.reason)
        )
      }
      membersArr.put(
        JSONObject()
          .put("memberId", mu.memberId)
          .put("memberName", mu.memberName)
          .put("providerName", mu.providerName)
          .put("modelId", mu.modelId)
          .put("activeModelDisplayName", mu.activeModelDisplayName)
          .put("requestCount", mu.requestCount)
          .put("failedRequests", mu.failedRequests)
          .put("retryCount", mu.retryCount)
          .put("actualInputTokens", mu.actualInputTokens)
          .put("actualOutputTokens", mu.actualOutputTokens)
          .put("estimatedInputTokens", mu.estimatedInputTokens)
          .put("estimatedOutputTokens", mu.estimatedOutputTokens)
          .put("usageSource", mu.usageSource.name)
          .put("estimatedCostUsd", mu.estimatedCostUsd ?: JSONObject.NULL)
          .put("costSource", mu.costSource.name)
          .put("mcpCallCount", mu.mcpCallCount)
          .put("generationCreditsUsed", mu.generationCreditsUsed)
          .put("lastBudgetBreakdown", encodeBudget(mu.lastBudgetBreakdown) ?: JSONObject.NULL)
          .put("failoverHops", hopsArr)
          .put("activeStatusMessage", mu.activeStatusMessage)
          .put("isCancelled", mu.isCancelled)
      )
    }
    return JSONObject()
      .put("totalRequests", u.totalRequests)
      .put("failedRequests", u.failedRequests)
      .put("totalRetries", u.totalRetries)
      .put("totalActualTokens", u.totalActualTokens)
      .put("totalEstimatedTokens", u.totalEstimatedTokens)
      .put("estimatedCostUsd", u.estimatedCostUsd ?: JSONObject.NULL)
      .put("hasUnpricedModels", u.hasUnpricedModels)
      .put("totalMcpCalls", u.totalMcpCalls)
      .put("totalGenerationCredits", u.totalGenerationCredits)
      .put("members", membersArr)
      .toString()
  }

  fun decodeUsageSummary(raw: String): TeamUsageSummary =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      val mArr = obj.optJSONArray("members") ?: JSONArray()
      val map = linkedMapOf<String, TeamMemberUsage>()
      for (i in 0 until mArr.length()) {
        val mo = mArr.optJSONObject(i) ?: continue
        val hopsArr = mo.optJSONArray("failoverHops") ?: JSONArray()
        val hops =
          buildList {
            for (h in 0 until hopsArr.length()) {
              val ho = hopsArr.optJSONObject(h) ?: continue
              add(
                FailoverHopRecord(
                  fromProviderName = ho.optString("fromProviderName"),
                  fromConfigId = ho.optString("fromConfigId"),
                  fromModelId = ho.optString("fromModelId"),
                  fromKeyLabel = if (ho.isNull("fromKeyLabel")) null else ho.optString("fromKeyLabel"),
                  errorCategory = runCatching { ProviderErrorCategory.valueOf(ho.optString("errorCategory")) }.getOrDefault(ProviderErrorCategory.UNKNOWN),
                  errorMessage = ho.optString("errorMessage"),
                  toProviderName = if (ho.isNull("toProviderName")) null else ho.optString("toProviderName"),
                  toConfigId = if (ho.isNull("toConfigId")) null else ho.optString("toConfigId"),
                  toModelId = if (ho.isNull("toModelId")) null else ho.optString("toModelId"),
                  toKeyLabel = if (ho.isNull("toKeyLabel")) null else ho.optString("toKeyLabel"),
                  reason = ho.optString("reason"),
                )
              )
            }
          }
        val mu =
          TeamMemberUsage(
            memberId = mo.optString("memberId"),
            memberName = mo.optString("memberName"),
            providerName = mo.optString("providerName"),
            modelId = mo.optString("modelId"),
            activeModelDisplayName = mo.optString("activeModelDisplayName"),
            requestCount = mo.optInt("requestCount", 0),
            failedRequests = mo.optInt("failedRequests", 0),
            retryCount = mo.optInt("retryCount", 0),
            actualInputTokens = mo.optLong("actualInputTokens", 0L),
            actualOutputTokens = mo.optLong("actualOutputTokens", 0L),
            estimatedInputTokens = mo.optLong("estimatedInputTokens", 0L),
            estimatedOutputTokens = mo.optLong("estimatedOutputTokens", 0L),
            usageSource = runCatching { UsageSource.valueOf(mo.optString("usageSource")) }.getOrDefault(UsageSource.UNAVAILABLE),
            estimatedCostUsd = if (mo.isNull("estimatedCostUsd")) null else mo.optDouble("estimatedCostUsd"),
            costSource = runCatching { CostEstimationSource.valueOf(mo.optString("costSource")) }.getOrDefault(CostEstimationSource.UNAVAILABLE),
            mcpCallCount = mo.optInt("mcpCallCount", 0),
            generationCreditsUsed = mo.optDouble("generationCreditsUsed", 0.0),
            lastBudgetBreakdown = if (mo.isNull("lastBudgetBreakdown")) null else decodeBudget(mo.optJSONObject("lastBudgetBreakdown")),
            failoverHops = hops,
            activeStatusMessage = mo.optString("activeStatusMessage", "Idle"),
            isCancelled = mo.optBoolean("isCancelled", false),
          )
        map[mu.memberId] = mu
      }
      TeamUsageSummary(
        totalRequests = obj.optInt("totalRequests", 0),
        failedRequests = obj.optInt("failedRequests", 0),
        totalRetries = obj.optInt("totalRetries", 0),
        totalActualTokens = obj.optLong("totalActualTokens", 0L),
        totalEstimatedTokens = obj.optLong("totalEstimatedTokens", 0L),
        estimatedCostUsd = if (obj.isNull("estimatedCostUsd")) null else obj.optDouble("estimatedCostUsd"),
        hasUnpricedModels = obj.optBoolean("hasUnpricedModels", false),
        totalMcpCalls = obj.optInt("totalMcpCalls", 0),
        totalGenerationCredits = obj.optDouble("totalGenerationCredits", 0.0),
        memberUsages = map,
      )
    }.getOrDefault(TeamUsageSummary())

  fun encodeCostEstimate(c: TeamCostEstimate?): String? {
    if (c == null) return null
    return JSONObject()
      .put("estimatedInputTokensTotal", c.estimatedInputTokensTotal)
      .put("estimatedOutputTokensTotal", c.estimatedOutputTokensTotal)
      .put("estimatedMinRequests", c.estimatedMinRequests)
      .put("estimatedMaxRequests", c.estimatedMaxRequests)
      .put("estimatedCostUsd", c.estimatedCostUsd ?: JSONObject.NULL)
      .put("pricedMemberCount", c.pricedMemberCount)
      .put("unpricedMemberCount", c.unpricedMemberCount)
      .put("requiresConfirmation", c.requiresConfirmation)
      .put("summaryText", c.summaryText)
      .toString()
  }

  fun decodeCostEstimate(raw: String?): TeamCostEstimate? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
      val obj = JSONObject(raw)
      TeamCostEstimate(
        estimatedInputTokensTotal = obj.optLong("estimatedInputTokensTotal", 0L),
        estimatedOutputTokensTotal = obj.optLong("estimatedOutputTokensTotal", 0L),
        estimatedMinRequests = obj.optInt("estimatedMinRequests", 0),
        estimatedMaxRequests = obj.optInt("estimatedMaxRequests", 0),
        estimatedCostUsd = if (obj.isNull("estimatedCostUsd")) null else obj.optDouble("estimatedCostUsd"),
        pricedMemberCount = obj.optInt("pricedMemberCount", 0),
        unpricedMemberCount = obj.optInt("unpricedMemberCount", 0),
        requiresConfirmation = obj.optBoolean("requiresConfirmation", false),
        summaryText = obj.optString("summaryText"),
      )
    }.getOrNull()
  }

  fun encodeFinalReport(r: TeamFinalReport?): String? {
    if (r == null) return null
    val skippedObj = JSONObject()
    r.skippedRolesWithReasons.forEach { (role, reason) -> skippedObj.put(role.name, reason) }
    return JSONObject()
      .put("sessionId", r.sessionId)
      .put("projectId", r.projectId)
      .put("generatedAtEpochMs", r.generatedAtEpochMs)
      .put("headline", r.headline)
      .put("userGoalSummary", r.userGoalSummary)
      .put("executedRoles", JSONArray(r.executedRoles.map { it.name }))
      .put("skippedRolesWithReasons", skippedObj)
      .put("completedTaskCount", r.completedTaskCount)
      .put("totalTaskCount", r.totalTaskCount)
      .put("modifiedFiles", JSONArray(r.modifiedFiles))
      .put("stagedChangeSetIds", JSONArray(r.stagedChangeSetIds))
      .put("verificationSummaryJson", encodeVerificationSummary(r.verificationSummary))
      .put("unresolvedDefectsOrConflicts", JSONArray(r.unresolvedDefectsOrConflicts))
      .put("usageSummaryJson", encodeUsageSummary(r.usageSummary))
      .put("honestyNotes", JSONArray(r.honestyNotes))
      .toString()
  }

  fun decodeFinalReport(raw: String?): TeamFinalReport? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
      val obj = JSONObject(raw)
      val execArr = obj.optJSONArray("executedRoles") ?: JSONArray()
      val executed =
        buildList {
          for (i in 0 until execArr.length()) {
            runCatching { TeamRole.valueOf(execArr.optString(i)) }.getOrNull()?.let { add(it) }
          }
        }
      val skippedObj = obj.optJSONObject("skippedRolesWithReasons") ?: JSONObject()
      val skipped =
        buildMap {
          skippedObj.keys().forEach { key ->
            runCatching { TeamRole.valueOf(key) }.getOrNull()?.let { role ->
              put(role, skippedObj.optString(key))
            }
          }
        }
      TeamFinalReport(
        sessionId = obj.optString("sessionId"),
        projectId = obj.optString("projectId"),
        generatedAtEpochMs = obj.optLong("generatedAtEpochMs", 0L),
        headline = obj.optString("headline"),
        userGoalSummary = obj.optString("userGoalSummary"),
        executedRoles = executed,
        skippedRolesWithReasons = skipped,
        completedTaskCount = obj.optInt("completedTaskCount", 0),
        totalTaskCount = obj.optInt("totalTaskCount", 0),
        modifiedFiles = decodeStringList(obj.optJSONArray("modifiedFiles")?.toString() ?: "[]"),
        stagedChangeSetIds = decodeStringList(obj.optJSONArray("stagedChangeSetIds")?.toString() ?: "[]"),
        verificationSummary = decodeVerificationSummary(obj.optString("verificationSummaryJson", "{}")),
        unresolvedDefectsOrConflicts = decodeStringList(obj.optJSONArray("unresolvedDefectsOrConflicts")?.toString() ?: "[]"),
        usageSummary = decodeUsageSummary(obj.optString("usageSummaryJson", "{}")),
        honestyNotes = decodeStringList(obj.optJSONArray("honestyNotes")?.toString() ?: "[]"),
      )
    }.getOrNull()
  }
}

fun TeamDefinition.toEntity(): TeamDefinitionEntity =
  TeamDefinitionEntity(
    id = id,
    name = name,
    description = description,
    projectScopeId = projectScopeId,
    isDefaultTemplate = isDefaultTemplate,
    membersJson = TeamEntityCodec.encodeMembers(members),
    executionPolicyJson = TeamEntityCodec.encodePolicy(executionPolicy),
    executionMode = executionMode.name,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun TeamDefinitionEntity.toDomain(): TeamDefinition =
  TeamDefinition(
    id = id,
    name = name,
    description = description,
    projectScopeId = projectScopeId,
    isDefaultTemplate = isDefaultTemplate,
    members = TeamEntityCodec.decodeMembers(membersJson),
    executionPolicy = TeamEntityCodec.decodePolicy(executionPolicyJson),
    executionMode =
      runCatching { TeamExecutionMode.valueOf(executionMode) }
        .getOrDefault(TeamExecutionMode.FOLLOW_GLOBAL),
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun TeamTask.toEntity(): TeamTaskEntity =
  TeamTaskEntity(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    orderIndex = orderIndex,
    title = title,
    description = description,
    assignedMemberId = assignedMemberId,
    supportingMemberIdsJson = TeamEntityCodec.encodeStringList(supportingMemberIds),
    requiredRole = requiredRole.name,
    priority = priority.name,
    dependencyTaskIdsJson = TeamEntityCodec.encodeStringList(dependencyTaskIds),
    status = status.name,
    relevantFilesJson = TeamEntityCodec.encodeStringList(relevantFiles),
    stagedChangeSetId = stagedChangeSetId,
    completionEvidence = completionEvidence,
    verificationSummary = verificationSummary,
    errorMessage = errorMessage,
    attemptCount = attemptCount,
    retryCount = retryCount,
    cycleCount = cycleCount,
    featureId = featureId,
    acceptanceCriteria = acceptanceCriteria,
    assignedTests = assignedTests,
    headGeneratedBrief = headGeneratedBrief,
    createdAtEpochMs = createdAtEpochMs,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun TeamTaskEntity.toDomain(): TeamTask =
  TeamTask(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    orderIndex = orderIndex,
    title = title,
    description = description,
    assignedMemberId = assignedMemberId,
    supportingMemberIds = TeamEntityCodec.decodeStringList(supportingMemberIdsJson),
    requiredRole = runCatching { TeamRole.valueOf(requiredRole) }.getOrDefault(TeamRole.IMPLEMENTER),
    priority = runCatching { TeamTaskPriority.valueOf(priority) }.getOrDefault(TeamTaskPriority.MEDIUM),
    dependencyTaskIds = TeamEntityCodec.decodeStringList(dependencyTaskIdsJson),
    status = runCatching { TeamTaskStatus.valueOf(status) }.getOrDefault(TeamTaskStatus.PLANNED),
    relevantFiles = TeamEntityCodec.decodeStringList(relevantFilesJson),
    stagedChangeSetId = stagedChangeSetId,
    completionEvidence = completionEvidence,
    verificationSummary = verificationSummary,
    errorMessage = errorMessage,
    attemptCount = attemptCount,
    retryCount = retryCount,
    cycleCount = cycleCount,
    featureId = featureId,
    acceptanceCriteria = acceptanceCriteria,
    assignedTests = assignedTests,
    headGeneratedBrief = headGeneratedBrief,
    createdAtEpochMs = createdAtEpochMs,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun TeamSession.toEntity(): TeamSessionEntity =
  TeamSessionEntity(
    id = id,
    teamId = teamId,
    teamName = teamName,
    projectId = projectId,
    userPrompt = userPrompt,
    status = status.name,
    membersSnapshotJson = TeamEntityCodec.encodeMembers(membersSnapshot),
    executionPolicyJson = TeamEntityCodec.encodePolicy(executionPolicy),
    headMemberId = headMemberId,
    headModeLabel = headModeLabel,
    messagesJson = TeamEntityCodec.encodeMessages(messages),
    decisionsJson = TeamEntityCodec.encodeDecisions(decisions),
    activeLocksJson = TeamEntityCodec.encodeLocks(activeLocks),
    conflictsJson = TeamEntityCodec.encodeConflicts(conflicts),
    verificationSummaryJson = TeamEntityCodec.encodeVerificationSummary(verificationSummary),
    usageSummaryJson = TeamEntityCodec.encodeUsageSummary(usageSummary),
    costEstimateJson = TeamEntityCodec.encodeCostEstimate(costEstimate),
    finalReportJson = TeamEntityCodec.encodeFinalReport(finalReport),
    activeCycleCount = activeCycleCount,
    isMasterLooping = isMasterLooping,
    masterLoopPhase = masterLoopState.phase.name,
    masterLoopJson = MasterLoopEntityCodec.encode(masterLoopState),
    wasRunningBeforeExit = wasRunningBeforeExit,
    pauseOrStopReason = pauseOrStopReason,
    lastErrorMessage = lastErrorMessage,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun TeamSessionEntity.toDomain(tasks: List<TeamTask>): TeamSession =
  TeamSession(
    id = id,
    teamId = teamId,
    teamName = teamName,
    projectId = projectId,
    userPrompt = userPrompt,
    status = runCatching { TeamSessionStatus.valueOf(status) }.getOrDefault(TeamSessionStatus.IDLE),
    membersSnapshot = TeamEntityCodec.decodeMembers(membersSnapshotJson),
    executionPolicy = TeamEntityCodec.decodePolicy(executionPolicyJson),
    headMemberId = headMemberId,
    headModeLabel = headModeLabel,
    tasks = tasks.sortedBy { it.orderIndex },
    messages = TeamEntityCodec.decodeMessages(messagesJson),
    decisions = TeamEntityCodec.decodeDecisions(decisionsJson),
    activeLocks = TeamEntityCodec.decodeLocks(activeLocksJson),
    conflicts = TeamEntityCodec.decodeConflicts(conflictsJson),
    verificationSummary = TeamEntityCodec.decodeVerificationSummary(verificationSummaryJson),
    usageSummary = TeamEntityCodec.decodeUsageSummary(usageSummaryJson),
    costEstimate = TeamEntityCodec.decodeCostEstimate(costEstimateJson),
    finalReport = TeamEntityCodec.decodeFinalReport(finalReportJson),
    activeCycleCount = activeCycleCount,
    isMasterLooping = isMasterLooping,
    masterLoopState =
      MasterLoopEntityCodec.decode(masterLoopJson).let { decoded ->
        val fallbackPhase = runCatching { MasterLoopPhase.valueOf(masterLoopPhase) }.getOrNull()
        if (fallbackPhase != null && decoded.phase == MasterLoopPhase.IDLE && fallbackPhase != MasterLoopPhase.IDLE) {
          decoded.copy(phase = fallbackPhase)
        } else {
          decoded
        }
      },
    wasRunningBeforeExit = wasRunningBeforeExit,
    pauseOrStopReason = pauseOrStopReason,
    lastErrorMessage = lastErrorMessage,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

data class TeamSessionWithTasks(
  @Embedded val session: TeamSessionEntity,
  @Relation(parentColumn = "id", entityColumn = "sessionId")
  val tasks: List<TeamTaskEntity>,
)

fun TeamSessionWithTasks.toDomain(): TeamSession =
  session.toDomain(tasks.map { it.toDomain() })

