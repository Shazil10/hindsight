package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class EventRepository(private val db: Db) {

    fun insert(event: Event) {
        db.connection().prepareStatement(
            """
            INSERT INTO events (id, task_id, attempt_id, ts, kind, actor, payload_json)
            VALUES (?,?,?,?,?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, event.id.value)
            ps.setString(2, event.taskId.value)
            ps.setStringOrNull(3, event.attemptId?.value)
            ps.setLong(4, event.ts)
            ps.setString(5, event.kind.wire)
            ps.setString(6, event.actor)
            ps.setString(7, event.payloadJson)
            ps.executeUpdate()
        }
    }

    fun listByTask(taskId: TaskId): List<Event> =
        db.connection().prepareStatement(
            "SELECT * FROM events WHERE task_id = ? ORDER BY ts ASC"
        ).use { ps ->
            ps.setString(1, taskId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toEvent()) }
            }
        }

    fun listByAttempt(attemptId: AttemptId): List<Event> =
        db.connection().prepareStatement(
            "SELECT * FROM events WHERE attempt_id = ? ORDER BY ts ASC"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toEvent()) }
            }
        }

    fun setAttemptForEvent(eventId: EventId, attemptId: AttemptId) {
        db.connection().prepareStatement(
            "UPDATE events SET attempt_id = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.setString(2, eventId.value)
            ps.executeUpdate()
        }
    }

    fun setActor(eventId: EventId, actor: String) {
        db.connection().prepareStatement(
            "UPDATE events SET actor = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, actor)
            ps.setString(2, eventId.value)
            ps.executeUpdate()
        }
    }

    fun findLatestEdit(taskId: TaskId): Event? =
        db.connection().prepareStatement(
            "SELECT * FROM events WHERE task_id = ? AND kind IN ('agent_apply','human_edit') " +
                "ORDER BY ts DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, taskId.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toEvent() else null }
        }

    fun listByAttemptOfKind(attemptId: AttemptId, kind: EventKind): List<Event> =
        db.connection().prepareStatement(
            "SELECT * FROM events WHERE attempt_id = ? AND kind = ? ORDER BY ts ASC"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.setString(2, kind.wire)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toEvent()) }
            }
        }

    private fun ResultSet.toEvent(): Event = Event(
        id = EventId(getString("id")),
        taskId = TaskId(getString("task_id")),
        attemptId = getString("attempt_id")?.let(::AttemptId),
        ts = getLong("ts"),
        kind = EventKind.fromWire(getString("kind")),
        actor = getString("actor"),
        payloadJson = getString("payload_json")
    )
}
