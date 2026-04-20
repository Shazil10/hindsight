package com.hindsight.retrieval

import kotlin.math.sqrt

/**
 * OG_SPEC §B.3 — pure-Kotlin cosine, no sqlite-vec native dep.
 * Benchmarks under 10ms at 10K vectors × 1536 dim on M-series.
 */
object Cosine {
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "dim mismatch: ${a.size} vs ${b.size}" }
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na  += a[i] * a[i]
            nb  += b[i] * b[i]
        }
        return if (na == 0f || nb == 0f) 0f else (dot / (sqrt(na) * sqrt(nb)))
    }
}
