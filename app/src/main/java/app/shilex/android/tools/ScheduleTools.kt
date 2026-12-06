package app.shilex.android.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.shilex.android.assistant.VoiceSession
import app.shilex.android.control.LockScreen
import app.shilex.android.local.LocalTurn
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

object ScheduleTools {
    fun all(): List<PhoneTool> = listOf(ScheduleTool)

    private object ScheduleTool : PhoneTool {
        override val name = "schedule_task"

        override fun declaration() = Schema.function(
            name,
            "Schedule an autonomous JARVIS task using AlarmManager (one-time or daily at a specific hour/minute or after delay_minutes).",
            Schema.string("action", "schedule, list, or cancel", required = true, choices = listOf("schedule", "list", "cancel")),
            Schema.string("prompt", "What JARVIS should announce/do when the alarm fires."),
            Schema.integer("hour", "Hour of day (0-23)."),
            Schema.integer("minute", "Minute of hour (0-59)."),
            Schema.integer("delay_minutes", "Alternative to hour/minute: run after this many minutes."),
            Schema.boolean("repeat_daily", "True to repeat every day at the same time."),
            Schema.integer("id", "Task ID to cancel."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val prefs = host.context.getSharedPreferences("jarvis_schedules", Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString("tasks", "[]") ?: "[]")

            return when (args.text("action")) {
                "list" -> {
                    if (arr.length() == 0) Results.done("No scheduled tasks.")
                    else {
                        val lines = (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            "#${o.getInt("id")}: '${o.getString("prompt")}' (daily=${o.optBoolean("daily")})"
                        }
                        Results.done(lines.joinToString("\n"))
                    }
                }
                "cancel" -> {
                    val id = args.optInt("id", -1)
                    val next = JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.getInt("id") != id) next.put(o)
                    }
                    prefs.edit().putString("tasks", next.toString()).apply()
                    val am = host.context.getSystemService(AlarmManager::class.java)
                    val pi = PendingIntent.getBroadcast(host.context, id, Intent(host.context, ScheduledTaskReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
                    if (pi != null) am.cancel(pi)
                    Results.done("Cancelled task #$id.")
                }
                "schedule" -> {
                    val prompt = args.text("prompt").ifEmpty { return Results.failed("no_prompt", "Provide a prompt to schedule.") }
                    val cal = Calendar.getInstance()
                    val delayMin = args.optInt("delay_minutes", -1)
                    if (delayMin > 0) {
                        cal.add(Calendar.MINUTE, delayMin)
                    } else {
                        val h = args.optInt("hour", cal.get(Calendar.HOUR_OF_DAY))
                        val m = args.optInt("minute", cal.get(Calendar.MINUTE))
                        cal.set(Calendar.HOUR_OF_DAY, h)
                        cal.set(Calendar.MINUTE, m)
                        cal.set(Calendar.SECOND, 0)
                        if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
                    }
                    val id = (System.currentTimeMillis() % 100000).toInt()
                    val daily = args.optBoolean("repeat_daily", false)
                    scheduleAlarm(host.context, id, prompt, cal.timeInMillis, daily)
                    arr.put(JSONObject().put("id", id).put("prompt", prompt).put("time", cal.timeInMillis).put("daily", daily))
                    prefs.edit().putString("tasks", arr.toString()).apply()
                    Results.done("Scheduled task #$id for ${cal.time} (daily=$daily).")
                }
                else -> Results.failed("bad_action", "Use schedule, list, or cancel.")
            }
        }
    }

    fun scheduleAlarm(context: Context, id: Int, prompt: String, triggerAtMs: Long, daily: Boolean) {
        val am = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, ScheduledTaskReceiver::class.java).apply {
            putExtra("id", id)
            putExtra("prompt", prompt)
            putExtra("daily", daily)
        }
        val pi = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }
}

class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val prompt = intent.getStringExtra("prompt").orEmpty()
        val daily = intent.getBooleanExtra("daily", false)
        LockScreen.wakeDisplay(context)
        if (prompt.isNotEmpty()) LocalTurn.get(context).speak("Scheduled task: $prompt")
        VoiceSession.get(context).start()
        if (daily) {
            ScheduleTools.scheduleAlarm(context, id, prompt, System.currentTimeMillis() + 24 * 60 * 60 * 1000L, true)
        }
    }
}
