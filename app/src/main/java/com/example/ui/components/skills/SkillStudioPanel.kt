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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Save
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
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.state.SkillStudioDraft
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillStudioPanel(
  draft: SkillStudioDraft,
  isBusy: Boolean,
  onUpdateDraft: ((SkillStudioDraft) -> SkillStudioDraft) -> Unit,
  onToggleRawMode: (Boolean) -> Unit,
  onNewSkill: () -> Unit,
  onSaveSkill: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var newFilePath by remember { mutableStateOf("references/checklist.md") }
  var newFileContent by remember { mutableStateOf("") }

  Column(
    modifier = modifier.fillMaxWidth().testTag("skills_studio_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = if (draft.editingSkillId != null) "Edit Skill · ${draft.slug}" else "Oasis Skill Studio",
        subtitle = "Author standard agentskills.io SKILL.md packages with YAML metadata and supporting resources.",
        action = {
          OasisButton(
            onClick = onNewSkill,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("studio_new_skill_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Blank Skill")
          }
        },
      )
      Spacer(Modifier.height(OasisSpacing.sm))

      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisPillChip(
          label = "Structured Editor",
          selected = !draft.rawMode,
          onClick = { onToggleRawMode(false) },
          modifier = Modifier.testTag("studio_mode_structured"),
        )
        OasisPillChip(
          label = "Raw SKILL.md",
          selected = draft.rawMode,
          leadingIcon = Icons.Outlined.Code,
          onClick = { onToggleRawMode(true) },
          modifier = Modifier.testTag("studio_mode_raw"),
        )
      }

      Spacer(Modifier.height(OasisSpacing.sm))

      // Live Validation Indicator
      val hasErrors = draft.validationErrors.isNotEmpty()
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OasisRadii.sm))
            .background(if (hasErrors) colors.statusErrorSurface else colors.statusSuccessSurface)
            .border(1.dp, if (hasErrors) colors.statusError else colors.statusSuccess, RoundedCornerShape(OasisRadii.sm))
            .padding(OasisSpacing.xs)
            .testTag("studio_validation_banner"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector = Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = if (hasErrors) colors.statusError else colors.statusSuccess,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = if (hasErrors) "Spec Validation Errors (${draft.validationErrors.size})" else "Valid Open Agent Skills Standard SKILL.md",
            style = MaterialTheme.typography.labelMedium,
            color = if (hasErrors) colors.statusError else colors.statusSuccess,
          )
        }
        draft.validationErrors.forEach { err ->
          Text("• $err", style = MaterialTheme.typography.bodySmall, color = colors.statusError)
        }
        draft.validationWarnings.forEach { warn ->
          Text("• Note: $warn", style = MaterialTheme.typography.bodySmall, color = colors.statusWarning)
        }
      }

      Spacer(Modifier.height(OasisSpacing.sm))

      if (draft.rawMode) {
        OasisTextField(
          value = draft.rawSkillMdText,
          onValueChange = { raw -> onUpdateDraft { it.copy(rawSkillMdText = raw) } },
          label = "SKILL.md (YAML Frontmatter + Markdown)",
          placeholder = "---\nname: my-skill\ndescription: ...\n---\n\n# Instructions",
          singleLine = false,
          minLines = 10,
          maxLines = 20,
          inputTestTag = "studio_raw_skill_md_input",
        )
      } else {
        OasisTextField(
          value = draft.slug,
          onValueChange = { s -> onUpdateDraft { it.copy(slug = s) } },
          label = "Skill Name / Slug (lowercase hyphens)",
          placeholder = "e.g., compose-accessibility-audit",
          inputTestTag = "studio_slug_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = draft.description,
          onValueChange = { d -> onUpdateDraft { it.copy(description = d) } },
          label = "Description (used in Stage 1 discovery)",
          placeholder = "Concise summary of what this skill does and when agents should activate it.",
          singleLine = false,
          minLines = 2,
          maxLines = 4,
          inputTestTag = "studio_description_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisTextField(
            value = draft.author,
            onValueChange = { a -> onUpdateDraft { it.copy(author = a) } },
            label = "Author",
            placeholder = "Team or developer",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_author_input",
          )
          OasisTextField(
            value = draft.version,
            onValueChange = { v -> onUpdateDraft { it.copy(version = v) } },
            label = "Version",
            placeholder = "1.0.0",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_version_input",
          )
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisTextField(
            value = draft.license,
            onValueChange = { l -> onUpdateDraft { it.copy(license = l) } },
            label = "License",
            placeholder = "Apache-2.0",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_license_input",
          )
          OasisTextField(
            value = draft.categoriesText,
            onValueChange = { c -> onUpdateDraft { it.copy(categoriesText = c) } },
            label = "Categories",
            placeholder = "android, testing, security",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_categories_input",
          )
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = draft.compatibility,
          onValueChange = { c -> onUpdateDraft { it.copy(compatibility = c) } },
          label = "Compatibility Hint (optional)",
          placeholder = "e.g., Requires Kotlin 2.0+, Android Studio / Jetpack Compose",
          inputTestTag = "studio_compatibility_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisTextField(
            value = draft.allowedToolsText,
            onValueChange = { t -> onUpdateDraft { it.copy(allowedToolsText = t) } },
            label = "allowed-tools (space-separated)",
            placeholder = "read_file edit_file",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_allowed_tools_input",
          )
          OasisTextField(
            value = draft.mcpServersText,
            onValueChange = { m -> onUpdateDraft { it.copy(mcpServersText = m) } },
            label = "Required MCP (optional)",
            placeholder = "github, google",
            modifier = Modifier.weight(1f),
            inputTestTag = "studio_mcp_input",
          )
        }
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = draft.instructionsMarkdown,
          onValueChange = { md -> onUpdateDraft { it.copy(instructionsMarkdown = md) } },
          label = "Instructions Markdown (Stage 2 body)",
          placeholder = "# Workflow\n1. Inspect files...\n2. Verify changes...",
          singleLine = false,
          minLines = 6,
          maxLines = 14,
          inputTestTag = "studio_instructions_input",
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      OasisSwitchRow(
        title = "Assign Globally by Default",
        description = "Expose this skill across all projects and teams.",
        checked = draft.isGlobalDefault,
        onCheckedChange = { checked -> onUpdateDraft { it.copy(isGlobalDefault = checked) } },
        modifier = Modifier.testTag("studio_global_default_switch"),
      )

      Spacer(Modifier.height(OasisSpacing.sm))
      OasisButton(
        onClick = onSaveSkill,
        enabled = !isBusy,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("studio_save_skill_button"),
      ) {
        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
          text = if (draft.editingSkillId != null) "Save Skill Revision" else "Save to Skills Library",
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    // Supporting files (references/, scripts/, assets/)
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      OasisSectionHeading(
        title = "Supporting Skill Files (${draft.supportingFiles.size})",
        subtitle = "Bundle references/, scripts/, or assets/ files inside the standard package directory.",
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      draft.supportingFiles.entries.forEach { (relPath, body) ->
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.surfaceSecondary)
              .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
              .padding(horizontal = OasisSpacing.xs, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(relPath, style = OasisCodeTypography.codeSmall, color = colors.textPrimary)
            Text("${body.length} chars", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
          }
          OasisIconButton(
            onClick = {
              onUpdateDraft { cur -> cur.copy(supportingFiles = cur.supportingFiles - relPath) }
            },
            icon = Icons.Outlined.DeleteOutline,
            contentDescription = "Remove $relPath",
            size = 40.dp,
          )
        }
        Spacer(Modifier.height(4.dp))
      }

      OasisTextField(
        value = newFilePath,
        onValueChange = { newFilePath = it },
        label = "Relative Path (references/..., scripts/..., or assets/...)",
        placeholder = "references/style-guide.md",
        inputTestTag = "studio_supporting_path_input",
      )
      Spacer(Modifier.height(6.dp))
      OasisTextField(
        value = newFileContent,
        onValueChange = { newFileContent = it },
        label = "File Content",
        placeholder = "# Reference Notes...",
        singleLine = false,
        minLines = 3,
        maxLines = 6,
        inputTestTag = "studio_supporting_content_input",
      )
      Spacer(Modifier.height(6.dp))
      FlowRow(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisButton(
          onClick = {
            val clean = newFilePath.trim().trimStart('/')
            if (clean.isNotEmpty() && clean != "SKILL.md") {
              onUpdateDraft { cur ->
                cur.copy(supportingFiles = cur.supportingFiles + (clean to newFileContent))
              }
              newFileContent = ""
            }
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("studio_add_supporting_file_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Add Supporting File")
        }
      }
    }
  }
}
