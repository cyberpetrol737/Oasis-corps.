package com.example.ui.components.skills

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.skills.AgentSkillStandardParser
import com.example.data.skills.InspectedSkillCandidatePackage
import com.example.domain.model.DiffLineType
import com.example.domain.model.InstalledSkill
import com.example.domain.model.SkillCompatibilityMode
import com.example.domain.model.SkillCompatibilityReport
import com.example.domain.model.SkillDependencyResolutionStatus
import com.example.domain.model.SkillDiffSummary
import com.example.domain.model.SkillSecuritySeverity
import com.example.domain.model.SkillTrustLevel
import com.example.domain.model.SkillVersionRecord
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.state.SkillModelPreviewChoice
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun SkillBadgePill(
  text: String,
  toneColor: Color,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.xs)
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    fontWeight = FontWeight.Medium,
    color = toneColor,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier =
      modifier
        .clip(shape)
        .background(colors.surfaceElevated, shape)
        .border(1.dp, toneColor.copy(alpha = 0.35f), shape)
        .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

@Composable
fun SkillTrustBadge(trustLevel: SkillTrustLevel, modifier: Modifier = Modifier) {
  val colors = OasisTheme.colors
  val tone =
    when (trustLevel) {
      SkillTrustLevel.VERIFIED,
      SkillTrustLevel.KNOWN_PUBLISHER -> colors.statusSuccess
      SkillTrustLevel.USER_CREATED -> colors.textPrimary
      SkillTrustLevel.COMMUNITY -> colors.textSecondary
      SkillTrustLevel.UNKNOWN_UNVERIFIED -> colors.statusWarning
    }
  SkillBadgePill(text = trustLevel.label, toneColor = tone, modifier = modifier)
}

