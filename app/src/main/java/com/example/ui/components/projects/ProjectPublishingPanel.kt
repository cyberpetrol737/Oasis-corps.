package com.example.ui.components.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.ActiveDeploymentStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildStage
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentSafetyReport
import com.example.domain.model.DeploymentStage
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.HostingAccount
import com.example.domain.model.Project
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.ProjectPublishingSupport
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.PwaReadinessReport
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.ReleaseStatus
import com.example.domain.model.SafetyCheckSeverity
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.screens.InfoKeyValueRow
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectPublishingPanel(
  project: Project,
  publishingSupport: ProjectPublishingSupport?,
  publishingConfig: ProjectPublishingConfig?,
  hostingAccounts: List<HostingAccount>,
  githubSession: GitHubAccountSession?,
  envVariables: List<ProjectEnvVariable>,
  deployments: List<DeploymentRecord>,
  activeDeploymentStatus: ActiveDeploymentStatus,
  releases: List<ReleaseRecord>,
  pwaReport: PwaReadinessReport?,
  safetyReport: DeploymentSafetyReport?,
  androidCompatibility: BuildCompatibilityReport?,
  activeBuildStatus: ActiveBuildStatus,
  buildHistory: List<AndroidBuildRecord>,
  isBusy: Boolean,
  onRefreshSafety: () -> Unit,
  onSaveConfig: (ProjectPublishingConfig) -> Unit,
  onConnectHostingAccount: (
    providerKind: PublishingProviderKind,
    label: String,
    apiBaseUrl: String,
    rawToken: String,
  ) -> Unit,
  onDeleteHostingAccount: (String) -> Unit,
  onSaveEnvVariable: (
    environment: DeploymentEnvironment,
    key: String,
    value: String,
    isSecret: Boolean,
  ) -> Unit,
  onDeleteEnvVariable: (String) -> Unit,
  onAuthorizeAndDeployWeb: () -> Unit,
  onCancelDeployment: () -> Unit,
  onCreateAndroidApkRelease: (
    buildRecordId: String?,
    releaseName: String?,
    releaseNotes: String,
  ) -> Unit,
  onRequestZipReleaseExport: (releaseNotes: String) -> Unit,
  onDownloadApk: (preferredBuildId: String?) -> Unit,
  onDeleteReleaseRecord: (String) -> Unit,
  onOpenBuildTab: () -> Unit,
  onOpenGitTab: () -> Unit,
  onOpenFileInEditor: (String) -> Unit,
  onAssistPwaWithAi: () -> Unit,
  onAssistFailureWithAi: (DeploymentRecord) -> Unit,
  onDraftReleaseNotesWithAi: () -> Unit,
  onCopiedToast: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val clipboardManager = LocalClipboardManager.current

  val support =
    publishingSupport
      ?: ProjectPublishingSupport(
        supportedMethods = listOf(PublishingMethod.SOURCE_ARCHIVE_ZIP),
        recommendedMethod = PublishingMethod.SOURCE_ARCHIVE_ZIP,
        supportsWebDeployment = false,
        supportsPwa = false,
        supportsAndroidApk = false,
        supportsZipArchive = true,
        explanation = "Inspecting publishing options for ${project.type.displayName}…",
      )

  val effectiveConfig =
    publishingConfig
      ?: ProjectPublishingConfig(
        projectId = project.id,
        preferredMethod = support.recommendedMethod,
        selectedEnvironment = DeploymentEnvironment.PRODUCTION,
        selectedProviderKind =
          if (support.supportsWebDeployment) PublishingProviderKind.NETLIFY else null,
      )

  val selectedMethod =
    if (effectiveConfig.preferredMethod in support.supportedMethods) {
      effectiveConfig.preferredMethod
    } else {
      support.recommendedMethod
    }
  val selectedEnvironment = effectiveConfig.selectedEnvironment
  val selectedProvider =
    effectiveConfig.selectedProviderKind ?: PublishingProviderKind.NETLIFY

  var targetInput by rememberSaveable(project.id) { mutableStateOf(effectiveConfig.targetSiteOrRepo) }
  var branchInput by rememberSaveable(project.id) { mutableStateOf(effectiveConfig.branchOrChannel) }
  var outputDirInput by rememberSaveable(project.id) { mutableStateOf(effectiveConfig.outputDirectory) }
  var buildCmdInput by rememberSaveable(project.id) { mutableStateOf(effectiveConfig.buildCommand) }

  LaunchedEffect(
    effectiveConfig.targetSiteOrRepo,
    effectiveConfig.branchOrChannel,
    effectiveConfig.outputDirectory,
    effectiveConfig.buildCommand,
  ) {
    targetInput = effectiveConfig.targetSiteOrRepo
    branchInput = effectiveConfig.branchOrChannel
    outputDirInput = effectiveConfig.outputDirectory
    buildCmdInput = effectiveConfig.buildCommand
  }

  val hasDraftConfigEdits =
    targetInput.trim() != effectiveConfig.targetSiteOrRepo ||
      branchInput.trim() != effectiveConfig.branchOrChannel ||
      outputDirInput.trim().ifBlank { "." } != effectiveConfig.outputDirectory ||
      buildCmdInput.trim() != effectiveConfig.buildCommand

  var showConnectAccountDialog by remember { mutableStateOf(false) }
  var showAddEnvDialog by remember { mutableStateOf(false) }

  val verifiedApkBuilds =
    remember(buildHistory) {
      buildHistory.filter { it.stage == BuildStage.SUCCEEDED && it.isVerifiedApk }
    }
  var selectedApkBuildId by rememberSaveable(project.id) {
    mutableStateOf(verifiedApkBuilds.firstOrNull()?.id)
  }
  LaunchedEffect(verifiedApkBuilds) {
    if (selectedApkBuildId == null || verifiedApkBuilds.none { it.id == selectedApkBuildId }) {
      selectedApkBuildId = verifiedApkBuilds.firstOrNull()?.id
    }
  }
  var apkReleaseNameInput by rememberSaveable(project.id) { mutableStateOf("") }
  var apkReleaseNotesInput by rememberSaveable(project.id) { mutableStateOf("") }
  var zipReleaseNotesInput by rememberSaveable(project.id) { mutableStateOf("") }

  Column(
    modifier = modifier.fillMaxWidth().testTag("project_publishing_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // 1. Publishing Method & Compatibility Card
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("publish_method_card"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector =
              when (selectedMethod) {
                PublishingMethod.ANDROID_APK_RELEASE -> Icons.Outlined.Android
                PublishingMethod.PWA_HOSTING -> Icons.Outlined.InstallMobile
                PublishingMethod.WEB_HOSTING -> Icons.Outlined.Public
                PublishingMethod.SOURCE_ARCHIVE_ZIP -> Icons.Outlined.Archive
              },
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Publishing & Distribution",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
        }
        Box(
          modifier =
            Modifier
              .clip(RoundedCornerShape(OasisRadii.pill))
              .background(colors.surfaceElevated)
              .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            text = project.type.displayName,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
        }
      }

      Spacer(Modifier.height(6.dp))
      Text(
        text = support.explanation,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("publish_support_explanation"),
      )

      Spacer(Modifier.height(OasisSpacing.sm))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        support.supportedMethods.forEach { method ->
          OasisPillChip(
            label = method.shortLabel,
            selected = selectedMethod == method,
            onClick = {
              onSaveConfig(
                effectiveConfig.copy(
                  preferredMethod = method,
                  pwaEnabled =
                    method == PublishingMethod.PWA_HOSTING || effectiveConfig.pwaEnabled,
                  outputDirectory = outputDirInput.trim().ifBlank { effectiveConfig.outputDirectory },
                  targetSiteOrRepo = targetInput.trim(),
                  branchOrChannel = branchInput.trim().ifBlank { effectiveConfig.branchOrChannel },
                  buildCommand = buildCmdInput.trim(),
                )
              )
            },
            modifier = Modifier.testTag("publish_method_${method.name.lowercase()}"),
          )
        }
      }
    }

    // 2. Web / PWA Configuration & Scoped Environment Variables
    if (selectedMethod == PublishingMethod.WEB_HOSTING || selectedMethod == PublishingMethod.PWA_HOSTING) {
      val accountsForProvider =
        hostingAccounts.filter { it.providerKind == selectedProvider }
      val activeAccount =
        effectiveConfig.selectedHostingAccountId?.let { id ->
          accountsForProvider.firstOrNull { it.id == id }
        } ?: accountsForProvider.firstOrNull()

      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("publish_web_config_card"),
      ) {
        Text(
          text = "Hosting Provider & Environment",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))

        // Deployment Environment selector
        Text(
          text = "Deployment Environment",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          DeploymentEnvironment.entries.forEach { env ->
            OasisPillChip(
              label = env.displayName,
              selected = selectedEnvironment == env,
              onClick = {
                onSaveConfig(effectiveConfig.copy(selectedEnvironment = env))
              },
              modifier = Modifier.weight(1f).testTag("publish_env_${env.storageKey}"),
            )
          }
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        Text(
          text = "Hosting Provider",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          PublishingProviderKind.entries.forEach { provider ->
            OasisPillChip(
              label = provider.displayName,
              selected = selectedProvider == provider,
              onClick = {
                val matchingAcc =
                  hostingAccounts.firstOrNull { it.providerKind == provider }?.id
                onSaveConfig(
                  effectiveConfig.copy(
                    selectedProviderKind = provider,
                    selectedHostingAccountId = matchingAcc,
                  )
                )
              },
              modifier = Modifier.testTag("publish_provider_${provider.name.lowercase()}"),
            )
          }
        }

        Spacer(Modifier.height(6.dp))
        Text(
          text = selectedProvider.authRequirementSummary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )

        Spacer(Modifier.height(OasisSpacing.sm))
        // Connected accounts for selected provider
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Authentication",
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
            )
            val statusLine =
              when {
                activeAccount != null ->
                  buildString {
                    append(activeAccount.label)
                    if (activeAccount.accountIdentifier.isNotBlank()) {
                      append(" (@${activeAccount.accountIdentifier})")
                    }
                    if (!activeAccount.maskedToken.isNullOrBlank()) {
                      append(" · ${activeAccount.maskedToken}")
                    }
                  }
                selectedProvider == PublishingProviderKind.GITHUB_PAGES && githubSession != null ->
                  "Using GitHub session (@${githubSession.username})"
                else -> "No ${selectedProvider.displayName} account connected yet."
              }
            Text(
              text = statusLine,
              style = MaterialTheme.typography.bodySmall,
              color =
                if (activeAccount != null || (selectedProvider == PublishingProviderKind.GITHUB_PAGES && githubSession != null)) {
                  colors.statusSuccess
                } else {
                  colors.statusWarning
                },
              modifier = Modifier.testTag("publish_account_status"),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OasisButton(
              onClick = { showConnectAccountDialog = true },
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("publish_connect_account_button"),
            ) {
              Icon(Icons.Outlined.VpnKey, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text(if (activeAccount != null) "Reconnect" else "Connect")
            }
            if (activeAccount != null) {
              OasisIconButton(
                onClick = { onDeleteHostingAccount(activeAccount.id) },
                icon = Icons.Outlined.DeleteOutline,
                contentDescription = "Remove hosting account",
                modifier = Modifier.testTag("publish_delete_account_${activeAccount.id}"),
              )
            }
          }
        }

        if (accountsForProvider.size > 1) {
          Spacer(Modifier.height(6.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            accountsForProvider.forEach { acc ->
              OasisPillChip(
                label = acc.label,
                selected = activeAccount?.id == acc.id,
                onClick = {
                  onSaveConfig(effectiveConfig.copy(selectedHostingAccountId = acc.id))
                },
                modifier = Modifier.testTag("publish_select_account_${acc.id}"),
              )
            }
          }
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(OasisSpacing.sm))

        OasisTextField(
          value = targetInput,
          onValueChange = { targetInput = it },
          label = selectedProvider.targetFieldLabel,
          placeholder = selectedProvider.targetPlaceholder,
          inputTestTag = "publish_target_input",
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisTextField(
            value = outputDirInput,
            onValueChange = { outputDirInput = it },
            label = "Publish Directory",
            placeholder = ". or dist",
            inputTestTag = "publish_output_dir_input",
            modifier = Modifier.weight(1f),
          )
          if (selectedProvider == PublishingProviderKind.GITHUB_PAGES ||
            selectedProvider == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER
          ) {
            OasisTextField(
              value = branchInput,
              onValueChange = { branchInput = it },
              label = "Branch / Channel",
              placeholder = "gh-pages",
              inputTestTag = "publish_branch_input",
              modifier = Modifier.weight(1f),
            )
          }
        }
        if (selectedProvider.supportsServerBuildCommand) {
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisTextField(
            value = buildCmdInput,
            onValueChange = { buildCmdInput = it },
            label = "Remote Build Command (Optional)",
            placeholder = "e.g. npm run build",
            inputTestTag = "publish_build_cmd_input",
          )
        }
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisButton(
          onClick = {
            onSaveConfig(
              effectiveConfig.copy(
                targetSiteOrRepo = targetInput.trim(),
                branchOrChannel = branchInput.trim().ifBlank { "gh-pages" },
                outputDirectory = outputDirInput.trim().ifBlank { "." },
                buildCommand = buildCmdInput.trim(),
              )
            )
          },
          enabled = hasDraftConfigEdits && !isBusy,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.fillMaxWidth().testTag("publish_save_config_button"),
        ) {
          Text(if (hasDraftConfigEdits) "Save Publishing Settings" else "Settings Saved")
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(OasisSpacing.sm))

        // Scoped Environment Variables
        val scopedVars = envVariables.filter { it.environment == selectedEnvironment }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "${selectedEnvironment.displayName} Environment Variables (${scopedVars.size})",
              style = MaterialTheme.typography.labelLarge,
              color = colors.textPrimary,
            )
            Text(
              text = "Strictly isolated to ${selectedEnvironment.displayName}. Secret values reside encrypted in Oasis Vault.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
          }
          OasisButton(
            onClick = { showAddEnvDialog = true },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("publish_add_env_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add Var")
          }
        }

        if (scopedVars.isEmpty()) {
          Spacer(Modifier.height(6.dp))
          Text(
            text = "No variables configured for ${selectedEnvironment.displayName}.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.testTag("publish_env_empty"),
          )
        } else {
          Spacer(Modifier.height(OasisSpacing.xs))
          Column(
            modifier = Modifier.testTag("publish_env_vars_section"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            scopedVars.forEach { envVar ->
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(OasisRadii.sm))
                    .background(colors.codeSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("publish_env_item_${envVar.key}"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(
                      text = envVar.key,
                      style = OasisCodeTypography.codeSmall,
                      color = colors.textPrimary,
                    )
                    Box(
                      modifier =
                        Modifier
                          .clip(RoundedCornerShape(OasisRadii.pill))
                          .background(
                            if (envVar.isSecret) colors.statusWarningSurface else colors.surfaceElevated
                          )
                          .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                      Text(
                        text = if (envVar.isSecret) "Secret · Vault" else "Plain",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (envVar.isSecret) colors.statusWarning else colors.textSecondary,
                      )
                    }
                  }
                  Text(
                    text = if (envVar.isSecret) envVar.maskedValue else (envVar.plainValue ?: envVar.maskedValue),
                    style = OasisCodeTypography.codeSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                OasisIconButton(
                  onClick = { onDeleteEnvVariable(envVar.id) },
                  icon = Icons.Outlined.DeleteOutline,
                  contentDescription = "Delete ${envVar.key}",
                  modifier = Modifier.testTag("publish_delete_env_${envVar.id}"),
                )
              }
            }
          }
        }
      }
    }

    // 3. PWA Readiness Card (when applicable)
    if (support.supportsPwa && pwaReport != null && pwaReport.isApplicable &&
      (selectedMethod == PublishingMethod.PWA_HOSTING || selectedMethod == PublishingMethod.WEB_HOSTING)
    ) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("publish_pwa_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              imageVector = Icons.Outlined.InstallMobile,
              contentDescription = null,
              tint = if (pwaReport.isInstallableReady) colors.statusSuccess else colors.statusWarning,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "PWA Installability Inspection",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
          }
          val (bg, fg) =
            if (pwaReport.isInstallableReady) {
              colors.statusSuccessSurface to colors.statusSuccess
            } else {
              colors.statusWarningSurface to colors.statusWarning
            }
          Box(
            modifier =
              Modifier
                .clip(RoundedCornerShape(OasisRadii.pill))
                .background(bg)
                .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = if (pwaReport.isInstallableReady) "Installable Ready" else "Gaps Detected",
              style = MaterialTheme.typography.labelSmall,
              color = fg,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.testTag("publish_pwa_badge"),
            )
          }
        }

        Spacer(Modifier.height(6.dp))
        Text(
          text = pwaReport.summary,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )

        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          pwaReport.checks.forEach { check ->
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .then(
                    if (check.filePath != null) {
                      Modifier.clickable { onOpenFileInEditor(check.filePath) }
                    } else {
                      Modifier
                    }
                  )
                  .padding(vertical = 2.dp),
              verticalAlignment = Alignment.Top,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = if (check.passed) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = if (check.passed) colors.statusSuccess else colors.statusWarning,
                modifier = Modifier.size(16.dp).padding(top = 2.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = check.label,
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textPrimary,
                )
                Text(
                  text = check.detail,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
            }
          }
        }

        if (!pwaReport.isInstallableReady) {
          Spacer(Modifier.height(OasisSpacing.sm))
          OasisButton(
            onClick = onAssistPwaWithAi,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth().testTag("publish_pwa_ai_assist_button"),
          ) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Prepare PWA Manifest & Service Worker with AI")
          }
        }
      }
    }

    // 4. Android APK Release Card
    if (selectedMethod == PublishingMethod.ANDROID_APK_RELEASE) {
      val selectedBuild =
        verifiedApkBuilds.firstOrNull { it.id == selectedApkBuildId }
          ?: verifiedApkBuilds.firstOrNull()

      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("publish_apk_release_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              imageVector = Icons.Outlined.Android,
              contentDescription = null,
              tint = if (verifiedApkBuilds.isNotEmpty()) colors.statusSuccess else colors.statusWarning,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Android APK Distribution",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
          }
          OasisButton(
            onClick = onOpenBuildTab,
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("publish_open_build_tab_button"),
          ) {
            Text("Build Tab")
          }
        }

        Spacer(Modifier.height(6.dp))
        if (androidCompatibility != null) {
          Text(
            text = androidCompatibility.summary,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          Spacer(Modifier.height(6.dp))
        }

        if (verifiedApkBuilds.isEmpty()) {
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.statusWarningSurface)
                .padding(OasisSpacing.sm)
                .testTag("publish_no_apk_banner"),
          ) {
            Text(
              text = "No verified compiled .apk build found yet. Compile an authentic APK in the Build tab before creating an Android APK release (ZIP archives are never disguised as APKs).",
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusWarning,
            )
          }
        } else {
          Text(
            text = "Select Verified APK Build",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
          )
          Spacer(Modifier.height(4.dp))
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            verifiedApkBuilds.take(5).forEach { build ->
              val selected = selectedBuild?.id == build.id
              val borderColor = if (selected) colors.textPrimary else colors.borderSubtle
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(OasisRadii.sm))
                    .border(1.dp, borderColor, RoundedCornerShape(OasisRadii.sm))
                    .background(if (selected) colors.surfaceElevated else colors.codeSurface)
                    .clickable { selectedApkBuildId = build.id }
                    .padding(OasisSpacing.sm)
                    .testTag("publish_apk_build_${build.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.VerifiedUser,
                  contentDescription = null,
                  tint =
                    if (build.signatureKind == ApkSignatureKind.RELEASE_SIGNED) colors.statusSuccess
                    else colors.statusWarning,
                  modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "${build.apkFileName ?: "app.apk"} · v${build.versionName} (${build.versionCode})",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                  )
                  Text(
                    text =
                      "${build.signatureKind.label} · ${formatByteSize(build.apkSizeBytes ?: 0L)}" +
                        (build.apkSha256?.take(8)?.let { " · SHA $it…" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                  )
                }
              }
            }
          }

          if (selectedBuild != null &&
            selectedBuild.signatureKind != ApkSignatureKind.RELEASE_SIGNED
          ) {
            Spacer(Modifier.height(6.dp))
            Text(
              text = "Selected artifact is debug-signed for testing; build a Release-signed APK with a release keystore before Play Store distribution.",
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusWarning,
              modifier = Modifier.testTag("publish_apk_debug_signing_notice"),
            )
          }

          if (!activeBuildStatus.isArtifactUpToDateForSnapshot) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = "Workspace source has changed since this APK was compiled.",
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusWarning,
            )
          }

          Spacer(Modifier.height(OasisSpacing.sm))
          OasisTextField(
            value = apkReleaseNameInput,
            onValueChange = { apkReleaseNameInput = it },
            label = "Release Name (Optional)",
            placeholder = "${project.name} v${selectedBuild?.versionName ?: "1.0"}",
            inputTestTag = "publish_apk_release_name_input",
          )
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisTextField(
            value = apkReleaseNotesInput,
            onValueChange = { apkReleaseNotesInput = it },
            label = "Release Notes (Optional)",
            placeholder = "Summarize fixes, features, and install notes…",
            singleLine = false,
            minLines = 2,
            inputTestTag = "publish_apk_release_notes_input",
          )
          Spacer(Modifier.height(OasisSpacing.sm))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          ) {
            OasisButton(
              onClick = onDraftReleaseNotesWithAi,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("publish_apk_draft_notes_ai_button"),
            ) {
              Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("AI Notes")
            }
            OasisButton(
              onClick = {
                onCreateAndroidApkRelease(
                  selectedBuild?.id,
                  apkReleaseNameInput.takeIf { it.isNotBlank() },
                  apkReleaseNotesInput,
                )
              },
              enabled = !isBusy && selectedBuild != null,
              style = OasisButtonStyle.Primary,
              modifier = Modifier.weight(1f).testTag("publish_create_apk_release_button"),
            ) {
              Text("Create APK Release", fontWeight = FontWeight.SemiBold)
            }
          }
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisButton(
            onClick = { onDownloadApk(selectedBuild?.id) },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth().testTag("publish_download_latest_apk_button"),
          ) {
            Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Download Verified .apk")
          }
        }
      }
    }

    // 5. Source ZIP Release Card
    if (selectedMethod == PublishingMethod.SOURCE_ARCHIVE_ZIP) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("publish_zip_archive_card"),
      ) {
        Text(
          text = "Portable Source Archive (ZIP)",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Packages project files into a genuine .zip archive and records a verifiable release entry with SHA-256 digest.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Spacer(Modifier.height(OasisSpacing.xs))
        OasisTextField(
          value = zipReleaseNotesInput,
          onValueChange = { zipReleaseNotesInput = it },
          label = "Archive Release Notes (Optional)",
          placeholder = "Notes included in your recorded ZIP release history…",
          singleLine = false,
          minLines = 2,
          inputTestTag = "publish_zip_release_notes_input",
        )
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisButton(
          onClick = { onRequestZipReleaseExport(zipReleaseNotesInput) },
          enabled = !isBusy,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.fillMaxWidth().testTag("publish_export_zip_button"),
        ) {
          Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Export & Record ZIP Release", fontWeight = FontWeight.SemiBold)
        }
      }
    }

    // 6. Pre-Publish Safety Review & Live Deployment Execution Card
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("publish_safety_card"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector = Icons.Outlined.Security,
            contentDescription = null,
            tint =
              when {
                safetyReport == null -> colors.textSecondary
                safetyReport.hasBlockers -> colors.statusError
                safetyReport.warningCount > 0 -> colors.statusWarning
                else -> colors.statusSuccess
              },
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Pre-Publish Safety Check",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
        }
        OasisIconButton(
          onClick = onRefreshSafety,
          icon = Icons.Outlined.Refresh,
          contentDescription = "Re-run safety check",
          modifier = Modifier.testTag("publish_recheck_safety_button"),
        )
      }

      if (safetyReport != null) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = safetyReport.summary,
          style = MaterialTheme.typography.bodySmall,
          color =
            when {
              safetyReport.hasBlockers -> colors.statusError
              safetyReport.warningCount > 0 -> colors.statusWarning
              else -> colors.statusSuccess
            },
          modifier = Modifier.testTag("publish_safety_summary"),
        )

        Spacer(Modifier.height(OasisSpacing.xs))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          safetyReport.checks.forEach { check ->
            val icon =
              when (check.severity) {
                SafetyCheckSeverity.PASS -> Icons.Outlined.CheckCircle
                SafetyCheckSeverity.WARNING -> Icons.Outlined.WarningAmber
                SafetyCheckSeverity.BLOCKER -> Icons.Outlined.ErrorOutline
              }
            val tint =
              when (check.severity) {
                SafetyCheckSeverity.PASS -> colors.statusSuccess
                SafetyCheckSeverity.WARNING -> colors.statusWarning
                SafetyCheckSeverity.BLOCKER -> colors.statusError
              }
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .clickable(enabled = check.filePath != null || check.id.startsWith("git_")) {
                    when {
                      check.filePath != null -> onOpenFileInEditor(check.filePath)
                      check.id.startsWith("git_") -> onOpenGitTab()
                    }
                  }
                  .padding(vertical = 2.dp),
              verticalAlignment = Alignment.Top,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp).padding(top = 2.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = check.label,
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textPrimary,
                )
                Text(
                  text = check.detail,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
            }
          }
        }
      }

      if (selectedMethod == PublishingMethod.WEB_HOSTING ||
        selectedMethod == PublishingMethod.PWA_HOSTING
      ) {
        Spacer(Modifier.height(OasisSpacing.sm))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(OasisSpacing.sm))

        if (activeDeploymentStatus.isActive) {
          val pct = activeDeploymentStatus.progressPercent
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = activeDeploymentStatus.stage.label,
              style = MaterialTheme.typography.labelMedium,
              color = colors.statusWarning,
              modifier = Modifier.testTag("publish_deploy_stage"),
            )
            if (pct != null) {
              Text(
                text = "$pct%",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
              )
            }
          }
          Spacer(Modifier.height(6.dp))
          if (pct != null) {
            LinearProgressIndicator(
              progress = { pct / 100f },
              modifier = Modifier.fillMaxWidth().testTag("publish_deploy_progress"),
            )
          } else {
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().testTag("publish_deploy_progress"),
            )
          }
          Spacer(Modifier.height(6.dp))
          Text(
            text = activeDeploymentStatus.statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisButton(
            onClick = onCancelDeployment,
            style = OasisButtonStyle.Destructive,
            modifier = Modifier.fillMaxWidth().testTag("publish_cancel_deploy_button"),
          ) {
            Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Cancel Deployment", fontWeight = FontWeight.SemiBold)
          }
        } else {
          OasisButton(
            onClick = onAuthorizeAndDeployWeb,
            enabled = safetyReport?.canAuthorize == true && !isBusy,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().testTag("publish_authorize_deploy_button"),
          ) {
            Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              text = "Authorize & Deploy to ${selectedProvider.displayName}",
              fontWeight = FontWeight.SemiBold,
            )
          }
        }

        val liveUrl = activeDeploymentStatus.publishedUrl
        if (!liveUrl.isNullOrBlank() && activeDeploymentStatus.stage == DeploymentStage.SUCCESSFUL) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.statusSuccessSurface)
                .padding(OasisSpacing.sm)
                .testTag("publish_live_url_banner"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                imageVector = Icons.Outlined.CloudDone,
                contentDescription = null,
                tint = colors.statusSuccess,
                modifier = Modifier.size(18.dp),
              )
              Column {
                Text(
                  text = "Deployment Live",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.statusSuccess,
                )
                Text(
                  text = liveUrl,
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textPrimary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            OasisIconButton(
              onClick = {
                clipboardManager.setText(AnnotatedString(liveUrl))
                onCopiedToast("Copied deployment URL")
              },
              icon = Icons.Outlined.ContentCopy,
              contentDescription = "Copy live URL",
              modifier = Modifier.testTag("publish_copy_live_url_button"),
            )
          }
        }

        if (activeDeploymentStatus.stage == DeploymentStage.FAILED &&
          !activeDeploymentStatus.errorMessage.isNullOrBlank()
        ) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.statusErrorSurface)
                .padding(OasisSpacing.sm)
                .testTag("publish_deploy_error_banner"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = activeDeploymentStatus.errorMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusError,
            )
            deployments.firstOrNull { it.id == activeDeploymentStatus.deploymentId }?.let { failedDep ->
              OasisButton(
                onClick = { onAssistFailureWithAi(failedDep) },
                style = OasisButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth().testTag("publish_ai_failure_button"),
              ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Investigate Failure with AI")
              }
            }
          }
        }

        if (activeDeploymentStatus.logs.isNotEmpty()) {
          Spacer(Modifier.height(OasisSpacing.sm))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Terminal,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "Deployment Logs (${activeDeploymentStatus.logs.size})",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
              )
            }
            OasisIconButton(
              onClick = {
                clipboardManager.setText(AnnotatedString(activeDeploymentStatus.logs.joinToString("\n")))
                onCopiedToast("Copied deployment logs")
              },
              icon = Icons.Outlined.ContentCopy,
              contentDescription = "Copy deployment logs",
              modifier = Modifier.testTag("publish_copy_logs_button"),
            )
          }
          Spacer(Modifier.height(4.dp))
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp, max = 180.dp)
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.codeSurface)
                .padding(OasisSpacing.sm)
                .verticalScroll(rememberScrollState()),
          ) {
            Text(
              text = activeDeploymentStatus.logs.joinToString("\n"),
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
              modifier = Modifier.testTag("publish_deploy_logs"),
            )
          }
        }
      }
    }

    // 7. Deployment & Release History Card
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("publish_history_card"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector = Icons.Outlined.History,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Releases & Deployments",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
        }
        OasisButton(
          onClick = onDraftReleaseNotesWithAi,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.testTag("publish_draft_notes_ai_button"),
        ) {
          Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("Draft Notes")
        }
      }

      if (deployments.isEmpty() && releases.isEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = "No deployments or releases recorded yet for this project.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textMuted,
          modifier = Modifier.testTag("publish_history_empty"),
        )
      }

      if (deployments.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisSectionHeading(title = "Recent Deployments (${deployments.size})")
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          deployments.take(6).forEach { dep ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.codeSurface)
                  .padding(OasisSpacing.sm)
                  .testTag("publish_deployment_item_${dep.id}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${dep.providerKind.displayName} · ${dep.environment.displayName}",
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textPrimary,
                )
                Text(
                  text = dep.stage.label,
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    when (dep.stage) {
                      DeploymentStage.SUCCESSFUL -> colors.statusSuccess
                      DeploymentStage.FAILED -> colors.statusError
                      else -> colors.textSecondary
                    },
                )
              }
              InfoKeyValueRow(
                label = "Time",
                value =
                  buildString {
                    append(formatRelativeTimestamp(dep.startedAtEpochMs))
                    if (!dep.gitBranch.isNullOrBlank()) {
                      append(" · ${dep.gitBranch}")
                      if (!dep.gitCommitShortHash.isNullOrBlank()) {
                        append("@${dep.gitCommitShortHash}")
                      }
                    }
                  },
              )
              if (!dep.publishedUrl.isNullOrBlank()) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = dep.publishedUrl,
                    style = OasisCodeTypography.codeSmall,
                    color = colors.statusSuccess,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  OasisIconButton(
                    onClick = {
                      clipboardManager.setText(AnnotatedString(dep.publishedUrl))
                      onCopiedToast("Copied deployment URL")
                    },
                    icon = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy URL",
                  )
                }
              }
              if (!dep.errorMessage.isNullOrBlank() && dep.stage == DeploymentStage.FAILED) {
                Text(
                  text = dep.errorMessage,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.statusError,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                OasisButton(
                  onClick = { onAssistFailureWithAi(dep) },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.testTag("publish_deployment_ai_fix_${dep.id}"),
                ) {
                  Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Fix with AI")
                }
              }
            }
          }
        }
      }

      if (releases.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisSectionHeading(title = "Release History (${releases.size})")
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
          releases.forEach { rel ->
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.codeSurface)
                  .padding(OasisSpacing.sm)
                  .testTag("publish_release_item_${rel.id}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = rel.releaseName,
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Text(
                  text = rel.releaseType.label,
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    when (rel.status) {
                      ReleaseStatus.PUBLISHED -> colors.statusSuccess
                      ReleaseStatus.FAILED -> colors.statusError
                      else -> colors.textSecondary
                    },
                )
              }
              Text(
                text =
                  buildString {
                    append(rel.versionLabel)
                    if (rel.environment != null) append(" · ${rel.environment.displayName}")
                    append(" · ${formatRelativeTimestamp(rel.createdAtEpochMs)}")
                    if (!rel.gitCommitShortHash.isNullOrBlank()) {
                      append(" · git ${rel.gitCommitShortHash}")
                    }
                  },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              if (!rel.artifactFileName.isNullOrBlank() || rel.artifactSizeBytes != null) {
                Text(
                  text =
                    buildString {
                      if (!rel.artifactFileName.isNullOrBlank()) append(rel.artifactFileName)
                      if (rel.artifactSizeBytes != null) {
                        if (isNotEmpty()) append(" · ")
                        append(formatByteSize(rel.artifactSizeBytes))
                      }
                      if (!rel.artifactSha256.isNullOrBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append("SHA ${rel.artifactSha256.take(10)}")
                      }
                    },
                  style = OasisCodeTypography.codeSmall,
                  color = colors.textSecondary,
                )
              }
              if (rel.releaseNotes.isNotBlank()) {
                Text(
                  text = rel.releaseNotes,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                  maxLines = 3,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                if (!rel.publishedUrl.isNullOrBlank()) {
                  OasisButton(
                    onClick = {
                      clipboardManager.setText(AnnotatedString(rel.publishedUrl))
                      onCopiedToast("Copied release URL")
                    },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.weight(1f).testTag("publish_release_copy_${rel.id}"),
                  ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy URL")
                  }
                }
                if (!rel.buildRecordId.isNullOrBlank()) {
                  OasisButton(
                    onClick = { onDownloadApk(rel.buildRecordId) },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.weight(1f).testTag("publish_release_download_${rel.id}"),
                  ) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Download APK")
                  }
                }
                Spacer(Modifier.weight(1f))
                OasisIconButton(
                  onClick = { onDeleteReleaseRecord(rel.id) },
                  icon = Icons.Outlined.DeleteOutline,
                  contentDescription = "Delete release record",
                  modifier = Modifier.testTag("publish_delete_release_${rel.id}"),
                )
              }
            }
          }
        }
      }
    }
  }

  if (showConnectAccountDialog) {
    ConnectHostingAccountDialog(
      initialProvider = selectedProvider,
      onDismiss = { showConnectAccountDialog = false },
      onSave = { provider, label, apiBaseUrl, token ->
        showConnectAccountDialog = false
        onConnectHostingAccount(provider, label, apiBaseUrl, token)
      },
    )
  }

  if (showAddEnvDialog) {
    AddEnvVariableDialog(
      environment = selectedEnvironment,
      onDismiss = { showAddEnvDialog = false },
      onSave = { key, value, isSecret ->
        showAddEnvDialog = false
        onSaveEnvVariable(selectedEnvironment, key, value, isSecret)
      },
    )
  }
}

