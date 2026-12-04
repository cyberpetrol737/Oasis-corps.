package com.example.data.skills

import android.content.Context
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.SkillRepository
import com.example.data.workspace.ConservativeTokenizer
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.InstalledSkill
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.SkillDiffSummary
import com.example.domain.model.SkillFrontmatter
import com.example.domain.model.SkillSourceInfo
import com.example.domain.model.SkillSourceType
import com.example.domain.model.SkillVersionRecord
import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Coordinates the full persistent lifecycle of Agent Skills inside Oasis Corp:
 * - Validation & pre-install inspection
 * - Atomic installation preventing accidental overwrites
 * - Update checking + diff preview before accepting updates
 * - Version snapshots & rollback
 * - Enable / Disable toggles
 * - Duplicate / Personal Fork creation
 * - Studio editing & new skill authoring
 * - Scoped assignments (Global, Project, Team, Team Member)
 * - Portable directory & ZIP export
 */
class SkillLifecycleManager(
  val repository: SkillRepository,
  val storage: SkillArtifactStorage,
  val sourceAdapters: SkillSourceAdapterRegistry,
  private val auditLogger: SecurityAuditLogger? = null,
) {
  constructor(
    appContext: Context,
    repository: SkillRepository,
    auditLogger: SecurityAuditLogger? = null,
  ) : this(
    repository = repository,
    storage = SkillArtifactStorage(appContext),
    sourceAdapters =
      SkillSourceAdapterRegistry(
        gitAdapter = GitRepositorySkillAdapter(appContext),
        zipAdapter = ZipArchiveSkillAdapter(SkillArtifactStorage(appContext)),
        localDirAdapter = LocalDirectorySkillAdapter(appContext),
      ),
    auditLogger = auditLogger,
  )

  fun observeInstalledSkills(): Flow<List<InstalledSkill>> = repository.observeInstalledSkills()

  fun observeAssignments(): Flow<List<SkillAssignment>> = repository.observeAllAssignments()

  fun observeExecutionHistory() = repository.observeExecutionHistory()

  fun observeVersionsForSkill(skillId: String): Flow<List<SkillVersionRecord>> =
    repository.observeVersionsForSkill(skillId)

  suspend fun installInspectedCandidate(
    candidatePkg: InspectedSkillCandidatePackage,
    enableImmediately: Boolean = true,
    isGlobalDefault: Boolean = false,
    allowOverwrite: Boolean = false,
    explicitTrustOverride: com.example.domain.model.SkillTrustLevel? = null,
  ): ProjectOperationResult<InstalledSkill> =
    withContext(Dispatchers.IO) {
      val parsed = candidatePkg.candidate.parsedPackage
      if (!parsed.isValid) {
        return@withContext ProjectOperationResult.Error(
          parsed.validationErrors.joinToString(" ")
        )
      }

      val slug = parsed.frontmatter.name
      val existingBySlug = repository.getSkillBySlug(slug)
      if (existingBySlug != null && !allowOverwrite) {
        return@withContext ProjectOperationResult.Error(
          "Skill '$slug' is already installed (${existingBySlug.versionLabel}). Use Update, Reinstall, or Fork a personal copy instead of overwriting."
        )
      }

      val now = System.currentTimeMillis()
      val skillId = existingBySlug?.id ?: "skill_${UUID.randomUUID().toString().replace("-", "").take(12)}"
      val versionId = "ver_${UUID.randomUUID().toString().replace("-", "").take(10)}"
      val contentHash = SkillArtifactStorage.computePackageHash(candidatePkg.rawFiles)
      val currentDir = storage.writeSkillSnapshot(skillId, versionId, candidatePkg.rawFiles)

      val inspection =
        SkillSecurityInspector.inspectPackage(
          parsed = parsed,
          files = candidatePkg.rawFiles,
          sourceInfo = candidatePkg.candidate.sourceInfo,
          explicitRegistryTrust = explicitTrustOverride,
          nowEpochMs = now,
        )

      val versionLabel =
        parsed.frontmatter.version
          ?: candidatePkg.candidate.sourceInfo.commitHash?.take(7)
          ?: if (existingBySlug != null) "reinstall-${now % 10_000}" else "1.0.0"

      val metadataTokens =
        ConservativeTokenizer.estimateTokens("${parsed.frontmatter.name}: ${parsed.frontmatter.description}") + 12
      val instructionTokens = ConservativeTokenizer.estimateTokens(parsed.rawSkillMd)

      val installed =
        InstalledSkill(
          id = skillId,
          slug = slug,
          frontmatter = parsed.frontmatter,
          instructionsMarkdown = parsed.instructionsMarkdown,
          rawSkillMd = parsed.rawSkillMd,
          resources = parsed.resources,
          categories = parsed.frontmatter.categories,
          dependencies = candidatePkg.candidate.dependencies,
          securityInspection = inspection,
          sourceInfo = candidatePkg.candidate.sourceInfo,
          enabled = enableImmediately,
          isGlobalDefault = isGlobalDefault || (existingBySlug?.isGlobalDefault == true),
          isUserModified = existingBySlug?.isUserModified ?: false,
          activeVersionId = versionId,
          versionLabel = versionLabel,
          contentHash = contentHash,
          storagePath = currentDir.name,
          pendingUpdateVersion = null,
          pendingUpdateSummary = null,
          metadataTokenEstimate = metadataTokens,
          fullInstructionTokenEstimate = instructionTokens,
          installedAtEpochMs = existingBySlug?.installedAtEpochMs ?: now,
          updatedAtEpochMs = now,
        )

      val versionRecord =
        SkillVersionRecord(
          versionId = versionId,
          skillId = skillId,
          versionLabel = versionLabel,
          commitHash = candidatePkg.candidate.sourceInfo.commitHash,
          contentHash = contentHash,
          storagePath = "versions/$versionId",
          releaseNotes =
            if (existingBySlug != null) "Reinstalled / updated from ${candidatePkg.candidate.sourceInfo.sourceType.label}"
            else "Initial installation from ${candidatePkg.candidate.sourceInfo.sourceType.label}",
          createdAtEpochMs = now,
        )

      repository.saveSkillWithVersion(installed, versionRecord)

      if (isGlobalDefault) {
        assignSkill(
          skillId = skillId,
          scope = SkillAssignmentScope.GLOBAL,
          targetId = "global",
          note = "Global skill assignment",
        )
      }

      auditLogger?.logEvent(
        eventType = if (existingBySlug != null) SecurityAuditEventType.SKILL_UPDATED else SecurityAuditEventType.SKILL_INSTALLED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        summary = "${if (existingBySlug != null) "Updated" else "Installed"} Agent Skill '$slug' ($versionLabel)",
        details = "Source=${candidatePkg.candidate.sourceInfo.sourceType.label}; Trust=${inspection.trustLevel.label}; Scripts=${inspection.scriptCount}",
      )

      ProjectOperationResult.Success(installed)
    }

  suspend fun createOrUpdateStudioSkill(
    existingSkillId: String? = null,
    slugInput: String,
    frontmatter: SkillFrontmatter,
    instructionsMarkdown: String,
    supportingTextFiles: Map<String, String> = emptyMap(),
    isGlobalDefault: Boolean = false,
  ): ProjectOperationResult<InstalledSkill> =
    withContext(Dispatchers.IO) {
      val cleanSlug = AgentSkillStandardParser.sanitizeSlug(slugInput.ifBlank { frontmatter.name })
      val normalizedFrontmatter = frontmatter.copy(name = cleanSlug)
      val renderedMd = AgentSkillStandardParser.renderSkillMd(normalizedFrontmatter, instructionsMarkdown)
      val files = linkedMapOf<String, ByteArray>("SKILL.md" to renderedMd.toByteArray(Charsets.UTF_8))

      supportingTextFiles.forEach { (relPath, body) ->
        val cleanRel = relPath.trim().trimStart('/')
        if (cleanRel.isNotEmpty() && cleanRel != "SKILL.md") {
          files[cleanRel] = body.toByteArray(Charsets.UTF_8)
        }
      }

      // Preserve non-text assets if editing an existing skill
      val existing = existingSkillId?.let { repository.getSkillById(it) }
      if (existing != null) {
        val currentOnDisk = storage.readFileMapFromDirectory(storage.currentPackageDirectory(existing.id))
        currentOnDisk.forEach { (rel, bytes) ->
          if (!files.containsKey(rel) && !SkillArtifactStorage.isProbablyText(rel, bytes)) {
            files[rel] = bytes
          }
        }
      }

      val parsed =
        AgentSkillStandardParser.parseSkillPackage(
          directoryName = cleanSlug,
          files = files,
          enforceDirectoryMatch = true,
        )
      if (!parsed.isValid) {
        return@withContext ProjectOperationResult.Error(parsed.validationErrors.joinToString(" "))
      }

      if (existing == null && repository.getSkillBySlug(cleanSlug) != null) {
        return@withContext ProjectOperationResult.Error(
          "Another installed skill already uses slug '$cleanSlug'. Choose a distinct skill name or fork it."
        )
      }

      val now = System.currentTimeMillis()
      val skillId = existing?.id ?: "skill_${UUID.randomUUID().toString().replace("-", "").take(12)}"
      val versionId = "ver_${UUID.randomUUID().toString().replace("-", "").take(10)}"
      val versionLabel =
        normalizedFrontmatter.version
          ?: existing?.versionLabel?.let { prev -> incrementPatchVersion(prev) }
          ?: "1.0.0"

      val contentHash = SkillArtifactStorage.computePackageHash(files)
      val currentDir = storage.writeSkillSnapshot(skillId, versionId, files)

      val srcInfo =
        existing?.sourceInfo ?: SkillSourceInfo(
          sourceType = SkillSourceType.USER_STUDIO,
          location = "Oasis Studio",
          publisherName = "Local User",
        )
      val security =
        SkillSecurityInspector.inspectPackage(
          parsed = parsed,
          files = files,
          sourceInfo = srcInfo,
          nowEpochMs = now,
        )
      val deps = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter)
      val updatedSkill =
        InstalledSkill(
          id = skillId,
          slug = cleanSlug,
          frontmatter = parsed.frontmatter,
          instructionsMarkdown = parsed.instructionsMarkdown,
          rawSkillMd = parsed.rawSkillMd,
          resources = parsed.resources,
          categories = parsed.frontmatter.categories,
          dependencies = deps,
          securityInspection = security,
          sourceInfo = srcInfo,
          enabled = existing?.enabled ?: true,
          isGlobalDefault = isGlobalDefault || (existing?.isGlobalDefault == true),
          isUserModified = existing != null,
          activeVersionId = versionId,
          versionLabel = versionLabel,
          contentHash = contentHash,
          storagePath = currentDir.name,
          metadataTokenEstimate =
            ConservativeTokenizer.estimateTokens("${parsed.frontmatter.name}: ${parsed.frontmatter.description}") + 12,
          fullInstructionTokenEstimate = ConservativeTokenizer.estimateTokens(parsed.rawSkillMd),
          installedAtEpochMs = existing?.installedAtEpochMs ?: now,
          updatedAtEpochMs = now,
        )
      val versionRec =
        SkillVersionRecord(
          versionId = versionId,
          skillId = skillId,
          versionLabel = versionLabel,
          commitHash = null,
          contentHash = contentHash,
          storagePath = "versions/$versionId",
          releaseNotes = if (existing == null) "Created in Oasis Skill Studio" else "Edited in Oasis Skill Studio",
          createdAtEpochMs = now,
        )

      repository.saveSkillWithVersion(updatedSkill, versionRec)
      if (isGlobalDefault) {
        assignSkill(skillId, SkillAssignmentScope.GLOBAL, "global")
      }
      auditLogger?.logEvent(
        eventType = if (existing == null) SecurityAuditEventType.SKILL_INSTALLED else SecurityAuditEventType.SKILL_UPDATED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        summary = "${if (existing == null) "Created" else "Updated"} skill '$cleanSlug' in Studio ($versionLabel)",
      )
      ProjectOperationResult.Success(updatedSkill)
    }

  suspend fun previewUpdateFromSource(
    skillId: String,
    candidatePkg: InspectedSkillCandidatePackage,
  ): ProjectOperationResult<SkillDiffSummary> =
    withContext(Dispatchers.IO) {
      val installed =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      val existingFiles = storage.readFileMapFromDirectory(storage.currentPackageDirectory(skillId))
      val diff =
        SkillSecurityInspector.computeUpdateDiff(
          installed = installed,
          existingFiles = existingFiles,
          candidateParsed = candidatePkg.candidate.parsedPackage,
          candidateFiles = candidatePkg.rawFiles,
          candidateDependencies = candidatePkg.candidate.dependencies,
        )
      val nextVer = candidatePkg.candidate.parsedPackage.frontmatter.version
        ?: candidatePkg.candidate.sourceInfo.commitHash?.take(7)
        ?: "update"
      if (diff.instructionsChanged || diff.addedFiles.isNotEmpty() || diff.modifiedFiles.isNotEmpty() || diff.removedFiles.isNotEmpty()) {
        repository.saveSkill(
          installed.copy(
            pendingUpdateVersion = nextVer,
            pendingUpdateSummary = "${diff.addedFiles.size} added, ${diff.modifiedFiles.size} modified, ${diff.removedFiles.size} removed",
          )
        )
      }
      ProjectOperationResult.Success(diff)
    }

  suspend fun checkRemoteGitUpdate(
    skillId: String,
  ): ProjectOperationResult<Pair<InspectedSkillCandidatePackage, SkillDiffSummary>?> =
    withContext(Dispatchers.IO) {
      val skill =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      if (skill.sourceInfo.sourceType != SkillSourceType.GIT_REPOSITORY || skill.sourceInfo.location.isBlank()) {
        return@withContext ProjectOperationResult.Error(
          "Remote update check is only available for skills installed from a Git repository."
        )
      }
      val inspectRes =
        sourceAdapters.gitAdapter.inspectGitRepository(
          repoUrl = skill.sourceInfo.location,
          branch = skill.sourceInfo.repositoryBranch,
          subpathFilter = skill.sourceInfo.repositorySubpath,
        )
      val candidates =
        when (inspectRes) {
          is ProjectOperationResult.Success -> inspectRes.data
          is ProjectOperationResult.Error -> return@withContext inspectRes
        }
      val matched =
        candidates.firstOrNull {
          it.candidate.parsedPackage.frontmatter.name == skill.slug ||
            it.candidate.relativeSubpath == (skill.sourceInfo.repositorySubpath ?: "")
        } ?: return@withContext ProjectOperationResult.Error("Could not locate '${skill.slug}' in remote repository.")

      val newHash = SkillArtifactStorage.computePackageHash(matched.rawFiles)
      if (newHash == skill.contentHash) {
        return@withContext ProjectOperationResult.Success(null)
      }
      val diffRes = previewUpdateFromSource(skillId, matched)
      when (diffRes) {
        is ProjectOperationResult.Success -> ProjectOperationResult.Success(matched to diffRes.data)
        is ProjectOperationResult.Error -> diffRes
      }
    }

  suspend fun applyPendingOrCandidateUpdate(
    skillId: String,
    candidatePkg: InspectedSkillCandidatePackage,
  ): ProjectOperationResult<InstalledSkill> =
    installInspectedCandidate(
      candidatePkg = candidatePkg,
      enableImmediately = repository.getSkillById(skillId)?.enabled ?: true,
      isGlobalDefault = repository.getSkillById(skillId)?.isGlobalDefault ?: false,
      allowOverwrite = true,
    )

  suspend fun rollbackToVersion(
    skillId: String,
    versionId: String,
  ): ProjectOperationResult<InstalledSkill> =
    withContext(Dispatchers.IO) {
      val skill =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      val version =
        repository.getVersionById(versionId)
          ?: return@withContext ProjectOperationResult.Error("Version snapshot not found.")
      if (version.skillId != skillId) {
        return@withContext ProjectOperationResult.Error("Version does not belong to this skill.")
      }
      val restoredDir =
        storage.restoreVersionToCurrent(skillId, versionId).getOrElse { err ->
          return@withContext ProjectOperationResult.Error(err.message ?: "Rollback failed.")
        }
      val restoredFiles = storage.readFileMapFromDirectory(restoredDir)
      val parsed =
        AgentSkillStandardParser.parseSkillPackage(
          directoryName = skill.slug,
          files = restoredFiles,
          enforceDirectoryMatch = false,
        )
      if (!parsed.isValid) {
        return@withContext ProjectOperationResult.Error("Rolled-back snapshot is invalid: ${parsed.validationErrors.joinToString()}")
      }
      val now = System.currentTimeMillis()
      val updated =
        skill.copy(
          frontmatter = parsed.frontmatter,
          instructionsMarkdown = parsed.instructionsMarkdown,
          rawSkillMd = parsed.rawSkillMd,
          resources = parsed.resources,
          categories = parsed.frontmatter.categories,
          dependencies = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter),
          securityInspection =
            SkillSecurityInspector.inspectPackage(
              parsed = parsed,
              files = restoredFiles,
              sourceInfo = skill.sourceInfo,
              nowEpochMs = now,
            ),
          activeVersionId = version.versionId,
          versionLabel = version.versionLabel,
          contentHash = version.contentHash,
          pendingUpdateVersion = null,
          pendingUpdateSummary = null,
          updatedAtEpochMs = now,
        )
      repository.saveSkill(updated)
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.SKILL_UPDATED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        summary = "Rolled back skill '${skill.slug}' to ${version.versionLabel}",
      )
      ProjectOperationResult.Success(updated)
    }

  suspend fun duplicateOrForkSkill(
    skillId: String,
    newSlugInput: String,
  ): ProjectOperationResult<InstalledSkill> =
    withContext(Dispatchers.IO) {
      val source =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Source skill not found.")
      val cleanSlug = AgentSkillStandardParser.sanitizeSlug(newSlugInput.ifBlank { "${source.slug}-custom" })
      if (repository.getSkillBySlug(cleanSlug) != null) {
        return@withContext ProjectOperationResult.Error("Slug '$cleanSlug' already exists.")
      }
      val sourceFiles = storage.readFileMapFromDirectory(storage.currentPackageDirectory(skillId)).toMutableMap()
      val forkedFrontmatter = source.frontmatter.copy(name = cleanSlug)
      val renderedMd = AgentSkillStandardParser.renderSkillMd(forkedFrontmatter, source.instructionsMarkdown)
      sourceFiles["SKILL.md"] = renderedMd.toByteArray(Charsets.UTF_8)

      val parsed = AgentSkillStandardParser.parseSkillPackage(cleanSlug, sourceFiles, enforceDirectoryMatch = true)
      val forkSource =
        SkillSourceInfo(
          sourceType = SkillSourceType.FORKED_COPY,
          location = "Forked from ${source.slug}",
          publisherName = "Local User",
          forkedFromSkillId = source.id,
          forkedFromSkillName = source.slug,
        )
      val inspection = SkillSecurityInspector.inspectPackage(parsed, sourceFiles, forkSource)
      val candidate =
        InspectedSkillCandidatePackage(
          candidate =
            com.example.domain.model.DiscoveredRepoSkillCandidate(
              candidateId = UUID.randomUUID().toString(),
              directoryName = cleanSlug,
              relativeSubpath = "",
              parsedPackage = parsed,
              securityInspection = inspection,
              dependencies = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter),
              sourceInfo = forkSource,
            ),
          rawFiles = sourceFiles,
        )
      installInspectedCandidate(candidatePkg = candidate, enableImmediately = true, allowOverwrite = false)
    }

  suspend fun setSkillEnabled(skillId: String, enabled: Boolean): ProjectOperationResult<InstalledSkill> =
    withContext(Dispatchers.IO) {
      val skill =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      val updated = skill.copy(enabled = enabled, updatedAtEpochMs = System.currentTimeMillis())
      repository.saveSkill(updated)
      ProjectOperationResult.Success(updated)
    }

  suspend fun uninstallSkill(skillId: String): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val existing = repository.getSkillById(skillId)
        ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      repository.deleteSkillById(skillId)
      storage.deleteSkillStorage(skillId)
      auditLogger?.logEvent(
        eventType = SecurityAuditEventType.SKILL_UNINSTALLED,
        outcome = AuditOutcome.COMPLETED,
        principal = CallerPrincipal.workspaceUser(),
        summary = "Uninstalled Agent Skill '${existing.slug}'",
      )
      ProjectOperationResult.Success(Unit)
    }

  suspend fun assignSkill(
    skillId: String,
    scope: SkillAssignmentScope,
    targetId: String,
    priority: Int = 0,
    note: String = "",
  ): ProjectOperationResult<SkillAssignment> =
    withContext(Dispatchers.IO) {
      val skill = repository.getSkillById(skillId)
        ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      val normalizedTarget =
        if (scope == SkillAssignmentScope.GLOBAL) "global"
        else targetId.trim().ifBlank { return@withContext ProjectOperationResult.Error("Target ID cannot be empty.") }
      val assignment =
        SkillAssignment(
          id = "asgn_${skillId}_${scope.name}_${normalizedTarget}".take(96),
          skillId = skillId,
          scope = scope,
          targetId = normalizedTarget,
          priority = priority,
          enabled = true,
          autoActivate = true,
          note = note,
          assignedAtEpochMs = System.currentTimeMillis(),
        )
      repository.saveAssignment(assignment)
      if (scope == SkillAssignmentScope.GLOBAL && !skill.isGlobalDefault) {
        repository.saveSkill(skill.copy(isGlobalDefault = true, updatedAtEpochMs = System.currentTimeMillis()))
      }
      ProjectOperationResult.Success(assignment)
    }

  suspend fun unassignSkill(
    skillId: String,
    scope: SkillAssignmentScope,
    targetId: String,
  ): ProjectOperationResult<Unit> =
    withContext(Dispatchers.IO) {
      val normalizedTarget = if (scope == SkillAssignmentScope.GLOBAL) "global" else targetId.trim()
      repository.deleteAssignmentByTuple(skillId, scope, normalizedTarget)
      if (scope == SkillAssignmentScope.GLOBAL) {
        repository.getSkillById(skillId)?.let { skill ->
          repository.saveSkill(skill.copy(isGlobalDefault = false, updatedAtEpochMs = System.currentTimeMillis()))
        }
      }
      ProjectOperationResult.Success(Unit)
    }

  fun readSkillFilesMap(skillId: String): Map<String, ByteArray> =
    storage.readFileMapFromDirectory(storage.currentPackageDirectory(skillId))

  fun exportSkillToZip(skillId: String, outputStream: OutputStream): ProjectOperationResult<Int> {
    val slug = storage.readFileMapFromDirectory(storage.currentPackageDirectory(skillId))["SKILL.md"]
      ?.toString(Charsets.UTF_8)
      ?.let { AgentSkillStandardParser.parseSkillMdText(it).frontmatter.name }
      ?: skillId
    return storage.exportSkillAsZip(skillId, slug, outputStream)
  }

  suspend fun exportSkillToDirectory(
    skillId: String,
    destinationParentDir: File,
  ): ProjectOperationResult<File> =
    withContext(Dispatchers.IO) {
      val skill =
        repository.getSkillById(skillId)
          ?: return@withContext ProjectOperationResult.Error("Skill not found.")
      storage.exportSkillToDirectory(skillId, skill.slug, destinationParentDir)
    }

  private fun incrementPatchVersion(current: String): String {
    val parts = current.trim().split('.')
    if (parts.size == 3) {
      val patch = parts[2].toIntOrNull()
      if (patch != null) {
        return "${parts[0]}.${parts[1]}.${patch + 1}"
      }
    }
    return "$current-rev"
  }
}