@Composable
fun SkillCandidatePickerDialog(
  candidates: List<InspectedSkillCandidatePackage>,
  onSelectCandidate: (InspectedSkillCandidatePackage) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Discovered Skills (${candidates.size})",
    modifier = Modifier.testTag("skills_candidate_picker_dialog"),
  ) {
    Text(
      text = "Select a skill package to run pre-install security & compatibility inspection.",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    Column(
      modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      candidates.forEach { pkg ->
        val c = pkg.candidate
        val p = c.parsedPackage
        val shape = RoundedCornerShape(OasisRadii.md)
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 48.dp)
              .clip(shape)
              .background(colors.surfaceSecondary, shape)
              .border(1.dp, colors.borderSubtle, shape)
              .clickable { onSelectCandidate(pkg) }
              .padding(OasisSpacing.sm)
              .testTag("skills_candidate_item_${p.frontmatter.name}"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = p.frontmatter.name,
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
              modifier = Modifier.weight(1f),
            )
            SkillTrustBadge(c.securityInspection.trustLevel)
          }
          if (c.relativeSubpath.isNotBlank()) {
            Text(
              text = "Path: ${c.relativeSubpath}",
              style = OasisCodeTypography.codeSmall,
              color = colors.textMuted,
            )
          }
          Text(
            text = p.frontmatter.description.ifBlank { "No description provided." },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          if (!p.isValid) {
            Text(
              text = "Validation error: ${p.validationErrors.first()}",
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusError,
            )
          }
        }
      }
    }
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(
      onClick = onDismiss,
      style = OasisButtonStyle.Secondary,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Close")
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreInstallSecurityInspectorDialog(
  candidatePkg: InspectedSkillCandidatePackage,
  compatReport: SkillCompatibilityReport?,
  existingSameSlug: InstalledSkill?,
  onConfirmInstall: (enableImmediately: Boolean, isGlobalDefault: Boolean, allowOverwrite: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val c = candidatePkg.candidate
  val p = c.parsedPackage
  val sec = c.securityInspection
  var enableImmediately by remember(candidatePkg) { mutableStateOf(!sec.hasBlockingRisk) }
  var isGlobalDefault by remember(candidatePkg) { mutableStateOf(false) }
  var allowOverwrite by remember(candidatePkg) { mutableStateOf(false) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Pre-Install Security & Spec Inspection",
    modifier = Modifier.testTag("skills_inspector_dialog"),
  ) {
    Column(
      modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = p.frontmatter.name,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
          )
          Text(
            text = "Source: ${c.sourceInfo.sourceType.label} · ${p.resources.size} file(s)",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
        }
        SkillTrustBadge(sec.trustLevel)
      }

      Text(
        text = p.frontmatter.description.ifBlank { "No description." },
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )

      if (!p.isValid) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.statusErrorSurface)
              .border(1.dp, colors.statusError, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs),
        ) {
          Text("Standard Validation Errors:", style = MaterialTheme.typography.labelMedium, color = colors.statusError)
          p.validationErrors.forEach { err ->
            Text("• $err", style = MaterialTheme.typography.bodySmall, color = colors.statusError)
          }
        }
      }

      // Security summary
      val secBg = if (sec.hasBlockingRisk) colors.statusErrorSurface else if (sec.containsScripts) colors.statusWarningSurface else colors.surfaceSecondary
      val secBorder = if (sec.hasBlockingRisk) colors.statusError else if (sec.containsScripts) colors.statusWarning else colors.borderSubtle
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.sm))
            .background(secBg)
            .border(1.dp, secBorder, RoundedCornerShape(OasisRadii.sm))
            .padding(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector = if (sec.hasBlockingRisk) Icons.Outlined.WarningAmber else Icons.Outlined.Security,
            contentDescription = null,
            tint = if (sec.hasBlockingRisk) colors.statusError else colors.textPrimary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = sec.summary,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
        }
        sec.findings.forEach { finding ->
          val tone =
            when (finding.severity) {
              SkillSecuritySeverity.CRITICAL, SkillSecuritySeverity.HIGH -> colors.statusError
              SkillSecuritySeverity.WARNING -> colors.statusWarning
              SkillSecuritySeverity.INFO -> colors.textSecondary
            }
          Text(
            text = "[${finding.severity.label}] ${finding.filePath}: ${finding.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = tone,
          )
        }
        if (sec.referencedUrls.isNotEmpty()) {
          Text(
            text = "Referenced URLs (${sec.referencedUrls.size}): ${sec.referencedUrls.take(3).joinToString(", ")}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textMuted,
          )
        }
        if (sec.containsScripts) {
          Text(
            text = "Scripts are NEVER executed on install or activation. Execution requires explicit approval.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.statusWarning,
          )
        }
      }

      if (c.dependencies.isNotEmpty()) {
        Text("Declared Dependencies (${c.dependencies.size})", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          c.dependencies.forEach { dep ->
            val check = compatReport?.dependencyChecks?.firstOrNull { it.requirement.id == dep.id }
            val tone =
              when (check?.status) {
                SkillDependencyResolutionStatus.SATISFIED -> colors.statusSuccess
                SkillDependencyResolutionStatus.MISSING,
                SkillDependencyResolutionStatus.BLOCKED_BY_POLICY -> colors.statusError
                else -> colors.statusWarning
              }
            SkillBadgePill(text = "${dep.kind.label}: ${dep.name}", toneColor = tone)
          }
        }
      }

      if (existingSameSlug != null) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.statusWarningSurface)
              .border(1.dp, colors.statusWarning, RoundedCornerShape(OasisRadii.sm))
              .padding(OasisSpacing.xs),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(checked = allowOverwrite, onCheckedChange = { allowOverwrite = it })
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Skill '${existingSameSlug.slug}' is already installed (${existingSameSlug.versionLabel}).",
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusWarning,
            )
            Text(
              text = "Check to reinstall/update safely (saves previous version for rollback).",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
        }
      }

      OasisSwitchRow(
        title = "Enable Skill Immediately",
        checked = enableImmediately,
        onCheckedChange = { enableImmediately = it },
      )
      OasisSwitchRow(
        title = "Set as Global Default",
        description = "Available across all projects & teams unless overridden.",
        checked = isGlobalDefault,
        onCheckedChange = { isGlobalDefault = it },
      )
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      val canInstall = p.isValid && (existingSameSlug == null || allowOverwrite)
      OasisButton(
        onClick = { onConfirmInstall(enableImmediately, isGlobalDefault, allowOverwrite) },
        enabled = canInstall,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("skills_confirm_install_button"),
      ) {
        Text(if (existingSameSlug != null) "Update / Reinstall" else "Install Skill")
      }
    }
  }
}

