package com.example.data.skills

import com.example.data.workspace.ProjectConfigSnapshot
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.SkillCompatibilityMode
import com.example.domain.model.SkillCompatibilityReport
import com.example.domain.model.SkillDependencyCheck
import com.example.domain.model.SkillDependencyKind
import com.example.domain.model.SkillDependencyRequirement
import com.example.domain.model.SkillDependencyResolutionStatus
import com.example.domain.model.SkillFrontmatter

/**
 * Extracts and evaluates declared software, package, tool, MCP server, model capability,
 * and platform compatibility dependencies for Agent Skills across Oasis Corp.
 */
object SkillDependencyAnalyzer {

  fun extractDependencies(frontmatter: SkillFrontmatter): List<SkillDependencyRequirement> {
    val reqs = mutableListOf<SkillDependencyRequirement>()

    // 1. allowed-tools from standard YAML frontmatter
    frontmatter.allowedTools.forEach { toolName ->
      val clean = toolName.trim()
      if (clean.isEmpty()) return@forEach
      val kind =
        if (clean.startsWith("mcp__", ignoreCase = true) || clean.startsWith("mcp:", ignoreCase = true)) {
          SkillDependencyKind.MCP_TOOL
        } else {
          SkillDependencyKind.TOOL
        }
      reqs +=
        SkillDependencyRequirement(
          id = "tool_${clean.lowercase()}",
          kind = kind,
          name = clean,
          optional = false,
          detail = "Declared in frontmatter allowed-tools.",
        )
    }

    // 2. Structured metadata dependency hints (agentskills.io metadata map)
    val meta = frontmatter.metadata + frontmatter.extraFields
    parseCsvList(meta["mcp"] ?: meta["mcp-servers"] ?: meta["requires-mcp"]).forEach { server ->
      reqs +=
        SkillDependencyRequirement(
          id = "mcp_$server",
          kind = SkillDependencyKind.MCP_SERVER,
          name = server,
          optional = false,
          detail = "Required MCP server/integration.",
        )
    }
    parseCsvList(meta["optional-mcp"]).forEach { server ->
      reqs +=
        SkillDependencyRequirement(
          id = "opt_mcp_$server",
          kind = SkillDependencyKind.MCP_SERVER,
          name = server,
          optional = true,
          detail = "Optional MCP server enhancement.",
        )
    }
    parseCsvList(meta["packages"] ?: meta["dependencies"] ?: meta["requires-packages"]).forEach { pkg ->
      reqs +=
        SkillDependencyRequirement(
          id = "pkg_$pkg",
          kind = SkillDependencyKind.PACKAGE,
          name = pkg,
          optional = false,
          detail = "Project package or library reference.",
        )
    }
    parseCsvList(meta["software"] ?: meta["cli"] ?: meta["requires-software"] ?: meta["requires"]).forEach { sw ->
      reqs +=
        SkillDependencyRequirement(
          id = "sw_$sw",
          kind = SkillDependencyKind.SOFTWARE,
          name = sw,
          optional = true,
          detail = "External software / CLI referenced by skill.",
        )
    }
    parseCsvList(meta["capabilities"] ?: meta["model-capabilities"]).forEach { cap ->
      reqs +=
        SkillDependencyRequirement(
          id = "cap_$cap",
          kind = SkillDependencyKind.MODEL_CAPABILITY,
          name = cap.uppercase(),
          optional = false,
          detail = "Model capability requirement.",
        )
    }
    parseCsvList(meta["platforms"] ?: meta["platform"]).forEach { plat ->
      reqs +=
        SkillDependencyRequirement(
          id = "plat_$plat",
          kind = SkillDependencyKind.PLATFORM,
          name = plat,
          optional = false,
          detail = "Target runtime/platform scope.",
        )
    }

    // 3. Compatibility string hints (e.g. "Requires git, docker; Android / Kotlin")
    frontmatter.compatibility?.takeIf { it.isNotBlank() }?.let { compat ->
      val lower = compat.lowercase()
      if ("tool" in lower && "call" in lower && reqs.none { it.kind == SkillDependencyKind.MODEL_CAPABILITY && it.name == "TOOLS" }) {
        reqs +=
          SkillDependencyRequirement(
            id = "compat_tools",
            kind = SkillDependencyKind.MODEL_CAPABILITY,
            name = "TOOLS",
            optional = true,
            detail = "Compatibility note mentions tool calling.",
          )
      }
      if ("vision" in lower || "image" in lower) {
        reqs +=
          SkillDependencyRequirement(
            id = "compat_vision",
            kind = SkillDependencyKind.MODEL_CAPABILITY,
            name = "VISION",
            optional = false,
            detail = "Compatibility note requires vision/image capability.",
          )
      }
      if ("mcp" in lower && reqs.none { it.kind == SkillDependencyKind.MCP_SERVER || it.kind == SkillDependencyKind.MCP_TOOL }) {
        reqs +=
          SkillDependencyRequirement(
            id = "compat_mcp",
            kind = SkillDependencyKind.MCP_SERVER,
            name = "mcp",
            optional = true,
            detail = "Compatibility note references MCP integration: $compat",
          )
      }
    }

    return reqs.distinctBy { it.kind to it.name.lowercase() }
  }

