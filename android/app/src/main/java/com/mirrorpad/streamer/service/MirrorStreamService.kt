package com.mirrorpad.streamer.service

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mirrorpad.streamer.MainActivity
import com.mirrorpad.streamer.R
import com.mirrorpad.streamer.capture.AudioStreamer
import com.mirrorpad.streamer.capture.H264ScreenEncoder
import com.mirrorpad.streamer.capture.JpegScreenCapturer
import com.mirrorpad.streamer.control.RemoteControlAccessibilityService
import com.mirrorpad.streamer.network.DiscoveryBroadcaster
import com.mirrorpad.streamer.network.LocalEndpoint
import com.mirrorpad.streamer.network.MirrorTcpServer
import com.mirrorpad.streamer.network.NetworkInfoHelper
import com.mirrorpad.streamer.protocol.MirrorProtocol
import com.mirrorpad.streamer.web.SafariWebServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class StreamUiState(
    val isStreaming: Boolean = false,
    val audioEnabled: Boolean = true,
    val controlEnabled: Boolean = true,
    val accessibilityConnected: Boolean = false,
    val nativeClientCount: Int = 0,
    val webClientCount: Int = 0,
    val endpoints: List<LocalEndpoint> = emptyList(),
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val maxResolution: Int = 1280,
    val statusMessage: String = "Ready to mirror"
)

class MirrorStreamService : Service() {

