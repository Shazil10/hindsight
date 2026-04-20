package com.hindsight.sync

import com.hindsight.store.types.*
import kotlinx.serialization.json.*
import java.time.Instant

/**
 * OG_SPEC §9.3 — project local rows into their Supabase REST shape.
 * Decision #23: `file_touches.line_ranges_json` is local-only; stripped here.
 */
object OutboxProjections {

    fun task(task: Task, displayName: String): JsonObject = buildJsonObject {
        put("id", task.id.value)
        put("project_id", task.projectId.value)
        putNullable("title", task.title)
        put("source", task.source)
        putNullable("branch", task.branch)
        put("status", task.status.wire)
        put("created_at", Instant.ofEpochMilli(task.createdAt).toString())
        putNullable("closed_at", task.closedAt?.let { Instant.ofEpochMilli(it).toString() })
        put("synced_by", displayName)
    }

    fun attempt(attempt: Attempt, projectId: ProjectId, displayName: String): JsonObject = buildJsonObject {
        put("id", attempt.id.value)
        put("project_id", projectId.value)
        put("task_id", attempt.taskId.value)
        putNullable("parent_attempt_id", attempt.parentAttemptId?.value)
        put("actor_type", attempt.actorType.wire)
        put("actor_name", attempt.actorName)
        put("started_at", Instant.ofEpochMilli(attempt.startedAt).toString())
        putNullable("ended_at", attempt.endedAt?.let { Instant.ofEpochMilli(it).toString() })
        put("status", attempt.status.wire)
        putNullable("summary", attempt.summary)
        putNullable("summary_embedding", attempt.summaryEmbedding?.let(::vectorLiteral))
        put("file_count", attempt.fileCount)
        put("lines_added", attempt.linesAdded)
        put("lines_removed", attempt.linesRemoved)
        put("synced_by", displayName)
    }

    fun fileTouch(touch: FileTouch): JsonObject = buildJsonObject {
        put("id", touch.id.value)
        put("attempt_id", touch.attemptId.value)
        put("path", touch.path)
        putNullable("symbol", touch.symbol)
        put("change_kind", touch.changeKind.wire)
        put("added_lines", touch.addedLines)
        put("removed_lines", touch.removedLines)
        // line_ranges_json intentionally omitted (decision #23).
    }

    fun project(projectId: ProjectId, name: String, repoUrl: String?): JsonObject = buildJsonObject {
        put("id", projectId.value)
        put("name", name)
        putNullable("repo_url", repoUrl)
    }

    fun outcome(outcome: Outcome): JsonObject = buildJsonObject {
        put("id", outcome.id.value)
        put("attempt_id", outcome.attemptId.value)
        put("outcome_type", outcome.outcomeType.wire)
        putNullable("severity", outcome.severity?.wire)
        putNullable("error_sig", outcome.errorSig)
        put("created_at", Instant.ofEpochMilli(outcome.createdAt).toString())
        if (outcome.detailsJson != null) {
            val parsed = runCatching { Json.parseToJsonElement(outcome.detailsJson) }.getOrNull()
            if (parsed != null) put("details_json", parsed) else put("details_json", JsonNull)
        } else {
            put("details_json", JsonNull)
        }
    }

    private fun vectorLiteral(v: FloatArray): String =
        v.joinToString(prefix = "[", postfix = "]", separator = ",") { it.toString() }

    private fun JsonObjectBuilder.putNullable(key: String, value: String?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }
}
