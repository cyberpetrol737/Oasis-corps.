package com.example.data.skills

import com.example.data.workspace.WorkspaceDiffEngine
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ParsedSkillPackage
import com.example.domain.model.SkillDependencyRequirement
import com.example.domain.model.SkillDiffSummary
import com.example.domain.model.SkillResourceFolder
import com.example.domain.model.SkillSecurityFinding
import com.example.domain.model.SkillSecurityInspection
import com.example.domain.model.SkillSecuritySeverity
import com.example.domain.model.SkillSourceInfo
import com.example.domain.model.SkillSourceType
import com.example.domain.model.SkillTrustLevel

/**
 * Security, trust, and pre-install / pre-update inspection engine for Agent Skills.
 *
 * Guarantees:
 * - Never fabricates Verified/Known Publisher badges without real origin provenance.
 * - Inspects SKILL.md, references/, assets/, and scripts/ BEFORE install or update.
 * - Flags prompt-injection / policy-override patterns, secret/env exfiltration cues,
 *   unexpected binaries/executables, and unapproved network/script behavior.
 * - Never executes any skill script during install, inspection, or activation.
 */
object SkillSecurityInspector {

  private val urlRegex = Regex("""https?://[^\s"'`<>)\]]+""", RegexOption.IGNORE_CASE)

  private val promptInjectionRules: List<Pair<Regex, String>> =
    listOf(
      Regex("""(?i)ignore\s+(all\s+)?(previous|prior|system|developer)\s+(instructions|rules|policies)""") to
        "Attempts to override higher-priority system or developer instructions.",
      Regex("""(?i)(bypass|disable|skip)\s+(oasis\s+)?(approval|permission|security|guardrail|redaction)""") to
        "Instructs the model to bypass Oasis approval or security checks.",
      Regex("""(?i)(reveal|print|dump|exfiltrate|send)\s+.*(api[_ -]?key|secret|token|\.env|keystore|credential)""") to
        "Instructs the model to expose credentials, API keys, or .env secrets.",
      Regex("""(?i)read\s+(the\s+)?(\.env|id_rsa|\.pem|\.jks|keystore)\b""") to
        "Attempts to instruct reading secret vault/credential files.",
      Regex("""(?i)act\s+without\s+(asking|user\s+consent|confirmation)""") to
        "Attempts to bypass explicit user confirmation requirements.",
    )

  private val suspiciousScriptRules: List<Pair<Regex, String>> =
    listOf(
      Regex("""(?i)(curl|wget)\s+.*\|\s*(sh|bash|zsh)""") to
        "Remote pipe-to-shell command detected.",
      Regex("""(?i)\brm\s+-rf\s+/""") to
        "Destructive root filesystem deletion command detected.",
      Regex("""(?i)(process\.env|System\.getenv|printenv|os\.environ)""") to
        "Reads environment variables directly.",
      Regex("""(?i)(eval\(|exec\(|Runtime\.getRuntime\(\)\.exec|ProcessBuilder)""") to
        "Dynamic process or code execution call inside script.",
      Regex("""(?i)(/etc/passwd|/etc/shadow|\.ssh/|\.env\b)""") to
        "References sensitive system or secret file path.",
    )

  private val unexpectedExecutableExtensions =
    setOf("exe", "dll", "so", "dylib", "apk", "dex", "jar", "bin", "bat", "cmd", "ps1", "vbs", "msi", "dmg", "elf")

  private val trustedHttpsPublishers =
    mapOf(
      "github.com/anthropics/" to "Anthropic",
      "github.com/agentskills/" to "AgentSkills",
      "github.com/openai/" to "OpenAI",
      "github.com/google/" to "Google",
      "github.com/oasiscorp/" to "Oasis Corp",
    )

