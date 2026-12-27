package com.castla.mirror.prex

import kotlin.math.roundToInt

/** Size of the virtual display that feeds the Tesla, derived from the browser viewport. */
data class CastSize(val width: Int, val height: Int, val dpi: Int)

object CastGeometry {
    /**
     * Fit the browser viewport inside [maxLongSide] keeping its aspect ratio, with even
     * dimensions (JPEG/H.264 friendly). Density keeps the voicebox at a readable size
     * regardless of resolution: ~1.6 CSS px per px at 1280 wide.
     */
    fun fit(viewportWidth: Int, viewportHeight: Int, maxLongSide: Int): CastSize {
        val w = viewportWidth.coerceAtLeast(320)
        val h = viewportHeight.coerceAtLeast(240)
        val scale = minOf(1.0, maxLongSide.toDouble() / maxOf(w, h))
        val width = ((w * scale).roundToInt() / 2) * 2
        val height = ((h * scale).roundToInt() / 2) * 2
        val dpi = (160 * width / 1280.0 * 1.6).roundToInt().coerceIn(120, 480)
        return CastSize(width, height, dpi)
    }

    /**
     * (maximizing the car's browser left the page small until a refresh): a new viewport is worth
     * re-creating the display only when the size it gives changes clearly (>6 % in a side), not for a pixel.
     *     */
    fun differs(a: CastSize, b: CastSize): Boolean =
        kotlin.math.abs(a.width - b.width) > a.width * 0.06 || kotlin.math.abs(a.height - b.height) > a.height * 0.06

    /** Normalized (0..1) Tesla touch -> pixel in the virtual display. */
    fun toPixels(x: Float, y: Float, size: CastSize): Pair<Float, Float> =
        (x.coerceIn(0f, 1f) * (size.width - 1)) to (y.coerceIn(0f, 1f) * (size.height - 1))
}
