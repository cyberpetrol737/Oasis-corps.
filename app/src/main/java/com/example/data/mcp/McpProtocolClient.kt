package com.example.data.mcp

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.domain.model.McpAuthMethod
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpIdentifiers
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.McpTransportType
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class McpInitializeResult(
  val success: Boolean,
  val sessionId: String? = null,
  val negotiatedProtocolVersion: String? = null,
  val serverTitle: String? = null,
  val serverVersion: String? = null,
  val capabilitiesJson: String = "{}",
  val supportsTools: Boolean = false,
  val supportsResources: Boolean = false,
  val supportsPrompts: Boolean = false,
  val supportsListChanged: Boolean = false,
  val httpStatusCode: Int? = null,
  val latencyMs: Long = 0L,
  val warnings: List<String> = emptyList(),
  val errorMessage: String? = null,
)

data class McpToolDiscoveryResult(
  val success: Boolean,
  val tools: List<McpDiscoveredTool> = emptyList(),
  val errorMessage: String? = null,
)

data class McpToolCallResponse(
  val success: Boolean,
  val normalizedOutput: McpNormalizedToolOutput? = null,
  val errorMessage: String? = null,
)

/**
 * Pure protocol layer for Model Context Protocol (MCP 2025-06-18 / 2025-03-26 / 2024-11-05):
 * - JSON-RPC 2.0 over Streamable HTTP (with automatic SSE response framing support)
 * - Redirect validation with cross-origin credential header stripping
 * - Never fakes STDIO connections when local process spawning is unsupported
 */
