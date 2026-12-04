package com.example.data.mcp.mother

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.MotherActionOutcome
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherActionType
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherAgentIdentity
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorPoint
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentLock
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherPlatformCapabilities
import com.example.domain.model.MotherScreenshotMetadata
import com.example.domain.model.MotherSession
import com.example.domain.model.MotherSessionStatus
import com.example.domain.model.MotherUiNode
import com.example.domain.model.OasisCapability
import com.example.domain.model.SecurityAuditEventType
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared coordinator for Prompt 21 (MCP Mother):
 * - Manages session lifecycle, ForegroundService notification controls, pause/resume/stop-all,
 *   and honest recovery across OS kills.
 * - Coordinates multiple concurrent AI agent cursors with unique IDs, contrast-safe colors,
 *   collision-aware labels, 11 genuine activity states, target locks, and conflict prevention.
 * - Dispatches real pointer movements & UI interactions across modular adapters:
 *   Oasis Workspace, Controlled Live Preview, Controlled Browser, and user-enabled AccessibilityService.
 */
class MotherInteractionManager(
  private val projectRepository: ProjectRepository,
  private val auditLogger: SecurityAuditLogger,
  private val appContext: Context? = null,
  val workspaceRegistry: MotherWorkspaceRegistry = MotherWorkspaceRegistry(),
  val webBridge: MotherWebBridge = MotherWebBridge(),
  private val webAdapter: MotherWebAdapter = webBridge,
  private val pointerStepDelayMs: Long = 16L,
  private val accessibilityCheckOverride: (() -> Boolean)? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val stateMutex = Mutex()
  private val lockMutex = Mutex()

  private val _session = MutableStateFlow(MotherSession())
  val session: StateFlow<MotherSession> = _session.asStateFlow()

  private val _cursors = MutableStateFlow<List<MotherCursorState>>(emptyList())
  val cursors: StateFlow<List<MotherCursorState>> = _cursors.asStateFlow()

  private val _locks = MutableStateFlow<List<MotherEnvironmentLock>>(emptyList())
  val locks: StateFlow<List<MotherEnvironmentLock>> = _locks.asStateFlow()

  private val _platformCapabilities = MutableStateFlow(computePlatformCapabilities())
  val platformCapabilities: StateFlow<MotherPlatformCapabilities> = _platformCapabilities.asStateFlow()

  private val _activeTargetSummary = MutableStateFlow<String>("No active target")
  val activeTargetSummary: StateFlow<String> = _activeTargetSummary.asStateFlow()

  val browserState: StateFlow<MotherBrowserState> = webBridge.browserState

  val actionHistory: Flow<List<MotherActionRecord>> = projectRepository.observeMotherActionHistory()

  private val activeActionJobs = ConcurrentHashMap<String, Job>()
  private val sessionAgentColors = ConcurrentHashMap<String, Long>()
  @Volatile private var currentThemeCanvasArgb: Long = 0xFF0B0B0DL

  init {
    MotherForegroundService.externalControlListener =
      object : MotherForegroundService.ControlListener {
        override fun onNotificationPauseRequested() {
          scope.launch { pauseSession("Paused from notification control") }
        }

        override fun onNotificationResumeRequested() {
          scope.launch { resumeSession() }
        }

        override fun onNotificationStopRequested() {
          scope.launch { stopAllInteractions("Stopped from notification control") }
        }
      }
  }

  suspend fun hydrateFromStorage() {
    val stored = projectRepository.getMotherSession()
    if (stored != null) {
      val recovered =
        if (stored.wasActiveBeforeExit && stored.status == MotherSessionStatus.ACTIVE) {
          stored.copy(
            status = MotherSessionStatus.PAUSED,
            wasActiveBeforeExit = false,
            recoveryNotice =
              "Previous Mother session ended when the app closed or OS reclaimed memory. Resume explicitly or start a fresh session.",
            updatedAtEpochMs = System.currentTimeMillis(),
          ).also { projectRepository.saveMotherSession(it) }
        } else {
          stored
        }
      _session.value = recovered
    }
    refreshPlatformCapabilities()
  }

  fun updateThemeCanvasArgb(themeCanvasArgb: Long) {
    if (currentThemeCanvasArgb == themeCanvasArgb) return
    currentThemeCanvasArgb = themeCanvasArgb
    _cursors.update { list ->
      val updated =
        list.map { c ->
          c.copy(
            identity =
              c.identity.copy(
                contrastAdjustedColorArgb =
                  MotherCursorIdentityEngine.adjustColorForThemeContrast(
                    c.identity.assignedColorArgb,
                    themeCanvasArgb,
                  )
              )
          )
        }
      MotherCursorIdentityEngine.computeCollisionAwareOffsets(updated)
    }
  }

  fun refreshPlatformCapabilities(): MotherPlatformCapabilities {
    val caps = computePlatformCapabilities()
    _platformCapabilities.value = caps
    return caps
  }

  private fun computePlatformCapabilities(): MotherPlatformCapabilities {
    val ctx = appContext
    val a11yEnabled =
      accessibilityCheckOverride?.invoke()
        ?: (ctx != null && MotherAccessibilityService.isEnabledInSystemSettings(ctx))
    val notifGranted =
      ctx == null ||
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val fgsActive = MotherForegroundService.isRunningFlow.value
    val envSet =
      linkedSetOf(MotherEnvironmentType.OASIS_WORKSPACE).apply {
        val pid = _session.value.projectId
        if (pid != null && webAdapter.isAttached(MotherEnvironmentType.LIVE_PREVIEW, pid)) {
          add(MotherEnvironmentType.LIVE_PREVIEW)
        }
        if (webAdapter.isAttached(MotherEnvironmentType.CONTROLLED_BROWSER, BROWSER_KEY) ||
          _session.value.allowBrowserSession
        ) {
          add(MotherEnvironmentType.CONTROLLED_BROWSER)
        }
        if (a11yEnabled && _session.value.deviceControlEnabled) {
          add(MotherEnvironmentType.ANDROID_DEVICE)
        }
      }
    return MotherPlatformCapabilities(
      foregroundServiceSupported = true,
      foregroundServiceActive = fgsActive,
      notificationPermissionGranted = notifGranted,
      accessibilityServiceEnabled = a11yEnabled,
      deviceControlEnabled = _session.value.deviceControlEnabled,
      systemSettingsAccessible = ctx != null,
      activeForegroundPackage = MotherAccessibilityService.activeWindowPackage.value,
      connectedAdapters = envSet,
    )
  }

  suspend fun startSession(
    projectId: String?,
    environment: MotherEnvironmentType = _session.value.activeEnvironment,
    deviceControlEnabled: Boolean = _session.value.deviceControlEnabled,
  ): MotherSession =
    stateMutex.withLock {
      val now = System.currentTimeMillis()
      val newSessionId = "msess_${UUID.randomUUID().toString().replace("-", "").take(10)}"
      val next =
        _session.value.copy(
          sessionId = newSessionId,
          projectId = projectId ?: _session.value.projectId,
          status = MotherSessionStatus.ACTIVE,
          activeEnvironment = environment,
          deviceControlEnabled = deviceControlEnabled,
          lastErrorMessage = null,
          recoveryNotice = null,
          wasActiveBeforeExit = true,
          startedAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      appContext?.let {
        MotherForegroundService.startOrUpdate(
          context = it,
          title = "Mother AI Active",
          body = "Controlling ${environment.displayName} (${_cursors.value.size} active pointer(s)).",
          isPaused = false,
        )
      }
      refreshPlatformCapabilities()
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.INTEGRATION_CONNECTED,
        outcome = AuditOutcome.STARTED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = next.projectId,
        capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
        integrationId = "mcp_preset_mother",
        summary = "Started Mother session (${environment.displayName})",
      )
      next
    }

  suspend fun pauseSession(reason: String = "Paused by user"): MotherSession =
    stateMutex.withLock {
      cancelAllRunningPointerJobs()
      val next =
        _session.value.copy(
          status = MotherSessionStatus.PAUSED,
          wasActiveBeforeExit = false,
          recoveryNotice = reason,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      _cursors.update { list ->
        MotherCursorIdentityEngine.computeCollisionAwareOffsets(
          list.map { c ->
            c.copy(
              activityState = MotherActivityState.PAUSED,
              lastActionSummary = reason,
              trajectoryWaypoints = emptyList(),
              updatedAtEpochMs = next.updatedAtEpochMs,
            )
          }
        )
      }
      appContext?.let {
        if (MotherForegroundService.isRunningFlow.value) {
          MotherForegroundService.startOrUpdate(
            context = it,
            title = "Mother AI Paused",
            body = reason,
            isPaused = true,
          )
        }
      }
      refreshPlatformCapabilities()
      next
    }

  suspend fun resumeSession(): MotherSession =
    stateMutex.withLock {
      val current = _session.value
      val sid =
        if (current.sessionId == "mother_inactive") {
          "msess_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        } else current.sessionId
      val next =
        current.copy(
          sessionId = sid,
          status = MotherSessionStatus.ACTIVE,
          lastErrorMessage = null,
          recoveryNotice = null,
          wasActiveBeforeExit = true,
          startedAtEpochMs = current.startedAtEpochMs ?: System.currentTimeMillis(),
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      _cursors.update { list ->
        MotherCursorIdentityEngine.computeCollisionAwareOffsets(
          list.map { c ->
            c.copy(
              activityState = MotherActivityState.IDLE,
              lastActionSummary = "Resumed",
              errorMessage = null,
              updatedAtEpochMs = next.updatedAtEpochMs,
            )
          }
        )
      }
      appContext?.let {
        MotherForegroundService.startOrUpdate(
          context = it,
          title = "Mother AI Active",
          body = "Resumed on ${next.activeEnvironment.displayName}.",
          isPaused = false,
        )
      }
      refreshPlatformCapabilities()
      next
    }

  suspend fun stopAllInteractions(reason: String = "Emergency Stop triggered by user"): MotherSession =
    stateMutex.withLock {
      cancelAllRunningPointerJobs()
      releaseAllLocks()
      val next =
        _session.value.copy(
          status = MotherSessionStatus.STOPPED,
          wasActiveBeforeExit = false,
          recoveryNotice = reason,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      _cursors.update { list ->
        list.map { c ->
          c.copy(
            activityState = MotherActivityState.IDLE,
            lastActionSummary = reason,
            trajectoryWaypoints = emptyList(),
            updatedAtEpochMs = next.updatedAtEpochMs,
          )
        }
      }
      _activeTargetSummary.value = reason
      appContext?.let { MotherForegroundService.stop(it) }
      refreshPlatformCapabilities()
      auditLogger.logEvent(
        eventType = SecurityAuditEventType.TOOL_CANCELLED,
        outcome = AuditOutcome.CANCELLED,
        principal = CallerPrincipal.workspaceUser(),
        projectId = next.projectId,
        capability = OasisCapability.ANDROID_DEVICE_INTERACTION,
        integrationId = "mcp_preset_mother",
        summary = "Mother Stop All: $reason",
      )
      next
    }

  suspend fun endSession(): MotherSession =
    stateMutex.withLock {
      cancelAllRunningPointerJobs()
      releaseAllLocks()
      sessionAgentColors.clear()
      _cursors.value = emptyList()
      val next =
        _session.value.copy(
          sessionId = "mother_inactive",
          status = MotherSessionStatus.INACTIVE,
          wasActiveBeforeExit = false,
          lastErrorMessage = null,
          recoveryNotice = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      _activeTargetSummary.value = "Session ended"
      appContext?.let { MotherForegroundService.stop(it) }
      refreshPlatformCapabilities()
      next
    }

  suspend fun setActiveEnvironment(environment: MotherEnvironmentType): MotherSession =
    stateMutex.withLock {
      val next =
        _session.value.copy(
          activeEnvironment = environment,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      refreshPlatformCapabilities()
      next
    }

  suspend fun setDeviceControlEnabled(enabled: Boolean): MotherSession =
    stateMutex.withLock {
      val next =
        _session.value.copy(
          deviceControlEnabled = enabled,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      refreshPlatformCapabilities()
      next
    }

  suspend fun setAllowedAndroidPackages(packages: Set<String>): MotherSession =
    stateMutex.withLock {
      val cleaned =
        packages
          .map { it.trim() }
          .filter { it.isNotEmpty() && it !in MotherAccessibilityService.PROTECTED_SYSTEM_PACKAGES }
          .toSet()
      val next =
        _session.value.copy(
          allowedAndroidPackages = cleaned,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      _session.value = next
      projectRepository.saveMotherSession(next)
      next
    }

  suspend fun addAllowedAndroidPackage(packageName: String): Result<MotherSession> {
    val clean = packageName.trim()
    if (!PACKAGE_NAME_REGEX.matches(clean)) {
      return Result.failure(IllegalArgumentException("Enter a valid Android package name (e.g. com.example.app)."))
    }
    if (clean in MotherAccessibilityService.PROTECTED_SYSTEM_PACKAGES) {
      return Result.failure(
        IllegalArgumentException("Protected OS settings/permission packages cannot be allowlisted.")
      )
    }
    return Result.success(setAllowedAndroidPackages(_session.value.allowedAndroidPackages + clean))
  }

  suspend fun removeAllowedAndroidPackage(packageName: String): MotherSession =
    setAllowedAndroidPackages(_session.value.allowedAndroidPackages - packageName.trim())

  suspend fun setControlledBrowserOpen(open: Boolean, initialUrl: String = "https://example.org") {
    webBridge.updateBrowserState { cur ->
      cur.copy(isOpen = open, currentUrl = if (open && cur.currentUrl.isBlank()) initialUrl else cur.currentUrl)
    }
    refreshPlatformCapabilities()
  }

  fun onAppBackgrounded() {
    val cur = _session.value
    if (cur.status == MotherSessionStatus.ACTIVE && !cur.deviceControlEnabled) {
      scope.launch {
        pauseSession("Paused automatically while Oasis is backgrounded (device control disabled).")
      }
    }
  }

  fun onAppForegrounded() {
    refreshPlatformCapabilities()
  }

  suspend fun registerOrResolveAgent(
    agentId: String,
    displayName: String,
    modelName: String,
    providerName: String,
    providerId: String? = null,
    configId: String? = null,
    teamMemberId: String? = null,
    role: String? = null,
    avatarBitmap: Bitmap? = null,
    avatarBytes: ByteArray? = null,
    environment: MotherEnvironmentType = _session.value.activeEnvironment,
  ): Result<MotherCursorState> {
    val existing = _cursors.value.firstOrNull { it.agentId == agentId }
    if (existing == null && _cursors.value.size >= _session.value.maxConcurrentAgents) {
      return Result.failure(
        IllegalStateException("Concurrent agent limit (${_session.value.maxConcurrentAgents}) reached.")
      )
    }
    val preserved = sessionAgentColors[agentId]
    val ordinal = existing?.let { _cursors.value.indexOf(it).coerceAtLeast(0) } ?: _cursors.value.size
    val identity =
      MotherCursorIdentityEngine.resolveIdentity(
        agentId = agentId,
        displayName = displayName,
        modelName = modelName,
        providerName = providerName,
        providerId = providerId,
        configId = configId,
        teamMemberId = teamMemberId,
        role = role,
        avatarBitmap = avatarBitmap,
        avatarBytes = avatarBytes,
        preservedColorArgb = preserved,
        themeCanvasArgb = currentThemeCanvasArgb,
        agentOrdinal = ordinal,
      )
    sessionAgentColors[agentId] = identity.assignedColorArgb
    val (vw, vh) = viewportFor(environment)
    val neutralX = existing?.x ?: (vw * 0.5f).coerceAtLeast(40f)
    val neutralY = existing?.y ?: (vh * 0.45f).coerceAtLeast(40f)

    val cursor =
      existing?.copy(
        identity = identity,
        environment = environment,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
        ?: MotherCursorState(
          agentId = agentId,
          identity = identity,
          environment = environment,
          x = neutralX,
          y = neutralY,
          viewportWidth = vw,
          viewportHeight = vh,
          activityState =
            if (_session.value.status == MotherSessionStatus.PAUSED) MotherActivityState.PAUSED
            else MotherActivityState.IDLE,
          lastActionSummary = "Agent registered ($environment)",
        )
    upsertCursor(cursor)
    return Result.success(cursor)
  }

  suspend fun unregisterAgent(agentId: String) {
    activeActionJobs.remove(agentId)?.cancel()
    releaseLocksForAgent(agentId)
    val removed = _cursors.value.firstOrNull { it.agentId == agentId }
    _cursors.update { list ->
      MotherCursorIdentityEngine.computeCollisionAwareOffsets(list.filterNot { it.agentId == agentId })
    }
    if (removed != null) {
      recordAction(
        agentId = agentId,
        agentLabel = removed.identity.fullPointerLabel,
        environment = removed.environment,
        actionType = MotherActionType.RETURN_NEUTRAL,
        targetSummary = "Unregistered agent & cleaned cursor",
        outcome = MotherActionOutcome.SUCCEEDED,
      )
    }
  }

  suspend fun markCursorState(
    agentId: String,
    state: MotherActivityState,
    summary: String,
    errorMessage: String? = null,
  ) {
    _cursors.update { list ->
      MotherCursorIdentityEngine.computeCollisionAwareOffsets(
        list.map { c ->
          if (c.agentId == agentId) {
            c.copy(
              activityState = state,
              lastActionSummary = summary,
              errorMessage = errorMessage,
              updatedAtEpochMs = System.currentTimeMillis(),
            )
          } else c
        }
      )
    }
  }

  suspend fun acquireLock(
    agentId: String,
    agentDisplayName: String,
    environment: MotherEnvironmentType,
    targetKey: String,
    ttlMs: Long = 12_000L,
  ): Result<MotherEnvironmentLock> =
    lockMutex.withLock {
      val now = System.currentTimeMillis()
      val active = _locks.value.filter { it.expiresAtEpochMs > now }
      val normalizedTarget = "${environment.storageKey}:${targetKey.trim()}"
      val conflict =
        active.firstOrNull { lock ->
          lock.ownerAgentId != agentId &&
            (lock.environment == environment &&
              (lock.targetKey == targetKey.trim() ||
                (environment == MotherEnvironmentType.ANDROID_DEVICE) ||
                lock.targetKey == "*" ||
                targetKey.trim() == "*"))
        }
      if (conflict != null) {
        return@withLock Result.failure(
          IllegalStateException(
            "Target conflict: '${conflict.targetKey}' in ${environment.displayName} is locked by '${conflict.ownerDisplayName}' (${conflict.ownerAgentId})."
          )
        )
      }
      val newLock =
        MotherEnvironmentLock(
          lockId = "lock_${UUID.randomUUID().toString().replace("-", "").take(10)}",
          environment = environment,
          targetKey = targetKey.trim().ifBlank { normalizedTarget },
          ownerAgentId = agentId,
          ownerDisplayName = agentDisplayName,
          acquiredAtEpochMs = now,
          expiresAtEpochMs = now + ttlMs.coerceIn(1_000L, 60_000L),
        )
      _locks.value = active.filterNot { it.environment == environment && it.targetKey == newLock.targetKey && it.ownerAgentId == agentId } + newLock
      Result.success(newLock)
    }

  suspend fun releaseLock(agentId: String, lockIdOrTarget: String): Boolean =
    lockMutex.withLock {
      val now = System.currentTimeMillis()
      val before = _locks.value.size
      _locks.value =
        _locks.value.filter { lock ->
          lock.expiresAtEpochMs > now &&
            !(lock.ownerAgentId == agentId && (lock.lockId == lockIdOrTarget || lock.targetKey == lockIdOrTarget))
        }
      _locks.value.size != before
    }

  suspend fun releaseLocksForAgent(agentId: String) {
    lockMutex.withLock {
      _locks.value = _locks.value.filterNot { it.ownerAgentId == agentId }
    }
  }

  private suspend fun releaseAllLocks() {
    lockMutex.withLock {
      _locks.value = emptyList()
    }
  }

  suspend fun navigateControlledBrowser(
    agentId: String,
    rawUrl: String,
  ): Result<MotherBrowserState> {
    val validation =
      McpSecurityValidator.validateRemoteEndpoint(
        rawUrl = rawUrl,
        allowInsecureHttp = false,
        allowGlobalLocalDevHttp = true,
      )
    if (!validation.isValid) {
      val err = validation.errorMessage ?: "Blocked unsafe browser navigation URL."
      webBridge.updateBrowserState { it.copy(lastBlockedReason = err) }
      recordAction(
        agentId = agentId,
        agentLabel = cursorFor(agentId)?.identity?.fullPointerLabel ?: agentId,
        environment = MotherEnvironmentType.CONTROLLED_BROWSER,
        actionType = MotherActionType.CLICK,
        targetSummary = "Navigate $rawUrl",
        outcome = MotherActionOutcome.DENIED,
        errorMessage = err,
      )
      return Result.failure(IllegalArgumentException(err))
    }
    webBridge.updateBrowserState { cur ->
      cur.copy(
        isOpen = true,
        currentUrl = validation.normalizedUrl,
        lastBlockedReason = null,
        isLoading = true,
      )
    }
    return Result.success(webBridge.browserState.value)
  }

  suspend fun readUiTree(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    maxNodes: Int = 30,
  ): Result<List<MotherUiNode>> {
    ensureSessionActiveFor(agent.agentId, environment)?.let { return Result.failure(it) }
    markCursorState(agent.agentId, MotherActivityState.WAITING, "Inspecting ${environment.shortLabel()} UI tree")

    val res =
      when (environment) {
        MotherEnvironmentType.OASIS_WORKSPACE ->
          Result.success(workspaceRegistry.readWorkspaceNodes(maxNodes))
        MotherEnvironmentType.LIVE_PREVIEW -> {
          val pid = _session.value.projectId
          if (pid.isNullOrBlank() || !webAdapter.isAttached(MotherEnvironmentType.LIVE_PREVIEW, pid)) {
            Result.failure(IllegalStateException("Live Preview WebView is not currently open/attached."))
          } else {
            Result.success(webAdapter.readDomNodes(MotherEnvironmentType.LIVE_PREVIEW, pid, maxNodes))
          }
        }
        MotherEnvironmentType.CONTROLLED_BROWSER -> {
          if (!webAdapter.isAttached(MotherEnvironmentType.CONTROLLED_BROWSER, BROWSER_KEY)) {
            Result.failure(IllegalStateException("Controlled Browser session is not open."))
          } else {
            Result.success(webAdapter.readDomNodes(MotherEnvironmentType.CONTROLLED_BROWSER, BROWSER_KEY, maxNodes))
          }
        }
        MotherEnvironmentType.ANDROID_DEVICE -> {
          val svc = MotherAccessibilityService.activeInstance
          if (!_session.value.deviceControlEnabled) {
            Result.failure(IllegalStateException("Android Device Control is disabled in Mother preset."))
          } else if (svc == null) {
            Result.failure(
              IllegalStateException("Android Accessibility Service is not enabled by the user in System Settings.")
            )
          } else {
            svc.readAllowedUiTree(_session.value.allowedAndroidPackages, maxNodes)
          }
        }
      }

    if (res.isFailure) {
      val err = res.exceptionOrNull()?.message ?: "Unable to read UI tree."
      markCursorState(agent.agentId, MotherActivityState.ERROR, err, err)
      recordAction(
        agentId = agent.agentId,
        agentLabel = agent.fullPointerLabel,
        environment = environment,
        actionType = MotherActionType.READ_UI_TREE,
        targetSummary = "${environment.displayName} tree",
        outcome = MotherActionOutcome.FAILED,
        errorMessage = err,
      )
      return res
    }

    val nodes = res.getOrThrow()
    markCursorState(agent.agentId, MotherActivityState.IDLE, "Inspected ${nodes.size} UI node(s)")
    recordAction(
      agentId = agent.agentId,
      agentLabel = agent.fullPointerLabel,
      environment = environment,
      actionType = MotherActionType.READ_UI_TREE,
      targetSummary = "${nodes.size} node(s) in ${environment.displayName}",
      outcome = MotherActionOutcome.SUCCEEDED,
    )
    return res
  }

  suspend fun movePointerTo(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    targetX: Float,
    targetY: Float,
    targetNodeId: String? = null,
    targetLabel: String? = null,
    hoverAfterMove: Boolean = false,
  ): Result<MotherCursorState> {
    ensureSessionActiveFor(agent.agentId, environment)?.let { return Result.failure(it) }
    val (vw, vh) = viewportFor(environment)
    val clampedX = targetX.coerceIn(0f, vw.coerceAtLeast(1f))
    val clampedY = targetY.coerceIn(0f, vh.coerceAtLeast(1f))

    val currentCursor =
      cursorFor(agent.agentId)
        ?: registerOrResolveAgent(
          agentId = agent.agentId,
          displayName = agent.displayName,
          modelName = agent.modelName,
          providerName = agent.providerName,
          providerId = agent.providerId,
          configId = agent.configId,
          teamMemberId = agent.teamMemberId,
          role = agent.role,
          environment = environment,
        ).getOrElse { return Result.failure(it) }

    val startX = currentCursor.x
    val startY = currentCursor.y
    val steps = 5
    val waypoints =
      (1..steps).map { step ->
        val t = step.toFloat() / steps.toFloat()
        MotherCursorPoint(
          x = startX + (clampedX - startX) * t,
          y = startY + (clampedY - startY) * t,
        )
      }

    for (pt in waypoints) {
      if (_session.value.status != MotherSessionStatus.ACTIVE) {
        val paused = currentCursor.copy(activityState = MotherActivityState.PAUSED, lastActionSummary = "Interrupted")
        upsertCursor(paused)
        return Result.failure(IllegalStateException("Mother session is ${_session.value.status.label}."))
      }
      upsertCursor(
        currentCursor.copy(
          environment = environment,
          x = pt.x,
          y = pt.y,
          viewportWidth = vw,
          viewportHeight = vh,
          targetNodeId = targetNodeId,
          targetLabel = targetLabel,
          activityState = MotherActivityState.MOVING,
          lastActionSummary = "Moving to (${clampedX.toInt()}, ${clampedY.toInt()})",
          trajectoryWaypoints = waypoints,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      )
      if (pointerStepDelayMs > 0L) delay(pointerStepDelayMs)
    }

    var finalSummary = "Moved to (${clampedX.toInt()}, ${clampedY.toInt()})"
    if (hoverAfterMove) {
      val hoverRes = performRealHover(environment, clampedX, clampedY)
      if (hoverRes.isFailure) {
        val err = hoverRes.exceptionOrNull()?.message ?: "Hover failed"
        val errCursor =
          currentCursor.copy(
            x = clampedX,
            y = clampedY,
            activityState = MotherActivityState.ERROR,
            lastActionSummary = err,
            errorMessage = err,
            trajectoryWaypoints = emptyList(),
          )
        upsertCursor(errCursor)
        return Result.failure(IllegalStateException(err))
      }
      finalSummary = hoverRes.getOrThrow()
    }

    val settled =
      (cursorFor(agent.agentId) ?: currentCursor).copy(
        environment = environment,
        x = clampedX,
        y = clampedY,
        viewportWidth = vw,
        viewportHeight = vh,
        targetNodeId = targetNodeId,
        targetLabel = targetLabel,
        activityState = if (hoverAfterMove) MotherActivityState.HOVERING else MotherActivityState.IDLE,
        lastActionSummary = finalSummary,
        errorMessage = null,
        trajectoryWaypoints = emptyList(),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    upsertCursor(settled)
    _activeTargetSummary.value = targetLabel ?: "(${clampedX.toInt()}, ${clampedY.toInt()}) in ${environment.shortLabel()}"
    recordAction(
      agentId = agent.agentId,
      agentLabel = agent.fullPointerLabel,
      environment = environment,
      actionType = if (hoverAfterMove) MotherActionType.HOVER_ELEMENT else MotherActionType.MOVE_CURSOR,
      targetSummary = targetLabel ?: "(${clampedX.toInt()}, ${clampedY.toInt()})",
      outcome = MotherActionOutcome.SUCCEEDED,
    )
    return Result.success(settled)
  }

  suspend fun performClick(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    x: Float,
    y: Float,
    targetNodeId: String? = null,
    targetLabel: String? = null,
    doubleClick: Boolean = false,
    rightClick: Boolean = false,
  ): Result<String> {
    val actionType =
      when {
        rightClick -> MotherActionType.RIGHT_CLICK
        doubleClick -> MotherActionType.DOUBLE_CLICK
        else -> MotherActionType.CLICK
      }
    val lockTarget = targetNodeId ?: "coord_${x.toInt()}_${y.toInt()}"
    val lockRes = acquireLock(agent.agentId, agent.displayName, environment, lockTarget)
    if (lockRes.isFailure) {
      val msg = lockRes.exceptionOrNull()?.message ?: "Target locked by another agent."
      recordAction(agent.agentId, agent.fullPointerLabel, environment, actionType, lockTarget, MotherActionOutcome.CONFLICT, errorMessage = msg)
      return Result.failure(IllegalStateException(msg))
    }
    val lock = lockRes.getOrThrow()
    return try {
      val moved = movePointerTo(agent, environment, x, y, targetNodeId, targetLabel, hoverAfterMove = false)
      if (moved.isFailure) return Result.failure(moved.exceptionOrNull()!!)

      markCursorState(agent.agentId, MotherActivityState.CLICKING, "${actionType.label} on ${targetLabel ?: lockTarget}")
      val execRes =
        when (environment) {
          MotherEnvironmentType.OASIS_WORKSPACE -> workspaceRegistry.clickTarget(x, y, targetNodeId)
          MotherEnvironmentType.LIVE_PREVIEW -> {
            val pid = _session.value.projectId.orEmpty()
            val r = webAdapter.dispatchDomClick(environment, pid, x, y, doubleClick, rightClick)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.CONTROLLED_BROWSER -> {
            val r = webAdapter.dispatchDomClick(environment, BROWSER_KEY, x, y, doubleClick, rightClick)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.ANDROID_DEVICE -> {
            val svc = MotherAccessibilityService.activeInstance
            if (svc == null) Result.failure(IllegalStateException("AccessibilityService not enabled."))
            else svc.performClickAt(_session.value.allowedAndroidPackages, x, y)
          }
        }

      if (execRes.isFailure) {
        val err = execRes.exceptionOrNull()?.message ?: "Click failed."
        markCursorState(agent.agentId, MotherActivityState.ERROR, err, err)
        recordAction(agent.agentId, agent.fullPointerLabel, environment, actionType, targetLabel ?: lockTarget, MotherActionOutcome.FAILED, errorMessage = err)
        execRes
      } else {
        val summary = execRes.getOrThrow()
        markCursorState(agent.agentId, MotherActivityState.IDLE, summary)
        recordAction(agent.agentId, agent.fullPointerLabel, environment, actionType, targetLabel ?: lockTarget, MotherActionOutcome.SUCCEEDED)
        execRes
      }
    } finally {
      releaseLock(agent.agentId, lock.lockId)
    }
  }

  suspend fun performDrag(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    fromX: Float,
    fromY: Float,
    toX: Float,
    toY: Float,
  ): Result<String> {
    val lockRes = acquireLock(agent.agentId, agent.displayName, environment, "drag_${fromX.toInt()}_${fromY.toInt()}")
    if (lockRes.isFailure) return Result.failure(lockRes.exceptionOrNull()!!)
    val lock = lockRes.getOrThrow()
    return try {
      val movedStart = movePointerTo(agent, environment, fromX, fromY)
      if (movedStart.isFailure) return Result.failure(movedStart.exceptionOrNull()!!)
      markCursorState(agent.agentId, MotherActivityState.DRAGGING, "Dragging to (${toX.toInt()}, ${toY.toInt()})")
      val res =
        when (environment) {
          MotherEnvironmentType.OASIS_WORKSPACE ->
            Result.failure(IllegalStateException("Drag is supported in Preview, Browser, and Accessibility environments."))
          MotherEnvironmentType.LIVE_PREVIEW -> {
            val pid = _session.value.projectId.orEmpty()
            val r = webAdapter.dispatchDomDrag(environment, pid, fromX, fromY, toX, toY)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.CONTROLLED_BROWSER -> {
            val r = webAdapter.dispatchDomDrag(environment, BROWSER_KEY, fromX, fromY, toX, toY)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.ANDROID_DEVICE -> {
            val svc = MotherAccessibilityService.activeInstance
            if (svc == null) Result.failure(IllegalStateException("AccessibilityService not enabled."))
            else svc.performDragGesture(_session.value.allowedAndroidPackages, fromX, fromY, toX, toY)
          }
        }
      if (res.isFailure) {
        val err = res.exceptionOrNull()?.message ?: "Drag failed"
        markCursorState(agent.agentId, MotherActivityState.ERROR, err, err)
        recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.DRAG, "drag", MotherActionOutcome.FAILED, errorMessage = err)
      } else {
        cursorFor(agent.agentId)?.let { cur ->
          upsertCursor(cur.copy(x = toX, y = toY, activityState = MotherActivityState.IDLE, lastActionSummary = res.getOrThrow()))
        }
        recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.DRAG, "(${fromX.toInt()},${fromY.toInt()})->(${toX.toInt()},${toY.toInt()})", MotherActionOutcome.SUCCEEDED)
      }
      res
    } finally {
      releaseLock(agent.agentId, lock.lockId)
    }
  }

  suspend fun performScroll(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    deltaX: Float,
    deltaY: Float,
  ): Result<String> {
    ensureSessionActiveFor(agent.agentId, environment)?.let { return Result.failure(it) }
    markCursorState(agent.agentId, MotherActivityState.SCROLLING, "Scrolling (${deltaX.toInt()}, ${deltaY.toInt()})")
    val res =
      when (environment) {
        MotherEnvironmentType.OASIS_WORKSPACE -> workspaceRegistry.scrollWorkspace(deltaX, deltaY)
        MotherEnvironmentType.LIVE_PREVIEW -> {
          val pid = _session.value.projectId.orEmpty()
          val r = webAdapter.dispatchDomScroll(environment, pid, deltaX, deltaY)
          if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
        }
        MotherEnvironmentType.CONTROLLED_BROWSER -> {
          val r = webAdapter.dispatchDomScroll(environment, BROWSER_KEY, deltaX, deltaY)
          if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
        }
        MotherEnvironmentType.ANDROID_DEVICE -> {
          val svc = MotherAccessibilityService.activeInstance
          if (svc == null) Result.failure(IllegalStateException("AccessibilityService not enabled."))
          else svc.performScroll(_session.value.allowedAndroidPackages, forward = deltaY >= 0f)
        }
      }
    if (res.isFailure) {
      val err = res.exceptionOrNull()?.message ?: "Scroll failed"
      markCursorState(agent.agentId, MotherActivityState.ERROR, err, err)
      recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.SCROLL, "scroll", MotherActionOutcome.FAILED, errorMessage = err)
    } else {
      markCursorState(agent.agentId, MotherActivityState.IDLE, res.getOrThrow())
      recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.SCROLL, res.getOrThrow(), MotherActionOutcome.SUCCEEDED)
    }
    return res
  }

  suspend fun performEnterText(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
    x: Float,
    y: Float,
    text: String,
    targetNodeId: String? = null,
    targetLabel: String? = null,
  ): Result<String> {
    val lockKey = targetNodeId ?: "input_${x.toInt()}_${y.toInt()}"
    val lockRes = acquireLock(agent.agentId, agent.displayName, environment, lockKey)
    if (lockRes.isFailure) return Result.failure(lockRes.exceptionOrNull()!!)
    val lock = lockRes.getOrThrow()
    return try {
      val moved = movePointerTo(agent, environment, x, y, targetNodeId, targetLabel, hoverAfterMove = false)
      if (moved.isFailure) return Result.failure(moved.exceptionOrNull()!!)

      markCursorState(agent.agentId, MotherActivityState.CLICKING, "Entering text (${text.length} chars)")
      val res =
        when (environment) {
          MotherEnvironmentType.OASIS_WORKSPACE -> workspaceRegistry.enterText(x, y, text, targetNodeId)
          MotherEnvironmentType.LIVE_PREVIEW -> {
            val pid = _session.value.projectId.orEmpty()
            val r = webAdapter.dispatchDomEnterText(environment, pid, x, y, text, targetNodeId)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.CONTROLLED_BROWSER -> {
            val r = webAdapter.dispatchDomEnterText(environment, BROWSER_KEY, x, y, text, targetNodeId)
            if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
          }
          MotherEnvironmentType.ANDROID_DEVICE -> {
            val svc = MotherAccessibilityService.activeInstance
            if (svc == null) Result.failure(IllegalStateException("AccessibilityService not enabled."))
            else svc.performEnterText(_session.value.allowedAndroidPackages, x, y, text)
          }
        }
      val redactedTarget = "${targetLabel ?: lockKey} (${text.length} chars redacted)"
      if (res.isFailure) {
        val err = SensitiveDataRedactor.redact(res.exceptionOrNull()?.message ?: "Enter text failed.")
        markCursorState(agent.agentId, MotherActivityState.ERROR, err, err)
        recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.ENTER_TEXT, redactedTarget, MotherActionOutcome.FAILED, errorMessage = err)
      } else {
        markCursorState(agent.agentId, MotherActivityState.IDLE, res.getOrThrow())
        recordAction(agent.agentId, agent.fullPointerLabel, environment, MotherActionType.ENTER_TEXT, redactedTarget, MotherActionOutcome.SUCCEEDED)
      }
      res
    } finally {
      releaseLock(agent.agentId, lock.lockId)
    }
  }

  suspend fun captureBoundedScreenshot(
    agent: MotherAgentIdentity,
    environment: MotherEnvironmentType,
  ): Result<MotherScreenshotMetadata> {
    ensureSessionActiveFor(agent.agentId, environment)?.let { return Result.failure(it) }
    val snapDir = appContext?.let { File(it.cacheDir, "mother_snapshots") }
    val res =
      when (environment) {
        MotherEnvironmentType.LIVE_PREVIEW -> {
          val pid = _session.value.projectId.orEmpty()
          webAdapter.captureScaledScreenshot(environment, pid, snapDir)
            ?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Live Preview WebView is not open/laid out for capture."))
        }
        MotherEnvironmentType.CONTROLLED_BROWSER -> {
          webAdapter.captureScaledScreenshot(environment, BROWSER_KEY, snapDir)
            ?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Controlled Browser WebView is not open for capture."))
        }
        MotherEnvironmentType.OASIS_WORKSPACE -> {
          val (vw, vh) = workspaceRegistry.getViewportSize()
          Result.success(
            MotherScreenshotMetadata(
              captureId = "ws_meta_${UUID.randomUUID().toString().take(8)}",
              environment = environment,
              widthPx = vw.toInt(),
              heightPx = vh.toInt(),
              format = "SEMANTIC_BOUNDS_SNAPSHOT",
              byteSize = 0,
              redactedNotice = "Workspace uses semantic node layout bounds (passwords & env files excluded).",
            )
          )
        }
        MotherEnvironmentType.ANDROID_DEVICE -> {
          Result.failure(
            IllegalStateException(
              "Full Android screen capture requires MediaProjection consent dialog outside Mother Accessibility scope. Use mother_read_ui_tree for allowlisted windows."
            )
          )
        }
      }
    recordAction(
      agentId = agent.agentId,
      agentLabel = agent.fullPointerLabel,
      environment = environment,
      actionType = MotherActionType.REQUEST_SCREENSHOT,
      targetSummary = "${environment.displayName} snapshot",
      outcome = if (res.isSuccess) MotherActionOutcome.SUCCEEDED else MotherActionOutcome.UNSUPPORTED,
      errorMessage = res.exceptionOrNull()?.message,
    )
    return res
  }

  suspend fun returnToNeutral(agentId: String) {
    val cur = cursorFor(agentId) ?: return
    val (vw, vh) = viewportFor(cur.environment)
    upsertCursor(
      cur.copy(
        x = (vw * 0.5f).coerceAtLeast(40f),
        y = (vh * 0.45f).coerceAtLeast(40f),
        targetNodeId = null,
        targetLabel = null,
        activityState = MotherActivityState.IDLE,
        lastActionSummary = "Returned to neutral",
        trajectoryWaypoints = emptyList(),
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    )
  }

  private suspend fun performRealHover(
    environment: MotherEnvironmentType,
    x: Float,
    y: Float,
  ): Result<String> =
    when (environment) {
      MotherEnvironmentType.OASIS_WORKSPACE -> {
        val node = workspaceRegistry.findTargetAt(x, y)
        Result.success(node?.let { "Hovering '${it.label}'" } ?: "Hovered (${x.toInt()}, ${y.toInt()})")
      }
      MotherEnvironmentType.LIVE_PREVIEW -> {
        val pid = _session.value.projectId.orEmpty()
        val r = webAdapter.dispatchDomHover(environment, pid, x, y)
        if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
      }
      MotherEnvironmentType.CONTROLLED_BROWSER -> {
        val r = webAdapter.dispatchDomHover(environment, BROWSER_KEY, x, y)
        if (r.succeeded) Result.success(r.summary) else Result.failure(IllegalStateException(r.errorMessage ?: r.summary))
      }
      MotherEnvironmentType.ANDROID_DEVICE -> {
        Result.success("Pointer positioned over (${x.toInt()}, ${y.toInt()}) (touchscreen Accessibility has no hover)")
      }
    }

  private fun ensureSessionActiveFor(
    agentId: String,
    environment: MotherEnvironmentType,
  ): IllegalStateException? {
    val sess = _session.value
    if (sess.status != MotherSessionStatus.ACTIVE) {
      return IllegalStateException("Mother session is ${sess.status.label}. Enable/Resume Mother before interacting.")
    }
    if (environment == MotherEnvironmentType.ANDROID_DEVICE) {
      if (!sess.deviceControlEnabled) {
        return IllegalStateException("Android Device Control is disabled. Enable it in MCP Mothership -> Mother.")
      }
      val enabled =
        accessibilityCheckOverride?.invoke()
          ?: (MotherAccessibilityService.activeInstance != null)
      if (!enabled) {
        return IllegalStateException("Mother AccessibilityService is not enabled by the user in Android Settings.")
      }
    }
    if (_cursors.value.none { it.agentId == agentId } && _cursors.value.size >= sess.maxConcurrentAgents) {
      return IllegalStateException("Concurrent agent limit (${sess.maxConcurrentAgents}) reached.")
    }
    return null
  }

  private suspend fun viewportFor(environment: MotherEnvironmentType): Pair<Float, Float> =
    when (environment) {
      MotherEnvironmentType.OASIS_WORKSPACE -> workspaceRegistry.getViewportSize()
      MotherEnvironmentType.LIVE_PREVIEW -> {
        val pid = _session.value.projectId.orEmpty()
        webAdapter.getViewportSize(environment, pid) ?: (390f to 780f)
      }
      MotherEnvironmentType.CONTROLLED_BROWSER ->
        webAdapter.getViewportSize(environment, BROWSER_KEY) ?: (390f to 780f)
      MotherEnvironmentType.ANDROID_DEVICE -> 1080f to 2200f
    }

  private fun cursorFor(agentId: String): MotherCursorState? =
    _cursors.value.firstOrNull { it.agentId == agentId }

  private fun upsertCursor(cursor: MotherCursorState) {
    _cursors.update { list ->
      val next = list.filterNot { it.agentId == cursor.agentId } + cursor
      MotherCursorIdentityEngine.computeCollisionAwareOffsets(next)
    }
  }

  private fun cancelAllRunningPointerJobs() {
    activeActionJobs.values.forEach { it.cancel() }
    activeActionJobs.clear()
  }

  suspend fun recordAction(
    agentId: String,
    agentLabel: String,
    environment: MotherEnvironmentType,
    actionType: MotherActionType,
    targetSummary: String,
    outcome: MotherActionOutcome,
    requiredApproval: Boolean = false,
    errorMessage: String? = null,
  ) {
    val rec =
      MotherActionRecord(
        id = "mact_${UUID.randomUUID().toString().replace("-", "").take(10)}",
        sessionId = _session.value.sessionId,
        projectId = _session.value.projectId,
        agentId = agentId,
        agentLabel = agentLabel,
        environment = environment,
        actionType = actionType,
        targetSummary = SensitiveDataRedactor.redact(targetSummary).take(160),
        outcome = outcome,
        requiredApproval = requiredApproval,
        errorMessage = errorMessage?.let { SensitiveDataRedactor.redact(it).take(220) },
        timestampEpochMs = System.currentTimeMillis(),
      )
    projectRepository.saveMotherActionRecord(rec)
  }

  fun nodesToConciseJson(nodes: List<MotherUiNode>, maxNodes: Int = 25): JSONArray {
    val arr = JSONArray()
    nodes.take(maxNodes.coerceIn(1, 50)).forEach { n ->
      arr.put(
        JSONObject()
          .put("id", n.nodeId)
          .put("label", n.label.take(64))
          .put("role", n.role)
          .put("cx", n.centerX.toInt())
          .put("cy", n.centerY.toInt())
          .put("clickable", n.clickable)
          .put("editable", n.editable)
          .put("scrollable", n.scrollable)
          .put("isPassword", n.isPassword)
      )
    }
    return arr
  }

  companion object {
    const val BROWSER_KEY = "browser"
    private val PACKAGE_NAME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")
  }
}
