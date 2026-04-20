package com.hindsight.events

import com.hindsight.attempts.AttemptDeriver
import com.hindsight.store.Db
import com.hindsight.store.repositories.*
import com.hindsight.store.types.*

/**
 * Append-only facade: write an event row + run the deriver + publish to the bus,
 * all inside a single transaction. Callers build the event; this handles persistence.
 */
class EventWriter(
    private val db: Db,
    private val deriver: AttemptDeriver,
    private val events: EventRepository,
    private val bus: EventBus
) {
    /**
     * Write a fully-formed event. Derives the attempt_id if the event didn't specify one.
     * Returns the persisted event (with attempt_id populated).
     */
    fun write(event: Event): Event {
        var finalEvent: Event = event
        db.inTransaction { _ ->
            // Insert first so the deriver can reference the event by id.
            events.insert(finalEvent)
            val derived = deriver.deriveFromEvent(finalEvent)
            if (derived != null && derived != finalEvent.attemptId) {
                events.setAttemptForEvent(finalEvent.id, derived)
                finalEvent = finalEvent.copy(attemptId = derived)
            }
        }
        bus.publish(finalEvent)
        return finalEvent
    }

    /**
     * Convenience: build a new Event with a fresh UUID and current timestamp,
     * then write via [write].
     */
    fun writeNew(
        taskId: TaskId,
        kind: EventKind,
        actor: String,
        payload: EventPayload,
        ts: Long = System.currentTimeMillis()
    ): Event {
        val event = Event(
            id = EventId(newUuidV7()),
            taskId = taskId,
            attemptId = null,
            ts = ts,
            kind = kind,
            actor = actor,
            payloadJson = HindsightJson.encode(payload)
        )
        return write(event)
    }
}
