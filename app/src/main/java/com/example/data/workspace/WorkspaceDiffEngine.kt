package com.example.data.workspace

import com.example.domain.model.DiffLine
import com.example.domain.model.DiffLineType
import java.security.MessageDigest

/**
 * Deterministic SHA-256 content hashing and readable line-by-line diff engine
 * used for workspace change review and conflict detection.
 */
object WorkspaceDiffEngine {

  private const val MAX_LCS_MATRIX_CELLS = 160_000

  fun sha256(content: String?): String {
    val payload = if (content == null) "ABSENT" else "PRESENT:$content"
    val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
    return buildString(digest.size * 2) {
      for (byte in digest) {
        append(((byte.toInt() shr 4) and 0xF).toString(16))
        append((byte.toInt() and 0xF).toString(16))
      }
    }
  }

  fun splitLines(text: String?): List<String> {
    if (text == null) return emptyList()
    if (text.isEmpty()) return listOf("")
    return text.replace("\r\n", "\n").split('\n')
  }

  fun computeLineDiff(original: String?, proposed: String?): List<DiffLine> {
    if (original == null && proposed == null) return emptyList()
    if (original == null) {
      val lines = splitLines(proposed)
      return lines.mapIndexed { idx, line ->
        DiffLine(type = DiffLineType.ADDED, content = line, newLineNumber = idx + 1)
      }
    }
    if (proposed == null) {
      val lines = splitLines(original)
      return lines.mapIndexed { idx, line ->
        DiffLine(type = DiffLineType.REMOVED, content = line, oldLineNumber = idx + 1)
      }
    }

    val oldLines = splitLines(original)
    val newLines = splitLines(proposed)

    if (oldLines.size.toLong() * newLines.size.toLong() > MAX_LCS_MATRIX_CELLS) {
      return fallbackChunkDiff(oldLines, newLines)
    }

    val n = oldLines.size
    val m = newLines.size
    val lcs = Array(n + 1) { IntArray(m + 1) }

    for (i in n - 1 downTo 0) {
      for (j in m - 1 downTo 0) {
        lcs[i][j] =
          if (oldLines[i] == newLines[j]) {
            lcs[i + 1][j + 1] + 1
          } else {
            maxOf(lcs[i + 1][j], lcs[i][j + 1])
          }
      }
    }

    val result = mutableListOf<DiffLine>()
    var i = 0
    var j = 0
    while (i < n && j < m) {
      when {
        oldLines[i] == newLines[j] -> {
          result +=
            DiffLine(
              type = DiffLineType.CONTEXT,
              content = oldLines[i],
              oldLineNumber = i + 1,
              newLineNumber = j + 1,
            )
          i++
          j++
        }
        lcs[i + 1][j] >= lcs[i][j + 1] -> {
          result +=
            DiffLine(
              type = DiffLineType.REMOVED,
              content = oldLines[i],
              oldLineNumber = i + 1,
            )
          i++
        }
        else -> {
          result +=
            DiffLine(
              type = DiffLineType.ADDED,
              content = newLines[j],
              newLineNumber = j + 1,
            )
          j++
        }
      }
    }
    while (i < n) {
      result += DiffLine(type = DiffLineType.REMOVED, content = oldLines[i], oldLineNumber = i + 1)
      i++
    }
    while (j < m) {
      result += DiffLine(type = DiffLineType.ADDED, content = newLines[j], newLineNumber = j + 1)
      j++
    }
    return result
  }

  private fun fallbackChunkDiff(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
    var prefix = 0
    val minSize = minOf(oldLines.size, newLines.size)
    while (prefix < minSize && oldLines[prefix] == newLines[prefix]) {
      prefix++
    }

    var suffix = 0
    while (suffix < minSize - prefix &&
      oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
    ) {
      suffix++
    }

    val out = mutableListOf<DiffLine>()
    for (idx in 0 until prefix) {
      out +=
        DiffLine(
          type = DiffLineType.CONTEXT,
          content = oldLines[idx],
          oldLineNumber = idx + 1,
          newLineNumber = idx + 1,
        )
    }
    for (idx in prefix until oldLines.size - suffix) {
      out += DiffLine(type = DiffLineType.REMOVED, content = oldLines[idx], oldLineNumber = idx + 1)
    }
    for (idx in prefix until newLines.size - suffix) {
      out += DiffLine(type = DiffLineType.ADDED, content = newLines[idx], newLineNumber = idx + 1)
    }
    for (k in 0 until suffix) {
      val oldIdx = oldLines.size - suffix + k
      val newIdx = newLines.size - suffix + k
      out +=
        DiffLine(
          type = DiffLineType.CONTEXT,
          content = oldLines[oldIdx],
          oldLineNumber = oldIdx + 1,
          newLineNumber = newIdx + 1,
        )
    }
    return out
  }
}
