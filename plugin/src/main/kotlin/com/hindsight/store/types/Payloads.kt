package com.hindsight.store.types

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("t")
sealed interface EventPayload {

    @Serializable @SerialName("task_start")
    data class TaskStart(val title: String?, val source: String) : EventPayload

    @Serializable @SerialName("task_end")
    data class TaskEnd(val resolution: String) : EventPayload

    @Serializable @SerialName("checkpoint")
    data class Checkpoint(val fileHashes: Map<String, String>) : EventPayload

    @Serializable @SerialName("agent_apply")
    data class AgentApply(
        val prompt: String? = null,
        val files: List<TouchedFile>,
        val agentName: String
    ) : EventPayload

    @Serializable @SerialName("human_edit")
    data class HumanEdit(val files: List<TouchedFile>) : EventPayload

    @Serializable @SerialName("test_run")
    data class TestRun(
        val framework: String,
        val passed: Int,
        val failed: Int,
        val failing: List<String>,
        val durationMs: Long
    ) : EventPayload

    @Serializable @SerialName("build_run")
    data class BuildRun(
        val success: Boolean,
        val errors: List<BuildError>,
        val durationMs: Long
    ) : EventPayload

    @Serializable @SerialName("revert")
    data class Revert(
        val checkpointId: String,
        val filesAffected: List<String>
    ) : EventPayload

    @Serializable @SerialName("annotation")
    data class Annotation(val text: String) : EventPayload
}

@Serializable
data class TouchedFile(
    val path: String,
    val addedLines: Int,
    val removedLines: Int,
    val lineRanges: List<List<Int>> = emptyList(),
    val contentHashAfter: String
)

@Serializable
data class BuildError(
    val file: String,
    val line: Int? = null,
    val message: String
)
