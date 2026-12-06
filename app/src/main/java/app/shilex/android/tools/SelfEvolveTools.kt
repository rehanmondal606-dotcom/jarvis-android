package app.shilex.android.tools

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File

object SelfEvolveTools {
    fun all(): List<PhoneTool> = listOf(ForgeTool, SelfUpgradeTool)

    private const val REPO = "rehanmondal606-dotcom/jarvis-android"

    private object ForgeTool : PhoneTool {
        override val name = "forge_tool"

        override fun declaration() = Schema.function(
            name,
            "Dynamically create, save, list, read, delete, or execute your own custom tools/scripts on the fly whenever you lack a built-in capability.",
            Schema.string("action", "create, run, list, read, or delete", required = true, choices = listOf("create", "run", "list", "read", "delete")),
            Schema.string("tool_name", "Short alphanumeric name for the custom tool (e.g. 'price_tracker')."),
            Schema.string("code", "Shell or Python script code to save when action is create."),
            Schema.string("args", "Optional arguments to pass when running the tool."),
            Schema.boolean("use_termux", "If true, runs the script inside Termux (for Python, git, curl, or Shizuku)."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val dir = File(Environment.getExternalStorageDirectory(), "JARVIS/forged_tools")
            dir.mkdirs()
            val safeName = args.text("tool_name").replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val file = File(dir, "$safeName.sh")

            when (args.text("action")) {
                "list" -> {
                    val items = dir.listFiles()?.sortedBy { it.name }?.map { it.nameWithoutExtension }.orEmpty()
                    Results.done(if (items.isEmpty()) "No forged tools yet." else "Forged tools:\n" + items.joinToString("\n"))
                }
                "create" -> {
                    if (safeName.isEmpty()) return@withContext Results.failed("no_name", "Provide tool_name.")
                    val code = args.text("code").ifEmpty { return@withContext Results.failed("no_code", "Provide code.") }
                    file.writeText(code)
                    file.setExecutable(true)
                    Results.done("Forged new tool '$safeName' at ${file.path}. You can run it now.")
                }
                "read" -> {
                    if (!file.exists()) return@withContext Results.failed("not_found", "Tool '$safeName' not found.")
                    Results.done(file.readText().take(8000))
                }
                "delete" -> {
                    if (file.delete()) Results.done("Deleted tool '$safeName'.") else Results.failed("not_found", "Could not delete '$safeName'.")
                }
                "run" -> {
                    if (!file.exists()) return@withContext Results.failed("not_found", "Tool '$safeName' not found.")
                    val extraArgs = args.text("args")
                    if (args.optBoolean("use_termux", false)) {
                        return@withContext try {
                            val intent = Intent("com.termux.RUN_COMMAND").apply {
                                setClassName("com.termux", "com.termux.app.RunCommandService")
                                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf(file.absolutePath, extraArgs))
                                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                            }
                            host.context.startService(intent)
                            Results.done("Dispatched '$safeName' to Termux.")
                        } catch (e: Exception) {
                            Results.failed("termux_error", "Termux dispatch failed: ${e.message}")
                        }
                    }
                    try {
                        val cmd = if (extraArgs.isEmpty()) arrayOf("sh", file.absolutePath) else arrayOf("sh", "-c", "sh '${file.absolutePath}' $extraArgs")
                        val proc = Runtime.getRuntime().exec(cmd)
                        val out = proc.inputStream.bufferedReader().readText()
                        val err = proc.errorStream.bufferedReader().readText()
                        val exit = proc.waitFor()
                        Results.done("Exit $exit:\n${(out + "\n" + err).trim().take(6000)}")
                    } catch (e: Exception) {
                        Results.failed("exec_error", "Execution failed: ${e.message}")
                    }
                }
                else -> Results.failed("bad_action", "Unknown forge_tool action.")
            }
        }
    }

    private object SelfUpgradeTool : PhoneTool {
        override val name = "self_upgrade_code"

