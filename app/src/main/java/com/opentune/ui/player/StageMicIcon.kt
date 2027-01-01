package com.opentune.ui.player

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Outlined angled karaoke microphone with wavy cord, used across the Now Playing button,
 * Karaoke Studio header, and Turn Karaoke ON/OFF toggle button.
 */
val StageMicVector: ImageVector by lazy {
    val stroke = SolidColor(Color.White)
    ImageVector.Builder(
        name = "StageMic",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Round mic grille head (top-right, centered at 14.8, 7.5)
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(18.8f, 7.5f)
            arcTo(4.0f, 4.0f, 0f, isMoreThanHalf = true, isPositiveArc = false, 10.8f, 7.5f)
            arcTo(4.0f, 4.0f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.8f, 7.5f)
            close()
        }
        // Tapered angled handle connecting smoothly to the mic head
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(10.85f, 8.05f)
            lineTo(6.65f, 13.75f)
            lineTo(8.55f, 15.65f)
            lineTo(14.25f, 11.45f)
        }
        // Wavy S-curved cord trailing from the bottom of the handle
        path(
            stroke = stroke,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.45f, 14.95f)
            curveTo(5.15f, 17.15f, 5.25f, 19.35f, 7.5f, 19.6f)
            curveTo(9.35f, 19.8f, 9.75f, 18.25f, 11.65f, 18.7f)
            curveTo(12.95f, 19.0f, 13.55f, 19.95f, 14.15f, 20.6f)
        }
    }.build()
}

@Composable
fun StageMicIcon(
    contentDescription: String? = "Karaoke",
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Icon(
        imageVector = StageMicVector,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
    )
}
