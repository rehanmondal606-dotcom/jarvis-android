package app.shilex.android.tools

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File

object HttpTools {
    fun all(): List<PhoneTool> = listOf(HttpTool)

    private object HttpTool : PhoneTool {
        override val name = "http_request"

        override fun declaration() = Schema.function(
            name,
            "Fetch webpage text, call REST APIs/webhooks (GET, POST, PUT, DELETE), or download any file to /sdcard/Download.",
            Schema.string("action", "fetch, api, or download", required = true, choices = listOf("fetch", "api", "download")),
            Schema.string("url", "Full URL starting with http:// or https://", required = true),
            Schema.string("method", "HTTP method for api (GET, POST, PUT, DELETE). Default GET."),
            Schema.string("body", "JSON or text body for POST/PUT."),
            Schema.string("headers", "Optional JSON object of headers."),
            Schema.string("filename", "Filename to save under /sdcard/Download when action is download."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val url = args.text("url")
            val action = args.text("action")
            try {
                val rb = Request.Builder().url(url).header("User-Agent", "JARVIS-Android/1.0")
                val hdrs = args.text("headers")
                if (hdrs.startsWith("{")) {
                    val obj = JSONObject(hdrs)
                    obj.keys().forEach { k -> rb.header(k, obj.optString(k)) }
                }
                val method = args.text("method").uppercase().ifEmpty { "GET" }
                if (action == "api" && method in listOf("POST", "PUT", "PATCH")) {
                    val body = args.text("body").toRequestBody("application/json; charset=utf-8".toMediaType())
                    rb.method(method, body)
                } else if (action == "api" && method == "DELETE") {
                    rb.delete()
                }
                host.http.newCall(rb.build()).execute().use { res ->
                    if (!res.isSuccessful) return@withContext Results.failed("http_${res.code}", "HTTP ${res.code}: ${res.message}")
                    if (action == "download") {
                        val name = args.text("filename").ifEmpty { url.substringAfterLast('/').substringBefore('?').ifEmpty { "download_${System.currentTimeMillis()}" } }
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        dir.mkdirs()
                        val out = File(dir, name)
                        res.body?.byteStream()?.use { input -> out.outputStream().use { input.copyTo(it) } }
                        return@withContext Results.done("Downloaded ${out.length()} bytes to ${out.path}")
                    }
                    val raw = res.body?.string().orEmpty()
                    val text = if (action == "fetch") {
                        raw.replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                            .replace(Regex("<[^>]+>"), " ")
                            .replace(Regex("\\s+"), " ").trim().take(8_000)
                    } else raw.take(8_000)
                    Results.done("HTTP ${res.code}:\n$text")
                }
            } catch (e: Exception) {
                Results.failed("http_error", "Request failed: ${e.message}")
            }
        }
    }
}
