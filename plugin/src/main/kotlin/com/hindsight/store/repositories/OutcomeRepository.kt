package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class OutcomeRepository(
    private val db: Db,
    private val outbox: SyncOutboxRepository? = null
) {

    fun insert(outcome: Outcome) {
        db.connection().prepareStatement(
            """
            INSERT INTO outcomes (id, attempt_id, outcome_type, severity, error_sig,
                                  created_at, details_json)
            VALUES (?,?,?,?,?, ?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, outcome.id.value)
            ps.setString(2, outcome.attemptId.value)
            ps.setString(3, outcome.outcomeType.wire)
            ps.setStringOrNull(4, outcome.severity?.wire)
            ps.setStringOrNull(5, outcome.errorSig)
            ps.setLong(6, outcome.createdAt)
            ps.setStringOrNull(7, outcome.detailsJson)
            ps.executeUpdate()
        }
        outbox?.enqueue(SyncEntityType.OUTCOME, outcome.id.value, SyncOp.INSERT)
    }

    fun getById(id: OutcomeId): Outcome? =
        db.connection().prepareStatement("SELECT * FROM outcomes WHERE id = ?").use { ps ->
            ps.setString(1, id.value)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toOutcome() else null }
        }

    fun listByAttempt(attemptId: AttemptId): List<Outcome> =
        db.connection().prepareStatement(
            "SELECT * FROM outcomes WHERE attempt_id = ?"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toOutcome()) }
            }
        }

    fun listByErrorSig(errorSig: String, limit: Int = 50): List<Outcome> =
        db.connection().prepareStatement(
            "SELECT * FROM outcomes WHERE error_sig = ? LIMIT ?"
        ).use { ps ->
            ps.setString(1, errorSig)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toOutcome()) }
            }
        }

    private fun ResultSet.toOutcome(): Outcome = Outcome(
        id = OutcomeId(getString("id")),
        attemptId = AttemptId(getString("attempt_id")),
        outcomeType = OutcomeType.fromWire(getString("outcome_type")),
        severity = getString("severity")?.let(Severity::fromWire),
        errorSig = getString("error_sig"),
        createdAt = getLong("created_at"),
        detailsJson = getString("details_json")
    )
}
