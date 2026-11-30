package com.mirrorpad.streamer.web

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class SafariWebServer(
    private val port: Int,
    private val onTouch: (pointerId: Int, action: Int, xNorm: Float, yNorm: Float) -> Unit,
    private val onNav: (action: Int) -> Unit,
    private val onSetAudio: (enabled: Boolean) -> Unit,
    private val onSetKeepAwake: (enabled: Boolean) -> Unit,
    private val onSetExpand43: (enabled: Boolean) -> Unit,
    private val onClientCountChanged: (Int) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val clients = CopyOnWriteArrayList<WebSocketClient>()
    private val mjpegClients = CopyOnWriteArrayList<MjpegClient>()

    @Volatile
    private var latestJpeg: ByteArray? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        acceptThread = Thread({
            try {
                val ss = ServerSocket(port)
                serverSocket = ss
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val socket = ss.accept()
                    Thread({ handleSocket(socket) }, "MirrorPadWebClient").apply {
                        isDaemon = true
                        start()
                    }
                }
            } catch (_: Exception) {
            }
        }, "MirrorPadWebServer").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        clients.forEach { it.close() }
        clients.clear()
        mjpegClients.forEach { it.close() }
        mjpegClients.clear()
        latestJpeg = null
        onClientCountChanged(0)
        acceptThread?.interrupt()
        acceptThread = null
    }

    fun hasClients(): Boolean = clients.isNotEmpty() || mjpegClients.isNotEmpty()

    private fun notifyClientCount() {
        onClientCountChanged(clients.size + mjpegClients.size)
    }

    fun broadcastJpeg(jpegBytes: ByteArray) {
        latestJpeg = jpegBytes
        for (mc in mjpegClients) {
            mc.enqueue(jpegBytes)
        }
        if (clients.isEmpty()) return
        val frame = ByteArray(1 + jpegBytes.size)
        frame[0] = 0x01
        System.arraycopy(jpegBytes, 0, frame, 1, jpegBytes.size)
        for (c in clients) {
            if (!c.sendBinary(frame)) {
                removeClient(c)
            }
        }
    }

    fun broadcastPcm(pcmBytes: ByteArray, length: Int) {
        if (clients.isEmpty()) return
        val frame = ByteArray(1 + length)
        frame[0] = 0x02
        System.arraycopy(pcmBytes, 0, frame, 1, length)
        for (c in clients) {
            if (!c.sendBinary(frame)) {
                removeClient(c)
            }
        }
    }

    fun broadcastStatus(
        audioEnabled: Boolean,
        controlEnabled: Boolean,
        keepAwake: Boolean,
        expand43: Boolean,
        canExpand43: Boolean,
        width: Int,
        height: Int
    ) {
        if (clients.isEmpty()) return
        val msg = JSONObject().apply {
            put("type", "status")
            put("audio", audioEnabled)
            put("control", controlEnabled)
            put("keepAwake", keepAwake)
            put("expand43", expand43)
            put("canExpand43", canExpand43)
            put("width", width)
            put("height", height)
        }.toString()
        for (c in clients) {
            if (!c.sendText(msg)) {
                removeClient(c)
            }
        }
    }

    fun broadcastNotification(app: String, title: String, text: String) {
        if (clients.isEmpty()) return
        val msg = JSONObject().apply {
            put("type", "banner")
            put("app", app)
            put("title", title)
            put("text", text)
        }.toString()
        for (c in clients) {
            if (!c.sendText(msg)) {
                removeClient(c)
            }
        }
    }

    private fun removeClient(client: WebSocketClient) {
        if (clients.remove(client)) {
            client.close()
            notifyClientCount()
        }
    }

    private fun removeMjpegClient(client: MjpegClient) {
        if (mjpegClients.remove(client)) {
            client.close()
            notifyClientCount()
        }
    }

    private fun handleSocket(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()

            val headerLines = ArrayList<String>()
            val lineBuf = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) {
                    socket.close()
                    return
                }
                if (b == '\n'.code) {
                    val line = lineBuf.toString().trimEnd('\r')
                    lineBuf.clear()
                    if (line.isEmpty()) break
                    headerLines.add(line)
                } else {
                    lineBuf.append(b.toChar())
                }
            }

            if (headerLines.isEmpty()) {
                socket.close()
                return
            }

            val requestLine = headerLines[0]
            val wsKey = headerLines
                .firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()

            when {
                requestLine.startsWith("GET /ws") && wsKey != null -> {
                    val acceptKey = computeWebSocketAccept(wsKey)
                    val handshake = (
                        "HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
                        ).toByteArray(Charsets.UTF_8)
                    out.write(handshake)
                    out.flush()

                    val wsClient = WebSocketClient(socket, out)
                    clients.add(wsClient)
                    notifyClientCount()
                    latestJpeg?.let { jpeg ->
                        val frame = ByteArray(1 + jpeg.size)
                        frame[0] = 0x01
                        System.arraycopy(jpeg, 0, frame, 1, jpeg.size)
                        wsClient.sendBinary(frame)
                    }
                    readWebSocketLoop(wsClient, DataInputStream(input))
                }

                requestLine.startsWith("GET /mjpeg") -> {
                    val header = (
                        "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: multipart/x-mixed-replace; boundary=mpframe\r\n" +
                            "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
                            "Pragma: no-cache\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(Charsets.UTF_8)
                    out.write(header)
                    out.flush()

                    val mc = MjpegClient(socket, out)
                    mjpegClients.add(mc)
                    notifyClientCount()
                    latestJpeg?.let { mc.enqueue(it) }
                    mc.runWriteLoop { removeMjpegClient(mc) }
                }

                else -> {
                    val htmlBytes = WEB_HTML.toByteArray(Charsets.UTF_8)
                    val respHeader = (
                        "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${htmlBytes.size}\r\n" +
                            "Cache-Control: no-store\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(Charsets.UTF_8)
                    out.write(respHeader)
                    out.write(htmlBytes)
                    out.flush()
                    socket.close()
                }
            }
        } catch (_: Exception) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readWebSocketLoop(client: WebSocketClient, din: DataInputStream) {
        try {
            while (running.get()) {
                val b0 = din.readUnsignedByte()
                val b1 = din.readUnsignedByte()
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = din.readUnsignedShort().toLong()
                } else if (len == 127L) {
                    len = din.readLong()
                }
                val mask = if (masked) ByteArray(4).also { din.readFully(it) } else null
                if (len < 0 || len > 1024 * 1024) break
                val payload = ByteArray(len.toInt())
                if (payload.isNotEmpty()) {
                    din.readFully(payload)
                    if (mask != null) {
                        for (i in payload.indices) {
                            payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                        }
                    }
                }
                when (opcode) {
                    0x8 -> break
                    0x9 -> client.sendPong(payload)
                    0x1 -> handleClientText(String(payload, Charsets.UTF_8))
                }
            }
        } catch (_: Exception) {
        } finally {
            removeClient(client)
        }
    }

    private fun handleClientText(text: String) {
        try {
            val obj = JSONObject(text)
            when (obj.optString("type")) {
                "touch" -> onTouch(
                    obj.optInt("pointerId", 0),
                    obj.optInt("action", 0),
                    obj.optDouble("x", 0.5).toFloat(),
                    obj.optDouble("y", 0.5).toFloat()
                )
                "nav" -> onNav(obj.optInt("action", 0))
                "audio" -> onSetAudio(obj.optBoolean("enabled", true))
                "keepAwake" -> onSetKeepAwake(obj.optBoolean("enabled", false))
                "expand43" -> onSetExpand43(obj.optBoolean("enabled", false))
            }
        } catch (_: Exception) {
        }
    }

    private fun computeWebSocketAccept(key: String): String {
        val concat = key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val sha1 = MessageDigest.getInstance("SHA-1").digest(concat.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sha1, Base64.NO_WRAP)
    }

    private class MjpegClient(
        private val socket: Socket,
        private val out: OutputStream
    ) {
        private val alive = AtomicBoolean(true)
        private val queue = LinkedBlockingQueue<ByteArray>(3)

        fun enqueue(jpeg: ByteArray) {
            if (!alive.get()) return
            if (queue.remainingCapacity() == 0) {
                queue.poll()
            }
            queue.offer(jpeg)
        }

        fun runWriteLoop(onClosed: () -> Unit) {
            try {
                while (alive.get() && !Thread.currentThread().isInterrupted) {
                    val jpeg = queue.take()
                    val partHeader = (
                        "--mpframe\r\n" +
                            "Content-Type: image/jpeg\r\n" +
                            "Content-Length: ${jpeg.size}\r\n\r\n"
                        ).toByteArray(Charsets.UTF_8)
                    out.write(partHeader)
                    out.write(jpeg)
                    out.write("\r\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            } catch (_: Exception) {
            } finally {
                onClosed()
            }
        }

        fun close() {
            alive.set(false)
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private class WebSocketClient(
        private val socket: Socket,
        private val out: OutputStream
    ) {
        private val writeLock = Any()

        fun sendText(text: String): Boolean = sendFrame(0x1, text.toByteArray(Charsets.UTF_8))

        fun sendBinary(data: ByteArray): Boolean = sendFrame(0x2, data)

        fun sendPong(data: ByteArray): Boolean = sendFrame(0xA, data)

        private fun sendFrame(opcode: Int, data: ByteArray): Boolean {
            return synchronized(writeLock) {
                try {
                    val header = when {
                        data.size < 126 -> byteArrayOf(
                            (0x80 or opcode).toByte(),
                            data.size.toByte()
                        )
                        data.size <= 65535 -> byteArrayOf(
                            (0x80 or opcode).toByte(),
                            126.toByte(),
                            ((data.size ushr 8) and 0xFF).toByte(),
                            (data.size and 0xFF).toByte()
                        )
                        else -> {
                            val len = data.size.toLong()
                            byteArrayOf(
                                (0x80 or opcode).toByte(),
                                127.toByte(),
                                ((len ushr 56) and 0xFF).toByte(),
                                ((len ushr 48) and 0xFF).toByte(),
                                ((len ushr 40) and 0xFF).toByte(),
                                ((len ushr 32) and 0xFF).toByte(),
                                ((len ushr 24) and 0xFF).toByte(),
                                ((len ushr 16) and 0xFF).toByte(),
                                ((len ushr 8) and 0xFF).toByte(),
                                (len and 0xFF).toByte()
                            )
                        }
                    }
                    out.write(header)
                    out.write(data)
                    out.flush()
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }

        fun close() {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private val WEB_HTML = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover">
              <meta name="apple-mobile-web-app-capable" content="yes">
              <meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
              <title>MirrorPad Web</title>
              <style>
                * { box-sizing:border-box; -webkit-tap-highlight-color:transparent; }
                html, body { margin:0; padding:0; width:100%; height:100%; background:#000; color:#fff; overflow:hidden; font-family:-apple-system,sans-serif; }
                #stage { position:relative; width:100%; height:100%; background:#000; overflow:hidden; }
                #videoWrap { position:absolute; top:0; bottom:0; left:96px; right:96px; display:flex; align-items:center; justify-content:center; overflow:hidden; touch-action:none; }
                #screen { max-width:100%; max-height:100%; width:100%; height:100%; object-fit:contain; display:block; -webkit-user-select:none; user-select:none; touch-action:none; }
                #screen.fill { object-fit:cover; }
                .hudItem { position:absolute; z-index:20; display:flex; align-items:center; justify-content:center; cursor:pointer; -webkit-user-select:none; user-select:none; }
                .btn { background:rgba(20,28,44,0.92); color:#fff; border:1px solid rgba(255,255,255,0.18); border-radius:10px; font-size:11px; font-weight:600; text-align:center; padding:2px 6px; }
                .btn.on { background:#0284c7; border-color:rgba(56,189,248,0.65); }
                .btn.warn { background:#b91c1c; }
                .navBtn { background:rgba(22,34,54,0.95); color:#fff; border:1.5px solid rgba(56,189,248,0.55); border-radius:14px; font-weight:700; }
                .hidden { display:none !important; }
                #banner { position:fixed; top:12px; left:50%; -webkit-transform:translateX(-50%); transform:translateX(-50%); max-width:80%; background:rgba(15,23,42,0.95); border:1px solid rgba(56,189,248,0.55); border-radius:14px; padding:8px 14px; font-size:13px; z-index:35; }
                #settingsModal { position:fixed; top:0; right:0; bottom:0; left:0; background:rgba(0,0,0,0.85); z-index:40; display:flex; align-items:center; justify-content:center; padding:14px; }
                #settingsCard { width:100%; max-width:460px; max-height:92vh; overflow-y:auto; background:#0f172a; border:1px solid rgba(255,255,255,0.18); border-radius:16px; padding:14px; }
                .srow { display:flex; justify-content:space-between; align-items:center; padding:6px 0; font-size:13px; border-bottom:1px solid rgba(255,255,255,0.06); }
                #hudEditor { position:fixed; top:0; right:0; bottom:0; left:0; background:#050811; z-index:50; }
                #editorScreenBox { position:absolute; border:2px dashed rgba(56,189,248,0.6); background:rgba(15,23,42,0.45); display:flex; align-items:center; justify-content:center; color:#64748b; font-size:13px; pointer-events:none; }
                #editorBar { position:fixed; top:10px; left:50%; -webkit-transform:translateX(-50%); transform:translateX(-50%); background:rgba(15,23,42,0.95); border:1px solid rgba(255,255,255,0.2); border-radius:14px; padding:8px 12px; z-index:55; display:flex; gap:8px; align-items:center; flex-wrap:wrap; max-width:95%; }
                .dragSel { outline:2px solid #38bdf8; box-shadow:0 0 12px rgba(56,189,248,0.6); }
              </style>
            </head>
            <body>
              <div id="stage">
                <div id="videoWrap">
                  <img id="screen" src="/mjpeg" alt="Connecting to MirrorPad..." />
                </div>
              </div>
              <div id="banner" class="hidden"></div>

              <div id="settingsModal" class="hidden">
                <div id="settingsCard">
                  <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                    <strong style="font-size:16px;">Customize Web Controls</strong>
                    <button id="closeSettings" class="btn on" style="padding:6px 12px;">Done</button>
                  </div>
                  <div id="profileLabel" style="font-size:12px;color:#38bdf8;margin-bottom:8px;"></div>
                  <button id="openDragEditor" class="btn on" style="width:100%;padding:9px;margin-bottom:10px;">Visual Drag & Drop Layout Editor (BGMI Style)</button>
                  <div class="srow"><span>Control Height (<span id="btnHVal"></span>px)</span><input id="btnH" type="range" min="22" max="56"></div>
                  <div class="srow"><span>Control Width (<span id="btnWVal"></span>px)</span><input id="btnW" type="range" min="72" max="170"></div>
                  <div class="srow"><span>Nav Icon Size (<span id="navSizeVal"></span>px)</span><input id="navSize" type="range" min="40" max="90"></div>
                  <div class="srow"><span>Touch Sensitivity (<span id="sensVal"></span>x)</span><input id="sensRange" type="range" min="0.5" max="2.0" step="0.1"></div>
                  <div class="srow"><span>Controls Side</span><select id="ctrlSide"><option value="left">Left</option><option value="right">Right</option></select></div>
                  <div class="srow"><span>Controls Vertical</span><select id="ctrlPos"><option value="top">Top</option><option value="center">Middle</option><option value="bottom">Bottom</option></select></div>
                  <div class="srow"><span>Nav (◀ ● ▢) Side</span><select id="navSide"><option value="right">Right</option><option value="left">Left</option></select></div>
                  <div class="srow"><span>Nav Vertical</span><select id="navPos"><option value="bottom">Bottom</option><option value="center">Middle</option><option value="top">Top</option></select></div>
                  <div style="margin-top:10px;font-size:12px;color:#94a3b8;">Visible Buttons (◀ ● ▢ always stay visible)</div>
                  <div id="visChecks"></div>
                  <div style="margin-top:10px;font-size:12px;color:#94a3b8;">Copy This Layout To Selected Modes:</div>
                  <div id="copyTargets"></div>
                  <button id="copySelectedBtn" class="btn on" style="width:100%;padding:8px;margin-top:6px;">Copy to Checked Modes</button>
                </div>
              </div>

              <div id="hudEditor" class="hidden">
                <div id="editorScreenBox">PHONE SCREEN AREA</div>
                <div id="editorItems"></div>
                <div id="editorBar">
                  <span id="selName" style="font-size:12px;color:#38bdf8;">Tap a button to drag or resize</span>
                  <label style="font-size:11px;">W <input id="selW" type="range" min="40" max="190" style="width:70px;"></label>
                  <label style="font-size:11px;">H <input id="selH" type="range" min="22" max="96" style="width:70px;"></label>
                  <button id="selVisBtn" class="btn">Show/Hide</button>
                  <button id="resetAutoBtn" class="btn">Auto-Side</button>
                  <button id="closeEditor" class="btn on">Save</button>
                </div>
              </div>

              <script>
                (function() {
                  var stage = document.getElementById('stage');
                  var screenEl = document.getElementById('screen');
                  var videoWrap = document.getElementById('videoWrap');
                  var bannerEl = document.getElementById('banner');
                  var settingsModal = document.getElementById('settingsModal');
                  var hudEditor = document.getElementById('hudEditor');
                  var editorItems = document.getElementById('editorItems');
                  var editorScreenBox = document.getElementById('editorScreenBox');

                  var state = {
                    control:true, multiTouch:true, audio:true, keepAwake:false,
                    banners:true, expand43:false, canExpand43:false, fitFill:'fit', hideCtrls:false
                  };

                  var optKeys = [
                    ['control','Ctrl'], ['multi','Multi'], ['audio','Audio'], ['awake','Awake'],
                    ['rotate','Rotate'], ['banners','Banners'], ['notify','Notify'], ['volDown','V−'],
                    ['volUp','V+'], ['expand43','4:3'], ['fit','Fit/Fill'], ['fullscreen','Full'],
                    ['settings','Setup'], ['hide','Hide']
                  ];
                  var navKeys = [['navApps','▢',2], ['navHome','●',1], ['navBack','◀',0]];
                  var allModes = ['port_fit','port_fill','land_fit','land_fill'];

                  function computeDefaultLayout(p) {
                    var W = window.innerWidth || 1024, H = window.innerHeight || 768;
                    var items = {};
                    var visKeys = optKeys.filter(function(k) { return p.visible[k[0]] !== false; });
                    var step = p.btnH + 6;
                    var totalH = visKeys.length * p.btnH + Math.max(0, visKeys.length - 1) * 6;
                    var startY = p.ctrlPos === 'top' ? 14 : (p.ctrlPos === 'bottom' ? Math.max(14, H - totalH - 14) : Math.max(14, (H - totalH) / 2));
                    var cx = p.ctrlSide === 'left' ? 8 : Math.max(8, W - p.btnW - 8);
                    visKeys.forEach(function(k, idx) {
                      items[k[0]] = { x: cx / W, y: (startY + idx * step) / H, w: p.btnW, h: p.btnH };
                    });
                    var navTotal = p.navSize * 3 + 20;
                    var ny = p.navPos === 'top' ? 14 : (p.navPos === 'center' ? Math.max(14, (H - navTotal) / 2) : Math.max(14, H - navTotal - 18));
                    var nx = p.navSide === 'left' ? 10 : Math.max(10, W - p.navSize - 10);
                    navKeys.forEach(function(n, idx) {
                      items[n[0]] = { x: nx / W, y: (ny + idx * (p.navSize + 10)) / H, w: p.navSize, h: p.navSize };
                    });
                    return items;
                  }

                  function defaultProfile() {
                    var vis = {};
                    optKeys.forEach(function(k) { vis[k[0]] = true; });
                    var p = {
                      btnH: 30, btnW: 102, navSize: 56, sens: 1.0,
                      ctrlSide: 'left', ctrlPos: 'center', navSide: 'right', navPos: 'bottom',
                      visible: vis, customItems: null
                    };
                    p.customItems = computeDefaultLayout(p);
                    return p;
                  }

                  function profileKey() {
                    var ori = window.innerWidth > window.innerHeight ? 'land' : 'port';
                    return 'mp_web_v3_' + ori + '_' + state.fitFill;
                  }

                  function loadProfile(k) {
                    try {
                      var raw = localStorage.getItem(k || profileKey());
                      if (raw) {
                        var parsed = JSON.parse(raw);
                        if (!parsed.customItems) parsed.customItems = computeDefaultLayout(parsed);
                        return parsed;
                      }
                    } catch (e) {}
                    return defaultProfile();
                  }

                  function saveProfile(p, k) {
                    try { localStorage.setItem(k || profileKey(), JSON.stringify(p)); } catch (e) {}
                  }

                  var audioCtx = null, nextPlayTime = 0, bannerTimer = null;
                  var touchMap = {}, touchAnchors = {};

                  function unlockAudio() {
                    if (!audioCtx) {
                      var AC = window.AudioContext || window.webkitAudioContext;
                      if (AC) audioCtx = new AC();
                    }
                    if (audioCtx && audioCtx.state === 'suspended') audioCtx.resume();
                  }

                  function playPcm(buf) {
                    if (!state.audio || !audioCtx) return;
                    var view = new DataView(buf, 1);
                    var samples = Math.floor((buf.byteLength - 1) / 4);
                    if (samples <= 0) return;
                    var audioBuf = audioCtx.createBuffer(2, samples, 48000);
                    var l = audioBuf.getChannelData(0), r = audioBuf.getChannelData(1);
                    for (var i = 0; i < samples; i++) {
                      l[i] = view.getInt16(i * 4, true) / 32768.0;
                      r[i] = view.getInt16(i * 4 + 2, true) / 32768.0;
                    }
                    var src = audioCtx.createBufferSource();
                    src.buffer = audioBuf;
                    src.connect(audioCtx.destination);
                    var now = audioCtx.currentTime;
                    if (nextPlayTime < now || nextPlayTime - now > 0.25) nextPlayTime = now + 0.03;
                    src.start(nextPlayTime);
                    nextPlayTime += audioBuf.duration;
                  }

                  var wsProto = location.protocol === 'https:' ? 'wss://' : 'ws://';
                  var ws = new WebSocket(wsProto + location.host + '/ws');
                  ws.binaryType = 'arraybuffer';
                  ws.onmessage = function(ev) {
                    if (typeof ev.data === 'string') {
                      try {
                        var msg = JSON.parse(ev.data);
                        if (msg.type === 'status') {
                          state.audio = !!msg.audio;
                          state.keepAwake = !!msg.keepAwake;
                          state.expand43 = !!msg.expand43;
                          state.canExpand43 = !!msg.canExpand43;
                          renderHud();
                        } else if (msg.type === 'banner' && state.banners) {
                          bannerEl.textContent = msg.app + ': ' + [msg.title, msg.text].filter(Boolean).join(' — ');
                          bannerEl.classList.remove('hidden');
                          clearTimeout(bannerTimer);
                          bannerTimer = setTimeout(function() { bannerEl.classList.add('hidden'); }, 4500);
                        }
                      } catch (e) {}
                      return;
                    }
                    var arr = new Uint8Array(ev.data);
                    if (arr.length > 1 && arr[0] === 2) playPcm(ev.data);
                  };

                  function sendJson(obj) {
                    if (ws.readyState === 1) ws.send(JSON.stringify(obj));
                  }

                  function labelAndAction(key) {
                    switch (key) {
                      case 'control': return [state.control ? 'Ctrl: ON' : 'Ctrl: OFF', state.control ? 'on' : '', function() { state.control = !state.control; renderHud(); }];
                      case 'multi': return [state.multiTouch ? 'Multi: ON' : 'Multi: OFF', state.multiTouch ? 'on' : '', function() { state.multiTouch = !state.multiTouch; renderHud(); }];
                      case 'audio': return [state.audio ? 'Audio: ON' : 'Audio: OFF', state.audio ? 'on' : 'warn', function() { state.audio = !state.audio; sendJson({type:'audio', enabled:state.audio}); renderHud(); }];
                      case 'awake': return [state.keepAwake ? 'Awake: ON' : 'Awake: OFF', state.keepAwake ? 'on' : '', function() { state.keepAwake = !state.keepAwake; sendJson({type:'keepAwake', enabled:state.keepAwake}); renderHud(); }];
                      case 'rotate': return ['Rotate', '', function() { sendJson({type:'nav', action:7}); }];
                      case 'banners': return [state.banners ? 'Banners: ON' : 'Banners: OFF', state.banners ? 'on' : '', function() { state.banners = !state.banners; renderHud(); }];
                      case 'notify': return ['Notify', '', function() { sendJson({type:'nav', action:3}); }];
                      case 'volDown': return ['V−', '', function() { sendJson({type:'nav', action:5}); }];
                      case 'volUp': return ['V+', '', function() { sendJson({type:'nav', action:4}); }];
                      case 'expand43': return [state.expand43 ? '4:3: ON' : '4:3: OFF', state.expand43 ? 'on' : '', function() { if (!state.canExpand43) return; state.expand43 = !state.expand43; sendJson({type:'expand43', enabled:state.expand43}); renderHud(); }];
                      case 'fit': return [state.fitFill === 'fill' ? 'Fill' : 'Fit', '', function() { state.fitFill = state.fitFill === 'fit' ? 'fill' : 'fit'; renderHud(); }];
                      case 'fullscreen': return ['Full Screen', '', toggleFullscreen];
                      case 'settings': return ['Customize', '', openSettings];
                      case 'hide': return ['Hide', '', function() { state.hideCtrls = true; renderHud(); }];
                    }
                    return [key, '', function(){}];
                  }

                  function renderHud() {
                    var old = stage.querySelectorAll('.hudItem');
                    for (var i = 0; i < old.length; i++) old[i].parentNode.removeChild(old[i]);

                    var p = loadProfile();
                    var W = window.innerWidth || 1024, H = window.innerHeight || 768;
                    var leftGutter = p.ctrlSide === 'left' && !state.hideCtrls ? (p.btnW + 16) : 0;
                    var rightGutter = p.ctrlSide === 'right' && !state.hideCtrls ? (p.btnW + 16) : 0;
                    if (p.navSide === 'left') leftGutter = Math.max(leftGutter, p.navSize + 18);
                    else rightGutter = Math.max(rightGutter, p.navSize + 18);
                    videoWrap.style.left = leftGutter + 'px';
                    videoWrap.style.right = rightGutter + 'px';
                    screenEl.className = state.fitFill === 'fill' ? 'fill' : '';

                    if (state.hideCtrls) {
                      var sb = document.createElement('button');
                      sb.className = 'hudItem btn on';
                      sb.textContent = 'Ctrls';
                      sb.style.left = (p.ctrlSide === 'left' ? 8 : (W - 60)) + 'px';
                      sb.style.top = '10px';
                      sb.style.width = '52px';
                      sb.style.height = '28px';
                      sb.onclick = function() { state.hideCtrls = false; renderHud(); };
                      stage.appendChild(sb);
                    } else {
                      optKeys.forEach(function(pair) {
                        var k = pair[0];
                        if (p.visible[k] === false) return;
                        if (k === 'expand43' && !state.canExpand43) return;
                        var item = p.customItems[k] || computeDefaultLayout(p)[k];
                        if (!item) return;
                        var info = labelAndAction(k);
                        var b = document.createElement('button');
                        b.className = 'hudItem btn ' + info[1];
                        b.textContent = info[0];
                        b.style.left = Math.round(item.x * W) + 'px';
                        b.style.top = Math.round(item.y * H) + 'px';
                        b.style.width = item.w + 'px';
                        b.style.height = item.h + 'px';
                        b.onclick = function() { unlockAudio(); info[2](); };
                        stage.appendChild(b);
                      });
                    }

                    // Always-visible icon-only nav buttons
                    navKeys.forEach(function(nk) {
                      var item = p.customItems[nk[0]] || computeDefaultLayout(p)[nk[0]];
                      var nb = document.createElement('button');
                      nb.className = 'hudItem navBtn';
                      nb.textContent = nk[1];
                      nb.style.left = Math.round(item.x * W) + 'px';
                      nb.style.top = Math.round(item.y * H) + 'px';
                      nb.style.width = item.w + 'px';
                      nb.style.height = item.h + 'px';
                      nb.style.fontSize = Math.round(Math.min(item.w, item.h) * 0.45) + 'px';
                      nb.onclick = function() { unlockAudio(); sendJson({type:'nav', action:nk[2]}); };
                      stage.appendChild(nb);
                    });
                  }

                  function toggleFullscreen() {
                    var el = document.documentElement;
                    var isFs = document.fullscreenElement || document.webkitFullscreenElement;
                    if (isFs) {
                      if (document.exitFullscreen) document.exitFullscreen();
                      else if (document.webkitExitFullscreen) document.webkitExitFullscreen();
                    } else {
                      if (el.requestFullscreen) el.requestFullscreen();
                      else if (el.webkitRequestFullscreen) el.webkitRequestFullscreen();
                      else alert('On iPad Safari iOS 12: tap Share -> Add to Home Screen to launch MirrorPad Web in true borderless full screen.');
                    }
                  }

                  function openSettings() {
                    var p = loadProfile();
                    document.getElementById('profileLabel').textContent = 'Profile: ' + profileKey();
                    var btnH = document.getElementById('btnH'), btnW = document.getElementById('btnW');
                    var navSize = document.getElementById('navSize'), sensRange = document.getElementById('sensRange');
                    var ctrlSide = document.getElementById('ctrlSide'), ctrlPos = document.getElementById('ctrlPos');
                    var navSide = document.getElementById('navSide'), navPos = document.getElementById('navPos');
                    btnH.value = p.btnH; document.getElementById('btnHVal').textContent = p.btnH;
                    btnW.value = p.btnW; document.getElementById('btnWVal').textContent = p.btnW;
                    navSize.value = p.navSize; document.getElementById('navSizeVal').textContent = p.navSize;
                    sensRange.value = p.sens; document.getElementById('sensVal').textContent = p.sens;
                    ctrlSide.value = p.ctrlSide; ctrlPos.value = p.ctrlPos;
                    navSide.value = p.navSide; navPos.value = p.navPos;

                    function sync() {
                      p.btnH = parseInt(btnH.value, 10); p.btnW = parseInt(btnW.value, 10);
                      p.navSize = parseInt(navSize.value, 10); p.sens = parseFloat(sensRange.value);
                      p.ctrlSide = ctrlSide.value; p.ctrlPos = ctrlPos.value;
                      p.navSide = navSide.value; p.navPos = navPos.value;
                      p.customItems = computeDefaultLayout(p);
                      document.getElementById('btnHVal').textContent = p.btnH;
                      document.getElementById('btnWVal').textContent = p.btnW;
                      document.getElementById('navSizeVal').textContent = p.navSize;
                      document.getElementById('sensVal').textContent = p.sens;
                      saveProfile(p);
                      renderHud();
                    }
                    btnH.oninput = btnW.oninput = navSize.oninput = sensRange.oninput = sync;
                    ctrlSide.onchange = ctrlPos.onchange = navSide.onchange = navPos.onchange = sync;

                    var checks = document.getElementById('visChecks');
                    checks.innerHTML = '';
                    optKeys.forEach(function(pair) {
                      var row = document.createElement('label'); row.className = 'srow';
                      var cb = document.createElement('input'); cb.type = 'checkbox'; cb.checked = p.visible[pair[0]] !== false;
                      cb.onchange = function() { p.visible[pair[0]] = cb.checked; p.customItems = computeDefaultLayout(p); saveProfile(p); renderHud(); };
                      var sp = document.createElement('span'); sp.textContent = pair[1];
                      row.appendChild(sp); row.appendChild(cb); checks.appendChild(row);
                    });

                    var copyBox = document.getElementById('copyTargets');
                    copyBox.innerHTML = '';
                    var copyCbs = {};
                    allModes.forEach(function(m) {
                      var row = document.createElement('label'); row.className = 'srow';
                      var cb = document.createElement('input'); cb.type = 'checkbox'; cb.checked = ('mp_web_v3_' + m) !== profileKey();
                      copyCbs[m] = cb;
                      var sp = document.createElement('span'); sp.textContent = m.replace('_', ' + ').toUpperCase();
                      row.appendChild(sp); row.appendChild(cb); copyBox.appendChild(row);
                    });
                    document.getElementById('copySelectedBtn').onclick = function() {
                      allModes.forEach(function(m) {
                        if (copyCbs[m].checked) saveProfile(JSON.parse(JSON.stringify(p)), 'mp_web_v3_' + m);
                      });
                      alert('Copied layout to selected modes.');
                    };

                    settingsModal.classList.remove('hidden');
                  }

                  document.getElementById('closeSettings').onclick = function() { settingsModal.classList.add('hidden'); };

                  document.getElementById('openDragEditor').onclick = function() {
                    settingsModal.classList.add('hidden');
                    openDragEditor();
                  };

                  function openDragEditor() {
                    var p = loadProfile();
                    var W = window.innerWidth || 1024, H = window.innerHeight || 768;
                    var lg = p.ctrlSide === 'left' ? p.btnW + 16 : (p.navSide === 'left' ? p.navSize + 18 : 0);
                    var rg = p.ctrlSide === 'right' ? p.btnW + 16 : (p.navSide === 'right' ? p.navSize + 18 : 0);
                    editorScreenBox.style.left = lg + 'px';
                    editorScreenBox.style.top = '0px';
                    editorScreenBox.style.width = Math.max(100, W - lg - rg) + 'px';
                    editorScreenBox.style.height = H + 'px';

                    var selectedKey = null;
                    var selW = document.getElementById('selW'), selH = document.getElementById('selH');
                    var selName = document.getElementById('selName'), selVisBtn = document.getElementById('selVisBtn');

                    function renderEditorItems() {
                      editorItems.innerHTML = '';
                      var keys = optKeys.map(function(k) { return [k[0], k[1], false]; })
                        .concat(navKeys.map(function(n) { return [n[0], n[1], true]; }));
                      keys.forEach(function(entry) {
                        var k = entry[0], label = entry[1], isNav = entry[2];
                        var item = p.customItems[k] || computeDefaultLayout(p)[k];
                        if (!item) return;
                        var el = document.createElement('div');
                        el.className = 'hudItem ' + (isNav ? 'navBtn' : 'btn');
                        if (!isNav && p.visible[k] === false) el.style.opacity = '0.32';
                        if (selectedKey === k) el.classList.add('dragSel');
                        el.textContent = label;
                        el.style.left = Math.round(item.x * W) + 'px';
                        el.style.top = Math.round(item.y * H) + 'px';
                        el.style.width = item.w + 'px';
                        el.style.height = item.h + 'px';

                        var sx = 0, sy = 0, ox = 0, oy = 0, dragging = false;
                        el.addEventListener('touchstart', function(e) {
                          e.preventDefault();
                          selectedKey = k;
                          selName.textContent = label + (isNav ? ' (Always On)' : '');
                          selW.value = item.w; selH.value = item.h;
                          selVisBtn.disabled = isNav;
                          var t = e.touches[0];
                          sx = t.clientX; sy = t.clientY; ox = item.x * W; oy = item.y * H; dragging = true;
                          renderEditorItems();
                        }, {passive:false});
                        el.addEventListener('touchmove', function(e) {
                          if (!dragging) return;
                          e.preventDefault();
                          var t = e.touches[0];
                          item.x = Math.max(0, Math.min((W - item.w) / W, (ox + t.clientX - sx) / W));
                          item.y = Math.max(0, Math.min((H - item.h) / H, (oy + t.clientY - sy) / H));
                          p.customItems[k] = item;
                          el.style.left = Math.round(item.x * W) + 'px';
                          el.style.top = Math.round(item.y * H) + 'px';
                        }, {passive:false});
                        el.addEventListener('touchend', function() { dragging = false; saveProfile(p); });
                        editorItems.appendChild(el);
                      });
                    }

                    selW.oninput = selH.oninput = function() {
                      if (!selectedKey || !p.customItems[selectedKey]) return;
                      p.customItems[selectedKey].w = parseInt(selW.value, 10);
                      p.customItems[selectedKey].h = parseInt(selH.value, 10);
                      saveProfile(p); renderEditorItems();
                    };
                    selVisBtn.onclick = function() {
                      if (!selectedKey || selectedKey.indexOf('nav') === 0) return;
                      p.visible[selectedKey] = (p.visible[selectedKey] === false);
                      saveProfile(p); renderEditorItems();
                    };
                    document.getElementById('resetAutoBtn').onclick = function() {
                      p.customItems = computeDefaultLayout(p);
                      saveProfile(p); renderEditorItems();
                    };
                    document.getElementById('closeEditor').onclick = function() {
                      saveProfile(p);
                      hudEditor.classList.add('hidden');
                      renderHud();
                    };

                    renderEditorItems();
                    hudEditor.classList.remove('hidden');
                  }

                  function mapPoint(touch) {
                    var rect = screenEl.getBoundingClientRect();
                    var nw = screenEl.naturalWidth || 9, nh = screenEl.naturalHeight || 16;
                    var scale = state.fitFill === 'fill'
                      ? Math.max(rect.width / nw, rect.height / nh)
                      : Math.min(rect.width / nw, rect.height / nh);
                    var rw = nw * scale, rh = nh * scale;
                    var ox = rect.left + (rect.width - rw) / 2;
                    var oy = rect.top + (rect.height - rh) / 2;
                    return {
                      x: Math.max(0, Math.min(1, (touch.clientX - ox) / rw)),
                      y: Math.max(0, Math.min(1, (touch.clientY - oy) / rh))
                    };
                  }

                  function allocPid(id) {
                    if (id in touchMap) return touchMap[id];
                    for (var i = 0; i < 5; i++) {
                      var used = false;
                      for (var k in touchMap) if (touchMap[k] === i) used = true;
                      if (!used) { touchMap[id] = i; return i; }
                    }
                    return null;
                  }

                  function applySens(pid, pt) {
                    var p = loadProfile();
                    var a = touchAnchors[pid];
                    if (!a || p.sens === 1.0) return pt;
                    return {
                      x: Math.max(0, Math.min(1, a.x + (pt.x - a.x) * p.sens)),
                      y: Math.max(0, Math.min(1, a.y + (pt.y - a.y) * p.sens))
                    };
                  }

                  var lastSentPt = {};
                  screenEl.addEventListener('touchstart', function(e) {
                    e.preventDefault();
                    unlockAudio();
                    if (!state.control) return;
                    for (var i = 0; i < e.changedTouches.length; i++) {
                      var t = e.changedTouches[i];
                      if (!state.multiTouch && Object.keys(touchMap).length > 0) continue;
                      var pid = allocPid(t.identifier);
                      if (pid === null) continue;
                      var pt = mapPoint(t);
                      touchAnchors[pid] = pt;
                      lastSentPt[pid] = pt;
                      sendJson({type:'touch', pointerId:pid, action:0, x:pt.x, y:pt.y});
                    }
                  }, {passive:false});

                  screenEl.addEventListener('touchmove', function(e) {
                    e.preventDefault();
                    if (!state.control) return;
                    for (var i = 0; i < e.changedTouches.length; i++) {
                      var t = e.changedTouches[i];
                      if (!(t.identifier in touchMap)) continue;
                      var pid = touchMap[t.identifier];
                      var pt = applySens(pid, mapPoint(t));
                      var prev = lastSentPt[pid];
                      if (prev && Math.abs(pt.x - prev.x) < 0.002 && Math.abs(pt.y - prev.y) < 0.002) continue;
                      lastSentPt[pid] = pt;
                      sendJson({type:'touch', pointerId:pid, action:1, x:pt.x, y:pt.y});
                    }
                  }, {passive:false});

                  function handleEnd(e, act) {
                    e.preventDefault();
                    for (var i = 0; i < e.changedTouches.length; i++) {
                      var t = e.changedTouches[i];
                      if (!(t.identifier in touchMap)) continue;
                      var pid = touchMap[t.identifier];
                      var pt = applySens(pid, mapPoint(t));
                      delete touchMap[t.identifier];
                      delete touchAnchors[pid];
                      delete lastSentPt[pid];
                      sendJson({type:'touch', pointerId:pid, action:act, x:pt.x, y:pt.y});
                    }
                  }
                  screenEl.addEventListener('touchend', function(e) { handleEnd(e, 2); }, {passive:false});
                  screenEl.addEventListener('touchcancel', function(e) { handleEnd(e, 3); }, {passive:false});

                  window.addEventListener('resize', renderHud);
                  bannerEl.onclick = function() { bannerEl.classList.add('hidden'); sendJson({type:'nav', action:3}); };
                  renderHud();
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
