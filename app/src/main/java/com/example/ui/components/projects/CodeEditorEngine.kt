package com.example.ui.components.projects

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin code editor engine:
 * - Smart Enter auto-indent & brace block splitting
 * - Auto-closing brackets/quotes, closer skip-over, and symmetric pair backspace
 * - Tab indent & Shift+Tab outdent across cursors and multi-line selections
 * - Bounded Undo/Redo history preserving cursor & selection ranges
 * - Find & Find-and-Replace with case sensitivity
 * - Practical multi-language code folding that preserves hidden source lines safely
 */
object CodeEditorTransform {

  private val openingPairs =
    mapOf(
      '(' to ')',
      '[' to ']',
      '{' to '}',
      '"' to '"',
      '\'' to '\'',
    )

  private val closingChars = setOf(')', ']', '}', '"', '\'')

  fun applySmartEdit(
    previous: TextFieldValue,
    rawNext: TextFieldValue,
    autoPairEnabled: Boolean = true,
  ): TextFieldValue {
    val prevText = previous.text
    val nextText = rawNext.text

    // Undo/redo or programmatic replacement
    if (prevText == nextText) return rawNext

    // Check if single-character insertion at collapsed selection
    val delta = nextText.length - prevText.length
    if (delta == 1 && previous.selection.collapsed && rawNext.selection.collapsed) {
      val insertPos = previous.selection.start.coerceIn(0, prevText.length)
      val cursorAfter = rawNext.selection.start
      if (cursorAfter == insertPos + 1 && insertPos < nextText.length) {
        val insertedChar = nextText[insertPos]
        if (insertedChar == '\n') {
          return applySmartNewline(prevText, insertPos)
        }
        if (autoPairEnabled) {
          val charAfterInPrev = prevText.getOrNull(insertPos)
          // Skip-over existing closing bracket or quote
          if (insertedChar in closingChars && charAfterInPrev == insertedChar) {
            return TextFieldValue(
              text = prevText,
              selection = TextRange(insertPos + 1),
            )
          }
          // Auto-pair opening delimiter
          val closer = openingPairs[insertedChar]
          if (closer != null) {
            val prevBefore = prevText.getOrNull(insertPos - 1)
            val isWordAdjacentQuote =
              (insertedChar == '"' || insertedChar == '\'') &&
                (prevBefore?.isLetterOrDigit() == true || charAfterInPrev?.isLetterOrDigit() == true)
            val nextIsAlphaNum = charAfterInPrev?.isLetterOrDigit() == true
            if (!isWordAdjacentQuote && !nextIsAlphaNum) {
              val paired =
                buildString(nextText.length + 1) {
                  append(prevText, 0, insertPos)
                  append(insertedChar)
                  append(closer)
                  append(prevText, insertPos, prevText.length)
                }
              return TextFieldValue(
                text = paired,
                selection = TextRange(insertPos + 1),
              )
            }
          }
        }
      }
    }

    // Check symmetric pair backspace: deleting opening delimiter of an empty pair () / {} / [] / "" / ''
    if (autoPairEnabled && delta == -1 && previous.selection.collapsed && rawNext.selection.collapsed) {
      val deletePos = rawNext.selection.start.coerceIn(0, prevText.length)
      if (deletePos < prevText.length - 1 && previous.selection.start == deletePos + 1) {
        val removed = prevText[deletePos]
        val expectedCloser = openingPairs[removed]
        val remainingNext = prevText[deletePos + 1]
        if (expectedCloser != null && remainingNext == expectedCloser) {
          val cleaned =
            buildString(prevText.length - 2) {
              append(prevText, 0, deletePos)
              append(prevText, deletePos + 2, prevText.length)
            }
          return TextFieldValue(
            text = cleaned,
            selection = TextRange(deletePos),
          )
        }
      }
    }

    return rawNext
  }

