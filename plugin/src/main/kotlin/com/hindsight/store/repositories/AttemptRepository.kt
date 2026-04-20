package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.sql.ResultSet

class AttemptRepository(
    private val db: Db,
    private val outbox: SyncOutboxRepository? = null
) {

    fun insert(a: Attempt) {
        db.connection().prepareStatement(
            """
            INSERT INTO attempts (id, task_id, parent_attempt_id, actor_type, actor_name,
                                  started_at, ended_at, status, summary, summary_embedding,
                                  embedding_state, file_count, lines_added, lines_removed,
                                  synced_at, created_at)
            VALUES (?,?,?,?,?, ?,?,?,?,?, ?,?,?,?, ?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, a.id.value)
            ps.setString(2, a.taskId.value)
            ps.setStringOrNull(3, a.parentAttemptId?.value)
            ps.setString(4, a.actorType.wire)
            ps.setString(5, a.actorName)
            ps.setLong(6, a.startedAt)
            ps.setLongOrNull(7, a.endedAt)
            ps.setString(8, a.status.wire)
            ps.setStringOrNull(9, a.summary)
            ps.setBytesOrNull(10, a.summaryEmbedding?.let(::embeddingToBytes))
            ps.setString(11, a.embeddingState.wire)
            ps.setInt(12, a.fileCount)
            ps.setInt(13, a.linesAdded)
            ps.setInt(14, a.linesRemoved)
            ps.setLongOrNull(15, a.syncedAt)
            ps.setLong(16, a.createdAt)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.ATTEMPT, a.id.value, SyncOp.INSERT)
    }

    fun getById(id: AttemptId): Attempt? =
        db.connection().prepareStatement("SELECT * FROM attempts WHERE id = ?").use { ps ->
            ps.setString(1, id.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toAttempt() else null }
        }

    fun findOpenByTask(taskId: TaskId): Attempt? =
        db.connection().prepareStatement(
            "SELECT * FROM attempts WHERE task_id = ? AND status = 'in_progress' " +
                "ORDER BY started_at DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, taskId.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toAttempt() else null }
        }

    fun listByTask(taskId: TaskId): List<Attempt> =
        db.connection().prepareStatement(
            "SELECT * FROM attempts WHERE task_id = ? ORDER BY started_at ASC"
        ).use { ps ->
            ps.setString(1, taskId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toAttempt()) }
            }
        }

    fun transition(id: AttemptId, status: AttemptStatus, endedAt: Long?) {
        db.connection().prepareStatement(
            "UPDATE attempts SET status = ?, ended_at = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, status.wire)
            ps.setLongOrNull(2, endedAt)
            ps.setString(3, id.value)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.ATTEMPT, id.value, SyncOp.UPDATE)
    }

    fun setSummary(id: AttemptId, summary: String) {
        db.connection().prepareStatement(
            "UPDATE attempts SET summary = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, summary)
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.ATTEMPT, id.value, SyncOp.UPDATE)
    }

    fun setEmbedding(id: AttemptId, embedding: FloatArray) {
        db.connection().prepareStatement(
            "UPDATE attempts SET summary_embedding = ?, embedding_state = 'ready' WHERE id = ?"
        ).use { ps ->
            ps.setBytes(1, embeddingToBytes(embedding))
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.ATTEMPT, id.value, SyncOp.UPDATE)
    }

    fun setEmbeddingState(id: AttemptId, state: EmbeddingState) {
        db.connection().prepareStatement(
            "UPDATE attempts SET embedding_state = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, state.wire)
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
        // embedding_state alone isn't projected to Supabase — no enqueue.
    }

    fun updateCounts(id: AttemptId, fileCount: Int, linesAdded: Int, linesRemoved: Int) {
        db.connection().prepareStatement(
            "UPDATE attempts SET file_count = ?, lines_added = ?, lines_removed = ? WHERE id = ?"
        ).use { ps ->
            ps.setInt(1, fileCount)
            ps.setInt(2, linesAdded)
            ps.setInt(3, linesRemoved)
            ps.setString(4, id.value)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.ATTEMPT, id.value, SyncOp.UPDATE)
    }

    fun setSyncedAt(id: AttemptId, syncedAt: Long) {
        db.connection().prepareStatement(
            "UPDATE attempts SET synced_at = ? WHERE id = ?"
        ).use { ps ->
            ps.setLong(1, syncedAt)
            ps.setString(2, id.value)
            ps.executeUpdate()
        }
        // Local-only bookkeeping — no outbox enqueue.
    }

    fun listByProject(projectId: ProjectId, limit: Int = 100): List<Attempt> =
        db.connection().prepareStatement(
            """
            SELECT a.* FROM attempts a
            JOIN tasks t ON a.task_id = t.id
            WHERE t.project_id = ?
            ORDER BY a.started_at DESC
            LIMIT ?
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, projectId.value)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toAttempt()) }
            }
        }

    fun listByEmbeddingState(state: EmbeddingState, limit: Int = 50): List<Attempt> =
        db.connection().prepareStatement(
            "SELECT * FROM attempts WHERE embedding_state = ? LIMIT ?"
        ).use { ps ->
            ps.setString(1, state.wire)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toAttempt()) }
            }
        }

    fun countByEmbeddingState(states: Collection<EmbeddingState>): Int {
        if (states.isEmpty()) return 0
        val placeholders = states.joinToString(",") { "?" }
        return db.connection()
            .prepareStatement("SELECT COUNT(*) FROM attempts WHERE embedding_state IN ($placeholders)")
            .use { ps ->
                states.forEachIndexed { i, s -> ps.setString(i + 1, s.wire) }
                ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
    }

    private fun ResultSet.toAttempt(): Attempt = Attempt(
        id = AttemptId(getString("id")),
        taskId = TaskId(getString("task_id")),
        parentAttemptId = getString("parent_attempt_id")?.let(::AttemptId),
        actorType = ActorType.fromWire(getString("actor_type")),
        actorName = getString("actor_name"),
        startedAt = getLong("started_at"),
        endedAt = getLongOrNull("ended_at"),
        status = AttemptStatus.fromWire(getString("status")),
        summary = getString("summary"),
        summaryEmbedding = getBytes("summary_embedding")?.let(::bytesToEmbedding),
        embeddingState = EmbeddingState.fromWire(getString("embedding_state")),
        fileCount = getInt("file_count"),
        linesAdded = getInt("lines_added"),
        linesRemoved = getInt("lines_removed"),
        syncedAt = getLongOrNull("synced_at"),
        createdAt = getLong("created_at")
    )
}

private fun embeddingToBytes(embedding: FloatArray): ByteArray {
    val buf = ByteBuffer.allocate(embedding.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in embedding) buf.putFloat(v)
    return buf.array()
}

private fun bytesToEmbedding(bytes: ByteArray): FloatArray {
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val out = FloatArray(bytes.size / 4)
    for (i in out.indices) out[i] = buf.float
    return out
}