  fun evaluateCompatibility(
    skill: InstalledSkill,
    providerName: String,
    adapterType: ProviderAdapterType,
    modelId: String,
    modelCapabilities: Set<ModelCapability>,
    registeredTools: Set<String>,
    connectedMcpIntegrations: Set<String>,
    projectConfig: ProjectConfigSnapshot? = null,
    memberMcpAllowed: Boolean = true,
    memberAllowedMcpIds: Set<String> = emptySet(),
  ): SkillCompatibilityReport {
    val toolCallingAvailable =
      adapterType.supportsNativeToolCalling &&
        (modelCapabilities.isEmpty() || ModelCapability.TOOLS in modelCapabilities)

    // Cross-provider adaptation mode: honestly distinguish Native vs Oasis-Managed vs Unsupported
    val mode =
      when {
        adapterType == ProviderAdapterType.UNSUPPORTED_CUSTOM -> SkillCompatibilityMode.UNSUPPORTED
        else -> SkillCompatibilityMode.OASIS_MANAGED
      }

    val checks = mutableListOf<SkillDependencyCheck>()
    val notes = mutableListOf<String>()

    if (mode == SkillCompatibilityMode.OASIS_MANAGED) {
      notes +=
        if (toolCallingAvailable) {
          "Oasis-Managed Progressive Disclosure: metadata catalog + on-demand skill/resource tools."
        } else {
          "Oasis-Managed Context Adaptation: native tool calling unavailable on '$modelId', so active skill instructions and concise resource excerpts are injected cleanly within context budget."
        }
    } else {
      notes += "Provider adapter '$adapterType' is unsupported for execution."
    }

    skill.dependencies.forEach { dep ->
      val check =
        when (dep.kind) {
          SkillDependencyKind.TOOL -> {
            val toolKey = dep.name
            val normalizedBuiltin = toolKey.lowercase()
            val present =
              registeredTools.any { it.equals(toolKey, ignoreCase = true) } ||
                normalizedBuiltin in setOf("inspect_project", "list_files", "read_file", "create_file", "edit_file", "rename_file", "delete_file", "create_directory")
            when {
              present && !toolCallingAvailable ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.DEGRADED,
                  explanation = "Workspace tool '${dep.name}' exists, but '$modelId' does not support native tool calling (falls back to fenced file guidance).",
                )
              present ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.SATISFIED,
                  explanation = "Workspace tool '${dep.name}' is registered in ToolExecutionGateway.",
                )
              else ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = if (dep.optional) SkillDependencyResolutionStatus.OPTIONAL_MISSING else SkillDependencyResolutionStatus.MISSING,
                  explanation = "Tool '${dep.name}' is not registered in ToolExecutionGateway.",
                )
            }
          }

