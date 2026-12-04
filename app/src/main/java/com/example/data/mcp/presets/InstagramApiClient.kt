package com.example.data.mcp.presets

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.InstagramAccountType
import com.example.domain.model.McpPresetScopeCatalog
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class InstagramApiEndpoints(
  val graphApiBase: String = "https://graph.instagram.com/v21.0",
  val allowLoopbackHttp: Boolean = false,
)

data class InstagramAccountProfile(
  val igUserId: String,
  val scopedId: String?,
  val username: String,
  val name: String?,
  val accountType: InstagramAccountType,
  val profilePictureUrl: String?,
  val biography: String?,
  val website: String?,
  val followersCount: Long?,
  val followsCount: Long?,
  val mediaCount: Long?,
  val publishQuotaUsed24h: Int?,
  val publishQuotaLimit24h: Int?,
  val rateLimitPct: Int,
)

data class InstagramRateLimitTelemetry(
  val maxUsagePct: Int = 0,
  val callCountPct: Int = 0,
  val totalCpuTimePct: Int = 0,
  val totalTimePct: Int = 0,
  val estimatedRegainMinutes: Int? = null,
  val updatedAtEpochMs: Long = 0L,
)

class InstagramApiException(
  message: String,
  val httpStatus: Int? = null,
  val metaErrorCode: Int? = null,
  val metaErrorSubcode: Int? = null,
  val isRateLimited: Boolean = false,
  val isPublishQuotaExhausted: Boolean = false,
  val isPersonalAccountIneligible: Boolean = false,
  val missingScope: String? = null,
) : IllegalStateException(message)

/**
 * Direct official adapter for Meta's "Instagram API with Instagram Login" (graph.instagram.com/v21.0).
 *
 * Designed strictly around Meta's documented endpoints & constraints:
 * - Eligible ONLY for Instagram Professional accounts (BUSINESS / MEDIA_CREATOR).
 * - Bounded 5-minute TTL in-memory cache for read endpoints; cache invalidated on writes.
 * - Bounded backoff retries ONLY for idempotent GET reads on transient 429 / Meta throttle codes;
 *   never blindly retries publishing, replying, moderation, or messaging mutations.
 * - Tracks X-Business-Use-Case-Usage / X-App-Usage headers and 24-hour rolling publish quotas.
 */
