package com.hindsight.store.types

import java.security.SecureRandom
import java.util.UUID

@JvmInline value class TaskId(val value: String)
@JvmInline value class AttemptId(val value: String)
@JvmInline value class EventId(val value: String)
@JvmInline value class ArtifactId(val value: String)
@JvmInline value class FileTouchId(val value: String)
@JvmInline value class OutcomeId(val value: String)
@JvmInline value class TaskLinkId(val value: String)
@JvmInline value class SyncOutboxId(val value: String)
@JvmInline value class ProjectId(val value: String)

object UuidV7 {
    private val rng = SecureRandom()

    fun generate(): String {
        val unixMs = System.currentTimeMillis() and 0xFFFFFFFFFFFFL
        val randA = rng.nextInt(1 shl 12).toLong()
        val randB = rng.nextLong()

        val msb = (unixMs shl 16) or (0x7L shl 12) or randA
        val lsb = (randB and 0x3FFFFFFFFFFFFFFFL) or (0x8L shl 60)

        return UUID(msb, lsb).toString()
    }
}

fun newUuidV7(): String = UuidV7.generate()
