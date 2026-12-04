package com.example.data.providers

import com.example.domain.model.AggregatedUsageSummary
import com.example.domain.model.AiRequestHistoryRecord
import com.example.domain.model.BudgetAlertStatus
import com.example.domain.model.CostEstimationSource
import com.example.domain.model.ProviderModel
import com.example.domain.model.ProviderUsageMetadata
import com.example.domain.model.RequestExecutionStatus
import com.example.domain.model.RoutingPolicyConfig
import com.example.domain.model.TokenUsageRecord
import com.example.domain.model.UsageBreakdownRow
import com.example.domain.model.UsageSource
import java.util.Locale

/**
 * Computes transparent token usage and rate-based estimated cost summaries.
 * Strictly distinguishes provider-reported ACTUAL counts, character-based ESTIMATED counts,
 * and UNAVAILABLE counts. Never fabricates token counts or provider billing charges.
 */
object UsageTrackingService {

  fun buildTokenUsageRecord(
    model: ProviderModel?,
    providerUsage: ProviderUsageMetadata?,
    promptCharsEstimate: Int,
    completionCharsEstimate: Int,
    requestSucceeded: Boolean,
  ): TokenUsageRecord {
    val (inputTok, outputTok, totalTok, cachedTok, source) =
      if (providerUsage != null && providerUsage.hasAnyCount) {
        val inCount = providerUsage.inputTokens
        val outCount = providerUsage.outputTokens
        val totCount =
          providerUsage.totalTokens
            ?: if (inCount != null || outCount != null) (inCount ?: 0) + (outCount ?: 0) else null
        UsageTuple(inCount, outCount, totCount, providerUsage.cachedTokens, UsageSource.ACTUAL_REPORTED)
      } else if (requestSucceeded && (promptCharsEstimate > 0 || completionCharsEstimate > 0)) {
        val estIn = ((promptCharsEstimate.coerceAtLeast(1) + 3) / 4)
        val estOut = ((completionCharsEstimate.coerceAtLeast(0) + 3) / 4)
        UsageTuple(estIn, estOut, estIn + estOut, null, UsageSource.ESTIMATED)
      } else {
        UsageTuple(null, null, null, null, UsageSource.UNAVAILABLE)
      }

    val inRate = model?.inputCostPer1MTokensUsd
    val outRate = model?.outputCostPer1MTokensUsd
    val hasConfiguredRate = (inRate != null && inRate >= 0.0) || (outRate != null && outRate >= 0.0)

    val (estimatedCostUsd, costSource) =
      if (hasConfiguredRate && source != UsageSource.UNAVAILABLE) {
        val effectiveInput =
          inputTok?.toDouble()
            ?: if (outputTok == null && totalTok != null) totalTok.toDouble() * 0.7 else 0.0
        val effectiveOutput =
          outputTok?.toDouble()
            ?: if (inputTok == null && totalTok != null) totalTok.toDouble() * 0.3 else 0.0
        val cost =
          (effectiveInput / 1_000_000.0) * (inRate ?: 0.0) +
            (effectiveOutput / 1_000_000.0) * (outRate ?: 0.0)
        cost to CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES
      } else {
        null to CostEstimationSource.UNAVAILABLE
      }

    return TokenUsageRecord(
      inputTokens = inputTok,
      outputTokens = outputTok,
      totalTokens = totalTok,
      cachedTokens = cachedTok,
      usageSource = source,
      estimatedCostUsd = estimatedCostUsd,
      costSource = costSource,
    )
  }

