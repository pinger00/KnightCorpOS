package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test

class CastGeometryTest {
    @Test fun keepsAspectAndEvenSizesWithinLimit() {
        val s = CastGeometry.fit(1917, 1083, 1280)
        assertTrue(s.width <= 1280 && s.height <= 1280)
        assertEquals(0, s.width % 2); assertEquals(0, s.height % 2)
        assertEquals(1917.0 / 1083, s.width.toDouble() / s.height, 0.01)
    }

    @Test fun aMaximizedBrowserIsAClearChangeAPixelIsNot() {
        val half = CastGeometry.fit(1180, 760, 1280)        // keyboard or split open
        val full = CastGeometry.fit(1180, 1510, 1280)       // maximized
        assertTrue(CastGeometry.differs(half, full))
        assertFalse(CastGeometry.differs(full, CastGeometry.fit(1182, 1508, 1280)))
    }

    @Test fun doesNotUpscaleSmallViewports() {
        assertEquals(1000, CastGeometry.fit(1000, 600, 1280).width)
    }

    @Test fun touchMapsToPixelsAndClamps() {
        val s = CastSize(1280, 720, 256)
        assertEquals(0f to 0f, CastGeometry.toPixels(-1f, -0.5f, s))
        assertEquals(1279f to 719f, CastGeometry.toPixels(2f, 1f, s))
        val (x, y) = CastGeometry.toPixels(0.5f, 0.5f, s)
        assertEquals(639.5f, x, 0.01f); assertEquals(359.5f, y, 0.01f)
    }
}
