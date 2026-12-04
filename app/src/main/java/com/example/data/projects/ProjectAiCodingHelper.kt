package com.example.data.projects

import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProposedFileChange

data class ParsedAiAssistantResponse(
  val cleanMessage: String,
  val proposedChanges: List<ProposedFileChange>,
)

object ProjectAiCodingHelper {

  private const val MAX_CONTEXT_FILE_CHARS = 12_000
  private const val MAX_TOTAL_CONTEXT_CHARS = 36_000

  fun buildSystemPrompt(
    project: Project,
    allFiles: List<ProjectFile>,
    contextFiles: List<ProjectFile>,
  ): String = buildString {
    appendLine("You are an AI coding assistant embedded inside the Oasis Corp project workspace.")
    appendLine("You are working on this single project:")
    appendLine("- Name: ${project.name}")
    appendLine("- Type: ${project.type.displayName}")
    appendLine("- Framework: ${project.framework.displayName}")
    appendLine("- Runtime: ${project.runtime}")
    if (project.description.isNotBlank()) {
      appendLine("- Description: ${project.description}")
    }
    appendLine()
    appendLine("Current project file tree:")
    val sortedEntries = allFiles.sortedBy { it.path.lowercase() }
    if (sortedEntries.isEmpty()) {
      appendLine("(empty project)")
    } else {
      sortedEntries.forEach { entry ->
        val suffix = if (entry.isDirectory) "/" else " (${entry.sizeBytes} bytes)"
        appendLine("  - ${entry.path}$suffix")
      }
    }

    if (contextFiles.isNotEmpty()) {
      appendLine()
      appendLine("Included project file contents:")
      var remainingChars = MAX_TOTAL_CONTEXT_CHARS
      for (file in contextFiles) {
        if (file.isDirectory || remainingChars <= 0) continue
        val rawText = file.content.orEmpty()
        val clipped =
          if (rawText.length > MAX_CONTEXT_FILE_CHARS) {
            rawText.take(MAX_CONTEXT_FILE_CHARS) + "\n... [truncated]"
          } else {
            rawText
          }
        val slice = clipped.take(remainingChars)
        remainingChars -= slice.length
        appendLine()
        appendLine("=== FILE: ${file.path} ===")
        appendLine(slice)
      }
    }

    appendLine()
    appendLine("INSTRUCTIONS FOR PROPOSING FILE EDITS:")
    appendLine("1. Explain concisely what you are changing and why.")
    appendLine("2. Whenever creating or updating a file in this project, emit the FULL updated file inside a fenced block formatted EXACTLY like:")
    appendLine("```oasis-file:relative/path/to/file.ext")
    appendLine("<full file contents>")
    appendLine("```")
    appendLine("3. Never invent paths outside the project root and never omit unchanged lines inside an oasis-file block.")
  }

  private val oasisFenceRegex =
    Regex("```oasis-file:([^\\r\\n`]+)\\r?\\n([\\s\\S]*?)```")

  private val pathHeaderFenceRegex =
    Regex("```([a-zA-Z0-9_+.-]*)\\s+(?:path=|filepath=|file:)([^\\r\\n`]+)\\r?\\n([\\s\\S]*?)```")

  private val firstLineCommentFenceRegex =
    Regex("```([a-zA-Z0-9_+.-]*)\\r?\\n(?:(?://|#|<!--)\\s*(?:file|path|filepath):\\s*([^\\r\\n>]+?)(?:\\s*-->)?\\r?\\n)([\\s\\S]*?)```")

  fun parseResponse(rawReply: String): ParsedAiAssistantResponse {
    val ordered = linkedMapOf<String, String>()
    var cleaned = rawReply

    fun recordCandidate(rawPath: String, content: String) {
      val normalized =
        rawPath.trim().trim('`', '"', '\'').removePrefix("./")
      val validPath = ProjectValidation.validateRelativePath(normalized).getOrNull() ?: return
      ordered[validPath] = content.trimEnd('\r', '\n')
    }

    oasisFenceRegex.findAll(rawReply).forEach { match ->
      recordCandidate(match.groupValues[1], match.groupValues[2])
    }
    cleaned = cleaned.replace(oasisFenceRegex) { match ->
      val path = match.groupValues[1].trim()
      "[Proposed update: $path]"
    }

    if (ordered.isEmpty()) {
      pathHeaderFenceRegex.findAll(rawReply).forEach { match ->
        recordCandidate(match.groupValues[2], match.groupValues[3])
      }
      if (ordered.isNotEmpty()) {
        cleaned = cleaned.replace(pathHeaderFenceRegex) { match ->
          val path = match.groupValues[2].trim()
          "[Proposed update: $path]"
        }
      }
    }

    if (ordered.isEmpty()) {
      firstLineCommentFenceRegex.findAll(rawReply).forEach { match ->
        recordCandidate(match.groupValues[2], match.groupValues[3])
      }
      if (ordered.isNotEmpty()) {
        cleaned = cleaned.replace(firstLineCommentFenceRegex) { match ->
          val path = match.groupValues[2].trim()
          "[Proposed update: $path]"
        }
      }
    }

    val proposed =
      ordered.entries.map { (path, content) -> ProposedFileChange(path = path, content = content) }
    val finalText = cleaned.trim().ifEmpty {
      if (proposed.isNotEmpty()) "Prepared ${proposed.size} file change(s) for review." else rawReply.trim()
    }
    return ParsedAiAssistantResponse(cleanMessage = finalText, proposedChanges = proposed)
  }
}
