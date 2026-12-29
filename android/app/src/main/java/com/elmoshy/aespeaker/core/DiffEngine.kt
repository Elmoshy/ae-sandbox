package com.elmoshy.aespeaker.core

/**
 * Computes the minimal live-typing delta between the previous and current text
 * inside an EditText so Arabic/English IME edits and Backspace fire immediately.
 */
object DiffEngine {
    data class TextDelta(
        val backspaces: Int,
        val inserted: String,
    )

    fun diff(previous: String, current: String): TextDelta {
        var prefix = 0
        val minLen = minOf(previous.length, current.length)
        while (prefix < minLen && previous[prefix] == current[prefix]) {
            prefix++
        }
        // Avoid splitting UTF-16 surrogate pairs (e.g. emojis)
        if (prefix > 0 && Character.isHighSurrogate(previous[prefix - 1])) {
            prefix--
        }
        val removed = previous.codePointCount(prefix, previous.length)
        val inserted = if (prefix < current.length) current.substring(prefix) else ""
        return TextDelta(backspaces = removed, inserted = inserted)
    }
}
