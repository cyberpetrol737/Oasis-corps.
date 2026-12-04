package com.example.data.runtime

import com.example.domain.model.DependencyInspectionReport
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.ProjectType
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import java.io.File
import java.net.BindException
import java.util.UUID
import org.json.JSONObject

data class RuntimeInspectContext(
  val project: Project,
  val projectRoot: File,
  val files: List<ProjectFile>,
  val config: ProjectPreviewConfig,
  val snapshotVersion: String,
)

data class RuntimeAdapterDetection(
  val adapter: ProjectRuntimeAdapter,
  val isMatch: Boolean,
  val isExecutableInHost: Boolean,
  val priority: Int,
  val entryPath: String?,
  val entryCandidates: List<String>,
  val statusMessage: String,
  val unsupportedReason: String? = null,
)

sealed interface RuntimeStartResult {
  data class Started(
    val server: LocalWebPreviewServer,
    val entryPath: String,
    val previewUrl: String,
    val boundPort: Int,
    val snapshotVersion: String,
    val dependencyReport: DependencyInspectionReport,
    val diagnostics: List<RuntimeDiagnostic>,
  ) : RuntimeStartResult

  data class Failed(
    val terminalState: PreviewLifecycleState,
    val message: String,
    val entryPath: String?,
    val dependencyReport: DependencyInspectionReport?,
    val diagnostics: List<RuntimeDiagnostic>,
  ) : RuntimeStartResult
}

interface ProjectRuntimeAdapter {
  val adapterId: String
  val adapterName: String
  val supportedRuntimeLabel: String
  val isExecutionSupportedInHost: Boolean

  fun detect(context: RuntimeInspectContext): RuntimeAdapterDetection

  fun inspectDependencies(context: RuntimeInspectContext): DependencyInspectionReport? =
    DependencyInspector.inspect(context.project, context.projectRoot, context.files)

  fun start(
    context: RuntimeInspectContext,
    onLiveDiagnostic: (
      RuntimeDiagnosticSeverity,
      RuntimeDiagnosticCategory,
      String,
      String?,
      Int?,
    ) -> Unit,
    onUnexpectedStop: (Throwable) -> Unit,
  ): RuntimeStartResult

  fun reload(
    server: LocalWebPreviewServer,
    context: RuntimeInspectContext,
  ): RuntimeStartResult

  fun stop(server: LocalWebPreviewServer) {
    server.stop()
  }
}

class RuntimeAdapterRegistry(
  private val adapters: List<ProjectRuntimeAdapter> =
    listOf(
      FrontendBundlerRuntimeAdapter(),
      WebStaticRuntimeAdapter(),
      PythonRuntimeAdapter(),
      NodeBackendRuntimeAdapter(),
      NativeCppRuntimeAdapter(),
      AndroidKotlinRuntimeAdapter(),
      GodotRuntimeAdapter(),
      GenericUnsupportedRuntimeAdapter(),
    ),
) {
  fun registeredAdapters(): List<ProjectRuntimeAdapter> = adapters

  fun resolveForProject(context: RuntimeInspectContext): RuntimeAdapterDetection {
    val candidates = adapters.map { it.detect(context) }.filter { it.isMatch }
    return candidates.maxByOrNull { it.priority } ?: adapters.last().detect(context)
  }
}

/**
 * Serves static and dynamic client-side HTML / CSS / JavaScript / Canvas projects
 * directly on a confined loopback HTTP server rendered inside Android WebView.
 */
class WebStaticRuntimeAdapter : ProjectRuntimeAdapter {
  override val adapterId: String = "web_static_loopback"
  override val adapterName: String = "Local Web Runtime"
  override val supportedRuntimeLabel: String = "Browser / Android WebView (Loopback HTTP)"
  override val isExecutionSupportedInHost: Boolean = true