@Composable
private fun ConnectHostingAccountDialog(
  initialProvider: PublishingProviderKind,
  onDismiss: () -> Unit,
  onSave: (
    providerKind: PublishingProviderKind,
    label: String,
    apiBaseUrl: String,
    rawToken: String,
  ) -> Unit,
) {
  val colors = OasisTheme.colors
  var providerName by rememberSaveable { mutableStateOf(initialProvider.name) }
  val provider = PublishingProviderKind.fromStorageKey(providerName) ?: initialProvider
  var label by remember(provider) { mutableStateOf("${provider.displayName} Account") }
  var apiBaseUrl by remember(provider) { mutableStateOf(provider.defaultApiBaseUrl) }
  var rawToken by remember { mutableStateOf("") }

  val canSubmit =
    label.isNotBlank() &&
      apiBaseUrl.isNotBlank() &&
      (rawToken.isNotBlank() || provider == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Connect Hosting Account",
    modifier = Modifier.testTag("publish_connect_account_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      Text(
        text = "Tokens are verified against ${provider.displayName} and stored encrypted inside Oasis Vault.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      OasisTextField(
        value = label,
        onValueChange = { label = it },
        label = "Account Label",
        placeholder = "${provider.displayName} Production",
        inputTestTag = "publish_account_label_input",
      )
      OasisTextField(
        value = apiBaseUrl,
        onValueChange = { apiBaseUrl = it },
        label = "API / Worker Base URL",
        placeholder = "https://api.netlify.com/api/v1 or http://127.0.0.1:8080",
        inputTestTag = "publish_account_url_input",
      )
      OasisTextField(
        value = rawToken,
        onValueChange = { rawToken = it },
        label =
          if (provider == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER) {
            "Bearer Token (Optional)"
          } else {
            "${provider.displayName} Access Token"
          },
        placeholder = "Paste personal access token…",
        visualTransformation = PasswordVisualTransformation(),
        inputTestTag = "publish_account_token_input",
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
          Text("Cancel")
        }
        OasisButton(
          onClick = { onSave(provider, label.trim(), apiBaseUrl.trim(), rawToken.trim()) },
          enabled = canSubmit,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("publish_account_save_button"),
        ) {
          Text("Verify & Save", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
private fun AddEnvVariableDialog(
  environment: DeploymentEnvironment,
  onDismiss: () -> Unit,
  onSave: (key: String, value: String, isSecret: Boolean) -> Unit,
) {
  var key by remember { mutableStateOf("") }
  var value by remember { mutableStateOf("") }
  var isSecret by remember { mutableStateOf(true) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "${environment.displayName} Env Variable",
    modifier = Modifier.testTag("publish_env_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      OasisTextField(
        value = key,
        onValueChange = { key = it },
        label = "Variable Key",
        placeholder = "e.g. PUBLIC_API_URL",
        inputTestTag = "publish_env_key_input",
      )
      OasisTextField(
        value = value,
        onValueChange = { value = it },
        label = if (isSecret) "Secret Value (Vault-Encrypted)" else "Variable Value",
        placeholder = if (isSecret) "Stored encrypted in Oasis Vault…" else "https://api.example.com",
        visualTransformation =
          if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
        inputTestTag = "publish_env_value_input",
      )
      OasisSwitchRow(
        title = "Secret (encrypt in Vault)",
        description = "Secrets never persist in Room plaintext or exported files.",
        checked = isSecret,
        onCheckedChange = { isSecret = it },
        modifier = Modifier.testTag("publish_env_secret_switch"),
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
          Text("Cancel")
        }
        OasisButton(
          onClick = { onSave(key.trim(), value, isSecret) },
          enabled = key.isNotBlank() && (!isSecret || value.isNotBlank()),
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("publish_env_save_button"),
        ) {
          Text("Save Variable", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}
