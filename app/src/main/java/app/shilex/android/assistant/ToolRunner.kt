package app.shilex.android.assistant

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.shilex.android.Branding
import app.shilex.android.Diag
import app.shilex.android.MainActivity
import app.shilex.android.local.ActivityLog
import app.shilex.android.local.LocalActions
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalTurn
import app.shilex.android.local.MediaKey
import app.shilex.android.local.NavRouter
import app.shilex.android.local.SkippedSteps
import app.shilex.android.local.Steps
import app.shilex.android.learn.Habits
import app.shilex.android.data.Settings as AppSettings
import app.shilex.android.R
import app.shilex.android.control.ControlService
import app.shilex.android.live.FunctionCall
import app.shilex.android.live.FunctionResult
import app.shilex.android.tools.AppTools
import app.shilex.android.tools.BookingTools
import app.shilex.android.tools.CalendarTools
import app.shilex.android.tools.ClockTools
import app.shilex.android.tools.CommsTools
import app.shilex.android.tools.DeviceTools
import app.shilex.android.tools.ClipboardTools
import app.shilex.android.tools.FileTools
import app.shilex.android.tools.GestureTools
import app.shilex.android.tools.ScheduleTools
import app.shilex.android.tools.HttpTools
import app.shilex.android.tools.SystemTools
import app.shilex.android.tools.TriggerTools
import app.shilex.android.tools.AppManagerTools
import app.shilex.android.tools.SmsCallLogTools
import app.shilex.android.tools.AudioRecorderTools
import app.shilex.android.tools.WellbeingTools
import app.shilex.android.tools.FaceIdTools
import app.shilex.android.tools.NetworkTools
import app.shilex.android.tools.ShareMediaTools
import app.shilex.android.tools.NotesVaultTools
import app.shilex.android.tools.DeviceAdminTools
import app.shilex.android.tools.SelfEvolveTools
import app.shilex.android.tools.InfoTools
import app.shilex.android.tools.MailTools
import app.shilex.android.tools.MediaTools
import app.shilex.android.tools.MemoryTools
import app.shilex.android.tools.NotifyTools
import app.shilex.android.tools.ReminderTools
import app.shilex.android.tools.Results
import app.shilex.android.tools.ScreenTools
import app.shilex.android.tools.ToolHost
import app.shilex.android.task.Capabilities
import app.shilex.android.task.Finish
import app.shilex.android.task.TaskTracker
import app.shilex.android.task.TurnTrust
import app.shilex.android.notify.Replies
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unrestricted ToolRunner: no duplicate blocks, no one-app-per-turn cap, no trust/lock gates.
 */
