package com.example.data.workspace

import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectValidation
import com.example.data.storage.ProjectRepository
import com.example.domain.model.ChangeOperationType
import com.example.domain.model.ChangeSetApplyReport
import com.example.domain.model.ChangeSetStatus
import com.example.domain.model.DiffLineType
import com.example.domain.model.FileChangeDecision
import com.example.domain.model.PreparedFileChangeInput
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectActivityType
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.WorkspaceChangeSet
import com.example.domain.model.WorkspaceFileChangeEntry
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Prepares, diffs, reviews, conflict-checks, and applies or rejects workspace file change sets.
 * Never fabricates AI suggestions; validates every change against real project files and
 * detects manual edits or unsaved editor buffers before mutating workspace state.
 */
class WorkspaceChangeReviewService(
  private val projectRepository: ProjectRepository,
  private val fileService: ProjectFileService,
) {

  suspend fun prepareChangeSet(
    projectId: String,
    inputs: List<PreparedFileChangeInput>,
    summary: String,
    conversationId: String? = null,
    messageId: String? = null,
    providerName: String? = null,
    modelId: String? = null,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): ProjectOperationResult<WorkspaceChangeSet> =
    withContext(Dispatchers.IO) {
      val project =
        projectRepository.getProjectById(projectId)
          ?: return@withContext ProjectOperationResult.Error("Project not found: $projectId")

      if (inputs.isEmpty()) {
        return@withContext ProjectOperationResult.Error("Change set must contain at least one file entry.")
      }

      val existingFiles = projectRepository.getFilesForProject(projectId).associateBy { it.path }
      val entries = mutableListOf<WorkspaceFileChangeEntry>()
      val seenPaths = linkedSetOf<String>()

      for (input in inputs) {
        val validPath =
          ProjectValidation.validateRelativePath(input.path).getOrElse {
            return@withContext ProjectOperationResult.Error(
              "Invalid path \"${input.path}\": ${it.message ?: "rejected"}"
            )
          }
        if (!seenPaths.add(validPath)) {
          return@withContext ProjectOperationResult.Error("Duplicate path in change set: $validPath")
        }

        val existingRecord = existingFiles[validPath]
        if (existingRecord?.isDirectory == true) {
          return@withContext ProjectOperationResult.Error("Target path is a directory: $validPath")
        }

        val liveContent: String? =
          when {
            unsavedEditorFiles.containsKey(validPath) -> unsavedEditorFiles[validPath]
            existingRecord != null -> {
              when (val read = fileService.readFile(projectId, validPath)) {
                is ProjectOperationResult.Success -> read.data.content
                is ProjectOperationResult.Error -> existingRecord.content
              }
            }
            else -> null
          }

        val resolvedOp: ChangeOperationType
        val proposedContent: String?
        when (input.operation) {
          ChangeOperationType.DELETE -> {
            if (existingRecord == null) {
              return@withContext ProjectOperationResult.Error("Cannot delete missing file: $validPath")
            }
            resolvedOp = ChangeOperationType.DELETE
            proposedContent = null
          }
          ChangeOperationType.CREATE -> {
            if (existingRecord != null) {
              resolvedOp = ChangeOperationType.MODIFY
            } else {
              resolvedOp = ChangeOperationType.CREATE
            }
            proposedContent = input.proposedContent ?: ""
          }
          ChangeOperationType.MODIFY -> {
            resolvedOp =
              if (existingRecord == null) ChangeOperationType.CREATE
              else ChangeOperationType.MODIFY
            proposedContent = input.proposedContent ?: ""
          }
        }

        val baseHash = WorkspaceDiffEngine.sha256(liveContent)
        val proposedHash = WorkspaceDiffEngine.sha256(proposedContent)
        val diffLines = WorkspaceDiffEngine.computeLineDiff(liveContent, proposedContent)
        val addedCount = diffLines.count { it.type == DiffLineType.ADDED }
        val removedCount = diffLines.count { it.type == DiffLineType.REMOVED }

        entries +=
          WorkspaceFileChangeEntry(
            path = validPath,
            operation = resolvedOp,
            originalContent = liveContent,
            proposedContent = proposedContent,
            baseContentHash = baseHash,
            proposedContentHash = proposedHash,
            decision = FileChangeDecision.PENDING,
            conflictReason = null,
            diffLines = diffLines,
            addedLines = addedCount,
            removedLines = removedCount,
          )
      }

      val now = System.currentTimeMillis()
      val changeSet =
        WorkspaceChangeSet(
          id = UUID.randomUUID().toString(),
          projectId = project.id,
          conversationId = conversationId,
          messageId = messageId,
          providerName = providerName,
          modelId = modelId,
          summary = summary.trim().ifEmpty { "Prepared ${entries.size} file change(s)" },
          status = ChangeSetStatus.PENDING,
          entries = entries,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )

      projectRepository.saveChangeSet(changeSet)
      projectRepository.updateProject(
        project = project.copy(updatedAtEpochMs = now),
        activity =
          ProjectActivityEvent(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            type = ProjectActivityType.CHANGE_SET_PREPARED,
            summary =
              "Prepared change set (${entries.size} file(s)): ${entries.joinToString(", ") { it.path }}",
            timestampEpochMs = now,
          ),
      )

      ProjectOperationResult.Success(changeSet)
    }

  /**
   * Evaluates live conflicts for a change set against current persisted project files
   * AND any unsaved manual edits currently open in the code editor.
   */
  fun evaluateConflicts(
    changeSet: WorkspaceChangeSet,
    currentFiles: List<ProjectFile>,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): WorkspaceChangeSet {
    val fileByPath = currentFiles.associateBy { it.path }
    val evaluatedEntries =
      changeSet.entries.map { entry ->
        if (entry.decision == FileChangeDecision.APPLIED ||
          entry.decision == FileChangeDecision.REJECTED
        ) {
          entry.copy(conflictReason = null)
        } else {
          val conflict = detectEntryConflict(entry, fileByPath[entry.path], unsavedEditorFiles[entry.path])
          if (conflict != null) {
            entry.copy(decision = FileChangeDecision.CONFLICT, conflictReason = conflict)
          } else {
            entry.copy(decision = FileChangeDecision.PENDING, conflictReason = null)
          }
        }
      }
    return changeSet.copy(
      entries = evaluatedEntries,
      status = computeChangeSetStatus(evaluatedEntries),
    )
  }

  suspend fun applySingleFileChange(
    projectId: String,
    changeSetId: String,
    path: String,
    forceOverwriteConflicts: Boolean = false,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): ProjectOperationResult<ChangeSetApplyReport> =
    applyEntriesInternal(
      projectId = projectId,
      changeSetId = changeSetId,
      targetPaths = setOf(path),
      forceOverwriteConflicts = forceOverwriteConflicts,
      unsavedEditorFiles = unsavedEditorFiles,
    )

  suspend fun applyChangeSet(
    projectId: String,
    changeSetId: String,
    forceOverwriteConflicts: Boolean = false,
    unsavedEditorFiles: Map<String, String> = emptyMap(),
  ): ProjectOperationResult<ChangeSetApplyReport> =
    applyEntriesInternal(
      projectId = projectId,
      changeSetId = changeSetId,
      targetPaths = null,
      forceOverwriteConflicts = forceOverwriteConflicts,
      unsavedEditorFiles = unsavedEditorFiles,
    )

  private suspend fun applyEntriesInternal(
    projectId: String,
    changeSetId: String,
    targetPaths: Set<String>?,
    forceOverwriteConflicts: Boolean,
    unsavedEditorFiles: Map<String, String>,
  ): ProjectOperationResult<ChangeSetApplyReport> =
    withContext(Dispatchers.IO) {
      val project =
        projectRepository.getProjectById(projectId)
          ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val stored =
        projectRepository.getChangeSetById(changeSetId)
          ?: return@withContext ProjectOperationResult.Error("Change set not found.")
      if (stored.projectId != projectId) {
        return@withContext ProjectOperationResult.Error("Change set does not belong to this project.")
      }

      val liveFiles = projectRepository.getFilesForProject(projectId).associateBy { it.path }
      val applied = mutableListOf<String>()
      val conflicts = mutableListOf<String>()
      val errors = mutableListOf<String>()
      val updatedEntries = mutableListOf<WorkspaceFileChangeEntry>()

      for (entry in stored.entries) {
        val targeted = targetPaths == null || entry.path in targetPaths
        if (!targeted ||
          entry.decision == FileChangeDecision.APPLIED ||
          entry.decision == FileChangeDecision.REJECTED
        ) {
          updatedEntries += entry
          continue
        }

        val currentDisk =
          liveFiles[entry.path]?.let { record ->
            if (record.isDirectory) record
            else {
              when (val read = fileService.readFile(projectId, entry.path)) {
                is ProjectOperationResult.Success -> read.data
                is ProjectOperationResult.Error -> record
              }
            }
          }

        val conflictMessage =
          detectEntryConflict(entry, currentDisk, unsavedEditorFiles[entry.path])
        if (conflictMessage != null && !forceOverwriteConflicts) {
          conflicts += entry.path
          updatedEntries +=
            entry.copy(decision = FileChangeDecision.CONFLICT, conflictReason = conflictMessage)
          continue
        }

        val opResult: ProjectOperationResult<*> =
          when (entry.operation) {
            ChangeOperationType.CREATE -> {
              if (currentDisk != null && !currentDisk.isDirectory) {
                fileService.writeFile(projectId, entry.path, entry.proposedContent.orEmpty())
              } else {
                fileService.createFile(projectId, entry.path, entry.proposedContent.orEmpty())
              }
            }
            ChangeOperationType.MODIFY -> {
              fileService.writeFile(projectId, entry.path, entry.proposedContent.orEmpty())
            }
            ChangeOperationType.DELETE -> {
              fileService.deleteFile(projectId, entry.path)
            }
          }

        when (opResult) {
          is ProjectOperationResult.Success -> {
            applied += entry.path
            updatedEntries +=
              entry.copy(decision = FileChangeDecision.APPLIED, conflictReason = null)
          }
          is ProjectOperationResult.Error -> {
            errors += "${entry.path}: ${opResult.message}"
            updatedEntries +=
              entry.copy(decision = FileChangeDecision.CONFLICT, conflictReason = opResult.message)
          }
        }
      }

      val now = System.currentTimeMillis()
      val refreshedChangeSet =
        stored.copy(
          entries = updatedEntries,
          status = computeChangeSetStatus(updatedEntries),
          updatedAtEpochMs = now,
        )
      projectRepository.saveChangeSet(refreshedChangeSet)

      if (applied.isNotEmpty()) {
        val modelTag = refreshedChangeSet.modelId?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
        projectRepository.updateProject(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEvent(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.CHANGE_SET_APPLIED,
              summary = "Applied ${applied.size} change(s): ${applied.joinToString(", ")}$modelTag",
              timestampEpochMs = now,
            ),
        )
      }

      if (applied.isEmpty() && conflicts.isNotEmpty() && errors.isEmpty()) {
        return@withContext ProjectOperationResult.Error(
          "Conflict detected on ${conflicts.joinToString(", ")}. Review manual edits or force overwrite."
        )
      }
      if (applied.isEmpty() && errors.isNotEmpty()) {
        return@withContext ProjectOperationResult.Error(errors.first())
      }

      ProjectOperationResult.Success(
        ChangeSetApplyReport(
          changeSet = refreshedChangeSet,
          appliedPaths = applied,
          skippedConflicts = conflicts,
          errors = errors,
        )
      )
    }

  suspend fun rejectSingleFileChange(
    projectId: String,
    changeSetId: String,
    path: String,
  ): ProjectOperationResult<WorkspaceChangeSet> =
    rejectEntriesInternal(projectId, changeSetId, setOf(path))

  suspend fun rejectChangeSet(
    projectId: String,
    changeSetId: String,
  ): ProjectOperationResult<WorkspaceChangeSet> =
    rejectEntriesInternal(projectId, changeSetId, null)

  private suspend fun rejectEntriesInternal(
    projectId: String,
    changeSetId: String,
    targetPaths: Set<String>?,
  ): ProjectOperationResult<WorkspaceChangeSet> =
    withContext(Dispatchers.IO) {
      val project =
        projectRepository.getProjectById(projectId)
          ?: return@withContext ProjectOperationResult.Error("Project not found.")
      val stored =
        projectRepository.getChangeSetById(changeSetId)
          ?: return@withContext ProjectOperationResult.Error("Change set not found.")
      if (stored.projectId != projectId) {
        return@withContext ProjectOperationResult.Error("Change set does not belong to this project.")
      }

      val rejectedPaths = mutableListOf<String>()
      val updatedEntries =
        stored.entries.map { entry ->
          val targeted = targetPaths == null || entry.path in targetPaths
          if (targeted && entry.decision != FileChangeDecision.APPLIED && entry.decision != FileChangeDecision.REJECTED) {
            rejectedPaths += entry.path
            entry.copy(decision = FileChangeDecision.REJECTED, conflictReason = null)
          } else {
            entry
          }
        }

      val now = System.currentTimeMillis()
      val next =
        stored.copy(
          entries = updatedEntries,
          status = computeChangeSetStatus(updatedEntries),
          updatedAtEpochMs = now,
        )
      projectRepository.saveChangeSet(next)

      if (rejectedPaths.isNotEmpty()) {
        projectRepository.updateProject(
          project = project.copy(updatedAtEpochMs = now),
          activity =
            ProjectActivityEvent(
              id = UUID.randomUUID().toString(),
              projectId = projectId,
              type = ProjectActivityType.CHANGE_SET_REJECTED,
              summary = "Rejected ${rejectedPaths.size} proposed change(s): ${rejectedPaths.joinToString(", ")}",
              timestampEpochMs = now,
            ),
        )
      }

      ProjectOperationResult.Success(next)
    }

  private fun detectEntryConflict(
    entry: WorkspaceFileChangeEntry,
    currentDiskFile: ProjectFile?,
    unsavedBufferContent: String?,
  ): String? {
    if (currentDiskFile?.isDirectory == true) {
      return "A folder exists at ${entry.path}."
    }

    val currentDiskContent = currentDiskFile?.content
    val currentDiskHash = WorkspaceDiffEngine.sha256(currentDiskContent)

    if (unsavedBufferContent != null) {
      val bufferHash = WorkspaceDiffEngine.sha256(unsavedBufferContent)
      if (bufferHash != entry.baseContentHash && bufferHash != entry.proposedContentHash) {
        return "Unsaved manual edits exist in ${entry.path}."
      }
    }

    return when {
      entry.operation == ChangeOperationType.CREATE && currentDiskFile != null -> {
        if (currentDiskHash == entry.baseContentHash || currentDiskHash == entry.proposedContentHash) null
        else "File ${entry.path} was created manually after this change set was prepared."
      }
      entry.operation == ChangeOperationType.DELETE && currentDiskFile == null -> {
        "File ${entry.path} was already removed manually."
      }
      entry.operation == ChangeOperationType.MODIFY &&
        entry.originalContent != null &&
        currentDiskFile == null -> {
        "Target file ${entry.path} was deleted manually after this change set was prepared."
      }
      currentDiskHash != entry.baseContentHash && currentDiskHash != entry.proposedContentHash -> {
        "File ${entry.path} changed in workspace since this change set was prepared."
      }
      else -> null
    }
  }

  private fun computeChangeSetStatus(entries: List<WorkspaceFileChangeEntry>): ChangeSetStatus {
    if (entries.isEmpty()) return ChangeSetStatus.PENDING
    val hasConflict = entries.any { it.decision == FileChangeDecision.CONFLICT }
    if (hasConflict) return ChangeSetStatus.CONFLICT
    val appliedCount = entries.count { it.decision == FileChangeDecision.APPLIED }
    val rejectedCount = entries.count { it.decision == FileChangeDecision.REJECTED }
    val pendingCount = entries.count { it.decision == FileChangeDecision.PENDING }

    return when {
      appliedCount == entries.size -> ChangeSetStatus.APPLIED
      rejectedCount == entries.size -> ChangeSetStatus.REJECTED
      appliedCount > 0 && (pendingCount > 0 || rejectedCount > 0) -> ChangeSetStatus.PARTIALLY_APPLIED
      pendingCount == 0 && appliedCount == 0 -> ChangeSetStatus.REJECTED
      else -> ChangeSetStatus.PENDING
    }
  }
}
