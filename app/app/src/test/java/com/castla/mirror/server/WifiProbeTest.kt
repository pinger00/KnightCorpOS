package com.castla.mirror.server

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WifiProbeTest {
    @Test
    fun exchangesOfferAndAnswerBetweenSeparateSessions() {
        val probe = WifiProbe()
        val code = probe.create("phone", "offer")!!
        assertTrue(Regex("[0-9a-f]{8}").matches(code))
        assertFalse(probe.read("phone", code)!!.has("offer"))
        assertEquals("offer", probe.read("tesla", code)!!.getString("offer"))
        assertFalse(probe.answer("phone", code, "self"))
        assertTrue(probe.answer("tesla", code, "answer"))
        assertFalse(probe.answer("other", code, "replacement"))
        assertEquals("answer", probe.read("phone", code)!!.getString("answer"))
        assertFalse(probe.read("other", code)!!.has("answer"))
    }

    @Test
    fun limitsActiveCodesAndExpiresUnusedOffers() {
        val probe = WifiProbe()
        val codes = (1..4).map { probe.create("phone", "offer")!! }
        assertEquals(4, codes.toSet().size)
        assertNull(probe.create("phone", "offer"))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        assertNull(probe.read("tesla", codes[0]))
        assertFalse(probe.answer("tesla", codes[0], "answer"))
        assertNotNull(probe.create("phone", "new offer"))
    }
}
