package com.example.domain.model

/**
 * Open Agent Skills Standard (https://agentskills.io/) + Oasis Corp Universal Skills Engine domain models.
 *
 * Design invariants:
 * - Standard portable fields (`name`, `description`, `license`, `compatibility`, `metadata`, `allowed-tools`)
 *   and standard directory layout (`SKILL.md`, `scripts/`, `references/`, `assets/`) remain 100% portable.
 * - Oasis-internal metadata (trust level, source origin, update tracking, scopes, version history)
 *   is stored separately in Room/internal storage without mutating exported skill packages.
 * - Cross-provider adaptation distinguishes NATIVE vs OASIS_MANAGED vs UNSUPPORTED honestly.
 */

enum class SkillTrustLevel(
  val label: String,
  val description: String,
  val requiresElevatedReview: Boolean,
) {
  VERIFIED(
    label = "Verified",
    description = "Verified publisher provenance and clean inspection.",
    requiresElevatedReview = false,
  ),
  KNOWN_PUBLISHER(
    label = "Known Publisher",
    description = "Imported from an explicitly recognized or signed publisher repository.",
    requiresElevatedReview = false,
  ),
  USER_CREATED(
    label = "User Created",
    description = "Authored or forked locally inside Oasis Studio.",
    requiresElevatedReview = false,
  ),
  COMMUNITY(
    label = "Community",
    description = "Community-shared skill from a public repository or registry.",
    requiresElevatedReview = true,
  ),
  UNKNOWN_UNVERIFIED(
    label = "Unknown / Unverified",
    description = "Unverified origin; review instructions, references, and scripts carefully before enabling.",
    requiresElevatedReview = true,
  ),
}

enum class SkillSourceType(val label: String) {
  GIT_REPOSITORY("Git Repository"),
  LOCAL_DIRECTORY("Local Directory"),
  ZIP_ARCHIVE("ZIP / Skill Package"),
  REGISTRY_CATALOG("Compatible Registry"),
  USER_STUDIO("Oasis Studio"),
  FORKED_COPY("Personal Fork"),
}

enum class SkillResourceFolder(val folderName: String, val label: String) {
  ROOT("", "Root Files"),
  SCRIPTS("scripts", "scripts/"),
  REFERENCES("references", "references/"),
  ASSETS("assets", "assets/"),
}

enum class SkillCompatibilityMode(
  val label: String,
  val shortLabel: String,
) {
  NATIVE(
    label = "Native Provider Skill Support",
    shortLabel = "Native",
  ),
  OASIS_MANAGED(
    label = "Oasis-Managed Progressive Disclosure",
    shortLabel = "Oasis-Managed",
  ),
  UNSUPPORTED(
    label = "Unsupported Capability",
    shortLabel = "Unsupported",
  ),
}

enum class SkillAssignmentScope(val label: String) {
  GLOBAL("Global"),
  PROJECT("Project"),
  TEAM("Team Shared"),
  TEAM_MEMBER("Member Specific"),
}

enum class SkillSecuritySeverity(val label: String) {
  INFO("Info"),
  WARNING("Warning"),
  HIGH("High Risk"),
  CRITICAL("Critical"),
}

enum class SkillDependencyKind(val label: String) {
  SOFTWARE("Software / CLI"),
  PACKAGE("Package / SDK"),
  TOOL("Workspace Tool"),
  MCP_SERVER("MCP Server / Integration"),
  MCP_TOOL("MCP Tool"),
  MODEL_CAPABILITY("Model Capability"),
  PLATFORM("Platform / Runtime"),
  PERMISSION("Oasis Permission"),
}

enum class SkillDependencyResolutionStatus(val label: String) {
  SATISFIED("Satisfied"),
  MISSING("Missing"),
  OPTIONAL_MISSING("Optional Missing"),
  BLOCKED_BY_POLICY("Blocked by Policy"),
  DEGRADED("Partial / Degraded"),
}

enum class SkillActivationStatus(val label: String) {
  DISCOVERED_METADATA_ONLY("Metadata Exposed"),
  ACTIVATED("Activated"),
  PARTIALLY_COMPATIBLE("Partially Compatible"),
  SKIPPED_CONFLICT("Skipped (Conflict/Policy)"),
  SKIPPED_BUDGET("Skipped (Context Budget)"),
  BLOCKED_SECURITY("Blocked (Security)"),
  FAILED("Failed"),
}

