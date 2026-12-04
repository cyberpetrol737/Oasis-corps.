package com.example.data.skills

import com.example.data.projects.ProjectValidation
import com.example.domain.model.ParsedSkillPackage
import com.example.domain.model.SkillFrontmatter

/**
 * Parser, validator, and serializer implementing the Open Agent Skills Standard
 * (https://agentskills.io/).
 *
 * Supports:
 * - Standard directory layout: `<skill-name>/SKILL.md`, `scripts/`, `references/`, `assets/`
 * - Standard YAML frontmatter fields: `name`, `description`, `license`, `compatibility`,
 *   `metadata` (key-value map), `allowed-tools` (space-delimited string or YAML list)
 * - Validation of skill slug, length limits, directory name match, and path safety
 */
object AgentSkillStandardParser {

  private val validSkillSlugRegex = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
  private const val MAX_NAME_LEN = 64
  private const val MAX_DESCRIPTION_LEN = 1024
  private const val MAX_COMPATIBILITY_LEN = 500

  fun parseSkillPackage(
    directoryName: String,
    files: Map<String, ByteArray>,
    enforceDirectoryMatch: Boolean = true,
  ): ParsedSkillPackage {
    val errors = mutableListOf<String>()
    val warnings = mutableListOf<String>()

    // Validate all relative file paths first
    files.keys.forEach { rel ->
      if (ProjectValidation.validateRelativePath(rel).isFailure) {
        errors += "Invalid or unsafe relative path inside skill: '$rel'."
      }
    }

    val skillMdEntry =
      files.entries.firstOrNull { it.key == "SKILL.md" }
        ?: files.entries.firstOrNull { it.key.equals("SKILL.md", ignoreCase = true) }

    if (skillMdEntry == null) {
      errors += "Missing required SKILL.md at the root of the skill directory."
      return ParsedSkillPackage(
        directoryName = directoryName,
        frontmatter = SkillFrontmatter(name = directoryName.ifBlank { "invalid-skill" }, description = ""),
        instructionsMarkdown = "",
        rawSkillMd = "",
        resources = emptyList(),
        validationErrors = errors,
        validationWarnings = warnings,
      )
    }

    if (skillMdEntry.key != "SKILL.md") {
      warnings += "Skill definition filename '${skillMdEntry.key}' should be uppercase 'SKILL.md' for strict portability."
    }

    val rawSkillMd = skillMdEntry.value.toString(Charsets.UTF_8)
    val parsed = parseSkillMdText(rawSkillMd, directoryName, enforceDirectoryMatch)
    val resources = SkillArtifactStorage.buildResourceMetadataList(files)

    val combinedErrors = (errors + parsed.validationErrors).distinct()
    val combinedWarnings = (warnings + parsed.validationWarnings).distinct()

    return parsed.copy(
      resources = resources,
      validationErrors = combinedErrors,
      validationWarnings = combinedWarnings,
    )
  }