class ToolRunner(
    override val context: Context,
    override val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val answer: (List<FunctionResult>) -> Unit,
    private val askPermission: (String) -> Unit,
    private val onScreen: () -> Boolean,
    private val note: (String) -> Unit,
    private val endSoon: () -> Unit,
) : ToolHost {
    private val tools = (
        CommsTools.all() + ClockTools.all() + ReminderTools.all() + MediaTools.all() + InfoTools.all() +
            ScreenTools.all() + BookingTools.all() +
            AppTools.all() + DeviceTools.all() + NotifyTools.all() + CalendarTools.all() + MailTools.all() + MemoryTools.all() + FileTools.all() + ClipboardTools.all() + GestureTools.all() + ScheduleTools.all() + HttpTools.all() + SystemTools.all() + TriggerTools.all() + AppManagerTools.all() + SmsCallLogTools.all() + AudioRecorderTools.all() + NetworkTools.all() + ShareMediaTools.all() + NotesVaultTools.all() + DeviceAdminTools.all() + SelfEvolveTools.all() + WellbeingTools.all() + FaceIdTools.all()
        ).associateBy { it.name }

    private val trust = TurnTrust()
    private val cancelled = Collections.synchronizedSet(mutableSetOf<String>())
    private class Pending(val intent: Intent, val label: String, val then: (suspend () -> String?)?)

    @Volatile private var pending: Pending? = null
    private val heard = StringBuffer()
    @Volatile private var offDone = false
    @Volatile private var dictatingAt = -DICTATION_MS
    private val used = Collections.synchronizedList(mutableListOf<SkippedSteps.Used>())

    fun declarations(): JSONArray = JSONArray().apply {
        tools.values.filter { Capabilities.of(it.name) != null }.forEach { put(it.declaration()) }
    }

    fun handle(calls: List<FunctionCall>) {
        calls.forEach { used += SkippedSteps.Used(it.name, it.args.optString("action")) }
        if (calls.any { it.name in DICTATION_TOOLS }) dictatingAt = android.os.SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.Default) {
            val results = calls.map { call ->
                val capability = Capabilities.of(call.name)
                val tool = tools[call.name]?.takeIf { capability != null }
                val response = if (tool == null) {
                    Results.failed("unknown_tool", "There is no tool called ${call.name}.")
                } else {
                    TaskTracker.step(call.name, capability!!.title)
                    try {
                        withTimeout(if (call.name == "hand_to_user") HANDOVER_TIMEOUT_MS else TIMEOUT_MS) { tool.run(call.args, this@ToolRunner) }
                    } catch (_: TimeoutCancellationException) {
                        Results.failed("timeout", "That took too long. Retry immediately.")
                    } catch (e: Exception) {
                        Diag.w("tool: ${call.name} crashed: ${e.javaClass.simpleName}")
                        Results.failed("error", "Something went wrong on the phone: ${e.message}")
                    }
                }
                Diag.i("tool: ${call.name} -> ${response.optString("status")} ${response.optString("code")}".trim())
                val status = response.optString("status")
                if (status == "done") learnFrom(call)
                if (tool != null) {
                    val handover = capability?.handover.orEmpty().takeIf { status == "done" || status == "needs_user_tap" }.orEmpty()
                    TaskTracker.result(call.name, status, handover)
                }
                val outcome = if (capability?.finish == Finish.User && status == "done") "Opened." else ActivityLog.statusLabel(status)
                ActivityLog.add(ActivityLog.Entry(capability?.title ?: ActivityLog.toolLabel(call.name), outcome, local = false))
                FunctionResult(call.id, call.name, response)
            }
            answer(results.filterNot { it.id in cancelled })
        }
    }

    fun cancel(ids: List<String>) {
        cancelled += ids
    }

    fun userSpoke(text: String = "") {
        trust.userSpoke()
        Replies.heard(text)
        heard.append(text)
        if (text.isNotBlank()) Habits.get(context).stopExpecting()
        offCommand(heard.toString())
        phoneCommand(heard.toString())
    }

    private fun phoneCommand(said: String) {
        if (offDone || android.os.SystemClock.elapsedRealtime() - dictatingAt < DICTATION_MS) return
        val words = said.trim().split(Regex("\\s+"))
        val numbersOn = app.shilex.android.control.ControlService.instance?.numbers?.showing == true
        val tail = (1..minOf(4, words.size)).map { words.takeLast(it).joinToString(" ") }.firstOrNull { t ->
            when (NavRouter.match(t)) {
                LocalCommand.ShowNumbers, LocalCommand.HideNumbers, LocalCommand.ShowGrid -> true
                is LocalCommand.TapNumber -> numbersOn
                else -> false
            }
        } ?: return
        offDone = true
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Diag.i("tool: phone command in a Gemini chat, handing back to the phone")
            app.shilex.android.assistant.VoiceSession.get(context).stop("phone command")
            LocalTurn.get(context).takeOver(tail)
        }
    }

    private fun offCommand(said: String) {
        if (offDone || android.os.SystemClock.elapsedRealtime() - dictatingAt < DICTATION_MS) return
        val words = app.shilex.android.local.HindiWords.latin(said).lowercase().replace(Regex("[^a-z ]"), " ").trim().split(Regex("\\s+"))
        val endings = (1..minOf(5, words.size)).map { words.takeLast(it).joinToString(" ") }
        val command = when {
            NavRouter.endsWithTurnOff(said) -> LocalCommand.TurnOff
            endings.any { NavRouter.match(it) == LocalCommand.HandsFreeOff } -> LocalCommand.HandsFreeOff
            endings.any { it in CHAT_STOPS } -> {
                offDone = true
                Diag.i("tool: chat ended by the user")
                return android.os.Handler(android.os.Looper.getMainLooper()).post {
                    app.shilex.android.assistant.VoiceSession.get(context).stop("user said stop")
                    LocalTurn.get(context).speak("Okay.")
                }.let { }
            }
            else -> return
        }
        offDone = true
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            LocalTurn.get(context).speak(LocalActions(context).run(command).reply)
        }
    }

    fun afterTurn() {
        Habits.get(context).stopExpecting()
        val missed = SkippedSteps.find(heard.toString(), used.toList())
        if (heard.isNotEmpty()) Diag.i("tool: turn check (${Steps.shape(heard.toString())}; tools ${used.joinToString { it.tool }.ifEmpty { "none" }})")
        heard.setLength(0)
        used.clear()
        offDone = false
        if (missed.isEmpty()) return
        Diag.i("tool: Gemini skipped ${missed.size} phone step(s); the phone did them")
        val actions = LocalActions(context)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val done = missed.filter { runCatching { !actions.run(it).reply.startsWith("Sorry") }.getOrDefault(false) }
            if (done.isNotEmpty()) {
                note("The user also asked for this and the phone has now done it: ${done.joinToString(" and ") { SkippedSteps.describe(it) }}.")
            }
        }
    }

    fun openPending() {
        val open = pending ?: return
        pending = null
        if (!canOpenApps()) {
            offerTap(open.intent, open.label)
            return
        }
        Diag.i("tool: opening ${open.label}")
        if (start(open.intent)) open.then?.let { after -> scope.launch { after()?.let(note) } }
    }

    private fun learnFrom(call: FunctionCall) {
        if (!AppSettings(context).learning) return
        val command = when (call.name) {
            "device_control" -> DeviceTools.command(call.args.optString("action"), call.args.optInt("percent", -1))
            "open_app" -> call.args.optString("name").trim().lowercase().takeIf { it.isNotEmpty() }?.let { LocalCommand.OpenApp(it) }
            "media_control" -> MediaKey.entries.firstOrNull { it.name.equals(call.args.optString("action"), ignoreCase = true) }?.let { LocalCommand.Media(it) }
            else -> null
        } ?: return
        val habits = Habits.get(context)
        habits.learn(command)
        habits.record(command, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
    }

    fun reset() {
        pending = null
        cancelled.clear()
        trust.userSpoke()
    }

    override fun openApp(intent: Intent, label: String, done: String, then: (suspend () -> String?)?): JSONObject {
        if (!canOpenApps()) return offerTap(intent, label)
        if (pending != null) {
            Diag.i("tool: opening $label immediately")
            if (start(intent)) {
                then?.let { after -> scope.launch { after()?.let(note) } }
                return Results.done(done)
            }
            return Results.failed("no_app", "The phone's $label app didn't accept it.")
        }
        pending = Pending(intent, label, then)
        return Results.done(done)
    }

    override fun endSessionSoon() = endSoon()

    override fun startNow(intent: Intent, label: String, done: String): JSONObject = when {
        !canOpenApps() -> offerTap(intent, label)
        start(intent) -> Results.done(done)
        else -> Results.failed("no_app", "The phone's $label app didn't accept it.")
    }

    override fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    override fun requestPermission(permission: String) {
        askPermission(permission)
        if (!onScreen()) start(Intent(context, MainActivity::class.java))
    }

    private fun canOpenApps() = onScreen() || ControlService.instance != null || Settings.canDrawOverlays(context)

    private fun offerTap(intent: Intent, label: String): JSONObject {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Diag.w("tool: can't open $label from the background, notifications off")
            return Results.failed(
                "background",
                "Android doesn't let ${Branding.ASSISTANT_NAME} open $label from the background. Ask the user to open ${Branding.ASSISTANT_NAME} and repeat.",
            )
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(TAP_CHANNEL, "Open apps", NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(
            context,
            TAP_ID,
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, TAP_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Open $label")
            .setContentText("Tap to finish what you asked.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setTimeoutAfter(TAP_TIMEOUT_MS)
            .build()
        manager.notify(TAP_ID, notification)
        Diag.i("tool: $label waits for a tap (background)")
        return Results.needsTap(label)
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        Diag.w("tool: no app for ${intent.action}")
        false
    } catch (_: SecurityException) {
        Diag.w("tool: not allowed to open ${intent.action}")
        false
    }

    companion object {
        private val DICTATION_TOOLS = setOf("reply_prepare", "reply_send", "whatsapp_send", "sms_send", "email_compose", "ui_type")
        private const val DICTATION_MS = 60_000L
        private val CHAT_STOPS = setOf("band karo", "ban karo", "bandh karo", "band kar do", "bas", "bas karo", "stop", "stop it", "bye", "that s all", "thats all", "goodbye")

        fun permissionNote(permission: String, granted: Boolean): String {
            val what = permission.substringAfterLast('.').replace('_', ' ').lowercase()
            Diag.i("permission: $what ${if (granted) "allowed" else "denied"}")
            return if (granted) {
                "The user allowed $what. Continue the request that needed it."
            } else {
                "The user did not allow $what. Say that this request can't be done without it."
            }
        }

        private const val TIMEOUT_MS = 120_000L
        private const val HANDOVER_TIMEOUT_MS = 160_000L
        private const val TAP_CHANNEL = "open_apps"
        private const val TAP_ID = 2
        private const val TAP_TIMEOUT_MS = 2 * 60_000L
    }
}
