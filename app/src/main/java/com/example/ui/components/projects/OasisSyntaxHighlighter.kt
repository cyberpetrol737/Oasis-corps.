package com.example.ui.components.projects

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.ui.theme.OasisColorTokens

/**
 * Lightweight, theme-harmonious syntax highlighter for Oasis Corp's monochrome + subtle semantic palette.
 * Supports HTML, CSS, JS/TS, JSON, Python, Java, C, C++, C#, Markdown, XML, YAML, Kotlin, Gradle, Shell, and SQL,
 * as well as live search match highlights.
 */
object OasisSyntaxHighlighter {

  private val keywords =
    setOf(
      // Kotlin / Java / C# / JS / TS / C / C++ / Python / SQL
      "fun", "val", "var", "class", "interface", "object", "enum", "data", "sealed", "record",
      "package", "import", "return", "if", "else", "elif", "when", "for", "foreach", "in", "while",
      "do", "try", "catch", "except", "finally", "throw", "throws", "suspend", "override",
      "private", "public", "internal", "protected", "static", "readonly", "abstract", "virtual",
      "true", "false", "null", "undefined", "function", "const", "let", "export", "default",
      "async", "await", "type", "extends", "implements", "new", "switch", "case", "break",
      "continue", "def", "from", "as", "with", "yield", "lambda", "pass", "None", "True", "False",
      "int", "long", "float", "double", "decimal", "bool", "boolean", "char", "string", "void",
      "struct", "namespace", "using", "include", "define", "final", "get", "set", "select",
      "where", "insert", "update", "delete", "create", "table", "into", "values", "yes", "no",
    )

  private val supportedExtensions =
    setOf(
      "kt", "kts", "java", "js", "mjs", "jsx", "ts", "tsx", "py",
      "c", "cpp", "cc", "h", "hpp", "cs",
      "html", "htm", "xml", "css", "json", "md", "yml", "yaml",
      "gradle", "gd", "sh", "bash", "sql",
    )

  private val tokenRegex =
    Regex(
      "(<!--[^\\n]*-->|/\\*[^*]*\\*+(?:[^/*][^*]*\\*+)*/|//[^\\n]*|#[^\\n]*|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`[^`\\n]*`|@[A-Za-z_][A-Za-z0-9_]*|\\b[0-9]+(?:\\.[0-9]+)?(?:px|rem|em|dp|sp|%)?\\b|\\b[A-Za-z_][A-Za-z0-9_-]*\\b|<[^>\\n]+>)"
    )

  private val yamlKeyRegex = Regex("(?m)^[ \\t-]*([A-Za-z0-9_.-]+)(?=\\s*:)")
  private val mdHeadingRegex = Regex("(?m)^#{1,6}\\s+.*$")
  private val csharpAttrRegex = Regex("\\[[A-Za-z_][A-Za-z0-9_]*(?:\\([^\\n\\]]*\\))?\\]")

  fun supportsHighlighting(extension: String): Boolean =
    extension.lowercase() in supportedExtensions

  fun highlight(
    source: String,
    extension: String,
    colors: OasisColorTokens,
    searchMatches: List<IntRange> = emptyList(),
    activeMatchIndex: Int = -1,
  ): AnnotatedString {
    if (source.isEmpty()) return AnnotatedString(source)

    val ext = extension.lowercase()
    val hasHighlights = supportsHighlighting(ext)
    if (!hasHighlights && searchMatches.isEmpty()) {
      return AnnotatedString(source)
    }

    val isTagLang = ext in setOf("html", "htm", "xml")
    val isJson = ext == "json"
    val isYaml = ext == "yml" || ext == "yaml"
    val isCss = ext == "css"
    val isMd = ext == "md"
    val isCSharp = ext == "cs"
    val isHashComment = ext in setOf("py", "sh", "bash", "gradle", "yml", "yaml")

    val keywordColor: Color = colors.textPrimary
    val stringColor: Color = colors.statusSuccess
    val commentColor: Color = colors.textMuted
    val numberColor: Color = colors.statusWarning
    val secondaryAccent: Color = colors.textSecondary

    return buildAnnotatedString {
      append(source)

      // Cap heavy regex tokenization to preserve instant keystrokes on huge files
      val scanSource = if (source.length > 36_000) source.substring(0, 36_000) else source

      if (hasHighlights) {
        if (isMd) {
          for (match in mdHeadingRegex.findAll(scanSource)) {
            addStyle(
              SpanStyle(color = keywordColor, fontWeight = FontWeight.Bold),
              match.range.first,
              match.range.last + 1,
            )
          }
        } else {
          if (isYaml) {
            for (match in yamlKeyRegex.findAll(scanSource)) {
              val group = match.groups[1] ?: continue
              addStyle(
                SpanStyle(color = secondaryAccent, fontWeight = FontWeight.SemiBold),
                group.range.first,
                group.range.last + 1,
              )
            }
          }
          if (isCSharp) {
            for (match in csharpAttrRegex.findAll(scanSource)) {
              addStyle(
                SpanStyle(color = numberColor, fontWeight = FontWeight.Medium),
                match.range.first,
                match.range.last + 1,
              )
            }
          }

          for (match in tokenRegex.findAll(scanSource)) {
            val token = match.value
            val start = match.range.first
            val end = match.range.last + 1

            when {
              token.startsWith("//") ||
                token.startsWith("/*") ||
                token.startsWith("<!--") ||
                (isHashComment && token.startsWith("#")) -> {
                addStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic), start, end)
              }
              token.startsWith("\"") || token.startsWith("'") || token.startsWith("`") -> {
                val style =
                  if (isJson && start > 0 && scanSource.substring(end).trimStart().startsWith(":")) {
                    SpanStyle(color = secondaryAccent, fontWeight = FontWeight.Medium)
                  } else {
                    SpanStyle(color = stringColor)
                  }
                addStyle(style, start, end)
              }
              token.startsWith("@") -> {
                addStyle(SpanStyle(color = numberColor, fontWeight = FontWeight.Medium), start, end)
              }
              token.startsWith("<") && isTagLang -> {
                addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), start, end)
              }
              isCss && scanSource.substring(end).trimStart().startsWith(":") -> {
                addStyle(SpanStyle(color = secondaryAccent, fontWeight = FontWeight.Medium), start, end)
              }
              token.firstOrNull()?.isDigit() == true -> {
                addStyle(SpanStyle(color = numberColor), start, end)
              }
              token in keywords -> {
                addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.Bold), start, end)
              }
            }
          }
        }
      }

      searchMatches.forEachIndexed { idx, range ->
        val start = range.first.coerceIn(0, source.length)
        val end = (range.last + 1).coerceIn(start, source.length)
        if (end > start) {
          val isActive = idx == activeMatchIndex
          addStyle(
            SpanStyle(
              background =
                if (isActive) colors.statusWarning.copy(alpha = 0.42f)
                else colors.statusWarningSurface,
              color = colors.textPrimary,
              fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
            ),
            start,
            end,
          )
        }
      }
    }
  }

  fun visualTransformation(
    extension: String,
    colors: OasisColorTokens,
    searchMatches: List<IntRange> = emptyList(),
    activeMatchIndex: Int = -1,
  ): VisualTransformation =
    VisualTransformation { text ->
      TransformedText(
        text = highlight(text.text, extension, colors, searchMatches, activeMatchIndex),
        offsetMapping = OffsetMapping.Identity,
      )
    }
}
