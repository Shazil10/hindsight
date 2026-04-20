package com.hindsight.store.repositories

import com.hindsight.store.Db
import com.hindsight.store.types.*
import java.sql.ResultSet

class ArtifactRepository(private val db: Db) {

    fun insert(artifact: Artifact) {
        db.connection().prepareStatement(
            """
            INSERT INTO artifacts (id, attempt_id, event_id, kind, created_at, path,
                                   content_compressed, original_size, truncated, metadata_json)
            VALUES (?,?,?,?,?,?, ?,?,?,?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, artifact.id.value)
            ps.setString(2, artifact.attemptId.value)
            ps.setStringOrNull(3, artifact.eventId?.value)
            ps.setString(4, artifact.kind.wire)
            ps.setLong(5, artifact.createdAt)
            ps.setStringOrNull(6, artifact.path)
            ps.setBytes(7, artifact.contentCompressed)
            ps.setInt(8, artifact.originalSize)
            ps.setInt(9, if (artifact.truncated) 1 else 0)
            ps.setStringOrNull(10, artifact.metadataJson)
            ps.executeUpdate()
        }
    }

    fun listByAttempt(attemptId: AttemptId): List<Artifact> =
        db.connection().prepareStatement(
            "SELECT * FROM artifacts WHERE attempt_id = ? ORDER BY created_at ASC"
        ).use { ps ->
            ps.setString(1, attemptId.value)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.toArtifact()) }
            }
        }

    private fun ResultSet.toArtifact(): Artifact = Artifact(
        id = ArtifactId(getString("id")),
        attemptId = AttemptId(getString("attempt_id")),
        eventId = getString("event_id")?.let(::EventId),
        kind = ArtifactKind.fromWire(getString("kind")),
        createdAt = getLong("created_at"),
        path = getString("path"),
        contentCompressed = getBytes("content_compressed"),
        originalSize = getInt("original_size"),
        truncated = getInt("truncated") != 0,
        metadataJson = getString("metadata_json")
    )
}
