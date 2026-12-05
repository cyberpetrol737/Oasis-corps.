package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SkillTrustLevel
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.components.skills.PreInstallSecurityInspectorDialog
import com.example.ui.components.skills.SkillBadgePill
import com.example.ui.components.skills.SkillCandidatePickerDialog
import com.example.ui.components.skills.SkillCompatibilityDialog
import com.example.ui.components.skills.SkillForkDialog
import com.example.ui.components.skills.SkillHistoryAndCompatPanel
import com.example.ui.components.skills.SkillScopesAndTeamsPanel
import com.example.ui.components.skills.SkillStudioPanel
import com.example.ui.components.skills.SkillTrustBadge
import com.example.ui.components.skills.SkillUpdateDiffDialog
import com.example.ui.components.skills.SkillVersionHistoryDialog
import com.example.ui.state.SkillsUiTab
import com.example.ui.state.SkillsViewModel
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillsScreen(
  skillsViewModel: SkillsViewModel,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onShowToast: (String, OasisToastTone) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  projectIdOverride: String? = null,
) {
  val colors = OasisTheme.colors
  val context = LocalContext.current
  val uiState by skillsViewModel.uiState.collectAsStateWithLifecycle()

  LaunchedEffect(projectIdOverride) {
    skillsViewModel.bindProjectContext(projectIdOverride)
  }

  var pendingDeleteSkill by remember { mutableStateOf<InstalledSkill?>(null) }
  var pendingExportSkillId by remember { mutableStateOf<String?>(null) }

  val zipImportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        skillsViewModel.inspectZipUri(uri)
      }
    }

  val zipExportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      val targetId = pendingExportSkillId
      pendingExportSkillId = null
      if (uri != null && targetId != null) {
        runCatching {
          context.contentResolver.openOutputStream(uri)?.use { out ->
            skillsViewModel.exportSkillToZip(targetId, out)
          } ?: onShowToast("Unable to open destination file.", OasisToastTone.ERROR)
        }.onFailure { err ->
          onShowToast(err.message ?: "Export failed.", OasisToastTone.ERROR)
        }
      }
    }

  BackHandler(onBack = onNavigateBack)

  BoxWithConstraints(
    modifier = modifier.fillMaxSize().testTag("screen_skills"),
  ) {
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(bottom = bottomContentPadding),
      contentPadding = PaddingValues(start = OasisSpacing.md, end = OasisSpacing.md, top = OasisSpacing.sm, bottom = OasisSpacing.lg),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
    ) {
      item {
        OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
          ) {
            Icon(Icons.Outlined.AutoStories, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Oasis Universal Skills Engine",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
              )
              Text(
                text = "Portable Open Agent Skills (agentskills.io) with progressive disclosure, security inspection, cross-model adaptation, and team scopes.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
            if (uiState.isBusy) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.textPrimary)
            }
          }
          val focusedProj = uiState.projects.firstOrNull { it.id == uiState.focusedProjectId }
          if (focusedProj != null) {
            Spacer(Modifier.height(OasisSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              SkillBadgePill("Project Context: ${focusedProj.name}", colors.textPrimary)
              OasisPillChip(
                label = "Manage Project Scope",
                selected = uiState.selectedTab == SkillsUiTab.SCOPES,
                onClick = { skillsViewModel.selectTab(SkillsUiTab.SCOPES) },
                modifier = Modifier.testTag("skills_open_focused_project_scope"),
              )
            }
          }
        }
      }

      uiState.statusBanner?.let { banner ->
        item {
          val shape = RoundedCornerShape(OasisRadii.md)
          val border = if (uiState.statusIsError) colors.statusError else colors.borderStrong
          val bg = if (uiState.statusIsError) colors.statusErrorSurface else colors.surfaceElevated
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(bg, shape)
                .border(1.dp, border, shape)
                .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.xs)
                .testTag("skills_status_banner"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = banner,
              style = MaterialTheme.typography.bodySmall,
              color = if (uiState.statusIsError) colors.statusError else colors.textPrimary,
              modifier = Modifier.weight(1f),
            )
            IconButton(onClick = skillsViewModel::dismissStatusBanner, modifier = Modifier.size(48.dp)) {
              Icon(Icons.Outlined.Close, contentDescription = "Dismiss skill notice", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            }
          }
        }
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("skills_tab_strip"),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          SkillsUiTab.entries.forEach { tab ->
            val label =
              if (tab == SkillsUiTab.LIBRARY && uiState.installedSkills.isNotEmpty()) {
                "${tab.label} (${uiState.installedSkills.size})"
              } else {
                tab.label
              }
            OasisPillChip(
              label = label,
              selected = uiState.selectedTab == tab,
              onClick = { skillsViewModel.selectTab(tab) },
              modifier = Modifier.testTag(tab.testTag),
            )
          }
        }
      }

      item {
        when (uiState.selectedTab) {
          SkillsUiTab.LIBRARY -> {
            Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                OasisTextField(
                  value = uiState.searchQuery,
                  onValueChange = skillsViewModel::setSearchQuery,
                  placeholder = "Search installed skills by name, tag, or author…",
                  leadingIcon = Icons.Outlined.Search,
                  inputTestTag = "skills_search_input",
                )
                if (uiState.allCategories.isNotEmpty() || uiState.installedSkills.isNotEmpty()) {
                  Spacer(Modifier.height(OasisSpacing.xs))
                  Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    OasisPillChip(
                      label = "All Trust",
                      selected = uiState.trustFilter == null,
                      onClick = { skillsViewModel.setTrustFilter(null) },
                    )
                    SkillTrustLevel.entries.forEach { trust ->
                      OasisPillChip(
                        label = trust.label,
                        selected = uiState.trustFilter == trust,
                        onClick = {
                          skillsViewModel.setTrustFilter(if (uiState.trustFilter == trust) null else trust)
                        },
                      )
                    }
                  }
                  if (uiState.allCategories.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      uiState.allCategories.forEach { cat ->
                        OasisPillChip(
                          label = cat,
                          selected = uiState.categoryFilter == cat,
                          onClick = {
                            skillsViewModel.setCategoryFilter(if (uiState.categoryFilter == cat) null else cat)
                          },
                        )
                      }
                    }
                  }
                }
              }

              if (uiState.filteredSkills.isEmpty()) {
                OasisEmptyState(
                  icon = Icons.Outlined.AutoStories,
                  title = if (uiState.installedSkills.isEmpty()) "No skills installed" else "No matching skills",
                  description =
                    if (uiState.installedSkills.isEmpty()) {
                      "Import standard agentskills.io packages from Git repositories, ZIP archives, local directories, or create your own in Skill Studio."
                    } else {
                      "Clear your search or filter chips to see installed skills."
                    },
                  actionLabel = if (uiState.installedSkills.isEmpty()) "Discover & Import" else "Open Skill Studio",
                  onActionClick = {
                    skillsViewModel.selectTab(
                      if (uiState.installedSkills.isEmpty()) SkillsUiTab.DISCOVER else SkillsUiTab.STUDIO
                    )
                  },
                  actionTestTag = "skills_library_empty_cta",
                )
              } else {
                uiState.filteredSkills.forEach { skill ->
                  InstalledSkillCard(
                    skill = skill,
                    expanded = uiState.selectedSkillId == skill.id,
                    onToggleExpand = {
                      skillsViewModel.selectSkill(if (uiState.selectedSkillId == skill.id) null else skill.id)
                    },
                    onToggleEnabled = { skillsViewModel.toggleSkillEnabled(skill.id, it) },
                    onEditStudio = { skillsViewModel.editSkillInStudio(skill) },
                    onCheckUpdate = { skillsViewModel.checkSkillUpdate(skill.id) },
                    onOpenHistory = { skillsViewModel.openVersionHistory(skill.id) },
                    onOpenCompat = { skillsViewModel.openCompatibilityModal(skill.id) },
                    onFork = { skillsViewModel.openForkModal(skill.id) },
                    onExportZip = {
                      pendingExportSkillId = skill.id
                      zipExportLauncher.launch("${skill.slug}.zip")
                    },
                    onUninstall = {
                      if (confirmDestructiveActions) pendingDeleteSkill = skill
                      else skillsViewModel.uninstallSkill(skill.id)
                    },
                    readResourcePreview = { rel -> skillsViewModel.readSkillRelativeText(skill.id, rel) },
                  )
                }
              }
            }
          }

          SkillsUiTab.DISCOVER -> {
            Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.md)) {
              // 1. Git repository import
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                OasisSectionHeading(
                  title = "Install from Public Git Repository",
                  subtitle = "Clones and inspects single-skill or multi-skill repositories containing SKILL.md.",
                )
                Spacer(Modifier.height(OasisSpacing.xs))
                OasisTextField(
                  value = uiState.gitUrlInput,
                  onValueChange = { skillsViewModel.updateGitInputs(url = it) },
                  label = "HTTPS Repository URL",
                  placeholder = "https://github.com/org/agent-skills",
                  inputTestTag = "skills_git_url_input",
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                  OasisTextField(
                    value = uiState.gitBranchInput,
                    onValueChange = { skillsViewModel.updateGitInputs(branch = it) },
                    label = "Branch (optional)",
                    placeholder = "main",
                    modifier = Modifier.weight(1f),
                    inputTestTag = "skills_git_branch_input",
                  )
                  OasisTextField(
                    value = uiState.gitSubpathInput,
                    onValueChange = { skillsViewModel.updateGitInputs(subpath = it) },
                    label = "Subpath (optional)",
                    placeholder = "skills/frontend-design",
                    modifier = Modifier.weight(1f),
                    inputTestTag = "skills_git_subpath_input",
                  )
                }
                Spacer(Modifier.height(OasisSpacing.xs))
                OasisButton(
                  onClick = { skillsViewModel.inspectGitRepository() },
                  enabled = !uiState.isBusy,
                  style = OasisButtonStyle.Primary,
                  modifier = Modifier.fillMaxWidth().testTag("skills_inspect_git_button"),
                ) {
                  Text("Inspect Git Repository", fontWeight = FontWeight.SemiBold)
                }
              }

              // 2. ZIP / .skill Archive & Local Directory import
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                OasisSectionHeading(
                  title = "Import Archive or Local Folder",
                  subtitle = "Import .zip / .skill archives cleanly with Zip-Slip protection, or inspect a folder on storage.",
                )
                Spacer(Modifier.height(OasisSpacing.xs))
                OasisButton(
                  onClick = { zipImportLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                  enabled = !uiState.isBusy,
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.fillMaxWidth().testTag("skills_import_zip_button"),
                ) {
                  Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Pick .zip / .skill Package")
                }
                Spacer(Modifier.height(OasisSpacing.sm))
                OasisTextField(
                  value = uiState.localDirPathInput,
                  onValueChange = skillsViewModel::updateLocalDirPathInput,
                  label = "Local Directory Path",
                  placeholder = "/storage/emulated/0/Skills/my-skill",
                  inputTestTag = "skills_local_dir_input",
                )
                Spacer(Modifier.height(6.dp))
                OasisButton(
                  onClick = { skillsViewModel.inspectLocalDirectory() },
                  enabled = !uiState.isBusy,
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.fillMaxWidth().testTag("skills_inspect_local_dir_button"),
                ) {
                  Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Inspect Local Directory")
                }
              }

              // 3. Compatible HTTPS Registry adapter (authentic HTTP fetch; zero fake marketplace)
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                OasisSectionHeading(
                  title = "Compatible Agent Skills Registry (HTTPS JSON)",
                  subtitle = "Fetch live catalog listings from any agentskills.io-compatible JSON registry.",
                )
                Spacer(Modifier.height(OasisSpacing.xs))
                OasisTextField(
                  value = uiState.registryUrlInput,
                  onValueChange = skillsViewModel::updateRegistryUrlInput,
                  label = "Registry JSON URL",
                  placeholder = "https://example.org/skills/index.json",
                  inputTestTag = "skills_registry_url_input",
                )
                Spacer(Modifier.height(6.dp))
                OasisButton(
                  onClick = { skillsViewModel.fetchRegistryCatalog() },
                  enabled = !uiState.isBusy,
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.fillMaxWidth().testTag("skills_fetch_registry_button"),
                ) {
                  Text("Fetch Registry Catalog")
                }
                if (uiState.registryCatalog.isNotEmpty()) {
                  Spacer(Modifier.height(OasisSpacing.sm))
                  uiState.registryCatalog.forEach { entry ->
                    Row(
                      modifier =
                        Modifier
                          .fillMaxWidth()
                          .clip(RoundedCornerShape(OasisRadii.sm))
                          .background(colors.surfaceSecondary)
                          .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
                          .padding(OasisSpacing.xs),
                      horizontalArrangement = Arrangement.SpaceBetween,
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(entry.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 2)
                      }
                      OasisButton(
                        onClick = { skillsViewModel.inspectRegistryEntry(entry) },
                        style = OasisButtonStyle.Primary,
                      ) { Text("Inspect") }
                    }
                    Spacer(Modifier.height(6.dp))
                  }
                }
              }
            }
          }

          SkillsUiTab.STUDIO ->
            SkillStudioPanel(
              draft = uiState.studioDraft,
              isBusy = uiState.isBusy,
              onUpdateDraft = skillsViewModel::updateStudioDraft,
              onToggleRawMode = skillsViewModel::toggleStudioRawMode,
              onNewSkill = skillsViewModel::startNewStudioSkill,
              onSaveSkill = {
                skillsViewModel.saveStudioSkill { res ->
                  if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
                }
              },
            )

          SkillsUiTab.SCOPES ->
            SkillScopesAndTeamsPanel(
              skills = uiState.installedSkills,
              assignments = uiState.assignments,
              projects = uiState.projects,
              teams = uiState.teams,
              onToggleGlobal = skillsViewModel::toggleGlobalAssignment,
              onToggleScopedAssignment = skillsViewModel::toggleScopedAssignment,
            )

          SkillsUiTab.HISTORY ->
            SkillHistoryAndCompatPanel(
              skills = uiState.installedSkills,
              history = uiState.executionHistory,
              onOpenCompatModal = skillsViewModel::openCompatibilityModal,
              onClearHistory = skillsViewModel::clearExecutionHistory,
            )
        }
      }
    }
  }

  if (uiState.discoveredCandidates.size > 1 && uiState.activeInspectionCandidate == null) {
    SkillCandidatePickerDialog(
      candidates = uiState.discoveredCandidates,
      onSelectCandidate = skillsViewModel::selectDiscoveredCandidate,
      onDismiss = skillsViewModel::clearDiscoveredCandidates,
    )
  }

  uiState.activeInspectionCandidate?.let { activeCand ->
    val slug = activeCand.candidate.parsedPackage.frontmatter.name
    val existing = uiState.installedSkills.firstOrNull { it.slug == slug }
    PreInstallSecurityInspectorDialog(
      candidatePkg = activeCand,
      compatReport = uiState.activeInspectionCompat,
      existingSameSlug = existing,
      onConfirmInstall = { enable, global, overwrite ->
        skillsViewModel.confirmInstallInspectedCandidate(enable, global, overwrite) { res ->
          if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
        }
      },
      onDismiss = skillsViewModel::dismissInspectionModal,
    )
  }

  uiState.pendingUpdateDiff?.let { diff ->
    SkillUpdateDiffDialog(
      diff = diff,
      onApply = skillsViewModel::applyPendingUpdate,
      onDismiss = skillsViewModel::dismissUpdateModal,
    )
  }

  uiState.versionHistorySkillId?.let { targetId ->
    uiState.installedSkills.firstOrNull { it.id == targetId }?.let { skill ->
      SkillVersionHistoryDialog(
        skill = skill,
        versions = uiState.versionHistory,
        onRollback = { verId -> skillsViewModel.rollbackSkillToVersion(skill.id, verId) },
        onDismiss = skillsViewModel::dismissVersionHistory,
      )
    }
  }

  uiState.compatibilityModalSkillId?.let { targetId ->
    uiState.installedSkills.firstOrNull { it.id == targetId }?.let { skill ->
      SkillCompatibilityDialog(
        skill = skill,
        models = uiState.availableModels,
        report = uiState.compatibilityReport,
        onSelectModel = { model -> skillsViewModel.previewCompatibilityForModel(skill.id, model) },
        onDismiss = skillsViewModel::dismissCompatibilityModal,
      )
    }
  }

  uiState.forkModalSkillId?.let { targetId ->
    uiState.installedSkills.firstOrNull { it.id == targetId }?.let { skill ->
      SkillForkDialog(
        skill = skill,
        onConfirmFork = { newSlug -> skillsViewModel.confirmForkSkill(skill.id, newSlug) },
        onDismiss = { skillsViewModel.openForkModal(null) },
      )
    }
  }

  pendingDeleteSkill?.let { skill ->
    OasisConfirmationDialog(
      title = "Uninstall '${skill.slug}'?",
      message = "Removes all local versions, skill files, and project/team assignments for '${skill.slug}'.",
      confirmLabel = "Uninstall",
      destructive = true,
      onConfirm = {
        skillsViewModel.uninstallSkill(skill.id)
        pendingDeleteSkill = null
      },
      onDismiss = { pendingDeleteSkill = null },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledSkillCard(
  skill: InstalledSkill,
  expanded: Boolean,
  onToggleExpand: () -> Unit,
  onToggleEnabled: (Boolean) -> Unit,
  onEditStudio: () -> Unit,
  onCheckUpdate: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenCompat: () -> Unit,
  onFork: () -> Unit,
  onExportZip: () -> Unit,
  onUninstall: () -> Unit,
  readResourcePreview: (String) -> String?,
) {
  val colors = OasisTheme.colors
  var resourcePreviewPath by remember(skill.id) { mutableStateOf<String?>(null) }

  OasisSurfacePanel(
    modifier =
      Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clickable(onClick = onToggleExpand)
        .testTag("skill_card_${skill.slug}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = skill.slug,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text =
            buildString {
              append("v${skill.versionLabel}")
              skill.author?.let { append(" · by $it") }
              skill.license?.let { append(" · $it") }
            },
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Switch(
        checked = skill.enabled,
        onCheckedChange = onToggleEnabled,
        modifier = Modifier.testTag("skill_enable_switch_${skill.slug}"),
      )
    }

    Spacer(Modifier.height(4.dp))
    Text(
      text = skill.description,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
      maxLines = if (expanded) 8 else 2,
      overflow = TextOverflow.Ellipsis,
    )

    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      SkillTrustBadge(skill.trustLevel)
      SkillBadgePill(skill.sourceInfo.sourceType.label, colors.textSecondary)
      if (skill.isGlobalDefault) {
        SkillBadgePill("Global Default", colors.statusSuccess)
      }
      if (skill.hasScripts) {
        SkillBadgePill("${skill.securityInspection.scriptCount} Script(s)", colors.statusWarning)
      }
      if (skill.hasUpdateAvailable) {
        SkillBadgePill("Update: ${skill.pendingUpdateVersion}", colors.statusWarning)
      }
      if (skill.isUserModified) {
        SkillBadgePill("Studio Modified", colors.textPrimary)
      }
      skill.categories.take(3).forEach { cat ->
        SkillBadgePill(cat, colors.textMuted)
      }
    }

    if (expanded) {
      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.xs))

      Text(
        text = "Tokens: ~${skill.metadataTokenEstimate} metadata · ~${skill.fullInstructionTokenEstimate} full SKILL.md",
        style = OasisCodeTypography.codeSmall,
        color = colors.textMuted,
      )
      if (skill.resources.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text("Supporting Files (${skill.resources.size}):", style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          skill.resources.forEach { res ->
            OasisPillChip(
              label = res.relativePath,
              selected = resourcePreviewPath == res.relativePath,
              onClick = {
                resourcePreviewPath = if (resourcePreviewPath == res.relativePath) null else res.relativePath
              },
            )
          }
        }
        resourcePreviewPath?.let { rel ->
          val body = remember(skill.id, rel) { readResourcePreview(rel) }
          Spacer(Modifier.height(6.dp))
          Text(
            text = body?.take(1200) ?: "(Binary or unreadable file)",
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.xs))
                .background(colors.codeSurface)
                .padding(OasisSpacing.xs),
          )
        }
      }

      Spacer(Modifier.height(OasisSpacing.sm))
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OasisButton(onClick = onEditStudio, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_edit_${skill.slug}")) {
          Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Studio")
        }
        OasisButton(onClick = onOpenCompat, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_compat_${skill.slug}")) {
          Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Compatibility")
        }
        OasisButton(onClick = onOpenHistory, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_history_${skill.slug}")) {
          Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Versions")
        }
        OasisButton(onClick = onFork, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_fork_${skill.slug}")) {
          Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Fork")
        }
        OasisButton(onClick = onCheckUpdate, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_update_${skill.slug}")) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Update Check")
        }
        OasisButton(onClick = onExportZip, style = OasisButtonStyle.Secondary, modifier = Modifier.testTag("skill_export_${skill.slug}")) {
          Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Export ZIP")
        }
        OasisButton(onClick = onUninstall, style = OasisButtonStyle.Destructive, modifier = Modifier.testTag("skill_uninstall_${skill.slug}")) {
          Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Uninstall")
        }
      }
    }
  }
}
