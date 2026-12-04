package com.example.ui.components.projects

import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.AndroidEnvironmentReport
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibilityLevel
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.Project
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ReleaseSigningCredentials
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.screens.InfoKeyValueRow
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectBuildPanel(
  project: Project,
  compatibilityReport: BuildCompatibilityReport?,
  environmentReport: AndroidEnvironmentReport,
  buildConfig: ProjectBuildConfig?,
  runnerSettings: BuildRunnerSettings,
  activeBuildStatus: ActiveBuildStatus,
  buildHistory: List<AndroidBuildRecord>,
  onRefreshEnvironment: () -> Unit,
  onSaveWorkerSettings: (workerUrl: String, token: String?, clearToken: Boolean) -> Unit,
  onSaveBuildConfig: (config: ProjectBuildConfig, syncFiles: Boolean) -> Unit,
  onStartBuild: (variant: AndroidBuildVariant, releaseSigning: ReleaseSigningCredentials?) -> Unit,
  onCancelBuild: () -> Unit,
  onDownloadApk: (record: AndroidBuildRecord) -> Unit,
  onDeleteBuildRecord: (buildId: String) -> Unit,
  onExportSourceZipFallback: () -> Unit,
  onOpenFileInEditor: (String) -> Unit,
  onCopyLogsToast: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val clipboardManager = LocalClipboardManager.current

  var selectedVariantName by rememberSaveable(project.id) {
    mutableStateOf((buildConfig?.variant ?: AndroidBuildVariant.DEBUG).name)
  }
  val selectedVariant =
    AndroidBuildVariant.entries.firstOrNull { it.name == selectedVariantName }
      ?: AndroidBuildVariant.DEBUG

  var showWorkerDialog by remember { mutableStateOf(false) }
  var showConfigDialog by remember { mutableStateOf(false) }
  var showReleaseSigningDialog by remember { mutableStateOf(false) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("project_build_panel"),
    verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
  ) {
    // 1. Project Compatibility & Build Environment Card
    OasisSurfacePanel(
      modifier = Modifier.fillMaxWidth().testTag("build_environment_card"),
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
            imageVector = Icons.Outlined.Android,
            contentDescription = null,
            tint =
              when (compatibilityReport?.level) {
                BuildCompatibilityLevel.ELIGIBLE -> colors.statusSuccess
                BuildCompatibilityLevel.MISSING_CONFIG -> colors.statusWarning
                else -> colors.textSecondary
              },
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = compatibilityReport?.adapterName ?: "Android Build Inspection",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        val levelLabel = compatibilityReport?.level?.badgeLabel ?: "Inspecting…"
        val (badgeBg, badgeFg) =
          when (compatibilityReport?.level) {
            BuildCompatibilityLevel.ELIGIBLE -> colors.statusSuccessSurface to colors.statusSuccess
            BuildCompatibilityLevel.MISSING_CONFIG -> colors.statusWarningSurface to colors.statusWarning
            else -> colors.surfaceElevated to colors.textSecondary
          }
        Box(
          modifier =
            Modifier
              .clip(RoundedCornerShape(OasisRadii.pill))
              .background(badgeBg)
              .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            text = levelLabel,
            style = MaterialTheme.typography.labelSmall,
            color = badgeFg,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("build_compatibility_badge"),
          )
        }
      }

      Spacer(Modifier.height(6.dp))
      Text(
        text = compatibilityReport?.summary ?: "Inspecting workspace structure…",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("build_compatibility_summary"),
      )

      Spacer(Modifier.height(OasisSpacing.sm))
      HorizontalDivider(color = colors.divider)
      Spacer(Modifier.height(OasisSpacing.sm))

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
            imageVector = Icons.Outlined.CloudQueue,
            contentDescription = null,
            tint = if (environmentReport.workerReachable) colors.statusSuccess else colors.statusWarning,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = environmentReport.activeMode.label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            modifier = Modifier.testTag("build_runner_mode_label"),
          )
        }
        OasisIconButton(
          onClick = onRefreshEnvironment,
          icon = Icons.Outlined.Refresh,
          contentDescription = "Refresh build environment",
          modifier = Modifier.testTag("build_refresh_env_button"),
        )
      }

      Text(
        text = environmentReport.summary,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.testTag("build_environment_summary"),
      )

      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = { showWorkerDialog = true },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.weight(1f).testTag("build_configure_worker_button"),
        ) {
          Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (runnerSettings.workerUrl.isBlank()) "Configure Build Worker" else "Edit Build Worker")
        }
      }

      if (compatibilityReport != null && compatibilityReport.checks.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        Text(
          text = "Preflight Checks",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          compatibilityReport.checks.forEach { check ->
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
      }

      if (compatibilityReport != null && compatibilityReport.declaredDependencies.isNotEmpty()) {
        Spacer(Modifier.height(OasisSpacing.sm))
        Text(
          text = "Declared Android Dependencies",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          compatibilityReport.declaredDependencies.forEach { dep ->
            Box(
              modifier =
                Modifier
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(colors.codeSurface)
                  .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
              Text(
                text = dep.notation,
                style = OasisCodeTypography.codeSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      if (compatibilityReport?.level == BuildCompatibilityLevel.INCOMPATIBLE) {
        Spacer(Modifier.height(OasisSpacing.sm))
        OasisButton(
          onClick = onExportSourceZipFallback,
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.fillMaxWidth().testTag("build_incompatible_export_zip"),
        ) {
          Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Export Source ZIP Instead")
        }
      }
    }

    // 2. Build Runner, Variants & Latest Verified APK Card
    if (compatibilityReport?.level != BuildCompatibilityLevel.INCOMPATIBLE) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("build_action_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "APK Compilation",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          val stageBg =
            when (activeBuildStatus.stage) {
              BuildStage.SUCCEEDED -> colors.statusSuccessSurface
              BuildStage.FAILED -> colors.statusErrorSurface
              BuildStage.CANCELLED, BuildStage.IDLE -> colors.surfaceElevated
              else -> colors.statusWarningSurface
            }
          val stageFg =
            when (activeBuildStatus.stage) {
              BuildStage.SUCCEEDED -> colors.statusSuccess
              BuildStage.FAILED -> colors.statusError
              BuildStage.CANCELLED, BuildStage.IDLE -> colors.textSecondary
              else -> colors.statusWarning
            }
          Box(
            modifier =
              Modifier
                .clip(RoundedCornerShape(OasisRadii.pill))
                .background(stageBg)
                .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = activeBuildStatus.stage.label,
              style = MaterialTheme.typography.labelSmall,
              color = stageFg,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.testTag("build_stage_label"),
            )
          }
        }

        Spacer(Modifier.height(OasisSpacing.xs))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          AndroidBuildVariant.entries.forEach { variant ->
            OasisPillChip(
              label = variant.displayName,
              selected = selectedVariant == variant,
              onClick = { if (!activeBuildStatus.isRunning) selectedVariantName = variant.name },
              modifier = Modifier.weight(1f).testTag("build_variant_${variant.storageKey}"),
            )
          }
        }

        Spacer(Modifier.height(OasisSpacing.xs))
        Text(
          text =
            if (selectedVariant == AndroidBuildVariant.DEBUG) {
              "Debug-signed APK for local device testing & installation."
            } else {
              "Release-signed APK requires keystore signing credentials (kept ephemeral in memory during upload)."
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )

        if (activeBuildStatus.isRunning) {
          Spacer(Modifier.height(OasisSpacing.sm))
          val pct = activeBuildStatus.progressPercent
          if (pct != null) {
            LinearProgressIndicator(
              progress = { pct / 100f },
              modifier = Modifier.fillMaxWidth().testTag("build_progress_determinate"),
            )
          } else {
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().testTag("build_progress_indeterminate"),
            )
          }
          Spacer(Modifier.height(4.dp))
        }

        Spacer(Modifier.height(OasisSpacing.xs))
        Text(
          text = activeBuildStatus.statusMessage,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          modifier = Modifier.testTag("build_status_message"),
        )

        if (activeBuildStatus.errorMessage != null && activeBuildStatus.stage == BuildStage.FAILED) {
          Spacer(Modifier.height(OasisSpacing.xs))
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OasisRadii.sm))
                .background(colors.statusErrorSurface)
                .padding(OasisSpacing.sm)
                .testTag("build_error_banner"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Outlined.ErrorOutline,
              contentDescription = null,
              tint = colors.statusError,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = activeBuildStatus.errorMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusError,
            )
          }
        }

        Spacer(Modifier.height(OasisSpacing.sm))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (activeBuildStatus.isRunning) {
            OasisButton(
              onClick = onCancelBuild,
              style = OasisButtonStyle.Destructive,
              modifier = Modifier.fillMaxWidth().testTag("build_cancel_button"),
            ) {
              Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Cancel Build", fontWeight = FontWeight.SemiBold)
            }
          } else {
            val canStart = compatibilityReport?.canStartBuildNow == true
            OasisButton(
              onClick = {
                if (selectedVariant.requiresReleaseSigning) {
                  showReleaseSigningDialog = true
                } else {
                  onStartBuild(AndroidBuildVariant.DEBUG, null)
                }
              },
              enabled = canStart,
              style = OasisButtonStyle.Primary,
              modifier = Modifier.weight(1f).testTag("build_start_button"),
            ) {
              Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text =
                  if (selectedVariant == AndroidBuildVariant.RELEASE) "Build Release APK"
                  else "Build Debug APK",
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }

        val latestArtifact = activeBuildStatus.latestArtifact
        if (latestArtifact != null && latestArtifact.isVerifiedApk) {
          Spacer(Modifier.height(OasisSpacing.sm))
          HorizontalDivider(color = colors.divider)
          Spacer(Modifier.height(OasisSpacing.sm))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.VerifiedUser,
              contentDescription = null,
              tint = colors.statusSuccess,
              modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = latestArtifact.apkFileName ?: "app.apk",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text =
                  "${latestArtifact.signatureKind.label} · ${formatByteSize(latestArtifact.apkSizeBytes ?: 0L)}" +
                    (latestArtifact.apkSha256?.take(8)?.let { " · SHA $it…" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
              )
              if (!activeBuildStatus.isArtifactUpToDateForSnapshot) {
                Text(
                  text = "Workspace modified since this APK was compiled — rebuild to include latest edits.",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.statusWarning,
                  modifier = Modifier.testTag("build_stale_artifact_warning"),
                )
              }
            }
          }
          Spacer(Modifier.height(OasisSpacing.xs))
          OasisButton(
            onClick = { onDownloadApk(latestArtifact) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().testTag("build_download_apk_button"),
          ) {
            Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Download / Export APK", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // 3. Android App Build Configuration Summary Card
    if (buildConfig != null && compatibilityReport?.level != BuildCompatibilityLevel.INCOMPATIBLE) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("build_config_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Android Build Settings",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
          )
          OasisButton(
            onClick = { showConfigDialog = true },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("build_edit_config_button"),
          ) {
            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("Edit")
          }
        }
        Spacer(Modifier.height(6.dp))
        InfoKeyValueRow("App Name", buildConfig.appName)
        Spacer(Modifier.height(4.dp))
        InfoKeyValueRow("Package ID", buildConfig.applicationId)
        Spacer(Modifier.height(4.dp))
        InfoKeyValueRow("Version", "${buildConfig.versionName} (${buildConfig.versionCode})")
        Spacer(Modifier.height(4.dp))
        InfoKeyValueRow("SDK Targets", "minSdk ${buildConfig.minSdk} · targetSdk ${buildConfig.targetSdk}")
      }
    }

    // 4. Build Output Logs Card
    if (activeBuildStatus.logs.isNotEmpty()) {
      OasisSurfacePanel(
        modifier = Modifier.fillMaxWidth().testTag("build_logs_panel"),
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
            Icon(Icons.Outlined.Terminal, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            Text(
              text = "Build Output (${activeBuildStatus.logs.size} lines)",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
            )
          }
          OasisIconButton(
            onClick = {
              clipboardManager.setText(AnnotatedString(activeBuildStatus.logs.joinToString("\n")))
              onCopyLogsToast()
            },
            icon = Icons.Outlined.ContentCopy,
            contentDescription = "Copy build logs",
            modifier = Modifier.testTag("build_copy_logs_button"),
          )
        }
        Spacer(Modifier.height(6.dp))
        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 80.dp, max = 220.dp)
              .clip(RoundedCornerShape(OasisRadii.sm))
              .background(colors.codeSurface)
              .padding(OasisSpacing.sm)
              .verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = activeBuildStatus.logs.joinToString("\n"),
            style = OasisCodeTypography.codeSmall,
            color = colors.textSecondary,
            modifier = Modifier.testTag("build_logs_text"),
          )
        }
      }
    }

    // 5. Build History
    if (buildHistory.isNotEmpty()) {
      OasisSectionHeading(title = "Build History (${buildHistory.size})")
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        buildHistory.forEach { record ->
          OasisSurfacePanel(
            modifier = Modifier.fillMaxWidth().testTag("build_history_item_${record.id}"),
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
                  tint = colors.textSecondary,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = "${record.variant.displayName} · v${record.versionName} (${record.versionCode})",
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = record.stage.label,
                style = MaterialTheme.typography.labelSmall,
                color =
                  when (record.stage) {
                    BuildStage.SUCCEEDED -> colors.statusSuccess
                    BuildStage.FAILED -> colors.statusError
                    else -> colors.textSecondary
                  },
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text =
                buildString {
                  append(record.signatureKind.label)
                  append(" · ")
                  append(formatRelativeTimestamp(record.startedAtEpochMs))
                  if (record.apkSizeBytes != null) {
                    append(" · ")
                    append(formatByteSize(record.apkSizeBytes))
                  }
                },
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
            )
            if (!record.errorMessage.isNullOrBlank()) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = record.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusError,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(Modifier.height(OasisSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            ) {
              if (record.stage == BuildStage.SUCCEEDED && record.isVerifiedApk) {
                OasisButton(
                  onClick = { onDownloadApk(record) },
                  style = OasisButtonStyle.Secondary,
                  modifier = Modifier.weight(1f).testTag("build_history_download_${record.id}"),
                ) {
                  Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Download APK")
                }
              }
              OasisIconButton(
                onClick = { onDeleteBuildRecord(record.id) },
                icon = Icons.Outlined.DeleteOutline,
                contentDescription = "Delete build record",
                modifier = Modifier.testTag("build_history_delete_${record.id}"),
              )
            }
          }
        }
      }
    }
  }

  if (showWorkerDialog) {
    BuildWorkerConfigDialog(
      currentSettings = runnerSettings,
      onDismiss = { showWorkerDialog = false },
      onSave = { url, token, clear ->
        showWorkerDialog = false
        onSaveWorkerSettings(url, token, clear)
      },
    )
  }

  if (showConfigDialog && buildConfig != null) {
    ProjectBuildConfigDialog(
      initial = buildConfig,
      onDismiss = { showConfigDialog = false },
      onSave = { updated, syncFiles ->
        showConfigDialog = false
        onSaveBuildConfig(updated, syncFiles)
      },
    )
  }

  if (showReleaseSigningDialog) {
    ReleaseSigningDialog(
      initialAlias = buildConfig?.releaseKeystoreAlias.orEmpty(),
      onDismiss = { showReleaseSigningDialog = false },
      onConfirm = { creds ->
        showReleaseSigningDialog = false
        onStartBuild(AndroidBuildVariant.RELEASE, creds)
      },
    )
  }
}

