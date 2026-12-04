package com.example.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.mother.MotherInteractionManager
import com.example.data.mcp.presets.HiggsfieldSetupDraft
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.McpPresetToolCatalog
import com.example.data.mcp.presets.PresetSetupDraft
import com.example.data.security.SecretFilePolicy
import com.example.data.security.SecurityAuditLogger
import com.example.data.storage.ProjectRepository
import com.example.domain.model.GoogleServiceCategory
import com.example.domain.model.HiggsfieldAccountState
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.HiggsfieldGenerationType
import com.example.domain.model.HiggsfieldMediaKind
import com.example.domain.model.HiggsfieldReferenceAsset
import com.example.domain.model.HiggsfieldSettings
import com.example.domain.model.McpConnectionDiagnostic
import com.example.domain.model.McpConnectionState
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpServerDraft
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherActivityState
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherCursorState
import com.example.domain.model.MotherEnvironmentLock
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherPlatformCapabilities
import com.example.domain.model.MotherSession
import com.example.domain.model.OasisCapability
import com.example.domain.model.PendingApprovalRequest
import com.example.domain.model.PendingOAuthRequest
import com.example.domain.model.PresetConnectionStatus
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.YouTubeQuotaState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class McpMothershipTab(
  val label: String,
  val testTag: String,
) {
  OVERVIEW("Overview", "mcp_tab_overview"),
  PRESETS("Presets", "mcp_tab_presets"),
  SERVERS("Servers", "mcp_tab_servers"),
  TOOL_CATALOG("Tool Catalog", "mcp_tab_tools"),
  ACTIVITY("Activity", "mcp_tab_activity"),
  SETTINGS("Settings", "mcp_tab_settings"),
}

private data class MotherSliceState(
  val session: MotherSession = MotherSession(),
  val cursors: List<MotherCursorState> = emptyList(),
  val locks: List<MotherEnvironmentLock> = emptyList(),
  val capabilities: MotherPlatformCapabilities = MotherPlatformCapabilities(),
  val activeTargetSummary: String = "No active target",
  val browserState: MotherBrowserState = MotherBrowserState(),
  val actionHistory: List<MotherActionRecord> = emptyList(),
  val pendingApprovals: List<PendingApprovalRequest> = emptyList(),
)

private data class PresetSliceState(
  val presets: List<McpPresetConnectionState> = emptyList(),
  val presetTools: List<McpDiscoveredTool> = emptyList(),
  val youtubeQuota: YouTubeQuotaState = YouTubeQuotaState(),
  val pendingOAuthRequests: Map<McpPresetId, PendingOAuthRequest> = emptyMap(),
  val activeBusyPresetIds: Set<McpPresetId> = emptySet(),
  val higgsfieldAccount: HiggsfieldAccountState = HiggsfieldAccountState(),
  val higgsfieldJobs: List<HiggsfieldGenerationJob> = emptyList(),
  val mother: MotherSliceState = MotherSliceState(),
)

