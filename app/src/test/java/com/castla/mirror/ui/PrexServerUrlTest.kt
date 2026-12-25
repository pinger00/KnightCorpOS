package com.castla.mirror.ui

import org.junit.Assert.*
import org.junit.Test

class PrexServerUrlTest {
    @Test fun supportsDifferentMachinesAndPaths() {
        assertEquals("https://other.tail-example.ts.net:8443/voicebox", PrexServerUrl.normalize(" https://other.tail-example.ts.net:8443/voicebox "))
        assertEquals("https://192.168.1.2/", PrexServerUrl.normalize("https://192.168.1.2/"))
    }
    @Test fun rejectsUnsafeOrMalformedAddresses() {
        listOf("", "http://private.test/", "javascript:alert(1)", "https://user:password@private.test", "https://", "https://private.test:99999/").forEach {
            assertNull(it, PrexServerUrl.normalize(it))
        }
    }
}
