package app.shilex.android.tools

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import org.json.JSONObject

object AppManagerTools {
    fun all(): List<PhoneTool> = listOf(AppManagerTool)

    private object AppManagerTool : PhoneTool {
        override val name = "app_manager"

        override fun declaration() = Schema.function(
            name,
            "List installed apps (user or system), search apps by keyword, get package name/version info, or open an app's Info/Permissions page.",
            Schema.string("action", "list_user, list_all, search, info, or open_app_info", required = true, choices = listOf("list_user", "list_all", "search", "info", "open_app_info")),
            Schema.string("query", "App name keyword or package name."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val pm = host.context.packageManager
            val q = args.text("query").lowercase()
            return when (args.text("action")) {
                "list_user", "list_all" -> {
                    val includeSys = args.text("action") == "list_all"
                    val apps = pm.getInstalledApplications(0)
                        .filter { includeSys || (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                        .map { "${pm.getApplicationLabel(it)} (${it.packageName})" }
                        .sorted().take(80)
                    Results.done("Apps (${apps.size}):\n" + apps.joinToString("\n"))
                }
                "search" -> {
                    val matches = pm.getInstalledApplications(0)
                        .map { pm.getApplicationLabel(it).toString() to it.packageName }
                        .filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
                        .take(30)
                        .map { "${it.first} (${it.second})" }
                    Results.done(if (matches.isEmpty()) "No apps matching '$q'." else matches.joinToString("\n"))
                }
                "info" -> {
                    val pkg = pm.getInstalledApplications(0).firstOrNull {
                        it.packageName.equals(q, true) || pm.getApplicationLabel(it).toString().equals(q, true)
                    }?.packageName ?: return Results.failed("not_found", "App '$q' not found.")
                    val pi = pm.getPackageInfo(pkg, 0)
                    Results.done("Package: $pkg | Version: ${pi.versionName} (${pi.longVersionCode})")
                }
                "open_app_info" -> {
                    val pkg = pm.getInstalledApplications(0).firstOrNull {
                        it.packageName.equals(q, true) || pm.getApplicationLabel(it).toString().equals(q, true)
                    }?.packageName ?: q
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    host.context.startActivity(intent)
                    Results.done("Opened app info for $pkg.")
                }
                else -> Results.failed("bad_action", "Unknown app_manager action.")
            }
        }
    }
}
