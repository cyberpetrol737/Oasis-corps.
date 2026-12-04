package com.example.ui.components.projects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.state.AutosavePhase
import com.example.ui.state.OpenEditorTab
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OasisCodeEditorPanel(
  openTabs: List<OpenEditorTab>,
  activeTab: OpenEditorTab?,
  recentFilePaths: List<String>,
  isSavingFile: Boolean,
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
  onSaveClick: (forceOverwrite: Boolean) -> Unit,
  onDiscardClick: () -> Unit,
  onReloadFromDiskClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  val clipboardManager = LocalClipboardManager.current
  val coroutineScope = rememberCoroutineScope()
  val bringIntoViewRequester = remember { BringIntoViewRequester() }
  val density = LocalDensity.current
  val imeBottom = WindowInsets.ime.getBottom(density)
  val isImeVisible = imeBottom > 0
  var editorHasFocus by remember { mutableStateOf(false) }
  LaunchedEffect(editorHasFocus, imeBottom) {
    if (editorHasFocus && imeBottom > 0) {
      bringIntoViewRequester.bringIntoView()
    }
  }

  var showRecentMenu by remember { mutableStateOf(false) }
  var showFindPanel by rememberSaveable { mutableStateOf(false) }
  var showReplaceRow by rememberSaveable { mutableStateOf(false) }
  var findQuery by rememberSaveable { mutableStateOf("") }
  var replaceQuery by rememberSaveable { mutableStateOf("") }
  var matchCase by rememberSaveable { mutableStateOf(false) }
  var activeMatchIndex by rememberSaveable { mutableIntStateOf(0) }
  var showFoldMenu by remember { mutableStateOf(false) }
  var showMoreMenu by remember { mutableStateOf(false) }

  OasisSurfacePanel(
    modifier =
      modifier
        .fillMaxWidth()
        .onPreviewKeyEvent { event ->
          if (activeTab == null || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
          val modPressed = event.isCtrlPressed || event.isMetaPressed
          when {
            modPressed && event.key == Key.S -> {
              onSaveClick(false)
              true
            }
            modPressed && event.key == Key.F -> {
              showFindPanel = true
              showReplaceRow = true
              true
            }
            modPressed && event.key == Key.H -> {
              showFindPanel = true
              showReplaceRow = true
              true
            }
            else -> false
          }
        }
        .testTag("workspace_file_preview_panel"),
    contentPadding = PaddingValues(OasisSpacing.sm),
  ) {
    // 1. Scrollable File Tabs Bar + Recent Files Picker
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
    ) {
      LazyRow(
        modifier = Modifier.weight(1f).testTag("editor_tabs_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        items(openTabs, key = { it.path }) { tab ->
          val isActive = tab.path == activeTab?.path
          val tabShape = RoundedCornerShape(OasisRadii.sm)
          Row(
            modifier =
              Modifier
                .defaultMinSize(minHeight = 44.dp)
                .clip(tabShape)
                .background(
                  if (isActive) colors.navActivePill else colors.surfaceInteractive.copy(alpha = 0.7f),
                  tabShape,
                )
                .border(
                  1.dp,
                  if (isActive) colors.borderStrong else colors.borderSubtle,
                  tabShape,
                ),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              modifier =
                Modifier
                  .defaultMinSize(minHeight = 44.dp)
                  .clickable(role = Role.Tab, onClick = { onSelectTab(tab.path) })
                  .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                  .testTag("editor_tab_${tab.path}"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = fileIconForExtension(tab.file.extension),
                contentDescription = null,
                tint = if (isActive) colors.textPrimary else colors.textSecondary,
                modifier = Modifier.size(14.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = tab.file.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isActive) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (tab.isDirty) {
                Spacer(Modifier.width(4.dp))
                Text(
                  text = "•",
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.statusWarning,
                  modifier = Modifier.testTag("editor_tab_dirty_${tab.path}"),
                )
              }
            }
            IconButton(
              onClick = { onRequestCloseTab(tab) },
              modifier = Modifier.size(40.dp).testTag("close_tab_${tab.path}"),
            ) {
              Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Close ${tab.file.name}",
                tint = colors.textMuted,
                modifier = Modifier.size(14.dp),
              )
            }
          }
        }
      }

      if (recentFilePaths.isNotEmpty()) {
        Box {
          val badgeShape = RoundedCornerShape(OasisRadii.sm)
          Row(
            modifier =
              Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(badgeShape)
                .background(colors.surfaceInteractive, badgeShape)
                .border(1.dp, colors.borderSubtle, badgeShape)
                .clickable(role = Role.Button, onClick = { showRecentMenu = true })
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("editor_recent_files_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.History,
              contentDescription = "Recent files",
              tint = colors.textSecondary,
              modifier = Modifier.size(15.dp),
            )
            Text(
              text = "Recent",
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary,
            )
          }

          DropdownMenu(
            expanded = showRecentMenu,
            onDismissRequest = { showRecentMenu = false },
            modifier = Modifier.background(colors.surfaceElevated),
          ) {
            recentFilePaths.forEach { recentPath ->
              DropdownMenuItem(
                text = {
                  Text(
                    text = recentPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                  )
                },
                onClick = {
                  showRecentMenu = false
                  onOpenRecentPath(recentPath)
                },
                modifier = Modifier.testTag("recent_file_$recentPath"),
              )
            }
          }
        }
      }
    }

    if (activeTab == null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      Text(
        text = "Select a file from the Explorer above or open one from Recent Files to begin editing.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.padding(vertical = OasisSpacing.md),
      )
      return@OasisSurfacePanel
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    val fullText = activeTab.textFieldValue.text
    val fullSelection = activeTab.textFieldValue.selection
    val fullLineCount = remember(fullText) { fullText.count { it == '\n' } + 1 }
    val (cursorLine, cursorCol) =
      remember(fullText, fullSelection.start) {
        CodeEditorTransform.cursorLineAndColumn(fullText, fullSelection.start)
      }
    val foldBlocks =
      remember(fullText, activeTab.file.extension) {
        CodeFoldingEngine.detectFoldableBlocks(fullText, activeTab.file.extension)
      }
    val foldProjection =
      remember(fullText, foldBlocks, activeTab.foldedStartLines) {
        CodeFoldingEngine.projectDocument(fullText, foldBlocks, activeTab.foldedStartLines)
      }

    val searchMatchesFull =
      remember(fullText, findQuery, matchCase, showFindPanel) {
        if (showFindPanel && findQuery.isNotEmpty()) {
          CodeSearchEngine.findMatches(fullText, findQuery, matchCase)
        } else {
          emptyList()
        }
      }
    val safeMatchIndex =
      if (searchMatchesFull.isEmpty()) -1
      else activeMatchIndex.coerceIn(0, searchMatchesFull.lastIndex)

    val displayText = foldProjection.displayText
    val displaySearchMatches =
      remember(displayText, findQuery, matchCase, showFindPanel, foldProjection.isFolded, searchMatchesFull) {
        if (!showFindPanel || findQuery.isEmpty()) emptyList()
        else if (!foldProjection.isFolded) searchMatchesFull
        else CodeSearchEngine.findMatches(displayText, findQuery, matchCase)
      }

    // 2. Active File Metadata + Autosave & Dirty Status
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = activeTab.path,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          // Preserve exact "Modified" / "Saved" semantics for workspace status monitoring
          Text(
            text = if (activeTab.isDirty) "Modified" else "Saved",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (activeTab.isDirty) colors.statusWarning else colors.statusSuccess,
            modifier = Modifier.testTag("workspace_editor_status_label"),
          )
        }
        val autosaveNote =
          when (activeTab.autosaveStatus.phase) {
            AutosavePhase.PENDING -> "Autosave queued"
            AutosavePhase.SAVING -> "Autosaving…"
            AutosavePhase.SAVED -> activeTab.autosaveStatus.message ?: "Autosaved"
            AutosavePhase.ERROR -> "Save failed"
            AutosavePhase.IDLE -> activeTab.autosaveStatus.message ?: "Ready"
          }
        Text(
          text =
            buildString {
              append("Ln $cursorLine, Col $cursorCol · $fullLineCount lines")
              if (OasisSyntaxHighlighter.supportsHighlighting(activeTab.file.extension)) {
                append(" · .${activeTab.file.extension}")
              }
              if (foldProjection.isFolded) {
                append(" · ${foldProjection.activeBlocks.size} folded")
              }
              append(" · $autosaveNote")
            },
          style = MaterialTheme.typography.labelSmall,
          color =
            if (activeTab.autosaveStatus.phase == AutosavePhase.ERROR) colors.statusError
            else colors.textMuted,
          modifier = Modifier.testTag("workspace_autosave_status_badge"),
        )
      }
    }

    // 3. External Modification Conflict / Save Error Recovery Banner
    val errorOrConflict = activeTab.externalConflictMessage ?: activeTab.autosaveStatus.message?.takeIf {
      activeTab.autosaveStatus.phase == AutosavePhase.ERROR
    }
    if (errorOrConflict != null) {
      Spacer(Modifier.height(OasisSpacing.xs))
      val bannerShape = RoundedCornerShape(OasisRadii.sm)
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(bannerShape)
            .background(colors.statusErrorSurface, bannerShape)
            .border(1.dp, colors.statusError, bannerShape)
            .padding(OasisSpacing.xs)
            .testTag("editor_conflict_or_error_banner"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.statusError,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "$errorOrConflict Unsaved buffer preserved safely.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
        ) {
          if (activeTab.externalConflictMessage != null) {
            OasisButton(
              onClick = onReloadFromDiskClick,
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("editor_reload_disk_button"),
            ) {
              Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(4.dp))
              Text("Reload Disk")
            }
          }
          OasisButton(
            onClick = { onSaveClick(activeTab.externalConflictMessage != null) },
            style = OasisButtonStyle.Primary,
            modifier = Modifier.testTag("editor_retry_overwrite_button"),
          ) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(
              if (activeTab.externalConflictMessage != null) "Overwrite Save" else "Retry Save"
            )
          }
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    // 4. Primary Action Row (Save / Revert + Undo / Redo / Find / Fold / Clipboard)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val canExplicitSave =
        (activeTab.isDirty ||
          activeTab.autosaveStatus.phase == AutosavePhase.ERROR ||
          activeTab.externalConflictMessage != null) && !isSavingFile

      OasisButton(
        onClick = { onSaveClick(false) },
        enabled = canExplicitSave,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.weight(1f).testTag("workspace_file_save_button"),
      ) {
        if (isSavingFile) {
          CircularProgressIndicator(
            modifier = Modifier.size(15.dp),
            strokeWidth = 2.dp,
            color = colors.buttonPrimaryText,
          )
          Spacer(Modifier.width(6.dp))
          Text("Saving…", fontWeight = FontWeight.SemiBold)
        } else {
          Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Save File", fontWeight = FontWeight.SemiBold)
        }
      }

      OasisButton(
        onClick = onDiscardClick,
        enabled = activeTab.isDirty && !isSavingFile,
        style = OasisButtonStyle.Secondary,
        modifier = Modifier.testTag("workspace_file_discard_button"),
      ) {
        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Revert")
      }
    }

    Spacer(Modifier.height(6.dp))

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      EditorToolbarIconButton(
        icon = Icons.AutoMirrored.Outlined.Undo,
        contentDescription = "Undo",
        enabled = activeTab.canUndo,
        onClick = onUndo,
        testTag = "editor_undo_button",
      )
      EditorToolbarIconButton(
        icon = Icons.AutoMirrored.Outlined.Redo,
        contentDescription = "Redo",
        enabled = activeTab.canRedo,
        onClick = onRedo,
        testTag = "editor_redo_button",
      )
      EditorToolbarIconButton(
        icon = Icons.Outlined.FindReplace,
        contentDescription = "Find and replace",
        enabled = true,
        selected = showFindPanel,
        onClick = {
          showFindPanel = !showFindPanel
          if (showFindPanel) showReplaceRow = true
        },
        testTag = "editor_find_button",
      )
      Box {
        EditorToolbarIconButton(
          icon =
            if (foldProjection.isFolded) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
          contentDescription = "Code folding",
          enabled = foldBlocks.isNotEmpty() || activeTab.foldedStartLines.isNotEmpty(),
          selected = foldProjection.isFolded,
          onClick = { showFoldMenu = true },
          testTag = "editor_fold_button",
        )
        DropdownMenu(
          expanded = showFoldMenu,
          onDismissRequest = { showFoldMenu = false },
          modifier = Modifier.background(colors.surfaceElevated),
        ) {
          if (activeTab.foldedStartLines.isNotEmpty()) {
            DropdownMenuItem(
              text = {
                Text(
                  "Expand all folded blocks",
                  color = colors.statusWarning,
                  fontWeight = FontWeight.SemiBold,
                )
              },
              onClick = {
                showFoldMenu = false
                onExpandAllFolds()
              },
              modifier = Modifier.testTag("editor_expand_all_folds_button"),
            )
            HorizontalDivider(color = colors.divider)
          }
          if (foldBlocks.isEmpty()) {
            DropdownMenuItem(
              text = { Text("No multi-line blocks detected", color = colors.textMuted) },
              onClick = { showFoldMenu = false },
            )
          } else {
            foldBlocks.forEach { block ->
              val isFolded = block.startLine in activeTab.foldedStartLines
              DropdownMenuItem(
                text = {
                  Text(
                    text =
                      if (isFolded) "Unfold L${block.startLine}–${block.endLine}: ${block.label}"
                      else "Fold L${block.startLine}–${block.endLine}: ${block.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isFolded) colors.statusSuccess else colors.textPrimary,
                  )
                },
                onClick = {
                  showFoldMenu = false
                  onToggleFold(block.startLine)
                },
                modifier = Modifier.testTag("editor_fold_block_${block.startLine}"),
              )
            }
          }
        }
      }

      EditorToolbarIconButton(
        icon = Icons.Outlined.SelectAll,
        contentDescription = "Select all",
        enabled = fullText.isNotEmpty(),
        onClick = onSelectAll,
        testTag = "editor_select_all_button",
      )

      Box {
        EditorToolbarIconButton(
          icon = Icons.Outlined.MoreVert,
          contentDescription = "Clipboard & edit actions",
          enabled = true,
          onClick = { showMoreMenu = true },
          testTag = "editor_more_actions_button",
        )
        DropdownMenu(
          expanded = showMoreMenu,
          onDismissRequest = { showMoreMenu = false },
          modifier = Modifier.background(colors.surfaceElevated),
        ) {
          DropdownMenuItem(
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
            text = { Text("Copy selection / file", color = colors.textPrimary) },
            onClick = {
              showMoreMenu = false
              val s = min(fullSelection.start, fullSelection.end).coerceIn(0, fullText.length)
              val e = max(fullSelection.start, fullSelection.end).coerceIn(0, fullText.length)
              val slice = if (e > s) fullText.substring(s, e) else fullText
              clipboardManager.setText(AnnotatedString(slice))
            },
            modifier = Modifier.testTag("editor_action_copy"),
          )
          DropdownMenuItem(
            leadingIcon = { Icon(Icons.Outlined.ContentCut, contentDescription = null) },
            text = { Text("Cut selection", color = colors.textPrimary) },
            onClick = {
              showMoreMenu = false
              val s = min(fullSelection.start, fullSelection.end).coerceIn(0, fullText.length)
              val e = max(fullSelection.start, fullSelection.end).coerceIn(0, fullText.length)
              if (e > s) {
                clipboardManager.setText(AnnotatedString(fullText.substring(s, e)))
                val cut = fullText.substring(0, s) + fullText.substring(e)
                onReplaceFullText(cut, TextRange(s))
              }
            },
            modifier = Modifier.testTag("editor_action_cut"),
          )
          DropdownMenuItem(
            leadingIcon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
            text = { Text("Paste at cursor", color = colors.textPrimary) },
            onClick = {
              showMoreMenu = false
              val pasted = clipboardManager.getText()?.text
              if (!pasted.isNullOrEmpty()) {
                onInsertSnippet(pasted, pasted.length)
              }
            },
            modifier = Modifier.testTag("editor_action_paste"),
          )
        }
      }
    }

    // 5. Find & Find-and-Replace Panel
    AnimatedVisibility(visible = showFindPanel) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(OasisRadii.sm))
            .background(colors.surfaceInteractive)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(OasisRadii.sm))
            .padding(OasisSpacing.xs)
            .testTag("editor_find_panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OasisTextField(
            value = findQuery,
            onValueChange = {
              findQuery = it
              activeMatchIndex = 0
            },
            placeholder = "Find in file…",
            inputTestTag = "editor_find_input",
            modifier = Modifier.weight(1f),
          )
          Text(
            text =
              if (searchMatchesFull.isEmpty()) "0"
              else "${safeMatchIndex + 1}/${searchMatchesFull.size}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.testTag("editor_find_count_label"),
          )
          EditorTextChipButton(
            label = "Aa",
            selected = matchCase,
            onClick = { matchCase = !matchCase },
            testTag = "editor_find_case_button",
          )
          EditorToolbarIconButton(
            icon = Icons.Outlined.ArrowUpward,
            contentDescription = "Previous match",
            enabled = searchMatchesFull.isNotEmpty(),
            onClick = {
              val idx = CodeSearchEngine.previousMatchIndex(searchMatchesFull, fullSelection.start)
              if (idx >= 0) {
                activeMatchIndex = idx
                val m = searchMatchesFull[idx]
                onReplaceFullText(fullText, TextRange(m.first, m.last + 1))
              }
            },
            testTag = "editor_find_prev_button",
          )
          EditorToolbarIconButton(
            icon = Icons.Outlined.ArrowDownward,
            contentDescription = "Next match",
            enabled = searchMatchesFull.isNotEmpty(),
            onClick = {
              val idx = CodeSearchEngine.nextMatchIndex(searchMatchesFull, fullSelection.end)
              if (idx >= 0) {
                activeMatchIndex = idx
                val m = searchMatchesFull[idx]
                onReplaceFullText(fullText, TextRange(m.first, m.last + 1))
              }
            },
            testTag = "editor_find_next_button",
          )
          EditorToolbarIconButton(
            icon = Icons.Outlined.Close,
            contentDescription = "Close find",
            enabled = true,
            onClick = { showFindPanel = false },
            testTag = "editor_find_close_button",
          )
        }

        if (showReplaceRow) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OasisTextField(
              value = replaceQuery,
              onValueChange = { replaceQuery = it },
              placeholder = "Replace with…",
              inputTestTag = "editor_replace_input",
              modifier = Modifier.weight(1f),
            )
            OasisButton(
              onClick = {
                if (safeMatchIndex in searchMatchesFull.indices) {
                  val targetRange = searchMatchesFull[safeMatchIndex]
                  val (updated, sel) = CodeSearchEngine.replaceMatch(fullText, targetRange, replaceQuery)
                  if (foldProjection.isFolded) onExpandAllFolds()
                  onReplaceFullText(updated, sel)
                }
              },
              enabled = searchMatchesFull.isNotEmpty(),
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("editor_replace_one_button"),
            ) {
              Text("Replace")
            }
            OasisButton(
              onClick = {
                val (updated, count) =
                  CodeSearchEngine.replaceAll(fullText, findQuery, replaceQuery, matchCase)
                if (count > 0) {
                  if (foldProjection.isFolded) onExpandAllFolds()
                  onReplaceFullText(updated, TextRange(0))
                }
              },
              enabled = searchMatchesFull.isNotEmpty(),
              style = OasisButtonStyle.Secondary,
              modifier = Modifier.testTag("editor_replace_all_button"),
            ) {
              Text("All")
            }
          }
        }
      }
    }

    Spacer(Modifier.height(OasisSpacing.xs))

    // 6. High-Performance Synchronized Code Canvas (Canvas Gutter + Line Highlight + Editable Field)
    val codeShape = RoundedCornerShape(OasisRadii.md)
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    var textLayoutResult by remember(activeTab.path) { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeightPx by remember { mutableIntStateOf(600) }
    val textMeasurer = rememberTextMeasurer()

    val visualTransformation =
      remember(activeTab.file.extension, colors, displaySearchMatches, safeMatchIndex) {
        OasisSyntaxHighlighter.visualTransformation(
          extension = activeTab.file.extension,
          colors = colors,
          searchMatches = displaySearchMatches,
          activeMatchIndex = if (foldProjection.isFolded) 0 else safeMatchIndex,
        )
      }

    // Track display TextFieldValue safely when folded vs unfolded
    var foldedUiSelection by remember(activeTab.path, activeTab.foldedStartLines) {
      mutableStateOf(
        TextRange(fullSelection.start.coerceIn(0, displayText.length))
      )
    }
    val displayTextFieldValue =
      if (!foldProjection.isFolded) {
        activeTab.textFieldValue
      } else {
        TextFieldValue(
          text = displayText,
          selection =
            TextRange(
              foldedUiSelection.start.coerceIn(0, displayText.length),
              foldedUiSelection.end.coerceIn(0, displayText.length),
            ),
        )
      }

    val digitCount = max(3, fullLineCount.toString().length)
    val gutterWidthDp = (digitCount * 8 + 18).dp

    // Auto-scroll verticalScroll smoothly if cursor moves outside viewport while typing
    val activeDisplayCursor = displayTextFieldValue.selection.start.coerceIn(0, displayText.length)
    val activeDisplayLine =
      remember(displayText, activeDisplayCursor) {
        CodeEditorTransform.cursorLineAndColumn(displayText, activeDisplayCursor).first - 1
      }

    LaunchedEffect(activeDisplayLine, textLayoutResult) {
      val layout = textLayoutResult ?: return@LaunchedEffect
      if (activeDisplayLine in 0 until layout.lineCount) {
        val lineTop = layout.getLineTop(activeDisplayLine).toInt()
        val lineBottom = layout.getLineBottom(activeDisplayLine).toInt()
        val currentScroll = verticalScroll.value
        val viewBottom = currentScroll + viewportHeightPx
        if (lineTop < currentScroll) {
          verticalScroll.scrollTo(lineTop.coerceAtLeast(0))
        } else if (lineBottom > viewBottom && viewportHeightPx > 0) {
          verticalScroll.scrollTo((lineBottom - viewportHeightPx + 12).coerceAtLeast(0))
        }
      }
    }

    val gutterHeightDp =
      with(androidx.compose.ui.platform.LocalDensity.current) {
        val textPx = (textLayoutResult?.size?.height ?: 0) + 12
        maxOf(224f, textPx.toDp().value).dp
      }

    Box(modifier = Modifier.fillMaxWidth().testTag("workspace_editor_canvas_container")) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(
              min = if (isImeVisible) 160.dp else 240.dp,
              max = if (isImeVisible) 260.dp else 440.dp,
            )
            .bringIntoViewRequester(bringIntoViewRequester)
          .clip(codeShape)
          .background(colors.codeSurface, codeShape)
          .border(
            1.dp,
            when {
              activeTab.externalConflictMessage != null ||
                activeTab.autosaveStatus.phase == AutosavePhase.ERROR -> colors.statusError
              activeTab.isDirty -> colors.borderStrong
              else -> colors.borderSubtle
            },
            codeShape,
          )
          .onSizeChanged { viewportHeightPx = it.height }
          .verticalScroll(verticalScroll)
          .padding(vertical = OasisSpacing.xs),
    ) {
      // Viewport-virtualized Canvas Gutter: renders O(visible lines) seamlessly for 10,000+ line files
      val displayLineNumbers = foldProjection.displayLineToSourceLine
      val lastDisplayNumber = displayLineNumbers.lastOrNull() ?: fullLineCount
      Canvas(
        modifier =
          Modifier
            .width(gutterWidthDp)
            .height(gutterHeightDp)
            .background(colors.codeGutter)
            .padding(vertical = 2.dp)
            .semantics {
              contentDescription = "Line numbers 1 to $lastDisplayNumber"
            }
            .testTag("editor_line_gutter"),
      ) {
        val layout = textLayoutResult
        val totalVisualLines = layout?.lineCount ?: displayLineNumbers.size
        if (totalVisualLines <= 0) return@Canvas

        val scrollTop = verticalScroll.value.toFloat()
        val scrollBottom = scrollTop + viewportHeightPx.toFloat().coerceAtLeast(300f)

        val firstLine =
          if (layout != null) {
            (layout.getLineForVerticalPosition((scrollTop - 40f).coerceAtLeast(0f))).coerceIn(
              0,
              totalVisualLines - 1,
            )
          } else {
            0
          }
        val lastLine =
          if (layout != null) {
            (layout.getLineForVerticalPosition(scrollBottom + 40f)).coerceIn(firstLine, totalVisualLines - 1)
          } else {
            min(totalVisualLines - 1, 60)
          }

        val lineHeightPx = 20.dp.toPx()
        for (lineIdx in firstLine..lastLine) {
          val srcLineNumber =
            displayLineNumbers.getOrNull(lineIdx) ?: (lineIdx + 1)
          val topY = layout?.getLineTop(lineIdx) ?: (lineIdx * lineHeightPx)
          val lineHeight =
            if (layout != null) layout.getLineBottom(lineIdx) - topY else lineHeightPx
          val isCurrent = lineIdx == activeDisplayLine

          if (isCurrent) {
            drawRect(
              color = colors.codeLineHighlight,
              topLeft = Offset(0f, topY),
              size = Size(size.width, lineHeight),
            )
          }

          val isFoldedMarker = lineIdx in foldProjection.foldedRangeByMarkerLine
          val labelText =
            if (isFoldedMarker) "…" else srcLineNumber.toString()
          val measured =
            textMeasurer.measure(
              text = AnnotatedString(labelText),
              style =
                OasisCodeTypography.lineNumber.copy(
                  color = if (isCurrent) colors.textPrimary else colors.textMuted,
                  fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                ),
            )
          val xOffset = (size.width - measured.size.width - 8.dp.toPx()).coerceAtLeast(2.dp.toPx())
          val yOffset = topY + ((lineHeight - measured.size.height) / 2f).coerceAtLeast(0f)
          drawText(measured, topLeft = Offset(xOffset, yOffset))
        }
      }

      Spacer(Modifier.width(8.dp))

      // Live Editable Code Field with current line highlight & hardware keyboard shortcuts
      Box(
        modifier =
          Modifier
            .weight(1f)
            .horizontalScroll(horizontalScroll)
            .drawBehind {
              val layout = textLayoutResult ?: return@drawBehind
              if (activeDisplayLine in 0 until layout.lineCount) {
                val top = layout.getLineTop(activeDisplayLine)
                val bottom = layout.getLineBottom(activeDisplayLine)
                drawRect(
                  color = colors.codeLineHighlight,
                  topLeft = Offset(0f, top),
                  size = Size(size.width, (bottom - top).coerceAtLeast(1f)),
                )
              }
            }
            .padding(end = OasisSpacing.sm, top = 2.dp, bottom = 2.dp),
      ) {
        BasicTextField(
          value = displayTextFieldValue,
          onValueChange = { nextValue ->
            if (!foldProjection.isFolded) {
              onTextFieldValueChange(nextValue, true)
            } else {
              foldedUiSelection = nextValue.selection
              if (nextValue.text != displayText) {
                val merged =
                  CodeFoldingEngine.mergeDisplayEditIntoFullBuffer(
                    originalFullText = fullText,
                    previousProjection = foldProjection,
                    editedDisplayText = nextValue.text,
                  )
                val clamped =
                  TextRange(
                    nextValue.selection.start.coerceIn(0, merged.length),
                    nextValue.selection.end.coerceIn(0, merged.length),
                  )
                onReplaceFullText(merged, clamped)
              }
            }
          },
          textStyle = OasisCodeTypography.codeBody.copy(color = colors.textPrimary),
          cursorBrush = SolidColor(colors.textPrimary),
          visualTransformation = visualTransformation,
          onTextLayout = { layout -> textLayoutResult = layout },
          modifier =
            Modifier
              .fillMaxWidth()
              .defaultMinSize(minWidth = 300.dp, minHeight = 220.dp)
              .onFocusChanged { state ->
                editorHasFocus = state.isFocused
                if (state.isFocused) {
                  coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
                }
              }
              .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val modPressed = event.isCtrlPressed || event.isMetaPressed
                when {
                  modPressed && event.key == Key.S -> {
                    onSaveClick(false)
                    true
                  }
                  modPressed && event.key == Key.Z && event.isShiftPressed -> {
                    onRedo()
                    true
                  }
                  modPressed && event.key == Key.Z -> {
                    onUndo()
                    true
                  }
                  modPressed && event.key == Key.Y -> {
                    onRedo()
                    true
                  }
                  modPressed && event.key == Key.F -> {
                    showFindPanel = true
                    showReplaceRow = true
                    true
                  }
                  modPressed && event.key == Key.H -> {
                    showFindPanel = true
                    showReplaceRow = true
                    true
                  }
                  modPressed && event.key == Key.A -> {
                    onSelectAll()
                    true
                  }
                  event.key == Key.Tab -> {
                    if (event.isShiftPressed) onOutdent() else onIndent()
                    true
                  }
                  else -> false
                }
              }
              .testTag("workspace_file_editor_input"),
        )
      }
      }
    }

    Spacer(Modifier.height(6.dp))

    // 7. Mobile Keyboard Accessory Bar (quick coding symbols + Undo/Redo/Find/Save)
    Box(modifier = Modifier.fillMaxWidth().testTag("editor_accessory_container")) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("editor_accessory_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
      AccessoryKeyButton(label = "Tab", onClick = onIndent, testTag = "accessory_key_tab")
      AccessoryKeyButton(
        label = "{ }",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("{}", 1)
        },
        testTag = "accessory_key_braces",
      )
      AccessoryKeyButton(
        label = "( )",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("()", 1)
        },
        testTag = "accessory_key_parens",
      )
      AccessoryKeyButton(
        label = "[ ]",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("[]", 1)
        },
        testTag = "accessory_key_brackets",
      )
      AccessoryKeyButton(
        label = "\" \"",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("\"\"", 1)
        },
        testTag = "accessory_key_double_quotes",
      )
      AccessoryKeyButton(
        label = "' '",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("''", 1)
        },
        testTag = "accessory_key_single_quotes",
      )
      AccessoryKeyButton(
        label = "< >",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet("<>", 1)
        },
        testTag = "accessory_key_angles",
      )
      AccessoryKeyButton(
        label = ";",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet(";", 1)
        },
      )
      AccessoryKeyButton(
        label = "=",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet(" = ", 3)
        },
      )
      AccessoryKeyButton(
        label = "->",
        onClick = {
          if (foldProjection.isFolded) onExpandAllFolds()
          onInsertSnippet(" -> ", 4)
        },
      )
      }
    }
  }
}

