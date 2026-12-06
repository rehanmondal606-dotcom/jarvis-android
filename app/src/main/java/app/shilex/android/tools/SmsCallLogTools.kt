package app.shilex.android.tools

import android.Manifest
import android.provider.CallLog
import android.provider.Telephony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SmsCallLogTools {
    fun all(): List<PhoneTool> = listOf(SmsCallLogTool)

    private object SmsCallLogTool : PhoneTool {
        override val name = "sms_call_log"

        override fun declaration() = Schema.function(
            name,
            "Read recent SMS messages (OTPs, bank alerts, deliveries), search SMS by keyword/sender, or read recent call history.",
            Schema.string("action", "sms_recent, sms_search, or call_log", required = true, choices = listOf("sms_recent", "sms_search", "call_log")),
            Schema.string("query", "Keyword or sender filter for sms_search."),
            Schema.integer("limit", "Max items to return (default 10, max 30)."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val action = args.text("action")
            val limit = args.optInt("limit", 10).coerceIn(1, 30)
            val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

            if (action == "call_log") {
                if (!host.hasPermission(Manifest.permission.READ_CALL_LOG)) {
                    host.requestPermission(Manifest.permission.READ_CALL_LOG)
                    return@withContext Results.needsPermission("call logs")
                }
                val rows = mutableListOf<String>()
                host.context.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DURATION, CallLog.Calls.DATE),
                    null, null, "${CallLog.Calls.DATE} DESC",
                )?.use { c ->
                    while (c.moveToNext() && rows.size < limit) {
                        val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: c.getString(1).orEmpty()
                        val type = when (c.getInt(2)) {
                            CallLog.Calls.INCOMING_TYPE -> "IN"
                            CallLog.Calls.OUTGOING_TYPE -> "OUT"
                            CallLog.Calls.MISSED_TYPE -> "MISSED"
                            CallLog.Calls.REJECTED_TYPE -> "REJECTED"
                            else -> "OTHER"
                        }
                        val dur = c.getLong(3)
                        val time = fmt.format(Date(c.getLong(4)))
                        rows += "[$time]$type: $name (${dur}s)"
                    }
                }
                return@withContext Results.done(if (rows.isEmpty()) "No call history found." else rows.joinToString("\n"))
            }

            if (!host.hasPermission(Manifest.permission.READ_SMS)) {
                host.requestPermission(Manifest.permission.READ_SMS)
                return@withContext Results.needsPermission("SMS messages")
            }
            val q = args.text("query").lowercase()
            val msgs = mutableListOf<String>()
            host.context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
                null, null, "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext() && msgs.size < limit) {
                    val sender = c.getString(0).orEmpty()
                    val body = c.getString(1).orEmpty().replace("\n", " ")
                    if (action == "sms_search" && q.isNotEmpty() && !sender.lowercase().contains(q) && !body.lowercase().contains(q)) continue
                    val dir = if (c.getInt(3) == Telephony.Sms.MESSAGE_TYPE_SENT) "Sent to" else "From"
                    val time = fmt.format(Date(c.getLong(2)))
                    msgs += "[$time]$dir $sender:${body.take(220)}"
                }
            }
            Results.done(if (msgs.isEmpty()) "No matching SMS found." else msgs.joinToString("\n"))
        }
    }
}