  override fun detect(context: RuntimeInspectContext): RuntimeAdapterDetection {
    val htmlFiles = findHtmlEntries(context.projectRoot, context.files)
    val resolvedEntry = resolveEntryPath(context, htmlFiles)
    val isWebProjectType =
      context.project.type == ProjectType.WEB_APP ||
        context.project.type == ProjectType.WEBSITE ||
        context.project.framework == ProjectFramework.WEB_GAME ||
        context.project.framework == ProjectFramework.VANILLA_WEB ||
        context.project.framework == ProjectFramework.STATIC_SITE
    val matches = isWebProjectType || htmlFiles.isNotEmpty()
    val priority = if (htmlFiles.isNotEmpty() || isWebProjectType) 80 else 0
    return RuntimeAdapterDetection(
      adapter = this,
      isMatch = matches,
      isExecutableInHost = true,
      priority = priority,
      entryPath = resolvedEntry,
      entryCandidates = htmlFiles,
      statusMessage =
        if (resolvedEntry != null) "Ready to run $resolvedEntry on isolated loopback server."
        else "No HTML entry point detected in workspace.",
      unsupportedReason = null,
    )
  }

  override fun start(
    context: RuntimeInspectContext,
    onLiveDiagnostic: (
      RuntimeDiagnosticSeverity,
      RuntimeDiagnosticCategory,
      String,
      String?,
      Int?,
    ) -> Unit,
    onUnexpectedStop: (Throwable) -> Unit,
  ): RuntimeStartResult {
    val htmlFiles = findHtmlEntries(context.projectRoot, context.files)
    val entryPath = resolveEntryPath(context, htmlFiles)
    val depReport = DependencyInspector.inspect(context.project, context.projectRoot, context.files)

    if (entryPath.isNullOrBlank() || !entryExists(context.projectRoot, context.files, entryPath)) {
      val missingTarget = context.config.entryPathOverride?.takeIf { it.isNotBlank() } ?: "index.html"
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.FAILED,
        message = "Missing HTML entry point \"$missingTarget\". Add an entry file or configure Preview Entry.",
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics =
          listOf(
            RuntimeDiagnostic(
              id = UUID.randomUUID().toString(),
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.MISSING_ENTRY_POINT,
              message = "No runnable HTML entry point found (expected \"$missingTarget\").",
              filePath = missingTarget,
              lineNumber = 1,
            )
          ),
      )
    }