class InstagramApiClient(
  private val endpoints: InstagramApiEndpoints = InstagramApiEndpoints(),
  private val okHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .writeTimeout(30, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
  private val readCacheTtlMs: Long = 5 * 60 * 1000L,
  private val transientRetryBaseDelayMs: Long = 350L,
  private val containerPollDelayMs: Long = 1_500L,
) {
  private data class CachedEntry(
    val cachedAtMs: Long,
    val body: String,
  )

  private val readCache = ConcurrentHashMap<String, CachedEntry>()
  private val recentPublishFingerprints = ConcurrentHashMap<String, Long>()
  private val activePublishKeys = ConcurrentHashMap.newKeySet<String>()

  @Volatile
  var latestRateLimitTelemetry: InstagramRateLimitTelemetry = InstagramRateLimitTelemetry()
    private set

  @Volatile
  private var lastKnownAccountType: InstagramAccountType = InstagramAccountType.UNKNOWN

  fun clearReadCache() {
    readCache.clear()
  }

  fun clearStateForDisconnect() {
    readCache.clear()
    recentPublishFingerprints.clear()
    activePublishKeys.clear()
    latestRateLimitTelemetry = InstagramRateLimitTelemetry()
    lastKnownAccountType = InstagramAccountType.UNKNOWN
  }

  // ==========================
  // ACCOUNT & ELIGIBILITY
  // ==========================

  suspend fun fetchOwnAccountProfile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    bypassCache: Boolean = true,
  ): InstagramAccountProfile {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_IG_BASIC,
      McpPresetScopeCatalog.SCOPE_IG_INSIGHTS,
      McpPresetScopeCatalog.SCOPE_IG_COMMENTS,
      McpPresetScopeCatalog.SCOPE_IG_PUBLISH,
      McpPresetScopeCatalog.SCOPE_IG_MESSAGES,
    )
    val fields =
      "id,user_id,username,name,account_type,profile_picture_url,biography,website,followers_count,follows_count,media_count"
    val url = "${endpoints.graphApiBase.trimEnd('/')}/me?fields=${urlEncode(fields)}"
    val obj = executeCachedGet("me:$fields", url, tokenProvider, bypassCache = bypassCache)

    val igUserId =
      obj.optString("user_id", "").trim().ifEmpty { obj.optString("id", "").trim() }
    val scopedId = obj.optString("id", "").trim().takeIf { it.isNotEmpty() }
    val username = obj.optString("username", "").trim()
    if (igUserId.isEmpty() && username.isEmpty()) {
      throw InstagramApiException("Meta /me response did not return an Instagram account ID or username.")
    }

    val rawType = obj.optString("account_type", "")
    val parsedType = InstagramAccountType.fromApiValue(rawType)
    lastKnownAccountType = parsedType

    var usedQuota: Int? = null
    var limitQuota: Int? = null
    if (parsedType.isProfessionalEligible &&
      McpPresetScopeCatalog.SCOPE_IG_PUBLISH in grantedScopes &&
      igUserId.isNotEmpty()
    ) {
      runCatching { getPublishingLimit(grantedScopes, tokenProvider, igUserId, bypassCache = true) }
        .onSuccess { q ->
          usedQuota = q.optInt("quota_usage", -1).takeIf { it >= 0 }
          limitQuota = q.optInt("quota_total", -1).takeIf { it > 0 }
        }
    }

    return InstagramAccountProfile(
      igUserId = igUserId.ifEmpty { scopedId.orEmpty() },
      scopedId = scopedId,
      username = username.ifEmpty { igUserId },
      name = obj.optString("name", "").takeIf { it.isNotBlank() },
      accountType = parsedType,
      profilePictureUrl = obj.optString("profile_picture_url", "").takeIf { it.isNotBlank() },
      biography = obj.optString("biography", "").takeIf { it.isNotBlank() },
      website = obj.optString("website", "").takeIf { it.isNotBlank() },
      followersCount = if (obj.has("followers_count") && !obj.isNull("followers_count")) obj.optLong("followers_count") else null,
      followsCount = if (obj.has("follows_count") && !obj.isNull("follows_count")) obj.optLong("follows_count") else null,
      mediaCount = if (obj.has("media_count") && !obj.isNull("media_count")) obj.optLong("media_count") else null,
      publishQuotaUsed24h = usedQuota,
      publishQuotaLimit24h = limitQuota,
      rateLimitPct = latestRateLimitTelemetry.maxUsagePct,
    )
  }

  suspend fun getAccountInfoJson(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    val profile = fetchOwnAccountProfile(grantedScopes, tokenProvider, bypassCache = false)
    return JSONObject()
      .put("igUserId", profile.igUserId)
      .put("username", profile.username)
      .put("name", profile.name ?: JSONObject.NULL)
      .put("accountType", profile.accountType.rawValue)
      .put("isProfessionalEligible", profile.accountType.isProfessionalEligible)
      .put("followersCount", profile.followersCount ?: JSONObject.NULL)
      .put("followsCount", profile.followsCount ?: JSONObject.NULL)
      .put("mediaCount", profile.mediaCount ?: JSONObject.NULL)
      .put("biography", profile.biography ?: JSONObject.NULL)
      .put("website", profile.website ?: JSONObject.NULL)
      .put("publishQuotaUsed24h", profile.publishQuotaUsed24h ?: JSONObject.NULL)
      .put("publishQuotaLimit24h", profile.publishQuotaLimit24h ?: JSONObject.NULL)
      .put("rateLimitUsagePct", profile.rateLimitPct)
      .apply {
        if (!profile.accountType.isProfessionalEligible) {
          put(
            "eligibilityWarning",
            "Account @${profile.username} is ${profile.accountType.label}. Instagram Platform APIs require a Business or Creator (Professional) account."
          )
        }
      }
  }

  // ==========================
  // MEDIA & CONTENT READING
  // ==========================

  suspend fun listMedia(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    limit: Int = 20,
    afterCursor: String? = null,
    bypassCache: Boolean = false,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    ensureProfessionalEligibleIfKnown()
    val capped = limit.coerceIn(1, 50)
    val fields =
      "id,caption,media_type,media_product_type,media_url,thumbnail_url,permalink,timestamp,username,like_count,comments_count"
    val url =
      buildString {
        append(endpoints.graphApiBase.trimEnd('/')).append("/me/media")
        append("?fields=").append(urlEncode(fields))
        append("&limit=").append(capped)
        if (!afterCursor.isNullOrBlank()) append("&after=").append(urlEncode(afterCursor.trim()))
      }
    return executeCachedGet("media:$capped:${afterCursor.orEmpty()}", url, tokenProvider, bypassCache = bypassCache)
  }

  suspend fun getMediaDetails(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    mediaId: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    ensureProfessionalEligibleIfKnown()
    val cleanId = mediaId.trim()
    require(cleanId.isNotEmpty()) { "mediaId is required." }
    val fields =
      "id,caption,media_type,media_product_type,media_url,thumbnail_url,permalink,timestamp,username,like_count,comments_count,children{id,media_type,media_url,thumbnail_url}"
    val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanId)}?fields=${urlEncode(fields)}"
    return executeCachedGet("media_detail:$cleanId", url, tokenProvider)
  }

  suspend fun searchMedia(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    query: String? = null,
    mediaType: String? = null,
    sinceDateIso: String? = null,
    untilDateIso: String? = null,
    maxResults: Int = 15,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    ensureProfessionalEligibleIfKnown()
    val cleanQuery = query?.trim()?.takeIf { it.isNotEmpty() }
    val cleanType = mediaType?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    val cleanSince = sinceDateIso?.trim()?.takeIf { it.isNotEmpty() }
    val cleanUntil = untilDateIso?.trim()?.takeIf { it.isNotEmpty() }
    val targetLimit = maxResults.coerceIn(1, 30)

    val matched = JSONArray()
    var cursor: String? = null
    var pagesScanned = 0
    while (pagesScanned < 3 && matched.length() < targetLimit) {
      val page = listMedia(grantedScopes, tokenProvider, limit = 25, afterCursor = cursor)
      pagesScanned++
      val items = page.optJSONArray("data") ?: JSONArray()
      for (i in 0 until items.length()) {
        val item = items.optJSONObject(i) ?: continue
        val caption = item.optString("caption", "")
        val itemType = item.optString("media_type", "").uppercase()
        val productType = item.optString("media_product_type", "").uppercase()
        val ts = item.optString("timestamp", "")

        val queryOk = cleanQuery == null || caption.contains(cleanQuery, ignoreCase = true)
        val typeOk = cleanType == null || itemType == cleanType || productType == cleanType
        val sinceOk = cleanSince == null || ts.take(10) >= cleanSince.take(10)
        val untilOk = cleanUntil == null || ts.take(10) <= cleanUntil.take(10)

        if (queryOk && typeOk && sinceOk && untilOk) {
          matched.put(item)
          if (matched.length() >= targetLimit) break
        }
      }
      cursor = page.optJSONObject("paging")?.optJSONObject("cursors")?.optString("after")?.takeIf { it.isNotBlank() }
      if (cursor == null || items.length() == 0) break
    }

    return JSONObject()
      .put("data", matched)
      .put("matchCount", matched.length())
      .put("pagesScanned", pagesScanned)
      .put("filters", JSONObject().apply {
        if (cleanQuery != null) put("query", cleanQuery)
        if (cleanType != null) put("mediaType", cleanType)
        if (cleanSince != null) put("sinceDate", cleanSince)
        if (cleanUntil != null) put("untilDate", cleanUntil)
      })
  }

  // ==========================
  // INSIGHTS (ACCOUNT & MEDIA)
  // ==========================

  suspend fun getAccountInsights(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    period: String = "day",
    metrics: List<String> = DEFAULT_ACCOUNT_METRICS,
    sinceUnixSec: Long? = null,
    untilUnixSec: Long? = null,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_INSIGHTS)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required for insights." }
    val normalizedPeriod = period.trim().lowercase().takeIf { it in setOf("day", "week", "days_28", "lifetime") } ?: "day"
    val cleanMetrics = metrics.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { DEFAULT_ACCOUNT_METRICS }

    val url =
      buildString {
        append(endpoints.graphApiBase.trimEnd('/')).append("/").append(urlEncode(cleanUserId)).append("/insights")
        append("?metric=").append(urlEncode(cleanMetrics.joinToString(",")))
        append("&period=").append(urlEncode(normalizedPeriod))
        append("&metric_type=total_value")
        if (sinceUnixSec != null) append("&since=").append(sinceUnixSec)
        if (untilUnixSec != null) append("&until=").append(untilUnixSec)
      }

    val raw =
      runCatching {
        executeCachedGet("acct_insights:$cleanUserId:$normalizedPeriod:${cleanMetrics.joinToString(",")}:$sinceUnixSec:$untilUnixSec", url, tokenProvider)
      }
    if (raw.isSuccess) {
      return formatInsightsResult(raw.getOrThrow(), requestedMetrics = cleanMetrics, targetLabel = "account:$cleanUserId")
    }
    val err = raw.exceptionOrNull()
    if (err is InstagramApiException && (err.metaErrorCode == 100 || err.httpStatus == 400)) {
      // Fallback per-metric or surface honest unavailability rather than pretending metrics are zero
      return buildUnavailableMetricsFallback(cleanMetrics, err.message ?: "Metric unavailable")
    }
    throw err ?: IllegalStateException("Failed to retrieve Instagram account insights.")
  }

  suspend fun getMediaInsights(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    mediaId: String,
    metrics: List<String> = DEFAULT_MEDIA_METRICS,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_INSIGHTS)
    ensureProfessionalEligibleIfKnown()
    val cleanId = mediaId.trim()
    require(cleanId.isNotEmpty()) { "mediaId is required for media insights." }
    val cleanMetrics = metrics.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { DEFAULT_MEDIA_METRICS }
    val url =
      "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanId)}/insights?metric=${urlEncode(cleanMetrics.joinToString(","))}"
    val raw =
      runCatching {
        executeCachedGet("media_insights:$cleanId:${cleanMetrics.joinToString(",")}", url, tokenProvider)
      }
    if (raw.isSuccess) {
      return formatInsightsResult(raw.getOrThrow(), requestedMetrics = cleanMetrics, targetLabel = "media:$cleanId")
    }
    val err = raw.exceptionOrNull()
    if (err is InstagramApiException && (err.metaErrorCode == 100 || err.httpStatus == 400)) {
      return buildUnavailableMetricsFallback(cleanMetrics, err.message ?: "Metric unsupported for this media type")
    }
    throw err ?: IllegalStateException("Failed to retrieve media insights.")
  }

  // ==========================
  // COMMENTS & MODERATION
  // ==========================

  suspend fun listComments(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    mediaId: String,
    limit: Int = 25,
    afterCursor: String? = null,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_COMMENTS, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    ensureProfessionalEligibleIfKnown()
    val cleanId = mediaId.trim()
    require(cleanId.isNotEmpty()) { "mediaId is required." }
    val capped = limit.coerceIn(1, 50)
    val fields = "id,text,username,timestamp,like_count,hidden,replies{id,text,username,timestamp,hidden}"
    val url =
      buildString {
        append(endpoints.graphApiBase.trimEnd('/')).append("/").append(urlEncode(cleanId)).append("/comments")
        append("?fields=").append(urlEncode(fields))
        append("&limit=").append(capped)
        if (!afterCursor.isNullOrBlank()) append("&after=").append(urlEncode(afterCursor.trim()))
      }
    return executeCachedGet("comments:$cleanId:$capped:${afterCursor.orEmpty()}", url, tokenProvider)
  }

  suspend fun replyToComment(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    commentId: String,
    message: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_COMMENTS)
    ensureProfessionalEligibleIfKnown()
    val cleanCommentId = commentId.trim()
    val cleanMessage = message.trim()
    require(cleanCommentId.isNotEmpty()) { "commentId is required." }
    require(cleanMessage.isNotEmpty()) { "Reply message text cannot be empty." }
    require(cleanMessage.length <= 2200) { "Instagram comment replies must be 2,200 characters or fewer." }

    val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanCommentId)}/replies"
    val form = FormBody.Builder().add("message", cleanMessage).build()
    val resp = executeMutation("POST", url, form, tokenProvider)
    invalidateReadCachePrefix("comments:")
    return resp
  }

  suspend fun moderateComment(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    commentId: String,
    action: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_COMMENTS)
    ensureProfessionalEligibleIfKnown()
    val cleanCommentId = commentId.trim()
    require(cleanCommentId.isNotEmpty()) { "commentId is required." }
    val normalizedAction = action.trim().lowercase()

    val resp =
      when (normalizedAction) {
        "hide" -> {
          val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanCommentId)}"
          executeMutation("POST", url, FormBody.Builder().add("hide", "true").build(), tokenProvider)
        }
        "unhide" -> {
          val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanCommentId)}"
          executeMutation("POST", url, FormBody.Builder().add("hide", "false").build(), tokenProvider)
        }
        "delete" -> {
          val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanCommentId)}"
          executeMutation("DELETE", url, null, tokenProvider)
        }
        else ->
          throw IllegalArgumentException("Unsupported comment moderation action '$action'. Use 'hide', 'unhide', or 'delete'.")
      }
    invalidateReadCachePrefix("comments:")
    return JSONObject(resp.toString()).put("commentId", cleanCommentId).put("appliedAction", normalizedAction)
  }

  // ==========================
  // CONTENT PUBLISHING
  // ==========================

  suspend fun getPublishingLimit(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    bypassCache: Boolean = false,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_PUBLISH, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required." }
    val url =
      "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanUserId)}/content_publishing_limit?fields=${urlEncode("quota_usage,config")}"
    val raw = executeCachedGet("pub_limit:$cleanUserId", url, tokenProvider, bypassCache = bypassCache)
    val item = raw.optJSONArray("data")?.optJSONObject(0) ?: raw
    val used = item.optInt("quota_usage", 0)
    val total = item.optJSONObject("config")?.optInt("quota_total", 50) ?: 50
    return JSONObject()
      .put("igUserId", cleanUserId)
      .put("quota_usage", used)
      .put("quota_total", total)
      .put("remaining24h", (total - used).coerceAtLeast(0))
  }

  suspend fun createMediaContainer(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    mediaType: String = "IMAGE",
    mediaUrl: String? = null,
    caption: String? = null,
    childrenContainerIds: List<String> = emptyList(),
    isCarouselItem: Boolean = false,
    shareToFeed: Boolean = true,
    aspectRatioHint: Double? = null,
    durationSecondsHint: Int? = null,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_PUBLISH)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required to stage media containers." }

    val cleanType = mediaType.trim().uppercase()
    val allowedTypes = setOf("IMAGE", "REELS", "VIDEO", "CAROUSEL", "STORIES")
    require(cleanType in allowedTypes) {
      "Unsupported mediaType '$mediaType'. Supported Instagram container types: ${allowedTypes.joinToString(", ")}."
    }

    val cleanCaption = caption?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanCaption != null) {
      require(cleanCaption.length <= 2200) { "Instagram captions cannot exceed 2,200 characters (got ${cleanCaption.length})." }
      val hashtagCount = cleanCaption.count { it == '#' }
      require(hashtagCount <= 30) { "Instagram captions allow at most 30 hashtags (got $hashtagCount)." }
    }

    val cleanUrl = mediaUrl?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanType == "CAROUSEL") {
      require(childrenContainerIds.size in 2..10) {
        "CAROUSEL container requires 2 to 10 existing CAROUSEL child container IDs (got ${childrenContainerIds.size})."
      }
    } else {
      require(cleanUrl != null) {
        "A publicly reachable HTTPS mediaUrl is required for $cleanType container creation."
      }
      validatePublicHttpsMediaUrl(cleanUrl)
      validateMediaFormatHints(cleanType, cleanUrl, aspectRatioHint, durationSecondsHint)
    }

    val formBuilder = FormBody.Builder()
    when (cleanType) {
      "IMAGE" -> {
        formBuilder.add("image_url", cleanUrl!!)
        if (isCarouselItem) formBuilder.add("is_carousel_item", "true")
      }
      "VIDEO" -> {
        formBuilder.add("video_url", cleanUrl!!)
        formBuilder.add("media_type", if (isCarouselItem) "VIDEO" else "REELS")
        if (isCarouselItem) formBuilder.add("is_carousel_item", "true")
      }
      "REELS" -> {
        formBuilder.add("video_url", cleanUrl!!)
        formBuilder.add("media_type", "REELS")
        formBuilder.add("share_to_feed", shareToFeed.toString())
      }
      "STORIES" -> {
        formBuilder.add("media_type", "STORIES")
        if (cleanUrl!!.lowercase().endsWith(".mp4") || cleanUrl.lowercase().endsWith(".mov")) {
          formBuilder.add("video_url", cleanUrl)
        } else {
          formBuilder.add("image_url", cleanUrl)
        }
      }
      "CAROUSEL" -> {
        formBuilder.add("media_type", "CAROUSEL")
        formBuilder.add("children", childrenContainerIds.joinToString(","))
      }
    }
    if (!isCarouselItem && cleanCaption != null) {
      formBuilder.add("caption", cleanCaption)
    }

    val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanUserId)}/media"
    val resp = executeMutation("POST", url, formBuilder.build(), tokenProvider)
    val containerId = resp.optString("id", "").trim()
    return JSONObject(resp.toString())
      .put("containerId", containerId)
      .put("mediaType", cleanType)
      .put("status", "CREATED")
  }

  suspend fun checkContainerStatus(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    containerId: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_PUBLISH, McpPresetScopeCatalog.SCOPE_IG_BASIC)
    val cleanId = containerId.trim()
    require(cleanId.isNotEmpty()) { "containerId is required." }
    val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanId)}?fields=${urlEncode("id,status_code,status")}"
    return executeSingleGet(url, tokenProvider)
  }

  suspend fun publishMediaContainer(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    creationId: String,
    waitForReady: Boolean = true,
    maxPollAttempts: Int = 6,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_PUBLISH)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    val cleanCreationId = creationId.trim()
    require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required." }
    require(cleanCreationId.isNotEmpty()) { "creationId is required to publish a staged media container." }

    // Duplicate publish guard per container ID
    val containerLockKey = "container:$cleanCreationId"
    if (!activePublishKeys.add(containerLockKey)) {
      throw InstagramApiException("Publish is already in progress for container '$cleanCreationId'.")
    }
    try {
      if (waitForReady) {
        var attempt = 0
        while (attempt < maxPollAttempts) {
          val statusObj = checkContainerStatus(grantedScopes, tokenProvider, cleanCreationId)
          val code = statusObj.optString("status_code", "FINISHED").uppercase()
          when (code) {
            "FINISHED", "PUBLISHED" -> break
            "ERROR", "EXPIRED" ->
              throw InstagramApiException(
                "Media container '$cleanCreationId' failed processing (status=$code: ${statusObj.optString("status", "unknown")})."
              )
            else -> {
              attempt++
              if (attempt >= maxPollAttempts) {
                throw InstagramApiException(
                  "Media container '$cleanCreationId' is still $code after $maxPollAttempts checks. Check status again before retrying."
                )
              }
              if (containerPollDelayMs > 0L) delay(containerPollDelayMs)
            }
          }
        }
      }

      val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanUserId)}/media_publish"
      val form = FormBody.Builder().add("creation_id", cleanCreationId).build()
      val resp = executeMutation("POST", url, form, tokenProvider)
      invalidateReadCachePrefix("media")
      invalidateReadCachePrefix("pub_limit:")
      val mediaId = resp.optString("id", "")
      return JSONObject(resp.toString())
        .put("publishedMediaId", mediaId)
        .put("creationId", cleanCreationId)
        .put("status", "PUBLISHED")
    } finally {
      activePublishKeys.remove(containerLockKey)
    }
  }

  suspend fun publishPost(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    mediaType: String = "IMAGE",
    mediaUrl: String? = null,
    caption: String? = null,
    childrenContainerIds: List<String> = emptyList(),
    shareToFeed: Boolean = true,
    aspectRatioHint: Double? = null,
    durationSecondsHint: Int? = null,
  ): JSONObject {
    val fingerprint =
      sha256Hex("${igUserId.trim()}|${mediaType.trim().uppercase()}|${mediaUrl.orEmpty().trim()}|${caption.orEmpty().trim()}|${childrenContainerIds.joinToString(",")}")
    val now = System.currentTimeMillis()
    val previousTs = recentPublishFingerprints[fingerprint]
    if (previousTs != null && (now - previousTs) < DUPLICATE_PUBLISH_WINDOW_MS) {
      throw InstagramApiException(
        "Blocked duplicate Instagram publish submission: identical payload was already submitted ${(now - previousTs) / 1000}s ago."
      )
    }
    if (!activePublishKeys.add("fp:$fingerprint")) {
      throw InstagramApiException("Identical Instagram publish request is already running.")
    }
    try {
      // Pre-check 24h rolling quota if endpoint responds
      runCatching { getPublishingLimit(grantedScopes, tokenProvider, igUserId, bypassCache = true) }
        .onSuccess { quota ->
          val rem = quota.optInt("remaining24h", 1)
          if (rem <= 0) {
            throw InstagramApiException(
              message = "Rolling 24-hour Instagram publishing quota is exhausted (${quota.optInt("quota_usage")}/${quota.optInt("quota_total")}). Wait for the rolling 24-hour window to reset.",
              httpStatus = 429,
              metaErrorCode = 9,
              metaErrorSubcode = 2207042,
              isPublishQuotaExhausted = true,
            )
          }
        }
        .onFailure { if (it is InstagramApiException && it.isPublishQuotaExhausted) throw it }

      val container =
        createMediaContainer(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          igUserId = igUserId,
          mediaType = mediaType,
          mediaUrl = mediaUrl,
          caption = caption,
          childrenContainerIds = childrenContainerIds,
          shareToFeed = shareToFeed,
          aspectRatioHint = aspectRatioHint,
          durationSecondsHint = durationSecondsHint,
        )
      val containerId = container.optString("containerId", "")
      val published =
        publishMediaContainer(
          grantedScopes = grantedScopes,
          tokenProvider = tokenProvider,
          igUserId = igUserId,
          creationId = containerId,
          waitForReady = true,
        )
      recentPublishFingerprints[fingerprint] = System.currentTimeMillis()
      return published.put("mediaType", mediaType.trim().uppercase())
    } finally {
      activePublishKeys.remove("fp:$fingerprint")
    }
  }

  // ==========================
  // INSTAGRAM DIRECT MESSAGING
  // ==========================

  suspend fun listMessages(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    conversationId: String? = null,
    limit: Int = 15,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_MESSAGES)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    val capped = limit.coerceIn(1, 25)
    val cleanConvId = conversationId?.trim()?.takeIf { it.isNotEmpty() }

    val url =
      if (cleanConvId != null) {
        val fields = "id,updated_time,participants,messages.limit($capped){id,message,from,created_time}"
        "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanConvId)}?fields=${urlEncode(fields)}"
      } else {
        require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required." }
        val fields = "id,updated_time,participants,messages.limit(5){id,message,from,created_time}"
        "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanUserId)}/conversations?platform=instagram&fields=${urlEncode(fields)}&limit=$capped"
      }
    val res = executeCachedGet("dm:${cleanConvId ?: cleanUserId}:$capped", url, tokenProvider)
    return JSONObject(res.toString()).put(
      "messagingNote",
      "Instagram messaging replies are restricted by Meta to Meta-approved apps within the 24-hour standard customer messaging window.",
    )
  }

  suspend fun sendDirectMessage(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    igUserId: String,
    recipientId: String,
    text: String,
  ): JSONObject {
    requireAnyScope(grantedScopes, McpPresetScopeCatalog.SCOPE_IG_MESSAGES)
    ensureProfessionalEligibleIfKnown()
    val cleanUserId = igUserId.trim()
    val cleanRecipient = recipientId.trim()
    val cleanText = text.trim()
    require(cleanUserId.isNotEmpty()) { "Connected Instagram User ID is required." }
    require(cleanRecipient.isNotEmpty()) { "recipientId (Instagram-scoped sender ID) is required." }
    require(cleanText.isNotEmpty()) { "Message text cannot be empty." }
    require(cleanText.length <= 1000) { "Instagram Direct message text must be 1,000 characters or fewer." }

    val payload =
      JSONObject()
        .put("recipient", JSONObject().put("id", cleanRecipient))
        .put("message", JSONObject().put("text", cleanText))
        .toString()

    val url = "${endpoints.graphApiBase.trimEnd('/')}/${urlEncode(cleanUserId)}/messages"
    val body = payload.toRequestBody("application/json; charset=UTF-8".toMediaType())
    val resp = executeMutation("POST", url, body, tokenProvider)
    invalidateReadCachePrefix("dm:")
    return JSONObject(resp.toString()).put("recipientId", cleanRecipient).put("sent", true)
  }

  // ==========================
  // INTERNAL HTTP + RATE LIMITS
  // ==========================

  private suspend fun executeCachedGet(
    cacheKey: String,
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
    bypassCache: Boolean = false,
  ): JSONObject {
    val now = System.currentTimeMillis()
    if (!bypassCache && readCacheTtlMs > 0L) {
      val cached = readCache[cacheKey]
      if (cached != null && (now - cached.cachedAtMs) < readCacheTtlMs) {
        return JSONObject(cached.body).put("_cached", true)
      }
    }
    val json = executeSafeReadWithBackoff(url, tokenProvider)
    if (readCacheTtlMs > 0L) {
      if (readCache.size >= MAX_CACHE_ENTRIES) {
        readCache.keys.firstOrNull()?.let { readCache.remove(it) }
      }
      readCache[cacheKey] = CachedEntry(System.currentTimeMillis(), json.toString())
    }
    return json
  }

  /**
   * Bounded exponential backoff ONLY for idempotent GET reads on transient HTTP 429 or Meta throttle codes.
   */
  private suspend fun executeSafeReadWithBackoff(
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    var attempt = 0
    while (true) {
      try {
        return executeSingleGet(url, tokenProvider)
      } catch (e: InstagramApiException) {
        val retryable = e.isRateLimited && !e.isPublishQuotaExhausted && attempt < 2
        if (!retryable) throw e
        attempt++
        if (transientRetryBaseDelayMs > 0L) {
          delay(transientRetryBaseDelayMs * (1L shl (attempt - 1)))
        }
      }
    }
  }

  private suspend fun executeSingleGet(
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject = executeHttpRequest("GET", url, null, tokenProvider)

  private suspend fun executeMutation(
    method: String,
    url: String,
    body: okhttp3.RequestBody?,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject = executeHttpRequest(method, url, body, tokenProvider)

  private suspend fun executeHttpRequest(
    method: String,
    url: String,
    body: okhttp3.RequestBody?,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject =
    withContext(Dispatchers.IO) {
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = url,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) {
        throw InstagramApiException(check.errorMessage ?: "Unsafe Instagram API URL.")
      }

      var token =
        tokenProvider(false).getOrElse { err ->
          throw InstagramApiException(err.message ?: "Instagram OAuth token unavailable.")
        }

      fun buildReq(tok: String): Request {
        val b =
          Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tok")
            .header("Accept", "application/json")
        when (method) {
          "GET" -> b.get()
          "DELETE" -> b.delete()
          else -> b.method(method, body ?: ByteArray(0).toRequestBody("application/json".toMediaType()))
        }
        return b.build()
      }

      var statusCode = 0
      var isSuccess = false
      var bodyText = ""
      var usageHeader: String? = null

      okHttpClient.newCall(buildReq(token)).execute().use { resp ->
        statusCode = resp.code
        isSuccess = resp.isSuccessful
        bodyText = resp.body?.string().orEmpty()
        usageHeader = resp.header("X-Business-Use-Case-Usage") ?: resp.header("X-App-Usage")
      }
      parseUsageHeader(usageHeader)

      if (statusCode == 401) {
        val refreshed = tokenProvider(true)
        if (refreshed.isSuccess) {
          token = refreshed.getOrThrow()
          okHttpClient.newCall(buildReq(token)).execute().use { resp ->
            statusCode = resp.code
            isSuccess = resp.isSuccessful
            bodyText = resp.body?.string().orEmpty()
            usageHeader = resp.header("X-Business-Use-Case-Usage") ?: resp.header("X-App-Usage")
          }
          parseUsageHeader(usageHeader)
        }
      }

      if (isSuccess) {
        val redacted = SensitiveDataRedactor.redact(bodyText, listOf(token))
        return@withContext if (redacted.isBlank()) JSONObject().put("success", true)
        else runCatching { JSONObject(redacted) }.getOrElse { JSONObject().put("raw", redacted) }
      }

      throw parseMetaGraphException(bodyText, statusCode, token)
    }

  private fun parseUsageHeader(rawHeader: String?) {
    if (rawHeader.isNullOrBlank()) return
    runCatching {
      val root = JSONObject(rawHeader)
      val metricsObj =
        if (root.has("call_count")) {
          root
        } else {
          // BUC header shape: {"<ig-id>":[{"type":"instagram","call_count":12,"total_cputime":4,"total_time":8,...}]}
          val firstKey = root.keys().asSequence().firstOrNull()
          firstKey?.let { root.optJSONArray(it)?.optJSONObject(0) } ?: root
        }
      val calls = metricsObj.optInt("call_count", 0)
      val cpu = metricsObj.optInt("total_cputime", 0)
      val total = metricsObj.optInt("total_time", 0)
      val regain = metricsObj.optInt("estimated_time_to_regain_access", 0).takeIf { it > 0 }
      latestRateLimitTelemetry =
        InstagramRateLimitTelemetry(
          maxUsagePct = maxOf(calls, cpu, total).coerceIn(0, 100),
          callCountPct = calls,
          totalCpuTimePct = cpu,
          totalTimePct = total,
          estimatedRegainMinutes = regain,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
    }
  }

  private fun parseMetaGraphException(rawBody: String, httpStatus: Int, token: String): InstagramApiException {
    val errObj = runCatching { JSONObject(rawBody).optJSONObject("error") }.getOrNull()
    val apiMessage = errObj?.optString("message")?.takeIf { it.isNotBlank() }
    val code = errObj?.optInt("code")?.takeIf { it > 0 }
    val subcode = errObj?.optInt("error_subcode")?.takeIf { it > 0 }

    val publishCapHit = subcode == 2207042 || (code == 9 && rawBody.contains("publishing limit", ignoreCase = true))
    val rateLimited = !publishCapHit && (httpStatus == 429 || code in setOf(4, 17, 32, 613))
    val windowExpired = subcode == 2018278 || code == 551 || (apiMessage?.contains("allowed window", ignoreCase = true) == true)

    val hint =
      when {
        publishCapHit -> " (24-hour Content Publishing API post limit reached; wait for rolling window recovery.)"
        rateLimited -> " (Meta Instagram rate limit hit; reduce polling frequency.)"
        windowExpired -> " (Outside Meta's 24-hour customer messaging window.)"
        code == 10 || httpStatus == 403 -> " (Verify Meta App Review permissions and Professional Business/Creator account status.)"
        code == 190 || httpStatus == 401 -> " (Instagram access token expired or revoked; reconnect account.)"
        else -> ""
      }

    val safeMsg =
      SensitiveDataRedactor.redact(
        "Instagram API HTTP $httpStatus: ${apiMessage ?: rawBody.take(220).ifBlank { "Request failed" }}$hint",
        listOf(token),
      )
    return InstagramApiException(
      message = safeMsg,
      httpStatus = httpStatus,
      metaErrorCode = code,
      metaErrorSubcode = subcode,
      isRateLimited = rateLimited,
      isPublishQuotaExhausted = publishCapHit,
    )
  }

  private fun validatePublicHttpsMediaUrl(rawUrl: String) {
    val lower = rawUrl.lowercase()
    if (lower.startsWith("content://") || lower.startsWith("file://")) {
      throw InstagramApiException(
        "Instagram Graph API /media requires a publicly reachable HTTPS URL (Meta fetches media directly from URL). Local '$rawUrl' cannot be fetched directly by Meta servers."
      )
    }
    val check =
      McpSecurityValidator.validateRemoteEndpoint(
        rawUrl = rawUrl,
        allowInsecureHttp = endpoints.allowLoopbackHttp,
        allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
      )
    if (!check.isValid) {
      throw InstagramApiException(check.errorMessage ?: "Invalid or unsafe mediaUrl for Instagram publishing.")
    }
    if (!endpoints.allowLoopbackHttp && !lower.startsWith("https://")) {
      throw InstagramApiException("Instagram mediaUrl must use HTTPS.")
    }
  }

  private fun validateMediaFormatHints(
    mediaType: String,
    mediaUrl: String,
    aspectRatioHint: Double?,
    durationSecondsHint: Int?,
  ) {
    val pathPart = mediaUrl.substringBefore('?').substringBefore('#').lowercase()
    when (mediaType) {
      "IMAGE" -> {
        if (pathPart.endsWith(".gif") || pathPart.endsWith(".webp") || pathPart.endsWith(".svg")) {
          throw InstagramApiException("Unsupported Instagram feed image format in URL ($pathPart). Use JPEG or PNG.")
        }
        if (aspectRatioHint != null && (aspectRatioHint < 0.8 || aspectRatioHint > 1.91)) {
          throw InstagramApiException(
            "Instagram feed image aspect ratio $aspectRatioHint is outside supported range (0.8 [4:5] to 1.91 [1.91:1])."
          )
        }
      }
      "REELS", "VIDEO" -> {
        if (pathPart.endsWith(".jpg") || pathPart.endsWith(".jpeg") || pathPart.endsWith(".png")) {
          throw InstagramApiException("URL '$pathPart' looks like an image, not an MP4/MOV video for $mediaType.")
        }
        if (durationSecondsHint != null && (durationSecondsHint < 3 || durationSecondsHint > 900)) {
          throw InstagramApiException("Instagram Reels/Video duration (${durationSecondsHint}s) must be between 3 and 900 seconds.")
        }
      }
    }
  }

  private fun formatInsightsResult(
    raw: JSONObject,
    requestedMetrics: List<String>,
    targetLabel: String,
  ): JSONObject {
    val data = raw.optJSONArray("data") ?: JSONArray()
    val metricsOut = JSONObject()
    val unavailable = JSONObject()
    val presentNames = mutableSetOf<String>()

    for (i in 0 until data.length()) {
      val item = data.optJSONObject(i) ?: continue
      val name = item.optString("name", "").trim()
      if (name.isEmpty()) continue
      presentNames += name
      val totalVal = item.optJSONObject("total_value")?.opt("value")
      val latestSeriesVal =
        item.optJSONArray("values")?.let { arr ->
          if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.opt("value") else null
        }
      val resolvedVal = totalVal ?: latestSeriesVal
      if (resolvedVal != null && resolvedVal != JSONObject.NULL) {
        metricsOut.put(
          name,
          JSONObject()
            .put("status", "AVAILABLE")
            .put("value", resolvedVal)
            .put("period", item.optString("period", ""))
            .put("title", item.optString("title", name)),
        )
      } else {
        unavailable.put(name, "unavailable_empty_response")
      }
    }

    requestedMetrics.filterNot { it in presentNames }.forEach { missing ->
      unavailable.put(missing, "unavailable_for_account_or_media_type")
    }

    return JSONObject()
      .put("target", targetLabel)
      .put("metrics", metricsOut)
      .put("unavailableMetrics", unavailable)
      .put("note", "Unavailable metrics (e.g. unsupported media type or <100 follower demographics) are kept distinct from zero values.")
  }

  private fun buildUnavailableMetricsFallback(
    metrics: List<String>,
    reason: String,
  ): JSONObject {
    val unavailable = JSONObject()
    metrics.forEach { unavailable.put(it, reason) }
    return JSONObject()
      .put("metrics", JSONObject())
      .put("unavailableMetrics", unavailable)
      .put("note", "Meta returned metric unavailability for this object ($reason); values are unavailable, not zero.")
  }

  private fun ensureProfessionalEligibleIfKnown() {
    if (lastKnownAccountType == InstagramAccountType.PERSONAL) {
      throw InstagramApiException(
        message = "Connected Instagram account is PERSONAL. Switch to an Instagram Business or Creator (Professional) account in Instagram Settings to use this capability.",
        httpStatus = 403,
        isPersonalAccountIneligible = true,
      )
    }
  }

  private fun requireAnyScope(grantedScopes: Set<String>, vararg allowed: String) {
    if (allowed.any { it in grantedScopes }) return
    throw InstagramApiException(
      message =
        "Missing required Instagram OAuth scope (${allowed.firstOrNull().orEmpty()}). Authorize this scope in MCP Mothership -> Presets.",
      httpStatus = 403,
      missingScope = allowed.firstOrNull(),
    )
  }

  private fun invalidateReadCachePrefix(prefix: String) {
    val keys = readCache.keys.filter { it.startsWith(prefix) }
    keys.forEach { readCache.remove(it) }
  }

  private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  companion object {
    val DEFAULT_ACCOUNT_METRICS = listOf("reach", "views", "accounts_engaged", "total_interactions")
    val DEFAULT_MEDIA_METRICS = listOf("views", "reach", "saved", "likes", "comments", "shares", "total_interactions")
    private const val MAX_CACHE_ENTRIES = 64
    private const val DUPLICATE_PUBLISH_WINDOW_MS = 120_000L
  }
}
