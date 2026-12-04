package com.example.ui.components.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.projects.InspectedProjectArchive
import com.example.data.projects.ProjectValidation
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectType
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisTextField
import com.example.ui.state.OpenEditorTab
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun ProjectContextMenuDialog(
  project: Project,
  onDismiss: () -> Unit,
  onOpen: () -> Unit,
  onRename: () -> Unit,
  onEditDescription: () -> Unit,
  onDuplicate: () -> Unit,
  onExportZip: () -> Unit,
  onToggleArchive: () -> Unit,
  onDelete: () -> Unit,
  onOpenBuildApk: (() -> Unit)? = null,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = project.name,
    modifier = Modifier.testTag("project_context_menu_dialog"),
  ) {
    Text(
      text = "${project.type.displayName} · ${project.framework.displayName}",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    HorizontalDivider(color = colors.divider)
    Spacer(Modifier.height(OasisSpacing.xs))

    ContextMenuActionRow(
      icon = Icons.Outlined.FolderOpen,
      label = "Open Workspace",
      onClick = {
        onDismiss()
        onOpen()
      },
      modifier = Modifier.testTag("context_action_open"),
    )
    ContextMenuActionRow(
      icon = Icons.Outlined.DriveFileRenameOutline,
      label = "Rename Project",
      onClick = {
        onDismiss()
        onRename()
      },
      modifier = Modifier.testTag("context_action_rename"),
    )
    ContextMenuActionRow(
      icon = Icons.Outlined.EditNote,
      label = "Edit Description",
      onClick = {
        onDismiss()
        onEditDescription()
      },
      modifier = Modifier.testTag("context_action_edit_desc"),
    )
    ContextMenuActionRow(
      icon = Icons.Outlined.ContentCopy,
      label = "Duplicate Project",
      onClick = {
        onDismiss()
        onDuplicate()
      },
      modifier = Modifier.testTag("context_action_duplicate"),
    )
    if (project.type == ProjectType.ANDROID_APP && onOpenBuildApk != null) {
      ContextMenuActionRow(
        icon = Icons.Outlined.Android,
        label = "Build / Export APK",
        onClick = {
          onDismiss()
          onOpenBuildApk()
        },
        modifier = Modifier.testTag("context_action_export_apk"),
      )
    }
    ContextMenuActionRow(
      icon = Icons.Outlined.FileDownload,
      label = if (project.type == ProjectType.ANDROID_APP) "Export Source ZIP" else "Export as ZIP",
      onClick = {
        onDismiss()
        onExportZip()
      },
      modifier = Modifier.testTag("context_action_export"),
    )
    ContextMenuActionRow(
      icon = if (project.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
      label = if (project.archived) "Restore Project" else "Archive Project",
      onClick = {
        onDismiss()
        onToggleArchive()
      },
      modifier = Modifier.testTag("context_action_archive"),
    )

    HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))

    ContextMenuActionRow(
      icon = Icons.Outlined.DeleteOutline,
      label = "Delete Project",
      tint = colors.statusError,
      onClick = {
        onDismiss()
        onDelete()
      },
      modifier = Modifier.testTag("context_action_delete"),
    )
  }
}

@Composable
private fun ContextMenuActionRow(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tint: Color = OasisTheme.colors.textPrimary,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(RoundedCornerShape(OasisRadii.sm))
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = OasisSpacing.xs, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(OasisSpacing.sm))
    Text(text = label, style = MaterialTheme.typography.bodyMedium, color = tint)
  }
}

