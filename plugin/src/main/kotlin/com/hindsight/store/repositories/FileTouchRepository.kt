package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class FileTouchRepository(
    private val db: Db,
    private val outbox: SyncOutboxRepository? = null
) {

    fun insert(touch: FileTouch) {
        db.connection().prepareStatement(
            """
            INSERT INTO file_touches (id, attempt_id, path, symbol, change_kind,
                                      added_lines, removed_lines, line_ranges_json)
            VALUES (?,?,?,?,?, ?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, touch.id.value)
            ps.setString(2, touch.attemptId.value)
            ps.setString(3, touch.path)
            ps.setStringOrNull(4, touch.symbol)
            ps.setString(5, touch.changeKind.wire)
            ps.setInt(6, touch.addedLines)
            ps.setInt(7, touch.removedLines)
            ps.setStringOrNull(8, touch.lineRangesJson)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.FILE_TOUCH, touch.id.value, SyncOp.INSERT)
    }

    fun listByAttempt(attemptId: AttemptId): List<FileTouch> =
        db.connection().prepareStatement(
            "SELECT * FROM file_touches WHERE attempt_id = ?"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toFileTouch()) }
            }
        }

    fun getById(id: FileTouchId): FileTouch? =
        db.connection().prepareStatement("SELECT * FROM file_touches WHERE id = ?").use { ps ->
            ps.setString(1, id.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toFileTouch() else null }
        }

    fun listByPath(path: String, limit: Int = 50): List<FileTouch> =
        db.connection().prepareStatement(
            "SELECT * FROM file_touches WHERE path = ? LIMIT ?"
        ).use { ps ->
            ps.setString(1, path)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toFileTouch()) }
            }
        }

    private fun ResultSet.toFileTouch(): FileTouch = FileTouch(
        id = FileTouchId(getString("id")),
        attemptId = AttemptId(getString("attempt_id")),
        path = getString("path"),
        symbol = getString("symbol"),
        changeKind = ChangeKind.fromWire(getString("change_kind")),
        addedLines = getInt("added_lines"),
        removedLines = getInt("removed_lines"),
        lineRangesJson = getString("line_ranges_json")
    )
}
