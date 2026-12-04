package com.example.ui.components.skills

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Layers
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.InstalledSkill
import com.example.domain.model.Project
import com.example.domain.model.SkillActivationStatus
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.SkillCompatibilityMode
import com.example.domain.model.SkillExecutionHistoryEntry
import com.example.domain.model.TeamDefinition
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillScopesAndTeamsPanel(
  skills: List<InstalledSkill>,
  assignments: List<SkillAssignment>,
  projects: List<Project>,
  teams: List<TeamDefinition>,
  onToggleGlobal: (skillId: String, assign: Boolean) -> Unit,
  onToggleScopedAssignment: (skillId: String, scope: SkillAssignmentScope, targetId: String, assign: Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var selectedSkill by remember(skills) { mutableStateOf(skills.firstOrNull()) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("skills_scopes_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Skill Scope & Team Assignment",
        subtitle = "Precedence order: Member Specific > Team Shared > Project > Global Default. Oasis system & security rules always govern.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      if (skills.isEmpty()) {
        OasisEmptyState(
          icon = Icons.Outlined.Layers,
          title = "No skills installed yet",
          description = "Install a skill or author one in Skill Studio to bind it globally, to projects, teams, or individual AI members.",
        )
      } else {
        val current = selectedSkill?.let { s -> skills.firstOrNull { it.id == s.id } } ?: skills.first()
        OasisDropdownSelector(
          label = "Select Installed Skill",
          selectedOption = current,
          options = skills,
          optionLabel = { "${it.slug} (${it.versionLabel})" },
          onSelectOption = { selectedSkill = it },
          modifier = Modifier.testTag("skills_scope_selector"),
        )
        Spacer(Modifier.height(OasisSpacing.sm))

        val skillAssigns = remember(assignments, current.id) {
          assignments.filter { it.skillId == current.id && it.enabled }
        }
        val isGlobal = current.isGlobalDefault || skillAssigns.any { it.scope == SkillAssignmentScope.GLOBAL }

        OasisPillChip(
          label = if (isGlobal) "Global Default: Enabled" else "Set as Global Default",
          selected = isGlobal,
          onClick = { onToggleGlobal(current.id, !isGlobal) },
          modifier = Modifier.testTag("skills_scope_global_toggle"),
        )

        if (projects.isNotEmpty()) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Text("Assign to Projects", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
          Spacer(Modifier.height(6.dp))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            projects.filter { !it.archived }.forEach { proj ->
              val active = skillAssigns.any { it.scope == SkillAssignmentScope.PROJECT && it.targetId == proj.id }
              OasisPillChip(
                label = proj.name,
                selected = active,
                onClick = { onToggleScopedAssignment(current.id, SkillAssignmentScope.PROJECT, proj.id, !active) },
                modifier = Modifier.testTag("skills_scope_project_${proj.id}"),
              )
            }
          }
        }

        if (teams.isNotEmpty()) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Text("Assign to Teams & Individual Members", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
          Spacer(Modifier.height(6.dp))
          teams.forEach { team ->
            val teamActive = skillAssigns.any { it.scope == SkillAssignmentScope.TEAM && it.targetId == team.id }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(team.name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                OasisPillChip(
                  label = if (teamActive) "Team Shared" else "Share with Team",
                  selected = teamActive,
                  onClick = { onToggleScopedAssignment(current.id, SkillAssignmentScope.TEAM, team.id, !teamActive) },
                  modifier = Modifier.testTag("skills_scope_team_${team.id}"),
                )
              }
              FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                team.members.sortedBy { it.orderIndex }.forEach { member ->
                  val memActive = skillAssigns.any { it.scope == SkillAssignmentScope.TEAM_MEMBER && it.targetId == member.memberId }
                  OasisPillChip(
                    label = "${member.customName} (${member.primaryRole.shortLabel})",
                    selected = memActive,
                    onClick = {
                      onToggleScopedAssignment(current.id, SkillAssignmentScope.TEAM_MEMBER, member.memberId, !memActive)
                    },
                    modifier = Modifier.testTag("skills_scope_member_${member.memberId}"),
                  )
                }
              }
            }
            Spacer(Modifier.height(6.dp))
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillHistoryAndCompatPanel(
  skills: List<InstalledSkill>,
  history: List<SkillExecutionHistoryEntry>,
  onOpenCompatModal: (String) -> Unit,
  onClearHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val timeFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("skills_history_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    if (skills.isNotEmpty()) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        OasisSectionHeading(
          title = "Cross-Model Compatibility Matrix",
          subtitle = "Inspect whether each skill runs with Native tool calling or Oasis-Managed context adaptation.",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          skills.forEach { skill ->
            OasisButton(
              onClick = { onOpenCompatModal(skill.id) },
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("skills_open_compat_${skill.slug}"),
            ) {
              Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text(skill.slug)
            }
          }
        }
      }
    }

    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Skill Execution History (${history.size})",
        subtitle = "Stage 4 telemetry: tracks activations, resources loaded, MCP tools, budget skips, and compatibility modes.",
        action =
          if (history.isNotEmpty()) {
            {
              OasisButton(
                onClick = onClearHistory,
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.testTag("skills_clear_history_button"),
              ) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear")
              }
            }
          } else null,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      if (history.isEmpty()) {
        OasisEmptyState(
          icon = Icons.Outlined.Hub,
          title = "No skill activations recorded yet",
          description = "Run a workspace AI prompt or a Create Teams session with enabled skills to record progressive disclosure telemetry.",
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          history.take(30).forEach { entry ->
            val statusColor =
              when (entry.status) {
                SkillActivationStatus.ACTIVATED -> colors.statusSuccess
                SkillActivationStatus.PARTIALLY_COMPATIBLE,
                SkillActivationStatus.SKIPPED_BUDGET,
                SkillActivationStatus.SKIPPED_CONFLICT -> colors.statusWarning
                SkillActivationStatus.BLOCKED_SECURITY,
                SkillActivationStatus.FAILED -> colors.statusError
                SkillActivationStatus.DISCOVERED_METADATA_ONLY -> colors.textSecondary
              }
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.surfaceSecondary)
                  .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                  .padding(OasisSpacing.xs),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${entry.skillSlug} · ${entry.agentLabel}",
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.weight(1f),
                )
                SkillBadgePill(text = entry.status.label, toneColor = statusColor)
              }
              Text(
                text = "${entry.providerName} / ${entry.modelId} · ${entry.compatibilityMode.shortLabel} · ~${entry.tokensInjected} tok · ${timeFormatter.format(Date(entry.timestampEpochMs))}",
                style = OasisCodeTypography.codeSmall,
                color = colors.textMuted,
              )
              Text(
                text = entry.selectionReason,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              if (entry.loadedResources.isNotEmpty()) {
                Text(
                  text = "Loaded resources: ${entry.loadedResources.joinToString(", ")}",
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textPrimary,
                )
              }
              if (entry.missingDependencies.isNotEmpty()) {
                Text(
                  text = "Missing deps: ${entry.missingDependencies.joinToString("; ")}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusWarning,
                )
              }
              if (entry.mcpToolsUsed.isNotEmpty()) {
                Text(
                  text = "MCP tools: ${entry.mcpToolsUsed.joinToString(", ")}",
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textSecondary,
                )
              }
              entry.skippedOrFailureReason?.takeIf { it.isNotBlank() }?.let { reason ->
                Text(
                  text = "Notice: $reason",
                  style = MaterialTheme.typography.labelSmall,
                  color = statusColor,
                )
              }
            }
          }
        }
      }
    }
  }
}
