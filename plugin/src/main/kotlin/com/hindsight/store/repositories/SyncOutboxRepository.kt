package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class SyncOutboxRepository(private val db: Db) {

    fun enqueue(entityType: SyncEntityType, entityId: String, op: SyncOp) {
        db.connection().prepareStatement(
            """
            INSERT INTO sync_outbox (id, entity_type, entity_id, op, queued_at)
            VALUES (?,?,?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, newUuidV7())
            ps.setString(2, entityType.wire)
            ps.setString(3, entityId)
            ps.setString(4, op.wire)
            ps.setLong(5, System.currentTimeMillis())
            ps.executeUpdate()
        }
    }

    fun listPending(limit: Int = 100): List<SyncOutboxItem> =
        db.connection().prepareStatement(
            "SELECT * FROM sync_outbox WHERE synced_at IS NULL " +
                "ORDER BY queued_at ASC LIMIT ?"
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toSyncOutbox()) }
            }
        }

    fun markSynced(id: SyncOutboxId) {
        db.connection().prepareStatement(
            "UPDATE sync_outbox SET synced_at = ?, last_error = NULL WHERE id = ?"
        ).use { ps ->
            ps.setLong(1, System.currentTimeMillis())
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
    }

    fun recordFailure(id: SyncOutboxId, error: String?) {
        db.connection().prepareStatement(
            "UPDATE sync_outbox SET attempt_count = attempt_count + 1, last_error = ? WHERE id = ?"
        ).use { ps ->
            ps.setStringOrNull(1, error)
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
    }

    private fun ResultSet.toSyncOutbox(): SyncOutboxItem = SyncOutboxItem(
        id = SyncOutboxId(getString("id")),
        entityType = SyncEntityType.fromWire(getString("entity_type")),
        entityId = getString("entity_id"),
        op = SyncOp.fromWire(getString("op")),
        queuedAt = getLong("queued_at"),
        syncedAt = getLongOrNull("synced_at"),
        attemptCount = getInt("attempt_count"),
        lastError = getString("last_error")
    )
}
