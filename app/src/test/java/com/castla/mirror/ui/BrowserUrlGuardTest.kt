package com.castla.mirror.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserUrlGuardTest {
    private val prex = listOf("https://prex.example.com", "https://pc.mi-red.ts.net")
    private val d = BrowserUrlGuard.DEFAULT

    @Test fun normalSitesPass() {
        assertEquals("https://m.youtube.com/watch?v=x", BrowserUrlGuard.safe("https://m.youtube.com/watch?v=x", prex))
        assertEquals("http://example.com/#split=true", BrowserUrlGuard.safe("http://example.com/#split=true", prex))
    }

    @Test fun dangerousSchemesFallBack() {
        for (u in listOf("file:///data/data/fyi.knightcorp.os/shared_prefs/prex.xml", "content://x/y", "javascript:alert(1)",
                         "intent://x#Intent;end", "", null, "no es url"))
            assertEquals(u.toString(), d, BrowserUrlGuard.safe(u, prex))
    }

    @Test fun prexAndPhoneAreRefused() {
        for (u in listOf("https://prex.example.com/logout", "https://PREX.example.com./", "https://pc.mi-red.ts.net/",
                         "https://otro.tail1.ts.net/", "http://127.0.0.1:8080/api/x", "http://localhost:8080/", "http://[::1]/",
                         "https://user:pw@example.com/"))
            assertEquals(u, d, BrowserUrlGuard.safe(u, prex))
    }

    @Test fun numericAndPrivateAddressesAreRefused() {
        for (u in listOf("http://2130706433/", "http://0x7f.1/", "http://0177.0.0.1/", "http://127.1/", "http://192.168.43.1:8080/",
                         "http://10.0.0.1/", "http://100.64.0.10/", "http://1.1.1.99999999999/", "http://[::ffff:127.0.0.1]/", "http://172.20.0.1/"))
            assertEquals(u, d, BrowserUrlGuard.safe(u, prex))
        assertEquals("http://8.8.8.8/", BrowserUrlGuard.safe("http://8.8.8.8/", prex))
        assertEquals("https://deadbeef.com/", BrowserUrlGuard.safe("https://deadbeef.com/", prex))
        assertEquals("https://a1b2.cafe/", BrowserUrlGuard.safe("https://a1b2.cafe/", prex))
    }
}
