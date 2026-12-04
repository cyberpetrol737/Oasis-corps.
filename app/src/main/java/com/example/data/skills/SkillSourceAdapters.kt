package com.example.data.skills

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.DiscoveredRepoSkillCandidate
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.SkillRegistryCatalogEntry
import com.example.domain.model.SkillSourceInfo
import com.example.domain.model.SkillSourceType
import com.example.domain.model.SkillTrustLevel
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.eclipse.jgit.api.Git
import org.json.JSONArray
import org.json.JSONObject

data class InspectedSkillCandidatePackage(
  val candidate: DiscoveredRepoSkillCandidate,
  val rawFiles: Map<String, ByteArray>,
)

interface SkillCatalogSourceAdapter {
  val sourceType: SkillSourceType
  suspend fun fetchCatalog(endpointUrl: String): ProjectOperationResult<List<SkillRegistryCatalogEntry>>
}

/**
 * Modular source adapters for discovering & inspecting Agent Skills from:
 * - Public Git repositories (multi-skill & single-skill repo scanning via JGit)
 * - ZIP / .skill archives (Zip-Slip-guarded)
 * - Local directories / imported file trees
 * - Extensible agentskills.io-compatible JSON registries (honest offline/network reporting; zero mock fallback)
 */
class GitRepositorySkillAdapter(
  private val appContext: Context,
) {
  suspend fun inspectGitRepository(
    repoUrl: String,
    branch: String? = null,
    subpathFilter: String? = null,
  ): ProjectOperationResult<List<InspectedSkillCandidatePackage>> =
    withContext(Dispatchers.IO) {
      val cleanUrl = repoUrl.trim()
      if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("file://", ignoreCase = true)) {
        return@withContext ProjectOperationResult.Error(
          "Repository URL must use HTTPS (or local file:// repository for offline/test verification)."
        )
      }

      val stagingDir = File(appContext.cacheDir, "oasis_skill_git_${UUID.randomUUID().toString().take(8)}")
      var git: Git? = null
      try {
        stagingDir.mkdirs()
        val cloneCmd =
          Git.cloneRepository()
            .setURI(cleanUrl)
            .setDirectory(stagingDir)
            .setDepth(1)
            .setTimeout(25)
        if (!branch.isNullOrBlank()) {
          cloneCmd.setBranch(branch.trim())
        }
        git = cloneCmd.call()
        val headCommit =
          runCatching {
            git.repository.resolve("HEAD")?.name()
          }.getOrNull()
        val resolvedBranch =
          branch?.trim()?.takeIf { it.isNotEmpty() }
            ?: runCatching { git.repository.branch }.getOrNull()

        val found =
          scanDirectoryTreeForSkills(
            rootDir = stagingDir,
            subpathFilter = subpathFilter,
            buildSourceInfo = { relSubpath ->
              SkillSourceInfo(
                sourceType = SkillSourceType.GIT_REPOSITORY,
                location = cleanUrl,
                repositoryBranch = resolvedBranch,
                repositorySubpath = relSubpath.takeIf { it.isNotBlank() },
                commitHash = headCommit,
              )
            },
          )
        if (found.isEmpty()) {
          ProjectOperationResult.Error(
            "Repository cloned cleanly, but no SKILL.md skill directories were found."
          )
        } else {
          ProjectOperationResult.Success(found)
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          "Could not inspect Git repository: ${e.message ?: "network or repository error"}"
        )
      } finally {
        runCatching { git?.close() }
        runCatching { stagingDir.deleteRecursively() }
      }
    }

  companion object {
    fun scanDirectoryTreeForSkills(
      rootDir: File,
      subpathFilter: String? = null,
      buildSourceInfo: (relativeSubpath: String) -> SkillSourceInfo,
    ): List<InspectedSkillCandidatePackage> {
      if (!rootDir.isDirectory) return emptyList()
      val filterNorm = subpathFilter?.trim()?.trim('/')?.takeIf { it.isNotEmpty() }

      val skillMdFiles =
        rootDir.walkTopDown()
          .onEnter { dir -> dir.name != ".git" && dir.name != "node_modules" && dir.name != ".gradle" }
          .filter { it.isFile && it.name == "SKILL.md" }
          .toList()
          .sortedBy { it.parentFile.relativeTo(rootDir).invariantSeparatorsPath }

      val candidates = mutableListOf<InspectedSkillCandidatePackage>()
      for (mdFile in skillMdFiles) {
        val skillRoot = mdFile.parentFile ?: continue
        val relSubpath =
          if (skillRoot == rootDir) ""
          else skillRoot.relativeTo(rootDir).invariantSeparatorsPath
        if (filterNorm != null && relSubpath != filterNorm && !relSubpath.startsWith("$filterNorm/")) {
          continue
        }
        val dirFiles = collectSkillFiles(skillRoot)
        val dirName =
          if (relSubpath.isNotBlank()) relSubpath.substringAfterLast('/')
          else rootDir.name.ifBlank { "" }
        val enforceDirMatch = relSubpath.isNotBlank()
        val parsed =
          AgentSkillStandardParser.parseSkillPackage(
            directoryName = dirName,
            files = dirFiles,
            enforceDirectoryMatch = enforceDirMatch,
          )
        val srcInfo = buildSourceInfo(relSubpath)
        val deps = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter)
        val security =
          SkillSecurityInspector.inspectPackage(
            parsed = parsed,
            files = dirFiles,
            sourceInfo = srcInfo,
          )
        val candidate =
          DiscoveredRepoSkillCandidate(
            candidateId = UUID.randomUUID().toString(),
            directoryName = dirName.ifBlank { parsed.frontmatter.name },
            relativeSubpath = relSubpath,
            parsedPackage = parsed,
            securityInspection = security,
            dependencies = deps,
            sourceInfo = srcInfo,
          )
        candidates += InspectedSkillCandidatePackage(candidate = candidate, rawFiles = dirFiles)
      }
      return candidates
    }

    fun collectSkillFiles(skillRoot: File): Map<String, ByteArray> {
      val map = linkedMapOf<String, ByteArray>()
      skillRoot.walkTopDown()
        .onEnter { dir -> dir.name != ".git" }
        .filter { it.isFile }
        .sortedBy { it.relativeTo(skillRoot).invariantSeparatorsPath }
        .forEach { file ->
          val rel = file.relativeTo(skillRoot).invariantSeparatorsPath
          map[rel] = file.readBytes()
        }
      return map
    }
  }
}

