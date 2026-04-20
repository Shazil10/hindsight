package com.hindsight.attempts

import com.hindsight.store.repositories.AttemptRepository
import com.hindsight.store.repositories.FileTouchRepository
import com.hindsight.store.types.Attempt
import com.hindsight.store.types.AttemptId
import com.hindsight.store.types.AttemptStatus

/**
 * OG_SPEC decision #10 — an attempt is "reverted" when:
 *   (a) explicit `Hindsight → Revert to last checkpoint` action fires a revert event, OR
 *   (b) the event's `filesAffected` match a recent attempt's touched files.
 *
 * This finder covers case (b): given the files touched by a revert event, find the
 * most-recently-opened attempt that touched the most of them. Returns null if nothing
 * matches — in which case the caller should fall back to `currentOpenAttempt`.
 */
object RevertDetector {

    fun findAttemptForRevertedFiles(
        attemptsRepo: AttemptRepository,
        touchesRepo: FileTouchRepository,
        filesAffected: List<String>
    ): Attempt? {
        if (filesAffected.isEmpty()) return null

        val hits = mutableMapOf<AttemptId, Int>()
        for (path in filesAffected) {
            touchesRepo.listByPath(path).forEach { t -> hits.merge(t.attemptId, 1, Int::plus) }
        }
        if (hits.isEmpty()) return null

        // Prefer the candidate with the most file overlaps; tie-break on most recent start.
        return hits.keys
            .mapNotNull(attemptsRepo::getById)
            .filter { it.status == AttemptStatus.IN_PROGRESS || it.status == AttemptStatus.ACCEPTED || it.status == AttemptStatus.FAILED }
            .maxWithOrNull(compareBy({ hits[it.id] ?: 0 }, { it.startedAt }))
    }
}
