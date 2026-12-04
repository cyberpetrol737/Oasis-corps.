package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ProjectOperationResult
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisToastTone
import com.example.ui.components.teams.MasterLoopDashboardPanel
import com.example.ui.components.teams.TeamBuilderPanel
import com.example.ui.components.teams.TeamFilesAndConflictsPanel
import com.example.ui.components.teams.TeamRunBoardPanel
import com.example.ui.components.teams.TeamUsageAndReportPanel
import com.example.ui.state.TeamUiTab
import com.example.ui.state.TeamViewModel
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun CreateTeamsScreen(
  teamViewModel: TeamViewModel,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onOpenProjectWorkspace: (String) -> Unit,
  onOpenProviders: () -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  projectIdOverride: String? = null,
  onOpenSkills: () -> Unit = {},
) {
  val colors = OasisTheme.colors
  val uiState by teamViewModel.uiState.collectAsStateWithLifecycle()

  LaunchedEffect(projectIdOverride) {
    if (!projectIdOverride.isNullOrBlank()) {
      teamViewModel.bindProject(projectIdOverride)
    }
  }

  BackHandler(onBack = onNavigateBack)

  BoxWithConstraints(
    modifier = modifier.fillMaxSize().testTag("screen_create_teams"),
  ) {
    val isExpanded = maxWidth >= 820.dp

    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(bottom = bottomContentPadding),
      contentPadding =
        PaddingValues(
          start = OasisSpacing.md,
          end = OasisSpacing.md,
          top = OasisSpacing.sm,
          bottom = OasisSpacing.lg,
        ),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
    ) {
      // Header Summary Card
      item {
        OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
          ) {
            Icon(
              imageVector = Icons.Outlined.Groups,
              contentDescription = null,
              tint = colors.textPrimary,
              modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Create Teams · Multi-Model Collaboration",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
              )
              Text(
                text =
                  "Assemble external AI models with distinct roles, independent verification, shared file locks, and Mother visual cursors.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
          }
        }
      }

      // Optional Status Banner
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
                .testTag("teams_status_banner"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = banner,
              style = MaterialTheme.typography.bodySmall,
              color = if (uiState.statusIsError) colors.statusError else colors.textPrimary,
              fontWeight = FontWeight.Medium,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = teamViewModel::dismissStatusBanner,
              modifier = Modifier.size(40.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Dismiss team status notice",
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }

      // Segmented Navigation Strip
      item {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .testTag("teams_tab_strip"),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          TeamUiTab.entries.forEach { tab ->
            val label =
              if (tab == TeamUiTab.CONFLICTS && uiState.pendingConflictCount > 0) {
                "${tab.label} (${uiState.pendingConflictCount})"
              } else {
                tab.label
              }
            OasisPillChip(
              label = label,
              selected = uiState.selectedTab == tab,
              onClick = { teamViewModel.selectTab(tab) },
              modifier = Modifier.testTag(tab.testTag),
            )
          }
        }
      }

      // Main Content Area
      if (isExpanded && (uiState.selectedTab == TeamUiTab.BUILDER || uiState.selectedTab == TeamUiTab.MONITOR)) {
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.md),
            verticalAlignment = Alignment.Top,
          ) {
            TeamBuilderPanel(
              teams = uiState.teams,
              selectedTeam = uiState.selectedTeam,
              availableModels = uiState.availableModels,
              availableMcpIntegrations = uiState.availableMcpIntegrations,
              confirmDestructiveActions = confirmDestructiveActions,
              onSelectTeam = teamViewModel::selectTeam,
              onCreateDefaultTeam = { name -> teamViewModel.createNewTeamFromDefault(name) },
              onDuplicateTeam = { teamViewModel.duplicateSelectedTeam() },
              onDeleteTeam = teamViewModel::deleteTeam,
              onUpdateTeamMeta = { name, desc -> teamViewModel.updateTeamMeta(name, desc) },
              onUpdateExecutionPolicy = teamViewModel::updateExecutionPolicy,
              onAddMember = { n, m, r, inst, ce, cm, cmo, ids, mr, ms ->
                teamViewModel.addMember(n, m, r, inst, ce, cm, cmo, ids, mr, ms)
              },
              onUpdateMember = teamViewModel::updateMember,
              onRemoveMember = teamViewModel::removeMember,
              onMoveMember = teamViewModel::moveMember,
              onOpenProviders = onOpenProviders,
              modifier = Modifier.weight(1f),
              installedSkills = uiState.installedSkills,
              skillAssignments = uiState.skillAssignments,
              onToggleTeamSkill = teamViewModel::toggleTeamSkillAssignment,
              onToggleMemberSkill = teamViewModel::toggleMemberSkillAssignment,
              onOpenSkills = onOpenSkills,
              masterLoopEnabledGlobal = uiState.masterLoopEnabledGlobal,
              onUpdateExecutionMode = teamViewModel::updateTeamExecutionMode,
            )
            TeamRunBoardPanel(
              projects = uiState.projects,
              selectedProject = uiState.selectedProject,
              selectedTeam = uiState.selectedTeam,
              sessionsForProject = uiState.sessionsForProject,
              activeSession = uiState.activeSession,
              promptInput = uiState.promptInput,
              isBusy = uiState.isBusy,
              onSelectProject = teamViewModel::selectProject,
              onSelectSession = teamViewModel::selectSession,
              onPromptChange = teamViewModel::onPromptChange,
              onPrepareAndRun = {
                teamViewModel.prepareAndMaybeStartRun { res ->
                  if (res is ProjectOperationResult.Error) {
                    onShowToast(res.message, OasisToastTone.ERROR)
                  }
                }
              },
              onConfirmAndLaunch = { id -> teamViewModel.confirmAndLaunchSession(id) },
              onResumeSession = { id -> teamViewModel.resumeSession(id) },
              onPauseSession = { teamViewModel.pauseActiveSession() },
              onStopAll = { teamViewModel.stopActiveSession() },
              onCancelOrRemoveMember = teamViewModel::cancelOrRemoveLiveMember,
              onReassignTask = teamViewModel::reassignLiveTask,
              onUpdateMemberInstructions = teamViewModel::updateLiveMemberInstructions,
              onDeleteSession = teamViewModel::deleteSession,
              modifier = Modifier.weight(1f),
              isMasterLoopActive = uiState.isMasterLoopActiveForSelectedTeam,
              masterLoopConfig = uiState.masterLoopConfigDraft,
              onUpdateMasterLoopConfig = teamViewModel::updateMasterLoopConfigDraft,
              onAddUserDefinedFeature = teamViewModel::addUserDefinedFeatureSeed,
              onRemoveUserDefinedFeature = teamViewModel::removeUserDefinedFeatureSeed,
              onReviseMasterRoadmap = { sid, fb -> teamViewModel.reviseMasterRoadmap(sid, fb) },
              onDeferFeature = teamViewModel::deferMidLoopFeature,
              onApproveMilestone = teamViewModel::approveMilestone,
              onToggleAutoResume = teamViewModel::toggleSessionAutoResume,
            )
          }
        }
      } else {
        item {
          when (uiState.selectedTab) {
            TeamUiTab.BUILDER ->
              TeamBuilderPanel(
                teams = uiState.teams,
                selectedTeam = uiState.selectedTeam,
                availableModels = uiState.availableModels,
                availableMcpIntegrations = uiState.availableMcpIntegrations,
                confirmDestructiveActions = confirmDestructiveActions,
                onSelectTeam = teamViewModel::selectTeam,
                onCreateDefaultTeam = { name -> teamViewModel.createNewTeamFromDefault(name) },
                onDuplicateTeam = { teamViewModel.duplicateSelectedTeam() },
                onDeleteTeam = teamViewModel::deleteTeam,
                onUpdateTeamMeta = { name, desc -> teamViewModel.updateTeamMeta(name, desc) },
                onUpdateExecutionPolicy = teamViewModel::updateExecutionPolicy,
                onAddMember = { n, m, r, inst, ce, cm, cmo, ids, mr, ms ->
                  teamViewModel.addMember(n, m, r, inst, ce, cm, cmo, ids, mr, ms)
                },
                onUpdateMember = teamViewModel::updateMember,
                onRemoveMember = teamViewModel::removeMember,
                onMoveMember = teamViewModel::moveMember,
                onOpenProviders = onOpenProviders,
                installedSkills = uiState.installedSkills,
                skillAssignments = uiState.skillAssignments,
                onToggleTeamSkill = teamViewModel::toggleTeamSkillAssignment,
                onToggleMemberSkill = teamViewModel::toggleMemberSkillAssignment,
                onOpenSkills = onOpenSkills,
                masterLoopEnabledGlobal = uiState.masterLoopEnabledGlobal,
                onUpdateExecutionMode = teamViewModel::updateTeamExecutionMode,
              )

            TeamUiTab.MONITOR ->
              TeamRunBoardPanel(
                projects = uiState.projects,
                selectedProject = uiState.selectedProject,
                selectedTeam = uiState.selectedTeam,
                sessionsForProject = uiState.sessionsForProject,
                activeSession = uiState.activeSession,
                promptInput = uiState.promptInput,
                isBusy = uiState.isBusy,
                onSelectProject = teamViewModel::selectProject,
                onSelectSession = teamViewModel::selectSession,
                onPromptChange = teamViewModel::onPromptChange,
                onPrepareAndRun = {
                  teamViewModel.prepareAndMaybeStartRun { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onConfirmAndLaunch = { id -> teamViewModel.confirmAndLaunchSession(id) },
                onResumeSession = { id -> teamViewModel.resumeSession(id) },
                onPauseSession = { teamViewModel.pauseActiveSession() },
                onStopAll = { teamViewModel.stopActiveSession() },
                onCancelOrRemoveMember = teamViewModel::cancelOrRemoveLiveMember,
                onReassignTask = teamViewModel::reassignLiveTask,
                onUpdateMemberInstructions = teamViewModel::updateLiveMemberInstructions,
                onDeleteSession = teamViewModel::deleteSession,
                isMasterLoopActive = uiState.isMasterLoopActiveForSelectedTeam,
                masterLoopConfig = uiState.masterLoopConfigDraft,
                onUpdateMasterLoopConfig = teamViewModel::updateMasterLoopConfigDraft,
                onAddUserDefinedFeature = teamViewModel::addUserDefinedFeatureSeed,
                onRemoveUserDefinedFeature = teamViewModel::removeUserDefinedFeatureSeed,
                onReviseMasterRoadmap = { sid, fb -> teamViewModel.reviseMasterRoadmap(sid, fb) },
                onDeferFeature = teamViewModel::deferMidLoopFeature,
                onApproveMilestone = teamViewModel::approveMilestone,
                onToggleAutoResume = teamViewModel::toggleSessionAutoResume,
              )

            TeamUiTab.LOOP_DASHBOARD ->
              MasterLoopDashboardPanel(
                activeSession = uiState.activeSession,
                onPauseSession = { teamViewModel.pauseActiveSession() },
                onResumeSession = { id -> teamViewModel.resumeSession(id) },
                onStopAll = { teamViewModel.stopActiveSession() },
                onAddMidLoopFeature = teamViewModel::addMidLoopFeature,
                onDeferFeature = teamViewModel::deferMidLoopFeature,
                onSendHeadInstruction = teamViewModel::sendHeadInstruction,
                onApproveAndStartRoadmap = { id -> teamViewModel.confirmAndLaunchSession(id) },
                onReviseRoadmap = { sid, fb -> teamViewModel.reviseMasterRoadmap(sid, fb) },
                onApproveMilestone = teamViewModel::approveMilestone,
                onToggleAutoResume = teamViewModel::toggleSessionAutoResume,
              )

            TeamUiTab.CONFLICTS ->
              TeamFilesAndConflictsPanel(
                activeSession = uiState.activeSession,
                onResolveConflict = teamViewModel::resolveConflict,
                onOpenProjectWorkspace = onOpenProjectWorkspace,
                internalScroll = false,
              )

            TeamUiTab.USAGE_REPORT ->
              TeamUsageAndReportPanel(
                activeSession = uiState.activeSession,
              )
          }
        }
      }

      item { Spacer(Modifier.height(OasisSpacing.sm)) }
    }
  }
}
