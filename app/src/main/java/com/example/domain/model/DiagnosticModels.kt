package com.example.domain.model

enum class DiagnosticSeverity(
  val label: String,
  val rank: Int,
) {
  ERROR("Error", 0),
  WARNING("Warning", 1),
  INFO("Info", 2),
}

enum class DiagnosticCategory(val label: String) {
  SYNTAX("Syntax"),
  MISSING_FILE("Missing File"),
  BROKEN_IMPORT("Broken Import"),
  MISSING_DEPENDENCY("Missing Dependency"),
  CONFIGURATION("Configuration"),
  TYPE_CHECK("Type / Structure"),
  BUILD_FAILURE("Build Error"),
  RUNTIME_ERROR("Runtime Error"),
  BROKEN_ASSET("Broken Asset"),
  SECURITY("Security"),
  RELIABILITY("Reliability"),
}

data class ProjectDiagnosticIssue(
  val id: String,
  val fingerprint: String,
  val severity: DiagnosticSeverity,
  val category: DiagnosticCategory,
  val title: String,
  val explanation: String,
  val suggestedResolution: String,
  val filePath: String? = null,
  val lineNumber: Int? = null,
  val columnNumber: Int? = null,
  val codeSnippet: String? = null,
  val isFromUnsavedBuffer: Boolean = false,
  val sourceLabel: String = "Static Analyzer",
) {
  val locationLabel: String
    get() =
      buildString {
        if (!filePath.isNullOrBlank()) {
          append(filePath)
          if (lineNumber != null && lineNumber > 0) {
            append(":$lineNumber")
            if (columnNumber != null && columnNumber > 0) {
              append(":$columnNumber")
            }
          }
        } else {
          append(sourceLabel)
        }
      }
}

enum class TestOutcome(val label: String) {
  PASSED("Passed"),
  FAILED("Failed"),
  SKIPPED("Skipped"),
  NOT_EXECUTED("Not Executed"),
}

data class DetectedTestFramework(
  val id: String,
  val name: String,
  val kind: String,
  val detectedConfigOrFiles: List<String> = emptyList(),
  val canExecuteInSandbox: Boolean = false,
  val toolRequirement: String? = null,
)

data class ProjectTestCaseResult(
  val id: String,
  val suiteName: String,
  val testName: String,
  val outcome: TestOutcome,
  val durationMs: Long = 0L,
  val filePath: String? = null,
  val lineNumber: Int? = null,
  val message: String,
  val failureTrace: String? = null,
  val requiredToolHint: String? = null,
)

data class ProjectTestSuiteReport(
  val id: String,
  val projectId: String,
  val executedAtEpochMs: Long,
  val detectedFrameworks: List<DetectedTestFramework> = emptyList(),
  val testFiles: List<String> = emptyList(),
  val cases: List<ProjectTestCaseResult> = emptyList(),
  val passedCount: Int = cases.count { it.outcome == TestOutcome.PASSED },
  val failedCount: Int = cases.count { it.outcome == TestOutcome.FAILED },
  val skippedCount: Int = cases.count { it.outcome == TestOutcome.SKIPPED },
  val notExecutedCount: Int = cases.count { it.outcome == TestOutcome.NOT_EXECUTED },
  val summary: String = "",
  val hasExecutedChecks: Boolean = false,
  val limitationNotice: String? = null,
)

data class DiagnosticRunRecord(
  val id: String,
  val projectId: String,
  val timestampEpochMs: Long,
  val durationMs: Long,
  val triggerLabel: String,
  val branchName: String? = null,
  val commitShortHash: String? = null,
  val errorCount: Int,
  val warningCount: Int,
  val infoCount: Int,
  val issues: List<ProjectDiagnosticIssue> = emptyList(),
  val testReport: ProjectTestSuiteReport? = null,
  val buildRecordId: String? = null,
  val runtimeStateLabel: String? = null,
  val summary: String = "",
)

data class DiagnosticRunComparison(
  val previousRunId: String,
  val previousTimestampEpochMs: Long,
  val currentRunId: String,
  val newlyResolved: List<ProjectDiagnosticIssue> = emptyList(),
  val newlyIntroduced: List<ProjectDiagnosticIssue> = emptyList(),
  val remaining: List<ProjectDiagnosticIssue> = emptyList(),
)

enum class DiagnosticsScanStatus(val label: String) {
  IDLE("Ready"),
  SCANNING("Scanning workspace…"),
  RUNNING_TESTS("Running tests & checks…"),
  COMPLETED("Completed"),
  CANCELLED("Cancelled"),
}

enum class DiagnosticHealthState(val label: String) {
  NOT_SCANNED("Not scanned"),
  HEALTHY("Healthy"),
  WARNINGS("Warnings"),
  ISSUES_DETECTED("Errors detected"),
}

data class WorkspaceDiagnosticsSnapshot(
  val scanStatus: DiagnosticsScanStatus = DiagnosticsScanStatus.IDLE,
  val activeRun: DiagnosticRunRecord? = null,
  val selectedHistoryRunId: String? = null,
  val history: List<DiagnosticRunRecord> = emptyList(),
  val comparison: DiagnosticRunComparison? = null,
  val severityFilter: DiagnosticSeverity? = null,
  val categoryFilter: DiagnosticCategory? = null,
  val detectedFrameworks: List<DetectedTestFramework> = emptyList(),
  val statusMessage: String =
    "Run Diagnostics to analyze syntax, imports, dependencies, build readiness, runtime errors, and automated checks.",
) {
  val displayedRun: DiagnosticRunRecord?
    get() =
      selectedHistoryRunId?.let { targetId -> history.firstOrNull { it.id == targetId } }
        ?: activeRun
        ?: history.firstOrNull()

  val healthState: DiagnosticHealthState
    get() {
      val run = displayedRun ?: return DiagnosticHealthState.NOT_SCANNED
      val testFailures = run.testReport?.failedCount ?: 0
      return when {
        run.errorCount > 0 || testFailures > 0 -> DiagnosticHealthState.ISSUES_DETECTED
        run.warningCount > 0 -> DiagnosticHealthState.WARNINGS
        else -> DiagnosticHealthState.HEALTHY
      }
    }
}
