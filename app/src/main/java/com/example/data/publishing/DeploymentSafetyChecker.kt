package com.example.data.publishing

import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.domain.model.ActiveBuildStatus
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibilityReport
import com.example.domain.model.BuildStage
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentSafetyCheckItem
import com.example.domain.model.DeploymentSafetyReport
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.GitRepositoryState
import com.example.domain.model.HostingAccount
import com.example.domain.model.Project
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.PwaReadinessReport
import com.example.domain.model.SafetyCheckSeverity
import java.io.File

/**
 * Inspects real workspace, diagnostics, Git, credential, and build state before allowing
 * any web deployment, PWA release, Android APK release, or ZIP distribution archive.
 */
class DeploymentSafetyChecker(
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
  private val pwaChecker: PwaReadinessChecker = PwaReadinessChecker(diagnosticsEngine),
) {

  suspend fun evaluate(
    project: Project,
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    method: PublishingMethod,
    config: ProjectPublishingConfig?,
    hostingAccount: HostingAccount?,
    hasGitHubSessionFallback: Boolean,
    envVariablesForEnvironment: List<ProjectEnvVariable>,
    gitState: GitRepositoryState,
    androidCompatibility: BuildCompatibilityReport?,
    latestVerifiedBuild: AndroidBuildRecord?,
    isApkFreshForSnapshot: Boolean,
    knownSecrets: Collection<String>,
  ): Pair<DeploymentSafetyReport, PwaReadinessReport> {
    val environment = config?.selectedEnvironment ?: DeploymentEnvironment.PRODUCTION
    val checks = mutableListOf<DeploymentSafetyCheckItem>()
    val effectiveFiles =
      diagnosticsEngine.buildEffectiveFiles(projectRoot, savedFiles, unsavedOverrides)

    // 1. Unsaved editor buffer check
    if (unsavedOverrides.isNotEmpty()) {
      checks +=
        DeploymentSafetyCheckItem(
          id = "unsaved_buffers",
          label = "Unsaved Editor Buffers",
          severity = SafetyCheckSeverity.WARNING,
          detail =
            "${unsavedOverrides.size} file(s) have unsaved editor changes. Save files before publishing to ensure disk matches released artifacts.",
          filePath = unsavedOverrides.keys.firstOrNull(),
        )
    } else {
      checks +=
        DeploymentSafetyCheckItem(
          id = "unsaved_buffers",
          label = "Editor Workspace Synced",
          severity = SafetyCheckSeverity.PASS,
          detail = "All editor buffers are saved to disk.",
        )
    }

    // 2. Git working tree & merge conflict check
    if (gitState.isInitialized) {
      when {
        gitState.conflictingEntries.isNotEmpty() -> {
          checks +=
            DeploymentSafetyCheckItem(
              id = "git_conflicts",
              label = "Unresolved Git Merge Conflicts",
              severity = SafetyCheckSeverity.BLOCKER,
              detail = "${gitState.conflictingEntries.size} file(s) have unresolved Git merge conflicts.",
              filePath = gitState.conflictingEntries.firstOrNull()?.path,
            )
        }
        gitState.hasUncommittedChanges -> {
          checks +=
            DeploymentSafetyCheckItem(
              id = "git_dirty",
              label = "Uncommitted Git Changes",
              severity = SafetyCheckSeverity.WARNING,
              detail =
                "${gitState.totalChangesCount} local change(s) on branch '${gitState.currentBranch}' are not committed yet.",
            )
        }
        else -> {
          checks +=
            DeploymentSafetyCheckItem(
              id = "git_clean",
              label = "Git Working Tree Clean",
              severity = SafetyCheckSeverity.PASS,
              detail = "Branch '${gitState.currentBranch}'${gitState.headShortId?.let { " @ $it" }.orEmpty()} is clean.",
            )
        }
      }
    }

    // 3. Hardcoded secret / credential scanning across publishable workspace files
    var exposedSecretCount = 0
    val exposedPaths = linkedSetOf<String>()
    val outputDir = config?.outputDirectory?.trim()?.trim('/')?.ifBlank { "." } ?: "."

    for (file in effectiveFiles) {
      val inPublishScope =
        when (method) {
          PublishingMethod.WEB_HOSTING, PublishingMethod.PWA_HOSTING ->
            outputDir == "." || file.path == outputDir || file.path.startsWith("$outputDir/")
          else -> true
        }
      if (!inPublishScope) continue

      if (file.name.equals(".env", ignoreCase = true) || file.name.startsWith(".env.local", ignoreCase = true)) {
        exposedSecretCount++
        exposedPaths += file.path
        continue
      }

      val hasLiteral =
        file.content.lineSequence().any { line ->
          SensitiveDataRedactor.detectHardcodedCredentialReason(line) != null
        }
      if (hasLiteral) {
        exposedSecretCount++
        exposedPaths += file.path
      }
    }

    if (exposedSecretCount > 0) {
      val severity =
        if (method == PublishingMethod.WEB_HOSTING || method == PublishingMethod.PWA_HOSTING) {
          SafetyCheckSeverity.BLOCKER
        } else {
          SafetyCheckSeverity.WARNING
        }
      checks +=
        DeploymentSafetyCheckItem(
          id = "secret_leak_scan",
          label = "Hardcoded Secrets / .env Files",
          severity = severity,
          detail =
            if (severity == SafetyCheckSeverity.BLOCKER) {
              "Found potential hardcoded credentials or raw .env file inside public output ($outputDir): ${exposedPaths.take(3).joinToString(", ")}. Move secrets to scoped Oasis Vault Environment Variables."
            } else {
              "Found potential credentials or .env file in ${exposedPaths.take(3).joinToString(", ")}. Review before exporting or sharing."
            },
          filePath = exposedPaths.firstOrNull(),
        )
    } else {
      checks +=
        DeploymentSafetyCheckItem(
          id = "secret_leak_scan",
          label = "No Exposed Secrets Detected",
          severity = SafetyCheckSeverity.PASS,
          detail = "No hardcoded API tokens or raw .env files detected in publishable scope.",
        )
    }

    // 4. Static diagnostics scan (syntax/conflict/missing entry errors)
    val analysis =
      diagnosticsEngine.analyzeWorkspace(
        project = project,
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
        previewSession = com.example.domain.model.PreviewSessionSnapshot(),
        buildCompatibilityReport = androidCompatibility,
        latestBuildRecord = latestVerifiedBuild,
        activeBuildStatus = ActiveBuildStatus(),
        knownSecrets = knownSecrets,
      )
    val blockingErrors = analysis.issues.filter { it.severity == DiagnosticSeverity.ERROR }
    if (blockingErrors.isNotEmpty()) {
      val firstErr = blockingErrors.first()
      checks +=
        DeploymentSafetyCheckItem(
          id = "diagnostics_errors",
          label = "${blockingErrors.size} Workspace Error(s)",
          severity = SafetyCheckSeverity.BLOCKER,
          detail = "${firstErr.title}${firstErr.filePath?.let { " in $it" }.orEmpty()}",
          filePath = firstErr.filePath,
        )
    } else {
      checks +=
        DeploymentSafetyCheckItem(
          id = "diagnostics_clean",
          label = "Static Diagnostics Clear",
          severity = SafetyCheckSeverity.PASS,
          detail = "Zero blocking syntax or structure errors in workspace.",
        )
    }

    val pwaReport =
      pwaChecker.inspect(
        project = project,
        projectRoot = projectRoot,
        savedFiles = savedFiles,
        unsavedOverrides = unsavedOverrides,
        config = config,
        workerBaseUrl = hostingAccount?.apiBaseUrl,
      )

    // 5. Method-specific checks
    when (method) {
      PublishingMethod.WEB_HOSTING,
      PublishingMethod.PWA_HOSTING -> {
        val provider = config?.selectedProviderKind
        if (provider == null) {
          checks +=
            DeploymentSafetyCheckItem(
              id = "web_provider",
              label = "Hosting Provider Not Selected",
              severity = SafetyCheckSeverity.BLOCKER,
              detail = "Select Netlify, Vercel, GitHub Pages, or a Custom Deploy Worker.",
            )
        } else {
          val hasValidAuth =
            when {
              hostingAccount != null && hostingAccount.providerKind == provider && hostingAccount.hasToken -> true
              provider == PublishingProviderKind.GITHUB_PAGES && hasGitHubSessionFallback -> true
              else -> false
            }
          if (!hasValidAuth) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "web_auth",
                label = "${provider.displayName} Authentication Missing",
                severity = SafetyCheckSeverity.BLOCKER,
                detail = provider.authRequirementSummary,
              )
          } else {
            checks +=
              DeploymentSafetyCheckItem(
                id = "web_auth",
                label = "${provider.displayName} Authenticated",
                severity = SafetyCheckSeverity.PASS,
                detail = hostingAccount?.label ?: "Using connected GitHub session.",
              )
          }

          val target = config.targetSiteOrRepo.trim()
          val workerNeedsUrl =
            provider == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER &&
              hostingAccount?.apiBaseUrl.isNullOrBlank() &&
              target.isBlank()
          if (target.isBlank() || workerNeedsUrl) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "web_target",
                label = "${provider.targetFieldLabel} Required",
                severity = SafetyCheckSeverity.BLOCKER,
                detail = "Configure ${provider.targetFieldLabel} before deploying.",
              )
          }

          val filesInOutput =
            collectPublishableFilesForInspection(
              projectRoot = projectRoot,
              savedFiles = savedFiles,
              unsavedOverrides = unsavedOverrides,
              outputDirectory = outputDir,
            )
          if (filesInOutput.isEmpty()) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "web_output_dir",
                label = "Empty Publish Directory ($outputDir)",
                severity = SafetyCheckSeverity.BLOCKER,
                detail = "No files found under \"$outputDir\". Update Output Directory or build your static bundle.",
              )
          } else {
            val hasHtmlInOutput =
              filesInOutput.any { it.equals("index.html", ignoreCase = true) }
            if (!hasHtmlInOutput && config.buildCommand.isBlank()) {
              checks +=
                DeploymentSafetyCheckItem(
                  id = "web_entry_html",
                  label = "No index.html in Output ($outputDir)",
                  severity =
                    if (project.framework == ProjectFramework.REACT_TS) SafetyCheckSeverity.BLOCKER
                    else SafetyCheckSeverity.WARNING,
                  detail =
                    if (project.framework == ProjectFramework.REACT_TS) {
                      "React/TS projects need a prebuilt dist/ directory (set Output Directory to 'dist') or a provider with a server build command."
                    } else {
                      "Publish directory '$outputDir' has no root index.html; verify your host routing."
                    },
                )
            } else {
              checks +=
                DeploymentSafetyCheckItem(
                  id = "web_output_dir",
                  label = "Publish Output Ready",
                  severity = SafetyCheckSeverity.PASS,
                  detail = "${filesInOutput.size} file(s) staged from '$outputDir'.",
                )
            }
          }
        }

        // Scoped env var awareness for target environment
        val secretEnvCount = envVariablesForEnvironment.count { it.isSecret }
        checks +=
          DeploymentSafetyCheckItem(
            id = "env_scope",
            label = "${environment.displayName} Environment Config",
            severity = SafetyCheckSeverity.PASS,
            detail =
              "${envVariablesForEnvironment.size} variable(s) scoped to ${environment.displayName} ($secretEnvCount encrypted secret(s) isolated in Vault).",
          )

        if (method == PublishingMethod.PWA_HOSTING) {
          if (!pwaReport.isInstallableReady) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "pwa_readiness",
                label = "PWA Requirements Incomplete",
                severity = SafetyCheckSeverity.BLOCKER,
                detail = pwaReport.summary,
              )
          } else {
            checks +=
              DeploymentSafetyCheckItem(
                id = "pwa_readiness",
                label = "PWA Installability Ready",
                severity = SafetyCheckSeverity.PASS,
                detail = pwaReport.summary,
              )
          }
        }
      }

      PublishingMethod.ANDROID_APK_RELEASE -> {
        if (androidCompatibility == null || !androidCompatibility.isProjectEligible) {
          checks +=
            DeploymentSafetyCheckItem(
              id = "android_compat",
              label = "Project Not APK-Compatible",
              severity = SafetyCheckSeverity.BLOCKER,
              detail = androidCompatibility?.summary ?: "Project lacks required Android Gradle app structure.",
            )
        } else if (latestVerifiedBuild == null || latestVerifiedBuild.stage != BuildStage.SUCCEEDED || !latestVerifiedBuild.isVerifiedApk) {
          checks +=
            DeploymentSafetyCheckItem(
              id = "android_apk_missing",
              label = "No Verified APK Built Yet",
              severity = SafetyCheckSeverity.BLOCKER,
              detail = "Compile an installable APK in the Build tab first before creating an APK release.",
            )
        } else {
          checks +=
            DeploymentSafetyCheckItem(
              id = "android_apk_verified",
              label = "Verified APK Artifact Available",
              severity = SafetyCheckSeverity.PASS,
              detail =
                "${latestVerifiedBuild.apkFileName ?: "app.apk"} · v${latestVerifiedBuild.versionName} (${latestVerifiedBuild.signatureKind.label}).",
            )
          if (!isApkFreshForSnapshot) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "android_apk_stale",
                label = "Workspace Edited After Last APK Build",
                severity = SafetyCheckSeverity.WARNING,
                detail = "Project files changed since this APK was compiled. Rebuild in the Build tab to ship the newest code.",
              )
          }
          if (latestVerifiedBuild.signatureKind != ApkSignatureKind.RELEASE_SIGNED) {
            checks +=
              DeploymentSafetyCheckItem(
                id = "android_debug_signing",
                label = "Debug-Signed Artifact Notice",
                severity = SafetyCheckSeverity.WARNING,
                detail =
                  "This APK is ${latestVerifiedBuild.signatureKind.label}. Production distribution stores require a release-signed keystore build.",
              )
          }
        }
      }

      PublishingMethod.SOURCE_ARCHIVE_ZIP -> {
        checks +=
          DeploymentSafetyCheckItem(
            id = "zip_ready",
            label = "Portable ZIP Archive Ready",
            severity = SafetyCheckSeverity.PASS,
            detail = "${savedFiles.count { !it.isDirectory }} file(s) ready for portable ZIP export.",
          )
      }
    }

    val hasBlockers = checks.any { it.severity == SafetyCheckSeverity.BLOCKER }
    val warnCount = checks.count { it.severity == SafetyCheckSeverity.WARNING }
    val summary =
      when {
        hasBlockers ->
          "Resolve ${checks.count { it.severity == SafetyCheckSeverity.BLOCKER }} blocking issue(s) before publishing."
        warnCount > 0 ->
          "Ready with $warnCount warning(s); explicit authorization required to proceed."
        else ->
          "All pre-publish checks passed for ${method.shortLabel} (${environment.displayName})."
      }

    return DeploymentSafetyReport(
      method = method,
      environment = environment,
      hasBlockers = hasBlockers,
      warningCount = warnCount,
      checks = checks,
      exposedSecretCount = exposedSecretCount,
      requiresExplicitAuthorization = true,
      summary = summary,
    ) to pwaReport
  }

  private fun collectPublishableFilesForInspection(
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    outputDirectory: String,
  ): List<String> {
    val ignoredPrefixes = listOf(".git/", ".oasis_git/", "node_modules/", ".gradle/", ".idea/")
    val normalizedOut = outputDirectory.trim().trim('/')
    val paths = linkedSetOf<String>()

    savedFiles
      .filter { !it.isDirectory }
      .map { it.path }
      .filterNot { p -> ignoredPrefixes.any { p.startsWith(it) } }
      .forEach { paths += it }

    unsavedOverrides.keys
      .filterNot { p -> ignoredPrefixes.any { p.startsWith(it) } }
      .forEach { paths += it }

    if (projectRoot.isDirectory) {
      projectRoot.walkTopDown()
        .onEnter { dir ->
          val rel = dir.relativeTo(projectRoot).path.replace('\\', '/')
          rel.isEmpty() || ignoredPrefixes.none { "$rel/".startsWith(it) }
        }
        .filter { it.isFile }
        .forEach { file ->
          val rel = file.relativeTo(projectRoot).path.replace('\\', '/')
          if (ignoredPrefixes.none { rel.startsWith(it) }) {
            paths += rel
          }
        }
    }

    return paths.mapNotNull { full ->
      when {
        normalizedOut.isEmpty() || normalizedOut == "." -> full
        full.startsWith("$normalizedOut/") -> full.removePrefix("$normalizedOut/")
        else -> null
      }
    }
  }
}
