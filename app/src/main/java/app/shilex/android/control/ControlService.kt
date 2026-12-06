package app.shilex.android.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.shilex.android.Diag
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * JARVIS's phone control (Android Accessibility) with PIN unlock, screen lock, and power off.
 */
class ControlService : AccessibilityService() {
    private val overlayLazy = lazy { ControlOverlay(this) }
    val overlay: ControlOverlay by overlayLazy
    private val numbersLazy = lazy { NumberOverlay(this) }

    /** "Show numbers" (voice navigation). */
    val numbers: NumberOverlay by numbersLazy
    private val indicatorLazy = lazy { ActiveIndicator(this) }
    val indicator: ActiveIndicator by indicatorLazy

    private val screenOff = ScreenOffReceiver()

    @Volatile private var lastNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()

    override fun onServiceConnected() {
        AirCursor.attach(this)
        instance = this
        Diag.i("control: on")
        androidx.core.content.ContextCompat.registerReceiver(
            this, screenOff, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (app.shilex.android.data.Settings(this).handsFree) app.shilex.android.assistant.VoiceService.start(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && numbersLazy.isInitialized()) numbers.onScreenEvent(event)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - micCheckAt > 10_000L && app.shilex.android.data.Settings(this).handsFree) {
            micCheckAt = now
            app.shilex.android.assistant.VoiceService.start(this)
        }
    }
    private var micCheckAt = 0L

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        AirCursor.detach()
        if (instance === this) instance = null
        ControlSession.end("phone control stopped")
        runCatching { unregisterReceiver(screenOff) }
        if (indicatorLazy.isInitialized()) indicator.hide()
        if (overlayLazy.isInitialized()) overlay.hideAll()
        if (numbersLazy.isInitialized()) numbers.hide()
        Diag.i("control: off")
        super.onDestroy()
    }

    class Snapshot(val packageName: String, val appLabel: String, val elements: List<ScreenElement>, val more: Boolean) {
        val blocked get() = ControlRules.blocked(packageName)
    }

    fun foregroundPackage(): String = appRoot()?.packageName?.toString().orEmpty()

    fun appRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        val activePkg = active?.packageName?.toString()
        val own = { pkg: String? -> pkg == packageName && !Practice.active }
        if (active != null && !own(activePkg) && activeIsApp()) return active
        val top = runCatching {
            windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.layer }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { !own(it.packageName?.toString()) } }
        }.getOrNull()
        if (top?.packageName?.toString() != activePkg) {
            Diag.i("control: active window is ${activePkg ?: "none"}, reading the app ${top?.packageName ?: "none"}")
        }
        return top ?: active
    }

    private fun activeIsApp(): Boolean = runCatching {
        windows.firstOrNull { it.isActive }?.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
    }.getOrDefault(true)

    fun snapshot(): Snapshot? {
        val root = appRoot() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        if (ControlRules.blocked(pkg)) {
            lastNodes = emptyMap()
            return Snapshot(pkg, label, emptyList(), false)
        }
        val elements = mutableListOf<ScreenElement>()
        val nodes = mutableMapOf<Int, AccessibilityNodeInfo>()
        var more = false
        fun visit(node: AccessibilityNodeInfo, insideTappable: Boolean) {
            if (!node.isVisibleToUser) return
            if (node.isScrollable) more = true
            val tappable = node.isClickable || node.isEditable || node.isCheckable
            val own = ownLabel(node)
            val include = when {
                tappable -> true
                own.isNotEmpty() && !insideTappable -> true
                else -> false
            }
            if (include && elements.size < ScreenText.MAX_ELEMENTS) {
                val text = own.ifEmpty { childText(node) }.ifEmpty { node.viewIdResourceName?.substringAfterLast('/').orEmpty() }
                if (text.isNotEmpty() || node.isEditable) {
                    val number = elements.size + 1
                    elements += ScreenElement(number, role(node), text, if (node.isEditable) node.text?.toString().orEmpty() else "")
                    nodes[number] = node
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, insideTappable || tappable) }
        }
        visit(root, false)
        lastNodes = nodes
        return Snapshot(pkg, label, elements, more || elements.size >= ScreenText.MAX_ELEMENTS)
    }

    fun node(number: Int): AccessibilityNodeInfo? = lastNodes[number]?.takeIf { it.refresh() }

    fun findFirst(test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = appRoot() ?: return null
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (!node.isVisibleToUser) return null
            if (test(node)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)?.let { return it }
            return null
        }
        return visit(root)
    }

    fun guardPackage(): String = if (Practice.active) "" else packageName

    fun labelOf(node: AccessibilityNodeInfo): String = ownLabel(node).ifEmpty { childText(node) }

    fun decide(node: AccessibilityNodeInfo, approval: ActionGate.Approval? = null): ActionGate.Decision {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        val acting = target ?: node
        val label = gateLabel(node, acting)
        return ActionGate.tap(
            packageName = node.packageName?.toString().orEmpty(),
            ownPackage = guardPackage(),
            label = label,
            viewId = acting.viewIdResourceName ?: node.viewIdResourceName.orEmpty(),
            password = node.isPassword || acting.isPassword,
            locked = locked(),
            approval = approval,
            now = android.os.SystemClock.elapsedRealtime(),
            adNearby = nearAd(acting),
        )
    }

    fun nearAd(node: AccessibilityNodeInfo): Boolean =
        AdNearby.check(node, resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels / 2)

    fun approvalKey(node: AccessibilityNodeInfo): String {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        val acting = target ?: node
        val label = gateLabel(node, acting)
        return ActionGate.key(node.packageName?.toString().orEmpty(), label, acting.viewIdResourceName ?: node.viewIdResourceName.orEmpty())
    }

    private fun gateLabel(node: AccessibilityNodeInfo, acting: AccessibilityNodeInfo): String {
        val screen = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels
        fun label(n: AccessibilityNodeInfo): String {
            val own = ownLabel(n)
            if (own.isNotEmpty()) return own
            val r = Rect().also(n::getBoundsInScreen)
            return if (r.width().toLong() * r.height() < screen * CARD_SHARE) childText(n) else ""
        }
        return listOf(label(node), label(acting)).distinct().joinToString(" ").trim()
    }

    fun locked(): Boolean = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

    /** Turns the screen off and locks the device. */
    fun lockScreen(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    /** Opens the Android power menu and taps "Power off". */
    suspend fun powerOff(): Boolean {
        if (!performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)) return false
        delay(900)
        val node = findInAllWindows { n ->
            val label = ownLabel(n).lowercase()
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            label == "power off" || label == "shut down" || label == "shutdown" ||
                label.contains("power off") || id.contains("power_off") || id.contains("shutdown")
        } ?: return false
        return clickDirect(node)
    }

    /** Wakes the screen, swipes up, enters [pin] on the lock screen keypad, and taps the submit arrow. */
    @Suppress("DEPRECATION")
    suspend fun unlockWithPin(pin: String): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val wakeLock = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "jarvis:unlock",
        )
        runCatching { wakeLock.acquire(5_000L) }
        try {
            delay(500)
            if (!locked()) return true
            val metrics = resources.displayMetrics
            val x = metrics.widthPixels / 2f
            swipe(x, metrics.heightPixels * 0.80f, x, metrics.heightPixels * 0.25f, durationMs = 250)
            delay(600)
            if (!locked()) return true

            for (ch in pin) {
                val digit = ch.toString()
                val key = findInAllWindows { n ->
                    val label = ownLabel(n)
                    val id = n.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
                    label == digit || label.startsWith("$digit ") || id == "key$digit" || id == "key_$digit"
                }
                if (key != null) {
                    clickDirect(key)
                    delay(150)
                }
            }

            if (locked()) {
                delay(200)
                val enter = findInAllWindows { n ->
                    val label = ownLabel(n).lowercase()
                    val id = n.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
                    id == "key_enter" || id == "enter" || id == "ok" || id.contains("enter") ||
                        label == "enter" || label == "ok" || label == "done" || label == "confirm" ||
                        label == "next" || label == "submit" || label.contains("enter") || label.contains("confirm")
                }
                if (enter != null) clickDirect(enter)
            }
            delay(500)
            return !locked()
        } finally {
            runCatching { if (wakeLock.isHeld) wakeLock.release() }
        }
    }

    private fun findInAllWindows(test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (!node.isVisibleToUser) return null
            if (test(node)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)?.let { return it }
            return null
        }
        val roots = buildList {
            rootInActiveWindow?.let(::add)
            runCatching { windows.sortedByDescending { it.layer }.mapNotNull { it.root } }.getOrNull()?.let(::addAll)
        }
        return roots.firstNotNullOfOrNull(::visit)
    }

    private fun clickDirect(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        val bounds = Rect().also(node::getBoundsInScreen)
        return tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    fun click(node: AccessibilityNodeInfo, approval: ActionGate.Approval? = null): Boolean {
        val decision = decide(node, approval)
        if (decision.verdict != ActionGate.Verdict.Allow) {
            Diag.i("control: tap refused (${decision.reason})")
            return false
        }
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        val bounds = Rect().also(node::getBoundsInScreen)
        return tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    fun type(node: AccessibilityNodeInfo, text: String): Boolean {
        val decision = ActionGate.type(
            node.packageName?.toString().orEmpty(), guardPackage(), node.isPassword,
            "${node.hintText ?: ""} ${node.contentDescription ?: ""} ${node.viewIdResourceName ?: ""}", locked(),
        )
        if (decision.verdict != ActionGate.Verdict.Allow) {
            Diag.i("control: typing refused (${decision.reason})")
            return false
        }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun focusedField(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    fun scroll(down: Boolean): Boolean {
        if (ActionGate.navigate(foregroundPackage(), packageName, locked()).verdict != ActionGate.Verdict.Allow) return false
        val root = appRoot() ?: return false
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isScrollable && node.isVisibleToUser) {
                val r = Rect().also(node::getBoundsInScreen)
                if (r.width() * r.height() > bestArea) {
                    best = node
                    bestArea = r.width() * r.height()
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        visit(root)
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (best?.performAction(action) == true) return true
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val (from, to) = if (down) metrics.heightPixels * 0.7f to metrics.heightPixels * 0.3f else metrics.heightPixels * 0.3f to metrics.heightPixels * 0.7f
        return swipe(x, from, x, to)
    }

    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { done ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val shot = result.hardwareBuffer.use { buffer ->
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        }
                        done.resume(shot)
                    }

                    override fun onFailure(errorCode: Int) {
                        Diag.w("control: screenshot refused ($errorCode)")
                        done.resume(null)
                    }
                },
            )
        }
    }

    fun tapAt(x: Float, y: Float, label: String = "", approval: ActionGate.Approval? = null): Boolean {
        if (overlay.confirming) return false
        val node = nodeAt(x, y)
        val pkg = node?.packageName?.toString() ?: foregroundPackage()
        val decision = ActionGate.tap(
            pkg, guardPackage(), listOfNotNull(label, node?.let(::labelOf)).joinToString(" "),
            node?.viewIdResourceName.orEmpty(), node?.isPassword == true, locked(), approval,
            android.os.SystemClock.elapsedRealtime(),
            adNearby = node?.let(::nearAd) == true,
        )
        if (decision.verdict != ActionGate.Verdict.Allow) {
            Diag.i("control: tap refused (${decision.reason})")
            return false
        }
        return tap(x, y)
    }

    fun globalAction(action: Int): ActionGate.Decision {
        val decision = ActionGate.navigate(foregroundPackage(), packageName, locked())
        if (decision.verdict == ActionGate.Verdict.Allow && !performGlobalAction(action)) {
            return ActionGate.Decision(ActionGate.Verdict.Refuse, ActionGate.Reason.None)
        }
        return decision
    }

    fun nodeAt(x: Float, y: Float): AccessibilityNodeInfo? {
        val point = Rect()
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (!node.isVisibleToUser) return null
            node.getBoundsInScreen(point)
            if (!point.contains(x.toInt(), y.toInt())) return null
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(::visit)?.let { return it }
            return node
        }
        return windows.sortedByDescending { it.layer }.firstNotNullOfOrNull { it.root?.let(::visit) }
    }

    suspend fun waitFor(packageName: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (foregroundPackage() == packageName) return true
            delay(250)
        }
        return false
    }

    private fun tap(x: Float, y: Float) = swipe(x, y, x, y, durationMs = 60)

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun ownLabel(node: AccessibilityNodeInfo): String =
        (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()

    private fun childText(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun visit(n: AccessibilityNodeInfo) {
            if (parts.size >= 3) return
            ownLabel(n).takeIf { it.isNotEmpty() && n !== node }?.let { parts += it }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::visit)
        }
        visit(node)
        return parts.joinToString(" · ")
    }

    private fun role(node: AccessibilityNodeInfo): String = when {
        node.isEditable -> "field"
        node.isCheckable -> if (node.isChecked) "switch on" else "switch off"
        node.isClickable -> "button"
        else -> "text"
    }

    fun answerOrEndCall(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) performGlobalAction(GLOBAL_ACTION_KEYCODE_HEADSETHOOK) else false
    fun takeScreenshotAction(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun toggleSplitScreen(): Boolean = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
    fun longPress(x: Float, y: Float, durationMs: Long = 800): Boolean = swipe(x, y, x, y, durationMs)
    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 400): Boolean = swipe(x1, y1, x2, y2, durationMs)
    fun pinchZoom(zoomIn: Boolean): Boolean {
        val m = resources.displayMetrics; val cx = m.widthPixels / 2f; val cy = m.heightPixels / 2f
        val d1 = if (zoomIn) 80f else 280f; val d2 = if (zoomIn) 280f else 80f
        val p1 = Path().apply { moveTo(cx - d1, cy); lineTo(cx - d2, cy) }
        val p2 = Path().apply { moveTo(cx + d1, cy); lineTo(cx + d2, cy) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p1, 0, 350)).addStroke(GestureDescription.StrokeDescription(p2, 0, 350)).build()
        return dispatchGesture(g, null, null)
    }
    suspend fun multiSwipe(direction: String, count: Int): Boolean {
        val m = resources.displayMetrics; val cx = m.widthPixels / 2f; val cy = m.heightPixels / 2f
        repeat(count) {
            when (direction.lowercase()) {
                "up" -> swipe(cx, m.heightPixels * 0.75f, cx, m.heightPixels * 0.25f, 220)
                "down" -> swipe(cx, m.heightPixels * 0.25f, cx, m.heightPixels * 0.75f, 220)
                "left" -> swipe(m.widthPixels * 0.80f, cy, m.widthPixels * 0.20f, cy, 220)
                "right" -> swipe(m.widthPixels * 0.20f, cy, m.widthPixels * 0.80f, cy, 220)
            }
            delay(280)
        }
        return true
    }
    companion object {
        private const val CARD_SHARE = 0.12
        @Volatile var instance: ControlService? = null
            private set
    }
}
