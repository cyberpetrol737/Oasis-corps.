package com.example.data.mcp.presets

import com.example.domain.model.GoogleServiceCategory
import com.example.domain.model.InstagramAccountType
import com.example.domain.model.InstagramCapabilityCategory
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpIdentifiers
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.McpToolPermissionPolicy

data class McpPresetToolSpec(
  val rawToolName: String,
  val presetId: McpPresetId,
  val serviceCategory: GoogleServiceCategory?,
  val title: String,
  val description: String,
  val requiredAnyScopes: Set<String>,
  val inputSchemaJson: String,
  val readOnlyHint: Boolean,
  val destructiveHint: Boolean,
  val quotaUnitsCost: Int = 0,
  val highRiskDefaultAsk: Boolean = !readOnlyHint,
  val instagramCategory: InstagramCapabilityCategory? = null,
  val requiresNonBypassableAiApproval: Boolean = false,
) {
  val stableId: String
    get() = McpIdentifiers.stableToolId(presetId.toolNamespace, rawToolName)

  val riskClassificationLabel: String
    get() =
      when {
        requiresNonBypassableAiApproval -> "Paid Action (Explicit Approval Required)"
        destructiveHint -> "High-Risk External Mutation"
        !readOnlyHint || highRiskDefaultAsk -> "External Write (Approval-Gated)"
        else -> "Read-Only"
      }

  fun isScopeSatisfied(grantedScopes: Set<String>): Boolean =
    requiredAnyScopes.isEmpty() || requiredAnyScopes.any { it in grantedScopes }

  fun isActiveForConnection(conn: McpPresetConnectionState): Boolean {
    if (!conn.isOperational) return false
    if (serviceCategory != null && serviceCategory !in conn.enabledServices) return false
    if (!isScopeSatisfied(conn.grantedScopes)) return false
    return true
  }

  fun toDiscoveredTool(conn: McpPresetConnectionState): McpDiscoveredTool {
    val active = isActiveForConnection(conn)
    val serviceOk = serviceCategory == null || serviceCategory in conn.enabledServices
    val scopeOk = isScopeSatisfied(conn.grantedScopes)
    val issues =
      when {
        !conn.enabled -> "Preset disabled."
        conn.presetId == McpPresetId.HIGGSFIELD && !conn.hasValidClientConfig ->
          "Higgsfield API Key ID & Secret required."
        conn.presetId == McpPresetId.INSTAGRAM &&
          conn.instagramAccountType != null &&
          !conn.isInstagramProfessionalEligible ->
          "Account @${conn.instagramUsername ?: "user"} is ${InstagramAccountType.fromApiValue(conn.instagramAccountType).label}; switch to Business or Creator."
        !conn.isOperational -> "Preset status: ${conn.connectionStatus.label}."
        !serviceOk -> "Service ${serviceCategory?.displayName} is disabled in Google preset."
        !scopeOk -> "Requires OAuth scope: ${requiredAnyScopes.firstOrNull().orEmpty()}"
        else -> null
      }
    val policy =
      conn.toolPolicies[stableId]
        ?: if (highRiskDefaultAsk) McpToolPermissionPolicy.ASK_EVERY_TIME
        else McpToolPermissionPolicy.INHERIT_SERVER

    return McpDiscoveredTool(
      stableId = stableId,
      serverId = conn.presetId.integrationId,
      serverName = conn.presetId.displayName,
      rawToolName = rawToolName,
      title = title,
      description = description,
      inputSchemaJson = inputSchemaJson,
      schemaValid = true,
      schemaIssues = issues,
      readOnlyHint = readOnlyHint,
      destructiveHint = destructiveHint,
      idempotentHint = readOnlyHint,
      openWorldHint = true,
      discoveredAtEpochMs = conn.lastConnectedAtEpochMs ?: conn.updatedAtEpochMs,
      available = active,
      permissionPolicy = policy,
    )
  }
}

object McpPresetToolCatalog {

