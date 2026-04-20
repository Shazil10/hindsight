package com.hindsight.tasks

import com.hindsight.events.EventWriter
import com.hindsight.store.repositories.TaskRepository
import com.hindsight.store.types.*

/**
 * OG_SPEC §4.3 — maintains the "one ongoing task per project" invariant.
 * On `startNew`, any currently-ongoing task is first closed as `abandoned`
 * via an auto-written `task_end` event, then a new task + `task_start` event
 * are appended.
 */
class TaskManager(
    private val projectId: ProjectId,
    private val branchProvider: () -> String?,
    private val tasks: TaskRepository,
    private val writer: EventWriter
) {
    fun currentOrStart(source: String = "human", actor: String = "system", title: String? = null): Task =
        tasks.findOngoingByProject(projectId) ?: startNew(source, actor, title)

    fun startNew(source: String = "human", actor: String = "system", title: String? = null): Task {
        tasks.findOngoingByProject(projectId)?.let { existing ->
            writer.writeNew(
                taskId = existing.id,
                kind = EventKind.TASK_END,
                actor = "system",
                payload = EventPayload.TaskEnd(resolution = "abandoned")
            )
        }

        val now = System.currentTimeMillis()
        val task = Task(
            id = TaskId(newUuidV7()),
            projectId = projectId,
            title = title,
            source = source,
            branch = branchProvider(),
            createdAt = now,
            closedAt = null,
            status = TaskStatus.ONGOING
        )
        tasks.insert(task)
        writer.writeNew(
            taskId = task.id,
            kind = EventKind.TASK_START,
            actor = actor,
            payload = EventPayload.TaskStart(title = title, source = source),
            ts = now
        )
        return task
    }

    fun closeCurrent(resolution: String): Task? {
        val task = tasks.findOngoingByProject(projectId) ?: return null
        writer.writeNew(
            taskId = task.id,
            kind = EventKind.TASK_END,
            actor = "system",
            payload = EventPayload.TaskEnd(resolution = resolution)
        )
        return task
    }
}
