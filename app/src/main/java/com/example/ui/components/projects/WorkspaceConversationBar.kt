package com.example.ui.components.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ProjectAiConversation
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisConfirmationDialog
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisPillChip
import com.example.ui.components.OasisSurfacePanel
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme

@Composable
fun WorkspaceConversationBar(
  projectName: String,
  conversations: List<ProjectAiConversation>,
  activeConversation: ProjectAiConversation?,
  isBusy: Boolean,
  onSelectConversation: (ProjectAiConversation) -> Unit,
  onCreateConversation: (String?) -> Unit,
  onRenameConversation: (conversationId: String, newTitle: String) -> Unit,
  onDeleteConversation: (conversationId: String) -> Unit,
  onCloseConversation: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var showCreateDialog by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<ProjectAiConversation?>(null) }
  var deleteTarget by remember { mutableStateOf<ProjectAiConversation?>(null) }

  OasisSurfacePanel(modifier = modifier.fillMaxWidth()) {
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
          imageVector = Icons.Outlined.ChatBubbleOutline,
          contentDescription = null,
          tint = colors.textPrimary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Conversations (${conversations.size})",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (activeConversation != null) {
          OasisIconButton(
            onClick = { renameTarget = activeConversation },
            icon = Icons.Outlined.Edit,
            contentDescription = "Rename conversation",
            enabled = !isBusy,
            modifier = Modifier.testTag("workspace_ai_rename_conversation_button"),
          )
          OasisIconButton(
            onClick = { deleteTarget = activeConversation },
            icon = Icons.Outlined.DeleteOutline,
            contentDescription = "Delete conversation",
            enabled = !isBusy,
            modifier = Modifier.testTag("workspace_ai_delete_conversation_button"),
          )
          OasisIconButton(
            onClick = onCloseConversation,
            icon = Icons.Outlined.Close,
            contentDescription = "Close active conversation",
            enabled = !isBusy,
            modifier = Modifier.testTag("workspace_ai_close_conversation_button"),
          )
        }
        OasisButton(
          onClick = { showCreateDialog = true },
          style = OasisButtonStyle.Secondary,
          enabled = !isBusy,
          modifier = Modifier.testTag("workspace_ai_new_conversation_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("New", style = MaterialTheme.typography.labelLarge)
        }
      }
    }

    if (conversations.isNotEmpty()) {
      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        conversations.forEach { conv ->
          val isSelected = conv.id == activeConversation?.id
          OasisPillChip(
            label = conv.title,
            selected = isSelected,
            onClick = { onSelectConversation(conv) },
            modifier = Modifier.testTag("workspace_conversation_chip_${conv.id}"),
          )
        }
      }
    }

    if (activeConversation == null) {
      Spacer(Modifier.height(OasisSpacing.sm))
      val emptyShape = RoundedCornerShape(OasisRadii.md)
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(emptyShape)
            .background(colors.surfaceSecondary, emptyShape)
            .border(1.dp, colors.borderSubtle, emptyShape)
            .padding(OasisSpacing.sm)
            .testTag("workspace_no_conversation_selected"),
      ) {
        Text(
          text = "No conversation selected",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text =
            if (conversations.isEmpty()) {
              "Start a new AI coding conversation inside \"$projectName\" to keep separate threads with persisted file context."
            } else {
              "Choose an existing conversation above or start a new one for \"$projectName\"."
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }
  }

  if (showCreateDialog) {
    ConversationTitleDialog(
      title = "New Conversation",
      initialValue = "",
      placeholder = "e.g., Refactor UI, Add Auth…",
      confirmLabel = "Create",
      confirmTestTag = "confirm_create_conversation_button",
      inputTestTag = "create_conversation_title_input",
      allowEmptyFallback = true,
      onDismiss = { showCreateDialog = false },
      onConfirm = { inputTitle ->
        showCreateDialog = false
        onCreateConversation(inputTitle.trim().ifEmpty { null })
      },
    )
  }

  val pendingRename = renameTarget
  if (pendingRename != null) {
    ConversationTitleDialog(
      title = "Rename Conversation",
      initialValue = pendingRename.title,
      placeholder = "Conversation title",
      confirmLabel = "Save",
      confirmTestTag = "confirm_rename_conversation_button",
      inputTestTag = "rename_conversation_title_input",
      allowEmptyFallback = false,
      onDismiss = { renameTarget = null },
      onConfirm = { updatedTitle ->
        val id = pendingRename.id
        renameTarget = null
        onRenameConversation(id, updatedTitle.trim())
      },
    )
  }

  val pendingDelete = deleteTarget
  if (pendingDelete != null) {
    OasisConfirmationDialog(
      title = "Delete conversation?",
      message =
        "Deletes \"${pendingDelete.title}\" and its saved messages. Project files and workspace change sets stay intact.",
      confirmLabel = "Delete",
      destructive = true,
      onDismiss = { deleteTarget = null },
      onConfirm = {
        val id = pendingDelete.id
        deleteTarget = null
        onDeleteConversation(id)
      },
    )
  }
}

@Composable
private fun ConversationTitleDialog(
  title: String,
  initialValue: String,
  placeholder: String,
  confirmLabel: String,
  confirmTestTag: String,
  inputTestTag: String,
  allowEmptyFallback: Boolean,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var text by remember(initialValue) { mutableStateOf(initialValue) }
  val canSubmit = allowEmptyFallback || text.trim().isNotEmpty()

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = title,
    modifier = Modifier.testTag("conversation_title_dialog"),
  ) {
    OasisTextField(
      value = text,
      onValueChange = { text = it },
      label = "Title",
      placeholder = placeholder,
      inputTestTag = inputTestTag,
      supportingText =
        if (allowEmptyFallback) "Leave blank for an automatic session title." else null,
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
        onClick = { onConfirm(text) },
        enabled = canSubmit,
        style = OasisButtonStyle.Primary,
        modifier = Modifier.testTag(confirmTestTag),
      ) {
        Text(confirmLabel, fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
