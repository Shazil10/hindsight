package com.hindsight.sync

import com.hindsight.config.HindsightSettings
import com.intellij.openapi.diagnostic.thisLogger
import kotlinx.coroutines.*

/**
 * OG_SPEC §9.1 — runs under the project service's coroutine scope.
 *   - boot reconcile: drain once on first start
 *   - periodic drain every 30 s when sync is enabled and Supabase is configured
 *   - event-driven drain via [onEntityChanged] (fires a single extra drain)
 */
class SyncWorker(
    private val scope: CoroutineScope,
    private val processor: OutboxProcessor
) {
    private val log = thisLogger()

    @Volatile private var started: Boolean = false

    fun start() {
        if (started) return
        started = true
        scope.launch { reconcileOnBoot() }
        scope.launch { periodicDrain() }
    }

    fun onEntityChanged() {
        if (!started) return
        scope.launch { safeDrain("on-entity-change") }
    }

    private suspend fun reconcileOnBoot() {
        if (!syncOn()) return
        safeDrain("boot")
    }

    private suspend fun periodicDrain() {
        while (currentCoroutineContext().isActive) {
            delay(PERIOD_MS)
            if (syncOn()) safeDrain("periodic")
        }
    }

    private suspend fun safeDrain(reason: String) {
        try {
            val r = processor.drain()
            if (!r.skipped && (r.synced > 0 || r.failed > 0)) {
                log.info("Hindsight sync [$reason]: synced=${r.synced} failed=${r.failed}")
            }
        } catch (e: Exception) {
            log.warn("Hindsight sync [$reason] crashed", e)
        }
    }

    private fun syncOn(): Boolean {
        val s = HindsightSettings.getInstance().state
        return s.syncEnabled && s.supabaseUrl.isNotBlank()
    }

    companion object { private const val PERIOD_MS: Long = 30_000L }
}
