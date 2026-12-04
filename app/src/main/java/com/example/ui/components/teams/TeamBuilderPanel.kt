package com.example.ui.components.teams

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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Tune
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
import com.example.domain.model.InstalledSkill
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamExecutionMode
import com.example.domain.model.TeamExecutionPolicy
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamRole
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.state.TeamMcpChoice
import com.example.ui.state.TeamModelChoice
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamBuilderPanel(
  teams: List<TeamDefinition>,
  selectedTeam: TeamDefinition?,
  availableModels: List<TeamModelChoice>,
  availableMcpIntegrations: List<TeamMcpChoice>,
  confirmDestructiveActions: Boolean,
  onSelectTeam: (String) -> Unit,
  onCreateDefaultTeam: (String) -> Unit,
  onDuplicateTeam: () -> Unit,
  onDeleteTeam: (String) -> Unit,
  onUpdateTeamMeta: (name: String, description: String) -> Unit,
  onUpdateExecutionPolicy: (TeamExecutionPolicy) -> Unit,
  onAddMember: (
    customName: String,
    modelChoice: TeamModelChoice?,
    roles: Set<TeamRole>,
    customInstructions: String,
    canEditFiles: Boolean,
    canUseMcp: Boolean,
    canUseMother: Boolean,
    allowedMcpIds: Set<String>,
    maxRequests: Int?,
    maxSpendUsd: Double?,
  ) -> Unit,
  onUpdateMember: (TeamMemberConfig) -> Unit,
  onRemoveMember: (String) -> Unit,
  onMoveMember: (String, Int) -> Unit,
  onOpenProviders: () -> Unit,
  modifier: Modifier = Modifier,
  installedSkills: List<InstalledSkill> = emptyList(),
  skillAssignments: List<SkillAssignment> = emptyList(),
  onToggleTeamSkill: (skillId: String, teamId: String) -> Unit = { _, _ -> },
  onToggleMemberSkill: (skillId: String, memberId: String) -> Unit = { _, _ -> },
  onOpenSkills: () -> Unit = {},
  masterLoopEnabledGlobal: Boolean = true,
  onUpdateExecutionMode: (TeamExecutionMode) -> Unit = {},
) {
  val colors = OasisTheme.colors
  var showAddMemberModal by remember { mutableStateOf(false) }
  var editingMember by remember { mutableStateOf<TeamMemberConfig?>(null) }
  var showNewTeamModal by remember { mutableStateOf(false) }
  var showPolicyEditor by remember { mutableStateOf(false) }
  var pendingDeleteTeam by remember { mutableStateOf<TeamDefinition?>(null) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("team_builder_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // Saved Teams Selector & Lifecycle Actions
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Team Templates",
        subtitle = "Save, duplicate, and reuse multi-model teams across Oasis projects.",
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      if (teams.isNotEmpty() && selectedTeam != null) {
        OasisDropdownSelector(
          label = "Active Team",
          selectedOption = selectedTeam,
          options = teams,
          optionLabel = { t ->
            val defaultTag = if (t.isDefaultTemplate) " · Default" else ""
            "${t.name} (${t.members.size} members)$defaultTag"
          },
          onSelectOption = { onSelectTeam(it.id) },
          modifier = Modifier.testTag("teams_template_selector"),
        )
        Spacer(Modifier.height(OasisSpacing.xs))
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = { showNewTeamModal = true },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("teams_new_team_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("New Default Team")
        }
        if (selectedTeam != null) {
          OasisButton(
            onClick = onDuplicateTeam,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_duplicate_team_button"),
          ) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Duplicate")
          }
          OasisButton(
            onClick = { showPolicyEditor = true },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_edit_policy_button"),
          ) {
            Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Policy & Caps")
          }
          if (teams.size > 1) {
            OasisButton(
              onClick = {
                if (confirmDestructiveActions) {
                  pendingDeleteTeam = selectedTeam
                } else {
                  onDeleteTeam(selectedTeam.id)
                }
              },
              style = OasisButtonStyle.Destructive,
              modifier = Modifier.testTag("teams_delete_team_button"),
            ) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Delete")
            }
          }
        }
      }
    }

    if (availableModels.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.Hub,
        title = "No external AI models enabled",
        description = "Configure at least one external AI provider and model in Providers before running a team.",
        actionLabel = "Open Providers",
        onActionClick = onOpenProviders,
        actionTestTag = "teams_open_providers_button",
      )
    }

    if (selectedTeam != null) {
      // Editable Team Identity
      var nameDraft by remember(selectedTeam.id, selectedTeam.name) { mutableStateOf(selectedTeam.name) }
      var descDraft by remember(selectedTeam.id, selectedTeam.description) { mutableStateOf(selectedTeam.description) }

      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = "Team Identity & Guardrails",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = nameDraft,
          onValueChange = { nameDraft = it },
          label = "Team Name",
          placeholder = "e.g., Core Dev Team",
          inputTestTag = "teams_name_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = descDraft,
          onValueChange = { descDraft = it },
          label = "Team Focus / Notes",
          placeholder = "Shared responsibilities and workflow focus",
          singleLine = false,
          minLines = 2,
          maxLines = 3,
          inputTestTag = "teams_description_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Concurrency: ${selectedTeam.executionPolicy.concurrencyLimit} · Max Reqs: ${selectedTeam.executionPolicy.maxTotalRequests} · Cycles: ${selectedTeam.executionPolicy.maxOrchestrationCycles}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
          )
          OasisButton(
            onClick = { onUpdateTeamMeta(nameDraft, descDraft) },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("teams_save_meta_button"),
          ) {
            Text("Save Info")
          }
        }
        Spacer(Modifier.height(OasisSpacing.sm))
        Text(
          text =
            "Execution Mode (Global Master Looping is ${if (masterLoopEnabledGlobal) "ON" else "OFF"})",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.testTag("team_execution_mode_selector"),
        ) {
          TeamExecutionMode.entries.forEach { mode ->
            OasisPillChip(
              label = mode.label,
              selected = selectedTeam.executionMode == mode,
              onClick = { onUpdateExecutionMode(mode) },
              modifier = Modifier.testTag("team_mode_chip_${mode.name.lowercase()}"),
            )
          }
        }
        Spacer(Modifier.height(4.dp))
        Text(
          text = selectedTeam.executionMode.summary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
        )
      }

      // Member Roster
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        OasisSectionHeading(
          title = "Team Members (${selectedTeam.members.size})",
          subtitle = "Add any number of members, reuse identical models, and assign one or more roles per member.",
          action = {
            OasisButton(
              onClick = { showAddMemberModal = true },
              style = OasisButtonStyle.Primary,
              modifier = Modifier.testTag("teams_add_member_button"),
            ) {
              Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Add Member", fontWeight = FontWeight.SemiBold)
            }
          },
        )
        Spacer(Modifier.height(OasisSpacing.sm))

        val sortedMembers = remember(selectedTeam.members) {
          selectedTeam.members.sortedBy { it.orderIndex }
        }
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          sortedMembers.forEachIndexed { idx, member ->
            val memberSkillSlugs = remember(installedSkills, skillAssignments, member.memberId) {
              val ids =
                skillAssignments
                  .filter { it.enabled && it.scope == SkillAssignmentScope.TEAM_MEMBER && it.targetId == member.memberId }
                  .map { it.skillId }
                  .toSet()
              installedSkills.filter { it.enabled && it.id in ids }.map { it.slug }
            }
            TeamMemberRosterCard(
              member = member,
              index = idx,
              totalCount = sortedMembers.size,
              assignedSkillSlugs = memberSkillSlugs,
              onEdit = { editingMember = member },
              onRemove = { onRemoveMember(member.memberId) },
              onMoveUp = { onMoveMember(member.memberId, -1) },
              onMoveDown = { onMoveMember(member.memberId, 1) },
            )
          }
        }
      }

      // Team-Shared Skills Panel
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("teams_skills_panel")) {
        OasisSectionHeading(
          title = "Team Shared Skills",
          subtitle = "Equip the entire team with standard Agent Skills (member-specific skills override team defaults).",
          action = {
            OasisButton(
              onClick = onOpenSkills,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("teams_open_skills_button"),
            ) {
              Icon(Icons.Outlined.AutoStories, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text("Skills Library")
            }
          },
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        val enabledSkills = remember(installedSkills) { installedSkills.filter { it.enabled } }
        if (enabledSkills.isEmpty()) {
          Text(
            text = "No enabled skills installed. Open Universal Skills to install or create skills.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        } else {
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            enabledSkills.forEach { skill ->
              val isTeamAssigned =
                skillAssignments.any {
                  it.enabled && it.skillId == skill.id && it.scope == SkillAssignmentScope.TEAM && it.targetId == selectedTeam.id
                }
              OasisPillChip(
                label = "${skill.slug}${if (skill.isGlobalDefault) " · Global" else ""}",
                selected = isTeamAssigned,
                onClick = { onToggleTeamSkill(skill.id, selectedTeam.id) },
                modifier = Modifier.testTag("team_skill_chip_${skill.slug}"),
              )
            }
          }
        }
      }
    }
  }

  if (showNewTeamModal) {
    var draftName by remember { mutableStateOf("") }
    OasisModalDialog(
      onDismissRequest = { showNewTeamModal = false },
      title = "Create Default Team",
    ) {
      Text(
        text = "Creates a new team with the exact 2 default members: Implementer and Debugger.",
        style = MaterialTheme.typography.bodySmall,
        color = OasisTheme.colors.textSecondary,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = draftName,
        onValueChange = { draftName = it },
        label = "Team Name",
        placeholder = "e.g., Feature Build Squad",
        inputTestTag = "teams_new_name_input",
      )
      Spacer(Modifier.height(OasisSpacing.md))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = { showNewTeamModal = false },
          style = OasisButtonStyle.Secondary,
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            onCreateDefaultTeam(draftName)
            showNewTeamModal = false
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("teams_confirm_create_button"),
        ) {
          Text("Create")
        }
      }
    }
  }

  if (showAddMemberModal) {
    TeamMemberEditorModal(
      initialMember = null,
      availableModels = availableModels,
      availableMcpIntegrations = availableMcpIntegrations,
      onDismiss = { showAddMemberModal = false },
      onSaveNew = { name, modelChoice, roles, instructions, canEdit, canMcp, canMother, mcpIds, maxReqs, maxSpend ->
        onAddMember(name, modelChoice, roles, instructions, canEdit, canMcp, canMother, mcpIds, maxReqs, maxSpend)
        showAddMemberModal = false
      },
      onSaveExisting = { _ -> },
    )
  }

  editingMember?.let { target ->
    TeamMemberEditorModal(
      initialMember = target,
      availableModels = availableModels,
      availableMcpIntegrations = availableMcpIntegrations,
      installedSkills = installedSkills,
      skillAssignments = skillAssignments,
      onToggleMemberSkill = { skillId -> onToggleMemberSkill(skillId, target.memberId) },
      onDismiss = { editingMember = null },
      onSaveNew = { _, _, _, _, _, _, _, _, _, _ -> },
      onSaveExisting = { updated ->
        onUpdateMember(updated)
        editingMember = null
      },
    )
  }

  if (showPolicyEditor && selectedTeam != null) {
    TeamExecutionPolicyDialog(
      policy = selectedTeam.executionPolicy,
      onDismiss = { showPolicyEditor = false },
      onSave = { updated ->
        onUpdateExecutionPolicy(updated)
        showPolicyEditor = false
      },
    )
  }

  pendingDeleteTeam?.let { target ->
    OasisConfirmationDialog(
      title = "Delete team \"${target.name}\"?",
      message = "Existing session history remains intact, but this saved team template will be removed.",
      confirmLabel = "Delete Team",
      destructive = true,
      onConfirm = {
        onDeleteTeam(target.id)
        pendingDeleteTeam = null
      },
      onDismiss = { pendingDeleteTeam = null },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamMemberRosterCard(
  member: TeamMemberConfig,
  index: Int,
  totalCount: Int,
  assignedSkillSlugs: List<String> = emptyList(),
  onEdit: () -> Unit,
  onRemove: () -> Unit,
  onMoveUp: () -> Unit,
  onMoveDown: () -> Unit,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.md)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.surfaceSecondary, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.sm)
        .testTag("team_member_card_${member.memberId}"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.Groups,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "#${index + 1} · ${member.customName}",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${member.providerName} · ${member.modelDisplayName} (${member.configLabel})",
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        OasisIconButton(
          onClick = onMoveUp,
          icon = Icons.Outlined.ArrowUpward,
          contentDescription = "Move ${member.customName} up",
          enabled = index > 0,
          size = 40.dp,
          modifier = Modifier.testTag("member_move_up_${member.memberId}"),
        )
        OasisIconButton(
          onClick = onMoveDown,
          icon = Icons.Outlined.ArrowDownward,
          contentDescription = "Move ${member.customName} down",
          enabled = index < totalCount - 1,
          size = 40.dp,
          modifier = Modifier.testTag("member_move_down_${member.memberId}"),
        )
        OasisIconButton(
          onClick = onEdit,
          icon = Icons.Outlined.Edit,
          contentDescription = "Edit ${member.customName}",
          size = 40.dp,
          modifier = Modifier.testTag("member_edit_${member.memberId}"),
        )
        OasisIconButton(
          onClick = onRemove,
          icon = Icons.Outlined.DeleteOutline,
          contentDescription = "Remove ${member.customName}",
          enabled = totalCount > 1,
          size = 40.dp,
          modifier = Modifier.testTag("member_remove_${member.memberId}"),
        )
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      member.roles.forEach { role ->
        TeamStatusBadge(text = role.displayName, toneColor = colors.textPrimary)
      }
      if (member.canEditFiles) {
        TeamStatusBadge(text = "Workspace Write", toneColor = colors.statusSuccess)
      } else {
        TeamStatusBadge(text = "Read/Verify", toneColor = colors.textSecondary)
      }
      if (member.canUseMcp) {
        TeamStatusBadge(
          text = "MCP (${member.allowedMcpIntegrationIds.size.coerceAtLeast(0)})",
          toneColor = colors.statusWarning,
        )
      }
      if (member.canUseMother) {
        TeamStatusBadge(text = "Mother Cursor", toneColor = colors.statusWarning)
      }
      assignedSkillSlugs.forEach { slug ->
        TeamStatusBadge(text = "Skill: $slug", toneColor = colors.textSecondary)
      }
    }

    if (member.customInstructions.isNotBlank()) {
      Text(
        text = member.customInstructions,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textMuted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamMemberEditorModal(
  initialMember: TeamMemberConfig?,
  availableModels: List<TeamModelChoice>,
  availableMcpIntegrations: List<TeamMcpChoice>,
  onDismiss: () -> Unit,
  onSaveNew: (
    customName: String,
    modelChoice: TeamModelChoice?,
    roles: Set<TeamRole>,
    customInstructions: String,
    canEditFiles: Boolean,
    canUseMcp: Boolean,
    canUseMother: Boolean,
    allowedMcpIds: Set<String>,
    maxRequests: Int?,
    maxSpendUsd: Double?,
  ) -> Unit,
  onSaveExisting: (TeamMemberConfig) -> Unit,
  installedSkills: List<InstalledSkill> = emptyList(),
  skillAssignments: List<SkillAssignment> = emptyList(),
  onToggleMemberSkill: (String) -> Unit = {},
) {
  val colors = OasisTheme.colors
  var customName by remember(initialMember) { mutableStateOf(initialMember?.customName.orEmpty()) }
  var selectedRoles by remember(initialMember) {
    mutableStateOf(initialMember?.roles ?: setOf(TeamRole.IMPLEMENTER))
  }
  val initialModelChoice =
    remember(initialMember, availableModels) {
      if (initialMember != null) {
        availableModels.firstOrNull {
          it.configId == initialMember.configId && it.modelId == initialMember.modelId
        } ?: availableModels.firstOrNull()
      } else {
        availableModels.firstOrNull()
      }
    }
  var selectedModel by remember(initialModelChoice) { mutableStateOf(initialModelChoice) }
  var customInstructions by remember(initialMember) {
    mutableStateOf(initialMember?.customInstructions.orEmpty())
  }
  var canEditFiles by remember(initialMember) {
    mutableStateOf(initialMember?.canEditFiles ?: true)
  }
  var canUseMcp by remember(initialMember) {
    mutableStateOf(initialMember?.canUseMcp ?: false)
  }
  var canUseMother by remember(initialMember) {
    mutableStateOf(initialMember?.canUseMother ?: false)
  }
  var allowedMcpIds by remember(initialMember) {
    mutableStateOf(initialMember?.allowedMcpIntegrationIds ?: emptySet())
  }
  var maxRequestsText by remember(initialMember) {
    mutableStateOf(initialMember?.maxMemberRequests?.toString().orEmpty())
  }
  var maxSpendText by remember(initialMember) {
    mutableStateOf(initialMember?.maxMemberSpendUsd?.toString().orEmpty())
  }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = if (initialMember == null) "Add Team Member" else "Edit ${initialMember.customName}",
    modifier = Modifier.testTag("team_member_editor_dialog"),
    footer = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            val maxReqs = maxRequestsText.toIntOrNull()?.takeIf { it > 0 }
            val maxSpend = maxSpendText.toDoubleOrNull()?.takeIf { it > 0.0 }
            if (initialMember == null) {
              onSaveNew(
                customName,
                selectedModel,
                selectedRoles,
                customInstructions,
                canEditFiles,
                canUseMcp,
                canUseMother,
                allowedMcpIds,
                maxReqs,
                maxSpend,
              )
            } else {
              val choice = selectedModel
              onSaveExisting(
                initialMember.copy(
                  customName = customName.trim().ifBlank { initialMember.customName },
                  providerId = choice?.providerId ?: initialMember.providerId,
                  providerName = choice?.providerName ?: initialMember.providerName,
                  configId = choice?.configId ?: initialMember.configId,
                  configLabel = choice?.configLabel ?: initialMember.configLabel,
                  modelId = choice?.modelId ?: initialMember.modelId,
                  modelDisplayName = choice?.modelDisplayName ?: initialMember.modelDisplayName,
                  roles = selectedRoles,
                  customInstructions = customInstructions.trim(),
                  canEditFiles = canEditFiles,
                  canUseMcp = canUseMcp,
                  canUseMother = canUseMother,
                  allowedMcpIntegrationIds = allowedMcpIds,
                  maxMemberRequests = maxReqs,
                  maxMemberSpendUsd = maxSpend,
                ),
              )
            }
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("member_editor_save_button"),
        ) {
          Text(if (initialMember == null) "Add to Team" else "Save Member")
        }
      }
    },
  ) {
    OasisTextField(
      value = customName,
      onValueChange = { customName = it },
      label = "Display Name",
      placeholder = "e.g., Security Reviewer, UI Implementer #2",
      inputTestTag = "member_editor_name_input",
    )
    Spacer(Modifier.height(OasisSpacing.sm))

    if (availableModels.isNotEmpty() && selectedModel != null) {
      OasisDropdownSelector(
        label = "Provider & Model (reusable across members)",
        selectedOption = selectedModel!!,
        options = availableModels,
        optionLabel = { it.label },
        onSelectOption = { selectedModel = it },
        modifier = Modifier.testTag("member_editor_model_selector"),
      )
      Spacer(Modifier.height(OasisSpacing.sm))
    }

    Text(
      text = "Assigned Roles (select 1 or more)",
      style = MaterialTheme.typography.labelMedium,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      TeamRole.entries.forEach { role ->
        val isSelected = role in selectedRoles
        OasisPillChip(
          label = role.shortLabel,
          selected = isSelected,
          onClick = {
            selectedRoles =
              if (isSelected && selectedRoles.size > 1) selectedRoles - role
              else selectedRoles + role
            if (initialMember == null && role.defaultCanEditFiles) {
              canEditFiles = true
            }
          },
          modifier = Modifier.testTag("member_role_chip_${role.name.lowercase()}"),
        )
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = customInstructions,
      onValueChange = { customInstructions = it },
      label = "Custom Responsibilities / Instructions",
      placeholder = "Describe scope, coding focus, or verification rules for this member",
      singleLine = false,
      minLines = 2,
      maxLines = 4,
      inputTestTag = "member_editor_instructions_input",
    )

    Spacer(Modifier.height(OasisSpacing.xs))
    OasisSwitchRow(
      title = "Allow Workspace File Edits",
      description = "Stages diffs via Oasis Change Review with file-lock checks.",
      checked = canEditFiles,
      onCheckedChange = { canEditFiles = it },
      modifier = Modifier.testTag("member_editor_can_edit_switch"),
    )
    OasisSwitchRow(
      title = "Allow Scoped MCP Tools",
      description = "Grant explicit access to selected MCP servers/presets during runs.",
      checked = canUseMcp,
      onCheckedChange = { canUseMcp = it },
      modifier = Modifier.testTag("member_editor_can_mcp_switch"),
    )
    OasisSwitchRow(
      title = "Allow Mother Pointer / UI Control",
      description = "Registers a distinct visual cursor for this member in Workspace/Preview.",
      checked = canUseMother,
      onCheckedChange = { canUseMother = it },
      modifier = Modifier.testTag("member_editor_can_mother_switch"),
    )

    if ((canUseMcp || canUseMother) && availableMcpIntegrations.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Authorized MCP Integrations (leave empty for none)",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(4.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        availableMcpIntegrations.forEach { mcp ->
          val checked = mcp.integrationId in allowedMcpIds
          OasisPillChip(
            label = mcp.displayName,
            selected = checked,
            onClick = {
              allowedMcpIds =
                if (checked) allowedMcpIds - mcp.integrationId
                else allowedMcpIds + mcp.integrationId
            },
            modifier = Modifier.testTag("member_mcp_chip_${mcp.integrationId}"),
          )
        }
      }
    }

    if (initialMember != null && installedSkills.any { it.enabled }) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Member-Specific Skills (highest priority)",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(4.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        installedSkills.filter { it.enabled }.forEach { skill ->
          val checked =
            skillAssignments.any {
              it.enabled &&
                it.skillId == skill.id &&
                it.scope == SkillAssignmentScope.TEAM_MEMBER &&
                it.targetId == initialMember.memberId
            }
          OasisPillChip(
            label = skill.slug,
            selected = checked,
            onClick = { onToggleMemberSkill(skill.id) },
            modifier = Modifier.testTag("member_skill_chip_${skill.slug}"),
          )
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisTextField(
        value = maxRequestsText,
        onValueChange = { maxRequestsText = it.filter(Char::isDigit) },
        label = "Max Reqs (optional)",
        placeholder = "Unlimited",
        modifier = Modifier.weight(1f),
        inputTestTag = "member_editor_max_reqs_input",
      )
      OasisTextField(
        value = maxSpendText,
        onValueChange = { ch -> maxSpendText = ch.filter { it.isDigit() || it == '.' } },
        label = "Max USD (optional)",
        placeholder = "No cap",
        modifier = Modifier.weight(1f),
        inputTestTag = "member_editor_max_spend_input",
      )
    }

    Spacer(Modifier.height(OasisSpacing.xs))
  }
}

