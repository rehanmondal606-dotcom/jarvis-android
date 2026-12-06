package app.shilex.android.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.shilex.android.assistant.VoiceSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

object FaceIdTools {
    fun all(): List<PhoneTool> = listOf(FaceIdTool)

    private object FaceIdTool : PhoneTool {
        override val name = "face_id"

        override fun declaration() = Schema.function(
            name,
            "Register the owner's face or verify who is currently looking at the phone using the front camera.",
            Schema.string("action", "enroll (save owner's face) or verify (check if current person is the owner)", required = true, choices = listOf("enroll", "verify")),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val ctx = host.context
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                return Results.failed("camera_permission_needed", "Camera permission is required. Please allow Camera access for JARVIS.")
            }
            val ownerFile = File(ctx.filesDir, "owner_face.jpg")
            return when (args.text("action")) {
                "enroll" -> {
                    val bytes = snapFrontCamera(ctx) ?: return Results.failed("camera_failed", "Could not capture a photo from the front camera.")
                    ownerFile.writeBytes(bytes)
                    Results.done("Face registered and saved to ${ownerFile.absolutePath}. I will recognize you now.")
                }
                "verify" -> {
                    if (!ownerFile.exists()) {
                        return Results.failed("not_enrolled", "Your face isn't registered yet. Ask me to register your face first.")
                    }
                    val liveBytes = snapFrontCamera(ctx) ?: return Results.failed("camera_failed", "Could not capture a live photo from the front camera.")
                    val liveFile = File(ctx.cacheDir, "face_check_${System.currentTimeMillis()}.jpg").apply { writeBytes(liveBytes) }
                    val session = VoiceSession.get(ctx)
                    session.sendImage(ownerFile.readBytes(), ownerFile.absolutePath, "[Reference photo of Rehan, the phone owner]")
                    session.sendImage(liveBytes, liveFile.absolutePath, "[Live front-camera photo right now. Compare this face with Rehan's reference photo and say clearly if it is Rehan or someone else.]")
                    Results.done("Captured live photo (${liveFile.absolutePath}) and sent both photos for face comparison.")
                }
                else -> Results.failed("bad_action", "Use enroll or verify.")
            }
        }

        private suspend fun snapFrontCamera(ctx: Context): ByteArray? = withTimeoutOrNull(6000L) {
            val app = ctx.applicationContext
            val result = CompletableDeferred<ByteArray?>()
            val exec = Executors.newSingleThreadExecutor()
            var owner: OneShotOwner? = null
            var provider: ProcessCameraProvider? = null

            withContext(Dispatchers.Main) {
                val o = OneShotOwner().also { it.start() }
                owner = o
                val future = ProcessCameraProvider.getInstance(app)
                future.addListener({
                    val p = runCatching { future.get() }.getOrNull()
                    if (p == null) {
                        result.complete(null)
                        return@addListener
                    }
                    provider = p
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(640, 480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                    var frames = 0
                    analysis.setAnalyzer(exec) { proxy ->
                        frames++
                        if (frames < 3) { // skip first 2 frames so auto-exposure settles
                            proxy.close()
                            return@setAnalyzer
                        }
                        val jpeg = runCatching {
                            val raw = proxy.toBitmap()
                            val rot = proxy.imageInfo.rotationDegrees.toFloat()
                            val bmp = if (rot != 0f) {
                                val m = Matrix().apply { postRotate(rot) }
                                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                            } else raw
                            ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
                        }.getOrNull()
                        proxy.close()
                        if (!result.isCompleted) result.complete(jpeg)
                    }
                    runCatching {
                        p.unbindAll()
                        p.bindToLifecycle(o, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                    }.onFailure { if (!result.isCompleted) result.complete(null) }
                }, ContextCompat.getMainExecutor(app))
            }

            try {
                result.await()
            } finally {
                withContext(Dispatchers.Main) {
                    runCatching { provider?.unbindAll() }
                    owner?.stop()
                }
                exec.shutdown()
            }
        }
    }

    private class OneShotOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun start() {
            registry.currentState = Lifecycle.State.CREATED
            registry.currentState = Lifecycle.State.STARTED
            registry.currentState = Lifecycle.State.RESUMED
        }
        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}
