@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.tunevault.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import dev.tunevault.data.Lyrics
import dev.tunevault.data.LyricsRepository
import dev.tunevault.data.Song
import dev.tunevault.data.albumKey
import dev.tunevault.playback.PlayerUiState
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val White70 = Color.White.copy(alpha = 0.7f)
private val White62 = Color.White.copy(alpha = 0.62f)

/** The sheet's background: the album's colours washed over a deep tone. Text on it is always white. */
private fun Modifier.wash(seed: String): Modifier = drawBehind {
    val h = seedHue(seed)
    drawRect(Color.hsl(h, 0.45f, 0.13f))
    fun blob(cx: Float, cy: Float, hue: Float, l: Float, a: Float, r: Float) {
        val c = Offset(size.width * cx, size.height * cy)
        drawRect(Brush.radialGradient(listOf(Color.hsl(hue % 360f, 0.75f, l).copy(alpha = a), Color.Transparent), c, size.maxDimension * r))
    }
    blob(0.15f, 0.08f, h + 25f, 0.62f, 0.55f, 0.55f)
    blob(0.95f, 0.30f, h + 330f, 0.55f, 0.45f, 0.45f)
    blob(0.50f, 1.00f, h + 250f, 0.42f, 0.55f, 0.60f)
}

@Composable
fun NowPlayingScreen() {
    val app = rememberApp()
    val nav = LocalNav.current
    val state by app.player.state.collectAsStateWithLifecycle()
    val songMap by app.library.songMap.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val song = state.currentId?.let { songMap[it] }
    val liked = state.currentId != null && state.currentId in user.liked
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }

    if (state.currentId == null) {
        Box(Modifier.fillMaxSize().background(Tv.bg), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Nothing playing", color = Tv.secondary)
                TextButton(onClick = { nav.popBackStack() }) { Text("Close") }
            }
        }
        return
    }
    val seed = state.album.ifBlank { state.title }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // The screen we came from, pushed back and dimmed: shows where the sheet will return to.
        Box(
            Modifier.statusBarsPadding().padding(start = 14.dp, end = 14.dp, top = 2.dp).fillMaxWidth().height(80.dp)
                .clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C1C1E).copy(alpha = 0.6f))
        )
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(top = 14.dp)
                .clip(RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp)).wash(seed)
                .navigationBarsPadding().padding(horizontal = 28.dp),
        ) {
            // Grabber: tap (or press back) to lower the sheet.
            Box(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).size(width = 44.dp, height = 22.dp)
                    .clickable { nav.popBackStack() },
                contentAlignment = Alignment.TopCenter,
            ) { Box(Modifier.size(width = 40.dp, height = 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.4f))) }

            if (showLyrics) {
                LyricsLayout(song, state, liked, onLike = { state.currentId?.let(app.library::toggleLike) }, onHide = { showLyrics = false }, onQueue = { showQueue = true })
            } else {
                PlayerLayout(song, state, liked, seed,
                    onLike = { state.currentId?.let(app.library::toggleLike) },
                    onArtist = { nav.navigate(Routes.artist(state.artist)) },
                    onAlbum = { song?.let { nav.navigate(Routes.album(it.albumKey)) } },
                    onLyrics = { showLyrics = true }, onQueue = { showQueue = true }, onSleep = { showSleep = true })
            }
        }
    }

    if (showQueue) QueueSheet(state, onDismiss = { showQueue = false })
    if (showSleep) SleepSheet(onDismiss = { showSleep = false })
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.PlayerLayout(
    song: Song?, state: PlayerUiState, liked: Boolean, seed: String,
    onLike: () -> Unit, onArtist: () -> Unit, onAlbum: () -> Unit, onLyrics: () -> Unit, onQueue: () -> Unit, onSleep: () -> Unit,
) {
    val app = rememberApp()
    val sleep by app.playback.sleep.collectAsStateWithLifecycle()
    Spacer(Modifier.weight(0.5f))
    Artwork(
        path = song?.artPath, seed = seed,
        modifier = Modifier.fillMaxWidth().aspectRatio(1f).shadow(30.dp, RoundedCornerShape(14.dp), spotColor = Color.Black).clickable(onClick = onAlbum),
        shape = RoundedCornerShape(14.dp),
        data = if (song?.artPath == null) state.artData else null,
    )
    Spacer(Modifier.weight(0.6f))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(state.title, color = Color.White, style = MaterialTheme.typography.headlineSmall, maxLines = 1, modifier = Modifier.basicMarquee())
            Text(
                state.artist, color = White70, fontSize = 20.sp, lineHeight = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = onArtist),
            )
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        if (song != null) RoundGlyph(Icons.Filled.Share, "Share") { dev.tunevault.ui.Share.send(ctx, song, dev.tunevault.ui.Share.nowSec(ctx, song)) }
        Spacer(Modifier.width(10.dp))
        RoundGlyph(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (liked) "Unlike" else "Like", onLike)
    }
    Spacer(Modifier.height(24.dp))
    ScrubBar(state) { app.player.seekTo(it) }
    Spacer(Modifier.height(18.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        BigGlyph(Icons.Filled.SkipPrevious, "Previous", 44.dp) { app.player.previous() }
        Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            if (state.isBuffering) CircularProgressIndicator(Modifier.size(40.dp), color = Color.White, strokeWidth = 3.dp)
            else BigGlyph(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play", 60.dp) { app.player.togglePlay() }
        }
        BigGlyph(Icons.Filled.SkipNext, "Next", 44.dp) { app.player.next() }
    }
    state.error?.let { Text(it, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
    Spacer(Modifier.weight(0.5f))
    Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalArrangement = Arrangement.SpaceAround) {
        ToggleGlyph(Icons.Filled.Shuffle, if (state.shuffle) "Shuffle on" else "Shuffle off", state.shuffle) { app.player.toggleShuffle() }
        ToggleGlyph(Icons.Filled.Lyrics, "Lyrics", false, onLyrics)
        ToggleGlyph(Icons.AutoMirrored.Filled.QueueMusic, "Up Next", false, onQueue)
        ToggleGlyph(Icons.Filled.Bedtime, if (sleep.active) "Sleep timer on" else "Sleep timer", sleep.active, onSleep)
        ToggleGlyph(
            if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            when (state.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeat one"; Player.REPEAT_MODE_ALL -> "Repeat all"; else -> "Repeat off" },
            state.repeatMode != Player.REPEAT_MODE_OFF,
        ) { app.player.cycleRepeat() }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.LyricsLayout(
    song: Song?, state: PlayerUiState, liked: Boolean, onLike: () -> Unit, onHide: () -> Unit, onQueue: () -> Unit,
) {
    val app = rememberApp()
    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(song?.artPath, state.album.ifBlank { state.title }, Modifier.size(52.dp), RoundedCornerShape(8.dp),
            data = if (song?.artPath == null) state.artData else null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(state.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state.artist, color = White70, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundGlyph(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (liked) "Unlike" else "Like", onLike)
    }
    LyricsBody(song, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp))
    ScrubBar(state, slim = true) { app.player.seekTo(it) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        ToggleGlyph(Icons.Filled.Lyrics, "Hide lyrics", true, onHide)
        Spacer(Modifier.weight(1f))
        BigGlyph(Icons.Filled.SkipPrevious, "Previous", 32.dp) { app.player.previous() }
        Spacer(Modifier.width(18.dp))
        BigGlyph(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play", 44.dp) { app.player.togglePlay() }
        Spacer(Modifier.width(18.dp))
        BigGlyph(Icons.Filled.SkipNext, "Next", 32.dp) { app.player.next() }
        Spacer(Modifier.weight(1f))
        ToggleGlyph(Icons.AutoMirrored.Filled.QueueMusic, "Up Next", false, onQueue)
    }
}

/** Large left-aligned lyrics. Synced lines follow the music: current line bright, others quieter; tap a line to jump. */
@Composable
private fun LyricsBody(song: Song?, modifier: Modifier) {
    val app = rememberApp()
    val ctx = LocalContext.current
    val user by app.library.user.collectAsStateWithLifecycle()
    var lyrics by remember(song?.id) { mutableStateOf<Lyrics?>(null) }
    var loading by remember(song?.id) { mutableStateOf(true) }
    LaunchedEffect(song?.id, user.onlineLyrics) {
        loading = true
        lyrics = song?.let { LyricsRepository.load(ctx, it, user.onlineLyrics) }
        loading = false
    }
    val big = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
    Box(modifier) {
        val l = lyrics
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), color = Color.White)
            l == null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No lyrics for this song", color = Color.White, style = MaterialTheme.typography.titleMedium)
                if (!user.onlineLyrics) {
                    Text(
                        "You can look them up online. This sends the song's title and artist to LRCLIB, a free lyrics service.",
                        color = White62, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(onClick = { LyricsRepository.clearMisses(); app.library.setOnlineLyrics(true) }) { Text("Look up online", color = Color.White) }
                }
            }
            l.synced -> {
                val list = rememberLazyListState()
                var pos by remember { mutableLongStateOf(0L) }
                LaunchedEffect(l) { while (true) { pos = app.player.positionNow() + ((song?.leadSec ?: 0.0) * 1000).toLong(); delay(200) } } // lyric times count from the file's start
                val current = l.lines.indexOfLast { it.timeMs <= pos + 150 }
                LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 1).coerceAtLeast(0)) }
                LazyColumn(state = list, contentPadding = PaddingValues(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(l.lines) { i, line ->
                        Text(
                            line.text.ifBlank { "♪" }, style = big,
                            color = when { i == current -> Color.White; i < current -> Color.White.copy(alpha = 0.34f); else -> Color.White.copy(alpha = 0.5f) },
                            modifier = Modifier.fillMaxWidth().clickable { app.player.seekTo((line.timeMs - ((song?.leadSec ?: 0.0) * 1000).toLong()).coerceAtLeast(0)) },
                        )
                    }
                    item { Text(l.source, color = White62, style = MaterialTheme.typography.labelSmall) }
                }
            }
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 20.dp)) {
                Text(l.plain, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(lineHeight = 28.sp))
                Text(l.source, color = White62, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 16.dp))
            }
        }
    }
}