class ZipArchiveSkillAdapter(
  private val storage: SkillArtifactStorage,
) {
  fun inspectZipStream(
    inputStream: InputStream,
    sourceLabel: String,
  ): ProjectOperationResult<List<InspectedSkillCandidatePackage>> {
    val entriesRes = storage.readZipEntriesSafely(inputStream)
    val allEntries =
      when (entriesRes) {
        is ProjectOperationResult.Success -> entriesRes.data
        is ProjectOperationResult.Error -> return entriesRes
      }
    return inspectRelativeFileMap(
      allEntries = allEntries,
      sourceInfoFactory = { subpath ->
        SkillSourceInfo(
          sourceType = SkillSourceType.ZIP_ARCHIVE,
          location = sourceLabel,
          repositorySubpath = subpath.takeIf { it.isNotBlank() },
        )
      },
    )
  }

  fun inspectRelativeFileMap(
    allEntries: Map<String, ByteArray>,
    sourceInfoFactory: (subpath: String) -> SkillSourceInfo,
  ): ProjectOperationResult<List<InspectedSkillCandidatePackage>> {
    val skillRoots =
      allEntries.keys
        .filter { path -> path == "SKILL.md" || path.endsWith("/SKILL.md") }
        .map { path -> if (path == "SKILL.md") "" else path.removeSuffix("/SKILL.md") }
        .distinct()
        .sorted()

    if (skillRoots.isEmpty()) {
      return ProjectOperationResult.Error("No SKILL.md found inside the package.")
    }

    val candidates =
      skillRoots.map { rootPrefix ->
        val prefixSlash = if (rootPrefix.isEmpty()) "" else "$rootPrefix/"
        val scopedFiles = linkedMapOf<String, ByteArray>()
        allEntries.forEach { (path, bytes) ->
          if (rootPrefix.isEmpty() || path.startsWith(prefixSlash)) {
            val rel = if (rootPrefix.isEmpty()) path else path.removePrefix(prefixSlash)
            if (rel.isNotEmpty() && !rel.endsWith("/SKILL.md")) {
              scopedFiles[rel] = bytes
            } else if (rel == "SKILL.md") {
              scopedFiles[rel] = bytes
            }
          }
        }
        val dirName = rootPrefix.substringAfterLast('/', "").ifBlank { "" }
        val parsed =
          AgentSkillStandardParser.parseSkillPackage(
            directoryName = dirName,
            files = scopedFiles,
            enforceDirectoryMatch = rootPrefix.isNotEmpty(),
          )
        val srcInfo = sourceInfoFactory(rootPrefix)
        val deps = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter)
        val security =
          SkillSecurityInspector.inspectPackage(
            parsed = parsed,
            files = scopedFiles,
            sourceInfo = srcInfo,
          )
        val candidate =
          DiscoveredRepoSkillCandidate(
            candidateId = UUID.randomUUID().toString(),
            directoryName = dirName.ifBlank { parsed.frontmatter.name },
            relativeSubpath = rootPrefix,
            parsedPackage = parsed,
            securityInspection = security,
            dependencies = deps,
            sourceInfo = srcInfo,
          )
        InspectedSkillCandidatePackage(candidate = candidate, rawFiles = scopedFiles)
      }

    return ProjectOperationResult.Success(candidates)
  }
}

