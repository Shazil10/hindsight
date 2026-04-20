package com.hindsight.retrieval

import com.hindsight.store.types.*

/** Input to retrieval — per OG_SPEC §6.1. */
data class QueryContext(
    val projectId: ProjectId,
    val promptText: String? = null,
    val currentFiles: List<String> = emptyList(),
    val errorSig: String? = null,
    val currentTaskId: TaskId? = null,
    val excludeAttemptIds: Set<AttemptId> = emptySet()
)

/**
 * Internal candidate shape used across structured / semantic / remote sources,
 * before ranking.
 */
data class AttemptCandidate(
    val id: AttemptId,
    val taskId: TaskId,
    val actorType: ActorType,
    val actorName: String,
    val status: AttemptStatus,
    val summary: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val paths: Set<String> = emptySet(),
    val errorSigs: Set<String> = emptySet(),
    val semanticScore: Double? = null
) {
    companion object {
        fun of(a: Attempt): AttemptCandidate = AttemptCandidate(
            id = a.id,
            taskId = a.taskId,
            actorType = a.actorType,
            actorName = a.actorName,
            status = a.status,
            summary = a.summary,
            startedAt = a.startedAt,
            endedAt = a.endedAt
        )
    }
}

/** Ranker output. */
data class RankedAttempt(val candidate: AttemptCandidate, val score: Double)

/**
 * Public contract shape — matches the MCP `hindsight_query_similar` response
 * (OG_SPEC §8.4). `score` is the combined ranker score.
 */
data class SimilarAttempt(
    val attemptId: AttemptId,
    val status: AttemptStatus,
    val actorName: String,
    val summary: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val paths: List<String>,
    val errorSigs: List<String>,
    val score: Double
) {
    companion object {
        fun from(ranked: RankedAttempt): SimilarAttempt = SimilarAttempt(
            attemptId = ranked.candidate.id,
            status = ranked.candidate.status,
            actorName = ranked.candidate.actorName,
            summary = ranked.candidate.summary,
            startedAt = ranked.candidate.startedAt,
            endedAt = ranked.candidate.endedAt,
            paths = ranked.candidate.paths.toList(),
            errorSigs = ranked.candidate.errorSigs.toList(),
            score = ranked.score
        )
    }
}