  fun parseSkillMdText(
    rawSkillMd: String,
    directoryName: String = "",
    enforceDirectoryMatch: Boolean = false,
  ): ParsedSkillPackage {
    val normalized = rawSkillMd.removePrefix("\uFEFF").replace("\r\n", "\n")
    val errors = mutableListOf<String>()
    val warnings = mutableListOf<String>()

    val (yamlBlock, bodyMarkdown) = extractFrontmatterAndBody(normalized)
    if (yamlBlock == null) {
      errors += "SKILL.md must begin with YAML frontmatter enclosed by '---' lines."
      return ParsedSkillPackage(
        directoryName = directoryName,
        frontmatter = SkillFrontmatter(name = directoryName.ifBlank { "invalid-skill" }, description = ""),
        instructionsMarkdown = normalized.trim(),
        rawSkillMd = rawSkillMd,
        validationErrors = errors,
      )
    }

    val parsedYaml = parseSimpleYamlMap(yamlBlock)
    val name = parsedYaml.scalars["name"]?.trim().orEmpty()
    val description = parsedYaml.scalars["description"]?.trim().orEmpty()
    val license = parsedYaml.scalars["license"]?.trim()?.takeIf { it.isNotEmpty() }
    val compatibility = parsedYaml.scalars["compatibility"]?.trim()?.takeIf { it.isNotEmpty() }
    val metadataMap = parsedYaml.nestedMaps["metadata"] ?: emptyMap()

    val allowedTools =
      buildList {
        parsedYaml.lists["allowed-tools"]?.let { addAll(it) }
        parsedYaml.lists["allowed_tools"]?.let { addAll(it) }
        parsedYaml.scalars["allowed-tools"]?.let { raw ->
          addAll(raw.split(Regex("[\\s,]+")).map { it.trim() }.filter { it.isNotEmpty() })
        }
        parsedYaml.scalars["allowed_tools"]?.let { raw ->
          addAll(raw.split(Regex("[\\s,]+")).map { it.trim() }.filter { it.isNotEmpty() })
        }
      }.distinct()

    val knownKeys = setOf("name", "description", "license", "compatibility", "metadata", "allowed-tools", "allowed_tools")
    val extraFields = linkedMapOf<String, String>()
    parsedYaml.scalars.forEach { (k, v) ->
      if (k !in knownKeys && v.isNotBlank()) extraFields[k] = v
    }
    parsedYaml.lists.forEach { (k, v) ->
      if (k !in knownKeys && v.isNotEmpty()) extraFields[k] = v.joinToString(", ")
    }

    // Validate spec rules (agentskills.io)
    if (name.isEmpty()) {
      errors += "Frontmatter 'name' is required."
    } else {
      if (name.length > MAX_NAME_LEN) {
        errors += "Skill 'name' exceeds $MAX_NAME_LEN characters (${name.length})."
      }
      if (!validSkillSlugRegex.matches(name)) {
        errors += "Skill 'name' ('$name') must be lowercase alphanumeric with single hyphens only (e.g. 'kotlin-coroutines')."
      }
      if (enforceDirectoryMatch && directoryName.isNotBlank() && directoryName != name) {
        errors += "Directory name '$directoryName' must match frontmatter 'name' ('$name') per the Agent Skills standard."
      }
    }

    if (description.isEmpty()) {
      errors += "Frontmatter 'description' is required."
    } else if (description.length > MAX_DESCRIPTION_LEN) {
      errors += "Skill 'description' exceeds $MAX_DESCRIPTION_LEN characters (${description.length})."
    }

    if (compatibility != null && compatibility.length > MAX_COMPATIBILITY_LEN) {
      warnings += "Field 'compatibility' exceeds $MAX_COMPATIBILITY_LEN characters and may be clipped in summaries."
    }

    if (bodyMarkdown.trim().isEmpty()) {
      warnings += "SKILL.md instruction body is empty."
    }

    val frontmatter =
      SkillFrontmatter(
        name = name,
        description = description,
        license = license,
        compatibility = compatibility,
        metadata = metadataMap,
        allowedTools = allowedTools,
        extraFields = extraFields,
      )

    return ParsedSkillPackage(
      directoryName = directoryName.ifBlank { name },
      frontmatter = frontmatter,
      instructionsMarkdown = bodyMarkdown.trim(),
      rawSkillMd = rawSkillMd,
      validationErrors = errors,
      validationWarnings = warnings,
    )
  }

  fun renderSkillMd(
    frontmatter: SkillFrontmatter,
    instructionsMarkdown: String,
  ): String = buildString {
    appendLine("---")
    appendLine("name: ${formatYamlScalar(frontmatter.name)}")
    appendLine("description: ${formatYamlScalar(frontmatter.description)}")
    frontmatter.license?.takeIf { it.isNotBlank() }?.let {
      appendLine("license: ${formatYamlScalar(it)}")
    }
    frontmatter.compatibility?.takeIf { it.isNotBlank() }?.let {
      appendLine("compatibility: ${formatYamlScalar(it)}")
    }
    if (frontmatter.allowedTools.isNotEmpty()) {
      appendLine("allowed-tools: ${formatYamlScalar(frontmatter.allowedTools.joinToString(" "))}")
    }
    if (frontmatter.metadata.isNotEmpty()) {
      appendLine("metadata:")
      frontmatter.metadata.forEach { (k, v) ->
        appendLine("  $k: ${formatYamlScalar(v)}")
      }
    }
    frontmatter.extraFields.forEach { (k, v) ->
      if (k.isNotBlank() && v.isNotBlank()) {
        appendLine("$k: ${formatYamlScalar(v)}")
      }
    }
    appendLine("---")
    appendLine()
    append(instructionsMarkdown.trim())
    appendLine()
  }

  fun sanitizeSlug(raw: String): String {
    val lowered = raw.trim().lowercase().replace(Regex("[^a-z0-9-]+"), "-")
    val collapsed = lowered.replace(Regex("-+"), "-").trim('-')
    return collapsed.take(MAX_NAME_LEN).trimEnd('-').ifBlank { "custom-skill" }
  }

  private fun formatYamlScalar(value: String): String {
    val trimmed = value.replace("\r\n", "\n").trim()
    val needsQuotes =
      trimmed.isEmpty() ||
        trimmed.contains('\n') ||
        trimmed.contains(": ") ||
        trimmed.startsWith("#") ||
        trimmed.startsWith("-") ||
        trimmed.startsWith("[") ||
        trimmed.startsWith("{") ||
        trimmed.contains('"')
    return if (!needsQuotes) {
      trimmed
    } else {
      val escaped =
        trimmed
          .replace("\\", "\\\\")
          .replace("\"", "\\\"")
          .replace("\n", "\\n")
      "\"$escaped\""
    }
  }

