package com.example.data.mcp.mother

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherEnvironmentType
import com.example.domain.model.MotherScreenshotMetadata
import com.example.domain.model.MotherUiNode
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

data class MotherDomActionResult(
  val succeeded: Boolean,
  val summary: String,
  val viewportWidth: Float = 0f,
  val viewportHeight: Float = 0f,
  val errorMessage: String? = null,
)

/**
 * Adapter contract for live WebView DOM inspection and pointer actions (Preview or Controlled Browser),
 * allowing genuine Android WebView evaluateJavascript calls in production and deterministic DOM fakes in tests.
 */
interface MotherWebAdapter {
  fun isAttached(environment: MotherEnvironmentType, key: String): Boolean
  suspend fun getViewportSize(environment: MotherEnvironmentType, key: String): Pair<Float, Float>?
  suspend fun readDomNodes(environment: MotherEnvironmentType, key: String, maxNodes: Int): List<MotherUiNode>
  suspend fun dispatchDomClick(environment: MotherEnvironmentType, key: String, x: Float, y: Float, doubleClick: Boolean = false, rightClick: Boolean = false): MotherDomActionResult
  suspend fun dispatchDomHover(environment: MotherEnvironmentType, key: String, x: Float, y: Float): MotherDomActionResult
  suspend fun dispatchDomDrag(environment: MotherEnvironmentType, key: String, fromX: Float, fromY: Float, toX: Float, toY: Float): MotherDomActionResult
  suspend fun dispatchDomScroll(environment: MotherEnvironmentType, key: String, deltaX: Float, deltaY: Float): MotherDomActionResult
  suspend fun dispatchDomEnterText(environment: MotherEnvironmentType, key: String, x: Float, y: Float, text: String, targetNodeId: String?): MotherDomActionResult
  suspend fun captureScaledScreenshot(environment: MotherEnvironmentType, key: String, outputDir: File?): MotherScreenshotMetadata?
}

/**
 * Live Android WebView registry and JS DOM bridge shared between:
 * - Oasis Project Live Preview (SandboxedLoopbackWebView)
 * - Mother's Isolated Controlled Browser
 */
class MotherWebBridge : MotherWebAdapter {

  private val attachedViews = ConcurrentHashMap<String, WeakReference<WebView>>()
  private val attachedSizes = ConcurrentHashMap<String, Pair<Float, Float>>()

  private val _browserState = MutableStateFlow(MotherBrowserState())
  val browserState: StateFlow<MotherBrowserState> = _browserState.asStateFlow()

  private fun compositeKey(environment: MotherEnvironmentType, key: String): String =
    "${environment.storageKey}:${key.trim()}"

  fun attachWebView(
    environment: MotherEnvironmentType,
    key: String,
    webView: WebView,
  ) {
    val cKey = compositeKey(environment, key)
    attachedViews[cKey] = WeakReference(webView)
    if (webView.width > 0 && webView.height > 0) {
      attachedSizes[cKey] = webView.width.toFloat() to webView.height.toFloat()
    }
  }

  fun detachWebView(
    environment: MotherEnvironmentType,
    key: String,
  ) {
    val cKey = compositeKey(environment, key)
    attachedViews.remove(cKey)
    attachedSizes.remove(cKey)
  }

  fun updateBrowserState(transform: (MotherBrowserState) -> MotherBrowserState) {
    _browserState.value = transform(_browserState.value)
  }

  fun getAttachedWebView(environment: MotherEnvironmentType, key: String): WebView? =
    attachedViews[compositeKey(environment, key)]?.get()

  override fun isAttached(environment: MotherEnvironmentType, key: String): Boolean =
    getAttachedWebView(environment, key) != null

  override suspend fun getViewportSize(
    environment: MotherEnvironmentType,
    key: String,
  ): Pair<Float, Float>? {
    val webView = getAttachedWebView(environment, key) ?: return null
    val jsRaw =
      evaluateJs(
        webView,
        "(function(){ return JSON.stringify({w: window.innerWidth||0, h: window.innerHeight||0}); })();",
      )
    val obj = jsRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
    val w = obj?.optDouble("w", 0.0)?.toFloat() ?: 0f
    val h = obj?.optDouble("h", 0.0)?.toFloat() ?: 0f
    return if (w > 0f && h > 0f) w to h else attachedSizes[compositeKey(environment, key)]
  }

