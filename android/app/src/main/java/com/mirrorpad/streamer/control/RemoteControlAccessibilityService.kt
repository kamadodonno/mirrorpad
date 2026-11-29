package com.mirrorpad.streamer.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.mirrorpad.streamer.protocol.MirrorProtocol
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MirrorPadTouch"

        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        @Volatile
        var isControlAllowed: Boolean = true

        fun isServiceConnected(): Boolean = instance != null
    }

    private var gestureThread: HandlerThread? = null
    private var gestureHandler: Handler? = null

    private var downPoint = PointF(0f, 0f)
    private var downTimeMs = 0L
    private var dragging = false
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var gestureInFlight = false
    private var fingerDown = false
    private var releasePending = false
    private var lastDispatchedPoint = PointF(0f, 0f)
    private var latestPoint = PointF(0f, 0f)
    private val pendingMoves = ArrayList<PointF>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        gestureThread = HandlerThread("MirrorPadGesture").apply { start() }
        gestureHandler = Handler(gestureThread!!.looper)
        Log.d(TAG, "Accessibility service connected")
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        gestureThread?.quitSafely()
        gestureThread = null
        gestureHandler = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
        resetGestureState()
    }

    fun handleTouch(action: Int, xNorm: Float, yNorm: Float) {
        if (!isControlAllowed) return
        val handler = gestureHandler ?: return
        val pt = normalizedToScreen(xNorm, yNorm)

        handler.post {
            when (action) {
                MirrorProtocol.TOUCH_DOWN -> {
                    resetGestureState()
                    fingerDown = true
                    dragging = false
                    downPoint = pt
                    downTimeMs = System.currentTimeMillis()
                    lastDispatchedPoint = pt
                    latestPoint = pt
                    pendingMoves.clear()
                }

                MirrorProtocol.TOUCH_MOVE -> {
                    if (!fingerDown) return@post
                    latestPoint = pt
                    if (!dragging) {
                        val dist = hypot((pt.x - downPoint.x).toDouble(), (pt.y - downPoint.y).toDouble())
                        if (dist >= 14.0) {
                            dragging = true
                            pendingMoves.add(pt)
                            dispatchInitialDragStroke()
                        }
                    } else {
                        pendingMoves.add(pt)
                        if (!gestureInFlight) {
                            dispatchNextDragContinuation()
                        }
                    }
                }

                MirrorProtocol.TOUCH_UP -> {
                    if (!fingerDown) return@post
                    latestPoint = pt
                    fingerDown = false
                    val heldMs = System.currentTimeMillis() - downTimeMs

                    if (!dragging) {
                        val tapDuration = if (heldMs >= 420L) 550L else 40L
                        dispatchSingleTap(pt, tapDuration)
                    } else {
                        pendingMoves.add(pt)
                        releasePending = true
                        if (!gestureInFlight) {
                            dispatchNextDragContinuation()
                        }
                    }
                }

                MirrorProtocol.TOUCH_CANCEL -> {
                    fingerDown = false
                    if (dragging) {
                        releasePending = true
                        if (!gestureInFlight) {
                            dispatchNextDragContinuation()
                        }
                    } else {
                        resetGestureState()
                    }
                }
            }
        }
    }

    fun performNavAction(action: Int) {
        if (!isControlAllowed) return
        Log.d(TAG, "performNavAction: $action")
        when (action) {
            MirrorProtocol.NAV_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            MirrorProtocol.NAV_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            MirrorProtocol.NAV_RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            MirrorProtocol.NAV_NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            MirrorProtocol.NAV_POWER_MENU -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            MirrorProtocol.NAV_VOL_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            MirrorProtocol.NAV_VOL_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
        }
    }

    private fun adjustVolume(direction: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        am.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun dispatchSingleTap(pt: PointF, durationMs: Long) {
        val path = Path().apply {
            moveTo(pt.x, pt.y)
            lineTo(pt.x + 0.5f, pt.y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs, false)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, null, gestureHandler)
        Log.d(TAG, "dispatchSingleTap (${pt.x}, ${pt.y}) dur=$durationMs ok=$ok")
        resetGestureState()
    }

    private fun dispatchInitialDragStroke() {
        val path = Path().apply {
            moveTo(downPoint.x, downPoint.y)
            for (p in pendingMoves) {
                lineTo(p.x, p.y)
            }
            lastDispatchedPoint = pendingMoves.lastOrNull() ?: downPoint
            pendingMoves.clear()
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 30L, true)
        activeStroke = stroke
        gestureInFlight = true
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, gestureCallback, gestureHandler)
        if (!ok) {
            resetGestureState()
        }
    }

    private fun dispatchNextDragContinuation() {
        val prev = activeStroke
        if (prev == null) {
            resetGestureState()
            return
        }

        if (pendingMoves.isEmpty() && !releasePending) {
            // Nothing new to draw yet; wait for next MOVE or UP.
            return
        }

        val path = Path().apply {
            moveTo(lastDispatchedPoint.x, lastDispatchedPoint.y)
            if (pendingMoves.isNotEmpty()) {
                for (p in pendingMoves) {
                    lineTo(p.x, p.y)
                }
                lastDispatchedPoint = pendingMoves.last()
                pendingMoves.clear()
            } else {
                lineTo(latestPoint.x, latestPoint.y)
                lastDispatchedPoint = latestPoint
            }
        }

        val shouldContinue = fingerDown && !releasePending
        val duration = if (shouldContinue) 28L else 20L
        val nextStroke = prev.continueStroke(path, 0L, duration, shouldContinue)
        activeStroke = if (shouldContinue) nextStroke else null
        if (!shouldContinue) {
            releasePending = false
        }
        gestureInFlight = true
        val gesture = GestureDescription.Builder().addStroke(nextStroke).build()
        val ok = dispatchGesture(gesture, gestureCallback, gestureHandler)
        if (!ok) {
            resetGestureState()
        }
    }

    private val gestureCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            gestureInFlight = false
            if (releasePending || pendingMoves.isNotEmpty()) {
                dispatchNextDragContinuation()
            } else if (!fingerDown) {
                activeStroke = null
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            resetGestureState()
        }
    }

    private fun resetGestureState() {
        activeStroke = null
        gestureInFlight = false
        fingerDown = false
        dragging = false
        releasePending = false
        pendingMoves.clear()
    }

    private fun normalizedToScreen(xNorm: Float, yNorm: Float): PointF {
        val dmService = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val defaultDisplay = dmService.getDisplay(Display.DEFAULT_DISPLAY)
        val dispCtx = if (defaultDisplay != null) createDisplayContext(defaultDisplay) else this
        val wm = dispCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val width: Float
        val height: Float
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            width = bounds.width().toFloat()
            height = bounds.height().toFloat()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            defaultDisplay?.getRealMetrics(dm)
            width = (if (dm.widthPixels > 0) dm.widthPixels else 1080).toFloat()
            height = (if (dm.heightPixels > 0) dm.heightPixels else 1920).toFloat()
        }
        val x = min(max(xNorm, 0f), 1f) * max(1f, width - 1f)
        val y = min(max(yNorm, 0f), 1f) * max(1f, height - 1f)
        return PointF(x.coerceAtLeast(1f), y.coerceAtLeast(1f))
    }
}
