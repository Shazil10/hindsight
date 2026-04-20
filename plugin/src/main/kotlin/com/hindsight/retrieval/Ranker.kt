package com.hindsight.retrieval

import com.hindsight.store.types.AttemptStatus
import kotlin.math.max
import kotlin.math.pow

/**
 * OG_SPEC §6.3 — combined score for prior-attempt relevance.
 *
 * Higher is more relevant. Exact error-signature match dominates, file overlap
 * and same-task bias stack on top, semantic score adds a smaller weight, and
 * recency decays exponentially with a 30-min half-life. Status multiplier biases
 * the ranker toward failures/reverts — that's what we want to warn about.
 */
object Ranker {

    fun score(c: AttemptCandidate, ctx: QueryContext, now: Long = System.currentTimeMillis()): Double {
        var s = 0.0

        if (ctx.errorSig != null && ctx.errorSig in c.errorSigs) s += 5.0

        val currentSet = ctx.currentFiles.toSet()
        val overlap = c.paths.intersect(currentSet).size
        s += 3.0 * overlap.coerceAtMost(3)

        c.semanticScore?.let { s += 2.0 * it }

        if (ctx.currentTaskId != null && c.taskId == ctx.currentTaskId) s += 1.0

        val refTs = c.endedAt ?: c.startedAt
        val ageMin = max(0.0, (now - refTs) / 60_000.0)
        s *= 0.5.pow(ageMin / 30.0) + 0.3   // floor at 0.3 so old-but-identical hits don't vanish

        s *= when (c.status) {
            AttemptStatus.REVERTED, AttemptStatus.FAILED -> 1.0
            AttemptStatus.ABANDONED -> 0.7
            AttemptStatus.ACCEPTED, AttemptStatus.SUPERSEDED -> 0.4
            AttemptStatus.IN_PROGRESS -> 0.2
        }

        return s
    }

    fun rank(
        candidates: List<AttemptCandidate>,
        ctx: QueryContext,
        threshold: Double = 0.70,
        max: Int = 3,
        now: Long = System.currentTimeMillis()
    ): List<RankedAttempt> =
        candidates
            .map { RankedAttempt(it, score(it, ctx, now)) }
            .sortedByDescending { it.score }
            .filter { it.score >= threshold }
            .take(max)
}
