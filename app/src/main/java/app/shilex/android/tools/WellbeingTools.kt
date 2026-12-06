package app.shilex.android.tools

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Calendar

object WellbeingTools {
    fun all(): List<PhoneTool> = listOf(WellbeingTool)

    private object WellbeingTool : PhoneTool {
        override val name = "wellbeing_usage"

        override fun declaration() = Schema.function(
            name,
            "Read Digital Wellbeing screen time and the user's most-used apps for today or the past 7 days.",
            Schema.string("range", "today or week (default: today)", choices = listOf("today", "week")),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val ctx = host.context
            if (!hasUsageAccess(ctx)) {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                return@withContext Results.failed(
                    "usage_access_needed",
                    "Opened Usage Access settings. Please allow JARVIS to read app usage stats and ask again.",
                )
            }

            val range = args.text("range").ifBlank { "today" }
            val now = System.currentTimeMillis()
            val start = if (range == "week") {
                now - 7L * 24 * 60 * 60 * 1000
            } else {
                Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }

            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now).orEmpty()
            val totals = LinkedHashMap<String, Long>()
            for (s in stats) {
                val ms = s.totalTimeInForeground
                if (ms > 0) totals[s.packageName] = (totals[s.packageName] ?: 0L) + ms
            }

            if (totals.isEmpty()) {
                return@withContext Results.done("No app usage recorded for $range yet.")
            }

            val pm = ctx.packageManager
            val ranked = totals.entries
                .sortedByDescending { it.value }
                .take(8)
                .mapIndexed { idx, (pkg, ms) ->
                    val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                    "${idx + 1}. $label — ${formatDuration(ms)}"
                }
            val totalMs = totals.values.sum()
            Results.done("Total screen time ($range): ${formatDuration(totalMs)}\nTop apps:\n${ranked.joinToString("\n")}")
        }

        private fun hasUsageAccess(ctx: Context): Boolean {
            val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

        private fun formatDuration(ms: Long): String {
            val mins = ms / 60_000L
            val h = mins / 60
            val m = mins % 60
            return when {
                h > 0 -> "${h}h ${m}m"
                m > 0 -> "${m}m"
                else -> "<1m"
            }
        }
    }
}
