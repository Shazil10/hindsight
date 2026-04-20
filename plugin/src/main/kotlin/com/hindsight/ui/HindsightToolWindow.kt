package com.hindsight.ui

import com.hindsight.HindsightProjectService
import com.hindsight.store.types.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.*

/**
 * OG_SPEC §2.8 — `hindsight.TimelineToolWindow` anchored right.
 *
 * Layout:
 *   ┌ status bar — current task + open attempt summary                      ┐
 *   ├ toolbar — Start / Close OK / Close Abandoned / Checkpoint / Revert    ┤
 *   │ attempt list │ attempt detail                                         │
 *   └ footer — "N embeddings awaiting" ─────────────────────────────────────┘
 */
class HindsightToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = TimelinePanel(project)
        val content = toolWindow.contentManager.factory.createContent(panel, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

internal class TimelinePanel(private val project: Project) : JPanel(BorderLayout()) {

    private val listModel = DefaultListModel<Attempt>()
    private val list = JBList(listModel).apply {
        cellRenderer = AttemptRowRenderer()
        selectionMode = ListSelectionModel.SINGLE_SELECTION
    }
    private val detail = AttemptDetailPanel(project)
    private val footer = JLabel(" ").apply { border = JBUI.Borders.empty(4, 8) }
    private val statusLabel = JLabel("<html><i>No ongoing task.</i></html>")

    init {
        background = UIManager.getColor("Panel.background")

        // Status bar
        val status = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 10, 4, 10)
            add(statusLabel, BorderLayout.CENTER)
        }

        // Toolbar — one-click shortcuts into the actions
        val toolbar = JPanel(FlowLayout(FlowLayout.LEFT, 4, 4))
        toolbar.add(smallButton("Start Task") { onStartTask() })
        toolbar.add(smallButton("Close ✓") { onCloseTask("success") })
        toolbar.add(smallButton("Close ✗") { onCloseTask("abandoned") })
        toolbar.add(JSeparator(JSeparator.VERTICAL).apply { preferredSize = java.awt.Dimension(1, 20) })
        toolbar.add(smallButton("Checkpoint") { onCheckpoint() })
        toolbar.add(smallButton("Revert") { onRevert() })
        toolbar.add(JSeparator(JSeparator.VERTICAL).apply { preferredSize = java.awt.Dimension(1, 20) })
        toolbar.add(smallButton("Mark as Agent") { onMarkActor(toAgent = true) })
        toolbar.add(smallButton("Mark as Human") { onMarkActor(toAgent = false) })
        toolbar.add(JSeparator(JSeparator.VERTICAL).apply { preferredSize = java.awt.Dimension(1, 20) })
        toolbar.add(smallButton("Refresh") { reload() })

        val topStack = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(status)
            add(toolbar)
        }
        add(topStack, BorderLayout.NORTH)

        val splitter = OnePixelSplitter(false, 0.55f)
        splitter.firstComponent = JBScrollPane(list)
        splitter.secondComponent = detail
        add(splitter, BorderLayout.CENTER)

        add(footer, BorderLayout.SOUTH)

        list.addListSelectionListener {
            if (!it.valueIsAdjusting) detail.show(list.selectedValue)
        }

        reload()

        val svc = HindsightProjectService.getInstance(project)
        svc.eventBus.subscribe { _ ->
            ApplicationManager.getApplication().invokeLater { reload() }
        }
    }

    private fun smallButton(label: String, action: () -> Unit): JButton =
        JButton(label).apply {
            margin = JBUI.insets(2, 8)
            putClientProperty("JButton.buttonType", "roundRect")
            addActionListener { action() }
        }

    private fun reload() {
        val svc = HindsightProjectService.getInstance(project)
        val selected = list.selectedValue?.id

        // Attempts
        val attempts = try { svc.listAttemptsForProject(limit = 100) } catch (_: Throwable) { emptyList() }
        listModel.clear()
        attempts.forEach(listModel::addElement)
        if (selected != null) {
            val newIdx = attempts.indexOfFirst { it.id == selected }
            if (newIdx >= 0) list.selectedIndex = newIdx
        }

        // Status bar
        val task = try { svc.currentOngoingTask() } catch (_: Throwable) { null }
        val openAttempt = task?.let { try { svc.openAttempt(it.id) } catch (_: Throwable) { null } }
        val events = task?.let { try { svc.countEventsForTask(it.id) } catch (_: Throwable) { 0 } } ?: 0
        statusLabel.text = buildStatus(task, openAttempt, events)

        // Footer
        val pending = try { svc.countPendingEmbeddings() } catch (_: Throwable) { 0 }
        footer.text = if (pending > 0) "$pending attempts awaiting embedding" else " "
    }

    private fun buildStatus(task: Task?, attempt: Attempt?, eventCount: Int): String {
        if (task == null) return "<html><i>No ongoing task — click <b>Start Task</b> to begin.</i></html>"
        val title = task.title?.takeIf { it.isNotBlank() } ?: "(untitled)"
        val branch = task.branch?.takeIf { it.isNotBlank() }?.let { " · branch <code>$it</code>" } ?: ""
        val attemptInfo = if (attempt == null) "no open attempt"
        else "open attempt: <b>[${attempt.status.wire}]</b> ${attempt.actorType.wire}:${escape(attempt.actorName)} · ${attempt.fileCount} files · +${attempt.linesAdded}/-${attempt.linesRemoved}"
        return "<html><b>Task</b>: ${escape(title)} · $eventCount events$branch<br><small>$attemptInfo</small></html>"
    }

    // --- action bindings ------------------------------------------------

    private fun onStartTask() {
        val title = Messages.showInputDialog(project, "Task title (optional):", "Start Task", null)
            ?.trim()?.takeIf { it.isNotEmpty() }
        val svc = HindsightProjectService.getInstance(project)
        svc.taskManager.startNew(source = "human", actor = "system", title = title)
        reload()
    }

    private fun onCloseTask(resolution: String) {
        val svc = HindsightProjectService.getInstance(project)
        val closed = svc.taskManager.closeCurrent(resolution)
        if (closed == null) {
            Messages.showInfoMessage(project, "No ongoing task to close.", "Hindsight")
        }
        reload()
    }

    private fun onCheckpoint() {
        val svc = HindsightProjectService.getInstance(project)
        val checkpoint = svc.checkpointManager.snapshot()
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.CHECKPOINT,
            actor = "system",
            payload = checkpoint
        )
        reload()
    }

    private fun onRevert() {
        val svc = HindsightProjectService.getInstance(project)
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")
        val open = svc.openAttempt(task.id)
        val files = open?.let { svc.attemptFiles(it.id) }?.map { it.path }?.distinct() ?: emptyList()
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.REVERT,
            actor = "system",
            payload = EventPayload.Revert(checkpointId = "manual", filesAffected = files)
        )
        reload()
    }

    private fun onMarkActor(toAgent: Boolean) {
        val svc = HindsightProjectService.getInstance(project)
        val ok = svc.rewriteLastEditActor(toAgent = toAgent)
        if (!ok) Messages.showInfoMessage(project, "No recent edit to re-label.", "Hindsight")
        reload()
    }

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

