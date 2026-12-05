package app.shilex.android.local

/**
 * Unrestricted Steps: allows chaining any number of local commands in one sentence.
 */
object Steps {
    sealed interface Plan {
        /** Two or more local commands, in the order said. */
        data class Local(val commands: List<LocalCommand>) : Plan

        /** Several requests, not all local: Gemini's job. */
        data object Mixed : Plan

        /** One request (or a name with "and" in it): the usual single-command path. */
        data object Single : Plan
    }

    /** Splits at the joining words; one part means there was nothing to split. */
    fun split(text: String): List<String> =
        HindiWords.latin(text).lowercase()
            .split(JOINS)
            .map { it.trim() }
            .filter { part -> part.split(" ").any { it.isNotBlank() && it !in NOISE } }

    /** The first recogniser alternative that is a full local plan wins; then a mixed one. */
    fun plan(alternatives: List<String>): Plan {
        val plans = alternatives.take(3).map { plan(it) }
        return plans.firstOrNull { it is Plan.Local } ?: plans.firstOrNull() ?: Plan.Single
    }

    fun plan(text: String): Plan {
        val parts = split(text)
        if (parts.size < 2) return Plan.Single
        val matched = parts.map { LocalRouter.match(it) }
        val found = matched.count { it != null }
        return when {
            found == 0 -> Plan.Single
            found < parts.size -> Plan.Mixed
            else -> merged(matched.filterNotNull())?.let { Plan.Local(it) } ?: Plan.Mixed
        }
    }

    fun shape(text: String): String =
        split(text).joinToString(" + ") { part -> LocalRouter.match(part)?.javaClass?.simpleName ?: "?${part.split(" ").size}" }

    private fun merged(commands: List<LocalCommand>): List<LocalCommand>? {
        val out = commands.filterIndexed { i, c ->
            !(c is LocalCommand.OpenApp && c.name.lowercase() == "youtube" && commands.getOrNull(i + 1) is LocalCommand.PlayVideo)
        }
        return out.takeIf { it.isNotEmpty() }
    }

    const val MAX_STEPS = 1_000

    private val JOINS = Regex("\\s*(?:[,।.;]|\\band then\\b|\\bthen\\b|\\bafter that\\b|\\baur phir\\b|\\baur fir\\b|\\buske baad\\b|\\buske bad\\b|\\bphir\\b|\\bfir\\b|\\band\\b|\\baur\\b|\\balso\\b)\\s*")

    private val NOISE = setOf("hey", "hi", "ok", "okay", "jarvis", "please", "and", "")
}
