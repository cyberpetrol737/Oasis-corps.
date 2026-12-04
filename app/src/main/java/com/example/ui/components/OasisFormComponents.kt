package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OasisTextField(
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  modifier: Modifier = Modifier,
  inputTestTag: String? = null,
  label: String? = null,
  supportingText: String? = null,
  isError: Boolean = false,
  enabled: Boolean = true,
  singleLine: Boolean = true,
  minLines: Int = 1,
  maxLines: Int = if (singleLine) 1 else 6,
  leadingIcon: ImageVector? = null,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  keyboardActions: KeyboardActions = KeyboardActions.Default,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  trailingContent: (@Composable () -> Unit)? = null,
) {
  val colors = OasisTheme.colors
  var isFocused by remember { mutableStateOf(false) }
  val focusRequester = remember { FocusRequester() }
  val bringIntoViewRequester = remember { BringIntoViewRequester() }
  val coroutineScope = rememberCoroutineScope()
  val density = LocalDensity.current
  val imeBottom = WindowInsets.ime.getBottom(density)
  LaunchedEffect(isFocused, imeBottom) {
    if (isFocused && imeBottom > 0) {
      bringIntoViewRequester.bringIntoView()
    }
  }
  val containerInteraction = remember { MutableInteractionSource() }
  val shape = RoundedCornerShape(OasisRadii.md)
  val borderColor =
    when {
      isError -> colors.statusError
      isFocused -> colors.inputFocusedBorder
      else -> colors.inputBorder
    }

  Column(
    modifier = modifier.fillMaxWidth().bringIntoViewRequester(bringIntoViewRequester),
  ) {
    if (!label.isNullOrBlank()) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = colors.textSecondary,
        modifier = Modifier.padding(bottom = 6.dp),
      )
    }

    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .clip(shape)
          .background(colors.inputBackground, shape)
          .border(1.dp, borderColor, shape)
          .clickable(
            interactionSource = containerInteraction,
            indication = null,
            enabled = enabled,
            onClick = { focusRequester.requestFocus() },
          )
          .padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = if (enabled) colors.textSecondary else colors.textMuted,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
      }

      Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) {
          Text(
            text = placeholder,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted,
            maxLines = if (singleLine) 1 else 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        BasicTextField(
          value = value,
          onValueChange = onValueChange,
          enabled = enabled,
          singleLine = singleLine,
          minLines = if (singleLine) 1 else minLines,
          maxLines = if (singleLine) 1 else maxLines,
          textStyle =
            MaterialTheme.typography.bodyMedium.copy(
              color = if (enabled) colors.textPrimary else colors.textMuted,
            ),
          cursorBrush = SolidColor(colors.textPrimary),
          keyboardOptions = keyboardOptions,
          keyboardActions = keyboardActions,
          visualTransformation = visualTransformation,
          modifier =
            Modifier
              .fillMaxWidth()
              .focusRequester(focusRequester)
              .then(if (inputTestTag != null) Modifier.testTag(inputTestTag) else Modifier)
              .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) {
                  coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
                }
              },
        )
      }

      if (trailingContent != null) {
        Spacer(Modifier.width(8.dp))
        trailingContent()
      }
    }

    if (!supportingText.isNullOrBlank()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = supportingText,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) colors.statusError else colors.textMuted,
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OasisSearchField(
  query: String,
  onQueryChange: (String) -> Unit,
  placeholder: String,
  modifier: Modifier = Modifier,
  inputTestTag: String? = null,
  enabled: Boolean = true,
) {
  val colors = OasisTheme.colors
  var isFocused by remember { mutableStateOf(false) }
  val focusRequester = remember { FocusRequester() }
  val bringIntoViewRequester = remember { BringIntoViewRequester() }
  val coroutineScope = rememberCoroutineScope()
  val density = LocalDensity.current
  val imeBottom = WindowInsets.ime.getBottom(density)
  LaunchedEffect(isFocused, imeBottom) {
    if (isFocused && imeBottom > 0) {
      bringIntoViewRequester.bringIntoView()
    }
  }
  val containerInteraction = remember { MutableInteractionSource() }
  val shape = RoundedCornerShape(OasisRadii.pill)

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .bringIntoViewRequester(bringIntoViewRequester)
        .clip(shape)
        .background(colors.inputBackground, shape)
        .border(
          width = 1.dp,
          color = if (isFocused) colors.inputFocusedBorder else colors.inputBorder,
          shape = shape,
        )
        .clickable(
          interactionSource = containerInteraction,
          indication = null,
          enabled = enabled,
          onClick = { focusRequester.requestFocus() },
        )
        .padding(start = 16.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Outlined.Search,
      contentDescription = null,
      tint = colors.textSecondary,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(10.dp))

    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
      if (query.isEmpty()) {
        Text(
          text = placeholder,
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
        cursorBrush = SolidColor(colors.textPrimary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier =
          Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .then(if (inputTestTag != null) Modifier.testTag(inputTestTag) else Modifier)
            .onFocusChanged { state ->
              isFocused = state.isFocused
              if (state.isFocused) {
                coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
              }
            },
      )
    }

    if (query.isNotEmpty()) {
      IconButton(
        onClick = { onQueryChange("") },
        modifier = Modifier.size(40.dp).testTag("search_clear_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Close,
          contentDescription = stringResource(R.string.action_clear),
          tint = colors.textSecondary,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
fun <T> OasisDropdownSelector(
  label: String,
  selectedOption: T,
  options: List<T>,
  optionLabel: (T) -> String,
  onSelectOption: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = OasisTheme.colors
  var expanded by remember { mutableStateOf(false) }
  val shape = RoundedCornerShape(OasisRadii.md)

  Box(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 52.dp)
          .clip(shape)
          .background(colors.inputBackground, shape)
          .border(1.dp, colors.inputBorder, shape)
          .clickable(role = Role.DropdownList, onClick = { expanded = true })
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = label,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
        Text(
          text = optionLabel(selectedOption),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
        )
      }
      Icon(
        imageVector = Icons.Outlined.ExpandMore,
        contentDescription = label,
        tint = colors.textSecondary,
      )
    }

    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { expanded = false },
      modifier = Modifier.background(colors.surfaceElevated),
    ) {
      options.forEach { option ->
        DropdownMenuItem(
          text = {
            Text(
              text = optionLabel(option),
              color = colors.textPrimary,
              style = MaterialTheme.typography.bodyMedium,
            )
          },
          onClick = {
            expanded = false
            onSelectOption(option)
          },
        )
      }
    }
  }
}

@Composable
fun OasisSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  description: String? = null,
) {
  val colors = OasisTheme.colors
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 52.dp)
        .clip(RoundedCornerShape(OasisRadii.md))
        .toggleable(
          value = checked,
          role = Role.Switch,
          onValueChange = onCheckedChange,
        )
        .padding(vertical = OasisSpacing.xs),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = OasisSpacing.md)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
      )
      if (!description.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = description,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }

    Switch(
      checked = checked,
      onCheckedChange = null,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = colors.buttonPrimaryText,
          checkedTrackColor = colors.buttonPrimaryBg,
          uncheckedThumbColor = colors.textSecondary,
          uncheckedTrackColor = colors.surfaceInteractive,
          uncheckedBorderColor = colors.borderStrong,
        ),
    )
  }
}
