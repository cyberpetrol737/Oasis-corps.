package com.example.ui.components.projects

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.workspace.ModelGenerationPhase
import com.example.data.workspace.ModelGenerationStatus
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.IconButton
import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ModelRoutingMode
import com.example.domain.model.ModelSelectionDecision
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.Project
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectFile
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceTaskType
import com.example.domain.model.WorkspaceToolTrace
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.components.providers.UsageAndHistoryPanel
import com.example.ui.components.security.PendingSecurityApprovalCard
import com.example.ui.components.security.WorkspaceContextBudgetBar
import com.example.ui.state.AiAssistSubTab
import com.example.ui.state.AiModelOption
import com.example.ui.state.AiProviderOption
import com.example.ui.state.TeamViewModel
import com.example.ui.state.WorkspaceWorkflowSnapshot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ProjectAiAssistPanel(
  project: Project,
  files: List<ProjectFile>,
  selectedFile: ProjectFile?,
  aiProviders: List<AiProviderOption>,
  selectedAiProvider: AiProviderOption?,
  aiModelsForProvider: List<AiModelOption>,
  selectedAiModel: AiModelOption?,
  conversations: List<ProjectAiConversation>,
  activeConversation: ProjectAiConversation?,
  aiMessages: List<ProjectAiMessage>,
  changeSets: List<WorkspaceChangeSet>,
  promptInput: String,
  includeActiveFileInContext: Boolean,
  attachedContextPaths: Set<String>,
  isSending: Boolean,
  generationStatus: ModelGenerationStatus,
  streamingAssistantText: String = "",
  liveToolTraces: List<WorkspaceToolTrace> = emptyList(),
  confirmDestructiveActions: Boolean = true,
  applyingChangeSetId: String? = null,
  onSelectAiProvider: (AiProviderOption) -> Unit,
  onSelectAiModel: (AiModelOption) -> Unit,
  onCreateConversation: (String?) -> Unit,
  onSelectConversation: (ProjectAiConversation) -> Unit,
  onRenameConversation: (String, String) -> Unit,
  onDeleteConversation: (String) -> Unit,
  onCloseConversation: () -> Unit,
  onPromptChange: (String) -> Unit,
  onToggleIncludeActiveFile: (Boolean) -> Unit,
  onToggleAttachedPath: (String) -> Unit,
  onSendPrompt: () -> Unit,
  onStopGeneration: () -> Unit,
  onApplyChangeSet: (changeSetId: String, forceOverwrite: Boolean) -> Unit,
  onRejectChangeSet: (changeSetId: String) -> Unit,
  onApplySingleFileChange: (changeSetId: String, path: String, forceOverwrite: Boolean) -> Unit,
  onRejectSingleFileChange: (changeSetId: String, path: String) -> Unit,
  onOpenFileInManual: (String) -> Unit,
  onClearChat: () -> Unit,
  onOpenProviders: () -> Unit,
  modifier: Modifier = Modifier,
  routingPolicy: RoutingPolicyConfig = RoutingPolicyConfig(),
  selectedTaskType: WorkspaceTaskType = WorkspaceTaskType.AUTO_DETECT,
  activeRoutingDecision: ModelSelectionDecision? = null,
  lastFailoverBanner: String? = null,
  lastTokenUsageRecord: TokenUsageRecord? = null,
  projectRequestHistory: List<AiRequestHistoryRecord> = emptyList(),
  projectUsageSummary: AggregatedUsageSummary = AggregatedUsageSummary(),
  onSetRoutingMode: (ModelRoutingMode) -> Unit = {},
  onSelectTaskType: (WorkspaceTaskType) -> Unit = {},
  onDismissFailoverBanner: () -> Unit = {},
  onClearProjectHistory: () -> Unit = {},
  workflowState: WorkspaceWorkflowSnapshot = WorkspaceWorkflowSnapshot(),
  onSelectAiSubTab: (AiAssistSubTab) -> Unit = {},
  onWorkflowPromptChange: (String) -> Unit = {},
  onToggleWorkflowUseExternalAiPlanner: (Boolean) -> Unit = {},
  onGenerateWorkflowPlan: () -> Unit = {},
  onPlanWorkflowFromChatPrompt: () -> Unit = {},
  onSelectWorkflowRun: (String?) -> Unit = {},
  onAuthorizeAndRunWorkflow: (String) -> Unit = {},
  onRunNextWorkflowTask: (String) -> Unit = {},
  onRunSpecificWorkflowTask: (String, String, Boolean) -> Unit = { _, _, _ -> },
  onPauseWorkflow: (String) -> Unit = {},
  onResumeWorkflow: (String) -> Unit = {},
  onCancelWorkflow: (String) -> Unit = {},
  onSkipWorkflowTask: (String, String) -> Unit = { _, _ -> },
  onVerifyWorkflowTask: (String, String) -> Unit = { _, _ -> },
  onDeleteWorkflow: (String) -> Unit = {},
  onDismissWorkflowBanner: () -> Unit = {},
  contextBudget: ContextBudgetBreakdown? = null,
  pendingApprovals: List<PendingApprovalRequest> = emptyList(),
  onApprovePendingAction: (requestId: String, allowForProject: Boolean) -> Unit = { _, _ -> },
  onDenyPendingAction: (requestId: String) -> Unit = {},
  onOpenMcpMothership: () -> Unit = {},
  onOpenCreateTeams: () -> Unit = {},
  teamViewModel: TeamViewModel? = null,
  installedSkills: List<InstalledSkill> = emptyList(),
  projectAssignedSkillIds: Set<String> = emptySet(),
  selectedWorkspaceSkillIds: Set<String> = emptySet(),
  lastActiveSkillSlugs: List<String> = emptyList(),
  onToggleWorkspaceSkill: (String) -> Unit = {},
  onToggleProjectSkill: (String) -> Unit = {},
  onOpenSkills: () -> Unit = {},
) {
  val colors = OasisTheme.colors
  var showAttachFilesDialog by remember { mutableStateOf(false) }
  var showUsageHistoryDialog by remember { mutableStateOf(false) }
  var showSkillsDialog by remember { mutableStateOf(false) }
  var dialogStatusFilter by remember { mutableStateOf<RequestExecutionStatus?>(null) }

  val nonDirFiles = remember(files) { files.filter { !it.isDirectory }.sortedBy { it.path } }
  val changeSetById = remember(changeSets) { changeSets.associateBy { it.id } }

  val routedCandidate = activeRoutingDecision?.primaryCandidate
  val hasRoutedModel =
    routingPolicy.routingMode != ModelRoutingMode.MANUAL && routedCandidate != null
  val hasValidModel =
    hasRoutedModel ||
      (routingPolicy.routingMode == ModelRoutingMode.MANUAL &&
        selectedAiProvider != null &&
        selectedAiModel != null &&
        selectedAiModel.isSupportedForWorkspaceChat)

  val activeContextLabels = remember(selectedFile, includeActiveFileInContext, attachedContextPaths) {
    buildList {
      if (includeActiveFileInContext && selectedFile != null && !selectedFile.isDirectory) {
        add(selectedFile.path)
      }
      attachedContextPaths.forEach { if (it !in this) add(it) }
    }
  }

  Column(
    modifier = modifier.fillMaxWidth().testTag("workspace_ai_assist_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
  ) {
    // 0. AI Sub-Tab Switcher (Chat vs Task Workflow)
    val workflowBadgeCount = workflowState.runs.size
    val workflowLabel =
      if (workflowBadgeCount > 0) "Task Workflow ($workflowBadgeCount)" else "Task Workflow"
    Row(
      modifier = Modifier.fillMaxWidth().testTag("workspace_ai_subtab_strip"),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisPillChip(
        label = "AI Chat",
        selected = workflowState.subTab == AiAssistSubTab.CHAT,
        leadingIcon = Icons.Outlined.AutoAwesome,
        onClick = { onSelectAiSubTab(AiAssistSubTab.CHAT) },
        modifier = Modifier.weight(1f).testTag("workspace_ai_subtab_chat"),
      )
      OasisPillChip(
        label = workflowLabel,
        selected = workflowState.subTab == AiAssistSubTab.WORKFLOW,
        leadingIcon = Icons.Outlined.AccountTree,
        onClick = { onSelectAiSubTab(AiAssistSubTab.WORKFLOW) },
        modifier = Modifier.weight(1f).testTag("workspace_ai_subtab_workflow"),
      )
      OasisPillChip(
        label = "Team",
        selected = workflowState.subTab == AiAssistSubTab.TEAM,
        leadingIcon = Icons.Outlined.Groups,
        onClick = { onSelectAiSubTab(AiAssistSubTab.TEAM) },
        modifier = Modifier.weight(1f).testTag("workspace_ai_subtab_team"),
      )
    }

    // 1. Project Context Card (name, type, status, attached files, provider, model)
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("workspace_ai_project_context_card")) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Shared Project Context · ${project.name}",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Text(
            text = "${project.type.displayName} · ${project.framework.displayName} · Status: ${project.status.name}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text =
              buildString {
                append("${nonDirFiles.size} tracked file(s)")
                if (activeContextLabels.isNotEmpty()) {
                  append(" · Context: ${activeContextLabels.joinToString(", ")}")
                }
                if (selectedAiProvider != null) {
                  append(" · ${selectedAiProvider.providerName}")
                  if (selectedAiModel != null) {
                    append(" · ${selectedAiModel.modelDisplayName}")
                  }
                }
              },
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
          )
        }
        if (aiMessages.isNotEmpty()) {
          OasisIconButton(
            onClick = onClearChat,
            icon = Icons.Outlined.DeleteSweep,
            contentDescription = "Clear AI conversation messages",
            enabled = !isSending,
            modifier = Modifier.testTag("workspace_ai_clear_button"),
          )
        }
      }

      Spacer(Modifier.height(OasisSpacing.sm))

      // 2. Routing Mode & Provider/Model Selection
      if (aiProviders.isEmpty()) {
        OasisEmptyState(
          icon = Icons.Outlined.Hub,
          title = "No enabled AI provider configured",
          description =
            "Oasis Corp is the workspace IDE. Genuine AI coding assistance requires configuring and enabling an external AI provider in Providers.",
          actionLabel = "Configure Providers",
          onActionClick = onOpenProviders,
          actionTestTag = "workspace_ai_configure_providers_button",
        )
      } else {
        // Routing Mode Selector Strip
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .testTag("workspace_ai_routing_mode_strip"),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ModelRoutingMode.entries.forEach { mode ->
            OasisPillChip(
              label = mode.shortLabel,
              selected = routingPolicy.routingMode == mode,
              enabled = !isSending,
              onClick = { onSetRoutingMode(mode) },
              modifier = Modifier.testTag("workspace_ai_routing_${mode.name.lowercase()}"),
            )
          }
        }

        if (routingPolicy.routingMode == ModelRoutingMode.TASK_BASED) {
          Spacer(Modifier.height(6.dp))
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("workspace_ai_task_selector"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            WorkspaceTaskType.entries.forEach { taskType ->
              OasisPillChip(
                label = taskType.shortLabel,
                selected = selectedTaskType == taskType,
                enabled = !isSending,
                onClick = { onSelectTaskType(taskType) },
                modifier = Modifier.testTag("workspace_ai_task_${taskType.name.lowercase()}"),
              )
            }
          }
        }

        // Visible Active Model & Selection Reason Banner
        activeRoutingDecision?.let { decision ->
          Spacer(Modifier.height(OasisSpacing.xs))
          val decisionShape = RoundedCornerShape(OasisRadii.sm)
          val candidate = decision.primaryCandidate
          val isBlocked = candidate == null
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(decisionShape)
                .background(
                  if (isBlocked) colors.statusWarningSurface else colors.surfaceSecondary,
                  decisionShape,
                )
                .border(
                  1.dp,
                  if (isBlocked) colors.statusWarning else colors.borderSubtle,
                  decisionShape,
                )
                .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
                .testTag("workspace_ai_routing_decision_banner"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = if (isBlocked) colors.statusWarning else colors.textPrimary,
                modifier = Modifier.size(14.dp),
              )
              Text(
                text =
                  if (candidate != null) {
                    val keyNote = candidate.apiKey?.label?.let { " · Key: $it" }.orEmpty()
                    "${decision.routingMode.shortLabel}: ${candidate.provider.name} · ${candidate.model.displayName}$keyNote"
                  } else {
                    "${decision.routingMode.shortLabel}: No eligible model"
                  },
                style = MaterialTheme.typography.labelMedium,
                color = if (isBlocked) colors.statusWarning else colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Text(
              text = decision.blockedReason ?: decision.selectionReason,
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
              modifier = Modifier.testTag("workspace_ai_routing_reason_text"),
            )
          }
        }

        if (routingPolicy.routingMode == ModelRoutingMode.MANUAL && selectedAiProvider != null) {
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisDropdownSelector(
            label = "AI Provider",
            selectedOption = selectedAiProvider,
            options = aiProviders,
            optionLabel = { p ->
              val statusNote = if (p.isConnected) "Connected" else "${p.modelCount} model(s)"
              "${p.providerName} ($statusNote)"
            },
            onSelectOption = onSelectAiProvider,
            modifier = Modifier.testTag("workspace_ai_provider_selector"),
          )

          Spacer(Modifier.height(OasisSpacing.xs))

          if (aiModelsForProvider.isEmpty() || selectedAiModel == null) {
            OasisEmptyState(
              icon = Icons.Outlined.Hub,
              title = "No models configured for ${selectedAiProvider.providerName}",
              description =
                "Add or discover at least one model under ${selectedAiProvider.providerName} in Providers before sending prompts.",
              actionLabel = "Configure Providers",
              onActionClick = onOpenProviders,
              actionTestTag = "workspace_ai_configure_providers_button",
            )
          } else {
            OasisDropdownSelector(
              label = "Model",
              selectedOption = selectedAiModel,
              options = aiModelsForProvider,
              optionLabel = { m ->
                if (m.configLabel.isNotBlank()) "${m.modelDisplayName} (${m.configLabel})"
                else m.modelDisplayName
              },
              onSelectOption = onSelectAiModel,
              modifier = Modifier.testTag("workspace_ai_model_selector"),
            )

            if (!selectedAiModel.isSupportedForWorkspaceChat) {
              Spacer(Modifier.height(OasisSpacing.xs))
              Text(
                text =
                  "Notice: ${selectedAiProvider.providerName} uses a custom protocol adapter that does not support workspace chat completions yet.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusWarning,
                modifier = Modifier.testTag("workspace_ai_unsupported_protocol_notice"),
              )
            } else {
              Spacer(Modifier.height(6.dp))
              FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                CapabilityStatusTag(
                  label = if (selectedAiModel.supportsNativeToolCalling) "Tools: Native" else "Tools: Chat-Only",
                  highlighted = selectedAiModel.supportsNativeToolCalling,
                  testTag = "workspace_ai_capability_tools",
                )
                CapabilityStatusTag(
                  label = if (selectedAiModel.supportsStreaming) "Streaming: SSE" else "Streaming: Off",
                  highlighted = selectedAiModel.supportsStreaming,
                  testTag = "workspace_ai_capability_streaming",
                )
              }
            }
          }
        }

        Spacer(Modifier.height(OasisSpacing.xs))

        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (selectedFile != null && !selectedFile.isDirectory) {
            OasisPillChip(
              label = "Active: ${selectedFile.name}",
              selected = includeActiveFileInContext,
              leadingIcon = Icons.Outlined.Code,
              onClick = { onToggleIncludeActiveFile(!includeActiveFileInContext) },
              modifier = Modifier.testTag("workspace_ai_toggle_active_file"),
            )
          }
          OasisPillChip(
            label =
              if (attachedContextPaths.isEmpty()) "Attach Files"
              else "Attached (${attachedContextPaths.size})",
            selected = attachedContextPaths.isNotEmpty(),
            leadingIcon = Icons.Outlined.Description,
            onClick = { showAttachFilesDialog = true },
            modifier = Modifier.testTag("workspace_ai_attach_files_button"),
          )
          OasisPillChip(
            label = "MCP Tools",
            selected = false,
            leadingIcon = Icons.Outlined.Extension,
            onClick = onOpenMcpMothership,
            modifier = Modifier.testTag("workspace_ai_open_mcp_button"),
          )
          val activeSkillCount =
            remember(installedSkills, projectAssignedSkillIds, selectedWorkspaceSkillIds) {
              installedSkills.count {
                it.enabled && (it.isGlobalDefault || it.id in projectAssignedSkillIds || it.id in selectedWorkspaceSkillIds)
              }
            }
          OasisPillChip(
            label = if (activeSkillCount > 0) "Skills ($activeSkillCount)" else "Skills",
            selected = selectedWorkspaceSkillIds.isNotEmpty() || projectAssignedSkillIds.isNotEmpty(),
            leadingIcon = Icons.Outlined.AutoStories,
            onClick = { showSkillsDialog = true },
            modifier = Modifier.testTag("workspace_ai_skills_button"),
          )
        }
        if (lastActiveSkillSlugs.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Last activated skills: ${lastActiveSkillSlugs.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.testTag("workspace_ai_active_skills_summary"),
          )
        }
      }
    }

    // 2b. Failover Notification Banner
    if (!lastFailoverBanner.isNullOrBlank()) {
      val warnShape = RoundedCornerShape(OasisRadii.md)
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
            .testTag("workspace_ai_failover_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Icon(
          imageVector = Icons.Outlined.SwapHoriz,
          contentDescription = null,
          tint = colors.statusWarning,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = lastFailoverBanner,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textPrimary,
          modifier = Modifier.weight(1f),
        )
        IconButton(
          onClick = onDismissFailoverBanner,
          modifier = Modifier.size(40.dp).testTag("workspace_ai_failover_dismiss"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = "Dismiss failover notice",
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }

    // 2c. Project Session Usage & History Strip
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("workspace_ai_usage_strip"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (projectUsageSummary.budgetAlert.hasTokenWarning || projectUsageSummary.budgetAlert.hasCostWarning) {
              Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = "Budget threshold warning",
                tint = colors.statusWarning,
                modifier = Modifier.size(15.dp),
              )
            }
            Text(
              text =
                buildString {
                  append("Project Usage: ${projectUsageSummary.combinedReportedOrEstimatedTokens} tok")
                  projectUsageSummary.estimatedTotalCostUsd?.let {
                    append(String.format(Locale.US, " · $%.4f Est.", it))
                  }
                },
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
              fontWeight = FontWeight.Medium,
            )
          }
          lastTokenUsageRecord?.let { rec ->
            val lastTok = rec.totalTokens?.let { "$it tok" } ?: "No usage"
            val lastCost =
              rec.estimatedCostUsd?.let { String.format(Locale.US, " · $%.4f est", it) }.orEmpty()
            Text(
              text = "Last turn: $lastTok (${rec.usageSource.displayLabel})$lastCost",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
            )
          }
        }
        OasisButton(
          onClick = { showUsageHistoryDialog = true },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("workspace_ai_history_button"),
        ) {
          Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("History (${projectRequestHistory.size})")
        }
      }
    }

    // 2d. Intelligent Context Budget Governance Strip
    contextBudget?.let { budget ->
      WorkspaceContextBudgetBar(breakdown = budget)
    }

    // 2e. Pending Explicit User Approval Requests (Sensitive Capabilities / Tools)
    pendingApprovals.forEach { approvalReq ->
      PendingSecurityApprovalCard(
        request = approvalReq,
        onApproveOnce = { onApprovePendingAction(approvalReq.id, false) },
        onAllowForProject = { onApprovePendingAction(approvalReq.id, true) },
        onDeny = { onDenyPendingAction(approvalReq.id) },
      )
    }

    if (workflowState.subTab == AiAssistSubTab.WORKFLOW) {
      ProjectWorkflowPanel(
        project = project,
        workflowState = workflowState,
        changeSets = changeSets,
        hasAiModelAvailable = hasValidModel,
        confirmDestructiveActions = confirmDestructiveActions,
        applyingChangeSetId = applyingChangeSetId,
        onPlannerPromptChange = onWorkflowPromptChange,
        onToggleUseExternalAiPlanner = onToggleWorkflowUseExternalAiPlanner,
        onGeneratePlan = onGenerateWorkflowPlan,
        onSelectWorkflowRun = onSelectWorkflowRun,
        onAuthorizeAndRun = onAuthorizeAndRunWorkflow,
        onRunNextTask = onRunNextWorkflowTask,
        onRunSpecificTask = onRunSpecificWorkflowTask,
        onPauseWorkflow = onPauseWorkflow,
        onResumeWorkflow = onResumeWorkflow,
        onCancelWorkflow = onCancelWorkflow,
        onSkipTask = onSkipWorkflowTask,
        onVerifyTask = onVerifyWorkflowTask,
        onDeleteWorkflow = onDeleteWorkflow,
        onDismissBanner = onDismissWorkflowBanner,
        onApplyChangeSet = onApplyChangeSet,
        onRejectChangeSet = onRejectChangeSet,
        onApplySingleFileChange = onApplySingleFileChange,
        onRejectSingleFileChange = onRejectSingleFileChange,
        onOpenFileInManual = onOpenFileInManual,
      )
    } else if (workflowState.subTab == AiAssistSubTab.TEAM) {
      val teamStateFlow =
        remember(teamViewModel) {
          teamViewModel?.uiState
            ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.ui.state.CreateTeamsUiState())
        }
      val teamUiState by teamStateFlow.collectAsStateWithLifecycle()
      val projectSessions =
        remember(teamUiState.sessionsForProject, project.id) {
          teamUiState.sessionsForProject.filter { it.projectId == project.id }
        }
      val latestSession = projectSessions.firstOrNull()
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth().testTag("workspace_ai_team_panel")) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Multi-Model Team Collaboration",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
            Text(
              text =
                teamUiState.selectedTeam?.let {
                  "Active template: ${it.name} (${it.members.size} members)"
                } ?: "Configure Implementer, Debugger, Planner, Tester, Pentester, Polisher & Head.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
          OasisButton(
            onClick = {
              teamViewModel?.bindProject(project.id)
              onOpenCreateTeams()
            },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("workspace_ai_open_teams_button"),
          ) {
            Text("Open Create Teams", fontWeight = FontWeight.SemiBold)
          }
        }
        if (latestSession != null) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Text(
            text =
              "Latest run: ${latestSession.teamName} · ${latestSession.status.label} · ${latestSession.completedTaskCount}/${latestSession.tasks.size} tasks",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
          )
          if (latestSession.pendingConflictCount > 0) {
            Text(
              text = "${latestSession.pendingConflictCount} file conflict(s) require resolution in Create Teams.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusWarning,
            )
          }
          if (latestSession.status.isActiveExecution && teamViewModel != null) {
            Spacer(Modifier.height(OasisSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
              OasisButton(
                onClick = { teamViewModel.pauseActiveSession() },
                style = OasisButtonStyle.Secondary,
              ) {
                Text("Pause Team")
              }
              OasisButton(
                onClick = { teamViewModel.stopActiveSession() },
                style = OasisButtonStyle.Destructive,
              ) {
                Text("Stop All")
              }
            }
          }
        }
      }
    } else {
    // 3. Multi-Conversation Management Bar
    WorkspaceConversationBar(
      projectName = project.name,
      conversations = conversations,
      activeConversation = activeConversation,
      isBusy = isSending,
      onSelectConversation = onSelectConversation,
      onCreateConversation = onCreateConversation,
      onRenameConversation = onRenameConversation,
      onDeleteConversation = onDeleteConversation,
      onCloseConversation = onCloseConversation,
    )

    // 4. Active Conversation Thread
    if (activeConversation != null) {
      if (aiMessages.isEmpty() && !isSending) {
        OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "${activeConversation.title} · Ready",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text =
              "Messages in this conversation connect to your configured external AI model with controlled access to \"${project.name}\". " +
                "All proposed file changes appear in Oasis Change Review before modifying disk files.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
      } else {
        aiMessages.forEach { message ->
          AiConversationMessageCard(message = message)
        }
      }
    }

    // 4b. Live Streaming & Tool Execution Preview Card
    if (isSending) {
      LiveGenerationCard(
        status = generationStatus,
        streamingText = streamingAssistantText,
        toolTraces = liveToolTraces,
      )
    }

    // 5. Workspace Change Sets & Diff Review Section
    val relevantChangeSets =
      remember(changeSets, activeConversation) {
        if (activeConversation == null) changeSets
        else changeSets.filter { it.conversationId == null || it.conversationId == activeConversation.id }
      }
    relevantChangeSets.forEach { changeSet ->
      WorkspaceChangeReviewCard(
        changeSet = changeSet,
        isApplying = applyingChangeSetId == changeSet.id,
        confirmDestructiveActions = confirmDestructiveActions,
        onApplyAll = { force -> onApplyChangeSet(changeSet.id, force) },
        onRejectAll = { onRejectChangeSet(changeSet.id) },
        onApplyFile = { path, force -> onApplySingleFileChange(changeSet.id, path, force) },
        onRejectFile = { path -> onRejectSingleFileChange(changeSet.id, path) },
        onInspectFile = onOpenFileInManual,
      )
    }
    // Keep orphan changeSets visible if another conversation prepared them with pending changes
    val otherChangeSets =
      remember(changeSets, relevantChangeSets, changeSetById) {
        val visibleIds = relevantChangeSets.map { it.id }.toSet()
        changeSets.filter { it.id !in visibleIds }
      }
    if (otherChangeSets.isNotEmpty() && activeConversation != null) {
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = "${otherChangeSets.size} change set(s) prepared in other conversations for this project.",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textMuted,
        )
      }
    }

    // 6. Prompt Composer & Stop-Generation Control
    val canSend = hasValidModel && promptInput.isNotBlank() && !isSending
    val composerBringIntoViewRequester = remember { BringIntoViewRequester() }
    var composerHasFocus by remember { mutableStateOf(false) }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(composerHasFocus, imeBottom) {
      if (composerHasFocus && imeBottom > 0) {
        composerBringIntoViewRequester.bringIntoView()
      }
    }

    OasisSurfacePanel(
      modifier =
        Modifier
          .fillMaxWidth()
          .bringIntoViewRequester(composerBringIntoViewRequester)
          .onFocusChanged { composerHasFocus = it.hasFocus },
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = promptInput,
          onValueChange = onPromptChange,
          placeholder =
            when {
              aiProviders.isEmpty() -> "Configure an AI provider in Providers…"
              routingPolicy.routingMode != ModelRoutingMode.MANUAL && routedCandidate != null ->
                "Send prompt (${routingPolicy.routingMode.shortLabel}: ${routedCandidate.model.displayName})…"
              routingPolicy.routingMode != ModelRoutingMode.MANUAL ->
                activeRoutingDecision?.blockedReason ?: "No eligible routed model available…"
              selectedAiProvider == null -> "Configure an AI provider in Providers…"
              selectedAiModel == null -> "Add a model for ${selectedAiProvider.providerName}…"
              !selectedAiModel.isSupportedForWorkspaceChat -> "Provider protocol unsupported for chat…"
              else -> "Send prompt to ${selectedAiModel.modelDisplayName}…"
            },
          enabled = hasValidModel && !isSending,
          singleLine = false,
          inputTestTag = "workspace_ai_prompt_input",
          modifier = Modifier.weight(1f),
        )
        if (isSending) {
          OasisButton(
            onClick = onStopGeneration,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.testTag("workspace_ai_stop_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.StopCircle,
              contentDescription = "Stop generation",
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Stop")
          }
        } else {
          OasisButton(
            onClick = onSendPrompt,
            enabled = canSend,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("workspace_ai_send_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.Send,
              contentDescription = "Send prompt",
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }

      if (promptInput.isNotBlank() && !isSending) {
        Spacer(Modifier.height(6.dp))
        OasisButton(
          onClick = onPlanWorkflowFromChatPrompt,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("workspace_ai_plan_from_chat_button"),
        ) {
          Icon(Icons.Outlined.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Plan as Task Workflow")
        }
      }

      if (isSending || generationStatus.phase == ModelGenerationPhase.STOPPED) {
        Spacer(Modifier.height(6.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (isSending) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              strokeWidth = 2.dp,
              color = colors.textPrimary,
            )
          }
          Text(
            text = generationStatus.detail ?: generationStatus.phase.label,
            style = MaterialTheme.typography.labelSmall,
            color =
              if (generationStatus.phase == ModelGenerationPhase.STOPPED) colors.statusWarning
              else colors.textMuted,
            modifier = Modifier.testTag("workspace_ai_generation_status_label"),
          )
        }
      }
    }
    }
  }

  if (showAttachFilesDialog) {
    AttachContextFilesDialog(
      files = nonDirFiles,
      selectedPaths = attachedContextPaths,
      onTogglePath = onToggleAttachedPath,
      onDismiss = { showAttachFilesDialog = false },
    )
  }

  if (showUsageHistoryDialog) {
    val filteredProjectHistory =
      remember(projectRequestHistory, dialogStatusFilter) {
        if (dialogStatusFilter == null) projectRequestHistory
        else projectRequestHistory.filter { it.status == dialogStatusFilter }
      }
    OasisModalDialog(
      onDismissRequest = { showUsageHistoryDialog = false },
      title = "${project.name} · Usage & History",
      modifier = Modifier.testTag("workspace_ai_usage_dialog"),
    ) {
      UsageAndHistoryPanel(
        usageSummary = projectUsageSummary,
        historyRecords = filteredProjectHistory,
        showProjectFilter = false,
        selectedStatusFilter = dialogStatusFilter,
        confirmDestructiveActions = confirmDestructiveActions,
        onSelectStatusFilter = { dialogStatusFilter = it },
        onClearHistory = onClearProjectHistory,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisButton(
        onClick = { showUsageHistoryDialog = false },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("workspace_ai_usage_dialog_close"),
      ) {
        Text("Close")
      }
    }
  }

  if (showSkillsDialog) {
    val enabledSkills = remember(installedSkills) { installedSkills.filter { it.enabled } }
    OasisModalDialog(
      onDismissRequest = { showSkillsDialog = false },
      title = "Workspace Agent Skills",
      modifier = Modifier.testTag("workspace_ai_skills_dialog"),
    ) {
      if (enabledSkills.isEmpty()) {
        OasisEmptyState(
          icon = Icons.Outlined.AutoStories,
          title = "No enabled skills installed",
          description = "Install or author Open Agent Skills in Universal Skills to equip workspace prompts.",
          actionLabel = "Open Universal Skills",
          onActionClick = {
            showSkillsDialog = false
            onOpenSkills()
          },
          actionTestTag = "workspace_ai_open_skills_library_button",
        )
      } else {
        Column(
          modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          Text(
            text = "Tap a skill to activate for this prompt, or pin it to '${project.name}'.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          enabledSkills.forEach { skill ->
            val inSession = skill.id in selectedWorkspaceSkillIds
            val inProject = skill.id in projectAssignedSkillIds
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OasisPillChip(
                label = "${skill.slug}${if (skill.isGlobalDefault) " (Global)" else ""}",
                selected = inSession || inProject || skill.isGlobalDefault,
                onClick = { onToggleWorkspaceSkill(skill.id) },
                modifier = Modifier.weight(1f).testTag("workspace_skill_toggle_${skill.slug}"),
              )
              OasisPillChip(
                label = if (inProject) "Pinned" else "Pin",
                selected = inProject,
                onClick = { onToggleProjectSkill(skill.id) },
                modifier = Modifier.testTag("workspace_skill_pin_${skill.slug}"),
              )
            }
          }
        }
        Spacer(Modifier.height(OasisSpacing.sm))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = {
              showSkillsDialog = false
              onOpenSkills()
            },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.weight(1f).testTag("workspace_ai_open_skills_library_button"),
          ) {
            Text("Manage Skills")
          }
          OasisButton(
            onClick = { showSkillsDialog = false },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f),
          ) {
            Text("Done")
          }
        }
      }
    }
  }
}

