package com.example.data.mcp.mother

import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherUiNode
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tracks real measured Compose UI target bounds inside the active Oasis Project Workspace
 * (tabs, file items, editor pane, build/preview/AI actions) so Mother agents read real layout bounds
 * and execute actual workspace interactions synchronously with visible pointer coordinates.
 */
data class WorkspaceMeasuredTarget(
  val nodeId: String,
  val label: String,
  val role: String,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val clickable: Boolean = true,
  val editable: Boolean = false,
  val scrollable: Boolean = false,
  val onActivate: (suspend () -> Result<String>)? = null,
  val onInputText: (suspend (String) -> Result<String>)? = null,
  val onScrollBy: (suspend (Float, Float) -> Result<String>)? = null,
)

class MotherWorkspaceRegistry {
  private val targets = ConcurrentHashMap<String, WorkspaceMeasuredTarget>()
  @Volatile var containerWidth: Float = 1080f
  @Volatile var containerHeight: Float = 1920f

  fun updateContainerSize(width: Float, height: Float) {
    if (width > 0f && height > 0f) {
      containerWidth = width
      containerHeight = height
    }
  }

  fun registerTarget(target: WorkspaceMeasuredTarget) {
    targets[target.nodeId] = target
  }

  fun unregisterTarget(nodeId: String) {
    targets.remove(nodeId)
  }

  fun clear() {
    targets.clear()
  }

  fun getViewportSize(): Pair<Float, Float> = containerWidth to containerHeight

  fun readWorkspaceNodes(maxNodes: Int = 40): List<MotherUiNode> =
    targets.values
      .sortedBy { it.top * 10_000f + it.left }
      .take(maxNodes.coerceIn(1, 80))
      .map { t ->
        MotherUiNode(
          nodeId = t.nodeId,
          label = t.label,
          role = t.role,
          boundsLeft = t.left,
          boundsTop = t.top,
          boundsRight = t.right,
          boundsBottom = t.bottom,
          clickable = t.clickable,
          editable = t.editable,
          scrollable = t.scrollable,
          isPassword = false,
          environment = MotherEnvironmentType.OASIS_WORKSPACE,
        )
      }

  fun findTargetAt(x: Float, y: Float, explicitNodeId: String? = null): WorkspaceMeasuredTarget? {
    if (!explicitNodeId.isNullOrBlank()) {
      targets[explicitNodeId]?.let { return it }
    }
    return targets.values.firstOrNull { x in it.left..it.right && y in it.top..it.bottom }
  }

  suspend fun clickTarget(x: Float, y: Float, explicitNodeId: String? = null): Result<String> {
    val target = findTargetAt(x, y, explicitNodeId)
      ?: return Result.failure(
        IllegalStateException("No registered Oasis Workspace target found at (${x.toInt()}, ${y.toInt()}).")
      )
    val handler = target.onActivate
      ?: return Result.success("Focused workspace target '${target.label}'")
    return withContext(Dispatchers.Main.immediate) { handler() }
  }

  suspend fun enterText(x: Float, y: Float, text: String, explicitNodeId: String? = null): Result<String> {
    val target = findTargetAt(x, y, explicitNodeId)
      ?: return Result.failure(
        IllegalStateException("No editable Oasis Workspace target found at (${x.toInt()}, ${y.toInt()}).")
      )
    if (!target.editable || target.onInputText == null) {
      return Result.failure(IllegalStateException("Workspace target '${target.label}' does not accept text input."))
    }
    return withContext(Dispatchers.Main.immediate) { target.onInputText.invoke(text) }
  }

  suspend fun scrollWorkspace(deltaX: Float, deltaY: Float): Result<String> {
    val scrollable = targets.values.firstOrNull { it.scrollable && it.onScrollBy != null }
      ?: return Result.failure(IllegalStateException("No scrollable workspace panel is currently registered."))
    return withContext(Dispatchers.Main.immediate) { scrollable.onScrollBy!!.invoke(deltaX, deltaY) }
  }
}
