package com.hindsight.sync

import com.hindsight.store.types.ProjectId
import com.hindsight.util.Hashing
import java.security.MessageDigest
import java.util.UUID

/**
 * Per OG_SPEC §B.2 — projectId is UUIDv5 of the normalized git remote URL,
 * falling back to the root-commit SHA, then the project base path, then the
 * project name. The database filename is `sha1(projectId)[:16]`.
 */
object ProjectIdentity {
    val HINDSIGHT_NAMESPACE: UUID =
        UUID.fromString("c3b2d9e4-5f7a-4e2b-9a1d-6c7d8e9f0a1b")

    /**
     * git@github.com:foo/bar.git   -> github.com/foo/bar
     * https://github.com/foo/bar/  -> github.com/foo/bar
     * ssh://git@github.com/foo/bar -> github.com/foo/bar
     */
    fun normalizeGitRemote(url: String): String {
        val trimmed = url.trim()
        return trimmed
            .replace(Regex("""^ssh://(?:[^@]+@)?"""), "")
            .replace(Regex("""^git@([^:]+):"""), "$1/")
            .replace(Regex("""^https?://"""), "")
            .removeSuffix("/")
            .removeSuffix(".git")
            .lowercase()
    }

    fun deriveProjectId(seed: String): ProjectId =
        ProjectId(uuidV5(HINDSIGHT_NAMESPACE, seed).toString())

    fun projectDbHash(projectId: ProjectId): String =
        Hashing.sha1Hex(projectId.value).substring(0, 16)

    private fun uuidV5(namespace: UUID, name: String): UUID {
        val md = MessageDigest.getInstance("SHA-1")
        md.update(uuidToBytes(namespace))
        md.update(name.toByteArray(Charsets.UTF_8))
        val hash = md.digest()

        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte()  // version 5
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte()  // variant RFC 4122

        val msb = longFromBytes(hash, 0)
        val lsb = longFromBytes(hash, 8)
        return UUID(msb, lsb)
    }

    private fun uuidToBytes(uuid: UUID): ByteArray {
        val msb = uuid.mostSignificantBits
        val lsb = uuid.leastSignificantBits
        val out = ByteArray(16)
        for (i in 0 until 8) out[i] = (msb shr (8 * (7 - i))).toByte()
        for (i in 0 until 8) out[i + 8] = (lsb shr (8 * (7 - i))).toByte()
        return out
    }

    private fun longFromBytes(b: ByteArray, off: Int): Long {
        var result = 0L
        for (i in 0 until 8) result = (result shl 8) or ((b[off + i].toInt() and 0xFF).toLong())
        return result
    }
}