@Composable
private fun CapabilityStatusTag(
  label: String,
  highlighted: Boolean,
  testTag: String,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.xs)
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    color = if (highlighted) colors.textPrimary else colors.statusWarning,
    modifier =
      Modifier
        .clip(shape)
        .background(if (highlighted) colors.surfaceInteractive else colors.statusWarningSurface, shape)
        .border(
          1.dp,
          if (highlighted) colors.borderSubtle else colors.statusWarning,
          shape,
        )
        .padding(horizontal = 8.dp, vertical = 3.dp)
        .testTag(testTag),
  )
}

@Composable
private fun LiveGenerationCard(
  status: ModelGenerationStatus,
  streamingText: String,
  toolTraces: List<WorkspaceToolTrace>,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("workspace_ai_live_response_card"),
    borderColor = colors.borderStrong,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CircularProgressIndicator(
        modifier = Modifier.size(15.dp),
        strokeWidth = 2.dp,
        color = colors.textPrimary,
      )
      Text(
        text =
          buildString {
            append(status.phase.label)
            if (!status.activeToolName.isNullOrBlank()) {
              append(" · ${status.activeToolName}")
            }
          },
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = colors.textPrimary,
      )
    }

    if (toolTraces.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      ToolTraceStrip(
        traces = toolTraces,
        testTag = "workspace_ai_live_tool_traces",
      )
    }

    if (streamingText.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = streamingText,
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
        modifier = Modifier.testTag("workspace_ai_streaming_text"),
      )
    }
  }
}

