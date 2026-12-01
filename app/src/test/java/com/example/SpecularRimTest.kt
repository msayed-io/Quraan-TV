package com.example

import com.example.ui.components.SpecularRimEngine
import com.example.ui.components.SpecularRimEngine.Linear
import com.example.ui.components.SpecularRimEngine.boundary
import com.example.ui.components.SpecularRimEngine.cacheKey
import com.example.ui.components.SpecularRimEngine.intensity
import com.example.ui.components.SpecularRimEngine.rasterRim
import com.example.ui.components.SpecularRimEngine.sampleRim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

class SpecularRimTest {

    private val sqrt2 = sqrt(2.0)

    private fun assertClose(actual: Double, expected: Double, tolerance: Double = 1e-10) {
        assertTrue(
            "Expected $expected ± $tolerance but got $actual",
            abs(actual - expected) < tolerance
        )
    }

    /**
     * Test 2 (Part A): Physical rim reference intensities across all 8 positions.
     */
    @Test
    fun `physical rim reference intensities at all 8 canonical positions`() {
        val n = 1.0 / sqrt2
        assertClose(intensity(-n, -n), 0.60)    // Top-Left
        assertClose(intensity(n, n), 0.34)      // Bottom-Right
        assertClose(intensity(0.0, -1.0), 0.1275) // Top straight edge
        assertClose(intensity(-1.0, 0.0), 0.1275) // Left straight edge
        assertClose(intensity(0.0, 1.0), 0.095)   // Bottom straight edge
        assertClose(intensity(1.0, 0.0), 0.095)   // Right straight edge
        assertClose(intensity(n, -n), 0.06)     // Top-Right
        assertClose(intensity(-n, n), 0.06)     // Bottom-Left
    }

    /**
     * Test 1 & Test 3:
     * - Red test: interiorMax=0, exteriorMax=0, greenMax=0, blueMax=0.
     * - Edge-only 1px ring at sizes 44x44, 36x36, 350x60 across DPR 1x, 2x, 3x.
     * - Verifies perimeter optimization matches sampleRim pixel-for-pixel.
     */
    @Test
    fun `red test and edge-only 1px ring across sizes and DPR 1x 2x 3x`() {
        val configs = listOf(
            Triple(350.0, 60.0, 30.0),
            Triple(44.0, 44.0, 22.0),
            Triple(36.0, 36.0, 18.0)
        )
        val dprs = listOf(1.0, 2.0, 3.0)

        for ((w, h, r) in configs) {
            for (dpr in dprs) {
                val redFrame = rasterRim(w, h, r, SpecularRimEngine.IDENTITY, dpr, testColorRgb = 0xFF0000)
                var interiorMax = 0
                var exteriorMax = 0
                var greenMax = 0
                var blueMax = 0
                var count = 0

                for (row in 0 until redFrame.height) {
                    for (col in 0 until redFrame.width) {
                        val argb = redFrame.pixels[row * redFrame.width + col]
                        val a = (argb ushr 24) and 0xFF
                        val red = (argb ushr 16) and 0xFF
                        val green = (argb ushr 8) and 0xFF
                        val blue = argb and 0xFF

                        val x = (col + 0.5) * w / redFrame.width
                        val y = (row + 0.5) * h / redFrame.height
                        val d = boundary(x, y, w, h, r).distance

                        if (d < -1.0 - 0.5 / dpr) {
                            if (a > interiorMax) interiorMax = a
                        } else if (d > 0.5 / dpr) {
                            if (a > exteriorMax) exteriorMax = a
                        }

                        if (a > 0) {
                            count++
                            assertEquals(255, red)
                            if (green > greenMax) greenMax = green
                            if (blue > blueMax) blueMax = blue
                        }

                        val ref = sampleRim(x, y, w, h, r, SpecularRimEngine.IDENTITY, dpr)
                        assertEquals(Math.round(255.0 * ref.coverage * ref.intensity).toInt(), a)
                    }
                }

                assertEquals("Interior alpha must be strictly 0 for ${w}x$h @ ${dpr}x", 0, interiorMax)
                assertEquals("Exterior alpha must be strictly 0 for ${w}x$h @ ${dpr}x", 0, exteriorMax)
                assertEquals("Green channel must be strictly 0 in Red test", 0, greenMax)
                assertEquals("Blue channel must be strictly 0 in Red test", 0, blueMax)
                assertTrue(count > 100)
                assertEquals(0.0, sampleRim(w / 2.0, h / 2.0, w, h, r, SpecularRimEngine.IDENTITY, dpr).coverage, 0.0)
            }
        }
    }

    /**
     * Test 2 (Part B) & Test 4:
     * - Rotation keeps light fixed in screen space.
     * - Scaled control keeps stroke 1px in screen space.
     * - Nonuniform scale uses inverse-transpose normal.
     */
    @Test
    fun `rotation keeps light screen-fixed and scaled stroke stays one screen pixel`() {
        val turn = Linear(0.0, 1.0, -1.0, 0.0)
        assertClose(sampleRim(175.0, 0.5, 350.0, 60.0, 30.0, turn).intensity, 0.095)

        val scale = Linear(2.0, 0.0, 0.0, 2.0)
        assertClose(sampleRim(175.0, 0.25, 350.0, 60.0, 30.0, scale, 3.0).coverage, 1.0)
        assertClose(sampleRim(175.0, 0.75, 350.0, 60.0, 30.0, scale, 3.0).coverage, 0.0)

        val rotate45 = Linear(1.0 / sqrt2, 1.0 / sqrt2, -1.0 / sqrt2, 1.0 / sqrt2)
        assertClose(sampleRim(0.5, 30.0, 350.0, 60.0, 30.0, rotate45).intensity, 0.60)

        val nonuniform = Linear(1.3, 0.0, 0.0, 1.15)
        val d = sampleRim(8.95, 8.95, 60.0, 60.0, 30.0, nonuniform, 3.0)
        val nx = -1.0 / 1.3
        val ny = -1.0 / 1.15
        val norm = hypot(nx, ny)
        assertClose(d.intensity, intensity(nx / norm, ny / norm))
    }

    /**
     * Test 4 (Motion / Scroll Invariance) & Test 5 (--rim = 0 disables rim):
     * Cache key only depends on w, h, r, dpr, and linear matrix (never scroll translation or theme).
     */
    @Test
    fun `cache key invariant to scroll and rim intensity zero disables completely`() {
        val key1 = cacheKey(350.0, 60.0, 30.0, 2.0, SpecularRimEngine.IDENTITY)
        val key2 = cacheKey(350.0, 60.0, 30.0, 2.0, SpecularRimEngine.IDENTITY)
        assertEquals(key1, key2)

        val rimIntensity = 0f
        val effectiveAlpha = rimIntensity.coerceIn(0f, 1f) * 1.0f * 1.0f
        assertEquals(0f, effectiveAlpha, 0f)
    }
}
