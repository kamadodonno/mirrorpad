package com.mirrorpad.streamer.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.mirrorpad.streamer.display.DisplayAspectHelper
import com.mirrorpad.streamer.protocol.MirrorProtocol
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MirrorPadTouch"
        private const val TAP_HOLD_THRESHOLD_MS = 140L
        private const val DRAG_SLOP_PX = 12.0

        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        @Volatile
        var isControlAllowed: Boolean = true

        @Volatile
        var isMultiTouchAllowed: Boolean = true

        fun isServiceConnected(): Boolean = instance != null
    }

    private data class PointerTrack(
        val pointerId: Int,
        var downPoint: PointF,
        var lastSentPoint: PointF,
        var currentPoint: PointF,
        var moved: Boolean = false,
        var isDown: Boolean = true,
        var activeStroke: GestureDescription.StrokeDescription? = null
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var keepAwakeView: View? = null

    private var gestureThread: HandlerThread? = null
    private var gestureHandler: Handler? = null

    private val activePointers = LinkedHashMap<Int, PointerTrack>()
    private var gestureInFlight = false
    private var continuousSession = false

    private val pendingHoldStart = Runnable {
        if (activePointers.isNotEmpty() && !continuousSession) {
            continuousSession = true
            if (!gestureInFlight) {
                dispatchMultiPointerStep()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        gestureThread = HandlerThread("MirrorPadGesture").apply { start() }
        gestureHandler = Handler(gestureThread!!.looper)
        Log.d(TAG, "Accessibility service connected")
    }

    override fun onDestroy() {
        setKeepAwakeOverlay(false)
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

    fun setKeepAwakeOverlay(enabled: Boolean) {
        mainHandler.post {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            if (enabled) {
                if (keepAwakeView != null) return@post
                try {
                    val v = View(this)
                    val params = WindowManager.LayoutParams(
                        1,
                        1,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                        PixelFormat.TRANSPARENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                    }
                    wm.addView(v, params)
                    keepAwakeView = v
                } catch (t: Throwable) {
                    Log.w(TAG, "KeepAwake overlay failed", t)
                }
            } else {
                val v = keepAwakeView ?: return@post
                keepAwakeView = null
                try {
                    wm.removeViewImmediate(v)
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun handleTouch(pointerId: Int, action: Int, xNorm: Float, yNorm: Float) {
        if (!isControlAllowed) return
        val effectiveId = if (isMultiTouchAllowed) pointerId else 0
        if (!isMultiTouchAllowed && pointerId != 0) return

        val handler = gestureHandler ?: return
        val pt = normalizedToScreen(xNorm, yNorm)

        handler.post {
            when (action) {
                MirrorProtocol.TOUCH_DOWN -> {
                    val hadActiveStrokes = activePointers.values.any { it.activeStroke != null }
                    val track = PointerTrack(
                        pointerId = effectiveId,
                        downPoint = pt,
                        lastSentPoint = pt,
                        currentPoint = pt
                    )
                    activePointers[effectiveId] = track

                    if (activePointers.size == 1 && !continuousSession && !gestureInFlight) {
                        // Wait 140ms: normal clicks lift before 140ms and fire an instant clean tap;
                        // holding >140ms, moving >12px, or adding a 2nd finger enters continuous hold/drag mode.
                        handler.removeCallbacks(pendingHoldStart)
                        handler.postDelayed(pendingHoldStart, TAP_HOLD_THRESHOLD_MS)
                    } else {
                        handler.removeCallbacks(pendingHoldStart)
                        continuousSession = true
                        if (hadActiveStrokes) {
                            for (t in activePointers.values) {
                                t.activeStroke = null
                            }
                            gestureInFlight = false
                        }
                        if (!gestureInFlight) {
                            dispatchMultiPointerStep()
                        }
                    }
                }

                MirrorProtocol.TOUCH_MOVE -> {
                    val track = activePointers[effectiveId] ?: return@post
                    track.currentPoint = pt
                    if (!track.moved) {
                        val dist = hypot(
                            (pt.x - track.downPoint.x).toDouble(),
                            (pt.y - track.downPoint.y).toDouble()
                        )
                        if (dist >= DRAG_SLOP_PX) {
                            track.moved = true
                            handler.removeCallbacks(pendingHoldStart)
                            continuousSession = true
                        }
                    }
                    if (continuousSession && !gestureInFlight) {
                        dispatchMultiPointerStep()
                    }
                }

                MirrorProtocol.TOUCH_UP -> {
                    val track = activePointers[effectiveId] ?: return@post
                    track.currentPoint = pt
                    track.isDown = false

                    if (!continuousSession && activePointers.size == 1 && !gestureInFlight) {
                        handler.removeCallbacks(pendingHoldStart)
                        activePointers.clear()
                        dispatchSingleTap(pt, 35L)
                    } else {
                        handler.removeCallbacks(pendingHoldStart)
                        continuousSession = true
                        if (!gestureInFlight) {
                            dispatchMultiPointerStep()
                        }
                    }
                }

                MirrorProtocol.TOUCH_CANCEL -> {
                    val track = activePointers[effectiveId] ?: return@post
                    track.isDown = false
                    if (!continuousSession && activePointers.size == 1 && !gestureInFlight) {
                        handler.removeCallbacks(pendingHoldStart)
                        activePointers.clear()
                    } else {
                        handler.removeCallbacks(pendingHoldStart)
                        continuousSession = true
                        if (!gestureInFlight) {
                            dispatchMultiPointerStep()
                        }
                    }
                }
            }
        }
    }

    fun performNavAction(action: Int) {
        if (!isControlAllowed) return
        when (action) {
            MirrorProtocol.NAV_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            MirrorProtocol.NAV_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            MirrorProtocol.NAV_RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            MirrorProtocol.NAV_NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            MirrorProtocol.NAV_POWER_MENU -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            MirrorProtocol.NAV_VOL_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            MirrorProtocol.NAV_VOL_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
            MirrorProtocol.NAV_ROTATE -> DisplayAspectHelper.togglePhoneRotation(this)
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
        try {
            dispatchGesture(gesture, null, gestureHandler)
        } catch (_: Exception) {
        }
        resetGestureState()
    }

    private fun dispatchMultiPointerStep() {
        if (activePointers.isEmpty()) {
            resetGestureState()
            return
        }

        val maxStrokes = GestureDescription.getMaxStrokeCount().coerceAtLeast(1)
        val builder = GestureDescription.Builder()
        var added = 0
        val toRemove = ArrayList<Int>()
        var anyMovingOrEnding = false

        for (track in activePointers.values) {
            val dist = hypot(
                (track.currentPoint.x - track.lastSentPoint.x).toDouble(),
                (track.currentPoint.y - track.lastSentPoint.y).toDouble()
            )
            if (!track.isDown || dist >= 0.5) {
                anyMovingOrEnding = true
                break
            }
        }
        // Short 18ms chunks while actively dragging/lifting; 55ms chunks while stationary holding
        val chunkDuration = if (anyMovingOrEnding) 18L else 55L

        for (track in activePointers.values) {
            if (added >= maxStrokes) break
            val from = track.lastSentPoint
            val to = track.currentPoint
            val path = Path().apply {
                moveTo(from.x, from.y)
                if (hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble()) < 0.25) {
                    lineTo(from.x, from.y)
                } else {
                    lineTo(to.x, to.y)
                }
            }
            val keepAlive = track.isDown
            val nextStroke = try {
                val prev = track.activeStroke
                if (prev != null) {
                    prev.continueStroke(path, 0L, chunkDuration, keepAlive)
                } else {
                    GestureDescription.StrokeDescription(path, 0L, chunkDuration, keepAlive)
                }
            } catch (_: Exception) {
                GestureDescription.StrokeDescription(path, 0L, chunkDuration, keepAlive)
            }

            builder.addStroke(nextStroke)
            added++
            track.lastSentPoint = to
            if (keepAlive) {
                track.activeStroke = nextStroke
            } else {
                track.activeStroke = null
                toRemove.add(track.pointerId)
            }
        }

        for (id in toRemove) {
            activePointers.remove(id)
        }

        if (added == 0) {
            resetGestureState()
            return
        }

        gestureInFlight = true
        val ok = try {
            dispatchGesture(builder.build(), gestureCallback, gestureHandler)
        } catch (_: Exception) {
            false
        }
        if (!ok) {
            for (t in activePointers.values) {
                t.activeStroke = null
            }
            gestureInFlight = false
            if (activePointers.isEmpty()) {
                continuousSession = false
            }
        }
    }

    private val gestureCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            gestureInFlight = false
            if (activePointers.isNotEmpty()) {
                dispatchMultiPointerStep()
            } else {
                continuousSession = false
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            resetGestureState()
        }
    }

    private fun resetGestureState() {
        gestureHandler?.removeCallbacks(pendingHoldStart)
        activePointers.clear()
        gestureInFlight = false
        continuousSession = false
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
