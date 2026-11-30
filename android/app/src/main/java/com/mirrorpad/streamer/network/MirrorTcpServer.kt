package com.mirrorpad.streamer.network

import com.mirrorpad.streamer.protocol.MirrorProtocol
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class MirrorTcpServer(
    private val port: Int,
    private val onClientConnected: (ClientSession) -> Unit,
    private val onClientCountChanged: (Int) -> Unit,
    private val onTouch: (pointerId: Int, action: Int, xNorm: Float, yNorm: Float) -> Unit,
    private val onNav: (action: Int) -> Unit,
    private val onSetAudio: (enabled: Boolean) -> Unit,
    private val onSetExpand43: (enabled: Boolean) -> Unit,
    private val onSetKeepAwake: (enabled: Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val clients = CopyOnWriteArrayList<ClientSession>()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        acceptThread = Thread({
            try {
                val ss = ServerSocket(port)
                serverSocket = ss
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val socket = ss.accept()
                    val session = ClientSession(socket)
                    clients.add(session)
                    onClientCountChanged(clients.size)
                    session.start()
                    onClientConnected(session)
                }
            } catch (_: Exception) {
            }
        }, "MirrorPadTcpAccept").apply {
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

    fun broadcast(type: Byte, flags: Byte, timestampUs: Long, payload: ByteArray, isDroppableVideo: Boolean = false) {
        if (clients.isEmpty()) return
        for (client in clients) {
            client.enqueue(MirrorProtocol.Packet(type, flags, timestampUs, payload), isDroppableVideo)
        }
    }

    inner class ClientSession(private val socket: Socket) {
        private val alive = AtomicBoolean(true)
        private val queue = LinkedBlockingQueue<MirrorProtocol.Packet>(18)
        private var writerThread: Thread? = null
        private var readerThread: Thread? = null

        fun start() {
            try {
                socket.tcpNoDelay = true
                socket.sendBufferSize = 512 * 1024
            } catch (_: Exception) {
            }

            writerThread = Thread({
                try {
                    val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 65536))
                    while (alive.get() && !Thread.currentThread().isInterrupted) {
                        val pkt = queue.take()
                        MirrorProtocol.writePacket(
                            out = out,
                            type = pkt.type,
                            flags = pkt.flags,
                            timestampUs = pkt.timestampUs,
                            payload = pkt.payload
                        )
                    }
                } catch (_: Exception) {
                    close()
                }
            }, "MirrorPadTcpWriter").apply {
                isDaemon = true
                start()
            }

            readerThread = Thread({
                try {
                    val input = DataInputStream(socket.getInputStream())
                    while (alive.get() && !Thread.currentThread().isInterrupted) {
                        val pkt = MirrorProtocol.readPacket(input)
                        handleIncomingPacket(pkt)
                    }
                } catch (_: Exception) {
                    close()
                }
            }, "MirrorPadTcpReader").apply {
                isDaemon = true
                start()
            }
        }

        fun enqueue(packet: MirrorProtocol.Packet, isDroppableVideo: Boolean) {
            if (!alive.get()) return
            if (queue.remainingCapacity() == 0) {
                if (isDroppableVideo) {
                    return
                }
                queue.poll()
            }
            queue.offer(packet)
        }

        private fun handleIncomingPacket(pkt: MirrorProtocol.Packet) {
            when (pkt.type) {
                MirrorProtocol.TYPE_TOUCH_EVENT -> {
                    if (pkt.payload.size >= 9) {
                        val buf = ByteBuffer.wrap(pkt.payload).order(ByteOrder.BIG_ENDIAN)
                        val pointerId = buf.get().toInt() and 0xFF
                        val xNorm = buf.float
                        val yNorm = buf.float
                        onTouch(pointerId, pkt.flags.toInt() and 0xFF, xNorm, yNorm)
                    }
                }

                MirrorProtocol.TYPE_NAV_ACTION -> {
                    onNav(pkt.flags.toInt() and 0xFF)
                }

                MirrorProtocol.TYPE_SET_AUDIO_STREAM -> {
                    onSetAudio((pkt.flags.toInt() and 0x01) != 0)
                }

                MirrorProtocol.TYPE_SET_EXPAND_43 -> {
                    onSetExpand43((pkt.flags.toInt() and 0x01) != 0)
                }

                MirrorProtocol.TYPE_SET_KEEP_AWAKE -> {
                    onSetKeepAwake((pkt.flags.toInt() and 0x01) != 0)
                }

                MirrorProtocol.TYPE_PING -> {
                    enqueue(MirrorProtocol.Packet(MirrorProtocol.TYPE_PONG, 0, pkt.timestampUs, pkt.payload), false)
                }
            }
        }

        fun close() {
            if (!alive.compareAndSet(true, false)) return
            clients.remove(this)
            onClientCountChanged(clients.size)
            writerThread?.interrupt()
            readerThread?.interrupt()
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }
}
