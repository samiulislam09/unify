package com.unify.phone

import android.accessibilityservice.*
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

// No window content, events or key filtering. ScreenService authorizes each individual gesture.
class TouchService : AccessibilityService() {
    companion object {
        var current: TouchService? = null
            private set
    }

    override fun onServiceConnected() {
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun perform(data: JSONObject, size: Pair<Int, Int>) {
        val coords = listOf("x", "y", "endX", "endY").map { data.optDouble(it) }
        if (coords.any { it !in 0.0..1.0 }) return
        val (x, y, a, b) =
            coords.mapIndexed { i, n ->
                (n * (if (i % 2 == 0) size.first - 1 else size.second - 1)).toFloat()
            }
        val drag = kotlin.math.hypot(a - x, b - y) > 8
        val path =
            Path().apply {
                moveTo(x, y)
                if (drag) lineTo(a, b)
            }
        val stroke = GestureDescription.StrokeDescription(path, 0, if (drag) 320 else 55)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }
}
