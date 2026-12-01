package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

enum class ProgressiveBlurEdge {
    TOP,
    BOTTOM
}

/**
 * Progressive Edge Blur (faithful Compose port of progressive-top-blur.md).
 *
 * Non-interactive edge layer (underneath floating capsules at zIndex=20, above scrollable content at zIndex=0):
 * - Supports both TOP (to bottom) and BOTTOM (to top) edges with identical blur density & mask ratios.
 * - On Android 12+ (API 31+) with transparency enabled: renders two masked blur passes
 *   (6dp over 25%->100% mask, and 22dp over 70% edge region 0%->100% mask) with 1.15x saturation.
 * - On older Android (e.g. Android 9 TVs) or when reduced transparency is active: falls back cleanly
 *   to the continuous dissolve gradient from backgroundColor (25%) to transparent.
 */
@Composable
fun ProgressiveTopBlur(
    sourceLayer: GraphicsLayer,
    height: Dp,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    edge: ProgressiveBlurEdge = ProgressiveBlurEdge.TOP
) {
    val reducedTransparency = LocalReducedTransparency.current
    val supportsBackdropRenderEffect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !reducedTransparency
    val isTop = edge == ProgressiveBlurEdge.TOP

    if (!supportsBackdropRenderEffect) {
        // Clean fallback gradient matching CSS @supports fallback & prefers-reduced-transparency
        val fallbackBrush = if (isTop) {
            if (reducedTransparency) {
                Brush.verticalGradient(
                    0.0f to backgroundColor,
                    0.25f to backgroundColor,
                    1.0f to Color.Transparent
                )
            } else {
                Brush.verticalGradient(
                    0.0f to backgroundColor,
                    0.25f to backgroundColor.copy(alpha = 0.88f),
                    0.65f to backgroundColor.copy(alpha = 0.36f),
                    1.0f to Color.Transparent
                )
            }
        } else {
            if (reducedTransparency) {
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.75f to backgroundColor,
                    1.0f to backgroundColor
                )
            } else {
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.35f to backgroundColor.copy(alpha = 0.36f),
                    0.75f to backgroundColor.copy(alpha = 0.88f),
                    1.0f to backgroundColor
                )
            }
        }

        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clearAndSetSemantics {}
                .background(fallbackBrush)
        )
        return
    }

    // Two masked blur passes (6dp and 22dp) matching progressive-top-blur.md
    val blurLayerLight = rememberGraphicsLayer()
    val blurLayerStrong = rememberGraphicsLayer()
    val saturateFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.15f) })

    val lightMaskBrush = if (isTop) {
        Brush.verticalGradient(
            0.0f to Color.Black,
            0.25f to Color.Black,
            1.0f to Color.Transparent
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.75f to Color.Black,
            1.0f to Color.Black
        )
    }

    val strongMaskBrush = if (isTop) {
        Brush.verticalGradient(
            0.0f to Color.Black,
            1.0f to Color.Transparent
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            1.0f to Color.Black
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clipToBounds()
            .clearAndSetSemantics {}
    ) {
        // Pass 1: 6dp blur over full edge height, mask solid 0%..25% -> transparent 100% (or mirrored to-top)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    val srcW = sourceLayer.size.width
                    val srcH = sourceLayer.size.height
                    val w = size.width.toInt()
                    val h = size.height.toInt()
                    if (srcW > 0 && srcH > 0 && w > 0 && h > 0) {
                        val r = 6.dp.toPx()
                        val offsetY = if (isTop) 0f else -(srcH - h).toFloat()
                        blurLayerLight.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                        blurLayerLight.colorFilter = saturateFilter
                        blurLayerLight.record(size = IntSize(w, h)) {
                            translate(top = offsetY) {
                                drawLayer(sourceLayer)
                            }
                        }
                        drawLayer(blurLayerLight)
                        drawRect(
                            brush = lightMaskBrush,
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
        )

        // Pass 2: 22dp blur bounded to 70% edge region, mask 0% -> transparent 100%
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.70f)
                .align(if (isTop) Alignment.TopCenter else Alignment.BottomCenter)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    val srcW = sourceLayer.size.width
                    val srcH = sourceLayer.size.height
                    val w = size.width.toInt()
                    val h = size.height.toInt()
                    if (srcW > 0 && srcH > 0 && w > 0 && h > 0) {
                        val r = 22.dp.toPx()
                        val offsetY = if (isTop) 0f else -(srcH - h).toFloat()
                        blurLayerStrong.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                        blurLayerStrong.colorFilter = saturateFilter
                        blurLayerStrong.record(size = IntSize(w, h)) {
                            translate(top = offsetY) {
                                drawLayer(sourceLayer)
                            }
                        }
                        drawLayer(blurLayerStrong)
                        drawRect(
                            brush = strongMaskBrush,
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
        )
    }
}