internal class AttemptDetailPanel(private val project: Project) : JPanel(BorderLayout()) {
    private val label = JLabel(
        "<html><i>Select an attempt to see details.</i></html>"
    ).apply { verticalAlignment = SwingConstants.TOP; border = JBUI.Borders.empty(12) }

    init { add(label, BorderLayout.CENTER) }

    fun show(attempt: Attempt?) {
        if (attempt == null) {
            label.text = "<html><i>Select an attempt to see details.</i></html>"
            return
        }
        val touches = try {
            HindsightProjectService.getInstance(project).attemptFiles(attempt.id)
        } catch (_: Throwable) { emptyList() }

        // Dedupe per path — sum added/removed so "edited twice" shows once.
        val aggregated = touches.groupBy { it.path }.map { (path, list) ->
            AggregatedTouch(
                path = path,
                addedLines = list.sumOf { it.addedLines },
                removedLines = list.sumOf { it.removedLines },
                changeKinds = list.map { it.changeKind.wire }.distinct()
            )
        }.sortedBy { it.path }

        label.text = buildString {
            append("<html><body style='width:360px'>")
            append("<b>Attempt ").append(attempt.id.value.take(8)).append("</b><br>")
            append("status: <b>").append(attempt.status.wire).append("</b>")
            append(" · actor: ").append(attempt.actorType.wire).append(":").append(escape(attempt.actorName))
            append("<br>")
            append("started: ").append(java.time.Instant.ofEpochMilli(attempt.startedAt))
            attempt.endedAt?.let { append(" · ended: ").append(java.time.Instant.ofEpochMilli(it)) }
            append("<br>")
            append("files: ").append(attempt.fileCount)
            append(" · +").append(attempt.linesAdded).append("/-").append(attempt.linesRemoved)
            append("<br><br>")
            append("<b>Summary</b><br>")
            append(escape(attempt.summary ?: "(pending — embedding state: ${attempt.embeddingState.wire})"))
            append("<br><br>")
            if (aggregated.isNotEmpty()) {
                append("<b>Files touched</b><br>")
                for (t in aggregated.take(20)) {
                    append(" · ").append(escape(t.path))
                    append(" (+").append(t.addedLines).append("/-").append(t.removedLines).append(")")
                    if (t.changeKinds.isNotEmpty() && t.changeKinds != listOf("edit")) {
                        append(" [").append(t.changeKinds.joinToString(",")).append("]")
                    }
                    append("<br>")
                }
            }
            append("</body></html>")
        }
    }

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private data class AggregatedTouch(
        val path: String,
        val addedLines: Int,
        val removedLines: Int,
        val changeKinds: List<String>
    )
}

