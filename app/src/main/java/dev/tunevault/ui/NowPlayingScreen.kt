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
