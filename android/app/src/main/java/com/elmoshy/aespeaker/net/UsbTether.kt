package com.elmoshy.aespeaker.net

import com.elmoshy.aespeaker.core.DiscoveredPc
import java.net.Inet4Address
import java.net.NetworkInterface

object UsbTether {
    private val tetherNames = listOf("usb", "rndis", "eth")

    fun subnets(): List<String> {
        val out = ArrayList<String>()
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name?.lowercase() ?: continue
                if (tetherNames.none { name.startsWith(it) }) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        out.add(prefix(ip))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun isTethered(host: String): Boolean {
        val p = prefix(host)
        return p.isNotBlank() && subnets().any { it == p }
    }

    fun preferred(list: List<DiscoveredPc>): DiscoveredPc? {
        if (list.size < 2) return null
        return list.firstOrNull { isTethered(it.host) }
    }

    private fun prefix(ip: String): String {
        val parts = ip.split(".")
        if (parts.size != 4) return ""
        return parts[0] + "." + parts[1] + "." + parts[2]
    }
}
