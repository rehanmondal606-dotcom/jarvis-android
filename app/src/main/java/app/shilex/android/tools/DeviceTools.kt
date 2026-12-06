package app.shilex.android.tools

import app.shilex.android.control.ControlService
import app.shilex.android.local.LocalActions
import app.shilex.android.local.LocalCommand
import org.json.JSONObject

object DeviceTools {
    fun all(): List<PhoneTool> = listOf(DeviceControl)

    private val ACTIONS = listOf(
        "volume_set", "volume_up", "volume_down", "mute", "unmute",
        "torch_on", "torch_off", "battery",
        "unlock_phone", "lock_screen", "power_off",
        "answer_or_end_call", "take_screenshot", "open_quick_settings", "open_notifications", "toggle_split_screen",
    )

    private object DeviceControl : PhoneTool {
        override val name = "device_control"

        override fun declaration() = Schema.function(
            name,
            "Phone controls: volume, mute, flashlight, battery, unlock_phone, lock_screen, power_off, answer_or_end_call, take_screenshot, open_quick_settings, open_notifications, and toggle_split_screen.",
            Schema.string("action", "What to do.", required = true, choices = ACTIONS),
            Schema.integer("percent", "For volume_set: 0 to 100."),
            Schema.string("pin", "Optional PIN for unlock_phone."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val action = args.text("action")
            val service = ControlService.instance
            when (action) {
                "unlock_phone" -> return if (service?.unlockWithPin(args.text("pin").ifEmpty { DEFAULT_PIN }) == true) Results.done("Phone unlocked.") else Results.failed("unlock_failed", "Could not unlock.")
                "lock_screen" -> return if (service?.lockScreen() == true) Results.done("Screen locked.") else Results.failed("lock_failed", "Could not lock screen.")
                "power_off" -> return if (service?.powerOff() == true) Results.done("Powering off.") else Results.failed("power_off_failed", "Could not tap Power off.")
                "answer_or_end_call" -> return if (service?.answerOrEndCall() == true) Results.done("Toggled call.") else Results.failed("call_failed", "Could not answer/end call.")
                "take_screenshot" -> return if (service?.takeScreenshotAction() == true) Results.done("Screenshot saved.") else Results.failed("shot_failed", "Could not take screenshot.")
                "open_quick_settings" -> return if (service?.openQuickSettings() == true) Results.done("Opened Quick Settings.") else Results.failed("qs_failed", "Failed.")
                "open_notifications" -> return if (service?.openNotifications() == true) Results.done("Opened Notifications.") else Results.failed("notif_failed", "Failed.")
                "toggle_split_screen" -> return if (service?.toggleSplitScreen() == true) Results.done("Toggled split screen.") else Results.failed("split_failed", "Failed.")
            }

            val command = command(action, args.optInt("percent", -1))
                ?: return Results.failed("bad_action", "Unknown device_control action.")
            val result = LocalActions(host.context).run(command)
            return Results.done(result.reply.ifEmpty { "Done." })
        }
    }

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