@Composable
private fun EditorToolbarIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
  testTag: String,
  selected: Boolean = false,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  IconButton(
    onClick = onClick,
    enabled = enabled,
    modifier =
      Modifier
        .minimumInteractiveComponentSize()
        .size(40.dp)
        .clip(shape)
        .background(if (selected) colors.navActivePill else colors.surfaceInteractive.copy(alpha = 0.7f))
        .border(
          1.dp,
          if (selected) colors.borderStrong else colors.borderSubtle,
          shape,
        )
        .testTag(testTag),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint =
        when {
          !enabled -> colors.textMuted.copy(alpha = 0.45f)
          selected -> colors.textPrimary
          else -> colors.textSecondary
        },
      modifier = Modifier.size(17.dp),
    )
  }
}

@Composable
private fun EditorTextChipButton(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  testTag: String,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  Box(
    modifier =
      Modifier
        .minimumInteractiveComponentSize()
        .clip(shape)
        .background(if (selected) colors.chipSelectedBg else colors.chipUnselectedBg, shape)
        .border(1.dp, if (selected) colors.borderStrong else colors.borderSubtle, shape)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 8.dp)
        .testTag(testTag),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = OasisCodeTypography.codeSmall,
      fontWeight = FontWeight.SemiBold,
      color = if (selected) colors.chipSelectedText else colors.chipUnselectedText,
    )
  }
}

@Composable
private fun AccessoryKeyButton(
  label: String,
  onClick: () -> Unit,
  testTag: String? = null,
) {
  val colors = OasisTheme.colors
  val shape = RoundedCornerShape(OasisRadii.sm)
  Box(
    modifier =
      Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 40.dp)
        .clip(shape)
        .background(colors.surfaceInteractive, shape)
        .border(1.dp, colors.borderSubtle, shape)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp)
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = OasisCodeTypography.codeSmall,
      fontWeight = FontWeight.SemiBold,
      color = colors.textPrimary,
    )
  }
}
