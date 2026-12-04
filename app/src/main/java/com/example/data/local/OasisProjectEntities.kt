package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.example.data.workspace.WorkspaceDiffEngine
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.GoogleServiceCategory
import com.example.domain.model.HiggsfieldCatalogSource
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldJobStatus
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldResultAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpAuthMethod
import com.example.domain.model.McpConnectionState
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.McpTransportType
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherActionType
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.OasisCapability
import com.example.domain.model.PermissionDecisionLevel
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.SecurityAuditEventType
import com.example.domain.model.YouTubeQuotaState
import com.example.domain.model.AndroidBuildVariant
import com.example.domain.model.ApkSignatureKind
import com.example.domain.model.BuildCompatibility
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.BuildStage
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DetectedTestFramework
import com.example.domain.model.DiagnosticCategory
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.DiagnosticSeverity
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.GitHubAuthMethod
import com.example.domain.model.PreviewViewportPreset
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectAiRole
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectDiagnosticIssue
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectStatus
import com.example.domain.model.ProjectTestCaseResult
import com.example.domain.model.ProjectTestSuiteReport
import com.example.domain.model.ProjectType
import com.example.domain.model.ProposedFileChange
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ModelCapability
import com.example.domain.model.ProviderErrorCategory
import com.example.domain.model.RequestComplexityLevel
import com.example.domain.model.TaskVerificationState
import com.example.domain.model.TargetPlatform
import com.example.domain.model.TestOutcome
import com.example.domain.model.ToolExecutionOutcome
import com.example.domain.model.UsageSource
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkflowRunStatus
import com.example.domain.model.WorkflowTask
import com.example.domain.model.WorkflowTaskRoleHint
import com.example.domain.model.WorkflowTaskStatus
import com.example.domain.model.WorkflowVerificationMode
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceFileChangeEntry
import com.example.domain.model.WorkspaceTaskType
import com.example.domain.model.WorkspaceToolTrace
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.DeploymentStage
import com.example.domain.model.HostingAccount
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.PublishingMethod
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.ReleaseStatus
import com.example.domain.model.ReleaseType
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "projects")
data class ProjectEntity(
  @PrimaryKey val id: String,
  val name: String,
  val description: String,
  val type: String,
  val framework: String,
  val runtime: String,
  val buildTarget: String,
  val buildCompatibility: String,
  val iconKey: String,
  val category: String,
  val templateId: String,
  val rootPath: String,
  val status: String,
  val archived: Boolean,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
  val lastOpenedAtEpochMs: Long?,
  val version: Int,
  val activeBranch: String?,
)

@Entity(
  tableName = "project_files",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index(value = ["projectId"]), Index(value = ["projectId", "path"], unique = true)],
)
data class ProjectFileEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val path: String,
  val name: String,
  val extension: String,
  val isDirectory: Boolean,
  val content: String?,
  val mimeType: String,
  val sizeBytes: Long,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_activity",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index(value = ["projectId"]), Index(value = ["timestampEpochMs"])],
)
data class ProjectActivityEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val type: String,
  val summary: String,
  val timestampEpochMs: Long,
)

@Entity(
  tableName = "project_ai_conversations",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId"]),
    Index(value = ["projectId", "updatedAtEpochMs"]),
  ],
)
data class ProjectAiConversationEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val title: String,
  val selectedProviderId: String?,
  val selectedConfigId: String?,
  val selectedModelId: String?,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_ai_messages",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId"]),
    Index(value = ["projectId", "createdAtEpochMs"]),
    Index(value = ["conversationId"]),
    Index(value = ["conversationId", "createdAtEpochMs"]),
  ],
)
data class ProjectAiMessageEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val conversationId: String?,
  val role: String,
  val content: String,
  val providerName: String?,
  val modelId: String?,
  val proposedFilesJson: String,
  val appliedPathsJson: String,
  val changeSetId: String?,
  val toolCallsJson: String = "[]",
  val capabilityNotice: String? = null,
  val isError: Boolean,
  val createdAtEpochMs: Long,
)

@Entity(
  tableName = "project_change_sets",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId"]),
    Index(value = ["projectId", "createdAtEpochMs"]),
  ],
)
data class WorkspaceChangeSetEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val conversationId: String?,
  val messageId: String?,
  val providerName: String?,
  val modelId: String?,
  val summary: String,
  val status: String,
  val entriesJson: String,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

fun ProjectEntity.toDomain(): Project {
  val resolvedType = runCatching { ProjectType.valueOf(type) }.getOrDefault(ProjectType.BLANK)
  val resolvedFramework =
    runCatching { ProjectFramework.valueOf(framework) }.getOrDefault(ProjectFramework.NONE)
  val resolvedTarget =
    runCatching { TargetPlatform.valueOf(buildTarget) }.getOrDefault(TargetPlatform.SOURCE_WORKSPACE)
  val resolvedCompatibility =
    runCatching { BuildCompatibility.valueOf(buildCompatibility) }
      .getOrDefault(BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN)
  val resolvedStatus = runCatching { ProjectStatus.valueOf(status) }.getOrDefault(ProjectStatus.ACTIVE)

  return Project(
    id = id,
    name = name,
    description = description,
    type = resolvedType,
    framework = resolvedFramework,
    runtime = runtime,
    buildTarget = resolvedTarget,
    buildCompatibility = resolvedCompatibility,
    iconKey = iconKey,
    category = category,
    templateId = templateId,
    rootPath = rootPath,
    status = resolvedStatus,
    archived = archived,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    lastOpenedAtEpochMs = lastOpenedAtEpochMs,
    version = version,
    activeBranch = activeBranch,
  )
}

fun Project.toEntity(): ProjectEntity =
  ProjectEntity(
    id = id,
    name = name,
    description = description,
    type = type.name,
    framework = framework.name,
    runtime = runtime,
    buildTarget = buildTarget.name,
    buildCompatibility = buildCompatibility.name,
    iconKey = iconKey,
    category = category,
    templateId = templateId,
    rootPath = rootPath,
    status = status.name,
    archived = archived,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    lastOpenedAtEpochMs = lastOpenedAtEpochMs,
    version = version,
    activeBranch = activeBranch,
  )

fun ProjectFileEntity.toDomain(): ProjectFile =
  ProjectFile(
    id = id,
    projectId = projectId,
    path = path,
    name = name,
    extension = extension,
    isDirectory = isDirectory,
    content = content,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectFile.toEntity(): ProjectFileEntity =
  ProjectFileEntity(
    id = id,
    projectId = projectId,
    path = path,
    name = name,
    extension = extension,
    isDirectory = isDirectory,
    content = content,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectActivityEntity.toDomain(): ProjectActivityEvent {
  val resolvedType =
    runCatching { ProjectActivityType.valueOf(type) }.getOrDefault(ProjectActivityType.METADATA_UPDATED)
  return ProjectActivityEvent(
    id = id,
    projectId = projectId,
    type = resolvedType,
    summary = summary,
    timestampEpochMs = timestampEpochMs,
  )
}

fun ProjectActivityEvent.toEntity(): ProjectActivityEntity =
  ProjectActivityEntity(
    id = id,
    projectId = projectId,
    type = type.name,
    summary = summary,
    timestampEpochMs = timestampEpochMs,
  )

fun ProjectAiConversationEntity.toDomain(): ProjectAiConversation =
  ProjectAiConversation(
    id = id,
    projectId = projectId,
    title = title,
    selectedProviderId = selectedProviderId,
    selectedConfigId = selectedConfigId,
    selectedModelId = selectedModelId,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectAiConversation.toEntity(): ProjectAiConversationEntity =
  ProjectAiConversationEntity(
    id = id,
    projectId = projectId,
    title = title,
    selectedProviderId = selectedProviderId,
    selectedConfigId = selectedConfigId,
    selectedModelId = selectedModelId,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectAiMessageEntity.toDomain(): ProjectAiMessage {
  val resolvedRole =
    runCatching { ProjectAiRole.valueOf(role) }.getOrDefault(ProjectAiRole.ASSISTANT)
  val parsedProposals =
    runCatching {
        val arr = JSONArray(proposedFilesJson)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("path").trim()
            val text = obj.optString("content")
            if (path.isNotEmpty()) {
              add(ProposedFileChange(path = path, content = text))
            }
          }
        }
      }
      .getOrDefault(emptyList())
  val parsedApplied =
    runCatching {
        val arr = JSONArray(appliedPathsJson)
        buildSet {
          for (i in 0 until arr.length()) {
            val item = arr.optString(i).trim()
            if (item.isNotEmpty()) add(item)
          }
        }
      }
      .getOrDefault(emptySet())

  val parsedTraces =
    runCatching {
        val arr = JSONArray(toolCallsJson)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val traceId = obj.optString("id").trim()
            val toolName = obj.optString("toolName").trim()
            if (toolName.isNotEmpty()) {
              val outcome =
                runCatching { ToolExecutionOutcome.valueOf(obj.optString("outcome")) }
                  .getOrDefault(ToolExecutionOutcome.READ)
              add(
                WorkspaceToolTrace(
                  id = traceId.ifEmpty { "trace_$i" },
                  toolName = toolName,
                  argumentsSummary = obj.optString("argumentsSummary"),
                  outcome = outcome,
                  summary = obj.optString("summary"),
                  timestampEpochMs = obj.optLong("timestampEpochMs", createdAtEpochMs),
                )
              )
            }
          }
        }
      }
      .getOrDefault(emptyList())

  return ProjectAiMessage(
    id = id,
    projectId = projectId,
    conversationId = conversationId,
    role = resolvedRole,
    content = content,
    providerName = providerName,
    modelId = modelId,
    proposedFiles = parsedProposals,
    appliedPaths = parsedApplied,
    changeSetId = changeSetId,
    toolTraces = parsedTraces,
    capabilityNotice = capabilityNotice,
    isError = isError,
    createdAtEpochMs = createdAtEpochMs,
  )
}

fun ProjectAiMessage.toEntity(): ProjectAiMessageEntity {
  val proposalsArr = JSONArray()
  proposedFiles.forEach { change ->
    proposalsArr.put(JSONObject().put("path", change.path).put("content", change.content))
  }
  val appliedArr = JSONArray()
  appliedPaths.forEach { path -> appliedArr.put(path) }
  val tracesArr = JSONArray()
  toolTraces.forEach { trace ->
    tracesArr.put(
      JSONObject()
        .put("id", trace.id)
        .put("toolName", trace.toolName)
        .put("argumentsSummary", trace.argumentsSummary)
        .put("outcome", trace.outcome.name)
        .put("summary", trace.summary)
        .put("timestampEpochMs", trace.timestampEpochMs)
    )
  }

  return ProjectAiMessageEntity(
    id = id,
    projectId = projectId,
    conversationId = conversationId,
    role = role.name,
    content = content,
    providerName = providerName,
    modelId = modelId,
    proposedFilesJson = proposalsArr.toString(),
    appliedPathsJson = appliedArr.toString(),
    changeSetId = changeSetId,
    toolCallsJson = tracesArr.toString(),
    capabilityNotice = capabilityNotice,
    isError = isError,
    createdAtEpochMs = createdAtEpochMs,
  )
}

