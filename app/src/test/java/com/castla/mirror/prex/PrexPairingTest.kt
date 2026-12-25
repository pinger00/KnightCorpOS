package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PrexPairingTest {
    private val token = "t".repeat(43)

    @Test fun parsesSuccessfulPairing() {
        assertEquals(PairingResult.Paired("abc", token),
            PrexPairing.parse(201, """{"ok":true,"device_id":"abc","token":"$token"}""", null))
    }

    @Test fun mapsErrors() {
        assertEquals(PairingResult.WrongPassword, PrexPairing.parse(401, "{}", null))
        assertEquals(PairingResult.TooManyAttempts(42), PrexPairing.parse(429, "{}", "42"))
        assertEquals(PairingResult.TooManyAttempts(7), PrexPairing.parse(429, """{"retry_after":7}""", null))
        assertEquals(PairingResult.DeviceLimit, PrexPairing.parse(409, "{}", null))
        assertTrue(PrexPairing.parse(201, """{"device_id":"abc","token":"short"}""", null) is PairingResult.Failed)
        assertTrue(PrexPairing.parse(500, "<html>", null) is PairingResult.Failed)
        assertTrue(PrexPairing.parse(404, null, null) is PairingResult.Failed)
    }
}