internal class AttemptRowRenderer : ListCellRenderer<Attempt> {
    private val label = JLabel()

    override fun getListCellRendererComponent(
        list: JList<out Attempt>?,
        value: Attempt?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        val a = value ?: return label
        label.text = buildString {
            append("<html>")
            append("<span style='color:").append(colorFor(a.status)).append("'>[")
            append(a.status.wire.uppercase()).append("]</span> ")
            append("<b>").append(a.actorType.wire).append(":").append(escape(a.actorName)).append("</b>")
            append(" · ").append(relative(a.endedAt ?: a.startedAt))
            append("<br><small>")
            append(escape(a.summary ?: "(no summary yet)"))
            append("</small></html>")
        }
        label.isOpaque = true
        label.border = JBUI.Borders.empty(6, 10)
        label.background = if (isSelected) UIManager.getColor("List.selectionBackground")
            else UIManager.getColor("List.background")
        label.foreground = if (isSelected) UIManager.getColor("List.selectionForeground")
            else UIManager.getColor("List.foreground")
        return label
    }

    private fun colorFor(status: AttemptStatus): String = when (status) {
        AttemptStatus.REVERTED, AttemptStatus.FAILED -> "#cc4b37"
        AttemptStatus.ABANDONED -> "#9da5b4"
        AttemptStatus.ACCEPTED, AttemptStatus.SUPERSEDED -> "#4f9e4b"
        AttemptStatus.IN_PROGRESS -> "#6897bb"
    }

    private fun relative(ts: Long): String {
        val age = System.currentTimeMillis() - ts
        return when {
            age < 60_000L -> "just now"
            age < 60 * 60_000L -> "${age / 60_000L}m ago"
            age < 24 * 60 * 60_000L -> "${age / (60 * 60_000L)}h ago"
            else -> "${age / (24 * 60 * 60_000L)}d ago"
        }
    }

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
