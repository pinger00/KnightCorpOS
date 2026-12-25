package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test

class TunnelCommandTest {
    @Test fun tokenNeverAppearsInArguments() {
        val args = TunnelCommand.arguments("quic")
        assertEquals(listOf("tunnel", "--no-autoupdate", "--loglevel", "info", "--protocol", "quic", "run"), args)
        assertFalse(args.any { it.contains("token", ignoreCase = true) })
    }

    @Test fun autoAndUnknownProtocolsLetCloudflaredChoose() {
        assertFalse("--protocol" in TunnelCommand.arguments("auto"))
        assertFalse("--protocol" in TunnelCommand.arguments("carrier-pigeon"))
    }

    @Test fun rejectsObviousPasteMistakes() {
        assertTrue(TunnelCommand.looksLikeToken("eyJ" + "a".repeat(150) + "=="))
        assertFalse(TunnelCommand.looksLikeToken("cloudflared tunnel run --token eyJ..."))
        assertFalse(TunnelCommand.looksLikeToken("short"))
    }

    @Test fun mapsLogLinesToEvents() {
        val e = TunnelCommand.Event.CONNECTION_UP
        assertEquals(e, TunnelCommand.eventFor("INF Registered tunnel connection connIndex=0 location=mad07 protocol=quic"))
        assertEquals(TunnelCommand.Event.FATAL, TunnelCommand.eventFor("Provided Tunnel token is not valid."))
        assertEquals(TunnelCommand.Event.FATAL, TunnelCommand.eventFor(
            "ERR Register tunnel error from server side error=\"Failed to get tunnel\" connIndex=0"))
        assertEquals(TunnelCommand.Event.CONNECTION_DOWN, TunnelCommand.eventFor("WRN Connection terminated connIndex=2"))
        // Harmless ERR lines seen on the P30 while all four connections were up.
        assertNull(TunnelCommand.eventFor("ERR Failed to initialize DNS local resolver error=\"lookup region1.v2.argotunnel.com\""))
        assertNull(TunnelCommand.eventFor("ERR Failed to fetch features, default to disable"))
        assertNull(TunnelCommand.eventFor("INF Starting tunnel tunnelID=abc"))
    }

    @Test fun restartsOnlyWhenDownAndNotInALoop() {
        assertTrue(TunnelCommand.restartOnNetwork(connected = false, msSinceLastLaunch = 6_000))
        assertFalse(TunnelCommand.restartOnNetwork(connected = true, msSinceLastLaunch = 60_000))
        assertFalse(TunnelCommand.restartOnNetwork(connected = false, msSinceLastLaunch = 1_000))
    }
}
