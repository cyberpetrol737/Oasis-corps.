package com.example.ui.components.projects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ProjectFile
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisSearchField
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.state.OpenEditorTab
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

data class VisibleFileNode(
  val file: ProjectFile,
  val depth: Int,
)

fun fileIconForExtension(extension: String): ImageVector =
  when (extension.lowercase()) {
    "kt", "kts", "java", "cs", "cpp", "c", "h", "hpp", "js", "mjs", "jsx", "ts", "tsx", "html", "htm", "xml" ->
      Icons.Outlined.Code
    "css", "scss" -> Icons.Outlined.Style
    "json", "yml", "yaml" -> Icons.Outlined.DataObject
    "py", "sh", "bash", "gradle", "gd", "sql" -> Icons.Outlined.Terminal
    "md", "txt" -> Icons.AutoMirrored.Outlined.Article
    else -> Icons.Outlined.Description
  }

fun buildVisibleFileTree(
  files: List<ProjectFile>,
  expandedFolders: Set<String>,
  searchQuery: String,
): List<VisibleFileNode> {
  val trimmed = searchQuery.trim()
  if (trimmed.isNotEmpty()) {
    return files
      .filter { !it.isDirectory && it.path.contains(trimmed, ignoreCase = true) }
      .sortedBy { it.path.lowercase() }
      .map { VisibleFileNode(file = it, depth = 0) }
  }

  val byParent = files.groupBy { it.path.substringBeforeLast('/', missingDelimiterValue = "") }
  val result = mutableListOf<VisibleFileNode>()

  fun appendChildren(parentPath: String, depth: Int) {
    val children =
      byParent[parentPath]
        .orEmpty()
        .sortedWith(compareByDescending<ProjectFile> { it.isDirectory }.thenBy { it.name.lowercase() })
    for (child in children) {
      result += VisibleFileNode(file = child, depth = depth)
      if (child.isDirectory && child.path in expandedFolders) {
        appendChildren(child.path, depth + 1)
      }
    }
  }

  appendChildren("", 0)
  return result
}

