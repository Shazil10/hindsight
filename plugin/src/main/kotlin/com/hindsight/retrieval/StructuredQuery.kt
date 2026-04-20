package com.hindsight.retrieval

import com.hindsight.store.repositories.AttemptRepository
import com.hindsight.store.repositories.FileTouchRepository
import com.hindsight.store.repositories.OutcomeRepository

/**
 * OG_SPEC §6.2 — local structured retrieval.
 *
 * Collects candidate attempts from three overlapping sources (file path,
 * error signature, same task) and merges them into a single deduplicated list
 * with enriched `paths` + `errorSigs` sets. No ranking here — the Ranker does that.
 */
class StructuredQuery(
    private val attempts: AttemptRepository,
    private val fileTouches: FileTouchRepository,
    private val outcomes: OutcomeRepository
) {
    fun run(ctx: QueryContext, limit: Int = 50): List<AttemptCandidate> {
        val acc = LinkedHashMap<com.hindsight.store.types.AttemptId, AttemptCandidate>()

        for (path in ctx.currentFiles) {
            for (t in fileTouches.listByPath(path, limit)) {
                if (t.attemptId in ctx.excludeAttemptIds) continue
                val cand = acc[t.attemptId] ?: attempts.getById(t.attemptId)?.let { AttemptCandidate.of(it) } ?: continue
                acc[t.attemptId] = cand.copy(paths = cand.paths + t.path)
            }
        }

        if (ctx.errorSig != null) {
            for (o in outcomes.listByErrorSig(ctx.errorSig, limit)) {
                if (o.attemptId in ctx.excludeAttemptIds) continue
                val sig = o.errorSig ?: continue
                val cand = acc[o.attemptId] ?: attempts.getById(o.attemptId)?.let { AttemptCandidate.of(it) } ?: continue
                acc[o.attemptId] = cand.copy(errorSigs = cand.errorSigs + sig)
            }
        }

        if (ctx.currentTaskId != null) {
            for (a in attempts.listByTask(ctx.currentTaskId)) {
                if (a.id in ctx.excludeAttemptIds) continue
                acc.putIfAbsent(a.id, AttemptCandidate.of(a))
            }
        }

        return acc.values.take(limit)
    }
}
