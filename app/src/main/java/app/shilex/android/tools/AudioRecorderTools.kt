package app.shilex.android.tools

import android.Manifest
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AudioRecorderTools {
    fun all(): List<PhoneTool> = listOf(AudioRecorderTool)

    @Volatile private var recorder: MediaRecorder? = null
    @Volatile private var currentFile: File? = null

    private object AudioRecorderTool : PhoneTool {
        override val name = "audio_recorder"

        override fun declaration() = Schema.function(
            name,
            "Start, stop, check status, or list background .m4a audio recordings saved to /sdcard/Download/Recordings.",
            Schema.string("action", "start, stop, status, or list", required = true, choices = listOf("start", "stop", "status", "list")),
            Schema.string("filename", "Optional filename (without .m4a) when starting."),
        )

        @Suppress("DEPRECATION")
        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Recordings")
            return when (args.text("action")) {
                "start" -> {
                    if (!host.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                        host.requestPermission(Manifest.permission.RECORD_AUDIO)
                        return Results.needsPermission("microphone")
                    }
                    if (recorder != null) return Results.failed("already_recording", "Already recording to ${currentFile?.name}.")
                    dir.mkdirs()
                    val base = args.text("filename").replace(Regex("[^a-zA-Z0-9_-]"), "_").ifEmpty {
                        "rec_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                    }
                    val out = File(dir, "$base.m4a")
                    try {
                        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(host.context) else MediaRecorder()
                        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
                        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        mr.setAudioSamplingRate(44100)
                        mr.setAudioEncodingBitRate(96000)
                        mr.setOutputFile(out.absolutePath)
                        mr.prepare()
                        mr.start()
                        recorder = mr
                        currentFile = out
                        Results.done("Recording started: ${out.path}")
                    } catch (e: Exception) {
                        recorder = null
                        currentFile = null
                        Results.failed("record_error", "Could not start recording: ${e.message}")
                    }
                }
                "stop" -> {
                    val mr = recorder ?: return Results.failed("not_recording", "No active recording.")
                    val file = currentFile
                    recorder = null
                    currentFile = null
                    runCatching { mr.stop() }
                    runCatching { mr.release() }
                    Results.done("Recording saved: ${file?.path} (${file?.length() ?: 0} bytes)")
                }
                "status" -> {
                    if (recorder != null) Results.done("Recording in progress: ${currentFile?.path}")
                    else Results.done("Recorder is idle.")
                }
                "list" -> {
                    val files = dir.listFiles()?.sortedByDescending { it.lastModified() }?.take(20)
                        ?.map { "${it.name} (${it.length() / 1024} KB)" }.orEmpty()
                    Results.done(if (files.isEmpty()) "No recordings found." else files.joinToString("\n"))
                }
                else -> Results.failed("bad_action", "Use start, stop, status, or list.")
            }
        }
    }
}
