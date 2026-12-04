package com.example.data.teams

import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.ProjectTestRunnerService
import com.example.data.diagnostics.WorkspaceDiagnosticsAnalysisResult
import com.example.data.projects.ProjectFileService
import com.example.data.storage.ProjectRepository
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectTestSuiteReport
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.domain.model.TeamTask
import com.example.domain.model.TeamVerificationFinding
import com.example.domain.model.TeamVerificationSummary
import java.util.UUID

data class WorkspaceAutomatedChecksResult(
  val diagnostics: WorkspaceDiagnosticsAnalysisResult,
  val testReport: ProjectTestSuiteReport,
  val errorIssues: List<ProjectDiagnosticIssue>,
  val warningIssues: List<ProjectDiagnosticIssue>,
)

/**
 * Independent verification & automated diagnostics/tests coordinator for Create Teams.
 * - Executes Oasis's real [ProjectDiagnosticsEngine] and [ProjectTestRunnerService].
 * - Enforces independence between producer (Implementer/Polisher) and verifier (Debugger/Tester/Pentester).
 */
class TeamVerificationCoordinator(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
  private val testRunnerService: ProjectTestRunnerService = ProjectTestRunnerService(),
) {

  /**
   * Selects a genuinely distinct verifying member whenever possible so an Implementer
   * never self-certifies their own edits.
   */
  fun selectIndependentVerifier(
    role: TeamRole,
    members: List<TeamMemberConfig>,
    producerMemberIds: Set<String>,
  ): TeamMemberConfig? {
    val eligible = members.filter { it.enabled && role in it.roles && it.modelId.isNotBlank() }
    if (eligible.isEmpty()) return null
    val distinctPeer = eligible.firstOrNull { it.memberId !in producerMemberIds }
    return distinctPeer ?: eligible.firstOrNull()
  }

  fun isIndependentPeer(
    verifierMemberId: String?,
    producerMemberIds: Set<String>,
  ): Boolean =
    verifierMemberId != null && verifierMemberId !in producerMemberIds

  suspend fun runWorkspaceDiagnosticsAndTests(
    projectId: String,
    unsavedOverrides: Map<String, String> = emptyMap(),
    knownSecrets: Collection<String> = emptyList(),
  ): WorkspaceAutomatedChecksResult? {
    val project = projectRepository.getProjectById(projectId) ?: return null
    val savedFiles = projectRepository.getFilesForProject(projectId)
    val projectRoot = fileService.projectDirectory(projectId)

    val diagnostics =
      diagnosticsEngine.analyzeWorkspace(
        project = project,
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
        previewSession = PreviewSessionSnapshot(projectId = projectId),
        buildCompatibilityReport = null,
        latestBuildRecord = null,
        activeBuildStatus = ActiveBuildStatus(projectId = projectId),
        knownSecrets = knownSecrets,
      )

    val effectiveFiles =
      diagnosticsEngine.buildEffectiveFiles(
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
      )
    val testReport =
      testRunnerService.runTests(
        project = project,
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
        effectiveFiles = effectiveFiles,
        staticIssues = diagnostics.issues,
        knownSecrets = knownSecrets,
      )

    val errors = diagnostics.issues.filter { it.severity == DiagnosticSeverity.ERROR }
    val warnings = diagnostics.issues.filter { it.severity == DiagnosticSeverity.WARNING }

    return WorkspaceAutomatedChecksResult(
      diagnostics = diagnostics,
      testReport = testReport,
      errorIssues = errors,
      warningIssues = warnings,
    )
  }

  fun parseVerificationVerdict(
    replyText: String,
    automatedErrorsCount: Int,
    automatedFailedTestsCount: Int,
  ): Boolean {
    val normalized = replyText.trim()
    val hasExplicitPass = Regex("""(?im)^\s*(?:\*{0,2})VERDICT\s*:\s*PASS\b""").containsMatchIn(normalized)
    val hasExplicitFail = Regex("""(?im)^\s*(?:\*{0,2})VERDICT\s*:\s*FAIL\b""").containsMatchIn(normalized)
    if (hasExplicitFail) return false
    if (automatedErrorsCount > 0 || automatedFailedTestsCount > 0) return false
    if (hasExplicitPass) return true
    val failSignals =
      Regex("""(?i)\b(critical\s+bug|blocker|security\s+vulnerability|failed\s+check|unresolved\s+error)\b""")
    return !failSignals.containsMatchIn(normalized)
  }

  fun buildFinding(
    task: TeamTask,
    reviewer: TeamMemberConfig,
    role: TeamRole,
    passed: Boolean,
    replyText: String,
    automatedChecks: WorkspaceAutomatedChecksResult?,
  ): TeamVerificationFinding {
    val lines = replyText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val firstLine = lines.firstOrNull { !it.startsWith("VERDICT:", ignoreCase = true) } ?: lines.firstOrNull().orEmpty()
    val isTheoretical = replyText.contains("[THEORETICAL]", ignoreCase = true) && !replyText.contains("[VERIFIED]", ignoreCase = true)
    val severity =
      when {
        !passed && (role == TeamRole.PENTESTER || role == TeamRole.DEBUGGER) -> "ERROR"
        !passed -> "WARNING"
        else -> "INFO"
      }
    val extraEvidence =
      automatedChecks?.let { chk ->
        " Diagnostics: ${chk.errorIssues.size} error(s), ${chk.warningIssues.size} warning(s); Tests: ${chk.testReport.summary}"
      }.orEmpty()

    return TeamVerificationFinding(
      id = "tfind_${UUID.randomUUID().toString().replace("-", "").take(10)}",
      taskId = task.id,
      reviewerMemberId = reviewer.memberId,
      reviewerName = reviewer.customName,
      reviewerRole = role,
      passed = passed,
      severityLabel = severity,
      isVerifiedEvidence = !isTheoretical,
      summary = firstLine.ifBlank { "${role.displayName} ${if (passed) "passed" else "found issues"}" }.take(180),
      details = (replyText.take(900) + extraEvidence).trim(),
      affectedFiles = task.relevantFiles,
      timestampEpochMs = System.currentTimeMillis(),
    )
  }

  fun summarizeVerification(
    implementerCompleted: Boolean,
    polisherApplied: Boolean,
    findings: List<TeamVerificationFinding>,
    automatedChecks: WorkspaceAutomatedChecksResult?,
    independentPeerVerification: Boolean,
    unresolvedConflictCount: Int,
  ): TeamVerificationSummary {
    val debuggerFindings = findings.filter { it.reviewerRole == TeamRole.DEBUGGER }
    val testerFindings = findings.filter { it.reviewerRole == TeamRole.TESTER }
    val pentesterFindings = findings.filter { it.reviewerRole == TeamRole.PENTESTER }

    val diagErrors = automatedChecks?.errorIssues?.size ?: 0
    val diagWarnings = automatedChecks?.warningIssues?.size ?: 0
    val diagPassed = automatedChecks?.let { it.errorIssues.isEmpty() }

    val testsPassedCount = automatedChecks?.testReport?.passedCount ?: 0
    val testsFailedCount = automatedChecks?.testReport?.failedCount ?: 0
    val testsNotExecCount = automatedChecks?.testReport?.notExecutedCount ?: 0
    val testsPassed =
      automatedChecks?.let {
        it.testReport.hasExecutedChecks && it.testReport.failedCount == 0
      }

    val unresolvedIssues =
      findings.count { !it.passed && it.isVerifiedEvidence } +
        diagErrors +
        testsFailedCount +
        unresolvedConflictCount

    return TeamVerificationSummary(
      implementerCompleted = implementerCompleted,
      debuggerReviewed = debuggerFindings.isNotEmpty(),
      debuggerPassed = debuggerFindings.takeIf { it.isNotEmpty() }?.all { it.passed },
      testerPassed = testerFindings.takeIf { it.isNotEmpty() }?.all { it.passed },
      pentesterReviewed = pentesterFindings.isNotEmpty(),
      pentesterPassed = pentesterFindings.takeIf { it.isNotEmpty() }?.all { it.passed },
      polisherApplied = polisherApplied,
      automatedDiagnosticsPassed = diagPassed,
      automatedTestsPassed = testsPassed,
      diagnosticErrorCount = diagErrors,
      diagnosticWarningCount = diagWarnings,
      testPassedCount = testsPassedCount,
      testFailedCount = testsFailedCount,
      testNotExecutedCount = testsNotExecCount,
      independentPeerVerification = independentPeerVerification,
      unresolvedIssueCount = unresolvedIssues,
      findings = findings,
    )
  }
}
