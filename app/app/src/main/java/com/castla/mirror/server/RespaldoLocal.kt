package com.castla.mirror.server

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * (en el coche): el Tesla en el punto de acceso del móvil abre `http://<IP de Tailscale>:<puerto>`
 * (100.64.0.0/10) aunque el túnel esté caído; la MCU2 rechaza la LAN pero no esa dirección. La página del túnel
 * guarda esta dirección y su sesión, y salta a ella sola cuando el túnel deja de responder (sin pedir el código).
 * */
object RespaldoLocal {
    /** Primera IPv4 del rango de Tailscale (100.64.0.0/10), o null si Tailscale no está activo. */
    fun tailscaleIpv4(addresses: List<String>): String? = addresses.firstOrNull { ip ->
        val p = ip.split('.')
        p.size == 4 && p[0] == "100" && (p[1].toIntOrNull() ?: -1) in 64..127
    }

    /** cloudflared corre en el propio móvil y llega desde loopback; el Tesla por la dirección local, no. */
    fun esLoopback(ip: String?): Boolean = ip == null || ip.startsWith("127.") || ip == "::1" ||
        ip == "0:0:0:0:0:0:0:1" || ip == "localhost"

    /** ¿Punto de acceso encendido? Android 10 le da 192.168.43.1 (y 192.168.49.x al Wi-Fi Direct). */
    fun hotspotActivo(interfaces: Map<String, List<String>>): Boolean = interfaces.any { (name, ips) ->
        ips.any { it.startsWith("192.168.43.") } ||
            ((name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap")) && ips.isNotEmpty())
    }

    fun interfacesIpv4(): Map<String, List<String>> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp }.getOrDefault(false) }
            .associate { nif ->
                nif.name to nif.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
            }
    } catch (_: Exception) { emptyMap() }

    /** URL local para el Tesla, o null sin Tailscale. */
    fun urlLocal(port: Int, interfaces: Map<String, List<String>> = interfacesIpv4()): String? =
        tailscaleIpv4(interfaces.values.flatten())?.let { "http://$it:$port/" }
}
