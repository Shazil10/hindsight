package com.hindsight.events.hooks

import com.hindsight.HindsightProjectService
import com.hindsight.events.ActorDetector
import com.hindsight.store.types.*
import com.hindsight.util.Hashing
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectLocator
import com.intellij.openapi.project.guessProjectDir
import com.intellij.util.Alarm
import java.util.concurrent.ConcurrentHashMap

/**
 * Spec §2.5 — debounced 5s-idle DocumentListener. Accumulates per-document
 * edits; flushes as a single `agent_apply` or `human_edit` event when the
 * user stops typing.
 */
class DocumentEditHook(
    private val project: Project,
    parentDisposable: Disposable
) : DocumentListener {
    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, parentDisposable)
    private val pending = ConcurrentHashMap<Document, Accumulator>()

    override fun documentChanged(event: DocumentEvent) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        val doc = event.document
        val vf = FileDocumentManager.getInstance().getFile(doc) ?: return
        if (!vf.isInLocalFileSystem) return
        if (vf.fileType.isBinary) return
        // Multi-project IDEs: the global multicaster sees all documents. Only
        // react when the document belongs to *this* project.
        val owningProject = ProjectLocator.getInstance().guessProjectForFile(vf)
        if (owningProject != null && owningProject !== project) return

        val acc = pending.computeIfAbsent(doc) { Accumulator(vf.path) }
        acc.addedLines += event.newFragment.count { it == '\n' }
        acc.removedLines += event.oldFragment.count { it == '\n' }

        alarm.cancelAllRequests()
        alarm.addRequest({ flush() }, DEBOUNCE_MS)
    }

    private fun flush() {
        if (pending.isEmpty()) return
        val snapshot = HashMap(pending)
        pending.clear()

        val basePath = project.guessProjectDir()?.path
        val touched = snapshot.values.map { acc ->
            val rel = relativize(basePath, acc.path)
            val hash = try {
                Hashing.sha256Hex(java.io.File(acc.path).readBytes())
            } catch (_: Throwable) { "" }
            TouchedFile(
                path = rel,
                addedLines = acc.addedLines,
                removedLines = acc.removedLines,
                lineRanges = emptyList(),
                contentHashAfter = hash
            )
        }

        val svc = HindsightProjectService.getInstance(project)
        val actor = ActorDetector.detectActorForEdit()
        val isAgent = actor.startsWith("agent:")
        val task = svc.taskManager.currentOrStart(source = if (isAgent) "agent" else "human", actor = actor)

        val payload: EventPayload = if (isAgent) {
            EventPayload.AgentApply(prompt = null, files = touched, agentName = actor.removePrefix("agent:"))
        } else {
            EventPayload.HumanEdit(files = touched)
        }
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = if (isAgent) EventKind.AGENT_APPLY else EventKind.HUMAN_EDIT,
            actor = actor,
            payload = payload
        )
    }

    private fun relativize(base: String?, full: String): String =
        if (base != null && full.startsWith(base)) full.substring(base.length).trimStart('/', '\\') else full

    private class Accumulator(val path: String) {
        var addedLines: Int = 0
        var removedLines: Int = 0
    }

    companion object {
        private const val DEBOUNCE_MS: Int = 5_000
    }
}
