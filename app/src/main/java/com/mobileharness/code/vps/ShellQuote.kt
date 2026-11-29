package com.mobileharness.code.vps

/**
 * POSIX shell quoting for remote command construction.
 *
 * Commands sent to a VPS are built by concatenation in a few places (paths, working directories,
 * agent binaries). Interpolating a raw value there would be a command-injection hole, so every
 * dynamic value goes through [single], which wraps it in single quotes and escapes embedded quotes by
 * closing, escaping and reopening — the only portable-safe form for POSIX `sh`.
 */
object ShellQuote {

    /** Quotes [value] as a single POSIX shell word. Empty input yields `''`. */
    fun single(value: String): String {
        val builder = StringBuilder(value.length + 2)
        builder.append('\'')
        for (ch in value) {
            if (ch == '\'') builder.append("'\\''") else builder.append(ch)
        }
        builder.append('\'')
        return builder.toString()
    }

    /** `true` when [value] already consists of characters that need no quoting. */
    fun isSafeBare(value: String): Boolean =
        value.isNotEmpty() && value.all { it.isLetterOrDigit() || it in "._-/:@+" }
}
