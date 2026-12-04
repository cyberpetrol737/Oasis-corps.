package com.example.data.mcp.presets

import android.util.Base64
import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.McpPresetScopeCatalog
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class GoogleApiEndpoints(
  val driveApiBase: String = "https://www.googleapis.com/drive/v3",
  val driveUploadBase: String = "https://www.googleapis.com/upload/drive/v3",
  val calendarApiBase: String = "https://www.googleapis.com/calendar/v3",
  val gmailApiBase: String = "https://gmail.googleapis.com/gmail/v1",
  val sheetsApiBase: String = "https://sheets.googleapis.com/v4",
  val docsApiBase: String = "https://docs.googleapis.com/v1",
  val allowLoopbackHttp: Boolean = false,
)

class GoogleApiException(
  message: String,
  val httpStatus: Int? = null,
  val missingScope: String? = null,
) : IllegalStateException(message)

class GoogleWorkspaceApiClient(
  private val endpoints: GoogleApiEndpoints = GoogleApiEndpoints(),
  private val okHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .writeTimeout(30, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
) {

  // ==========================
  // GOOGLE DRIVE v3
  // ==========================

  suspend fun driveListFiles(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    query: String? = null,
    pageSize: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
      McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
      McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
    )
    val capped = pageSize.coerceIn(1, 50)
    val effectiveQuery =
      query?.trim()?.takeIf { it.isNotEmpty() } ?: "trashed = false"
    val url =
      buildString {
        append(endpoints.driveApiBase.trimEnd('/')).append("/files")
        append("?pageSize=").append(capped)
        append("&q=").append(urlEncode(effectiveQuery))
        append("&fields=").append(urlEncode("nextPageToken,files(id,name,mimeType,size,modifiedTime,parents,webViewLink)"))
        if (!pageToken.isNullOrBlank()) {
          append("&pageToken=").append(urlEncode(pageToken.trim()))
        }
      }
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun driveSearchFiles(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    nameOrQuery: String,
    pageSize: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    val clean = nameOrQuery.trim()
    val query =
      if (clean.contains("=") || clean.contains(" contains ")) clean
      else {
        val escaped = clean.replace("'", "\\'")
        "name contains '$escaped' and trashed = false"
      }
    return driveListFiles(grantedScopes, tokenProvider, query = query, pageSize = pageSize, pageToken = pageToken)
  }

  suspend fun driveGetFileMetadata(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    fileId: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
      McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
      McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
    )
    val cleanId = fileId.trim()
    require(cleanId.isNotEmpty()) { "Drive fileId is required." }
    val url =
      "${endpoints.driveApiBase.trimEnd('/')}/files/${urlEncode(cleanId)}?fields=" +
        urlEncode("id,name,mimeType,size,modifiedTime,createdTime,parents,webViewLink,description")
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun driveReadFile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    fileId: String,
    maxChars: Int = 24_000,
  ): JSONObject {
    val meta = driveGetFileMetadata(grantedScopes, tokenProvider, fileId)
    val mime = meta.optString("mimeType", "")
    val name = meta.optString("name", fileId)
    val sizeBytes = meta.optString("size", "0").toLongOrNull() ?: 0L

    if (sizeBytes > MAX_DOWNLOAD_BYTES) {
      throw GoogleApiException(
        "Drive file '$name' (${sizeBytes / 1024} KB) exceeds safe mobile context read limit (${MAX_DOWNLOAD_BYTES / 1024} KB)."
      )
    }

    val readUrl =
      when {
        mime == "application/vnd.google-apps.document" ->
          "${endpoints.driveApiBase.trimEnd('/')}/files/${urlEncode(fileId.trim())}/export?mimeType=${urlEncode("text/plain")}"
        mime == "application/vnd.google-apps.spreadsheet" ->
          "${endpoints.driveApiBase.trimEnd('/')}/files/${urlEncode(fileId.trim())}/export?mimeType=${urlEncode("text/csv")}"
        mime == "application/vnd.google-apps.presentation" ->
          "${endpoints.driveApiBase.trimEnd('/')}/files/${urlEncode(fileId.trim())}/export?mimeType=${urlEncode("text/plain")}"
        mime.startsWith("application/vnd.google-apps.") ->
          throw GoogleApiException("Unsupported Google Workspace file type '$mime' for plain text export.")
        isLikelyBinaryMime(mime) ->
          throw GoogleApiException("Binary file '$name' ($mime) cannot be read directly as text.")
        else ->
          "${endpoints.driveApiBase.trimEnd('/')}/files/${urlEncode(fileId.trim())}?alt=media"
      }

    val text = executeRawTextGet(readUrl, tokenProvider, maxBytes = MAX_DOWNLOAD_BYTES)
    val capped = text.take(maxChars.coerceIn(1_000, 40_000))
    return JSONObject()
      .put("id", meta.optString("id", fileId))
      .put("name", name)
      .put("mimeType", mime)
      .put("truncated", text.length > capped.length)
      .put("content", capped)
  }

  suspend fun driveCreateFile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    name: String,
    mimeType: String = "text/plain",
    content: String? = null,
    parentFolderId: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
      McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
    )
    val cleanName = name.trim()
    require(cleanName.isNotEmpty()) { "File name is required." }

    val metadataObj =
      JSONObject()
        .put("name", cleanName)
        .put("mimeType", mimeType.trim().ifEmpty { "text/plain" })
    if (!parentFolderId.isNullOrBlank()) {
      metadataObj.put("parents", JSONArray().put(parentFolderId.trim()))
    }

    if (content == null || mimeType.startsWith("application/vnd.google-apps.")) {
      val url = "${endpoints.driveApiBase.trimEnd('/')}/files?fields=" + urlEncode("id,name,mimeType,parents,webViewLink")
      return executeJsonWrite("POST", url, metadataObj, tokenProvider)
    }

    val boundary = "oasis_drive_${UUID.randomUUID().toString().replace("-", "")}"
    val multipartBody =
      buildString {
        append("--").append(boundary).append("\r\n")
        append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
        append(metadataObj.toString()).append("\r\n")
        append("--").append(boundary).append("\r\n")
        append("Content-Type: ").append(mimeType.ifBlank { "text/plain; charset=UTF-8" }).append("\r\n\r\n")
        append(content).append("\r\n")
        append("--").append(boundary).append("--")
      }
    val uploadUrl =
      "${endpoints.driveUploadBase.trimEnd('/')}/files?uploadType=multipart&fields=" +
        urlEncode("id,name,mimeType,size,parents,webViewLink")
    return executeRawBodyRequest(
      method = "POST",
      url = uploadUrl,
      bodyBytes = multipartBody.toByteArray(Charsets.UTF_8),
      contentType = "multipart/related; boundary=$boundary",
      tokenProvider = tokenProvider,
    )
  }

  suspend fun driveMoveFile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    fileId: String,
    addParentFolderId: String,
    removeParentFolderId: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
      McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
    )
    val cleanFileId = fileId.trim()
    val cleanAdd = addParentFolderId.trim()
    require(cleanFileId.isNotEmpty() && cleanAdd.isNotEmpty()) { "fileId and addParentFolderId are required." }

    val removeIds =
      removeParentFolderId?.trim()?.takeIf { it.isNotEmpty() }
        ?: driveGetFileMetadata(grantedScopes, tokenProvider, cleanFileId)
          .optJSONArray("parents")
          ?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.joinToString(",") }

    val url =
      buildString {
        append(endpoints.driveApiBase.trimEnd('/')).append("/files/").append(urlEncode(cleanFileId))
        append("?addParents=").append(urlEncode(cleanAdd))
        if (!removeIds.isNullOrBlank()) {
          append("&removeParents=").append(urlEncode(removeIds))
        }
        append("&fields=").append(urlEncode("id,name,parents,webViewLink"))
      }
    return executeJsonWrite("PATCH", url, JSONObject(), tokenProvider)
  }

  // ==========================
  // GOOGLE CALENDAR v3
  // ==========================

  suspend fun calendarListCalendars(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    maxResults: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY,
      McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
    )
    val url =
      buildString {
        append(endpoints.calendarApiBase.trimEnd('/')).append("/users/me/calendarList")
        append("?maxResults=").append(maxResults.coerceIn(1, 50))
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun calendarListEvents(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    calendarId: String = "primary",
    timeMinIso: String? = null,
    timeMaxIso: String? = null,
    query: String? = null,
    maxResults: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY,
      McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
    )
    val cleanCal = calendarId.trim().ifEmpty { "primary" }
    val url =
      buildString {
        append(endpoints.calendarApiBase.trimEnd('/')).append("/calendars/").append(urlEncode(cleanCal)).append("/events")
        append("?maxResults=").append(maxResults.coerceIn(1, 50))
        append("&singleEvents=true&orderBy=startTime")
        if (!timeMinIso.isNullOrBlank()) append("&timeMin=").append(urlEncode(timeMinIso.trim()))
        if (!timeMaxIso.isNullOrBlank()) append("&timeMax=").append(urlEncode(timeMaxIso.trim()))
        if (!query.isNullOrBlank()) append("&q=").append(urlEncode(query.trim()))
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun calendarCreateEvent(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    calendarId: String = "primary",
    summary: String,
    startDateTimeIso: String,
    endDateTimeIso: String,
    description: String? = null,
    location: String? = null,
    timeZone: String? = null,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS)
    val cleanCal = calendarId.trim().ifEmpty { "primary" }
    val cleanSummary = summary.trim()
    require(cleanSummary.isNotEmpty()) { "Event summary is required." }

    val startObj = JSONObject().put("dateTime", startDateTimeIso.trim())
    val endObj = JSONObject().put("dateTime", endDateTimeIso.trim())
    if (!timeZone.isNullOrBlank()) {
      startObj.put("timeZone", timeZone.trim())
      endObj.put("timeZone", timeZone.trim())
    }
    val payload =
      JSONObject()
        .put("summary", cleanSummary)
        .put("start", startObj)
        .put("end", endObj)
    if (!description.isNullOrBlank()) payload.put("description", description.trim())
    if (!location.isNullOrBlank()) payload.put("location", location.trim())

    val url = "${endpoints.calendarApiBase.trimEnd('/')}/calendars/${urlEncode(cleanCal)}/events"
    return executeJsonWrite("POST", url, payload, tokenProvider)
  }

  suspend fun calendarUpdateEvent(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    calendarId: String = "primary",
    eventId: String,
    summary: String? = null,
    startDateTimeIso: String? = null,
    endDateTimeIso: String? = null,
    description: String? = null,
    location: String? = null,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS)
    val cleanCal = calendarId.trim().ifEmpty { "primary" }
    val cleanEvent = eventId.trim()
    require(cleanEvent.isNotEmpty()) { "eventId is required." }

    val payload = JSONObject()
    if (!summary.isNullOrBlank()) payload.put("summary", summary.trim())
    if (!startDateTimeIso.isNullOrBlank()) payload.put("start", JSONObject().put("dateTime", startDateTimeIso.trim()))
    if (!endDateTimeIso.isNullOrBlank()) payload.put("end", JSONObject().put("dateTime", endDateTimeIso.trim()))
    if (description != null) payload.put("description", description.trim())
    if (location != null) payload.put("location", location.trim())

    val url =
      "${endpoints.calendarApiBase.trimEnd('/')}/calendars/${urlEncode(cleanCal)}/events/${urlEncode(cleanEvent)}"
    return executeJsonWrite("PATCH", url, payload, tokenProvider)
  }

  suspend fun calendarDeleteEvent(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    calendarId: String = "primary",
    eventId: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS)
    val cleanCal = calendarId.trim().ifEmpty { "primary" }
    val cleanEvent = eventId.trim()
    require(cleanEvent.isNotEmpty()) { "eventId is required." }
    val url =
      "${endpoints.calendarApiBase.trimEnd('/')}/calendars/${urlEncode(cleanCal)}/events/${urlEncode(cleanEvent)}"
    return executeDelete(url, tokenProvider)
      .put("deleted", true)
      .put("calendarId", cleanCal)
      .put("eventId", cleanEvent)
  }

  // ==========================
  // GMAIL v1
  // ==========================

  suspend fun gmailSearchMessages(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    query: String = "",
    maxResults: Int = 10,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
      McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
    )
    val capped = maxResults.coerceIn(1, 20)
    val url =
      buildString {
        append(endpoints.gmailApiBase.trimEnd('/')).append("/users/me/messages")
        append("?maxResults=").append(capped)
        if (query.isNotBlank()) append("&q=").append(urlEncode(query.trim()))
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    val listRes = executeJsonGet(url, tokenProvider)
    val rawMessages = listRes.optJSONArray("messages") ?: JSONArray()
    val enriched = JSONArray()
    val hydrateCount = minOf(rawMessages.length(), 10)
    for (i in 0 until hydrateCount) {
      val msgId = rawMessages.optJSONObject(i)?.optString("id").orEmpty()
      if (msgId.isNotBlank()) {
        val meta = runCatching { gmailGetMessageMetadata(grantedScopes, tokenProvider, msgId) }.getOrNull()
        if (meta != null) enriched.put(meta)
      }
    }
    return JSONObject()
      .put("resultSizeEstimate", listRes.optInt("resultSizeEstimate", rawMessages.length()))
      .put("nextPageToken", listRes.optString("nextPageToken", ""))
      .put("messages", enriched)
  }

  suspend fun gmailGetMessageMetadata(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    messageId: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
      McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
    )
    val cleanId = messageId.trim()
    require(cleanId.isNotEmpty()) { "messageId is required." }
    val url =
      "${endpoints.gmailApiBase.trimEnd('/')}/users/me/messages/${urlEncode(cleanId)}?format=metadata" +
        "&metadataHeaders=Subject&metadataHeaders=From&metadataHeaders=To&metadataHeaders=Date"
    val raw = executeJsonGet(url, tokenProvider)
    val headersMap = extractGmailHeaders(raw.optJSONObject("payload")?.optJSONArray("headers"))
    return JSONObject()
      .put("id", raw.optString("id"))
      .put("threadId", raw.optString("threadId"))
      .put("labelIds", raw.optJSONArray("labelIds") ?: JSONArray())
      .put("snippet", raw.optString("snippet"))
      .put("subject", headersMap["Subject"].orEmpty())
      .put("from", headersMap["From"].orEmpty())
      .put("to", headersMap["To"].orEmpty())
      .put("date", headersMap["Date"].orEmpty())
  }

  suspend fun gmailReadMessage(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    messageId: String,
    maxChars: Int = 16_000,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
      McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
    )
    val cleanId = messageId.trim()
    require(cleanId.isNotEmpty()) { "messageId is required." }
    val url = "${endpoints.gmailApiBase.trimEnd('/')}/users/me/messages/${urlEncode(cleanId)}?format=full"
    val raw = executeJsonGet(url, tokenProvider)
    val payload = raw.optJSONObject("payload")
    val headersMap = extractGmailHeaders(payload?.optJSONArray("headers"))
    val bodyText = extractGmailBody(payload).ifBlank { raw.optString("snippet", "") }
    val capped = bodyText.take(maxChars.coerceIn(1_000, 32_000))
    return JSONObject()
      .put("id", raw.optString("id"))
      .put("threadId", raw.optString("threadId"))
      .put("labelIds", raw.optJSONArray("labelIds") ?: JSONArray())
      .put("subject", headersMap["Subject"].orEmpty())
      .put("from", headersMap["From"].orEmpty())
      .put("to", headersMap["To"].orEmpty())
      .put("date", headersMap["Date"].orEmpty())
      .put("truncated", bodyText.length > capped.length)
      .put("body", capped)
  }

  suspend fun gmailCreateDraft(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    to: String,
    subject: String,
    bodyText: String,
    threadId: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_GMAIL_COMPOSE,
      McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
    )
    val rawEncoded = encodeRfc2822Base64Url(to = to, subject = subject, body = bodyText)
    val messageObj = JSONObject().put("raw", rawEncoded)
    if (!threadId.isNullOrBlank()) messageObj.put("threadId", threadId.trim())
    val payload = JSONObject().put("message", messageObj)
    val url = "${endpoints.gmailApiBase.trimEnd('/')}/users/me/drafts"
    return executeJsonWrite("POST", url, payload, tokenProvider)
  }

  suspend fun gmailSendMessage(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    to: String,
    subject: String,
    bodyText: String,
    threadId: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_GMAIL_COMPOSE,
      McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
    )
    val rawEncoded = encodeRfc2822Base64Url(to = to, subject = subject, body = bodyText)
    val payload = JSONObject().put("raw", rawEncoded)
    if (!threadId.isNullOrBlank()) payload.put("threadId", threadId.trim())
    val url = "${endpoints.gmailApiBase.trimEnd('/')}/users/me/messages/send"
    return executeJsonWrite("POST", url, payload, tokenProvider)
  }

  suspend fun gmailModifyLabels(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    messageId: String,
    addLabelIds: List<String> = emptyList(),
    removeLabelIds: List<String> = emptyList(),
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY)
    val cleanId = messageId.trim()
    require(cleanId.isNotEmpty()) { "messageId is required." }
    val payload =
      JSONObject()
        .put("addLabelIds", JSONArray(addLabelIds.map { it.trim() }.filter { it.isNotEmpty() }))
        .put("removeLabelIds", JSONArray(removeLabelIds.map { it.trim() }.filter { it.isNotEmpty() }))
    val url = "${endpoints.gmailApiBase.trimEnd('/')}/users/me/messages/${urlEncode(cleanId)}/modify"
    return executeJsonWrite("POST", url, payload, tokenProvider)
  }

  // ==========================
  // GOOGLE SHEETS v4
  // ==========================

  suspend fun sheetsGetMetadata(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    spreadsheetId: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_SHEETS_READONLY,
      McpPresetScopeCatalog.SCOPE_SHEETS_RW,
    )
    val cleanId = spreadsheetId.trim()
    require(cleanId.isNotEmpty()) { "spreadsheetId is required." }
    val url =
      "${endpoints.sheetsApiBase.trimEnd('/')}/spreadsheets/${urlEncode(cleanId)}?fields=" +
        urlEncode("spreadsheetId,properties.title,spreadsheetUrl,sheets(properties(sheetId,title,index,gridProperties))")
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun sheetsReadRange(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    spreadsheetId: String,
    rangeA1: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_SHEETS_READONLY,
      McpPresetScopeCatalog.SCOPE_SHEETS_RW,
    )
    val cleanId = spreadsheetId.trim()
    val cleanRange = rangeA1.trim()
    require(cleanId.isNotEmpty() && cleanRange.isNotEmpty()) { "spreadsheetId and range are required." }
    val url = "${endpoints.sheetsApiBase.trimEnd('/')}/spreadsheets/${urlEncode(cleanId)}/values/${urlEncode(cleanRange)}"
    return executeJsonGet(url, tokenProvider)
  }

  suspend fun sheetsUpdateRange(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    spreadsheetId: String,
    rangeA1: String,
    values: JSONArray,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_SHEETS_RW)
    val cleanId = spreadsheetId.trim()
    val cleanRange = rangeA1.trim()
    require(cleanId.isNotEmpty() && cleanRange.isNotEmpty()) { "spreadsheetId and range are required." }
    val body =
      JSONObject()
        .put("range", cleanRange)
        .put("majorDimension", "ROWS")
        .put("values", values)
    val url =
      "${endpoints.sheetsApiBase.trimEnd('/')}/spreadsheets/${urlEncode(cleanId)}/values/${urlEncode(cleanRange)}?valueInputOption=USER_ENTERED"
    return executeJsonWrite("PUT", url, body, tokenProvider)
  }

  suspend fun sheetsCreateSpreadsheet(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    title: String,
    sheetTitles: List<String> = emptyList(),
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_SHEETS_RW)
    val cleanTitle = title.trim()
    require(cleanTitle.isNotEmpty()) { "Spreadsheet title is required." }
    val payload = JSONObject().put("properties", JSONObject().put("title", cleanTitle))
    if (sheetTitles.isNotEmpty()) {
      val arr = JSONArray()
      sheetTitles.map { it.trim() }.filter { it.isNotEmpty() }.forEach { sTitle ->
        arr.put(JSONObject().put("properties", JSONObject().put("title", sTitle)))
      }
      if (arr.length() > 0) payload.put("sheets", arr)
    }
    val url = "${endpoints.sheetsApiBase.trimEnd('/')}/spreadsheets"
    return executeJsonWrite("POST", url, payload, tokenProvider)
  }

  // ==========================
  // GOOGLE DOCS v1
  // ==========================

  suspend fun docsGetDocument(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    documentId: String,
    maxChars: Int = 24_000,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_DOCS_READONLY,
      McpPresetScopeCatalog.SCOPE_DOCS_RW,
    )
    val cleanId = documentId.trim()
    require(cleanId.isNotEmpty()) { "documentId is required." }
    val url = "${endpoints.docsApiBase.trimEnd('/')}/documents/${urlEncode(cleanId)}"
    val raw = executeJsonGet(url, tokenProvider)
    val extractedText = extractGoogleDocPlainText(raw)
    val capped = extractedText.take(maxChars.coerceIn(1_000, 40_000))
    return JSONObject()
      .put("documentId", raw.optString("documentId", cleanId))
      .put("title", raw.optString("title", ""))
      .put("revisionId", raw.optString("revisionId", ""))
      .put("truncated", extractedText.length > capped.length)
      .put("plainText", capped)
  }

  suspend fun docsCreateDocument(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    title: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_DOCS_RW)
    val cleanTitle = title.trim()
    require(cleanTitle.isNotEmpty()) { "Document title is required." }
    val url = "${endpoints.docsApiBase.trimEnd('/')}/documents"
    return executeJsonWrite("POST", url, JSONObject().put("title", cleanTitle), tokenProvider)
  }

  suspend fun docsBatchUpdate(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    documentId: String,
    requests: JSONArray,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_DOCS_RW)
    val cleanId = documentId.trim()
    require(cleanId.isNotEmpty()) { "documentId is required." }
    val url = "${endpoints.docsApiBase.trimEnd('/')}/documents/${urlEncode(cleanId)}:batchUpdate"
    return executeJsonWrite("POST", url, JSONObject().put("requests", requests), tokenProvider)
  }

  // ==========================
  // HTTP & PARSING HELPERS
  // ==========================

  private fun requireAnyScope(grantedScopes: Set<String>, vararg allowed: String) {
    if (allowed.any { it in grantedScopes }) return
    val needed = allowed.firstOrNull().orEmpty()
    throw GoogleApiException(
      message =
        "Missing required Google OAuth scope (${allowed.joinToString(" or ")}). Authorize this scope in MCP Mothership -> Presets.",
      httpStatus = 403,
      missingScope = needed,
    )
  }

  private suspend fun executeJsonGet(
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    val raw = executeRawTextGet(url, tokenProvider)
    return runCatching { JSONObject(raw) }.getOrElse {
      throw GoogleApiException("Expected JSON object response from Google API.")
    }
  }

  private suspend fun executeRawTextGet(
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
    maxBytes: Int = 1_048_576,
  ): String =
    executeWithTokenRefresh(tokenProvider) { token ->
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = url,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) throw GoogleApiException(check.errorMessage ?: "Unsafe endpoint URL.")
      val request =
        Request.Builder()
          .url(url)
          .get()
          .header("Authorization", "Bearer $token")
          .header("Accept", "application/json, text/plain, text/csv")
          .build()
      okHttpClient.newCall(request).execute().use { resp ->
        val rawBytes = resp.body?.bytes() ?: ByteArray(0)
        val clipped =
          if (rawBytes.size > maxBytes) rawBytes.copyOf(maxBytes) else rawBytes
        val text = String(clipped, Charsets.UTF_8)
        HttpCallOutcome(resp.code, resp.isSuccessful, text)
      }
    }

  private suspend fun executeJsonWrite(
    method: String,
    url: String,
    body: JSONObject,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject =
    executeRawBodyRequest(
      method = method,
      url = url,
      bodyBytes = body.toString().toByteArray(Charsets.UTF_8),
      contentType = "application/json; charset=UTF-8",
      tokenProvider = tokenProvider,
    )

  private suspend fun executeDelete(
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    val raw =
      executeWithTokenRefresh(tokenProvider) { token ->
        val check =
          McpSecurityValidator.validateRemoteEndpoint(
            rawUrl = url,
            allowInsecureHttp = endpoints.allowLoopbackHttp,
            allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
          )
        if (!check.isValid) throw GoogleApiException(check.errorMessage ?: "Unsafe endpoint URL.")
        val request =
          Request.Builder()
            .url(url)
            .delete()
            .header("Authorization", "Bearer $token")
            .build()
        okHttpClient.newCall(request).execute().use { resp ->
          HttpCallOutcome(resp.code, resp.isSuccessful, resp.body?.string().orEmpty())
        }
      }
    return runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrDefault(JSONObject())
  }

  private suspend fun executeRawBodyRequest(
    method: String,
    url: String,
    bodyBytes: ByteArray,
    contentType: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    val raw =
      executeWithTokenRefresh(tokenProvider) { token ->
        val check =
          McpSecurityValidator.validateRemoteEndpoint(
            rawUrl = url,
            allowInsecureHttp = endpoints.allowLoopbackHttp,
            allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
          )
        if (!check.isValid) throw GoogleApiException(check.errorMessage ?: "Unsafe endpoint URL.")
        val reqBody = bodyBytes.toRequestBody(contentType.toMediaType())
        val request =
          Request.Builder()
            .url(url)
            .method(method, reqBody)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        okHttpClient.newCall(request).execute().use { resp ->
          HttpCallOutcome(resp.code, resp.isSuccessful, resp.body?.string().orEmpty())
        }
      }
    return runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrElse {
      throw GoogleApiException("Malformed JSON response from Google API.")
    }
  }

  private data class HttpCallOutcome(
    val code: Int,
    val isSuccessful: Boolean,
    val body: String,
  )

  private suspend fun executeWithTokenRefresh(
    tokenProvider: suspend (Boolean) -> Result<String>,
    call: (token: String) -> HttpCallOutcome,
  ): String =
    withContext(Dispatchers.IO) {
      var token =
        tokenProvider(false).getOrElse { err ->
          throw GoogleApiException(err.message ?: "Google OAuth token unavailable.")
        }
      var outcome = call(token)
      if (outcome.code == 401) {
        val refreshed = tokenProvider(true)
        if (refreshed.isSuccess) {
          token = refreshed.getOrThrow()
          outcome = call(token)
        }
      }
      if (!outcome.isSuccessful) {
        val parsedMsg = extractGoogleApiError(outcome.body, outcome.code)
        throw GoogleApiException(
          SensitiveDataRedactor.redact(parsedMsg, listOf(token)),
          httpStatus = outcome.code,
        )
      }
      SensitiveDataRedactor.redact(outcome.body, listOf(token))
    }

  private fun extractGoogleApiError(rawBody: String, status: Int): String {
    val errObj = runCatching { JSONObject(rawBody).optJSONObject("error") }.getOrNull()
    val apiMessage = errObj?.optString("message")?.takeIf { it.isNotBlank() }
    val reason =
      errObj
        ?.optJSONArray("errors")
        ?.optJSONObject(0)
        ?.optString("reason")
        ?.takeIf { it.isNotBlank() }
    val hint =
      when {
        status == 403 && reason == "accessNotConfigured" ->
          " (Enable this API in your Google Cloud Console project under APIs & Services.)"
        status == 403 && reason == "insufficientPermissions" ->
          " (Additional OAuth scope consent is required.)"
        status == 401 -> " (OAuth token rejected or expired; reconnect Google preset.)"
        else -> ""
      }
    return "Google API HTTP $status: ${apiMessage ?: rawBody.take(220).ifBlank { "Request failed" }}$hint"
  }

  private fun encodeRfc2822Base64Url(to: String, subject: String, body: String): String {
    val cleanTo = to.trim()
    val cleanSubject = subject.trim()
    require(cleanTo.isNotEmpty() && !cleanTo.contains('\r') && !cleanTo.contains('\n')) {
      "Recipient email address is invalid."
    }
    require(!cleanSubject.contains('\r') && !cleanSubject.contains('\n')) {
      "Email subject contains invalid line breaks."
    }
    val mime =
      "To: $cleanTo\r\n" +
        "Subject: $cleanSubject\r\n" +
        "Content-Type: text/plain; charset=\"UTF-8\"\r\n" +
        "\r\n" +
        body
    return Base64.encodeToString(
      mime.toByteArray(Charsets.UTF_8),
      Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )
  }

  private fun extractGmailHeaders(headersArr: JSONArray?): Map<String, String> {
    if (headersArr == null) return emptyMap()
    val out = linkedMapOf<String, String>()
    for (i in 0 until headersArr.length()) {
      val item = headersArr.optJSONObject(i) ?: continue
      val name = item.optString("name", "")
      if (name.isNotBlank()) out[name] = item.optString("value", "")
    }
    return out
  }

  private fun extractGmailBody(payload: JSONObject?): String {
    if (payload == null) return ""
    val mimeType = payload.optString("mimeType", "")
    val directData = payload.optJSONObject("body")?.optString("data").orEmpty()
    if (directData.isNotBlank() && (mimeType.startsWith("text/plain") || mimeType.isBlank())) {
      return decodeBase64UrlUtf8(directData)
    }
    val parts = payload.optJSONArray("parts")
    if (parts != null) {
      for (i in 0 until parts.length()) {
        val part = parts.optJSONObject(i) ?: continue
        val nested = extractGmailBody(part)
        if (nested.isNotBlank()) return nested
      }
    }
    if (directData.isNotBlank() && mimeType.startsWith("text/html")) {
      return decodeBase64UrlUtf8(directData).replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
    }
    return ""
  }

  private fun decodeBase64UrlUtf8(encoded: String): String =
    runCatching {
      val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
      String(bytes, Charsets.UTF_8)
    }.getOrDefault("")

  private fun extractGoogleDocPlainText(doc: JSONObject): String {
    val contentArr = doc.optJSONObject("body")?.optJSONArray("content") ?: return ""
    return buildString {
      for (i in 0 until contentArr.length()) {
        val elem = contentArr.optJSONObject(i) ?: continue
        val paragraph = elem.optJSONObject("paragraph")
        if (paragraph != null) {
          val elements = paragraph.optJSONArray("elements") ?: continue
          for (j in 0 until elements.length()) {
            val textRun = elements.optJSONObject(j)?.optJSONObject("textRun")
            val text = textRun?.optString("content").orEmpty()
            if (text.isNotEmpty()) append(text)
          }
        }
      }
    }
  }

  private fun isLikelyBinaryMime(mime: String): Boolean {
    val lower = mime.lowercase()
    return lower.startsWith("image/") ||
      lower.startsWith("video/") ||
      lower.startsWith("audio/") ||
      lower == "application/pdf" ||
      lower == "application/zip" ||
      lower == "application/octet-stream"
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  companion object {
    private const val MAX_DOWNLOAD_BYTES = 512 * 1024
  }
}