/** Thin progress bar you can tap or drag; it thickens while held, like pressing on a real control. */
@Composable
private fun ScrubBar(state: PlayerUiState, slim: Boolean = false, onSeek: (Long) -> Unit) {
    val duration = state.durationMs.coerceAtLeast(1)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val thickness by animateDpAsState(if (dragging != null) 12.dp else if (slim) 5.dp else 7.dp, label = "scrub")
    Column {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(28.dp)
                .pointerInput(duration) {
                    detectTapGestures { o -> onSeek(((o.x / size.width).coerceIn(0f, 1f) * duration).toLong()) }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null },
                        onDragCancel = { dragging = null },
                    ) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(thickness).clip(CircleShape).background(Color.White.copy(alpha = 0.24f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Color.White.copy(alpha = 0.9f)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime((fraction * duration).toLong()), color = White62, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.weight(1f))
            Text(if (state.durationMs > 0) "−" + formatTime(state.durationMs - (fraction * duration).toLong()) else "--:--", color = White62, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun BigGlyph(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(size + 20.dp)) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(size))
    }
}

@Composable
private fun RoundGlyph(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ToggleGlyph(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (on) Color.White.copy(alpha = 0.88f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = if (on) Color(0xFF1A1A1A) else White70, modifier = Modifier.size(24.dp)) }
    }
}

