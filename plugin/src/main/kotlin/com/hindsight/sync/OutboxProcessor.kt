package com.hindsight.sync

import com.hindsight.store.repositories.*
import com.hindsight.store.types.*
import com.intellij.openapi.diagnostic.thisLogger

/**
 * OG_SPEC §9 — drains `sync_outbox` rows by projecting the referenced local row
 * to Supabase shape and upserting via REST. Marks each row synced (or failure).
 */
class OutboxProcessor(
    private val outbox: SyncOutboxRepository,
    private val tasks: TaskRepository,
    private val attempts: AttemptRepository,
    private val fileTouches: FileTouchRepository,
    private val outcomes: OutcomeRepository,
    private val client: SupabaseClient,
    private val projectIdProvider: () -> ProjectId,
    private val projectNameProvider: () -> String,
    private val repoUrlProvider: () -> String?,
    private val displayNameProvider: () -> String
) {
    private val log = thisLogger()

    @Volatile private var projectRowEnsured: Boolean = false

    suspend fun drain(batch: Int = 100): DrainResult {
        if (!client.isConfigured()) return DrainResult(skipped = true, synced = 0, failed = 0)
        // Ensure the parent `projects` row exists before any FK-bearing upsert.
        if (!projectRowEnsured) {
            val ok = client.upsertTable(
                "projects",
                OutboxProjections.project(
                    projectId = projectIdProvider(),
                    name = projectNameProvider(),
                    repoUrl = repoUrlProvider()
                )
            )
            if (ok) projectRowEnsured = true
            else {
                log.warn("Hindsight sync: projects upsert failed; postponing entity sync.")
                return DrainResult(skipped = true, synced = 0, failed = 0)
            }
        }
        val pending = outbox.listPending(limit = batch)
        var synced = 0
        var failed = 0

        // Process in dependency order so FK constraints on the Supabase side
        // don't reject file_touches / outcomes that reference attempts the
        // worker hasn't pushed yet within this batch. Within a type, keep
        // queued_at order (which `listPending` already provides).
        val order = linkedMapOf(
            SyncEntityType.TASK to 0,
            SyncEntityType.ATTEMPT to 1,
            SyncEntityType.FILE_TOUCH to 2,
            SyncEntityType.OUTCOME to 3
        )
        val ordered = pending.sortedBy { order[it.entityType] ?: Int.MAX_VALUE }

        for (row in ordered) {
            try {
                if (pushOne(row)) {
                    outbox.markSynced(row.id)
                    synced++
                } else {
                    outbox.recordFailure(row.id, "HTTP non-success")
                    failed++
                }
            } catch (e: Exception) {
                outbox.recordFailure(row.id, e.message?.take(500))
                failed++
                log.warn("Outbox push failed for ${row.entityType}:${row.entityId}", e)
            }
        }
        return DrainResult(skipped = false, synced = synced, failed = failed)
    }

    private suspend fun pushOne(row: SyncOutboxItem): Boolean {
        val projectId = projectIdProvider()
        val displayName = displayNameProvider()

        return when (row.entityType) {
            SyncEntityType.TASK -> {
                val entity = tasks.getById(TaskId(row.entityId)) ?: return true
                client.upsertTable("tasks", OutboxProjections.task(entity, displayName))
            }
            SyncEntityType.ATTEMPT -> {
                val entity = attempts.getById(AttemptId(row.entityId)) ?: return true
                val ok = client.upsertTable(
                    "attempts",
                    OutboxProjections.attempt(entity, projectId, displayName)
                )
                if (ok) attempts.setSyncedAt(entity.id, System.currentTimeMillis())
                ok
            }
            SyncEntityType.FILE_TOUCH -> {
                val touch = fileTouches.getById(FileTouchId(row.entityId)) ?: return true
                client.upsertTable("file_touches", OutboxProjections.fileTouch(touch))
            }
            SyncEntityType.OUTCOME -> {
                val outcome = outcomes.getById(OutcomeId(row.entityId)) ?: return true
                client.upsertTable("outcomes", OutboxProjections.outcome(outcome))
            }
        }
    }

    data class DrainResult(val skipped: Boolean, val synced: Int, val failed: Int)
}