    if (depReport.missingCount > 0 && !depReport.hasPrebuiltDist) {
      val missingList =
        depReport.items
          .filter { it.state.name == "MISSING" }
          .map { item ->
            RuntimeDiagnostic(
              id = UUID.randomUUID().toString(),
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.MISSING_DEPENDENCY,
              message = "Missing dependency \"${item.name}\" (${item.declaredSpec}) in node_modules.",
              filePath = depReport.manifestPath ?: "package.json",
              lineNumber = 1,
            )
          }
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.FAILED,
        message = depReport.summary,
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics = missingList,
      )
    }

    val preflight =
      WorkspaceJsSyntaxValidator.validateWebWorkspace(
        projectRoot = context.projectRoot,
        entryPath = entryPath,
        files = context.files,
      )
    if (preflight.hasFatalErrors) {
      val firstErr = preflight.diagnostics.first()
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.FAILED,
        message = firstErr.message,
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics = preflight.diagnostics,
      )
    }

    val server =
      LocalWebPreviewServer(
        projectRoot = context.projectRoot,
        initialEntryPath = entryPath,
        initialSnapshotVersion = context.snapshotVersion,
        requestedPort = context.config.requestedPort,
        onDiagnosticEvent = onLiveDiagnostic,
        onServerStoppedUnexpectedly = onUnexpectedStop,
      )

    val startOutcome = server.start()
    return startOutcome.fold(
      onSuccess = { boundPort ->
        val url = server.currentEntryUrl()
        if (url == null) {
          server.stop()
          RuntimeStartResult.Failed(
            terminalState = PreviewLifecycleState.FAILED,
            message = "Preview server bound without an active entry URL.",
            entryPath = entryPath,
            dependencyReport = depReport,
            diagnostics =
              preflight.diagnostics +
                RuntimeDiagnostic(
                  id = UUID.randomUUID().toString(),
                  severity = RuntimeDiagnosticSeverity.ERROR,
                  category = RuntimeDiagnosticCategory.STARTUP_ERROR,
                  message = "Loopback server failed to publish preview URL.",
                ),
          )
        } else {
          RuntimeStartResult.Started(
            server = server,
            entryPath = entryPath,
            previewUrl = url,
            boundPort = boundPort,
            snapshotVersion = context.snapshotVersion,
            dependencyReport = depReport,
            diagnostics = preflight.diagnostics,
          )
        }
      },
      onFailure = { err ->
        server.stop()
        val isPortConflict = err is BindException || err.cause is BindException
        val category =
          if (isPortConflict) RuntimeDiagnosticCategory.PORT_CONFLICT
          else RuntimeDiagnosticCategory.STARTUP_ERROR
        val detail =
          if (isPortConflict) {
            "Requested port ${context.config.requestedPort} is already in use on 127.0.0.1. Switch back to Auto port or free the port."
          } else {
            "Unable to start loopback preview server: ${err.message ?: "socket error"}"
          }
        RuntimeStartResult.Failed(
          terminalState = PreviewLifecycleState.FAILED,
          message = detail,
          entryPath = entryPath,
          dependencyReport = depReport,
          diagnostics =
            preflight.diagnostics +
              RuntimeDiagnostic(
                id = UUID.randomUUID().toString(),
                severity = RuntimeDiagnosticSeverity.ERROR,
                category = category,
                message = detail,
              ),
        )
      },
    )
  }

  override fun reload(
    server: LocalWebPreviewServer,
    context: RuntimeInspectContext,
  ): RuntimeStartResult {
    val htmlFiles = findHtmlEntries(context.projectRoot, context.files)
    val entryPath = resolveEntryPath(context, htmlFiles)
    val depReport = DependencyInspector.inspect(context.project, context.projectRoot, context.files)

    if (entryPath.isNullOrBlank() || !entryExists(context.projectRoot, context.files, entryPath)) {
      server.stop()
      val missingTarget = context.config.entryPathOverride?.takeIf { it.isNotBlank() } ?: "index.html"
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.FAILED,
        message = "Entry point \"$missingTarget\" is missing after latest workspace changes.",
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics =
          listOf(
            RuntimeDiagnostic(
              id = UUID.randomUUID().toString(),
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.MISSING_ENTRY_POINT,
              message = "Entry point \"$missingTarget\" no longer exists.",
              filePath = missingTarget,
              lineNumber = 1,
            )
          ),
      )
    }

    val preflight =
      WorkspaceJsSyntaxValidator.validateWebWorkspace(
        projectRoot = context.projectRoot,
        entryPath = entryPath,
        files = context.files,
      )
    if (preflight.hasFatalErrors) {
      server.stop()
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.FAILED,
        message = preflight.diagnostics.first().message,
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics = preflight.diagnostics,
      )
    }

    server.updateSnapshot(entryPath, context.snapshotVersion)
    val url = server.currentEntryUrl()
    val port = server.port
    if (url == null || port == null || !server.isAlive()) {
      return RuntimeStartResult.Failed(
        terminalState = PreviewLifecycleState.STOPPED,
        message = "Preview server connection was interrupted. Press Run to restart.",
        entryPath = entryPath,
        dependencyReport = depReport,
        diagnostics =
          preflight.diagnostics +
            RuntimeDiagnostic(
              id = UUID.randomUUID().toString(),
              severity = RuntimeDiagnosticSeverity.ERROR,
              category = RuntimeDiagnosticCategory.RUNTIME_CRASH,
              message = "Loopback HTTP server socket is no longer active.",
            ),
      )
    }

    return RuntimeStartResult.Started(
      server = server,
      entryPath = entryPath,
      previewUrl = url,
      boundPort = port,
      snapshotVersion = context.snapshotVersion,
      dependencyReport = depReport,
      diagnostics = preflight.diagnostics,
    )
  }

  private fun findHtmlEntries(
    projectRoot: File,
    files: List<ProjectFile>,
  ): List<String> {
    val dbHtml =
      files
        .filter { !it.isDirectory && it.extension.lowercase() in setOf("html", "htm") }
        .map { it.path }
        .toMutableSet()
    if (projectRoot.isDirectory) {
      val distIdx = File(projectRoot, "dist/index.html")
      if (distIdx.isFile) dbHtml += "dist/index.html"
      val buildIdx = File(projectRoot, "build/index.html")
      if (buildIdx.isFile) dbHtml += "build/index.html"
    }
    return dbHtml.sortedWith(
      compareBy<String> {
        when (it.lowercase()) {
          "index.html" -> 0
          "dist/index.html" -> 1
          "build/index.html" -> 2
          "public/index.html" -> 3
          else -> 4
        }
      }.thenBy { it.lowercase() }
    )
  }

  private fun resolveEntryPath(
    context: RuntimeInspectContext,
    htmlCandidates: List<String>,
  ): String? {
    val userOverride = context.config.entryPathOverride?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() }
    if (userOverride != null) return userOverride

    // Respect optional oasis.project.json preview.entry configuration
    val configFile = File(context.projectRoot, "oasis.project.json")
    if (configFile.isFile) {
      val configured =
        runCatching {
          val obj = JSONObject(configFile.readText())
          obj.optJSONObject("preview")?.optString("entry")?.trim()?.trimStart('/')
        }.getOrNull()
      if (!configured.isNullOrBlank()) return configured
    }

    return htmlCandidates.firstOrNull()
  }

  private fun entryExists(
    projectRoot: File,
    files: List<ProjectFile>,
    relativePath: String,
  ): Boolean {
    if (files.any { !it.isDirectory && it.path == relativePath }) return true
    val disk = File(projectRoot, relativePath)
    return disk.exists() && disk.isFile
  }
}

