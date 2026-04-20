package com.hindsight.summarize

import com.hindsight.store.repositories.AttemptRepository
import com.hindsight.store.repositories.EventRepository
import com.hindsight.store.repositories.FileTouchRepository
import com.hindsight.store.repositories.OutcomeRepository
import com.hindsight.store.types.*
import com.intellij.openapi.diagnostic.thisLogger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * OG_SPEC §7.1 — on terminal attempt transition, produce a ≤180-char summary
 * via chat, then an embedding. Writes the summary immediately (so UI can show
 * the string) and transitions embedding_state: PENDING → READY (or FAILED).
 *
 * Pulls richer context (recorded intent + change_kind + outcome details) so
 * the summary carries real signal — a generic "made changes; reverted" summary
 * is worthless for the next agent consulting memory.
 */
class SummarizerJob(
    private val scope: CoroutineScope,
    private val openAI: OpenAIClient,
    private val attempts: AttemptRepository,
    private val fileTouches: FileTouchRepository,
    private val outcomes: OutcomeRepository,
    private val events: EventRepository
) {
    private val log = thisLogger()
    private val channel = Channel<AttemptId>(Channel.UNLIMITED)
    private var consumer: Job? = null
    private var retrier: Job? = null

    fun start() {
        if (consumer == null) consumer = scope.launch { consume() }
        if (retrier == null) retrier = scope.launch { retryLoop() }
    }

    fun enqueue(attemptId: AttemptId) {
        val result = channel.trySend(attemptId)
        if (result.isFailure) log.warn("SummarizerJob channel rejected $attemptId: ${result.exceptionOrNull()?.message}")
    }

    private suspend fun consume() {
        for (id in channel) {
            try { process(id) } catch (e: Exception) { log.warn("Summarizer failed for $id", e) }
        }
    }

    private suspend fun retryLoop() {
        while (currentCoroutineContext().isActive) {
            delay(RETRY_DELAY_MS)
            try {
                attempts.listByEmbeddingState(EmbeddingState.FAILED, limit = 20).forEach { a ->
                    try { process(a.id) } catch (e: Exception) { log.warn("Retry failed for ${a.id}", e) }
                }
            } catch (e: Exception) {
                log.warn("Retry loop iteration failed", e)
            }
        }
    }

    private suspend fun process(id: AttemptId) {
        val attempt = attempts.getById(id) ?: return
        if (attempt.status == AttemptStatus.IN_PROGRESS) return
        if (attempt.summary != null && attempt.embeddingState == EmbeddingState.READY) return

        val touches = fileTouches.listByAttempt(id)
        val outs = outcomes.listByAttempt(id)
        val intentText = findIntentText(id)
        val userPrompt = buildUserPrompt(attempt, touches, outs, intentText)

        val summary = openAI.chatCompletion(
            system = SUMMARY_SYSTEM,
            user = userPrompt,
            maxTokens = 80
        )?.trim()?.take(180)

        if (summary.isNullOrBlank()) return

        attempts.setSummary(id, summary)
        attempts.setEmbeddingState(id, EmbeddingState.PENDING)

        val emb = try { openAI.embed(summary) } catch (_: Exception) { null }
        if (emb != null) {
            attempts.setEmbedding(id, emb)
        } else {
            attempts.setEmbeddingState(id, EmbeddingState.FAILED)
        }
    }

    /**
     * Pulls the first `intent: <text>` annotation event attached to the attempt.
     * MCP's `record_intent` writes this — it's the single best signal for WHAT
     * the agent was trying to do.
     */
    private fun findIntentText(attemptId: AttemptId): String? {
        val annotations = events.listByAttemptOfKind(attemptId, EventKind.ANNOTATION)
        for (e in annotations) {
            val parsed = runCatching {
                HindsightJson.decode<EventPayload>(e.payloadJson)
            }.getOrNull() as? EventPayload.Annotation ?: continue
            if (parsed.text.startsWith("intent: ")) {
                return parsed.text.removePrefix("intent: ").trim().take(400)
            }
        }
        return null
    }

    private fun buildUserPrompt(
        attempt: Attempt,
        touches: List<FileTouch>,
        outs: List<Outcome>,
        intentText: String?
    ): String = buildString {
        append("Attempt by ").append(attempt.actorName)
            .append(" (").append(attempt.actorType.wire).append(")\n")
        append("Status: ").append(attempt.status.wire).append('\n')
        if (intentText != null) {
            append("Intent recorded: ").append(intentText).append('\n')
        }
        if (touches.isNotEmpty()) {
            append("Files changed:\n")
            for (t in touches.take(10)) {
                append("  - ").append(t.path).append(" (+").append(t.addedLines)
                    .append("/-").append(t.removedLines).append(" ")
                    .append(t.changeKind.wire).append(')')
                t.symbol?.let { append(" symbol=").append(it) }
                append('\n')
            }
        }
        if (outs.isNotEmpty()) {
            append("Outcomes:\n")
            for (o in outs) {
                append("  - ").append(o.outcomeType.wire)
                o.severity?.let { append(" [").append(it.wire).append(']') }
                o.errorSig?.let { append(" sig=").append(it) }
                o.detailsJson?.takeIf { it.length < 400 }?.let {
                    append(" details=").append(it)
                }
                append('\n')
            }
        }
    }

    companion object {
        private const val RETRY_DELAY_MS: Long = 30_000L

        /**
         * Tightened system prompt (2025-04 revision). Forces the model to name
         * concrete approaches + specific files/symbols, forbids generic filler
         * phrases that made earlier summaries useless.
         */
        private const val SUMMARY_SYSTEM: String =
            "Summarize this code-change attempt in at most 180 characters. " +
                "Format: '<past-tense verb> <specific thing> in <file:symbol or function>; <outcome>; <status>.' " +
                "Use the 'Intent recorded' line to identify WHAT was being attempted. " +
                "Name concrete approaches (e.g. 'URL-encoded city name', 'escaped apostrophes', 'whitelist filter'). " +
                "NEVER use generic phrases like 'made changes', 'code updates', or 'attempted changes' — " +
                "if you can't be specific, name a file and the apparent purpose. " +
                "Example: 'Escaped apostrophes in UserRepository.search(); UserSearchIT::unicode and ::emoji failed; reverted.' " +
                "Output the summary only, no commentary."
    }
}
