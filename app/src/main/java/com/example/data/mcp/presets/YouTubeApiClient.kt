package com.example.data.mcp.presets

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.mcp.McpSecurityValidator
import com.example.domain.model.McpPresetScopeCatalog
import com.example.domain.model.YouTubeQuotaState
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class YouTubeApiEndpoints(
  val dataApiBase: String = "https://www.googleapis.com/youtube/v3",
  val uploadApiBase: String = "https://www.googleapis.com/upload/youtube/v3",
  val allowLoopbackHttp: Boolean = false,
)

data class YouTubeChannelProfile(
  val channelId: String,
  val title: String,
  val description: String,
  val subscriberCount: Long?,
  val videoCount: Long?,
)

class YouTubeApiException(
  message: String,
  val httpStatus: Int? = null,
  val isQuotaExhausted: Boolean = false,
  val missingScope: String? = null,
) : IllegalStateException(message)

/**
 * Official YouTube Data API v3 REST client with:
 * - Official quota unit accounting (search=100, list=1, playlist write=50, videos.insert=1600)
 * - Automatic Pacific-midnight daily quota rollover
 * - Quota-exhausted circuit breaker preventing retry loops
 * - Bounded short-TTL in-memory cache for read operations (zero extra quota on cache hits)
 */
class YouTubeApiClient(
  private val endpoints: YouTubeApiEndpoints = YouTubeApiEndpoints(),
  private val okHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build(),
  private val readCacheTtlMs: Long = 5 * 60 * 1000L,
  private val quotaPersistence: YouTubeQuotaStore? = null,
) {

  interface YouTubeQuotaStore {
    suspend fun loadQuotaState(): YouTubeQuotaState
    suspend fun saveQuotaState(state: YouTubeQuotaState)
  }

  private data class CachedReadEntry(
    val cachedAtMs: Long,
    val payloadJson: String,
  )

  private val cache = ConcurrentHashMap<String, CachedReadEntry>()
  private val quotaMutex = Mutex()

  suspend fun getCurrentQuotaState(): YouTubeQuotaState =
    quotaMutex.withLock { loadAndRolloverQuotaLocked() }

  suspend fun resetExhaustedFlagForTestingOrNewLimit(dailyLimit: Int = YouTubeQuotaState.DEFAULT_DAILY_QUOTA_UNITS) {
    quotaMutex.withLock {
      val current = loadAndRolloverQuotaLocked()
      val updated =
        current.copy(
          dailyLimitUnits = dailyLimit.coerceAtLeast(100),
          isQuotaExhausted = false,
          lastQuotaErrorMessage = null,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      quotaPersistence?.saveQuotaState(updated)
    }
  }

  fun clearReadCache() {
    cache.clear()
  }

  // ==========================
  // READ OPERATIONS
  // ==========================

  suspend fun fetchOwnChannelProfile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): YouTubeChannelProfile {
    val raw =
      getChannelInfo(
        grantedScopes = grantedScopes,
        tokenProvider = tokenProvider,
        channelId = null,
        mine = true,
        bypassCache = true,
      )
    val item =
      raw.optJSONArray("items")?.optJSONObject(0)
        ?: throw YouTubeApiException(
          "No YouTube channel is associated with this Google account yet (create a YouTube channel first)."
        )
    val snippet = item.optJSONObject("snippet")
    val stats = item.optJSONObject("statistics")
    return YouTubeChannelProfile(
      channelId = item.optString("id", ""),
      title = snippet?.optString("title", "YouTube Channel") ?: "YouTube Channel",
      description = snippet?.optString("description", "").orEmpty(),
      subscriberCount = stats?.optString("subscriberCount")?.toLongOrNull(),
      videoCount = stats?.optString("videoCount")?.toLongOrNull(),
    )
  }

  suspend fun searchVideos(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    query: String,
    maxResults: Int = 10,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanQuery = query.trim()
    require(cleanQuery.isNotEmpty()) { "Search query is required." }
    val capped = maxResults.coerceIn(1, 25)
    val url =
      buildString {
        append(endpoints.dataApiBase.trimEnd('/')).append("/search")
        append("?part=snippet&type=video")
        append("&q=").append(urlEncode(cleanQuery))
        append("&maxResults=").append(capped)
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    return executeCachedRead("search:$cleanQuery:$capped:${pageToken.orEmpty()}", COST_SEARCH_LIST, url, tokenProvider)
  }

  suspend fun getVideoDetails(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    videoIds: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanIds = videoIds.trim()
    require(cleanIds.isNotEmpty()) { "videoId is required." }
    val url =
      "${endpoints.dataApiBase.trimEnd('/')}/videos?part=snippet,contentDetails,statistics&id=${urlEncode(cleanIds)}"
    return executeCachedRead("videos:$cleanIds", COST_LIST, url, tokenProvider)
  }

  suspend fun getChannelInfo(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    channelId: String? = null,
    mine: Boolean = channelId.isNullOrBlank(),
    bypassCache: Boolean = false,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD,
    )
    val url =
      buildString {
        append(endpoints.dataApiBase.trimEnd('/')).append("/channels?part=snippet,statistics,contentDetails")
        if (!channelId.isNullOrBlank()) {
          append("&id=").append(urlEncode(channelId.trim()))
        } else if (mine) {
          append("&mine=true")
        } else {
          throw IllegalArgumentException("Either channelId or mine=true is required.")
        }
      }
    val key = "channels:${channelId?.trim().orEmpty()}:$mine"
    return executeCachedRead(key, COST_LIST, url, tokenProvider, bypassCache = bypassCache)
  }

  suspend fun listPlaylists(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    channelId: String? = null,
    mine: Boolean = channelId.isNullOrBlank(),
    maxResults: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val capped = maxResults.coerceIn(1, 50)
    val url =
      buildString {
        append(endpoints.dataApiBase.trimEnd('/')).append("/playlists?part=snippet,contentDetails,status")
        if (!channelId.isNullOrBlank()) append("&channelId=").append(urlEncode(channelId.trim()))
        else if (mine) append("&mine=true")
        else throw IllegalArgumentException("Either channelId or mine=true is required.")
        append("&maxResults=").append(capped)
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    val key = "playlists:${channelId.orEmpty()}:$mine:$capped:${pageToken.orEmpty()}"
    return executeCachedRead(key, COST_LIST, url, tokenProvider)
  }

  suspend fun listPlaylistItems(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    playlistId: String,
    maxResults: Int = 25,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanId = playlistId.trim()
    require(cleanId.isNotEmpty()) { "playlistId is required." }
    val capped = maxResults.coerceIn(1, 50)
    val url =
      buildString {
        append(endpoints.dataApiBase.trimEnd('/')).append("/playlistItems?part=snippet,contentDetails")
        append("&playlistId=").append(urlEncode(cleanId))
        append("&maxResults=").append(capped)
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    val key = "playlistItems:$cleanId:$capped:${pageToken.orEmpty()}"
    return executeCachedRead(key, COST_LIST, url, tokenProvider)
  }

  suspend fun listCommentThreads(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    videoId: String,
    maxResults: Int = 20,
    pageToken: String? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_READONLY,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanId = videoId.trim()
    require(cleanId.isNotEmpty()) { "videoId is required." }
    val capped = maxResults.coerceIn(1, 50)
    val url =
      buildString {
        append(endpoints.dataApiBase.trimEnd('/')).append("/commentThreads?part=snippet")
        append("&videoId=").append(urlEncode(cleanId))
        append("&maxResults=").append(capped)
        if (!pageToken.isNullOrBlank()) append("&pageToken=").append(urlEncode(pageToken.trim()))
      }
    val key = "comments:$cleanId:$capped:${pageToken.orEmpty()}"
    return executeCachedRead(key, COST_LIST, url, tokenProvider)
  }

  // ==========================
  // WRITE / UPLOAD OPERATIONS
  // ==========================

  suspend fun createPlaylist(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    title: String,
    description: String = "",
    privacyStatus: String = "private",
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanTitle = title.trim()
    require(cleanTitle.isNotEmpty()) { "Playlist title is required." }
    val normalizedPrivacy =
      privacyStatus.lowercase().takeIf { it in setOf("private", "public", "unlisted") } ?: "private"

    val body =
      JSONObject()
        .put(
          "snippet",
          JSONObject().put("title", cleanTitle).put("description", description.trim()),
        )
        .put("status", JSONObject().put("privacyStatus", normalizedPrivacy))

    val url = "${endpoints.dataApiBase.trimEnd('/')}/playlists?part=snippet,status"
    val res = executeQuotaWrite("POST", url, body, COST_WRITE_PLAYLIST, tokenProvider)
    clearReadCache()
    return res
  }

  suspend fun deletePlaylist(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    playlistId: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanId = playlistId.trim()
    require(cleanId.isNotEmpty()) { "playlistId is required." }
    val url = "${endpoints.dataApiBase.trimEnd('/')}/playlists?id=${urlEncode(cleanId)}"
    val res = executeQuotaDelete(url, COST_WRITE_PLAYLIST, tokenProvider)
    clearReadCache()
    return res.put("deleted", true).put("playlistId", cleanId)
  }

  suspend fun addPlaylistItem(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    playlistId: String,
    videoId: String,
    position: Int? = null,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanPlaylistId = playlistId.trim()
    val cleanVideoId = videoId.trim()
    require(cleanPlaylistId.isNotEmpty() && cleanVideoId.isNotEmpty()) {
      "playlistId and videoId are required."
    }
    val snippet =
      JSONObject()
        .put("playlistId", cleanPlaylistId)
        .put(
          "resourceId",
          JSONObject().put("kind", "youtube#video").put("videoId", cleanVideoId),
        )
    if (position != null && position >= 0) snippet.put("position", position)

    val url = "${endpoints.dataApiBase.trimEnd('/')}/playlistItems?part=snippet"
    val res = executeQuotaWrite("POST", url, JSONObject().put("snippet", snippet), COST_WRITE_PLAYLIST, tokenProvider)
    clearReadCache()
    return res
  }

  suspend fun removePlaylistItem(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    playlistItemId: String,
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_FORCE_SSL,
    )
    val cleanId = playlistItemId.trim()
    require(cleanId.isNotEmpty()) { "playlistItemId is required." }
    val url = "${endpoints.dataApiBase.trimEnd('/')}/playlistItems?id=${urlEncode(cleanId)}"
    val res = executeQuotaDelete(url, COST_WRITE_PLAYLIST, tokenProvider)
    clearReadCache()
    return res.put("deleted", true).put("playlistItemId", cleanId)
  }

  suspend fun uploadVideoFromFile(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    videoFile: File,
    title: String,
    description: String = "",
    privacyStatus: String = "private",
    mimeType: String = "video/mp4",
  ): JSONObject {
    require(videoFile.exists() && videoFile.isFile) { "Video file not found: ${videoFile.name}" }
    return uploadVideoStream(
      grantedScopes = grantedScopes,
      tokenProvider = tokenProvider,
      streamProvider = { videoFile.inputStream() },
      byteLength = videoFile.length(),
      title = title,
      description = description,
      privacyStatus = privacyStatus,
      mimeType = mimeType,
    )
  }

  suspend fun uploadVideoStream(
    grantedScopes: Set<String>,
    tokenProvider: suspend (Boolean) -> Result<String>,
    streamProvider: () -> InputStream,
    byteLength: Long,
    title: String,
    description: String = "",
    privacyStatus: String = "private",
    mimeType: String = "video/mp4",
  ): JSONObject {
    requireAnyScope(
      grantedScopes,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_UPLOAD,
      McpPresetScopeCatalog.SCOPE_YOUTUBE_MANAGE,
    )
    val cleanTitle = title.trim()
    require(cleanTitle.isNotEmpty()) { "Video title is required." }
    require(byteLength in 1L..MAX_UPLOAD_BYTES) {
      "Video size ($byteLength bytes) must be between 1 byte and ${MAX_UPLOAD_BYTES / (1024 * 1024)} MB for in-app multipart upload."
    }
    ensureQuotaAvailable(COST_VIDEO_UPLOAD)

    val normalizedPrivacy =
      privacyStatus.lowercase().takeIf { it in setOf("private", "public", "unlisted") } ?: "private"
    val metadata =
      JSONObject()
        .put(
          "snippet",
          JSONObject()
            .put("title", cleanTitle)
            .put("description", description.trim()),
        )
        .put("status", JSONObject().put("privacyStatus", normalizedPrivacy))

    val boundary = "oasis_yt_${UUID.randomUUID().toString().replace("-", "")}"
    val head =
      ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" +
        metadata.toString() +
        "\r\n--$boundary\r\nContent-Type: ${mimeType.ifBlank { "video/mp4" }}\r\n\r\n")
        .toByteArray(Charsets.UTF_8)
    val tail = "\r\n--$boundary--".toByteArray(Charsets.UTF_8)
    val videoBytes = streamProvider().use { it.readBytes() }
    val payload = head + videoBytes + tail

    val url = "${endpoints.uploadApiBase.trimEnd('/')}/videos?part=snippet,status&uploadType=multipart"
    val responseJson =
      executeRawRequestWithQuota(
        method = "POST",
        url = url,
        bodyBytes = payload,
        contentType = "multipart/related; boundary=$boundary",
        quotaCost = COST_VIDEO_UPLOAD,
        tokenProvider = tokenProvider,
      )
    clearReadCache()
    return JSONObject(responseJson)
  }

  // ==========================
  // QUOTA & CACHE INTERNALS
  // ==========================

  private suspend fun executeCachedRead(
    cacheKey: String,
    quotaCost: Int,
    url: String,
    tokenProvider: suspend (Boolean) -> Result<String>,
    bypassCache: Boolean = false,
  ): JSONObject {
    val now = System.currentTimeMillis()
    if (!bypassCache) {
      val cached = cache[cacheKey]
      if (cached != null && now - cached.cachedAtMs <= readCacheTtlMs) {
        recordCacheHit()
        return JSONObject(cached.payloadJson)
      }
    }
    ensureQuotaAvailable(quotaCost)
    val raw =
      executeRawRequestWithQuota(
        method = "GET",
        url = url,
        bodyBytes = null,
        contentType = null,
        quotaCost = quotaCost,
        tokenProvider = tokenProvider,
      )
    if (!bypassCache) {
      if (cache.size >= MAX_CACHE_ENTRIES) {
        cache.keys.firstOrNull()?.let { cache.remove(it) }
      }
      cache[cacheKey] = CachedReadEntry(now, raw)
    }
    return JSONObject(raw)
  }

  private suspend fun executeQuotaWrite(
    method: String,
    url: String,
    body: JSONObject,
    quotaCost: Int,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    ensureQuotaAvailable(quotaCost)
    val raw =
      executeRawRequestWithQuota(
        method = method,
        url = url,
        bodyBytes = body.toString().toByteArray(Charsets.UTF_8),
        contentType = "application/json; charset=UTF-8",
        quotaCost = quotaCost,
        tokenProvider = tokenProvider,
      )
    return runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrDefault(JSONObject())
  }

  private suspend fun executeQuotaDelete(
    url: String,
    quotaCost: Int,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): JSONObject {
    ensureQuotaAvailable(quotaCost)
    val raw =
      executeRawRequestWithQuota(
        method = "DELETE",
        url = url,
        bodyBytes = null,
        contentType = null,
        quotaCost = quotaCost,
        tokenProvider = tokenProvider,
      )
    return runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrDefault(JSONObject())
  }

  private suspend fun ensureQuotaAvailable(costUnits: Int) {
    quotaMutex.withLock {
      val current = loadAndRolloverQuotaLocked()
      if (current.isQuotaExhausted) {
        throw YouTubeApiException(
          message =
            "YouTube daily API quota is exhausted (${current.unitsUsedToday}/${current.dailyLimitUnits} units used today). Requests are paused until Pacific midnight reset.",
          httpStatus = 403,
          isQuotaExhausted = true,
        )
      }
      if (current.unitsUsedToday + costUnits > current.dailyLimitUnits) {
        val exhausted =
          current.copy(
            isQuotaExhausted = true,
            lastExhaustedAtEpochMs = System.currentTimeMillis(),
            lastQuotaErrorMessage =
              "Operation cost ($costUnits units) would exceed remaining daily YouTube quota (${current.remainingUnits} left).",
            updatedAtEpochMs = System.currentTimeMillis(),
          )
        quotaPersistence?.saveQuotaState(exhausted)
        throw YouTubeApiException(
          message =
            "YouTube daily quota limit reached (${current.unitsUsedToday}/${current.dailyLimitUnits} units used; operation requires $costUnits units). Blocked retry to protect quota.",
          httpStatus = 403,
          isQuotaExhausted = true,
        )
      }
    }
  }

  private suspend fun recordQuotaConsumption(costUnits: Int) {
    quotaMutex.withLock {
      val current = loadAndRolloverQuotaLocked()
      val newUsed = (current.unitsUsedToday + costUnits).coerceAtLeast(0)
      val updated =
        current.copy(
          unitsUsedToday = newUsed,
          totalCallsToday = current.totalCallsToday + 1,
          isQuotaExhausted = current.isQuotaExhausted || newUsed >= current.dailyLimitUnits,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      quotaPersistence?.saveQuotaState(updated)
    }
  }

  private suspend fun recordQuotaExhaustedError(errMessage: String) {
    quotaMutex.withLock {
      val current = loadAndRolloverQuotaLocked()
      val updated =
        current.copy(
          isQuotaExhausted = true,
          lastExhaustedAtEpochMs = System.currentTimeMillis(),
          lastQuotaErrorMessage = errMessage,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      quotaPersistence?.saveQuotaState(updated)
    }
  }

  private suspend fun recordCacheHit() {
    quotaMutex.withLock {
      val current = loadAndRolloverQuotaLocked()
      val updated =
        current.copy(
          cacheHitsToday = current.cacheHitsToday + 1,
          updatedAtEpochMs = System.currentTimeMillis(),
        )
      quotaPersistence?.saveQuotaState(updated)
    }
  }

  private suspend fun loadAndRolloverQuotaLocked(): YouTubeQuotaState {
    val todayKey = currentPacificDateKey()
    val stored = quotaPersistence?.loadQuotaState() ?: YouTubeQuotaState(quotaDayKey = todayKey)
    if (stored.quotaDayKey == todayKey) return stored
    val rolled =
      YouTubeQuotaState(
        id = stored.id,
        quotaDayKey = todayKey,
        dailyLimitUnits = stored.dailyLimitUnits.takeIf { it > 0 } ?: YouTubeQuotaState.DEFAULT_DAILY_QUOTA_UNITS,
        unitsUsedToday = 0,
        isQuotaExhausted = false,
        lastExhaustedAtEpochMs = null,
        lastQuotaErrorMessage = null,
        totalCallsToday = 0,
        cacheHitsToday = 0,
        updatedAtEpochMs = System.currentTimeMillis(),
      )
    quotaPersistence?.saveQuotaState(rolled)
    return rolled
  }

  private suspend fun executeRawRequestWithQuota(
    method: String,
    url: String,
    bodyBytes: ByteArray?,
    contentType: String?,
    quotaCost: Int,
    tokenProvider: suspend (Boolean) -> Result<String>,
  ): String =
    withContext(Dispatchers.IO) {
      val check =
        McpSecurityValidator.validateRemoteEndpoint(
          rawUrl = url,
          allowInsecureHttp = endpoints.allowLoopbackHttp,
          allowGlobalLocalDevHttp = endpoints.allowLoopbackHttp,
        )
      if (!check.isValid) throw YouTubeApiException(check.errorMessage ?: "Unsafe YouTube API URL.")

      var token =
        tokenProvider(false).getOrElse { err ->
          throw YouTubeApiException(err.message ?: "YouTube OAuth token unavailable.")
        }

      fun buildReq(tok: String): Request {
        val builder =
          Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tok")
            .header("Accept", "application/json")
        when (method) {
          "GET" -> builder.get()
          "DELETE" -> builder.delete()
          else -> {
            val bytes = bodyBytes ?: ByteArray(0)
            val media = (contentType ?: "application/json; charset=UTF-8").toMediaType()
            builder.method(method, bytes.toRequestBody(media))
          }
        }
        return builder.build()
      }

      var statusCode = 0
      var isSuccess = false
      var bodyText = ""
      okHttpClient.newCall(buildReq(token)).execute().use { resp ->
        statusCode = resp.code
        isSuccess = resp.isSuccessful
        bodyText = resp.body?.string().orEmpty()
      }

      if (statusCode == 401) {
        val refreshed = tokenProvider(true)
        if (refreshed.isSuccess) {
          token = refreshed.getOrThrow()
          okHttpClient.newCall(buildReq(token)).execute().use { resp ->
            statusCode = resp.code
            isSuccess = resp.isSuccessful
            bodyText = resp.body?.string().orEmpty()
          }
        }
      }

      if (isSuccess) {
        recordQuotaConsumption(quotaCost)
        return@withContext SensitiveDataRedactor.redact(bodyText, listOf(token))
      }

      val errInfo = parseYouTubeError(bodyText, statusCode)
      if (errInfo.second) {
        recordQuotaExhaustedError(errInfo.first)
      }
      throw YouTubeApiException(
        message = SensitiveDataRedactor.redact(errInfo.first, listOf(token)),
        httpStatus = statusCode,
        isQuotaExhausted = errInfo.second,
      )
    }

  private fun parseYouTubeError(rawBody: String, statusCode: Int): Pair<String, Boolean> {
    val errObj = runCatching { JSONObject(rawBody).optJSONObject("error") }.getOrNull()
    val apiMessage = errObj?.optString("message")?.takeIf { it.isNotBlank() }
    val reason =
      errObj
        ?.optJSONArray("errors")
        ?.optJSONObject(0)
        ?.optString("reason")
        ?.takeIf { it.isNotBlank() }

    val quotaExceeded =
      statusCode == 403 &&
        reason in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded", "userRateLimitExceeded")

    val hint =
      when {
        quotaExceeded ->
          " (YouTube API daily quota exhausted — circuit breaker tripped until Pacific midnight reset.)"
        statusCode == 403 && reason == "accessNotConfigured" ->
          " (Enable YouTube Data API v3 in Google Cloud Console.)"
        statusCode == 403 && reason == "youtubeSignupRequired" ->
          " (This Google account does not have an active YouTube channel.)"
        statusCode == 401 ->
          " (YouTube OAuth token expired or revoked.)"
        else -> ""
      }
    val msg = "YouTube API HTTP $statusCode: ${apiMessage ?: rawBody.take(220).ifBlank { "Request failed" }}$hint"
    return msg to quotaExceeded
  }

  private fun requireAnyScope(grantedScopes: Set<String>, vararg allowed: String) {
    if (allowed.any { it in grantedScopes }) return
    throw YouTubeApiException(
      message =
        "Missing required YouTube OAuth scope (${allowed.firstOrNull().orEmpty()}). Authorize this scope in MCP Mothership -> Presets.",
      httpStatus = 403,
      missingScope = allowed.firstOrNull(),
    )
  }

  private fun currentPacificDateKey(): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("America/Los_Angeles")
    return fmt.format(Date())
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  companion object {
    const val COST_LIST = 1
    const val COST_WRITE_PLAYLIST = 50
    const val COST_SEARCH_LIST = 100
    const val COST_VIDEO_UPLOAD = 1_600
    private const val MAX_CACHE_ENTRIES = 64
    private const val MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
  }
}