  private fun applySmartNewline(prevText: String, insertPos: Int): TextFieldValue {
    val lineStart = prevText.lastIndexOf('\n', startIndex = (insertPos - 1).coerceAtLeast(0)) + 1
    val actualLineStart = if (insertPos == 0) 0 else lineStart
    val linePrefix = prevText.substring(actualLineStart, insertPos)
    val baseIndent = linePrefix.takeWhile { it == ' ' || it == '\t' }
    val trimmedBefore = linePrefix.trimEnd()
    val lastNonWs = trimmedBefore.lastOrNull()
    val nextChar = prevText.getOrNull(insertPos)

    val shouldIncreaseIndent =
      lastNonWs == '{' ||
        lastNonWs == '[' ||
        lastNonWs == '(' ||
        (lastNonWs == ':' && !trimmedBefore.endsWith("://"))

    val newIndent = if (shouldIncreaseIndent) "$baseIndent  " else baseIndent

    val isSplittingEmptyBlock =
      (lastNonWs == '{' && nextChar == '}') ||
        (lastNonWs == '[' && nextChar == ']') ||
        (lastNonWs == '(' && nextChar == ')')

    val updatedText =
      if (isSplittingEmptyBlock) {
        buildString {
          append(prevText, 0, insertPos)
          append('\n')
          append(newIndent)
          append('\n')
          append(baseIndent)
          append(prevText, insertPos, prevText.length)
        }
      } else {
        buildString {
          append(prevText, 0, insertPos)
          append('\n')
          append(newIndent)
          append(prevText, insertPos, prevText.length)
        }
      }

    val newCursor = insertPos + 1 + newIndent.length
    return TextFieldValue(text = updatedText, selection = TextRange(newCursor))
  }

