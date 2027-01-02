package com.opentune.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.model.Song
import com.opentune.playback.karaoke.KaraokeEngine
import com.opentune.playback.karaoke.KaraokePhase
import com.opentune.playback.karaoke.KaraokeRenderManager
import com.opentune.playback.karaoke.SongKeyDetector
import com.opentune.ui.components.AppSwitch
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.FloatingCard
import com.opentune.ui.components.SheetButton
import com.opentune.ui.components.SheetTone
import com.opentune.ui.components.rememberHaptics
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.AppShapes
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import com.opentune.ui.theme.tabular
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class KaraokeMode(val label: String) {
    ORIGINAL("Original"),
    INSTANT("Instant cut"),
    AI_STUDIO("AI Studio"),
}

/**
 * Native Karaoke sheet matching the rest of Svara's player sheets (Remix, Sleep timer):
 * pure [MaterialTheme.colorScheme] tokens, [FloatingCard], [FilterChip], [Slider], and [AppSwitch].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KaraokeSheet(
    song: Song,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()

    val karaokeEnabled by KaraokeEngine.enabled.collectAsState()
    val vocalCut by KaraokeEngine.vocalCut.collectAsState()
    val stemActive by KaraokeEngine.stemActive.collectAsState()
    val reduceBassBleed by KaraokeEngine.reduceBassBleed.collectAsState()
    val autoPrepare by KaraokeEngine.autoPrepareOnPlay.collectAsState()
    val transpose by KaraokeEngine.transposeSemitones.collectAsState()
    val speed by KaraokeEngine.playbackSpeed.collectAsState()
    val renderState by KaraokeEngine.renderState.collectAsState()
    val cachedCount by KaraokeEngine.cachedCount.collectAsState()
    val liveKey by SongKeyDetector.currentKey.collectAsState()

    val activeRender = renderState.takeIf { it.trackId == song.videoId }
    val keyInfo = remember(song.videoId, liveKey) {
        SongKeyDetector.detect(song.videoId, song.title, song.artist)
    }
    val mode = when {
        karaokeEnabled -> KaraokeMode.AI_STUDIO
        vocalCut > 0.02f -> KaraokeMode.INSTANT
        else -> KaraokeMode.ORIGINAL
    }

    val statusText = when {
        stemActive && activeRender?.fromCache == true -> "AI Studio · Cached"
        stemActive -> "AI Studio · Live"
        activeRender?.isWorking == true -> "Preparing · ${(activeRender.progressFraction * 100).toInt()}%"
        activeRender?.phase == KaraokePhase.ERROR -> "Using Instant cut"
        activeRender?.isReady == true && activeRender.fromCache -> "AI ready · Cached"
        activeRender?.isReady == true -> "AI ready"
        mode == KaraokeMode.INSTANT -> "Instant cut · ${(vocalCut * 100).toInt()}%"
        else -> "Original audio"
    }

    val hasTweaks = vocalCut > 0.01f || karaokeEnabled || transpose != 0 || abs(speed - 1.0f) > 0.01f

    FloatingCard(
        onDismiss = onDismiss,
        title = "Karaoke",
        icon = StageMicVector,
        subtitle = statusText,
        contentPadding = PaddingValues(0.dp),
        expandable = true,
        fullFraction = 1f,
        fitContent = false,
        actions = {
            SheetButton(
                text = "Reset",
                onClick = {
                    haptics.tick()
                    KaraokeEngine.requestEnabled(false)
                    KaraokeEngine.setVocalCut(0f)
                    KaraokeEngine.requestTranspose(0)
                    KaraokeEngine.requestSpeed(1.0f)
                },
                modifier = Modifier.weight(1f),
                enabled = hasTweaks,
            )
            SheetButton(
                text = "Done",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                tone = SheetTone.Primary,
                closes = true,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Current track + quick AI Studio toggle, laid out like a native player row.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.large)
                    .background(scheme.surfaceContainer)
                    .clickable {
                        haptics.tick()
                        KaraokeEngine.requestEnabled(!karaokeEnabled)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Artwork(
                    url = song.thumbnailUrl,
                    modifier = Modifier.size(46.dp),
                    shape = AppShapes.medium,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AppSwitch(
                    checked = karaokeEnabled,
                    onChange = { on ->
                        haptics.tick()
                        KaraokeEngine.requestEnabled(on)
                    },
                )
            }

            // Mode picker — uses the same FilterChip row style as RemixSheet.
            Text("Mode", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KaraokeMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = {
                            haptics.tick()
                            when (m) {
                                KaraokeMode.ORIGINAL -> {
                                    KaraokeEngine.requestEnabled(false)
                                    KaraokeEngine.setVocalCut(0f)
                                }
                                KaraokeMode.INSTANT -> {
                                    KaraokeEngine.requestEnabled(false)
                                    if (vocalCut < 0.1f) KaraokeEngine.setVocalCut(0.85f)
                                }
                                KaraokeMode.AI_STUDIO -> {
                                    KaraokeEngine.requestEnabled(true)
                                }
                            }
                        },
                        label = { Text(m.label) },
                    )
                }
            }

            if (mode == KaraokeMode.AI_STUDIO && !stemActive && activeRender?.isWorking != true && activeRender?.phase != KaraokePhase.ERROR) {
                Text(
                    "Separates vocals on this device while keeping drums, bass, and instruments clear.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }

            // Inline progress bar while AI separation runs.
            AnimatedVisibility(
                visible = activeRender?.isWorking == true,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                val progress = activeRender?.progressFraction ?: 0f
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.medium)
                        .background(scheme.surfaceContainer)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            activeRender?.message?.ifBlank { "Separating instrumental…" } ?: "Separating instrumental…",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium.tabular,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    )
                }
            }

            // Error notice with retry action.
            if (activeRender?.phase == KaraokePhase.ERROR) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.medium)
                        .background(scheme.errorContainer)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        activeRender.error?.take(90) ?: "AI stem unavailable — using Instant cut.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = {
                        haptics.tick()
                        KaraokeEngine.requestEnabled(true)
                    }) {
                        Text("Retry", color = scheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.25f))

            // Voice cut depth slider + presets.
            KaraokeSliderHeader(
                title = "Voice cut",
                subtitle = if (stemActive) "Used when switching to Instant cut" else "Center vocal suppression",
                value = "${(vocalCut * 100).toInt()}%",
                active = vocalCut > 0.02f,
            )
            Slider(
                value = vocalCut,
                onValueChange = { KaraokeEngine.setVocalCut(it) },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0f to "Off", 0.5f to "50%", 0.8f to "80%", 1.0f to "Max").forEach { (preset, label) ->
                    FilterChip(
                        selected = abs(vocalCut - preset) < 0.04f,
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.setVocalCut(preset)
                        },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.25f))

            // Key & pitch transpose controls.
            KaraokeSliderHeader(
                title = "Key & pitch",
                subtitle = "Detected: ${keyInfo.fullScaleName}",
                value = keyInfo.transposedKey(transpose),
                active = transpose != 0,
                onReset = if (transpose != 0) {
                    {
                        haptics.tick()
                        KaraokeEngine.requestTranspose(0)
                    }
                } else null,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.large)
                    .background(scheme.surfaceContainer)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = {
                    haptics.tick()
                    KaraokeEngine.requestTranspose((transpose - 1).coerceAtLeast(-6))
                }) {
                    androidx.compose.material3.Icon(Icons.Rounded.Remove, contentDescription = "Down 1 semitone")
                }
                Text(
                    when {
                        transpose > 0 -> "+$transpose st"
                        transpose < 0 -> "$transpose st"
                        else -> "Original pitch"
                    },
                    style = MaterialTheme.typography.titleSmall.tabular,
                    fontWeight = FontWeight.SemiBold,
                    color = if (transpose != 0) scheme.primary else scheme.onSurface,
                )
                IconButton(onClick = {
                    haptics.tick()
                    KaraokeEngine.requestTranspose((transpose + 1).coerceAtMost(6))
                }) {
                    Icon(ImageVector.vectorResource(AppIcons.Add), contentDescription = "Up 1 semitone")
                }
            }
            val semitones = remember { (-6..6).toList() }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = 3)
            LaunchedEffect(transpose) {
                listState.animateScrollToItem(((transpose + 6) - 2).coerceIn(0, 12))
            }
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(semitones) { offset ->
                    val note = keyInfo.transposedNoteOnly(offset)
                    val label = if (offset == 0) "$note · Orig" else "$note ${if (offset > 0) "+" else ""}$offset"
                    FilterChip(
                        selected = transpose == offset,
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.requestTranspose(offset)
                        },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.25f))

            // Tempo & speed slider + presets.
            val currentBpm = (keyInfo.baseBpm * speed).roundToInt()
            val tempoChanged = abs(speed - 1.0f) > 0.02f
            KaraokeSliderHeader(
                title = "Tempo",
                subtitle = "Original: ${keyInfo.baseBpm} BPM",
                value = "$currentBpm BPM",
                active = tempoChanged,
                onReset = if (tempoChanged) {
                    {
                        haptics.tick()
                        KaraokeEngine.requestSpeed(1.0f)
                    }
                } else null,
            )
            Slider(
                value = speed,
                onValueChange = { KaraokeEngine.requestSpeed(it) },
                valueRange = 0.6f..1.4f,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f).forEach { sp ->
                    FilterChip(
                        selected = abs(speed - sp) < 0.02f,
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.requestSpeed(sp)
                        },
                        label = { Text(if (sp == 1.0f) "1×" else "${sp}×") },
                    )
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.25f))

            // Studio options matching Settings rows.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Options", style = MaterialTheme.typography.titleSmall)
                Text(
                    "$cachedCount/${KaraokeRenderManager.MAX_CACHED_SONGS} cached",
                    style = MaterialTheme.typography.labelSmall.tabular,
                    color = scheme.onSurfaceVariant,
                )
            }
            KaraokeToggleRow(
                title = "Bass protection",
                subtitle = "Keeps kick drum and sub-bass full",
                checked = reduceBassBleed,
                onChange = { KaraokeEngine.setProtectLowEnd(it) },
            )
            KaraokeToggleRow(
                title = "Auto-prepare on play",
                subtitle = "Starts AI separation when a song plays",
                checked = autoPrepare,
                onChange = { KaraokeEngine.setAutoPrepareOnPlay(it) },
            )

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun KaraokeSliderHeader(
    title: String,
    subtitle: String,
    value: String,
    active: Boolean,
    onReset: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onReset != null) {
                IconButton(onClick = onReset, modifier = Modifier.size(32.dp)) {
                    Icon(
                        ImageVector.vectorResource(AppIcons.RestartAlt),
                        contentDescription = "Reset $title",
                        modifier = Modifier.size(18.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                value,
                style = MaterialTheme.typography.labelLarge.tabular,
                fontWeight = FontWeight.SemiBold,
                color = if (active) scheme.primary else scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun KaraokeToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val haptics = rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.medium)
            .clickable {
                haptics.tick()
                onChange(!checked)
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        AppSwitch(
            checked = checked,
            onChange = {
                haptics.tick()
                onChange(it)
            },
        )
    }
}
