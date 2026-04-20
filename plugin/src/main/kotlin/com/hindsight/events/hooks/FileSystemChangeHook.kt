package com.hindsight.events.hooks

import com.hindsight.HindsightProjectService
import com.hindsight.config.HindsightSettings
import com.hindsight.store.types.*
import com.hindsight.util.Hashing
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent

/**
 * OG_SPEC §2.5 — captures file-system-level writes that bypass IntelliJ's
 * Document API. Codex (and other agents that write files directly with
 * `fs.writeFileSync` or similar) do NOT trigger `DocumentListener`; the plugin
 * only sees their work via the VFS-change topic, which is this hook.
 *
 * Actor is inferred from DB state: if there's an in-progress agent attempt
 * for the current task (which `hindsight_record_intent` just created), the
 * edit is attributed to that agent. Otherwise falls back to the user.
 *
 * Dedupe with DocumentEditHook is intentionally NOT implemented: dupes only
 * happen for user-typed edits that are also saved, and our UI deduplicates
 * file_touches by path. For the primary path (agent writes direct-to-disk),
 * only this hook fires — no double-count.
 */
class FileSystemChangeHook(private val project: Project) : BulkFileListener {

    override fun after(events: List<VFileEvent>) {
        if (ApplicationManager.getApplication().isUnitTestMode) return

        val basePath = project.guessProjectDir()?.path ?: project.basePath ?: return
        val touched = LinkedHashMap<String, TouchedFile>()

        for (e in events) {
            val vf = when (e) {
                is VFileContentChangeEvent -> e.file
                is VFileCreateEvent -> e.file ?: continue
                else -> continue
            }
            if (!vf.isInLocalFileSystem) continue
            if (vf.isDirectory) continue
            if (vf.fileType.isBinary) continue
            if (!vf.path.startsWith(basePath)) continue

            val rel = vf.path.substring(basePath.length).trimStart('/', '\\')
            if (rel.isEmpty() || shouldSkipPath(rel)) continue

            val bytes = try { vf.contentsToByteArray() } catch (_: Throwable) { continue }
            if (bytes.size > MAX_FILE_BYTES) continue

            val lineCount = bytes.count { it == '\n'.code.toByte() }
            val hash = Hashing.sha256Hex(bytes)
            val changeKind = if (e is VFileCreateEvent) ChangeKind.CREATE else ChangeKind.EDIT
            touched[rel] = TouchedFile(
                path = rel,
                addedLines = lineCount,         // approximate — VFS doesn't expose the diff
                removedLines = 0,               // unknown at this layer
                lineRanges = emptyList(),
                contentHashAfter = hash
            ).also { _ ->
                // Store change kind on the side — we'll use it when writing file_touches
                // below via a parallel map.
                changeKinds[rel] = changeKind
            }
        }

        if (touched.isEmpty()) { changeKinds.clear(); return }

        val svc = HindsightProjectService.getInstance(project)
        val actor = detectActor(svc)
        val isAgent = actor.startsWith("agent:")
        val task = svc.taskManager.currentOrStart(
            source = if (isAgent) "agent" else "human",
            actor = actor
        )

        val payload: EventPayload = if (isAgent) {
            EventPayload.AgentApply(
                prompt = null,
                files = touched.values.toList(),
                agentName = actor.removePrefix("agent:")
            )
        } else {
            EventPayload.HumanEdit(files = touched.values.toList())
        }

        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = if (isAgent) EventKind.AGENT_APPLY else EventKind.HUMAN_EDIT,
            actor = actor,
            payload = payload
        )
        changeKinds.clear()
    }

    /**
     * Attribution strategy:
     *   1. If in-process agent window signal is set → use that.
     *   2. If current ongoing task has an in-progress AGENT attempt → use it
     *      (covers the MCP `record_intent` flow).
     *   3. Otherwise, fall back to the user's display name.
     */
    private fun detectActor(svc: HindsightProjectService): String {
        // In-process window (Stage 3 hook; currently unused, but respected here)
        if (com.hindsight.events.ActorDetector.isAgentApplying()) {
            return com.hindsight.events.ActorDetector.detectActorForEdit()
        }
        // DB-backed signal
        val task = svc.currentOngoingTask() ?: return fallback()
        val open = try { svc.openAttempt(task.id) } catch (_: Throwable) { null }
        return if (open != null && open.actorType == ActorType.AGENT) {
            "agent:${open.actorName}"
        } else {
            fallback()
        }
    }

    private fun fallback(): String = HindsightSettings.getInstance().state.displayName

    private fun shouldSkipPath(rel: String): Boolean {
        if (rel.startsWith(".idea") || rel.startsWith(".git") ||
            rel.startsWith(".vscode") || rel.startsWith(".hindsight")
        ) return true
        for (seg in SKIP_SEGMENTS) {
            if (rel.contains("/$seg/") || rel.startsWith("$seg/") || rel == seg) return true
        }
        return false
    }

    // Small side-channel for capturing the change kind per path inside `after()`.
    // Not thread-shared; `after` is called on a single thread per event batch.
    private val changeKinds = HashMap<String, ChangeKind>()

    companion object {
        private const val MAX_FILE_BYTES: Int = 1_000_000
        private val SKIP_SEGMENTS: Set<String> = setOf(
            "node_modules", "build", "dist", ".gradle", ".next",
            "target", "venv", ".venv", "__pycache__", ".mypy_cache", "out", ".vercel",
            "coverage", ".cache"
        )
    }
}
