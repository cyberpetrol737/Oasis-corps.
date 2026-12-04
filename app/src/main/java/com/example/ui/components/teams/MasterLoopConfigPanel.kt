package com.example.ui.components.teams

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.AnimationIntensity
import com.example.domain.model.DeliveryQualityLevel
import com.example.domain.model.FeaturePlanningMethod
import com.example.domain.model.InterfaceDensityPref
import com.example.domain.model.MasterLoopConfig
import com.example.domain.model.OptimizationPriority
import com.example.domain.model.PlatformTargetPref
import com.example.domain.model.TeamTaskPriority
import com.example.domain.model.UiAppearanceMode
import com.example.domain.model.UiStylePreset
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MasterLoopConfigPanel(
  config: MasterLoopConfig,
  onUpdateConfig: ((MasterLoopConfig) -> MasterLoopConfig) -> Unit,
  onAddUserFeature: (title: String, description: String, priority: TeamTaskPriority) -> Unit,
  onRemoveUserFeature: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var featureTitleDraft by remember { mutableStateOf("") }
  var featureDescDraft by remember { mutableStateOf("") }
  var featurePriorityDraft by remember { mutableStateOf(TeamTaskPriority.HIGH) }
  var showAdvancedSections by remember { mutableStateOf(false) }

  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth().testTag("ml_config_panel"),
    borderColor = colors.borderStrong,
  ) {
    OasisSectionHeading(
      title = "Master Looping Configuration",
      subtitle = "Head receives your vision exclusively first, creates a structured roadmap, and waits for your approval before team execution.",
    )
    Spacer(Modifier.height(OasisSpacing.sm))

    // 3A. Feature Planning Method
    Text(
      text = "A. Feature Planning Method",
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
      fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      FeaturePlanningMethod.entries.forEach { method ->
        OasisPillChip(
          label = method.label,
          selected = config.featurePlanningMethod == method,
          onClick = { onUpdateConfig { it.copy(featurePlanningMethod = method) } },
          modifier = Modifier.testTag("ml_planning_method_${method.name.lowercase()}"),
        )
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = config.featurePlanningMethod.description,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )

    if (config.featurePlanningMethod == FeaturePlanningMethod.USER_DEFINED) {
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = featureTitleDraft,
        onValueChange = { featureTitleDraft = it },
        label = "Feature Title",
        placeholder = "e.g., Offline Cache & Sync Queue",
        inputTestTag = "ml_add_feature_input",
      )
      Spacer(Modifier.height(6.dp))
      OasisTextField(
        value = featureDescDraft,
        onValueChange = { featureDescDraft = it },
        label = "Feature Details (optional)",
        placeholder = "Scope, constraints, or expected behavior",
        singleLine = false,
        minLines = 2,
        maxLines = 3,
        inputTestTag = "ml_add_feature_desc_input",
      )
      Spacer(Modifier.height(6.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(TeamTaskPriority.CRITICAL, TeamTaskPriority.HIGH, TeamTaskPriority.MEDIUM).forEach { pr ->
            OasisPillChip(
              label = pr.displayName,
              selected = featurePriorityDraft == pr,
              onClick = { featurePriorityDraft = pr },
            )
          }
        }
        OasisButton(
          onClick = {
            if (featureTitleDraft.isNotBlank()) {
              onAddUserFeature(featureTitleDraft, featureDescDraft, featurePriorityDraft)
              featureTitleDraft = ""
              featureDescDraft = ""
            }
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("ml_add_feature_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Add Feature")
        }
      }

      if (config.userDefinedFeatures.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          config.userDefinedFeatures.forEach { seed ->
            val shape = RoundedCornerShape(OasisRadii.sm)
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(shape)
                  .background(colors.surfaceSecondary, shape)
                  .border(1.dp, colors.borderSubtle, shape)
                  .padding(horizontal = 10.dp, vertical = 6.dp)
                  .testTag("ml_user_feature_item_${seed.id}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${seed.title} · ${seed.priority.displayName}",
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.textPrimary,
                )
                if (seed.description.isNotBlank()) {
                  Text(
                    text = seed.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                  )
                }
              }
              OasisIconButton(
                onClick = { onRemoveUserFeature(seed.id) },
                icon = Icons.Outlined.DeleteOutline,
                contentDescription = "Remove ${seed.title}",
                size = 40.dp,
              )
            }
          }
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.xs))

    // Toggle expandable 3B-3E Preferences
    OasisButton(
      onClick = { showAdvancedSections = !showAdvancedSections },
      style = OasisButtonStyle.Secondary,
      modifier = Modifier.fillMaxWidth().testTag("ml_toggle_advanced_config_button"),
    ) {
      Icon(
        imageVector = if (showAdvancedSections) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        if (showAdvancedSections) "Hide UI/UX, Dev, Budget & Quality Preferences (B–E)"
        else "Configure UI/UX, Dev, Budget & Quality Preferences (B–E)",
      )
    }

    AnimatedVisibility(visible = showAdvancedSections) {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
        Spacer(Modifier.height(OasisSpacing.sm))

        // 3B. UI/UX Design Preferences
        Text(
          text = "B. UI/UX Design Preferences",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          UiStylePreset.entries.forEach { preset ->
            OasisPillChip(
              label = preset.label,
              selected = config.uiUxPreferences.stylePreset == preset,
              onClick = {
                onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(stylePreset = preset)) }
              },
            )
          }
        }
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          UiAppearanceMode.entries.forEach { mode ->
            OasisPillChip(
              label = "Theme: ${mode.label}",
              selected = config.uiUxPreferences.appearanceMode == mode,
              onClick = {
                onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(appearanceMode = mode)) }
              },
            )
          }
          AnimationIntensity.entries.forEach { anim ->
            OasisPillChip(
              label = "Motion: ${anim.label}",
              selected = config.uiUxPreferences.animationIntensity == anim,
              onClick = {
                onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(animationIntensity = anim)) }
              },
            )
          }
          InterfaceDensityPref.entries.forEach { density ->
            OasisPillChip(
              label = density.label,
              selected = config.uiUxPreferences.interfaceDensity == density,
              onClick = {
                onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(interfaceDensity = density)) }
              },
            )
          }
          PlatformTargetPref.entries.forEach { target ->
            OasisPillChip(
              label = target.label,
              selected = config.uiUxPreferences.platformTarget == target,
              onClick = {
                onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(platformTarget = target)) }
              },
            )
          }
        }
        OasisTextField(
          value = config.uiUxPreferences.customDesignBrief,
          onValueChange = { txt ->
            onUpdateConfig { it.copy(uiUxPreferences = it.uiUxPreferences.copy(customDesignBrief = txt)) }
          },
          label = "Design Brief / Palette / Typography Notes",
          placeholder = "Custom color palette, typography, accessibility priorities...",
          singleLine = false,
          minLines = 2,
          maxLines = 3,
          inputTestTag = "ml_ui_design_brief_input",
        )

        HorizontalDivider(color = colors.divider)

        // 3C. Development Preferences
        Text(
          text = "C. Development & Architecture Preferences",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          OasisTextField(
            value = config.devPreferences.preferredLanguages,
            onValueChange = { txt ->
              onUpdateConfig { it.copy(devPreferences = it.devPreferences.copy(preferredLanguages = txt)) }
            },
            label = "Languages",
            placeholder = "e.g., Kotlin, TypeScript",
            modifier = Modifier.weight(1f),
          )
          OasisTextField(
            value = config.devPreferences.preferredFrameworks,
            onValueChange = { txt ->
              onUpdateConfig { it.copy(devPreferences = it.devPreferences.copy(preferredFrameworks = txt)) }
            },
            label = "Frameworks",
            placeholder = "e.g., Compose, React",
            modifier = Modifier.weight(1f),
          )
        }
        OasisTextField(
          value = config.devPreferences.architecturePreference,
          onValueChange = { txt ->
            onUpdateConfig { it.copy(devPreferences = it.devPreferences.copy(architecturePreference = txt)) }
          },
          label = "Architecture & Testing Expectations",
          placeholder = "MVVM, clean layers, testing & docs expectations",
        )
        OasisSwitchRow(
          title = "Respect Existing Tech Stack",
          description = "Preserve project languages, frameworks, and conventions.",
          checked = config.devPreferences.respectExistingTechStack,
          onCheckedChange = { checked ->
            onUpdateConfig { it.copy(devPreferences = it.devPreferences.copy(respectExistingTechStack = checked)) }
          },
          modifier = Modifier.testTag("ml_respect_stack_switch"),
        )

        HorizontalDivider(color = colors.divider)

        // 3D. Budget & Resource Limits
        Text(
          text = "D. Budget, Resource Limits & Opt-In Auto-Resume",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          var totalCap by remember(config.budgetConfig.maxTotalBudgetUsd) {
            mutableStateOf(config.budgetConfig.maxTotalBudgetUsd?.toString().orEmpty())
          }
          var cycleCap by remember(config.budgetConfig.maxCycleBudgetUsd) {
            mutableStateOf(config.budgetConfig.maxCycleBudgetUsd?.toString().orEmpty())
          }
          OasisTextField(
            value = totalCap,
            onValueChange = { raw ->
              val cleaned = raw.filter { it.isDigit() || it == '.' }
              totalCap = cleaned
              onUpdateConfig {
                it.copy(budgetConfig = it.budgetConfig.copy(maxTotalBudgetUsd = cleaned.toDoubleOrNull()?.takeIf { v -> v > 0.0 }))
              }
            },
            label = "Max Total USD",
            placeholder = "No limit",
            modifier = Modifier.weight(1f),
            inputTestTag = "ml_budget_total_input",
          )
          OasisTextField(
            value = cycleCap,
            onValueChange = { raw ->
              val cleaned = raw.filter { it.isDigit() || it == '.' }
              cycleCap = cleaned
              onUpdateConfig {
                it.copy(budgetConfig = it.budgetConfig.copy(maxCycleBudgetUsd = cleaned.toDoubleOrNull()?.takeIf { v -> v > 0.0 }))
              }
            },
            label = "Max Cycle USD",
            placeholder = "No limit",
            modifier = Modifier.weight(1f),
            inputTestTag = "ml_budget_cycle_input",
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          var dailyCap by remember(config.budgetConfig.maxDailyBudgetUsd) {
            mutableStateOf(config.budgetConfig.maxDailyBudgetUsd?.toString().orEmpty())
          }
          var monthlyCap by remember(config.budgetConfig.maxMonthlyBudgetUsd) {
            mutableStateOf(config.budgetConfig.maxMonthlyBudgetUsd?.toString().orEmpty())
          }
          OasisTextField(
            value = dailyCap,
            onValueChange = { raw ->
              val cleaned = raw.filter { it.isDigit() || it == '.' }
              dailyCap = cleaned
              onUpdateConfig {
                it.copy(budgetConfig = it.budgetConfig.copy(maxDailyBudgetUsd = cleaned.toDoubleOrNull()?.takeIf { v -> v > 0.0 }))
              }
            },
            label = "Daily Limit USD",
            placeholder = "No limit",
            modifier = Modifier.weight(1f),
            inputTestTag = "ml_budget_daily_input",
          )
          OasisTextField(
            value = monthlyCap,
            onValueChange = { raw ->
              val cleaned = raw.filter { it.isDigit() || it == '.' }
              monthlyCap = cleaned
              onUpdateConfig {
                it.copy(budgetConfig = it.budgetConfig.copy(maxMonthlyBudgetUsd = cleaned.toDoubleOrNull()?.takeIf { v -> v > 0.0 }))
              }
            },
            label = "Monthly Limit USD",
            placeholder = "No limit",
            modifier = Modifier.weight(1f),
            inputTestTag = "ml_budget_monthly_input",
          )
        }
        OasisSwitchRow(
          title = "Auto-Resume After Verified Quota Reset (Opt-In)",
          description = "When disabled (default), quota pauses wait for your manual Resume approval.",
          checked = config.budgetConfig.autoResumeAfterQuotaReset,
          onCheckedChange = { enabled ->
            onUpdateConfig { it.copy(budgetConfig = it.budgetConfig.copy(autoResumeAfterQuotaReset = enabled)) }
          },
          modifier = Modifier.testTag("ml_auto_resume_switch"),
        )

        HorizontalDivider(color = colors.divider)

        // 3E. Completion, Quality & Milestone Preferences
        Text(
          text = "E. Quality, Priority & Milestone Controls",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          DeliveryQualityLevel.entries.forEach { lvl ->
            OasisPillChip(
              label = lvl.label,
              selected = config.additionalPreferences.desiredDeliveryQuality == lvl,
              onClick = {
                onUpdateConfig {
                  it.copy(additionalPreferences = it.additionalPreferences.copy(desiredDeliveryQuality = lvl))
                }
              },
            )
          }
          OptimizationPriority.entries.forEach { opt ->
            OasisPillChip(
              label = "Priority: ${opt.label}",
              selected = config.additionalPreferences.optimizationPriority == opt,
              onClick = {
                onUpdateConfig {
                  it.copy(additionalPreferences = it.additionalPreferences.copy(optimizationPriority = opt))
                }
              },
            )
          }
        }
        OasisTextField(
          value = config.additionalPreferences.targetCompletionCriteria,
          onValueChange = { txt ->
            onUpdateConfig {
              it.copy(additionalPreferences = it.additionalPreferences.copy(targetCompletionCriteria = txt))
            }
          },
          label = "Target Completion Criteria",
          placeholder = "When Head may declare completion...",
          singleLine = false,
          minLines = 2,
          maxLines = 3,
        )
        OasisSwitchRow(
          title = "Allow Head to Propose Extra Recommended Features",
          checked = config.additionalPreferences.allowHeadProposeAdditionalFeatures,
          onCheckedChange = { allowed ->
            onUpdateConfig {
              it.copy(additionalPreferences = it.additionalPreferences.copy(allowHeadProposeAdditionalFeatures = allowed))
            }
          },
        )
        OasisSwitchRow(
          title = "Pause for User Review at Milestones",
          checked = config.additionalPreferences.pauseForUserReviewAtMilestones,
          onCheckedChange = { pause ->
            onUpdateConfig {
              it.copy(additionalPreferences = it.additionalPreferences.copy(pauseForUserReviewAtMilestones = pause))
            }
          },
          modifier = Modifier.testTag("ml_milestone_pause_switch"),
        )
      }
    }
  }
}
