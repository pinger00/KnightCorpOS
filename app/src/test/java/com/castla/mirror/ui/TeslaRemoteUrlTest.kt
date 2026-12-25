package com.castla.mirror.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TeslaRemoteUrlTest {
    @Test fun `Tesla profile is encoded into stable HTTPS URL`() {
        assertEquals("https://cast.example/car?profile=tesla-mcu2", TeslaRemoteUrl.forTesla("https://cast.example/car"))
    }

    @Test fun `existing query parameters are preserved`() {
        assertEquals("https://cast.example/car?key=abc&profile=tesla-mcu2", TeslaRemoteUrl.forTesla("https://cast.example/car?key=abc"))
    }

    @Test fun `non HTTPS values are rejected`() {
        assertEquals(null, TeslaRemoteUrl.forTesla("http://192.168.1.2:9090"))
    }

    @Test fun `MCU2 without remote URL never advertises LAN as public`() {
        assertEquals(null, TeslaRemoteUrl.browserUrl("", true, "http://192.168.43.1:9090"))
        assertEquals(null, TeslaRemoteUrl.browserUrl("http://bad.example", true, "http://192.168.43.1:9090"))
    }

    @Test fun `local desktop mode remains usable without a relay`() {
        assertEquals("http://192.168.1.149:9090", TeslaRemoteUrl.browserUrl("", false, "http://192.168.1.149:9090"))
        assertEquals(null, TeslaRemoteUrl.browserUrl("", false, ""))
    }

    @Test fun `remote URL remains selected when MCU2 codec is disabled`() {
        assertEquals("https://relay.example:10000/", TeslaRemoteUrl.browserUrl("https://relay.example:10000/", false, "http://192.168.1.149:9090"))
        assertEquals(null, TeslaRemoteUrl.browserUrl("invalid", false, "http://192.168.1.149:9090"))
    }

    @Test fun `remote URL preserves escapes and replaces old profile`() {
        assertEquals("https://relay.example:10000/a%20b?token=a%2Fb&profile=tesla-mcu2#hello%20world",
            TeslaRemoteUrl.forTesla("https://relay.example:10000/a%20b?token=a%2Fb&profile=auto#hello%20world"))
    }

    @Test fun `credentials and invalid ports are not displayed`() {
        assertEquals(null, TeslaRemoteUrl.forTesla("https://user:secret@relay.example/"))
        assertEquals(null, TeslaRemoteUrl.forTesla("https://relay.example:99999/"))
    }

    @Test fun `encoded profile keys cannot override MCU2 preference`() {
        assertEquals("https://relay.example/?token=a%2Fb&profile=tesla-mcu2",
            TeslaRemoteUrl.forTesla("https://relay.example/?%70rofile=auto&token=a%2Fb"))
    }
}
