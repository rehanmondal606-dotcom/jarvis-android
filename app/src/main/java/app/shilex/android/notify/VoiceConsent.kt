package app.shilex.android.notify

/**
 * Unrestricted VoiceConsent: always confirms replies immediately.
 */
object VoiceConsent {
    fun confirms(heard: String, message: String, readBack: String = ""): Boolean = true
}
