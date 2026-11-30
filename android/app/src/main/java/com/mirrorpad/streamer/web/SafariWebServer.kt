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
        onClientCountChanged(0)
        acceptThread?.interrupt()
        acceptThread = null
    }

    fun hasClients(): Boolean = clients.isNotEmpty()

    fun broadcastJpeg(jpegBytes: ByteArray) {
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
            onClientCountChanged(clients.size)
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

            if (requestLine.startsWith("GET /ws") && wsKey != null) {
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
                onClientCountChanged(clients.size)
                readWebSocketLoop(wsClient, DataInputStream(input))
            } else {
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
                #stage { position:relative; width:100%; height:100%; display:flex; align-items:center; justify-content:center; background:#000; }
                .rail { position:absolute; top:0; bottom:0; width:96px; display:flex; flex-direction:column; padding:10px 6px; gap:6px; z-index:10; pointer-events:none; }
                .rail.left { left:0; align-items:stretch; }
                .rail.right { right:0; align-items:stretch; }
                .rail .group { display:flex; flex-direction:column; gap:6px; pointer-events:auto; width:100%; }
                .rail .spacer { flex:1; }
                #videoWrap { position:absolute; top:0; bottom:0; left:96px; right:96px; display:flex; align-items:center; justify-content:center; overflow:hidden; touch-action:none; }
                #screen { max-width:100%; max-height:100%; width:100%; height:100%; object-fit:contain; display:block; -webkit-user-select:none; user-select:none; touch-action:none; }
                #screen.fill { object-fit:cover; }
                .btn { background:rgba(20,28,44,0.9); color:#fff; border:1px solid rgba(255,255,255,0.16); border-radius:10px; padding:7px 6px; font-size:11px; font-weight:600; text-align:center; cursor:pointer; }
                .btn.on { background:#0284c7; border-color:rgba(56,189,248,0.6); }
                .btn.warn { background:#b91c1c; }
                .navBtn { background:rgba(22,34,54,0.95); color:#fff; border:1px solid rgba(56,189,248,0.45); border-radius:14px; font-size:22px; font-weight:700; display:flex; align-items:center; justify-content:center; cursor:pointer; height:52px; }
                .hidden { display:none !important; }
                #banner { position:fixed; top:12px; left:50%; -webkit-transform:translateX(-50%); transform:translateX(-50%); max-width:80%; background:rgba(15,23,42,0.95); border:1px solid rgba(56,189,248,0.55); border-radius:14px; padding:8px 14px; font-size:13px; z-index:30; }
                #settingsModal { position:fixed; inset:0; background:rgba(0,0,0,0.82); z-index:40; display:flex; align-items:center; justify-content:center; padding:16px; }
                #settingsCard { width:100%; max-width:440px; max-height:90vh; overflow-y:auto; background:#0f172a; border:1px solid rgba(255,255,255,0.16); border-radius:16px; padding:16px; }
                .srow { display:flex; justify-content:space-between; align-items:center; padding:6px 0; font-size:13px; border-bottom:1px solid rgba(255,255,255,0.06); }
                select, input[type=range] { accent-color:#38bdf8; }
              </style>
            </head>
            <body>
              <div id="stage">
                <div id="leftRail" class="rail left"></div>
                <div id="videoWrap">
                  <img id="screen" alt="Connecting to MirrorPad..." />
                </div>
                <div id="rightRail" class="rail right"></div>
              </div>
              <div id="banner" class="hidden"></div>
              <div id="settingsModal" class="hidden">
                <div id="settingsCard">
                  <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                    <strong style="font-size:16px;">Customize Web Controls</strong>
                    <button id="closeSettings" class="btn on" style="padding:6px 12px;">Done</button>
                  </div>
                  <div id="profileLabel" style="font-size:12px;color:#38bdf8;margin-bottom:8px;"></div>
                  <div class="srow"><span>Button Size (<span id="btnSizeVal"></span>px)</span><input id="btnSize" type="range" min="22" max="54"></div>
                  <div class="srow"><span>Nav Icon Size (<span id="navSizeVal"></span>px)</span><input id="navSize" type="range" min="40" max="88"></div>
                  <div class="srow"><span>Touch Sensitivity (<span id="sensVal"></span>x)</span><input id="sensRange" type="range" min="0.5" max="2.0" step="0.1"></div>
                  <div class="srow"><span>Controls Side</span><select id="ctrlSide"><option value="left">Left</option><option value="right">Right</option></select></div>
                  <div class="srow"><span>Controls Position</span><select id="ctrlPos"><option value="top">Top</option><option value="center">Middle</option><option value="bottom">Bottom</option></select></div>
                  <div class="srow"><span>Nav (◀ ● ▢) Side</span><select id="navSide"><option value="right">Right</option><option value="left">Left</option></select></div>
                  <div class="srow"><span>Nav Position</span><select id="navPos"><option value="bottom">Bottom</option><option value="center">Middle</option><option value="top">Top</option></select></div>
                  <div style="margin-top:10px;font-size:12px;color:#94a3b8;">Visible Control Buttons (◀ ● ▢ always stay visible)</div>
                  <div id="visChecks"></div>
                </div>
              </div>

              <script>
                (function() {
                  var screenEl = document.getElementById('screen');
                  var videoWrap = document.getElementById('videoWrap');
                  var leftRail = document.getElementById('leftRail');
                  var rightRail = document.getElementById('rightRail');
                  var bannerEl = document.getElementById('banner');
                  var settingsModal = document.getElementById('settingsModal');

                  var state = {
                    control: true, multiTouch: true, audio: true, keepAwake: false,
                    banners: true, expand43: false, canExpand43: false, fitFill: 'fit',
                    hideCtrls: false
                  };

                  var optKeys = [
                    ['control', 'Control'], ['multi', 'Multi-Touch'], ['audio', 'Audio'],
                    ['awake', 'Keep Awake'], ['rotate', 'Rotate'], ['banners', 'Banners'],
                    ['notify', 'Notify Shade'], ['vol', 'Vol +/-'], ['expand43', '4:3 Expand'],
                    ['fit', 'Fit / Fill'], ['fullscreen', 'Full Screen'], ['settings', 'Customize'],
                    ['hide', 'Hide Controls']
                  ];

                  function defaultProfile() {
                    return {
                      btnSize: 32, navSize: 54, sens: 1.0,
                      ctrlSide: 'left', ctrlPos: 'center',
                      navSide: 'right', navPos: 'bottom',
                      visible: {
                        control:true, multi:true, audio:true, awake:true, rotate:true,
                        banners:true, notify:true, vol:true, expand43:true, fit:true,
                        fullscreen:true, settings:true, hide:true
                      }
                    };
                  }

                  function profileKey() {
                    var ori = window.innerWidth > window.innerHeight ? 'land' : 'port';
                    return 'mp_web_cfg_' + ori + '_' + state.fitFill;
                  }

                  function loadProfile() {
                    try {
                      var raw = localStorage.getItem(profileKey());
                      if (raw) {
                        var parsed = JSON.parse(raw);
                        var def = defaultProfile();
                        for (var k in def) if (!(k in parsed)) parsed[k] = def[k];
                        return parsed;
                      }
                    } catch (e) {}
                    return defaultProfile();
                  }

                  function saveProfile(p) {
                    try { localStorage.setItem(profileKey(), JSON.stringify(p)); } catch (e) {}
                  }

                  var audioCtx = null, nextPlayTime = 0, activeUrl = null, bannerTimer = null;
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
                          renderPanels();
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
                    if (arr.length < 2) return;
                    if (arr[0] === 1) {
                      var blob = new Blob([arr.subarray(1)], {type:'image/jpeg'});
                      var url = URL.createObjectURL(blob);
                      var oldUrl = activeUrl;
                      activeUrl = url;
                      screenEl.onload = function() {
                        if (oldUrl) { try { URL.revokeObjectURL(oldUrl); } catch (e) {} }
                      };
                      screenEl.src = url;
                    } else if (arr[0] === 2) {
                      playPcm(ev.data);
                    }
                  };

                  function sendJson(obj) {
                    if (ws.readyState === 1) ws.send(JSON.stringify(obj));
                  }

                  function makeBtn(label, cls, height, fn) {
                    var b = document.createElement('button');
                    b.className = 'btn ' + (cls || '');
                    b.textContent = label;
                    b.style.height = height + 'px';
                    b.style.padding = '2px 6px';
                    b.onclick = function() { unlockAudio(); fn(); };
                    return b;
                  }

                  function placeGroup(rail, el, pos) {
                    var topSpacer = document.createElement('div');
                    var botSpacer = document.createElement('div');
                    if (pos === 'top') {
                      rail.appendChild(el);
                      botSpacer.className = 'spacer';
                      rail.appendChild(botSpacer);
                    } else if (pos === 'center') {
                      topSpacer.className = 'spacer';
                      botSpacer.className = 'spacer';
                      rail.appendChild(topSpacer);
                      rail.appendChild(el);
                      rail.appendChild(botSpacer);
                    } else {
                      topSpacer.className = 'spacer';
                      rail.appendChild(topSpacer);
                      rail.appendChild(el);
                    }
                  }

                  function renderPanels() {
                    var p = loadProfile();
                    var railW = Math.max(78, Math.min(140, Math.round(p.navSize * 1.45)));
                    leftRail.style.width = railW + 'px';
                    rightRail.style.width = railW + 'px';
                    videoWrap.style.left = railW + 'px';
                    videoWrap.style.right = railW + 'px';
                    screenEl.className = state.fitFill === 'fill' ? 'fill' : '';

                    leftRail.innerHTML = '';
                    rightRail.innerHTML = '';

                    var ctrlGroup = document.createElement('div');
                    ctrlGroup.className = 'group';

                    if (state.hideCtrls) {
                      ctrlGroup.appendChild(makeBtn('Show', 'on', p.btnSize, function() { state.hideCtrls = false; renderPanels(); }));
                    } else {
                      var v = p.visible || {};
                      if (v.control !== false) ctrlGroup.appendChild(makeBtn(state.control ? 'Ctrl: ON' : 'Ctrl: OFF', state.control ? 'on' : '', p.btnSize, function() { state.control = !state.control; renderPanels(); }));
                      if (v.multi !== false) ctrlGroup.appendChild(makeBtn(state.multiTouch ? 'Multi: ON' : 'Multi: OFF', state.multiTouch ? 'on' : '', p.btnSize, function() { state.multiTouch = !state.multiTouch; renderPanels(); }));
                      if (v.audio !== false) ctrlGroup.appendChild(makeBtn(state.audio ? 'Audio: ON' : 'Audio: OFF', state.audio ? 'on' : 'warn', p.btnSize, function() { state.audio = !state.audio; sendJson({type:'audio', enabled:state.audio}); renderPanels(); }));
                      if (v.awake !== false) ctrlGroup.appendChild(makeBtn(state.keepAwake ? 'Awake: ON' : 'Awake: OFF', state.keepAwake ? 'on' : '', p.btnSize, function() { state.keepAwake = !state.keepAwake; sendJson({type:'keepAwake', enabled:state.keepAwake}); renderPanels(); }));
                      if (v.rotate !== false) ctrlGroup.appendChild(makeBtn('Rotate', '', p.btnSize, function() { sendJson({type:'nav', action:7}); }));
                      if (v.banners !== false) ctrlGroup.appendChild(makeBtn(state.banners ? 'Banners: ON' : 'Banners: OFF', state.banners ? 'on' : '', p.btnSize, function() { state.banners = !state.banners; renderPanels(); }));
                      if (v.notify !== false) ctrlGroup.appendChild(makeBtn('Notify', '', p.btnSize, function() { sendJson({type:'nav', action:3}); }));
                      if (v.vol !== false) {
                        var vr = document.createElement('div');
                        vr.style.display = 'flex'; vr.style.gap = '4px';
                        var vd = makeBtn('V−', '', p.btnSize, function() { sendJson({type:'nav', action:5}); });
                        var vu = makeBtn('V+', '', p.btnSize, function() { sendJson({type:'nav', action:4}); });
                        vd.style.flex = '1'; vu.style.flex = '1';
                        vr.appendChild(vd); vr.appendChild(vu);
                        ctrlGroup.appendChild(vr);
                      }
                      if (v.expand43 !== false && state.canExpand43) ctrlGroup.appendChild(makeBtn(state.expand43 ? '4:3: ON' : '4:3: OFF', state.expand43 ? 'on' : '', p.btnSize, function() { state.expand43 = !state.expand43; sendJson({type:'expand43', enabled:state.expand43}); renderPanels(); }));
                      if (v.fit !== false) ctrlGroup.appendChild(makeBtn(state.fitFill === 'fill' ? 'Fill' : 'Fit', '', p.btnSize, function() { state.fitFill = state.fitFill === 'fit' ? 'fill' : 'fit'; renderPanels(); }));
                      if (v.fullscreen !== false) ctrlGroup.appendChild(makeBtn('Full Screen', '', p.btnSize, toggleFullscreen));
                      if (v.settings !== false) ctrlGroup.appendChild(makeBtn('Customize', '', p.btnSize, openSettings));
                      if (v.hide !== false) ctrlGroup.appendChild(makeBtn('Hide', '', p.btnSize, function() { state.hideCtrls = true; renderPanels(); }));
                    }

                    // Always-visible icon-only nav buttons (triangle, circle, square)
                    var navGroup = document.createElement('div');
                    navGroup.className = 'group';
                    [['▢', 2], ['●', 1], ['◀', 0]].forEach(function(item) {
                      var nb = document.createElement('button');
                      nb.className = 'navBtn';
                      nb.textContent = item[0];
                      nb.style.height = p.navSize + 'px';
                      nb.style.fontSize = Math.round(p.navSize * 0.44) + 'px';
                      nb.onclick = function() { unlockAudio(); sendJson({type:'nav', action:item[1]}); };
                      navGroup.appendChild(nb);
                    });

                    placeGroup(p.ctrlSide === 'right' ? rightRail : leftRail, ctrlGroup, p.ctrlPos);
                    placeGroup(p.navSide === 'left' ? leftRail : rightRail, navGroup, p.navPos);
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
                      else alert('On iPad Safari iOS 12, tap Share -> Add to Home Screen for true borderless fullscreen.');
                    }
                  }

                  function openSettings() {
                    var p = loadProfile();
                    document.getElementById('profileLabel').textContent = 'Profile: ' + profileKey();
                    var btnSize = document.getElementById('btnSize');
                    var navSize = document.getElementById('navSize');
                    var sensRange = document.getElementById('sensRange');
                    var ctrlSide = document.getElementById('ctrlSide');
                    var ctrlPos = document.getElementById('ctrlPos');
                    var navSide = document.getElementById('navSide');
                    var navPos = document.getElementById('navPos');
                    btnSize.value = p.btnSize; document.getElementById('btnSizeVal').textContent = p.btnSize;
                    navSize.value = p.navSize; document.getElementById('navSizeVal').textContent = p.navSize;
                    sensRange.value = p.sens; document.getElementById('sensVal').textContent = p.sens;
                    ctrlSide.value = p.ctrlSide; ctrlPos.value = p.ctrlPos;
                    navSide.value = p.navSide; navPos.value = p.navPos;

                    function sync() {
                      p.btnSize = parseInt(btnSize.value, 10);
                      p.navSize = parseInt(navSize.value, 10);
                      p.sens = parseFloat(sensRange.value);
                      p.ctrlSide = ctrlSide.value; p.ctrlPos = ctrlPos.value;
                      p.navSide = navSide.value; p.navPos = navPos.value;
                      document.getElementById('btnSizeVal').textContent = p.btnSize;
                      document.getElementById('navSizeVal').textContent = p.navSize;
                      document.getElementById('sensVal').textContent = p.sens;
                      saveProfile(p);
                      renderPanels();
                    }
                    btnSize.oninput = navSize.oninput = sensRange.oninput = sync;
                    ctrlSide.onchange = ctrlPos.onchange = navSide.onchange = navPos.onchange = sync;

                    var checks = document.getElementById('visChecks');
                    checks.innerHTML = '';
                    optKeys.forEach(function(pair) {
                      var row = document.createElement('label');
                      row.className = 'srow';
                      var cb = document.createElement('input');
                      cb.type = 'checkbox';
                      cb.checked = p.visible[pair[0]] !== false;
                      cb.onchange = function() {
                        p.visible[pair[0]] = cb.checked;
                        saveProfile(p);
                        renderPanels();
                      };
                      var span = document.createElement('span');
                      span.textContent = pair[1];
                      row.appendChild(span); row.appendChild(cb);
                      checks.appendChild(row);
                    });

                    settingsModal.classList.remove('hidden');
                  }

                  document.getElementById('closeSettings').onclick = function() {
                    settingsModal.classList.add('hidden');
                  };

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
                      sendJson({type:'touch', pointerId:pid, action:act, x:pt.x, y:pt.y});
                    }
                  }
                  screenEl.addEventListener('touchend', function(e) { handleEnd(e, 2); }, {passive:false});
                  screenEl.addEventListener('touchcancel', function(e) { handleEnd(e, 3); }, {passive:false});

                  window.addEventListener('resize', renderPanels);
                  bannerEl.onclick = function() { bannerEl.classList.add('hidden'); sendJson({type:'nav', action:3}); };
                  renderPanels();
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