@Composable
private fun TeamExecutionPolicyDialog(
  policy: TeamExecutionPolicy,
  onDismiss: () -> Unit,
  onSave: (TeamExecutionPolicy) -> Unit,
) {
  var concurrency by remember(policy) { mutableStateOf(policy.concurrencyLimit.toString()) }
  var maxReqs by remember(policy) { mutableStateOf(policy.maxTotalRequests.toString()) }
  var maxUsd by remember(policy) { mutableStateOf(policy.maxTotalSpendUsd?.toString().orEmpty()) }
  var maxCycles by remember(policy) { mutableStateOf(policy.maxOrchestrationCycles.toString()) }
  var confirmPreRun by remember(policy) { mutableStateOf(policy.requirePreRunConfirmation) }
  var lowerCostFailover by remember(policy) { mutableStateOf(policy.allowFailoverToLowerOrEqualCostOnly) }
  var enableMother by remember(policy) { mutableStateOf(policy.enableMotherCursors) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Execution & Budget Policy",
    modifier = Modifier.testTag("team_policy_dialog"),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      OasisTextField(
        value = concurrency,
        onValueChange = { concurrency = it.filter(Char::isDigit) },
        label = "Concurrency (1-8)",
        placeholder = "2",
        modifier = Modifier.weight(1f),
      )
      OasisTextField(
        value = maxCycles,
        onValueChange = { maxCycles = it.filter(Char::isDigit) },
        label = "Max Cycles",
        placeholder = "4",
        modifier = Modifier.weight(1f),
      )
    }
    Spacer(Modifier.height(OasisSpacing.xs))
    Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      OasisTextField(
        value = maxReqs,
        onValueChange = { maxReqs = it.filter(Char::isDigit) },
        label = "Max Total Requests",
        placeholder = "40",
        modifier = Modifier.weight(1f),
      )
      OasisTextField(
        value = maxUsd,
        onValueChange = { ch -> maxUsd = ch.filter { it.isDigit() || it == '.' } },
        label = "Hard Spend Cap (USD)",
        placeholder = "No limit",
        modifier = Modifier.weight(1f),
      )
    }
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisSwitchRow(
      title = "Require Pre-Run Cost Confirmation",
      checked = confirmPreRun,
      onCheckedChange = { confirmPreRun = it },
    )
    OasisSwitchRow(
      title = "Lower/Equal Cost Failover Only",
      checked = lowerCostFailover,
      onCheckedChange = { lowerCostFailover = it },
    )
    OasisSwitchRow(
      title = "Enable Mother Multi-Agent Cursors",
      checked = enableMother,
      onCheckedChange = { enableMother = it },
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Cancel") }
      OasisButton(
        onClick = {
          onSave(
            policy.copy(
              concurrencyLimit = (concurrency.toIntOrNull() ?: 2).coerceIn(1, 8),
              maxTotalRequests = (maxReqs.toIntOrNull() ?: 40).coerceIn(1, 500),
              maxTotalSpendUsd = maxUsd.toDoubleOrNull()?.takeIf { it > 0.0 },
              maxOrchestrationCycles = (maxCycles.toIntOrNull() ?: 4).coerceIn(1, 10),
              requirePreRunConfirmation = confirmPreRun,
              allowFailoverToLowerOrEqualCostOnly = lowerCostFailover,
              enableMotherCursors = enableMother,
            ),
          )
        },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("team_policy_save_button"),
      ) {
        Text("Save Policy")
      }
    }
  }
}

@Composable
internal fun TeamStatusBadge(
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

