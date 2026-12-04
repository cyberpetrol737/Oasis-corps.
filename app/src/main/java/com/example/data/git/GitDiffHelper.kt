package com.example.data.git

import com.example.data.workspace.WorkspaceDiffEngine
import com.example.domain.model.DiffLineType
import com.example.domain.model.GitChangeKind
import com.example.domain.model.GitChangedFileDiff
import com.example.domain.model.GitConflictEntry
import java.io.File
import org.eclipse.jgit.api.Status
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.dircache.DirCacheEntry
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.util.io.DisabledOutputStream

/**
 * Shared diff, tree blob reader, and 3-way conflict extractor backed by JGit + WorkspaceDiffEngine.
 */
internal object GitDiffHelper {

  private const val MAX_DIFF_TEXT_BYTES = 750_000

  fun readBlobText(repo: Repository, objectId: ObjectId?): String? {
    if (objectId == null || ObjectId.zeroId() == objectId) return null
    val loader = repo.open(objectId)
    val size = loader.size
    if (size > MAX_DIFF_TEXT_BYTES) {
      return "[Large file · $size bytes — diff preview omitted]"
    }
    val bytes = loader.bytes
    if (bytes.any { it == 0.toByte() }) {
      return "[Binary file · ${bytes.size} bytes]"
    }
    return bytes.toString(Charsets.UTF_8)
  }

  fun readFileAtCommit(repo: Repository, commit: RevCommit, path: String): String? {
    val walk = TreeWalk.forPath(repo, path, commit.tree) ?: return null
    return walk.use { tw -> readBlobText(repo, tw.getObjectId(0)) }
  }

  fun readDiskText(workTree: File, path: String): String? {
    val file = File(workTree, path)
    if (!file.exists() || !file.isFile) return null
    val len = file.length()
    if (len > MAX_DIFF_TEXT_BYTES) {
      return "[Large file · $len bytes — diff preview omitted]"
    }
    val bytes = file.readBytes()
    if (bytes.any { it == 0.toByte() }) {
      return "[Binary file · ${bytes.size} bytes]"
    }
    return bytes.toString(Charsets.UTF_8)
  }

  fun listFilesAtCommit(repo: Repository, commit: RevCommit): Map<String, ObjectId> {
    val result = linkedMapOf<String, ObjectId>()
    TreeWalk(repo).use { tw ->
      tw.addTree(commit.tree)
      tw.isRecursive = true
      while (tw.next()) {
        result[tw.pathString] = tw.getObjectId(0)
      }
    }
    return result
  }

  fun diffCommits(
    repo: Repository,
    oldCommit: RevCommit?,
    newCommit: RevCommit,
  ): List<GitChangedFileDiff> {
    repo.newObjectReader().use { reader ->
      val oldTreeIter =
        if (oldCommit != null) {
          CanonicalTreeParser().apply { reset(reader, oldCommit.tree.id) }
        } else {
          EmptyTreeIterator()
        }
      val newTreeIter = CanonicalTreeParser().apply { reset(reader, newCommit.tree.id) }

      DiffFormatter(DisabledOutputStream.INSTANCE).use { formatter ->
        formatter.setRepository(repo)
        formatter.setDetectRenames(true)
        val entries = formatter.scan(oldTreeIter, newTreeIter)
        return entries.map { entry ->
          val changeKind =
            when (entry.changeType) {
              DiffEntry.ChangeType.ADD -> GitChangeKind.ADDED
              DiffEntry.ChangeType.DELETE -> GitChangeKind.DELETED
              DiffEntry.ChangeType.RENAME -> GitChangeKind.RENAMED
              DiffEntry.ChangeType.COPY -> GitChangeKind.ADDED
              else -> GitChangeKind.MODIFIED
            }
          val path =
            if (entry.changeType == DiffEntry.ChangeType.DELETE) entry.oldPath
            else entry.newPath
          val oldText =
            if (entry.changeType == DiffEntry.ChangeType.ADD || entry.oldId?.toObjectId() == ObjectId.zeroId()) {
              null
            } else {
              readBlobText(repo, entry.oldId?.toObjectId())
            }
          val newText =
            if (entry.changeType == DiffEntry.ChangeType.DELETE || entry.newId?.toObjectId() == ObjectId.zeroId()) {
              null
            } else {
              readBlobText(repo, entry.newId?.toObjectId())
            }
          buildDiffModel(path = path, changeKind = changeKind, oldText = oldText, newText = newText)
        }
      }
    }
  }

