package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class TaskRepository(
    private val db: Db,
    private val outbox: SyncOutboxRepository? = null
) {

    fun insert(task: Task) {
        db.connection().prepareStatement(
            """
            INSERT INTO tasks (id, project_id, title, source, branch,
                               created_at, closed_at, status)
            VALUES (?,?,?,?,?, ?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, task.id.value)
            ps.setString(2, task.projectId.value)
            ps.setStringOrNull(3, task.title)
            ps.setString(4, task.source)
            ps.setStringOrNull(5, task.branch)
            ps.setLong(6, task.createdAt)
            ps.setLongOrNull(7, task.closedAt)
            ps.setString(8, task.status.wire)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.TASK, task.id.value, SyncOp.INSERT)
    }

    fun getById(id: TaskId): Task? =
        db.connection().prepareStatement("SELECT * FROM tasks WHERE id = ?").use { ps ->
            ps.setString(1, id.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toTask() else null }
        }

    fun findOngoingByProject(projectId: ProjectId): Task? =
        db.connection().prepareStatement(
            "SELECT * FROM tasks WHERE project_id = ? AND status = 'ongoing' " +
                "ORDER BY created_at DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, projectId.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toTask() else null }
        }

    fun listByProject(projectId: ProjectId, limit: Int = 50): List<Task> =
        db.connection().prepareStatement(
            "SELECT * FROM tasks WHERE project_id = ? ORDER BY created_at DESC LIMIT ?"
        ).use { ps ->
            ps.setString(1, projectId.value)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toTask()) }
            }
        }

    fun updateStatus(id: TaskId, status: TaskStatus, closedAt: Long?) {
        db.connection().prepareStatement(
            "UPDATE tasks SET status = ?, closed_at = ? WHERE id = ?"
        ).use { ps ->
            ps.setString(1, status.wire)
            ps.setLongOrNull(2, closedAt)
            ps.setString(3, id.value)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.TASK, id.value, SyncOp.UPDATE)
    }

    private fun ResultSet.toTask(): Task = Task(
        id = TaskId(getString("id")),
        projectId = ProjectId(getString("project_id")),
        title = getString("title"),
        source = getString("source"),
        branch = getString("branch"),
        createdAt = getLong("created_at"),
        closedAt = getLongOrNull("closed_at"),
        status = TaskStatus.fromWire(getString("status"))
    )
}
