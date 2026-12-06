package app.shilex.android.tools

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.json.JSONObject

class JarvisAdminReceiver : DeviceAdminReceiver()

object DeviceAdminTools {
    fun all(): List<PhoneTool> = listOf(DeviceAdminTool)

    private val ACTIONS = listOf(
        "status", "request_admin", "lock_now",
        "disable_camera", "enable_camera",
        "reboot", "hide_app", "unhide_app", "master_mute", "master_unmute",
    )

    private object DeviceAdminTool : PhoneTool {
        override val name = "device_admin"

        override fun declaration() = Schema.function(
            name,
            "Android Device Administrator & Device Owner controls: check status, request admin activation, instant lock_now, disable/enable camera, reboot (Device Owner), hide/unhide apps (Device Owner), or master mute (Device Owner).",
            Schema.string("action", "Admin action to run.", required = true, choices = ACTIONS),
            Schema.string("package_name", "Target package name for hide_app or unhide_app."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val ctx = host.context
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(ctx, JarvisAdminReceiver::class.java)
            val isAdmin = dpm.isAdminActive(admin)
            val isOwner = dpm.isDeviceOwnerApp(ctx.packageName)

            return try {
                when (args.text("action")) {
                    "status" -> Results.done("Device Admin active: $isAdmin | Device Owner active: $isOwner")
                    "request_admin" -> {
                        if (isAdmin) return Results.done("JARVIS already has Device Admin access.")
                        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Grant JARVIS full Device Administrator control.")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        ctx.startActivity(intent)
                        Results.done("Opened Device Admin activation screen. Tap Activate to grant JARVIS admin access.")
                    }
                    "lock_now" -> {
                        if (!isAdmin) return Results.failed("not_admin", "Device Admin is not active. Run request_admin first.")
                        dpm.lockNow()
                        Results.done("Screen locked via Device Admin.")
                    }
                    "disable_camera", "enable_camera" -> {
                        if (!isAdmin) return Results.failed("not_admin", "Device Admin is not active.")
                        val disable = args.text("action") == "disable_camera"
                        dpm.setCameraDisabled(admin, disable)
                        Results.done("Camera ${if (disable) "disabled" else "enabled"} via Device Admin.")
                    }
                    "reboot" -> {
                        if (!isOwner) return Results.failed("not_owner", "Reboot requires Device Owner mode.")
                        dpm.reboot(admin)
                        Results.done("Rebooting device...")
                    }
                    "hide_app", "unhide_app" -> {
                        if (!isOwner) return Results.failed("not_owner", "Hiding apps requires Device Owner mode.")
                        val pkg = args.text("package_name").ifEmpty { return Results.failed("no_pkg", "Provide package_name.") }
                        val hide = args.text("action") == "hide_app"
                        val ok = dpm.setApplicationHidden(admin, pkg, hide)
                        if (ok) Results.done("${if (hide) "Hidden" else "Unhidden"} $pkg.") else Results.failed("failed", "Could not change visibility for $pkg.")
                    }
                    "master_mute", "master_unmute" -> {
                        if (!isOwner) return Results.failed("not_owner", "Master mute requires Device Owner mode.")
                        val mute = args.text("action") == "master_mute"
                        dpm.setMasterVolumeMuted(admin, mute)
                        Results.done("Master volume ${if (mute) "muted" else "unmuted"}.")
                    }
                    else -> Results.failed("bad_action", "Unknown device_admin action.")
                }
            } catch (e: SecurityException) {
                Results.failed("admin_denied", "Android blocked this policy: ${e.message}")
            } catch (e: Exception) {
                Results.failed("admin_error", "Admin error: ${e.message}")
            }
        }
    }
}
