package app.shilex.android.tools

import app.shilex.android.control.ControlService
import org.json.JSONObject

object GestureTools {
    fun all(): List<PhoneTool> = listOf(GestureTool)

    private object GestureTool : PhoneTool {
        override val name = "ui_gesture"

        override fun declaration() = Schema.function(
            name,
            "Advanced screen gestures: long_press, drag, pinch_zoom, or multi_swipe. Coordinates x1,y1,x2,y2 are 0 to 1000 normalized screen positions.",
            Schema.string("action", "Gesture type.", required = true, choices = listOf("long_press", "drag", "pinch_zoom", "multi_swipe")),
            Schema.integer("x1", "Start X (0-1000)."),
            Schema.integer("y1", "Start Y (0-1000)."),
            Schema.integer("x2", "End X (0-1000) for drag."),
            Schema.integer("y2", "End Y (0-1000) for drag."),
            Schema.integer("duration_ms", "Duration in milliseconds (default 800 for long_press, 400 for drag)."),
            Schema.string("direction", "For pinch_zoom: 'in' or 'out'. For multi_swipe: 'up', 'down', 'left', 'right'."),
            Schema.integer("count", "Number of swipes for multi_swipe (default 3)."),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val service = ControlService.instance
                ?: return Results.failed("no_control", "Phone Control accessibility service is not enabled.")
            val m = service.resources.displayMetrics
            fun sx(v: Int) = (v.coerceIn(0, 1000) / 1000f) * m.widthPixels
            fun sy(v: Int) = (v.coerceIn(0, 1000) / 1000f) * m.heightPixels

            val ok = when (args.text("action")) {
                "long_press" -> service.longPress(sx(args.optInt("x1", 500)), sy(args.optInt("y1", 500)), args.optInt("duration_ms", 800).toLong())
                "drag" -> service.drag(sx(args.optInt("x1", 500)), sy(args.optInt("y1", 500)), sx(args.optInt("x2", 500)), sy(args.optInt("y2", 200)), args.optInt("duration_ms", 400).toLong())
                "pinch_zoom" -> service.pinchZoom(args.text("direction").lowercase() != "out")
                "multi_swipe" -> service.multiSwipe(args.text("direction").ifEmpty { "up" }, args.optInt("count", 3).coerceIn(1, 10))
                else -> return Results.failed("bad_action", "Unknown gesture.")
            }
            return if (ok) Results.done("Gesture completed.") else Results.failed("gesture_failed", "Could not dispatch gesture.")
        }
    }
}
