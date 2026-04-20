package com.hindsight.actions

import com.hindsight.HindsightProjectService
import com.hindsight.store.types.*
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.Messages

/**
 * Menu: Tools → Hindsight → ...
 *
 * Each action is a tiny shim over `HindsightProjectService`. Grouped here for
 * compactness; action ids registered in plugin.xml.
 */

private fun AnActionEvent.serviceOrNull() =
    project?.let { HindsightProjectService.getInstance(it) }

abstract class HindsightAction : AnAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }
}

class StartTaskAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val svc = HindsightProjectService.getInstance(project)
        val title = Messages.showInputDialog(
            project, "Task title (optional):", "Start Hindsight Task", null
        )?.trim()?.takeIf { it.isNotEmpty() }
        val task = svc.taskManager.startNew(source = "human", actor = "system", title = title)
        Messages.showInfoMessage(project,
            "Started task ${task.id.value.take(8)}${if (title != null) ": $title" else ""}",
            "Hindsight")
    }
}

class CloseTaskSuccessAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val closed = HindsightProjectService.getInstance(project).taskManager.closeCurrent("success")
        Messages.showInfoMessage(project,
            if (closed != null) "Closed task ${closed.id.value.take(8)} as successful."
            else "No ongoing task to close.",
            "Hindsight")
    }
}

class CloseTaskAbandonedAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val closed = HindsightProjectService.getInstance(project).taskManager.closeCurrent("abandoned")
        Messages.showInfoMessage(project,
            if (closed != null) "Closed task ${closed.id.value.take(8)} as abandoned."
            else "No ongoing task to close.",
            "Hindsight")
    }
}

class CheckpointNowAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val svc = HindsightProjectService.getInstance(project)
        val checkpoint = svc.checkpointManager.snapshot()
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.CHECKPOINT,
            actor = "system",
            payload = checkpoint
        )
        Messages.showInfoMessage(project,
            "Checkpoint recorded (${checkpoint.fileHashes.size} files).",
            "Hindsight")
    }
}

class RevertToLastCheckpointAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        // Stage 2 scope: write a revert *event* so the deriver marks the
        // open attempt REVERTED. Actual file restoration uses IDE Local History
        // (outside this plugin's scope — we're recording, not rewinding).
        val svc = HindsightProjectService.getInstance(project)
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")
        val open = svc.openAttempt(task.id)
        val files = open?.let { svc.attemptFiles(it.id) }?.map { it.path } ?: emptyList()
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.REVERT,
            actor = "system",
            payload = EventPayload.Revert(checkpointId = "manual", filesAffected = files)
        )
        Messages.showInfoMessage(project,
            "Revert recorded. Use Local History (VCS → Local History) to actually restore files.",
            "Hindsight")
    }
}

class MarkLastEditAsAgentAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val svc = HindsightProjectService.getInstance(project)
        val updated = svc.rewriteLastEditActor(toAgent = true)
        Messages.showInfoMessage(project,
            if (updated) "Marked last edit as agent." else "No recent edit to re-label.",
            "Hindsight")
    }
}

class MarkLastEditAsHumanAction : HindsightAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val svc = HindsightProjectService.getInstance(project)
        val updated = svc.rewriteLastEditActor(toAgent = false)
        Messages.showInfoMessage(project,
            if (updated) "Marked last edit as human." else "No recent edit to re-label.",
            "Hindsight")
    }
}
