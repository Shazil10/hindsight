package com.hindsight.util

/**
 * Per OG_SPEC §B.1 — stable across cosmetic differences in error text.
 * Two errors with the same shape (paths/line-numbers/ANSI removed, lines sorted,
 * lowercased) produce the same 16-char hex signature.
 */
object ErrorSig {
    private val ANSI = Regex("""\u001B\[[;\d]*m""")
    private val WIN_PATH = Regex("""[A-Za-z]:[\\/][\w/\\.\-]+""")
    private val UNIX_PATH = Regex("""/[\w/\\.\-]+""")
    private val LINE_NUMS = Regex(""":\d+(:\d+)?""")

    fun normalize(raw: String): String =
        raw.lineSequence()
            .filter { it.isNotBlank() }
            .map { it.replace(ANSI, "") }
            .map { it.replace(WIN_PATH, "<path>") }
            .map { it.replace(UNIX_PATH, "<path>") }
            .map { it.replace(LINE_NUMS, ":<n>") }
            .map { it.lowercase() }
            .sorted()
            .joinToString("\n")

    fun of(raw: String): String = Hashing.sha1Hex(normalize(raw)).substring(0, 16)

    fun fromTestFailures(failing: List<String>): String =
        Hashing.sha1Hex(failing.sorted().joinToString("|")).substring(0, 16)
}
