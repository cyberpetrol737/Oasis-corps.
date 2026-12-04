package com.example.data.teams

import com.example.data.providers.UsageTrackingService
import com.example.data.security.SecretFilePolicy
import com.example.domain.model.ProjectFile
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamFinalReport
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamSessionStatus
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.TeamTaskStatus
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class InitialPlanResult(
  val tasks: List<TeamTask>,
  val skippedRolesWithReasons: Map<TeamRole, String>,
  val headMemberId: String?,
  val headModeLabel: String,
)

/**
 * Dependency-aware team task graph planner and honest evidence-backed final report compiler.
 */
object TeamTaskPlannerAndReportBuilder {

  fun buildInitialPlan(
    sessionId: String,
    projectId: String,
    userPrompt: String,
    team: TeamDefinition,
    projectFiles: List<ProjectFile>,
    verificationCoordinator: TeamVerificationCoordinator,
  ): InitialPlanResult {
    val activeMembers = team.members.filter { it.enabled && it.modelId.isNotBlank() }
    val skippedRoles = linkedMapOf<TeamRole, String>()
    val now = System.currentTimeMillis()
    val nonDirPaths =
      projectFiles
        .filter { !it.isDirectory && !SecretFilePolicy.isSecretFilePath(it.path) }
        .map { it.path }
        .sorted()
    val primaryFocusPaths =
      extractMentionedPaths(userPrompt, nonDirPaths)
        .ifEmpty { nonDirPaths.take(4) }

    val headMember = activeMembers.firstOrNull { TeamRole.HEAD in it.roles }
    val headModeLabel =
      if (headMember != null) "Head: ${headMember.customName} (${headMember.modelDisplayName})"
      else "Built-in Head Coordinator"

    val tasks = mutableListOf<TeamTask>()
    var orderIdx = 0

    // 1. Optional Planner stage (when PLANNER role is assigned)
    val planner = activeMembers.firstOrNull { TeamRole.PLANNER in it.roles }
    var plannerTaskId: String? = null
    if (planner != null) {
      val id = newTaskId()
      plannerTaskId = id
      tasks +=
        TeamTask(
          id = id,
          sessionId = sessionId,
          projectId = projectId,
          orderIndex = orderIdx++,
          title = "Analyze goal & decompose task plan",
          description = "Analyze project structure and user prompt to break down implementation & verification steps without editing unrelated files.",
          assignedMemberId = planner.memberId,
          supportingMemberIds = activeMembers.filter { it.memberId != planner.memberId && TeamRole.PLANNER in it.roles }.map { it.memberId },
          requiredRole = TeamRole.PLANNER,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = emptyList(),
          status = TeamTaskStatus.READY,
          relevantFiles = primaryFocusPaths,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    // 2. Implementation tasks distributed cleanly across assigned Implementers without duplicating identical work
    val implementers = activeMembers.filter { TeamRole.IMPLEMENTER in it.roles }
    val implTaskIds = mutableListOf<String>()
    if (implementers.isNotEmpty()) {
      if (implementers.size == 1 || primaryFocusPaths.size <= 1) {
        val primaryImpl = implementers.first()
        val id = newTaskId()
        implTaskIds += id
        tasks +=
          TeamTask(
            id = id,
            sessionId = sessionId,
            projectId = projectId,
            orderIndex = orderIdx++,
            title = "Implement requested changes",
            description = userPrompt.trim(),
            assignedMemberId = primaryImpl.memberId,
            supportingMemberIds = implementers.drop(1).map { it.memberId },
            requiredRole = TeamRole.IMPLEMENTER,
            priority = TeamTaskPriority.HIGH,
            dependencyTaskIds = listOfNotNull(plannerTaskId),
            status = if (plannerTaskId == null) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
            relevantFiles = primaryFocusPaths,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
      } else {
        // Partition workspace files across multiple Implementers so teammates do not race on the same files
        val chunks = partitionPaths(primaryFocusPaths, implementers.size)
        implementers.forEachIndexed { idx, member ->
          val slice = chunks.getOrElse(idx) { emptyList() }
          if (slice.isNotEmpty()) {
            val id = newTaskId()
            implTaskIds += id
            tasks +=
              TeamTask(
                id = id,
                sessionId = sessionId,
                projectId = projectId,
                orderIndex = orderIdx++,
                title = "Implement changes (${slice.joinToString(", ")})",
                description = "${userPrompt.trim()}\nFocus strictly on assigned files: ${slice.joinToString(", ")}.",
                assignedMemberId = member.memberId,
                requiredRole = TeamRole.IMPLEMENTER,
                priority = TeamTaskPriority.HIGH,
                dependencyTaskIds = listOfNotNull(plannerTaskId),
                status = if (plannerTaskId == null) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
                relevantFiles = slice,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
              )
          }
        }
      }
    }

    val producerIds = implementers.map { it.memberId }.toSet()

    // 3. Polisher stage (if assigned) — evaluates relevance explicitly
    val polisher = activeMembers.firstOrNull { TeamRole.POLISHER in it.roles }
    val preVerifyDeps = implTaskIds.toMutableList()
    if (polisher != null) {
      val hasUiOrPolishScope =
        isUiOrPolishRelevant(userPrompt, nonDirPaths)
      if (!hasUiOrPolishScope && implementers.isNotEmpty()) {
        skippedRoles[TeamRole.POLISHER] =
          "Head marked Polisher non-applicable: request targets non-UI backend/config logic only."
      } else {
        val id = newTaskId()
        preVerifyDeps += id
        tasks +=
          TeamTask(
            id = id,
            sessionId = sessionId,
            projectId = projectId,
            orderIndex = orderIdx++,
            title = "Polish UX, accessibility & readability",
            description = "Review implemented changes for layout spacing, accessibility labels, error copy, and clean structure without altering architecture.",
            assignedMemberId = polisher.memberId,
            requiredRole = TeamRole.POLISHER,
            priority = TeamTaskPriority.MEDIUM,
            dependencyTaskIds = implTaskIds.ifEmpty { listOfNotNull(plannerTaskId) },
            status = if (implTaskIds.isEmpty() && plannerTaskId == null) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
            relevantFiles = primaryFocusPaths,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
          )
      }
    }

    // 4. Independent Verification Roles (Debugger, Tester, Pentester)
    val debugger = verificationCoordinator.selectIndependentVerifier(TeamRole.DEBUGGER, activeMembers, producerIds)
    val verifyDeps = preVerifyDeps.ifEmpty { listOfNotNull(plannerTaskId) }
    val verificationTaskIds = mutableListOf<String>()

    if (debugger != null) {
      val id = newTaskId()
      verificationTaskIds += id
      tasks +=
        TeamTask(
          id = id,
          sessionId = sessionId,
          projectId = projectId,
          orderIndex = orderIdx++,
          title = "Independent Debugger & diagnostics verification",
          description = "Independently inspect code changes against the original user prompt, project diagnostics, and tests.",
          assignedMemberId = debugger.memberId,
          requiredRole = TeamRole.DEBUGGER,
          priority = TeamTaskPriority.CRITICAL,
          dependencyTaskIds = verifyDeps,
          status = if (verifyDeps.isEmpty()) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
          relevantFiles = primaryFocusPaths,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    val tester = verificationCoordinator.selectIndependentVerifier(TeamRole.TESTER, activeMembers, producerIds)
    if (tester != null) {
      val id = newTaskId()
      verificationTaskIds += id
      tasks +=
        TeamTask(
          id = id,
          sessionId = sessionId,
          projectId = projectId,
          orderIndex = orderIdx++,
          title = "Tester / Exploiter edge-case verification",
          description = "Probe edge cases, empty/invalid inputs, state transitions, and functional correctness within authorized project scope.",
          assignedMemberId = tester.memberId,
          requiredRole = TeamRole.TESTER,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = verifyDeps,
          status = if (verifyDeps.isEmpty()) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
          relevantFiles = primaryFocusPaths,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    val pentester = verificationCoordinator.selectIndependentVerifier(TeamRole.PENTESTER, activeMembers, producerIds)
    if (pentester != null) {
      val id = newTaskId()
      verificationTaskIds += id
      tasks +=
        TeamTask(
          id = id,
          sessionId = sessionId,
          projectId = projectId,
          orderIndex = orderIdx++,
          title = "Pentester authorized security review",
          description = "Audit auth, permission boundaries, secret handling, input validation, and integrations strictly inside authorized workspace scope.",
          assignedMemberId = pentester.memberId,
          requiredRole = TeamRole.PENTESTER,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = verifyDeps,
          status = if (verifyDeps.isEmpty()) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
          relevantFiles = primaryFocusPaths,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    // 5. Optional Head Supervision Synthesis Task
    if (headMember != null) {
      val allPreceding = verificationTaskIds.ifEmpty { verifyDeps }
      tasks +=
        TeamTask(
          id = newTaskId(),
          sessionId = sessionId,
          projectId = projectId,
          orderIndex = orderIdx++,
          title = "Head final coordination & readiness synthesis",
          description = "Verify all role deliverables, unresolved defects/conflicts, and compile final honest team report.",
          assignedMemberId = headMember.memberId,
          requiredRole = TeamRole.HEAD,
          priority = TeamTaskPriority.HIGH,
          dependencyTaskIds = allPreceding,
          status = if (allPreceding.isEmpty()) TeamTaskStatus.READY else TeamTaskStatus.PLANNED,
          relevantFiles = primaryFocusPaths,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
    }

    return InitialPlanResult(
      tasks = tasks,
      skippedRolesWithReasons = skippedRoles,
      headMemberId = headMember?.memberId,
      headModeLabel = headModeLabel,
    )
  }

  /**
   * Parses structured JSON tasks if Planner emitted a ```team-plan JSON block,
   * returning supplementary concrete implementation subtasks when valid.
   */
  fun parsePlannerTasksHint(replyText: String): List<Pair<String, List<String>>> {
    val match = Regex("```(?:team-plan|json)\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(replyText)
      ?: return emptyList()
    val raw = match.groupValues[1].trim()
    return runCatching {
      val arr =
        when {
          raw.startsWith("[") -> JSONArray(raw)
          raw.startsWith("{") -> JSONObject(raw).optJSONArray("tasks") ?: JSONArray()
          else -> JSONArray()
        }
      buildList {
        for (i in 0 until minOf(arr.length(), 6)) {
          val obj = arr.optJSONObject(i) ?: continue
          val title = obj.optString("title").trim()
          if (title.isEmpty()) continue
          val filesArr = obj.optJSONArray("files") ?: JSONArray()
          val files =
            (0 until filesArr.length())
              .mapNotNull { filesArr.optString(it).trim().takeIf { p -> p.isNotEmpty() } }
          add(title to files)
        }
      }
    }.getOrDefault(emptyList())
  }

  fun buildFinalReport(
    session: TeamSession,
    skippedRolesFromPlan: Map<TeamRole, String> = emptyMap(),
  ): TeamFinalReport {
    val completedTasks = session.tasks.filter { it.status == TeamTaskStatus.COMPLETED }
    val executedRoles =
      completedTasks.map { it.requiredRole }.distinct()

    val assignedRoles =
      session.membersSnapshot.filter { it.enabled }.flatMap { it.roles }.toSet()
    val skippedMap = linkedMapOf<TeamRole, String>().apply { putAll(skippedRolesFromPlan) }
    assignedRoles.forEach { role ->
      if (role !in executedRoles && !skippedMap.containsKey(role)) {
        val cancelledOrFailed = session.tasks.filter { it.requiredRole == role }
        val reason =
          when {
            cancelledOrFailed.isEmpty() ->
              "No task was queued for ${role.displayName} in this run."
            cancelledOrFailed.any { it.status == TeamTaskStatus.CANCELLED } ->
              "Role task cancelled before completion."
            cancelledOrFailed.any { it.status == TeamTaskStatus.FAILED } ->
              cancelledOrFailed.firstOrNull { !it.errorMessage.isNullOrBlank() }?.errorMessage
                ?: "Execution failed before verification could pass."
            else ->
              "Run ${session.status.label.lowercase(Locale.US)} before ${role.displayName} completed."
          }
        skippedMap[role] = reason
      }
    }

    val modifiedFiles =
      session.tasks
        .filter { it.stagedChangeSetId != null }
        .flatMap { it.relevantFiles }
        .distinct()
        .sorted()
    val changeSetIds = session.tasks.mapNotNull { it.stagedChangeSetId }.distinct()

    val unresolvedList = mutableListOf<String>()
    session.conflicts
      .filter { it.resolution == TeamConflictResolution.PENDING }
      .forEach { c -> unresolvedList += "Pending file conflict on ${c.path}: ${c.reason}" }
    session.verificationSummary.findings
      .filter { !it.passed }
      .forEach { f -> unresolvedList += "[${f.reviewerRole.shortLabel}] ${f.summary}" }
    session.tasks
      .filter { it.status == TeamTaskStatus.FAILED || it.status == TeamTaskStatus.BLOCKED }
      .forEach { t -> unresolvedList += "Task '${t.title}' (${t.status.label}): ${t.errorMessage ?: "blocked"}" }
    if (session.verificationSummary.diagnosticErrorCount > 0) {
      unresolvedList += "Workspace diagnostics reported ${session.verificationSummary.diagnosticErrorCount} error(s)."
    }
    if (session.verificationSummary.testFailedCount > 0) {
      unresolvedList += "Automated checks reported ${session.verificationSummary.testFailedCount} failed check(s)."
    }

    val honestyNotes = mutableListOf<String>()
    if (!session.verificationSummary.independentPeerVerification &&
      session.verificationSummary.debuggerReviewed
    ) {
      honestyNotes +=
        "Debugger check shared the same team member as implementation because no separate verifier was configured."
    }
    if (session.verificationSummary.testNotExecutedCount > 0) {
      honestyNotes +=
        "${session.verificationSummary.testNotExecutedCount} external test runner check(s) could not execute inside the Android sandbox and were marked Not Executed."
    }
    if (session.usageSummary.hasUnpricedModels || session.usageSummary.estimatedCostUsd == null) {
      honestyNotes +=
        "Token billing rates are unavailable or partial for one or more member models; USD spend is shown only where configured."
    }
    if (changeSetIds.isNotEmpty()) {
      honestyNotes +=
        "Proposed edits were staged via Oasis Change Review (${changeSetIds.size} change set(s)) and require explicit user review/approval before overwriting disk."
    }

    val headline =
      when {
        session.status == TeamSessionStatus.STOPPED ->
          "Team run stopped by user (${completedTasks.size}/${session.tasks.size} tasks completed)."
        session.status == TeamSessionStatus.PAUSED || session.status == TeamSessionStatus.RECOVERED_PAUSED ->
          "Team run paused (${completedTasks.size}/${session.tasks.size} tasks completed)."
        unresolvedList.isEmpty() && completedTasks.size == session.tasks.size ->
          "Team run completed cleanly (${completedTasks.size}/${session.tasks.size} tasks verified)."
        else ->
          "Team run finished with ${unresolvedList.size} unresolved issue(s)/warning(s) (${completedTasks.size}/${session.tasks.size} tasks completed)."
      }

    return TeamFinalReport(
      sessionId = session.id,
      projectId = session.projectId,
      generatedAtEpochMs = System.currentTimeMillis(),
      headline = headline,
      userGoalSummary = session.userPrompt.trim().take(240),
      executedRoles = executedRoles,
      skippedRolesWithReasons = skippedMap,
      completedTaskCount = completedTasks.size,
      totalTaskCount = session.tasks.size,
      modifiedFiles = modifiedFiles,
      stagedChangeSetIds = changeSetIds,
      verificationSummary = session.verificationSummary,
      unresolvedDefectsOrConflicts = unresolvedList.distinct(),
      usageSummary = session.usageSummary,
      honestyNotes = honestyNotes.distinct(),
    )
  }

  private fun extractMentionedPaths(prompt: String, candidatePaths: List<String>): List<String> =
    candidatePaths.filter { path ->
      val fileName = path.substringAfterLast('/')
      prompt.contains(path, ignoreCase = true) ||
        (fileName.length >= 4 && prompt.contains(fileName, ignoreCase = true))
    }

  private fun partitionPaths(paths: List<String>, buckets: Int): List<List<String>> {
    val result = List(buckets.coerceAtLeast(1)) { mutableListOf<String>() }
    paths.forEachIndexed { idx, path ->
      result[idx % result.size] += path
    }
    return result
  }

  private fun isUiOrPolishRelevant(prompt: String, paths: List<String>): Boolean {
    val uiKeywords = listOf("ui", "screen", "layout", "theme", "css", "html", "component", "button", "accessibility", "polish", "design", "compose", "view", "page", "style")
    if (uiKeywords.any { prompt.contains(it, ignoreCase = true) }) return true
    return paths.any { p ->
      p.endsWith(".html", ignoreCase = true) ||
        p.endsWith(".css", ignoreCase = true) ||
        p.endsWith(".tsx", ignoreCase = true) ||
        p.endsWith(".jsx", ignoreCase = true) ||
        p.contains("/ui/", ignoreCase = true)
    }
  }

  private fun newTaskId(): String =
    "ttask_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}
