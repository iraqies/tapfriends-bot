package com.tapfriends.bot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/**
 * Performs the actual screen taps via accessibility gestures.
 * The bot loop in BotService only needs [tap]; everything else is plumbing.
 */
class TapAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Tap at raw screen coordinates. Returns false if no service is bound. */
    fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    companion object {
        @Volatile
        var instance: TapAccessibilityService? = null
            private set

        val isRunning: Boolean get() = instance != null

        fun tapAt(x: Float, y: Float): Boolean = instance?.tap(x, y) ?: false
    }
}