@Composable
fun ProjectFileExplorerPanel(
  files: List<ProjectFile>,
  expandedFolders: Set<String>,
  openTabs: List<OpenEditorTab>,
  activeTab: OpenEditorTab?,
  recentFilePaths: List<String>,
  dirtyTabPaths: Set<String>,
  isSavingFile: Boolean,
  searchQuery: String,
  onSearchQueryChange: (String) -> Unit,
  onToggleFolder: (String) -> Unit,
  onSelectFile: (ProjectFile) -> Unit,
  onSelectTab: (String) -> Unit,
  onRequestCloseTab: (OpenEditorTab) -> Unit,
  onOpenRecentPath: (String) -> Unit,
  onTextFieldValueChange: (TextFieldValue, Boolean) -> Unit,
  onReplaceFullText: (String, TextRange) -> Unit,
  onInsertSnippet: (String, Int) -> Unit,
  onIndent: () -> Unit,
  onOutdent: () -> Unit,
  onSelectAll: () -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onToggleFold: (Int) -> Unit,
  onExpandAllFolds: () -> Unit,
  onSaveFileClick: (forceOverwrite: Boolean) -> Unit,
  onDiscardFileChangesClick: () -> Unit,
  onReloadFromDiskClick: () -> Unit,
  onNewFileClick: () -> Unit,
  onNewFolderClick: () -> Unit,
  onRenameFileClick: (ProjectFile) -> Unit,
  onMoveFileClick: (ProjectFile) -> Unit,
  onDeleteFileClick: (ProjectFile) -> Unit,
  modifier: Modifier = Modifier,
) {
  var explorerExpanded by rememberSaveable { mutableStateOf(true) }
  val showEditorPanel = openTabs.isNotEmpty() || recentFilePaths.isNotEmpty()

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val useSplitPane = maxWidth >= 720.dp && showEditorPanel

    if (useSplitPane) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.md),
        verticalAlignment = Alignment.Top,
      ) {
        ExplorerTreeSection(
          files = files,
          expandedFolders = expandedFolders,
          selectedPath = activeTab?.path,
          dirtyTabPaths = dirtyTabPaths,
          searchQuery = searchQuery,
          explorerExpanded = explorerExpanded,
          onToggleExplorer = { explorerExpanded = !explorerExpanded },
          onSearchQueryChange = onSearchQueryChange,
          onToggleFolder = onToggleFolder,
          onSelectFile = onSelectFile,
          onNewFileClick = onNewFileClick,
          onNewFolderClick = onNewFolderClick,
          onRenameFileClick = onRenameFileClick,
          onMoveFileClick = onMoveFileClick,
          onDeleteFileClick = onDeleteFileClick,
          modifier = Modifier.weight(0.38f),
        )
        OasisCodeEditorPanel(
          openTabs = openTabs,
          activeTab = activeTab,
          recentFilePaths = recentFilePaths,
          isSavingFile = isSavingFile,
          onSelectTab = onSelectTab,
          onRequestCloseTab = onRequestCloseTab,
          onOpenRecentPath = onOpenRecentPath,
          onTextFieldValueChange = onTextFieldValueChange,
          onReplaceFullText = onReplaceFullText,
          onInsertSnippet = onInsertSnippet,
          onIndent = onIndent,
          onOutdent = onOutdent,
          onSelectAll = onSelectAll,
          onUndo = onUndo,
          onRedo = onRedo,
          onToggleFold = onToggleFold,
          onExpandAllFolds = onExpandAllFolds,
          onSaveClick = onSaveFileClick,
          onDiscardClick = onDiscardFileChangesClick,
          onReloadFromDiskClick = onReloadFromDiskClick,
          modifier = Modifier.weight(0.62f),
        )
      }
    } else {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm),
      ) {
        ExplorerTreeSection(
          files = files,
          expandedFolders = expandedFolders,
          selectedPath = activeTab?.path,
          dirtyTabPaths = dirtyTabPaths,
          searchQuery = searchQuery,
          explorerExpanded = explorerExpanded,
          onToggleExplorer = { explorerExpanded = !explorerExpanded },
          onSearchQueryChange = onSearchQueryChange,
          onToggleFolder = onToggleFolder,
          onSelectFile = onSelectFile,
          onNewFileClick = onNewFileClick,
          onNewFolderClick = onNewFolderClick,
          onRenameFileClick = onRenameFileClick,
          onMoveFileClick = onMoveFileClick,
          onDeleteFileClick = onDeleteFileClick,
          modifier = Modifier.fillMaxWidth(),
        )

        if (showEditorPanel) {
          OasisCodeEditorPanel(
            openTabs = openTabs,
            activeTab = activeTab,
            recentFilePaths = recentFilePaths,
            isSavingFile = isSavingFile,
            onSelectTab = onSelectTab,
            onRequestCloseTab = onRequestCloseTab,
            onOpenRecentPath = onOpenRecentPath,
            onTextFieldValueChange = onTextFieldValueChange,
            onReplaceFullText = onReplaceFullText,
            onInsertSnippet = onInsertSnippet,
            onIndent = onIndent,
            onOutdent = onOutdent,
            onSelectAll = onSelectAll,
            onUndo = onUndo,
            onRedo = onRedo,
            onToggleFold = onToggleFold,
            onExpandAllFolds = onExpandAllFolds,
            onSaveClick = onSaveFileClick,
            onDiscardClick = onDiscardFileChangesClick,
            onReloadFromDiskClick = onReloadFromDiskClick,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}

@Composable
private fun ExplorerTreeSection(
  files: List<ProjectFile>,
  expandedFolders: Set<String>,
  selectedPath: String?,
  dirtyTabPaths: Set<String>,
  searchQuery: String,
  explorerExpanded: Boolean,
  onToggleExplorer: () -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onToggleFolder: (String) -> Unit,
  onSelectFile: (ProjectFile) -> Unit,
  onNewFileClick: () -> Unit,
  onNewFolderClick: () -> Unit,
  onRenameFileClick: (ProjectFile) -> Unit,
  onMoveFileClick: (ProjectFile) -> Unit,
  onDeleteFileClick: (ProjectFile) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val visibleNodes =
    remember(files, expandedFolders, searchQuery) {
      buildVisibleFileTree(files, expandedFolders, searchQuery)
    }

  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OasisSearchField(
        query = searchQuery,
        onQueryChange = onSearchQueryChange,
        placeholder = "Filter files…",
        inputTestTag = "workspace_file_search_input",
        modifier = Modifier.weight(1f),
      )
      OasisButton(
        onClick = onNewFileClick,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("workspace_new_file_button"),
      ) {
        Icon(
          Icons.AutoMirrored.Outlined.NoteAdd,
          contentDescription = "New file",
          modifier = Modifier.size(18.dp),
        )
      }
      OasisButton(
        onClick = onNewFolderClick,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("workspace_new_folder_button"),
      ) {
        Icon(
          Icons.Outlined.CreateNewFolder,
          contentDescription = "New folder",
          modifier = Modifier.size(18.dp),
        )
      }
    }

    // Collapsible Mobile Explorer Bar (lets phone users fold the tree away for focused coding)
    val toggleShape = RoundedCornerShape(OasisRadii.sm)
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .clip(toggleShape)
          .background(colors.surfaceInteractive.copy(alpha = 0.7f), toggleShape)
          .border(1.dp, colors.borderSubtle, toggleShape)
          .clickable(role = Role.Button, onClick = onToggleExplorer)
          .padding(horizontal = OasisSpacing.sm, vertical = 6.dp)
          .testTag("explorer_toggle_button"),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Files (${files.count { !it.isDirectory }})",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = colors.textPrimary,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = if (explorerExpanded) "Hide Explorer" else "Show Explorer",
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )
        Icon(
          imageVector =
            if (explorerExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
          contentDescription = if (explorerExpanded) "Collapse file explorer" else "Expand file explorer",
          tint = colors.textSecondary,
          modifier = Modifier.size(16.dp),
        )
      }
    }

    AnimatedVisibility(visible = explorerExpanded) {
      if (visibleNodes.isEmpty()) {
        OasisEmptyState(
          icon = Icons.Outlined.Folder,
          title = if (searchQuery.isBlank()) "No files in workspace" else "No matching files",
          description =
            if (searchQuery.isBlank()) "Create a file or folder inside this isolated project."
            else "No project files match \"$searchQuery\".",
        )
      } else {
        OasisSurfacePanel(modifier = Modifier.fillMaxWidth()) {
          visibleNodes.forEachIndexed { index, node ->
            if (index > 0) {
              HorizontalDivider(color = colors.divider)
            }
            val file = node.file
            val isExpanded = file.isDirectory && file.path in expandedFolders
            val isSelected = selectedPath == file.path
            val isDirty = file.path in dirtyTabPaths
            val startIndent = (node.depth * 14).dp

            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .defaultMinSize(minHeight = 48.dp)
                  .clip(RoundedCornerShape(OasisRadii.sm))
                  .background(
                    if (isSelected) colors.navActivePill else colors.canvas.copy(alpha = 0f),
                  )
                  .clickable(
                    interactionSource = null,
                    indication = ripple(color = colors.textPrimary),
                    role = Role.Button,
                    onClick = {
                      if (file.isDirectory) onToggleFolder(file.path) else onSelectFile(file)
                    },
                  )
                  .padding(start = startIndent + 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
                  .testTag("file_node_${file.path}"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (file.isDirectory) {
                Icon(
                  imageVector =
                    if (isExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                  contentDescription = if (isExpanded) "Collapse folder" else "Expand folder",
                  tint = colors.textMuted,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                  imageVector =
                    if (isExpanded) Icons.Outlined.FolderOpen else Icons.Outlined.Folder,
                  contentDescription = null,
                  tint = colors.textPrimary,
                  modifier = Modifier.size(18.dp),
                )
              } else {
                Spacer(Modifier.width(18.dp))
                Icon(
                  imageVector = fileIconForExtension(file.extension),
                  contentDescription = null,
                  tint = if (isSelected) colors.textPrimary else colors.textSecondary,
                  modifier = Modifier.size(17.dp),
                )
              }
              Spacer(Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  if (isDirty) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                      text = "•",
                      style = MaterialTheme.typography.titleSmall,
                      color = colors.statusWarning,
                    )
                  }
                }
                if (!file.isDirectory) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    if (file.extension.isNotEmpty()) {
                      Text(
                        text = file.extension.uppercase(),
                        style = OasisCodeTypography.codeSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                      )
                    }
                    Text(
                      text = formatByteSize(file.sizeBytes),
                      style = MaterialTheme.typography.labelSmall,
                      color = colors.textMuted,
                    )
                  }
                }
              }
              IconButton(
                onClick = { onRenameFileClick(file) },
                modifier =
                  Modifier
                    .minimumInteractiveComponentSize()
                    .size(36.dp)
                    .testTag("rename_file_${file.path}"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.DriveFileRenameOutline,
                  contentDescription = "Rename ${file.name}",
                  tint = colors.textMuted,
                  modifier = Modifier.size(16.dp),
                )
              }
              IconButton(
                onClick = { onMoveFileClick(file) },
                modifier =
                  Modifier
                    .minimumInteractiveComponentSize()
                    .size(36.dp)
                    .testTag("move_file_${file.path}"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Outlined.DriveFileMove,
                  contentDescription = "Move ${file.name}",
                  tint = colors.textMuted,
                  modifier = Modifier.size(16.dp),
                )
              }
              IconButton(
                onClick = { onDeleteFileClick(file) },
                modifier =
                  Modifier
                    .minimumInteractiveComponentSize()
                    .size(36.dp)
                    .testTag("delete_file_${file.path}"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.DeleteOutline,
                  contentDescription = "Delete ${file.name}",
                  tint = colors.textMuted,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}
