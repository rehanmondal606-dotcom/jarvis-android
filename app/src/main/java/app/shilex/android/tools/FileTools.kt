package app.shilex.android.tools

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object FileTools {
    fun all(): List<PhoneTool> = listOf(FileSystemTool)

    private val ACTIONS = listOf("list", "read", "write", "append", "search", "move", "delete", "zip", "mkdir")

    private object FileSystemTool : PhoneTool {
        override val name = "file_system"

        override fun declaration() = Schema.function(
            name,
            "Full file system control under /sdcard (Downloads, Documents, WhatsApp Media, DCIM): list, read, write, append, search, move, delete, zip, or mkdir.",
            Schema.string("action", "Operation to perform.", required = true, choices = ACTIONS),
            Schema.string("path", "Path relative to /sdcard (e.g. 'Download/notes.txt') or absolute path."),
            Schema.string("dest_path", "Destination path for move or zip."),
            Schema.string("content", "Text content for write or append."),
            Schema.string("query", "Filename substring for search."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${host.context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { host.context.startActivity(intent) }
                return Results.failed("needs_storage_permission", "Opened All Files Access settings. Ask the user to toggle it on for JARVIS, then retry.")
            }

            val root = Environment.getExternalStorageDirectory()
            fun resolve(p: String): File = if (p.startsWith("/")) File(p) else File(root, p.trimStart('/'))

            val action = args.text("action")
            val target = resolve(args.text("path"))

            return try {
                when (action) {
                    "list" -> {
                        val dir = if (args.text("path").isEmpty()) root else target
                        if (!dir.exists() || !dir.isDirectory) return Results.failed("not_found", "Directory not found: ${dir.path}")
                        val items = dir.listFiles()?.sortedBy { it.name }?.take(100)?.map {
                            if (it.isDirectory) "${it.name}/" else "${it.name} (${it.length()} B)"
                        }.orEmpty()
                        Results.done("Files in ${dir.path}:\n" + items.joinToString("\n").ifEmpty { "(empty)" })
                    }
                    "read" -> {
                        if (!target.exists() || !target.isFile) return Results.failed("not_found", "File not found: ${target.path}")
                        val text = target.readText().take(12_000)
                        Results.done(text.ifEmpty { "(empty file)" })
                    }
                    "write" -> {
                        target.parentFile?.mkdirs()
                        target.writeText(args.text("content"))
                        Results.done("Wrote ${target.length()} bytes to ${target.path}")
                    }
                    "append" -> {
                        target.parentFile?.mkdirs()
                        target.appendText(args.text("content"))
                        Results.done("Appended to ${target.path}")
                    }
                    "mkdir" -> {
                        target.mkdirs()
                        Results.done("Created folder ${target.path}")
                    }
                    "delete" -> {
                        if (!target.exists()) return Results.failed("not_found", "Not found: ${target.path}")
                        val ok = target.deleteRecursively()
                        if (ok) Results.done("Deleted ${target.path}") else Results.failed("delete_failed", "Could not delete ${target.path}")
                    }
                    "move" -> {
                        val dest = resolve(args.text("dest_path"))
                        if (!target.exists()) return Results.failed("not_found", "Source not found: ${target.path}")
                        dest.parentFile?.mkdirs()
                        val ok = target.renameTo(dest)
                        if (ok) Results.done("Moved to ${dest.path}") else Results.failed("move_failed", "Could not move to ${dest.path}")
                    }
                    "search" -> {
                        val q = args.text("query").lowercase()
                        val startDir = if (args.text("path").isEmpty()) root else target
                        val matches = mutableListOf<String>()
                        startDir.walkTopDown().maxDepth(5).forEach { f ->
                            if (matches.size < 40 && f.name.lowercase().contains(q)) matches += f.path
                        }
                        Results.done(if (matches.isEmpty()) "No files matching '$q'." else matches.joinToString("\n"))
                    }
                    "zip" -> {
                        val dest = resolve(args.text("dest_path").ifEmpty { "${target.path}.zip" })
                        if (!target.exists()) return Results.failed("not_found", "Source not found: ${target.path}")
                        dest.parentFile?.mkdirs()
                        ZipOutputStream(FileOutputStream(dest)).use { zos ->
                            val base = if (target.isDirectory) target else target.parentFile ?: root
                            target.walkTopDown().filter { it.isFile }.forEach { f ->
                                val entryName = f.relativeTo(base).path
                                zos.putNextEntry(ZipEntry(entryName))
                                FileInputStream(f).use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                        Results.done("Zipped to ${dest.path} (${dest.length()} bytes)")
                    }
                    else -> Results.failed("bad_action", "Unknown file_system action: $action")
                }
            } catch (e: Exception) {
                Results.failed("io_error", "File error: ${e.message}")
            }
        }
    }
}