class LocalDirectorySkillAdapter(
  private val appContext: Context,
) {
  fun inspectDirectory(directory: File): ProjectOperationResult<List<InspectedSkillCandidatePackage>> {
    if (!directory.exists() || !directory.isDirectory) {
      return ProjectOperationResult.Error("Directory does not exist: ${directory.name}")
    }
    val mdFiles =
      directory.walkTopDown()
        .onEnter { it.name != ".git" }
        .filter { it.isFile && it.name == "SKILL.md" }
        .toList()
        .sortedBy { it.parentFile.relativeTo(directory).invariantSeparatorsPath }

    if (mdFiles.isEmpty()) {
      return ProjectOperationResult.Error("Selected directory does not contain SKILL.md.")
    }

    val candidates =
      mdFiles.mapNotNull { md ->
        val skillRoot = md.parentFile ?: return@mapNotNull null
        val relSubpath =
          if (skillRoot == directory) ""
          else skillRoot.relativeTo(directory).invariantSeparatorsPath
        val files = collectFiles(skillRoot)
        val dirName = skillRoot.name
        val parsed =
          AgentSkillStandardParser.parseSkillPackage(
            directoryName = dirName,
            files = files,
            enforceDirectoryMatch = true,
          )
        val srcInfo =
          SkillSourceInfo(
            sourceType = SkillSourceType.LOCAL_DIRECTORY,
            location = directory.name,
            repositorySubpath = relSubpath.takeIf { it.isNotBlank() },
          )
        val deps = SkillDependencyAnalyzer.extractDependencies(parsed.frontmatter)
        val security =
          SkillSecurityInspector.inspectPackage(
            parsed = parsed,
            files = files,
            sourceInfo = srcInfo,
          )
        InspectedSkillCandidatePackage(
          candidate =
            DiscoveredRepoSkillCandidate(
              candidateId = UUID.randomUUID().toString(),
              directoryName = dirName,
              relativeSubpath = relSubpath,
              parsedPackage = parsed,
              securityInspection = security,
              dependencies = deps,
              sourceInfo = srcInfo,
            ),
          rawFiles = files,
        )
      }
    return ProjectOperationResult.Success(candidates)
  }

  fun resolveDisplayName(uri: Uri): String {
    runCatching {
      appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
          val n = cursor.getString(idx)
          if (!n.isNullOrBlank()) return n
        }
      }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "imported-skill"
  }

  private fun collectFiles(root: File): Map<String, ByteArray> {
    val map = linkedMapOf<String, ByteArray>()
    root.walkTopDown()
      .onEnter { it.name != ".git" }
      .filter { it.isFile }
      .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
      .forEach { file ->
        map[file.relativeTo(root).invariantSeparatorsPath] = file.readBytes()
      }
    return map
  }
}

