package com.hindsight.attempts

import com.hindsight.store.types.AttemptStatus
import com.hindsight.store.types.AttemptStatus.*

/**
 * Enforces the OG_SPEC §4.1 attempt lifecycle.
 *
 *     IN_PROGRESS ──► ACCEPTED  ──► SUPERSEDED
 *                 ──► FAILED    (terminal)
 *                 ──► REVERTED  (terminal)
 *                 ──► ABANDONED (terminal)
 */
object AttemptStateMachine {
    private val legal: Map<AttemptStatus, Set<AttemptStatus>> = mapOf(
        IN_PROGRESS to setOf(ACCEPTED, FAILED, REVERTED, ABANDONED),
        ACCEPTED    to setOf(SUPERSEDED),
        FAILED      to emptySet(),
        REVERTED    to emptySet(),
        ABANDONED   to emptySet(),
        SUPERSEDED  to emptySet()
    )

    fun canTransition(from: AttemptStatus, to: AttemptStatus): Boolean =
        to in (legal[from] ?: emptySet())

    fun enforce(from: AttemptStatus, to: AttemptStatus) {
        if (!canTransition(from, to)) throw IllegalStateTransition(from, to)
    }

    fun isTerminal(status: AttemptStatus): Boolean = status != IN_PROGRESS
}

class IllegalStateTransition(from: AttemptStatus, to: AttemptStatus) :
    IllegalStateException("Illegal attempt transition: $from -> $to")
