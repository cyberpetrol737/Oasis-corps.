package com.example.ui.components.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticHealthState
import com.example.domain.model.DiagnosticRunComparison
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.DiagnosticsScanStatus
import com.example.domain.model.Project
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectTestCaseResult
import com.example.domain.model.ProjectTestSuiteReport
import com.example.domain.model.TestOutcome
import com.example.domain.model.WorkspaceDiagnosticsSnapshot
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisLoadingIndicator
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.projects.formatExactDateTime
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectDiagnosticsPanel(
  project: Project,
  snapshot: WorkspaceDiagnosticsSnapshot,
  isBusy: Boolean,
  hasUnsavedEdits: Boolean,
  confirmDestructiveActions: Boolean,
  onRunDiagnostics: () -> Unit,
  onRunAutomatedTests: () -> Unit,
  onCancelDiagnostics: () -> Unit,
  onSelectSeverityFilter: (DiagnosticSeverity?) -> Unit,
  onSelectCategoryFilter: (DiagnosticCategory?) -> Unit,
  onSelectHistoryRun: (String?) -> Unit,
  onClearHistory: () -> Unit,
  onOpenFileAtLine: (relativePath: String, lineNumber: Int, columnNumber: Int) -> Unit,
  onInvestigateWithAi: (ProjectDiagnosticIssue) -> Unit,
  onCopiedToast: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val clipboard = LocalClipboardManager.current
  var showClearHistoryConfirm by remember { mutableStateOf(false) }

  val displayedRun = snapshot.displayedRun
  val allIssues = displayedRun?.issues.orEmpty()
  val filteredIssues =
    remember(allIssues, snapshot.severityFilter, snapshot.categoryFilter) {
      allIssues.filter { issue ->
        (snapshot.severityFilter == null || issue.severity == snapshot.severityFilter) &&
          (snapshot.categoryFilter == null || issue.category == snapshot.categoryFilter)
      }
    }

  val distinctCategories =
    remember(allIssues) { allIssues.map { it.category }.distinct().sortedBy { it.label } }

  Column(
    modifier = modifier.fillMaxWidth().testTag("workspace_diagnostics_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 1. Health Summary & Primary Actions
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("diagnostics_health_card"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(
            imageVector = Icons.Outlined.BugReport,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(OasisSpacing.xs))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Diagnostics & Testing",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
            Text(
              text = "${project.name} · ${project.framework.displayName}",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Spacer(Modifier.width(OasisSpacing.xs))
        DiagnosticsHealthBadge(healthState = snapshot.healthState)
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      Text(
        text = snapshot.statusMessage,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("diagnostics_status_message"),
      )

      if (hasUnsavedEdits) {
        Spacer(Modifier.height(OasisSpacing.xs))
        Text(
          text = "Live editor buffers included: unsaved code changes are checked alongside saved files.",
          style = MaterialTheme.typography.labelSmall,
          color = colors.statusWarning,
          modifier = Modifier.testTag("diagnostics_unsaved_notice"),
        )
      }

      if (displayedRun != null) {
        Spacer(Modifier.height(OasisSpacing.xs))
        val metaParts = buildList {
          add(displayedRun.triggerLabel)
          add("${displayedRun.durationMs}ms")
          displayedRun.branchName?.let { b ->
            add(
              if (!displayedRun.commitShortHash.isNullOrBlank()) "$b @ ${displayedRun.commitShortHash}"
              else b
            )
          }
          add(formatRelativeTimestamp(displayedRun.timestampEpochMs))
        }
        Text(
          text = metaParts.joinToString(" · "),
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
          modifier = Modifier.testTag("diagnostics_run_meta"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.sm))
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = onRunDiagnostics,
          enabled = !isBusy,
          style = OasisButtonStyle.Primary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("diagnostics_run_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Run Diagnostics", fontWeight = FontWeight.SemiBold)
        }

        OasisButton(
          onClick = onRunAutomatedTests,
          enabled = !isBusy,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("diagnostics_run_tests_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Science,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Run Tests", fontWeight = FontWeight.Medium)
        }

        if (isBusy) {
          OasisButton(
            onClick = onCancelDiagnostics,
            style = OasisButtonStyle.Destructive,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.testTag("diagnostics_cancel_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Cancel,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("Cancel")
          }
        }
      }

      if (isBusy) {
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisLoadingIndicator(
          message =
            if (snapshot.scanStatus == DiagnosticsScanStatus.RUNNING_TESTS)
              "Executing checks and test suites…"
            else "Analyzing files, dependencies, build & runtime state…",
        )
      }
    }

    // 2. Run-to-Run Diff Comparison (Verify fixes after changes)
    snapshot.comparison?.let { comparison ->
      DiagnosticsComparisonCard(
        comparison = comparison,
        onOpenFileAtLine = onOpenFileAtLine,
      )
    }

    // 3. Issue Filters & Findings List
    if (displayedRun != null) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Issues (${allIssues.size})",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Text(
            text = "${displayedRun.errorCount} Errors · ${displayedRun.warningCount} Warnings · ${displayedRun.infoCount} Info",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
        }

        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisPillChip(
            label = "All (${allIssues.size})",
            selected = snapshot.severityFilter == null,
            onClick = { onSelectSeverityFilter(null) },
            modifier = Modifier.testTag("diagnostics_filter_all"),
          )
          OasisPillChip(
            label = "Errors (${displayedRun.errorCount})",
            selected = snapshot.severityFilter == DiagnosticSeverity.ERROR,
            onClick = { onSelectSeverityFilter(DiagnosticSeverity.ERROR) },
            modifier = Modifier.testTag("diagnostics_filter_error"),
          )
          OasisPillChip(
            label = "Warnings (${displayedRun.warningCount})",
            selected = snapshot.severityFilter == DiagnosticSeverity.WARNING,
            onClick = { onSelectSeverityFilter(DiagnosticSeverity.WARNING) },
            modifier = Modifier.testTag("diagnostics_filter_warning"),
          )
          OasisPillChip(
            label = "Info (${displayedRun.infoCount})",
            selected = snapshot.severityFilter == DiagnosticSeverity.INFO,
            onClick = { onSelectSeverityFilter(DiagnosticSeverity.INFO) },
            modifier = Modifier.testTag("diagnostics_filter_info"),
          )
        }

        if (distinctCategories.size > 1) {
          Spacer(Modifier.height(OasisSpacing.xs))
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            OasisPillChip(
              label = "All Categories",
              selected = snapshot.categoryFilter == null,
              onClick = { onSelectCategoryFilter(null) },
              modifier = Modifier.testTag("diagnostics_cat_all"),
            )
            distinctCategories.forEach { cat ->
              OasisPillChip(
                label = cat.label,
                selected = snapshot.categoryFilter == cat,
                onClick = {
                  onSelectCategoryFilter(if (snapshot.categoryFilter == cat) null else cat)
                },
                modifier = Modifier.testTag("diagnostics_cat_${cat.name.lowercase()}"),
              )
            }
          }
        }
      }

      if (filteredIssues.isEmpty()) {
        OasisSurfacePanel(
          modifier = Modifier.fillMaxWidth().testTag("diagnostics_empty_issues_card"),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Outlined.CheckCircle,
              contentDescription = null,
              tint = colors.statusSuccess,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(OasisSpacing.xs))
            Text(
              text =
                if (allIssues.isEmpty()) "No diagnostics issues detected in this scan."
                else "No issues match the selected filter.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
        }
      } else {
        filteredIssues.forEach { issue ->
          DiagnosticIssueCard(
            issue = issue,
            onOpenFileAtLine = onOpenFileAtLine,
            onInvestigateWithAi = { onInvestigateWithAi(issue) },
            onCopyIssue = {
              val copyText =
                buildString {
                  append("[${issue.severity.label}] ${issue.category.label}: ${issue.title}")
                  if (!issue.filePath.isNullOrBlank()) append("\nLocation: ${issue.locationLabel}")
                  append("\nDetails: ${issue.explanation}")
                  if (!issue.codeSnippet.isNullOrBlank()) append("\n\n${issue.codeSnippet}")
                }
              clipboard.setText(AnnotatedString(copyText))
              onCopiedToast()
            },
          )
        }
      }
    }

    // 4. Automated Test Runner & Detected Frameworks
    AutomatedTestReportCard(
      report = displayedRun?.testReport,
      detectedFrameworks = snapshot.detectedFrameworks,
      onOpenFileAtLine = onOpenFileAtLine,
    )

    // 5. Diagnostic History
    if (snapshot.history.isNotEmpty()) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("diagnostics_history_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Outlined.History,
              contentDescription = null,
              tint = colors.textPrimary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(OasisSpacing.xs))
            Text(
              text = "Recent Diagnostic Runs (${snapshot.history.size})",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
          }
          OasisButton(
            onClick = {
              if (confirmDestructiveActions) showClearHistoryConfirm = true
              else onClearHistory()
            },
            style = OasisButtonStyle.Secondary,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.testTag("diagnostics_clear_history_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = "Clear diagnostic history",
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Clear")
          }
        }

        Spacer(Modifier.height(OasisSpacing.xs))
        snapshot.history.take(8).forEachIndexed { idx, run ->
          val isSelected = displayedRun?.id == run.id
          if (idx > 0) {
            HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))
          }
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(if (isSelected) colors.surfaceInteractive else Color.Transparent)
                .clickable { onSelectHistoryRun(if (isSelected) null else run.id) }
                .padding(horizontal = OasisSpacing.xs, vertical = 8.dp)
                .testTag("diagnostics_history_row_${run.id}"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = run.triggerLabel,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
              )
              Text(
                text = "${formatExactDateTime(run.timestampEpochMs)} · ${run.summary}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(Modifier.width(OasisSpacing.xs))
            Text(
              text = "${run.errorCount}E / ${run.warningCount}W",
              style = OasisCodeTypography.codeSmall,
              color = if (run.errorCount > 0) colors.statusError else colors.textSecondary,
            )
          }
        }
      }
    }
  }

  if (showClearHistoryConfirm) {
    OasisConfirmationDialog(
      title = "Clear diagnostic history?",
      message = "Remove all saved diagnostic and test run history records for ${project.name}. Workspace source files are not modified.",
      confirmLabel = "Clear History",
      destructive = true,
      onConfirm = {
        showClearHistoryConfirm = false
        onClearHistory()
      },
      onDismiss = { showClearHistoryConfirm = false },
    )
  }
}

