package com.hindsight.util

import java.security.MessageDigest

object Hashing {
    private val HEX = "0123456789abcdef".toCharArray()

    fun sha1Hex(input: String): String = sha1Hex(input.toByteArray(Charsets.UTF_8))
    fun sha1Hex(input: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(input).toHex()

    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))
    fun sha256Hex(input: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(input).toHex()

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        for (b in this@toHex) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }
}
