package com.example.ui.components.security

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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.Project
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.TokenCountSource
import com.example.domain.model.VaultCredentialSummary
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSearchField
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.components.providers.SmallMetaBadge
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

enum class SecurityHubTab(val label: String) {
  PERMISSIONS("Permissions"),
  CREDENTIALS("Credentials"),
  AUDIT_LOG("Audit Log"),
}

private enum class AuditOutcomeFilter(val label: String) {
  ALL("All"),
  BLOCKED_OR_DENIED("Denied / Blocked"),
  APPROVED("Approved"),
  COMPLETED("Completed"),
}

private data class ProjectScopeOption(
  val projectId: String?,
  val label: String,
)

@Composable
fun SecurityPermissionsAndVaultSection(
  grants: List<ScopedPermissionGrant>,
  credentials: List<VaultCredentialSummary>,
  auditLogs: List<SecurityAuditEvent>,
  projects: List<Project>,
  vaultBackingLabel: String,
  isBusy: Boolean,
  confirmDestructiveActions: Boolean,
  onGrantOrUpdatePermission: (
    principalType: CallerPrincipalType,
    principalId: String,
    capability: OasisCapability,
    scopeProjectId: String?,
    level: PermissionDecisionLevel,
    note: String,
  ) -> Unit,
  onRevokePermission: (String) -> Unit,
  onRefreshCredentials: () -> Unit,
  onRotateCredential: (VaultCredentialSummary, String) -> Unit,
  onDeleteCredential: (VaultCredentialSummary) -> Unit,
  onClearAuditLogs: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var activeTab by remember { mutableStateOf(SecurityHubTab.PERMISSIONS) }
  var showAddRuleDialog by remember { mutableStateOf(false) }
  var pendingRevokeGrant by remember { mutableStateOf<ScopedPermissionGrant?>(null) }
  var pendingRotateCredential by remember { mutableStateOf<VaultCredentialSummary?>(null) }
  var pendingDeleteCredential by remember { mutableStateOf<VaultCredentialSummary?>(null) }
  var showClearAuditDialog by remember { mutableStateOf(false) }

  val projectNames = remember(projects) { projects.associate { it.id to it.name } }

  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth().testTag("settings_security_hub"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Outlined.AdminPanelSettings,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(20.dp),
        )
        Column {
          Text(
            text = "Security, Permissions & Credentials",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
          )
          Text(
            text = "Scoped authorization across AI models, exports, deployments & vault secrets.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.sm))

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisPillChip(
        label = "Permissions (${grants.size})",
        selected = activeTab == SecurityHubTab.PERMISSIONS,
        leadingIcon = Icons.Outlined.Shield,
        onClick = { activeTab = SecurityHubTab.PERMISSIONS },
        modifier = Modifier.testTag("security_tab_permissions"),
      )
      OasisPillChip(
        label = "Credentials (${credentials.size})",
        selected = activeTab == SecurityHubTab.CREDENTIALS,
        leadingIcon = Icons.Outlined.Key,
        onClick = {
          activeTab = SecurityHubTab.CREDENTIALS
          onRefreshCredentials()
        },
        modifier = Modifier.testTag("security_tab_credentials"),
      )
      OasisPillChip(
        label = "Audit Log (${auditLogs.size})",
        selected = activeTab == SecurityHubTab.AUDIT_LOG,
        leadingIcon = Icons.Outlined.History,
        onClick = { activeTab = SecurityHubTab.AUDIT_LOG },
        modifier = Modifier.testTag("security_tab_audit"),
      )
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.sm))

    when (activeTab) {
      SecurityHubTab.PERMISSIONS -> {
        PermissionsTabContent(
          grants = grants,
          projectNames = projectNames,
          isBusy = isBusy,
          onOpenAddRule = { showAddRuleDialog = true },
          onRequestRevoke = { grant ->
            if (confirmDestructiveActions) {
              pendingRevokeGrant = grant
            } else {
              onRevokePermission(grant.id)
            }
          },
          onQuickToggleDeny = { grant ->
            val nextLevel =
              if (grant.level == PermissionDecisionLevel.DENY) PermissionDecisionLevel.ALLOW
              else PermissionDecisionLevel.DENY
            onGrantOrUpdatePermission(
              grant.principalType,
              grant.principalId,
              grant.capability,
              grant.scopeProjectId,
              nextLevel,
              grant.note,
            )
          },
        )
      }

      SecurityHubTab.CREDENTIALS -> {
        CredentialsTabContent(
          credentials = credentials,
          vaultBackingLabel = vaultBackingLabel,
          isBusy = isBusy,
          onRefresh = onRefreshCredentials,
          onRequestRotate = { pendingRotateCredential = it },
          onRequestDelete = { item ->
            if (confirmDestructiveActions) {
              pendingDeleteCredential = item
            } else {
              onDeleteCredential(item)
            }
          },
        )
      }

      SecurityHubTab.AUDIT_LOG -> {
        AuditLogTabContent(
          auditLogs = auditLogs,
          projects = projects,
          projectNames = projectNames,
          onRequestClear = {
            if (confirmDestructiveActions) {
              showClearAuditDialog = true
            } else {
              onClearAuditLogs()
            }
          },
        )
      }
    }
  }

  if (showAddRuleDialog) {
    AddPermissionRuleDialog(
      projects = projects,
      onDismiss = { showAddRuleDialog = false },
      onSave = { principalType, principalId, capability, projectId, level, note ->
        onGrantOrUpdatePermission(principalType, principalId, capability, projectId, level, note)
        showAddRuleDialog = false
      },
    )
  }

  pendingRevokeGrant?.let { grant ->
    val scopeDesc =
      grant.scopeProjectId?.let { projectNames[it] ?: it } ?: "Global"
    OasisConfirmationDialog(
      title = "Revoke Scoped Permission?",
      message =
        "Revoke ${grant.capability.label} (${grant.level.label}) for ${grant.principalType.label} in $scopeDesc? " +
          "Active operations using this grant will stop immediately.",
      confirmLabel = "Revoke",
      destructive = true,
      onConfirm = {
        onRevokePermission(grant.id)
        pendingRevokeGrant = null
      },
      onDismiss = { pendingRevokeGrant = null },
    )
  }

  pendingRotateCredential?.let { summary ->
    RotateCredentialDialog(
      summary = summary,
      onDismiss = { pendingRotateCredential = null },
      onConfirmRotate = { newSecret ->
        onRotateCredential(summary, newSecret)
        pendingRotateCredential = null
      },
    )
  }

  pendingDeleteCredential?.let { summary ->
    OasisConfirmationDialog(
      title = "Remove Stored Credential?",
      message =
        "Delete \"${summary.label}\" from $vaultBackingLabel? Integrations depending on this secret will require re-entry.",
      confirmLabel = "Delete",
      destructive = true,
      onConfirm = {
        onDeleteCredential(summary)
        pendingDeleteCredential = null
      },
      onDismiss = { pendingDeleteCredential = null },
    )
  }

  if (showClearAuditDialog) {
    OasisConfirmationDialog(
      title = "Clear Security Audit Log?",
      message = "Remove all locally persisted security audit entries? Permission grants and vault credentials are unaffected.",
      confirmLabel = "Clear Log",
      destructive = true,
      onConfirm = {
        onClearAuditLogs()
        showClearAuditDialog = false
      },
      onDismiss = { showClearAuditDialog = false },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsTabContent(
  grants: List<ScopedPermissionGrant>,
  projectNames: Map<String, String>,
  isBusy: Boolean,
  onOpenAddRule: () -> Unit,
  onRequestRevoke: (ScopedPermissionGrant) -> Unit,
  onQuickToggleDeny: (ScopedPermissionGrant) -> Unit,
) {
  val colors = OasisTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Default policy isolates projects & denies sensitive MCP/Device/Secret tools unless scoped.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      )
      OasisButton(
        onClick = onOpenAddRule,
        enabled = !isBusy,
        style = OasisButtonStyle.Primary,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.testTag("security_add_rule_button"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Add Rule")
      }
    }

    if (grants.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.VerifiedUser,
        title = "Strict Default Policy Active",
        description =
          "No custom scoped overrides configured yet. Standard workspace rules isolate each project and require approval for sensitive capabilities.",
      )
    } else {
      grants.forEach { grant ->
        val cardShape = RoundedCornerShape(OasisRadii.md)
        val scopeLabel =
          grant.scopeProjectId?.let { "Project: ${projectNames[it] ?: it}" } ?: "Global Scope"
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(colors.surfaceSecondary, cardShape)
              .border(
                1.dp,
                if (grant.level == PermissionDecisionLevel.DENY) colors.statusWarning else colors.borderSubtle,
                cardShape,
              )
              .padding(OasisSpacing.sm)
              .testTag("security_grant_card_${grant.id}"),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = grant.capability.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Text(
                text = "${grant.principalType.label} (${grant.principalId})",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
            SecurityStatusBadge(
              label = grant.level.label,
              highlighted = grant.level == PermissionDecisionLevel.ALLOW,
              warn = grant.level == PermissionDecisionLevel.DENY,
            )
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SmallMetaBadge(label = scopeLabel)
            grant.scopeIntegrationId?.let { SmallMetaBadge(label = "Integration: $it") }
          }

          if (grant.note.isNotBlank()) {
            Text(
              text = grant.note,
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
          ) {
            OasisButton(
              onClick = { onQuickToggleDeny(grant) },
              style = OasisButtonStyle.Secondary,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("security_grant_toggle_${grant.id}"),
            ) {
              Text(if (grant.level == PermissionDecisionLevel.DENY) "Switch to Allow" else "Set Deny")
            }
            OasisButton(
              onClick = { onRequestRevoke(grant) },
              style = OasisButtonStyle.Destructive,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("security_grant_revoke_${grant.id}"),
            ) {
              Text("Revoke")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CredentialsTabContent(
  credentials: List<VaultCredentialSummary>,
  vaultBackingLabel: String,
  isBusy: Boolean,
  onRefresh: () -> Unit,
  onRequestRotate: (VaultCredentialSummary) -> Unit,
  onRequestDelete: (VaultCredentialSummary) -> Unit,
) {
  val colors = OasisTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = vaultBackingLabel,
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Text(
          text = "All keys and tokens are masked; plaintext secrets never enter UI lists, AI prompts, or logs.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
      OasisIconButton(
        onClick = onRefresh,
        icon = Icons.Outlined.Refresh,
        contentDescription = "Refresh credential inventory",
        enabled = !isBusy,
        modifier = Modifier.testTag("security_refresh_credentials_button"),
      )
    }

    if (credentials.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.Lock,
        title = "No Vault Secrets Stored",
        description = "API keys, GitHub tokens, hosting tokens, and secret environment variables will appear here masked.",
      )
    } else {
      credentials.forEach { item ->
        val cardShape = RoundedCornerShape(OasisRadii.md)
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(colors.surfaceSecondary, cardShape)
              .border(1.dp, colors.borderSubtle, cardShape)
              .padding(OasisSpacing.sm)
              .testTag("security_credential_card_${item.credentialId}"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = item.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
            }
            SmallMetaBadge(label = item.category.label)
          }

          Text(
            text = "Stored Secret: ${item.maskedPreview} · Updated ${formatRelativeTimestamp(item.updatedAtEpochMs)}",
            style = OasisCodeTypography.codeSmall,
            color = colors.textMuted,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
          ) {
            if (item.rotatable) {
              OasisButton(
                onClick = { onRequestRotate(item) },
                enabled = !isBusy,
                style = OasisButtonStyle.Secondary,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("security_credential_rotate_${item.credentialId}"),
              ) {
                Text("Rotate")
              }
            }
            OasisButton(
              onClick = { onRequestDelete(item) },
              enabled = !isBusy,
              style = OasisButtonStyle.Destructive,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("security_credential_delete_${item.credentialId}"),
            ) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Delete")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AuditLogTabContent(
  auditLogs: List<SecurityAuditEvent>,
  projects: List<Project>,
  projectNames: Map<String, String>,
  onRequestClear: () -> Unit,
) {
  val colors = OasisTheme.colors
  var selectedProjectFilter by remember { mutableStateOf<String?>(null) }
  var outcomeFilter by remember { mutableStateOf(AuditOutcomeFilter.ALL) }
  var searchQuery by remember { mutableStateOf("") }

  val scopeOptions = remember(projects) {
    listOf(ProjectScopeOption(null, "All Projects")) +
      projects.map { ProjectScopeOption(it.id, it.name) }
  }
  val activeScopeOption =
    scopeOptions.firstOrNull { it.projectId == selectedProjectFilter } ?: scopeOptions.first()

  val filteredLogs =
    remember(auditLogs, selectedProjectFilter, outcomeFilter, searchQuery) {
      val q = searchQuery.trim().lowercase()
      auditLogs.filter { event ->
        val projectOk = selectedProjectFilter == null || event.projectId == selectedProjectFilter
        val outcomeOk =
          when (outcomeFilter) {
            AuditOutcomeFilter.ALL -> true
            AuditOutcomeFilter.BLOCKED_OR_DENIED ->
              event.outcome == AuditOutcome.DENIED ||
                event.outcome == AuditOutcome.BLOCKED ||
                event.outcome == AuditOutcome.APPROVAL_DENIED
            AuditOutcomeFilter.APPROVED ->
              event.outcome == AuditOutcome.ALLOWED || event.outcome == AuditOutcome.APPROVAL_GRANTED
            AuditOutcomeFilter.COMPLETED ->
              event.outcome == AuditOutcome.COMPLETED || event.outcome == AuditOutcome.STARTED
          }
        val queryOk =
          q.isEmpty() ||
            event.summary.lowercase().contains(q) ||
            event.details.lowercase().contains(q) ||
            event.principalDisplayName.lowercase().contains(q) ||
            (event.toolName?.lowercase()?.contains(q) == true) ||
            event.eventType.label.lowercase().contains(q)
        projectOk && outcomeOk && queryOk
      }
    }

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
    OasisSearchField(
      query = searchQuery,
      onQueryChange = { searchQuery = it },
      placeholder = "Filter audit logs by action, principal, or tool…",
      inputTestTag = "security_audit_search_input",
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisDropdownSelector(
        label = "Project Filter",
        selectedOption = activeScopeOption,
        options = scopeOptions,
        optionLabel = { it.label },
        onSelectOption = { selectedProjectFilter = it.projectId },
        modifier = Modifier.weight(1f).testTag("security_audit_project_filter"),
      )
      if (auditLogs.isNotEmpty()) {
        OasisIconButton(
          onClick = onRequestClear,
          icon = Icons.Outlined.DeleteSweep,
          contentDescription = "Clear security audit logs",
          modifier = Modifier.testTag("security_audit_clear_button"),
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      AuditOutcomeFilter.entries.forEach { filter ->
        OasisPillChip(
          label = filter.label,
          selected = outcomeFilter == filter,
          onClick = { outcomeFilter = filter },
          modifier = Modifier.testTag("security_audit_outcome_${filter.name.lowercase()}"),
        )
      }
    }

    if (filteredLogs.isEmpty()) {
      OasisEmptyState(
        icon = Icons.Outlined.History,
        title = "No Matching Audit Events",
        description =
          if (auditLogs.isEmpty()) "Permission checks, tool executions, secret protections, and integration events are recorded here."
          else "No audit events match the selected filters.",
      )
    } else {
      filteredLogs.take(40).forEach { event ->
        val cardShape = RoundedCornerShape(OasisRadii.sm)
        val isWarn =
          event.outcome == AuditOutcome.DENIED ||
            event.outcome == AuditOutcome.BLOCKED ||
            event.outcome == AuditOutcome.FAILED ||
            event.outcome == AuditOutcome.CANCELLED ||
            event.outcome == AuditOutcome.APPROVAL_DENIED
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(if (isWarn) colors.statusWarningSurface else colors.surfaceSecondary, cardShape)
              .border(1.dp, if (isWarn) colors.statusWarning else colors.borderSubtle, cardShape)
              .padding(OasisSpacing.xs)
              .testTag("security_audit_event_${event.id}"),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "${event.eventType.label} · ${event.outcome.label}",
              style = MaterialTheme.typography.labelMedium,
              color = if (isWarn) colors.statusWarning else colors.textPrimary,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = formatRelativeTimestamp(event.timestampEpochMs),
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
            )
          }
          Text(
            text = event.summary,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
          val metaParts =
            listOfNotNull(
              "Actor: ${event.principalDisplayName}",
              event.projectId?.let { "Project: ${projectNames[it] ?: it}" },
              event.capability?.let { "Cap: ${it.label}" },
              event.toolName?.let { "Tool: $it" },
            )
          Text(
            text = metaParts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
          if (event.details.isNotBlank()) {
            Text(
              text = event.details,
              style = OasisCodeTypography.codeSmall,
              color = colors.textMuted,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AddPermissionRuleDialog(
  projects: List<Project>,
  onDismiss: () -> Unit,
  onSave: (
    principalType: CallerPrincipalType,
    principalId: String,
    capability: OasisCapability,
    scopeProjectId: String?,
    level: PermissionDecisionLevel,
    note: String,
  ) -> Unit,
) {
  var principalType by remember { mutableStateOf(CallerPrincipalType.AI_MODEL) }
  var principalId by remember { mutableStateOf("*") }
  var capability by remember { mutableStateOf(OasisCapability.MODIFY_PROJECT_FILES) }
  var selectedProjectId by remember { mutableStateOf<String?>(null) }
  var decisionLevel by remember { mutableStateOf(PermissionDecisionLevel.ALLOW) }
  var note by remember { mutableStateOf("") }

  val projectOptions = remember(projects) {
    listOf(ProjectScopeOption(null, "Global (All Projects)")) +
      projects.map { ProjectScopeOption(it.id, it.name) }
  }
  val activeProjectOption =
    projectOptions.firstOrNull { it.projectId == selectedProjectId } ?: projectOptions.first()

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Configure Scoped Permission",
    modifier = Modifier.testTag("security_add_rule_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
      OasisDropdownSelector(
        label = "Principal Type",
        selectedOption = principalType,
        options = CallerPrincipalType.entries,
        optionLabel = { it.label },
        onSelectOption = { principalType = it },
        modifier = Modifier.testTag("security_rule_principal_type"),
      )

      OasisTextField(
        value = principalId,
        onValueChange = { principalId = it },
        label = "Principal ID (* = Any)",
        placeholder = "* or model/server ID",
        inputTestTag = "security_rule_principal_id",
      )

      OasisDropdownSelector(
        label = "Capability",
        selectedOption = capability,
        options = OasisCapability.entries,
        optionLabel = { it.label },
        onSelectOption = { capability = it },
        modifier = Modifier.testTag("security_rule_capability"),
      )

      OasisDropdownSelector(
        label = "Project Scope",
        selectedOption = activeProjectOption,
        options = projectOptions,
        optionLabel = { it.label },
        onSelectOption = { selectedProjectId = it.projectId },
        modifier = Modifier.testTag("security_rule_project_scope"),
      )

      OasisDropdownSelector(
        label = "Decision Policy",
        selectedOption = decisionLevel,
        options = PermissionDecisionLevel.entries,
        optionLabel = { it.label },
        onSelectOption = { decisionLevel = it },
        modifier = Modifier.testTag("security_rule_decision_level"),
      )

      OasisTextField(
        value = note,
        onValueChange = { note = it },
        label = "Reason / Note (Optional)",
        placeholder = "e.g., Allow edits only inside this app",
        inputTestTag = "security_rule_note",
      )

      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = onDismiss,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("security_rule_cancel"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = {
            onSave(principalType, principalId.ifBlank { "*" }, capability, selectedProjectId, decisionLevel, note)
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("security_rule_save"),
        ) {
          Text("Save Rule")
        }
      }
    }
  }
}

@Composable
private fun RotateCredentialDialog(
  summary: VaultCredentialSummary,
  onDismiss: () -> Unit,
  onConfirmRotate: (String) -> Unit,
) {
  var replacementSecret by remember { mutableStateOf("") }
  val isValid = replacementSecret.trim().isNotEmpty()

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Rotate ${summary.category.label}",
    modifier = Modifier.testTag("security_rotate_credential_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
      Text(
        text = "Enter replacement secret for \"${summary.label}\". Current secret (${summary.maskedPreview}) will be overwritten inside encrypted storage.",
        style = MaterialTheme.typography.bodySmall,
        color = OasisTheme.colors.textSecondary,
      )
      OasisTextField(
        value = replacementSecret,
        onValueChange = { replacementSecret = it },
        label = "New Credential Value",
        placeholder = "Paste new API key or secret token",
        visualTransformation = PasswordVisualTransformation(),
        inputTestTag = "security_rotate_secret_input",
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(
          onClick = onDismiss,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("security_rotate_cancel"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = { onConfirmRotate(replacementSecret) },
          enabled = isValid,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("security_rotate_confirm"),
        ) {
          Text("Update Vault")
        }
      }
    }
  }
}

/**
 * Inline Context Budget Governance Strip rendered inside Workspace AI Assist.
 * Displays active model limit, Est. vs Exact source, utilization meter, compression indicators,
 * and opens a full itemized breakdown dialog on tap.
 */
@Composable
fun WorkspaceContextBudgetBar(
  breakdown: ContextBudgetBreakdown,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var showDetailsDialog by remember { mutableStateOf(false) }

  val shape = RoundedCornerShape(OasisRadii.md)
  val borderColor =
    when {
      breakdown.exceedsLimit -> colors.statusError
      breakdown.utilizationFraction >= 0.85f || breakdown.compressionApplied -> colors.statusWarning
      else -> colors.borderSubtle
    }
  val bgColor =
    when {
      breakdown.exceedsLimit -> colors.statusWarningSurface
      else -> colors.surfaceSecondary
    }
  val barTint =
    when {
      breakdown.exceedsLimit -> colors.statusError
      breakdown.utilizationFraction >= 0.85f -> colors.statusWarning
      else -> colors.textPrimary
    }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(shape)
        .background(bgColor, shape)
        .border(1.dp, borderColor, shape)
        .clickable(role = Role.Button, onClick = { showDetailsDialog = true })
        .padding(horizontal = OasisSpacing.sm, vertical = 8.dp)
        .testTag("workspace_ai_context_budget_bar"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector =
            when {
              breakdown.exceedsLimit -> Icons.Outlined.WarningAmber
              breakdown.compressionApplied -> Icons.Outlined.Compress
              else -> Icons.Outlined.Shield
            },
          contentDescription = null,
          tint = barTint,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text =
            "Context Budget: ${breakdown.formattedInput} in + ${breakdown.formattedReserved} out / ${breakdown.formattedLimit}",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SmallMetaBadge(
          label =
            if (breakdown.tokenCountSource == TokenCountSource.EXACT_PROVIDER) "Exact"
            else "Est.",
          highlighted = breakdown.tokenCountSource == TokenCountSource.EXACT_PROVIDER,
        )
        if (breakdown.compressionApplied) {
          SecurityStatusBadge(label = "Compressed", warn = true)
        }
      }
    }

    LinearProgressIndicator(
      progress = { breakdown.utilizationFraction.coerceIn(0f, 1f) },
      modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
      color = barTint,
      trackColor = colors.surfaceElevated,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text =
          when {
            breakdown.exceedsLimit ->
              "Blocked: input + reserves exceed ${breakdown.formattedLimit} limit (${breakdown.contextLimitSourceLabel})."
            !breakdown.compressionSummary.isNullOrBlank() ->
              breakdown.compressionSummary
            else ->
              "Remaining: ${breakdown.formattedRemaining} · ${breakdown.contextLimitSourceLabel}"
          },
        style = MaterialTheme.typography.labelSmall,
        color = if (breakdown.exceedsLimit) colors.statusError else colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      )
      Text(
        text = "Breakdown",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }

  if (showDetailsDialog) {
    ContextBudgetBreakdownModal(
      breakdown = breakdown,
      onDismiss = { showDetailsDialog = false },
    )
  }
}

@Composable
fun ContextBudgetBreakdownModal(
  breakdown: ContextBudgetBreakdown,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Context Budget Breakdown",
    modifier = Modifier.testTag("workspace_ai_context_budget_modal"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "${breakdown.modelDisplayName} (${breakdown.modelId.ifBlank { "default" }})",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Text(
        text =
          "Limit: ${breakdown.modelContextLimit} tokens (${breakdown.contextLimitSourceLabel}) · " +
            "Counting: ${breakdown.tokenCountSource.label}",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )

      HorizontalDivider(color = colors.divider)

      BudgetMetricLine("System Instructions", breakdown.systemInstructionsTokens)
      BudgetMetricLine("Project Metadata & Rules", breakdown.projectInstructionsTokens)
      BudgetMetricLine("Sanitized File Tree", breakdown.fileTreeTokens)
      BudgetMetricLine(
        "Attached & Manifest Files (${breakdown.includedFilePaths.size})",
        breakdown.attachedAndSourceFilesTokens,
      )
      BudgetMetricLine("Tool Schemas", breakdown.toolSchemasTokens)
      BudgetMetricLine("Live Tool Results", breakdown.toolResultsTokens)
      BudgetMetricLine(
        "Summarized History (${breakdown.summarizedOlderTurnCount} turns)",
        breakdown.summaryTokens,
      )
      BudgetMetricLine("Recent Verbatim Turns", breakdown.recentConversationTokens)
      BudgetMetricLine("Provider Framing Overhead", breakdown.providerOverheadTokens)
      BudgetMetricLine("Reserved Output Completion", breakdown.reservedOutputTokens)
      BudgetMetricLine("Safety Headroom Buffer", breakdown.safetyBufferTokens)

      HorizontalDivider(color = colors.divider)

      BudgetMetricLine("Total Input Tokens", breakdown.totalInputTokens, emphasized = true)
      BudgetMetricLine("Total Required (Input + Reserves)", breakdown.totalRequiredTokens, emphasized = true)
      BudgetMetricLine("Remaining Capacity", breakdown.remainingTokens, emphasized = true)

      if (breakdown.excludedSecretPathsCount > 0) {
        Text(
          text = "Secret Protection: ${breakdown.excludedSecretPathsCount} secret file(s) (.env/keystores) automatically excluded.",
          style = MaterialTheme.typography.labelSmall,
          color = colors.statusSuccess,
        )
      }

      if (!breakdown.compressionSummary.isNullOrBlank()) {
        Text(
          text = "Compression: ${breakdown.compressionSummary}",
          style = MaterialTheme.typography.labelSmall,
          color = colors.statusWarning,
        )
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      OasisButton(
        onClick = onDismiss,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("workspace_ai_context_budget_modal_close"),
      ) {
        Text("Close")
      }
    }
  }
}

@Composable
private fun BudgetMetricLine(
  label: String,
  tokens: Int,
  emphasized: Boolean = false,
) {
  val colors = OasisTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style =
        if (emphasized) MaterialTheme.typography.labelMedium
        else MaterialTheme.typography.bodySmall,
      color = if (emphasized) colors.textPrimary else colors.textSecondary,
      fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = "$tokens tok",
      style = OasisCodeTypography.codeSmall,
      color = colors.textPrimary,
      fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Medium,
    )
  }
}

/**
 * Interactive explicit approval card rendered inside Workspace AI Assist whenever
 * [ToolExecutionGateway] or [PermissionAuthorizationEngine] pauses for user consent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PendingSecurityApprovalCard(
  request: PendingApprovalRequest,
  onApproveOnce: () -> Unit,
  onAllowForProject: () -> Unit,
  onDeny: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = modifier.fillMaxWidth().testTag("workspace_pending_approval_card_${request.id}"),
    borderColor = colors.statusWarning,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.WarningAmber,
        contentDescription = null,
        tint = colors.statusWarning,
        modifier = Modifier.size(20.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Approval Required · ${request.capability.label}",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Text(
          text = "${request.principal.displayName} (${request.principal.type.label})",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )
      }
    }

    Spacer(Modifier.height(6.dp))
    Text(
      text = request.actionTitle,
      style = MaterialTheme.typography.bodyMedium,
      color = colors.textPrimary,
      fontWeight = FontWeight.Medium,
    )

    if (!request.integrationName.isNullOrBlank() || !request.affectedTarget.isNullOrBlank() || request.mayModifyExternalData) {
      Spacer(Modifier.height(6.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        request.integrationName?.takeIf { it.isNotBlank() }?.let { srv ->
          SmallMetaBadge(label = "MCP Server: $srv", highlighted = true)
        }
        request.affectedTarget?.takeIf { it.isNotBlank() }?.let { target ->
          SmallMetaBadge(label = "Target: $target")
        }
        if (request.mayModifyExternalData) {
          SecurityStatusBadge(label = "May Modify External Data", warn = true)
        }
      }
    }

    if (request.argumentsSummary.isNotBlank()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          buildString {
            request.toolName?.let { append("Tool: $it · ") }
            append(request.argumentsSummary)
          },
        style = OasisCodeTypography.codeSmall,
        color = colors.textSecondary,
      )
    }

    Spacer(Modifier.height(OasisSpacing.sm))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisButton(
        onClick = onApproveOnce,
        style = OasisButtonStyle.Primary,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.testTag("approval_approve_once_${request.id}"),
      ) {
        Text("Approve Once")
      }
      if (!request.projectId.isNullOrBlank()) {
        OasisButton(
          onClick = onAllowForProject,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.testTag("approval_allow_project_${request.id}"),
        ) {
          Text("Allow for Project")
        }
      }
      OasisButton(
        onClick = onDeny,
        style = OasisButtonStyle.Destructive,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.testTag("approval_deny_${request.id}"),
      ) {
        Text("Deny")
      }
    }
  }
}

@Composable
private fun SecurityStatusBadge(
  label: String,
  highlighted: Boolean = false,
  warn: Boolean = false,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.pill)
  val bg =
    when {
      warn -> colors.statusWarningSurface
      highlighted -> colors.chipSelectedBg
      else -> colors.surfaceInteractive
    }
  val fg =
    when {
      warn -> colors.statusWarning
      highlighted -> colors.chipSelectedText
      else -> colors.textSecondary
    }
  val border = if (warn) colors.statusWarning else colors.borderSubtle
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    color = fg,
    fontWeight = if (highlighted || warn) FontWeight.SemiBold else FontWeight.Medium,
    modifier =
      Modifier
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, border, shape)
        .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}
