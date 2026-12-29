package com.olchat.app.domain.prompt

/** Simple, predictable token estimate: one token per four characters. */
object TokenEstimator {
    fun estimate(text: String): Int = if (text.isEmpty()) 0 else (text.length + 3) / 4
}

data class BudgetMessage(val id: String, val tokens: Int)

data class ContextPlan(
    val limit: Int,
    val threshold: Int,
    val systemTokens: Int,
    /** Tokens of history that stay in the prompt after summarizing. */
    val historyTokens: Int,
    /** Projected total (system + kept history + reserved reply) after any summarization. */
    val totalTokens: Int,
    /** How many of the oldest not-yet-summarized messages should be folded into the rolling summary. */
    val summarizeCount: Int,
    val keepCount: Int,
    val needsSummary: Boolean,
    /** True when even after summarizing the prompt is close to the limit. */
    val nearLimit: Boolean,
)

/**
 * Summarization trigger logic (sections 6.1 and 16):
 * - history is oldest-first and excludes messages already covered by the rolling summary;
 * - nothing happens until the projected prompt exceeds [thresholdFraction] of the context limit;
 * - then the oldest messages are folded in until usage drops under [targetFraction], always keeping the newest [minRecentKeep].
 */
object ContextBudget {
    const val THRESHOLD_FRACTION = 0.70f
    const val TARGET_FRACTION = 0.55f
    const val WARNING_FRACTION = 0.85f
    const val MIN_RECENT_KEEP = 4

    fun plan(
        systemTokens: Int,
        historyOldestFirst: List<BudgetMessage>,
        reserveTokens: Int,
        contextLimit: Int,
        thresholdFraction: Float = THRESHOLD_FRACTION,
        targetFraction: Float = TARGET_FRACTION,
        minRecentKeep: Int = MIN_RECENT_KEEP,
    ): ContextPlan {
        val limit = contextLimit.coerceAtLeast(512)
        val threshold = (limit * thresholdFraction).toInt()
        val target = (limit * targetFraction).toInt()
        val warning = (limit * WARNING_FRACTION).toInt()
        val historyTotal = historyOldestFirst.sumOf { it.tokens }
        var total = systemTokens + historyTotal + reserveTokens
        if (total <= threshold) {
            return ContextPlan(limit, threshold, systemTokens, historyTotal, total, 0, historyOldestFirst.size, false, total > warning)
        }
        var summarize = 0
        var kept = historyTotal
        val maxSummarize = (historyOldestFirst.size - minRecentKeep).coerceAtLeast(0)
        while (total > target && summarize < maxSummarize) {
            kept -= historyOldestFirst[summarize].tokens
            summarize++
            total = systemTokens + kept + reserveTokens
        }
        return ContextPlan(limit, threshold, systemTokens, kept, total, summarize, historyOldestFirst.size - summarize, summarize > 0, total > warning)
    }
}
