package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Global specular rim intensity (--rim in 0..1, default 1.0).
 * Setting this to 0f completely disables specular rims across the subtree.
 */
val LocalSpecularRimIntensity = compositionLocalOf { 1f }

/**
 * Accessibility flag corresponding to prefers-reduced-transparency: reduce.
 * Reduces specular rim opacity by 0.5x.
 */
val LocalReducedTransparency = compositionLocalOf { false }

/**
 * Physical screen-space Specular Rim model (literal port of specular-rim.ts).
 * Light is fixed in screen space from top-left: L = (-1/sqrt(2), -1/sqrt(2)).
 * I(n) = 0.06 + 0.54 * max(0, n·L)^6 + 0.28 * max(0, -n·L)^6.
 * Color is strictly white (255, 255, 255); interior & exterior contributions are 0.
 */
object SpecularRimEngine {

    data class Linear(
        val a: Double,
        val b: Double,
        val c: Double,
        val d: Double
    )

    data class BoundaryResult(
        val distance: Double,
        val nx: Double,
        val ny: Double
    )

    data class RimSample(
        val coverage: Double,
        val intensity: Double
    )

    data class RimRaster(
        val pixels: IntArray,
        val width: Int,
        val height: Int
    )

    val IDENTITY = Linear(1.0, 0.0, 0.0, 1.0)
    private val SQRT2 = sqrt(2.0)

    fun multiply(a: Linear, b: Linear): Linear {
        return Linear(
            a.a * b.a + a.c * b.b,
            a.b * b.a + a.d * b.b,
            a.a * b.c + a.c * b.d,
            a.b * b.c + a.d * b.d
        )
    }

    fun intensity(nx: Double, ny: Double): Double {
        val dot = -(nx + ny) / SQRT2
        return 0.06 + 0.54 * max(0.0, dot).pow(6) + 0.28 * max(0.0, -dot).pow(6)
    }

    /**
     * Signed distance and outward normal of a rounded rectangle.
     */
    fun boundary(x: Double, y: Double, w: Double, h: Double, radius: Double): BoundaryResult {
        val r = max(0.0, min(radius, min(w / 2.0, h / 2.0)))
        val px = x - w / 2.0
        val py = y - h / 2.0
        val qx = abs(px) - (w / 2.0 - r)
        val qy = abs(py) - (h / 2.0 - r)
        val ox = max(qx, 0.0)
        val oy = max(qy, 0.0)
        val length = hypot(ox, oy)
        val distance = min(max(qx, qy), 0.0) + length - r
        val nx = if (length > 0.0) sign(px) * ox / length else if (qx > qy) sign(px) else 0.0
        val ny = if (length > 0.0) sign(py) * oy / length else if (qx > qy) 0.0 else sign(py)
        return BoundaryResult(distance, nx, ny)
    }

    fun sampleRim(
        x: Double,
        y: Double,
        w: Double,
        h: Double,
        r: Double,
        m: Linear = IDENTITY,
        dpr: Double = 1.0
    ): RimSample {
        val (distance, nx, ny) = boundary(x, y, w, h, r)
        val det = m.a * m.d - m.b * m.c
        if (abs(det) < 1e-8) return RimSample(0.0, 0.0)

        // Normals transform by inverse transpose: rotation never rotates the light.
        val sx = (m.d * nx - m.b * ny) / det
        val sy = (-m.c * nx + m.a * ny) / det
        val norm = hypot(sx, sy)
        if (norm == 0.0) return RimSample(0.0, 0.0)

        val d = distance / norm
        val aa = 1.0 / dpr
        val coverage = max(0.0, min(1.0, 0.5 - (abs(d + 0.5) - 0.5) / aa))
        return RimSample(coverage, intensity(sx / norm, sy / norm))
    }

    fun rasterRim(
        w: Double,
        h: Double,
        r: Double,
        m: Linear = IDENTITY,
        dpr: Double = 1.0,
        testColorRgb: Int = 0xFFFFFF
    ): RimRaster {
        // Higher local sampling for a scaled control keeps the *screen* stroke 1px.
        val scale = max(hypot(m.a, m.b), max(hypot(m.c, m.d), 0.01))
        // Guard against floating-point matrix noise producing an extra backing pixel.
        val pw = max(1, ceil(w * dpr * scale - 1e-4).toInt())
        val ph = max(1, ceil(h * dpr * scale - 1e-4).toInt())
        val pixels = IntArray(pw * ph)
        val det = abs(m.a * m.d - m.b * m.c)
        if (det < 1e-8) return RimRaster(pixels, pw, ph)

        val inverseBound = hypot(hypot(m.a, m.b), hypot(m.c, m.d)) / det
        val band = (1.0 + 1.0 / dpr) * inverseBound
        val radius = max(0.0, min(r, min(w / 2.0, h / 2.0)))
        val rgb = testColorRgb and 0x00FFFFFF

        // Only the boundary band is sampled; work scales with perimeter, not area.
        for (row in 0 until ph) {
            val y = (row + 0.5) * h / ph
            val dy = max(radius - y, max(y - (h - radius), 0.0))
            val outer = radius - kotlin.math.sqrt(max(0.0, (radius + band).pow(2) - dy * dy))
            val innerRad = max(0.0, radius - band)
            val inner = max(band, radius - kotlin.math.sqrt(max(0.0, innerRad * innerRad - dy * dy)))
            val full = y < band || y > h - band || dy > max(0.0, radius - band)

            val left = max(0, kotlin.math.floor(outer * pw / w).toInt())
            val leftEnd = min(pw, ceil(inner * pw / w).toInt())
            val right = max(leftEnd, kotlin.math.floor((w - inner) * pw / w).toInt())
            val rightEnd = min(pw, ceil((w - outer) * pw / w).toInt())

            var col = if (full) 0 else left
            val endCol = if (full) pw else rightEnd
            while (col < endCol) {
                if (!full && col >= leftEnd && col < right) {
                    col = right
                    continue
                }
                val s = sampleRim((col + 0.5) * w / pw, y, w, h, radius, m, dpr)
                if (s.coverage > 0.0) {
                    val alpha = Math.round(255.0 * s.coverage * s.intensity).toInt().coerceIn(0, 255)
                    if (alpha > 0) {
                        pixels[row * pw + col] = (alpha shl 24) or rgb
                    }
                }
                col++
            }
        }
        return RimRaster(pixels, pw, ph)
    }

