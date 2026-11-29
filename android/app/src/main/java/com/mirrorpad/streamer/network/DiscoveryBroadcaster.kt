package com.mirrorpad.streamer.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.mirrorpad.streamer.protocol.MirrorProtocol
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

class DiscoveryBroadcaster(
    private val context: Context,
    private val statusProvider: () -> StatusSnapshot
) {
    data class StatusSnapshot(
        val audioEnabled: Boolean,
        val controlEnabled: Boolean,
        val streaming: Boolean
    )

    private val running = AtomicBoolean(false)
    private var udpThread: Thread? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        registerNsd()
        udpThread = Thread(::udpLoop, "MirrorPadDiscovery").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        udpThread?.interrupt()
        udpThread = null
        unregisterNsd()
    }

    private fun registerNsd() {
        try {
            val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = manager
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "MirrorPad-${Build.MODEL.take(18)}"
                serviceType = MirrorProtocol.MDNS_SERVICE_TYPE
                port = MirrorProtocol.TCP_PORT
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            registrationListener = listener
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    private fun unregisterNsd() {
        try {
            val listener = registrationListener ?: return
            nsdManager?.unregisterService(listener)
        } catch (_: Exception) {
        } finally {
            registrationListener = null
            nsdManager = null
        }
    }

    private fun udpLoop() {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 1000
            }
            val globalBroadcast = InetAddress.getByName("255.255.255.255")

            while (running.get() && !Thread.currentThread().isInterrupted) {
                val endpoints = NetworkInfoHelper.getLocalEndpoints()
                if (endpoints.isNotEmpty()) {
                    val snapshot = statusProvider()
                    val json = JSONObject().apply {
                        put("app", "MirrorPad")
                        put("name", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                        put("ip", endpoints.first().ip)
                        put("ips", JSONArray(endpoints.map { it.ip }))
                        put("tcpPort", MirrorProtocol.TCP_PORT)
                        put("webPort", MirrorProtocol.WEB_PORT)
                        put("audio", snapshot.audioEnabled)
                        put("control", snapshot.controlEnabled)
                        put("streaming", snapshot.streaming)
                    }.toString().toByteArray(Charsets.UTF_8)

                    val targets = LinkedHashSet<InetAddress>()
                    targets.add(globalBroadcast)
                    endpoints.forEach { ep ->
                        ep.broadcastAddress?.let { targets.add(it) }
                    }
                    for (target in targets) {
                        try {
                            val packet = DatagramPacket(
                                json,
                                json.size,
                                target,
                                MirrorProtocol.DISCOVERY_UDP_PORT
                            )
                            socket.send(packet)
                        } catch (_: Exception) {
                        }
                    }
                }
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {
        } catch (_: Exception) {
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }
}