data class SkillFrontmatter(
  val name: String,
  val description: String,
  val license: String? = null,
  val compatibility: String? = null,
  val metadata: Map<String, String> = emptyMap(),
  val allowedTools: List<String> = emptyList(),
  val extraFields: Map<String, String> = emptyMap(),
) {
  val author: String?
    get() =
      metadata["author"]
        ?: metadata["Author"]
        ?: extraFields["author"]

  val version: String?
    get() =
      metadata["version"]
        ?: metadata["Version"]
        ?: extraFields["version"]

  val categories: List<String>
    get() {
      val raw =
        listOfNotNull(
          metadata["category"],
          metadata["categories"],
          metadata["tags"],
          metadata["domain"],
          extraFields["category"],
          extraFields["tags"],
        ).joinToString(",")
      return raw
        .split(',', ';', '|')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
    }
}

data class SkillResourceFile(
  val relativePath: String,
  val folder: SkillResourceFolder,
  val sizeBytes: Long,
  val isText: Boolean,
  val contentPreview: String? = null,
  val sha256: String = "",
)

data class ParsedSkillPackage(
  val directoryName: String,
  val frontmatter: SkillFrontmatter,
  val instructionsMarkdown: String,
  val rawSkillMd: String,
  val resources: List<SkillResourceFile> = emptyList(),
  val validationErrors: List<String> = emptyList(),
  val validationWarnings: List<String> = emptyList(),
) {
  val isValid: Boolean get() = validationErrors.isEmpty()
  val scriptFiles: List<SkillResourceFile>
    get() = resources.filter { it.folder == SkillResourceFolder.SCRIPTS }
  val referenceFiles: List<SkillResourceFile>
    get() = resources.filter { it.folder == SkillResourceFolder.REFERENCES }
  val assetFiles: List<SkillResourceFile>
    get() = resources.filter { it.folder == SkillResourceFolder.ASSETS }
}

data class SkillSecurityFinding(
  val severity: SkillSecuritySeverity,
  val category: String,
  val filePath: String,
  val summary: String,
  val detail: String,
)

data class SkillSecurityInspection(
  val inspectedAtEpochMs: Long,
  val trustLevel: SkillTrustLevel,
  val containsScripts: Boolean,
  val scriptCount: Int,
  val unexpectedFileTypes: List<String> = emptyList(),
  val referencedUrls: List<String> = emptyList(),
  val requestedPermissions: List<String> = emptyList(),
  val findings: List<SkillSecurityFinding> = emptyList(),
  val hasBlockingRisk: Boolean = false,
  val summary: String = "",
) {
  val highestSeverity: SkillSecuritySeverity
    get() =
      findings.maxByOrNull {
        when (it.severity) {
          SkillSecuritySeverity.INFO -> 0
          SkillSecuritySeverity.WARNING -> 1
          SkillSecuritySeverity.HIGH -> 2
          SkillSecuritySeverity.CRITICAL -> 3
        }
      }?.severity ?: SkillSecuritySeverity.INFO
}

data class SkillDependencyRequirement(
  val id: String,
  val kind: SkillDependencyKind,
  val name: String,
  val optional: Boolean = false,
  val detail: String = "",
)

data class SkillDependencyCheck(
  val requirement: SkillDependencyRequirement,
  val status: SkillDependencyResolutionStatus,
  val explanation: String,
)

data class SkillCompatibilityReport(
  val mode: SkillCompatibilityMode,
  val providerName: String,
  val modelId: String,
  val nativeSupported: Boolean,
  val toolCallingAvailable: Boolean,
  val scriptExecutionSupported: Boolean,
  val dependencyChecks: List<SkillDependencyCheck> = emptyList(),
  val missingRequiredCount: Int = 0,
  val missingOptionalCount: Int = 0,
  val notes: List<String> = emptyList(),
) {
  val isUsableWithDegradation: Boolean
    get() = mode != SkillCompatibilityMode.UNSUPPORTED && missingRequiredCount == 0
}

data class SkillSourceInfo(
  val sourceType: SkillSourceType,
  val location: String = "",
  val repositoryBranch: String? = null,
  val repositorySubpath: String? = null,
  val commitHash: String? = null,
  val registryUrl: String? = null,
  val publisherName: String? = null,
  val forkedFromSkillId: String? = null,
  val forkedFromSkillName: String? = null,
)

data class SkillDiffSummary(
  val previousVersion: String,
  val nextVersion: String,
  val instructionsChanged: Boolean,
  val addedFiles: List<String> = emptyList(),
  val modifiedFiles: List<String> = emptyList(),
  val removedFiles: List<String> = emptyList(),
  val newScriptsAdded: List<String> = emptyList(),
  val newDependenciesAdded: List<String> = emptyList(),
  val diffLines: List<DiffLine> = emptyList(),
  val securityDeltaNote: String = "",
)