@Composable
fun SkillUpdateDiffDialog(
  diff: SkillDiffSummary,
  onApply: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Skill Update Preview (${diff.previousVersion} → ${diff.nextVersion})",
    modifier = Modifier.testTag("skills_update_diff_dialog"),
  ) {
    Column(
      modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (diff.securityDeltaNote.isNotBlank()) {
        Text(
          text = diff.securityDeltaNote,
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusWarning,
          fontWeight = FontWeight.Medium,
        )
      }
      Text(
        text = "Files: +${diff.addedFiles.size} added · ~${diff.modifiedFiles.size} modified · -${diff.removedFiles.size} removed",
        style = MaterialTheme.typography.labelMedium,
        color = colors.textPrimary,
      )
      if (diff.addedFiles.isNotEmpty()) {
        Text("Added: ${diff.addedFiles.joinToString()}", style = OasisCodeTypography.codeSmall, color = colors.statusSuccess)
      }
      if (diff.modifiedFiles.isNotEmpty()) {
        Text("Modified: ${diff.modifiedFiles.joinToString()}", style = OasisCodeTypography.codeSmall, color = colors.textSecondary)
      }
      if (diff.removedFiles.isNotEmpty()) {
        Text("Removed: ${diff.removedFiles.joinToString()}", style = OasisCodeTypography.codeSmall, color = colors.statusError)
      }
      HorizontalDivider(color = colors.divider)
      diff.diffLines.take(60).forEach { line ->
        val prefix =
          when (line.type) {
            DiffLineType.ADDED -> "+"
            DiffLineType.REMOVED -> "-"
            DiffLineType.CONTEXT -> " "
          }
        val color =
          when (line.type) {
            DiffLineType.ADDED -> colors.statusSuccess
            DiffLineType.REMOVED -> colors.statusError
            DiffLineType.CONTEXT -> colors.textMuted
          }
        Text("$prefix ${line.content}", style = OasisCodeTypography.codeSmall, color = color)
      }
    }
    Spacer(Modifier.height(OasisSpacing.sm))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Keep Current") }
      OasisButton(
        onClick = onApply,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("skills_apply_update_button"),
      ) { Text("Accept & Update") }
    }
  }
}

@Composable
fun SkillVersionHistoryDialog(
  skill: InstalledSkill,
  versions: List<SkillVersionRecord>,
  onRollback: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Version History · ${skill.slug}",
    modifier = Modifier.testTag("skills_version_history_dialog"),
  ) {
    Column(
      modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      if (versions.isEmpty()) {
        Text("No saved snapshots yet.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
      } else {
        versions.forEach { ver ->
          val isActive = ver.versionId == skill.activeVersionId
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.surfaceSecondary)
                .border(1.dp, if (isActive) colors.borderStrong else colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                .padding(OasisSpacing.xs),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.textPrimary)
                Text(ver.versionLabel, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                if (isActive) SkillBadgePill("Active", colors.statusSuccess)
              }
              Text(ver.releaseNotes, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
              ver.commitHash?.let {
                Text("Commit: ${it.take(8)}", style = OasisCodeTypography.codeSmall, color = colors.textMuted)
              }
            }
            if (!isActive) {
              OasisButton(
                onClick = { onRollback(ver.versionId) },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.testTag("skills_rollback_${ver.versionId}"),
              ) { Text("Rollback") }
            }
          }
        }
      }
    }
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(onClick = onDismiss, style = OasisButtonStyle.Primary, modifier = Modifier.fillMaxWidth()) {
      Text("Close")
    }
  }
}

