package com.elmoshy.aespeaker.net

import com.elmoshy.aespeaker.core.DiscoveredPc
import com.elmoshy.aespeaker.core.Protocol
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object DiscoveryClient {
    fun scan(timeoutMs: Int = 900): List<DiscoveredPc> {
        val results = LinkedHashMap<String, DiscoveredPc>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.broadcast = true
            socket.soTimeout = 250

            val magic = Protocol.DISCOVER_MAGIC.toByteArray(Charsets.UTF_8)
            val targets = collectBroadcastAddresses()
            for (addr in targets) {
                try {
                    val pkt = DatagramPacket(magic, magic.size, addr, Protocol.UDP_DISCOVERY_PORT)
                    socket.send(pkt)
                } catch (_: Throwable) {
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val text = String(resp.data, 0, resp.length, Charsets.UTF_8)
                    val obj = JSONObject(text)
                    if (obj.optString("type") == "announce") {
                        val host = resp.address.hostAddress ?: continue
                        results[host] = DiscoveredPc(
                            name = obj.optString("name", host),
                            host = host,
                            tcpPort = obj.optInt("tcpPort", Protocol.TCP_CONTROL_PORT),
                            udpPort = obj.optInt("udpPort", Protocol.UDP_AUDIO_PORT),
                            hasVbCable = obj.optBoolean("hasVbCable", false),
                            defaultOutput = obj.optString("defaultOutput", ""),
                        )
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
        }
        return results.values.toList()
    }

    private fun collectBroadcastAddresses(): Set<InetAddress> {
        val set = LinkedHashSet<InetAddress>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val ifName = iface.name?.lowercase() ?: ""
                if (ifName.startsWith("rmnet") || ifName.startsWith("ccmni") ||
                    ifName.startsWith("pdp") || ifName.startsWith("clat") ||
                    ifName.startsWith("dummy")
                ) continue
                for (ia in iface.interfaceAddresses) {
                    val b = ia.broadcast
                    if (b is Inet4Address) {
                        set.add(b)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return set
    }
}
