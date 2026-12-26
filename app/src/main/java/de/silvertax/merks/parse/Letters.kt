package de.silvertax.merks.parse

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/**
 * From the bytes of a file to its text. Most are in UTF-8; some programs write UTF-16, and older ones, as of
 * many a town's web site, the way Windows did before those: read as UTF-8, "Müll" would lose its "ü".
 */
object Letters {
    private val WINDOWS: Charset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

    /** UTF-16 when the first bytes of the file, [head], look like it, with or without the mark at its beginning; else null. */
    fun utf16(head: ByteArray): Charset? {
        if (head.size < 4) return null
        fun at(i: Int) = head[i].toInt() and 0xFF
        return when {
            at(0) == 0xFF && at(1) == 0xFE -> Charsets.UTF_16LE
            at(0) == 0xFE && at(1) == 0xFF -> Charsets.UTF_16BE
            at(0) != 0 && at(1) == 0 && at(2) != 0 && at(3) == 0 -> Charsets.UTF_16LE
            at(0) == 0 && at(1) != 0 && at(2) == 0 && at(3) != 0 -> Charsets.UTF_16BE
            else -> null
        }
    }

    /** The text in [bytes], a whole file or a line of one in UTF-8 or as Windows wrote it. */
    fun text(bytes: ByteArray): String {
        utf16(bytes)?.let { return String(bytes, it).removePrefix("\uFEFF") }
        return line(bytes).removePrefix("\uFEFF")
    }

    /** The same for a part of a file that is not in UTF-16. */
    fun line(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, WINDOWS)
    }
}
