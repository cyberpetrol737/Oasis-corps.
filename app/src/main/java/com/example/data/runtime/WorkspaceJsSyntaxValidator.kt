package com.example.data.runtime

import com.example.domain.model.ProjectFile
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class WebPreflightReport(
  val hasFatalErrors: Boolean,
  val diagnostics: List<RuntimeDiagnostic>,
)

/**
 * Deterministic preflight validator for web project files (JS/MJS/JSON/HTML asset refs).
 * Catches real syntax and reference errors with exact file paths and 1-based line numbers
 * before/alongside WebView execution, without faking a separate runtime.
 */
object WorkspaceJsSyntaxValidator {

  fun validateWebWorkspace(
    projectRoot: File,
    entryPath: String,
    files: List<ProjectFile>,
  ): WebPreflightReport {
    val diagnostics = mutableListOf<RuntimeDiagnostic>()
    val filesByPath = files.filter { !it.isDirectory }.associateBy { it.path }

    // 1. Validate entry HTML & local script/stylesheet references
    val entryFile = filesByPath[entryPath]
    val entryContent = readLatestFileText(projectRoot, entryPath, entryFile?.content)
    if (entryContent == null) {
      diagnostics +=
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = RuntimeDiagnosticSeverity.ERROR,
          category = RuntimeDiagnosticCategory.MISSING_ENTRY_POINT,
          message = "Entry point \"$entryPath\" was not found in the saved workspace.",
          filePath = entryPath,
          lineNumber = 1,
        )
      return WebPreflightReport(hasFatalErrors = true, diagnostics = diagnostics)
    }

    val entryDir = entryPath.substringBeforeLast('/', missingDelimiterValue = "")
    inspectHtmlReferencesAndInlineScripts(
      entryPath = entryPath,
      entryDir = entryDir,
      html = entryContent,
      projectRoot = projectRoot,
      filesByPath = filesByPath,
      out = diagnostics,
    )

    // 2. Validate saved workspace JS / MJS files
    files
      .filter { !it.isDirectory && it.extension.lowercase() in setOf("js", "mjs") }
      .forEach { jsFile ->
        val source = readLatestFileText(projectRoot, jsFile.path, jsFile.content).orEmpty()
        validateJavaScriptSyntax(jsFile.path, source, diagnostics)
      }

    // 3. Validate JSON config / data files
    files
      .filter { !it.isDirectory && it.extension.lowercase() == "json" }
      .forEach { jsonFile ->
        val raw = readLatestFileText(projectRoot, jsonFile.path, jsonFile.content).orEmpty()
        if (raw.isNotBlank()) {
          validateJsonSyntax(jsonFile.path, raw, diagnostics)
        }
      }