  override suspend fun readDomNodes(
    environment: MotherEnvironmentType,
    key: String,
    maxNodes: Int,
  ): List<MotherUiNode> {
    val webView = getAttachedWebView(environment, key) ?: return emptyList()
    val limit = maxNodes.coerceIn(1, 60)
    val script =
      """
      (function(){
        var els = document.querySelectorAll('button,a,input,select,textarea,[role="button"],[tabindex]');
        var out = [];
        for (var i = 0; i < els.length && out.length < $limit; i++) {
          var el = els[i];
          var rect = el.getBoundingClientRect();
          if (!rect || rect.width <= 0 || rect.height <= 0) continue;
          var tag = (el.tagName || '').toLowerCase();
          var inputType = tag === 'input' ? ((el.type || 'text').toLowerCase()) : '';
          var isPassword = inputType === 'password';
          var rawLabel = el.getAttribute('aria-label') || el.innerText || el.getAttribute('placeholder') || el.name || el.id || tag;
          var label = String(rawLabel || tag).trim().replace(/\s+/g, ' ').slice(0, 64);
          var nid = el.id ? ('#' + el.id) : (tag + '_' + i);
          out.push({
            id: nid,
            label: label,
            role: el.getAttribute('role') || tag,
            left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom,
            clickable: tag === 'button' || tag === 'a' || el.getAttribute('role') === 'button' || typeof el.onclick === 'function',
            editable: tag === 'input' || tag === 'textarea' || el.isContentEditable === true,
            scrollable: el.scrollHeight > el.clientHeight,
            isPassword: isPassword,
            value: isPassword ? '[PASSWORD_REDACTED]' : (tag === 'input' || tag === 'textarea' ? String(el.value || '').slice(0, 40) : '')
          });
        }
        return JSON.stringify({
          vw: window.innerWidth || 0,
          vh: window.innerHeight || 0,
          nodes: out
        });
      })();
      """.trimIndent()
    val raw = evaluateJs(webView, script) ?: return emptyList()
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
    val vw = root.optDouble("vw", 0.0).toFloat()
    val vh = root.optDouble("vh", 0.0).toFloat()
    if (vw > 0f && vh > 0f) {
      attachedSizes[compositeKey(environment, key)] = vw to vh
    }
    val arr = root.optJSONArray("nodes") ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        add(
          MotherUiNode(
            nodeId = o.optString("id", "node_$i"),
            label = o.optString("label", "element"),
            role = o.optString("role", "element"),
            boundsLeft = o.optDouble("left", 0.0).toFloat(),
            boundsTop = o.optDouble("top", 0.0).toFloat(),
            boundsRight = o.optDouble("right", 0.0).toFloat(),
            boundsBottom = o.optDouble("bottom", 0.0).toFloat(),
            clickable = o.optBoolean("clickable", false),
            editable = o.optBoolean("editable", false),
            scrollable = o.optBoolean("scrollable", false),
            isPassword = o.optBoolean("isPassword", false),
            valuePreview = o.optString("value", "").takeIf { it.isNotEmpty() },
            environment = environment,
          )
        )
      }
    }
  }

  override suspend fun dispatchDomClick(
    environment: MotherEnvironmentType,
    key: String,
    x: Float,
    y: Float,
    doubleClick: Boolean,
    rightClick: Boolean,
  ): MotherDomActionResult {
    val webView = getAttachedWebView(environment, key)
      ?: return MotherDomActionResult(false, "No WebView attached.", errorMessage = "WebView for $environment is not active.")
    val eventType =
      when {
        rightClick -> "contextmenu"
        doubleClick -> "dblclick"
        else -> "click"
      }
    val script =
      """
      (function(){
        var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        var el = document.elementFromPoint($x, $y);
        if (!el) return JSON.stringify({ok:false, err:'No DOM element at coordinates ($x,$y)', vw:vw, vh:vh});
        var tag = (el.tagName || '').toLowerCase();
        var ev = new MouseEvent('$eventType', {bubbles:true, cancelable:true, clientX:$x, clientY:$y, button:${if (rightClick) 2 else 0}});
        el.dispatchEvent(ev);
        if ('$eventType' === 'click' && typeof el.click === 'function') { el.click(); }
        if (typeof el.focus === 'function') { el.focus(); }
        var label = String(el.getAttribute('aria-label') || el.innerText || el.id || tag).trim().slice(0, 60);
        return JSON.stringify({ok:true, label:label, vw:vw, vh:vh});
      })();
      """.trimIndent()
    val resObj = evaluateJs(webView, script)?.let { runCatching { JSONObject(it) }.getOrNull() }
      ?: return MotherDomActionResult(false, "DOM script evaluation failed.", errorMessage = "Unable to evaluate WebView DOM click.")
    val ok = resObj.optBoolean("ok", false)
    val vw = resObj.optDouble("vw", 0.0).toFloat()
    val vh = resObj.optDouble("vh", 0.0).toFloat()
    val label = resObj.optString("label", "element")
    val err = resObj.optString("err", "").takeIf { it.isNotBlank() }
    return MotherDomActionResult(
      succeeded = ok,
      summary = if (ok) "Dispatched $eventType on '$label' at (${x.toInt()}, ${y.toInt()})" else (err ?: "Click failed"),
      viewportWidth = vw,
      viewportHeight = vh,
      errorMessage = if (ok) null else (err ?: "DOM click failed"),
    )
  }

  override suspend fun dispatchDomHover(
    environment: MotherEnvironmentType,
    key: String,
    x: Float,
    y: Float,
  ): MotherDomActionResult {
    val webView = getAttachedWebView(environment, key)
      ?: return MotherDomActionResult(false, "No WebView attached.", errorMessage = "WebView for $environment is not active.")
    val script =
      """
      (function(){
        var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        var el = document.elementFromPoint($x, $y);
        if (!el) return JSON.stringify({ok:false, err:'No DOM element at ($x,$y)', vw:vw, vh:vh});
        el.dispatchEvent(new MouseEvent('mouseover', {bubbles:true, clientX:$x, clientY:$y}));
        el.dispatchEvent(new MouseEvent('mouseenter', {bubbles:false, clientX:$x, clientY:$y}));
        var label = String(el.getAttribute('aria-label') || el.innerText || el.id || el.tagName).trim().slice(0, 60);
        return JSON.stringify({ok:true, label:label, vw:vw, vh:vh});
      })();
      """.trimIndent()
    val resObj = evaluateJs(webView, script)?.let { runCatching { JSONObject(it) }.getOrNull() }
      ?: return MotherDomActionResult(false, "Hover failed", errorMessage = "Unable to evaluate WebView hover.")
    val ok = resObj.optBoolean("ok", false)
    return MotherDomActionResult(
      succeeded = ok,
      summary = if (ok) "Hovered '${resObj.optString("label", "element")}'" else resObj.optString("err", "Hover failed"),
      viewportWidth = resObj.optDouble("vw", 0.0).toFloat(),
      viewportHeight = resObj.optDouble("vh", 0.0).toFloat(),
      errorMessage = if (ok) null else resObj.optString("err", "Hover failed"),
    )
  }

  override suspend fun dispatchDomDrag(
    environment: MotherEnvironmentType,
    key: String,
    fromX: Float,
    fromY: Float,
    toX: Float,
    toY: Float,
  ): MotherDomActionResult {
    val webView = getAttachedWebView(environment, key)
      ?: return MotherDomActionResult(false, "No WebView attached.", errorMessage = "WebView for $environment is not active.")
    val script =
      """
      (function(){
        var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        var startEl = document.elementFromPoint($fromX, $fromY) || document.body;
        var endEl = document.elementFromPoint($toX, $toY) || startEl;
        startEl.dispatchEvent(new MouseEvent('mousedown', {bubbles:true, clientX:$fromX, clientY:$fromY}));
        document.dispatchEvent(new MouseEvent('mousemove', {bubbles:true, clientX:${(fromX + toX) / 2f}, clientY:${(fromY + toY) / 2f}}));
        endEl.dispatchEvent(new MouseEvent('mousemove', {bubbles:true, clientX:$toX, clientY:$toY}));
        endEl.dispatchEvent(new MouseEvent('mouseup', {bubbles:true, clientX:$toX, clientY:$toY}));
        return JSON.stringify({ok:true, vw:vw, vh:vh});
      })();
      """.trimIndent()
    val resObj = evaluateJs(webView, script)?.let { runCatching { JSONObject(it) }.getOrNull() }
      ?: return MotherDomActionResult(false, "Drag failed", errorMessage = "Unable to evaluate WebView drag.")
    return MotherDomActionResult(
      succeeded = resObj.optBoolean("ok", true),
      summary = "Dragged pointer from (${fromX.toInt()},${fromY.toInt()}) to (${toX.toInt()},${toY.toInt()})",
      viewportWidth = resObj.optDouble("vw", 0.0).toFloat(),
      viewportHeight = resObj.optDouble("vh", 0.0).toFloat(),
    )
  }

  override suspend fun dispatchDomScroll(
    environment: MotherEnvironmentType,
    key: String,
    deltaX: Float,
    deltaY: Float,
  ): MotherDomActionResult {
    val webView = getAttachedWebView(environment, key)
      ?: return MotherDomActionResult(false, "No WebView attached.", errorMessage = "WebView for $environment is not active.")
    val script =
      """
      (function(){
        window.scrollBy($deltaX, $deltaY);
        return JSON.stringify({
          ok:true,
          sx: window.scrollX || 0,
          sy: window.scrollY || 0,
          vw: window.innerWidth || 0,
          vh: window.innerHeight || 0
        });
      })();
      """.trimIndent()
    val resObj = evaluateJs(webView, script)?.let { runCatching { JSONObject(it) }.getOrNull() }
      ?: return MotherDomActionResult(false, "Scroll failed", errorMessage = "Unable to scroll WebView.")
    return MotherDomActionResult(
      succeeded = true,
      summary = "Scrolled viewport to (${resObj.optInt("sx")}, ${resObj.optInt("sy")})",
      viewportWidth = resObj.optDouble("vw", 0.0).toFloat(),
      viewportHeight = resObj.optDouble("vh", 0.0).toFloat(),
    )
  }

  override suspend fun dispatchDomEnterText(
    environment: MotherEnvironmentType,
    key: String,
    x: Float,
    y: Float,
    text: String,
    targetNodeId: String?,
  ): MotherDomActionResult {
    val webView = getAttachedWebView(environment, key)
      ?: return MotherDomActionResult(false, "No WebView attached.", errorMessage = "WebView for $environment is not active.")
    val escapedText = JSONObject.quote(text)
    val selector =
      targetNodeId?.takeIf { it.startsWith("#") }?.let { JSONObject.quote(it) } ?: "null"
    val script =
      """
      (function(){
        var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        var sel = $selector;
        var el = sel ? document.querySelector(sel) : document.elementFromPoint($x, $y);
        if (!el) return JSON.stringify({ok:false, err:'No input element found', vw:vw, vh:vh});
        var tag = (el.tagName || '').toLowerCase();
        var typ = tag === 'input' ? ((el.type || 'text').toLowerCase()) : '';
        if (typ === 'password') {
          return JSON.stringify({ok:false, err:'Password field input blocked from autonomous AI entry for security.', vw:vw, vh:vh});
        }
        if (tag !== 'input' && tag !== 'textarea' && el.isContentEditable !== true) {
          return JSON.stringify({ok:false, err:'Target element <' + tag + '> is not editable.', vw:vw, vh:vh});
        }
        el.focus();
        if (el.isContentEditable === true) { el.innerText = $escapedText; } else { el.value = $escapedText; }
        el.dispatchEvent(new Event('input', {bubbles:true}));
        el.dispatchEvent(new Event('change', {bubbles:true}));
        return JSON.stringify({ok:true, vw:vw, vh:vh});
      })();
      """.trimIndent()
    val resObj = evaluateJs(webView, script)?.let { runCatching { JSONObject(it) }.getOrNull() }
      ?: return MotherDomActionResult(false, "Input failed", errorMessage = "Unable to evaluate text input in WebView.")
    val ok = resObj.optBoolean("ok", false)
    val err = resObj.optString("err", "").takeIf { it.isNotBlank() }
    return MotherDomActionResult(
      succeeded = ok,
      summary = if (ok) "Entered text into DOM field (${text.length} chars)" else (err ?: "Text entry blocked"),
      viewportWidth = resObj.optDouble("vw", 0.0).toFloat(),
      viewportHeight = resObj.optDouble("vh", 0.0).toFloat(),
      errorMessage = if (ok) null else (err ?: "Text entry failed"),
    )
  }

  override suspend fun captureScaledScreenshot(
    environment: MotherEnvironmentType,
    key: String,
    outputDir: File?,
  ): MotherScreenshotMetadata? =
    withContext(Dispatchers.Main) {
      val webView = getAttachedWebView(environment, key) ?: return@withContext null
      if (webView.width <= 0 || webView.height <= 0) return@withContext null
      runCatching {
        val targetWidth = webView.width.coerceAtMost(480)
        val scale = targetWidth.toFloat() / webView.width.toFloat()
        val targetHeight = (webView.height * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        webView.draw(canvas)

        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 85, baos)
        val bytes = baos.toByteArray()
        bmp.recycle()

        val savedFile =
          outputDir?.let { dir ->
            dir.mkdirs()
            File(dir, "mother_snap_${UUID.randomUUID().toString().take(8)}.png").apply {
              writeBytes(bytes)
            }
          }

        MotherScreenshotMetadata(
          captureId = "snap_${UUID.randomUUID().toString().replace("-", "").take(10)}",
          environment = environment,
          widthPx = targetWidth,
          heightPx = targetHeight,
          format = "PNG_THUMBNAIL",
          byteSize = bytes.size,
          previewFilePath = savedFile?.absolutePath,
        )
      }.getOrNull()
    }

  private suspend fun evaluateJs(webView: WebView, script: String): String? =
    withContext(Dispatchers.Main) {
      withTimeoutOrNull(4_000L) {
        suspendCancellableCoroutine { cont ->
          webView.evaluateJavascript(script) { raw ->
            val unquoted =
              if (raw == null || raw == "null") null
              else runCatching { JSONObject("""{"v":$raw}""").optString("v", raw) }.getOrElse { raw }
            if (cont.isActive) cont.resume(unquoted)
          }
        }
      }
    }
}