fun WorkspaceChangeSetEntity.toDomain(): WorkspaceChangeSet {
  val resolvedStatus =
    runCatching { ChangeSetStatus.valueOf(status) }.getOrDefault(ChangeSetStatus.PENDING)
  val parsedEntries =
    runCatching {
        val arr = JSONArray(entriesJson)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("path").trim()
            if (path.isEmpty()) continue
            val op =
              runCatching { ChangeOperationType.valueOf(obj.optString("operation")) }
                .getOrDefault(ChangeOperationType.MODIFY)
            val original = if (obj.isNull("originalContent")) null else obj.optString("originalContent")
            val proposed = if (obj.isNull("proposedContent")) null else obj.optString("proposedContent")
            val decision =
              runCatching { FileChangeDecision.valueOf(obj.optString("decision")) }
                .getOrDefault(FileChangeDecision.PENDING)
            val conflictReason =
              if (obj.isNull("conflictReason")) null
              else obj.optString("conflictReason").takeIf { it.isNotBlank() }
            val diffLines = WorkspaceDiffEngine.computeLineDiff(original, proposed)
            val added =
              if (obj.has("addedLines")) obj.optInt("addedLines")
              else diffLines.count { it.type == com.example.domain.model.DiffLineType.ADDED }
            val removed =
              if (obj.has("removedLines")) obj.optInt("removedLines")
              else diffLines.count { it.type == com.example.domain.model.DiffLineType.REMOVED }
            add(
              WorkspaceFileChangeEntry(
                path = path,
                operation = op,
                originalContent = original,
                proposedContent = proposed,
                baseContentHash = obj.optString("baseContentHash"),
                proposedContentHash = obj.optString("proposedContentHash"),
                decision = decision,
                conflictReason = conflictReason,
                diffLines = diffLines,
                addedLines = added,
                removedLines = removed,
              )
            )
          }
        }
      }
      .getOrDefault(emptyList())

  return WorkspaceChangeSet(
    id = id,
    projectId = projectId,
    conversationId = conversationId,
    messageId = messageId,
    providerName = providerName,
    modelId = modelId,
    summary = summary,
    status = resolvedStatus,
    entries = parsedEntries,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun WorkspaceChangeSet.toEntity(): WorkspaceChangeSetEntity {
  val entriesArr = JSONArray()
  entries.forEach { entry ->
    val obj =
      JSONObject()
        .put("path", entry.path)
        .put("operation", entry.operation.name)
        .put("originalContent", entry.originalContent ?: JSONObject.NULL)
        .put("proposedContent", entry.proposedContent ?: JSONObject.NULL)
        .put("baseContentHash", entry.baseContentHash)
        .put("proposedContentHash", entry.proposedContentHash)
        .put("decision", entry.decision.name)
        .put("conflictReason", entry.conflictReason ?: JSONObject.NULL)
        .put("addedLines", entry.addedLines)
        .put("removedLines", entry.removedLines)
    entriesArr.put(obj)
  }

  return WorkspaceChangeSetEntity(
    id = id,
    projectId = projectId,
    conversationId = conversationId,
    messageId = messageId,
    providerName = providerName,
    modelId = modelId,
    summary = summary,
    status = status.name,
    entriesJson = entriesArr.toString(),
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

@Entity(
  tableName = "project_preview_configs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
)
data class ProjectPreviewConfigEntity(
  @PrimaryKey val projectId: String,
  val entryPathOverride: String?,
  val requestedPort: Int?,
  val autoReloadEnabled: Boolean,
  val viewportPreset: String,
  val wasRunningBeforeExit: Boolean,
  val updatedAtEpochMs: Long,
)

fun ProjectPreviewConfigEntity.toDomain(): ProjectPreviewConfig =
  ProjectPreviewConfig(
    projectId = projectId,
    entryPathOverride = entryPathOverride,
    requestedPort = requestedPort,
    autoReloadEnabled = autoReloadEnabled,
    viewportPreset = PreviewViewportPreset.fromStorageKey(viewportPreset),
    wasRunningBeforeExit = wasRunningBeforeExit,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectPreviewConfig.toEntity(): ProjectPreviewConfigEntity =
  ProjectPreviewConfigEntity(
    projectId = projectId,
    entryPathOverride = entryPathOverride,
    requestedPort = requestedPort,
    autoReloadEnabled = autoReloadEnabled,
    viewportPreset = viewportPreset.storageKey,
    wasRunningBeforeExit = wasRunningBeforeExit,
    updatedAtEpochMs = updatedAtEpochMs,
  )

@Entity(
  tableName = "project_build_configs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
)
data class ProjectBuildConfigEntity(
  @PrimaryKey val projectId: String,
  val appName: String,
  val applicationId: String,
  val versionName: String,
  val versionCode: Int,
  val minSdk: Int,
  val targetSdk: Int,
  val iconKey: String,
  val variant: String,
  val releaseKeystoreAlias: String?,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_build_records",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId"]),
    Index(value = ["projectId", "startedAtEpochMs"]),
  ],
)
data class AndroidBuildRecordEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val variant: String,
  val signatureKind: String,
  val stage: String,
  val applicationId: String,
  val versionName: String,
  val versionCode: Int,
  val apkFileName: String?,
  val artifactPath: String?,
  val apkSizeBytes: Long?,
  val apkSha256: String?,
  val isVerifiedApk: Boolean,
  val logs: String,
  val errorMessage: String?,
  val startedAtEpochMs: Long,
  val finishedAtEpochMs: Long?,
  val snapshotVersion: String,
)

@Entity(tableName = "project_build_runner_config")
data class BuildRunnerConfigEntity(
  @PrimaryKey val id: String,
  val workerUrl: String,
  val hasAuthToken: Boolean,
  val updatedAtEpochMs: Long,
)

