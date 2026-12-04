package com.example.data.mcp.mother

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherUiNode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Genuine user-enabled Android AccessibilityService for Mother Device Control.
 *
 * Strictly enforces:
 * 1. Explicit user activation in Android System Accessibility Settings (never silently bypassed).
 * 2. Explicit user-approved package allowlist (never interacts outside allowlisted packages).
 * 3. Password & protected security screen blocking (isPassword nodes are never read/modified).
 * 4. Honest error reporting when OS blocks interaction or Accessibility is disabled.
 */
class MotherAccessibilityService : AccessibilityService() {

  override fun onServiceConnected() {
    super.onServiceConnected()
    activeInstance = this
    _isConnectedFlow.value = true
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    val pkg = event?.packageName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    if (pkg != null) {
      _activeWindowPackage.value = pkg
    }
  }

  override fun onInterrupt() {
    _activeWindowPackage.value = null
  }

  override fun onDestroy() {
    super.onDestroy()
    if (activeInstance === this) {
      activeInstance = null
    }
    _isConnectedFlow.value = false
    _activeWindowPackage.value = null
  }

  fun readAllowedUiTree(
    allowedPackages: Set<String>,
    maxNodes: Int = 35,
  ): Result<List<MotherUiNode>> {
    val root = rootInActiveWindow
      ?: return Result.failure(
        IllegalStateException("No active Accessibility window available (screen locked, secure, or transitioning).")
      )
    val pkg = root.packageName?.toString()?.trim().orEmpty()
    if (pkg.isEmpty()) {
      return Result.failure(IllegalStateException("Active window package could not be verified."))
    }
    if (pkg in PROTECTED_SYSTEM_PACKAGES || pkg !in allowedPackages) {
      return Result.failure(
        IllegalStateException(
          "Package '$pkg' is not in Mother's user-approved app allowlist. System settings, credential dialogs, and unapproved apps are blocked."
        )
      )
    }

    val nodes = mutableListOf<MotherUiNode>()
    val counter = AtomicInteger(0)
    traverseNodeTree(
      node = root,
      packageName = pkg,
      depth = 0,
      maxDepth = 10,
      maxNodes = maxNodes.coerceIn(1, 60),
      counter = counter,
      out = nodes,
    )
    return Result.success(nodes)
  }

  suspend fun performClickAt(
    allowedPackages: Set<String>,
    x: Float,
    y: Float,
  ): Result<String> {
    val pkg = verifyCurrentPackageAllowed(allowedPackages)
      ?: return Result.failure(
        IllegalStateException("Active app window is not allowlisted or is a protected OS surface.")
      )

    val matchedNode = findClickableNodeAt(rootInActiveWindow, x.toInt(), y.toInt())
    if (matchedNode != null) {
      if (matchedNode.isPassword) {
        return Result.failure(IllegalStateException("Clicking or inspecting password fields is blocked."))
      }
      val clicked = matchedNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      if (clicked) {
        val label = matchedNode.text?.toString() ?: matchedNode.contentDescription?.toString() ?: "control"
        return Result.success("Accessibility clicked '${label.take(40)}' in $pkg")
      }
    }

    val gestureOk = dispatchTapGesture(x, y)
    return if (gestureOk) {
      Result.success("Dispatched Accessibility tap gesture at (${x.toInt()}, ${y.toInt()}) in $pkg")
    } else {
      Result.failure(
        IllegalStateException("Android Accessibility tap gesture was cancelled or rejected by OS.")
      )
    }
  }

