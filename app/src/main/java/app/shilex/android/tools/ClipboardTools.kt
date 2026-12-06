package app.shilex.android.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object ClipboardTools {
    fun all(): List<PhoneTool> = listOf(ClipboardTool)

    private object ClipboardTool : PhoneTool {
        override val name = "clipboard"

        override fun declaration() = Schema.function(
            name,
            "Read or write the phone's system clipboard directly.",
            Schema.string("action", "read or write", required = true, choices = listOf("read", "write")),
            Schema.string("text", "Text to copy to clipboard when action is write."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.Main) {
            val cm = host.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            when (args.text("action")) {
                "read" -> {
                    val clip = cm.primaryClip
                    val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(host.context).toString() else ""
                    if (text.isEmpty()) Results.done("Clipboard is empty.") else Results.done("Clipboard: $text")
                }
                "write" -> {
                    val text = args.text("text")
                    cm.setPrimaryClip(ClipData.newPlainText("JARVIS", text))
                    Results.done("Copied to clipboard.")
                }
                else -> Results.failed("bad_action", "Use read or write.")
            }
        }
    }
}
