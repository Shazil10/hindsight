package com.hindsight.attempts

import com.hindsight.store.Db
import com.hindsight.store.repositories.*
import com.hindsight.store.types.*
import com.hindsight.util.ErrorSig

/**
 * OG_SPEC §4.2 — derives/updates attempt state inline on every event write.
 * All methods assume they run inside a transaction on `db`.
 */
class AttemptDeriver(
    private val db: Db,
    private val tasks: TaskRepository,
    private val attempts: AttemptRepository,
    private val events: EventRepository,
    private val fileTouches: FileTouchRepository,
    private val outcomes: OutcomeRepository,
    private val onAttemptClosed: (AttemptId) -> Unit = {}
) {
    /** Returns the attemptId the event should be bound to (or null). */
    fun deriveFromEvent(event: Event): AttemptId? = when (event.kind) {
        EventKind.TASK_START    -> onTaskStart(event)
        EventKind.TASK_END      -> { onTaskEnd(event); null }
        EventKind.CHECKPOINT    -> attempts.findOpenByTask(event.taskId)?.id
        EventKind.AGENT_APPLY,
        EventKind.HUMAN_EDIT    -> onEdit(event)
        EventKind.TEST_RUN      -> onTestOrBuildRun(event, isTest = true)
        EventKind.BUILD_RUN     -> onTestOrBuildRun(event, isTest = false)
        EventKind.REVERT        -> onRevert(event)
        EventKind.ANNOTATION    -> attempts.findOpenByTask(event.taskId)?.id
    }

    private fun onTaskStart(event: Event): AttemptId {
        val (actorType, actorName) = parseActor(event.actor)
        return createAttempt(event.taskId, parent = null, actorType, actorName, at = event.ts)
    }

    private fun onTaskEnd(event: Event) {
        val payload = HindsightJson.decode<EventPayload>(event.payloadJson)
        require(payload is EventPayload.TaskEnd)
        val resolution = payload.resolution

        // Close any still-open attempts within the task.
        attempts.listByTask(event.taskId)
            .filter { it.status == AttemptStatus.IN_PROGRESS }
            .forEach { a ->
                val hasFailedOutcome = outcomes.listByAttempt(a.id).any {
                    it.outcomeType == OutcomeType.TESTS_FAILED || it.outcomeType == OutcomeType.BUILD_FAILED
                }
                val nextStatus = when {
                    hasFailedOutcome -> AttemptStatus.FAILED
                    resolution == "success" -> AttemptStatus.ACCEPTED
                    else -> AttemptStatus.ABANDONED
                }
                AttemptStateMachine.enforce(a.status, nextStatus)
                attempts.transition(a.id, nextStatus, event.ts)
                onAttemptClosed(a.id)
            }

        val taskStatus = if (resolution == "success") TaskStatus.CLOSED_SUCCESS else TaskStatus.CLOSED_ABANDONED
        tasks.updateStatus(event.taskId, taskStatus, event.ts)
    }

    private fun onEdit(event: Event): AttemptId {
        val (incomingActorType, incomingActorName) = parseActor(event.actor)
        val attemptId = attempts.findOpenByTask(event.taskId)?.id
            ?: createAttempt(event.taskId, parent = null, incomingActorType, incomingActorName, at = event.ts)

        val payload = HindsightJson.decode<EventPayload>(event.payloadJson)
        val files: List<TouchedFile> = when (payload) {
            is EventPayload.AgentApply -> payload.files
            is EventPayload.HumanEdit  -> payload.files
            else -> emptyList()
        }
        upsertFileTouches(attemptId, files)
        recomputeCounts(attemptId)
        return attemptId
    }

    private fun onTestOrBuildRun(event: Event, isTest: Boolean): AttemptId? {
        val attempt = attempts.findOpenByTask(event.taskId)
            ?: latestFailedInLastMinute(event.taskId, event.ts)
            ?: return null

        val payload = HindsightJson.decode<EventPayload>(event.payloadJson)
        val (passed, failing, durationMs, framework, buildErrors) = when (payload) {
            is EventPayload.TestRun -> ExtractedRun(
                passed = payload.failed == 0,
                failing = payload.failing,
                durationMs = payload.durationMs,
                framework = payload.framework,
                buildErrors = emptyList()
            )
            is EventPayload.BuildRun -> ExtractedRun(
                passed = payload.success,
                failing = emptyList(),
                durationMs = payload.durationMs,
                framework = "build",
                buildErrors = payload.errors
            )
            else -> return attempt.id
        }

        val outcomeType = when {
            isTest && passed -> OutcomeType.TESTS_PASSED
            isTest && !passed -> OutcomeType.TESTS_FAILED
            !isTest && passed -> OutcomeType.BUILD_PASSED
            else -> OutcomeType.BUILD_FAILED
        }
        val errorSig = when {
            isTest && !passed -> ErrorSig.fromTestFailures(failing)
            !isTest && !passed -> ErrorSig.of(buildErrors.joinToString("\n") { "${it.file}: ${it.message}" })
            else -> null
        }

        outcomes.insert(
            Outcome(
                id = OutcomeId(newUuidV7()),
                attemptId = attempt.id,
                outcomeType = outcomeType,
                severity = if (!passed) Severity.HIGH else null,
                errorSig = errorSig,
                createdAt = event.ts,
                detailsJson = HindsightJson.encode(
                    mapOf(
                        "failing_tests" to failing,
                        "framework" to framework,
                        "duration_ms" to durationMs.toString()
                    )
                )
            )
        )

        if (!passed && attempt.status == AttemptStatus.IN_PROGRESS) {
            AttemptStateMachine.enforce(attempt.status, AttemptStatus.FAILED)
            attempts.transition(attempt.id, AttemptStatus.FAILED, event.ts)
            onAttemptClosed(attempt.id)
            openSibling(attempt, at = event.ts)
        }
        return attempt.id
    }

    private fun onRevert(event: Event): AttemptId? {
        val payload = HindsightJson.decode<EventPayload>(event.payloadJson)
        require(payload is EventPayload.Revert)

        val candidate = RevertDetector.findAttemptForRevertedFiles(
            attempts, fileTouches, payload.filesAffected
        ) ?: attempts.findOpenByTask(event.taskId)
        ?: return null

        if (candidate.status == AttemptStatus.IN_PROGRESS || candidate.status == AttemptStatus.ACCEPTED) {
            AttemptStateMachine.enforce(candidate.status, AttemptStatus.REVERTED)
            attempts.transition(candidate.id, AttemptStatus.REVERTED, event.ts)
            onAttemptClosed(candidate.id)
            outcomes.insert(
                Outcome(
                    id = OutcomeId(newUuidV7()),
                    attemptId = candidate.id,
                    outcomeType = OutcomeType.REVERTED,
                    severity = null,
                    errorSig = null,
                    createdAt = event.ts,
                    detailsJson = HindsightJson.encode(mapOf("files" to payload.filesAffected))
                )
            )
            openSibling(candidate, at = event.ts)
        }
        return candidate.id
    }

    private fun createAttempt(
        taskId: TaskId,
        parent: AttemptId?,
        actorType: ActorType,
        actorName: String,
        at: Long
    ): AttemptId {
        val attempt = Attempt(
            id = AttemptId(newUuidV7()),
            taskId = taskId,
            parentAttemptId = parent,
            actorType = actorType,
            actorName = actorName,
            startedAt = at,
            endedAt = null,
            status = AttemptStatus.IN_PROGRESS,
            summary = null,
            summaryEmbedding = null,
            embeddingState = EmbeddingState.NONE,
            fileCount = 0,
            linesAdded = 0,
            linesRemoved = 0,
            syncedAt = null,
            createdAt = at
        )
        attempts.insert(attempt)
        return attempt.id
    }

    private fun openSibling(failed: Attempt, at: Long) {
        createAttempt(failed.taskId, parent = failed.id, failed.actorType, failed.actorName, at = at + 1)
    }

    private fun upsertFileTouches(attemptId: AttemptId, files: List<TouchedFile>) {
        for (f in files) {
            fileTouches.insert(
                FileTouch(
                    id = FileTouchId(newUuidV7()),
                    attemptId = attemptId,
                    path = f.path,
                    symbol = null,
                    changeKind = ChangeKind.EDIT,
                    addedLines = f.addedLines,
                    removedLines = f.removedLines,
                    lineRangesJson = HindsightJson.encode(f.lineRanges)
                )
            )
        }
    }

    private fun recomputeCounts(attemptId: AttemptId) {
        val all = fileTouches.listByAttempt(attemptId)
        val distinct = all.map { it.path }.toSet().size
        val linesAdded = all.sumOf { it.addedLines }
        val linesRemoved = all.sumOf { it.removedLines }
        attempts.updateCounts(attemptId, distinct, linesAdded, linesRemoved)
    }

    private fun latestFailedInLastMinute(taskId: TaskId, now: Long): Attempt? =
        attempts.listByTask(taskId)
            .filter { it.status == AttemptStatus.FAILED && it.endedAt != null && now - it.endedAt <= 60_000L }
            .maxByOrNull { it.endedAt ?: 0L }

    private fun parseActor(actor: String): Pair<ActorType, String> {
        return if (actor.startsWith("agent:")) {
            ActorType.AGENT to actor.removePrefix("agent:")
        } else if (actor == "system") {
            ActorType.HUMAN to "system"
        } else {
            ActorType.HUMAN to actor
        }
    }

    private data class ExtractedRun(
        val passed: Boolean,
        val failing: List<String>,
        val durationMs: Long,
        val framework: String,
        val buildErrors: List<BuildError>
    )
}