  val googleTools: List<McpPresetToolSpec> =
    listOf(
      // --- GOOGLE DRIVE ---
      McpPresetToolSpec(
        rawToolName = "drive_list_files",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · List Files",
        description = "List accessible Google Drive files with optional query and pagination token.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string","description":"Optional Drive q filter"},"pageSize":{"type":"integer","description":"1-50 items"},"pageToken":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_search_files",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · Search Files",
        description = "Search accessible Google Drive files by filename or Drive query.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string","description":"Search term or Drive q expression"},"pageSize":{"type":"integer"},"pageToken":{"type":"string"}},"required":["query"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_get_file_metadata",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · File Metadata",
        description = "Retrieve Google Drive file metadata by fileId.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"fileId":{"type":"string"}},"required":["fileId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_read_file",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · Read File Content",
        description = "Read plain-text content or export Google Docs/Sheets/Slides text.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_READONLY,
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"fileId":{"type":"string"}},"required":["fileId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_create_file",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · Create File",
        description = "Create a new file or folder in Google Drive.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"name":{"type":"string"},"mimeType":{"type":"string"},"content":{"type":"string"},"parentFolderId":{"type":"string"}},"required":["name"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_upload_file",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · Upload Workspace File",
        description = "Upload a non-secret file from the active Oasis project workspace into Google Drive.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"workspacePath":{"type":"string","description":"Relative file path in project"},"driveName":{"type":"string"},"mimeType":{"type":"string"},"parentFolderId":{"type":"string"}},"required":["workspacePath"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "drive_move_file",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        title = "Drive · Move / Organize File",
        description = "Move an authorized Google Drive file into another folder.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DRIVE_FILE,
          McpPresetScopeCatalog.SCOPE_DRIVE_FULL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"fileId":{"type":"string"},"addParentFolderId":{"type":"string"},"removeParentFolderId":{"type":"string"}},"required":["fileId","addParentFolderId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
      ),

      // --- GOOGLE CALENDAR ---
      McpPresetToolSpec(
        rawToolName = "calendar_list_calendars",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · List Calendars",
        description = "List accessible Google Calendars on the connected account.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY,
          McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "calendar_list_events",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · List Events",
        description = "View upcoming or date-filtered events on a Google Calendar.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY,
          McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"calendarId":{"type":"string"},"timeMinIso":{"type":"string"},"timeMaxIso":{"type":"string"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "calendar_search_events",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · Search Events",
        description = "Search Google Calendar events matching a text query.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_CALENDAR_READONLY,
          McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string"},"calendarId":{"type":"string"},"maxResults":{"type":"integer"}},"required":["query"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "calendar_create_event",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · Create Event",
        description = "Create a new Google Calendar event (RFC3339 timestamps).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS),
        inputSchemaJson =
          """{"type":"object","properties":{"calendarId":{"type":"string"},"summary":{"type":"string"},"startDateTimeIso":{"type":"string"},"endDateTimeIso":{"type":"string"},"description":{"type":"string"},"location":{"type":"string"},"timeZone":{"type":"string"}},"required":["summary","startDateTimeIso","endDateTimeIso"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "calendar_update_event",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · Update Event",
        description = "Patch fields of an existing Google Calendar event.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS),
        inputSchemaJson =
          """{"type":"object","properties":{"calendarId":{"type":"string"},"eventId":{"type":"string"},"summary":{"type":"string"},"startDateTimeIso":{"type":"string"},"endDateTimeIso":{"type":"string"},"description":{"type":"string"},"location":{"type":"string"}},"required":["eventId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "calendar_delete_event",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        title = "Calendar · Delete Event",
        description = "Delete an event from Google Calendar (requires explicit confirmation).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_CALENDAR_EVENTS),
        inputSchemaJson =
          """{"type":"object","properties":{"calendarId":{"type":"string"},"eventId":{"type":"string"}},"required":["eventId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),

      // --- GMAIL ---
      McpPresetToolSpec(
        rawToolName = "gmail_search_messages",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Search Messages",
        description = "Search authorized Gmail messages using Gmail search syntax.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "gmail_get_message_metadata",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Message Metadata",
        description = "Retrieve subject, sender, recipients, date, labels, and snippet of a message.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"messageId":{"type":"string"}},"required":["messageId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "gmail_read_message",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Read Message Content",
        description = "Read the authorized plain-text content of a Gmail message.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_GMAIL_READONLY,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"messageId":{"type":"string"}},"required":["messageId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "gmail_create_draft",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Create Draft",
        description = "Create a Gmail email draft without sending.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_GMAIL_COMPOSE,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"to":{"type":"string"},"subject":{"type":"string"},"body":{"type":"string"},"threadId":{"type":"string"}},"required":["to","subject","body"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "gmail_send_message",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Send Email",
        description = "Send an external email via Gmail (always requires explicit user approval).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_GMAIL_COMPOSE,
          McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"to":{"type":"string"},"subject":{"type":"string"},"body":{"type":"string"},"threadId":{"type":"string"}},"required":["to","subject","body"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "gmail_modify_labels",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        title = "Gmail · Modify Labels",
        description = "Add or remove Gmail label IDs on a message.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_GMAIL_MODIFY),
        inputSchemaJson =
          """{"type":"object","properties":{"messageId":{"type":"string"},"addLabelIds":{"type":"array"},"removeLabelIds":{"type":"array"}},"required":["messageId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),

      // --- GOOGLE SHEETS ---
      McpPresetToolSpec(
        rawToolName = "sheets_get_metadata",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        title = "Sheets · Spreadsheet Metadata",
        description = "Retrieve Google Spreadsheet title, URL, and sheet tab definitions.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_SHEETS_READONLY,
          McpPresetScopeCatalog.SCOPE_SHEETS_RW,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"spreadsheetId":{"type":"string"}},"required":["spreadsheetId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "sheets_read_range",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        title = "Sheets · Read Range",
        description = "Read cell values from a Google Sheet range in A1 notation (e.g. Sheet1!A1:D20).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_SHEETS_READONLY,
          McpPresetScopeCatalog.SCOPE_SHEETS_RW,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"spreadsheetId":{"type":"string"},"range":{"type":"string"}},"required":["spreadsheetId","range"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "sheets_update_range",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        title = "Sheets · Update Range",
        description = "Write 2D row values to a Google Sheet range in A1 notation.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_SHEETS_RW),
        inputSchemaJson =
          """{"type":"object","properties":{"spreadsheetId":{"type":"string"},"range":{"type":"string"},"values":{"type":"array","description":"Array of row arrays"}},"required":["spreadsheetId","range","values"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
      ),
      McpPresetToolSpec(
        rawToolName = "sheets_create_spreadsheet",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        title = "Sheets · Create Spreadsheet",
        description = "Create a new Google Spreadsheet with optional initial sheet tabs.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_SHEETS_RW),
        inputSchemaJson =
          """{"type":"object","properties":{"title":{"type":"string"},"sheetTitles":{"type":"array"}},"required":["title"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),

      // --- GOOGLE DOCS ---
      McpPresetToolSpec(
        rawToolName = "docs_get_document",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DOCS,
        title = "Docs · Read Document",
        description = "Retrieve Google Doc title, revision ID, and extracted plain text.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_DOCS_READONLY,
          McpPresetScopeCatalog.SCOPE_DOCS_RW,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"documentId":{"type":"string"}},"required":["documentId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "docs_create_document",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DOCS,
        title = "Docs · Create Document",
        description = "Create a new blank Google Doc.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_DOCS_RW),
        inputSchemaJson =
          """{"type":"object","properties":{"title":{"type":"string"}},"required":["title"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "docs_batch_update",
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DOCS,
        title = "Docs · Update Document",
        description = "Apply Google Docs text insertion or batchUpdate requests.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_DOCS_RW),
        inputSchemaJson =
          """{"type":"object","properties":{"documentId":{"type":"string"},"insertText":{"type":"string","description":"Simple text to insert"},"index":{"type":"integer","description":"1-based character index (default 1)"},"requests":{"type":"array","description":"Optional raw Docs API batchUpdate requests"}},"required":["documentId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
      ),
    )

  val youtubeTools: List<McpPresetToolSpec> =
    listOf(
      McpPresetToolSpec(
        rawToolName = "search_videos",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Search Videos (100u)",
        description = "Search YouTube videos via YouTube Data API v3 search.list (cost: 100 quota units).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"required":["query"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_SEARCH_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "get_video",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Video Metadata (1u)",
        description = "Retrieve YouTube video snippet, duration, and view/like statistics (cost: 1 unit).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"videoId":{"type":"string"}},"required":["videoId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "get_channel",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Channel Info (1u)",
        description = "Retrieve connected or target YouTube channel details and subscriber/video counts (cost: 1 unit).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"channelId":{"type":"string"},"mine":{"type":"boolean"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "list_playlists",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · List Playlists (1u)",
        description = "List accessible playlists for the connected YouTube channel or a specified channelId (cost: 1 unit).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"channelId":{"type":"string"},"mine":{"type":"boolean"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "list_playlist_items",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Playlist Items (1u)",
        description = "Retrieve videos inside a YouTube playlist (cost: 1 unit).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"playlistId":{"type":"string"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"required":["playlistId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "list_comments",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · List Comments (1u)",
        description = "Retrieve top-level comment threads for a YouTube video (cost: 1 unit).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"videoId":{"type":"string"},"maxResults":{"type":"integer"},"pageToken":{"type":"string"}},"required":["videoId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_LIST,
      ),
      McpPresetToolSpec(
        rawToolName = "create_playlist",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Create Playlist (50u)",
        description = "Create a new YouTube playlist on the connected channel (cost: 50 units).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"title":{"type":"string"},"description":{"type":"string"},"privacyStatus":{"type":"string","enum":["private","public","unlisted"]}},"required":["title"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_WRITE_PLAYLIST,
      ),
      McpPresetToolSpec(
        rawToolName = "delete_playlist",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Delete Playlist (50u)",
        description = "Delete an authorized YouTube playlist (cost: 50 units; requires approval).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"playlistId":{"type":"string"}},"required":["playlistId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        quotaUnitsCost = YouTubeApiClient.COST_WRITE_PLAYLIST,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "add_playlist_item",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Add Playlist Item (50u)",
        description = "Add a video to an authorized YouTube playlist (cost: 50 units).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"playlistId":{"type":"string"},"videoId":{"type":"string"},"position":{"type":"integer"}},"required":["playlistId","videoId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        quotaUnitsCost = YouTubeApiClient.COST_WRITE_PLAYLIST,
      ),
      McpPresetToolSpec(
        rawToolName = "remove_playlist_item",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Remove Playlist Item (50u)",
        description = "Remove an item from an authorized YouTube playlist (cost: 50 units; requires approval).",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
          McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
        ),
        inputSchemaJson =
          """{"type":"object","properties":{"playlistItemId":{"type":"string"}},"required":["playlistItemId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        quotaUnitsCost = YouTubeApiClient.COST_WRITE_PLAYLIST,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "upload_video",
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        title = "YouTube · Upload Video (1600u)",
        description = "Upload a video from the project sandbox or selected device media URI (cost: 1,600 units; requires explicit approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD),
        inputSchemaJson =
          """{"type":"object","properties":{"workspacePath":{"type":"string","description":"Relative video path inside Oasis project"},"mediaUri":{"type":"string","description":"Optional Android Photo Picker content:// URI"},"title":{"type":"string"},"description":{"type":"string"},"privacyStatus":{"type":"string","enum":["private","public","unlisted"]},"mimeType":{"type":"string"}},"required":["title"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        quotaUnitsCost = YouTubeApiClient.COST_VIDEO_UPLOAD,
        highRiskDefaultAsk = true,
      ),
    )

  val instagramTools: List<McpPresetToolSpec> =
    listOf(
      McpPresetToolSpec(
        rawToolName = "get_account_info",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PROFILE_MEDIA,
        title = "Instagram · Account Profile",
        description = "Retrieve connected Instagram Professional account profile, account_type, followers, media count, and 24h publish quota.",
        requiredAnyScopes = setOf(
          McpPresetScopeCatalog.SCOPE_IG_BASIC,
          McpPresetScopeCatalog.SCOPE_IG_INSIGHTS,
          McpPresetScopeCatalog.SCOPE_IG_COMMENTS,
          McpPresetScopeCatalog.SCOPE_IG_PUBLISH,
          McpPresetScopeCatalog.SCOPE_IG_MESSAGES,
        ),
        inputSchemaJson = """{"type":"object","properties":{},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "list_media",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PROFILE_MEDIA,
        title = "Instagram · List Media",
        description = "List recent media items (posts, Reels, carousels) on the connected Instagram Professional account.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC),
        inputSchemaJson =
          """{"type":"object","properties":{"limit":{"type":"integer","description":"1-50 items"},"afterCursor":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "get_media_details",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PROFILE_MEDIA,
        title = "Instagram · Media Details",
        description = "Retrieve caption, media_type, permalink, timestamp, engagement counts, and carousel children for an owned media ID.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC),
        inputSchemaJson =
          """{"type":"object","properties":{"mediaId":{"type":"string"}},"required":["mediaId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "search_media",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PROFILE_MEDIA,
        title = "Instagram · Search & Filter Media",
        description = "Filter owned Instagram media across recent pages by caption keyword, mediaType (IMAGE/VIDEO/REELS/CAROUSEL_ALBUM), or date range.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_BASIC),
        inputSchemaJson =
          """{"type":"object","properties":{"query":{"type":"string"},"mediaType":{"type":"string"},"sinceDate":{"type":"string","description":"YYYY-MM-DD"},"untilDate":{"type":"string","description":"YYYY-MM-DD"},"maxResults":{"type":"integer"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "get_account_insights",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.INSIGHTS,
        title = "Instagram · Account Insights",
        description = "Retrieve account-level reach, views, accounts_engaged, and total_interactions insights (unavailable metrics reported separately from 0).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_INSIGHTS),
        inputSchemaJson =
          """{"type":"object","properties":{"period":{"type":"string","enum":["day","week","days_28","lifetime"]},"metrics":{"type":"array"},"sinceUnixSec":{"type":"integer"},"untilUnixSec":{"type":"integer"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "get_media_insights",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.INSIGHTS,
        title = "Instagram · Media Insights",
        description = "Retrieve organic insights (views, reach, saved, likes, comments, shares, total_interactions) for an Instagram media object.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_INSIGHTS),
        inputSchemaJson =
          """{"type":"object","properties":{"mediaId":{"type":"string"},"metrics":{"type":"array"}},"required":["mediaId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "list_comments",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.COMMENTS,
        title = "Instagram · List Comments",
        description = "Retrieve comments and reply threads for an owned Instagram media object.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_COMMENTS, McpPresetScopeCatalog.SCOPE_IG_BASIC),
        inputSchemaJson =
          """{"type":"object","properties":{"mediaId":{"type":"string"},"limit":{"type":"integer"},"afterCursor":{"type":"string"}},"required":["mediaId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "reply_comment",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.COMMENTS,
        title = "Instagram · Reply to Comment",
        description = "Post a public reply to an Instagram comment (always requires explicit user approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_COMMENTS),
        inputSchemaJson =
          """{"type":"object","properties":{"commentId":{"type":"string"},"message":{"type":"string"}},"required":["commentId","message"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "moderate_comment",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.COMMENTS,
        title = "Instagram · Moderate Comment",
        description = "Hide, unhide, or delete a comment on owned Instagram media (always requires explicit user approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_COMMENTS),
        inputSchemaJson =
          """{"type":"object","properties":{"commentId":{"type":"string"},"action":{"type":"string","enum":["hide","unhide","delete"]}},"required":["commentId","action"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "get_publishing_limit",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PUBLISHING,
        title = "Instagram · 24h Publishing Quota",
        description = "Check rolling 24-hour Content Publishing API quota_usage and remaining allowance.",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_PUBLISH, McpPresetScopeCatalog.SCOPE_IG_BASIC),
        inputSchemaJson = """{"type":"object","properties":{},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "create_media_container",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PUBLISHING,
        title = "Instagram · Stage Media Container",
        description = "Validate a public HTTPS media URL and create a staged Instagram container without publishing yet (requires approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_PUBLISH),
        inputSchemaJson =
          """{"type":"object","properties":{"mediaType":{"type":"string","enum":["IMAGE","REELS","VIDEO","CAROUSEL","STORIES"]},"mediaUrl":{"type":"string"},"caption":{"type":"string"},"childrenContainerIds":{"type":"array"},"isCarouselItem":{"type":"boolean"},"shareToFeed":{"type":"boolean"}},"required":["mediaType"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "publish_post",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.PUBLISHING,
        title = "Instagram · Publish Post / Reel",
        description = "Validate media specs, create container, check processing status, and publish live to the connected Instagram account (always requires explicit user approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_PUBLISH),
        inputSchemaJson =
          """{"type":"object","properties":{"mediaType":{"type":"string","enum":["IMAGE","REELS","VIDEO","CAROUSEL","STORIES"]},"mediaUrl":{"type":"string"},"caption":{"type":"string"},"creationId":{"type":"string","description":"Optional pre-staged container ID"},"childrenContainerIds":{"type":"array"},"shareToFeed":{"type":"boolean"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "list_messages",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.MESSAGING,
        title = "Instagram · List Direct Messages",
        description = "List Instagram Direct conversations or messages in a conversation (requires Meta App Review + Business Verification + instagram_business_manage_messages).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_MESSAGES),
        inputSchemaJson =
          """{"type":"object","properties":{"conversationId":{"type":"string"},"limit":{"type":"integer"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "send_message",
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        instagramCategory = InstagramCapabilityCategory.MESSAGING,
        title = "Instagram · Send Direct Message",
        description = "Send a Direct Message reply within Meta's 24-hour customer messaging window (always requires explicit user approval).",
        requiredAnyScopes = setOf(McpPresetScopeCatalog.SCOPE_IG_MESSAGES),
        inputSchemaJson =
          """{"type":"object","properties":{"recipientId":{"type":"string"},"text":{"type":"string"}},"required":["recipientId","text"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),
    )

  val higgsfieldTools: List<McpPresetToolSpec> =
    listOf(
      McpPresetToolSpec(
        rawToolName = "higgsfield_discover_capabilities",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Discover Models & Presets",
        description = "Inspect currently available Higgsfield API image/video models, camera motion presets, catalog source attribution, and account spending limits.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"modality":{"type":"string","enum":["all","image","video"]},"refresh":{"type":"boolean"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_explain_model_options",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Inspect Model & Preset Constraints",
        description = "Return exact supported generation types, resolutions, aspect ratios, durations, reference image/video limits, and pricing disclosure for a Higgsfield model or preset.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"modelId":{"type":"string"},"presetId":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_prepare_generation_request",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Prepare & Estimate Generation Draft",
        description = "Validate parameters, references, and spending caps to prepare a draft job with idempotencyKey and cost estimate WITHOUT submitting or charging credits.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"modelId":{"type":"string"},"generationType":{"type":"string","enum":["TEXT_TO_IMAGE","IMAGE_TO_IMAGE","TEXT_TO_VIDEO","IMAGE_TO_VIDEO","MOTION_TRANSFER","PRODUCT_VISUAL"]},"prompt":{"type":"string"},"presetId":{"type":"string"},"aspectRatio":{"type":"string"},"resolution":{"type":"string"},"durationSec":{"type":"integer"},"outputCount":{"type":"integer"},"motionStrength":{"type":"number"},"referenceAssetIds":{"type":"array"},"seed":{"type":"integer"}},"required":["modelId","prompt"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_upload_reference_asset",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Upload Reference Image/Video",
        description = "Upload a non-secret image or video file from the active Oasis project via Higgsfield's 3-step presigned URL flow (orderIndex preserved; requires approval).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"workspacePath":{"type":"string","description":"Relative file path inside active project"},"mediaKind":{"type":"string","enum":["IMAGE","VIDEO"]},"orderIndex":{"type":"integer"},"jobId":{"type":"string","description":"Optional draft jobId to attach uploaded asset"}},"required":["workspacePath"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_submit_generation",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Submit Paid Generation Job",
        description = "Submit a prepared generation draft to api.higgsfield.ai with Idempotency-Key. Billed to developer USD balance — NEVER bypasses explicit user approval.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"jobId":{"type":"string"},"confirmedPaidAction":{"type":"boolean"}},"required":["jobId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
        requiresNonBypassableAiApproval = true,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_get_job_status",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Poll Generation Job Status",
        description = "Query official /requests/{request_id}/status for a Higgsfield job in the active project and persist terminal outcomes/URLs.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"jobId":{"type":"string"}},"required":["jobId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_cancel_job",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Cancel Queued Generation Job",
        description = "Request cancellation of a draft or queued Higgsfield job via /requests/{request_id}/cancel.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"jobId":{"type":"string"}},"required":["jobId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_get_generation_result",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Get Completed Result Metadata",
        description = "Retrieve bounded output URLs, dimensions/duration, expiry hints, and saved project paths for a Higgsfield job (no binary base64 blobs).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"jobId":{"type":"string"}},"required":["jobId"],"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "higgsfield_save_result_to_project",
        presetId = McpPresetId.HIGGSFIELD,
        serviceCategory = null,
        title = "Higgsfield · Save Generated Asset to Project",
        description = "Download completed Higgsfield media into the active project's assets/higgsfield directory without overwriting existing files and write a .meta.json sidecar (requires approval).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson =
          """{"type":"object","properties":{"jobId":{"type":"string"},"resultIndex":{"type":"integer"},"targetRelativePath":{"type":"string"},"confirmSave":{"type":"boolean"}},"required":["jobId"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
        requiresNonBypassableAiApproval = true,
      ),
    )

  val motherTools: List<McpPresetToolSpec> =
    listOf(
      McpPresetToolSpec(
        rawToolName = "mother_get_environment",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Get Environment & Adapter Capabilities",
        description = "Inspect current Mother session status, active environment, connected adapters, platform permissions, and active pointers.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_get_screen_state",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Get Screen State & Cursors",
        description = "Return active cursor coordinates, activity states, target locks, controlled browser URL/loading state, and foreground package info.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_move_cursor",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Move Visible Pointer",
        description = "Smoothly move this agent's labeled visual pointer toward a target coordinate or UI node in the active environment.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"},"teamMemberId":{"type":"string"},"role":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_hover_element",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Hover UI Element",
        description = "Move the visible pointer onto a UI target and trigger hover/focus inspection without clicking.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"},"teamMemberId":{"type":"string"},"role":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_click",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Click / Tap Target",
        description = "Move the visible pointer to a validated UI node or coordinate and perform a click/tap via the target environment adapter (approval-gated for Android device or consequential targets).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"},"teamMemberId":{"type":"string"},"role":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_double_click",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Double Click Target",
        description = "Move the visible pointer to a UI target and perform a double click (preview/browser/workspace).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_right_click",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Secondary / Context Click",
        description = "Move the visible pointer to a WebView DOM element or target and dispatch a contextmenu / secondary click event.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_drag",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Drag Pointer Gesture",
        description = "Drag the visible pointer from (fromX, fromY) to (toX, toY) in Live Preview, Controlled Browser, or allowlisted Android Accessibility views.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"fromX":{"type":"number"},"fromY":{"type":"number"},"toX":{"type":"number"},"toY":{"type":"number"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"required":["fromX","fromY","toX","toY"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_scroll",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Scroll Container",
        description = "Scroll the active workspace, preview DOM, controlled browser page, or allowlisted Android Accessibility container.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"deltaX":{"type":"number"},"deltaY":{"type":"number"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_enter_text",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Enter Text into Field",
        description = "Move pointer to an editable non-password field and enter text (password fields are blocked and text is redacted from logs).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"text":{"type":"string"},"x":{"type":"number"},"y":{"type":"number"},"targetNodeId":{"type":"string"},"targetLabel":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"required":["text"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = true,
        highRiskDefaultAsk = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_read_ui_tree",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Read Concise UI Node Tree",
        description = "Return bounded UI element bounds, roles, labels, and interaction capabilities for the target environment (passwords and secrets masked).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"maxNodes":{"type":"integer"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_request_screenshot",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Capture Bounded Environment Snapshot",
        description = "Capture a scaled snapshot metadata record of Live Preview/Controlled Browser WebView or semantic workspace bounds (always approval-gated; Android OS full-screen capture requires MediaProjection consent).",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
        highRiskDefaultAsk = true,
        requiresNonBypassableAiApproval = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_wait_for_state",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Wait for UI Element or Page Load",
        description = "Poll bounded UI tree / controlled browser load state up to timeoutMs waiting for a target label or nodeId.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"targetLabel":{"type":"string"},"targetNodeId":{"type":"string"},"timeoutMs":{"type":"integer"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = true,
        destructiveHint = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_pause_interaction",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Pause Agent / Session Interaction",
        description = "Pause active Mother interaction pointers cleanly while keeping session state inspectable.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"reason":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_request_approval",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Request Explicit User Confirmation",
        description = "Suspend execution and prompt the human user for explicit confirmation before a consequential or sensitive Mother action.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"actionTitle":{"type":"string"},"argumentsSummary":{"type":"string"},"environment":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"required":["actionTitle"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = true,
        requiresNonBypassableAiApproval = true,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_acquire_lock",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Acquire Multi-Agent Target Lock",
        description = "Reserve a UI target or environment lock before performing multi-step actions to prevent concurrent agent collisions.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"environment":{"type":"string","enum":["OASIS_WORKSPACE","LIVE_PREVIEW","CONTROLLED_BROWSER","ANDROID_DEVICE"]},"targetKey":{"type":"string"},"ttlMs":{"type":"integer"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"required":["targetKey"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
      McpPresetToolSpec(
        rawToolName = "mother_release_lock",
        presetId = McpPresetId.MOTHER,
        serviceCategory = null,
        title = "Mother · Release Multi-Agent Target Lock",
        description = "Release a previously acquired target lock or return cursor to neutral state.",
        requiredAnyScopes = emptySet(),
        inputSchemaJson = """{"type":"object","properties":{"lockIdOrTarget":{"type":"string"},"agentId":{"type":"string"},"agentName":{"type":"string"}},"required":["lockIdOrTarget"],"additionalProperties":false}""",
        readOnlyHint = false,
        destructiveHint = false,
        highRiskDefaultAsk = false,
      ),
    )

  fun specsFor(presetId: McpPresetId): List<McpPresetToolSpec> =
    when (presetId) {
      McpPresetId.GOOGLE -> googleTools
      McpPresetId.YOUTUBE -> youtubeTools
      McpPresetId.INSTAGRAM -> instagramTools
      McpPresetId.HIGGSFIELD -> higgsfieldTools
      McpPresetId.MOTHER -> motherTools
    }

  fun allSpecs(): List<McpPresetToolSpec> =
    googleTools + youtubeTools + instagramTools + higgsfieldTools + motherTools

  fun findByStableId(stableId: String): McpPresetToolSpec? =
    allSpecs().firstOrNull { it.stableId == stableId }
}