  private fun extractFrontmatterAndBody(normalizedText: String): Pair<String?, String> {
    val lines = normalizedText.lines()
    if (lines.isEmpty() || lines.first().trim() != "---") {
      return null to normalizedText
    }
    var endIdx = -1
    for (i in 1 until lines.size) {
      if (lines[i].trim() == "---") {
        endIdx = i
        break
      }
    }
    if (endIdx == -1) {
      return null to normalizedText
    }
    val yaml = lines.subList(1, endIdx).joinToString("\n")
    val body = lines.drop(endIdx + 1).joinToString("\n")
    return yaml to body
  }

  private data class ParsedYamlData(
    val scalars: Map<String, String>,
    val nestedMaps: Map<String, Map<String, String>>,
    val lists: Map<String, List<String>>,
  )

  private fun parseSimpleYamlMap(yaml: String): ParsedYamlData {
    val scalars = linkedMapOf<String, String>()
    val nestedMaps = linkedMapOf<String, MutableMap<String, String>>()
    val lists = linkedMapOf<String, MutableList<String>>()

    val lines = yaml.lines()
    var i = 0
    var activeSection: String? = null
    var activeSectionType: String? = null // "map" | "list"

    while (i < lines.size) {
      val rawLine = lines[i]
      val trimmed = rawLine.trim()
      if (trimmed.isEmpty() || trimmed.startsWith("#")) {
        i++
        continue
      }

      val indent = rawLine.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
      if (indent > 0 && activeSection != null) {
        if (trimmed.startsWith("- ")) {
          val item = unquoteYaml(trimmed.removePrefix("- ").trim())
          if (item.isNotEmpty()) {
            lists.getOrPut(activeSection) { mutableListOf() }.add(item)
          }
          activeSectionType = "list"
          i++
          continue
        }
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx > 0 && activeSectionType != "list") {
          val subKey = trimmed.substring(0, colonIdx).trim()
          val subVal = unquoteYaml(trimmed.substring(colonIdx + 1).trim())
          nestedMaps.getOrPut(activeSection) { linkedMapOf() }[subKey] = subVal
          activeSectionType = "map"
          i++
          continue
        }
      }

      val colonIdx = trimmed.indexOf(':')
      if (colonIdx <= 0) {
        i++
        continue
      }
      val key = trimmed.substring(0, colonIdx).trim()
      val rawVal = trimmed.substring(colonIdx + 1).trim()
      activeSection = null
      activeSectionType = null

      when {
        rawVal.isEmpty() -> {
          activeSection = key
        }
        rawVal == "|" || rawVal == ">" || rawVal == "|-" || rawVal == ">-" -> {
          val fold = rawVal.startsWith(">")
          val blockLines = mutableListOf<String>()
          var j = i + 1
          var blockIndent = -1
          while (j < lines.size) {
            val nextLine = lines[j]
            if (nextLine.isBlank()) {
              blockLines += ""
              j++
              continue
            }
            val nextIndent = nextLine.indexOfFirst { !it.isWhitespace() }
            if (nextIndent <= 0) break
            if (blockIndent == -1) blockIndent = nextIndent
            blockLines += nextLine.drop(minOf(blockIndent, nextLine.length))
            j++
          }
          val combined =
            if (fold) blockLines.joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ").trim()
            else blockLines.joinToString("\n").trim()
          scalars[key] = combined
          i = j
          continue
        }
        rawVal.startsWith("[") && rawVal.endsWith("]") -> {
          val items =
            rawVal.substring(1, rawVal.length - 1)
              .split(',')
              .map { unquoteYaml(it.trim()) }
              .filter { it.isNotEmpty() }
          lists[key] = items.toMutableList()
        }
        else -> {
          scalars[key] = unquoteYaml(rawVal)
        }
      }
      i++
    }

    return ParsedYamlData(scalars = scalars, nestedMaps = nestedMaps, lists = lists)
  }

  private fun unquoteYaml(raw: String): String {
    val t = raw.trim()
    if ((t.startsWith("\"") && t.endsWith("\"") && t.length >= 2) ||
      (t.startsWith("'") && t.endsWith("'") && t.length >= 2)
    ) {
      val inner = t.substring(1, t.length - 1)
      return if (t.startsWith("\"")) {
        inner
          .replace("\\n", "\n")
          .replace("\\\"", "\"")
          .replace("\\\\", "\\")
      } else {
        inner.replace("''", "'")
      }
    }
    return t
  }
}
