package com.example.domain.model

/**
 * Built-in MCP Mothership service presets.
 * Designed as an extensible registry so future presets (Create Teams, Mother Android)
 * can plug into the same preset contract without modifying core Mothership systems.
 */
enum class McpPresetId(
  val storageKey: String,
  val integrationId: String,
  val toolNamespace: String,
  val displayName: String,
  val shortLabel: String,
  val subtitle: String,
) {
  GOOGLE(
    storageKey = "GOOGLE",
    integrationId = "mcp_preset_google",
    toolNamespace = "google",
    displayName = "Google Workspace",
    shortLabel = "Google",
    subtitle = "Drive, Calendar, Gmail, Sheets & Docs via least-privilege Google OAuth 2.0",
  ),
  YOUTUBE(
    storageKey = "YOUTUBE",
    integrationId = "mcp_preset_youtube",
    toolNamespace = "youtube",
    displayName = "YouTube",
    shortLabel = "YouTube",
    subtitle = "Independent YouTube Data API v3 preset with quota tracking & playlist/upload tools",
  ),
  INSTAGRAM(
    storageKey = "INSTAGRAM",
    integrationId = "mcp_preset_instagram",
    toolNamespace = "instagram",
    displayName = "Instagram",
    shortLabel = "Instagram",
    subtitle = "Official Instagram API with Instagram Login for Business & Creator accounts (graph.instagram.com)",
  ),
  HIGGSFIELD(
    storageKey = "HIGGSFIELD",
    integrationId = "mcp_preset_higgsfield",
    toolNamespace = "higgsfield",
    displayName = "Higgsfield Creative AI",
    shortLabel = "Higgsfield",
    subtitle = "Official Higgsfield Developer API (api.higgsfield.ai) for async image, video, DoP motion & reference workflows",
  ),
  MOTHER(
    storageKey = "MOTHER",
    integrationId = "mcp_preset_mother",
    toolNamespace = "mother",
    displayName = "Mother Visible AI",
    shortLabel = "Mother",
    subtitle = "Visible multi-agent pointer system, Workspace/Preview/Browser adapters & Accessibility Android control",
  );

  val accessTokenCredentialId: String
    get() = "mcp_preset_${toolNamespace}_access_token"

  val refreshTokenCredentialId: String
    get() = "mcp_preset_${toolNamespace}_refresh_token"

  val clientSecretCredentialId: String
    get() = "mcp_preset_${toolNamespace}_client_secret"

  val isApiKeyPreset: Boolean
    get() = this == HIGGSFIELD

  val isDeviceControlPreset: Boolean
    get() = this == MOTHER

  companion object {
    fun fromStorageKey(raw: String?): McpPresetId =
      entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: GOOGLE
  }
}

enum class PresetConnectionStatus(
  val label: String,
  val isOperational: Boolean,
) {
  NEEDS_CONFIGURATION("Needs Setup", false),
  DISCONNECTED("Disconnected", false),
  AUTHORIZING("Authorizing…", false),
  CONNECTED("Connected", true),
  EXPIRED_NEEDS_REFRESH("Expired", false),
  ERROR("Error", false);

  companion object {
    fun fromStorageKey(raw: String?): PresetConnectionStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NEEDS_CONFIGURATION
  }
}

enum class GoogleServiceCategory(
  val id: String,
  val displayName: String,
  val apiEndpointLabel: String,
  val apiConsoleProduct: String,
) {
  DRIVE("DRIVE", "Google Drive", "drive.googleapis.com/drive/v3", "Google Drive API"),
  CALENDAR("CALENDAR", "Google Calendar", "www.googleapis.com/calendar/v3", "Google Calendar API"),
  GMAIL("GMAIL", "Gmail", "gmail.googleapis.com/gmail/v1", "Gmail API"),
  SHEETS("SHEETS", "Google Sheets", "sheets.googleapis.com/v4", "Google Sheets API"),
  DOCS("DOCS", "Google Docs", "docs.googleapis.com/v1", "Google Docs API");

  companion object {
    fun fromStorageKey(raw: String?): GoogleServiceCategory? =
      entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
  }
}