/**
 * Extensible HTTP adapter for compatible Agent Skills JSON registries.
 * Never returns fake/placeholder items when offline or unreachable — reports network failures honestly.
 */
class HttpRegistrySkillAdapter(
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .build(),
) : SkillCatalogSourceAdapter {
  override val sourceType: SkillSourceType = SkillSourceType.REGISTRY_CATALOG

  override suspend fun fetchCatalog(endpointUrl: String): ProjectOperationResult<List<SkillRegistryCatalogEntry>> =
    withContext(Dispatchers.IO) {
      val cleanUrl = endpointUrl.trim()
      if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://localhost", ignoreCase = true) && !cleanUrl.startsWith("http://127.0.0.1", ignoreCase = true)) {
        return@withContext ProjectOperationResult.Error(
          "Registry URL must use HTTPS (or local loopback for development)."
        )
      }
      try {
        val req =
          Request.Builder()
            .url(cleanUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "OasisCorp-SkillsEngine/1.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) {
            return@withContext ProjectOperationResult.Error(
              "Registry endpoint returned HTTP ${resp.code} (${resp.message})."
            )
          }
          val bodyStr = resp.body?.string().orEmpty()
          if (bodyStr.isBlank()) {
            return@withContext ProjectOperationResult.Error("Registry returned an empty response.")
          }
          val entries = parseRegistryJson(bodyStr, cleanUrl)
          if (entries.isEmpty()) {
            ProjectOperationResult.Error("Registry responded successfully, but contained 0 valid skill entries.")
          } else {
            ProjectOperationResult.Success(entries)
          }
        }
      } catch (e: Exception) {
        ProjectOperationResult.Error(
          "Registry unreachable: ${e.message ?: "check network connectivity or registry URL"}"
        )
      }
    }

  companion object {
    fun parseRegistryJson(rawJson: String, registryUrl: String): List<SkillRegistryCatalogEntry> {
      val trimmed = rawJson.trim()
      val arr: JSONArray =
        if (trimmed.startsWith("[")) {
          JSONArray(trimmed)
        } else {
          val obj = JSONObject(trimmed)
          obj.optJSONArray("skills") ?: obj.optJSONArray("items") ?: JSONArray()
        }
      val registryTitle =
        if (trimmed.startsWith("{")) {
          JSONObject(trimmed).optString("name", registryUrl)
        } else {
          registryUrl
        }
      return buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val name = o.optString("name").trim()
          val desc = o.optString("description").trim()
          val sourceUrl = o.optString("sourceUrl", o.optString("repository", o.optString("url"))).trim()
          if (name.isEmpty() || sourceUrl.isEmpty()) continue
          val catsArr = o.optJSONArray("categories") ?: o.optJSONArray("tags")
          val cats =
            if (catsArr != null) {
              (0 until catsArr.length()).mapNotNull { catsArr.optString(it).trim().takeIf { c -> c.isNotEmpty() } }
            } else {
              o.optString("category").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
          val trust =
            when (o.optString("trust").trim().lowercase()) {
              "verified" -> SkillTrustLevel.VERIFIED
              "known_publisher", "official" -> SkillTrustLevel.KNOWN_PUBLISHER
              "community" -> SkillTrustLevel.COMMUNITY
              else -> SkillTrustLevel.UNKNOWN_UNVERIFIED
            }
          add(
            SkillRegistryCatalogEntry(
              id = o.optString("id").ifBlank { "$name-$i" },
              name = name,
              description = desc,
              author = o.optString("author").takeIf { it.isNotBlank() },
              version = o.optString("version").takeIf { it.isNotBlank() },
              license = o.optString("license").takeIf { it.isNotBlank() },
              categories = cats,
              trustLevel = trust,
              sourceUrl = sourceUrl,
              subpath = o.optString("subpath").takeIf { it.isNotBlank() },
              registryName = registryTitle,
            )
          )
        }
      }
    }
  }
}

class SkillSourceAdapterRegistry(
  val gitAdapter: GitRepositorySkillAdapter,
  val zipAdapter: ZipArchiveSkillAdapter,
  val localDirAdapter: LocalDirectorySkillAdapter,
  val registryAdapter: SkillCatalogSourceAdapter = HttpRegistrySkillAdapter(),
)
