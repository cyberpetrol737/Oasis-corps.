package com.example.data.teams

import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.security.SecretFilePolicy
import com.example.data.storage.ProjectRepository
import com.example.data.workspace.WorkspaceChangeReviewService
import com.example.data.workspace.WorkspaceDiffEngine
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.TeamConflictResolution
import com.example.domain.model.TeamFileConflict
import com.example.domain.model.TeamFileLock
import com.example.domain.model.TeamMemberConfig
import com.example.domain.model.TeamSession
import com.example.domain.model.TeamTask
import com.example.domain.model.WorkspaceChangeSet
import java.util.UUID

sealed interface FileLockAcquireResult {
  data class Acquired(val session: TeamSession, val baseHashes: Map<String, String>) : FileLockAcquireResult
  data class LockedByTeammate(val lock: TeamFileLock, val reason: String) : FileLockAcquireResult
}

data class MemberStageResult(
  val session: TeamSession,
  val changeSet: WorkspaceChangeSet?,
  val conflicts: List<TeamFileConflict>,
  val blockedPaths: List<String>,
)

/**
 * Coordinates shared workspace file locking, conflict detection, diff generation,
 * and staging through Oasis's existing [WorkspaceChangeReviewService] and [ProjectFileService].
 * Never clones separate per-agent workspaces; all team members inspect and modify the same project.
 */
