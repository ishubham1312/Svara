package com.opentune.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.model.Song
import com.opentune.data.settings.AppSettings
import com.opentune.playback.karaoke.KaraokeEngine
import com.opentune.playback.karaoke.KaraokePhase
import com.opentune.playback.karaoke.KaraokeRenderManager
import com.opentune.playback.karaoke.SongKeyDetector
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.FloatingCard
import com.opentune.ui.components.SheetButton
import com.opentune.ui.components.SheetTone
import com.opentune.ui.components.rememberHaptics
import com.opentune.ui.theme.Text
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.roundToInt

private val SvaraViolet = Color(0xFFB17AF9)
private val SvaraVioletBright = Color(0xFFCFA8FF)
private val SvaraVioletDeep = Color(0xFF7B43D8)

private enum class KaraokeMode { ORIGINAL, INSTANT, AI_STUDIO }

/**
 * Clean, lightweight Svara Karaoke Studio sheet built with [FloatingCard].
 */
@Composable
fun KaraokeSheet(
    song: Song,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val ui by AppSettings.ui.collectAsState()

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

    val statusPill = when {
        stemActive && activeRender?.fromCache == true -> "AI STUDIO · CACHED"
        stemActive -> "AI STUDIO · LIVE"
        activeRender?.isWorking == true -> "PREPARING ${(activeRender.progressFraction * 100).toInt()}%"
        activeRender?.phase == KaraokePhase.ERROR -> "FALLBACK CUT"
        activeRender?.isReady == true && activeRender.fromCache -> "CACHED · INSTANT"
        activeRender?.isReady == true -> "AI READY"
        mode == KaraokeMode.INSTANT -> "INSTANT CUT · ${(vocalCut * 100).toInt()}%"
        else -> "ORIGINAL AUDIO"
    }

    val hasTweaks = vocalCut > 0.01f || karaokeEnabled || transpose != 0 || abs(speed - 1.0f) > 0.01f

    FloatingCard(
        onDismiss = onDismiss,
        title = "Karaoke Studio",
        icon = StageMicVector,
        subtitle = song.artist,
        contentPadding = PaddingValues(0.dp),
        expandable = true,
        fullFraction = 0.92f,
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
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Hero Stage Card: artwork + status badge + live Svara bars + 3-way mode picker
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                SvaraViolet.copy(alpha = if (mode != KaraokeMode.ORIGINAL) 0.22f else 0.10f),
                                scheme.surfaceContainerHigh,
                            ),
                        ),
                    )
                    .border(
                        1.dp,
                        if (mode != KaraokeMode.ORIGINAL) SvaraViolet.copy(alpha = 0.42f) else scheme.outlineVariant.copy(alpha = 0.35f),
                        RoundedCornerShape(22.dp),
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Artwork(
                        url = song.thumbnailUrl,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            song.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            stemActive || activeRender?.isReady == true && karaokeEnabled -> SvaraVioletBright
                                            activeRender?.isWorking == true -> Color(0xFFFFC857)
                                            mode == KaraokeMode.INSTANT -> SvaraViolet
                                            else -> scheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        },
                                    ),
                            )
                            Text(
                                statusPill,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp,
                                ),
                                color = if (mode != KaraokeMode.ORIGINAL || activeRender?.isWorking == true) {
                                    SvaraVioletBright
                                } else {
                                    scheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    SvaraMiniBars(
                        active = mode != KaraokeMode.ORIGINAL || activeRender?.isWorking == true,
                        animate = !ui.reduceAnimation && !ui.liteMode,
                        modifier = Modifier.size(width = 28.dp, height = 26.dp),
                    )
                }

                // Proper, prominent Karaoke ON/OFF toggle button
                val toggleBg by animateColorAsState(
                    targetValue = if (karaokeEnabled) scheme.surfaceContainerHighest else SvaraViolet,
                    animationSpec = tween(180),
                    label = "karaokeMasterBtnBg",
                )
                val toggleContent = if (karaokeEnabled) SvaraVioletBright else Color(0xFF140D21)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(toggleBg)
                        .border(
                            1.dp,
                            if (karaokeEnabled) SvaraViolet.copy(alpha = 0.65f) else Color.Transparent,
                            RoundedCornerShape(14.dp),
                        )
                        .clickable {
                            haptics.tick()
                            if (karaokeEnabled) {
                                KaraokeEngine.requestEnabled(false)
                            } else {
                                KaraokeEngine.requestEnabled(true)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    StageMicIcon(
                        contentDescription = null,
                        tint = toggleContent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (karaokeEnabled) "Karaoke ON · Tap to Turn OFF" else "Turn Karaoke ON",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = toggleContent,
                        maxLines = 1,
                    )
                }

                // Clean 3-way segmented mode control
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.surface.copy(alpha = 0.55f))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModeSegment(
                        label = "Original",
                        selected = mode == KaraokeMode.ORIGINAL,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.requestEnabled(false)
                            KaraokeEngine.setVocalCut(0f)
                        },
                    )
                    ModeSegment(
                        label = "Instant",
                        selected = mode == KaraokeMode.INSTANT,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.requestEnabled(false)
                            if (vocalCut < 0.1f) KaraokeEngine.setVocalCut(0.85f)
                        },
                    )
                    ModeSegment(
                        label = "AI Studio",
                        selected = mode == KaraokeMode.AI_STUDIO,
                        accented = true,
                        modifier = Modifier.weight(1.15f),
                        onClick = {
                            haptics.tick()
                            KaraokeEngine.requestEnabled(true)
                        },
                    )
                }

                // Separation progress bar inside the hero card when converting
                AnimatedVisibility(
                    visible = activeRender?.isWorking == true,
                    enter = fadeIn(tween(180)) + expandVertically(),
                    exit = fadeOut(tween(180)) + shrinkVertically(),
                ) {
                    val progress = activeRender?.progressFraction ?: 0f
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                activeRender?.message?.ifBlank { "Separating clean instrumental…" } ?: "Separating…",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${(progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = SvaraVioletBright,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(scheme.onSurface.copy(alpha = 0.12f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progress.coerceIn(0.03f, 1f))
                                    .clip(CircleShape)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(SvaraVioletDeep, SvaraViolet, SvaraVioletBright),
                                        ),
                                    ),
                            )
                        }
                    }
                }

                if (activeRender?.phase == KaraokePhase.ERROR) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.errorContainer.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            activeRender.error?.take(90) ?: "AI stem unavailable — using Instant Cut.",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(SvaraViolet)
                                .clickable {
                                    haptics.tick()
                                    KaraokeEngine.requestEnabled(true)
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                "Retry",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF140D21),
                            )
                        }
                    }
                }

                if (mode == KaraokeMode.AI_STUDIO && !stemActive && activeRender?.isWorking != true && activeRender?.phase != KaraokePhase.ERROR) {
                    Text(
                        "Clean neural separation preserves drums, bass, and cymbals without muffling.",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            // 2. Voice Cut Depth (for instant tuning before/without AI Studio)
            KaraokeSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        SectionIconBadge(Icons.Rounded.GraphicEq, active = vocalCut > 0.02f)
                        Column {
                            Text(
                                "Voice Cut Depth",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = scheme.onSurface,
                            )
                            Text(
                                if (stemActive) "Used when switching to Instant Cut" else "Fine-tune center vocal removal",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ValueChip(
                        text = "${(vocalCut * 100).toInt()}%",
                        active = vocalCut > 0.02f,
                    )
                }

                Slider(
                    value = vocalCut,
                    onValueChange = { KaraokeEngine.setVocalCut(it) },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = SvaraVioletBright,
                        activeTrackColor = SvaraViolet,
                        inactiveTrackColor = scheme.surfaceContainerHighest,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0f to "Off", 0.5f to "50%", 0.8f to "80%", 1.0f to "Max").forEach { (preset, label) ->
                        val selected = abs(vocalCut - preset) < 0.04f
                        QuickChip(
                            label = label,
                            selected = selected,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptics.tick()
                                KaraokeEngine.setVocalCut(preset)
                            },
                        )
                    }
                }
            }

            // 3. Key & Pitch Transpose Card
            KaraokeSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        SectionIconBadge(Icons.Rounded.MusicNote, active = transpose != 0)
                        Column {
                            Text(
                                "Key & Pitch",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = scheme.onSurface,
                            )
                            Text(
                                "Detected: ${keyInfo.fullScaleName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (transpose != 0) {
                            ResetMiniChip {
                                haptics.tick()
                                KaraokeEngine.requestTranspose(0)
                            }
                        }
                        ValueChip(
                            text = keyInfo.transposedKey(transpose),
                            active = transpose != 0,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.surfaceContainerHighest.copy(alpha = 0.7f))
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    StepperButton(Icons.Rounded.Remove, "Down 1 semitone") {
                        haptics.tick()
                        KaraokeEngine.requestTranspose(transpose - 1)
                    }
                    Text(
                        when {
                            transpose > 0 -> "+$transpose st"
                            transpose < 0 -> "$transpose st"
                            else -> "Original Pitch"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (transpose != 0) SvaraVioletBright else scheme.onSurface,
                    )
                    StepperButton(Icons.Rounded.Add, "Up 1 semitone") {
                        haptics.tick()
                        KaraokeEngine.requestTranspose(transpose + 1)
                    }
                }

                val semitones = remember { (-6..6).toList() }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = 3)
                LaunchedEffect(transpose) {
                    listState.animateScrollToItem(((transpose + 6) - 2).coerceIn(0, 12))
                }
                LazyRow(
                    state = listState,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(semitones) { offset ->
                        val note = keyInfo.transposedNoteOnly(offset)
                        val selected = transpose == offset
                        val isOrig = offset == 0
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    when {
                                        selected -> SvaraViolet
                                        isOrig -> scheme.surfaceContainerHighest
                                        else -> scheme.surface.copy(alpha = 0.45f)
                                    },
                                )
                                .border(
                                    1.dp,
                                    if (isOrig && !selected) SvaraViolet.copy(alpha = 0.45f) else Color.Transparent,
                                    RoundedCornerShape(11.dp),
                                )
                                .clickable {
                                    haptics.tick()
                                    KaraokeEngine.requestTranspose(offset)
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    note,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected || isOrig) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) Color(0xFF140D21) else scheme.onSurface,
                                )
                                Text(
                                    if (isOrig) "Orig" else "${if (offset > 0) "+" else ""}$offset",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = when {
                                        selected -> Color(0xFF140D21).copy(alpha = 0.78f)
                                        isOrig -> SvaraVioletBright
                                        else -> scheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 4. Tempo & Speed Card
            KaraokeSectionCard {
                val currentBpm = (keyInfo.baseBpm * speed).roundToInt()
                val tempoChanged = abs(speed - 1.0f) > 0.02f
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        SectionIconBadge(Icons.Rounded.Speed, active = tempoChanged)
                        Column {
                            Text(
                                "Tempo & Speed",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = scheme.onSurface,
                            )
                            Text(
                                "Original: ${keyInfo.baseBpm} BPM",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (tempoChanged) {
                            ResetMiniChip {
                                haptics.tick()
                                KaraokeEngine.requestSpeed(1.0f)
                            }
                        }
                        ValueChip(
                            text = "$currentBpm BPM",
                            active = tempoChanged,
                        )
                    }
                }

                Slider(
                    value = speed,
                    onValueChange = { KaraokeEngine.requestSpeed(it) },
                    valueRange = 0.6f..1.4f,
                    colors = SliderDefaults.colors(
                        thumbColor = SvaraVioletBright,
                        activeTrackColor = SvaraViolet,
                        inactiveTrackColor = scheme.surfaceContainerHighest,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f).forEach { sp ->
                        QuickChip(
                            label = if (sp == 1.0f) "1x" else "${sp}x",
                            selected = abs(speed - sp) < 0.02f,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptics.tick()
                                KaraokeEngine.requestSpeed(sp)
                            },
                        )
                    }
                }
            }

            // 5. Studio Preferences & Temp Cache Card
            KaraokeSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SectionIconBadge(Icons.Rounded.Tune, active = false)
                    Text(
                        "Studio Options",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(scheme.surfaceContainerHighest)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = SvaraVioletBright, modifier = Modifier.size(12.dp))
                        Text(
                            "$cachedCount/${KaraokeRenderManager.MAX_CACHED_SONGS} cached",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                PreferenceRow(
                    title = "Bass Protection",
                    subtitle = "Keeps kick drum and sub-bass full",
                    checked = reduceBassBleed,
                    onCheckedChange = { KaraokeEngine.setProtectLowEnd(it) },
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(scheme.outlineVariant.copy(alpha = 0.35f)),
                )

                PreferenceRow(
                    title = "Auto-prepare on Play",
                    subtitle = "Starts AI separation when a song plays",
                    checked = autoPrepare,
                    onCheckedChange = { KaraokeEngine.setAutoPrepareOnPlay(it) },
                )
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun KaraokeSectionCard(content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    accented: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = when {
            selected && accented -> SvaraViolet
            selected -> scheme.surfaceContainerHighest
            else -> Color.Transparent
        },
        animationSpec = tween(180),
        label = "modeSegBg",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = when {
                selected && accented -> Color(0xFF140D21)
                selected -> scheme.onSurface
                else -> scheme.onSurfaceVariant
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionIconBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) SvaraViolet.copy(alpha = 0.2f) else scheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) SvaraVioletBright else scheme.onSurfaceVariant,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun ValueChip(text: String, active: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) SvaraViolet.copy(alpha = 0.22f) else scheme.surfaceContainerHighest)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (active) SvaraVioletBright else scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResetMiniChip(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(scheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.RestartAlt,
            contentDescription = "Reset",
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun QuickChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) SvaraViolet else scheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (selected) Color(0xFF140D21) else scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val scale by animateFloatAsState(1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "stepBtn")
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = scheme.onSurface, modifier = Modifier.size(18.dp * scale))
    }
}

@Composable
private fun PreferenceRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF140D21),
                checkedTrackColor = SvaraViolet,
            ),
        )
    }
}

@Composable
private fun SvaraMiniBars(
    active: Boolean,
    animate: Boolean,
    modifier: Modifier = Modifier,
) {
    val phase = if (active && animate) {
        rememberInfiniteTransition(label = "svaraBars").animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        ).value
    } else 0f

    val baseRatios = remember { floatArrayOf(0.38f, 0.70f, 1.0f, 0.70f, 0.38f) }
    val color = if (active) SvaraViolet else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

    Canvas(modifier) {
        val count = baseRatios.size
        val gap = size.width * 0.08f
        val barW = (size.width - gap * (count - 1)) / count
        for (i in 0 until count) {
            val anim = if (active && animate) {
                0.72f + 0.28f * sin(phase + i * 0.9f)
            } else 1f
            val h = (size.height * baseRatios[i] * anim).coerceIn(barW, size.height)
            val left = i * (barW + gap)
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}