enum class InstagramAccountType(
  val rawValue: String,
  val label: String,
  val isProfessionalEligible: Boolean,
) {
  BUSINESS("BUSINESS", "Business (Professional)", true),
  MEDIA_CREATOR("MEDIA_CREATOR", "Creator (Professional)", true),
  PERSONAL("PERSONAL", "Personal (Ineligible)", false),
  UNKNOWN("UNKNOWN", "Unknown Account Type", false);

  companion object {
    fun fromApiValue(raw: String?): InstagramAccountType =
      when (raw?.trim()?.uppercase()) {
        "BUSINESS" -> BUSINESS
        "MEDIA_CREATOR", "CREATOR" -> MEDIA_CREATOR
        "PERSONAL" -> PERSONAL
        else -> UNKNOWN
      }
  }
}

enum class InstagramCapabilityCategory(
  val id: String,
  val displayName: String,
  val requiredScope: String,
  val summary: String,
) {
  PROFILE_MEDIA(
    id = "PROFILE_MEDIA",
    displayName = "Profile & Media",
    requiredScope = "instagram_business_basic",
    summary = "Read professional profile, followers, media items, and search posts.",
  ),
  INSIGHTS(
    id = "INSIGHTS",
    displayName = "Account & Media Insights",
    requiredScope = "instagram_business_manage_insights",
    summary = "Read reach, views, engagement, and interactions (demographic metrics need 100+ followers).",
  ),
  COMMENTS(
    id = "COMMENTS",
    displayName = "Comments & Moderation",
    requiredScope = "instagram_business_manage_comments",
    summary = "Read comments and approve-gated reply, hide/unhide, or delete.",
  ),
  PUBLISHING(
    id = "PUBLISHING",
    displayName = "Media Publishing",
    requiredScope = "instagram_business_content_publish",
    summary = "Stage HTTPS media containers, check processing, and publish within 24h rolling quota.",
  ),
  MESSAGING(
    id = "MESSAGING",
    displayName = "Instagram Direct Messaging",
    requiredScope = "instagram_business_manage_messages",
    summary = "Read conversations and reply within Meta's 24-hour messaging window (requires App Review).",
  ),
}

enum class OAuthScopeSensitivity(
  val label: String,
  val explanation: String,
) {
  NON_SENSITIVE(
    label = "Non-Sensitive",
    explanation = "App-scoped or basic identity permission; lowest review requirement.",
  ),
  SENSITIVE(
    label = "Sensitive",
    explanation = "Accesses user Workspace, YouTube, or Instagram Professional data; requires provider OAuth verification/App Review for public release (Testers/Roles work during development).",
  ),
  RESTRICTED(
    label = "Restricted",
    explanation = "High-trust scope (Gmail Restricted or Meta Messaging): requires App Review, Business Verification, and strict compliance before public release.",
  ),
}

data class PresetOAuthScopeOption(
  val scopeUri: String,
  val presetId: McpPresetId,
  val serviceCategory: GoogleServiceCategory?,
  val displayName: String,
  val description: String,
  val sensitivity: OAuthScopeSensitivity,
  val isWriteScope: Boolean = false,
  val defaultSelected: Boolean = false,
  val instagramCategory: InstagramCapabilityCategory? = null,
  val reviewRequirementNote: String? = null,
)

object McpPresetScopeCatalog {
  const val SCOPE_OPENID = "openid"
  const val SCOPE_EMAIL = "email"
  const val SCOPE_PROFILE = "profile"

  // Google Drive v3
  const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
  const val SCOPE_DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
  const val SCOPE_DRIVE_FULL = "https://www.googleapis.com/auth/drive"

  // Google Calendar v3
  const val SCOPE_CALENDAR_READONLY = "https://www.googleapis.com/auth/calendar.readonly"
  const val SCOPE_CALENDAR_EVENTS = "https://www.googleapis.com/auth/calendar.events"

  // Gmail v1
  const val SCOPE_GMAIL_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
  const val SCOPE_GMAIL_COMPOSE = "https://www.googleapis.com/auth/gmail.compose"
  const val SCOPE_GMAIL_MODIFY = "https://www.googleapis.com/auth/gmail.modify"

  // Google Sheets v4
  const val SCOPE_SHEETS_READONLY = "https://www.googleapis.com/auth/spreadsheets.readonly"
  const val SCOPE_SHEETS_RW = "https://www.googleapis.com/auth/spreadsheets"

  // Google Docs v1
  const val SCOPE_DOCS_READONLY = "https://www.googleapis.com/auth/documents.readonly"
  const val SCOPE_DOCS_RW = "https://www.googleapis.com/auth/documents"