@Composable
fun RenameProjectDialog(
  initialName: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var name by remember(initialName) { mutableStateOf(initialName) }
  val validation = ProjectValidation.validateProjectName(name)
  val errorText = validation.exceptionOrNull()?.message

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Rename Project",
    modifier = Modifier.testTag("rename_project_dialog"),
  ) {
    OasisTextField(
      value = name,
      onValueChange = { name = it },
      placeholder = "Enter project name",
      inputTestTag = "rename_project_input",
      isError = errorText != null,
      supportingText = errorText,
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Cancel") }
      OasisButton(
        onClick = { if (validation.isSuccess) onConfirm(validation.getOrThrow()) },
        enabled = validation.isSuccess,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("rename_project_confirm"),
      ) {
        Text("Save", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
fun EditProjectDescriptionDialog(
  initialDescription: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var description by remember(initialDescription) { mutableStateOf(initialDescription) }

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Edit Description",
    modifier = Modifier.testTag("edit_description_dialog"),
  ) {
    OasisTextField(
      value = description,
      onValueChange = { description = it },
      placeholder = "Describe this project",
      singleLine = false,
      inputTestTag = "edit_description_input",
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Cancel") }
      OasisButton(
        onClick = { onConfirm(description) },
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("edit_description_confirm"),
      ) {
        Text("Save", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
fun ImportProjectPreviewDialog(
  inspected: InspectedProjectArchive,
  onDismiss: () -> Unit,
  onConfirmImport: (name: String, description: String) -> Unit,
) {
  val colors = OasisTheme.colors
  var projectName by remember(inspected) { mutableStateOf(inspected.suggestedName) }
  var description by remember { mutableStateOf("") }
  val validation = ProjectValidation.validateProjectName(projectName)
  val errorText = validation.exceptionOrNull()?.message

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Import Project Archive",
    modifier = Modifier.testTag("import_archive_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
      Text(
        text =
          "Detected ${inspected.fileCount} files (${formatByteSize(inspected.totalBytes)}) · " +
            "${inspected.inferredType.displayName} (${inspected.inferredFramework.displayName})",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
      )
      OasisTextField(
        value = projectName,
        onValueChange = { projectName = it },
        label = "Project Name",
        placeholder = "Enter project name",
        inputTestTag = "import_project_name_input",
        isError = errorText != null,
        supportingText = errorText,
      )
      OasisTextField(
        value = description,
        onValueChange = { description = it },
        label = "Description (Optional)",
        placeholder = "Short summary",
        inputTestTag = "import_project_desc_input",
      )
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
      ) {
        OasisButton(onClick = onDismiss, style = OasisButtonStyle.Secondary) { Text("Cancel") }
        OasisButton(
          onClick = {
            if (validation.isSuccess) onConfirmImport(validation.getOrThrow(), description)
          },
          enabled = validation.isSuccess,
          style = OasisButtonStyle.Primary,
          modifier = Modifier.testTag("import_archive_confirm"),
        ) {
          Text("Import", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoveWorkspaceEntryDialog(
  target: ProjectFile,
  availableFolders: List<String>,
  onDismiss: () -> Unit,
  onConfirm: (targetPath: String) -> Unit,
) {
  val colors = OasisTheme.colors
  var destinationPath by remember(target.path) { mutableStateOf(target.path) }
  val validation = ProjectValidation.validateRelativePath(destinationPath)
  val normalizedTarget = validation.getOrNull()
  val isChanged = normalizedTarget != null && normalizedTarget != target.path

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = if (target.isDirectory) "Move Folder" else "Move File",
    modifier = Modifier.testTag("move_workspace_entry_dialog"),
  ) {
    Text(
      text = "Current location: ${target.path}",
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.sm))
    OasisTextField(
      value = destinationPath,
      onValueChange = { destinationPath = it },
      label = "Destination Path",
      placeholder = "e.g., src/${target.name}",
      inputTestTag = "move_entry_target_input",
      isError = destinationPath.isNotEmpty() && validation.isFailure,
      supportingText =
        validation.exceptionOrNull()?.message
          ?: "Enter the new project-relative path or pick a destination folder below.",
    )

    val candidateFolders =
      remember(availableFolders, target.path) {
        availableFolders
          .filter { folder ->
            folder != target.path && !folder.startsWith("${target.path}/")
          }
          .sorted()
      }
    Spacer(Modifier.height(OasisSpacing.xs))
    Text(
      text = "Destination Folders",
      style = MaterialTheme.typography.labelMedium,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(4.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OasisPillChip(
        label = "Root (/)",
        selected = destinationPath == target.name,
        leadingIcon = Icons.Outlined.Folder,
        onClick = { destinationPath = target.name },
        modifier = Modifier.testTag("move_folder_chip_root"),
      )
      candidateFolders.forEach { folder ->
        val candidatePath = "$folder/${target.name}"
        OasisPillChip(
          label = folder,
          selected = destinationPath == candidatePath,
          leadingIcon = Icons.Outlined.Folder,
          onClick = { destinationPath = candidatePath },
          modifier = Modifier.testTag("move_folder_chip_$folder"),
        )
      }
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
        onClick = {
          if (normalizedTarget != null && isChanged) {
            onConfirm(normalizedTarget)
          }
        },
        enabled = isChanged,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("move_entry_confirm_button"),
      ) {
        Text("Move", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
fun UnsavedTabCloseDialog(
  tab: OpenEditorTab,
  onDismiss: () -> Unit,
  onDiscardAndClose: () -> Unit,
  onSaveAndClose: () -> Unit,
) {
  val colors = OasisTheme.colors
  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = "Unsaved Changes",
    modifier = Modifier.testTag("unsaved_tab_close_dialog"),
  ) {
    Text(
      text = "\"${tab.path}\" has unsaved edits. Save before closing this tab?",
      style = MaterialTheme.typography.bodyMedium,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(OasisSpacing.md))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs, Alignment.End),
    ) {
      OasisButton(
        onClick = onDismiss,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("unsaved_close_cancel"),
      ) {
        Text("Cancel")
      }
      OasisButton(
        onClick = onDiscardAndClose,
        style = OasisButtonStyle.Destructive,
        modifier = Modifier.testTag("unsaved_close_discard"),
      ) {
        Text("Discard")
      }
      OasisButton(
        onClick = onSaveAndClose,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag("unsaved_close_save"),
      ) {
        Text("Save & Close", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
