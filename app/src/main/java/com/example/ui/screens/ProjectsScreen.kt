package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.UploadFile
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.projects.InspectedProjectArchive
import com.example.data.projects.ProjectValidation
import com.example.domain.model.Project
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.ProjectFilter
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectSortOrder
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSearchField
import com.example.ui.components.OasisToastTone
import com.example.ui.components.git.CloneRepositoryDialog
import com.example.ui.components.projects.EditProjectDescriptionDialog
import com.example.ui.components.projects.ImportProjectPreviewDialog
import com.example.ui.components.projects.ProjectContextMenuDialog
import com.example.ui.components.projects.ProjectGridCard
import com.example.ui.components.projects.ProjectListCard
import com.example.ui.components.projects.RenameProjectDialog
import com.example.ui.state.ProjectsUiState
import com.example.ui.state.ProjectsViewModel
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProjectsScreen(
  uiState: ProjectsUiState,
  projectsViewModel: ProjectsViewModel,
  compactDensity: Boolean,
  confirmDestructiveActions: Boolean,
  bottomContentPadding: Dp,
  onCreateProjectClick: () -> Unit,
  onOpenProject: (String) -> Unit,
  onShowToast: (String, OasisToastTone) -> Unit,
  modifier: Modifier = Modifier,
  onOpenProjectBuild: ((String) -> Unit)? = null,
) {
  val colors = OasisTheme.colors
  val context = LocalContext.current
  val itemGap = if (compactDensity) OasisSpacing.sm else OasisSpacing.md

  var menuProject by remember { mutableStateOf<Project?>(null) }
  var renameTarget by remember { mutableStateOf<Project?>(null) }
  var editDescTarget by remember { mutableStateOf<Project?>(null) }
  var archiveTarget by remember { mutableStateOf<Project?>(null) }
  var deleteTarget by remember { mutableStateOf<Project?>(null) }
  var inspectedImport by remember { mutableStateOf<InspectedProjectArchive?>(null) }
  var pendingExportProject by remember { mutableStateOf<Project?>(null) }
  var showCloneRepoDialog by remember { mutableStateOf(false) }

  val exportZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      val target = pendingExportProject
      pendingExportProject = null
      if (uri == null || target == null) return@rememberLauncherForActivityResult
      val outStream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
      if (outStream == null) {
        onShowToast("Unable to open destination file for ZIP export.", OasisToastTone.ERROR)
        return@rememberLauncherForActivityResult
      }
      projectsViewModel.exportProject(target.id, outStream) { res ->
        when (res) {
          is ProjectOperationResult.Success ->
            onShowToast("Exported \"${target.name}\" (${res.data} files).", OasisToastTone.SUCCESS)
          is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
        }
      }
    }

  val importZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri == null) return@rememberLauncherForActivityResult
      val displayName =
        runCatching {
          context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
              if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: "Imported Project"
      val inStream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
      if (inStream == null) {
        onShowToast("Unable to open selected ZIP archive.", OasisToastTone.ERROR)
        return@rememberLauncherForActivityResult
      }
      projectsViewModel.inspectZipArchive(inStream, displayName) { res ->
        when (res) {
          is ProjectOperationResult.Success -> inspectedImport = res.data
          is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
        }
      }
    }

  LazyColumn(
    modifier =
      modifier
        .fillMaxSize()
        .padding(bottom = bottomContentPadding)
        .testTag("screen_projects"),
    contentPadding =
      PaddingValues(
        start = OasisSpacing.md,
        end = OasisSpacing.md,
        top = OasisSpacing.sm,
        bottom = OasisSpacing.lg,
      ),
    verticalArrangement = Arrangement.spacedBy(itemGap),
  ) {
    // Top Header Actions & Search
    item {
      Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
        Text(
          text = stringResource(R.string.projects_description),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textSecondary,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          OasisButton(
            onClick = onCreateProjectClick,
            style = OasisButtonStyle.Primary,
            modifier = Modifier.weight(1f).testTag("projects_create_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Add,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.dashboard_create_project_cta),
              fontWeight = FontWeight.SemiBold,
            )
          }

          OasisButton(
            onClick = {
              importZipLauncher.launch(
                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
              )
            },
            style = OasisButtonStyle.Secondary,
            modifier = Modifier.testTag("projects_import_zip_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.UploadFile,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.projects_import_zip))
          }
        }

        OasisButton(
          onClick = {
            if (uiState.githubSession != null && uiState.githubRepositories.isEmpty()) {
              projectsViewModel.refreshGitHubRepositoriesForClone()
            }
            showCloneRepoDialog = true
          },
          style = OasisButtonStyle.Secondary,
          modifier = Modifier.fillMaxWidth().testTag("projects_clone_repo_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.CloudDownload,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.projects_clone_repo), fontWeight = FontWeight.Medium)
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OasisSearchField(
            query = uiState.searchQuery,
            onQueryChange = projectsViewModel::onSearchQueryChange,
            placeholder = stringResource(R.string.projects_search_placeholder),
            inputTestTag = "projects_search_input",
            modifier = Modifier.weight(1f),
          )
          OasisIconButton(
            onClick = projectsViewModel::toggleDisplayMode,
            icon =
              if (uiState.displayMode == ProjectDisplayMode.LIST) Icons.Outlined.GridView
              else Icons.AutoMirrored.Outlined.ViewList,
            contentDescription = stringResource(R.string.projects_toggle_view),
            modifier = Modifier.testTag("projects_display_mode_toggle"),
          )
        }

        // Category & Archive Filter Row
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          ProjectFilter.entries.forEach { filter ->
            OasisPillChip(
              label = filter.label,
              selected = uiState.filter == filter,
              onClick = { projectsViewModel.onFilterChange(filter) },
              modifier = Modifier.testTag("projects_filter_${filter.name.lowercase()}"),
            )
          }
        }

        OasisDropdownSelector(
          label = stringResource(R.string.projects_sort_label),
          selectedOption = uiState.sortOrder,
          options = ProjectSortOrder.entries,
          optionLabel = { it.label },
          onSelectOption = projectsViewModel::onSortOrderChange,
          modifier = Modifier.testTag("projects_sort_selector"),
        )
      }
    }

    if (uiState.filteredProjects.isEmpty()) {
      item {
        val (icon, title, body) =
          when {
            uiState.searchQuery.isNotBlank() ->
              Triple(
                Icons.Outlined.Folder,
                stringResource(R.string.projects_empty_title),
                stringResource(R.string.projects_empty_search_body, uiState.searchQuery),
              )
            uiState.filter == ProjectFilter.ARCHIVED ->
              Triple(
                Icons.Outlined.Archive,
                stringResource(R.string.projects_empty_archived_title),
                stringResource(R.string.projects_empty_archived_body),
              )
            uiState.allProjects.isEmpty() ->
              Triple(
                Icons.Outlined.Folder,
                stringResource(R.string.projects_empty_title),
                stringResource(R.string.projects_empty_body),
              )
            else ->
              Triple(
                Icons.Outlined.Folder,
                stringResource(R.string.projects_empty_title),
                stringResource(R.string.projects_empty_filter_body),
              )
          }

        OasisEmptyState(
          icon = icon,
          title = title,
          description = body,
          actionLabel =
            if (uiState.filter != ProjectFilter.ARCHIVED && uiState.searchQuery.isBlank()) {
              stringResource(R.string.dashboard_create_project_cta)
            } else null,
          onActionClick =
            if (uiState.filter != ProjectFilter.ARCHIVED && uiState.searchQuery.isBlank()) {
              onCreateProjectClick
            } else null,
          actionTestTag = "projects_empty_create_button",
        )
      }
    } else if (uiState.displayMode == ProjectDisplayMode.LIST) {
      items(uiState.filteredProjects, key = { it.id }) { project ->
        ProjectListCard(
          project = project,
          onClick = { onOpenProject(project.id) },
          onMoreClick = { menuProject = project },
          modifier = Modifier.testTag("project_card_${project.id}"),
        )
      }
    } else {
      val rows = uiState.filteredProjects.chunked(2)
      items(rows, key = { row -> row.joinToString("_") { it.id } }) { rowProjects ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
        ) {
          rowProjects.forEach { project ->
            ProjectGridCard(
              project = project,
              onClick = { onOpenProject(project.id) },
              onMoreClick = { menuProject = project },
              modifier = Modifier.weight(1f).testTag("project_card_${project.id}"),
            )
          }
          if (rowProjects.size == 1) {
            Spacer(Modifier.weight(1f))
          }
        }
      }
    }
  }

  val activeMenuProject = menuProject
  if (activeMenuProject != null) {
    ProjectContextMenuDialog(
      project = activeMenuProject,
      onDismiss = { menuProject = null },
      onOpen = { onOpenProject(activeMenuProject.id) },
      onRename = { renameTarget = activeMenuProject },
      onEditDescription = { editDescTarget = activeMenuProject },
      onDuplicate = {
        projectsViewModel.duplicateProject(activeMenuProject.id) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Duplicated as \"${res.data.name}\"", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onExportZip = {
        pendingExportProject = activeMenuProject
        val fileName = ProjectValidation.sanitizePackageSegment(activeMenuProject.name) + ".zip"
        exportZipLauncher.launch(fileName)
      },
      onToggleArchive = {
        if (activeMenuProject.archived) {
          projectsViewModel.restoreProject(activeMenuProject.id) { res ->
            when (res) {
              is ProjectOperationResult.Success ->
                onShowToast("Restored \"${activeMenuProject.name}\"", OasisToastTone.SUCCESS)
              is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        } else if (confirmDestructiveActions) {
          archiveTarget = activeMenuProject
        } else {
          projectsViewModel.archiveProject(activeMenuProject.id) { res ->
            when (res) {
              is ProjectOperationResult.Success ->
                onShowToast("Archived \"${activeMenuProject.name}\"", OasisToastTone.INFO)
              is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
            }
          }
        }
      },
      onDelete = { deleteTarget = activeMenuProject },
      onOpenBuildApk = onOpenProjectBuild?.let { handler -> { handler(activeMenuProject.id) } },
    )
  }

  val activeRename = renameTarget
  if (activeRename != null) {
    RenameProjectDialog(
      initialName = activeRename.name,
      onDismiss = { renameTarget = null },
      onConfirm = { newName ->
        renameTarget = null
        projectsViewModel.renameProject(activeRename.id, newName) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Renamed to \"${res.data.name}\"", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val activeEditDesc = editDescTarget
  if (activeEditDesc != null) {
    EditProjectDescriptionDialog(
      initialDescription = activeEditDesc.description,
      onDismiss = { editDescTarget = null },
      onConfirm = { newDesc ->
        editDescTarget = null
        projectsViewModel.updateProjectDescription(activeEditDesc, newDesc) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Project description updated", OasisToastTone.SUCCESS)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val activeArchive = archiveTarget
  if (activeArchive != null) {
    OasisConfirmationDialog(
      title = "Archive project?",
      message = "\"${activeArchive.name}\" will be moved to Archived Projects. Source files stay safely stored.",
      confirmLabel = "Archive",
      onDismiss = { archiveTarget = null },
      onConfirm = {
        archiveTarget = null
        projectsViewModel.archiveProject(activeArchive.id) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Archived \"${activeArchive.name}\"", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val activeDelete = deleteTarget
  if (activeDelete != null) {
    OasisConfirmationDialog(
      title = "Delete \"${activeDelete.name}\"?",
      message = "This permanently removes the project record, activity log, and all locally stored project files from disk.",
      confirmLabel = "Delete Forever",
      destructive = true,
      onDismiss = { deleteTarget = null },
      onConfirm = {
        deleteTarget = null
        projectsViewModel.deleteProject(activeDelete.id) { res ->
          when (res) {
            is ProjectOperationResult.Success ->
              onShowToast("Deleted project \"${activeDelete.name}\"", OasisToastTone.INFO)
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  val activeImport = inspectedImport
  if (activeImport != null) {
    ImportProjectPreviewDialog(
      inspected = activeImport,
      onDismiss = { inspectedImport = null },
      onConfirmImport = { name, desc ->
        inspectedImport = null
        projectsViewModel.importArchive(activeImport, name, desc) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              onShowToast("Imported \"${res.data.name}\"", OasisToastTone.SUCCESS)
              onOpenProject(res.data.id)
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
    )
  }

  if (showCloneRepoDialog) {
    CloneRepositoryDialog(
      githubSession = uiState.githubSession,
      githubRepositories = uiState.githubRepositories,
      isLoadingRepos = uiState.isLoadingGitHubRepos,
      isBusy = uiState.isBusy,
      onRefreshGitHubRepos = {
        projectsViewModel.refreshGitHubRepositoriesForClone { res ->
          if (res is ProjectOperationResult.Error) onShowToast(res.message, OasisToastTone.ERROR)
        }
      },
      onConfirmClone = { remoteUrl, projectName, desc, branch ->
        projectsViewModel.cloneGitRepository(remoteUrl, projectName, desc, branch) { res ->
          when (res) {
            is ProjectOperationResult.Success -> {
              showCloneRepoDialog = false
              onShowToast("Cloned \"${res.data.name}\"", OasisToastTone.SUCCESS)
              onOpenProject(res.data.id)
            }
            is ProjectOperationResult.Error -> onShowToast(res.message, OasisToastTone.ERROR)
          }
        }
      },
      onDismiss = { showCloneRepoDialog = false },
    )
  }
}