  suspend fun performDragGesture(
    allowedPackages: Set<String>,
    fromX: Float,
    fromY: Float,
    toX: Float,
    toY: Float,
  ): Result<String> {
    val pkg = verifyCurrentPackageAllowed(allowedPackages)
      ?: return Result.failure(
        IllegalStateException("Active app window is not allowlisted for Accessibility drag.")
      )
    val path = Path().apply {
      moveTo(fromX.coerceAtLeast(0f), fromY.coerceAtLeast(0f))
      lineTo(toX.coerceAtLeast(0f), toY.coerceAtLeast(0f))
    }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val ok = dispatchGestureAsync(gesture)
    return if (ok) {
      Result.success("Dispatched Accessibility drag (${fromX.toInt()},${fromY.toInt()}) -> (${toX.toInt()},${toY.toInt()}) in $pkg")
    } else {
      Result.failure(IllegalStateException("Accessibility drag gesture was cancelled by Android OS."))
    }
  }

  fun performScroll(
    allowedPackages: Set<String>,
    forward: Boolean,
  ): Result<String> {
    val pkg = verifyCurrentPackageAllowed(allowedPackages)
      ?: return Result.failure(
        IllegalStateException("Active app window is not allowlisted for Accessibility scroll.")
      )
    val root = rootInActiveWindow
      ?: return Result.failure(IllegalStateException("No active Accessibility window."))
    val scrollable = findFirstScrollableNode(root)
      ?: return Result.failure(IllegalStateException("No scrollable Accessibility container found in $pkg."))
    val action =
      if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
      else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
    return if (scrollable.performAction(action)) {
      Result.success("Scrolled ${if (forward) "forward" else "backward"} in $pkg")
    } else {
      Result.failure(IllegalStateException("Accessibility scroll action returned false for $pkg."))
    }
  }

