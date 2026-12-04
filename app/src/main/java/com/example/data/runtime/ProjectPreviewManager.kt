package com.example.data.runtime

import com.example.data.projects.ProjectService
import com.example.domain.model.PreviewLifecycleState
import com.example.domain.model.PreviewSessionSnapshot
import com.example.domain.model.PreviewViewportPreset
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.RuntimeDiagnostic
import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates runtime inspection, sandboxed loopback preview processes, live reload tracking,
 * restart recovery, and strict workspace resource cleanup across Oasis Corp projects.
 */
class ProjectPreviewManager(
  private val projectService: ProjectService,
  private val adapterRegistry: RuntimeAdapterRegistry = RuntimeAdapterRegistry(),
  private val sessionIdleTimeoutMs: Long = 30 * 60 * 1_000L,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private data class RunningHandle(
    val projectId: String,
    val adapter: ProjectRuntimeAdapter,
    val server: LocalWebPreviewServer,
    var lastActivityEpochMs: Long,
  )

  private val runningHandles = ConcurrentHashMap<String, RunningHandle>()
  private val sessionsFlow = MutableStateFlow<Map<String, PreviewSessionSnapshot>>(emptyMap())
  private val idleWatcherJobs = ConcurrentHashMap<String, Job>()

  fun observeSession(projectId: String): Flow<PreviewSessionSnapshot> =
    sessionsFlow.map { map -> map[projectId] ?: PreviewSessionSnapshot(projectId = projectId) }

  fun currentSession(projectId: String): PreviewSessionSnapshot =
    sessionsFlow.value[projectId] ?: PreviewSessionSnapshot(projectId = projectId)

  suspend fun synchronizeWorkspace(
    project: Project,
    files: List<ProjectFile>,
    config: ProjectPreviewConfig,
    hasUnsavedEditorEdits: Boolean,
  ) {
    val projectId = project.id
    val rootDir = projectService.fileService.projectDirectory(project.id)
    val latestVersion = computeSnapshotVersion(files)
    val context =
      RuntimeInspectContext(
        project = project,
        projectRoot = rootDir,
        files = files,
        config = config,
        snapshotVersion = latestVersion,
      )

    val detection = adapterRegistry.resolveForProject(context)
    val dependencyReport = detection.adapter.inspectDependencies(context)
    val existingHandle = runningHandles[projectId]
    val existingSnapshot = sessionsFlow.value[projectId]

    // Detect if a running server handle died unexpectedly or if app restarted with stale DB flag
    if (existingHandle != null && !existingHandle.server.isAlive()) {
      runningHandles.remove(projectId)
      idleWatcherJobs.remove(projectId)?.cancel()
      projectService.savePreviewConfig(config.copy(wasRunningBeforeExit = false, updatedAtEpochMs = System.currentTimeMillis()))
      updateSession(projectId) { existing ->
        (existing ?: PreviewSessionSnapshot(projectId = projectId)).copy(
          state = PreviewLifecycleState.STOPPED,
          previewUrl = null,
          boundPort = null,
          sessionToken = null,
          statusMessage = "Preview server connection ended unexpectedly. Press Run to restart.",
          recoveryNotice = "Previous preview server stopped — press Run to start a fresh session.",
          hasUnsavedEditorEdits = hasUnsavedEditorEdits,
        )
      }
      return
    }

    if (existingHandle == null && config.wasRunningBeforeExit && existingSnapshot == null) {
      // Hosting environment or ViewModel restarted since last run: never falsely claim "Running"
      withContext(Dispatchers.IO) {
        projectService.savePreviewConfig(
          config.copy(wasRunningBeforeExit = false, updatedAtEpochMs = System.currentTimeMillis())
        )
      }
      val depDiagnostics =
        if (!detection.isExecutableInHost && dependencyReport != null && dependencyReport.missingCount > 0) {
          dependencyReport.items
            .filter { it.state.name == "MISSING" }
            .map { item ->
              RuntimeDiagnostic(
                id = UUID.randomUUID().toString(),
                severity = RuntimeDiagnosticSeverity.WARNING,
                category = RuntimeDiagnosticCategory.MISSING_DEPENDENCY,
                message = "Missing dependency \"${item.name}\" (${item.declaredSpec}).",
                filePath = dependencyReport.manifestPath,
                lineNumber = 1,
              )
            }
        } else {
          emptyList()
        }
      updateSession(projectId) {
        PreviewSessionSnapshot(
          projectId = projectId,
          adapterId = detection.adapter.adapterId,
          adapterName = detection.adapter.adapterName,
          runtimeName = detection.adapter.supportedRuntimeLabel,
          isRuntimeSupported = detection.isExecutableInHost,
          state =
            if (detection.isExecutableInHost) PreviewLifecycleState.STOPPED
            else PreviewLifecycleState.UNSUPPORTED,
          entryPath = detection.entryPath,
          detectedEntryCandidates = detection.entryCandidates,
          statusMessage =
            if (detection.isExecutableInHost) {
              "Previous preview session stopped when app restarted. Press Run to restart."
            } else {
              detection.statusMessage
            },
          unsupportedReason = detection.unsupportedReason,
          dependencyReport = dependencyReport,
          diagnostics = depDiagnostics,
          latestSnapshotVersion = latestVersion,
          hasUnsavedEditorEdits = hasUnsavedEditorEdits,
          recoveryNotice =
            if (detection.isExecutableInHost) {
              "Preview session recovered in Stopped state after restart."
            } else null,
        )
      }
      return
    }

    if (existingHandle != null) {
      val snapshotChanged =
        existingSnapshot?.servedSnapshotVersion != null &&
          existingSnapshot.servedSnapshotVersion != latestVersion
      if (snapshotChanged) {
        if (config.autoReloadEnabled) {
          reloadPreviewInternal(project, files, config, hasUnsavedEditorEdits, trigger = "auto")
        } else {
          updateSession(projectId) { cur ->
            (cur ?: PreviewSessionSnapshot(projectId = projectId)).copy(
              adapterId = detection.adapter.adapterId,
              adapterName = detection.adapter.adapterName,
              runtimeName = detection.adapter.supportedRuntimeLabel,
              isRuntimeSupported = detection.isExecutableInHost,
              detectedEntryCandidates = detection.entryCandidates,
              dependencyReport = dependencyReport,
              latestSnapshotVersion = latestVersion,
              isBehindSavedChanges = true,
              hasUnsavedEditorEdits = hasUnsavedEditorEdits,
              statusMessage = "Saved project changes detected. Press Reload to update preview.",
            )
          }
        }
      } else {
        updateSession(projectId) { cur ->
          (cur ?: PreviewSessionSnapshot(projectId = projectId)).copy(
            adapterId = detection.adapter.adapterId,
            adapterName = detection.adapter.adapterName,
            runtimeName = detection.adapter.supportedRuntimeLabel,
            isRuntimeSupported = detection.isExecutableInHost,
            detectedEntryCandidates = detection.entryCandidates,
            dependencyReport = dependencyReport,
            latestSnapshotVersion = latestVersion,
            hasUnsavedEditorEdits = hasUnsavedEditorEdits,
          )
        }
      }
      return
    }

    // Not running: keep current FAILED/STOPPED/UNSUPPORTED state if already set, otherwise initialize cleanly
    updateSession(projectId) { existing ->
      val currentState =
        when {
          !detection.isExecutableInHost -> PreviewLifecycleState.UNSUPPORTED
          existing?.state == PreviewLifecycleState.FAILED -> PreviewLifecycleState.FAILED
          existing?.state == PreviewLifecycleState.STOPPED -> PreviewLifecycleState.STOPPED
          else -> PreviewLifecycleState.NOT_STARTED
        }
      PreviewSessionSnapshot(
        projectId = projectId,
        adapterId = detection.adapter.adapterId,
        adapterName = detection.adapter.adapterName,
        runtimeName = detection.adapter.supportedRuntimeLabel,
        isRuntimeSupported = detection.isExecutableInHost,
        state = currentState,
        entryPath = detection.entryPath,
        detectedEntryCandidates = detection.entryCandidates,
        statusMessage =
          when (currentState) {
            PreviewLifecycleState.FAILED -> existing?.statusMessage ?: detection.statusMessage
            PreviewLifecycleState.STOPPED -> existing?.statusMessage ?: "Preview stopped."
            PreviewLifecycleState.UNSUPPORTED -> detection.unsupportedReason ?: detection.statusMessage
            else -> detection.statusMessage
          },
        unsupportedReason = detection.unsupportedReason,
        dependencyReport = dependencyReport,
        diagnostics = existing?.diagnostics.orEmpty(),
        latestSnapshotVersion = latestVersion,
        hasUnsavedEditorEdits = hasUnsavedEditorEdits,
        recoveryNotice = existing?.recoveryNotice,
      )
    }
  }

  suspend fun startPreview(
    project: Project,
    files: List<ProjectFile>,
    config: ProjectPreviewConfig,
    hasUnsavedEditorEdits: Boolean,
  ): PreviewSessionSnapshot =
    withContext(Dispatchers.IO) {
      val projectId = project.id
      val existingHandle = runningHandles[projectId]
      if (existingHandle != null && existingHandle.server.isAlive()) {
        return@withContext reloadPreviewInternal(project, files, config, hasUnsavedEditorEdits, trigger = "manual")
      }

      // Enforce single active loopback server across unrelated projects to conserve memory/ports
      stopOtherProjectServers(exceptProjectId = projectId)

      val latestVersion = computeSnapshotVersion(files)
      val context =
        RuntimeInspectContext(
          project = project,
          projectRoot = projectService.fileService.projectDirectory(project.id),
          files = files,
          config = config,
          snapshotVersion = latestVersion,
        )
      val detection = adapterRegistry.resolveForProject(context)

      updateSession(projectId) { cur ->
        (cur ?: PreviewSessionSnapshot(projectId = projectId)).copy(
          adapterId = detection.adapter.adapterId,
          adapterName = detection.adapter.adapterName,
          runtimeName = detection.adapter.supportedRuntimeLabel,
          isRuntimeSupported = detection.isExecutableInHost,
          state = PreviewLifecycleState.PREPARING,
          entryPath = detection.entryPath,
          detectedEntryCandidates = detection.entryCandidates,
          statusMessage = "Inspecting configuration and dependencies…",
          recoveryNotice = null,
          hasUnsavedEditorEdits = hasUnsavedEditorEdits,
        )
      }

      if (!detection.isExecutableInHost) {
        val depReport = detection.adapter.inspectDependencies(context)
        val failOutcome =
          detection.adapter.start(context, { _, _, _, _, _ -> }, {}) as RuntimeStartResult.Failed
        val snapshot =
          PreviewSessionSnapshot(
            projectId = projectId,
            adapterId = detection.adapter.adapterId,
            adapterName = detection.adapter.adapterName,
            runtimeName = detection.adapter.supportedRuntimeLabel,
            isRuntimeSupported = false,
            state = failOutcome.terminalState,
            entryPath = failOutcome.entryPath,
            detectedEntryCandidates = detection.entryCandidates,
            statusMessage = failOutcome.message,
            unsupportedReason = detection.unsupportedReason ?: failOutcome.message,
            dependencyReport = depReport,
            diagnostics = failOutcome.diagnostics,
            latestSnapshotVersion = latestVersion,
            hasUnsavedEditorEdits = hasUnsavedEditorEdits,
          )
        sessionsFlow.update { it + (projectId to snapshot) }
        return@withContext snapshot
      }

      updateSession(projectId) { cur ->
        (cur ?: PreviewSessionSnapshot(projectId = projectId)).copy(
          state = PreviewLifecycleState.STARTING,
          statusMessage = "Starting isolated loopback preview server…",
        )
      }

      val result =
        detection.adapter.start(
          context = context,
          onLiveDiagnostic = { severity, category, message, file, line ->
            appendDiagnostic(
              projectId = projectId,
              diagnostic =
                RuntimeDiagnostic(
                  id = UUID.randomUUID().toString(),
                  severity = severity,
                  category = category,
                  message = message,
                  filePath = file,
                  lineNumber = line,
                ),
            )
          },
          onUnexpectedStop = { err ->
            handleUnexpectedServerCrash(projectId, err)
          },
        )

      when (result) {
        is RuntimeStartResult.Started -> {
          val now = System.currentTimeMillis()
          runningHandles[projectId] =
            RunningHandle(
              projectId = projectId,
              adapter = detection.adapter,
              server = result.server,
              lastActivityEpochMs = now,
            )
          scheduleIdleTimeout(projectId)
          projectService.savePreviewConfig(
            config.copy(wasRunningBeforeExit = true, updatedAtEpochMs = now)
          )
          val snapshot =
            PreviewSessionSnapshot(
              projectId = projectId,
              sessionToken = result.server.sessionToken,
              adapterId = detection.adapter.adapterId,
              adapterName = detection.adapter.adapterName,
              runtimeName = detection.adapter.supportedRuntimeLabel,
              isRuntimeSupported = true,
              state = PreviewLifecycleState.RUNNING,
              entryPath = result.entryPath,
              detectedEntryCandidates = detection.entryCandidates,
              previewUrl = result.previewUrl,
              boundPort = result.boundPort,
              statusMessage = "Running on 127.0.0.1:${result.boundPort} (${result.entryPath})",
              unsupportedReason = null,
              dependencyReport = result.dependencyReport,
              diagnostics = result.diagnostics,
              servedSnapshotVersion = result.snapshotVersion,
              latestSnapshotVersion = latestVersion,
              isBehindSavedChanges = false,
              hasUnsavedEditorEdits = hasUnsavedEditorEdits,
              reloadRevision = 1,
              startedAtEpochMs = now,
              lastReloadEpochMs = now,
            )
          sessionsFlow.update { it + (projectId to snapshot) }
          snapshot
        }

        is RuntimeStartResult.Failed -> {
          projectService.savePreviewConfig(
            config.copy(wasRunningBeforeExit = false, updatedAtEpochMs = System.currentTimeMillis())
          )
          val snapshot =
            PreviewSessionSnapshot(
              projectId = projectId,
              adapterId = detection.adapter.adapterId,
              adapterName = detection.adapter.adapterName,
              runtimeName = detection.adapter.supportedRuntimeLabel,
              isRuntimeSupported = detection.isExecutableInHost,
              state = result.terminalState,
              entryPath = result.entryPath,
              detectedEntryCandidates = detection.entryCandidates,
              statusMessage = result.message,
              unsupportedReason = if (result.terminalState == PreviewLifecycleState.UNSUPPORTED) result.message else null,
              dependencyReport = result.dependencyReport,
              diagnostics = result.diagnostics,
              latestSnapshotVersion = latestVersion,
              hasUnsavedEditorEdits = hasUnsavedEditorEdits,
            )
          sessionsFlow.update { it + (projectId to snapshot) }
          snapshot
        }
      }
    }

  suspend fun reloadPreview(
    project: Project,
    files: List<ProjectFile>,
    config: ProjectPreviewConfig,
    hasUnsavedEditorEdits: Boolean,
  ): PreviewSessionSnapshot =
    reloadPreviewInternal(project, files, config, hasUnsavedEditorEdits, trigger = "manual")

  private suspend fun reloadPreviewInternal(
    project: Project,
    files: List<ProjectFile>,
    config: ProjectPreviewConfig,
    hasUnsavedEditorEdits: Boolean,
    trigger: String,
  ): PreviewSessionSnapshot =
    withContext(Dispatchers.IO) {
      val projectId = project.id
      val handle = runningHandles[projectId]
      if (handle == null || !handle.server.isAlive()) {
        return@withContext startPreview(project, files, config, hasUnsavedEditorEdits)
      }

      // If user explicitly changed port configuration while running, restart socket cleanly
      val currentPort = handle.server.port
      if (config.requestedPort != null && config.requestedPort in 1024..65535 && currentPort != config.requestedPort) {
        stopPreview(projectId, config)
        return@withContext startPreview(project, files, config, hasUnsavedEditorEdits)
      }

      val latestVersion = computeSnapshotVersion(files)
      val context =
        RuntimeInspectContext(
          project = project,
          projectRoot = projectService.fileService.projectDirectory(project.id),
          files = files,
          config = config,
          snapshotVersion = latestVersion,
        )
      val detection = adapterRegistry.resolveForProject(context)
      if (!detection.isExecutableInHost || detection.adapter.adapterId != handle.adapter.adapterId) {
        stopPreview(projectId, config)
        return@withContext startPreview(project, files, config, hasUnsavedEditorEdits)
      }

      when (val outcome = handle.adapter.reload(handle.server, context)) {
        is RuntimeStartResult.Started -> {
          val now = System.currentTimeMillis()
          handle.lastActivityEpochMs = now
          scheduleIdleTimeout(projectId)
          val prevRev = sessionsFlow.value[projectId]?.reloadRevision ?: 1
          val snapshot =
            PreviewSessionSnapshot(
              projectId = projectId,
              sessionToken = handle.server.sessionToken,
              adapterId = handle.adapter.adapterId,
              adapterName = handle.adapter.adapterName,
              runtimeName = handle.adapter.supportedRuntimeLabel,
              isRuntimeSupported = true,
              state = PreviewLifecycleState.RUNNING,
              entryPath = outcome.entryPath,
              detectedEntryCandidates = detection.entryCandidates,
              previewUrl = outcome.previewUrl,
              boundPort = outcome.boundPort,
              statusMessage =
                if (trigger == "auto") "Live reloaded on 127.0.0.1:${outcome.boundPort} (${outcome.entryPath})"
                else "Reloaded on 127.0.0.1:${outcome.boundPort} (${outcome.entryPath})",
              dependencyReport = outcome.dependencyReport,
              diagnostics = outcome.diagnostics,
              servedSnapshotVersion = outcome.snapshotVersion,
              latestSnapshotVersion = latestVersion,
              isBehindSavedChanges = false,
              hasUnsavedEditorEdits = hasUnsavedEditorEdits,
              reloadRevision = prevRev + 1,
              startedAtEpochMs = sessionsFlow.value[projectId]?.startedAtEpochMs ?: now,
              lastReloadEpochMs = now,
            )
          sessionsFlow.update { it + (projectId to snapshot) }
          snapshot
        }

        is RuntimeStartResult.Failed -> {
          runningHandles.remove(projectId)
          idleWatcherJobs.remove(projectId)?.cancel()
          projectService.savePreviewConfig(
            config.copy(wasRunningBeforeExit = false, updatedAtEpochMs = System.currentTimeMillis())
          )
          val snapshot =
            PreviewSessionSnapshot(
              projectId = projectId,
              adapterId = handle.adapter.adapterId,
              adapterName = handle.adapter.adapterName,
              runtimeName = handle.adapter.supportedRuntimeLabel,
              isRuntimeSupported = detection.isExecutableInHost,
              state = outcome.terminalState,
              entryPath = outcome.entryPath,
              detectedEntryCandidates = detection.entryCandidates,
              statusMessage = outcome.message,
              dependencyReport = outcome.dependencyReport,
              diagnostics = outcome.diagnostics,
              latestSnapshotVersion = latestVersion,
              hasUnsavedEditorEdits = hasUnsavedEditorEdits,
            )
          sessionsFlow.update { it + (projectId to snapshot) }
          snapshot
        }
      }
    }

  suspend fun stopPreview(
    projectId: String,
    config: ProjectPreviewConfig? = null,
  ) {
    withContext(Dispatchers.IO) {
      idleWatcherJobs.remove(projectId)?.cancel()
      val handle = runningHandles.remove(projectId)
      handle?.adapter?.stop(handle.server)
      val cfg = config ?: projectService.getPreviewConfig(projectId)
      if (cfg.wasRunningBeforeExit) {
        projectService.savePreviewConfig(
          cfg.copy(wasRunningBeforeExit = false, updatedAtEpochMs = System.currentTimeMillis())
        )
      }
      updateSession(projectId) { existing ->
        (existing ?: PreviewSessionSnapshot(projectId = projectId)).copy(
          sessionToken = null,
          state =
            if (existing?.isRuntimeSupported == false) PreviewLifecycleState.UNSUPPORTED
            else PreviewLifecycleState.STOPPED,
          previewUrl = null,
          boundPort = null,
          isBehindSavedChanges = false,
          statusMessage = "Preview stopped by user.",
        )
      }
    }
  }

  fun appendDiagnostic(
    projectId: String,
    diagnostic: RuntimeDiagnostic,
  ) {
    val sanitized =
      diagnostic.copy(
        message = sanitizeDiagnosticMessage(diagnostic.message),
      )
    updateSession(projectId) { existing ->
      val current = existing ?: PreviewSessionSnapshot(projectId = projectId)
      val duplicate =
        current.diagnostics.lastOrNull()?.let { last ->
          last.message == sanitized.message &&
            last.filePath == sanitized.filePath &&
            last.lineNumber == sanitized.lineNumber &&
            (sanitized.timestampEpochMs - last.timestampEpochMs) < 1_500L
        } == true
      if (duplicate) current
      else current.copy(diagnostics = (current.diagnostics + sanitized).takeLast(60))
    }
  }

  fun clearDiagnostics(projectId: String) {
    updateSession(projectId) { existing ->
      (existing ?: PreviewSessionSnapshot(projectId = projectId)).copy(diagnostics = emptyList())
    }
  }

  fun stopAll() {
    idleWatcherJobs.values.forEach { it.cancel() }
    idleWatcherJobs.clear()
    runningHandles.values.forEach { handle ->
      runCatching { handle.adapter.stop(handle.server) }
    }
    runningHandles.clear()
  }

  private fun stopOtherProjectServers(exceptProjectId: String) {
    val toStop = runningHandles.keys.filter { it != exceptProjectId }
    for (otherId in toStop) {
      idleWatcherJobs.remove(otherId)?.cancel()
      runningHandles.remove(otherId)?.let { handle ->
        runCatching { handle.adapter.stop(handle.server) }
      }
      updateSession(otherId) { existing ->
        existing?.copy(
          sessionToken = null,
          state = PreviewLifecycleState.STOPPED,
          previewUrl = null,
          boundPort = null,
          statusMessage = "Stopped when another project preview started.",
        )
      }
    }
  }

  private fun handleUnexpectedServerCrash(projectId: String, err: Throwable) {
    runningHandles.remove(projectId)
    idleWatcherJobs.remove(projectId)?.cancel()
    val crashDiag =
      RuntimeDiagnostic(
        id = UUID.randomUUID().toString(),
        severity = RuntimeDiagnosticSeverity.ERROR,
        category = RuntimeDiagnosticCategory.RUNTIME_CRASH,
        message = "Preview server interrupted: ${err.message ?: "socket closed"}",
      )
    updateSession(projectId) { existing ->
      (existing ?: PreviewSessionSnapshot(projectId = projectId)).copy(
        sessionToken = null,
        state = PreviewLifecycleState.FAILED,
        previewUrl = null,
        boundPort = null,
        statusMessage = "Preview server interrupted unexpectedly. Press Run to restart.",
        diagnostics = (existing?.diagnostics.orEmpty() + crashDiag).takeLast(60),
      )
    }
  }

  private fun scheduleIdleTimeout(projectId: String) {
    if (sessionIdleTimeoutMs <= 0L) return
    idleWatcherJobs.remove(projectId)?.cancel()
    idleWatcherJobs[projectId] =
      scope.launch {
        while (true) {
          delay(minOf(sessionIdleTimeoutMs, 60_000L))
          val handle = runningHandles[projectId] ?: break
          val idleElapsed = System.currentTimeMillis() - handle.lastActivityEpochMs
          if (idleElapsed >= sessionIdleTimeoutMs) {
            stopPreview(projectId)
            updateSession(projectId) { existing ->
              existing?.copy(
                recoveryNotice = "Preview stopped automatically after inactivity timeout.",
                statusMessage = "Session timed out safely after inactivity. Press Run to restart.",
              )
            }
            break
          }
        }
      }
  }

  private fun computeSnapshotVersion(files: List<ProjectFile>): String {
    val nonDir = files.filter { !it.isDirectory }.sortedBy { it.path }
    if (nonDir.isEmpty()) return "empty"
    return buildString {
      nonDir.forEach { file ->
        append(file.path)
        append(':')
        append(file.updatedAtEpochMs)
        append(':')
        append(file.sizeBytes)
        append(':')
        append(file.content?.hashCode() ?: 0)
        append(';')
      }
    }.hashCode().toString()
  }

  private fun sanitizeDiagnosticMessage(raw: String): String =
    raw.replace(Regex("(sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{12,}|Bearer\\s+\\S+)"), "[REDACTED]")

  private inline fun updateSession(
    projectId: String,
    transform: (PreviewSessionSnapshot?) -> PreviewSessionSnapshot?,
  ) {
    sessionsFlow.update { current ->
      val updated = transform(current[projectId])
      if (updated == null) current - projectId else current + (projectId to updated)
    }
  }
}
