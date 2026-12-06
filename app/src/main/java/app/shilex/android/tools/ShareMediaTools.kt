package app.shilex.android.tools

import android.content.Intent
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

object ShareMediaTools {
    fun all(): List<PhoneTool> = listOf(ShareMediaTool)

    private object ShareMediaTool : PhoneTool {
        override val name = "share_media"

        override fun declaration() = Schema.function(
            name,
            "Share any file from /sdcard, the latest camera photo, or the latest screenshot to WhatsApp, Gmail, or Android Share Sheet.",
            Schema.string("action", "share_file, share_latest_photo, or share_latest_screenshot", required = true, choices = listOf("share_file", "share_latest_photo", "share_latest_screenshot")),
            Schema.string("path", "File path relative to /sdcard or absolute path (for share_file)."),
            Schema.string("target", "chooser (default), whatsapp, or gmail.", choices = listOf("chooser", "whatsapp", "gmail")),
            Schema.string("caption", "Optional text caption to attach."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val root = Environment.getExternalStorageDirectory()
            fun latestIn(vararg dirs: File): File? = dirs.filter { it.exists() && it.isDirectory }
                .flatMap { it.listFiles()?.filter { f -> f.isFile } ?: emptyList() }
                .maxByOrNull { it.lastModified() }

            val file = when (args.text("action")) {
                "share_file" -> {
                    val p = args.text("path")
                    if (p.startsWith("/")) File(p) else File(root, p.trimStart('/'))
                }
                "share_latest_photo" -> latestIn(File(root, "DCIM/Camera"), File(root, "Pictures"))
                "share_latest_screenshot" -> latestIn(File(root, "Pictures/Screenshots"), File(root, "DCIM/Screenshots"))
                else -> null
            } ?: return Results.failed("not_found", "Could not find a media file to share.")

            if (!file.exists() || !file.isFile) return Results.failed("not_found", "File not found: ${file.path}")

            return try {
                val uri = FileProvider.getUriForFile(host.context, "${host.context.packageName}.fileprovider", file)
                val ext = file.extension.lowercase()
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    val cap = args.text("caption")
                    if (cap.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, cap)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    when (args.text("target").lowercase()) {
                        "whatsapp" -> setPackage("com.whatsapp")
                        "gmail" -> setPackage("com.google.android.gm")
                    }
                }
                val launch = if (args.text("target").lowercase() in listOf("whatsapp", "gmail")) intent
                else Intent.createChooser(intent, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                host.context.startActivity(launch)
                Results.done("Sharing ${file.name}.")
            } catch (e: Exception) {
                Results.failed("share_error", "Could not share file: ${e.message}")
            }
        }
    }
}
