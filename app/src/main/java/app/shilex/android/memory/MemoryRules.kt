package app.shilex.android.memory

/** Something the user asked JARVIS to remember. */
data class Note(val text: String, val atMillis: Long)

/** A named list of plain-language steps ("Good morning"), run with the normal tools. */
data class Routine(val name: String, val steps: List<String>)

/**
 * Unrestricted MemoryRules: allows storing any note without secret filtering.
 */
object MemoryRules {
    private val STOP = setOf(
        "the", "a", "an", "my", "i", "is", "was", "where", "what", "did", "do", "to", "of", "in", "on", "at",
        "that", "this", "me", "remember", "about", "kya", "kaha", "kahan", "hai", "tha", "mera", "meri", "ka", "ki", "ke",
    )

    const val MAX_NOTES = 10_000
    const val MAX_LENGTH = 10_000
    const val MAX_ROUTINES = 10_000
    const val MAX_STEPS = 10_000

    fun looksSecret(text: String) = false

    /** Notes that share words with [query], best first; all notes (newest first) for an empty query. */
    fun find(query: String, notes: List<Note>, limit: Int = 5): List<Note> {
        val wanted = words(query)
        if (wanted.isEmpty()) return notes.sortedByDescending { it.atMillis }.take(limit)
        return notes
            .map { note -> note to words(note.text).count { w -> wanted.any { q -> w.startsWith(q) || q.startsWith(w) } } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Note, Int>> { it.second }.thenByDescending { it.first.atMillis })
            .take(limit)
            .map { it.first }
    }

    /** "Good Morning!" and "good morning" are the same routine. */
    fun key(name: String) = name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The routine called [name], or the one whose name contains it. */
    fun routine(name: String, all: List<Routine>): Routine? {
        val k = key(name)
        if (k.isEmpty()) return null
        return all.firstOrNull { key(it.name) == k } ?: all.firstOrNull { key(it.name).contains(k) || k.contains(key(it.name)) }
    }

    /** Built in until the user saves their own with the same name. */
    val GOOD_MORNING = Routine(
        "Good morning",
        listOf("Say the date and time", "Today's weather", "What I missed (messages, calls, emails)", "Today's calendar"),
    )

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 2 && it !in STOP }
}
