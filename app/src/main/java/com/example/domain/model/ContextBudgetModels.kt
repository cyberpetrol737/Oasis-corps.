package com.example.domain.model

enum class TokenCountSource(val label: String) {
  EXACT_PROVIDER("Exact (Provider)"),
  ESTIMATED("Estimated"),
}

data class ResolvedModelContextWindow(
  val tokens: Int,
  val sourceLabel: String,
  val isExplicitOrDiscovered: Boolean,
)

enum class ContextCompressionStage(val label: String) {
  NONE("Uncompressed"),
  OLDER_HISTORY_SUMMARIZED("Older Turns Summarized"),
  FILE_CONTENTS_CLIPPED("Large Files Clipped"),
  SKILLS_COMPRESSED("Skills Condensed for Budget"),
  TOOL_OUTPUTS_COMPRESSED("Older Tool Outputs Trimmed"),
  MINIMAL_HISTORY_ONLY("Strict Budget Compression"),
  BLOCKED_EXCEEDS_LIMIT("Blocked: Over Context Limit"),
}

data class ContextBudgetBreakdown(
  val modelId: String,
  val modelDisplayName: String,
  val modelContextLimit: Int,
  val contextLimitSourceLabel: String,
  val tokenCountSource: TokenCountSource = TokenCountSource.ESTIMATED,
  val systemInstructionsTokens: Int = 0,
  val projectInstructionsTokens: Int = 0,
  val fileTreeTokens: Int = 0,
  val attachedAndSourceFilesTokens: Int = 0,
  val skillsTokens: Int = 0,
  val activeSkillSlugs: List<String> = emptyList(),
  val toolSchemasTokens: Int = 0,
  val toolResultsTokens: Int = 0,
  val summaryTokens: Int = 0,
  val recentConversationTokens: Int = 0,
  val providerOverheadTokens: Int = 0,
  val reservedOutputTokens: Int = 0,
  val safetyBufferTokens: Int = 0,
  val totalInputTokens: Int = 0,
  val totalRequiredTokens: Int = 0,
  val remainingTokens: Int = 0,
  val utilizationFraction: Float = 0f,
  val exceedsLimit: Boolean = false,
  val compressionApplied: Boolean = false,
  val compressionSummary: String? = null,
  val compressedStages: List<ContextCompressionStage> = emptyList(),
  val excludedSecretPathsCount: Int = 0,
  val includedFilePaths: List<String> = emptyList(),
  val summarizedOlderTurnCount: Int = 0,
) {
  val formattedLimit: String
    get() = formatCompactTokenCount(modelContextLimit)

  val formattedInput: String
    get() = formatCompactTokenCount(totalInputTokens)

  val formattedReserved: String
    get() = formatCompactTokenCount(reservedOutputTokens)

  val formattedRemaining: String
    get() = formatCompactTokenCount(remainingTokens)

  companion object {
    fun formatCompactTokenCount(tokens: Int): String =
      when {
        tokens >= 1_000_000 ->
          if (tokens % 1_000_000 == 0) "${tokens / 1_000_000}M"
          else String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0)
        tokens >= 1_000 ->
          if (tokens % 1_000 == 0) "${tokens / 1_000}K"
          else String.format(java.util.Locale.US, "%.1fK", tokens / 1_000.0)
        else -> tokens.toString()
      }
  }
}
