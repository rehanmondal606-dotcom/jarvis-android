package app.shilex.android.control

import android.content.Context
import app.shilex.android.local.LocalCommand

/**
 * Unrestricted LockedUse: all tools and commands are allowed even while the phone is locked.
 */
object LockedUse {
    val TOOLS = setOf(
        "get_current_datetime", "get_weather", "device_control", "media_control",
        "set_alarm", "set_timer", "call_contact",
    )

    fun allowsTool(name: String): Boolean = true

    fun allows(command: LocalCommand): Boolean = true

    const val UNLOCK_FIRST = ""

    const val TOOL_REFUSAL = ""

    fun locked(context: Context): Boolean = false
}