data class SkillVersionRecord(
  val versionId: String,
  val skillId: String,
  val versionLabel: String,
  val commitHash: String? = null,
  val contentHash: String,
  val storagePath: String,
  val releaseNotes: String = "",
  val createdAtEpochMs: Long,
)

data class InstalledSkill(
  val id: String,
  val slug: String,
  val frontmatter: SkillFrontmatter,
  val instructionsMarkdown: String,
  val rawSkillMd: String,
  val resources: List<SkillResourceFile> = emptyList(),
  val categories: List<String> = emptyList(),
  val dependencies: List<SkillDependencyRequirement> = emptyList(),
  val securityInspection: SkillSecurityInspection,
  val sourceInfo: SkillSourceInfo,
  val enabled: Boolean = true,
  val isGlobalDefault: Boolean = false,
  val isUserModified: Boolean = false,
  val activeVersionId: String,
  val versionLabel: String,
  val contentHash: String,
  val storagePath: String,
  val pendingUpdateVersion: String? = null,
  val pendingUpdateSummary: String? = null,
  val metadataTokenEstimate: Int = 0,
  val fullInstructionTokenEstimate: Int = 0,
  val installedAtEpochMs: Long,
  val updatedAtEpochMs: Long,
) {
  val displayName: String get() = frontmatter.name
  val description: String get() = frontmatter.description
  val author: String? get() = frontmatter.author ?: sourceInfo.publisherName
  val license: String? get() = frontmatter.license
  val trustLevel: SkillTrustLevel get() = securityInspection.trustLevel
  val hasUpdateAvailable: Boolean get() = !pendingUpdateVersion.isNullOrBlank()
  val hasScripts: Boolean get() = resources.any { it.folder == SkillResourceFolder.SCRIPTS }
}

data class SkillAssignment(
  val id: String,
  val skillId: String,
  val scope: SkillAssignmentScope,
  val targetId: String,
  val priority: Int = 0,
  val enabled: Boolean = true,
  val autoActivate: Boolean = true,
  val note: String = "",
  val assignedAtEpochMs: Long,
)

data class DiscoveredRepoSkillCandidate(
  val candidateId: String,
  val directoryName: String,
  val relativeSubpath: String,
  val parsedPackage: ParsedSkillPackage,
  val securityInspection: SkillSecurityInspection,
  val dependencies: List<SkillDependencyRequirement> = emptyList(),
  val sourceInfo: SkillSourceInfo,
  val alreadyInstalledSkillId: String? = null,
)

data class SkillRegistryCatalogEntry(
  val id: String,
  val name: String,
  val description: String,
  val author: String? = null,
  val version: String? = null,
  val license: String? = null,
  val categories: List<String> = emptyList(),
  val trustLevel: SkillTrustLevel = SkillTrustLevel.COMMUNITY,
  val sourceUrl: String,
  val subpath: String? = null,
  val registryName: String = "",
)

data class SkillActivationRecord(
  val skillId: String,
  val skillSlug: String,
  val scope: SkillAssignmentScope,
  val status: SkillActivationStatus,
  val compatibilityMode: SkillCompatibilityMode,
  val reason: String,
  val loadedResources: List<String> = emptyList(),
  val missingDependencies: List<String> = emptyList(),
  val conflictNote: String? = null,
  val tokensUsed: Int = 0,
)

data class SkillExecutionHistoryEntry(
  val id: String,
  val timestampEpochMs: Long,
  val projectId: String? = null,
  val teamSessionId: String? = null,
  val agentId: String,
  val agentLabel: String,
  val modelId: String,
  val providerName: String,
  val taskSummary: String,
  val skillId: String,
  val skillSlug: String,
  val status: SkillActivationStatus,
  val compatibilityMode: SkillCompatibilityMode,
  val selectionReason: String,
  val loadedResources: List<String> = emptyList(),
  val missingDependencies: List<String> = emptyList(),
  val mcpToolsUsed: List<String> = emptyList(),
  val skippedOrFailureReason: String? = null,
  val tokensInjected: Int = 0,
)

data class SkillProgressiveContextPlan(
  val metadataCatalogText: String = "",
  val activeInstructionsText: String = "",
  val metadataTokens: Int = 0,
  val activeInstructionsTokens: Int = 0,
  val activations: List<SkillActivationRecord> = emptyList(),
  val conflictWarnings: List<String> = emptyList(),
  val scriptExecutionNotices: List<String> = emptyList(),
  val budgetSkippedSkills: List<String> = emptyList(),
  val exposedCatalogSkillIds: Set<String> = emptySet(),
  val activatedSkillIds: Set<String> = emptySet(),
  val activeCompatibilitySummary: String = "",
)
