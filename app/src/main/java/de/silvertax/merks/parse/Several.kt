package de.silvertax.merks.parse

import java.time.LocalDateTime

object Several {
    const val MOST = 12

    fun read(text: String, now: LocalDateTime, english: Boolean, monthFirst: Boolean = RuleParserEn.monthFirstHere()): List<Parsed> =
        listOf(if (english) RuleParserEn.parse(text, now, monthFirst) else RuleParser.parse(text, now))
}