  fun diffWorkingTreeToHead(
    repo: Repository,
    status: Status,
    filterPath: String? = null,
  ): List<GitChangedFileDiff> {
    val headId = repo.resolve(Constants.HEAD)
    val headCommit =
      headId?.let { id ->
        RevWalk(repo).use { rw -> rw.parseCommit(id) }
      }

    val allPaths =
      sortedSetOf<String>().apply {
        addAll(status.conflicting)
        addAll(status.added)
        addAll(status.changed)
        addAll(status.removed)
        addAll(status.modified)
        addAll(status.missing)
        addAll(status.untracked)
      }

    val selectedPaths =
      if (filterPath.isNullOrBlank()) allPaths
      else allPaths.filter { it == filterPath }.toSet()

    return selectedPaths.map { path ->
      val oldText = headCommit?.let { readFileAtCommit(repo, it, path) }
      val newText = readDiskText(repo.workTree, path)
      val changeKind =
        when {
          path in status.conflicting -> GitChangeKind.CONFLICTING
          newText == null && (path in status.removed || path in status.missing) -> GitChangeKind.DELETED
          oldText == null && (path in status.untracked || path in status.added) -> GitChangeKind.ADDED
          else -> GitChangeKind.MODIFIED
        }
      buildDiffModel(path = path, changeKind = changeKind, oldText = oldText, newText = newText)
    }
  }

  fun readConflictsFromIndex(repo: Repository, workTree: File): List<GitConflictEntry> {
    val dc = repo.readDirCache()
    val grouped = linkedMapOf<String, MutableMap<Int, DirCacheEntry>>()
    for (i in 0 until dc.entryCount) {
      val entry = dc.getEntry(i)
      if (entry.stage > 0) {
        grouped.getOrPut(entry.pathString) { linkedMapOf() }[entry.stage] = entry
      }
    }
    if (grouped.isEmpty()) return emptyList()

    val mergeHead = runCatching { repo.readMergeHeads()?.firstOrNull()?.name?.take(7) }.getOrNull()
    val theirsLabel = mergeHead?.let { "Incoming ($it)" } ?: "Incoming (Theirs)"

    return grouped.entries.map { (path, stages) ->
      GitConflictEntry(
        path = path,
        baseContent = readBlobText(repo, stages[DirCacheEntry.STAGE_1]?.objectId),
        oursContent = readBlobText(repo, stages[DirCacheEntry.STAGE_2]?.objectId),
        theirsContent = readBlobText(repo, stages[DirCacheEntry.STAGE_3]?.objectId),
        workingTreeContent = readDiskText(workTree, path),
        oursLabel = "Current (${repo.branch ?: "HEAD"})",
        theirsLabel = theirsLabel,
      )
    }
  }

  private fun buildDiffModel(
    path: String,
    changeKind: GitChangeKind,
    oldText: String?,
    newText: String?,
  ): GitChangedFileDiff {
    val lines = WorkspaceDiffEngine.computeLineDiff(oldText, newText)
    return GitChangedFileDiff(
      path = path,
      changeKind = changeKind,
      oldContent = oldText,
      newContent = newText,
      diffLines = lines,
      addedLines = lines.count { it.type == DiffLineType.ADDED },
      removedLines = lines.count { it.type == DiffLineType.REMOVED },
    )
  }
}
