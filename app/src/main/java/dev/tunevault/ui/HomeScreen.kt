@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.tunevault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tunevault.data.SourceKind
import dev.tunevault.data.SyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen() {
    val app = rememberApp()
    val nav = LocalNav.current
    val cfg by app.settings.config.collectAsStateWithLifecycle()
    val songs by app.library.songs.collectAsStateWithLifecycle()
    val songMap by app.library.songMap.collectAsStateWithLifecycle()
    val albums by app.library.albums.collectAsStateWithLifecycle()
    val artists by app.library.artists.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val sync by app.library.sync.collectAsStateWithLifecycle()
    val mixes by app.library.mixes.collectAsStateWithLifecycle()

    val today = remember { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()) }
    val recent = remember(user.recent, songMap) { user.recent.mapNotNull { songMap[it] } }
    val newest = remember(songs) { songs.newestFirst().take(20) }
    val top = remember(songs, user.plays) { songs.mostPlayed(user.plays).take(20) }

    PullToRefreshBox(isRefreshing = sync is SyncState.Loading, onRefresh = app.library::refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
            item {
                LargeTitle("Listen Now", eyebrow = today) {
                    Box(
                        Modifier.padding(bottom = 4.dp).size(40.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF1ED45E), Color(0xFF0E7A6B))))
                            .clickable { nav.navigate(Routes.SETTINGS) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White, modifier = Modifier.size(22.dp)) }
                }
            }

            when {
                !cfg.isConfigured -> item {
                    InfoCard("Connect your music", "Connect Cove to your music to see your songs here.", "Set up" to { nav.navigate(Routes.SETTINGS) })
                }
                sync is SyncState.Error && songs.isEmpty() -> item {
                    InfoCard("Couldn't load your library", (sync as SyncState.Error).message, "Try again" to app.library::refresh)
                }
                songs.isEmpty() && sync !is SyncState.Loading -> item {
                    InfoCard(
                        "No songs yet",
                        "No songs found on ${cfg.label}" +
                            (if (cfg.kind == SourceKind.GITHUB && cfg.folder.isNotBlank()) "/${cfg.folder}" else "") +
                            ". Upload some music, then pull down to refresh.",
                        "Settings" to { nav.navigate(Routes.SETTINGS) },
                    )
                }
            }

            if (songs.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(Icons.Filled.Shuffle, "Shuffle All", Modifier.weight(1f)) { app.player.play(songs, shuffle = true) }
                        PillButton(Icons.Filled.Favorite, "Liked Songs", Modifier.weight(1f)) { nav.navigate(Routes.LIKED) }
                    }
                }

                if (mixes.isNotEmpty()) {
                    item { SectionHeader("Top Picks for You") }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(mixes, key = { "m" + it.id }) { m ->
                                TopPickCard(m.title, m.subtitle, m.artPath) { nav.navigate(Routes.mix(m.id)) }
                            }
                        }
                    }
                }

                if (recent.isNotEmpty()) {
                    item { SectionHeader("Recently Played") }
                    item {
                        TileRow(recent.take(20).map { s -> TileData(s.id, s.title, s.artist, s.artPath, s.album) { app.player.play(recent, recent.indexOf(s)) } })
                    }
                }

                item { SectionHeader("Recently Added") { nav.navigate(Routes.RECENTLY_ADDED) } }
                item { TileRow(newest.map { s -> TileData(s.id, s.title, s.artist, s.artPath, s.album) { app.player.play(newest, newest.indexOf(s)) } }) }

                if (top.isNotEmpty()) {
                    item { SectionHeader("Most Played") { nav.navigate(Routes.MOST_PLAYED) } }
                    item {
                        TileRow(top.map { s -> TileData(s.id, s.title, "${user.plays[s.id] ?: 0} plays · ${s.artist}", s.artPath, s.album) { app.player.play(top, top.indexOf(s)) } })
                    }
                }

                item { SectionHeader("Albums") { nav.navigate(Routes.librarySection("albums")) } }
                item { TileRow(albums.take(30).map { a -> TileData(a.key, a.title, a.artist, a.artPath, a.title) { nav.navigate(Routes.album(a.key)) } }) }

                item { SectionHeader("Artists") { nav.navigate(Routes.librarySection("artists")) } }
                item {
                    TileRow(artists.take(30).map { a -> TileData(a.name, a.name, null, a.artPath, a.name) { nav.navigate(Routes.artist(a.name)) } }, size = 128.dp, circle = true)
                }

                item {
                    Text(
                        "${songs.size} songs · ${albums.size} albums · pull down to refresh",
                        style = MaterialTheme.typography.bodySmall, color = Tv.secondary,
                        modifier = Modifier.padding(start = 20.dp, top = 28.dp),
                    )
                }
            }
        }
    }
}

/** A tall mix card: artwork on top, a caption strip tinted from the artwork's colours. */
@Composable
private fun TopPickCard(title: String, subtitle: String, artPath: String?, onClick: () -> Unit) {
    Column(Modifier.width(254.dp).clip(RoundedCornerShape(16.dp)).background(seedTone(title)).clickable(onClick = onClick)) {
        Box {
            Artwork(artPath, title, Modifier.fillMaxWidth().height(254.dp), RoundedCornerShape(0.dp))
            Text(
                title.uppercase(), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
            )
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

data class TileData(val key: String, val title: String, val subtitle: String?, val artPath: String?, val seed: String, val onClick: () -> Unit)

@Composable
fun TileRow(tiles: List<TileData>, size: Dp = 160.dp, circle: Boolean = false) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tiles, key = { it.key }) { t ->
            Column(
                Modifier.width(size).clip(RoundedCornerShape(10.dp)).clickable(onClick = t.onClick),
                horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Artwork(t.artPath, t.seed, Modifier.size(size), if (circle) CircleShape else RoundedCornerShape(10.dp))
                Spacer(Modifier.height(8.dp))
                Text(t.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.subtitle != null) {
                    Text(t.subtitle, style = MaterialTheme.typography.bodySmall, color = Tv.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Grey rounded button with an accent icon (Shuffle All, Liked Songs, Play, Shuffle). */
@Composable
fun PillButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(Tv.grouped).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = Tv.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Tv.accent, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun InfoCard(title: String, body: String, action: Pair<String, () -> Unit>? = null) {
    Surface(color = Tv.grouped, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = Tv.secondary)
            if (action != null) {
                Spacer(Modifier.height(16.dp))
                Button(onClick = action.second) { Text(action.first) }
            }
        }
    }
}

@Composable
fun PlayButtons(onPlay: () -> Unit, onShuffle: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(Icons.Filled.PlayArrow, "Play", Modifier.weight(1f), onPlay)
        PillButton(Icons.Filled.Shuffle, "Shuffle", Modifier.weight(1f), onShuffle)
    }
}
