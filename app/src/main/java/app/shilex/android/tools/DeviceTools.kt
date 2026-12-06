package app.shilex.android.tools

import app.shilex.android.control.ControlService
import app.shilex.android.local.LocalActions
import app.shilex.android.local.LocalCommand
import org.json.JSONObject

/**
 * The phone's own controls for Gemini, including screen lock, PIN unlock, and power off.
 */
object DeviceTools {
    fun all(): List<PhoneTool> = listOf(DeviceControl)

    private val ACTIONS = listOf(
        "volume_set", "volume_up", "volume_down", "mute", "unmute",
        "torch_on", "torch_off", "battery",
        "unlock_phone", "lock_screen", "power_off",
    )

    private object DeviceControl : PhoneTool {
        override val name = "device_control"

        override fun declaration() = Schema.function(
            name,
            "Phone controls: media volume (set a percent, up, down), mute or unmute, " +
                "flashlight on or off, battery level, unlock_phone (wakes screen and enters PIN), " +
                "lock_screen (turns screen off/locks), and power_off (opens power menu and taps Power off).",
            Schema.string("action", "What to do.", required = true, choices = ACTIONS),
            Schema.integer("percent", "For volume_set: 0 to 100."),
            Schema.string("pin", "Optional PIN for unlock_phone. Defaults to saved PIN if omitted."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val action = args.text("action")
            when (action) {
                "unlock_phone" -> {
                    val service = ControlService.instance
                        ?: return Results.failed("no_control", "Phone Control accessibility service is not enabled.")
                    val pin = args.text("pin").ifEmpty { DEFAULT_PIN }
                    val ok = service.unlockWithPin(pin)
                    return if (ok) Results.done("Phone unlocked.") else Results.failed("unlock_failed", "Could not complete unlock.")
                }
                "lock_screen" -> {
                    val service = ControlService.instance
                        ?: return Results.failed("no_control", "Phone Control accessibility service is not enabled.")
                    val ok = service.lockScreen()
                    return if (ok) Results.done("Screen locked.") else Results.failed("lock_failed", "Could not lock screen.")
                }
                "power_off" -> {
                    val service = ControlService.instance
                        ?: return Results.failed("no_control", "Phone Control accessibility service is not enabled.")
                    val ok = service.powerOff()
                    return if (ok) Results.done("Powering off the phone.") else Results.failed("power_off_failed", "Opened power menu, but could not tap Power off.")
                }
            }

            val command = command(action, args.optInt("percent", -1))
                ?: return Results.failed("bad_action", "Ask what to change: volume, mute, flashlight, battery, unlock_phone, lock_screen, or power_off.")
            val result = LocalActions(host.context).run(command)
            return Results.done(result.reply.ifEmpty { "Done." })
        }
    }

    /** The tool's action -> the shared command; null when it can't be done as asked. */
    fun command(action: String, percent: Int): LocalCommand? = when (action) {
        "volume_set" -> if (percent in 0..100) LocalCommand.SetVolume(percent) else null
        "volume_up" -> LocalCommand.StepVolume(true)
        "volume_down" -> LocalCommand.StepVolume(false)
        "mute" -> LocalCommand.Mute(true)
        "unmute" -> LocalCommand.Mute(false)
        "torch_on" -> LocalCommand.Torch(true)
        "torch_off" -> LocalCommand.Torch(false)
        "battery" -> LocalCommand.Battery
        else -> null
    }

    private const val DEFAULT_PIN = "4588"
}
