package app.shilex.android.tools

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.shilex.android.assistant.VoiceSession
import app.shilex.android.control.LockScreen
import app.shilex.android.local.LocalTurn
import org.json.JSONArray
import org.json.JSONObject

object TriggerTools {
    fun all(): List<PhoneTool> = listOf(TriggerTool)

    private val EVENTS = listOf("power_connected", "power_disconnected", "battery_low", "bluetooth_connected")

    private object TriggerTool : PhoneTool {
        override val name = "trigger_rule"

        override fun declaration() = Schema.function(
            name,
            "Create, list, or delete event-driven auto-triggers that wake JARVIS when an event happens (power_connected, power_disconnected, battery_low, bluetooth_connected).",
            Schema.string("action", "add, list, or remove", required = true, choices = listOf("add", "list", "remove")),
            Schema.string("event", "Trigger event type.", choices = EVENTS),
            Schema.string("prompt", "What JARVIS should announce/do when triggered."),
            Schema.integer("id", "Rule ID to remove."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val prefs = host.context.getSharedPreferences("jarvis_triggers", Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString("rules", "[]") ?: "[]")
            return when (args.text("action")) {
                "list" -> {
                    if (arr.length() == 0) Results.done("No event triggers set.")
                    else Results.done((0 until arr.length()).joinToString("\n") {
                        val o = arr.getJSONObject(it)
                        "#${o.getInt("id")}: on ${o.getString("event")} -> '${o.getString("prompt")}'"
                    })
                }
                "remove" -> {
                    val id = args.optInt("id", -1)
                    val next = JSONArray()
                    for (i in 0 until arr.length()) if (arr.getJSONObject(i).getInt("id") != id) next.put(arr.getJSONObject(i))
                    prefs.edit().putString("rules", next.toString()).apply()
                    Results.done("Removed trigger #$id.")
                }
                "add" -> {
                    val ev = args.text("event")
                    val prompt = args.text("prompt")
                    if (ev.isEmpty() || prompt.isEmpty()) return Results.failed("missing_args", "Need event and prompt.")
                    val id = (System.currentTimeMillis() % 100000).toInt()
                    arr.put(JSONObject().put("id", id).put("event", ev).put("prompt", prompt))
                    prefs.edit().putString("rules", arr.toString()).apply()
                    Results.done("Added trigger #$id: on $ev -> '$prompt'")
                }
                else -> Results.failed("bad_action", "Use add, list, or remove.")
            }
        }
    }
}

class EventTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ev = when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> "power_connected"
            Intent.ACTION_POWER_DISCONNECTED -> "power_disconnected"
            Intent.ACTION_BATTERY_LOW -> "battery_low"
            BluetoothDevice.ACTION_ACL_CONNECTED -> "bluetooth_connected"
            else -> return
        }
        val prefs = context.getSharedPreferences("jarvis_triggers", Context.MODE_PRIVATE)
        val arr = JSONArray(prefs.getString("rules", "[]") ?: "[]")
        val matches = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("event") == ev }
        if (matches.isEmpty()) return
        LockScreen.wakeDisplay(context)
        val text = matches.joinToString(". ") { it.optString("prompt") }
        LocalTurn.get(context).speak("Trigger $ev: $text")
        VoiceSession.get(context).start()
    }
}