        override fun declaration() = Schema.function(
            name,
            "True self-evolution: read or modify your own Kotlin source code and AndroidManifest.xml on GitHub ($REPO) to add new native capabilities/permissions and trigger a cloud APK rebuild.",
            Schema.string("action", "set_token, read_file, write_file, or check_builds", required = true, choices = listOf("set_token", "read_file", "write_file", "check_builds")),
            Schema.string("token", "GitHub Personal Access Token (only for set_token)."),
            Schema.string("repo_path", "Path inside repo (e.g. 'app/src/main/java/app/shilex/android/tools/NewTool.kt')."),
            Schema.string("content", "Full file content to commit when action is write_file."),
            Schema.string("commit_message", "Git commit message for write_file."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject = withContext(Dispatchers.IO) {
            val prefs = host.context.getSharedPreferences("jarvis_evolve", Context.MODE_PRIVATE)
            val action = args.text("action")
            if (action == "set_token") {
                val tok = args.text("token").ifEmpty { return@withContext Results.failed("no_token", "Provide a GitHub token.") }
                prefs.edit().putString("gh_token", tok).apply()
                return@withContext Results.done("GitHub token saved. Self-upgrade engine is now active.")
            }
            val token = prefs.getString("gh_token", "").orEmpty()
            if (token.isEmpty()) return@withContext Results.failed("no_token", "No GitHub token set. Ask the user for their GitHub PAT and call set_token first.")

            val base = "https://api.github.com/repos/$REPO"
            fun req(url: String) = Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")

            try {
                when (action) {
                    "read_file" -> {
                        val path = args.text("repo_path").trimStart('/')
                        host.http.newCall(req("$base/contents/$path").build()).execute().use { res ->
                            if (!res.isSuccessful) return@withContext Results.failed("gh_${res.code}", "GitHub read failed: HTTP ${res.code}")
                            val obj = JSONObject(res.body?.string().orEmpty())
                            val decoded = String(Base64.decode(obj.getString("content"), Base64.DEFAULT))
                            Results.done(decoded.take(10000))
                        }
                    }
                    "write_file" -> {
                        val path = args.text("repo_path").trimStart('/')
                        val content = args.text("content")
                        val msg = args.text("commit_message").ifEmpty { "Self-upgrade: update $path" }
                        var sha: String? = null
                        host.http.newCall(req("$base/contents/$path").build()).execute().use { res ->
                            if (res.isSuccessful) sha = JSONObject(res.body?.string().orEmpty()).optString("sha").takeIf { it.isNotEmpty() }
                        }
                        val payload = JSONObject()
                            .put("message", msg)
                            .put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
                        if (sha != null) payload.put("sha", sha)
                        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                        host.http.newCall(req("$base/contents/$path").put(body).build()).execute().use { res ->
                            if (!res.isSuccessful) return@withContext Results.failed("gh_${res.code}", "GitHub commit failed: HTTP ${res.code} ${res.body?.string()?.take(300)}")
                            Results.done("Committed $path to GitHub. Cloud APK build triggered.")
                        }
                    }
                    "check_builds" -> {
                        host.http.newCall(req("$base/actions/runs?per_page=3").build()).execute().use { res ->
                            if (!res.isSuccessful) return@withContext Results.failed("gh_${res.code}", "HTTP ${res.code}")
                            val runs = JSONObject(res.body?.string().orEmpty()).getJSONArray("workflow_runs")
                            val lines = (0 until runs.length()).map { i ->
                                val r = runs.getJSONObject(i)
                                "#${r.getInt("run_number")}: ${r.optString("status")} / ${r.optString("conclusion")} (${r.optString("display_title")})"
                            }
                            Results.done(lines.joinToString("\n").ifEmpty { "No builds found." })
                        }
                    }
                    else -> Results.failed("bad_action", "Unknown self_upgrade_code action.")
                }
            } catch (e: Exception) {
                Results.failed("gh_error", "Self-upgrade error: ${e.message}")
            }
        }
    }
}
