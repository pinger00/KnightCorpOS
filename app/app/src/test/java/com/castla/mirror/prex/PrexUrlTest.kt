package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test

class PrexUrlTest {
    @Test fun addsHttpsAndStripsTrailingSlash() {
        assertEquals("https://prex.example.com", PrexUrl.normalize(" prex.example.com/ "))
        assertEquals("https://prex.example:8443", PrexUrl.normalize("https://PREX.example:8443"))
        assertEquals("https://prex.example", PrexUrl.normalize("https://prex.example:443/"))
    }

    @Test fun plainHttpOnlyForLoopback() {
        assertEquals("http://localhost:8543", PrexUrl.normalize("http://localhost:8543"))
        assertEquals("http://127.0.0.1:8543", PrexUrl.normalize("http://127.0.0.1:8543/"))
        assertNull(PrexUrl.normalize("http://192.168.1.10:8543"))
        assertNull(PrexUrl.normalize("http://prex.example"))
    }

    @Test fun rejectsPathsCredentialsAndJunk() {
        assertNull(PrexUrl.normalize(""))
        assertNull(PrexUrl.normalize("https://prex.example/login"))
        assertNull(PrexUrl.normalize("https://user:pw@prex.example"))
        assertNull(PrexUrl.normalize("https://prex.example/?next=/"))
        assertNull(PrexUrl.normalize("ftp://prex.example"))
        assertNull(PrexUrl.normalize("javascript:alert(1)"))
        assertNull(PrexUrl.normalize("prex example"))
    }

    @Test fun localMirrorUsesTheCurrentLanAddressAndPort() {
        assertEquals("http://192.168.43.1:8543/", PrexUrl.localMirror("192.168.43.1", 8543))
        assertEquals("http://172.24.7.15:4321/", PrexUrl.localMirror("172.24.7.15", 4321))
        assertEquals("http://10.0.0.5:8543/", PrexUrl.localMirror("10.0.0.5", 8543))
    }

    @Test fun localMirrorRejectsNonPrivateOrMalformedEndpoints() {
        for (ip in listOf("100.96.0.5", "127.0.0.1", "0.0.0.0", "172.32.0.1",
            "192.168.1.300", "192.168.1.1/path", "10.00.0.1", "10.1.1.1.")) {
            assertNull(ip, PrexUrl.localMirror(ip, 8543))
        }
        assertNull(PrexUrl.localMirror("10.0.0.5", 65536))
    }

    @Test fun sameOriginComparesSchemeHostAndPort() {
        val o = "https://prex.example"
        assertTrue(PrexUrl.sameOrigin("https://prex.example/", o))
        assertTrue(PrexUrl.sameOrigin("https://prex.example:443/static/x.js", o))
        assertFalse(PrexUrl.sameOrigin("http://prex.example/", o))
        assertFalse(PrexUrl.sameOrigin("https://prex.example.evil.com/", o))
        assertFalse(PrexUrl.sameOrigin("https://prex.example:8443/", o))
        assertFalse(PrexUrl.sameOrigin(null, o))
    }
}