data class McpMothershipUiState(
  val servers: List<McpServerConfig> = emptyList(),
  val presets: List<McpPresetConnectionState> = emptyList(),
  val youtubeQuota: YouTubeQuotaState = YouTubeQuotaState(),
  val pendingOAuthRequests: Map<McpPresetId, PendingOAuthRequest> = emptyMap(),
  val activeBusyPresetIds: Set<McpPresetId> = emptySet(),
  val higgsfieldAccount: HiggsfieldAccountState = HiggsfieldAccountState(),
  val higgsfieldJobs: List<HiggsfieldGenerationJob> = emptyList(),
  val selectedHiggsfieldProjectId: String? = null,
  val higgsfieldProjectFiles: List<ProjectFile> = emptyList(),
  val motherSession: MotherSession = MotherSession(),
  val motherCursors: List<MotherCursorState> = emptyList(),
  val motherLocks: List<MotherEnvironmentLock> = emptyList(),
  val motherCapabilities: MotherPlatformCapabilities = MotherPlatformCapabilities(),
  val motherActiveTarget: String = "No active target",
  val motherBrowserState: MotherBrowserState = MotherBrowserState(),
  val motherActionHistory: List<MotherActionRecord> = emptyList(),
  val motherPendingApprovals: List<PendingApprovalRequest> = emptyList(),
  val tools: List<McpDiscoveredTool> = emptyList(),
  val activityLogs: List<SecurityAuditEvent> = emptyList(),
  val projects: List<Project> = emptyList(),
  val settings: McpGlobalSettings = McpGlobalSettings(),
  val diagnosticsByServerId: Map<String, McpConnectionDiagnostic> = emptyMap(),
  val activeConnectingServerIds: Set<String> = emptySet(),
  val isBusy: Boolean = false,
  val isTestingDraft: Boolean = false,
  val lastDraftDiagnostic: McpConnectionDiagnostic? = null,
) {
  val connectedServersCount: Int
    get() =
      servers.count { it.enabled && it.connectionState == McpConnectionState.READY } +
        presets.count { it.isOperational }

  val disconnectedServersCount: Int
    get() =
      servers.count {
        it.connectionState == McpConnectionState.DISCONNECTED ||
          it.connectionState == McpConnectionState.DISABLED ||
          it.connectionState == McpConnectionState.NOT_CONFIGURED
      } +
        presets.count {
          it.connectionStatus == PresetConnectionStatus.DISCONNECTED ||
            !it.enabled
        }

  val errorServersCount: Int
    get() =
      servers.count { it.connectionState == McpConnectionState.ERROR } +
        presets.count {
          it.connectionStatus == PresetConnectionStatus.ERROR ||
            it.connectionStatus == PresetConnectionStatus.EXPIRED_NEEDS_REFRESH
        }

  val availableToolsCount: Int
    get() = tools.count { it.available && it.schemaValid }

  val permissionWarningsCount: Int
    get() =
      servers.count {
        (it.enabled && it.defaultPermissionPolicy == McpToolPermissionPolicy.ALLOW) ||
          (it.allowInsecureHttp && it.enabled)
      } +
        presets.count {
          it.enabled && it.defaultPermissionPolicy == McpToolPermissionPolicy.ALLOW
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class McpViewModel(
  private val mcpManager: McpMothershipManager,
  private val projectRepository: ProjectRepository,
  private val auditLogger: SecurityAuditLogger,
  private val presetManager: McpPresetManager? = null,
) : ViewModel() {

  private val _isBusy = MutableStateFlow(false)
  private val _isTestingDraft = MutableStateFlow(false)
  private val _lastDraftDiagnostic = MutableStateFlow<McpConnectionDiagnostic?>(null)
  private val _selectedHiggsfieldProjectId = MutableStateFlow<String?>(null)
  private val activeHiggsfieldPollJobs = mutableMapOf<String, Job>()

  init {
    viewModelScope.launch {
      mcpManager.syncReadyServerToolsToGateway()
      presetManager?.syncAllPresetsToGateway()
    }
  }

  private val higgsfieldSliceFlow: Flow<Pair<HiggsfieldAccountState, List<HiggsfieldGenerationJob>>> =
    if (presetManager == null) {
      flowOf(HiggsfieldAccountState() to emptyList())
    } else {
      combine(presetManager.higgsfieldAccountState, presetManager.higgsfieldJobs) { acct, jobs ->
        acct to jobs
      }
    }

  private val selectedHiggsfieldProjectAndFilesFlow: Flow<Pair<String?, List<ProjectFile>>> =
    combine(_selectedHiggsfieldProjectId, projectRepository.projects) { chosenId, projects ->
      val validChosen = chosenId?.takeIf { id -> projects.any { it.id == id } }
      validChosen ?: projects.firstOrNull()?.id
    }.flatMapLatest { resolvedProjectId ->
      if (resolvedProjectId == null) {
        flowOf(null to emptyList())
      } else {
        projectRepository.observeProjectFiles(resolvedProjectId).map { files ->
          val mediaOnly =
            files.filter { file ->
              !file.isDirectory &&
                !SecretFilePolicy.isSecretFilePath(file.path) &&
                file.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp", "mp4", "mov")
            }
          resolvedProjectId to mediaOnly
        }
      }
    }

  val motherManager: MotherInteractionManager?
    get() = presetManager?.motherManager

  private val motherSliceFlow: Flow<MotherSliceState> =
    if (presetManager == null) {
      flowOf(MotherSliceState())
    } else {
      val mm = presetManager.motherManager
      combine(
        combine(mm.session, mm.cursors, mm.locks, mm.platformCapabilities, mm.activeTargetSummary) {
          sess, cursors, locks, caps, target ->
          MotherSliceState(
            session = sess,
            cursors = cursors,
            locks = locks,
            capabilities = caps,
            activeTargetSummary = target,
          )
        },
        combine(mm.browserState, mm.actionHistory, presetManager.pendingApprovals) {
          browser, history, approvals ->
          Triple(
            browser,
            history,
            approvals.filter {
              it.capability == OasisCapability.ANDROID_DEVICE_INTERACTION ||
                it.integrationId == McpPresetId.MOTHER.integrationId ||
                it.toolName?.startsWith("mother_") == true
            },
          )
        },
      ) { base, extra ->
        base.copy(
          browserState = extra.first,
          actionHistory = extra.second,
          pendingApprovals = extra.third,
        )
      }
    }

  private val presetSliceFlow: Flow<PresetSliceState> =
    if (presetManager == null) {
      flowOf(PresetSliceState())
    } else {
      combine(
        combine(
          presetManager.presetConnections,
          presetManager.presetTools,
          presetManager.youtubeQuotaState,
          presetManager.pendingOAuthRequests,
          presetManager.activeBusyPresetIds,
        ) { presets, presetTools, quota, pendingMap, busyPresets ->
          val presetById = presets.associateBy { it.presetId.integrationId }
          val visiblePresetTools =
            presetTools.filter { tool ->
              val conn = presetById[tool.serverId] ?: return@filter false
              when {
                conn.isOperational -> tool.available
                (conn.hasAccessToken || (conn.isApiKeyPreset && conn.hasValidClientConfig)) &&
                  (conn.connectionStatus == PresetConnectionStatus.EXPIRED_NEEDS_REFRESH ||
                    conn.connectionStatus == PresetConnectionStatus.ERROR) -> {
                  val spec = McpPresetToolCatalog.findByStableId(tool.stableId)
                  spec != null &&
                    (spec.serviceCategory == null || spec.serviceCategory in conn.enabledServices) &&
                    spec.isScopeSatisfied(conn.grantedScopes)
                }
                else -> false
              }
            }
          PresetSliceState(
            presets = presets,
            presetTools = visiblePresetTools,
            youtubeQuota = quota,
            pendingOAuthRequests = pendingMap,
            activeBusyPresetIds = busyPresets,
          )
        },
        higgsfieldSliceFlow,
        motherSliceFlow,
      ) { baseSlice, hfPair, motherSlice ->
        baseSlice.copy(
          higgsfieldAccount = hfPair.first,
          higgsfieldJobs = hfPair.second,
          mother = motherSlice,
        )
      }
    }

  private val coreDataFlow =
    combine(
      mcpManager.servers,
      mcpManager.tools,
      auditLogger.observeAuditLogs(),
      projectRepository.projects,
      mcpManager.globalSettings,
    ) { servers, tools, logs, projects, settings ->
      val mcpLogs =
        logs.filter { event ->
          event.capability == OasisCapability.ACCESS_MCP_TOOLS ||
            event.capability == OasisCapability.ANDROID_DEVICE_INTERACTION ||
            event.integrationId?.startsWith("mcp_") == true ||
            event.toolName?.startsWith("mcp__") == true ||
            event.toolName?.startsWith("mother_") == true ||
            event.summary.contains("MCP", ignoreCase = true) ||
            event.summary.contains("OAuth", ignoreCase = true) ||
            event.summary.contains("Google", ignoreCase = true) ||
            event.summary.contains("YouTube", ignoreCase = true) ||
            event.summary.contains("Instagram", ignoreCase = true) ||
            event.summary.contains("Higgsfield", ignoreCase = true) ||
            event.summary.contains("Mother", ignoreCase = true)
        }
      McpMothershipUiState(
        servers = servers,
        tools = tools,
        activityLogs = mcpLogs,
        projects = projects,
        settings = settings,
      )
    }

  val uiState: StateFlow<McpMothershipUiState> =
    combine(
      combine(coreDataFlow, presetSliceFlow, selectedHiggsfieldProjectAndFilesFlow) { core, presetSlice, hfProjectPair ->
        core.copy(
          presets = presetSlice.presets,
          youtubeQuota = presetSlice.youtubeQuota,
          pendingOAuthRequests = presetSlice.pendingOAuthRequests,
          activeBusyPresetIds = presetSlice.activeBusyPresetIds,
          higgsfieldAccount = presetSlice.higgsfieldAccount,
          higgsfieldJobs = presetSlice.higgsfieldJobs,
          selectedHiggsfieldProjectId = hfProjectPair.first,
          higgsfieldProjectFiles = hfProjectPair.second,
          motherSession = presetSlice.mother.session,
          motherCursors = presetSlice.mother.cursors,
          motherLocks = presetSlice.mother.locks,
          motherCapabilities = presetSlice.mother.capabilities,
          motherActiveTarget = presetSlice.mother.activeTargetSummary,
          motherBrowserState = presetSlice.mother.browserState,
          motherActionHistory = presetSlice.mother.actionHistory,
          motherPendingApprovals = presetSlice.mother.pendingApprovals,
          tools = core.tools + presetSlice.presetTools,
        )
      },
      mcpManager.diagnosticsByServerId,
      mcpManager.activeConnectingServerIds,
      _isBusy,
      combine(_isTestingDraft, _lastDraftDiagnostic) { testing, diag -> testing to diag },
    ) { base, diagnostics, connectingIds, busy, draftPair ->
      base.copy(
        diagnosticsByServerId = diagnostics,
        activeConnectingServerIds = connectingIds,
        isBusy = busy,
        isTestingDraft = draftPair.first,
        lastDraftDiagnostic = draftPair.second,
      )
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = McpMothershipUiState(),
    )

  fun clearDraftDiagnostic() {
    _lastDraftDiagnostic.value = null
  }

  fun testDraftConnection(draft: McpServerDraft) {
    viewModelScope.launch {
      _isTestingDraft.value = true
      _lastDraftDiagnostic.value = mcpManager.testDraftConnection(draft)
      _isTestingDraft.value = false
    }
  }

  fun addServer(
    draft: McpServerDraft,
    connectImmediately: Boolean = false,
    onResult: (Result<McpServerConfig>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = mcpManager.addServer(draft)
      if (res.isSuccess && connectImmediately) {
        val created = res.getOrThrow()
        if (created.enabled) {
          mcpManager.connectServer(created.id)
        }
      }
      _isBusy.value = false
      onResult(res)
    }
  }

  fun updateServer(
    serverId: String,
    draft: McpServerDraft,
    onResult: (Result<McpServerConfig>) -> Unit,
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = mcpManager.updateServer(serverId, draft)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun connectServer(
    serverId: String,
    onResult: (Result<McpConnectionDiagnostic>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.connectServer(serverId)
      onResult(res)
    }
  }

  fun disconnectServer(
    serverId: String,
    onResult: (Result<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.disconnectServer(serverId)
      onResult(res)
    }
  }

  fun manualRetryServer(
    serverId: String,
    onResult: (Result<McpConnectionDiagnostic>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.manualRetryServer(serverId)
      onResult(res)
    }
  }

  fun reconnectWithBackoff(
    serverId: String,
    onResult: (Result<McpConnectionDiagnostic>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.reconnectWithBoundedBackoff(serverId)
      onResult(res)
    }
  }

  fun setServerEnabled(
    serverId: String,
    enabled: Boolean,
    onResult: (Result<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.setServerEnabled(serverId, enabled)
      onResult(res)
    }
  }

  fun refreshTools(
    serverId: String,
    onResult: (Result<List<McpDiscoveredTool>>) -> Unit = {},
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = mcpManager.refreshServerTools(serverId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun removeServer(
    serverId: String,
    onResult: (Result<Unit>) -> Unit = {},
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = mcpManager.removeServer(serverId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun setServerDefaultPolicy(
    serverId: String,
    policy: McpToolPermissionPolicy,
    onResult: (Result<McpServerConfig>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res = mcpManager.setServerDefaultPolicy(serverId, policy)
      onResult(res)
    }
  }

  fun setToolPermissionPolicy(
    stableToolId: String,
    policy: McpToolPermissionPolicy,
    onResult: (Result<McpDiscoveredTool>) -> Unit = {},
  ) {
    viewModelScope.launch {
      val res =
        if (McpPresetToolCatalog.findByStableId(stableToolId) != null && presetManager != null) {
          presetManager.setPresetToolPolicy(stableToolId, policy)
        } else {
          mcpManager.setToolPermissionPolicy(stableToolId, policy)
        }
      onResult(res)
    }
  }

  fun saveGlobalSettings(
    settings: McpGlobalSettings,
    onSaved: () -> Unit = {},
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      mcpManager.saveGlobalSettings(settings)
      _isBusy.value = false
      onSaved()
    }
  }

  // --- Built-in Presets (Google & YouTube) ---

  fun savePresetConfiguration(
    presetId: McpPresetId,
    draft: PresetSetupDraft,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.savePresetConfiguration(presetId, draft)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun toggleGoogleService(
    service: GoogleServiceCategory,
    enabled: Boolean,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.toggleGoogleService(service, enabled)
      onResult(res)
    }
  }

  fun setPresetRequestedScopes(
    presetId: McpPresetId,
    scopes: Set<String>,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.setRequestedScopes(presetId, scopes)
      onResult(res)
    }
  }

  fun setPresetEnabled(
    presetId: McpPresetId,
    enabled: Boolean,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.setPresetEnabled(presetId, enabled)
      onResult(res)
    }
  }

  fun setPresetDefaultPolicy(
    presetId: McpPresetId,
    policy: McpToolPermissionPolicy,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.setPresetDefaultPolicy(presetId, policy)
      onResult(res)
    }
  }

  fun beginPresetOAuth(
    presetId: McpPresetId,
    explicitScopes: Set<String>? = null,
    onResult: (Result<PendingOAuthRequest>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.beginOAuthAuthorization(presetId, explicitScopes)
      onResult(res)
    }
  }

  fun completePresetOAuth(
    presetId: McpPresetId,
    callbackInput: String,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.completeOAuthAuthorization(presetId, callbackInput)
      onResult(res)
    }
  }

  fun runPresetHealthCheck(
    presetId: McpPresetId,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.runHealthCheck(presetId)
      onResult(res)
    }
  }

  fun disconnectPreset(
    presetId: McpPresetId,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.disconnectAndRevoke(presetId)
      onResult(res)
    }
  }

  fun clearYouTubeCache(onDone: () -> Unit = {}) {
    val mgr = presetManager ?: return
    mgr.youtubeClient.clearReadCache()
    onDone()
  }

  fun clearInstagramCache(onDone: () -> Unit = {}) {
    val mgr = presetManager ?: return
    mgr.instagramClient.clearReadCache()
    onDone()
  }

  // --- Higgsfield Creative AI Actions ---

  fun selectHiggsfieldProject(projectId: String) {
    _selectedHiggsfieldProjectId.value = projectId
  }

  fun saveHiggsfieldConfiguration(
    draft: HiggsfieldSetupDraft,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.saveHiggsfieldConfiguration(draft)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun saveHiggsfieldSettings(
    settings: HiggsfieldSettings,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.saveHiggsfieldSettings(settings)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun refreshHiggsfieldCatalog(
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.refreshHiggsfieldCatalog()
      _isBusy.value = false
      onResult(res)
    }
  }

  fun uploadHiggsfieldReference(
    projectId: String,
    workspacePath: String,
    mediaKind: HiggsfieldMediaKind? = null,
    orderIndex: Int? = null,
    onResult: (Result<HiggsfieldReferenceAsset>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.uploadHiggsfieldReference(projectId, workspacePath, mediaKind, orderIndex)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun uploadHiggsfieldReferenceBytes(
    projectId: String,
    displayName: String,
    mimeType: String,
    bytes: ByteArray,
    orderIndex: Int? = null,
    onResult: (Result<HiggsfieldReferenceAsset>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.uploadHiggsfieldReferenceBytes(projectId, displayName, mimeType, bytes, orderIndex)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun reuseHiggsfieldResultAsReference(
    sourceJobId: String,
    resultIndex: Int,
    targetProjectId: String,
    orderIndex: Int = 0,
    onResult: (Result<HiggsfieldReferenceAsset>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.reuseHiggsfieldResultAsReference(sourceJobId, resultIndex, targetProjectId, orderIndex)
      onResult(res)
    }
  }

  fun prepareHiggsfieldDraft(
    projectId: String,
    modelId: String,
    prompt: String,
    generationType: HiggsfieldGenerationType? = null,
    presetId: String? = null,
    aspectRatio: String? = null,
    resolution: String? = null,
    durationSec: Int? = null,
    outputCount: Int = 1,
    motionStrength: Double? = null,
    references: List<HiggsfieldReferenceAsset> = emptyList(),
    onResult: (Result<HiggsfieldGenerationJob>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res =
        mgr.prepareHiggsfieldGenerationDraft(
          projectId = projectId,
          modelId = modelId,
          prompt = prompt,
          generationType = generationType,
          presetId = presetId,
          aspectRatio = aspectRatio,
          resolution = resolution,
          durationSec = durationSec,
          outputCount = outputCount,
          motionStrength = motionStrength,
          references = references,
        )
      _isBusy.value = false
      onResult(res)
    }
  }

  fun submitHiggsfieldJob(
    jobId: String,
    autoPoll: Boolean = true,
    onResult: (Result<HiggsfieldGenerationJob>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.submitHiggsfieldJob(jobId)
      _isBusy.value = false
      onResult(res)
      if (autoPoll && res.isSuccess) {
        val submitted = res.getOrThrow()
        if (!submitted.status.isTerminal) {
          activeHiggsfieldPollJobs[submitted.jobId]?.cancel()
          activeHiggsfieldPollJobs[submitted.jobId] =
            viewModelScope.launch {
              mgr.pollHiggsfieldJobUntilTerminal(submitted.jobId)
            }
        }
      }
    }
  }

  fun pollHiggsfieldJob(
    jobId: String,
    onResult: (Result<HiggsfieldGenerationJob>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.pollHiggsfieldJobStatus(jobId)
      onResult(res)
    }
  }

  fun cancelHiggsfieldJob(
    jobId: String,
    onResult: (Result<HiggsfieldGenerationJob>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    activeHiggsfieldPollJobs.remove(jobId)?.cancel()
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.cancelHiggsfieldJob(jobId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun saveHiggsfieldResultToProject(
    jobId: String,
    resultIndex: Int = 0,
    targetRelativePath: String? = null,
    onResult: (Result<Pair<String, String>>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.saveHiggsfieldResultToProject(jobId, resultIndex, targetRelativePath)
      _isBusy.value = false
      onResult(res)
    }
  }

  // --- Mother Visible AI & Multi-Agent Cursor Actions ---

  fun startMotherSession(
    projectId: String?,
    onResult: (Result<McpPresetConnectionState>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val res = mgr.startMotherSession(projectId = projectId)
      _isBusy.value = false
      onResult(res)
    }
  }

  fun pauseMotherSession(reason: String = "Paused by user") {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.pauseMotherSession(reason)
    }
  }

  fun resumeMotherSession(onResult: (Result<McpPresetConnectionState>) -> Unit = {}) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.resumeMotherSession()
      onResult(res)
    }
  }

  fun stopAllMotherInteractions(reason: String = "Emergency Stop triggered by user") {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.stopAllMotherInteractions(reason)
    }
  }

  fun endMotherSession(onResult: (Result<McpPresetConnectionState>) -> Unit = {}) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.endMotherSession()
      onResult(res)
    }
  }

  fun setMotherEnvironment(environment: MotherEnvironmentType) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.setActiveEnvironment(environment)
    }
  }

  fun setMotherDeviceControlEnabled(enabled: Boolean) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.setDeviceControlEnabled(enabled)
    }
  }

  fun addMotherAllowedPackage(
    packageName: String,
    onResult: (Result<MotherSession>) -> Unit = {},
  ) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.motherManager.addAllowedAndroidPackage(packageName)
      onResult(res)
    }
  }

  fun removeMotherAllowedPackage(packageName: String) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.removeAllowedAndroidPackage(packageName)
    }
  }

  fun setMotherControlledBrowserOpen(open: Boolean, initialUrl: String = "https://example.org") {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.setControlledBrowserOpen(open, initialUrl)
    }
  }

  fun navigateMotherBrowser(url: String, onResult: (Result<MotherBrowserState>) -> Unit = {}) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      val res = mgr.motherManager.navigateControlledBrowser("workspace_user", url)
      onResult(res)
    }
  }

  fun pauseMotherAgent(agentId: String) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.markCursorState(
        agentId = agentId,
        state = MotherActivityState.PAUSED,
        summary = "Paused by user",
      )
    }
  }

  fun unregisterMotherAgent(agentId: String) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.motherManager.unregisterAgent(agentId)
    }
  }

  fun resolveMotherApproval(requestId: String, approved: Boolean) {
    val mgr = presetManager ?: return
    viewModelScope.launch {
      mgr.respondToMotherApproval(requestId = requestId, approved = approved, allowForProject = false)
    }
  }

  fun refreshMotherCapabilities() {
    presetManager?.motherManager?.refreshPlatformCapabilities()
  }
}

class McpViewModelFactory(
  private val mcpManager: McpMothershipManager,
  private val projectRepository: ProjectRepository,
  private val auditLogger: SecurityAuditLogger,
  private val presetManager: McpPresetManager? = null,
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(McpViewModel::class.java)) {
      return McpViewModel(mcpManager, projectRepository, auditLogger, presetManager) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
