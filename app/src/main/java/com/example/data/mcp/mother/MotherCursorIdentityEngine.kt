package com.example.data.mcp.mother

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.domain.model.MotherAgentIdentity
import com.example.domain.model.MotherColorSource
import com.example.domain.model.MotherCursorShape
import com.example.domain.model.MotherCursorState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Resolves accessible, distinct visual identities for Mother AI agents.
 *
 * - Extracts representative average RGB color from an actual avatar bitmap/bytes when available.
 * - Falls back to deterministic identity-seeded color computed from
 *   agentId + displayName + providerName + modelName (never modelName alone)
 *   so duplicate instances of the exact same model stay visually distinct.
 * - Adjusts color contrast against active Black / White / AMOLED theme canvases (>= 3.0:1).
 * - Assigns accessible non-color cursor shapes & badges + collision-aware label offsets.
 */
object MotherCursorIdentityEngine {

  private const val MIN_UI_GRAPHIC_CONTRAST = 3.2

  fun extractAverageColorFromBytes(bytes: ByteArray?): Int? {
    if (bytes == null || bytes.isEmpty()) return null
    return runCatching {
      val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
      val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
      extractAverageColorFromBitmap(bmp)
    }.getOrNull()
  }

  fun extractAverageColorFromBitmap(bitmap: Bitmap?): Int? {
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
    val width = bitmap.width
    val height = bitmap.height
    val stepX = max(1, width / 24)
    val stepY = max(1, height / 24)

    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    var totalWeight = 0.0

    var fallbackR = 0.0
    var fallbackG = 0.0
    var fallbackB = 0.0
    var fallbackWeight = 0.0

    var y = 0
    while (y < height) {
      var x = 0
      while (x < width) {
        val px = bitmap.getPixel(x, y)
        val alpha = (px ushr 24) and 0xFF
        if (alpha >= 48) {
          val r = (px ushr 16) and 0xFF
          val g = (px ushr 8) and 0xFF
          val b = px and 0xFF
          val w = alpha / 255.0

          fallbackR += r * w
          fallbackG += g * w
          fallbackB += b * w
          fallbackWeight += w

          // Skip pure/near-white or pure/near-black neutral margins when richer chroma pixels exist
          val maxC = max(r, max(g, b))
          val minC = min(r, min(g, b))
          val chroma = maxC - minC
          if (chroma >= 12 || (maxC in 28..228)) {
            sumR += r * w
            sumG += g * w
            sumB += b * w
            totalWeight += w
          }
        }
        x += stepX
      }
      y += stepY
    }

    val chosenWeight = if (totalWeight > 0.0) totalWeight else fallbackWeight
    if (chosenWeight <= 0.0) return null
    val avgR = ((if (totalWeight > 0.0) sumR else fallbackR) / chosenWeight).roundToInt().coerceIn(0, 255)
    val avgG = ((if (totalWeight > 0.0) sumG else fallbackG) / chosenWeight).roundToInt().coerceIn(0, 255)
    val avgB = ((if (totalWeight > 0.0) sumB else fallbackB) / chosenWeight).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
  }

  /**
   * Computes a deterministic color from the full agent identity seed:
   * agentId + displayName + providerName + modelName.
   * Never keyed on modelName alone, guaranteeing two agents running the same model get distinct colors.
   */
  fun computeDeterministicFallbackColor(
    agentId: String,
    displayName: String,
    providerName: String,
    modelName: String,
  ): Int {
    val compositeSeed =
      "${agentId.trim()}|${displayName.trim()}|${providerName.trim()}|${modelName.trim()}"
    var hash = 2166136261uL
    for (ch in compositeSeed) {
      hash = hash xor ch.code.toULong()
      hash *= 16777619uL
    }
    // Mix avalanche
    hash = hash xor (hash shr 33)
    hash *= 0xff51afd7ed558ccdUL
    hash = hash xor (hash shr 33)

    val hue = ((hash % 3600uL).toFloat() / 10f)
    val sat = 0.64f + (((hash shr 12) % 16uL).toFloat() / 100f)
    val lit = 0.50f + (((hash shr 20) % 12uL).toFloat() / 100f)
    return hslToArgb(hue, sat.coerceIn(0.60f, 0.80f), lit.coerceIn(0.46f, 0.62f))
  }

  fun contrastRatio(argb1: Long, argb2: Long): Double {
    val l1 = relativeLuminance(argb1)
    val l2 = relativeLuminance(argb2)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
  }

  fun adjustColorForThemeContrast(
    rawColorArgb: Long,
    themeCanvasArgb: Long,
    minContrast: Double = MIN_UI_GRAPHIC_CONTRAST,
  ): Long {
    if (contrastRatio(rawColorArgb, themeCanvasArgb) >= minContrast) {
      return rawColorArgb or 0xFF000000L
    }
    val hsl = argbToHsl(rawColorArgb.toInt())
    val bgLum = relativeLuminance(themeCanvasArgb)
    val lighten = bgLum < 0.5
    var candidateL = hsl[2]
    val h = hsl[0]
    val s = max(hsl[1], 0.45f)

    for (step in 1..20) {
      candidateL =
        if (lighten) {
          (hsl[2] + (1f - hsl[2]) * (step / 20f)).coerceIn(0f, 0.94f)
        } else {
          (hsl[2] * (1f - step / 20f)).coerceIn(0.08f, 1f)
        }
      val candidateArgb = hslToArgb(h, s, candidateL).toLong() and 0xFFFFFFFFL
      if (contrastRatio(candidateArgb, themeCanvasArgb) >= minContrast) {
        return candidateArgb
      }
    }
    return if (lighten) 0xFFE8EAEDL else 0xFF1F2937L
  }

