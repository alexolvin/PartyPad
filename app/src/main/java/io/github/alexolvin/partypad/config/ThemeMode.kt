package io.github.alexolvin.partypad.config

/**
 * The «Тема» setting (U1, addendum UX1): System (default) / Light / Dark.
 * Stored in DataStore as [tag] (null == [SYSTEM]); applied immediately without
 * a restart — [resolve] is pure so the JVM tests and the UI share one source.
 */
enum class ThemeMode(val tag: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromTag(tag: String?): ThemeMode =
            entries.firstOrNull { it.tag == tag } ?: SYSTEM
    }

    /** The resolved dark flag for the current system night mode. */
    fun resolve(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}