class TeamFileCoordinator(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
  private val changeReviewService: WorkspaceChangeReviewService,
) {

  suspend fun captureBaseHashes(
    projectId: String,
    paths: Collection<String>,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): Map<String, String> {
    val filesByPath = projectRepository.getFilesForProject(projectId).associateBy { it.path }
    val out = linkedMapOf<String, String>()
    paths.forEach { raw ->
      val valid = ProjectValidation.validateRelativePath(raw).getOrNull() ?: return@forEach
      if (SecretFilePolicy.isSecretFilePath(valid)) return@forEach
      val content =
        when {
          unsavedEditorFiles.containsKey(valid) -> unsavedEditorFiles[valid]
          filesByPath[valid] != null && filesByPath[valid]?.isDirectory == false ->
            (fileService.readFile(projectId, valid) as? ProjectOperationResult.Success)?.data?.content
              ?: filesByPath[valid]?.content
          else -> null
        }
      out[valid] = WorkspaceDiffEngine.sha256(content)
    }
    return out
  }

  suspend fun acquireFileLocks(
    session: TeamSession,
    member: TeamMemberConfig,
    taskId: String,
    paths: Collection<String>,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): FileLockAcquireResult {
    val cleanPaths =
      paths.mapNotNull { ProjectValidation.validateRelativePath(it).getOrNull() }
        .filterNot { SecretFilePolicy.isSecretFilePath(it) }
        .distinct()

    if (cleanPaths.isEmpty()) {
      return FileLockAcquireResult.Acquired(session, emptyMap())
    }

    for (path in cleanPaths) {
      val holder =
        session.activeLocks.firstOrNull { lock ->
          lock.path == path && lock.ownerMemberId != member.memberId
        }
      if (holder != null) {
        return FileLockAcquireResult.LockedByTeammate(
          lock = holder,
          reason =
            "File '$path' is currently locked by '${holder.ownerMemberName}' (task ${holder.taskId}).",
        )
      }
    }

    val hashes = captureBaseHashes(session.projectId, cleanPaths, unsavedEditorFiles)
    val now = System.currentTimeMillis()
    val retainedLocks =
      session.activeLocks.filterNot { lock ->
        lock.ownerMemberId == member.memberId && lock.path in cleanPaths
      }
    val addedLocks =
      cleanPaths.map { path ->
        TeamFileLock(
          path = path,
          ownerMemberId = member.memberId,
          ownerMemberName = member.customName,
          taskId = taskId,
          baseContentHash = hashes[path].orEmpty(),
          acquiredAtEpochMs = now,
        )
      }
    return FileLockAcquireResult.Acquired(
      session = session.copy(activeLocks = retainedLocks + addedLocks, updatedAtEpochMs = now),
      baseHashes = hashes,
    )
  }

  fun releaseLocksForMemberOrTask(
    session: TeamSession,
    memberId: String? = null,
    taskId: String? = null,
  ): TeamSession {
    val filtered =
      session.activeLocks.filterNot { lock ->
        (memberId != null && lock.ownerMemberId == memberId) ||
          (taskId != null && lock.taskId == taskId)
      }
    return session.copy(
      activeLocks = filtered,
      updatedAtEpochMs = System.currentTimeMillis(),
    )
  }

  suspend fun stageMemberChangesWithConflictCheck(
    session: TeamSession,
    projectId: String,
    member: TeamMemberConfig,
    task: TeamTask,
    inputs: List<PreparedFileChangeInput>,
    summary: String,
    baseHashes: Map<String, String>,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): MemberStageResult {
    if (!member.canEditFiles || inputs.isEmpty()) {
      return MemberStageResult(session = session, changeSet = null, conflicts = emptyList(), blockedPaths = emptyList())
    }

    val filesByPath = projectRepository.getFilesForProject(projectId).associateBy { it.path }
    val safeInputs = mutableListOf<PreparedFileChangeInput>()
    val detectedConflicts = mutableListOf<TeamFileConflict>()
    val blocked = mutableListOf<String>()
    val now = System.currentTimeMillis()

    for (input in inputs) {
      val validPath = ProjectValidation.validateRelativePath(input.path).getOrNull()
      if (validPath == null) {
        blocked += input.path
        continue
      }
      if (SecretFilePolicy.isSecretFilePath(validPath)) {
        blocked += validPath
        continue
      }

      val holder = session.activeLocks.firstOrNull { it.path == validPath && it.ownerMemberId != member.memberId }
      val currentRecord = filesByPath[validPath]
      val currentWorkspaceContent =
        when {
          unsavedEditorFiles.containsKey(validPath) -> unsavedEditorFiles[validPath]
          currentRecord != null && !currentRecord.isDirectory ->
            (fileService.readFile(projectId, validPath) as? ProjectOperationResult.Success)?.data?.content
              ?: currentRecord.content
          else -> null
        }
      val currentHash = WorkspaceDiffEngine.sha256(currentWorkspaceContent)
      val expectedBaseHash =
        baseHashes[validPath]
          ?: session.activeLocks.firstOrNull { it.path == validPath && it.ownerMemberId == member.memberId }?.baseContentHash

      val conflictReason: String? =
        when {
          holder != null ->
            "Concurrent lock held by teammate '${holder.ownerMemberName}' on $validPath."
          unsavedEditorFiles.containsKey(validPath) && expectedBaseHash != null && currentHash != expectedBaseHash ->
            "Unsaved manual user edits in $validPath diverge from ${member.customName}'s base snapshot."
          expectedBaseHash != null && currentHash != expectedBaseHash ->
            "$validPath changed in the shared workspace after ${member.customName} started editing."
          else -> null
        }

      if (conflictReason != null) {
        val diff = WorkspaceDiffEngine.computeLineDiff(currentWorkspaceContent, input.proposedContent)
        detectedConflicts +=
          TeamFileConflict(
            id = "tconf_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            sessionId = session.id,
            projectId = projectId,
            path = validPath,
            taskId = task.id,
            proposingMemberId = member.memberId,
            proposingMemberName = member.customName,
            baseContentHash = expectedBaseHash ?: currentHash,
            currentWorkspaceHash = currentHash,
            currentWorkspaceContent = currentWorkspaceContent,
            proposedContent = input.proposedContent,
            operation = input.operation,
            reason = conflictReason,
            diffLines = diff,
            resolution = TeamConflictResolution.PENDING,
            createdAtEpochMs = now,
          )
      } else {
        safeInputs += input.copy(path = validPath)
      }
    }

    var stagedChangeSet: WorkspaceChangeSet? = null
    if (safeInputs.isNotEmpty()) {
      val res =
        changeReviewService.prepareChangeSet(
          projectId = projectId,
          inputs = safeInputs,
          summary = "[Team: ${member.customName}] $summary",
          conversationId = session.id,
          messageId = task.id,
          providerName = member.providerName,
          modelId = "${member.customName} · ${member.modelId}",
          unsavedEditorFiles = unsavedEditorFiles,
        )
      if (res is ProjectOperationResult.Success) {
        stagedChangeSet = res.data
      }
    }

    val nextSession =
      if (detectedConflicts.isEmpty()) session
      else session.copy(conflicts = session.conflicts + detectedConflicts, updatedAtEpochMs = now)

    return MemberStageResult(
      session = nextSession,
      changeSet = stagedChangeSet,
      conflicts = detectedConflicts,
      blockedPaths = blocked,
    )
  }

  suspend fun resolveConflict(
    session: TeamSession,
    conflictId: String,
    resolution: TeamConflictResolution,
    resolvedBy: String = "User",
  ): ProjectOperationResult<TeamSession> {
    val conflict =
      session.conflicts.firstOrNull { it.id == conflictId }
        ?: return ProjectOperationResult.Error("Conflict not found.")
    if (resolution == TeamConflictResolution.PENDING) {
      return ProjectOperationResult.Error("Select Accept, Keep Current, or Reject.")
    }

    if (resolution == TeamConflictResolution.ACCEPT_INCOMING) {
      val validPath =
        ProjectValidation.validateRelativePath(conflict.path).getOrElse {
          return ProjectOperationResult.Error(it.message ?: "Invalid conflict path.")
        }
      if (SecretFilePolicy.isSecretFilePath(validPath)) {
        return ProjectOperationResult.Error(SecretFilePolicy.secretBlockReason(validPath))
      }
      val existing = projectRepository.getFilesForProject(session.projectId).firstOrNull { it.path == validPath }
      val opResult: ProjectOperationResult<*> =
        when (conflict.operation) {
          ChangeOperationType.DELETE -> fileService.deleteFile(session.projectId, validPath)
          ChangeOperationType.CREATE ->
            if (existing != null && !existing.isDirectory) {
              fileService.writeFile(session.projectId, validPath, conflict.proposedContent.orEmpty())
            } else {
              fileService.createFile(session.projectId, validPath, conflict.proposedContent.orEmpty())
            }
          ChangeOperationType.MODIFY ->
            if (existing == null) {
              fileService.createFile(session.projectId, validPath, conflict.proposedContent.orEmpty())
            } else {
              fileService.writeFile(session.projectId, validPath, conflict.proposedContent.orEmpty())
            }
        }
      if (opResult is ProjectOperationResult.Error) {
        return ProjectOperationResult.Error(opResult.message)
      }
    }

    val now = System.currentTimeMillis()
    val updatedConflicts =
      session.conflicts.map { c ->
        if (c.id == conflictId) {
          c.copy(
            resolution = resolution,
            resolvedBy = resolvedBy,
            resolvedAtEpochMs = now,
          )
        } else c
      }
    val nextSession =
      session.copy(
        conflicts = updatedConflicts,
        activeLocks = session.activeLocks.filterNot { it.path == conflict.path },
        updatedAtEpochMs = now,
      )
    projectRepository.saveTeamSession(nextSession)

    projectRepository.getProjectById(session.projectId)?.let { proj ->
      projectRepository.updateProject(
        project = proj.copy(updatedAtEpochMs = now),
        activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = proj.id,
            type = ProjectActivityType.CHANGE_SET_APPLIED,
            summary = "Resolved team conflict on ${conflict.path} (${resolution.label})",
            timestampEpochMs = now,
          ),
      )
    }

    return ProjectOperationResult.Success(nextSession)
  }
}
