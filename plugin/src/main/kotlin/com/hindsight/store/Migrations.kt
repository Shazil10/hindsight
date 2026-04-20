package com.hindsight.store

import java.sql.Connection

/**
 * Applies the v1 DDL (idempotent via IF NOT EXISTS) and records the version
 * in the `schema_version` table. Future migrations register vN -> vN+1 steps here.
 */
object Migrations {

    fun applyAll(db: Db) {
        db.inTransaction { conn ->
            applyDdl(conn, Schema.ddl)
            ensureVersion(conn, Schema.VERSION)
        }
    }

    private fun applyDdl(conn: Connection, ddl: String) {
        conn.createStatement().use { stmt ->
            for (statement in splitStatements(ddl)) {
                stmt.execute(statement)
            }
        }
    }

    private fun splitStatements(ddl: String): List<String> {
        // The schema has no semicolons inside string literals or comments,
        // so a straight split-by-`;` after stripping line comments is safe.
        return ddl.lineSequence()
            .map { it.substringBefore("--") }
            .joinToString("\n")
            .split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun ensureVersion(conn: Connection, target: Int) {
        val existing = readCurrentVersion(conn)
        when {
            existing == null -> insertVersion(conn, target)
            existing == target -> Unit
            existing < target -> error(
                "Local schema is at v$existing but plugin expects v$target; " +
                "no forward migrations registered yet."
            )
            else -> error(
                "Local schema is at v$existing, newer than plugin's v$target. " +
                "Upgrade the plugin or reset the database."
            )
        }
    }

    private fun readCurrentVersion(conn: Connection): Int? =
        conn.prepareStatement("SELECT version FROM schema_version LIMIT 1").use { ps ->
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else null }
        }

    private fun insertVersion(conn: Connection, version: Int) {
        conn.prepareStatement("INSERT INTO schema_version(version) VALUES (?)").use { ps ->
            ps.setInt(1, version)
            ps.executeUpdate()
        }
    }
}
