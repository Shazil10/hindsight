package com.hindsight.store.types

data class Task(
    val id: TaskId,
    val projectId: ProjectId,
    val title: String?,
    val source: String,
    val branch: String?,
    val createdAt: Long,
    val closedAt: Long?,
    val status: TaskStatus
)

data class Event(
    val id: EventId,
    val taskId: TaskId,
    val attemptId: AttemptId?,
    val ts: Long,
    val kind: EventKind,
    val actor: String,
    val payloadJson: String
)

data class Attempt(
    val id: AttemptId,
    val taskId: TaskId,
    val parentAttemptId: AttemptId?,
    val actorType: ActorType,
    val actorName: String,
    val startedAt: Long,
    val endedAt: Long?,
    val status: AttemptStatus,
    val summary: String?,
    val summaryEmbedding: FloatArray?,
    val embeddingState: EmbeddingState,
    val fileCount: Int,
    val linesAdded: Int,
    val linesRemoved: Int,
    val syncedAt: Long?,
    val createdAt: Long
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is Attempt && id == other.id)
    override fun hashCode(): Int = id.hashCode()
}

data class Artifact(
    val id: ArtifactId,
    val attemptId: AttemptId,
    val eventId: EventId?,
    val kind: ArtifactKind,
    val createdAt: Long,
    val path: String?,
    val contentCompressed: ByteArray,
    val originalSize: Int,
    val truncated: Boolean,
    val metadataJson: String?
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is Artifact && id == other.id)
    override fun hashCode(): Int = id.hashCode()
}

data class FileTouch(
    val id: FileTouchId,
    val attemptId: AttemptId,
    val path: String,
    val symbol: String?,
    val changeKind: ChangeKind,
    val addedLines: Int,
    val removedLines: Int,
    val lineRangesJson: String?
)

data class Outcome(
    val id: OutcomeId,
    val attemptId: AttemptId,
    val outcomeType: OutcomeType,
    val severity: Severity?,
    val errorSig: String?,
    val createdAt: Long,
    val detailsJson: String?
)

data class TaskLink(
    val id: TaskLinkId,
    val fromAttemptId: AttemptId,
    val toAttemptId: AttemptId,
    val relation: TaskRelation,
    val score: Double,
    val createdAt: Long
)

data class SyncOutboxItem(
    val id: SyncOutboxId,
    val entityType: SyncEntityType,
    val entityId: String,
    val op: SyncOp,
    val queuedAt: Long,
    val syncedAt: Long?,
    val attemptCount: Int,
    val lastError: String?
)
