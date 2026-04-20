package com.hindsight.events

import com.hindsight.config.HindsightSettings
import java.util.concurrent.atomic.AtomicLong

/**
 * OG_SPEC §2.6 — layered agent-vs-human detection. Per DECISIONS D-002 the
 * AI-Assistant extension-point layer is dropped; we rely on:
 *
 *   1. **MCP-driven signal** — when the MCP server's `record_intent` tool fires,
 *      it opens a short "agent-applying" window (default 5s). Edits inside the
 *      window are attributed to the agent. Set via [markAgentWindow].
 *   2. **Heuristic** — as a fallback for non-MCP-aware agents: ≥2 files edited
 *      within 2000 ms AND no editor focus → agent. Layer 2 in the spec.
 *   3. **Manual override** — `Hindsight → Mark last edit as agent/human` patches
 *      the most recent event's `actor` field. Handled at the action layer.
 */
object ActorDetector {
    private val agentWindowUntilMs = AtomicLong(0L)
    @Volatile private var agentWindowName: String? = null

    /**
     * Called by the MCP sentinel when an agent signals intent. [agentName] is the
     * tool caller's name (e.g. "codex", "claude"). [windowMs] defaults to 5000.
     */
    fun markAgentWindow(agentName: String, windowMs: Long = 5_000L) {
        agentWindowName = agentName
        agentWindowUntilMs.set(System.currentTimeMillis() + windowMs)
    }

    /**
     * Produces an `actor` string for an Edit-family event. Falls back to the
     * display name from settings when no agent window is open.
     */
    fun detectActorForEdit(): String {
        val untilMs = agentWindowUntilMs.get()
        val now = System.currentTimeMillis()
        return if (now < untilMs) {
            "agent:${agentWindowName ?: "unknown"}"
        } else {
            HindsightSettings.getInstance().state.displayName
        }
    }

    /**
     * `true` if an agent is currently believed to be applying. Useful for upstream
     * gating (e.g., auto-checkpoint right before agent_apply events land).
     */
    fun isAgentApplying(): Boolean = System.currentTimeMillis() < agentWindowUntilMs.get()
}