fun ProjectBuildConfigEntity.toDomain(): ProjectBuildConfig =
  ProjectBuildConfig(
    projectId = projectId,
    appName = appName,
    applicationId = applicationId,
    versionName = versionName,
    versionCode = versionCode,
    minSdk = minSdk,
    targetSdk = targetSdk,
    iconKey = iconKey,
    variant = AndroidBuildVariant.fromStorageKey(variant),
    releaseKeystoreAlias = releaseKeystoreAlias,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectBuildConfig.toEntity(): ProjectBuildConfigEntity =
  ProjectBuildConfigEntity(
    projectId = projectId,
    appName = appName,
    applicationId = applicationId,
    versionName = versionName,
    versionCode = versionCode,
    minSdk = minSdk,
    targetSdk = targetSdk,
    iconKey = iconKey,
    variant = variant.storageKey,
    releaseKeystoreAlias = releaseKeystoreAlias,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun AndroidBuildRecordEntity.toDomain(): AndroidBuildRecord =
  AndroidBuildRecord(
    id = id,
    projectId = projectId,
    variant = AndroidBuildVariant.fromStorageKey(variant),
    signatureKind = ApkSignatureKind.fromStorageKey(signatureKind),
    stage = BuildStage.fromStorageKey(stage),
    applicationId = applicationId,
    versionName = versionName,
    versionCode = versionCode,
    apkFileName = apkFileName,
    artifactPath = artifactPath,
    apkSizeBytes = apkSizeBytes,
    apkSha256 = apkSha256,
    isVerifiedApk = isVerifiedApk,
    logs = logs,
    errorMessage = errorMessage,
    startedAtEpochMs = startedAtEpochMs,
    finishedAtEpochMs = finishedAtEpochMs,
    snapshotVersion = snapshotVersion,
  )

fun AndroidBuildRecord.toEntity(): AndroidBuildRecordEntity =
  AndroidBuildRecordEntity(
    id = id,
    projectId = projectId,
    variant = variant.storageKey,
    signatureKind = signatureKind.name,
    stage = stage.name,
    applicationId = applicationId,
    versionName = versionName,
    versionCode = versionCode,
    apkFileName = apkFileName,
    artifactPath = artifactPath,
    apkSizeBytes = apkSizeBytes,
    apkSha256 = apkSha256,
    isVerifiedApk = isVerifiedApk,
    logs = logs,
    errorMessage = errorMessage,
    startedAtEpochMs = startedAtEpochMs,
    finishedAtEpochMs = finishedAtEpochMs,
    snapshotVersion = snapshotVersion,
  )

fun BuildRunnerConfigEntity.toDomain(): BuildRunnerSettings =
  BuildRunnerSettings(
    id = id,
    workerUrl = workerUrl,
    hasAuthToken = hasAuthToken,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun BuildRunnerSettings.toEntity(): BuildRunnerConfigEntity =
  BuildRunnerConfigEntity(
    id = id,
    workerUrl = workerUrl,
    hasAuthToken = hasAuthToken,
    updatedAtEpochMs = updatedAtEpochMs,
  )

@Entity(tableName = "git_author_settings")
data class GitAuthorSettingsEntity(
  @PrimaryKey val id: String,
  val authorName: String,
  val authorEmail: String,
  val githubClientId: String,
  val updatedAtEpochMs: Long,
)

@Entity(tableName = "github_account_sessions")
data class GitHubAccountSessionEntity(
  @PrimaryKey val id: String,
  val username: String,
  val displayName: String,
  val avatarUrl: String?,
  val apiBaseUrl: String,
  val authMethod: String,
  val scopes: String,
  val connectedAtEpochMs: Long,
)

@Entity(
  tableName = "project_git_bindings",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
)
data class ProjectGitRemoteBindingEntity(
  @PrimaryKey val projectId: String,
  val remoteName: String,
  val remoteUrl: String,
  val repoFullName: String?,
  val defaultBranch: String,
  val lastFetchEpochMs: Long?,
  val lastPushEpochMs: Long?,
  val updatedAtEpochMs: Long,
)

fun GitAuthorSettingsEntity.toDomain(): GitAuthorSettings =
  GitAuthorSettings(
    id = id,
    authorName = authorName,
    authorEmail = authorEmail,
    githubClientId = githubClientId,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun GitAuthorSettings.toEntity(): GitAuthorSettingsEntity =
  GitAuthorSettingsEntity(
    id = id,
    authorName = authorName,
    authorEmail = authorEmail,
    githubClientId = githubClientId,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun GitHubAccountSessionEntity.toDomain(): GitHubAccountSession =
  GitHubAccountSession(
    id = id,
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
    apiBaseUrl = apiBaseUrl,
    authMethod =
      runCatching { GitHubAuthMethod.valueOf(authMethod) }
        .getOrDefault(GitHubAuthMethod.PERSONAL_ACCESS_TOKEN),
    scopes = scopes,
    connectedAtEpochMs = connectedAtEpochMs,
  )

fun GitHubAccountSession.toEntity(): GitHubAccountSessionEntity =
  GitHubAccountSessionEntity(
    id = id,
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
    apiBaseUrl = apiBaseUrl,
    authMethod = authMethod.name,
    scopes = scopes,
    connectedAtEpochMs = connectedAtEpochMs,
  )

fun ProjectGitRemoteBindingEntity.toDomain(): ProjectGitRemoteBinding =
  ProjectGitRemoteBinding(
    projectId = projectId,
    remoteName = remoteName,
    remoteUrl = remoteUrl,
    repoFullName = repoFullName,
    defaultBranch = defaultBranch,
    lastFetchEpochMs = lastFetchEpochMs,
    lastPushEpochMs = lastPushEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectGitRemoteBinding.toEntity(): ProjectGitRemoteBindingEntity =
  ProjectGitRemoteBindingEntity(
    projectId = projectId,
    remoteName = remoteName,
    remoteUrl = remoteUrl,
    repoFullName = repoFullName,
    defaultBranch = defaultBranch,
    lastFetchEpochMs = lastFetchEpochMs,
    lastPushEpochMs = lastPushEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

@Entity(
  tableName = "project_diagnostic_runs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [
    Index(value = ["projectId"]),
    Index(value = ["projectId", "timestampEpochMs"]),
  ],
)
data class ProjectDiagnosticRunEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val timestampEpochMs: Long,
  val durationMs: Long,
  val triggerLabel: String,
  val branchName: String?,
  val commitShortHash: String?,
  val errorCount: Int,
  val warningCount: Int,
  val infoCount: Int,
  val issuesJson: String,
  val testReportJson: String?,
  val buildRecordId: String?,
  val runtimeStateLabel: String?,
  val summary: String,
)

fun ProjectDiagnosticRunEntity.toDomain(): DiagnosticRunRecord {
  val parsedIssues =
    runCatching {
        val arr = JSONArray(issuesJson)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sev =
              runCatching { DiagnosticSeverity.valueOf(obj.optString("severity")) }
                .getOrDefault(DiagnosticSeverity.INFO)
            val cat =
              runCatching { DiagnosticCategory.valueOf(obj.optString("category")) }
                .getOrDefault(DiagnosticCategory.RELIABILITY)
            val filePath = if (obj.isNull("filePath")) null else obj.optString("filePath").takeIf { it.isNotBlank() }
            val lineNum = if (obj.isNull("lineNumber")) null else obj.optInt("lineNumber").takeIf { it > 0 }
            val colNum = if (obj.isNull("columnNumber")) null else obj.optInt("columnNumber").takeIf { it > 0 }
            val snippet = if (obj.isNull("codeSnippet")) null else obj.optString("codeSnippet").takeIf { it.isNotBlank() }
            add(
              ProjectDiagnosticIssue(
                id = obj.optString("id").ifBlank { "diag_$i" },
                fingerprint = obj.optString("fingerprint").ifBlank { "fp_$i" },
                severity = sev,
                category = cat,
                title = obj.optString("title"),
                explanation = obj.optString("explanation"),
                suggestedResolution = obj.optString("suggestedResolution"),
                filePath = filePath,
                lineNumber = lineNum,
                columnNumber = colNum,
                codeSnippet = snippet,
                isFromUnsavedBuffer = obj.optBoolean("isFromUnsavedBuffer", false),
                sourceLabel = obj.optString("sourceLabel").ifBlank { "Static Analyzer" },
              )
            )
          }
        }
      }
      .getOrDefault(emptyList())

  val parsedTestReport =
    testReportJson?.takeIf { it.isNotBlank() }?.let { rawJson ->
      runCatching {
          val root = JSONObject(rawJson)
          val fwArr = root.optJSONArray("detectedFrameworks") ?: JSONArray()
          val frameworks =
            buildList {
              for (i in 0 until fwArr.length()) {
                val obj = fwArr.optJSONObject(i) ?: continue
                val cfgArr = obj.optJSONArray("detectedConfigOrFiles") ?: JSONArray()
                val cfgList = (0 until cfgArr.length()).mapNotNull { cfgArr.optString(it).takeIf { s -> s.isNotBlank() } }
                add(
                  DetectedTestFramework(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    kind = obj.optString("kind"),
                    detectedConfigOrFiles = cfgList,
                    canExecuteInSandbox = obj.optBoolean("canExecuteInSandbox", false),
                    toolRequirement = if (obj.isNull("toolRequirement")) null else obj.optString("toolRequirement").takeIf { it.isNotBlank() },
                  )
                )
              }
            }
          val tfArr = root.optJSONArray("testFiles") ?: JSONArray()
          val testFiles = (0 until tfArr.length()).mapNotNull { tfArr.optString(it).takeIf { s -> s.isNotBlank() } }
          val caseArr = root.optJSONArray("cases") ?: JSONArray()
          val cases =
            buildList {
              for (i in 0 until caseArr.length()) {
                val obj = caseArr.optJSONObject(i) ?: continue
                val outcome =
                  runCatching { TestOutcome.valueOf(obj.optString("outcome")) }
                    .getOrDefault(TestOutcome.NOT_EXECUTED)
                add(
                  ProjectTestCaseResult(
                    id = obj.optString("id").ifBlank { "case_$i" },
                    suiteName = obj.optString("suiteName"),
                    testName = obj.optString("testName"),
                    outcome = outcome,
                    durationMs = obj.optLong("durationMs", 0L),
                    filePath = if (obj.isNull("filePath")) null else obj.optString("filePath").takeIf { it.isNotBlank() },
                    lineNumber = if (obj.isNull("lineNumber")) null else obj.optInt("lineNumber").takeIf { it > 0 },
                    message = obj.optString("message"),
                    failureTrace = if (obj.isNull("failureTrace")) null else obj.optString("failureTrace").takeIf { it.isNotBlank() },
                    requiredToolHint = if (obj.isNull("requiredToolHint")) null else obj.optString("requiredToolHint").takeIf { it.isNotBlank() },
                  )
                )
              }
            }
          ProjectTestSuiteReport(
            id = root.optString("id"),
            projectId = root.optString("projectId").ifBlank { projectId },
            executedAtEpochMs = root.optLong("executedAtEpochMs", timestampEpochMs),
            detectedFrameworks = frameworks,
            testFiles = testFiles,
            cases = cases,
            passedCount = root.optInt("passedCount", cases.count { it.outcome == TestOutcome.PASSED }),
            failedCount = root.optInt("failedCount", cases.count { it.outcome == TestOutcome.FAILED }),
            skippedCount = root.optInt("skippedCount", cases.count { it.outcome == TestOutcome.SKIPPED }),
            notExecutedCount = root.optInt("notExecutedCount", cases.count { it.outcome == TestOutcome.NOT_EXECUTED }),
            summary = root.optString("summary"),
            hasExecutedChecks = root.optBoolean("hasExecutedChecks", false),
            limitationNotice = if (root.isNull("limitationNotice")) null else root.optString("limitationNotice").takeIf { it.isNotBlank() },
          )
        }
        .getOrNull()
    }

  return DiagnosticRunRecord(
    id = id,
    projectId = projectId,
    timestampEpochMs = timestampEpochMs,
    durationMs = durationMs,
    triggerLabel = triggerLabel,
    branchName = branchName,
    commitShortHash = commitShortHash,
    errorCount = errorCount,
    warningCount = warningCount,
    infoCount = infoCount,
    issues = parsedIssues,
    testReport = parsedTestReport,
    buildRecordId = buildRecordId,
    runtimeStateLabel = runtimeStateLabel,
    summary = summary,
  )
}

fun DiagnosticRunRecord.toEntity(): ProjectDiagnosticRunEntity {
  val issuesArr = JSONArray()
  issues.forEach { issue ->
    issuesArr.put(
      JSONObject()
        .put("id", issue.id)
        .put("fingerprint", issue.fingerprint)
        .put("severity", issue.severity.name)
        .put("category", issue.category.name)
        .put("title", issue.title)
        .put("explanation", issue.explanation)
        .put("suggestedResolution", issue.suggestedResolution)
        .put("filePath", issue.filePath ?: JSONObject.NULL)
        .put("lineNumber", issue.lineNumber ?: JSONObject.NULL)
        .put("columnNumber", issue.columnNumber ?: JSONObject.NULL)
        .put("codeSnippet", issue.codeSnippet ?: JSONObject.NULL)
        .put("isFromUnsavedBuffer", issue.isFromUnsavedBuffer)
        .put("sourceLabel", issue.sourceLabel)
    )
  }

  val testReportJson =
    testReport?.let { report ->
      val fwArr = JSONArray()
      report.detectedFrameworks.forEach { fw ->
        fwArr.put(
          JSONObject()
            .put("id", fw.id)
            .put("name", fw.name)
            .put("kind", fw.kind)
            .put("detectedConfigOrFiles", JSONArray(fw.detectedConfigOrFiles))
            .put("canExecuteInSandbox", fw.canExecuteInSandbox)
            .put("toolRequirement", fw.toolRequirement ?: JSONObject.NULL)
        )
      }
      val caseArr = JSONArray()
      report.cases.forEach { c ->
        caseArr.put(
          JSONObject()
            .put("id", c.id)
            .put("suiteName", c.suiteName)
            .put("testName", c.testName)
            .put("outcome", c.outcome.name)
            .put("durationMs", c.durationMs)
            .put("filePath", c.filePath ?: JSONObject.NULL)
            .put("lineNumber", c.lineNumber ?: JSONObject.NULL)
            .put("message", c.message)
            .put("failureTrace", c.failureTrace ?: JSONObject.NULL)
            .put("requiredToolHint", c.requiredToolHint ?: JSONObject.NULL)
        )
      }
      JSONObject()
        .put("id", report.id)
        .put("projectId", report.projectId)
        .put("executedAtEpochMs", report.executedAtEpochMs)
        .put("detectedFrameworks", fwArr)
        .put("testFiles", JSONArray(report.testFiles))
        .put("cases", caseArr)
        .put("passedCount", report.passedCount)
        .put("failedCount", report.failedCount)
        .put("skippedCount", report.skippedCount)
        .put("notExecutedCount", report.notExecutedCount)
        .put("summary", report.summary)
        .put("hasExecutedChecks", report.hasExecutedChecks)
        .put("limitationNotice", report.limitationNotice ?: JSONObject.NULL)
        .toString()
    }

  return ProjectDiagnosticRunEntity(
    id = id,
    projectId = projectId,
    timestampEpochMs = timestampEpochMs,
    durationMs = durationMs,
    triggerLabel = triggerLabel,
    branchName = branchName,
    commitShortHash = commitShortHash,
    errorCount = errorCount,
    warningCount = warningCount,
    infoCount = infoCount,
    issuesJson = issuesArr.toString(),
    testReportJson = testReportJson,
    buildRecordId = buildRecordId,
    runtimeStateLabel = runtimeStateLabel,
    summary = summary,
  )
}

@Entity(
  tableName = "workflow_runs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("projectId"), Index(value = ["projectId", "updatedAtEpochMs"])],
)
data class WorkflowRunEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val conversationId: String?,
  val title: String,
  val originalUserRequest: String,
  val planSummary: String,
  val plannerSource: String,
  val complexityLevel: String,
  val status: String,
  val requiresUserAuthorization: Boolean,
  val authorizedByUser: Boolean,
  val currentTaskId: String?,
  val allowParallelIndependent: Boolean,
  val totalModelRequests: Int,
  val failedModelRequests: Int,
  val retryCount: Int,
  val modelsUsedJson: String,
  val actualTokensTotal: Long,
  val estimatedTokensTotal: Long,
  val estimatedCostUsd: Double?,
  val costSource: String,
  val errorMessage: String?,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
  val completedAtEpochMs: Long?,
)

@Entity(
  tableName = "workflow_tasks",
  foreignKeys =
    [
      ForeignKey(
        entity = WorkflowRunEntity::class,
        parentColumns = ["id"],
        childColumns = ["workflowId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("workflowId"), Index("projectId"), Index(value = ["workflowId", "orderIndex"])],
)
data class WorkflowTaskEntity(
  @PrimaryKey val id: String,
  val workflowId: String,
  val projectId: String,
  val orderIndex: Int,
  val title: String,
  val description: String,
  val objective: String,
  val roleHint: String,
  val preferredTaskType: String,
  val requiredCapabilitiesJson: String,
  val requiredContextPathsJson: String,
  val dependencyTaskIdsJson: String,
  val status: String,
  val assignedProviderId: String?,
  val assignedProviderName: String?,
  val assignedConfigId: String?,
  val assignedModelId: String?,
  val assignedModelDisplayName: String?,
  val overrideConfigId: String?,
  val overrideModelId: String?,
  val expectedOutputsJson: String,
  val relatedFilesJson: String,
  val verificationMode: String,
  val verificationStateJson: String,
  val stagedChangeSetId: String?,
  val errorMessage: String?,
  val errorCategory: String?,
  val completionSummary: String?,
  val attemptCount: Int,
  val retryCount: Int,
  val needsRecovery: Boolean,
  val tokensUsed: Int?,
  val usageSource: String,
  val estimatedCostUsd: Double?,
  val costSource: String,
  val createdAtEpochMs: Long,
  val startedAtEpochMs: Long?,
  val completedAtEpochMs: Long?,
  val updatedAtEpochMs: Long,
)

data class WorkflowRunWithTasks(
  @Embedded val run: WorkflowRunEntity,
  @Relation(parentColumn = "id", entityColumn = "workflowId")
  val tasks: List<WorkflowTaskEntity>,
)

fun WorkflowRunWithTasks.toDomain(): WorkflowRun {
  val parsedModels =
    runCatching {
        val arr = JSONArray(run.modelsUsedJson)
        buildList {
          for (i in 0 until arr.length()) {
            val item = arr.optString(i).trim()
            if (item.isNotEmpty()) add(item)
          }
        }
      }
      .getOrDefault(emptyList())
  return WorkflowRun(
    id = run.id,
    projectId = run.projectId,
    conversationId = run.conversationId,
    title = run.title,
    originalUserRequest = run.originalUserRequest,
    planSummary = run.planSummary,
    plannerSource = run.plannerSource,
    complexityLevel =
      runCatching { RequestComplexityLevel.valueOf(run.complexityLevel) }
        .getOrDefault(RequestComplexityLevel.MODERATE),
    status =
      runCatching { WorkflowRunStatus.valueOf(run.status) }
        .getOrDefault(WorkflowRunStatus.DRAFT_PLAN),
    requiresUserAuthorization = run.requiresUserAuthorization,
    authorizedByUser = run.authorizedByUser,
    currentTaskId = run.currentTaskId,
    allowParallelIndependent = run.allowParallelIndependent,
    tasks = tasks.sortedBy { it.orderIndex }.map { it.toDomain() },
    totalModelRequests = run.totalModelRequests,
    failedModelRequests = run.failedModelRequests,
    retryCount = run.retryCount,
    modelsUsed = parsedModels,
    actualTokensTotal = run.actualTokensTotal,
    estimatedTokensTotal = run.estimatedTokensTotal,
    estimatedCostUsd = run.estimatedCostUsd,
    costSource =
      runCatching { CostEstimationSource.valueOf(run.costSource) }
        .getOrDefault(CostEstimationSource.UNAVAILABLE),
    errorMessage = run.errorMessage,
    createdAtEpochMs = run.createdAtEpochMs,
    updatedAtEpochMs = run.updatedAtEpochMs,
    completedAtEpochMs = run.completedAtEpochMs,
  )
}

fun WorkflowRun.toEntity(): WorkflowRunEntity =
  WorkflowRunEntity(
    id = id,
    projectId = projectId,
    conversationId = conversationId,
    title = title,
    originalUserRequest = originalUserRequest,
    planSummary = planSummary,
    plannerSource = plannerSource,
    complexityLevel = complexityLevel.name,
    status = status.name,
    requiresUserAuthorization = requiresUserAuthorization,
    authorizedByUser = authorizedByUser,
    currentTaskId = currentTaskId,
    allowParallelIndependent = allowParallelIndependent,
    totalModelRequests = totalModelRequests,
    failedModelRequests = failedModelRequests,
    retryCount = retryCount,
    modelsUsedJson = JSONArray(modelsUsed).toString(),
    actualTokensTotal = actualTokensTotal,
    estimatedTokensTotal = estimatedTokensTotal,
    estimatedCostUsd = estimatedCostUsd,
    costSource = costSource.name,
    errorMessage = errorMessage,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
  )

fun WorkflowTaskEntity.toDomain(): WorkflowTask {
  fun parseStrings(json: String): List<String> =
    runCatching {
        val arr = JSONArray(json)
        buildList {
          for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) add(s)
          }
        }
      }
      .getOrDefault(emptyList())

  val resolvedRole =
    runCatching { WorkflowTaskRoleHint.valueOf(roleHint) }
      .getOrDefault(WorkflowTaskRoleHint.GENERAL_ENGINEER)

  val parsedCaps =
    parseStrings(requiredCapabilitiesJson).mapNotNull { name ->
      runCatching { ModelCapability.valueOf(name) }.getOrNull()
    }

  val parsedVerification =
    runCatching {
        val obj = JSONObject(verificationStateJson)
        TaskVerificationState(
          modelResponseCompleted = obj.optBoolean("modelResponseCompleted", false),
          fileModificationsCompleted = obj.optBoolean("fileModificationsCompleted", false),
          verificationPassed =
            if (obj.isNull("verificationPassed")) null else obj.optBoolean("verificationPassed"),
          userApprovalPending = obj.optBoolean("userApprovalPending", false),
          fullyCompleted = obj.optBoolean("fullyCompleted", false),
          summary = if (obj.isNull("summary")) null else obj.optString("summary").takeIf { it.isNotBlank() },
          diagnosticErrorCount = obj.optInt("diagnosticErrorCount", 0),
          testFailureCount = obj.optInt("testFailureCount", 0),
          diagnosticRunId =
            if (obj.isNull("diagnosticRunId")) null else obj.optString("diagnosticRunId").takeIf { it.isNotBlank() },
        )
      }
      .getOrDefault(TaskVerificationState())

  return WorkflowTask(
    id = id,
    workflowId = workflowId,
    projectId = projectId,
    orderIndex = orderIndex,
    title = title,
    description = description,
    objective = objective,
    roleHint = resolvedRole,
    preferredTaskType =
      runCatching { WorkspaceTaskType.valueOf(preferredTaskType) }
        .getOrDefault(resolvedRole.defaultTaskType),
    requiredCapabilities = parsedCaps,
    requiredContextPaths = parseStrings(requiredContextPathsJson),
    dependencyTaskIds = parseStrings(dependencyTaskIdsJson),
    status =
      runCatching { WorkflowTaskStatus.valueOf(status) }
        .getOrDefault(WorkflowTaskStatus.PLANNED),
    assignedProviderId = assignedProviderId,
    assignedProviderName = assignedProviderName,
    assignedConfigId = assignedConfigId,
    assignedModelId = assignedModelId,
    assignedModelDisplayName = assignedModelDisplayName,
    overrideConfigId = overrideConfigId,
    overrideModelId = overrideModelId,
    expectedOutputs = parseStrings(expectedOutputsJson),
    relatedFiles = parseStrings(relatedFilesJson),
    verificationMode =
      runCatching { WorkflowVerificationMode.valueOf(verificationMode) }
        .getOrDefault(WorkflowVerificationMode.FILE_EXISTENCE_AND_DIAGNOSTICS),
    verificationState = parsedVerification,
    stagedChangeSetId = stagedChangeSetId,
    errorMessage = errorMessage,
    errorCategory =
      errorCategory?.let { runCatching { ProviderErrorCategory.valueOf(it) }.getOrNull() },
    completionSummary = completionSummary,
    attemptCount = attemptCount,
    retryCount = retryCount,
    needsRecovery = needsRecovery,
    tokensUsed = tokensUsed,
    usageSource =
      runCatching { UsageSource.valueOf(usageSource) }.getOrDefault(UsageSource.UNAVAILABLE),
    estimatedCostUsd = estimatedCostUsd,
    costSource =
      runCatching { CostEstimationSource.valueOf(costSource) }
        .getOrDefault(CostEstimationSource.UNAVAILABLE),
    createdAtEpochMs = createdAtEpochMs,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun WorkflowTask.toEntity(): WorkflowTaskEntity {
  val verJson =
    JSONObject()
      .put("modelResponseCompleted", verificationState.modelResponseCompleted)
      .put("fileModificationsCompleted", verificationState.fileModificationsCompleted)
      .put("verificationPassed", verificationState.verificationPassed ?: JSONObject.NULL)
      .put("userApprovalPending", verificationState.userApprovalPending)
      .put("fullyCompleted", verificationState.fullyCompleted)
      .put("summary", verificationState.summary ?: JSONObject.NULL)
      .put("diagnosticErrorCount", verificationState.diagnosticErrorCount)
      .put("testFailureCount", verificationState.testFailureCount)
      .put("diagnosticRunId", verificationState.diagnosticRunId ?: JSONObject.NULL)
      .toString()

  return WorkflowTaskEntity(
    id = id,
    workflowId = workflowId,
    projectId = projectId,
    orderIndex = orderIndex,
    title = title,
    description = description,
    objective = objective,
    roleHint = roleHint.name,
    preferredTaskType = preferredTaskType.name,
    requiredCapabilitiesJson = JSONArray(requiredCapabilities.map { it.name }).toString(),
    requiredContextPathsJson = JSONArray(requiredContextPaths).toString(),
    dependencyTaskIdsJson = JSONArray(dependencyTaskIds).toString(),
    status = status.name,
    assignedProviderId = assignedProviderId,
    assignedProviderName = assignedProviderName,
    assignedConfigId = assignedConfigId,
    assignedModelId = assignedModelId,
    assignedModelDisplayName = assignedModelDisplayName,
    overrideConfigId = overrideConfigId,
    overrideModelId = overrideModelId,
    expectedOutputsJson = JSONArray(expectedOutputs).toString(),
    relatedFilesJson = JSONArray(relatedFiles).toString(),
    verificationMode = verificationMode.name,
    verificationStateJson = verJson,
    stagedChangeSetId = stagedChangeSetId,
    errorMessage = errorMessage,
    errorCategory = errorCategory?.name,
    completionSummary = completionSummary,
    attemptCount = attemptCount,
    retryCount = retryCount,
    needsRecovery = needsRecovery,
    tokensUsed = tokensUsed,
    usageSource = usageSource.name,
    estimatedCostUsd = estimatedCostUsd,
    costSource = costSource.name,
    createdAtEpochMs = createdAtEpochMs,
    startedAtEpochMs = startedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

@Entity(tableName = "hosting_accounts")
data class HostingAccountEntity(
  @PrimaryKey val id: String,
  val providerKind: String,
  val label: String,
  val accountIdentifier: String,
  val apiBaseUrl: String,
  val credentialId: String,
  val hasToken: Boolean,
  val maskedToken: String?,
  val scopes: String,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_publishing_configs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
)
data class ProjectPublishingConfigEntity(
  @PrimaryKey val projectId: String,
  val preferredMethod: String,
  val selectedEnvironment: String,
  val selectedProviderKind: String?,
  val selectedHostingAccountId: String?,
  val targetSiteOrRepo: String,
  val branchOrChannel: String,
  val outputDirectory: String,
  val buildCommand: String,
  val pwaEnabled: Boolean,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_env_vars",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices =
    [
      Index(value = ["projectId"]),
      Index(value = ["projectId", "environment", "varKey"], unique = true),
    ],
)
data class ProjectEnvVariableEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val environment: String,
  val varKey: String,
  val isSecret: Boolean,
  val credentialId: String?,
  val plainValue: String?,
  val maskedValue: String,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "project_deployments",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices =
    [
      Index(value = ["projectId"]),
      Index(value = ["projectId", "startedAtEpochMs"]),
    ],
)
data class DeploymentRecordEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val releaseId: String?,
  val providerKind: String,
  val hostingAccountId: String?,
  val environment: String,
  val method: String,
  val stage: String,
  val progressPercent: Int?,
  val targetIdentifier: String,
  val outputDirectory: String,
  val publishedUrl: String?,
  val providerDeploymentId: String?,
  val logsJson: String,
  val errorMessage: String?,
  val gitCommitShortHash: String?,
  val gitBranch: String?,
  val startedAtEpochMs: Long,
  val finishedAtEpochMs: Long?,
)

@Entity(
  tableName = "project_releases",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices =
    [
      Index(value = ["projectId"]),
      Index(value = ["projectId", "createdAtEpochMs"]),
    ],
)
data class ReleaseRecordEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val releaseName: String,
  val versionLabel: String,
  val releaseType: String,
  val status: String,
  val environment: String?,
  val gitCommitHash: String?,
  val gitCommitShortHash: String?,
  val gitBranch: String?,
  val publishedUrl: String?,
  val deploymentId: String?,
  val buildRecordId: String?,
  val artifactFileName: String?,
  val artifactPath: String?,
  val artifactSizeBytes: Long?,
  val artifactSha256: String?,
  val signatureKind: String?,
  val releaseNotes: String,
  val logsSummary: String,
  val createdAtEpochMs: Long,
  val completedAtEpochMs: Long?,
)

fun HostingAccountEntity.toDomain(): HostingAccount =
  HostingAccount(
    id = id,
    providerKind = PublishingProviderKind.fromStorageKey(providerKind) ?: PublishingProviderKind.CUSTOM_WEBHOOK_WORKER,
    label = label,
    accountIdentifier = accountIdentifier,
    apiBaseUrl = apiBaseUrl,
    credentialId = credentialId,
    hasToken = hasToken,
    maskedToken = maskedToken,
    scopes = scopes,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun HostingAccount.toEntity(): HostingAccountEntity =
  HostingAccountEntity(
    id = id,
    providerKind = providerKind.name,
    label = label,
    accountIdentifier = accountIdentifier,
    apiBaseUrl = apiBaseUrl,
    credentialId = credentialId,
    hasToken = hasToken,
    maskedToken = maskedToken,
    scopes = scopes,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectPublishingConfigEntity.toDomain(): ProjectPublishingConfig =
  ProjectPublishingConfig(
    projectId = projectId,
    preferredMethod =
      runCatching { PublishingMethod.valueOf(preferredMethod) }
        .getOrDefault(PublishingMethod.SOURCE_ARCHIVE_ZIP),
    selectedEnvironment = DeploymentEnvironment.fromStorageKey(selectedEnvironment),
    selectedProviderKind = PublishingProviderKind.fromStorageKey(selectedProviderKind),
    selectedHostingAccountId = selectedHostingAccountId,
    targetSiteOrRepo = targetSiteOrRepo,
    branchOrChannel = branchOrChannel,
    outputDirectory = outputDirectory,
    buildCommand = buildCommand,
    pwaEnabled = pwaEnabled,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectPublishingConfig.toEntity(): ProjectPublishingConfigEntity =
  ProjectPublishingConfigEntity(
    projectId = projectId,
    preferredMethod = preferredMethod.name,
    selectedEnvironment = selectedEnvironment.name,
    selectedProviderKind = selectedProviderKind?.name,
    selectedHostingAccountId = selectedHostingAccountId,
    targetSiteOrRepo = targetSiteOrRepo,
    branchOrChannel = branchOrChannel,
    outputDirectory = outputDirectory,
    buildCommand = buildCommand,
    pwaEnabled = pwaEnabled,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectEnvVariableEntity.toDomain(): ProjectEnvVariable =
  ProjectEnvVariable(
    id = id,
    projectId = projectId,
    environment = DeploymentEnvironment.fromStorageKey(environment),
    key = varKey,
    isSecret = isSecret,
    credentialId = credentialId,
    plainValue = if (isSecret) null else plainValue,
    maskedValue = maskedValue,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ProjectEnvVariable.toEntity(): ProjectEnvVariableEntity =
  ProjectEnvVariableEntity(
    id = id,
    projectId = projectId,
    environment = environment.name,
    varKey = key,
    isSecret = isSecret,
    credentialId = credentialId,
    plainValue = if (isSecret) null else plainValue,
    maskedValue = maskedValue,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun DeploymentRecordEntity.toDomain(): DeploymentRecord {
  val logs =
    runCatching {
        val arr = JSONArray(logsJson)
        buildList {
          for (i in 0 until arr.length()) add(arr.optString(i))
        }
      }
      .getOrDefault(emptyList())
  return DeploymentRecord(
    id = id,
    projectId = projectId,
    releaseId = releaseId,
    providerKind = PublishingProviderKind.fromStorageKey(providerKind) ?: PublishingProviderKind.CUSTOM_WEBHOOK_WORKER,
    hostingAccountId = hostingAccountId,
    environment = DeploymentEnvironment.fromStorageKey(environment),
    method = runCatching { PublishingMethod.valueOf(method) }.getOrDefault(PublishingMethod.WEB_HOSTING),
    stage = DeploymentStage.fromStorageKey(stage),
    progressPercent = progressPercent,
    targetIdentifier = targetIdentifier,
    outputDirectory = outputDirectory,
    publishedUrl = publishedUrl,
    providerDeploymentId = providerDeploymentId,
    logs = logs,
    errorMessage = errorMessage,
    gitCommitShortHash = gitCommitShortHash,
    gitBranch = gitBranch,
    startedAtEpochMs = startedAtEpochMs,
    finishedAtEpochMs = finishedAtEpochMs,
  )
}

fun DeploymentRecord.toEntity(): DeploymentRecordEntity =
  DeploymentRecordEntity(
    id = id,
    projectId = projectId,
    releaseId = releaseId,
    providerKind = providerKind.name,
    hostingAccountId = hostingAccountId,
    environment = environment.name,
    method = method.name,
    stage = stage.name,
    progressPercent = progressPercent,
    targetIdentifier = targetIdentifier,
    outputDirectory = outputDirectory,
    publishedUrl = publishedUrl,
    providerDeploymentId = providerDeploymentId,
    logsJson = JSONArray(logs).toString(),
    errorMessage = errorMessage,
    gitCommitShortHash = gitCommitShortHash,
    gitBranch = gitBranch,
    startedAtEpochMs = startedAtEpochMs,
    finishedAtEpochMs = finishedAtEpochMs,
  )

fun ReleaseRecordEntity.toDomain(): ReleaseRecord =
  ReleaseRecord(
    id = id,
    projectId = projectId,
    releaseName = releaseName,
    versionLabel = versionLabel,
    releaseType = ReleaseType.fromStorageKey(releaseType),
    status = ReleaseStatus.fromStorageKey(status),
    environment = environment?.let { DeploymentEnvironment.fromStorageKey(it) },
    gitCommitHash = gitCommitHash,
    gitCommitShortHash = gitCommitShortHash,
    gitBranch = gitBranch,
    publishedUrl = publishedUrl,
    deploymentId = deploymentId,
    buildRecordId = buildRecordId,
    artifactFileName = artifactFileName,
    artifactPath = artifactPath,
    artifactSizeBytes = artifactSizeBytes,
    artifactSha256 = artifactSha256,
    signatureKind = signatureKind?.let { ApkSignatureKind.fromStorageKey(it) },
    releaseNotes = releaseNotes,
    logsSummary = logsSummary,
    createdAtEpochMs = createdAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
  )

fun ReleaseRecord.toEntity(): ReleaseRecordEntity =
  ReleaseRecordEntity(
    id = id,
    projectId = projectId,
    releaseName = releaseName,
    versionLabel = versionLabel,
    releaseType = releaseType.name,
    status = status.name,
    environment = environment?.name,
    gitCommitHash = gitCommitHash,
    gitCommitShortHash = gitCommitShortHash,
    gitBranch = gitBranch,
    publishedUrl = publishedUrl,
    deploymentId = deploymentId,
    buildRecordId = buildRecordId,
    artifactFileName = artifactFileName,
    artifactPath = artifactPath,
    artifactSizeBytes = artifactSizeBytes,
    artifactSha256 = artifactSha256,
    signatureKind = signatureKind?.name,
    releaseNotes = releaseNotes,
    logsSummary = logsSummary,
    createdAtEpochMs = createdAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
  )

@Entity(
  tableName = "security_permission_grants",
  indices =
    [
      Index(value = ["scopeProjectId", "capability"]),
      Index(value = ["principalType", "principalId"]),
    ],
)
data class PermissionGrantEntity(
  @PrimaryKey val id: String,
  val principalType: String,
  val principalId: String,
  val capability: String,
  val scopeProjectId: String?,
  val scopeIntegrationId: String?,
  val level: String,
  val note: String,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "security_audit_logs",
  indices =
    [
      Index(value = ["projectId", "timestampEpochMs"]),
      Index(value = ["timestampEpochMs"]),
      Index(value = ["eventType"]),
    ],
)
data class SecurityAuditLogEntity(
  @PrimaryKey val id: String,
  val timestampEpochMs: Long,
  val eventType: String,
  val outcome: String,
  val principalType: String,
  val principalId: String,
  val principalDisplayName: String,
  val projectId: String?,
  val capability: String?,
  val integrationId: String?,
  val toolName: String?,
  val summary: String,
  val details: String,
)

fun PermissionGrantEntity.toDomain(): ScopedPermissionGrant =
  ScopedPermissionGrant(
    id = id,
    principalType =
      runCatching { CallerPrincipalType.valueOf(principalType) }
        .getOrDefault(CallerPrincipalType.AI_MODEL),
    principalId = principalId,
    capability =
      runCatching { OasisCapability.valueOf(capability) }
        .getOrDefault(OasisCapability.READ_PROJECT_FILES),
    scopeProjectId = scopeProjectId,
    scopeIntegrationId = scopeIntegrationId,
    level =
      runCatching { PermissionDecisionLevel.valueOf(level) }
        .getOrDefault(PermissionDecisionLevel.ASK_EVERY_TIME),
    note = note,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun ScopedPermissionGrant.toEntity(): PermissionGrantEntity =
  PermissionGrantEntity(
    id = id,
    principalType = principalType.name,
    principalId = principalId,
    capability = capability.name,
    scopeProjectId = scopeProjectId,
    scopeIntegrationId = scopeIntegrationId,
    level = level.name,
    note = note,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun SecurityAuditLogEntity.toDomain(): SecurityAuditEvent =
  SecurityAuditEvent(
    id = id,
    timestampEpochMs = timestampEpochMs,
    eventType =
      runCatching { SecurityAuditEventType.valueOf(eventType) }
        .getOrDefault(SecurityAuditEventType.TOOL_REQUESTED),
    outcome =
      runCatching { AuditOutcome.valueOf(outcome) }
        .getOrDefault(AuditOutcome.DENIED),
    principalType =
      runCatching { CallerPrincipalType.valueOf(principalType) }
        .getOrDefault(CallerPrincipalType.AI_MODEL),
    principalId = principalId,
    principalDisplayName = principalDisplayName,
    projectId = projectId,
    capability = capability?.let { raw -> runCatching { OasisCapability.valueOf(raw) }.getOrNull() },
    integrationId = integrationId,
    toolName = toolName,
    summary = summary,
    details = details,
  )

fun SecurityAuditEvent.toEntity(): SecurityAuditLogEntity =
  SecurityAuditLogEntity(
    id = id,
    timestampEpochMs = timestampEpochMs,
    eventType = eventType.name,
    outcome = outcome.name,
    principalType = principalType.name,
    principalId = principalId,
    principalDisplayName = principalDisplayName,
    projectId = projectId,
    capability = capability?.name,
    integrationId = integrationId,
    toolName = toolName,
    summary = summary,
    details = details,
  )

@Entity(
  tableName = "mcp_servers",
  indices = [Index(value = ["updatedAtEpochMs"]), Index(value = ["projectScopeId"])],
)
data class McpServerEntity(
  @PrimaryKey val id: String,
  val name: String,
  val description: String,
  val transportType: String,
  val endpointUrl: String,
  val allowInsecureHttp: Boolean,
  val stdioCommand: String,
  val stdioArgs: String,
  val authMethod: String,
  val authHeaderName: String,
  val credentialId: String,
  val hasCredentials: Boolean,
  val maskedCredential: String?,
  val customHeadersJson: String,
  val timeoutMs: Long,
  val enabled: Boolean,
  val projectScopeId: String?,
  val defaultPermissionPolicy: String,
  val connectionState: String,
  val negotiatedProtocolVersion: String?,
  val serverTitle: String?,
  val serverVersion: String?,
  val serverCapabilitiesJson: String,
  val supportsTools: Boolean,
  val supportsResources: Boolean,
  val supportsPrompts: Boolean,
  val supportsListChanged: Boolean,
  val sessionId: String?,
  val lastConnectedAtEpochMs: Long?,
  val lastErrorMessage: String?,
  val lastLatencyMs: Long?,
  val reconnectAttempts: Int,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "mcp_discovered_tools",
  foreignKeys =
    [
      ForeignKey(
        entity = McpServerEntity::class,
        parentColumns = ["id"],
        childColumns = ["serverId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices =
    [
      Index(value = ["serverId"]),
      Index(value = ["serverId", "rawToolName"], unique = true),
    ],
)
data class McpToolEntity(
  @PrimaryKey val stableId: String,
  val serverId: String,
  val serverName: String,
  val rawToolName: String,
  val title: String?,
  val description: String,
  val inputSchemaJson: String,
  val schemaValid: Boolean,
  val schemaIssues: String?,
  val readOnlyHint: Boolean,
  val destructiveHint: Boolean,
  val idempotentHint: Boolean,
  val openWorldHint: Boolean,
  val discoveredAtEpochMs: Long,
  val available: Boolean,
  val permissionPolicy: String,
)

fun McpServerEntity.toDomain(): McpServerConfig =
  McpServerConfig(
    id = id,
    name = name,
    description = description,
    transportType = McpTransportType.fromStorageKey(transportType),
    endpointUrl = endpointUrl,
    allowInsecureHttp = allowInsecureHttp,
    stdioCommand = stdioCommand,
    stdioArgs = stdioArgs,
    authMethod = McpAuthMethod.fromStorageKey(authMethod),
    authHeaderName = authHeaderName,
    credentialId = credentialId,
    hasCredentials = hasCredentials,
    maskedCredential = maskedCredential,
    customHeadersJson = customHeadersJson,
    timeoutMs = timeoutMs,
    enabled = enabled,
    projectScopeId = projectScopeId,
    defaultPermissionPolicy = McpToolPermissionPolicy.fromStorageKey(defaultPermissionPolicy),
    connectionState = McpConnectionState.fromStorageKey(connectionState),
    negotiatedProtocolVersion = negotiatedProtocolVersion,
    serverTitle = serverTitle,
    serverVersion = serverVersion,
    serverCapabilitiesJson = serverCapabilitiesJson,
    supportsTools = supportsTools,
    supportsResources = supportsResources,
    supportsPrompts = supportsPrompts,
    supportsListChanged = supportsListChanged,
    sessionId = sessionId,
    lastConnectedAtEpochMs = lastConnectedAtEpochMs,
    lastErrorMessage = lastErrorMessage,
    lastLatencyMs = lastLatencyMs,
    reconnectAttempts = reconnectAttempts,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun McpServerConfig.toEntity(): McpServerEntity =
  McpServerEntity(
    id = id,
    name = name,
    description = description,
    transportType = transportType.name,
    endpointUrl = endpointUrl,
    allowInsecureHttp = allowInsecureHttp,
    stdioCommand = stdioCommand,
    stdioArgs = stdioArgs,
    authMethod = authMethod.name,
    authHeaderName = authHeaderName,
    credentialId = credentialId,
    hasCredentials = hasCredentials,
    maskedCredential = maskedCredential,
    customHeadersJson = customHeadersJson,
    timeoutMs = timeoutMs,
    enabled = enabled,
    projectScopeId = projectScopeId,
    defaultPermissionPolicy = defaultPermissionPolicy.name,
    connectionState = connectionState.name,
    negotiatedProtocolVersion = negotiatedProtocolVersion,
    serverTitle = serverTitle,
    serverVersion = serverVersion,
    serverCapabilitiesJson = serverCapabilitiesJson,
    supportsTools = supportsTools,
    supportsResources = supportsResources,
    supportsPrompts = supportsPrompts,
    supportsListChanged = supportsListChanged,
    sessionId = sessionId,
    lastConnectedAtEpochMs = lastConnectedAtEpochMs,
    lastErrorMessage = lastErrorMessage,
    lastLatencyMs = lastLatencyMs,
    reconnectAttempts = reconnectAttempts,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun McpToolEntity.toDomain(): McpDiscoveredTool =
  McpDiscoveredTool(
    stableId = stableId,
    serverId = serverId,
    serverName = serverName,
    rawToolName = rawToolName,
    title = title,
    description = description,
    inputSchemaJson = inputSchemaJson,
    schemaValid = schemaValid,
    schemaIssues = schemaIssues,
    readOnlyHint = readOnlyHint,
    destructiveHint = destructiveHint,
    idempotentHint = idempotentHint,
    openWorldHint = openWorldHint,
    discoveredAtEpochMs = discoveredAtEpochMs,
    available = available,
    permissionPolicy = McpToolPermissionPolicy.fromStorageKey(permissionPolicy),
  )

fun McpDiscoveredTool.toEntity(): McpToolEntity =
  McpToolEntity(
    stableId = stableId,
    serverId = serverId,
    serverName = serverName,
    rawToolName = rawToolName,
    title = title,
    description = description,
    inputSchemaJson = inputSchemaJson,
    schemaValid = schemaValid,
    schemaIssues = schemaIssues,
    readOnlyHint = readOnlyHint,
    destructiveHint = destructiveHint,
    idempotentHint = idempotentHint,
    openWorldHint = openWorldHint,
    discoveredAtEpochMs = discoveredAtEpochMs,
    available = available,
    permissionPolicy = permissionPolicy.name,
  )

@Entity(tableName = "mcp_preset_connections")
data class McpPresetConnectionEntity(
  @PrimaryKey val presetId: String,
  val enabled: Boolean,
  val clientId: String,
  val hasClientSecret: Boolean,
  val redirectUri: String,
  val enabledServicesCsv: String,
  val requestedScopesCsv: String,
  val grantedScopesCsv: String,
  val connectionStatus: String,
  val accountEmail: String?,
  val accountDisplayName: String?,
  val accountSubjectId: String?,
  val youtubeChannelId: String?,
  val youtubeChannelTitle: String?,
  val youtubeSubscriberCount: Long?,
  val youtubeVideoCount: Long?,
  val instagramAccountId: String? = null,
  val instagramUsername: String? = null,
  val instagramAccountType: String? = null,
  val instagramFollowersCount: Long? = null,
  val instagramMediaCount: Long? = null,
  val instagramTokenType: String? = null,
  val instagramLastTokenRefreshEpochMs: Long? = null,
  val instagramRateLimitPct: Int = 0,
  val instagramPublishQuotaUsed24h: Int? = null,
  val instagramPublishQuotaLimit24h: Int? = null,
  val higgsfieldApiBaseUrl: String = HiggsfieldSettings.DEFAULT_API_BASE_URL,
  val higgsfieldBalanceUsd: Double? = null,
  val higgsfieldBalanceNote: String? = null,
  val higgsfieldCatalogSource: String = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG.name,
  val higgsfieldCatalogUpdatedAtEpochMs: Long? = null,
  val higgsfieldSettingsJson: String = "{}",
  val defaultPermissionPolicy: String,
  val projectScopeId: String?,
  val toolPoliciesJson: String,
  val hasAccessToken: Boolean,
  val hasRefreshToken: Boolean,
  val maskedAccessToken: String?,
  val tokenExpiresAtEpochMs: Long?,
  val lastConnectedAtEpochMs: Long?,
  val lastHealthCheckAtEpochMs: Long?,
  val lastErrorMessage: String?,
  val updatedAtEpochMs: Long,
)

@Entity(tableName = "youtube_quota_state")
data class YouTubeQuotaStateEntity(
  @PrimaryKey val id: String,
  val quotaDayKey: String,
  val dailyLimitUnits: Int,
  val unitsUsedToday: Int,
  val isQuotaExhausted: Boolean,
  val lastExhaustedAtEpochMs: Long?,
  val lastQuotaErrorMessage: String?,
  val totalCallsToday: Int,
  val cacheHitsToday: Int,
  val updatedAtEpochMs: Long,
)

fun McpPresetConnectionEntity.toDomain(): McpPresetConnectionState {
  val parsedServices =
    enabledServicesCsv
      .split(',')
      .mapNotNull { GoogleServiceCategory.fromStorageKey(it) }
      .toSet()
  val parsedRequested =
    requestedScopesCsv
      .split(',')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .toSet()
  val parsedGranted =
    grantedScopesCsv
      .split(',')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .toSet()
  val parsedPolicies =
    runCatching {
      val obj = org.json.JSONObject(toolPoliciesJson.ifBlank { "{}" })
      buildMap<String, McpToolPermissionPolicy> {
        obj.keys().forEach { k ->
          put(k, McpToolPermissionPolicy.fromStorageKey(obj.optString(k)))
        }
      }
    }.getOrDefault(emptyMap())

  return McpPresetConnectionState(
    presetId = McpPresetId.fromStorageKey(presetId),
    enabled = enabled,
    clientId = clientId,
    hasClientSecret = hasClientSecret,
    redirectUri = redirectUri.ifBlank { McpPresetConnectionState.DEFAULT_OAUTH_REDIRECT_URI },
    enabledServices = parsedServices,
    requestedScopes = parsedRequested,
    grantedScopes = parsedGranted,
    connectionStatus = PresetConnectionStatus.fromStorageKey(connectionStatus),
    accountEmail = accountEmail,
    accountDisplayName = accountDisplayName,
    accountSubjectId = accountSubjectId,
    youtubeChannelId = youtubeChannelId,
    youtubeChannelTitle = youtubeChannelTitle,
    youtubeSubscriberCount = youtubeSubscriberCount,
    youtubeVideoCount = youtubeVideoCount,
    instagramAccountId = instagramAccountId,
    instagramUsername = instagramUsername,
    instagramAccountType = instagramAccountType,
    instagramFollowersCount = instagramFollowersCount,
    instagramMediaCount = instagramMediaCount,
    instagramTokenType = instagramTokenType,
    instagramLastTokenRefreshEpochMs = instagramLastTokenRefreshEpochMs,
    instagramRateLimitPct = instagramRateLimitPct,
    instagramPublishQuotaUsed24h = instagramPublishQuotaUsed24h,
    instagramPublishQuotaLimit24h = instagramPublishQuotaLimit24h,
    higgsfieldApiBaseUrl = higgsfieldApiBaseUrl.ifBlank { HiggsfieldSettings.DEFAULT_API_BASE_URL },
    higgsfieldBalanceUsd = higgsfieldBalanceUsd,
    higgsfieldBalanceNote = higgsfieldBalanceNote,
    higgsfieldCatalogSource = higgsfieldCatalogSource.ifBlank { HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG.name },
    higgsfieldCatalogUpdatedAtEpochMs = higgsfieldCatalogUpdatedAtEpochMs,
    higgsfieldSettingsJson = higgsfieldSettingsJson.ifBlank { "{}" },
    defaultPermissionPolicy = McpToolPermissionPolicy.fromStorageKey(defaultPermissionPolicy),
    projectScopeId = projectScopeId,
    toolPolicies = parsedPolicies,
    hasAccessToken = hasAccessToken,
    hasRefreshToken = hasRefreshToken,
    maskedAccessToken = maskedAccessToken,
    tokenExpiresAtEpochMs = tokenExpiresAtEpochMs,
    lastConnectedAtEpochMs = lastConnectedAtEpochMs,
    lastHealthCheckAtEpochMs = lastHealthCheckAtEpochMs,
    lastErrorMessage = lastErrorMessage,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun McpPresetConnectionState.toEntity(): McpPresetConnectionEntity {
  val policyObj = org.json.JSONObject()
  toolPolicies.forEach { (k, v) -> policyObj.put(k, v.name) }
  return McpPresetConnectionEntity(
    presetId = presetId.storageKey,
    enabled = enabled,
    clientId = clientId,
    hasClientSecret = hasClientSecret,
    redirectUri = redirectUri,
    enabledServicesCsv = enabledServices.joinToString(",") { it.id },
    requestedScopesCsv = requestedScopes.joinToString(","),
    grantedScopesCsv = grantedScopes.joinToString(","),
    connectionStatus = connectionStatus.name,
    accountEmail = accountEmail,
    accountDisplayName = accountDisplayName,
    accountSubjectId = accountSubjectId,
    youtubeChannelId = youtubeChannelId,
    youtubeChannelTitle = youtubeChannelTitle,
    youtubeSubscriberCount = youtubeSubscriberCount,
    youtubeVideoCount = youtubeVideoCount,
    instagramAccountId = instagramAccountId,
    instagramUsername = instagramUsername,
    instagramAccountType = instagramAccountType,
    instagramFollowersCount = instagramFollowersCount,
    instagramMediaCount = instagramMediaCount,
    instagramTokenType = instagramTokenType,
    instagramLastTokenRefreshEpochMs = instagramLastTokenRefreshEpochMs,
    instagramRateLimitPct = instagramRateLimitPct,
    instagramPublishQuotaUsed24h = instagramPublishQuotaUsed24h,
    instagramPublishQuotaLimit24h = instagramPublishQuotaLimit24h,
    higgsfieldApiBaseUrl = higgsfieldApiBaseUrl,
    higgsfieldBalanceUsd = higgsfieldBalanceUsd,
    higgsfieldBalanceNote = higgsfieldBalanceNote,
    higgsfieldCatalogSource = higgsfieldCatalogSource,
    higgsfieldCatalogUpdatedAtEpochMs = higgsfieldCatalogUpdatedAtEpochMs,
    higgsfieldSettingsJson = higgsfieldSettingsJson,
    defaultPermissionPolicy = defaultPermissionPolicy.name,
    projectScopeId = projectScopeId,
    toolPoliciesJson = policyObj.toString(),
    hasAccessToken = hasAccessToken,
    hasRefreshToken = hasRefreshToken,
    maskedAccessToken = maskedAccessToken,
    tokenExpiresAtEpochMs = tokenExpiresAtEpochMs,
    lastConnectedAtEpochMs = lastConnectedAtEpochMs,
    lastHealthCheckAtEpochMs = lastHealthCheckAtEpochMs,
    lastErrorMessage = lastErrorMessage,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun YouTubeQuotaStateEntity.toDomain(): YouTubeQuotaState =
  YouTubeQuotaState(
    id = id,
    quotaDayKey = quotaDayKey,
    dailyLimitUnits = dailyLimitUnits,
    unitsUsedToday = unitsUsedToday,
    isQuotaExhausted = isQuotaExhausted,
    lastExhaustedAtEpochMs = lastExhaustedAtEpochMs,
    lastQuotaErrorMessage = lastQuotaErrorMessage,
    totalCallsToday = totalCallsToday,
    cacheHitsToday = cacheHitsToday,
    updatedAtEpochMs = updatedAtEpochMs,
  )

fun YouTubeQuotaState.toEntity(): YouTubeQuotaStateEntity =
  YouTubeQuotaStateEntity(
    id = id,
    quotaDayKey = quotaDayKey,
    dailyLimitUnits = dailyLimitUnits,
    unitsUsedToday = unitsUsedToday,
    isQuotaExhausted = isQuotaExhausted,
    lastExhaustedAtEpochMs = lastExhaustedAtEpochMs,
    lastQuotaErrorMessage = lastQuotaErrorMessage,
    totalCallsToday = totalCallsToday,
    cacheHitsToday = cacheHitsToday,
    updatedAtEpochMs = updatedAtEpochMs,
  )

@Entity(
  tableName = "higgsfield_generation_jobs",
  indices =
    [
      Index(value = ["projectId", "createdAtEpochMs"]),
      Index(value = ["status"]),
      Index(value = ["idempotencyKey"], unique = true),
    ],
)
data class HiggsfieldGenerationJobEntity(
  @PrimaryKey val jobId: String,
  val providerRequestId: String? = null,
  val idempotencyKey: String,
  val projectId: String,
  val requestingPrincipal: String,
  val requestingModelId: String? = null,
  val modelId: String,
  val modelDisplayName: String,
  val presetId: String? = null,
  val generationType: String,
  val prompt: String,
  val status: String,
  val parametersJson: String = "{}",
  val referencesJson: String = "[]",
  val outputCount: Int = 1,
  val estimatedCostUsd: Double? = null,
  val isExactEstimate: Boolean = false,
  val costSummary: String = "",
  val statusUrl: String? = null,
  val cancelUrl: String? = null,
  val resultsJson: String = "[]",
  val savedProjectPathsJson: String = "[]",
  val errorMessage: String? = null,
  val billingNote: String? = null,
  val createdAtEpochMs: Long,
  val submittedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long,
  val completedAtEpochMs: Long? = null,
)

fun HiggsfieldGenerationJobEntity.toDomain(): HiggsfieldGenerationJob {
  val parsedRefs =
    runCatching {
      val arr = JSONArray(referencesJson.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val assetId = o.optString("assetId", "").trim()
          val publicUrl = o.optString("publicUrl", "").trim()
          if (assetId.isNotEmpty() && publicUrl.isNotEmpty()) {
            add(
              HiggsfieldReferenceAsset(
                assetId = assetId,
                projectId = o.optString("projectId", projectId),
                localRelativePath = o.optString("localRelativePath", "").takeIf { it.isNotBlank() },
                sourceResultJobId = o.optString("sourceResultJobId", "").takeIf { it.isNotBlank() },
                mediaKind = HiggsfieldMediaKind.fromStorageKey(o.optString("mediaKind", "IMAGE")),
                contentType = o.optString("contentType", "image/jpeg"),
                sizeBytes = o.optLong("sizeBytes", 0L),
                orderIndex = o.optInt("orderIndex", i),
                publicUrl = publicUrl,
                uploadedAtEpochMs = o.optLong("uploadedAtEpochMs", createdAtEpochMs),
                expiresAtEpochMs = if (o.has("expiresAtEpochMs") && !o.isNull("expiresAtEpochMs")) o.optLong("expiresAtEpochMs") else null,
              )
            )
          }
        }
      }
    }.getOrDefault(emptyList())

  val parsedResults =
    runCatching {
      val arr = JSONArray(resultsJson.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val url = o.optString("url", "").trim()
          if (url.isNotEmpty()) {
            add(
              HiggsfieldResultAsset(
                index = o.optInt("index", i),
                mediaKind = HiggsfieldMediaKind.fromStorageKey(o.optString("mediaKind", "IMAGE")),
                url = url,
                mimeType = o.optString("mimeType", "").takeIf { it.isNotBlank() },
                width = if (o.has("width") && !o.isNull("width")) o.optInt("width") else null,
                height = if (o.has("height") && !o.isNull("height")) o.optInt("height") else null,
                durationSec = if (o.has("durationSec") && !o.isNull("durationSec")) o.optDouble("durationSec") else null,
                expiresAtHint = o.optString("expiresAtHint", "").takeIf { it.isNotBlank() },
              )
            )
          }
        }
      }
    }.getOrDefault(emptyList())

  val parsedSavedPaths =
    runCatching {
      val arr = JSONArray(savedProjectPathsJson.ifBlank { "[]" })
      buildList {
        for (i in 0 until arr.length()) {
          val p = arr.optString(i, "").trim()
          if (p.isNotEmpty()) add(p)
        }
      }
    }.getOrDefault(emptyList())

  return HiggsfieldGenerationJob(
    jobId = jobId,
    providerRequestId = providerRequestId,
    idempotencyKey = idempotencyKey,
    projectId = projectId,
    requestingPrincipal = requestingPrincipal,
    requestingModelId = requestingModelId,
    modelId = modelId,
    modelDisplayName = modelDisplayName,
    presetId = presetId,
    generationType = HiggsfieldGenerationType.fromStorageKey(generationType),
    prompt = prompt,
    status = HiggsfieldJobStatus.fromStorageKey(status),
    parametersJson = parametersJson.ifBlank { "{}" },
    references = parsedRefs,
    outputCount = outputCount,
    estimatedCostUsd = estimatedCostUsd,
    isExactEstimate = isExactEstimate,
    costSummary = costSummary,
    statusUrl = statusUrl,
    cancelUrl = cancelUrl,
    results = parsedResults,
    savedProjectPaths = parsedSavedPaths,
    errorMessage = errorMessage,
    billingNote = billingNote,
    createdAtEpochMs = createdAtEpochMs,
    submittedAtEpochMs = submittedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
  )
}

fun HiggsfieldGenerationJob.toEntity(): HiggsfieldGenerationJobEntity {
  val refsArr = JSONArray()
  references.forEach { r ->
    refsArr.put(
      JSONObject()
        .put("assetId", r.assetId)
        .put("projectId", r.projectId)
        .put("localRelativePath", r.localRelativePath ?: JSONObject.NULL)
        .put("sourceResultJobId", r.sourceResultJobId ?: JSONObject.NULL)
        .put("mediaKind", r.mediaKind.storageKey)
        .put("contentType", r.contentType)
        .put("sizeBytes", r.sizeBytes)
        .put("orderIndex", r.orderIndex)
        .put("publicUrl", r.publicUrl)
        .put("uploadedAtEpochMs", r.uploadedAtEpochMs)
        .put("expiresAtEpochMs", r.expiresAtEpochMs ?: JSONObject.NULL)
    )
  }

  val resultsArr = JSONArray()
  results.forEach { res ->
    resultsArr.put(
      JSONObject()
        .put("index", res.index)
        .put("mediaKind", res.mediaKind.storageKey)
        .put("url", res.url)
        .put("mimeType", res.mimeType ?: JSONObject.NULL)
        .put("width", res.width ?: JSONObject.NULL)
        .put("height", res.height ?: JSONObject.NULL)
        .put("durationSec", res.durationSec ?: JSONObject.NULL)
        .put("expiresAtHint", res.expiresAtHint ?: JSONObject.NULL)
    )
  }

  val savedArr = JSONArray()
  savedProjectPaths.forEach { savedArr.put(it) }

  return HiggsfieldGenerationJobEntity(
    jobId = jobId,
    providerRequestId = providerRequestId,
    idempotencyKey = idempotencyKey,
    projectId = projectId,
    requestingPrincipal = requestingPrincipal,
    requestingModelId = requestingModelId,
    modelId = modelId,
    modelDisplayName = modelDisplayName,
    presetId = presetId,
    generationType = generationType.storageKey,
    prompt = prompt,
    status = status.storageKey,
    parametersJson = parametersJson,
    referencesJson = refsArr.toString(),
    outputCount = outputCount,
    estimatedCostUsd = estimatedCostUsd,
    isExactEstimate = isExactEstimate,
    costSummary = costSummary,
    statusUrl = statusUrl,
    cancelUrl = cancelUrl,
    resultsJson = resultsArr.toString(),
    savedProjectPathsJson = savedArr.toString(),
    errorMessage = errorMessage,
    billingNote = billingNote,
    createdAtEpochMs = createdAtEpochMs,
    submittedAtEpochMs = submittedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs,
  )
}

@Entity(tableName = "mother_session_configs")
data class MotherSessionEntity(
  @PrimaryKey val id: String = MotherSession.DEFAULT_ID,
  val sessionId: String,
  val projectId: String? = null,
  val status: String,
  val activeEnvironment: String,
  val deviceControlEnabled: Boolean = false,
  val allowBrowserSession: Boolean = true,
  val maxConcurrentAgents: Int = 4,
  val allowedAndroidPackagesJson: String = "[]",
  val lastErrorMessage: String? = null,
  val recoveryNotice: String? = null,
  val wasActiveBeforeExit: Boolean = false,
  val startedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long,
)

@Entity(
  tableName = "mother_action_history",
  indices = [
    Index(value = ["timestampEpochMs"]),
    Index(value = ["sessionId", "timestampEpochMs"]),
  ],
)
data class MotherActionRecordEntity(
  @PrimaryKey val id: String,
  val sessionId: String,
  val projectId: String? = null,
  val agentId: String,
  val agentLabel: String,
  val environment: String,
  val actionType: String,
  val targetSummary: String,
  val outcome: String,
  val requiredApproval: Boolean = false,
  val errorMessage: String? = null,
  val timestampEpochMs: Long,
)

fun MotherSessionEntity.toDomain(): MotherSession {
  val packages =
    runCatching {
      val arr = JSONArray(allowedAndroidPackagesJson.ifBlank { "[]" })
      buildSet {
        for (i in 0 until arr.length()) {
          val pkg = arr.optString(i, "").trim()
          if (pkg.isNotEmpty()) add(pkg)
        }
      }
    }.getOrDefault(emptySet())
  return MotherSession(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    status = MotherSessionStatus.fromStorageKey(status),
    activeEnvironment = MotherEnvironmentType.fromStorageKey(activeEnvironment),
    deviceControlEnabled = deviceControlEnabled,
    allowBrowserSession = allowBrowserSession,
    maxConcurrentAgents = maxConcurrentAgents.coerceIn(1, 8),
    allowedAndroidPackages = packages,
    lastErrorMessage = lastErrorMessage,
    recoveryNotice = recoveryNotice,
    wasActiveBeforeExit = wasActiveBeforeExit,
    startedAtEpochMs = startedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun MotherSession.toEntity(): MotherSessionEntity {
  val pkgArray = JSONArray()
  allowedAndroidPackages.sorted().forEach { pkgArray.put(it) }
  return MotherSessionEntity(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    status = status.name,
    activeEnvironment = activeEnvironment.storageKey,
    deviceControlEnabled = deviceControlEnabled,
    allowBrowserSession = allowBrowserSession,
    maxConcurrentAgents = maxConcurrentAgents.coerceIn(1, 8),
    allowedAndroidPackagesJson = pkgArray.toString(),
    lastErrorMessage = lastErrorMessage,
    recoveryNotice = recoveryNotice,
    wasActiveBeforeExit = wasActiveBeforeExit,
    startedAtEpochMs = startedAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
  )
}

fun MotherActionRecordEntity.toDomain(): MotherActionRecord =
  MotherActionRecord(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    agentId = agentId,
    agentLabel = agentLabel,
    environment = MotherEnvironmentType.fromStorageKey(environment),
    actionType = MotherActionType.fromStorageKey(actionType),
    targetSummary = targetSummary,
    outcome = MotherActionOutcome.fromStorageKey(outcome),
    requiredApproval = requiredApproval,
    errorMessage = errorMessage,
    timestampEpochMs = timestampEpochMs,
  )

fun MotherActionRecord.toEntity(): MotherActionRecordEntity =
  MotherActionRecordEntity(
    id = id,
    sessionId = sessionId,
    projectId = projectId,
    agentId = agentId,
    agentLabel = agentLabel,
    environment = environment.storageKey,
    actionType = actionType.name,
    targetSummary = targetSummary,
    outcome = outcome.name,
    requiredApproval = requiredApproval,
    errorMessage = errorMessage,
    timestampEpochMs = timestampEpochMs,
  )
