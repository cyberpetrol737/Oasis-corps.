package com.example.data.workspace

import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.domain.model.ResolvedModelContextWindow
import kotlin.math.ceil

/**
 * Conservative, code- & JSON-aware token estimator and verified model context window catalog.
 * Never uses naive 1 char = 1 token estimation and never assumes inflated model limits.
 */
object ConservativeTokenizer {

  private const val MESSAGE_FRAMING_OVERHEAD_TOKENS = 8

  fun estimateTokens(text: String): Int {
    if (text.isEmpty()) return 0
    var tokenUnits = 0.0
    var wordLen = 0
    var spaceLen = 0

    fun flushWord() {
      if (wordLen > 0) {
        // Dense identifiers/camelCase split into ~3.3 chars per token conservatively
        tokenUnits += ceil(wordLen / 3.3)
        wordLen = 0
      }
    }

    fun flushSpace() {
      if (spaceLen > 0) {
        tokenUnits += ceil(spaceLen / 4.0)
        spaceLen = 0
      }
    }

    for (ch in text) {
      when {
        ch.isLetterOrDigit() || ch == '_' -> {
          flushSpace()
          wordLen++
        }
        ch.isWhitespace() -> {
          flushWord()
          if (ch == '\n') tokenUnits += 0.5 else spaceLen++
        }
        else -> {
          flushWord()
          flushSpace()
          // Code operators, JSON braces, quotes, punctuation tokenize tightly (~0.65 token each)
          tokenUnits += 0.65
        }
      }
    }
    flushWord()
    flushSpace()

    // Apply conservative 8% safety margin for multi-byte / BPE variance
    return ceil(tokenUnits * 1.08).toInt().coerceAtLeast(1)
  }

  fun estimateMessageTokens(msg: ProviderChatMessage): Int {
    var total = MESSAGE_FRAMING_OVERHEAD_TOKENS
    total += estimateTokens(msg.role)
    total += estimateTokens(msg.content)
    msg.toolCalls.forEach { tc ->
      total += 6 + estimateTokens(tc.name) + estimateTokens(tc.argumentsJson)
    }
    if (!msg.toolName.isNullOrBlank()) {
      total += estimateTokens(msg.toolName) + 4
    }
    return total
  }

  fun estimateToolSchemasTokens(tools: List<ProviderToolSpec>): Int {
    if (tools.isEmpty()) return 0
    return 18 + tools.sumOf { spec ->
      16 + estimateTokens(spec.name) + estimateTokens(spec.description) + estimateTokens(spec.parametersJsonSchema)
    }
  }
}

object ModelContextCatalog {

  const val CONSERVATIVE_FALLBACK_LIMIT = 32_768
  const val HYDROGEN_4_CONTEXT_LIMIT = 1_000_000

  fun resolveLimit(
    modelId: String?,
    configuredContextWindowTokens: Int?,
  ): ResolvedModelContextWindow {
    val normalized = modelId.orEmpty().trim().lowercase()
    val isHydrogen4 = normalized.contains("hydrogen") && normalized.contains("4")
    if (configuredContextWindowTokens != null && configuredContextWindowTokens > 0) {
      val clamped =
        if (isHydrogen4) minOf(configuredContextWindowTokens, HYDROGEN_4_CONTEXT_LIMIT)
        else configuredContextWindowTokens
      return ResolvedModelContextWindow(
        tokens = clamped,
        sourceLabel = if (isHydrogen4) "Hydrogen 4 strict limit (1M)" else "Configured limit",
        isExplicitOrDiscovered = true,
      )
    }

    return when {
      normalized.isEmpty() ->
        ResolvedModelContextWindow(
          tokens = CONSERVATIVE_FALLBACK_LIMIT,
          sourceLabel = "Conservative default (32K)",
          isExplicitOrDiscovered = false,
        )

      // Hydrogen 4 verified context capacity = 1,000,000 tokens
      normalized.contains("hydrogen") && normalized.contains("4") ->
        ResolvedModelContextWindow(
          tokens = HYDROGEN_4_CONTEXT_LIMIT,
          sourceLabel = "Hydrogen 4 verified limit (1M)",
          isExplicitOrDiscovered = true,
        )

      normalized.startsWith("gemini-2.5") ||
        normalized.startsWith("gemini-2.0") ||
        normalized.startsWith("gemini-1.5-pro") ||
        normalized.startsWith("gemini-1.5-flash") ->
        ResolvedModelContextWindow(
          tokens = 1_000_000,
          sourceLabel = "Gemini family spec (1M)",
          isExplicitOrDiscovered = true,
        )

      normalized.startsWith("claude-sonnet-4") ||
        normalized.startsWith("claude-opus-4") ||
        normalized.startsWith("claude-3") ->
        ResolvedModelContextWindow(
          tokens = 200_000,
          sourceLabel = "Claude family spec (200K)",
          isExplicitOrDiscovered = true,
        )

      normalized.startsWith("gpt-4.1") ->
        ResolvedModelContextWindow(
          tokens = 1_000_000,
          sourceLabel = "GPT-4.1 family spec (1M)",
          isExplicitOrDiscovered = true,
        )

      normalized.startsWith("gpt-4o") ||
        normalized.startsWith("o1") ||
        normalized.startsWith("o3") ||
        normalized.startsWith("o4") ->
        ResolvedModelContextWindow(
          tokens = 128_000,
          sourceLabel = "OpenAI family spec (128K)",
          isExplicitOrDiscovered = true,
        )

      else ->
        ResolvedModelContextWindow(
          tokens = CONSERVATIVE_FALLBACK_LIMIT,
          sourceLabel = "Conservative default (32K)",
          isExplicitOrDiscovered = false,
        )
    }
  }
}
