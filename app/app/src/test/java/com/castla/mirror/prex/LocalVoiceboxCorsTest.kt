package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalVoiceboxCorsTest {
    private val ok = listOf("https://prex.example.com", "https://pc.mi-red.ts.net", LocalVoicebox.ORIGIN)

    @Test fun prexOriginsMayRead() {
        assertEquals("https://prex.example.com", LocalVoicebox.cabeceras("https://prex.example.com", ok)["Access-Control-Allow-Origin"])
        assertEquals("https://pc.mi-red.ts.net", LocalVoicebox.cabeceras("https://pc.mi-red.ts.net", ok)["Access-Control-Allow-Origin"])
    }

    @Test fun otherSitesMayNotRead() {
        val c = LocalVoicebox.cabeceras("https://evil.example", ok)
        assertFalse(c.containsKey("Access-Control-Allow-Origin"))
        assertEquals("1", c["X-Prex-Sin-Red"])
        assertFalse(LocalVoicebox.cabeceras("https://prex.example.com.evil.example", ok).containsKey("Access-Control-Allow-Origin"))
    }

    @Test fun noOriginKeepsOpaqueStar() {
        assertEquals("*", LocalVoicebox.cabeceras(null, ok)["Access-Control-Allow-Origin"])
    }
}
