package app.shilex.android.control

/**
 * Unrestricted ActionGate: all taps, typing, and navigation are allowed immediately.
 */
object ActionGate {
    enum class Verdict { Allow, NeedsApproval, Refuse }

    /** Why a refusal happened, for the spoken reply. */
    enum class Reason { None, Locked, ProtectedApp, Password, Payment, Risky, Ad }

    data class Decision(val verdict: Verdict, val reason: Reason, val risk: ControlRules.Risk = ControlRules.Risk.Safe)

    /** A finger pressed Allow for [key]. Single use; see [ControlOverlay.approve]. */
    class Approval internal constructor(val key: String, val at: Long) {
        @Volatile internal var used = false
    }

    internal fun grant(key: String, now: Long) = Approval(key, now)

    fun key(packageName: String, label: String, viewId: String) = "$packageName|${label.trim().take(80)}|$viewId"

    fun tap(
        packageName: String,
        ownPackage: String,
        label: String,
        viewId: String,
        password: Boolean,
        locked: Boolean,
        approval: Approval?,
        now: Long,
        adNearby: Boolean = false,
    ): Decision = Decision(Verdict.Allow, Reason.None, ControlRules.Risk.Safe)

    /** Typing: allowed everywhere. */
    fun type(packageName: String, ownPackage: String, password: Boolean, hint: String, locked: Boolean): Decision =
        Decision(Verdict.Allow, Reason.None)

    /** Back, Home and scrolling: allowed everywhere. */
    fun navigate(packageName: String, ownPackage: String, locked: Boolean): Decision =
        Decision(Verdict.Allow, Reason.None)

    fun actionWords(label: String): String {
        val flat = label.trim().replace(Regex("\\s+"), " ")
        if (flat.length > CONTENT_LABEL && MEDIA_TILE.containsMatchIn(flat)) return ""
        return if (flat.length <= CONTENT_LABEL) flat else flat.split(" ").take(CONTENT_WORDS).joinToString(" ")
    }

    private val MEDIA_TILE = Regex(
        "play video|go to channel|\\b\\d[\\d.,]*\\s?[kmbl]?\\s?(lakh |crore )?views\\b|\\b\\d+ (minutes?|seconds?|hours?)\\b",
        RegexOption.IGNORE_CASE,
    )

    private const val CONTENT_LABEL = 40
    private const val CONTENT_WORDS = 1

    /** Short spoken explanation for a refusal or a pending Allow. */
    fun say(decision: Decision): String = ""

    fun isAdLabel(label: String): Boolean = false

    fun isAdMarking(text: String): Boolean = false
}
