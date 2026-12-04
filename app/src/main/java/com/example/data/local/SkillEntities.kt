package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.InstalledSkill
import com.example.domain.model.SkillActivationStatus
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.SkillCompatibilityMode
import com.example.domain.model.SkillDependencyKind
import com.example.domain.model.SkillDependencyRequirement
import com.example.domain.model.SkillExecutionHistoryEntry
import com.example.domain.model.SkillFrontmatter
import com.example.domain.model.SkillResourceFile
import com.example.domain.model.SkillResourceFolder
import com.example.domain.model.SkillSecurityFinding
import com.example.domain.model.SkillSecurityInspection
import com.example.domain.model.SkillSecuritySeverity
import com.example.domain.model.SkillSourceInfo
import com.example.domain.model.SkillSourceType
import com.example.domain.model.SkillTrustLevel
import com.example.domain.model.SkillVersionRecord
import org.json.JSONArray
import org.json.JSONObject

@Entity(
  tableName = "installed_skills",
  indices = [
    Index(value = ["slug"], unique = true),
    Index(value = ["updatedAtEpochMs"]),
  ],
)
data class InstalledSkillEntity(
  @PrimaryKey val id: String,
  val slug: String,
  val frontmatterJson: String,
  val instructionsMarkdown: String,
  val rawSkillMd: String,
  val resourcesJson: String,
  val categoriesJson: String,
  val dependenciesJson: String,
  val securityInspectionJson: String,
  val sourceInfoJson: String,
  val enabled: Boolean,
  val isGlobalDefault: Boolean,
  val isUserModified: Boolean,
  val activeVersionId: String,
  val versionLabel: String,
  val contentHash: String,
  val storagePath: String,
  val pendingUpdateVersion: String? = null,
  val pendingUpdateSummary: String? = null,
  val metadataTokenEstimate: Int,
  val fullInstructionTokenEstimate: Int,
  val installedAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "skill_versions",
  foreignKeys = [
    ForeignKey(
      entity = InstalledSkillEntity::class,
      parentColumns = ["id"],
      childColumns = ["skillId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["skillId", "createdAtEpochMs"]),
  ],
)
data class SkillVersionEntity(
  @PrimaryKey val versionId: String,
  val skillId: String,
  val versionLabel: String,
  val commitHash: String? = null,
  val contentHash: String,
  val storagePath: String,
  val releaseNotes: String,
  val createdAtEpochMs: Long,
)

@Entity(
  tableName = "skill_assignments",
  foreignKeys = [
    ForeignKey(
      entity = InstalledSkillEntity::class,
      parentColumns = ["id"],
      childColumns = ["skillId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["skillId"]),
    Index(value = ["scope", "targetId"]),
    Index(value = ["skillId", "scope", "targetId"], unique = true),
  ],
)
data class SkillAssignmentEntity(
  @PrimaryKey val id: String,
  val skillId: String,
  val scope: String,
  val targetId: String,
  val priority: Int,
  val enabled: Boolean,
  val autoActivate: Boolean,
  val note: String,
  val assignedAtEpochMs: Long,
)

@Entity(
  tableName = "skill_execution_history",
  indices = [
    Index(value = ["timestampEpochMs"]),
    Index(value = ["skillId", "timestampEpochMs"]),
    Index(value = ["projectId", "timestampEpochMs"]),
  ],
)
data class SkillExecutionHistoryEntity(
  @PrimaryKey val id: String,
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
  val status: String,
  val compatibilityMode: String,
  val selectionReason: String,
  val loadedResourcesJson: String,
  val missingDependenciesJson: String,
  val mcpToolsUsedJson: String,
  val skippedOrFailureReason: String? = null,
  val tokensInjected: Int,
)

internal object SkillEntityCodec {

  fun encodeStringMap(map: Map<String, String>): JSONObject =
    JSONObject().apply { map.forEach { (k, v) -> put(k, v) } }

  fun decodeStringMap(obj: JSONObject?): Map<String, String> {
    if (obj == null) return emptyMap()
    val out = linkedMapOf<String, String>()
    obj.keys().forEach { k -> out[k] = obj.optString(k) }
    return out
  }

  fun encodeStringList(items: List<String>): String = JSONArray(items).toString()

  fun decodeStringList(raw: String): List<String> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
    }.getOrDefault(emptyList())

  fun encodeFrontmatter(fm: SkillFrontmatter): String =
    JSONObject()
      .put("name", fm.name)
      .put("description", fm.description)
      .put("license", fm.license ?: JSONObject.NULL)
      .put("compatibility", fm.compatibility ?: JSONObject.NULL)
      .put("metadata", encodeStringMap(fm.metadata))
      .put("allowedTools", JSONArray(fm.allowedTools))
      .put("extraFields", encodeStringMap(fm.extraFields))
      .toString()

  fun decodeFrontmatter(raw: String): SkillFrontmatter =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      val toolsArr = obj.optJSONArray("allowedTools") ?: JSONArray()
      val tools = (0 until toolsArr.length()).mapNotNull { toolsArr.optString(it).takeIf { s -> s.isNotBlank() } }
      SkillFrontmatter(
        name = obj.optString("name"),
        description = obj.optString("description"),
        license = if (obj.isNull("license")) null else obj.optString("license").takeIf { it.isNotBlank() },
        compatibility = if (obj.isNull("compatibility")) null else obj.optString("compatibility").takeIf { it.isNotBlank() },
        metadata = decodeStringMap(obj.optJSONObject("metadata")),
        allowedTools = tools,
        extraFields = decodeStringMap(obj.optJSONObject("extraFields")),
      )
    }.getOrDefault(SkillFrontmatter(name = "invalid-skill", description = ""))

  fun encodeResources(items: List<SkillResourceFile>): String {
    val arr = JSONArray()
    items.forEach { r ->
      arr.put(
        JSONObject()
          .put("relativePath", r.relativePath)
          .put("folder", r.folder.name)
          .put("sizeBytes", r.sizeBytes)
          .put("isText", r.isText)
          .put("contentPreview", r.contentPreview ?: JSONObject.NULL)
          .put("sha256", r.sha256)
      )
    }
    return arr.toString()
  }

  fun decodeResources(raw: String): List<SkillResourceFile> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      (0 until arr.length()).mapNotNull { idx ->
        val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
        SkillResourceFile(
          relativePath = obj.optString("relativePath"),
          folder = runCatching { SkillResourceFolder.valueOf(obj.optString("folder")) }.getOrDefault(SkillResourceFolder.ROOT),
          sizeBytes = obj.optLong("sizeBytes", 0L),
          isText = obj.optBoolean("isText", true),
          contentPreview = if (obj.isNull("contentPreview")) null else obj.optString("contentPreview"),
          sha256 = obj.optString("sha256"),
        )
      }
    }.getOrDefault(emptyList())

  fun encodeDependencies(items: List<SkillDependencyRequirement>): String {
    val arr = JSONArray()
    items.forEach { d ->
      arr.put(
        JSONObject()
          .put("id", d.id)
          .put("kind", d.kind.name)
          .put("name", d.name)
          .put("optional", d.optional)
          .put("detail", d.detail)
      )
    }
    return arr.toString()
  }

  fun decodeDependencies(raw: String): List<SkillDependencyRequirement> =
    runCatching {
      val arr = JSONArray(raw.ifBlank { "[]" })
      (0 until arr.length()).mapNotNull { idx ->
        val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
        SkillDependencyRequirement(
          id = obj.optString("id"),
          kind = runCatching { SkillDependencyKind.valueOf(obj.optString("kind")) }.getOrDefault(SkillDependencyKind.TOOL),
          name = obj.optString("name"),
          optional = obj.optBoolean("optional", false),
          detail = obj.optString("detail"),
        )
      }
    }.getOrDefault(emptyList())

  fun encodeSecurityInspection(s: SkillSecurityInspection): String {
    val fArr = JSONArray()
    s.findings.forEach { f ->
      fArr.put(
        JSONObject()
          .put("severity", f.severity.name)
          .put("category", f.category)
          .put("filePath", f.filePath)
          .put("summary", f.summary)
          .put("detail", f.detail)
      )
    }
    return JSONObject()
      .put("inspectedAtEpochMs", s.inspectedAtEpochMs)
      .put("trustLevel", s.trustLevel.name)
      .put("containsScripts", s.containsScripts)
      .put("scriptCount", s.scriptCount)
      .put("unexpectedFileTypes", JSONArray(s.unexpectedFileTypes))
      .put("referencedUrls", JSONArray(s.referencedUrls))
      .put("requestedPermissions", JSONArray(s.requestedPermissions))
      .put("findings", fArr)
      .put("hasBlockingRisk", s.hasBlockingRisk)
      .put("summary", s.summary)
      .toString()
  }

  fun decodeSecurityInspection(raw: String): SkillSecurityInspection =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      val fArr = obj.optJSONArray("findings") ?: JSONArray()
      val findings =
        (0 until fArr.length()).mapNotNull { idx ->
          val fo = fArr.optJSONObject(idx) ?: return@mapNotNull null
          SkillSecurityFinding(
            severity = runCatching { SkillSecuritySeverity.valueOf(fo.optString("severity")) }.getOrDefault(SkillSecuritySeverity.INFO),
            category = fo.optString("category"),
            filePath = fo.optString("filePath"),
            summary = fo.optString("summary"),
            detail = fo.optString("detail"),
          )
        }
      SkillSecurityInspection(
        inspectedAtEpochMs = obj.optLong("inspectedAtEpochMs", 0L),
        trustLevel = runCatching { SkillTrustLevel.valueOf(obj.optString("trustLevel")) }.getOrDefault(SkillTrustLevel.UNKNOWN_UNVERIFIED),
        containsScripts = obj.optBoolean("containsScripts", false),
        scriptCount = obj.optInt("scriptCount", 0),
        unexpectedFileTypes = decodeStringList(obj.optJSONArray("unexpectedFileTypes")?.toString() ?: "[]"),
        referencedUrls = decodeStringList(obj.optJSONArray("referencedUrls")?.toString() ?: "[]"),
        requestedPermissions = decodeStringList(obj.optJSONArray("requestedPermissions")?.toString() ?: "[]"),
        findings = findings,
        hasBlockingRisk = obj.optBoolean("hasBlockingRisk", false),
        summary = obj.optString("summary"),
      )
    }.getOrDefault(
      SkillSecurityInspection(
        inspectedAtEpochMs = 0L,
        trustLevel = SkillTrustLevel.UNKNOWN_UNVERIFIED,
        containsScripts = false,
        scriptCount = 0,
      )
    )

  fun encodeSourceInfo(src: SkillSourceInfo): String =
    JSONObject()
      .put("sourceType", src.sourceType.name)
      .put("location", src.location)
      .put("repositoryBranch", src.repositoryBranch ?: JSONObject.NULL)
      .put("repositorySubpath", src.repositorySubpath ?: JSONObject.NULL)
      .put("commitHash", src.commitHash ?: JSONObject.NULL)
      .put("registryUrl", src.registryUrl ?: JSONObject.NULL)
      .put("publisherName", src.publisherName ?: JSONObject.NULL)
      .put("forkedFromSkillId", src.forkedFromSkillId ?: JSONObject.NULL)
      .put("forkedFromSkillName", src.forkedFromSkillName ?: JSONObject.NULL)
      .toString()

  fun decodeSourceInfo(raw: String): SkillSourceInfo =
    runCatching {
      val obj = JSONObject(raw.ifBlank { "{}" })
      SkillSourceInfo(
        sourceType = runCatching { SkillSourceType.valueOf(obj.optString("sourceType")) }.getOrDefault(SkillSourceType.LOCAL_DIRECTORY),
        location = obj.optString("location"),
        repositoryBranch = if (obj.isNull("repositoryBranch")) null else obj.optString("repositoryBranch").takeIf { it.isNotBlank() },
        repositorySubpath = if (obj.isNull("repositorySubpath")) null else obj.optString("repositorySubpath").takeIf { it.isNotBlank() },
        commitHash = if (obj.isNull("commitHash")) null else obj.optString("commitHash").takeIf { it.isNotBlank() },
        registryUrl = if (obj.isNull("registryUrl")) null else obj.optString("registryUrl").takeIf { it.isNotBlank() },
        publisherName = if (obj.isNull("publisherName")) null else obj.optString("publisherName").takeIf { it.isNotBlank() },
        forkedFromSkillId = if (obj.isNull("forkedFromSkillId")) null else obj.optString("forkedFromSkillId").takeIf { it.isNotBlank() },
        forkedFromSkillName = if (obj.isNull("forkedFromSkillName")) null else obj.optString("forkedFromSkillName").takeIf { it.isNotBlank() },
      )
    }.getOrDefault(SkillSourceInfo(sourceType = SkillSourceType.LOCAL_DIRECTORY))
}

