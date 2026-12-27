package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGpsUplinkTest {
    @Test fun fullFixInKmhAndSeconds() {
        val b = PhoneGpsUplink.body(41.3851234, 2.1734567, 271.25, 27.78, 4.2, 1_700_000_000_500, 1_700_000_001_000)!!
        assertEquals("{\"campos\":{\"lat\":41.385123,\"lon\":2.173457,\"gpsAcc\":4.2,\"gpsSpeed\":100.0,\"heading\":271.3}," +
            "\"t\":1700000000.500,\"ahora\":1700000001.000}", b)
    }

    @Test fun noHeadingWhenCrawling() {
        val b = PhoneGpsUplink.body(41.0, 2.0, 90.0, 1.0, 5.0, 0, 0)!!
        assertFalse(b.contains("heading"))
        assertTrue(b.contains("\"gpsSpeed\":3.6"))
    }

    @Test fun badFixesAreDropped() {
        assertNull(PhoneGpsUplink.body(0.0, 0.0, null, null, null, 0, 0))
        assertNull(PhoneGpsUplink.body(41.0, 2.0, 90.0, 30.0, 120.0, 0, 0))
        assertNull(PhoneGpsUplink.body(Double.NaN, 2.0, null, null, null, 0, 0))
    }
}
