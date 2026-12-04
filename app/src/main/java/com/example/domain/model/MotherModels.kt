package com.example.domain.model

enum class MotherActivityState(
  val label: String,
  val isTerminalOrIdle: Boolean = false,
) {
  IDLE("Idle", true),
  MOVING("Moving"),
  HOVERING("Hovering"),
  CLICKING("Clicking"),
  DRAGGING("Dragging"),
  SCROLLING("Scrolling"),
  WAITING("Waiting"),
  AWAITING_APPROVAL("Awaiting Approval"),
  PAUSED("Paused", true),
  ERROR("Error", true),
  DISCONNECTED("Disconnected", true);

  companion object {
    fun fromStorageKey(raw: String?): MotherActivityState =
      entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
  }
}

enum class MotherEnvironmentType(
  val storageKey: String,
  val displayName: String,
  val description: String,
) {
  OASIS_WORKSPACE(
    storageKey = "OASIS_WORKSPACE",
    displayName = "Oasis Project Workspace",
    description = "File explorer, code editor, build/config panels, and project controls inside Oasis Corp.",
  ),
  LIVE_PREVIEW(
    storageKey = "LIVE_PREVIEW",
    displayName = "Controlled Live Preview",
    description = "Isolated loopback WebView DOM inspection, responsive checks, form inputs, and navigation.",
  ),
  CONTROLLED_BROWSER(
    storageKey = "CONTROLLED_BROWSER",
    displayName = "Controlled Browser",
    description = "Scoped in-app WebView browser session without access to external browser credentials.",
  ),
  ANDROID_DEVICE(
    storageKey = "ANDROID_DEVICE",
    displayName = "Android Device (Accessibility)",
    description = "User-enabled AccessibilityService limited strictly to user-allowlisted packages.",
  );

  fun shortLabel(): String =
    when (this) {
      OASIS_WORKSPACE -> "Workspace"
      LIVE_PREVIEW -> "Preview"
      CONTROLLED_BROWSER -> "Browser"
      ANDROID_DEVICE -> "Android"
    }

  companion object {
    fun fromStorageKey(raw: String?): MotherEnvironmentType =
      entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true) }
        ?: OASIS_WORKSPACE
  }
}

enum class MotherSessionStatus(
  val label: String,
  val isInteractive: Boolean,
) {
  INACTIVE("Inactive", false),
  ACTIVE("Active", true),
  PAUSED("Paused", false),
  STOPPED("Stopped", false),
  ERROR("Error", false);

  companion object {
    fun fromStorageKey(raw: String?): MotherSessionStatus =
      entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: INACTIVE
  }
}

enum class MotherCursorShape(
  val label: String,
  val badgeSymbol: String,
) {
  ARROW("Arrow", "➤"),
  DIAMOND("Diamond", "◆"),
  CIRCLE_RING("Ring", "◎"),
  CROSSHAIR("Crosshair", "✛"),
  HEXAGON("Hexagon", "⬡"),
}

enum class MotherColorSource(val label: String) {
  AVATAR_BITMAP("Avatar Average"),
  DETERMINISTIC_FALLBACK("Identity Hash"),
}

data class MotherCursorPoint(
  val x: Float,
  val y: Float,
)

data class MotherAgentIdentity(
  val agentId: String,
  val displayName: String,
  val modelName: String,
  val providerName: String,
  val providerId: String? = null,
  val configId: String? = null,
  val teamMemberId: String? = null,
  val role: String? = null,
  val assignedColorArgb: Long,
  val contrastAdjustedColorArgb: Long,
  val accessibleShape: MotherCursorShape = MotherCursorShape.ARROW,
  val shortBadge: String = "M",
  val colorSource: MotherColorSource = MotherColorSource.DETERMINISTIC_FALLBACK,
  val avatarSourceLabel: String? = null,
) {
  val fullPointerLabel: String
    get() =
      listOf(displayName.trim(), modelName.trim(), providerName.trim())
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" — ")
}