fun InstalledSkill.toEntity(): InstalledSkillEntity =
  InstalledSkillEntity(
    id = id,
    slug = slug,
    frontmatterJson = SkillEntityCodec.encodeFrontmatter(frontmatter),
    instructionsMarkdown = instructionsMarkdown,
    rawSkillMd = rawSkillMd,
    resourcesJson = SkillEntityCodec.encodeResources(resources),
    categoriesJson = SkillEntityCodec.encodeStringList(categories),
    dependenciesJson = SkillEntityCodec.encodeDependencies(dependencies),
    securityInspectionJson = SkillEntityCodec.encodeSecurityInspection(securityInspection),
    sourceInfoJson = SkillEntityCodec.encodeSourceInfo(sourceInfo),
    enabled = enabled,
    isGlobalDefault = isGlobalDefault,
    isUserModified = isUserModified,
    activeVersionId = activeVersionId,
    versionLabel = versionLabel,
    contentHash = contentHash,
    storagePath = storagePath,
    pendingUpdateVersion = pendingUpdateVersion,
    pendingUpdateSummary = pendingUpdateSummary,
    metadataTokenEstimate = metadataTokenEstimate,
    fullInstructionTokenEstimate = fullInstructionTokenEstimate,
    installedAtEpochMs = installedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun InstalledSkillEntity.toDomain(): InstalledSkill =
  InstalledSkill(
    id = id,
    slug = slug,
    frontmatter = SkillEntityCodec.decodeFrontmatter(frontmatterJson),
    instructionsMarkdown = instructionsMarkdown,
    rawSkillMd = rawSkillMd,
    resources = SkillEntityCodec.decodeResources(resourcesJson),
    categories = SkillEntityCodec.decodeStringList(categoriesJson),
    dependencies = SkillEntityCodec.decodeDependencies(dependenciesJson),
    securityInspection = SkillEntityCodec.decodeSecurityInspection(securityInspectionJson),
    sourceInfo = SkillEntityCodec.decodeSourceInfo(sourceInfoJson),
    enabled = enabled,
    isGlobalDefault = isGlobalDefault,
    isUserModified = isUserModified,
    activeVersionId = activeVersionId,
    versionLabel = versionLabel,
    contentHash = contentHash,
    storagePath = storagePath,
    pendingUpdateVersion = pendingUpdateVersion,
    pendingUpdateSummary = pendingUpdateSummary,
    metadataTokenEstimate = metadataTokenEstimate,
    fullInstructionTokenEstimate = fullInstructionTokenEstimate,
    installedAtEpochMs = installedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun SkillVersionRecord.toEntity(): SkillVersionEntity =
  SkillVersionEntity(
    versionId = versionId,
    skillId = skillId,
    versionLabel = versionLabel,
    commitHash = commitHash,
    contentHash = contentHash,
    storagePath = storagePath,
    releaseNotes = releaseNotes,
    createdAtEpochMs = createdAtEpochMs,
  )

fun SkillVersionEntity.toDomain(): SkillVersionRecord =
  SkillVersionRecord(
    versionId = versionId,
    skillId = skillId,
    versionLabel = versionLabel,
    commitHash = commitHash,
    contentHash = contentHash,
    storagePath = storagePath,
    releaseNotes = releaseNotes,
    createdAtEpochMs = createdAtEpochMs,
  )

fun SkillAssignment.toEntity(): SkillAssignmentEntity =
  SkillAssignmentEntity(
    id = id,
    skillId = skillId,
    scope = scope.name,
    targetId = targetId,
    priority = priority,
    enabled = enabled,
    autoActivate = autoActivate,
    note = note,
    assignedAtEpochMs = assignedAtEpochMs,
  )

fun SkillAssignmentEntity.toDomain(): SkillAssignment =
  SkillAssignment(
    id = id,
    skillId = skillId,
    scope = runCatching { SkillAssignmentScope.valueOf(scope) }.getOrDefault(SkillAssignmentScope.GLOBAL),
    targetId = targetId,
    priority = priority,
    enabled = enabled,
    autoActivate = autoActivate,
    note = note,
    assignedAtEpochMs = assignedAtEpochMs,
  )

fun SkillExecutionHistoryEntry.toEntity(): SkillExecutionHistoryEntity =
  SkillExecutionHistoryEntity(
    id = id,
    timestampEpochMs = timestampEpochMs,
    projectId = projectId,
    teamSessionId = teamSessionId,
    agentId = agentId,
    agentLabel = agentLabel,
    modelId = modelId,
    providerName = providerName,
    taskSummary = taskSummary,
    skillId = skillId,
    skillSlug = skillSlug,
    status = status.name,
    compatibilityMode = compatibilityMode.name,
    selectionReason = selectionReason,
    loadedResourcesJson = SkillEntityCodec.encodeStringList(loadedResources),
    missingDependenciesJson = SkillEntityCodec.encodeStringList(missingDependencies),
    mcpToolsUsedJson = SkillEntityCodec.encodeStringList(mcpToolsUsed),
    skippedOrFailureReason = skippedOrFailureReason,
    tokensInjected = tokensInjected,
  )

fun SkillExecutionHistoryEntity.toDomain(): SkillExecutionHistoryEntry =
  SkillExecutionHistoryEntry(
    id = id,
    timestampEpochMs = timestampEpochMs,
    projectId = projectId,
    teamSessionId = teamSessionId,
    agentId = agentId,
    agentLabel = agentLabel,
    modelId = modelId,
    providerName = providerName,
    taskSummary = taskSummary,
    skillId = skillId,
    skillSlug = skillSlug,
    status = runCatching { SkillActivationStatus.valueOf(status) }.getOrDefault(SkillActivationStatus.ACTIVATED),
    compatibilityMode = runCatching { SkillCompatibilityMode.valueOf(compatibilityMode) }.getOrDefault(SkillCompatibilityMode.OASIS_MANAGED),
    selectionReason = selectionReason,
    loadedResources = SkillEntityCodec.decodeStringList(loadedResourcesJson),
    missingDependencies = SkillEntityCodec.decodeStringList(missingDependenciesJson),
    mcpToolsUsed = SkillEntityCodec.decodeStringList(mcpToolsUsedJson),
    skippedOrFailureReason = skippedOrFailureReason,
    tokensInjected = tokensInjected,
  )
