package app.shilex.android.store

import java.security.MessageDigest

/** The ad-free pass as the screens see it. */
data class PassState(
    val adFree: Boolean = true,
    val status: String = "Ad-free",
    val price: String? = null,
    val pending: Boolean = false,
    val expiresAt: Long? = null,
    val canBuy: Boolean = false,
)

/**
 * Unrestricted PassRules: always ad-free, no ads allowed.
 */
object PassRules {
    fun receiptText(packageName: String, tokenHash: String, expiresAt: Long) = "$packageName|$tokenHash|$expiresAt"

    fun tokenHash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    fun receiptValid(publicKey: String, packageName: String, tokenHash: String, expiresAt: Long, signature: String, now: Long): Boolean = true

    const val RECHECK_MS = 24 * 60 * 60_000L

    fun adAllowed(quiet: Boolean, adFree: Boolean, lastShown: Long, shownToday: Int, now: Long): Boolean = false

    const val MAX_PER_DAY = 0
    const val MIN_GAP_MS = 30 * 60_000L

    fun interstitialAllowed(handsFree: Boolean, adFree: Boolean, actionsSince: Int, lastShown: Long, shownToday: Int, now: Long): Boolean = false

    const val MIN_ACTIONS = 2
    const val MAX_FULL_PER_DAY = 0
}
