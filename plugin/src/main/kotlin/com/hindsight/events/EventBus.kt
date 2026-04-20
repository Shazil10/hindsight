package com.hindsight.events

import com.hindsight.store.types.Event
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lightweight in-process pub/sub for "an event just landed in the DB".
 * Consumed by the warning subsystem (Stage 3), tool window (Stage 4),
 * and any other listener we wire up later. No IO; fast.
 */
class EventBus {
    fun interface Listener {
        fun onEvent(event: Event)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun subscribe(listener: Listener): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    fun publish(event: Event) {
        for (l in listeners) {
            try { l.onEvent(event) } catch (_: Throwable) { /* isolate subscribers */ }
        }
    }
}
