package com.hindsight.retrieval

import com.hindsight.store.repositories.AttemptRepository
import com.hindsight.store.types.EmbeddingState

/**
 * OG_SPEC §6.2 (local semantic) — cosine similarity over all READY embeddings
 * loaded into memory. Per spec §7.4 "no stupid fallbacks": attempts without a
 * READY embedding are excluded — never scored with a zero vector.
 */
class SemanticQuery(private val attempts: AttemptRepository) {

    fun run(
        queryEmbedding: FloatArray,
        threshold: Double = 0.72,
        limit: Int = 50
    ): Map<com.hindsight.store.types.AttemptId, Double> {
        val ready = attempts.listByEmbeddingState(EmbeddingState.READY, limit = 10_000)
        val out = LinkedHashMap<com.hindsight.store.types.AttemptId, Double>()
        for (a in ready) {
            val emb = a.summaryEmbedding ?: continue
            val score = Cosine.cosine(queryEmbedding, emb).toDouble()
            if (score >= threshold) out[a.id] = score
        }
        return out.entries
            .sortedByDescending { it.value }
            .take(limit)
            .associate { it.toPair() }
    }
}