    companion object {
        const val ACTION_START = "com.mirrorpad.streamer.START"
        const val ACTION_STOP = "com.mirrorpad.streamer.STOP"
        const val ACTION_TOGGLE_AUDIO = "com.mirrorpad.streamer.TOGGLE_AUDIO"
        const val ACTION_SET_CONTROL = "com.mirrorpad.streamer.SET_CONTROL"
        const val ACTION_SET_RESOLUTION = "com.mirrorpad.streamer.SET_RESOLUTION"
        const val ACTION_REFRESH_NETWORK = "com.mirrorpad.streamer.REFRESH_NETWORK"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_AUDIO_ENABLED = "audio_enabled"
        const val EXTRA_CONTROL_ENABLED = "control_enabled"
        const val EXTRA_MAX_RES = "max_res"

        private const val CHANNEL_ID = "mirrorpad_stream"
        private const val NOTIFICATION_ID = 1001

        private val _uiState = MutableStateFlow(StreamUiState())
        val uiState: StateFlow<StreamUiState> = _uiState.asStateFlow()

        fun refreshStatus(context: Context) {
            val endpoints = NetworkInfoHelper.getLocalEndpoints()
            val acc = RemoteControlAccessibilityService.isServiceConnected()
            _uiState.value = _uiState.value.copy(
                endpoints = endpoints,
                accessibilityConnected = acc
            )
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var h264Encoder: H264ScreenEncoder? = null
    private var jpegCapturer: JpegScreenCapturer? = null
    private var audioStreamer: AudioStreamer? = null
    private var tcpServer: MirrorTcpServer? = null
    private var webServer: SafariWebServer? = null
    private var discovery: DiscoveryBroadcaster? = null
    private var displayManager: DisplayManager? = null

    private var desiredAudio = true
    private var desiredControl = true
    private var maxLongEdge = 1280
    private var currentEncWidth = 0
    private var currentEncHeight = 0
    private var currentRotation = 0
    private var currentDensity = 320

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post { stopStreamingAndSelf() }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY && _uiState.value.isStreaming) {
                checkAndHandleOrientationChange()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        displayManager?.registerDisplayListener(displayListener, mainHandler)
    }

    override fun onDestroy() {
        displayManager?.unregisterDisplayListener(displayListener)
        stopStreamingInternal()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                desiredAudio = intent.getBooleanExtra(EXTRA_AUDIO_ENABLED, true)
                desiredControl = intent.getBooleanExtra(EXTRA_CONTROL_ENABLED, true)
                maxLongEdge = intent.getIntExtra(EXTRA_MAX_RES, 1280)
                RemoteControlAccessibilityService.isControlAllowed = desiredControl

                if (resultCode != Activity.RESULT_OK || data == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithAppropriateType(desiredAudio)
                startStreaming(resultCode, data)
            }

            ACTION_STOP -> {
                stopStreamingAndSelf()
            }

            ACTION_TOGGLE_AUDIO -> {
                val enabled = intent.getBooleanExtra(EXTRA_AUDIO_ENABLED, !desiredAudio)
                setAudioEnabled(enabled)
            }

            ACTION_SET_CONTROL -> {
                desiredControl = intent.getBooleanExtra(EXTRA_CONTROL_ENABLED, true)
                RemoteControlAccessibilityService.isControlAllowed = desiredControl
                updateState { copy(controlEnabled = desiredControl) }
                broadcastServerStatus()
            }

            ACTION_SET_RESOLUTION -> {
                maxLongEdge = intent.getIntExtra(EXTRA_MAX_RES, 1280)
                updateState { copy(maxResolution = maxLongEdge) }
                if (_uiState.value.isStreaming) {
                    reconfigureVideoPipeline(force = true)
                }
            }

            ACTION_REFRESH_NETWORK -> {
                updateState {
                    copy(
                        endpoints = NetworkInfoHelper.getLocalEndpoints(),
                        accessibilityConnected = RemoteControlAccessibilityService.isServiceConnected()
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithAppropriateType(withAudio: Boolean) {
        val notification = buildNotification("Waiting for iPad connection...")
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && withAudio && hasMicPerm) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startStreaming(resultCode: Int, data: Intent) {
        stopStreamingInternal()

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)
        if (projection == null) {
            updateState { copy(statusMessage = "Screen capture permission failed") }
            stopSelf()
            return
        }
        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        val tcp = MirrorTcpServer(
            port = MirrorProtocol.TCP_PORT,
            onClientConnected = { session ->
                sendInitialConfigToClient(session)
                mainHandler.post { selectActiveCaptureMode() }
            },
            onClientCountChanged = { count ->
                updateState { copy(nativeClientCount = count) }
                mainHandler.post {
                    updateNotificationText()
                    selectActiveCaptureMode()
                }
            },
            onTouch = { action, x, y ->
                RemoteControlAccessibilityService.instance?.handleTouch(action, x, y)
            },
            onNav = { action ->
                RemoteControlAccessibilityService.instance?.performNavAction(action)
            },
            onSetAudio = { enabled ->
                mainHandler.post { setAudioEnabled(enabled) }
            }
        )
        tcp.start()
        tcpServer = tcp

        val web = SafariWebServer(
            port = MirrorProtocol.WEB_PORT,
            onTouch = { action, x, y ->
                RemoteControlAccessibilityService.instance?.handleTouch(action, x, y)
            },
            onNav = { action ->
                RemoteControlAccessibilityService.instance?.performNavAction(action)
            },
            onSetAudio = { enabled ->
                mainHandler.post { setAudioEnabled(enabled) }
            },
            onClientCountChanged = { count ->
                updateState { copy(webClientCount = count) }
                mainHandler.post {
                    updateNotificationText()
                    selectActiveCaptureMode()
                }
            }
        )
        web.start()
        webServer = web

        val (w, h, rot, dpi) = computeTargetMetrics()
        currentEncWidth = w
        currentEncHeight = h
        currentRotation = rot
        currentDensity = dpi

        val surface = createH264Encoder(w, h, rot)
        if (surface == null) {
            stopStreamingAndSelf()
            return
        }

        virtualDisplay = projection.createVirtualDisplay(
            "MirrorPadDisplay",
            w,
            h,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null
        )

        if (desiredAudio) {
            startAudioInternal()
        }

        val broadcaster = DiscoveryBroadcaster(this) {
            DiscoveryBroadcaster.StatusSnapshot(
                audioEnabled = desiredAudio && (audioStreamer?.isRunning() == true),
                controlEnabled = desiredControl,
                streaming = true
            )
        }
        broadcaster.start()
        discovery = broadcaster

        updateState {
            copy(
                isStreaming = true,
                audioEnabled = desiredAudio,
                controlEnabled = desiredControl,
                accessibilityConnected = RemoteControlAccessibilityService.isServiceConnected(),
                endpoints = NetworkInfoHelper.getLocalEndpoints(),
                videoWidth = w,
                videoHeight = h,
                maxResolution = maxLongEdge,
                statusMessage = "Streaming ready on port ${MirrorProtocol.TCP_PORT}"
            )
        }
        updateNotificationText()
    }

    private fun createH264Encoder(w: Int, h: Int, rot: Int): Surface? {
        h264Encoder?.stop()
        val enc = H264ScreenEncoder(
            width = w,
            height = h,
            rotation = rot,
            bitrateBps = if (maxLongEdge >= 1600) 7_000_000 else 5_000_000,
            fps = 60,
            onConfig = { sps, pps ->
                val payload = MirrorProtocol.buildVideoConfigPayload(w, h, rot, sps, pps)
                tcpServer?.broadcast(
                    MirrorProtocol.TYPE_VIDEO_CONFIG,
                    0,
                    System.nanoTime() / 1000L,
                    payload
                )
            },
            onEncodedFrame = { data, isKey, ts ->
                val flags = if (isKey) MirrorProtocol.FLAG_KEYFRAME else 0.toByte()
                tcpServer?.broadcast(
                    MirrorProtocol.TYPE_VIDEO_FRAME,
                    flags,
                    ts,
                    data,
                    isDroppableVideo = !isKey
                )
            },
            onError = { msg ->
                updateState { copy(statusMessage = msg) }
            }
        )
        h264Encoder = enc
        return enc.start()
    }

    private fun createJpegCapturer(w: Int, h: Int): Surface {
        jpegCapturer?.stop()
        val cap = JpegScreenCapturer(
            width = w,
            height = h,
            quality = 68,
            targetFps = 24,
            onJpegFrame = { jpeg ->
                webServer?.broadcastJpeg(jpeg)
            }
        )
        jpegCapturer = cap
        return cap.start()
    }

    private fun selectActiveCaptureMode() {
        val vd = virtualDisplay ?: return
        val hasNative = tcpServer?.hasClients() == true
        val hasWeb = webServer?.hasClients() == true

        if (!hasNative && hasWeb) {
            if (jpegCapturer == null) {
                h264Encoder?.stop()
                h264Encoder = null
                val surf = createJpegCapturer(currentEncWidth, currentEncHeight)
                vd.setSurface(surf)
                broadcastServerStatus()
            }
        } else {
            if (h264Encoder == null) {
                jpegCapturer?.stop()
                jpegCapturer = null
                val surf = createH264Encoder(currentEncWidth, currentEncHeight, currentRotation)
                if (surf != null) {
                    vd.setSurface(surf)
                }
            }
        }
    }

    private fun checkAndHandleOrientationChange() {
        val (w, h, rot, _) = computeTargetMetrics()
        if (w != currentEncWidth || h != currentEncHeight || rot != currentRotation) {
            reconfigureVideoPipeline(force = false)
        }
    }

    private fun reconfigureVideoPipeline(force: Boolean) {
        val vd = virtualDisplay ?: return
        val (w, h, rot, dpi) = computeTargetMetrics()
        if (!force && w == currentEncWidth && h == currentEncHeight && rot == currentRotation) {
            return
        }
        currentEncWidth = w
        currentEncHeight = h
        currentRotation = rot
        currentDensity = dpi

        val usingJpeg = jpegCapturer != null && (tcpServer?.hasClients() != true)
        val newSurface = if (usingJpeg) {
            createJpegCapturer(w, h)
        } else {
            createH264Encoder(w, h, rot)
        } ?: return

        vd.resize(w, h, dpi)
        vd.setSurface(newSurface)
        updateState { copy(videoWidth = w, videoHeight = h) }
        broadcastServerStatus()
    }

    private fun sendInitialConfigToClient(session: MirrorTcpServer.ClientSession) {
        val enc = h264Encoder
        val sps = enc?.latestSps
        val pps = enc?.latestPps
        if (sps != null && pps != null) {
            val payload = MirrorProtocol.buildVideoConfigPayload(
                currentEncWidth,
                currentEncHeight,
                currentRotation,
                sps,
                pps
            )
            session.enqueue(
                MirrorProtocol.Packet(
                    MirrorProtocol.TYPE_VIDEO_CONFIG,
                    0,
                    System.nanoTime() / 1000L,
                    payload
                ),
                false
            )
            enc.requestKeyFrame()
        }
        val audioPayload = MirrorProtocol.buildAudioConfigPayload(
            AudioStreamer.SAMPLE_RATE,
            AudioStreamer.CHANNELS,
            AudioStreamer.BITS_PER_SAMPLE
        )
        val audioFlag = if (desiredAudio) 1.toByte() else 0.toByte()
        session.enqueue(
            MirrorProtocol.Packet(
                MirrorProtocol.TYPE_AUDIO_CONFIG,
                audioFlag,
                System.nanoTime() / 1000L,
                audioPayload
            ),
            false
        )
        session.enqueue(buildStatusPacket(), false)
    }

    private fun setAudioEnabled(enabled: Boolean) {
        desiredAudio = enabled
        if (enabled) {
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) {
                desiredAudio = false
                updateState {
                    copy(
                        audioEnabled = false,
                        statusMessage = "Grant Microphone permission to stream internal audio"
                    )
                }
                broadcastServerStatus()
                return
            }
            startForegroundWithAppropriateType(true)
            val started = startAudioInternal()
            desiredAudio = started
        } else {
            audioStreamer?.stop()
            audioStreamer = null
        }

        val audioFlag = if (desiredAudio) 1.toByte() else 0.toByte()
        val audioPayload = MirrorProtocol.buildAudioConfigPayload(
            AudioStreamer.SAMPLE_RATE,
            AudioStreamer.CHANNELS,
            AudioStreamer.BITS_PER_SAMPLE
        )
        tcpServer?.broadcast(
            MirrorProtocol.TYPE_AUDIO_CONFIG,
            audioFlag,
            System.nanoTime() / 1000L,
            audioPayload
        )
        updateState { copy(audioEnabled = desiredAudio) }
        broadcastServerStatus()
    }

    private fun startAudioInternal(): Boolean {
        val projection = mediaProjection ?: return false
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return false

        audioStreamer?.stop()
        val streamer = AudioStreamer(
            mediaProjection = projection,
            onConfig = { sr, ch, bits ->
                val payload = MirrorProtocol.buildAudioConfigPayload(sr, ch, bits)
                tcpServer?.broadcast(
                    MirrorProtocol.TYPE_AUDIO_CONFIG,
                    1,
                    System.nanoTime() / 1000L,
                    payload
                )
            },
            onAudioData = { data, len, ts ->
                val copy = data.copyOf(len)
                tcpServer?.broadcast(MirrorProtocol.TYPE_AUDIO_FRAME, 0, ts, copy)
                webServer?.broadcastPcm(copy, len)
            },
            onError = { msg ->
                updateState { copy(audioEnabled = false, statusMessage = msg) }
            }
        )
        audioStreamer = streamer
        return streamer.start()
    }

    private fun buildStatusPacket(): MirrorProtocol.Packet {
        val acc = RemoteControlAccessibilityService.isServiceConnected()
        var flags = 0
        if (desiredAudio) flags = flags or 0x01
        if (desiredControl) flags = flags or 0x02
        if (acc) flags = flags or 0x04

        val json = JSONObject().apply {
            put("audio", desiredAudio)
            put("control", desiredControl)
            put("accessibility", acc)
            put("width", currentEncWidth)
            put("height", currentEncHeight)
        }.toString().toByteArray(Charsets.UTF_8)

        return MirrorProtocol.Packet(
            MirrorProtocol.TYPE_SERVER_STATUS,
            flags.toByte(),
            System.nanoTime() / 1000L,
            json
        )
    }

    private fun broadcastServerStatus() {
        val pkt = buildStatusPacket()
        tcpServer?.broadcast(pkt.type, pkt.flags, pkt.timestampUs, pkt.payload)
        webServer?.broadcastStatus(desiredAudio, desiredControl, currentEncWidth, currentEncHeight)
    }

    private fun stopStreamingAndSelf() {
        stopStreamingInternal()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopStreamingInternal() {
        discovery?.stop()
        discovery = null
        audioStreamer?.stop()
        audioStreamer = null
        h264Encoder?.stop()
        h264Encoder = null
        jpegCapturer?.stop()
        jpegCapturer = null
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
        tcpServer?.stop()
        tcpServer = null
        webServer?.stop()
        webServer = null

        updateState {
            copy(
                isStreaming = false,
                nativeClientCount = 0,
                webClientCount = 0,
                statusMessage = "Streaming stopped"
            )
        }
    }

    private data class TargetMetrics(val w: Int, val h: Int, val rotation: Int, val dpi: Int)

    private fun computeTargetMetrics(): TargetMetrics {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val rawW: Int
        val rawH: Int
        val dpi: Int
        val rotation: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            rawW = bounds.width()
            rawH = bounds.height()
            dpi = resources.configuration.densityDpi
            rotation = display?.rotation ?: 0
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            rawW = dm.widthPixels
            rawH = dm.heightPixels
            dpi = dm.densityDpi
            @Suppress("DEPRECATION")
            rotation = wm.defaultDisplay.rotation
        }

        val longEdge = maxOf(rawW, rawH).toFloat()
        val scale = if (longEdge > maxLongEdge) maxLongEdge / longEdge else 1f
        val w = roundTo16((rawW * scale).toInt())
        val h = roundTo16((rawH * scale).toInt())
        return TargetMetrics(w, h, rotation, dpi)
    }

    private fun roundTo16(value: Int): Int {
        val clamped = value.coerceAtLeast(160)
        return ((clamped + 8) / 16) * 16
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "MirrorPad Screen & Audio Stream",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MirrorStreamService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_mirrorpad)
            .setContentTitle("MirrorPad Active")
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotificationText() {
        val s = _uiState.value
        val total = s.nativeClientCount + s.webClientCount
        val text = if (total == 0) {
            val ip = s.endpoints.firstOrNull()?.ip ?: "no Wi-Fi/Hotspot"
            "Ready at $ip:${MirrorProtocol.TCP_PORT}"
        } else {
            "Connected ($total iPad) • Audio ${if (s.audioEnabled) "ON" else "OFF"}"
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private inline fun updateState(transform: StreamUiState.() -> StreamUiState) {
        _uiState.value = _uiState.value.transform()
    }
}