@Composable
private fun DiagnosticsHealthBadge(healthState: DiagnosticHealthState) {
  val colors = OasisTheme.colors
  val (bg, fg) =
    when (healthState) {
      DiagnosticHealthState.HEALTHY -> colors.statusSuccessSurface to colors.statusSuccess
      DiagnosticHealthState.WARNINGS -> colors.statusWarningSurface to colors.statusWarning
      DiagnosticHealthState.ISSUES_DETECTED -> colors.statusErrorSurface to colors.statusError
      DiagnosticHealthState.NOT_SCANNED -> colors.surfaceInteractive to colors.textSecondary
    }
  Box(
    modifier =
      Modifier
        .semantics(mergeDescendants = true) {}
        .testTag("diagnostics_health_badge")
        .clip(RoundedCornerShape(OasisRadii.pill))
        .background(bg)
        .border(1.dp, fg.copy(alpha = 0.45f), RoundedCornerShape(OasisRadii.pill))
        .padding(horizontal = 10.dp, vertical = 4.dp),
  ) {
    Text(
      text = healthState.label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      color = fg,
    )
  }
}

@Composable
private fun DiagnosticsComparisonCard(
  comparison: DiagnosticRunComparison,
  onOpenFileAtLine: (String, Int, Int) -> Unit,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("diagnostics_comparison_card"),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.CompareArrows,
        contentDescription = null,
        tint = colors.textPrimary,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(OasisSpacing.xs))
      Text(
        text = "Changes Since Previous Run (${formatRelativeTimestamp(comparison.previousTimestampEpochMs)})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
    }

    Spacer(Modifier.height(OasisSpacing.xs))
    Text(
      text =
        "Resolved: ${comparison.newlyResolved.size} · New: ${comparison.newlyIntroduced.size} · Remaining: ${comparison.remaining.size}",
      style = MaterialTheme.typography.labelMedium,
      color = colors.textSecondary,
      modifier = Modifier.testTag("diagnostics_comparison_summary"),
    )

    if (comparison.newlyResolved.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      comparison.newlyResolved.take(4).forEach { resolved ->
        Text(
          text = "✓ Resolved: ${resolved.title} (${resolved.locationLabel})",
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusSuccess,
        )
      }
    }

    if (comparison.newlyIntroduced.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      comparison.newlyIntroduced.take(4).forEach { introduced ->
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 48.dp)
              .let { base ->
                if (!introduced.filePath.isNullOrBlank()) {
                  base.clickable {
                    onOpenFileAtLine(
                      introduced.filePath,
                      introduced.lineNumber ?: 1,
                      introduced.columnNumber ?: 1,
                    )
                  }
                } else {
                  base
                }
              }
              .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "+ New: ${introduced.title} (${introduced.locationLabel})",
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusError,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticIssueCard(
  issue: ProjectDiagnosticIssue,
  onOpenFileAtLine: (String, Int, Int) -> Unit,
  onInvestigateWithAi: () -> Unit,
  onCopyIssue: () -> Unit,
) {
  val colors = OasisTheme.colors
  val (icon, tint, surfaceBg) =
    when (issue.severity) {
      DiagnosticSeverity.ERROR ->
        Triple(Icons.Outlined.ErrorOutline, colors.statusError, colors.statusErrorSurface)
      DiagnosticSeverity.WARNING ->
        Triple(Icons.Outlined.WarningAmber, colors.statusWarning, colors.statusWarningSurface)
      DiagnosticSeverity.INFO ->
        Triple(Icons.Outlined.Info, colors.textSecondary, colors.surfaceInteractive)
    }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("diagnostics_issue_card_${issue.id}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = issue.severity.label,
        tint = tint,
        modifier = Modifier.size(18.dp).padding(top = 2.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          TagPill(label = issue.severity.label, textColor = tint, backgroundColor = surfaceBg)
          TagPill(
            label = issue.category.label,
            textColor = colors.textSecondary,
            backgroundColor = colors.surfaceInteractive,
          )
          TagPill(
            label = issue.sourceLabel,
            textColor = colors.textMuted,
            backgroundColor = colors.codeSurface,
          )
          if (issue.isFromUnsavedBuffer) {
            TagPill(
              label = "Unsaved buffer",
              textColor = colors.statusWarning,
              backgroundColor = colors.statusWarningSurface,
            )
          }
        }

        Text(
          text = issue.title,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Text(
          text = issue.locationLabel,
          style = OasisCodeTypography.codeSmall,
          color = colors.textSecondary,
        )
        Text(
          text = issue.explanation,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
        )
        if (issue.suggestedResolution.isNotBlank()) {
          Text(
            text = "Suggested fix: ${issue.suggestedResolution}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        if (!issue.codeSnippet.isNullOrBlank()) {
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.codeSurface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                .padding(OasisSpacing.xs),
          ) {
            Text(
              text = issue.codeSnippet,
              style = OasisCodeTypography.codeSmall,
              color = colors.textPrimary,
            )
          }
        }

        Spacer(Modifier.height(2.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (!issue.filePath.isNullOrBlank()) {
            OasisButton(
              onClick = {
                onOpenFileAtLine(
                  issue.filePath,
                  issue.lineNumber ?: 1,
                  issue.columnNumber ?: 1,
                )
              },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("diagnostics_open_issue_${issue.id}"),
            ) {
              Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text =
                  if (issue.lineNumber != null) "Open :${issue.lineNumber}"
                  else "Open File",
              )
            }
          }

          OasisButton(
            onClick = onInvestigateWithAi,
            style = OasisButtonStyle.Primary,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.testTag("diagnostics_ai_fix_${issue.id}"),
          ) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Ask AI to Fix")
          }

          OasisButton(
            onClick = onCopyIssue,
            style = OasisButtonStyle.Secondary,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.testTag("diagnostics_copy_issue_${issue.id}"),
          ) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy diagnostic", modifier = Modifier.size(16.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun AutomatedTestReportCard(
  report: ProjectTestSuiteReport?,
  detectedFrameworks: List<com.example.domain.model.DetectedTestFramework>,
  onOpenFileAtLine: (String, Int, Int) -> Unit,
) {
  val colors = OasisTheme.colors
  val activeFrameworks = report?.detectedFrameworks ?: detectedFrameworks

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("diagnostics_test_suite_card"),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        imageVector = Icons.Outlined.Science,
        contentDescription = null,
        tint = colors.textPrimary,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(OasisSpacing.xs))
      Text(
        text = "Automated Testing & Assertions",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
    }

    if (activeFrameworks.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      activeFrameworks.forEach { fw ->
        Text(
          text =
            "• ${fw.name} (${fw.kind})" +
              if (fw.canExecuteInSandbox) " — Executable in-app"
              else " — Host CLI required",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))
    if (report == null) {
      Text(
        text = "Press \"Run Tests\" above to execute in-app config, syntax, and loopback smoke checks and inspect detected test suites.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
      )
    } else {
      Text(
        text = report.summary,
        style = MaterialTheme.typography.labelLarge,
        color = if (report.failedCount > 0) colors.statusError else colors.textPrimary,
        modifier = Modifier.testTag("diagnostics_test_summary"),
      )

      report.limitationNotice?.let { notice ->
        Spacer(Modifier.height(OasisSpacing.xs))
        Text(
          text = notice,
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusWarning,
          modifier = Modifier.testTag("diagnostics_test_limitation"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      report.cases.forEachIndexed { idx, testCase ->
        if (idx > 0) {
          HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 6.dp))
        }
        TestCaseRow(testCase = testCase, onOpenFileAtLine = onOpenFileAtLine)
      }
    }
  }
}

@Composable
private fun TestCaseRow(
  testCase: ProjectTestCaseResult,
  onOpenFileAtLine: (String, Int, Int) -> Unit,
) {
  val colors = OasisTheme.colors
  val (fg, bg) =
    when (testCase.outcome) {
      TestOutcome.PASSED -> colors.statusSuccess to colors.statusSuccessSurface
      TestOutcome.FAILED -> colors.statusError to colors.statusErrorSurface
      TestOutcome.SKIPPED -> colors.statusWarning to colors.statusWarningSurface
      TestOutcome.NOT_EXECUTED -> colors.textSecondary to colors.surfaceInteractive
    }

  Column(
    modifier = Modifier.fillMaxWidth().testTag("diagnostics_test_case_${testCase.id}"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "${testCase.suiteName} · ${testCase.testName}",
          style = MaterialTheme.typography.labelLarge,
          color = colors.textPrimary,
        )
        Text(
          text = testCase.message,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
      Spacer(Modifier.width(OasisSpacing.xs))
      TagPill(label = testCase.outcome.label, textColor = fg, backgroundColor = bg)
    }

    if (!testCase.requiredToolHint.isNullOrBlank()) {
      Text(
        text = "Tool requirement: ${testCase.requiredToolHint}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }

    if (!testCase.failureTrace.isNullOrBlank()) {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.sm))
            .background(colors.codeSurface)
            .padding(OasisSpacing.xs),
      ) {
        Text(
          text = testCase.failureTrace,
          style = OasisCodeTypography.codeSmall,
          color = colors.statusError,
        )
      }
    }

    if (!testCase.filePath.isNullOrBlank()) {
      OasisButton(
        onClick = { onOpenFileAtLine(testCase.filePath, testCase.lineNumber ?: 1, 1) },
        style = OasisButtonStyle.Secondary,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text("Open ${testCase.filePath}${testCase.lineNumber?.let { ":$it" }.orEmpty()}")
      }
    }
  }
}

@Composable
private fun TagPill(
  label: String,
  textColor: Color,
  backgroundColor: Color,
) {
  Box(
    modifier =
      Modifier
        .clip(RoundedCornerShape(OasisRadii.pill))
        .background(backgroundColor)
        .padding(horizontal = 8.dp, vertical = 3.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = textColor,
      fontWeight = FontWeight.Medium,
    )
  }
}