    val hasFatal = diagnostics.any { it.severity == RuntimeDiagnosticSeverity.ERROR }
    return WebPreflightReport(hasFatalErrors = hasFatal, diagnostics = diagnostics)
  }

  private fun readLatestFileText(
    projectRoot: File,
    relativePath: String,
    fallbackContent: String?,
  ): String? {
    val diskFile = File(projectRoot, relativePath)
    return if (diskFile.exists() && diskFile.isFile) {
      runCatching { diskFile.readText() }.getOrElse { fallbackContent }
    } else {
      fallbackContent
    }
  }

  private fun inspectHtmlReferencesAndInlineScripts(
    entryPath: String,
    entryDir: String,
    html: String,
    projectRoot: File,
    filesByPath: Map<String, ProjectFile>,
    out: MutableList<RuntimeDiagnostic>,
  ) {
    // Check <script src="..."> & <link rel="stylesheet" href="..."> local references
    val scriptSrcRegex = Regex("<script[^>]+src=[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)
    for (match in scriptSrcRegex.findAll(html)) {
      val rawRef = match.groupValues[1].trim()
      if (isExternalOrDataUri(rawRef)) continue
      val resolved = resolveRelativeWebPath(entryDir, rawRef)
      if (!assetExists(projectRoot, filesByPath, resolved)) {
        val line = lineNumberAt(html, match.range.first)
        out +=
          RuntimeDiagnostic(
            id = UUID.randomUUID().toString(),
            severity = RuntimeDiagnosticSeverity.WARNING,
            category = RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
            message = "Referenced script \"$rawRef\" does not exist in workspace ($resolved).",
            filePath = entryPath,
            lineNumber = line,
          )
      }
    }

    val linkHrefRegex = Regex("<link[^>]+href=[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)
    for (match in linkHrefRegex.findAll(html)) {
      val rawRef = match.groupValues[1].trim()
      if (isExternalOrDataUri(rawRef)) continue
      val resolved = resolveRelativeWebPath(entryDir, rawRef)
      if (!assetExists(projectRoot, filesByPath, resolved)) {
        val line = lineNumberAt(html, match.range.first)
        out +=
          RuntimeDiagnostic(
            id = UUID.randomUUID().toString(),
            severity = RuntimeDiagnosticSeverity.WARNING,
            category = RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
            message = "Referenced stylesheet or asset \"$rawRef\" does not exist in workspace ($resolved).",
            filePath = entryPath,
            lineNumber = line,
          )
      }
    }

    // Validate inline <script>...</script> blocks
    val inlineScriptRegex =
      Regex("<script(?:(?![^>]*\\bsrc=)[^>]*)>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    for (match in inlineScriptRegex.findAll(html)) {
      val body = match.groupValues[1]
      if (body.isBlank()) continue
      val baseLine = lineNumberAt(html, match.groups[1]!!.range.first)
      validateJavaScriptSyntax(entryPath, body, out, lineOffset = baseLine - 1)
    }
  }

  private fun isExternalOrDataUri(ref: String): Boolean =
    ref.startsWith("http://", ignoreCase = true) ||
      ref.startsWith("https://", ignoreCase = true) ||
      ref.startsWith("//") ||
      ref.startsWith("data:", ignoreCase = true) ||
      ref.startsWith("blob:", ignoreCase = true) ||
      ref.startsWith("#")

  private fun resolveRelativeWebPath(baseDir: String, rawRef: String): String {
    val cleaned = rawRef.substringBefore('?').substringBefore('#').trim()
    val rawParts =
      if (cleaned.startsWith("/")) {
        cleaned.removePrefix("/").split('/')
      } else {
        val prefix = if (baseDir.isEmpty()) cleaned else "$baseDir/$cleaned"
        prefix.split('/')
      }
    val stack = ArrayDeque<String>()
    for (part in rawParts) {
      when (part) {
        "", "." -> Unit
        ".." -> if (stack.isNotEmpty()) stack.removeLast()
        else -> stack.addLast(part)
      }
    }
    return stack.joinToString("/")
  }

  private fun assetExists(
    projectRoot: File,
    filesByPath: Map<String, ProjectFile>,
    normalizedPath: String,
  ): Boolean {
    if (normalizedPath in filesByPath) return true
    val diskFile = File(projectRoot, normalizedPath)
    return diskFile.exists() && diskFile.isFile
  }

  private fun validateJsonSyntax(
    filePath: String,
    raw: String,
    out: MutableList<RuntimeDiagnostic>,
  ) {
    val trimmed = raw.trim()
    try {
      when {
        trimmed.startsWith("{") -> JSONObject(trimmed)
        trimmed.startsWith("[") -> JSONArray(trimmed)
        else -> throw JSONException("JSON document must start with '{' or '['.")
      }
    } catch (e: JSONException) {
      out +=
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = RuntimeDiagnosticSeverity.ERROR,
          category = RuntimeDiagnosticCategory.BUILD_ERROR,
          message = "Invalid JSON in $filePath: ${e.message ?: "malformed JSON"}",
          filePath = filePath,
          lineNumber = 1,
        )
    }
  }

  fun validateJavaScriptSyntax(
    filePath: String,
    source: String,
    out: MutableList<RuntimeDiagnostic>,
    lineOffset: Int = 0,
  ) {
    if (source.isBlank()) return

    data class Bracket(val ch: Char, val line: Int)
    val stack = ArrayDeque<Bracket>()

    var i = 0
    var line = 1 + lineOffset
    var quote: Char? = null
    var quoteStartLine = line
    var inLineComment = false
    var inBlockComment = false
    var blockCommentStartLine = line
    var templateBraceDepth = 0

    while (i < source.length) {
      val c = source[i]
      val next = if (i + 1 < source.length) source[i + 1] else '\u0000'

      if (c == '\n') {
        if (quote == '\'' || quote == '"') {
          out +=
            RuntimeDiagnostic(
              id = UUID.randomUUID().toString(),
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
              message = "Unterminated string literal.",
              filePath = filePath,
              lineNumber = quoteStartLine,
            )
          return
        }
        inLineComment = false
        line++
        i++
        continue
      }

      if (inLineComment) {
        i++
        continue
      }

      if (inBlockComment) {
        if (c == '*' && next == '/') {
          inBlockComment = false
          i += 2
        } else {
          i++
        }
        continue
      }

      if (quote != null) {
        if (c == '\\') {
          i += if (next != '\u0000') 2 else 1
          continue
        }
        if (quote == '`' && c == '$' && next == '{') {
          templateBraceDepth++
          stack.addLast(Bracket('{', line))
          quote = null
          i += 2
          continue
        }
        if (c == quote) {
          quote = null
        }
        i++
        continue
      }

      when {
        c == '/' && next == '/' -> {
          inLineComment = true
          i += 2
        }
        c == '/' && next == '*' -> {
          inBlockComment = true
          blockCommentStartLine = line
          i += 2
        }
        c == '\'' || c == '"' || c == '`' -> {
          quote = c
          quoteStartLine = line
          i++
        }
        c == '(' || c == '{' || c == '[' -> {
          stack.addLast(Bracket(c, line))
          i++
        }
        c == ')' || c == '}' || c == ']' -> {
          val expectedOpen =
            when (c) {
              ')' -> '('
              '}' -> '{'
              else -> '['
            }
          if (stack.isEmpty() || stack.last().ch != expectedOpen) {
            val foundDetail =
              if (stack.isEmpty()) "unexpected '$c' with no matching opening delimiter."
              else "mismatched '$c' (expected closing for '${stack.last().ch}' opened on line ${stack.last().line})."
            out +=
              RuntimeDiagnostic(
                id = UUID.randomUUID().toString(),
                severity = RuntimeDiagnosticSeverity.ERROR,
                category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
                message = "SyntaxError: $foundDetail",
                filePath = filePath,
                lineNumber = line,
              )
            return
          }
          val popped = stack.removeLast()
          if (popped.ch == '{' && templateBraceDepth > 0) {
            templateBraceDepth--
            quote = '`'
            quoteStartLine = line
          }
          i++
        }
        c == ';' && i > 0 -> {
          // Detect obvious `const x = ;` / `= )` empty initializer mistakes
          val prevNonWs = previousNonWhitespaceChar(source, i - 1)
          if (prevNonWs == '=') {
            out +=
              RuntimeDiagnostic(
                id = UUID.randomUUID().toString(),
                severity = RuntimeDiagnosticSeverity.ERROR,
                category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
                message = "SyntaxError: Unexpected ';' after assignment '='.",
                filePath = filePath,
                lineNumber = line,
              )
            return
          }
          i++
        }
        else -> i++
      }
    }

    if (inBlockComment) {
      out +=
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = RuntimeDiagnosticSeverity.ERROR,
          category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
          message = "SyntaxError: Unclosed block comment '/*'.",
          filePath = filePath,
          lineNumber = blockCommentStartLine,
        )
      return
    }
    if (quote != null) {
      out +=
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = RuntimeDiagnosticSeverity.ERROR,
          category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
          message = "SyntaxError: Unterminated ${if (quote == '`') "template literal" else "string literal"}.",
          filePath = filePath,
          lineNumber = quoteStartLine,
        )
      return
    }
    if (stack.isNotEmpty()) {
      val unclosed = stack.last()
      out +=
        RuntimeDiagnostic(
          id = UUID.randomUUID().toString(),
          severity = RuntimeDiagnosticSeverity.ERROR,
          category = RuntimeDiagnosticCategory.JAVASCRIPT_ERROR,
          message = "SyntaxError: Unclosed '${unclosed.ch}' delimiter before end of file.",
          filePath = filePath,
          lineNumber = unclosed.line,
        )
    }
  }

  private fun previousNonWhitespaceChar(text: String, startIndex: Int): Char? {
    var idx = startIndex
    while (idx >= 0) {
      val ch = text[idx]
      if (!ch.isWhitespace()) return ch
      idx--
    }
    return null
  }

  private fun lineNumberAt(text: String, offset: Int): Int {
    val safeOffset = offset.coerceIn(0, text.length)
    var line = 1
    for (idx in 0 until safeOffset) {
      if (text[idx] == '\n') line++
    }
    return line
  }
}
