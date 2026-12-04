package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.mcp.mother.WorkspaceMeasuredTarget
import com.example.data.projects.ProjectValidation
import com.example.domain.model.ApkExportPreparation
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisLoadingIndicator
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSectionHeading
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.components.OasisToastTone
import com.example.ui.components.diagnostics.ProjectDiagnosticsPanel
import com.example.ui.components.mcp.MotherCursorOverlay
import com.example.ui.components.git.ProjectGitPanel
import com.example.ui.components.projects.BuildCompatibilityPill
import com.example.ui.components.projects.MoveWorkspaceEntryDialog
import com.example.ui.components.projects.ProjectAiAssistPanel
import com.example.ui.components.projects.ProjectBuildPanel
import com.example.ui.components.projects.ProjectFileExplorerPanel
import com.example.ui.components.projects.ProjectIconBadge
import com.example.ui.components.projects.ProjectPreviewPanel
import com.example.ui.components.projects.ProjectPublishingPanel
import com.example.ui.components.projects.UnsavedTabCloseDialog
import com.example.ui.components.projects.formatExactDateTime
import com.example.ui.components.projects.formatRelativeTimestamp
import com.example.ui.state.OpenEditorTab
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.WorkspaceMode
import com.example.ui.state.WorkspaceTab
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProjectWorkspaceScreen(
  projectId: String,
  workspaceViewModel: ProjectWorkspaceViewModel,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onDuplicateProject: (String, (ProjectOperationResult<Project>) -> Unit) -> Unit,
  onArchiveProject: (String, (ProjectOperationResult<Project>) -> Unit) -> Unit,
  onRestoreProject: (String, (ProjectOperationResult<Project>) -> Unit) -> Unit,
  onDeleteProject: (String, (ProjectOperationResult<Unit>) -> Unit) -> Unit,
  onOpenDuplicatedProject: (String) -> Unit,
  onOpenProviders: () -> Unit,
  onProjectDeleted: () -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenMcpMothership: () -> Unit = {},
  onOpenCreateTeams: (String) -> Unit = {},
  teamViewModel: com.example.ui.state.TeamViewModel? = null,
  onOpenSkills: () -> Unit = {},
) {
  val colors = OasisTheme.colors
  val context = LocalContext.current
  val keyboardController = LocalSoftwareKeyboardController.current
  val uiState by workspaceViewModel.uiState.collectAsStateWithLifecycle()
  val motherManager = workspaceViewModel.motherManager
  val motherCursorsFlow = remember(motherManager) {
    motherManager?.cursors ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())
  }
  val motherCursors by motherCursorsFlow.collectAsStateWithLifecycle()

  LaunchedEffect(projectId) {
    workspaceViewModel.bindProject(projectId)
  }

  DisposableEffect(motherManager, projectId) {
    onDispose {
      motherManager?.workspaceRegistry?.clear()
    }
  }

  val workspaceListState = rememberLazyListState()

  LaunchedEffect(uiState.activeMode, uiState.activeTab) {
    if (uiState.activeMode == WorkspaceMode.MANUAL && uiState.activeTab == WorkspaceTab.PREVIEW) {
      keyboardController?.hide()
    }
    workspaceListState.scrollToItem(0)
  }

  BackHandler(onBack = onNavigateBack)

  var showNewFileDialog by remember { mutableStateOf(false) }
  var showNewFolderDialog by remember { mutableStateOf(false) }
  var pendingRenameFile by remember { mutableStateOf<ProjectFile?>(null) }
  var pendingMoveFile by remember { mutableStateOf<ProjectFile?>(null) }
  var pendingDeleteFile by remember { mutableStateOf<ProjectFile?>(null) }
  var pendingCloseDirtyTab by remember { mutableStateOf<OpenEditorTab?>(null) }
  var showDeleteProjectConfirm by remember { mutableStateOf(false) }
  var showArchiveProjectConfirm by remember { mutableStateOf(false) }
  var showClearChatConfirm by remember { mutableStateOf(false) }
  var splitCodeAndPreview by rememberSaveable(projectId) { mutableStateOf(false) }
  var splitRatio by rememberSaveable(projectId) { mutableFloatStateOf(0.5f) }

  var pendingApkExportBuildId by remember { mutableStateOf<String?>(null) }
  var pendingZipReleaseNotes by remember { mutableStateOf("") }

  val exportZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      if (uri == null) return@rememberLauncherForActivityResult
      val outStream =
        runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
      if (outStream == null) {
        onShowToast("Unable to open destination file for ZIP export.", OasisToastTone.ERROR)
        return@rememberLauncherForActivityResult
      }
      workspaceViewModel.exportProject(outStream) { result ->
        when (result) {
          is ProjectOperationResult.Success ->
            onShowToast("Exported ${result.data} project files to ZIP.", OasisToastTone.SUCCESS)
          is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
        }
      }
    }

  val exportReleaseZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      val notes = pendingZipReleaseNotes
      pendingZipReleaseNotes = ""
      if (uri == null) return@rememberLauncherForActivityResult
      val currentProject = uiState.project ?: return@rememberLauncherForActivityResult
      val safeFileName =
        ProjectValidation.sanitizePackageSegment(currentProject.name) + ".zip"
      val outStream =
        runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
      if (outStream == null) {
        onShowToast("Unable to open destination file for ZIP release.", OasisToastTone.ERROR)
        return@rememberLauncherForActivityResult
      }
      workspaceViewModel.exportSourceZipWithRelease(
        outputStream = outStream,
        fileName = safeFileName,
        releaseNotes = notes,
      ) { result ->
        when (result) {
          is ProjectOperationResult.Success ->
            onShowToast(
              "Recorded ZIP release ${result.data.artifactFileName ?: safeFileName}.",
              OasisToastTone.SUCCESS,
            )
          is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
        }
      }
    }

  val exportApkLauncher =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
      val buildId = pendingApkExportBuildId
      pendingApkExportBuildId = null
      if (uri == null || buildId == null) return@rememberLauncherForActivityResult
      val outStream =
        runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
      if (outStream == null) {
        onShowToast("Unable to open destination file for APK download.", OasisToastTone.ERROR)
        return@rememberLauncherForActivityResult
      }
      workspaceViewModel.exportApkArchive(buildId, outStream) { result ->
        when (result) {
          is ProjectOperationResult.Success ->
            onShowToast(
              "Saved ${result.data.apkFileName ?: "app.apk"} (${result.data.signatureKind.label}).",
              OasisToastTone.SUCCESS,
            )
          is ProjectOperationResult.Error ->
            onShowToast(result.message, OasisToastTone.ERROR)
        }
      }
    }

  fun launchApkDownload(preferredBuildId: String? = null) {
    workspaceViewModel.prepareApkExport(preferredBuildId) { prep ->
      when (prep) {
        is ApkExportPreparation.ReadyToSave -> {
          pendingApkExportBuildId = prep.record.id
          exportApkLauncher.launch(prep.suggestedFileName)
        }
        is ApkExportPreparation.NeedsBuildOrOpenBuildTab -> {
          workspaceViewModel.selectTab(WorkspaceTab.BUILD)
          onShowToast(prep.reason, OasisToastTone.INFO)
        }
        is ApkExportPreparation.Blocked -> {
          onShowToast(prep.reason, OasisToastTone.ERROR)
        }
      }
    }
  }

  val project = uiState.project

  if (uiState.isLoading) {
    Box(
      modifier = modifier.fillMaxSize().testTag("screen_project_workspace_loading"),
      contentAlignment = Alignment.Center,
    ) {
      OasisLoadingIndicator(message = "Loading workspace…")
    }
    return
  }

  if (project == null) {
    Box(
      modifier = modifier.fillMaxSize().padding(OasisSpacing.md).testTag("screen_project_workspace_missing"),
      contentAlignment = Alignment.Center,
    ) {
      OasisEmptyState(
        icon = Icons.Outlined.ErrorOutline,
        title = stringResource(R.string.workspace_project_not_found_title),
        description = stringResource(R.string.workspace_project_not_found_body),
        actionLabel = stringResource(R.string.workspace_back_to_projects),
        onActionClick = onNavigateBack,
        actionTestTag = "workspace_missing_back_button",
      )
    }
    return
  }

  val renderFileExplorer: @Composable () -> Unit = {
    ProjectFileExplorerPanel(
      files = uiState.files,
      expandedFolders = uiState.expandedFolders,
      openTabs = uiState.openTabs,
      activeTab = uiState.activeEditorTab,
      recentFilePaths = uiState.recentFilePaths,
      dirtyTabPaths = uiState.dirtyTabPaths,
      isSavingFile = uiState.isSavingFile,
      searchQuery = uiState.fileSearchQuery,
      onSearchQueryChange = workspaceViewModel::onFileSearchQueryChange,
      onToggleFolder = workspaceViewModel::toggleFolder,
      onSelectFile = workspaceViewModel::selectFile,
      onSelectTab = workspaceViewModel::selectEditorTab,
      onRequestCloseTab = { tab ->
        if (!workspaceViewModel.closeEditorTab(tab.path, forceDiscard = false)) {
          pendingCloseDirtyTab = tab
        }
      },
      onOpenRecentPath = workspaceViewModel::openFileByPath,
      onTextFieldValueChange = { value, smart ->
        workspaceViewModel.onEditorTextFieldValueChange(value, applySmartTransforms = smart)
      },
      onReplaceFullText = { text, sel ->
        workspaceViewModel.replaceActiveTabText(text, sel, forceUndoBoundary = true)
      },
      onInsertSnippet = { snippet, offset ->
        workspaceViewModel.applyEditorSnippet(snippet, offset)
      },
      onIndent = workspaceViewModel::indentActiveSelection,
      onOutdent = workspaceViewModel::outdentActiveSelection,
      onSelectAll = workspaceViewModel::selectAllActiveTab,
      onUndo = { workspaceViewModel.undoActiveTab() },
      onRedo = { workspaceViewModel.redoActiveTab() },
      onToggleFold = workspaceViewModel::toggleFoldBlock,
      onExpandAllFolds = workspaceViewModel::expandAllFolds,
      onSaveFileClick = { force ->
        workspaceViewModel.saveSelectedFile(forceOverwrite = force) { result ->
          when (result) {
            is ProjectOperationResult.Success ->
              onShowToast("Saved ${result.data.path}", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error ->
              onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
      onDiscardFileChangesClick = {
        workspaceViewModel.discardSelectedFileChanges()
        onShowToast("Reverted unsaved edits", OasisToastTone.INFO)
      },
      onReloadFromDiskClick = {
        val activePath = uiState.activeTabPath ?: return@ProjectFileExplorerPanel
        workspaceViewModel.reloadTabFromDisk(activePath) { result ->
          when (result) {
            is ProjectOperationResult.Success ->
              onShowToast("Reloaded $activePath from disk", OasisToastTone.INFO)
            is ProjectOperationResult.Error ->
              onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
      onNewFileClick = { showNewFileDialog = true },
      onNewFolderClick = { showNewFolderDialog = true },
      onRenameFileClick = { file -> pendingRenameFile = file },
      onMoveFileClick = { file -> pendingMoveFile = file },
      onDeleteFileClick = { file -> pendingDeleteFile = file },
    )
  }

  val renderPreviewPanel: @Composable () -> Unit = {
    val unsavedOverride =
      uiState.selectedFile
        ?.takeIf { uiState.hasUnsavedChanges }
        ?.let { it.path to uiState.editorContent }
    ProjectPreviewPanel(
      project = project,
      files = uiState.files,
      selectedFile = uiState.selectedFile,
      unsavedContentOverride = unsavedOverride,
      previewSession = uiState.previewSession,
      previewConfig = uiState.previewConfig,
      onRunPreview = {
        workspaceViewModel.runPreview { res ->
          if (res is ProjectOperationResult.Error) {
            onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onStopPreview = workspaceViewModel::stopPreview,
      onReloadPreview = {
        workspaceViewModel.reloadPreview { res ->
          if (res is ProjectOperationResult.Error) {
            onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onCheckDependencies = {
        workspaceViewModel.inspectOrAttemptDependencyInstall { res ->
          when (res) {
            is ProjectOperationResult.Success -> onShowToast(res.data, OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onSavePreviewConfig = { entry, port ->
        workspaceViewModel.setPreviewEntryOverride(entry)
        workspaceViewModel.setPreviewRequestedPort(port)
        onShowToast("Saved preview runtime settings", OasisToastTone.SUCCESS)
      },
      onToggleAutoReload = workspaceViewModel::setPreviewAutoReload,
      onSelectViewportPreset = workspaceViewModel::setPreviewViewportPreset,
      onReportDiagnostic = workspaceViewModel::reportPreviewWebDiagnostic,
      onClearDiagnostics = workspaceViewModel::clearPreviewDiagnostics,
      onOpenFileInEditor = { path -> workspaceViewModel.openFileByPath(path) },
      onOpenFilesTab = { workspaceViewModel.selectTab(WorkspaceTab.FILES) },
      motherWebBridge = motherManager?.webBridge,
      motherCursors = motherCursors,
      onPauseMotherAgent = workspaceViewModel::pauseMotherAgent,
      onStopMotherAgent = workspaceViewModel::unregisterMotherAgent,
    )
  }

  MotherCursorOverlay(
    cursors = motherCursors,
    activeEnvironmentFilter = MotherEnvironmentType.OASIS_WORKSPACE,
    onPauseAgent = workspaceViewModel::pauseMotherAgent,
    onRemoveAgent = workspaceViewModel::unregisterMotherAgent,
    modifier = modifier.fillMaxSize().testTag("screen_project_workspace_overlay"),
  ) {
  BoxWithConstraints(
    modifier =
      Modifier
        .fillMaxSize()
        .onGloballyPositioned { coords ->
          motherManager?.workspaceRegistry?.updateContainerSize(
            coords.size.width.toFloat(),
            coords.size.height.toFloat(),
          )
        }
        .testTag("screen_project_workspace"),
  ) {
    val isWideViewport = maxWidth >= 680.dp
    val showWideSplit =
      isWideViewport &&
        splitCodeAndPreview &&
        uiState.activeMode == WorkspaceMode.MANUAL &&
        (uiState.activeTab == WorkspaceTab.FILES || uiState.activeTab == WorkspaceTab.PREVIEW)

    Column(
      modifier = Modifier.fillMaxSize(),
    ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
      verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      // Compact Shared Project Identity + Working Mode Switcher
      OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ProjectIconBadge(iconKey = project.iconKey, size = 38.dp)
          Spacer(Modifier.width(OasisSpacing.sm))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = project.name,
              style = MaterialTheme.typography.titleMedium,
              color = colors.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("workspace_project_title"),
            )
            Text(
              text = "${project.type.displayName} · ${project.framework.displayName}",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BuildCompatibilityPill(compatibility = project.buildCompatibility)
        }

        if (project.archived || project.category.isNotBlank() || uiState.anyTabHasUnsavedChanges || uiState.gitState.isInitialized) {
          Spacer(Modifier.height(6.dp))
          Row(
            horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (uiState.gitState.isInitialized) {
              val changeCount = uiState.gitState.totalChangesCount
              Text(
                text =
                  if (changeCount > 0) "git:${uiState.gitState.currentBranch} ($changeCount)"
                  else "git:${uiState.gitState.currentBranch}",
                style = OasisCodeTypography.codeSmall,
                color =
                  if (uiState.gitState.conflictingEntries.isNotEmpty()) colors.statusWarning
                  else colors.textSecondary,
                modifier = Modifier.testTag("workspace_git_branch_chip"),
              )
            }
            if (project.archived) {
              Text(
                text = "Archived",
                style = MaterialTheme.typography.labelSmall,
                color = colors.statusWarning,
              )
            }
            if (project.category.isNotBlank()) {
              Text(
                text = project.category,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
              )
            }
            if (uiState.anyTabHasUnsavedChanges) {
              val dirtyCount = uiState.dirtyTabPaths.size
              Text(
                text =
                  if (dirtyCount > 1) "· $dirtyCount unsaved files"
                  else "· Unsaved edits in ${uiState.selectedFile?.name ?: "file"}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.statusWarning,
              )
            }
          }
        }
      }

      // Unified Working Mode Switcher (Manual Coding vs AI-Assisted Coding on the SAME project)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisPillChip(
          label = WorkspaceMode.MANUAL.label,
          selected = uiState.activeMode == WorkspaceMode.MANUAL,
          leadingIcon = Icons.Outlined.Code,
          onClick = { workspaceViewModel.selectMode(WorkspaceMode.MANUAL) },
          modifier =
            Modifier
              .weight(1f)
              .onGloballyPositioned { coords ->
                val p = coords.positionInRoot()
                motherManager?.workspaceRegistry?.registerTarget(
                  WorkspaceMeasuredTarget(
                    nodeId = "workspace_mode_manual",
                    label = WorkspaceMode.MANUAL.label,
                    role = "tab",
                    left = p.x,
                    top = p.y,
                    right = p.x + coords.size.width,
                    bottom = p.y + coords.size.height,
                    clickable = true,
                    onActivate = {
                      workspaceViewModel.selectMode(WorkspaceMode.MANUAL)
                      Result.success("Switched Workspace to Manual Coding")
                    },
                  )
                )
              }
              .testTag("workspace_mode_manual"),
        )
        OasisPillChip(
          label = WorkspaceMode.AI_ASSIST.label,
          selected = uiState.activeMode == WorkspaceMode.AI_ASSIST,
          leadingIcon = Icons.Outlined.AutoAwesome,
          onClick = { workspaceViewModel.selectMode(WorkspaceMode.AI_ASSIST) },
          modifier =
            Modifier
              .weight(1f)
              .onGloballyPositioned { coords ->
                val p = coords.positionInRoot()
                motherManager?.workspaceRegistry?.registerTarget(
                  WorkspaceMeasuredTarget(
                    nodeId = "workspace_mode_ai",
                    label = WorkspaceMode.AI_ASSIST.label,
                    role = "tab",
                    left = p.x,
                    top = p.y,
                    right = p.x + coords.size.width,
                    bottom = p.y + coords.size.height,
                    clickable = true,
                    onActivate = {
                      workspaceViewModel.selectMode(WorkspaceMode.AI_ASSIST)
                      Result.success("Switched Workspace to AI Assist")
                    },
                  )
                )
              }
              .testTag("workspace_mode_ai"),
        )
      }

      if (uiState.activeMode == WorkspaceMode.MANUAL) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          WorkspaceTab.entries.forEach { tab ->
            OasisPillChip(
              label = tab.label,
              selected = uiState.activeTab == tab,
              onClick = { workspaceViewModel.selectTab(tab) },
              modifier =
                Modifier
                  .onGloballyPositioned { coords ->
                    val p = coords.positionInRoot()
                    motherManager?.workspaceRegistry?.registerTarget(
                      WorkspaceMeasuredTarget(
                        nodeId = "workspace_tab_${tab.name.lowercase()}",
                        label = "${tab.label} tab",
                        role = "tab",
                        left = p.x,
                        top = p.y,
                        right = p.x + coords.size.width,
                        bottom = p.y + coords.size.height,
                        clickable = true,
                        onActivate = {
                          workspaceViewModel.selectTab(tab)
                          Result.success("Opened ${tab.label} tab")
                        },
                      )
                    )
                  }
                  .testTag("workspace_tab_${tab.name.lowercase()}"),
            )
          }
          if (isWideViewport && (uiState.activeTab == WorkspaceTab.FILES || uiState.activeTab == WorkspaceTab.PREVIEW)) {
            OasisPillChip(
              label = "Split Code & Preview",
              selected = splitCodeAndPreview,
              onClick = { splitCodeAndPreview = !splitCodeAndPreview },
              modifier = Modifier.testTag("workspace_split_preview_toggle"),
            )
            if (splitCodeAndPreview) {
              OasisPillChip(
                label = "${(splitRatio * 100).toInt()}/${((1f - splitRatio) * 100).toInt()}",
                selected = false,
                onClick = {
                  splitRatio =
                    when {
                      splitRatio < 0.45f -> 0.5f
                      splitRatio < 0.55f -> 0.6f
                      else -> 0.4f
                    }
                },
                modifier = Modifier.testTag("workspace_split_ratio_button"),
              )
            }
          }
        }
      }
    }

    if (showWideSplit) {
      Row(
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(bottom = bottomContentPadding)
            .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.xs)
            .testTag("workspace_split_container"),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.md),
      ) {
        Column(
          modifier =
            Modifier
              .weight(splitRatio)
              .fillMaxHeight()
              .verticalScroll(rememberScrollState()),
        ) {
          renderFileExplorer()
        }
        Column(
          modifier =
            Modifier
              .weight(1f - splitRatio)
              .fillMaxHeight()
              .verticalScroll(rememberScrollState()),
        ) {
          renderPreviewPanel()
        }
      }
    } else {
      LazyColumn(
        state = workspaceListState,
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(bottom = bottomContentPadding)
            .onGloballyPositioned { coords ->
              val p = coords.positionInRoot()
              motherManager?.workspaceRegistry?.registerTarget(
                WorkspaceMeasuredTarget(
                  nodeId = "workspace_body_list",
                  label = "Workspace Scrollable Pane",
                  role = "list",
                  left = p.x,
                  top = p.y,
                  right = p.x + coords.size.width,
                  bottom = p.y + coords.size.height,
                  clickable = false,
                  scrollable = true,
                  onScrollBy = { _, dy ->
                    val consumed = workspaceListState.scrollBy(dy)
                    Result.success("Scrolled workspace list by ${consumed.toInt()}px")
                  },
                )
              )
            }
            .testTag("workspace_body_list"),
        contentPadding =
          PaddingValues(
            start = OasisSpacing.md,
            end = OasisSpacing.md,
            top = OasisSpacing.xs,
            bottom = OasisSpacing.lg,
          ),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.md),
      ) {
      if (uiState.activeMode == WorkspaceMode.AI_ASSIST) {
        item {
          ProjectAiAssistPanel(
            project = project,
            files = uiState.files,
            selectedFile = uiState.selectedFile,
            aiProviders = uiState.aiProviders,
            selectedAiProvider = uiState.selectedAiProvider,
            aiModelsForProvider = uiState.aiModelsForProvider,
            selectedAiModel = uiState.selectedAiModel,
            conversations = uiState.conversations,
            activeConversation = uiState.activeConversation,
            aiMessages = uiState.aiMessages,
            changeSets = uiState.changeSets,
            promptInput = uiState.aiPromptInput,
            includeActiveFileInContext = uiState.includeActiveFileInContext,
            attachedContextPaths = uiState.attachedContextPaths,
            isSending = uiState.isAiSending,
            generationStatus = uiState.generationStatus,
            streamingAssistantText = uiState.streamingAssistantText,
            liveToolTraces = uiState.liveToolTraces,
            confirmDestructiveActions = confirmDestructiveActions,
            applyingChangeSetId = uiState.applyingChangeSetId,
            onSelectAiProvider = workspaceViewModel::selectAiProvider,
            onSelectAiModel = workspaceViewModel::selectAiModel,
            onCreateConversation = { title ->
              workspaceViewModel.createConversation(title) { result ->
                if (result is ProjectOperationResult.Error) {
                  onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onSelectConversation = workspaceViewModel::selectConversation,
            onRenameConversation = { convId, newTitle ->
              workspaceViewModel.renameConversation(convId, newTitle) { result ->
                when (result) {
                  is ProjectOperationResult.Success ->
                    onShowToast("Renamed conversation", OasisToastTone.SUCCESS)
                  is ProjectOperationResult.Error ->
                    onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onDeleteConversation = { convId ->
              workspaceViewModel.deleteConversation(convId) { result ->
                if (result is ProjectOperationResult.Success) {
                  onShowToast("Deleted conversation", OasisToastTone.INFO)
                }
              }
            },
            onCloseConversation = workspaceViewModel::closeActiveConversation,
            onPromptChange = workspaceViewModel::onAiPromptChange,
            onToggleIncludeActiveFile = workspaceViewModel::toggleIncludeActiveFile,
            onToggleAttachedPath = workspaceViewModel::toggleAttachedContextFile,
            onSendPrompt = {
              workspaceViewModel.sendAiPrompt { result ->
                if (result is ProjectOperationResult.Error) {
                  onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onStopGeneration = workspaceViewModel::stopAiGeneration,
            onApplyChangeSet = { changeSetId, forceOverwrite ->
              workspaceViewModel.applyChangeSet(changeSetId, forceOverwrite) { result ->
                when (result) {
                  is ProjectOperationResult.Success -> {
                    val report = result.data
                    val msg =
                      if (report.skippedConflicts.isNotEmpty()) {
                        "Applied ${report.appliedPaths.size} file(s); ${report.skippedConflicts.size} conflict(s) skipped."
                      } else {
                        "Applied ${report.appliedPaths.size} file(s) to workspace."
                      }
                    onShowToast(msg, OasisToastTone.SUCCESS)
                  }
                  is ProjectOperationResult.Error ->
                    onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onRejectChangeSet = { changeSetId ->
              workspaceViewModel.rejectChangeSet(changeSetId) { result ->
                when (result) {
                  is ProjectOperationResult.Success ->
                    onShowToast("Rejected change set", OasisToastTone.INFO)
                  is ProjectOperationResult.Error ->
                    onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onApplySingleFileChange = { changeSetId, path, forceOverwrite ->
              workspaceViewModel.applySingleFileChange(changeSetId, path, forceOverwrite) { result ->
                when (result) {
                  is ProjectOperationResult.Success ->
                    onShowToast("Applied change to $path", OasisToastTone.SUCCESS)
                  is ProjectOperationResult.Error ->
                    onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onRejectSingleFileChange = { changeSetId, path ->
              workspaceViewModel.rejectSingleFileChange(changeSetId, path) { result ->
                when (result) {
                  is ProjectOperationResult.Success ->
                    onShowToast("Rejected change for $path", OasisToastTone.INFO)
                  is ProjectOperationResult.Error ->
                    onShowToast(result.message, OasisToastTone.ERROR)
                }
              }
            },
            onOpenFileInManual = workspaceViewModel::openFileByPath,
            onClearChat = {
              if (confirmDestructiveActions) {
                showClearChatConfirm = true
              } else {
                workspaceViewModel.clearAiConversation {
                  onShowToast("Cleared conversation messages.", OasisToastTone.INFO)
                }
              }
            },
            onOpenProviders = onOpenProviders,
            routingPolicy = uiState.routingPolicy,
            selectedTaskType = uiState.selectedTaskType,
            activeRoutingDecision = uiState.activeRoutingDecision,
            lastFailoverBanner = uiState.lastFailoverBanner,
            lastTokenUsageRecord = uiState.lastTokenUsageRecord,
            projectRequestHistory = uiState.projectRequestHistory,
            projectUsageSummary = uiState.projectUsageSummary,
            onSetRoutingMode = workspaceViewModel::setRoutingMode,
            onSelectTaskType = workspaceViewModel::selectTaskType,
            onDismissFailoverBanner = workspaceViewModel::dismissFailoverBanner,
            onClearProjectHistory = {
              workspaceViewModel.clearProjectRequestHistory()
              onShowToast("Cleared project request history.", OasisToastTone.INFO)
            },
            workflowState = uiState.workflowState,
            onSelectAiSubTab = workspaceViewModel::selectAiSubTab,
            onWorkflowPromptChange = workspaceViewModel::onWorkflowPromptChange,
            onToggleWorkflowUseExternalAiPlanner =
              workspaceViewModel::toggleWorkflowUseExternalAiPlanner,
            onGenerateWorkflowPlan = {
              workspaceViewModel.planWorkflow(switchToWorkflowTab = true) { res ->
                when (res) {
                  is ProjectOperationResult.Success ->
                    onShowToast(
                      "Created plan with ${res.data.tasks.size} task(s).",
                      OasisToastTone.SUCCESS,
                    )
                  is ProjectOperationResult.Error ->
                    onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onPlanWorkflowFromChatPrompt = {
              workspaceViewModel.planWorkflow(
                promptOverride = uiState.aiPromptInput,
                switchToWorkflowTab = true,
              ) { res ->
                when (res) {
                  is ProjectOperationResult.Success ->
                    onShowToast(
                      "Planned workflow (${res.data.tasks.size} tasks).",
                      OasisToastTone.SUCCESS,
                    )
                  is ProjectOperationResult.Error ->
                    onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onSelectWorkflowRun = workspaceViewModel::selectWorkflowRun,
            onAuthorizeAndRunWorkflow = { workflowId ->
              workspaceViewModel.authorizeAndRunWorkflow(workflowId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onRunNextWorkflowTask = { workflowId ->
              workspaceViewModel.runNextWorkflowTask(workflowId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onRunSpecificWorkflowTask = { workflowId, taskId, isRetry ->
              workspaceViewModel.runSpecificWorkflowTask(workflowId, taskId, isRetry) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onPauseWorkflow = { workflowId ->
              workspaceViewModel.pauseWorkflow(workflowId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onResumeWorkflow = { workflowId ->
              workspaceViewModel.resumeWorkflow(workflowId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onCancelWorkflow = { workflowId ->
              workspaceViewModel.cancelWorkflow(workflowId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onSkipWorkflowTask = { workflowId, taskId ->
              workspaceViewModel.skipWorkflowTask(workflowId, taskId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onVerifyWorkflowTask = { workflowId, taskId ->
              workspaceViewModel.verifyWorkflowTask(workflowId, taskId) { res ->
                if (res is ProjectOperationResult.Error) {
                  onShowToast(res.message, OasisToastTone.ERROR)
                }
              }
            },
            onDeleteWorkflow = { workflowId ->
              workspaceViewModel.deleteWorkflowRun(workflowId)
              onShowToast("Deleted workflow plan.", OasisToastTone.INFO)
            },
            onDismissWorkflowBanner = workspaceViewModel::dismissWorkflowBanner,
            contextBudget = uiState.contextBudget,
            pendingApprovals = uiState.pendingApprovals,
            onApprovePendingAction = workspaceViewModel::approvePendingAction,
            onDenyPendingAction = workspaceViewModel::denyPendingAction,
            onOpenMcpMothership = onOpenMcpMothership,
            onOpenCreateTeams = { onOpenCreateTeams(project.id) },
            teamViewModel = teamViewModel,
            installedSkills = uiState.installedSkills,
            projectAssignedSkillIds = uiState.projectAssignedSkillIds,
            selectedWorkspaceSkillIds = uiState.selectedWorkspaceSkillIds,
            lastActiveSkillSlugs = uiState.lastActiveSkillSlugs,
            onToggleWorkspaceSkill = workspaceViewModel::toggleWorkspaceSkillSelection,
            onToggleProjectSkill = workspaceViewModel::toggleProjectSkillAssignment,
            onOpenSkills = onOpenSkills,
          )
        }
      } else {
        when (uiState.activeTab) {
          WorkspaceTab.FILES -> {
            item {
              renderFileExplorer()
            }
          }

          WorkspaceTab.GIT -> {
            item {
              ProjectGitPanel(
                project = project,
                gitState = uiState.gitState,
                commits = uiState.gitCommits,
                conflicts = uiState.gitConflicts,
                workingDiffs = uiState.gitWorkingDiffs,
                selectedCommitDetails = uiState.selectedGitCommitDetails,
                compareDiffs = uiState.gitCompareDiffs,
                compareLabel = uiState.gitCompareLabel,
                commitMessageInput = uiState.gitCommitMessageInput,
                dirtyTabPaths = uiState.dirtyTabPaths,
                authorSettings = uiState.gitAuthorSettings,
                githubSession = uiState.githubSession,
                githubRepositories = uiState.githubRepositories,
                activeDevicePrompt = uiState.activeDevicePrompt,
                isBusy = uiState.isGitBusy,
                confirmDestructiveActions = confirmDestructiveActions,
                onRefreshGit = workspaceViewModel::refreshGitState,
                onInitRepository = { branch, initialCommit, onResult ->
                  workspaceViewModel.initGitRepository(branch, initialCommit, onResult)
                },
                onCommitMessageChange = workspaceViewModel::onGitCommitMessageChange,
                onSuggestCommitMessage = workspaceViewModel::suggestGitCommitMessage,
                onStagePaths = { paths, onResult -> workspaceViewModel.stageGitPaths(paths, onResult) },
                onStageAll = { onResult -> workspaceViewModel.stageAllGitChanges(onResult) },
                onUnstagePaths = { paths, onResult -> workspaceViewModel.unstageGitPaths(paths, onResult) },
                onUnstageAll = { onResult -> workspaceViewModel.unstageAllGitChanges(onResult) },
                onCommitStaged = { onResult ->
                  workspaceViewModel.commitStagedChanges(explicitMessage = null, onResult = onResult)
                },
                onDiscardFileChanges = { path, confirmed, onResult ->
                  workspaceViewModel.discardGitFileChanges(path, confirmed, onResult)
                },
                onLoadCommitDetails = { commitId, onResult ->
                  workspaceViewModel.loadGitCommitDetails(commitId, onResult)
                },
                onClearCommitDetails = workspaceViewModel::clearGitCommitDetails,
                onCompareCommits = { base, target, onResult ->
                  workspaceViewModel.compareGitCommits(base, target, onResult)
                },
                onClearComparison = workspaceViewModel::clearGitComparison,
                onInspectHistoricalFile = { commitId, path, onResult ->
                  workspaceViewModel.inspectHistoricalFileVersion(commitId, path, onResult)
                },
                onEvaluateRestorePrecondition = { label, paths, onResult ->
                  workspaceViewModel.evaluateGitRestorePrecondition(label, paths, onResult)
                },
                onRestoreFileFromCommit = { commitId, path, preserve, confirmed, onResult ->
                  workspaceViewModel.restoreFileFromCommit(commitId, path, preserve, confirmed, onResult)
                },
                onRestoreProjectToCommit = { commitId, preserve, confirmed, onResult ->
                  workspaceViewModel.restoreProjectToCommit(commitId, preserve, confirmed, onResult)
                },
                onCreateBranch = { name, checkout, onResult ->
                  workspaceViewModel.createGitBranch(name, checkout, onResult)
                },
                onSwitchBranch = { name, onResult ->
                  workspaceViewModel.switchGitBranch(name, onResult)
                },
                onDeleteBranch = { name, force, onResult ->
                  workspaceViewModel.deleteGitBranch(name, force, onResult)
                },
                onMergeBranch = { source, onResult ->
                  workspaceViewModel.mergeGitBranch(source, onResult)
                },
                onResolveConflict = { path, choice, custom, onResult ->
                  workspaceViewModel.resolveGitConflict(path, choice, custom, onResult)
                },
                onFinalizeMerge = { msg, onResult ->
                  workspaceViewModel.finalizeGitMergeCommit(msg, onResult)
                },
                onLinkRemote = { url, branch, onResult ->
                  workspaceViewModel.linkGitRemote(url, branch, onResult)
                },
                onUnlinkRemote = { onResult -> workspaceViewModel.unlinkGitRemote(onResult) },
                onCreateGitHubRepo = { name, desc, isPrivate, onResult ->
                  workspaceViewModel.createGitHubRepoAndLink(name, desc, isPrivate, onResult)
                },
                onFetchRemote = { onResult -> workspaceViewModel.fetchGitRemote(onResult) },
                onPullRemote = { onResult -> workspaceViewModel.pullGitRemote(onResult) },
                onPushRemote = { onResult -> workspaceViewModel.pushGitRemote(onResult) },
                onRefreshGitHubRepos = { onResult ->
                  workspaceViewModel.refreshGitHubRepositories(onResult)
                },
                onSaveGitAuthor = { name, email, clientId, onResult ->
                  workspaceViewModel.saveGitAuthorSettings(name, email, clientId, onResult)
                },
                onConnectToken = { token, apiBase, onResult ->
                  workspaceViewModel.connectGitHubWithToken(token, apiBase, onResult)
                },
                onStartDeviceFlow = { clientId, onResult ->
                  workspaceViewModel.startGitHubDeviceFlow(clientId = clientId, onResult = onResult)
                },
                onPollDeviceFlow = { onResult -> workspaceViewModel.pollGitHubDeviceFlow(onResult) },
                onDismissDevicePrompt = workspaceViewModel::clearGitHubDevicePrompt,
                onDisconnectGitHub = { onResult -> workspaceViewModel.disconnectGitHub(onResult) },
                onOpenFileInEditor = { path -> workspaceViewModel.openFileByPath(path) },
                onShowToast = onShowToast,
              )
            }
          }

          WorkspaceTab.PREVIEW -> {
            item {
              renderPreviewPanel()
            }
          }

          WorkspaceTab.BUILD -> {
            item {
              ProjectBuildPanel(
                project = project,
                compatibilityReport = uiState.buildCompatibilityReport,
                environmentReport = uiState.buildEnvironmentReport,
                buildConfig = uiState.buildConfig,
                runnerSettings = uiState.buildRunnerSettings,
                activeBuildStatus = uiState.activeBuildStatus,
                buildHistory = uiState.buildHistory,
                onRefreshEnvironment = {
                  workspaceViewModel.refreshBuildEnvironment { report ->
                    val tone =
                      if (report.workerReachable) OasisToastTone.SUCCESS else OasisToastTone.INFO
                    onShowToast(report.summary, tone)
                  }
                },
                onSaveWorkerSettings = { url, token, clear ->
                  workspaceViewModel.saveBuildWorkerSettings(url, token, clear) { res ->
                    when (res) {
                      is ProjectOperationResult.Success -> {
                        val tone =
                          if (res.data.workerReachable) OasisToastTone.SUCCESS
                          else OasisToastTone.INFO
                        onShowToast(res.data.summary, tone)
                      }
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onSaveBuildConfig = { updatedCfg, syncFiles ->
                  workspaceViewModel.saveBuildConfiguration(updatedCfg, syncFiles) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast("Saved Android build settings", OasisToastTone.SUCCESS)
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onStartBuild = { variant, releaseSigning ->
                  workspaceViewModel.startApkBuild(variant, releaseSigning) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast(
                          "Built ${res.data.apkFileName ?: "APK"} (${res.data.signatureKind.label})",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onCancelBuild = workspaceViewModel::cancelApkBuild,
                onDownloadApk = { record -> launchApkDownload(record.id) },
                onDeleteBuildRecord = { buildId ->
                  workspaceViewModel.deleteBuildRecord(buildId)
                  onShowToast("Removed build record", OasisToastTone.INFO)
                },
                onExportSourceZipFallback = {
                  val safeFileName =
                    ProjectValidation.sanitizePackageSegment(project.name) + ".zip"
                  exportZipLauncher.launch(safeFileName)
                },
                onOpenFileInEditor = { path -> workspaceViewModel.openFileByPath(path) },
                onCopyLogsToast = {
                  onShowToast("Copied build output logs", OasisToastTone.INFO)
                },
              )
            }
          }

          WorkspaceTab.PUBLISH -> {
            item {
              ProjectPublishingPanel(
                project = project,
                publishingSupport = uiState.publishingSupport,
                publishingConfig = uiState.publishingConfig,
                hostingAccounts = uiState.hostingAccounts,
                githubSession = uiState.githubSession,
                envVariables = uiState.envVariables,
                deployments = uiState.deployments,
                activeDeploymentStatus = uiState.activeDeploymentStatus,
                releases = uiState.releases,
                pwaReport = uiState.pwaReport,
                safetyReport = uiState.safetyReport,
                androidCompatibility = uiState.buildCompatibilityReport,
                activeBuildStatus = uiState.activeBuildStatus,
                buildHistory = uiState.buildHistory,
                isBusy = uiState.isPublishingBusy,
                onRefreshSafety = {
                  workspaceViewModel.refreshPublishingInspection()
                  onShowToast("Refreshed pre-publish safety inspection.", OasisToastTone.INFO)
                },
                onSaveConfig = { updatedCfg ->
                  workspaceViewModel.savePublishingConfig(updatedCfg) { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onConnectHostingAccount = { providerKind, label, apiBaseUrl, rawToken ->
                  workspaceViewModel.connectHostingAccount(
                    providerKind = providerKind,
                    label = label,
                    apiBaseUrl = apiBaseUrl,
                    rawToken = rawToken,
                  ) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast(
                          "Connected ${res.data.label} (${res.data.providerKind.displayName}).",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onDeleteHostingAccount = { accountId ->
                  workspaceViewModel.deleteHostingAccount(accountId) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast("Removed hosting account.", OasisToastTone.INFO)
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onSaveEnvVariable = { env, key, value, isSecret ->
                  workspaceViewModel.savePublishingEnvVariable(
                    environment = env,
                    key = key,
                    value = value,
                    isSecret = isSecret,
                  ) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast(
                          "Saved ${res.data.key} for ${res.data.environment.displayName}.",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onDeleteEnvVariable = { varId ->
                  workspaceViewModel.deletePublishingEnvVariable(varId) {
                    onShowToast("Removed environment variable.", OasisToastTone.INFO)
                  }
                },
                onAuthorizeAndDeployWeb = {
                  workspaceViewModel.authorizeAndDeployWeb { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast(
                          "Deployed live: ${res.data.publishedUrl ?: res.data.stage.label}",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onCancelDeployment = workspaceViewModel::cancelWebDeployment,
                onCreateAndroidApkRelease = { buildId, releaseName, releaseNotes ->
                  workspaceViewModel.createAndroidApkRelease(
                    buildRecordId = buildId,
                    releaseName = releaseName,
                    releaseNotes = releaseNotes,
                  ) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast(
                          "Recorded release: ${res.data.releaseName}",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onRequestZipReleaseExport = { notes ->
                  pendingZipReleaseNotes = notes
                  val safeFileName =
                    ProjectValidation.sanitizePackageSegment(project.name) + ".zip"
                  exportReleaseZipLauncher.launch(safeFileName)
                },
                onDownloadApk = { buildId -> launchApkDownload(preferredBuildId = buildId) },
                onDeleteReleaseRecord = { releaseId ->
                  workspaceViewModel.deleteReleaseRecord(releaseId)
                  onShowToast("Removed release record.", OasisToastTone.INFO)
                },
                onOpenBuildTab = { workspaceViewModel.selectTab(WorkspaceTab.BUILD) },
                onOpenGitTab = { workspaceViewModel.selectTab(WorkspaceTab.GIT) },
                onOpenFileInEditor = { path -> workspaceViewModel.openFileByPath(path) },
                onAssistPwaWithAi = {
                  workspaceViewModel.assistPublishingPwaGapsWithAi { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.INFO)
                    }
                  }
                },
                onAssistFailureWithAi = { failedDep ->
                  workspaceViewModel.assistDeploymentFailureWithAi(failedDep) { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.INFO)
                    }
                  }
                },
                onDraftReleaseNotesWithAi = {
                  workspaceViewModel.draftReleaseNotesWithAi { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.INFO)
                    }
                  }
                },
                onCopiedToast = { msg -> onShowToast(msg, OasisToastTone.INFO) },
              )
            }
          }

          WorkspaceTab.DIAGNOSTICS -> {
            item {
              ProjectDiagnosticsPanel(
                project = project,
                snapshot = uiState.diagnosticsState,
                isBusy = uiState.isDiagnosticsBusy,
                hasUnsavedEdits = uiState.anyTabHasUnsavedChanges,
                confirmDestructiveActions = confirmDestructiveActions,
                onRunDiagnostics = {
                  workspaceViewModel.runDiagnostics { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast("Diagnostics complete: ${res.data.summary}", OasisToastTone.INFO)
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onRunAutomatedTests = {
                  workspaceViewModel.runAutomatedTests { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        onShowToast("Checks complete: ${res.data.summary}", OasisToastTone.INFO)
                      is ProjectOperationResult.Error ->
                        onShowToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onCancelDiagnostics = workspaceViewModel::cancelDiagnostics,
                onSelectSeverityFilter = workspaceViewModel::setDiagnosticsSeverityFilter,
                onSelectCategoryFilter = workspaceViewModel::setDiagnosticsCategoryFilter,
                onSelectHistoryRun = workspaceViewModel::selectDiagnosticHistoryRun,
                onClearHistory = {
                  workspaceViewModel.clearDiagnosticsHistory {
                    onShowToast("Diagnostic history cleared", OasisToastTone.INFO)
                  }
                },
                onOpenFileAtLine = { path, line, col ->
                  workspaceViewModel.openFileAtLine(path, line, col)
                },
                onInvestigateWithAi = { issue ->
                  workspaceViewModel.investigateDiagnosticWithAi(issue) { res ->
                    if (res is ProjectOperationResult.Error) {
                      onShowToast(res.message, OasisToastTone.INFO)
                    }
                  }
                },
                onCopiedToast = {
                  onShowToast("Copied diagnostic details", OasisToastTone.INFO)
                },
              )
            }
          }

          WorkspaceTab.OVERVIEW -> {
            item {
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                Text(
                  text = "Description",
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                  text = project.description.ifBlank { "No description added yet. Update it in Config." },
                  style = MaterialTheme.typography.bodyMedium,
                  color = if (project.description.isBlank()) colors.textMuted else colors.textSecondary,
                )
                Spacer(Modifier.height(OasisSpacing.sm))
                HorizontalDivider(color = colors.divider)
                Spacer(Modifier.height(OasisSpacing.sm))

                InfoKeyValueRow("Files", "${uiState.files.count { !it.isDirectory }} files")
                Spacer(Modifier.height(4.dp))
                InfoKeyValueRow("Runtime", project.runtime)
                Spacer(Modifier.height(4.dp))
                InfoKeyValueRow("Target Output", stringResource(R.string.dashboard_info_target_value))
                Spacer(Modifier.height(4.dp))
                InfoKeyValueRow("Created", formatExactDateTime(project.createdAtEpochMs))
                Spacer(Modifier.height(4.dp))
                InfoKeyValueRow("Last Modified", formatRelativeTimestamp(project.updatedAtEpochMs))
                if (project.lastOpenedAtEpochMs != null) {
                  Spacer(Modifier.height(4.dp))
                  InfoKeyValueRow("Last Opened", formatRelativeTimestamp(project.lastOpenedAtEpochMs))
                }
              }
            }

            item {
              OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
                Text(
                  text = "Android Build Compatibility",
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                  text = project.buildCompatibility.explanation,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textSecondary,
                )
              }
            }

            item {
              OasisSectionHeading(title = "Workspace Actions")
              Spacer(Modifier.height(OasisSpacing.xs))
              Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
                if (project.type == ProjectType.ANDROID_APP) {
                  OasisButton(
                    onClick = { launchApkDownload(preferredBuildId = null) },
                    style = OasisButtonStyle.Primary,
                    modifier = Modifier.fillMaxWidth().testTag("workspace_overview_export_apk"),
                  ) {
                    Icon(Icons.Outlined.Android, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Build / Export APK", fontWeight = FontWeight.SemiBold)
                  }
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                ) {
                  OasisButton(
                    onClick = { workspaceViewModel.selectTab(WorkspaceTab.FILES) },
                    style =
                      if (project.type == ProjectType.ANDROID_APP) OasisButtonStyle.Secondary
                      else OasisButtonStyle.Primary,
                    modifier = Modifier.weight(1f).testTag("workspace_overview_explore_files"),
                  ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit Files", fontWeight = FontWeight.SemiBold)
                  }
                  OasisButton(
                    onClick = {
                      val safeFileName =
                        ProjectValidation.sanitizePackageSegment(project.name) + ".zip"
                      exportZipLauncher.launch(safeFileName)
                    },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.weight(1f).testTag("workspace_overview_export_zip"),
                  ) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                      if (project.type == ProjectType.ANDROID_APP) "Export Source ZIP"
                      else "Export ZIP"
                    )
                  }
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
                ) {
                  OasisButton(
                    onClick = {
                      onDuplicateProject(project.id) { res ->
                        when (res) {
                          is ProjectOperationResult.Success -> {
                            onShowToast("Duplicated as \"${res.data.name}\"", OasisToastTone.SUCCESS)
                            onOpenDuplicatedProject(res.data.id)
                          }
                          is ProjectOperationResult.Error ->
                            onShowToast(res.message, OasisToastTone.ERROR)
                        }
                      }
                    },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.weight(1f).testTag("workspace_overview_duplicate"),
                  ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Duplicate")
                  }

                  OasisButton(
                    onClick = {
                      if (project.archived) {
                        onRestoreProject(project.id) { res ->
                          when (res) {
                            is ProjectOperationResult.Success ->
                              onShowToast("Project restored", OasisToastTone.SUCCESS)
                            is ProjectOperationResult.Error ->
                              onShowToast(res.message, OasisToastTone.ERROR)
                          }
                        }
                      } else if (confirmDestructiveActions) {
                        showArchiveProjectConfirm = true
                      } else {
                        onArchiveProject(project.id) { res ->
                          when (res) {
                            is ProjectOperationResult.Success ->
                              onShowToast("Project archived", OasisToastTone.INFO)
                            is ProjectOperationResult.Error ->
                              onShowToast(res.message, OasisToastTone.ERROR)
                          }
                        }
                      }
                    },
                    style = OasisButtonStyle.Secondary,
                    modifier = Modifier.weight(1f).testTag("workspace_overview_archive"),
                  ) {
                    Icon(
                      imageVector =
                        if (project.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (project.archived) "Restore" else "Archive")
                  }
                }

                OasisButton(
                  onClick = { showDeleteProjectConfirm = true },
                  style = OasisButtonStyle.Destructive,
                  modifier = Modifier.fillMaxWidth().testTag("workspace_overview_delete"),
                ) {
                  Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Delete Project", fontWeight = FontWeight.SemiBold)
                }
              }
            }
          }

          WorkspaceTab.ACTIVITY -> {
            if (uiState.activity.isEmpty()) {
              item {
                OasisEmptyState(
                  icon = Icons.Outlined.History,
                  title = "No recorded activity",
                  description = "Project creation, metadata edits, manual file saves, and AI edits appear here.",
                )
              }
            } else {
              items(uiState.activity, key = { it.id }) { event ->
                ActivityEventRow(event = event)
              }
            }
          }

          WorkspaceTab.CONFIGURATION -> {
            item {
              WorkspaceConfigurationPanel(
                project = project,
                onSave = { newName, newDesc, newCat ->
                  workspaceViewModel.saveConfiguration(newName, newDesc, newCat) { result ->
                    when (result) {
                      is ProjectOperationResult.Success ->
                        onShowToast("Project configuration saved", OasisToastTone.SUCCESS)
                      is ProjectOperationResult.Error ->
                        onShowToast(result.message, OasisToastTone.ERROR)
                    }
                  }
                },
              )
            }
          }
        }
      }
    }
    }
  }
  }
}

  if (showNewFileDialog) {
    NewFileDialog(
      onDismiss = { showNewFileDialog = false },
      onConfirm = { path, content ->
        workspaceViewModel.createFile(path, content) { result ->
          when (result) {
            is ProjectOperationResult.Success -> {
              showNewFileDialog = false
              onShowToast("Created $path", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  if (showNewFolderDialog) {
    NewFolderDialog(
      onDismiss = { showNewFolderDialog = false },
      onConfirm = { path ->
        workspaceViewModel.createDirectory(path) { result ->
          when (result) {
            is ProjectOperationResult.Success -> {
              showNewFolderDialog = false
              onShowToast("Created folder $path", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val renameTarget = pendingRenameFile
  if (renameTarget != null) {
    RenameWorkspaceEntryDialog(
      target = renameTarget,
      onDismiss = { pendingRenameFile = null },
      onConfirm = { newName ->
        workspaceViewModel.renameFileOrFolder(renameTarget.path, newName) { result ->
          when (result) {
            is ProjectOperationResult.Success -> {
              pendingRenameFile = null
              onShowToast("Renamed to ${result.data.name}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val moveTarget = pendingMoveFile
  if (moveTarget != null) {
    val folderPaths = remember(uiState.files) { uiState.files.filter { it.isDirectory }.map { it.path } }
    MoveWorkspaceEntryDialog(
      target = moveTarget,
      availableFolders = folderPaths,
      onDismiss = { pendingMoveFile = null },
      onConfirm = { targetPath ->
        workspaceViewModel.moveFileOrFolder(moveTarget.path, targetPath) { result ->
          when (result) {
            is ProjectOperationResult.Success -> {
              pendingMoveFile = null
              onShowToast("Moved to ${result.data.path}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val closeDirtyTarget = pendingCloseDirtyTab
  if (closeDirtyTarget != null) {
    UnsavedTabCloseDialog(
      tab = closeDirtyTarget,
      onDismiss = { pendingCloseDirtyTab = null },
      onDiscardAndClose = {
        pendingCloseDirtyTab = null
        workspaceViewModel.closeEditorTab(closeDirtyTarget.path, forceDiscard = true)
      },
      onSaveAndClose = {
        workspaceViewModel.saveAndCloseTab(closeDirtyTarget.path) { result ->
          when (result) {
            is ProjectOperationResult.Success -> {
              pendingCloseDirtyTab = null
              onShowToast("Saved & closed ${closeDirtyTarget.file.name}", OasisToastTone.SUCCESS)
            }
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val deleteFileTarget = pendingDeleteFile
  if (deleteFileTarget != null) {
    OasisConfirmationDialog(
      title = if (deleteFileTarget.isDirectory) "Delete folder?" else "Delete file?",
      message = "Remove \"${deleteFileTarget.path}\" from this project's local workspace? This cannot be undone.",
      confirmLabel = "Delete",
      destructive = true,
      onDismiss = { pendingDeleteFile = null },
      onConfirm = {
        val targetPath = deleteFileTarget.path
        pendingDeleteFile = null
        workspaceViewModel.deleteFile(targetPath) { result ->
          when (result) {
            is ProjectOperationResult.Success ->
              onShowToast("Deleted $targetPath", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(result.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  if (showClearChatConfirm) {
    OasisConfirmationDialog(
      title = "Clear AI conversation?",
      message = "Removes saved AI chat turns for \"${project.name}\". Project files and manual edits remain intact.",
      confirmLabel = "Clear",
      destructive = true,
      onDismiss = { showClearChatConfirm = false },
      onConfirm = {
        showClearChatConfirm = false
        workspaceViewModel.clearAiConversation {
          onShowToast("Cleared AI conversation history.", OasisToastTone.INFO)
        }
      },
    )
  }

  if (showArchiveProjectConfirm) {
    OasisConfirmationDialog(
      title = "Archive project?",
      message = "\"${project.name}\" will be moved to Archived Projects. All local source files remain safely stored.",
      confirmLabel = "Archive",
      onDismiss = { showArchiveProjectConfirm = false },
      onConfirm = {
        showArchiveProjectConfirm = false
        onArchiveProject(project.id) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Project archived", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  if (showDeleteProjectConfirm) {
    OasisConfirmationDialog(
      title = "Delete \"${project.name}\"?",
      message = "This permanently removes the project record, activity log, AI chat history, and all locally stored project files from disk.",
      confirmLabel = "Delete Forever",
      destructive = true,
      onDismiss = { showDeleteProjectConfirm = false },
      onConfirm = {
        showDeleteProjectConfirm = false
        onDeleteProject(project.id) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              onShowToast("Deleted project \"${project.name}\"", OasisToastTone.INFO)
              onProjectDeleted()
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }
}

@Composable
private fun ActivityEventRow(event: ProjectActivityEvent) {
  val colors = OasisTheme.colors
  OasisSurfacePanel(
    modifier = Modifier.fillMaxWidth().testTag("activity_event_${event.id}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = event.type.label,
        style = MaterialTheme.typography.labelMedium,
        color = colors.textPrimary,
      )
      Text(
        text = formatRelativeTimestamp(event.timestampEpochMs),
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
      )
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = event.summary,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = formatExactDateTime(event.timestampEpochMs),
      style = MaterialTheme.typography.labelSmall,
      color = colors.textMuted,
    )
  }
}

@Composable
private fun WorkspaceConfigurationPanel(
  project: Project,
  onSave: (name: String, description: String, category: String) -> Unit,
) {
  val colors = OasisTheme.colors
  var name by remember(project.id, project.name) { mutableStateOf(project.name) }
  var description by remember(project.id, project.description) { mutableStateOf(project.description) }
  var category by remember(project.id, project.category) { mutableStateOf(project.category) }

  val validation = ProjectValidation.validateProjectName(name)
  val hasChanges =
    name.trim() != project.name ||
      description.trim() != project.description ||
      category.trim() != project.category

  Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.md)) {
    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Editable Metadata",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = name,
        onValueChange = { name = it },
        label = "Project Name",
        placeholder = "Project name",
        inputTestTag = "config_name_input",
        isError = validation.isFailure,
        supportingText = validation.exceptionOrNull()?.message,
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = description,
        onValueChange = { description = it },
        label = "Description",
        placeholder = "Describe this workspace",
        singleLine = false,
        inputTestTag = "config_desc_input",
      )
      Spacer(Modifier.height(OasisSpacing.sm))
      OasisTextField(
        value = category,
        onValueChange = { category = it },
        label = "Category",
        placeholder = "Mobile, Web, Game…",
        inputTestTag = "config_category_input",
      )
      Spacer(Modifier.height(OasisSpacing.md))
      OasisButton(
        onClick = { onSave(name, description, category) },
        enabled = validation.isSuccess && hasChanges,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.fillMaxWidth().testTag("config_save_button"),
      ) {
        Text("Save Changes", fontWeight = FontWeight.SemiBold)
      }
    }

    OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Architecture & Target Metadata",
        style = MaterialTheme.typography.titleSmall,
        color = colors.textPrimary,
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      InfoKeyValueRow("Project Type", project.type.displayName)
      Spacer(Modifier.height(4.dp))
      InfoKeyValueRow("Framework", project.framework.displayName)
      Spacer(Modifier.height(4.dp))
      InfoKeyValueRow("Runtime", project.runtime)
      Spacer(Modifier.height(4.dp))
      InfoKeyValueRow("Build Compatibility", project.buildCompatibility.badgeLabel)
      Spacer(Modifier.height(4.dp))
      InfoKeyValueRow("Template ID", project.templateId)
      Spacer(Modifier.height(6.dp))
      Text(
        text = "Sandbox path: ${project.rootPath}",
        style = OasisCodeTypography.codeSmall,
        color = colors.textMuted,
      )
    }
  }
}

@Composable
private fun NewFileDialog(
  onDismiss: () -> Unit,
  onConfirm: (relativePath: String, content: String) -> Unit,
) {
  var path by remember { mutableStateOf("") }
  var content by remember { mutableStateOf("") }
  val validation = ProjectValidation.validateRelativePath(path)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "New Project File",
    modifier = Modifier.testTag("new_file_dialog"),
  ) {
    OasisTextField(
      value = path,
      onValueChange = { path = it },
      label = "Relative Path",
      placeholder = "e.g., src/Helper.kt",
      inputTestTag = "new_file_path_input",
      isError = path.isNotEmpty() && validation.isFailure,
      supportingText =
        if (path.isNotEmpty()) validation.exceptionOrNull()?.message
        else "Parent folders will be created automatically inside this project.",
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = content,
      onValueChange = { content = it },
      label = "Initial Content (Optional)",
      placeholder = "// File contents…",
      singleLine = false,
      inputTestTag = "new_file_content_input",
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text(stringResource(R.string.action_cancel))
      }
      OasisButton(
        onClick = { if (validation.isSuccess) onConfirm(validation.getOrThrow(), content) },
        enabled = validation.isSuccess,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("new_file_confirm_button"),
      ) {
        Text("Create", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
private fun NewFolderDialog(
  onDismiss: () -> Unit,
  onConfirm: (relativePath: String) -> Unit,
) {
  var path by remember { mutableStateOf("") }
  val validation = ProjectValidation.validateRelativePath(path)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "New Folder",
    modifier = Modifier.testTag("new_folder_dialog"),
  ) {
    OasisTextField(
      value = path,
      onValueChange = { path = it },
      label = "Folder Path",
      placeholder = "e.g., src/utils",
      inputTestTag = "new_folder_path_input",
      isError = path.isNotEmpty() && validation.isFailure,
      supportingText =
        if (path.isNotEmpty()) validation.exceptionOrNull()?.message
        else "Relative folder path inside this workspace.",
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text(stringResource(R.string.action_cancel))
      }
      OasisButton(
        onClick = { if (validation.isSuccess) onConfirm(validation.getOrThrow()) },
        enabled = validation.isSuccess,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("new_folder_confirm_button"),
      ) {
        Text("Create", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
private fun RenameWorkspaceEntryDialog(
  target: ProjectFile,
  onDismiss: () -> Unit,
  onConfirm: (newName: String) -> Unit,
) {
  var newName by remember(target.path) { mutableStateOf(target.name) }
  val validation = ProjectValidation.validateProjectName(newName)
  val changed = validation.getOrNull() != target.name

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = if (target.isDirectory) "Rename Folder" else "Rename File",
    modifier = Modifier.testTag("rename_workspace_entry_dialog"),
  ) {
    OasisTextField(
      value = newName,
      onValueChange = { newName = it },
      label = "New Name",
      placeholder = target.name,
      inputTestTag = "rename_entry_input",
      isError = newName.isNotEmpty() && validation.isFailure,
      supportingText = validation.exceptionOrNull()?.message ?: "Renames \"${target.path}\" in place.",
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) {
        Text(stringResource(R.string.action_cancel))
      }
      OasisButton(
        onClick = { if (validation.isSuccess && changed) onConfirm(validation.getOrThrow()) },
        enabled = validation.isSuccess && changed,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("rename_entry_confirm_button"),
      ) {
        Text("Rename", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
