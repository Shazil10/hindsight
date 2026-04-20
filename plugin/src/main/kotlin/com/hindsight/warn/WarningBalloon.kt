package com.hindsight.warn

import com.hindsight.retrieval.RankedAttempt
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project

/**
 * OG_SPEC §5.2 — the human-facing warning.
 * Uses the `Hindsight.Warnings` NotificationGroup registered in plugin.xml.
 */
object WarningBalloon {

    fun show(project: Project, ranked: List<RankedAttempt>) {
        if (ranked.isEmpty()) return
        val top = ranked.first()
        val n = ranked.size
        val title = "Hindsight · $n similar prior attempt${if (n > 1) "s" else ""}"
        val content = buildContent(top)
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Hindsight.Warnings")
            .createNotification(title, content, NotificationType.WARNING)
            .notify(project)
    }

    private fun buildContent(top: RankedAttempt): String = buildString {
        val summary = top.candidate.summary ?: "(no summary yet — embedding still pending)"
        append(escapeHtml(summary))
        append("<br><small>")
        append("by ").append(escapeHtml(top.candidate.actorName))
        append(" · ")
        val refTs = top.candidate.endedAt ?: top.candidate.startedAt
        append(relativeTime(System.currentTimeMillis() - refTs))
        append(" · status: ").append(top.candidate.status.wire)
        append("</small>")
    }

    private fun relativeTime(ageMs: Long): String = when {
        ageMs < 60_000L -> "just now"
        ageMs < 60 * 60_000L -> "${ageMs / 60_000L}m ago"
        ageMs < 24 * 60 * 60_000L -> "${ageMs / (60 * 60_000L)}h ago"
        else -> "${ageMs / (24 * 60 * 60_000L)}d ago"
    }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
