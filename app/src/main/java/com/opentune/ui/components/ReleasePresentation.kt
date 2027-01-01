package com.opentune.ui.components

import com.opentune.ui.theme.AppShapes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import com.opentune.ui.theme.Text
import com.opentune.ui.theme.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opentune.R

/** Actual Svara adaptive app icon badge (obsidian-violet background + 5-bar waveform mark). */
@Composable
internal fun SvaraAppIconBadge(size: Dp = 44.dp, corner: Dp = 12.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
    ) {
        androidx.compose.foundation.Image(
            painter = painterResource(R.drawable.ic_launcher_background),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
        androidx.compose.foundation.Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "Svara",
            modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
    }
}

/** Original, theme-aware Svara release hero card; compact so release notes show immediately. */
@Composable
internal fun ReleaseHero(version: String, status: String) {
    val shape = AppShapes.extraLarge
    val accent = Color(0xFFC99EFF)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF281B45), Color(0xFF140F24), Color(0xFF0A0812)),
                ),
            )
            .border(1.dp, accent.copy(alpha = 0.24f), shape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SvaraAppIconBadge(size = 46.dp, corner = 13.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("SVARA UPDATE", style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Bold)
                Text(
                    "v$version",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.78f))
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val available = size.width
            val heights = listOf(.22f, .36f, .54f, .38f, .7f, .92f, .56f, 1f, .74f, .46f, .8f, .58f, .38f, .64f, .28f, .46f, .24f, .34f)
            heights.forEachIndexed { i, h ->
                val x = 3.dp.toPx() + available * i / heights.size
                drawLine(
                    Brush.verticalGradient(listOf(accent.copy(alpha = 0.45f + h * 0.45f), Color(0xFF8C52E5).copy(alpha = 0.35f + h * 0.45f))),
                    Offset(x, size.height * (1 - h) / 2),
                    Offset(x, size.height * (1 + h) / 2),
                    strokeWidth = 3.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** Strips any Asset/Assets section (and raw SHA-256 / APK lines) from GitHub release notes. */
internal fun cleanReleaseNotes(text: String): List<String> {
    val out = mutableListOf<String>()
    var skippingSection = false
    for (raw in text.trim().lines()) {
        val line = raw.trim()
        if (line.isBlank()) continue
        if (line.startsWith('#')) {
            val heading = line.trimStart('#').trim().lowercase()
            skippingSection = heading == "asset" || heading == "assets" || heading == "checksums" || heading == "sha-256"
            if (skippingSection) continue
        }
        if (skippingSection) continue
        if (line.contains("SHA-256:", ignoreCase = true) || line.contains(".apk", ignoreCase = true) && line.contains("bytes", ignoreCase = true)) {
            continue
        }
        out += line
    }
    return out
}

/** Release text keeps its headings and bullets without showing raw asset/hash metadata. */
@Composable
internal fun ReleaseNotes(text: String) {
    val lines = remember(text) { cleanReleaseNotes(text) }
    Column(
        Modifier.fillMaxWidth().clip(AppShapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f), AppShapes.large)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("In this update", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        if (lines.isEmpty()) Text("Bug fixes and improvements.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        lines.forEach { line ->
            val isHeading = line.startsWith('#')
            val bullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")
            val content = line.trimStart('#').trim().let { if (bullet) it.drop(2) else it }.replace("**", "").replace("`", "")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bullet) Text("•", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(
                    content,
                    style = if (isHeading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                    color = if (isHeading) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).then(if (isHeading) Modifier.semantics { heading() } else Modifier),
                )
            }
        }
    }
}
