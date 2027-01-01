package com.opentune.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/**
 * The Svara 5-bar waveform mark in the launcher icon's 108×108 coordinate space.
 * Mirrors `res/drawable/ic_launcher_foreground.xml` exactly so every surface
 * (splash animation, pull-to-refresh, recognize orb, share cards, stories)
 * renders the crisp Svara logo bars.
 */
internal const val MARK_VIEWPORT = 108f
internal const val MARK_LEFT = 30.3f
internal const val MARK_RIGHT = 77.7f
internal const val MARK_TOP = 32.0f
internal const val MARK_BOTTOM = 76.0f

internal val SVARA_BAR_TOP_COLOR = Color(0xFFC99EFF)
internal val SVARA_BAR_COLOR = Color(0xFFB17AF9)
internal val SVARA_BAR_BOTTOM_COLOR = Color(0xFF8C52E5)

internal data class SvaraBar(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val corner: Float,
)

/** Five symmetric capsule bars (short - medium - tall - medium - short). */
internal val SVARA_BARS: List<SvaraBar> = listOf(
    SvaraBar(x = 30.3f, y = 45.8f, width = 6.2f, height = 16.4f, corner = 3.1f),
    SvaraBar(x = 39.8f, y = 39.0f, width = 6.8f, height = 30.0f, corner = 3.4f),
    SvaraBar(x = 50.3f, y = 32.0f, width = 7.4f, height = 44.0f, corner = 3.7f),
    SvaraBar(x = 61.4f, y = 39.0f, width = 6.8f, height = 30.0f, corner = 3.4f),
    SvaraBar(x = 71.5f, y = 45.8f, width = 6.2f, height = 16.4f, corner = 3.1f),
)

/** The Svara 5-bar mark as a single [Path] in [MARK_VIEWPORT] units. */
internal fun markPath(): Path = Path().apply {
    for (bar in SVARA_BARS) {
        addRoundRect(
            RoundRect(
                left = bar.x,
                top = bar.y,
                right = bar.x + bar.width,
                bottom = bar.y + bar.height,
                cornerRadius = CornerRadius(bar.corner, bar.corner),
            ),
        )
    }
}