  fun indentSelection(
    value: TextFieldValue,
    indentUnit: String = "  ",
  ): TextFieldValue {
    val text = value.text
    val start = min(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val end = max(value.selection.start, value.selection.end).coerceIn(0, text.length)

    if (start == end) {
      val updated = text.substring(0, start) + indentUnit + text.substring(end)
      return TextFieldValue(
        text = updated,
        selection = TextRange(start + indentUnit.length),
      )
    }

    val firstLineStart =
      if (start == 0) 0
      else (text.lastIndexOf('\n', startIndex = start - 1) + 1).coerceAtLeast(0)
    val effectiveEnd = if (end > start && text.getOrNull(end - 1) == '\n') end - 1 else end
    val selectedBlock = text.substring(firstLineStart, effectiveEnd)
    val lines = selectedBlock.split('\n')
    val indentedBlock = lines.joinToString("\n") { "$indentUnit$it" }
    val updated = text.substring(0, firstLineStart) + indentedBlock + text.substring(effectiveEnd)

    val addedTotal = lines.size * indentUnit.length
    return TextFieldValue(
      text = updated,
      selection =
        TextRange(
          start = start + indentUnit.length,
          end = (end + addedTotal).coerceAtMost(updated.length),
        ),
    )
  }

  fun outdentSelection(
    value: TextFieldValue,
    indentUnit: String = "  ",
  ): TextFieldValue {
    val text = value.text
    if (text.isEmpty()) return value
    val start = min(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val end = max(value.selection.start, value.selection.end).coerceIn(0, text.length)

    val firstLineStart =
      if (start == 0) 0
      else (text.lastIndexOf('\n', startIndex = start - 1) + 1).coerceAtLeast(0)
    val effectiveEnd = if (end > start && text.getOrNull(end - 1) == '\n') end - 1 else end
    val lineEnd =
      text.indexOf('\n', startIndex = effectiveEnd).let { if (it < 0) text.length else it }

    val block = text.substring(firstLineStart, lineEnd)
    val lines = block.split('\n')
    var removedFirstLine = 0
    var removedTotal = 0
    val outdented =
      lines.mapIndexed { idx, line ->
        val removeCount =
          when {
            line.startsWith(indentUnit) -> indentUnit.length
            line.startsWith("\t") -> 1
            line.startsWith(" ") -> 1
            else -> 0
          }
        if (idx == 0) removedFirstLine = removeCount
        removedTotal += removeCount
        line.drop(removeCount)
      }.joinToString("\n")

    if (removedTotal == 0) return value
    val updated = text.substring(0, firstLineStart) + outdented + text.substring(lineEnd)
    val newStart = (start - removedFirstLine).coerceAtLeast(firstLineStart)
    val newEnd = (end - removedTotal).coerceAtLeast(newStart).coerceAtMost(updated.length)
    return TextFieldValue(text = updated, selection = TextRange(newStart, newEnd))
  }

  fun insertSnippet(
    value: TextFieldValue,
    snippet: String,
    cursorOffsetWithinSnippet: Int = snippet.length,
  ): TextFieldValue {
    val text = value.text
    val start = min(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val end = max(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val updated = text.substring(0, start) + snippet + text.substring(end)
    val cursor = (start + cursorOffsetWithinSnippet.coerceIn(0, snippet.length)).coerceAtMost(updated.length)
    return TextFieldValue(text = updated, selection = TextRange(cursor))
  }

  fun selectAll(value: TextFieldValue): TextFieldValue =
    value.copy(selection = TextRange(0, value.text.length))

  fun cursorLineAndColumn(text: String, cursorOffset: Int): Pair<Int, Int> {
    val clamped = cursorOffset.coerceIn(0, text.length)
    var line = 1
    var col = 1
    for (i in 0 until clamped) {
      if (text[i] == '\n') {
        line++
        col = 1
      } else {
        col++
      }
    }
    return line to col
  }

  fun lineStartOffsets(text: String): List<Int> {
    val starts = ArrayList<Int>(max(16, text.length / 28))
    starts.add(0)
    for (i in text.indices) {
      if (text[i] == '\n') {
        starts.add(i + 1)
      }
    }
    return starts
  }
}

data class EditorUndoHistory(
  val undoStack: List<TextFieldValue> = emptyList(),
  val redoStack: List<TextFieldValue> = emptyList(),
  val lastEditTimestampMs: Long = 0L,
) {
  val canUndo: Boolean get() = undoStack.isNotEmpty()
  val canRedo: Boolean get() = redoStack.isNotEmpty()

  fun recordEdit(
    previous: TextFieldValue,
    next: TextFieldValue,
    nowMs: Long,
    forceBoundary: Boolean = false,
  ): EditorUndoHistory {
    if (previous.text == next.text) return this
    val delta = next.text.length - previous.text.length
    val isSingleNonBoundaryChar =
      !forceBoundary &&
        delta == 1 &&
        (nowMs - lastEditTimestampMs) < COALESCE_WINDOW_MS &&
        undoStack.isNotEmpty() &&
        !isBoundaryInsertion(previous, next)

    val nextUndo =
      if (isSingleNonBoundaryChar) {
        undoStack
      } else {
        (undoStack + previous).takeLast(MAX_HISTORY_STEPS)
      }

    return EditorUndoHistory(
      undoStack = nextUndo,
      redoStack = emptyList(),
      lastEditTimestampMs = nowMs,
    )
  }

  fun undo(current: TextFieldValue): Pair<TextFieldValue, EditorUndoHistory>? {
    if (undoStack.isEmpty()) return null
    val restored = undoStack.last()
    return restored to
      EditorUndoHistory(
        undoStack = undoStack.dropLast(1),
        redoStack = (redoStack + current).takeLast(MAX_HISTORY_STEPS),
        lastEditTimestampMs = 0L,
      )
  }

  fun redo(current: TextFieldValue): Pair<TextFieldValue, EditorUndoHistory>? {
    if (redoStack.isEmpty()) return null
    val restored = redoStack.last()
    return restored to
      EditorUndoHistory(
        undoStack = (undoStack + current).takeLast(MAX_HISTORY_STEPS),
        redoStack = redoStack.dropLast(1),
        lastEditTimestampMs = 0L,
      )
  }

  private fun isBoundaryInsertion(prev: TextFieldValue, next: TextFieldValue): Boolean {
    val pos = prev.selection.start.coerceIn(0, prev.text.length)
    val ch = next.text.getOrNull(pos) ?: return true
    return ch == '\n' || ch == ' ' || ch == '\t' || ch in setOf('{', '}', '(', ')', '[', ']')
  }

  companion object {
    const val MAX_HISTORY_STEPS = 120
    const val COALESCE_WINDOW_MS = 650L
  }
}

object CodeSearchEngine {
  fun findMatches(
    text: String,
    query: String,
    matchCase: Boolean = false,
  ): List<IntRange> {
    if (query.isEmpty() || text.isEmpty()) return emptyList()
    val result = mutableListOf<IntRange>()
    var index = text.indexOf(query, startIndex = 0, ignoreCase = !matchCase)
    while (index >= 0) {
      result += index until (index + query.length)
      index = text.indexOf(query, startIndex = index + query.length.coerceAtLeast(1), ignoreCase = !matchCase)
      if (result.size >= 2_000) break
    }
    return result
  }

  fun nextMatchIndex(matches: List<IntRange>, cursorOffset: Int): Int {
    if (matches.isEmpty()) return -1
    val idx = matches.indexOfFirst { it.first >= cursorOffset }
    return if (idx >= 0) idx else 0
  }

  fun previousMatchIndex(matches: List<IntRange>, cursorOffset: Int): Int {
    if (matches.isEmpty()) return -1
    val idx = matches.indexOfLast { it.first < cursorOffset }
    return if (idx >= 0) idx else matches.lastIndex
  }

  fun replaceMatch(
    text: String,
    range: IntRange,
    replacement: String,
  ): Pair<String, TextRange> {
    val start = range.first.coerceIn(0, text.length)
    val endExclusive = (range.last + 1).coerceIn(start, text.length)
    val updated = text.substring(0, start) + replacement + text.substring(endExclusive)
    val sel = TextRange(start, start + replacement.length)
    return updated to sel
  }

  fun replaceAll(
    text: String,
    query: String,
    replacement: String,
    matchCase: Boolean = false,
  ): Pair<String, Int> {
    val matches = findMatches(text, query, matchCase)
    if (matches.isEmpty()) return text to 0
    val sb = StringBuilder(text.length)
    var cursor = 0
    for (m in matches) {
      sb.append(text, cursor, m.first)
      sb.append(replacement)
      cursor = m.last + 1
    }
    sb.append(text, cursor, text.length)
    return sb.toString() to matches.size
  }
}

data class CodeFoldBlock(
  val startLine: Int, // 1-based inclusive header line
  val endLine: Int,   // 1-based inclusive closing line
  val label: String,
) {
  val hiddenLineCount: Int get() = (endLine - startLine).coerceAtLeast(0)
}

data class FoldedDocumentProjection(
  val displayText: String,
  val displayLineToSourceLine: List<Int>,
  val foldedRangeByMarkerLine: Map<Int, IntRange>,
  val activeBlocks: List<CodeFoldBlock>,
) {
  val isFolded: Boolean get() = foldedRangeByMarkerLine.isNotEmpty()
}

object CodeFoldingEngine {

  private const val FOLD_MARKER_PREFIX = "/* ⋯ "
  private const val FOLD_MARKER_TAG = "folded:"

  fun detectFoldableBlocks(
    text: String,
    extension: String,
  ): List<CodeFoldBlock> {
    if (text.isBlank()) return emptyList()
    val lines = text.split('\n')
    if (lines.size < 3) return emptyList()

    val ext = extension.lowercase()
    return when {
      ext in setOf("py", "yml", "yaml") -> detectIndentBlocks(lines)
      ext in setOf("html", "htm", "xml") -> {
        val braceBlocks = detectBraceBlocks(lines)
        if (braceBlocks.isNotEmpty()) braceBlocks else detectTagOrIndentBlocks(lines)
      }
      else -> detectBraceBlocks(lines)
    }
  }

  private fun detectBraceBlocks(lines: List<String>): List<CodeFoldBlock> {
    val stack = ArrayDeque<Pair<Int, String>>()
    val blocks = mutableListOf<CodeFoldBlock>()
    var inBlockComment = false

    lines.forEachIndexed { idx, line ->
      val lineNumber = idx + 1
      var i = 0
      var inSingle = false
      var inDouble = false
      while (i < line.length) {
        val ch = line[i]
        val next = line.getOrNull(i + 1)
        if (inBlockComment) {
          if (ch == '*' && next == '/') {
            inBlockComment = false
            i += 2
            continue
          }
          i++
          continue
        }
        if (!inSingle && !inDouble && ch == '/' && next == '*') {
          inBlockComment = true
          i += 2
          continue
        }
        if (!inSingle && !inDouble && ch == '/' && next == '/') {
          break
        }
        if (ch == '\\' && (inSingle || inDouble)) {
          i += 2
          continue
        }
        if (!inDouble && ch == '\'') {
          inSingle = !inSingle
        } else if (!inSingle && ch == '"') {
          inDouble = !inDouble
        } else if (!inSingle && !inDouble) {
          if (ch == '{') {
            val preview = line.trim().take(42).ifEmpty { "{ … }" }
            stack.addLast(lineNumber to preview)
          } else if (ch == '}' && stack.isNotEmpty()) {
            val (startLine, header) = stack.removeLast()
            if (lineNumber - startLine >= 2) {
              blocks += CodeFoldBlock(startLine = startLine, endLine = lineNumber, label = header)
            }
          }
        }
        i++
      }
    }
    return blocks.sortedBy { it.startLine }.take(64)
  }

  private fun detectIndentBlocks(lines: List<String>): List<CodeFoldBlock> {
    val blocks = mutableListOf<CodeFoldBlock>()
    for (i in lines.indices) {
      val trimmed = lines[i].trimEnd()
      if (trimmed.isEmpty() || trimmed.trimStart().startsWith("#")) continue
      if (!trimmed.endsWith(":")) continue
      val baseIndent = lines[i].takeWhile { it == ' ' || it == '\t' }.length
      var endIdx = i
      for (j in (i + 1) until lines.size) {
        val candidate = lines[j]
        if (candidate.isBlank()) continue
        val indent = candidate.takeWhile { it == ' ' || it == '\t' }.length
        if (indent > baseIndent) {
          endIdx = j
        } else {
          break
        }
      }
      if (endIdx - i >= 2) {
        blocks +=
          CodeFoldBlock(
            startLine = i + 1,
            endLine = endIdx + 1,
            label = trimmed.trim().take(42),
          )
      }
    }
    return blocks.take(64)
  }

  private fun detectTagOrIndentBlocks(lines: List<String>): List<CodeFoldBlock> {
    val blocks = mutableListOf<CodeFoldBlock>()
    val stack = ArrayDeque<Triple<String, Int, String>>()
    val openRegex = Regex("^\\s*<([A-Za-z][A-Za-z0-9:-]*)(?:\\s[^>]*)?>\\s*$")
    val closeRegex = Regex("^\\s*</([A-Za-z][A-Za-z0-9:-]*)>\\s*$")

    lines.forEachIndexed { idx, line ->
      val lineNumber = idx + 1
      val trimmed = line.trim()
      if (trimmed.endsWith("/>")) return@forEachIndexed
      val closeMatch = closeRegex.matchEntire(trimmed)
      if (closeMatch != null) {
        val tagName = closeMatch.groupValues[1]
        val matchingIdx = stack.indexOfLast { it.first.equals(tagName, ignoreCase = true) }
        if (matchingIdx >= 0) {
          while (stack.size > matchingIdx + 1) stack.removeLast()
          val (_, startLine, label) = stack.removeLast()
          if (lineNumber - startLine >= 2) {
            blocks += CodeFoldBlock(startLine = startLine, endLine = lineNumber, label = label)
          }
        }
      } else {
        val openMatch = openRegex.matchEntire(trimmed)
        if (openMatch != null) {
          val tagName = openMatch.groupValues[1]
          stack.addLast(Triple(tagName, lineNumber, trimmed.take(42)))
        }
      }
    }
    return blocks.sortedBy { it.startLine }.take(64)
  }

  fun projectDocument(
    fullText: String,
    blocks: List<CodeFoldBlock>,
    collapsedStartLines: Set<Int>,
  ): FoldedDocumentProjection {
    val sourceLines = fullText.split('\n')
    if (collapsedStartLines.isEmpty() || blocks.isEmpty()) {
      return FoldedDocumentProjection(
        displayText = fullText,
        displayLineToSourceLine = (1..sourceLines.size).toList(),
        foldedRangeByMarkerLine = emptyMap(),
        activeBlocks = emptyList(),
      )
    }

    val chosenBlocks =
      blocks
        .filter { it.startLine in collapsedStartLines && it.endLine <= sourceLines.size }
        .sortedBy { it.startLine }

    // Filter out nested blocks enclosed by an already-collapsed outer block
    val topCollapsed = mutableListOf<CodeFoldBlock>()
    for (block in chosenBlocks) {
      val coveredByPrevious =
        topCollapsed.lastOrNull()?.let { prev -> block.startLine > prev.startLine && block.endLine <= prev.endLine }
          ?: false
      if (!coveredByPrevious) {
        topCollapsed += block
      }
    }

    if (topCollapsed.isEmpty()) {
      return FoldedDocumentProjection(
        displayText = fullText,
        displayLineToSourceLine = (1..sourceLines.size).toList(),
        foldedRangeByMarkerLine = emptyMap(),
        activeBlocks = emptyList(),
      )
    }

    val displayLines = mutableListOf<String>()
    val lineNumbers = mutableListOf<Int>()
    val markers = mutableMapOf<Int, IntRange>()
    val blockByStart = topCollapsed.associateBy { it.startLine }

    var lineNum = 1
    while (lineNum <= sourceLines.size) {
      displayLines += sourceLines[lineNum - 1]
      lineNumbers += lineNum
      val block = blockByStart[lineNum]
      if (block != null && block.endLine > block.startLine) {
        val startHidden = block.startLine + 1
        val endHidden = block.endLine
        val hiddenCount = endHidden - startHidden + 1
        val indent = sourceLines[lineNum - 1].takeWhile { it == ' ' || it == '\t' }
        val markerText = "$indent$FOLD_MARKER_PREFIX$FOLD_MARKER_TAG$startHidden-$endHidden ($hiddenCount lines) ⋯ */"
        val markerDisplayIdx = displayLines.size
        displayLines += markerText
        lineNumbers += startHidden
        markers[markerDisplayIdx] = startHidden..endHidden
        lineNum = endHidden + 1
      } else {
        lineNum++
      }
    }

    return FoldedDocumentProjection(
      displayText = displayLines.joinToString("\n"),
      displayLineToSourceLine = lineNumbers,
      foldedRangeByMarkerLine = markers,
      activeBlocks = topCollapsed,
    )
  }

  /**
   * Maps an edit made in the projected (partially folded) display buffer back into the real
   * underlying document without ever discarding folded lines.
   */
  fun mergeDisplayEditIntoFullBuffer(
    originalFullText: String,
    previousProjection: FoldedDocumentProjection,
    editedDisplayText: String,
  ): String {
    if (!previousProjection.isFolded) return editedDisplayText

    val originalLines = originalFullText.split('\n')
    val prevDisplayLines = previousProjection.displayText.split('\n')
    val nextDisplayLines = editedDisplayText.split('\n')
    val markerTokenRegex = Regex("""$FOLD_MARKER_TAG(\d+)-(\d+)""")

    // Build expected markers map
    val markerByToken =
      prevDisplayLines.mapIndexedNotNull { idx, line ->
        val range = previousProjection.foldedRangeByMarkerLine[idx] ?: return@mapIndexedNotNull null
        val match = markerTokenRegex.find(line) ?: return@mapIndexedNotNull null
        match.value to range
      }.toMap()

    // Ensure every folded region is preserved cleanly even if user didn't modify markers
    val rebuilt = mutableListOf<String>()
    val restoredRanges = mutableSetOf<IntRange>()
    for (line in nextDisplayLines) {
      val match = markerTokenRegex.find(line)
      val matchedRange = match?.let { markerByToken[it.value] }
      if (matchedRange != null) {
        restoredRanges += matchedRange
        for (srcLine in matchedRange.first..matchedRange.last) {
          if (srcLine in 1..originalLines.size) {
            rebuilt += originalLines[srcLine - 1]
          }
        }
      } else {
        rebuilt += line
      }
    }

    // Safety fallback: if a marker line itself was deleted/edited, preserve hidden source lines rather than losing code
    if (restoredRanges.size < previousProjection.foldedRangeByMarkerLine.size) {
      return originalFullText
    }
    return rebuilt.joinToString("\n")
  }
}
