package de.silvertax.merks.parse

/**
 * A photo kept as a note, e.g. a postal receipt: a title and the text worth keeping. Text recognition
 * also reads stains, logos and what shows through thin paper; those scraps stay out. Pure Kotlin, for
 * tests on the JVM.
 */
object PhotoNote {
    /** The most a note from a photo keeps; the whole text stays with the entry anyway. */
    const val MAX = 1500

    private val junk = Regex("^[^\\p{L}\\d(\"„“]+|[^\\p{L}\\d).:!?\"“”]+$")

    /** A line cut down to its words: no runs of spaces, no scraps of symbols or single letters at its ends. */
    private fun tidy(line: String): String {
        var words = line.replace(Regex("\\s+"), " ").trim().replace(junk, "").trim().split(' ').filter { it.isNotEmpty() }
        while (words.size > 1 && words.last().length == 1 && words.last()[0].isLetter()) words = words.dropLast(1)
        return words.joinToString(" ").replace(junk, "").trim()
    }

    /** Whether [line] is plainly words or numbers: enough of them, and mostly letters and digits. */
    private fun plain(line: String): Boolean {
        val chars = line.filter { !it.isWhitespace() }
        if (chars.isEmpty()) return false
        val letters = chars.count { it.isLetter() }
        val digits = chars.count { it.isDigit() }
        if (letters + digits < 0.6f * chars.length) return false
        // One word alone must be a real one; a number must be one to note down.
        val words = line.split(' ').count { w -> w.count { it.isLetter() } >= 2 }
        return when {
            letters >= 4 && (words >= 2 || letters >= 5) -> true
            digits >= 4 -> true
            else -> false
        }
    }

    /** The lines of [text] that are plainly words or numbers, in their order, without repeats; at most [max] characters. */
    fun clean(text: String, max: Int = MAX): String {
        val lines = text.lines().map(::tidy).filter(::plain)
        val kept = mutableListOf<String>()
        var length = 0
        for (line in lines) {
            if (kept.lastOrNull() == line) continue
            if (length + line.length > max) break
            kept += line
            length += line.length + 1
        }
        return kept.joinToString("\n")
    }

    /** A title for a note from [text]: its first line of plain words, shortened at a word; empty without any. */
    fun title(text: String): String {
        val line = text.lines().map(::tidy).firstOrNull { plain(it) && it.count(Char::isLetter) >= it.count(Char::isDigit) } ?: return ""
        if (line.length <= 60) return line
        return line.take(60).substringBeforeLast(' ').trimEnd(',', ';', ':', '-') + " …"
    }
}
