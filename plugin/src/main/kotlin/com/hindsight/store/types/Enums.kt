package com.hindsight.store.types

enum class EventKind(val wire: String) {
    TASK_START("task_start"),
    TASK_END("task_end"),
    CHECKPOINT("checkpoint"),
    AGENT_APPLY("agent_apply"),
    HUMAN_EDIT("human_edit"),
    TEST_RUN("test_run"),
    BUILD_RUN("build_run"),
    REVERT("revert"),
    ANNOTATION("annotation");

    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class AttemptStatus(val wire: String) {
    IN_PROGRESS("in_progress"),
    ACCEPTED("accepted"),
    FAILED("failed"),
    REVERTED("reverted"),
    ABANDONED("abandoned"),
    SUPERSEDED("superseded");

    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class ActorType(val wire: String) {
    AGENT("agent"), HUMAN("human"), MIXED("mixed");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class ArtifactKind(val wire: String) {
    PROMPT("prompt"), DIFF("diff"), TEST_OUTPUT("test_output"),
    BUILD_OUTPUT("build_output"), STACK_TRACE("stack_trace"), NOTE("note");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class ChangeKind(val wire: String) {
    CREATE("create"), EDIT("edit"), DELETE("delete"), RENAME("rename");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class OutcomeType(val wire: String) {
    TESTS_PASSED("tests_passed"),
    TESTS_FAILED("tests_failed"),
    BUILD_FAILED("build_failed"),
    BUILD_PASSED("build_passed"),
    REVERTED("reverted"),
    COMMITTED("committed"),
    MANUAL_ACCEPT("manual_accept");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class TaskStatus(val wire: String) {
    ONGOING("ongoing"), CLOSED_SUCCESS("closed_success"), CLOSED_ABANDONED("closed_abandoned");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class EmbeddingState(val wire: String) {
    NONE("none"), PENDING("pending"), READY("ready"), FAILED("failed");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class Severity(val wire: String) {
    LOW("low"), MEDIUM("medium"), HIGH("high");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class SyncEntityType(val wire: String) {
    TASK("task"), ATTEMPT("attempt"), FILE_TOUCH("file_touch"), OUTCOME("outcome");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class SyncOp(val wire: String) {
    INSERT("insert"), UPDATE("update");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}

enum class TaskRelation(val wire: String) {
    SIMILAR_TO("similar_to"), SUPERSEDES("supersedes"), RETRIES("retries"), RESURRECTS("resurrects");
    companion object { fun fromWire(s: String) = entries.first { it.wire == s } }
}
