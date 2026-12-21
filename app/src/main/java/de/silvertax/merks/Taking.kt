package de.silvertax.merks

/**
 * What a new entry is to be, by where it was started: from what is coming up, whatever the words say;
 * from the notes tab or the notes widget, a note; from the birthdays tab, a birthday.
 */
enum class Taking {
    ANYTHING, NOTE, BIRTHDAY;

    companion object {
        const val EXTRA = "de.silvertax.merks.extra.TAKING"

        fun from(name: String?): Taking = entries.find { it.name == name } ?: ANYTHING
    }
}