/**
 * Detects TypeScript / React / Vite / bundler projects.
 * When pre-built `dist/index.html` or `build/index.html` output exists, delegates cleanly to static serve;
 * otherwise honestly surfaces missing Node.js / Vite / TypeScript bundler & npm dependencies instead of faking execution.
 */
class FrontendBundlerRuntimeAdapter : ProjectRuntimeAdapter {
  override val adapterId: String = "frontend_bundler_vite"
  override val adapterName: String = "TypeScript / React Bundler"
  override val supportedRuntimeLabel: String = "Node.js / Vite / TypeScript"
  override val isExecutionSupportedInHost: Boolean = false

  override fun detect(context: RuntimeInspectContext): RuntimeAdapterDetection {
    val filesByPath = context.files.filter { !it.isDirectory }.associateBy { it.path }
    val hasPrebuiltDist =
      "dist/index.html" in filesByPath ||
        "build/index.html" in filesByPath ||
        File(context.projectRoot, "dist/index.html").isFile ||
        File(context.projectRoot, "build/index.html").isFile

    val indexContent = filesByPath["index.html"]?.content.orEmpty()
    val usesTsModuleEntry =
      Regex("<script[^>]+src=[\"'][^\"']+\\.(?:tsx|ts|jsx)[\"']", RegexOption.IGNORE_CASE)
        .containsMatchIn(indexContent)
    val isReactFramework = context.project.framework == ProjectFramework.REACT_TS
    val pkgRaw = filesByPath["package.json"]?.content.orEmpty()
    val declaresBundler =
      pkgRaw.contains("\"vite\"") ||
        pkgRaw.contains("\"webpack\"") ||
        pkgRaw.contains("\"react-scripts\"") ||
        pkgRaw.contains("\"next\"")

    val needsExternalBundler =
      !hasPrebuiltDist && (isReactFramework || usesTsModuleEntry || (declaresBundler && context.project.type == ProjectType.WEB_APP))

    return RuntimeAdapterDetection(
      adapter = this,
      isMatch = needsExternalBundler,
      isExecutableInHost = false,
      priority = if (needsExternalBundler) 95 else 0,
      entryPath = if (usesTsModuleEntry || "index.html" in filesByPath) "index.html" else null,
      entryCandidates = listOfNotNull(if ("index.html" in filesByPath) "index.html" else null),
      statusMessage = "Requires Node.js + Vite/TypeScript compiler or pre-built dist/index.html.",
      unsupportedReason =
        "This project uses uncompiled TypeScript/JSX modules (${context.project.framework.displayName}). " +
          "The Android app sandbox does not bundle Node.js, npm, or Vite. Build into dist/index.html or switch to Vanilla HTML/CSS/JS to run directly on device.",
    )
  }

