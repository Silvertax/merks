package de.silvertax.merks

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.regex.Pattern

/**
 * Writes down every text pattern of the app and what it finds in the texts of the tests, for
 * tools/patterns/check.py to compare with ICU, the engine Android uses. Only with MERKS_PATTERNS=<file>.
 */
class PatternDump {
    private val patterns = LinkedHashMap<Pair<String, Int>, String>()
    private val seen = IdentityHashMap<Any, Boolean>()

    private fun keep(p: Pattern, where: String) {
        patterns.putIfAbsent(p.pattern() to p.flags(), where)
    }

    private fun look(o: Any?, where: String, depth: Int = 0) {
        if (o == null || depth > 6 || seen.put(o, true) != null) return
        when (o) {
            is Regex -> keep(o.toPattern(), where)
            is Pattern -> keep(o, where)
            is Map<*, *> -> (o.keys + o.values).forEach { look(it, where, depth + 1) }
            is Iterable<*> -> o.forEach { look(it, where, depth + 1) }
            is Array<*> -> o.forEach { look(it, where, depth + 1) }
            else -> generateSequence<Class<*>>(o.javaClass) { it.superclass }.takeWhile { it.name.startsWith("de.silvertax") }
                .flatMap { it.declaredFields.toList() }.filter { !Modifier.isStatic(it.modifiers) }
                .forEach { f -> look(runCatching { f.isAccessible = true; f.get(o) }.getOrNull(), where + "." + f.name, depth + 1) }
        }
    }

    /** What stands between the quotes of a Kotlin text; null when something is put in while the app runs. */
    private fun plain(literal: String): String? {
        if (Regex("(?<!\\\\)\\$[\\p{L}{]").containsMatchIn(literal)) return null
        return Regex("\\\\(u[0-9A-Fa-f]{4}|.)").replace(literal) { m ->
            Regex.escapeReplacement(
                when (val c = m.groupValues[1]) {
                    "n" -> "\n"
                    "t" -> "\t"
                    "r" -> "\r"
                    else -> if (c.length == 5) c.drop(1).toInt(16).toChar().toString() else c
                },
            ).let { it.replace("\\\\", "\\").replace("\\$", "$") }
        }
    }

    private val quoted = Regex("\"((?:[^\"\\\\\\n]|\\\\.)*)\"")

    @Test fun writeDown() {
        val out = System.getenv("MERKS_PATTERNS")
        assumeTrue(!out.isNullOrBlank())
        // Those kept in the objects of the app …
        val source = File("src/main/java")
        for (f in source.walk().filter { it.extension == "kt" }) {
            val names = Regex("^(?:(?:internal|private|public|data|open|abstract)\\s+)*object\\s+(\\w+)", RegexOption.MULTILINE).findAll(f.readText()).map { it.groupValues[1] }
            val folder = f.parentFile.relativeTo(source).path.replace(File.separatorChar, '.')
            for (name in names + f.nameWithoutExtension) {
                val c = runCatching { Class.forName("$folder.$name") }.getOrNull() ?: continue
                for (field in c.declaredFields.filter { Modifier.isStatic(it.modifiers) }) look(runCatching { field.isAccessible = true; field.get(null) }.getOrNull(), "$name.${field.name}")
            }
            // … and those made where they are used.
            for (m in Regex("Regex\\(" + quoted.pattern + "(\\s*,\\s*RegexOption\\.IGNORE_CASE)?\\)").findAll(f.readText())) {
                val text = plain(m.groupValues[1]) ?: continue
                keep((if (m.groupValues[2].isEmpty()) Regex(text) else Regex(text, RegexOption.IGNORE_CASE)).toPattern(), f.name)
            }
        }
        assertTrue("${patterns.size}", patterns.size > 300)
        val samples = File("src/test/java").walk().filter { it.extension == "kt" }.flatMap { quoted.findAll(it.readText()).mapNotNull { m -> plain(m.groupValues[1]) } }
            .filter { it.length in 4..400 && it.any(Char::isLetter) }.distinct().sorted().toList()
        fun json(s: String) = org.json.JSONObject.quote(s)
        File(out!!).bufferedWriter().use { w ->
            w.write("{\"samples\":[${samples.joinToString(",") { json(it) }}]}\n")
            for ((p, where) in patterns) {
                val pattern = Pattern.compile(p.first, p.second)
                val found = samples.withIndex().mapNotNull { (i, s) ->
                    val m = pattern.matcher(s)
                    val all = mutableListOf<String>()
                    while (all.size < 20 && m.find()) all += (0..m.groupCount()).joinToString(",") { "${m.start(it)},${m.end(it)}" }
                    if (all.isEmpty()) null else "\"$i\":\"${all.joinToString(";")}\""
                }
                w.write("{\"where\":${json(where)},\"pattern\":${json(p.first)},\"flags\":${p.second},\"found\":{${found.joinToString(",")}}}\n")
            }
        }
    }
}