    fun cacheKey(w: Double, h: Double, r: Double, dpr: Double, m: Linear): String {
        return String.format(
            java.util.Locale.US,
            "%.5f|%.5f|%.5f|%.5f|%.5f|%.5f|%.5f|%.5f",
            w, h, r, dpr, m.a, m.b, m.c, m.d
        )
    }
}

/**
 * Applies the physical 1px screen-space Specular Rim directly over the composable's edge.
 * Opt-in only for named glass capsules, buttons, circle buttons, pills, and badges.
 * Never re-rasterizes on scroll, translation, or theme changes (keyed purely on w,h,r,dpr,linear).
 */
fun Modifier.specularRim(
    cornerRadius: Dp = 9999.dp,
    isCircular: Boolean = false,
    isNested: Boolean = false,
    rimIntensity: Float? = null
): Modifier = this.then(
    SpecularRimElement(
        cornerRadius = cornerRadius,
        isCircular = isCircular,
        isNested = isNested,
        rimIntensityOverride = rimIntensity
    )
)

private data class SpecularRimElement(
    val cornerRadius: Dp,
    val isCircular: Boolean,
    val isNested: Boolean,
    val rimIntensityOverride: Float?
) : ModifierNodeElement<SpecularRimNode>() {
    override fun create(): SpecularRimNode = SpecularRimNode(
        cornerRadius = cornerRadius,
        isCircular = isCircular,
        isNested = isNested,
        rimIntensityOverride = rimIntensityOverride
    )

    override fun update(node: SpecularRimNode) {
        node.cornerRadius = cornerRadius
        node.isCircular = isCircular
        node.isNested = isNested
        node.rimIntensityOverride = rimIntensityOverride
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "specularRim"
        properties["cornerRadius"] = cornerRadius
        properties["isCircular"] = isCircular
        properties["isNested"] = isNested
        properties["rimIntensityOverride"] = rimIntensityOverride
    }
}

private class SpecularRimNode(
    var cornerRadius: Dp,
    var isCircular: Boolean,
    var isNested: Boolean,
    var rimIntensityOverride: Float?
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode {

    private var linearMatrix: SpecularRimEngine.Linear = SpecularRimEngine.IDENTITY
    private var lastKey: String = ""
    private var cachedBitmap: ImageBitmap? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        val origin = coordinates.localToWindow(Offset.Zero)
        val vx = coordinates.localToWindow(Offset(1f, 0f)) - origin
        val vy = coordinates.localToWindow(Offset(0f, 1f)) - origin
        // Translation (origin) is intentionally excluded so scrolling never invalidates the rim.
        linearMatrix = SpecularRimEngine.Linear(
            vx.x.toDouble(),
            vx.y.toDouble(),
            vy.x.toDouble(),
            vy.y.toDouble()
        )
    }

    override fun ContentDrawScope.draw() {
        drawContent()

        val globalRim = rimIntensityOverride ?: currentValueOf(LocalSpecularRimIntensity)
        val reducedTransparency = currentValueOf(LocalReducedTransparency)
        val layerMultiplier = if (isNested) 0.85f else 1.0f
        val accessibilityMultiplier = if (reducedTransparency) 0.5f else 1.0f
        val effectiveAlpha = (globalRim.coerceIn(0f, 1f) * layerMultiplier * accessibilityMultiplier)

        if (effectiveAlpha <= 0f) return
        if (size.width <= 0f || size.height <= 0f) return

        val dpr = density.toDouble().coerceAtLeast(1.0)
        val w = size.width / dpr
        val h = size.height / dpr
        if (w <= 0.0 || h <= 0.0) return

        val r = if (isCircular) {
            min(w, h) / 2.0
        } else {
            min(cornerRadius.value.toDouble(), min(w / 2.0, h / 2.0))
        }

        val m = linearMatrix
        val key = SpecularRimEngine.cacheKey(w, h, r, dpr, m)
        if (key != lastKey || cachedBitmap == null) {
            val raster = SpecularRimEngine.rasterRim(w, h, r, m, dpr)
            val androidBitmap = Bitmap.createBitmap(
                raster.pixels,
                raster.width,
                raster.height,
                Bitmap.Config.ARGB_8888
            )
            cachedBitmap = androidBitmap.asImageBitmap()
            lastKey = key
        }

        val bmp = cachedBitmap ?: return
        drawImage(
            image = bmp,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(bmp.width, bmp.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
            alpha = effectiveAlpha,
            filterQuality = FilterQuality.None
        )
    }

    override fun onDetach() {
        cachedBitmap = null
        lastKey = ""
        super.onDetach()
    }
}