  fun performEnterText(
    allowedPackages: Set<String>,
    x: Float,
    y: Float,
    text: String,
  ): Result<String> {
    val pkg = verifyCurrentPackageAllowed(allowedPackages)
      ?: return Result.failure(
        IllegalStateException("Active app window is not allowlisted for Accessibility text input.")
      )
    val target = findEditableNodeAt(rootInActiveWindow, x.toInt(), y.toInt())
      ?: return Result.failure(
        IllegalStateException("No editable Accessibility input node found at (${x.toInt()}, ${y.toInt()}).")
      )
    if (target.isPassword) {
      return Result.failure(
        IllegalStateException("Blocked text entry into Android password field (isPassword=true).")
      )
    }
    val args = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }
    return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
      Result.success("Entered ${text.length} chars via Accessibility ACTION_SET_TEXT in $pkg")
    } else {
      Result.failure(IllegalStateException("Accessibility ACTION_SET_TEXT was rejected by $pkg."))
    }
  }

  private fun verifyCurrentPackageAllowed(allowedPackages: Set<String>): String? {
    val root = rootInActiveWindow ?: return null
    val pkg = root.packageName?.toString()?.trim().orEmpty()
    if (pkg.isEmpty() || pkg in PROTECTED_SYSTEM_PACKAGES || pkg !in allowedPackages) {
      return null
    }
    return pkg
  }

  private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
    val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return dispatchGestureAsync(gesture)
  }

  private suspend fun dispatchGestureAsync(gesture: GestureDescription): Boolean =
    withContext(Dispatchers.Main) {
      withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine { cont ->
          val dispatched =
            dispatchGesture(
              gesture,
              object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                  if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                  if (cont.isActive) cont.resume(false)
                }
              },
              null,
            )
          if (!dispatched && cont.isActive) {
            cont.resume(false)
          }
        }
      } ?: false
    }

  private fun traverseNodeTree(
    node: AccessibilityNodeInfo?,
    packageName: String,
    depth: Int,
    maxDepth: Int,
    maxNodes: Int,
    counter: AtomicInteger,
    out: MutableList<MotherUiNode>,
  ) {
    if (node == null || depth > maxDepth || out.size >= maxNodes) return
    val rect = Rect()
    node.getBoundsInScreen(rect)
    val hasArea = rect.width() > 0 && rect.height() > 0
    val isInteractive = node.isClickable || node.isEditable || node.isScrollable
    val rawLabel =
      when {
        node.isPassword -> "Password Input (Protected)"
        !node.contentDescription.isNullOrBlank() -> node.contentDescription.toString().trim()
        !node.text.isNullOrBlank() -> node.text.toString().trim()
        !node.viewIdResourceName.isNullOrBlank() -> node.viewIdResourceName.substringAfterLast('/')
        else -> node.className?.toString()?.substringAfterLast('.') ?: "View"
      }

    if (hasArea && (isInteractive || rawLabel.isNotBlank())) {
      val idx = counter.incrementAndGet()
      out +=
        MotherUiNode(
          nodeId = node.viewIdResourceName ?: "a11y_${depth}_$idx",
          label = rawLabel.take(64),
          role = node.className?.toString()?.substringAfterLast('.') ?: "View",
          boundsLeft = rect.left.toFloat(),
          boundsTop = rect.top.toFloat(),
          boundsRight = rect.right.toFloat(),
          boundsBottom = rect.bottom.toFloat(),
          clickable = node.isClickable,
          editable = node.isEditable && !node.isPassword,
          scrollable = node.isScrollable,
          isPassword = node.isPassword,
          packageName = packageName,
          valuePreview =
            if (node.isPassword) "[PASSWORD_REDACTED]"
            else if (node.isEditable) node.text?.toString()?.take(32)
            else null,
          environment = MotherEnvironmentType.ANDROID_DEVICE,
        )
    }

    for (i in 0 until node.childCount) {
      if (out.size >= maxNodes) break
      traverseNodeTree(node.getChild(i), packageName, depth + 1, maxDepth, maxNodes, counter, out)
    }
  }

  private fun findClickableNodeAt(
    node: AccessibilityNodeInfo?,
    x: Int,
    y: Int,
  ): AccessibilityNodeInfo? {
    if (node == null) return null
    val rect = Rect()
    node.getBoundsInScreen(rect)
    if (!rect.contains(x, y)) return null
    for (i in node.childCount - 1 downTo 0) {
      findClickableNodeAt(node.getChild(i), x, y)?.let { return it }
    }
    return if (node.isClickable) node else null
  }

  private fun findEditableNodeAt(
    node: AccessibilityNodeInfo?,
    x: Int,
    y: Int,
  ): AccessibilityNodeInfo? {
    if (node == null) return null
    val rect = Rect()
    node.getBoundsInScreen(rect)
    if (!rect.contains(x, y)) return null
    for (i in node.childCount - 1 downTo 0) {
      findEditableNodeAt(node.getChild(i), x, y)?.let { return it }
    }
    return if (node.isEditable) node else null
  }

  private fun findFirstScrollableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
    if (node == null) return null
    if (node.isScrollable) return node
    for (i in 0 until node.childCount) {
      findFirstScrollableNode(node.getChild(i))?.let { return it }
    }
    return null
  }

  companion object {
    @Volatile var activeInstance: MotherAccessibilityService? = null

    private val _isConnectedFlow = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    private val _activeWindowPackage = MutableStateFlow<String?>(null)
    val activeWindowPackage: StateFlow<String?> = _activeWindowPackage.asStateFlow()

    /**
     * Sensitive system settings / credential / keyguard packages blocked even if user accidentally enters them.
     */
    val PROTECTED_SYSTEM_PACKAGES: Set<String> =
      setOf(
        "com.android.systemui",
        "com.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
      )

    fun isEnabledInSystemSettings(context: Context): Boolean {
      if (activeInstance != null) return true
      val expectedComponent =
        ComponentName(context.packageName, MotherAccessibilityService::class.java.name)
      val enabledSetting =
        runCatching {
          Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          )
        }.getOrNull().orEmpty()
      if (enabledSetting.isEmpty()) return false
      val splitter = TextUtils.SimpleStringSplitter(':')
      splitter.setString(enabledSetting)
      while (splitter.hasNext()) {
        val rawComponent = splitter.next()
        val parsed = ComponentName.unflattenFromString(rawComponent)
        if (parsed != null && parsed == expectedComponent) {
          return true
        }
      }
      return false
    }

    fun buildAccessibilitySettingsIntent(): Intent =
      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
  }
}