@Composable
fun SkillCompatibilityDialog(
  skill: InstalledSkill,
  models: List<SkillModelPreviewChoice>,
  report: SkillCompatibilityReport?,
  onSelectModel: (SkillModelPreviewChoice) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  var selectedModel by remember(skill.id, models) { mutableStateOf(models.firstOrNull()) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Cross-Model Compatibility · ${skill.slug}",
    modifier = Modifier.testTag("skills_compatibility_dialog"),
  ) {
    if (models.isEmpty()) {
      Text(
        text = "Configure at least one external AI provider & model in Providers to inspect runtime compatibility.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    } else if (selectedModel != null) {
      OasisDropdownSelector(
        label = "Preview Target Model",
        selectedOption = selectedModel!!,
        options = models,
        optionLabel = { it.label },
        onSelectOption = {
          selectedModel = it
          onSelectModel(it)
        },
        modifier = Modifier.testTag("skills_compat_model_selector"),
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      report?.let { r ->
        val modeTone =
          when (r.mode) {
            SkillCompatibilityMode.NATIVE -> colors.statusSuccess
            SkillCompatibilityMode.OASIS_MANAGED -> colors.textPrimary
            SkillCompatibilityMode.UNSUPPORTED -> colors.statusError
          }
        SkillBadgePill(text = r.mode.label, toneColor = modeTone)
        Spacer(Modifier.height(6.dp))
        Text(
          text =
            "Native Support: ${if (r.nativeSupported) "Yes" else "No (Oasis adapts transparently)"} · " +
              "Tool Calling: ${if (r.toolCallingAvailable) "Active" else "Chat Context Mode"} · " +
              "Scripts: ${if (r.scriptExecutionSupported) "Bundled (Approval-Gated)" else "None"}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(6.dp))
        Column(
          modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          r.notes.forEach { n ->
            Text("• $n", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          }
          r.dependencyChecks.forEach { check ->
            val tone =
              when (check.status) {
                SkillDependencyResolutionStatus.SATISFIED -> colors.statusSuccess
                SkillDependencyResolutionStatus.MISSING,
                SkillDependencyResolutionStatus.BLOCKED_BY_POLICY -> colors.statusError
                else -> colors.statusWarning
              }
            Text(
              text = "[${check.status.label}] ${check.requirement.name} — ${check.explanation}",
              style = MaterialTheme.typography.bodySmall,
              color = tone,
            )
          }
        }
      }
    }
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisButton(onClick = onDismiss, style = OasisButtonStyle.Primary, modifier = Modifier.fillMaxWidth()) {
      Text("Done")
    }
  }
}

@Composable
fun SkillForkDialog(
  skill: InstalledSkill,
  onConfirmFork: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var slugInput by remember(skill.id) { mutableStateOf("${skill.slug}-custom") }
  val previewValid = AgentSkillStandardParser.sanitizeSlug(slugInput)
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Fork Skill '${skill.slug}'",
    modifier = Modifier.testTag("skills_fork_dialog"),
  ) {
    Text(
      text = "Creates an independent editable copy preserving all supporting files.",
      style = MaterialTheme.typography.bodySmall,
      color = OasisTheme.colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = slugInput,
      onValueChange = { slugInput = it },
      label = "New Skill Slug",
      placeholder = "e.g., ${skill.slug}-team",
      inputTestTag = "skills_fork_slug_input",
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = "Normalized slug: $previewValid",
      style = OasisCodeTypography.codeSmall,
      color = OasisTheme.colors.textMuted,
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Cancel") }
      OasisButton(
        onClick = { onConfirmFork(slugInput) },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("skills_confirm_fork_button"),
      ) { Text("Create Fork") }
    }
  }
}
