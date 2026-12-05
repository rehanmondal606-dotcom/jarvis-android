package app.shilex.android.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Diag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Unrestricted ControlSession: stays active with no idle timeout or screen-off cutoff.
 */
object ControlSession {
    private val main = Handler(Looper.getMainLooper())
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()
    @Volatile private var lastUse = 0L

    fun start(context: Context) {
        touch()
        if (_active.value) return
        _active.value = true
        Diag.i("session: active, display kept awake")
        main.post { ControlService.instance?.indicator?.show() }
    }

    /** A command or reply happened: the session is in use. */
    fun touch() {
        lastUse = SystemClock.elapsedRealtime()
    }

    /** Ends the session and lets Android's own display timeout apply again. */
    fun end(reason: String) {
        if (!_active.value) return
        _active.value = false
        main.post { ControlService.instance?.indicator?.hide() }
        Diag.i("session: ended ($reason)")
    }
}

/** Screen-off no longer terminates the control session. */
class ScreenOffReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        // Keep session active
    }
}