  fun aggregateUsage(
    history: List<AiRequestHistoryRecord>,
    policy: RoutingPolicyConfig,
    projectIdFilter: String? = null,
  ): AggregatedUsageSummary {
    val filtered =
      if (projectIdFilter.isNullOrBlank()) history
      else history.filter { it.projectId == projectIdFilter }

    var succeeded = 0
    var failed = 0
    var fallback = 0
    var actualTokensTotal = 0L
    var estimatedTokensTotal = 0L
    var unavailableUsageCount = 0
    var estimatedTotalCost = 0.0
    var costAvailableCount = 0
    var costUnavailableCount = 0

    filtered.forEach { rec ->
      when (rec.status) {
        RequestExecutionStatus.SUCCEEDED -> succeeded++
        RequestExecutionStatus.FAILED,
        RequestExecutionStatus.CANCELLED -> failed++
      }
      if (rec.fallbackOccurred) fallback++

      val totalForRec =
        rec.totalTokens?.toLong()
          ?: if (rec.inputTokens != null || rec.outputTokens != null) {
            ((rec.inputTokens ?: 0) + (rec.outputTokens ?: 0)).toLong()
          } else null

      when (rec.usageSource) {
        UsageSource.ACTUAL_REPORTED -> actualTokensTotal += (totalForRec ?: 0L)
        UsageSource.ESTIMATED -> estimatedTokensTotal += (totalForRec ?: 0L)
        UsageSource.UNAVAILABLE -> unavailableUsageCount++
      }

      val cost = rec.estimatedCostUsd
      if (cost != null && rec.costSource == CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES) {
        estimatedTotalCost += cost
        costAvailableCount++
      } else {
        costUnavailableCount++
      }
    }

    val combinedTokens = actualTokensTotal + estimatedTokensTotal
    val resolvedCost = if (costAvailableCount > 0) estimatedTotalCost else null

    val tokenWarning =
      policy.tokenWarningThreshold?.let { threshold ->
        if (threshold > 0 && combinedTokens >= threshold) {
          "Combined reported/estimated tokens (${formatCount(combinedTokens)}) reached threshold (${formatCount(threshold)})."
        } else null
      }
    val costWarning =
      policy.estimatedSpendWarningUsd?.let { threshold ->
        if (threshold > 0.0 && resolvedCost != null && resolvedCost >= threshold) {
          String.format(
            Locale.US,
            "Estimated spend ($%.4f from configured rates) reached warning threshold ($%.2f).",
            resolvedCost,
            threshold,
          )
        } else null
      }

    return AggregatedUsageSummary(
      totalRequests = filtered.size,
      succeededRequests = succeeded,
      failedRequests = failed,
      fallbackRequests = fallback,
      actualTokensTotal = actualTokensTotal,
      estimatedTokensTotal = estimatedTokensTotal,
      combinedReportedOrEstimatedTokens = combinedTokens,
      unavailableUsageCount = unavailableUsageCount,
      estimatedTotalCostUsd = resolvedCost,
      costAvailableCount = costAvailableCount,
      costUnavailableCount = costUnavailableCount,
      byProvider =
        buildBreakdown(filtered, keySelector = { it.providerId }, labelSelector = { it.providerName }),
      byModel =
        buildBreakdown(
          filtered,
          keySelector = { "${it.configId}::${it.modelId}" },
          labelSelector = { it.modelId },
          secondarySelector = { it.providerName },
        ),
      byProject =
        buildBreakdown(
          filtered.filter { !it.projectId.isNullOrBlank() },
          keySelector = { it.projectId.orEmpty() },
          labelSelector = { it.projectName?.takeIf { n -> n.isNotBlank() } ?: it.projectId.orEmpty() },
        ),
      budgetAlert =
        BudgetAlertStatus(
          hasTokenWarning = tokenWarning != null,
          tokenWarningMessage = tokenWarning,
          hasCostWarning = costWarning != null,
          costWarningMessage = costWarning,
        ),
    )
  }

  private fun buildBreakdown(
    records: List<AiRequestHistoryRecord>,
    keySelector: (AiRequestHistoryRecord) -> String,
    labelSelector: (AiRequestHistoryRecord) -> String,
    secondarySelector: (AiRequestHistoryRecord) -> String = { "" },
  ): List<UsageBreakdownRow> {
    return records
      .groupBy(keySelector)
      .map { (key, group) ->
        var actual = 0L
        var estimated = 0L
        var unavailable = 0
        var costSum = 0.0
        var hasRate = false
        var missingRate = false

        group.forEach { rec ->
          val total =
            rec.totalTokens?.toLong()
              ?: if (rec.inputTokens != null || rec.outputTokens != null) {
                ((rec.inputTokens ?: 0) + (rec.outputTokens ?: 0)).toLong()
              } else null
          when (rec.usageSource) {
            UsageSource.ACTUAL_REPORTED -> actual += (total ?: 0L)
            UsageSource.ESTIMATED -> estimated += (total ?: 0L)
            UsageSource.UNAVAILABLE -> unavailable++
          }
          val cost = rec.estimatedCostUsd
          if (cost != null && rec.costSource == CostEstimationSource.ESTIMATED_FROM_CONFIGURED_RATES) {
            costSum += cost
            hasRate = true
          } else {
            missingRate = true
          }
        }

        val first = group.first()
        UsageBreakdownRow(
          id = key,
          label = labelSelector(first),
          secondaryLabel = secondarySelector(first),
          requestCount = group.size,
          successCount = group.count { it.status == RequestExecutionStatus.SUCCEEDED },
          failureCount = group.count { it.status != RequestExecutionStatus.SUCCEEDED },
          actualTokens = actual,
          estimatedTokens = estimated,
          unavailableUsageCount = unavailable,
          estimatedCostUsd = if (hasRate) costSum else null,
          hasPartialRates = hasRate && missingRate,
        )
      }
      .sortedByDescending { it.actualTokens + it.estimatedTokens }
  }

  fun formatCount(value: Long): String = String.format(Locale.US, "%,d", value)

  fun formatUsd(value: Double?): String =
    if (value == null) "N/A"
    else if (value > 0.0 && value < 0.0001) String.format(Locale.US, "$%.6f", value)
    else String.format(Locale.US, "$%.4f", value)

  private data class UsageTuple(
    val inputTokens: Int?,
    val outputTokens: Int?,
    val totalTokens: Int?,
    val cachedTokens: Int?,
    val source: UsageSource,
  )
}