@Composable
private fun ToolTraceStrip(
  traces: List<WorkspaceToolTrace>,
  testTag: String,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.xs)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(colors.codeSurface, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .padding(OasisSpacing.xs)
        .testTag(testTag),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.Build,
        contentDescription = null,
        tint = colors.textMuted,
        modifier = Modifier.size(13.dp),
      )
      Text(
        text = "Workspace Tool Activity (${traces.size})",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = colors.textSecondary,
      )
    }
    traces.forEach { trace ->
      val outcomeColor =
        when (trace.outcome) {
          ToolExecutionOutcome.FAILED,
          ToolExecutionOutcome.REJECTED -> colors.statusWarning
          ToolExecutionOutcome.STAGED_CHANGE -> colors.statusSuccess
          else -> colors.textMuted
        }
      Text(
        text = "• ${trace.toolName}${if (trace.argumentsSummary.isNotBlank()) " (${trace.argumentsSummary})" else ""} — ${trace.outcome.label}: ${trace.summary}",
        style = OasisCodeTypography.codeSmall,
        color = outcomeColor,
      )
    }
  }
}

@Composable
private fun AiConversationMessageCard(message: ProjectAiMessage) {
  val colors = OasisTheme.colors
  if (message.role == ProjectAiRole.SYSTEM) {
    val pillShape = RoundedCornerShape(OasisRadii.xs)
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(pillShape)
          .background(colors.surfaceInteractive, pillShape)
          .border(1.dp, colors.borderSubtle, pillShape)
          .padding(horizontal = 10.dp, vertical = 6.dp)
          .testTag("ai_message_${message.id}"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.Info,
        contentDescription = null,
        tint = colors.textMuted,
        modifier = Modifier.size(14.dp),
      )
      Text(
        text = message.content,
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
      )
    }
    return
  }

  val isUser = message.role == ProjectAiRole.USER
  val borderColor =
    when {
      message.isError -> colors.statusError
      isUser -> colors.borderStrong
      else -> colors.borderSubtle
    }

  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("ai_message_${message.id}"),
    borderColor = borderColor,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (message.isError) {
          Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = colors.statusError,
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text =
            when {
              isUser -> "You"
              message.isError -> "Provider Error"
              else ->
                listOfNotNull(message.providerName, message.modelId)
                  .joinToString(" · ")
                  .ifBlank { "External Model" }
            },
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = if (message.isError) colors.statusError else colors.textPrimary,
        )
      }
      Text(
        text = formatRelativeTimestamp(message.createdAtEpochMs),
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }

    if (!message.capabilityNotice.isNullOrBlank()) {
      Spacer(Modifier.height(6.dp))
      val warnShape = RoundedCornerShape(OasisRadii.xs)
      Text(
        text = message.capabilityNotice,
        style = MaterialTheme.typography.labelSmall,
        color = colors.statusWarning,
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(warnShape)
            .background(colors.statusWarningSurface, warnShape)
            .border(1.dp, colors.statusWarning, warnShape)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("ai_message_capability_notice_${message.id}"),
      )
    }

    if (message.toolTraces.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      ToolTraceStrip(
        traces = message.toolTraces,
        testTag = "ai_message_tool_traces_${message.id}",
      )
    }

    Spacer(Modifier.height(6.dp))

    Text(
      text = message.content,
      style = MaterialTheme.typography.bodyMedium,
      color = if (message.isError) colors.statusError else colors.textSecondary,
    )

    if (!message.changeSetId.isNullOrBlank() && message.proposedFiles.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      val badgeShape = RoundedCornerShape(OasisRadii.xs)
      Text(
        text = "Prepared change set for ${message.proposedFiles.size} file(s) below for review.",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textPrimary,
        modifier =
          Modifier
            .clip(badgeShape)
            .background(colors.surfaceInteractive, badgeShape)
            .border(1.dp, colors.borderSubtle, badgeShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun AttachContextFilesDialog(
  files: List<ProjectFile>,
  selectedPaths: Set<String>,
  onTogglePath: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Include Files in AI Context",
    modifier = Modifier.testTag("ai_attach_context_dialog"),
  ) {
    if (files.isEmpty()) {
      Text(
        text = "No files in this project yet.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    } else {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        files.forEach { file ->
          val selected = file.path in selectedPaths
          OasisPillChip(
            label = file.path,
            selected = selected,
            onClick = { onTogglePath(file.path) },
            modifier = Modifier.fillMaxWidth().testTag("ai_context_file_${file.path}"),
          )
        }
      }
    }
    Spacer(Modifier.height(OasisSpacing.md))
    OasisButton(
      onClick = onDismiss,
      style = OasisButtonStyle.Primary,
      modifier = Modifier.fillMaxWidth().testTag("ai_attach_done_button"),
    ) {
      Text("Done", fontWeight = FontWeight.SemiBold)
    }
  }
}
