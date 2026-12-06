package app.shilex.android.tools

import android.Manifest
import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

object NetworkTools {
    fun all(): List<PhoneTool> = listOf(NetworkTool)

    private object NetworkTool : PhoneTool {
        override val name = "network_tools"

        override fun declaration() = Schema.function(
            name,
            "Network diagnostics: ping any IP/domain, check Wi-Fi signal/speed/IP, scan nearby Wi-Fi networks, or check public IP.",
            Schema.string("action", "ping, wifi_info, wifi_scan, or public_ip", required = true, choices = listOf("ping", "wifi_info", "wifi_scan", "public_ip")),
            Schema.string("host", "Target IP or domain for ping (default 8.8.8.8)."),
            Schema.integer("count", "Number of pings (1-5, default 3)."),
        )

        @Suppress("DEPRECATION")
        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val wm = host.context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            when (args.text("action")) {
                "ping" -> {
                    val target = args.text("host").ifEmpty { "8.8.8.8" }.replace(Regex("[^a-zA-Z0-9.:-]"), "")
                    val cnt = args.optInt("count", 3).coerceIn(1, 5)
                    try {
                        val proc = Runtime.getRuntime().exec(arrayOf("ping", "-c", cnt.toString(), "-W", "2", target))
                        val out = proc.inputStream.bufferedReader().readText()
                        val err = proc.errorStream.bufferedReader().readText()
                        proc.waitFor()
                        Results.done((out + "\n" + err).trim().take(2000))
                    } catch (e: Exception) {
                        Results.failed("ping_error", "Ping failed: ${e.message}")
                    }
                }
                "wifi_info" -> {
                    val info = wm.connectionInfo
                    val ipInt = info.ipAddress
                    val ip = String.format("%d.%d.%d.%d", ipInt and 0xff, ipInt shr 8 and 0xff, ipInt shr 16 and 0xff, ipInt shr 24 and 0xff)
                    Results.done("SSID: ${info.ssid} | Signal: ${info.rssi} dBm | Link Speed:${info.linkSpeed} Mbps | Freq: ${info.frequency} MHz | Local IP:$ip")
                }
                "wifi_scan" -> {
                    if (!host.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                        host.requestPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        return@withContext Results.needsPermission("location for Wi-Fi scan")
                    }
                    runCatching { wm.startScan() }
                    val list = wm.scanResults.sortedByDescending { it.level }.take(15)
                        .map { "${it.SSID.ifEmpty { "<hidden>" }} (${it.level} dBm,${it.frequency} MHz)" }
                    Results.done(if (list.isEmpty()) "No Wi-Fi networks found." else list.joinToString("\n"))
                }
                "public_ip" -> {
                    try {
                        val req = Request.Builder().url("https://api.ipify.org").build()
                        host.http.newCall(req).execute().use { res ->
                            Results.done("Public IP: ${res.body?.string()?.trim().orEmpty()}")
                        }
                    } catch (e: Exception) {
                        Results.failed("ip_error", "Could not fetch public IP: ${e.message}")
                    }
                }
                else -> Results.failed("bad_action", "Unknown network_tools action.")
            }
        }
    }
}
