package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectTemplateRegistry
import com.example.data.projects.ProjectValidation
import com.example.domain.model.Project
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.components.projects.BuildCompatibilityPill
import com.example.ui.components.projects.OasisProjectIconOptions
import com.example.ui.components.projects.ProjectIconBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

private enum class CreationStep(val index: Int, val titleRes: Int) {
  IDENTITY(0, R.string.wizard_step_identity),
  TYPE(1, R.string.wizard_step_type),
  FRAMEWORK(2, R.string.wizard_step_framework),
  REVIEW(3, R.string.wizard_step_review),
}

@Composable
fun ProjectCreationScreen(
  isBusy: Boolean,
  bottomContentPadding: Dp,
  onCreateProject: (CreateProjectRequest, (ProjectOperationResult<Project>) -> Unit) -> Unit,
  onProjectCreated: (Project) -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors

  var stepIndex by rememberSaveable { mutableIntStateOf(0) }
  var name by rememberSaveable { mutableStateOf("") }
  var nameTouched by rememberSaveable { mutableStateOf(false) }
  var description by rememberSaveable { mutableStateOf("") }
  var category by rememberSaveable { mutableStateOf("") }
  var selectedTypeName by rememberSaveable { mutableStateOf(ProjectType.ANDROID_APP.name) }
  var selectedFrameworkName by rememberSaveable {
    mutableStateOf(ProjectFramework.KOTLIN_COMPOSE.name)
  }
  var selectedIconKey by rememberSaveable { mutableStateOf(ProjectType.ANDROID_APP.defaultIconKey) }
  var customIconChosen by rememberSaveable { mutableStateOf(false) }

  val selectedType =
    remember(selectedTypeName) {
      runCatching { ProjectType.valueOf(selectedTypeName) }.getOrDefault(ProjectType.ANDROID_APP)
    }
  val availableFrameworks = remember(selectedType) { ProjectFramework.forProjectType(selectedType) }
  val selectedFramework =
    remember(selectedFrameworkName, availableFrameworks) {
      runCatching { ProjectFramework.valueOf(selectedFrameworkName) }
        .getOrNull()
        ?.takeIf { it in availableFrameworks } ?: availableFrameworks.first()
    }

  val nameValidation = remember(name) { ProjectValidation.validateProjectName(name) }
  val currentStep = CreationStep.entries[stepIndex.coerceIn(0, CreationStep.entries.lastIndex)]

  fun handleBack() {
    if (stepIndex > 0) {
      stepIndex -= 1
    } else {
      onNavigateBack()
    }
  }

  BackHandler(onBack = ::handleBack)

  Column(
    modifier = modifier.fillMaxSize().imePadding().testTag("screen_project_create"),
  ) {
    // Step Progress Header
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Step ${currentStep.index + 1} of ${CreationStep.entries.size}",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textMuted,
        )
        Text(
          text = stringResource(currentStep.titleRes),
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        CreationStep.entries.forEach { step ->
          val active = step.index <= currentStep.index
          Box(
            modifier =
              Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(OasisRadii.pill))
                .background(if (active) colors.textPrimary else colors.borderSubtle),
          )
        }
      }
    }

    HorizontalDivider(color = colors.divider)

    LazyColumn(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentPadding =
        PaddingValues(
          start = OasisSpacing.md,
          end = OasisSpacing.md,
          top = OasisSpacing.md,
          bottom = OasisSpacing.lg,
        ),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
    ) {
      when (currentStep) {
        CreationStep.IDENTITY -> {
          item {
            OasisSectionHeading(
              title = "Project Identity",
              subtitle = "Set a unique name, purpose, and monochrome workspace badge.",
            )
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              OasisTextField(
                value = name,
                onValueChange = {
                  nameTouched = true
                  name = it
                },
                label = "Project Name",
                placeholder = "e.g., Oasis Notes App",
                inputTestTag = "wizard_name_input",
                isError = nameTouched && nameValidation.isFailure,
                supportingText =
                  if (nameTouched) nameValidation.exceptionOrNull()?.message
                  else "1–60 characters. Path separators and reserved symbols are disallowed.",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisTextField(
                value = description,
                onValueChange = { description = it },
                label = "Description (Optional)",
                placeholder = "What are you building in this workspace?",
                singleLine = false,
                inputTestTag = "wizard_desc_input",
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              OasisTextField(
                value = category,
                onValueChange = { category = it },
                label = "Category / Tag (Optional)",
                placeholder = "Mobile, Utility, Prototype…",
                inputTestTag = "wizard_category_input",
              )
            }
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              Text(
                text = "Workspace Icon",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Spacer(Modifier.height(OasisSpacing.xs))
              Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                OasisProjectIconOptions.chunked(4).forEach { rowOptions ->
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                  ) {
                    rowOptions.forEach { option ->
                      val isSelected = selectedIconKey == option.key
                      val tileShape = RoundedCornerShape(OasisRadii.md)
                      Column(
                        modifier =
                          Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 64.dp)
                            .clip(tileShape)
                            .background(
                              if (isSelected) colors.chipSelectedBg else colors.surfaceInteractive,
                              tileShape,
                            )
                            .border(
                              width = 1.dp,
                              color =
                                if (isSelected) colors.borderStrong else colors.borderSubtle,
                              shape = tileShape,
                            )
                            .clickable(role = Role.RadioButton) {
                              selectedIconKey = option.key
                              customIconChosen = true
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("wizard_icon_${option.key}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                      ) {
                        Icon(
                          imageVector = option.icon,
                          contentDescription = option.label,
                          tint =
                            if (isSelected) colors.chipSelectedText else colors.textPrimary,
                          modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                          text = option.label,
                          style = MaterialTheme.typography.labelSmall,
                          color =
                            if (isSelected) colors.chipSelectedText else colors.textSecondary,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                    }
                  }
                }
              }
            }
          }
        }

        CreationStep.TYPE -> {
          item {
            OasisSectionHeading(
              title = "Select Project Type",
              subtitle = "Choose the software architecture for your isolated file workspace.",
            )
          }
          ProjectType.entries.forEach { type ->
            item(key = type.name) {
              val isSelected = type == selectedType
              val shape = RoundedCornerShape(OasisRadii.lg)
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 68.dp)
                    .clip(shape)
                    .background(brush = colors.panelBrush, shape = shape)
                    .border(
                      width = if (isSelected) 1.5.dp else 1.dp,
                      color = if (isSelected) colors.textPrimary else colors.borderSubtle,
                      shape = shape,
                    )
                    .clickable(
                      interactionSource = null,
                      indication = ripple(color = colors.textPrimary),
                      role = Role.RadioButton,
                    ) {
                      selectedTypeName = type.name
                      val defaultFw = ProjectFramework.forProjectType(type).first()
                      selectedFrameworkName = defaultFw.name
                      if (!customIconChosen) {
                        selectedIconKey = type.defaultIconKey
                      }
                    }
                    .padding(OasisSpacing.md)
                    .testTag("wizard_type_${type.name}"),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                ProjectIconBadge(iconKey = type.defaultIconKey, size = 40.dp)
                Spacer(Modifier.width(OasisSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = type.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                  )
                  Spacer(Modifier.height(2.dp))
                  Text(
                    text = type.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                  )
                }
                if (isSelected) {
                  Spacer(Modifier.width(OasisSpacing.xs))
                  Box(
                    modifier =
                      Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(colors.chipSelectedBg),
                    contentAlignment = Alignment.Center,
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.Check,
                      contentDescription = "Selected",
                      tint = colors.chipSelectedText,
                      modifier = Modifier.size(14.dp),
                    )
                  }
                }
              }
            }
          }
        }

        CreationStep.FRAMEWORK -> {
          item {
            OasisSectionHeading(
              title = "Framework & Target Compatibility",
              subtitle = "Target output: Android APK. Select the starter template for ${selectedType.displayName}.",
            )
          }
          availableFrameworks.forEach { framework ->
            item(key = framework.name) {
              val isSelected = framework == selectedFramework
              val shape = RoundedCornerShape(OasisRadii.lg)
              Column(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(brush = colors.panelBrush, shape = shape)
                    .border(
                      width = if (isSelected) 1.5.dp else 1.dp,
                      color = if (isSelected) colors.textPrimary else colors.borderSubtle,
                      shape = shape,
                    )
                    .clickable(
                      interactionSource = null,
                      indication = ripple(color = colors.textPrimary),
                      role = Role.RadioButton,
                    ) {
                      selectedFrameworkName = framework.name
                    }
                    .padding(OasisSpacing.md)
                    .testTag("wizard_framework_${framework.name}"),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = framework.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                  )
                  Spacer(Modifier.width(OasisSpacing.xs))
                  BuildCompatibilityPill(compatibility = framework.buildCompatibility)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                  text = "Runtime: ${framework.runtimeName}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textMuted,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                  text = framework.description,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                  text = framework.buildCompatibility.explanation,
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.textMuted,
                )
              }
            }
          }
        }

        CreationStep.REVIEW -> {
          val template = ProjectTemplateRegistry.findForFramework(selectedFramework)
          val cleanName = nameValidation.getOrDefault(name.trim())
          val previewEntries =
            template.generateEntries(cleanName, description.trim(), "preview")

          item {
            OasisSectionHeading(
              title = "Review & Initialize",
              subtitle = "Confirm metadata and starter workspace files to write to local storage.",
            )
          }
          item {
            OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                ProjectIconBadge(iconKey = selectedIconKey, size = 46.dp)
                Spacer(Modifier.width(OasisSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = cleanName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                  )
                  Text(
                    text = "${selectedType.displayName} · ${selectedFramework.displayName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                  )
                }
              }
              if (description.isNotBlank()) {
                Spacer(Modifier.height(OasisSpacing.xs))
                Text(
                  text = description.trim(),
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
              Spacer(Modifier.height(OasisSpacing.sm))
              HorizontalDivider(color = colors.divider)
              Spacer(Modifier.height(OasisSpacing.xs))
              InfoKeyValueRow("Runtime", selectedFramework.runtimeName)
              Spacer(Modifier.height(4.dp))
              InfoKeyValueRow("Build Target", stringResource(R.string.dashboard_info_target_value))
              Spacer(Modifier.height(4.dp))
              InfoKeyValueRow("Compatibility", selectedFramework.buildCompatibility.badgeLabel)
              if (category.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                InfoKeyValueRow("Category", category.trim())
              }
            }
          }
          item {
            OasisSurfacePanel(
              modifier = Modifier.fillMaxWidth().testTag("wizard_template_preview"),
            ) {
              Text(
                text = "Template Files (${previewEntries.count { !it.isDirectory }} files, ${previewEntries.count { it.isDirectory }} folders)",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Spacer(Modifier.height(4.dp))
              Text(
                text = "Template ID: ${template.templateId}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
              Spacer(Modifier.height(OasisSpacing.sm))
              previewEntries.forEach { entry ->
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector =
                      if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(15.dp),
                  )
                  Spacer(Modifier.width(8.dp))
                  Text(
                    text = if (entry.isDirectory) "${entry.path}/" else entry.path,
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
    }

    HorizontalDivider(color = colors.divider)

    // Sticky Footer Navigation
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(colors.surfacePrimary)
          .padding(
            start = OasisSpacing.md,
            end = OasisSpacing.md,
            top = OasisSpacing.sm,
            bottom = bottomContentPadding + OasisSpacing.sm,
          ),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OasisButton(
        onClick = ::handleBack,
        enabled = !isBusy,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.weight(1f).testTag("wizard_back_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text =
            if (currentStep == CreationStep.IDENTITY) stringResource(R.string.action_cancel)
            else stringResource(R.string.action_back),
        )
      }

      if (currentStep != CreationStep.REVIEW) {
        OasisButton(
          onClick = {
            if (currentStep == CreationStep.IDENTITY) {
              nameTouched = true
              if (nameValidation.isFailure) return@OasisButton
            }
            stepIndex += 1
          },
          enabled = !isBusy && (currentStep != CreationStep.IDENTITY || nameValidation.isSuccess),
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("wizard_next_button"),
        ) {
          Text(stringResource(R.string.wizard_next), fontWeight = FontWeight.SemiBold)
          Spacer(Modifier.width(6.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
        }
      } else {
        OasisButton(
          onClick = {
            val request =
              CreateProjectRequest(
                name = name,
                description = description,
                category = category,
                iconKey = selectedIconKey,
                type = selectedType,
                framework = selectedFramework,
              )
            onCreateProject(request) { result ->
              when (result) {
                is ProjectOperationResult.Success -> onProjectCreated(result.data)
                is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
              }
            }
          },
          enabled = !isBusy && nameValidation.isSuccess,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.weight(1f).testTag("wizard_create_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Check,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text =
              if (isBusy) stringResource(R.string.wizard_creating)
              else stringResource(R.string.wizard_create_confirm),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}
