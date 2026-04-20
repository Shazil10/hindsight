package com.hindsight.warn

import com.hindsight.retrieval.RankedAttempt
import com.hindsight.store.types.TaskId
import com.hindsight.util.Hashing
import java.util.concurrent.ConcurrentHashMap

/**
 * OG_SPEC §5.4 — same warning content within the same task is shown at most
 * once per 10 minutes. "Content" = the ordered set of top attempt ids.
 */
class WarningDedup {
    private val cache = ConcurrentHashMap<TaskId, Entry>()

    fun shouldShow(taskId: TaskId, ranked: List<RankedAttempt>): Boolean {
        if (ranked.isEmpty()) return false
        val hash = Hashing.sha1Hex(ranked.joinToString("|") { it.candidate.id.value }).take(16)
        val now = System.currentTimeMillis()
        val existing = cache[taskId]
        if (existing != null && existing.hash == hash && now - existing.shownAt < WINDOW_MS) return false
        cache[taskId] = Entry(hash, now)
        return true
    }

    private data class Entry(val hash: String, val shownAt: Long)

    companion object { private const val WINDOW_MS: Long = 10 * 60_000L }
}
