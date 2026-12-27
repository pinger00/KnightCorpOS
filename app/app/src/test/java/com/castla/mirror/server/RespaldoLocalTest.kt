package com.castla.mirror.server

import org.junit.Assert.*
import org.junit.Test

class RespaldoLocalTest {
    @Test
    fun `IP de Tailscale solo en 100_64_0_0 barra 10`() {
        assertEquals("100.64.0.10", RespaldoLocal.tailscaleIpv4(listOf("192.168.43.1", "100.64.0.10")))
        assertNull(RespaldoLocal.tailscaleIpv4(listOf("100.63.1.1", "100.128.0.1", "10.0.0.2")))
        assertEquals("http://100.64.0.9:9190/", RespaldoLocal.urlLocal(9190, mapOf("tun0" to listOf("100.64.0.9"))))
        assertNull(RespaldoLocal.urlLocal(9190, mapOf("wlan0" to listOf("192.168.1.20"))))
    }

    @Test
    fun `punto de acceso de Android 10 o interfaz ap`() {
        assertTrue(RespaldoLocal.hotspotActivo(mapOf("wlan0" to listOf("192.168.43.1"))))
        assertTrue(RespaldoLocal.hotspotActivo(mapOf("ap0" to listOf("192.168.120.1"))))
        assertFalse(RespaldoLocal.hotspotActivo(mapOf("wlan0" to listOf("192.168.1.20"), "tun0" to listOf("100.64.0.10"))))
    }

    @Test
    fun loopbackEsElTunel() {
        assertTrue(RespaldoLocal.esLoopback("127.0.0.1"))
        assertTrue(RespaldoLocal.esLoopback("0:0:0:0:0:0:0:1"))
        assertTrue(RespaldoLocal.esLoopback(null))
        assertFalse(RespaldoLocal.esLoopback("192.168.43.120"))
        assertFalse(RespaldoLocal.esLoopback("100.64.0.10"))
    }
}