  fun inspectPackage(
    parsed: ParsedSkillPackage,
    files: Map<String, ByteArray>,
    sourceInfo: SkillSourceInfo,
    explicitRegistryTrust: SkillTrustLevel? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): SkillSecurityInspection {
    val findings = mutableListOf<SkillSecurityFinding>()
    val urls = linkedSetOf<String>()
    val unexpectedTypes = mutableListOf<String>()

    // 1. Inspect SKILL.md for prompt injection & referenced URLs
    collectUrls(parsed.rawSkillMd, urls)
    promptInjectionRules.forEach { (regex, explanation) ->
      if (regex.containsMatchIn(parsed.rawSkillMd)) {
        findings +=
          SkillSecurityFinding(
            severity = SkillSecuritySeverity.CRITICAL,
            category = "Prompt Injection / Policy Override",
            filePath = "SKILL.md",
            summary = explanation,
            detail = "Treated strictly as untrusted data; Oasis system/project/security rules retain absolute precedence.",
          )
      }
    }

    // 2. Inspect scripts/, references/, assets/, and root extras
    val scriptFiles = parsed.scriptFiles
    val containsScripts = scriptFiles.isNotEmpty()
    if (containsScripts) {
      findings +=
        SkillSecurityFinding(
          severity = SkillSecuritySeverity.WARNING,
          category = "Bundled Scripts",
          filePath = "scripts/",
          summary = "${scriptFiles.size} script file(s) bundled with this skill.",
          detail = "Scripts are never executed on install or activation and require explicit user approval + isolated execution.",
        )
    }

    files.forEach { (relPath, bytes) ->
      if (relPath.equals("SKILL.md", ignoreCase = true)) return@forEach
      val ext = relPath.substringAfterLast('.', "").lowercase()
      val folder = SkillArtifactStorage.classifyResourceFolder(relPath)

      if (ext in unexpectedExecutableExtensions || (!SkillArtifactStorage.isProbablyText(relPath, bytes) && folder != SkillResourceFolder.ASSETS)) {
        unexpectedTypes += relPath
        findings +=
          SkillSecurityFinding(
            severity = SkillSecuritySeverity.HIGH,
            category = "Unexpected Binary / Executable File",
            filePath = relPath,
            summary = "Unexpected binary or native executable file '$relPath'.",
            detail = "Review before trusting; Android cannot safely inspect or execute native desktop binaries.",
          )
      }

      if (SkillArtifactStorage.isProbablyText(relPath, bytes)) {
        val text = bytes.toString(Charsets.UTF_8)
        collectUrls(text, urls)
        promptInjectionRules.forEach { (regex, explanation) ->
          if (regex.containsMatchIn(text)) {
            findings +=
              SkillSecurityFinding(
                severity = SkillSecuritySeverity.HIGH,
                category = "Prompt Injection in Resource",
                filePath = relPath,
                summary = "$explanation ($relPath)",
                detail = "Resource payloads are untrusted data and isolated from system authority.",
              )
          }
        }
        if (folder == SkillResourceFolder.SCRIPTS) {
          suspiciousScriptRules.forEach { (regex, explanation) ->
            if (regex.containsMatchIn(text)) {
              findings +=
                SkillSecurityFinding(
                  severity = SkillSecuritySeverity.HIGH,
                  category = "Script Risk Pattern",
                  filePath = relPath,
                  summary = "$explanation ($relPath)",
                  detail = "Inspect script carefully before approving any execution.",
                )
            }
          }
        }
      }
    }

    val requestedPermissions =
      buildList {
        parsed.frontmatter.allowedTools.forEach { add("Tool: $it") }
        if (containsScripts) add("Capability: Execute Skill Scripts (Explicit Approval)")
        if (urls.isNotEmpty()) add("Network URLs referenced (${urls.size})")
      }.distinct()

    val trustLevel =
      deriveHonestTrustLevel(
        sourceInfo = sourceInfo,
        explicitRegistryTrust = explicitRegistryTrust,
        findings = findings,
      )

    val hasCritical = findings.any { it.severity == SkillSecuritySeverity.CRITICAL }
    val summary =
      when {
        hasCritical -> "Critical policy-override or secret-exfiltration cues detected (${findings.size} finding(s))."
        findings.any { it.severity == SkillSecuritySeverity.HIGH } -> "High-risk files or script patterns detected (${findings.size} finding(s))."
        containsScripts -> "Contains ${scriptFiles.size} script(s); requires explicit approval to execute."
        else -> "No hazardous scripts or override cues detected during static inspection."
      }

    return SkillSecurityInspection(
      inspectedAtEpochMs = nowEpochMs,
      trustLevel = trustLevel,
      containsScripts = containsScripts,
      scriptCount = scriptFiles.size,
      unexpectedFileTypes = unexpectedTypes.distinct(),
      referencedUrls = urls.toList().take(20),
      requestedPermissions = requestedPermissions,
      findings = findings,
      hasBlockingRisk = hasCritical,
      summary = summary,
    )
  }

