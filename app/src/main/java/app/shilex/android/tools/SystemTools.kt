package app.shilex.android.tools

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import org.json.JSONObject

object SystemTools {
    fun all(): List<PhoneTool> = listOf(SystemTool)

    private val ACTIONS = listOf("stats", "set_brightness", "set_timeout", "set_dnd", "set_ringer", "open_settings", "open_uri")

    private object SystemTool : PhoneTool {
        override val name = "system_control"

        override fun declaration() = Schema.function(
            name,
            "Deep hardware & system controls: live device stats (RAM, storage, Wi-Fi IP, battery temp/voltage), brightness (0-100), screen timeout (seconds), Do Not Disturb, ringer mode (normal/vibrate/silent), or open Settings/deep links.",
            Schema.string("action", "Operation.", required = true, choices = ACTIONS),
            Schema.integer("value", "Brightness 0-100, or timeout in seconds."),
            Schema.string("mode", "For set_dnd: on/off. For set_ringer: normal/vibrate/silent. For open_settings: wifi/bluetooth/display/battery/apps/sound/location. For open_uri: full URI."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val ctx = host.context
            return when (args.text("action")) {
                "stats" -> {
                    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                    val stat = StatFs(Environment.getExternalStorageDirectory().path)
                    val freeGb = stat.availableBytes / (1024.0 * 1024 * 1024)
                    val totalGb = stat.totalBytes / (1024.0 * 1024 * 1024)
                    val bat = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val tempC = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
                    val voltV = (bat?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) / 1000.0
                    val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                    val currMa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000
                    val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                    val ipInt = wm.connectionInfo.ipAddress
                    val ip = String.format("%d.%d.%d.%d", ipInt and 0xff, ipInt shr 8 and 0xff, ipInt shr 16 and 0xff, ipInt shr 24 and 0xff)
                    Results.done("RAM: ${mi.availMem / 1048576}MB free / ${mi.totalMem / 1048576}MB | Storage: ${"%.1f".format(freeGb)}GB free / ${"%.1f".format(totalGb)}GB | Battery: ${tempC}C, ${voltV}V, ${currMa}mA | Wi-Fi IP: $ip")
                }
                "set_brightness" -> {
                    if (!Settings.System.canWrite(ctx)) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return Results.failed("needs_write_settings", "Opened Modify System Settings. Toggle it on for JARVIS, then retry.")
                    }
                    val pct = args.optInt("value", 50).coerceIn(0, 100)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (pct * 255) / 100)
                    Results.done("Brightness set to $pct%.")
                }
                "set_timeout" -> {
                    if (!Settings.System.canWrite(ctx)) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return Results.failed("needs_write_settings", "Enable Modify System Settings for JARVIS first.")
                    }
                    val sec = args.optInt("value", 60).coerceIn(15, 1800)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, sec * 1000)
                    Results.done("Screen timeout set to $sec seconds.")
                }
                "set_dnd" -> {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (!nm.isNotificationPolicyAccessGranted) {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return Results.failed("needs_dnd_access", "Opened Do Not Disturb access settings. Enable it for JARVIS, then retry.")
                    }
                    val on = args.text("mode").lowercase() == "on"
                    nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
                    Results.done("Do Not Disturb turned ${if (on) "on" else "off"}.")
                }
                "set_ringer" -> {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val m = when (args.text("mode").lowercase()) {
                        "silent" -> AudioManager.RINGER_MODE_SILENT
                        "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                        else -> AudioManager.RINGER_MODE_NORMAL
                    }
                    am.ringerMode = m
                    Results.done("Ringer mode set to ${args.text("mode")}.")
                }
                "open_settings" -> {
                    val act = when (args.text("mode").lowercase()) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                        "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                        "sound" -> Settings.ACTION_SOUND_SETTINGS
                        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                    ctx.startActivity(Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    Results.done("Opened ${args.text("mode").ifEmpty { "main" }} settings.")
                }
                "open_uri" -> {
                    val uri = args.text("mode")
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    Results.done("Opened $uri")
                }
                else -> Results.failed("bad_action", "Unknown system_control action.")
            }
        }
    }
}
