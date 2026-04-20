package com.hindsight.events.hooks

import com.hindsight.HindsightProjectService
import com.hindsight.store.types.*
import com.intellij.openapi.project.Project
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener

/**
 * Fires on git-repo state changes (commit, fetch, branch switch).
 * For Stage 2 we write an `annotation` event carrying the new branch + head SHA —
 * enough to preserve ordering / provenance. Richer mapping (task_end on main commits,
 * attempt → ACCEPTED on commit-touching-attempt-files) lands in Stage 3/4.
 */
class VcsHook(private val project: Project) : GitRepositoryChangeListener {

    @Volatile private var lastBranch: String? = null
    @Volatile private var lastHeadSha: String? = null

    override fun repositoryChanged(repository: GitRepository) {
        val branch = repository.currentBranchName
        val head = repository.currentRevision
        if (branch == lastBranch && head == lastHeadSha) return
        lastBranch = branch
        lastHeadSha = head

        val svc = HindsightProjectService.getInstance(project)
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")
        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.ANNOTATION,
            actor = "system",
            payload = EventPayload.Annotation(
                text = "vcs: branch=${branch ?: "?"} head=${head?.take(12) ?: "?"}"
            )
        )
    }
}
