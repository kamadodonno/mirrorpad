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
    private val onTouch: (action: Int, xNorm: Float, yNorm: Float) -> Unit,
    private val onNav: (action: Int) -> Unit,
    private val onSetAudio: (enabled: Boolean) -> Unit,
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

    fun broadcastStatus(audioEnabled: Boolean, controlEnabled: Boolean, width: Int, height: Int) {
        if (clients.isEmpty()) return
        val msg = JSONObject().apply {
            put("type", "status")
            put("audio", audioEnabled)
            put("control", controlEnabled)
            put("width", width)
            put("height", height)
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
                    obj.optInt("action", 0),
                    obj.optDouble("x", 0.5).toFloat(),
                    obj.optDouble("y", 0.5).toFloat()
                )
                "nav" -> onNav(obj.optInt("action", 0))
                "audio" -> onSetAudio(obj.optBoolean("enabled", true))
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
              <title>MirrorPad Web Viewer</title>
              <style>
                html, body { margin:0; padding:0; width:100%; height:100%; background:#000; overflow:hidden; touch-action:none; font-family:-apple-system,sans-serif; }
                #screen { width:100vw; height:100vh; object-fit:contain; display:block; -webkit-user-select:none; user-select:none; }
                #hud { position:fixed; top:12px; left:50%; -webkit-transform:translateX(-50%); transform:translateX(-50%); background:rgba(15,23,42,0.84); border:1px solid rgba(255,255,255,0.18); border-radius:999px; padding:6px 10px; display:flex; align-items:center; gap:8px; z-index:20; }
                #hud.hidden { display:none; }
                .btn { background:#1e293b; color:#fff; border:1px solid rgba(255,255,255,0.2); border-radius:999px; padding:6px 12px; font-size:13px; }
                .btn.on { background:#0284c7; }
                .btn.warn { background:#dc2626; }
                #toggleHud { position:fixed; top:12px; right:12px; z-index:21; background:rgba(15,23,42,0.65); color:#fff; border:1px solid rgba(255,255,255,0.2); border-radius:999px; padding:6px 11px; font-size:12px; }
              </style>
            </head>
            <body>
              <img id="screen" alt="MirrorPad Stream" />
              <button id="toggleHud">Menu</button>
              <div id="hud">
                <button id="ctrlBtn" class="btn on">Control: ON</button>
                <button id="audioBtn" class="btn on">Audio: ON</button>
                <button id="backBtn" class="btn">Back</button>
                <button id="homeBtn" class="btn">Home</button>
                <button id="recentsBtn" class="btn">Apps</button>
              </div>
              <script>
                (function() {
                  var img = document.getElementById('screen');
                  var hud = document.getElementById('hud');
                  var toggleHud = document.getElementById('toggleHud');
                  var ctrlBtn = document.getElementById('ctrlBtn');
                  var audioBtn = document.getElementById('audioBtn');
                  var controlOn = true;
                  var audioOn = true;
                  var prevUrl = null;
                  var audioCtx = null;
                  var nextPlayTime = 0;

                  function unlockAudio() {
                    if (!audioCtx) {
                      var AC = window.AudioContext || window.webkitAudioContext;
                      if (AC) audioCtx = new AC();
                    }
                    if (audioCtx && audioCtx.state === 'suspended') {
                      audioCtx.resume();
                    }
                  }

                  function playPcm(buf) {
                    if (!audioOn || !audioCtx) return;
                    var view = new DataView(buf, 1);
                    var samples = Math.floor((buf.byteLength - 1) / 4);
                    if (samples <= 0) return;
                    var audioBuf = audioCtx.createBuffer(2, samples, 48000);
                    var l = audioBuf.getChannelData(0);
                    var r = audioBuf.getChannelData(1);
                    for (var i = 0; i < samples; i++) {
                      l[i] = view.getInt16(i * 4, true) / 32768.0;
                      r[i] = view.getInt16(i * 4 + 2, true) / 32768.0;
                    }
                    var src = audioCtx.createBufferSource();
                    src.buffer = audioBuf;
                    src.connect(audioCtx.destination);
                    var now = audioCtx.currentTime;
                    if (nextPlayTime < now) nextPlayTime = now + 0.03;
                    if (nextPlayTime - now > 0.25) nextPlayTime = now + 0.03;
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
                          audioOn = !!msg.audio;
                          audioBtn.textContent = audioOn ? 'Audio: ON' : 'Audio: OFF';
                          audioBtn.className = 'btn ' + (audioOn ? 'on' : 'warn');
                        }
                      } catch (e) {}
                      return;
                    }
                    var arr = new Uint8Array(ev.data);
                    if (arr.length < 2) return;
                    if (arr[0] === 1) {
                      var blob = new Blob([arr.subarray(1)], {type:'image/jpeg'});
                      var url = URL.createObjectURL(blob);
                      img.src = url;
                      if (prevUrl) URL.revokeObjectURL(prevUrl);
                      prevUrl = url;
                    } else if (arr[0] === 2) {
                      playPcm(ev.data);
                    }
                  };

                  function mapPoint(touch) {
                    var rect = img.getBoundingClientRect();
                    var nw = img.naturalWidth || 9;
                    var nh = img.naturalHeight || 16;
                    var scale = Math.min(rect.width / nw, rect.height / nh);
                    var rw = nw * scale, rh = nh * scale;
                    var ox = rect.left + (rect.width - rw) / 2;
                    var oy = rect.top + (rect.height - rh) / 2;
                    var x = Math.max(0, Math.min(1, (touch.clientX - ox) / rw));
                    var y = Math.max(0, Math.min(1, (touch.clientY - oy) / rh));
                    return {x: x, y: y};
                  }

                  function sendTouch(action, touch) {
                    if (!controlOn || ws.readyState !== 1) return;
                    var p = mapPoint(touch);
                    ws.send(JSON.stringify({type:'touch', action:action, x:p.x, y:p.y}));
                  }

                  img.addEventListener('touchstart', function(e) {
                    e.preventDefault();
                    unlockAudio();
                    if (e.touches.length > 0) sendTouch(0, e.touches[0]);
                  }, {passive:false});
                  img.addEventListener('touchmove', function(e) {
                    e.preventDefault();
                    if (e.touches.length > 0) sendTouch(1, e.touches[0]);
                  }, {passive:false});
                  img.addEventListener('touchend', function(e) {
                    e.preventDefault();
                    if (e.changedTouches.length > 0) sendTouch(2, e.changedTouches[0]);
                  }, {passive:false});

                  toggleHud.onclick = function() {
                    unlockAudio();
                    hud.className = hud.className === 'hidden' ? '' : 'hidden';
                  };
                  ctrlBtn.onclick = function() {
                    unlockAudio();
                    controlOn = !controlOn;
                    ctrlBtn.textContent = controlOn ? 'Control: ON' : 'Control: OFF';
                    ctrlBtn.className = 'btn ' + (controlOn ? 'on' : '');
                  };
                  audioBtn.onclick = function() {
                    unlockAudio();
                    audioOn = !audioOn;
                    if (ws.readyState === 1) {
                      ws.send(JSON.stringify({type:'audio', enabled:audioOn}));
                    }
                    audioBtn.textContent = audioOn ? 'Audio: ON' : 'Audio: OFF';
                    audioBtn.className = 'btn ' + (audioOn ? 'on' : 'warn');
                  };
                  document.getElementById('backBtn').onclick = function() {
                    if (ws.readyState === 1) ws.send(JSON.stringify({type:'nav', action:0}));
                  };
                  document.getElementById('homeBtn').onclick = function() {
                    if (ws.readyState === 1) ws.send(JSON.stringify({type:'nav', action:1}));
                  };
                  document.getElementById('recentsBtn').onclick = function() {
                    if (ws.readyState === 1) ws.send(JSON.stringify({type:'nav', action:2}));
                  };
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
