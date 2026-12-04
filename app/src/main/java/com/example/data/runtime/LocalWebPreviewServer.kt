package com.example.data.runtime

import com.example.domain.model.RuntimeDiagnosticCategory
import com.example.domain.model.RuntimeDiagnosticSeverity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/**
 * Sandboxed in-process HTTP/1.1 loopback server serving ONLY a single project's confined
 * workspace directory over 127.0.0.1 with per-session token authorization, Host header checks,
 * path traversal protection, bounded worker threads, and runtime JS log ingestion.
 */
class LocalWebPreviewServer(
  private val projectRoot: File,
  initialEntryPath: String,
  initialSnapshotVersion: String,
  private val requestedPort: Int? = null,
  private val onDiagnosticEvent: (
    severity: RuntimeDiagnosticSeverity,
    category: RuntimeDiagnosticCategory,
    message: String,
    filePath: String?,
    lineNumber: Int?,
  ) -> Unit = { _, _, _, _, _ -> },
  private val onServerStoppedUnexpectedly: (Throwable) -> Unit = {},
) {
  val sessionToken: String = generateSessionToken()

  private val canonicalRoot: File = projectRoot.canonicalFile
  private val running = AtomicBoolean(false)
  private val entryPathRef = AtomicReference(normalizeEntry(initialEntryPath))
  private val snapshotVersionRef = AtomicReference(initialSnapshotVersion)
  private val reloadRevisionRef = AtomicInteger(1)

  @Volatile private var serverSocket: ServerSocket? = null
  @Volatile private var acceptThread: Thread? = null
  @Volatile private var workerPool: ExecutorService? = null

  val port: Int?
    get() = serverSocket?.localPort?.takeIf { isAlive() }

  fun isAlive(): Boolean = running.get() && serverSocket?.isClosed == false

  fun currentEntryUrl(): String? {
    val activePort = port ?: return null
    val entry = entryPathRef.get().trimStart('/')
    return "http://127.0.0.1:$activePort/p/$sessionToken/$entry"
  }

  fun start(): Result<Int> {
    if (isAlive()) {
      return Result.success(serverSocket!!.localPort)
    }
    return runCatching {
      val bindPort = requestedPort?.takeIf { it in 1024..65535 } ?: 0
      val loopback = InetAddress.getByName("127.0.0.1")
      val socket = ServerSocket(bindPort, 16, loopback)
      serverSocket = socket
      running.set(true)

      val pool =
        Executors.newFixedThreadPool(4) { runnable ->
          Thread(runnable, "oasis-preview-worker").apply { isDaemon = true }
        }
      workerPool = pool

      val thread =
        Thread({
          acceptLoop(socket, pool)
        }, "oasis-preview-accept-$sessionToken").apply {
          isDaemon = true
          start()
        }
      acceptThread = thread
      socket.localPort
    }
  }

  fun updateSnapshot(entryPath: String, newSnapshotVersion: String): Int {
    entryPathRef.set(normalizeEntry(entryPath))
    snapshotVersionRef.set(newSnapshotVersion)
    return reloadRevisionRef.incrementAndGet()
  }

  fun stop() {
    running.set(false)
    runCatching { serverSocket?.close() }
    serverSocket = null
    runCatching { workerPool?.shutdownNow() }
    workerPool = null
    acceptThread?.interrupt()
    acceptThread = null
  }

  private fun acceptLoop(socket: ServerSocket, pool: ExecutorService) {
    while (running.get() && !socket.isClosed) {
      try {
        val client = socket.accept()
        if (!running.get()) {
          runCatching { client.close() }
          break
        }
        pool.execute { handleClient(client) }
      } catch (e: Throwable) {
        if (running.get()) {
          running.set(false)
          onServerStoppedUnexpectedly(e)
        }
        break
      }
    }
  }

  private fun handleClient(client: Socket) {
    client.use { sock ->
      sock.soTimeout = 5_000
      val input = BufferedInputStream(sock.getInputStream())
      val output = BufferedOutputStream(sock.getOutputStream())

      val requestLine = readLine(input) ?: return
      val parts = requestLine.split(' ')
      if (parts.size < 2) {
        writeTextResponse(output, 400, "Bad Request", "text/plain", "Malformed HTTP request.")
        return
      }
      val method = parts[0].uppercase()
      val rawTarget = parts[1]

      var contentLength = 0
      var hostHeader: String? = null
      while (true) {
        val headerLine = readLine(input) ?: break
        if (headerLine.isEmpty()) break
        val colon = headerLine.indexOf(':')
        if (colon > 0) {
          val key = headerLine.substring(0, colon).trim().lowercase()
          val value = headerLine.substring(colon + 1).trim()
          if (key == "content-length") {
            contentLength = value.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
          } else if (key == "host") {
            hostHeader = value
          }
        }
      }

      if (!isAllowedLoopbackHost(hostHeader)) {
        onDiagnosticEvent(
          RuntimeDiagnosticSeverity.WARNING,
          RuntimeDiagnosticCategory.SECURITY_VIOLATION,
          "Blocked non-loopback preview request Host header.",
          null,
          null,
        )
        writeTextResponse(output, 403, "Forbidden", "text/plain", "Loopback host required.")
        return
      }

      val pathOnly = rawTarget.substringBefore('?').substringBefore('#')
      val prefix = "/p/$sessionToken"
      if (!pathOnly.startsWith(prefix)) {
        writeTextResponse(output, 403, "Forbidden", "text/plain", "Invalid preview session.")
        return
      }

      val subPath = pathOnly.removePrefix(prefix).ifEmpty { "/" }

      if (method == "POST" && subPath == "/__oasis_log") {
        val bodyBytes = readFixedBody(input, contentLength)
        ingestBrowserLog(String(bodyBytes, StandardCharsets.UTF_8))
        writeTextResponse(output, 204, "No Content", "text/plain", "")
        return
      }

      if (method != "GET" && method != "HEAD") {
        writeTextResponse(output, 405, "Method Not Allowed", "text/plain", "Read-only preview server.")
        return
      }

      if (subPath == "/__oasis_health") {
        val json =
          JSONObject()
            .put("ok", true)
            .put("version", snapshotVersionRef.get())
            .put("revision", reloadRevisionRef.get())
            .toString()
        writeTextResponse(output, 200, "OK", "application/json; charset=utf-8", json, headerOnly = method == "HEAD")
        return
      }

      val decodedSubPath =
        runCatching { URLDecoder.decode(subPath, "UTF-8") }.getOrElse {
          writeTextResponse(output, 400, "Bad Request", "text/plain", "Invalid URI encoding.")
          return
        }

      if (decodedSubPath.contains('\u0000') || decodedSubPath.contains('\\') || containsDotDotSegment(decodedSubPath)) {
        onDiagnosticEvent(
          RuntimeDiagnosticSeverity.ERROR,
          RuntimeDiagnosticCategory.SECURITY_VIOLATION,
          "Blocked confined-workspace path traversal attempt ($decodedSubPath).",
          null,
          null,
        )
        writeTextResponse(output, 403, "Forbidden", "text/plain", "Access denied outside project workspace.")
        return
      }

      val requestedRelative =
        decodedSubPath.trimStart('/').ifEmpty { entryPathRef.get() }
      val resolvedCandidate = resolveWithinWorkspace(requestedRelative)
      if (resolvedCandidate == null) {
        onDiagnosticEvent(
          RuntimeDiagnosticSeverity.ERROR,
          RuntimeDiagnosticCategory.SECURITY_VIOLATION,
          "Blocked out-of-workspace file access ($requestedRelative).",
          null,
          null,
        )
        writeTextResponse(output, 403, "Forbidden", "text/plain", "Access denied.")
        return
      }

      val targetFile =
        if (resolvedCandidate.isDirectory) {
          val indexInDir = File(resolvedCandidate, "index.html")
          if (indexInDir.canonicalFile.toPath().startsWith(canonicalRoot.toPath()) && indexInDir.isFile) {
            indexInDir
          } else {
            null
          }
        } else {
          resolvedCandidate
        }

      if (targetFile == null || !targetFile.exists() || !targetFile.isFile) {
        onDiagnosticEvent(
          RuntimeDiagnosticSeverity.WARNING,
          RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
          "404 Not Found: $requestedRelative",
          requestedRelative,
          null,
        )
        writeTextResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "File not found in project.")
        return
      }

      val ext = targetFile.extension.lowercase()
      val mimeType = mimeTypeForExtension(ext)
      val rawBytes =
        runCatching { targetFile.readBytes() }.getOrElse { err ->
          onDiagnosticEvent(
            RuntimeDiagnosticSeverity.ERROR,
            RuntimeDiagnosticCategory.PREVIEW_LOAD_ERROR,
            "Failed reading asset $requestedRelative: ${err.message ?: "I/O error"}",
            requestedRelative,
            null,
          )
          writeTextResponse(output, 500, "Internal Server Error", "text/plain", "Read failure.")
          return
        }

      val payloadBytes =
        if (ext == "html" || ext == "htm") {
          injectRuntimeDiagnosticBridge(String(rawBytes, StandardCharsets.UTF_8))
            .toByteArray(StandardCharsets.UTF_8)
        } else {
          rawBytes
        }

      writeBytesResponse(
        output = output,
        statusCode = 200,
        statusText = "OK",
        contentType = mimeType,
        body = payloadBytes,
        headerOnly = method == "HEAD",
      )
    }
  }

  private fun resolveWithinWorkspace(relativePath: String): File? {
    val clean = relativePath.trimStart('/')
    val candidate = File(canonicalRoot, clean)
    val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
    val rootPath = canonicalRoot.toPath()
    val targetPath = canonicalCandidate.toPath()
    if (!targetPath.startsWith(rootPath)) return null
    return canonicalCandidate
  }

  private fun containsDotDotSegment(path: String): Boolean =
    path.split('/').any { it == ".." }

  private fun isAllowedLoopbackHost(hostHeader: String?): Boolean {
    if (hostHeader.isNullOrBlank()) return true
    val hostOnly = hostHeader.substringBefore(':').trim().lowercase()
    return hostOnly == "127.0.0.1" || hostOnly == "localhost"
  }

  private fun ingestBrowserLog(rawJson: String) {
    val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
    val level = obj.optString("level", "error").lowercase()
    val rawMessage = obj.optString("message", "").take(600).trim()
    if (rawMessage.isBlank()) return
    val file = obj.optString("file", "").takeIf { it.isNotBlank() }?.let { sanitizeUrlToRelative(it) }
    val line = obj.optInt("line", 0).takeIf { it > 0 }
    val severity =
      when (level) {
        "warn", "warning" -> RuntimeDiagnosticSeverity.WARNING
        "info", "log" -> RuntimeDiagnosticSeverity.INFO
        else -> RuntimeDiagnosticSeverity.ERROR
      }
    val category =
      if (severity == RuntimeDiagnosticSeverity.WARNING) RuntimeDiagnosticCategory.WARNING
      else RuntimeDiagnosticCategory.JAVASCRIPT_ERROR
    onDiagnosticEvent(severity, category, sanitizeSensitiveText(rawMessage), file, line)
  }

  private fun sanitizeUrlToRelative(rawFile: String): String {
    val marker = "/p/$sessionToken/"
    val idx = rawFile.indexOf(marker)
    return if (idx >= 0) rawFile.substring(idx + marker.length).substringBefore('?')
    else rawFile.substringAfterLast('/').substringBefore('?')
  }

  private fun sanitizeSensitiveText(input: String): String =
    input.replace(Regex("(sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{12,}|Bearer\\s+\\S+)"), "[REDACTED]")

  private fun injectRuntimeDiagnosticBridge(html: String): String {
    val script =
      """
      <script data-oasis-runtime-bridge="1">
      (function(){
        if (window.__oasisBridgeInstalled) return;
        window.__oasisBridgeInstalled = true;
        var post = function(level, message, file, line) {
          try {
            if (window.OasisPreviewBridge && window.OasisPreviewBridge.onDiagnostic) {
              window.OasisPreviewBridge.onDiagnostic(String(level), String(message), String(file || ''), Number(line || 0));
              return;
            }
            if (navigator.sendBeacon) {
              navigator.sendBeacon('/p/$sessionToken/__oasis_log', JSON.stringify({ level: level, message: message, file: file, line: line }));
            }
          } catch (_) {}
        };
        window.addEventListener('error', function(e) {
          post('error', e.message || 'Uncaught script error', e.filename || '', e.lineno || 0);
        });
        window.addEventListener('unhandledrejection', function(e) {
          var reason = e.reason && e.reason.message ? e.reason.message : String(e.reason || 'Unhandled promise rejection');
          post('error', reason, '', 0);
        });
        var origErr = console.error;
        console.error = function() {
          try { post('error', Array.prototype.slice.call(arguments).join(' '), '', 0); } catch (_) {}
          if (origErr) return origErr.apply(console, arguments);
        };
        var origWarn = console.warn;
        console.warn = function() {
          try { post('warn', Array.prototype.slice.call(arguments).join(' '), '', 0); } catch (_) {}
          if (origWarn) return origWarn.apply(console, arguments);
        };
      })();
      </script>
      """.trimIndent()

    val bodyClose = html.lastIndexOf("</body>", ignoreCase = true)
    return if (bodyClose >= 0) {
      html.substring(0, bodyClose) + "\n$script\n" + html.substring(bodyClose)
    } else {
      "$html\n$script\n"
    }
  }

  private fun writeTextResponse(
    output: BufferedOutputStream,
    statusCode: Int,
    statusText: String,
    contentType: String,
    body: String,
    headerOnly: Boolean = false,
  ) {
    writeBytesResponse(
      output = output,
      statusCode = statusCode,
      statusText = statusText,
      contentType = contentType,
      body = body.toByteArray(StandardCharsets.UTF_8),
      headerOnly = headerOnly,
    )
  }

  private fun writeBytesResponse(
    output: BufferedOutputStream,
    statusCode: Int,
    statusText: String,
    contentType: String,
    body: ByteArray,
    headerOnly: Boolean = false,
  ) {
    val headers =
      buildString {
        append("HTTP/1.1 $statusCode $statusText\r\n")
        append("Content-Type: $contentType\r\n")
        append("Content-Length: ${body.size}\r\n")
        append("Connection: close\r\n")
        append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
        append("X-Content-Type-Options: nosniff\r\n")
        append("X-Oasis-Preview: isolated\r\n")
        append("Referrer-Policy: no-referrer\r\n")
        append("\r\n")
      }
    output.write(headers.toByteArray(StandardCharsets.US_ASCII))
    if (!headerOnly && body.isNotEmpty()) {
      output.write(body)
    }
    output.flush()
  }

  private fun readLine(input: InputStream): String? {
    val sb = StringBuilder()
    var b = input.read()
    if (b == -1) return null
    while (b != -1) {
      if (b == '\n'.code) break
      if (b != '\r'.code) {
        sb.append(b.toChar())
        if (sb.length > 8192) break
      }
      b = input.read()
    }
    return sb.toString()
  }

  private fun readFixedBody(input: InputStream, contentLength: Int): ByteArray {
    if (contentLength <= 0) return ByteArray(0)
    val buffer = ByteArray(contentLength)
    var readTotal = 0
    while (readTotal < contentLength) {
      val n = input.read(buffer, readTotal, contentLength - readTotal)
      if (n <= 0) break
      readTotal += n
    }
    return if (readTotal == contentLength) buffer else buffer.copyOf(readTotal)
  }

  private fun normalizeEntry(raw: String): String =
    raw.trimStart('/').ifBlank { "index.html" }

  private fun mimeTypeForExtension(ext: String): String =
    when (ext) {
      "html", "htm" -> "text/html; charset=utf-8"
      "css" -> "text/css; charset=utf-8"
      "js", "mjs" -> "application/javascript; charset=utf-8"
      "json" -> "application/json; charset=utf-8"
      "svg" -> "image/svg+xml"
      "png" -> "image/png"
      "jpg", "jpeg" -> "image/jpeg"
      "gif" -> "image/gif"
      "webp" -> "image/webp"
      "ico" -> "image/x-icon"
      "wasm" -> "application/wasm"
      "woff" -> "font/woff"
      "woff2" -> "font/woff2"
      "txt", "md" -> "text/plain; charset=utf-8"
      else -> "application/octet-stream"
    }

  private fun generateSessionToken(): String {
    val bytes = ByteArray(12)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
  }

  companion object {
    private const val MAX_BODY_BYTES = 16 * 1024
  }
}
