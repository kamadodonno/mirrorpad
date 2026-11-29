package com.mirrorpad.streamer.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

data class LocalEndpoint(
    val ip: String,
    val interfaceName: String,
    val isHotspotLikely: Boolean,
    val broadcastAddress: InetAddress?
)

object NetworkInfoHelper {

    fun getLocalEndpoints(): List<LocalEndpoint> {
        val result = mutableListOf<LocalEndpoint>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                // Skip cellular rmnet interfaces; prioritize wlan/ap/swlan/rndis/eth
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) {
                    continue
                }
                for (ifAddr in nif.interfaceAddresses) {
                    val addr = ifAddr.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val hotspotLikely = name.startsWith("ap") ||
                            name.startsWith("swlan") ||
                            name.contains("softap") ||
                            ip.startsWith("192.168.43.") ||
                            ip.startsWith("192.168.137.")
                        result.add(
                            LocalEndpoint(
                                ip = ip,
                                interfaceName = nif.name,
                                isHotspotLikely = hotspotLikely,
                                broadcastAddress = ifAddr.broadcast
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result.sortedWith(compareByDescending<LocalEndpoint> { it.isHotspotLikely }.thenBy { it.interfaceName })
    }

    fun getPrimaryIp(): String? = getLocalEndpoints().firstOrNull()?.ip
}
