package com.hindsight.warn

import com.hindsight.config.HindsightSettings
import com.hindsight.events.EventBus
import com.hindsight.retrieval.*
import com.hindsight.store.types.*
import com.hindsight.summarize.OpenAIClient
import com.intellij.openapi.project.Project
import kotlinx.coroutines.*

// Extracted to reduce WarningManager constructor noise.

/**
 * OG_SPEC §5.1 trigger 2 — on `agent_apply` events, query for similar prior
 * attempts; if any pass the ranker threshold, show the warning balloon.
 *
 * The *primary* trigger — spec §5.1 trigger 3 — lives in the MCP server's
 * `hindsight_record_intent` handler (Stage 5), where retrieval results flow
 * back to the agent as tool output. This listener is the post-hoc backup.
 */
class WarningManager(
    private val project: Project,
    private val scope: CoroutineScope,
    private val projectId: ProjectId,
    private val structuredQuery: StructuredQuery,
    private val semanticQuery: SemanticQuery,
    private val remoteQuery: RemoteQuery,
    private val openAI: OpenAIClient,
    private val dedup: WarningDedup = WarningDedup()
) : EventBus.Listener {

    override fun onEvent(event: Event) {
        if (event.kind != EventKind.AGENT_APPLY) return
        scope.launch { process(event) }
    }

    private suspend fun process(event: Event) {
        val payload = runCatching {
            HindsightJson.decode<EventPayload>(event.payloadJson)
        }.getOrNull() as? EventPayload.AgentApply ?: return

        val state = HindsightSettings.getInstance().state
        val ctx = QueryContext(
            projectId = projectId,
            promptText = payload.prompt,
            currentFiles = payload.files.map { it.path },
            errorSig = null,
            currentTaskId = event.taskId,
            excludeAttemptIds = event.attemptId?.let { setOf(it) } ?: emptySet()
        )

        val ranked = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
            retrieveAndRank(ctx, state)
        } ?: return
        if (ranked.isEmpty()) return
        if (!dedup.shouldShow(event.taskId, ranked)) return

        withContext(Dispatchers.Default) {
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                WarningBalloon.show(project, ranked)
            }
        }
    }

    private suspend fun retrieveAndRank(
        ctx: QueryContext,
        state: HindsightSettings.State
    ): List<RankedAttempt> = coroutineScope {
        // Three parallel sub-queries — all fire, none is a fallback (spec §6.2).
        val structuredJob = async { structuredQuery.run(ctx) }
        val queryEmbeddingJob = async {
            ctx.promptText?.takeIf { it.isNotBlank() }?.let { openAI.embed(it) }
        }
        val queryEmbedding = queryEmbeddingJob.await()
        val semanticJob = async {
            if (queryEmbedding == null) emptyMap()
            else semanticQuery.run(queryEmbedding, threshold = state.semanticThreshold)
        }
        val remoteJob = async {
            if (!state.syncEnabled || queryEmbedding == null) emptyMap()
            else remoteQuery.semantic(queryEmbedding, threshold = state.semanticThreshold)
        }

        val structured = structuredJob.await()
        val semantic = semanticJob.await()
        val remote = remoteJob.await()

        // Merge: prefer local semantic score for candidates present locally,
        // fall back to remote for cross-user hits we haven't cached yet.
        val semanticMerged = (remote + semantic)  // semantic wins on overlap (later put)
        val enriched = structured.map { c ->
            semanticMerged[c.id]?.let { c.copy(semanticScore = it) } ?: c
        }
        Ranker.rank(enriched, ctx, threshold = state.warnThreshold, max = 3)
    }

    companion object { private const val QUERY_TIMEOUT_MS: Long = 2_000L }
}
