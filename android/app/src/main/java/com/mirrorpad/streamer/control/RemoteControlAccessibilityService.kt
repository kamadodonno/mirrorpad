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

        @Volatile
        var isMultiTouchAllowed: Boolean = true

        fun isServiceConnected(): Boolean = instance != null
    }

    private data class PointerTrack(
        val pointerId: Int,
        var downPoint: PointF,
        var lastSentPoint: PointF,
        var currentPoint: PointF,
        var downTimeMs: Long,
        var moved: Boolean = false,
        var isDown: Boolean = true,
        var activeStroke: GestureDescription.StrokeDescription? = null
    )

    private var gestureThread: HandlerThread? = null
    private var gestureHandler: Handler? = null

    private val activePointers = LinkedHashMap<Int, PointerTrack>()
    private var gestureInFlight = false
    private var continuousSession = false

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

    fun handleTouch(pointerId: Int, action: Int, xNorm: Float, yNorm: Float) {
        if (!isControlAllowed) return
        val effectiveId = if (isMultiTouchAllowed) pointerId else 0
        if (!isMultiTouchAllowed && pointerId != 0) return

        val handler = gestureHandler ?: return
        val pt = normalizedToScreen(xNorm, yNorm)

        handler.post {
            when (action) {
                MirrorProtocol.TOUCH_DOWN -> {
                    val track = PointerTrack(
                        pointerId = effectiveId,
                        downPoint = pt,
                        lastSentPoint = pt,
                        currentPoint = pt,
                        downTimeMs = System.currentTimeMillis()
                    )
                    activePointers[effectiveId] = track

                    if (activePointers.size > 1 && !continuousSession) {
                        continuousSession = true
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
                        if (dist >= 12.0) {
                            track.moved = true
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
                        val heldMs = System.currentTimeMillis() - track.downTimeMs
                        val tapDuration = if (heldMs >= 420L) 550L else 40L
                        activePointers.clear()
                        dispatchSingleTap(pt, tapDuration)
                    } else {
                        continuousSession = true
                        if (!gestureInFlight) {
                            dispatchMultiPointerStep()
                        }
                    }
                }

                MirrorProtocol.TOUCH_CANCEL -> {
                    val track = activePointers[effectiveId]
                    if (track != null) {
                        track.isDown = false
                        if (!continuousSession && activePointers.size == 1 && !gestureInFlight) {
                            activePointers.clear()
                        } else if (!gestureInFlight) {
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
            val duration = if (keepAlive) 28L else 20L
            val nextStroke = try {
                val prev = track.activeStroke
                if (prev != null) {
                    prev.continueStroke(path, 0L, duration, keepAlive)
                } else {
                    GestureDescription.StrokeDescription(path, 0L, duration, keepAlive)
                }
            } catch (_: Exception) {
                GestureDescription.StrokeDescription(path, 0L, duration, keepAlive)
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
            // Reset stroke handles on OEM rejection while keeping any down fingers fresh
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
                val hasPendingLift = activePointers.values.any { !it.isDown }
                val hasMoved = activePointers.values.any {
                    it.currentPoint.x != it.lastSentPoint.x || it.currentPoint.y != it.lastSentPoint.y
                }
                if (hasPendingLift || hasMoved || activePointers.size >= 1) {
                    dispatchMultiPointerStep()
                }
            } else {
                continuousSession = false
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            resetGestureState()
        }
    }

    private fun resetGestureState() {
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
