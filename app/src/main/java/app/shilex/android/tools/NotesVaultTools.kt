package app.shilex.android.tools

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object NotesVaultTools {
    fun all(): List<PhoneTool> = listOf(NotesVaultTool)

    private object NotesVaultTool : PhoneTool {
        override val name = "notes_vault"

        override fun declaration() = Schema.function(
            name,
            "Local structured notes and to-do vault: add, list, search, toggle_done, delete, or export notes to /sdcard/Download as Markdown.",
            Schema.string("action", "add, list, search, toggle_done, delete, or export", required = true, choices = listOf("add", "list", "search", "toggle_done", "delete", "export")),
            Schema.string("title", "Note or task title."),
            Schema.string("content", "Optional body text."),
            Schema.string("tag", "Optional category/tag (e.g. 'study', 'todo', 'project')."),
            Schema.string("query", "Search keyword."),
            Schema.integer("id", "Note ID for toggle_done or delete."),
            Schema.string("filename", "Optional export filename (default jarvis_notes.md)."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val prefs = host.context.getSharedPreferences("jarvis_notes_vault", Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString("notes", "[]") ?: "[]")
            fun save(a: JSONArray) = prefs.edit().putString("notes", a.toString()).apply()
            fun fmt(o: JSONObject): String {
                val mark = if (o.optBoolean("done")) "[x]" else "[ ]"
                val tag = o.optString("tag").takeIf { it.isNotEmpty() }?.let { " #$it" }.orEmpty()
                val body = o.optString("content").takeIf { it.isNotEmpty() }?.let { " - $it" }.orEmpty()
                return "#${o.getInt("id")} $mark ${o.getString("title")}$tag$body"
            }

            return when (args.text("action")) {
                "add" -> {
                    val title = args.text("title").ifEmpty { return Results.failed("no_title", "Provide a title.") }
                    val id = (System.currentTimeMillis() % 100000).toInt()
                    arr.put(JSONObject().put("id", id).put("title", title).put("content", args.text("content")).put("tag", args.text("tag")).put("done", false))
                    save(arr)
                    Results.done("Saved note #$id: $title")
                }
                "list" -> {
                    val tag = args.text("tag").lowercase()
                    val items = (0 until arr.length()).map { arr.getJSONObject(it) }
                        .filter { tag.isEmpty() || it.optString("tag").lowercase() == tag }
                        .map(::fmt)
                    Results.done(if (items.isEmpty()) "Vault is empty." else items.joinToString("\n"))
                }
                "search" -> {
                    val q = args.text("query").lowercase()
                    val items = (0 until arr.length()).map { arr.getJSONObject(it) }
                        .filter { it.optString("title").lowercase().contains(q) || it.optString("content").lowercase().contains(q) || it.optString("tag").lowercase().contains(q) }
                        .map(::fmt)
                    Results.done(if (items.isEmpty()) "No notes matching '$q'." else items.joinToString("\n"))
                }
                "toggle_done" -> {
                    val id = args.optInt("id", -1)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.getInt("id") == id) {
                            o.put("done", !o.optBoolean("done"))
                            save(arr)
                            return Results.done("Updated: ${fmt(o)}")
                        }
                    }
                    Results.failed("not_found", "Note #$id not found.")
                }
                "delete" -> {
                    val id = args.optInt("id", -1)
                    val next = JSONArray()
                    for (i in 0 until arr.length()) if (arr.getJSONObject(i).getInt("id") != id) next.put(arr.getJSONObject(i))
                    save(next)
                    Results.done("Deleted note #$id.")
                }
                "export" -> {
                    val name = args.text("filename").ifEmpty { "jarvis_notes.md" }
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    dir.mkdirs()
                    val out = File(dir, name)
                    val md = buildString {
                        appendLine("# JARVIS Notes Vault\n")
                        for (i in 0 until arr.length()) appendLine("- ${fmt(arr.getJSONObject(i))}")
                    }
                    out.writeText(md)
                    Results.done("Exported ${arr.length()} notes to ${out.path}")
                }
                else -> Results.failed("bad_action", "Unknown notes_vault action.")
            }
        }
    }
}