  override fun start(
    context: RuntimeInspectContext,
    onLiveDiagnostic: (RuntimeDiagnosticSeverity, RuntimeDiagnosticCategory, String, String?, Int?) -> Unit,
    onUnexpectedStop: (Throwable) -> Unit,
  ): RuntimeStartResult {
    val depReport = DependencyInspector.inspect(context.project, context.projectRoot, context.files)
    val diagnostics = mutableListOf<RuntimeDiagnostic>()
    depReport.items
      .filter { it.state.name == "MISSING" }
      .forEach { item ->
        diagnostics +=
          RuntimeDiagnostic(
            id = UUID.randomUUID().toString(),
            severity = RuntimeDiagnosticSeverity.ERROR,
            category = RuntimeDiagnosticCategory.MISSING_DEPENDENCY,
            message = "Missing npm dependency \"${item.name}\" (${item.declaredSpec}); node_modules/ not installed.",
            filePath = depReport.manifestPath ?: "package.json",
            lineNumber = 1,
          )
      }
    diagnostics +=
      RuntimeDiagnostic(
        id = UUID.randomUUID().toString(),
        severity = RuntimeDiagnosticSeverity.ERROR,
        category = RuntimeDiagnosticCategory.STARTUP_ERROR,
        message =
          "Vite / TypeScript bundler runtime is unavailable inside the Android app sandbox. No fake execution started.",
        filePath = "package.json",
        lineNumber = 1,
      )
    return RuntimeStartResult.Failed(
      terminalState = PreviewLifecycleState.UNSUPPORTED,
      message = "Bundler runtime (Node.js/Vite) unavailable in Android sandbox.",
      entryPath = "index.html",
      dependencyReport = depReport,
      diagnostics = diagnostics,
    )
  }

  override fun reload(
    server: LocalWebPreviewServer,
    context: RuntimeInspectContext,
  ): RuntimeStartResult {
    server.stop()
    return start(context, { _, _, _, _, _ -> }, {})
  }
}

abstract class UnsupportedOnDeviceRuntimeAdapter(
  override val adapterId: String,
  override val adapterName: String,
  override val supportedRuntimeLabel: String,
) : ProjectRuntimeAdapter {
  override val isExecutionSupportedInHost: Boolean = false

  protected abstract fun matches(context: RuntimeInspectContext): Boolean
  protected abstract fun detectEntry(context: RuntimeInspectContext): String?
  protected abstract fun explanation(context: RuntimeInspectContext): String

  override fun detect(context: RuntimeInspectContext): RuntimeAdapterDetection {
    val matched = matches(context)
    val entry = if (matched) detectEntry(context) else null
    val reason = if (matched) explanation(context) else null
    return RuntimeAdapterDetection(
      adapter = this,
      isMatch = matched,
      isExecutableInHost = false,
      priority = if (matched) 60 else 0,
      entryPath = entry,
      entryCandidates = listOfNotNull(entry),
      statusMessage = reason ?: "$supportedRuntimeLabel unavailable.",
      unsupportedReason = reason,
    )
  }

  override fun start(
    context: RuntimeInspectContext,
    onLiveDiagnostic: (RuntimeDiagnosticSeverity, RuntimeDiagnosticCategory, String, String?, Int?) -> Unit,
    onUnexpectedStop: (Throwable) -> Unit,
  ): RuntimeStartResult {
    val reason = explanation(context)
    return RuntimeStartResult.Failed(
      terminalState = PreviewLifecycleState.UNSUPPORTED,
      message = reason,
      entryPath = detectEntry(context),
      dependencyReport = inspectDependencies(context),
      diagnostics =
        listOf(
          RuntimeDiagnostic(
            id = UUID.randomUUID().toString(),
            severity = RuntimeDiagnosticSeverity.INFO,
            category = RuntimeDiagnosticCategory.INFO,
            message = reason,
            filePath = detectEntry(context),
          )
        ),
    )
  }

  override fun reload(
    server: LocalWebPreviewServer,
    context: RuntimeInspectContext,
  ): RuntimeStartResult {
    server.stop()
    return start(context, { _, _, _, _, _ -> }, {})
  }
}

class PythonRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "python_3",
    adapterName = "Python 3 Runtime Adapter",
    supportedRuntimeLabel = "Python 3 Interpreter",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean =
    context.project.type == ProjectType.PYTHON ||
      context.files.any { !it.isDirectory && it.extension.lowercase() == "py" }

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path == "main.py" }?.path
      ?: context.files.firstOrNull { !it.isDirectory && it.extension.lowercase() == "py" }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "Python 3 interpreter is not bundled in the Android app sandbox. Edit and inspect .py files freely; live execution requires a remote or external Python runner."
}

class NodeBackendRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "nodejs_backend",
    adapterName = "Node.js / TypeScript Runtime Adapter",
    supportedRuntimeLabel = "Node.js / tsx",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean =
    context.project.type == ProjectType.JS_TS &&
      context.files.none { !it.isDirectory && it.extension.lowercase() in setOf("html", "htm") }

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path in setOf("src/index.ts", "src/index.js", "index.js", "index.ts") }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "Standalone Node.js / TypeScript execution is unavailable in the Android app sandbox because no Node.js process binary is shipped on-device. Add an HTML entry page for browser preview, or configure a remote runtime when available."
}

class NativeCppRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "native_cpp",
    adapterName = "C / C++ Toolchain Adapter",
    supportedRuntimeLabel = "CMake / Clang / GCC",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean =
    context.project.type == ProjectType.CPP ||
      context.files.any { !it.isDirectory && it.extension.lowercase() in setOf("cpp", "cc", "c") }

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path in setOf("src/main.cpp", "main.cpp", "CMakeLists.txt") }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "Native C/C++ compiler toolchain (Clang/GCC/CMake) is not bundled on Android. Source files can be edited and exported as a ZIP."
}

class AndroidKotlinRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "android_kotlin_gradle",
    adapterName = "Android Gradle / ART Adapter",
    supportedRuntimeLabel = "Android Gradle Compiler",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean =
    context.project.type == ProjectType.ANDROID_APP || context.project.framework == ProjectFramework.KOTLIN_COMPOSE

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path.endsWith("MainActivity.kt") }?.path
      ?: context.files.firstOrNull { !it.isDirectory && it.path == "app/build.gradle.kts" }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "Android Kotlin + Jetpack Compose projects require the dedicated Android APK build runner (not live browser preview)."
}

class GodotRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "godot_4",
    adapterName = "Godot 4 Engine Adapter",
    supportedRuntimeLabel = "Godot 4 Runtime",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean =
    context.project.framework == ProjectFramework.GODOT_PROJECT ||
      context.files.any { !it.isDirectory && it.path == "project.godot" }

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path == "project.godot" }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "Godot 4 runtime and export templates are not installed in this Android sandbox. Use HTML5 Canvas Game for instant browser execution."
}

class GenericUnsupportedRuntimeAdapter :
  UnsupportedOnDeviceRuntimeAdapter(
    adapterId = "source_only",
    adapterName = "Source Workspace",
    supportedRuntimeLabel = "No executable runtime",
  ) {
  override fun matches(context: RuntimeInspectContext): Boolean = true

  override fun detectEntry(context: RuntimeInspectContext): String? =
    context.files.firstOrNull { !it.isDirectory && it.path == "README.md" }?.path

  override fun explanation(context: RuntimeInspectContext): String =
    "No directly executable runtime matches this project's files. Add an index.html entry file to preview web content in Oasis Corp."
}
