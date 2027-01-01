package com.opentune.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

/** Plays once per cold launch of the app, not each time the screen is rebuilt. */
object Opening {
    var played = false
}

/** Matches `@color/opening_field` so the system splash hands off seamlessly. */
val OPENING_FIELD = Color(0xFF07050C)

/**
 * Svara's opening animation: zero offscreen layers, zero bitmaps, pure GPU-batched
 * rounded bars matching the launcher icon.
 *
 * Phase 1 (~380 ms): the five purple Svara bars settle and breathe symmetrically like
 * a live equalizer with a soft violet glow behind them.
 * Phase 2 (~420 ms): the Svara bars smoothly zoom straight in (`1x -> 3.6x`) with a
 * subtle outward spread while fading into the live app rising underneath (`onDive`).
 */
@Composable
internal fun OpeningReveal(
    onDive: (Float) -> Unit,
    onDone: () -> Unit,
    @Suppress("UNUSED_PARAMETER") icon: com.opentune.ui.settings.AppIcon? = null,
) {
    val pulse = remember { Animatable(0f) }
    val zoom = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    val report by rememberUpdatedState(onDive)

    LaunchedEffect(Unit) {
        Opening.played = true
        runPhase(pulse, PULSE_MS, CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
        runPhase(zoom, ZOOM_MS, CubicBezierEasing(0.4f, 0f, 0.2f, 1f)) { z ->
            report(z)
        }
        report(1f)
        done()
    }

    Canvas(Modifier.fillMaxSize()) {
        val p = pulse.value
        val z = zoom.value

        // Backdrop fades smoothly across the zoom so the app reveals cleanly underneath.
        val fieldAlpha = 1f - smooth(0.18f, 0.96f, z)
        if (fieldAlpha > 0.002f) {
            drawRect(OPENING_FIELD, alpha = fieldAlpha)
        }

        // Start at the Android splash icon size (240dp / 108 units) and zoom smoothly in.
        val base = 240.dp.toPx() / MARK_VIEWPORT
        val zoomScale = 1f + 2.6f * (z * z * 0.55f + z * 0.45f)
        val s = base * (0.94f + 0.06f * p) * zoomScale
        val barsAlpha = 1f - smooth(0.22f, 0.88f, z)
        if (barsAlpha <= 0.002f) return@Canvas

        // Soft purple radial halo pulsing gently behind the bars.
        val glowRadius = 115.dp.toPx() * (0.92f + 0.14f * p + 0.85f * z)
        val glowAlpha = (0.28f * (0.5f + 0.5f * p)) * barsAlpha
        drawCircle(
            brush = Brush.radialGradient(
                0f to SVARA_BAR_COLOR.copy(alpha = glowAlpha),
                0.55f to SVARA_BAR_BOTTOM_COLOR.copy(alpha = glowAlpha * 0.35f),
                1f to Color.Transparent,
                center = center,
                radius = glowRadius,
            ),
            radius = glowRadius,
            center = center,
        )

        val spread = 1f + 0.55f * (z * z)
        val centerMark = MARK_VIEWPORT / 2f

        for (i in SVARA_BARS.indices) {
            val bar = SVARA_BARS[i]
            val distFromCenter = abs(i - 2) // 0, 1, 2
            // Staggered equalizer rise during phase 1; smooth taller flare during zoom-in.
            val phaseOffset = distFromCenter * 0.16f
            val wave = if (z < 0.01f) {
                val local = ((p - phaseOffset) / (1f - phaseOffset)).coerceIn(0f, 1f)
                0.42f + 0.58f * local + 0.14f * sin(local * Math.PI.toFloat())
            } else {
                1f + 0.25f * z * (1f - distFromCenter * 0.2f)
            }

            val barCenterX = centerMark + (bar.x + bar.width / 2f - centerMark) * spread
            val scaledW = bar.width * s
            val scaledH = bar.height * wave * s
            val left = center.x + (barCenterX - centerMark) * s - scaledW / 2f
            val top = center.y - scaledH / 2f
            val radius = (scaledW / 2f).coerceAtMost(scaledH / 2f)

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(SVARA_BAR_TOP_COLOR, SVARA_BAR_COLOR, SVARA_BAR_BOTTOM_COLOR),
                    startY = top,
                    endY = top + scaledH,
                ),
                topLeft = Offset(left, top),
                size = Size(scaledW, scaledH),
                cornerRadius = CornerRadius(radius, radius),
                alpha = barsAlpha,
            )
        }
    }
}

private suspend fun runPhase(
    target: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    ms: Int,
    easing: androidx.compose.animation.core.Easing,
    onProgress: (Float) -> Unit = {},
) {
    var progress = 0f
    var last = -1L
    while (progress < 1f) {
        val t = withFrameNanos { it }
        if (last >= 0L) {
            progress += (t - last).coerceAtMost(32_000_000L).toFloat() / (ms * 1_000_000f)
        }
        last = t
        val value = easing.transform(progress.coerceAtMost(1f))
        target.snapTo(value)
        onProgress(value)
    }
    target.snapTo(1f)
}

private fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private const val PULSE_MS = 380
private const val ZOOM_MS = 420