  fun resolveIdentity(
    agentId: String,
    displayName: String,
    modelName: String,
    providerName: String,
    providerId: String? = null,
    configId: String? = null,
    teamMemberId: String? = null,
    role: String? = null,
    avatarBitmap: Bitmap? = null,
    avatarBytes: ByteArray? = null,
    avatarSourceLabel: String? = null,
    preservedColorArgb: Long? = null,
    themeCanvasArgb: Long = 0xFF0B0B0DL,
    agentOrdinal: Int = 0,
  ): MotherAgentIdentity {
    val cleanId = agentId.trim().ifBlank { "agent_default" }
    val cleanDisplay = displayName.trim().ifBlank { cleanId }
    val cleanModel = modelName.trim().ifBlank { "Configured Model" }
    val cleanProvider = providerName.trim().ifBlank { "Oasis Provider" }

    val extractedAvatarColor =
      avatarBitmap?.let { extractAverageColorFromBitmap(it) }
        ?: extractAverageColorFromBytes(avatarBytes)

    val (rawColor, source) =
      when {
        extractedAvatarColor != null ->
          (extractedAvatarColor.toLong() and 0xFFFFFFFFL) to MotherColorSource.AVATAR_BITMAP
        preservedColorArgb != null ->
          (preservedColorArgb or 0xFF000000L) to MotherColorSource.DETERMINISTIC_FALLBACK
        else -> {
          val fallback =
            computeDeterministicFallbackColor(
              agentId = cleanId,
              displayName = cleanDisplay,
              providerName = cleanProvider,
              modelName = cleanModel,
            )
          (fallback.toLong() and 0xFFFFFFFFL) to MotherColorSource.DETERMINISTIC_FALLBACK
        }
      }

    val adjusted = adjustColorForThemeContrast(rawColor, themeCanvasArgb)
    val shapeIndex = abs((cleanId.hashCode() xor agentOrdinal) % MotherCursorShape.entries.size)
    val shape = MotherCursorShape.entries[shapeIndex]
    val badge = buildShortBadge(cleanDisplay, agentOrdinal)

    return MotherAgentIdentity(
      agentId = cleanId,
      displayName = cleanDisplay,
      modelName = cleanModel,
      providerName = cleanProvider,
      providerId = providerId,
      configId = configId,
      teamMemberId = teamMemberId,
      role = role,
      assignedColorArgb = rawColor,
      contrastAdjustedColorArgb = adjusted,
      accessibleShape = shape,
      shortBadge = badge,
      colorSource = source,
      avatarSourceLabel = avatarSourceLabel,
    )
  }

  /**
   * Computes non-overlapping label offsets for concurrent cursors so stacked labels remain legible
   * without obscuring the pointer target tip.
   */
  fun computeCollisionAwareOffsets(
    cursors: List<MotherCursorState>,
    labelWidthPx: Float = 220f,
    labelHeightPx: Float = 44f,
  ): List<MotherCursorState> {
    if (cursors.size <= 1) return cursors
    val placedBoxes = mutableListOf<FloatArray>() // [left, top, right, bottom]
    return cursors.map { cursor ->
      val candidates =
        listOf(
          14f to 14f,
          14f to -(labelHeightPx + 10f),
          -(labelWidthPx + 12f) to 14f,
          -(labelWidthPx + 12f) to -(labelHeightPx + 10f),
          14f to (labelHeightPx + 22f),
          14f to -(labelHeightPx * 2f + 14f),
        )
      var chosen = candidates.first()
      for ((dx, dy) in candidates) {
        val left = cursor.x + dx
        val top = cursor.y + dy
        val right = left + labelWidthPx
        val bottom = top + labelHeightPx
        val overlaps =
          placedBoxes.any { box ->
            left < box[2] && right > box[0] && top < box[3] && bottom > box[1]
          }
        if (!overlaps) {
          chosen = dx to dy
          break
        }
      }
      val finalLeft = cursor.x + chosen.first
      val finalTop = cursor.y + chosen.second
      placedBoxes += floatArrayOf(finalLeft, finalTop, finalLeft + labelWidthPx, finalTop + labelHeightPx)
      cursor.copy(labelOffsetX = chosen.first, labelOffsetY = chosen.second)
    }
  }

  private fun buildShortBadge(displayName: String, ordinal: Int): String {
    val words =
      displayName.trim()
        .split(Regex("""[\s_\-]+"""))
        .filter { it.isNotEmpty() }
    val letters =
      when {
        words.size >= 2 -> "${words[0].first()}${words[1].first()}"
        words.size == 1 && words[0].length >= 2 -> words[0].take(2)
        words.size == 1 -> "${words[0].first()}${(ordinal + 1)}"
        else -> "A${ordinal + 1}"
      }
    return letters.uppercase(Locale.US)
  }

  private fun relativeLuminance(argb: Long): Double {
    val r = ((argb shr 16) and 0xFF) / 255.0
    val g = ((argb shr 8) and 0xFF) / 255.0
    val b = (argb and 0xFF) / 255.0
    fun linearize(c: Double): Double =
      if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    return 0.2126 * linearize(r) + 0.7152 * linearize(g) + 0.0722 * linearize(b)
  }

  private fun argbToHsl(argb: Int): FloatArray {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = max(r, max(g, b))
    val min = min(r, min(g, b))
    val d = max - min
    val l = (max + min) / 2f
    val s = if (d == 0f) 0f else d / (1f - abs(2f * l - 1f))
    val h =
      when {
        d == 0f -> 0f
        max == r -> 60f * (((g - b) / d) % 6f)
        max == g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
      }
    return floatArrayOf((h + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
  }

  private fun hslToArgb(h: Float, s: Float, l: Float): Int {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = l - c / 2f
    val (rf, gf, bf) =
      when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
      }
    val r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
  }
}