  // YouTube Data API v3 (completely independent preset)
  const val SCOPE_YOUTUBE_READONLY = "https://www.googleapis.com/auth/youtube.readonly"
  const val SCOPE_YOUTUBE_MANAGE = "https://www.googleapis.com/auth/youtube"
  const val SCOPE_YOUTUBE_UPLOAD = "https://www.googleapis.com/auth/youtube.upload"
  const val SCOPE_YOUTUBE_FORCE_SSL = "https://www.googleapis.com/auth/youtube.force-ssl"

  // Instagram API with Instagram Login (graph.instagram.com)
  const val SCOPE_IG_BASIC = "instagram_business_basic"
  const val SCOPE_IG_PUBLISH = "instagram_business_content_publish"
  const val SCOPE_IG_COMMENTS = "instagram_business_manage_comments"
  const val SCOPE_IG_INSIGHTS = "instagram_business_manage_insights"
  const val SCOPE_IG_MESSAGES = "instagram_business_manage_messages"

  val googleIdentityScopes: List<String> = listOf(SCOPE_OPENID, SCOPE_EMAIL, SCOPE_PROFILE)

  val googleOptions: List<PresetOAuthScopeOption> =
    listOf(
      PresetOAuthScopeOption(
        scopeUri = SCOPE_DRIVE_FILE,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        displayName = "Drive App Files (Least Privilege)",
        description = "Create, upload, read, and organize files created or opened via Oasis Corp.",
        sensitivity = OAuthScopeSensitivity.NON_SENSITIVE,
        isWriteScope = true,
        defaultSelected = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_DRIVE_READONLY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        displayName = "Drive Read-Only",
        description = "List, search, and read existing Drive files without write permissions.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = false,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_DRIVE_FULL,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DRIVE,
        displayName = "Drive Full Access",
        description = "Read, create, upload, and move/organize any accessible Drive file.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_CALENDAR_READONLY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        displayName = "Calendar Read-Only",
        description = "List calendars and view or search upcoming events.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = false,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_CALENDAR_EVENTS,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.CALENDAR,
        displayName = "Calendar Events (Read & Write)",
        description = "View, create, update, and delete events on accessible calendars.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_GMAIL_READONLY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        displayName = "Gmail Read-Only",
        description = "Search messages and read authorized message metadata and content.",
        sensitivity = OAuthScopeSensitivity.RESTRICTED,
        isWriteScope = false,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_GMAIL_COMPOSE,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        displayName = "Gmail Compose & Send",
        description = "Create drafts and send messages (sending always requires explicit user approval).",
        sensitivity = OAuthScopeSensitivity.RESTRICTED,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_GMAIL_MODIFY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.GMAIL,
        displayName = "Gmail Read, Compose & Labels",
        description = "Read, draft, send (with approval), and update message labels.",
        sensitivity = OAuthScopeSensitivity.RESTRICTED,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_SHEETS_READONLY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        displayName = "Sheets Read-Only",
        description = "Read spreadsheet metadata and cell ranges.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = false,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_SHEETS_RW,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.SHEETS,
        displayName = "Sheets Read & Write",
        description = "Read metadata/ranges, create spreadsheets, and update cell ranges.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_DOCS_READONLY,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DOCS,
        displayName = "Docs Read-Only",
        description = "Read Google Docs metadata and document text.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = false,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_DOCS_RW,
        presetId = McpPresetId.GOOGLE,
        serviceCategory = GoogleServiceCategory.DOCS,
        displayName = "Docs Read & Write",
        description = "Create Google Docs and apply structured text updates.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
    )

  val youtubeOptions: List<PresetOAuthScopeOption> =
    listOf(
      PresetOAuthScopeOption(
        scopeUri = SCOPE_YOUTUBE_READONLY,
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        displayName = "YouTube Read-Only (Least Privilege)",
        description = "Search videos, inspect video/channel details, list playlists, playlist items, and comments.",
        sensitivity = OAuthScopeSensitivity.NON_SENSITIVE,
        isWriteScope = false,
        defaultSelected = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_YOUTUBE_MANAGE,
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        displayName = "YouTube Account & Playlists",
        description = "Create or delete playlists and add or remove playlist items.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_YOUTUBE_UPLOAD,
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        displayName = "YouTube Video Upload",
        description = "Upload videos to the connected YouTube channel (always gated by explicit user approval; 1,600 quota units/upload).",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_YOUTUBE_FORCE_SSL,
        presetId = McpPresetId.YOUTUBE,
        serviceCategory = null,
        displayName = "YouTube SSL Full Scope",
        description = "Broad SSL access across YouTube resources where playlist or comment management requires force-ssl.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
      ),
    )

  val instagramOptions: List<PresetOAuthScopeOption> =
    listOf(
      PresetOAuthScopeOption(
        scopeUri = SCOPE_IG_BASIC,
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        displayName = "Instagram Basic Profile & Media",
        description = "Read connected Professional (Business/Creator) profile info, media list, captions, and media search.",
        sensitivity = OAuthScopeSensitivity.NON_SENSITIVE,
        isWriteScope = false,
        defaultSelected = true,
        instagramCategory = InstagramCapabilityCategory.PROFILE_MEDIA,
        reviewRequirementNote = "Works for Meta App Testers immediately; public users require Meta App Review.",
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_IG_INSIGHTS,
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        displayName = "Account & Media Insights",
        description = "Read account and media reach, views, engagement, saves, and interactions.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = false,
        defaultSelected = false,
        instagramCategory = InstagramCapabilityCategory.INSIGHTS,
        reviewRequirementNote = "Requires Meta App Review for Advanced Access. Demographic insights require 100+ followers.",
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_IG_COMMENTS,
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        displayName = "Comments & Moderation",
        description = "Read comments on owned media and perform approval-gated replies, hide/unhide, or deletion.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
        defaultSelected = false,
        instagramCategory = InstagramCapabilityCategory.COMMENTS,
        reviewRequirementNote = "Requires Meta App Review for Advanced Access; reply/hide/delete actions always request user approval.",
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_IG_PUBLISH,
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        displayName = "Content Publishing",
        description = "Create HTTPS media containers, check container processing, and publish posts/Reels within 24h Meta quota.",
        sensitivity = OAuthScopeSensitivity.SENSITIVE,
        isWriteScope = true,
        defaultSelected = false,
        instagramCategory = InstagramCapabilityCategory.PUBLISHING,
        reviewRequirementNote = "Requires Professional (Business/Creator) account, Meta App Review, and public HTTPS media URLs.",
      ),
      PresetOAuthScopeOption(
        scopeUri = SCOPE_IG_MESSAGES,
        presetId = McpPresetId.INSTAGRAM,
        serviceCategory = null,
        displayName = "Instagram Direct Messages",
        description = "Read Instagram conversations and send approval-gated replies within Meta's 24-hour customer messaging window.",
        sensitivity = OAuthScopeSensitivity.RESTRICTED,
        isWriteScope = true,
        defaultSelected = false,
        instagramCategory = InstagramCapabilityCategory.MESSAGING,
        reviewRequirementNote = "Requires Meta App Review + Business Verification + 'Allow Access to Messages' enabled in Instagram settings.",
      ),
    )

  fun optionsFor(presetId: McpPresetId): List<PresetOAuthScopeOption> =
    when (presetId) {
      McpPresetId.GOOGLE -> googleOptions
      McpPresetId.YOUTUBE -> youtubeOptions
      McpPresetId.INSTAGRAM -> instagramOptions
      McpPresetId.HIGGSFIELD -> emptyList()
      McpPresetId.MOTHER -> emptyList()
    }

  fun findOption(scopeUri: String): PresetOAuthScopeOption? =
    (googleOptions + youtubeOptions + instagramOptions).firstOrNull { it.scopeUri == scopeUri }
}

/**
 * Non-secret connection metadata stored in Room. OAuth tokens & client secrets stay exclusively in Keystore vault.
 */
data class McpPresetConnectionState(
  val presetId: McpPresetId,
  val enabled: Boolean = true,
  val clientId: String = "",
  val hasClientSecret: Boolean = false,
  val redirectUri: String = DEFAULT_OAUTH_REDIRECT_URI,
  val enabledServices: Set<GoogleServiceCategory> =
    if (presetId == McpPresetId.GOOGLE) setOf(GoogleServiceCategory.DRIVE) else emptySet(),
  val requestedScopes: Set<String> = emptySet(),
  val grantedScopes: Set<String> = emptySet(),
  val connectionStatus: PresetConnectionStatus =
    if (clientId.isBlank()) PresetConnectionStatus.NEEDS_CONFIGURATION else PresetConnectionStatus.DISCONNECTED,
  val accountEmail: String? = null,
  val accountDisplayName: String? = null,
  val accountSubjectId: String? = null,
  val youtubeChannelId: String? = null,
  val youtubeChannelTitle: String? = null,
  val youtubeSubscriberCount: Long? = null,
  val youtubeVideoCount: Long? = null,
  val instagramAccountId: String? = null,
  val instagramUsername: String? = null,
  val instagramAccountType: String? = null,
  val instagramFollowersCount: Long? = null,
  val instagramMediaCount: Long? = null,
  val instagramTokenType: String? = null,
  val instagramLastTokenRefreshEpochMs: Long? = null,
  val instagramRateLimitPct: Int = 0,
  val instagramPublishQuotaUsed24h: Int? = null,
  val instagramPublishQuotaLimit24h: Int? = null,
  val higgsfieldApiBaseUrl: String = HiggsfieldSettings.DEFAULT_API_BASE_URL,
  val higgsfieldBalanceUsd: Double? = null,
  val higgsfieldBalanceNote: String? = null,
  val higgsfieldCatalogSource: String = HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG.name,
  val higgsfieldCatalogUpdatedAtEpochMs: Long? = null,
  val higgsfieldSettingsJson: String = "{}",
  val defaultPermissionPolicy: McpToolPermissionPolicy = McpToolPermissionPolicy.ASK_EVERY_TIME,
  val projectScopeId: String? = null,
  val toolPolicies: Map<String, McpToolPermissionPolicy> = emptyMap(),
  val hasAccessToken: Boolean = false,
  val hasRefreshToken: Boolean = false,
  val maskedAccessToken: String? = null,
  val tokenExpiresAtEpochMs: Long? = null,
  val lastConnectedAtEpochMs: Long? = null,
  val lastHealthCheckAtEpochMs: Long? = null,
  val lastErrorMessage: String? = null,
  val updatedAtEpochMs: Long = 0L,
) {
  val hasValidClientConfig: Boolean
    get() =
      when (presetId) {
        McpPresetId.INSTAGRAM, McpPresetId.HIGGSFIELD ->
          clientId.trim().isNotEmpty() && hasClientSecret
        McpPresetId.MOTHER -> true
        else -> clientId.trim().isNotEmpty()
      }

  val isApiKeyPreset: Boolean
    get() = presetId == McpPresetId.HIGGSFIELD

  val isDeviceControlPreset: Boolean
    get() = presetId == McpPresetId.MOTHER

  val parsedHiggsfieldCatalogSource: HiggsfieldCatalogSource
    get() =
      runCatching { HiggsfieldCatalogSource.valueOf(higgsfieldCatalogSource) }
        .getOrDefault(HiggsfieldCatalogSource.VERIFIED_DOCUMENTED_CATALOG)

  val instagramParsedAccountType: InstagramAccountType
    get() = InstagramAccountType.fromApiValue(instagramAccountType)

  val isInstagramProfessionalEligible: Boolean
    get() =
      presetId != McpPresetId.INSTAGRAM ||
        instagramAccountType == null ||
        instagramParsedAccountType.isProfessionalEligible

  val isOperational: Boolean
    get() =
      enabled &&
        connectionStatus == PresetConnectionStatus.CONNECTED &&
        when {
          isDeviceControlPreset -> true
          isApiKeyPreset -> hasValidClientConfig
          else -> hasAccessToken
        } &&
        isInstagramProfessionalEligible

  fun hasAnyScope(vararg candidates: String): Boolean =
    candidates.any { it in grantedScopes }

  companion object {
    const val DEFAULT_OAUTH_REDIRECT_URI = "com.aistudio.oasiscorp.xvdqkp:/oauth2redirect"
  }
}

data class YouTubeQuotaState(
  val id: String = DEFAULT_ID,
  val quotaDayKey: String = "",
  val dailyLimitUnits: Int = DEFAULT_DAILY_QUOTA_UNITS,
  val unitsUsedToday: Int = 0,
  val isQuotaExhausted: Boolean = false,
  val lastExhaustedAtEpochMs: Long? = null,
  val lastQuotaErrorMessage: String? = null,
  val totalCallsToday: Int = 0,
  val cacheHitsToday: Int = 0,
  val updatedAtEpochMs: Long = 0L,
) {
  val remainingUnits: Int
    get() = (dailyLimitUnits - unitsUsedToday).coerceAtLeast(0)

  val usageFraction: Float
    get() =
      if (dailyLimitUnits <= 0) 1f
      else (unitsUsedToday.toFloat() / dailyLimitUnits.toFloat()).coerceIn(0f, 1f)

  companion object {
    const val DEFAULT_ID = "youtube_default"
    const val DEFAULT_DAILY_QUOTA_UNITS = 10_000
  }
}

data class PendingOAuthRequest(
  val presetId: McpPresetId,
  val authorizationUrl: String,
  val state: String,
  val redirectUri: String,
  val requestedScopes: Set<String>,
  val createdAtEpochMs: Long,
)
