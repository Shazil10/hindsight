package com.hindsight.store

import org.sqlite.JDBC
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.Properties

/**
 * Single-connection SQLite handle, WAL-mode, foreign-keys ON.
 * Multi-reader / single-writer is achieved via WAL; concurrent callers share
 * this one connection and serialize inside the driver. Busy timeout 5s covers
 * the MCP subprocess writing to the same file.
 *
 * We call `org.sqlite.JDBC` directly rather than `DriverManager.getConnection`.
 * IntelliJ's plugin classloader is isolated from the system classloader that
 * `DriverManager`'s ServiceLoader scans; without the direct path we get
 * `java.sql.SQLException: No suitable driver found for jdbc:sqlite:...`.
 */
class Db(private val dbPath: Path) : AutoCloseable {
    private val lock = Any()
    @Volatile private var conn: Connection? = null

    val path: Path get() = dbPath

    fun open(): Connection = synchronized(lock) {
        conn?.takeIf { !it.isClosed }?.let { return@synchronized it }
        Files.createDirectories(dbPath.parent)
        val url = "jdbc:sqlite:${dbPath.toAbsolutePath()}"
        val c = JDBC().connect(url, Properties())
            ?: error("sqlite-jdbc rejected connection URL: $url")
        c.autoCommit = true
        c.createStatement().use { stmt ->
            stmt.execute("PRAGMA journal_mode=WAL")
            stmt.execute("PRAGMA synchronous=NORMAL")
            stmt.execute("PRAGMA foreign_keys=ON")
            stmt.execute("PRAGMA busy_timeout=5000")
        }
        conn = c
        c
    }

    fun connection(): Connection = open()

    fun <T> inTransaction(block: (Connection) -> T): T {
        val c = connection()
        val prev = c.autoCommit
        c.autoCommit = false
        try {
            val result = block(c)
            c.commit()
            return result
        } catch (t: Throwable) {
            runCatching { c.rollback() }
            throw t
        } finally {
            c.autoCommit = prev
        }
    }

    override fun close() {
        synchronized(lock) {
            conn?.close()
            conn = null
        }
    }
}