@Composable
private fun QueueSheet(state: PlayerUiState, onDismiss: () -> Unit) {
    val app = rememberApp()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Tv.grouped,
    ) {
        // Local copy so dragging feels instant; the player catches up right after.
        var queue by remember(state.upNext) { mutableStateOf(state.upNext) }
        val list = rememberLazyListState()
        val canReorder = !state.shuffle
        val reorder = rememberReorderableLazyListState(list) { from, to ->
            val f = queue.indexOfFirst { "${it.index}:${it.mediaId}" == from.key }
            val t = queue.indexOfFirst { "${it.index}:${it.mediaId}" == to.key }
            if (f < 0 || t < 0) return@rememberReorderableLazyListState
            app.player.moveInQueue(queue[f].index, queue[t].index)
            queue = queue.toMutableList().apply { add(t, removeAt(f)) }
        }
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
            item(key = "head") {
                Text("Playing Next", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, bottom = 4.dp))
                Text(
                    when { queue.isEmpty() -> "Nothing queued"; canReorder -> "Drag to reorder"; else -> "Turn shuffle off to reorder" },
                    style = MaterialTheme.typography.bodySmall, color = Tv.secondary, modifier = Modifier.padding(start = 20.dp, bottom = 12.dp),
                )
            }
            items(queue, key = { "${it.index}:${it.mediaId}" }) { q ->
                ReorderableItem(reorder, key = "${q.index}:${q.mediaId}", enabled = canReorder) { dragging ->
                    Row(
                        Modifier.fillMaxWidth().background(if (dragging) Tv.elevated else Tv.grouped)
                            .clickable { app.player.jumpTo(q.index) }.padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            Text(q.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Tv.secondary)
                        }
                        IconButton(onClick = { app.player.removeFromQueue(q.index) }) { Icon(Icons.Filled.Close, "Remove from queue", tint = Tv.secondary) }
                        if (canReorder) {
                            IconButton(onClick = {}, modifier = Modifier.draggableHandle()) { Icon(Icons.Filled.DragHandle, "Drag to reorder", tint = Tv.secondary) }
                        }
                    }
                }
            }
        }
    }
}

/** Sleep timer: pause after a while, or when this song ends. The last 10 seconds fade out. */
@Composable
private fun SleepSheet(onDismiss: () -> Unit) {
    val app = rememberApp()
    val sleep by app.playback.sleep.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleep) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tv.grouped) {
        Column(Modifier.padding(bottom = 28.dp)) {
            Text("Sleep Timer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp))
            Text(
                when {
                    sleep.endOfSong -> "Pauses when this song ends"
                    sleep.untilMs > 0 -> "Pauses in " + formatTime((sleep.untilMs - now).coerceAtLeast(0))
                    else -> "Music fades out and pauses"
                },
                style = MaterialTheme.typography.bodySmall, color = Tv.secondary, modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 10.dp),
            )
            @Composable
            fun option(label: String, selected: Boolean, onClick: () -> Unit) {
                Row(
                    Modifier.fillMaxWidth().clickable { onClick(); onDismiss() }.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (selected) Icon(Icons.Filled.Check, null, tint = Tv.accent)
                }
            }
            listOf(15, 30, 45, 60).forEach { m -> option("$m minutes", false) { app.playback.sleepIn(m) } }
            option("End of this song", sleep.endOfSong) { app.playback.sleepAtEndOfSong() }
            if (sleep.active) option("Turn off timer", false) { app.playback.cancelSleep() }
        }
    }
}
