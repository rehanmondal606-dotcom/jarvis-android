package app.shilex.android.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Low-battery front-camera Air Cursor:
 * - 1 finger (index): move cursor; pinch thumb+index to click
 * - 2 fingers (index+middle): move up/down to scroll
 * - Closed fist: Back
 * Runs at ~10 FPS on 320x240 frames and auto-stops when the screen turns off.
 */
object AirCursor {
    @Volatile var running = false
        _active.value = false
        private set
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active
    private var lastHandAt = 0L
    private var powerManager: PowerManager? = null
    @Volatile private var service: AccessibilityService? = null

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var lifecycleOwner: ServiceLifecycleOwner? = null
    private var landmarker: HandLandmarker? = null
    private var cursorView: View? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var screenOffReceiver: BroadcastReceiver? = null

    private var cursorX = 500f
    private var cursorY = 1000f
    private var lastFrameAt = 0L
    private var lastActionAt = 0L
    private var lastTwoFingerY: Float? = null

    fun attach(svc: AccessibilityService) {
        service = svc
    }

    fun detach() {
        stop()
        service = null
    }

    fun toggle(context: Context): Boolean {
        if (running) stop() else start(context)
        return running
    }

    fun start(context: Context) {
        val svc = service ?: return
        if (running) return
        running = true
        _active.value = true
        lastHandAt = SystemClock.uptimeMillis()
        powerManager = context.applicationContext.getSystemService(PowerManager::class.java)

        val app = context.applicationContext
        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.6f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { res, _ -> onResult(res) }
            .build()
        landmarker = runCatching { HandLandmarker.createFromOptions(app, opts) }.getOrNull() ?: run {
            running = false
            return
        }

        main.post {
            showCursor(svc)
            val owner = ServiceLifecycleOwner().also { it.start() }
            lifecycleOwner = owner
            val future = ProcessCameraProvider.getInstance(app)
            future.addListener({
                val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(320, 240))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(executor) { proxy -> processFrame(proxy) }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                }
            }, ContextCompat.getMainExecutor(app))
        }

        screenOffReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { stop() }
        }.also { app.registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
    }

    fun stop() {
        if (!running) return
        running = false
        val svc = service
        main.post {
            lifecycleOwner?.stop()
            lifecycleOwner = null
            if (svc != null && cursorView != null) {
                runCatching { svc.getSystemService(WindowManager::class.java).removeView(cursorView) }
            }
            cursorView = null
            cursorParams = null
        }
        runCatching { screenOffReceiver?.let { svc?.applicationContext?.unregisterReceiver(it) } }
        screenOffReceiver = null
        runCatching { landmarker?.close() }
        landmarker = null
        lastTwoFingerY = null
    }

    private fun processFrame(proxy: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        if (running && now - lastHandAt > 45_000L) { proxy.close(); stop(); return }
        val minGap = if (powerManager?.isPowerSaveMode == true) 165L else 100L
        if (!running || now - lastFrameAt < minGap) {
            proxy.close()
            return
        }
        lastFrameAt = now
        runCatching {
            val bmp = proxy.toBitmap()
            landmarker?.detectAsync(BitmapImageBuilder(bmp).build(), now)
        }
        proxy.close()
    }

    private fun onResult(result: HandLandmarkerResult) {
        val svc = service ?: return
        val hand = result.landmarks().firstOrNull() ?: run {
            lastTwoFingerY = null
            return
        }
        val now = SystemClock.uptimeMillis()
        lastHandAt = now
        val dm = svc.resources.displayMetrics

        // Finger extended checks (tip higher than PIP joint in image coords)
        val indexUp = hand[8].y() < hand[6].y()
        val middleUp = hand[12].y() < hand[10].y()
        val ringUp = hand[16].y() < hand[14].y()
        val pinkyUp = hand[20].y() < hand[18].y()

        // 1. Closed fist -> Back
        if (!indexUp && !middleUp && !ringUp && !pinkyUp) {
            lastTwoFingerY = null
            if (now - lastActionAt > 1100L) {
                lastActionAt = now
                main.post { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            }
            return
        }

        // 2. Two fingers (index + middle) -> Scroll up / down
        if (indexUp && middleUp && !ringUp && !pinkyUp) {
            val y = hand[8].y()
            val prev = lastTwoFingerY
            if (prev != null && now - lastActionAt > 450L) {
                val dy = y - prev
                if (dy > 0.06f) { // moving down -> scroll down
                    lastActionAt = now
                    dispatchSwipe(svc, dm.widthPixels / 2f, dm.heightPixels * 0.7f, dm.heightPixels * 0.3f)
                    lastTwoFingerY = y
                    return
                } else if (dy < -0.06f) { // moving up -> scroll up
                    lastActionAt = now
                    dispatchSwipe(svc, dm.widthPixels / 2f, dm.heightPixels * 0.3f, dm.heightPixels * 0.7f)
                    lastTwoFingerY = y
                    return
                }
            }
            if (prev == null) lastTwoFingerY = y
            return
        }

        lastTwoFingerY = null

        // 3. One finger (index) -> Cursor + Pinch to Click
        if (indexUp) {
            val targetX = (1f - hand[8].x()) * dm.widthPixels // mirror front camera
            val targetY = hand[8].y() * dm.heightPixels
            cursorX += (targetX - cursorX) * 0.35f
            cursorY += (targetY - cursorY) * 0.35f
            main.post { moveCursor(svc, cursorX, cursorY) }

            val pinchDist = hypot((hand[4].x() - hand[8].x()).toDouble(), (hand[4].y() - hand[8].y()).toDouble())
            if (pinchDist < 0.055 && now - lastActionAt > 750L) {
                lastActionAt = now
                dispatchTap(svc, cursorX, cursorY)
            }
        }
    }

    private fun showCursor(svc: AccessibilityService) {
        val wm = svc.getSystemService(WindowManager::class.java)
        val size = (22 * svc.resources.displayMetrics.density).roundToInt()
        val view = View(svc).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(210, 0, 210, 255))
                setStroke(4, Color.WHITE)
            }
        }
        val p = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = cursorX.roundToInt()
            y = cursorY.roundToInt()
        }
        cursorView = view
        cursorParams = p
        runCatching { wm.addView(view, p) }
    }

    private fun moveCursor(svc: AccessibilityService, x: Float, y: Float) {
        val v = cursorView ?: return
        val p = cursorParams ?: return
        p.x = x.roundToInt()
        p.y = y.roundToInt()
        runCatching { svc.getSystemService(WindowManager::class.java).updateViewLayout(v, p) }
    }

    private fun dispatchTap(svc: AccessibilityService, x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        main.post { svc.dispatchGesture(gesture, null, null) }
    }

    private fun dispatchSwipe(svc: AccessibilityService, x: Float, y1: Float, y2: Float) {
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        main.post { svc.dispatchGesture(gesture, null, null) }
    }

    private class ServiceLifecycleOwner : LifecycleOwner {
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
