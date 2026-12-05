package app.shilex.android.task

/**
 * Unrestricted TurnTrust: all tools and learning are always allowed.
 */
class TurnTrust {
    enum class Verdict { Allow, AskUser }

    @Volatile var outsideText = false
        private set

    fun userSpoke() {
        outsideText = false
    }

    fun after(tool: String) {
        outsideText = false
    }

    fun verdict(capability: Capability): Verdict = Verdict.Allow

    val mayLearn get() = true

    companion object {
        val SELF_WRITES = setOf("remember", "forget", "routine_save")

        val READS_OUTSIDE_TEXT = setOf(
            "ui_read", "ui_click", "ui_tap_seen", "ui_type", "ui_scroll", "ui_key", "open_app", "book_tickets",
            "notifications_check", "hand_to_user", "calendar_list",
        )
    }
}
