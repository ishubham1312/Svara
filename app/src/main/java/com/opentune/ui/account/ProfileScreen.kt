package com.opentune.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.UpdateCheck
import com.opentune.data.account.AccountStore
import com.opentune.data.history.History
import com.opentune.data.history.Wrapped
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.PageHeader
import com.opentune.ui.components.SongListItem
import com.opentune.ui.components.WithUpdateDot
import com.opentune.ui.home.rememberHomeDerived
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.AppShapes
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import java.util.concurrent.TimeUnit

private data class ProfileStats(val songs: Int, val minutes: Long, val artists: Int)

/**
 * Full profile page opened from the top user icon: account summary & switcher,
 * listening stats, Account settings, Settings button (opens all settings),
 * Replay/Wrapped shortcuts, and recent listening history.
 */
@Composable
fun ProfileScreen(
    contentPadding: PaddingValues,
    actions: SongActions,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    onOpenAccountSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReplay: () -> Unit,
    onOpenWrapped: () -> Unit,
) {
    val account by AccountStore.account.collectAsState()
    val accounts by AccountStore.accounts.collectAsState()
    val signedIn by AccountStore.signedIn.collectAsState()
    val records by History.records.collectAsState()
    val pendingUpdate by UpdateCheck.pending.collectAsState()
    val scheme = MaterialTheme.colorScheme

    val recentOrdered = rememberHomeDerived("profile:recent", records, initial = emptyList()) {
        records.sortedByDescending { it.playedAt }.distinctBy { it.videoId }.take(8)
    }
    val recentSongs = remember(recentOrdered) { recentOrdered.map { it.toSong() } }
    val stats = rememberHomeDerived("profile:stats", records, initial = ProfileStats(0, 0L, 0)) {
        val uniqueSongs = records.mapTo(HashSet()) { it.videoId }.size
        val uniqueArtists = records.mapNotNullTo(HashSet()) { Wrapped.mainArtist(it.artist).takeIf(String::isNotBlank) }.size
        val totalMins = TimeUnit.MILLISECONDS.toMinutes(records.sumOf { Wrapped.listenedMs(it) })
        ProfileStats(uniqueSongs, totalMins, uniqueArtists)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        item(key = "header") {
            PageHeader(
                com.opentune.ui.theme.tr("Profile"),
                onBack = onBack,
                actions = {
                    WithUpdateDot {
                        IconButton(onClick = onOpenSettings) {
                            Icon(ImageVector.vectorResource(AppIcons.Settings), "Settings")
                        }
                    }
                },
            )
        }

        // ---- Hero profile card + stats ----
        item(key = "profile-card") {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                shape = AppShapes.extraLarge,
                color = scheme.surfaceContainer,
                tonalElevation = 1.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, scheme.outlineVariant.copy(alpha = 0.28f), AppShapes.extraLarge)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val avatar = account?.thumbnailUrl
                        if (avatar != null) {
                            Artwork(avatar, Modifier.size(64.dp), CircleShape)
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFFC99EFF), Color(0xFF8C52E5)),
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    ImageVector.vectorResource(AppIcons.Person),
                                    null,
                                    Modifier.size(32.dp),
                                    tint = Color.White,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                account?.name?.takeIf { it.isNotBlank() } ?: if (signedIn) "Signed in" else "Svara Listener",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                account?.email?.takeIf { it.isNotBlank() }
                                    ?: if (signedIn) "YouTube Music connected" else "Local library & listening history",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!signedIn) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(scheme.primary)
                                    .clickable(onClick = onSignIn)
                                    .padding(horizontal = 16.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    "Sign in",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onPrimary,
                                )
                            }
                        }
                    }

                    // Account switcher when multiple saved accounts exist.
                    if (signedIn && accounts.size > 1) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.large)
                                .background(scheme.surfaceContainerHigh),
                        ) {
                            accounts.forEachIndexed { idx, acc ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = scheme.outlineVariant.copy(alpha = 0.25f),
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { if (!acc.active) AccountStore.switchTo(acc.id) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Artwork(acc.thumbnailUrl, Modifier.size(34.dp), CircleShape)
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            acc.name.ifBlank { "Account" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (acc.active) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (acc.email.isNotBlank()) {
                                            Text(
                                                acc.email,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (acc.active) {
                                        Icon(
                                            ImageVector.vectorResource(AppIcons.Check),
                                            "Active",
                                            Modifier.size(18.dp),
                                            tint = scheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Compact stats strip.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(AppShapes.large)
                            .background(scheme.surfaceContainerHigh)
                            .padding(vertical = 12.dp),
                    ) {
                        ProfileStat("${stats.songs}", "Songs", Modifier.weight(1f))
                        Box(Modifier.width(1.dp).fillMaxHeight().background(scheme.outlineVariant.copy(alpha = 0.3f)))
                        ProfileStat(
                            if (stats.minutes >= 60) "${stats.minutes / 60}h" else "${stats.minutes}m",
                            "Listened",
                            Modifier.weight(1f),
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(scheme.outlineVariant.copy(alpha = 0.3f)))
                        ProfileStat("${stats.artists}", "Artists", Modifier.weight(1f))
                    }
                }
            }
        }

        // ---- Account settings & All Settings ----
        item(key = "actions-label") {
            Text(
                "Account & settings",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 8.dp),
            )
        }
        item(key = "actions-card") {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = AppShapes.extraLarge,
                color = scheme.surfaceContainer,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    ProfileNavRow(
                        icon = ImageVector.vectorResource(AppIcons.Person),
                        title = "Account settings",
                        summary = if (signedIn) "Manage YouTube Music, Spotify & connected services" else "Sign in, Spotify, Music server & your devices",
                        onClick = onOpenAccountSettings,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp, end = 20.dp),
                        color = scheme.outlineVariant.copy(alpha = 0.25f),
                    )
                    ProfileNavRow(
                        icon = ImageVector.vectorResource(AppIcons.Settings),
                        title = "Settings",
                        summary = pendingUpdate?.let { "Svara ${it.version} available · open all settings" }
                            ?: "Audio, appearance, player, lyrics, updates & more",
                        badge = pendingUpdate?.let { "v${it.version}" },
                        showDot = pendingUpdate != null,
                        onClick = onOpenSettings,
                    )
                }
            }
        }

        // ---- Replay & Wrapped quick cards ----
        item(key = "recap-row") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileQuickCard(
                    icon = ImageVector.vectorResource(AppIcons.History),
                    title = "Replay",
                    subtitle = "Top stats & insights",
                    onClick = onOpenReplay,
                    modifier = Modifier.weight(1f),
                )
                ProfileQuickCard(
                    icon = ImageVector.vectorResource(AppIcons.AutoAwesome),
                    title = "Wrapped",
                    subtitle = "Your year in music",
                    onClick = onOpenWrapped,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- Recent Listening History ----
        item(key = "history-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Listening history",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (recentSongs.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onOpenHistory)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            "See all",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                        )
                    }
                }
            }
        }

        if (recentSongs.isEmpty()) {
            item(key = "history-empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = AppShapes.large,
                    color = scheme.surfaceContainer,
                ) {
                    Text(
                        "Songs you listen to will appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
        } else {
            items(recentSongs, key = { "hist:${it.videoId}" }) { song ->
                SongListItem(
                    song,
                    onClick = { actions.playSong(song, "Listening history") },
                    isCurrent = song.videoId == actions.currentVideoId,
                    isPlaying = actions.isPlaying,
                    onPlayNext = { actions.playNext(song) },
                    onAddToQueue = { actions.addToQueue(song) },
                )
            }
            item(key = "history-footer") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ProfileStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ProfileNavRow(
    icon: ImageVector,
    title: String,
    summary: String,
    badge: String? = null,
    showDot: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = scheme.primary)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (showDot) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(scheme.primary))
                }
            }
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = 0.16f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(badge, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = scheme.primary)
            }
        }
        Icon(
            ImageVector.vectorResource(AppIcons.KeyboardArrowRight),
            null,
            Modifier.size(20.dp),
            tint = scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileQuickCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.clip(AppShapes.large).clickable(onClick = onClick),
        shape = AppShapes.large,
        color = scheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.22f), AppShapes.large)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = scheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