data class MotherCursorState(
  val agentId: String,
  val identity: MotherAgentIdentity,
  val environment: MotherEnvironmentType,
  val x: Float,
  val y: Float,
  val viewportWidth: Float = 1080f,
  val viewportHeight: Float = 1920f,
  val targetNodeId: String? = null,
  val targetLabel: String? = null,
  val activityState: MotherActivityState = MotherActivityState.IDLE,
  val lastActionSummary: String = "Ready",
  val errorMessage: String? = null,
  val trajectoryWaypoints: List<MotherCursorPoint> = emptyList(),
  val labelOffsetX: Float = 14f,
  val labelOffsetY: Float = 14f,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

data class MotherUiNode(
  val nodeId: String,
  val label: String,
  val role: String,
  val boundsLeft: Float,
  val boundsTop: Float,
  val boundsRight: Float,
  val boundsBottom: Float,
  val clickable: Boolean = false,
  val editable: Boolean = false,
  val scrollable: Boolean = false,
  val isPassword: Boolean = false,
  val packageName: String? = null,
  val valuePreview: String? = null,
  val environment: MotherEnvironmentType,
) {
  val centerX: Float get() = (boundsLeft + boundsRight) / 2f
  val centerY: Float get() = (boundsTop + boundsBottom) / 2f
  val width: Float get() = (boundsRight - boundsLeft).coerceAtLeast(0f)
  val height: Float get() = (boundsBottom - boundsTop).coerceAtLeast(0f)

  fun contains(x: Float, y: Float): Boolean =
    x in boundsLeft..boundsRight && y in boundsTop..boundsBottom
}

data class MotherEnvironmentLock(
  val lockId: String,
  val environment: MotherEnvironmentType,
  val targetKey: String,
  val ownerAgentId: String,
  val ownerDisplayName: String,
  val acquiredAtEpochMs: Long,
  val expiresAtEpochMs: Long,
)

enum class MotherActionType(val label: String, val isMutation: Boolean) {
  GET_ENVIRONMENT("Inspect Environment", false),
  GET_SCREEN_STATE("Get Screen State", false),
  MOVE_CURSOR("Move Pointer", false),
  HOVER_ELEMENT("Hover Element", false),
  CLICK("Click", true),
  DOUBLE_CLICK("Double-Click", true),
  RIGHT_CLICK("Context Click", true),
  DRAG("Drag", true),
  SCROLL("Scroll", false),
  ENTER_TEXT("Enter Text", true),
  READ_UI_TREE("Read UI Tree", false),
  REQUEST_SCREENSHOT("Capture Screenshot", false),
  WAIT_FOR_STATE("Wait For State", false),
  PAUSE_INTERACTION("Pause Interaction", false),
  REQUEST_APPROVAL("Request User Approval", false),
  ACQUIRE_LOCK("Acquire Target Lock", false),
  RELEASE_LOCK("Release Target Lock", false),
  RETURN_NEUTRAL("Return To Neutral", false);

  companion object {
    fun fromStorageKey(raw: String?): MotherActionType =
      entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: GET_ENVIRONMENT
  }
}

enum class MotherActionOutcome(val label: String) {
  SUCCEEDED("Succeeded"),
  AWAITING_APPROVAL("Awaiting Approval"),
  DENIED("Denied"),
  PAUSED("Paused"),
  CANCELLED("Cancelled"),
  CONFLICT("Target Conflict"),
  UNSUPPORTED("Unsupported"),
  FAILED("Failed");

  companion object {
    fun fromStorageKey(raw: String?): MotherActionOutcome =
      entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: FAILED
  }
}

data class MotherActionRecord(
  val id: String,
  val sessionId: String,
  val projectId: String?,
  val agentId: String,
  val agentLabel: String,
  val environment: MotherEnvironmentType,
  val actionType: MotherActionType,
  val targetSummary: String,
  val outcome: MotherActionOutcome,
  val requiredApproval: Boolean = false,
  val errorMessage: String? = null,
  val timestampEpochMs: Long,
)

data class MotherScreenshotMetadata(
  val captureId: String,
  val environment: MotherEnvironmentType,
  val widthPx: Int,
  val heightPx: Int,
  val format: String = "PNG_THUMBNAIL",
  val byteSize: Int = 0,
  val redactedNotice: String = "Password fields and secure surfaces excluded.",
  val previewFilePath: String? = null,
  val capturedAtEpochMs: Long = System.currentTimeMillis(),
)

data class MotherBrowserState(
  val isOpen: Boolean = false,
  val currentUrl: String = "",
  val title: String = "Controlled Browser",
  val isLoading: Boolean = false,
  val canGoBack: Boolean = false,
  val canGoForward: Boolean = false,
  val lastBlockedReason: String? = null,
  val viewportWidth: Float = 0f,
  val viewportHeight: Float = 0f,
)

data class MotherPlatformCapabilities(
  val foregroundServiceSupported: Boolean = true,
  val foregroundServiceActive: Boolean = false,
  val notificationPermissionGranted: Boolean = true,
  val accessibilityServiceEnabled: Boolean = false,
  val deviceControlEnabled: Boolean = false,
  val systemSettingsAccessible: Boolean = true,
  val activeForegroundPackage: String? = null,
  val connectedAdapters: Set<MotherEnvironmentType> = setOf(MotherEnvironmentType.OASIS_WORKSPACE),
  val unsupportedSurfacesNotice: String =
    "Mother cannot bypass Android OS security dialogs, DRM/FLAG_SECURE screens, biometric prompts, or packages outside your explicit allowlist.",
)

data class MotherSession(
  val id: String = DEFAULT_ID,
  val sessionId: String = "mother_inactive",
  val projectId: String? = null,
  val status: MotherSessionStatus = MotherSessionStatus.INACTIVE,
  val activeEnvironment: MotherEnvironmentType = MotherEnvironmentType.OASIS_WORKSPACE,
  val deviceControlEnabled: Boolean = false,
  val allowBrowserSession: Boolean = true,
  val maxConcurrentAgents: Int = 4,
  val allowedAndroidPackages: Set<String> = emptySet(),
  val lastErrorMessage: String? = null,
  val recoveryNotice: String? = null,
  val wasActiveBeforeExit: Boolean = false,
  val startedAtEpochMs: Long? = null,
  val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
  companion object {
    const val DEFAULT_ID = "default"
  }
}
