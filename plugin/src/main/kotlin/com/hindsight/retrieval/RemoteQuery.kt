package com.hindsight.retrieval

import com.hindsight.store.types.*
import com.hindsight.sync.SupabaseClient
import kotlinx.serialization.json.*

/**
 * OG_SPEC §6.2 (remote fan-out) — calls Supabase's
 * `match_attempts_semantic(query_embedding, project_id_filter, ...)` RPC,
 * returns the attempt_ids + cosine scores so the Ranker can merge them with
 * local results.
 */
class RemoteQuery(
    private val client: SupabaseClient,
    private val projectId: ProjectId
) {
    /** Returns attempt_id → remote cosine score. Null map on any failure. */
    suspend fun semantic(
        queryEmbedding: FloatArray,
        threshold: Double = 0.72,
        limit: Int = 5
    ): Map<AttemptId, Double> {
        if (!client.isConfigured()) return emptyMap()
        val body = buildJsonObject {
            put("query_embedding", buildJsonArray {
                for (v in queryEmbedding) add(JsonPrimitive(v))
            })
            put("project_id_filter", projectId.value)
            put("match_count", limit)
            put("similarity_threshold", threshold)
        }
        val resp = client.rpc("match_attempts_semantic", body) ?: return emptyMap()
        val arr = (resp as? JsonArray) ?: return emptyMap()
        val out = LinkedHashMap<AttemptId, Double>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val id = (obj["id"] as? JsonPrimitive)?.content ?: continue
            val score = (obj["score"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: continue
            out[AttemptId(id)] = score
        }
        return out
    }
}
