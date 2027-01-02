package com.opentune.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.history.History
import com.opentune.data.history.PlayRecord
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.PageHeader
import com.opentune.ui.components.SongListItem
import com.opentune.ui.home.rememberHomeDerived
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.AppShapes
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import com.opentune.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class HistoryRange(val label: String) {
    ALL("All"),
    TODAY("Today"),
    THIS_WEEK("This week"),
    LAST_WEEK("Last week"),
    OLDER("Older"),
}

private enum class HistorySource(val label: String) {
    ALL("All sources"),
    DEVICE("This device"),
    ACCOUNT("Account"),
}

private data class HistoryItem(val record: PlayRecord, val playCount: Int)

private data class HistorySection(val key: String, val title: String, val items: List<HistoryItem>)

private fun startOfDay(cal: Calendar, ms: Long): Long {
    cal.timeInMillis = ms
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

private fun daysAgo(todayStartMs: Long, playedAtMs: Long, cal: Calendar): Int {
    val thatStart = startOfDay(cal, playedAtMs)
    return ((todayStartMs - thatStart) / DAY_MS).toInt()
}

private const val DAY_MS = 24L * 60 * 60 * 1000L

/**
 * Full listening history with search, time/source filters, optional most-played sorting,
 * and date-wise categorization (Today, Yesterday, weekday + date this week, Last week,
 * Earlier this month, and Month Year).
 */
@Composable
fun ListeningHistoryScreen(contentPadding: PaddingValues, actions: SongActions, onBack: () -> Unit) {
    val records by History.records.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var range by rememberSaveable { mutableStateOf(HistoryRange.ALL) }
    var source by rememberSaveable { mutableStateOf(HistorySource.ALL) }
    var sortMostPlayed by rememberSaveable { mutableStateOf(false) }

    val aggregated = rememberHomeDerived("history:agg", records, initial = null as List<HistoryItem>?) {
        val counts = HashMap<String, Int>(records.size)
        for (r in records) counts[r.videoId] = (counts[r.videoId] ?: 0) + 1
        records.sortedByDescending { it.playedAt }
            .distinctBy { it.videoId }
            .map { HistoryItem(it, counts[it.videoId] ?: 1) }
    }
    val hasAccountPlays = remember(records) { records.any { it.fromAccount } }

    val now = remember(records.size) { System.currentTimeMillis() }
    val cal = remember { Calendar.getInstance() }
    val todayStart = remember(now) { startOfDay(Calendar.getInstance(), now) }
    val thisMonthKey = remember(todayStart) {
        val c = Calendar.getInstance().apply { timeInMillis = todayStart }
        c.get(Calendar.YEAR) * 100 + c.get(Calendar.MONTH)
    }
    val weekDayFmt = remember { SimpleDateFormat("EEEE, d MMM", Locale.getDefault()) }
    val shortDayFmt = remember { SimpleDateFormat("EEE, d MMM", Locale.getDefault()) }
    val monthFmt = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }

    val q = query.trim().lowercase(Locale.getDefault())
    val filtered = remember(aggregated, q, range, source, sortMostPlayed, todayStart) {
        val list = aggregated.orEmpty().filter { item ->
            val r = item.record
            val matchesQuery = q.isEmpty() ||
                r.title.lowercase(Locale.getDefault()).contains(q) ||
                r.artist.lowercase(Locale.getDefault()).contains(q) ||
                r.albumName.orEmpty().lowercase(Locale.getDefault()).contains(q)
            val matchesSource = when (source) {
                HistorySource.ALL -> true
                HistorySource.DEVICE -> !r.fromAccount
                HistorySource.ACCOUNT -> r.fromAccount
            }
            val diffDays = daysAgo(todayStart, r.playedAt, Calendar.getInstance())
            val matchesRange = when (range) {
                HistoryRange.ALL -> true
                HistoryRange.TODAY -> diffDays <= 0
                HistoryRange.THIS_WEEK -> diffDays in 0..6
                HistoryRange.LAST_WEEK -> diffDays in 7..13
                HistoryRange.OLDER -> diffDays >= 14
            }
            matchesQuery && matchesSource && matchesRange
        }
        if (sortMostPlayed) {
            list.sortedWith(compareByDescending<HistoryItem> { it.playCount }.thenByDescending { it.record.playedAt })
        } else {
            list
        }
    }

    val sections = remember(filtered, sortMostPlayed, todayStart, thisMonthKey) {
        if (filtered.isEmpty()) return@remember emptyList()
        if (sortMostPlayed) {
            return@remember listOf(HistorySection("most-played", "Most played", filtered))
        }
        val map = LinkedHashMap<String, Pair<String, MutableList<HistoryItem>>>()
        val scratchCal = Calendar.getInstance()
        for (item in filtered) {
            val ms = item.record.playedAt
            val diff = daysAgo(todayStart, ms, scratchCal)
            scratchCal.timeInMillis = ms
            val monthKey = scratchCal.get(Calendar.YEAR) * 100 + scratchCal.get(Calendar.MONTH)
            val (key, title) = when {
                diff <= 0 -> "today" to "Today"
                diff == 1 -> "yesterday" to "Yesterday"
                diff in 2..6 -> "day-$diff" to weekDayFmt.format(Date(ms))
                diff in 7..13 -> "lastweek-$diff" to "Last week · ${shortDayFmt.format(Date(ms))}"
                monthKey == thisMonthKey -> "this-month" to "Earlier this month"
                else -> "month-$monthKey" to monthFmt.format(Date(ms))
            }
            val bucket = map.getOrPut(key) { title to mutableListOf() }
            bucket.second.add(item)
        }
        map.entries.map { (k, v) -> HistorySection(k, v.first, v.second) }
    }

    val filteredSongs = remember(filtered) { filtered.map { it.record.toSong() } }
    val hasActiveFilters = q.isNotEmpty() || range != HistoryRange.ALL || source != HistorySource.ALL || sortMostPlayed
    val scheme = MaterialTheme.colorScheme

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "header") {
            PageHeader(
                "Listening history",
                onBack = onBack,
                actions = {
                    if (filteredSongs.isNotEmpty()) {
                        IconButton(onClick = { actions.playAll(filteredSongs, 0, true, "Listening history") }) {
                            Icon(ImageVector.vectorResource(AppIcons.Shuffle), "Shuffle filtered history")
                        }
                        IconButton(onClick = { actions.playAll(filteredSongs, 0, false, "Listening history") }) {
                            Icon(ImageVector.vectorResource(AppIcons.PlayArrow), "Play filtered history")
                        }
                    }
                },
            )
        }

        // Search bar
        item(key = "search") {
            TextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search songs, artists, or albums") },
                leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Search), null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(ImageVector.vectorResource(AppIcons.Close), "Clear search")
                        }
                    }
                },
                shape = AppShapes.large,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = scheme.surfaceContainer,
                    unfocusedContainerColor = scheme.surfaceContainer,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        // Date range + sort + source filter chips
        item(key = "filters") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(HistoryRange.entries) { r ->
                    FilterChip(
                        selected = range == r,
                        onClick = { range = r },
                        label = { Text(r.label) },
                    )
                }
                item(key = "sort-most-played") {
                    FilterChip(
                        selected = sortMostPlayed,
                        onClick = { sortMostPlayed = !sortMostPlayed },
                        label = { Text("Most played") },
                    )
                }
                if (hasAccountPlays) {
                    items(HistorySource.entries.filter { it != HistorySource.ALL }) { src ->
                        FilterChip(
                            selected = source == src,
                            onClick = { source = if (source == src) HistorySource.ALL else src },
                            label = { Text(src.label) },
                        )
                    }
                }
            }
        }

        if (aggregated != null && aggregated.isEmpty()) {
            item(key = "empty") {
                Text(
                    "Your listening history will appear here.",
                    Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                )
            }
        } else if (aggregated != null && filtered.isEmpty()) {
            item(key = "no-match") {
                Column(
                    Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "No songs match your search or filters.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant,
                    )
                    if (hasActiveFilters) {
                        TextButton(onClick = {
                            query = ""
                            range = HistoryRange.ALL
                            source = HistorySource.ALL
                            sortMostPlayed = false
                        }) {
                            Text("Clear filters")
                        }
                    }
                }
            }
        } else {
            sections.forEach { section ->
                item(key = "sec:${section.key}", contentType = "section-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (section.items.size == 1) "1 song" else "${section.items.size} songs",
                            style = MaterialTheme.typography.labelSmall.tabular,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
                items(section.items, key = { "${section.key}:${it.record.videoId}" }) { item ->
                    val song = remember(item.record) { item.record.toSong() }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            SongListItem(
                                song,
                                onClick = { actions.playSong(song, "Listening history") },
                                isCurrent = song.videoId == actions.currentVideoId,
                                isPlaying = actions.isPlaying,
                                onPlayNext = { actions.playNext(song) },
                                onAddToQueue = { actions.addToQueue(song) },
                            )
                        }
                        if (sortMostPlayed && item.playCount > 1) {
                            Box(
                                modifier = Modifier
                                    .padding(end = 16.dp)
                                    .clip(CircleShape)
                                    .background(scheme.secondaryContainer)
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    "${item.playCount}×",
                                    style = MaterialTheme.typography.labelSmall.tabular,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }
            }
            item(key = "footer") { Spacer(Modifier.height(16.dp)) }
        }
    }
}
