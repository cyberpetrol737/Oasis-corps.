package com.example.data.runtime

import com.example.domain.model.DependencyInspectionReport
import com.example.domain.model.DependencyInstallState
import com.example.domain.model.DependencyItemStatus
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType
import java.io.File
import org.json.JSONObject

/**
 * Inspects project dependency manifests (`package.json`, lockfiles, `requirements.txt`,
 * `CMakeLists.txt`, `build.gradle.kts`) inside the confined workspace directory without
 * silently altering declared package versions or faking installations.
 */
object DependencyInspector {

  private val nodeLockfiles = listOf("package-lock.json", "pnpm-lock.yaml", "yarn.lock", "bun.lockb")

  fun inspect(
    project: Project,
    projectRoot: File,
    files: List<ProjectFile>,
  ): DependencyInspectionReport {
    val filesByPath = files.filter { !it.isDirectory }.associateBy { it.path }
    val hasPrebuiltDist =
      File(projectRoot, "dist/index.html").isFile ||
        File(projectRoot, "build/index.html").isFile ||
        "dist/index.html" in filesByPath ||
        "build/index.html" in filesByPath

    val pkgFile = filesByPath["package.json"]
    val diskPkg = File(projectRoot, "package.json")
    if (pkgFile != null || diskPkg.isFile) {
      val rawPkg =
        if (diskPkg.isFile) runCatching { diskPkg.readText() }.getOrNull() else pkgFile?.content
      return inspectPackageJson(
        projectRoot = projectRoot,
        filesByPath = filesByPath,
        rawPkg = rawPkg.orEmpty(),
        hasPrebuiltDist = hasPrebuiltDist,
      )
    }

    val reqFile = filesByPath["requirements.txt"]
    val diskReq = File(projectRoot, "requirements.txt")
    if (project.type == ProjectType.PYTHON || reqFile != null || diskReq.isFile) {
      val rawReq =
        if (diskReq.isFile) runCatching { diskReq.readText() }.getOrNull() else reqFile?.content
      val items =
        rawReq
          .orEmpty()
          .lines()
          .map { it.trim() }
          .filter { it.isNotEmpty() && !it.startsWith("#") }
          .map { line ->
            val pkgName = line.split(Regex("[=<>!~\\[]"), limit = 2).first().trim()
            DependencyItemStatus(
              name = pkgName,
              declaredSpec = line,
              state = DependencyInstallState.TOOL_UNAVAILABLE,
              detail = "pip / Python 3 runtime is not installed in the Android app sandbox.",
            )
          }
      return DependencyInspectionReport(
        packageManager = "pip",
        manifestPath = if (reqFile != null || diskReq.isFile) "requirements.txt" else null,
        items = items,
        missingCount = items.size,
        canInstallInSandbox = false,
        summary =
          if (items.isEmpty()) "No Python dependencies listed, but Python 3 interpreter is unavailable on-device."
          else "${items.size} Python package(s) declared in requirements.txt; pip runtime unavailable on Android.",
      )
    }

    if (project.type == ProjectType.ANDROID_APP || project.framework == ProjectFramework.KOTLIN_COMPOSE) {
      return DependencyInspectionReport(
        packageManager = "Gradle",
        manifestPath = if ("app/build.gradle.kts" in filesByPath) "app/build.gradle.kts" else "build.gradle.kts",
        items = emptyList(),
        missingCount = 0,
        canInstallInSandbox = false,
        summary = "Android Gradle project; dependencies resolve during the cloud/remote APK build stage.",
      )
    }

    if (project.type == ProjectType.CPP) {
      return DependencyInspectionReport(
        packageManager = "CMake",
        manifestPath = if ("CMakeLists.txt" in filesByPath) "CMakeLists.txt" else null,
        items = emptyList(),
        missingCount = 0,
        canInstallInSandbox = false,
        summary = "Native C/C++ workspace; CMake/Clang toolchain is unavailable on-device.",
      )
    }

    return DependencyInspectionReport(
      packageManager = null,
      manifestPath = null,
      hasPrebuiltDist = hasPrebuiltDist,
      items = emptyList(),
      missingCount = 0,
      canInstallInSandbox = false,
      summary = "Zero external runtime dependencies required.",
    )
  }

  private fun inspectPackageJson(
    projectRoot: File,
    filesByPath: Map<String, ProjectFile>,
    rawPkg: String,
    hasPrebuiltDist: Boolean,
  ): DependencyInspectionReport {
    val lockfile =
      nodeLockfiles.firstOrNull { candidate ->
        candidate in filesByPath || File(projectRoot, candidate).isFile
      }
    val parsed = runCatching { JSONObject(rawPkg) }.getOrNull()
    if (parsed == null) {
      return DependencyInspectionReport(
        packageManager = "npm",
        manifestPath = "package.json",
        lockfilePath = lockfile,
        hasPrebuiltDist = hasPrebuiltDist,
        items = emptyList(),
        missingCount = 1,
        canInstallInSandbox = false,
        summary = "Unable to parse package.json to inspect dependencies.",
      )
    }

    val items = mutableListOf<DependencyItemStatus>()
    fun collect(sectionKey: String, isDev: Boolean) {
      val obj = parsed.optJSONObject(sectionKey) ?: return
      val keys = obj.keys()
      while (keys.hasNext()) {
        val pkgName = keys.next()
        val spec = obj.optString(pkgName, "*")
        val installedOnDisk =
          File(projectRoot, "node_modules/$pkgName/package.json").isFile ||
            File(projectRoot, "node_modules/$pkgName").isDirectory
        val state =
          when {
            installedOnDisk -> DependencyInstallState.SATISFIED
            hasPrebuiltDist -> DependencyInstallState.NOT_APPLICABLE
            else -> DependencyInstallState.MISSING
          }
        val detail =
          when (state) {
            DependencyInstallState.SATISFIED -> "Found in workspace node_modules/$pkgName"
            DependencyInstallState.NOT_APPLICABLE -> "Pre-built dist/ output available"
            DependencyInstallState.MISSING -> "Missing from node_modules/; requires npm/Node.js bundler"
            DependencyInstallState.TOOL_UNAVAILABLE -> "Package manager unavailable"
          }
        items +=
          DependencyItemStatus(
            name = pkgName,
            declaredSpec = spec,
            isDevDependency = isDev,
            state = state,
            detail = detail,
          )
      }
    }
    collect("dependencies", isDev = false)
    collect("devDependencies", isDev = true)

    val missing = items.count { it.state == DependencyInstallState.MISSING }
    val summary =
      when {
        items.isEmpty() -> "package.json declares no external npm packages."
        missing == 0 && hasPrebuiltDist ->
          "Pre-built bundle present (${items.size} package(s) declared${lockfile?.let { ", lockfile: $it" }.orEmpty()})."
        missing == 0 ->
          "All ${items.size} package(s) present in workspace node_modules${lockfile?.let { " (lockfile: $it)" }.orEmpty()}."
        else ->
          "$missing of ${items.size} package(s) missing in node_modules" +
            (lockfile?.let { " (respecting lockfile $it)" } ?: "") +
            ". Node.js/npm installer is unavailable inside Android sandbox."
      }

    return DependencyInspectionReport(
      packageManager = "npm",
      manifestPath = "package.json",
      lockfilePath = lockfile,
      hasPrebuiltDist = hasPrebuiltDist,
      items = items,
      missingCount = missing,
      canInstallInSandbox = false,
      summary = summary,
    )
  }
}