@Composable
private fun BuildWorkerConfigDialog(
  currentSettings: BuildRunnerSettings,
  onDismiss: () -> Unit,
  onSave: (workerUrl: String, authToken: String?, clearToken: Boolean) -> Unit,
) {
  val colors = OasisTheme.colors
  var url by remember(currentSettings.workerUrl) { mutableStateOf(currentSettings.workerUrl) }
  var authToken by remember { mutableStateOf("") }
  var clearToken by remember { mutableStateOf(false) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Android Build Worker",
    modifier = Modifier.testTag("build_worker_dialog"),
  ) {
    Text(
      text =
        "Connect an isolated Gradle/Android SDK build runner using HTTPS (or http://127.0.0.1 / http://localhost for local workstation forwarding).",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = url,
      onValueChange = { url = it },
      label = "Worker Base URL",
      placeholder = "https://builder.example.com or http://127.0.0.1:8443",
      inputTestTag = "build_worker_url_input",
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = authToken,
      onValueChange = {
        authToken = it
        if (it.isNotEmpty()) clearToken = false
      },
      label = "Bearer Token (Optional)",
      placeholder =
        if (currentSettings.hasAuthToken && !clearToken) "Stored securely (leave blank to keep)"
        else "Optional worker API token",
      visualTransformation = PasswordVisualTransformation(),
      inputTestTag = "build_worker_token_input",
    )
    if (currentSettings.hasAuthToken) {
      Spacer(Modifier.height(OasisSpacing.xs))
      OasisPillChip(
        label = if (clearToken) "Stored token will be cleared" else "Clear saved token",
        selected = clearToken,
        onClick = { clearToken = !clearToken },
        modifier = Modifier.testTag("build_worker_clear_token_chip"),
      )
    }
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = { onSave(url, authToken.takeIf { it.isNotBlank() }, clearToken) },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("build_worker_save_button"),
      ) {
        Text("Test & Save", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
private fun ProjectBuildConfigDialog(
  initial: ProjectBuildConfig,
  onDismiss: () -> Unit,
  onSave: (config: ProjectBuildConfig, syncFiles: Boolean) -> Unit,
) {
  var appName by remember(initial.appName) { mutableStateOf(initial.appName) }
  var applicationId by remember(initial.applicationId) { mutableStateOf(initial.applicationId) }
  var versionName by remember(initial.versionName) { mutableStateOf(initial.versionName) }
  var versionCodeText by remember(initial.versionCode) { mutableStateOf(initial.versionCode.toString()) }
  var minSdkText by remember(initial.minSdk) { mutableStateOf(initial.minSdk.toString()) }
  var targetSdkText by remember(initial.targetSdk) { mutableStateOf(initial.targetSdk.toString()) }
  var syncWorkspaceFiles by remember { mutableStateOf(true) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Android APK Configuration",
    modifier = Modifier.testTag("build_config_dialog"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      OasisTextField(
        value = appName,
        onValueChange = { appName = it },
        label = "App Name (max 30 chars)",
        placeholder = "My Android App",
        inputTestTag = "build_cfg_app_name",
      )
      OasisTextField(
        value = applicationId,
        onValueChange = { applicationId = it },
        label = "Package / Application ID",
        placeholder = "com.oasis.myapp",
        inputTestTag = "build_cfg_app_id",
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = versionName,
          onValueChange = { versionName = it },
          label = "Version Name",
          placeholder = "1.0",
          inputTestTag = "build_cfg_version_name",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = versionCodeText,
          onValueChange = { versionCodeText = it.filter { ch -> ch.isDigit() } },
          label = "Version Code",
          placeholder = "1",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "build_cfg_version_code",
          modifier = Modifier.weight(1f),
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisTextField(
          value = minSdkText,
          onValueChange = { minSdkText = it.filter { ch -> ch.isDigit() } },
          label = "minSdk",
          placeholder = "24",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "build_cfg_min_sdk",
          modifier = Modifier.weight(1f),
        )
        OasisTextField(
          value = targetSdkText,
          onValueChange = { targetSdkText = it.filter { ch -> ch.isDigit() } },
          label = "targetSdk",
          placeholder = "35",
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          inputTestTag = "build_cfg_target_sdk",
          modifier = Modifier.weight(1f),
        )
      }
      OasisPillChip(
        label =
          if (syncWorkspaceFiles) "Sync to app/build.gradle.kts & strings.xml"
          else "Save metadata only (don't edit Gradle files)",
        selected = syncWorkspaceFiles,
        onClick = { syncWorkspaceFiles = !syncWorkspaceFiles },
        modifier = Modifier.testTag("build_cfg_sync_files_chip"),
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
          onClick = {
            onSave(
              initial.copy(
                appName = appName,
                applicationId = applicationId,
                versionName = versionName,
                versionCode = versionCodeText.toIntOrNull() ?: initial.versionCode,
                minSdk = minSdkText.toIntOrNull() ?: initial.minSdk,
                targetSdk = targetSdkText.toIntOrNull() ?: initial.targetSdk,
              ),
              syncWorkspaceFiles,
            )
          },
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("build_cfg_save_button"),
        ) {
          Text("Save", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
private fun ReleaseSigningDialog(
  initialAlias: String,
  onDismiss: () -> Unit,
  onConfirm: (ReleaseSigningCredentials) -> Unit,
) {
  val colors = OasisTheme.colors
  var keystoreRef by remember { mutableStateOf("") }
  var keystorePassword by remember { mutableStateOf("") }
  var keyAlias by remember(initialAlias) { mutableStateOf(initialAlias) }
  var keyPassword by remember { mutableStateOf("") }

  val isValid =
    keystoreRef.isNotBlank() &&
      keystorePassword.isNotBlank() &&
      keyAlias.isNotBlank() &&
      keyPassword.isNotBlank()

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Release Signing Credentials",
    modifier = Modifier.testTag("release_signing_dialog"),
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = Icons.Outlined.Security,
        contentDescription = null,
        tint = colors.statusWarning,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "Passwords are held only in memory for this single build request and are never persisted or written to logs.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
    }
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = keystoreRef,
      onValueChange = { keystoreRef = it },
      label = "Keystore Identifier or Base64",
      placeholder = "release-keystore.jks",
      inputTestTag = "release_signing_keystore_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = keystorePassword,
      onValueChange = { keystorePassword = it },
      label = "Keystore Password",
      placeholder = "••••••••",
      visualTransformation = PasswordVisualTransformation(),
      inputTestTag = "release_signing_ks_pass_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = keyAlias,
      onValueChange = { keyAlias = it },
      label = "Key Alias",
      placeholder = "release_key",
      inputTestTag = "release_signing_alias_input",
    )
    Spacer(Modifier.height(OasisSpacing.xs))
    OasisTextField(
      value = keyPassword,
      onValueChange = { keyPassword = it },
      label = "Key Password",
      placeholder = "••••••••",
      visualTransformation = PasswordVisualTransformation(),
      inputTestTag = "release_signing_key_pass_input",
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text("Cancel")
      }
      OasisButton(
        onClick = {
          onConfirm(
            ReleaseSigningCredentials(
              keystorePathOrBase64 = keystoreRef.trim(),
              keystorePassword = keystorePassword,
              keyAlias = keyAlias.trim(),
              keyPassword = keyPassword,
            )
          )
        },
        enabled = isValid,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("release_signing_confirm_button"),
      ) {
        Text("Build Release APK", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
