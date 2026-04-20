package com.hindsight.util

import com.github.luben.zstd.Zstd as ZstdLib

/**
 * Artifact compression per OG_SPEC decision #18 — 256KB cap post-zstd,
 * binary-search the largest prefix that fits when the full input exceeds it.
 */
object Zstd {
    const val CAP_POST_ZSTD: Int = 256 * 1024

    fun compress(bytes: ByteArray, level: Int = 3): ByteArray = ZstdLib.compress(bytes, level)

    fun decompress(compressed: ByteArray): ByteArray {
        val originalSize = ZstdLib.getFrameContentSize(compressed)
        require(originalSize >= 0) { "zstd frame missing content size; input is not self-describing" }
        return ZstdLib.decompress(compressed, originalSize.toInt())
    }

    fun compressWithCap(bytes: ByteArray, cap: Int = CAP_POST_ZSTD): CompressedArtifact {
        val compressed = compress(bytes)
        if (compressed.size <= cap) {
            return CompressedArtifact(compressed, bytes.size, truncated = false)
        }
        val fitSize = largestPrefixUnderCap(bytes, cap)
        val truncatedBody = bytes.copyOfRange(0, fitSize) + TRUNCATION_MARKER
        return CompressedArtifact(compress(truncatedBody), bytes.size, truncated = true)
    }

    private fun largestPrefixUnderCap(bytes: ByteArray, cap: Int): Int {
        var lo = 0
        var hi = bytes.size
        var best = 0
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val c = compress(bytes.copyOfRange(0, mid))
            if (c.size + TRUNCATION_MARKER.size <= cap) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return best
    }

    private val TRUNCATION_MARKER: ByteArray =
        "\n\n[--- truncated by hindsight ---]\n".toByteArray(Charsets.UTF_8)
}

data class CompressedArtifact(
    val bytes: ByteArray,
    val originalSize: Int,
    val truncated: Boolean
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is CompressedArtifact && bytes.contentEquals(other.bytes))
    override fun hashCode(): Int = bytes.contentHashCode()
}