class McpProtocolClient(
  private val baseHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .writeTimeout(20, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
) {

  private val requestIdSeq = AtomicInteger(1)

  suspend fun initializeSession(
    server: McpServerConfig,
    secretCredential: String?,
    allowGlobalLocalDevHttp: Boolean,
    knownSecrets: Collection<String> = emptyList(),
  ): McpInitializeResult =
    withContext(Dispatchers.IO) {
      val transportSupport = McpSecurityValidator.validateTransportDeploymentSupport(server.transportType)
      if (transportSupport.isFailure) {
        return@withContext McpInitializeResult(
          success = false,
          errorMessage = transportSupport.exceptionOrNull()?.message,
        )
      }

      val endpointCheck =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = server.endpointUrl,
          allowInsecureHttp = server.allowInsecureHttp,
          allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
        )
      if (!endpointCheck.isValid) {
        return@withContext McpInitializeResult(
          success = false,
          errorMessage = endpointCheck.errorMessage ?: "Invalid MCP endpoint URL.",
        )
      }

      val started = System.currentTimeMillis()
      val rpcId = requestIdSeq.getAndIncrement()
      val initPayload =
        JSONObject()
          .put("jsonrpc", "2.0")
          .put("id", rpcId)
          .put("method", "initialize")
          .put(
            "params",
            JSONObject()
              .put("protocolVersion", PREFERRED_PROTOCOL_VERSION)
              .put("capabilities", JSONObject())
              .put(
                "clientInfo",
                JSONObject()
                  .put("name", "OasisCorp")
                  .put("version", "1.0"),
              ),
          )
          .toString()

      val resp =
        executeJsonRpcPost(
          server = server,
          url = endpointCheck.normalizedUrl,
          payloadJson = initPayload,
          secretCredential = secretCredential,
          sessionId = null,
          protocolVersion = null,
          allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
          knownSecrets = knownSecrets,
        )

      val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
      if (!resp.success || resp.rpcEnvelope == null) {
        return@withContext McpInitializeResult(
          success = false,
          httpStatusCode = resp.httpCode,
          latencyMs = latency,
          warnings = endpointCheck.warnings,
          errorMessage = resp.errorMessage ?: "MCP initialization failed.",
        )
      }

      val rpcError = resp.rpcEnvelope.optJSONObject("error")
      if (rpcError != null) {
        val code = rpcError.optInt("code", -1)
        val msg = rpcError.optString("message", "Server rejected initialize request.")
        return@withContext McpInitializeResult(
          success = false,
          httpStatusCode = resp.httpCode,
          latencyMs = latency,
          warnings = endpointCheck.warnings,
          errorMessage = SensitiveDataRedactor.redact("MCP error ($code): $msg", knownSecrets),
        )
      }

      val result = resp.rpcEnvelope.optJSONObject("result")
        ?: return@withContext McpInitializeResult(
          success = false,
          httpStatusCode = resp.httpCode,
          latencyMs = latency,
          warnings = endpointCheck.warnings,
          errorMessage = "MCP initialize response missing 'result' object.",
        )

      val negotiatedVersion =
        result.optString("protocolVersion").takeIf { it.isNotBlank() } ?: FALLBACK_PROTOCOL_VERSION
      val serverInfo = result.optJSONObject("serverInfo")
      val serverTitle =
        serverInfo?.optString("title")?.takeIf { it.isNotBlank() }
          ?: serverInfo?.optString("name")?.takeIf { it.isNotBlank() }
      val serverVersion = serverInfo?.optString("version")?.takeIf { it.isNotBlank() }
      val caps = result.optJSONObject("capabilities") ?: JSONObject()
      val toolsCap = caps.optJSONObject("tools")
      val supportsTools = caps.has("tools")
      val supportsListChanged = toolsCap?.optBoolean("listChanged", false) ?: false
      val supportsResources = caps.has("resources")
      val supportsPrompts = caps.has("prompts")

      val warnings = endpointCheck.warnings.toMutableList()
      if (negotiatedVersion !in SUPPORTED_PROTOCOL_VERSIONS) {
        warnings += "Server negotiated protocol '$negotiatedVersion'; operating in compatibility mode."
      }

      // Send notifications/initialized best-effort per MCP lifecycle specification
      val notifPayload =
        JSONObject()
          .put("jsonrpc", "2.0")
          .put("method", "notifications/initialized")
          .toString()
      runCatching {
        executeNotificationPost(
          server = server,
          url = endpointCheck.normalizedUrl,
          payloadJson = notifPayload,
          secretCredential = secretCredential,
          sessionId = resp.sessionId,
          protocolVersion = negotiatedVersion,
          allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
        )
      }

      McpInitializeResult(
        success = true,
        sessionId = resp.sessionId,
        negotiatedProtocolVersion = negotiatedVersion,
        serverTitle = serverTitle,
        serverVersion = serverVersion,
        capabilitiesJson = caps.toString(),
        supportsTools = supportsTools,
        supportsResources = supportsResources,
        supportsPrompts = supportsPrompts,
        supportsListChanged = supportsListChanged,
        httpStatusCode = resp.httpCode,
        latencyMs = latency,
        warnings = warnings,
      )
    }

  suspend fun discoverTools(
    server: McpServerConfig,
    secretCredential: String?,
    sessionId: String?,
    protocolVersion: String?,
    allowGlobalLocalDevHttp: Boolean,
    existingPoliciesByToolName: Map<String, McpToolPermissionPolicy> = emptyMap(),
    knownSecrets: Collection<String> = emptyList(),
  ): McpToolDiscoveryResult =
    withContext(Dispatchers.IO) {
      val collected = linkedMapOf<String, McpDiscoveredTool>()
      var cursor: String? = null
      var pageCount = 0
      val discoveredAt = System.currentTimeMillis()

      do {
        pageCount++
        val params = JSONObject()
        if (!cursor.isNullOrBlank()) params.put("cursor", cursor)

        val payload =
          JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", requestIdSeq.getAndIncrement())
            .put("method", "tools/list")
            .put("params", params)
            .toString()

        val resp =
          executeJsonRpcPost(
            server = server,
            url = server.endpointUrl,
            payloadJson = payload,
            secretCredential = secretCredential,
            sessionId = sessionId,
            protocolVersion = protocolVersion,
            allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
            knownSecrets = knownSecrets,
          )

        if (!resp.success || resp.rpcEnvelope == null) {
          return@withContext McpToolDiscoveryResult(
            success = false,
            errorMessage = resp.errorMessage ?: "Failed discovering MCP tools.",
          )
        }

        val rpcError = resp.rpcEnvelope.optJSONObject("error")
        if (rpcError != null) {
          val msg = rpcError.optString("message", "Server rejected tools/list.")
          return@withContext McpToolDiscoveryResult(
            success = false,
            errorMessage = SensitiveDataRedactor.redact("tools/list error: $msg", knownSecrets),
          )
        }

        val result = resp.rpcEnvelope.optJSONObject("result") ?: JSONObject()
        val toolsArr = result.optJSONArray("tools") ?: JSONArray()
        for (i in 0 until toolsArr.length()) {
          val item = toolsArr.optJSONObject(i) ?: continue
          val rawName = item.optString("name", "").trim()
          if (rawName.isEmpty()) continue
          val title = item.optString("title").takeIf { it.isNotBlank() }
          val desc =
            item.optString("description", "").trim().ifEmpty {
              "External MCP tool '$rawName' (no description supplied)."
            }
          val schemaObj = item.optJSONObject("inputSchema")
          val schemaValidation = McpSecurityValidator.validateToolSchema(rawName, schemaObj)
          val annotations = item.optJSONObject("annotations")
          val readOnly = annotations?.optBoolean("readOnlyHint", false) ?: false
          val destructive = annotations?.optBoolean("destructiveHint", !readOnly) ?: !readOnly
          val idempotent = annotations?.optBoolean("idempotentHint", false) ?: false
          val openWorld = annotations?.optBoolean("openWorldHint", true) ?: true

          val stableId = McpIdentifiers.stableToolId(server.id, rawName)
          val preservedPolicy =
            existingPoliciesByToolName[rawName] ?: McpToolPermissionPolicy.INHERIT_SERVER

          collected[rawName] =
            McpDiscoveredTool(
              stableId = stableId,
              serverId = server.id,
              serverName = server.name,
              rawToolName = rawName,
              title = title,
              description = desc,
              inputSchemaJson = schemaValidation.normalizedSchemaJson,
              schemaValid = schemaValidation.valid,
              schemaIssues = schemaValidation.issues,
              readOnlyHint = readOnly,
              destructiveHint = destructive,
              idempotentHint = idempotent,
              openWorldHint = openWorld,
              discoveredAtEpochMs = discoveredAt,
              available = schemaValidation.valid,
              permissionPolicy = preservedPolicy,
            )
        }

        cursor = result.optString("nextCursor").takeIf { it.isNotBlank() }
      } while (cursor != null && pageCount < MAX_PAGINATION_PAGES)

      McpToolDiscoveryResult(
        success = true,
        tools = collected.values.toList(),
      )
    }

  suspend fun callTool(
    server: McpServerConfig,
    secretCredential: String?,
    sessionId: String?,
    protocolVersion: String?,
    rawToolName: String,
    argumentsObj: JSONObject,
    maxResultChars: Int,
    allowGlobalLocalDevHttp: Boolean,
    knownSecrets: Collection<String> = emptyList(),
  ): McpToolCallResponse =
    withContext(Dispatchers.IO) {
      val payload =
        JSONObject()
          .put("jsonrpc", "2.0")
          .put("id", requestIdSeq.getAndIncrement())
          .put("method", "tools/call")
          .put(
            "params",
            JSONObject()
              .put("name", rawToolName)
              .put("arguments", argumentsObj),
          )
          .toString()

      val resp =
        executeJsonRpcPost(
          server = server,
          url = server.endpointUrl,
          payloadJson = payload,
          secretCredential = secretCredential,
          sessionId = sessionId,
          protocolVersion = protocolVersion,
          allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
          knownSecrets = knownSecrets,
        )

      if (!resp.success || resp.rpcEnvelope == null) {
        return@withContext McpToolCallResponse(
          success = false,
          errorMessage = resp.errorMessage ?: "MCP tools/call failed.",
        )
      }

      val rpcError = resp.rpcEnvelope.optJSONObject("error")
      if (rpcError != null) {
        val code = rpcError.optInt("code", -1)
        val msg = rpcError.optString("message", "Tool execution failed on MCP server.")
        return@withContext McpToolCallResponse(
          success = false,
          errorMessage = SensitiveDataRedactor.redact("MCP tool error ($code): $msg", knownSecrets),
        )
      }

      val resultObj = resp.rpcEnvelope.optJSONObject("result") ?: JSONObject()
      val normalized =
        McpSecurityValidator.normalizeAndBoundToolResult(
          serverName = server.name,
          rawToolName = rawToolName,
          resultObj = resultObj,
          knownSecrets = knownSecrets,
          maxResultChars = maxResultChars,
        )
      McpToolCallResponse(
        success = true,
        normalizedOutput = normalized,
      )
    }

  suspend fun closeSession(
    server: McpServerConfig,
    secretCredential: String?,
    sessionId: String?,
    allowGlobalLocalDevHttp: Boolean,
  ) {
    if (sessionId.isNullOrBlank()) return
    if (!server.transportType.isSupportedOnAndroidDeployment) return
    withContext(Dispatchers.IO) {
      runCatching {
        val client = clientForTimeout(5_000L)
        val reqBuilder =
          Request.Builder()
            .url(server.endpointUrl)
            .delete()
            .header("Mcp-Session-Id", sessionId)
        attachHeaders(
          builder = reqBuilder,
          server = server,
          secretCredential = secretCredential,
          sessionId = sessionId,
          protocolVersion = server.negotiatedProtocolVersion,
          includeSensitive = true,
        )
        client.newCall(reqBuilder.build()).execute().close()
      }
    }
  }

  private data class RpcPostResult(
    val success: Boolean,
    val httpCode: Int? = null,
    val sessionId: String? = null,
    val rpcEnvelope: JSONObject? = null,
    val errorMessage: String? = null,
  )

  private fun executeJsonRpcPost(
    server: McpServerConfig,
    url: String,
    payloadJson: String,
    secretCredential: String?,
    sessionId: String?,
    protocolVersion: String?,
    allowGlobalLocalDevHttp: Boolean,
    knownSecrets: Collection<String>,
  ): RpcPostResult {
    val client = clientForTimeout(server.timeoutMs)
    val allSecrets =
      (knownSecrets.toList() + listOfNotNull(secretCredential?.takeIf { it.isNotBlank() })).distinct()
    var currentUrl = url
    var includeSensitiveHeaders = true

    for (hop in 0..MAX_REDIRECT_HOPS) {
      val reqBuilder =
        Request.Builder()
          .url(currentUrl)
          .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
          .header("Accept", "application/json, text/event-stream")
          .header("Content-Type", "application/json")
      attachHeaders(
        builder = reqBuilder,
        server = server,
        secretCredential = secretCredential,
        sessionId = sessionId,
        protocolVersion = protocolVersion,
        includeSensitive = includeSensitiveHeaders,
      )

      try {
        client.newCall(reqBuilder.build()).execute().use { resp ->
          if (resp.code in 300..399) {
            val currentUri = URI(currentUrl)
            val redir =
              McpSecurityValidator.validateRedirectTarget(
                currentUri = currentUri,
                locationHeader = resp.header("Location"),
                allowInsecureHttp = server.allowInsecureHttp,
                allowGlobalLocalDevHttp = allowGlobalLocalDevHttp,
              )
            if (!redir.allowed) {
              return RpcPostResult(
                success = false,
                httpCode = resp.code,
                errorMessage = redir.errorMessage,
              )
            }
            if (redir.stripSensitiveHeaders) {
              includeSensitiveHeaders = false
            }
            currentUrl = redir.targetUrl
            return@use
          }

          val returnedSessionId =
            resp.header("Mcp-Session-Id") ?: resp.header("mcp-session-id") ?: sessionId
          val contentType = resp.header("Content-Type").orEmpty().lowercase()
          val rawBody = resp.body?.string().orEmpty()

          if (!resp.isSuccessful) {
            val cleanBody = SensitiveDataRedactor.redact(rawBody.take(220), allSecrets)
            return RpcPostResult(
              success = false,
              httpCode = resp.code,
              sessionId = returnedSessionId,
              errorMessage =
                "HTTP ${resp.code} from MCP server${if (cleanBody.isNotBlank()) ": $cleanBody" else ""}",
            )
          }

          val envelope =
            if (contentType.contains("text/event-stream")) {
              parseFirstJsonRpcFromSse(rawBody)
            } else {
              runCatching { JSONObject(rawBody) }.getOrNull() ?: parseFirstJsonRpcFromSse(rawBody)
            }

          if (envelope == null) {
            return RpcPostResult(
              success = false,
              httpCode = resp.code,
              sessionId = returnedSessionId,
              errorMessage = "MCP server returned non-JSON-RPC payload.",
            )
          }

          return RpcPostResult(
            success = true,
            httpCode = resp.code,
            sessionId = returnedSessionId,
            rpcEnvelope = envelope,
          )
        }
      } catch (e: IOException) {
        return RpcPostResult(
          success = false,
          errorMessage = SensitiveDataRedactor.redact(e.message ?: "MCP network connection failed.", allSecrets),
        )
      } catch (e: Exception) {
        return RpcPostResult(
          success = false,
          errorMessage = SensitiveDataRedactor.redact(e.message ?: "Unexpected MCP client error.", allSecrets),
        )
      }
    }

    return RpcPostResult(
      success = false,
      errorMessage = "MCP request exceeded maximum redirect limit ($MAX_REDIRECT_HOPS).",
    )
  }

  private fun executeNotificationPost(
    server: McpServerConfig,
    url: String,
    payloadJson: String,
    secretCredential: String?,
    sessionId: String?,
    protocolVersion: String?,
    allowGlobalLocalDevHttp: Boolean,
  ) {
    val client = clientForTimeout(server.timeoutMs.coerceAtMost(10_000L))
    val reqBuilder =
      Request.Builder()
        .url(url)
        .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .header("Accept", "application/json, text/event-stream")
        .header("Content-Type", "application/json")
    attachHeaders(
      builder = reqBuilder,
      server = server,
      secretCredential = secretCredential,
      sessionId = sessionId,
      protocolVersion = protocolVersion,
      includeSensitive = true,
    )
    client.newCall(reqBuilder.build()).execute().close()
  }

  private fun attachHeaders(
    builder: Request.Builder,
    server: McpServerConfig,
    secretCredential: String?,
    sessionId: String?,
    protocolVersion: String?,
    includeSensitive: Boolean,
  ) {
    if (!sessionId.isNullOrBlank()) {
      builder.header("Mcp-Session-Id", sessionId)
    }
    if (!protocolVersion.isNullOrBlank()) {
      builder.header("MCP-Protocol-Version", protocolVersion)
    }

    val customObj = runCatching { JSONObject(server.customHeadersJson) }.getOrNull()
    if (customObj != null) {
      customObj.keys().forEach { key ->
        if (!includeSensitive && McpSecurityValidator.isSensitiveHeaderName(key)) {
          return@forEach
        }
        val value = customObj.optString(key, "")
        if (key.isNotBlank() && value.isNotBlank()) {
          builder.header(key, value)
        }
      }
    }

    if (includeSensitive && !secretCredential.isNullOrBlank()) {
      when (server.authMethod) {
        McpAuthMethod.BEARER_TOKEN -> {
          val tokenValue =
            if (secretCredential.startsWith("Bearer ", ignoreCase = true)) secretCredential
            else "Bearer $secretCredential"
          builder.header("Authorization", tokenValue)
        }
        McpAuthMethod.API_KEY_HEADER -> {
          val hdr = server.authHeaderName.trim().ifEmpty { "X-API-Key" }
          builder.header(hdr, secretCredential)
        }
        McpAuthMethod.CUSTOM_HEADERS -> {
          val hdr = server.authHeaderName.trim().ifEmpty { "Authorization" }
          builder.header(hdr, secretCredential)
        }
        McpAuthMethod.NONE -> Unit
      }
    }
  }

  private fun clientForTimeout(timeoutMs: Long): OkHttpClient {
    val bounded = timeoutMs.coerceIn(2_000L, 120_000L)
    return baseHttpClient
      .newBuilder()
      .connectTimeout(bounded.coerceAtMost(20_000L), TimeUnit.MILLISECONDS)
      .readTimeout(bounded, TimeUnit.MILLISECONDS)
      .writeTimeout(bounded.coerceAtMost(30_000L), TimeUnit.MILLISECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build()
  }

  companion object {
    const val PREFERRED_PROTOCOL_VERSION = "2025-06-18"
    const val FALLBACK_PROTOCOL_VERSION = "2024-11-05"
    val SUPPORTED_PROTOCOL_VERSIONS = setOf("2025-06-18", "2025-03-26", "2024-11-05")
    const val MAX_REDIRECT_HOPS = 3
    const val MAX_PAGINATION_PAGES = 20

    internal fun parseFirstJsonRpcFromSse(rawSse: String): JSONObject? {
      if (rawSse.isBlank()) return null
      val dataLines = mutableListOf<String>()
      var lastParsed: JSONObject? = null
      for (line in rawSse.lines()) {
        val trimmed = line.trimEnd()
        if (trimmed.isEmpty()) {
          if (dataLines.isNotEmpty()) {
            val joined = dataLines.joinToString("\n")
            dataLines.clear()
            val candidate = runCatching { JSONObject(joined) }.getOrNull()
            if (candidate != null) {
              if (candidate.has("result") || candidate.has("error")) {
                return candidate
              }
              lastParsed = candidate
            }
          }
        } else if (trimmed.startsWith("data:")) {
          dataLines += trimmed.removePrefix("data:").trimStart()
        }
      }
      if (dataLines.isNotEmpty()) {
        val joined = dataLines.joinToString("\n")
        val candidate = runCatching { JSONObject(joined) }.getOrNull()
        if (candidate != null) return candidate
      }
      return lastParsed
    }
  }
}