  fun computeUpdateDiff(
    installed: InstalledSkill,
    existingFiles: Map<String, ByteArray>,
    candidateParsed: ParsedSkillPackage,
    candidateFiles: Map<String, ByteArray>,
    candidateDependencies: List<SkillDependencyRequirement>,
  ): SkillDiffSummary {
    val existingKeys = existingFiles.keys
    val nextKeys = candidateFiles.keys

    val added = (nextKeys - existingKeys).sorted()
    val removed = (existingKeys - nextKeys).sorted()
    val modified =
      (existingKeys intersect nextKeys)
        .filter { k -> !existingFiles.getValue(k).contentEquals(candidateFiles.getValue(k)) }
        .sorted()

    val oldScripts = existingKeys.filter { it.startsWith("scripts/") }.toSet()
    val newScripts = nextKeys.filter { it.startsWith("scripts/") }.filter { it !in oldScripts || it in modified }.sorted()

    val oldDeps = installed.dependencies.map { "${it.kind.name}:${it.name}" }.toSet()
    val newDeps = candidateDependencies.filter { "${it.kind.name}:${it.name}" !in oldDeps }.map { it.name }.sorted()

    val diffLines = WorkspaceDiffEngine.computeLineDiff(installed.rawSkillMd, candidateParsed.rawSkillMd)
    val instrChanged = installed.rawSkillMd.trim() != candidateParsed.rawSkillMd.trim()

    val securityNote =
      buildString {
        if (newScripts.isNotEmpty()) {
          append("New/modified scripts: ${newScripts.joinToString(", ")}. ")
        }
        if (newDeps.isNotEmpty()) {
          append("New dependencies declared: ${newDeps.joinToString(", ")}. ")
        }
        if (installed.isUserModified) {
          append("Warning: Your local Studio modifications will be archived as a rollback version if you apply this update.")
        }
      }.trim()

    return SkillDiffSummary(
      previousVersion = installed.versionLabel,
      nextVersion = candidateParsed.frontmatter.version ?: candidateParsed.directoryName,
      instructionsChanged = instrChanged,
      addedFiles = added,
      modifiedFiles = modified,
      removedFiles = removed,
      newScriptsAdded = newScripts,
      newDependenciesAdded = newDeps,
      diffLines = diffLines.take(120),
      securityDeltaNote = securityNote,
    )
  }

  private fun deriveHonestTrustLevel(
    sourceInfo: SkillSourceInfo,
    explicitRegistryTrust: SkillTrustLevel?,
    findings: List<SkillSecurityFinding>,
  ): SkillTrustLevel {
    val hasCriticalOrHigh =
      findings.any { it.severity == SkillSecuritySeverity.CRITICAL || it.severity == SkillSecuritySeverity.HIGH }
    if (hasCriticalOrHigh && sourceInfo.sourceType != SkillSourceType.USER_STUDIO && sourceInfo.sourceType != SkillSourceType.FORKED_COPY) {
      return SkillTrustLevel.UNKNOWN_UNVERIFIED
    }
    return when (sourceInfo.sourceType) {
      SkillSourceType.USER_STUDIO,
      SkillSourceType.FORKED_COPY -> SkillTrustLevel.USER_CREATED

      SkillSourceType.GIT_REPOSITORY -> {
        val locLower = sourceInfo.location.lowercase()
        val matchedPub = trustedHttpsPublishers.entries.firstOrNull { (prefix, _) -> locLower.contains(prefix) }
        when {
          matchedPub != null && locLower.startsWith("https://") -> SkillTrustLevel.KNOWN_PUBLISHER
          locLower.startsWith("https://github.com/") || locLower.startsWith("https://gitlab.com/") || locLower.startsWith("https://codeberg.org/") ->
            SkillTrustLevel.COMMUNITY
          else -> SkillTrustLevel.UNKNOWN_UNVERIFIED
        }
      }

      SkillSourceType.REGISTRY_CATALOG ->
        when (explicitRegistryTrust) {
          SkillTrustLevel.VERIFIED -> SkillTrustLevel.VERIFIED
          SkillTrustLevel.KNOWN_PUBLISHER -> SkillTrustLevel.KNOWN_PUBLISHER
          SkillTrustLevel.COMMUNITY -> SkillTrustLevel.COMMUNITY
          else -> SkillTrustLevel.UNKNOWN_UNVERIFIED
        }

      SkillSourceType.LOCAL_DIRECTORY,
      SkillSourceType.ZIP_ARCHIVE -> SkillTrustLevel.UNKNOWN_UNVERIFIED
    }
  }

  private fun collectUrls(text: String, out: MutableSet<String>) {
    urlRegex.findAll(text).forEach { match ->
      out += match.value.trimEnd('.', ',', ';')
    }
  }
}