          SkillDependencyKind.MCP_TOOL -> {
            val cleanTool = dep.name.removePrefix("mcp:")
            val toolRegistered = registeredTools.any { it.equals(cleanTool, ignoreCase = true) }
            when {
              !memberMcpAllowed ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.BLOCKED_BY_POLICY,
                  explanation = "MCP access is disabled for this agent/member policy.",
                )
              !toolRegistered ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = if (dep.optional) SkillDependencyResolutionStatus.OPTIONAL_MISSING else SkillDependencyResolutionStatus.MISSING,
                  explanation = "MCP tool '$cleanTool' is not connected or enabled in MCP Mothership.",
                )
              !toolCallingAvailable ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.DEGRADED,
                  explanation = "MCP tool '$cleanTool' is connected, but '$modelId' lacks native tool calling.",
                )
              else ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.SATISFIED,
                  explanation = "MCP tool '$cleanTool' is available via ToolExecutionGateway.",
                )
            }
          }

          SkillDependencyKind.MCP_SERVER -> {
            val needle = dep.name.lowercase()
            val connected =
              connectedMcpIntegrations.any { it.lowercase().contains(needle) } ||
                registeredTools.any { it.startsWith("mcp__$needle", ignoreCase = true) }
            val allowedForMember =
              memberMcpAllowed &&
                (memberAllowedMcpIds.isEmpty() || memberAllowedMcpIds.any { it.lowercase().contains(needle) })
            when {
              !allowedForMember ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.BLOCKED_BY_POLICY,
                  explanation = "Agent policy does not authorize MCP integration '${dep.name}'.",
                )
              connected ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = SkillDependencyResolutionStatus.SATISFIED,
                  explanation = "MCP server '${dep.name}' is connected.",
                )
              else ->
                SkillDependencyCheck(
                  requirement = dep,
                  status = if (dep.optional) SkillDependencyResolutionStatus.OPTIONAL_MISSING else SkillDependencyResolutionStatus.MISSING,
                  explanation = "MCP server '${dep.name}' is not connected. Connect and authorize it in MCP Mothership.",
                )
            }
          }

          SkillDependencyKind.MODEL_CAPABILITY -> {
            val cap = runCatching { ModelCapability.valueOf(dep.name.uppercase()) }.getOrNull()
            val satisfied =
              when {
                cap == null -> true
                modelCapabilities.isEmpty() -> cap == ModelCapability.CHAT || cap == ModelCapability.STREAMING
                else -> cap in modelCapabilities
              }
            SkillDependencyCheck(
              requirement = dep,
              status =
                if (satisfied) SkillDependencyResolutionStatus.SATISFIED
                else if (dep.optional) SkillDependencyResolutionStatus.OPTIONAL_MISSING
                else SkillDependencyResolutionStatus.MISSING,
              explanation =
                if (satisfied) "Model '$modelId' supports ${dep.name}."
                else "Model '$modelId' lacks capability '${dep.name}'.",
            )
          }

          SkillDependencyKind.PLATFORM -> {
            val pText =
              listOfNotNull(
                projectConfig?.framework?.displayName,
                projectConfig?.type?.displayName,
                projectConfig?.runtime,
              ).joinToString(" ").lowercase()
            val matched =
              pText.isBlank() ||
                dep.name.lowercase() in pText ||
                dep.name.equals("any", ignoreCase = true) ||
                dep.name.equals("cross-platform", ignoreCase = true)
            SkillDependencyCheck(
              requirement = dep,
              status =
                if (matched) SkillDependencyResolutionStatus.SATISFIED
                else SkillDependencyResolutionStatus.DEGRADED,
              explanation =
                if (matched) "Compatible with project platform '${projectConfig?.framework?.displayName ?: "Active"}'."
                else "Skill targets '${dep.name}', while project uses '${projectConfig?.framework?.displayName ?: "unknown"}'.",
            )
          }

          SkillDependencyKind.PACKAGE,
          SkillDependencyKind.SOFTWARE,
          SkillDependencyKind.PERMISSION ->
            SkillDependencyCheck(
              requirement = dep,
              status =
                if (dep.optional) SkillDependencyResolutionStatus.OPTIONAL_MISSING
                else SkillDependencyResolutionStatus.DEGRADED,
              explanation =
                "${dep.kind.label} '${dep.name}' declared; verify availability in target project/build runner.",
            )
        }
      checks += check
    }

    if (skill.hasScripts) {
      notes += "Contains ${skill.resources.count { it.folder.name == "SCRIPTS" }} script(s): script execution always requires explicit user approval and is not supported natively by raw LLM endpoints without Oasis approval."
    }

    val missingRequired =
      checks.count {
        !it.requirement.optional &&
          (it.status == SkillDependencyResolutionStatus.MISSING || it.status == SkillDependencyResolutionStatus.BLOCKED_BY_POLICY)
      }
    val missingOptional =
      checks.count {
        it.status == SkillDependencyResolutionStatus.OPTIONAL_MISSING ||
          (it.requirement.optional && it.status == SkillDependencyResolutionStatus.MISSING)
      }

    return SkillCompatibilityReport(
      mode = mode,
      providerName = providerName,
      modelId = modelId,
      nativeSupported = false, // Honest: external chat/messages APIs do not natively host Oasis local agent-skill bundles; Oasis adapts them
      toolCallingAvailable = toolCallingAvailable,
      scriptExecutionSupported = skill.hasScripts,
      dependencyChecks = checks,
      missingRequiredCount = missingRequired,
      missingOptionalCount = missingOptional,
      notes = notes,
    )
  }

  private fun parseCsvList(raw: String?): List<String> =
    raw.orEmpty()
      .split(',', ';', '|')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()
}
