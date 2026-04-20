package com.hindsight.attempts

import com.hindsight.store.types.EventPayload
import com.hindsight.util.Hashing
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * OG_SPEC §2.7 — snapshots SHA-256 of files currently in the project VCS scope.
 * Bounded to [MAX_FILES]; skips binaries and files ≥ [MAX_FILE_BYTES].
 *
 * Used:
 *   - auto before every `agent_apply` event
 *   - manually via `Hindsight → Checkpoint now`
 *
 * Snapshot is stored as an event payload (EventPayload.Checkpoint), not in a separate table.
 */
class CheckpointManager(private val project: Project) {

    fun snapshot(): EventPayload.Checkpoint = runReadActionBlocking {
        val base = project.basePath ?: return@runReadActionBlocking EventPayload.Checkpoint(emptyMap())
        val hashes = LinkedHashMap<String, String>(MAX_FILES)
        val stack = ArrayDeque<VirtualFile>()
        val root = com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByPath(base)
            ?: return@runReadActionBlocking EventPayload.Checkpoint(emptyMap())
        stack.addLast(root)

        while (stack.isNotEmpty() && hashes.size < MAX_FILES) {
            val vf = stack.removeLast()
            if (!vf.isValid) continue
            if (vf.isDirectory) {
                if (vf !== root && shouldSkipDir(vf.name)) continue
                vf.children?.forEach { stack.addLast(it) }
                continue
            }
            if (vf.length > MAX_FILE_BYTES) continue
            if (vf.fileType.isBinary) continue
            val rel = relativize(base, vf.path)
            val hash = try {
                Hashing.sha256Hex(vf.contentsToByteArray())
            } catch (_: Throwable) { continue }
            hashes[rel] = hash
        }

        EventPayload.Checkpoint(hashes)
    }

    private fun relativize(base: String, full: String): String =
        if (full.startsWith(base)) full.substring(base.length).trimStart('/', '\\') else full

    private fun shouldSkipDir(name: String): Boolean =
        name.startsWith(".") || name in SKIP_DIRS

    companion object {
        const val MAX_FILES: Int = 500
        const val MAX_FILE_BYTES: Long = 1_000_000L

        private val SKIP_DIRS = setOf(
            "node_modules", "build", "dist", ".gradle", ".idea", ".next",
            "target", "venv", ".venv", "__pycache__", ".mypy_cache",
            "out", ".vercel", ".cache", "coverage"
        )
    }
}
