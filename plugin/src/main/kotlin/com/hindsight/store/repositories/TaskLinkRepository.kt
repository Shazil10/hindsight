package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class TaskLinkRepository(private val db: Db) {

    fun insert(link: TaskLink) {
        db.connection().prepareStatement(
            """
            INSERT INTO task_links (id, from_attempt_id, to_attempt_id, relation,
                                    score, created_at)
            VALUES (?,?,?,?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, link.id.value)
            ps.setString(2, link.fromAttemptId.value)
            ps.setString(3, link.toAttemptId.value)
            ps.setString(4, link.relation.wire)
            ps.setDouble(5, link.score)
            ps.setLong(6, link.createdAt)
            ps.executeUpdate()
        }
    }

    fun listFromAttempt(attemptId: AttemptId): List<TaskLink> =
        db.connection().prepareStatement(
            "SELECT * FROM task_links WHERE from_attempt_id = ?"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toTaskLink()) }
            }
        }

    fun listToAttempt(attemptId: AttemptId): List<TaskLink> =
        db.connection().prepareStatement(
            "SELECT * FROM task_links WHERE to_attempt_id = ?"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toTaskLink()) }
            }
        }

    private fun ResultSet.toTaskLink(): TaskLink = TaskLink(
        id = TaskLinkId(getString("id")),
        fromAttemptId = AttemptId(getString("from_attempt_id")),
        toAttemptId = AttemptId(getString("to_attempt_id")),
        relation = TaskRelation.fromWire(getString("relation")),
        score = getDouble("score"),
        createdAt = getLong("created_at")
    )
}
