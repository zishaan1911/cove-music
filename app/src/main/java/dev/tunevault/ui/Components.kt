@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.tunevault.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import dev.tunevault.data.Recommender
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.tunevault.TuneVaultApp
import dev.tunevault.app
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.FileDownloadOff
import dev.tunevault.data.MusicSource
import dev.tunevault.data.Song
import dev.tunevault.data.albumKey
import dev.tunevault.playback.DownloadStatus

val LocalNav = staticCompositionLocalOf<NavHostController> { error("No NavController") }

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val NOW_PLAYING = "now_playing"
    const val ONBOARDING = "onboarding"
    const val STATS = "stats"
    const val EQUALIZER = "equalizer"
    const val LIBRARY_SECTION = "library/{section}"
    fun librarySection(section: String) = "library/$section"
    const val COLLECTION = "collection/{type}/{key}"
    fun album(key: String) = "collection/album/${Uri.encode(key)}"
    fun artist(name: String) = "collection/artist/${Uri.encode(name)}"
    fun playlist(id: String) = "collection/playlist/${Uri.encode(id)}"
    fun mix(id: String) = "collection/mix/${Uri.encode(id)}"
    const val LIKED = "collection/liked/_"
    const val ALL = "collection/all/_"
    const val RECENTLY_ADDED = "collection/added/_"
    const val MOST_PLAYED = "collection/top/_"
    const val DOWNLOADED = "collection/downloaded/_"
}

/** Songs newest first: upload date when known, else upload order. */
fun List<Song>.newestFirst(): List<Song> = sortedByDescending { it.addedAt }

fun List<Song>.mostPlayed(plays: Map<String, Int>): List<Song> =
    filter { (plays[it.id] ?: 0) > 0 }.sortedByDescending { plays[it.id] ?: 0 }

@Composable
fun rememberApp(): TuneVaultApp {
    val ctx = LocalContext.current
    return remember(ctx) { ctx.app }
}

/** Hue (0–360) picked from a name, so the same album always gets the same colours. */
fun seedHue(seed: String): Float = ((seed.hashCode() and 0x7fffffff) % 360).toFloat()

/** A deep, art-like tone for panels and washes that sit next to an album (caption strips, Now Playing). */
fun seedTone(seed: String, lightness: Float = 0.16f): Color = Color.hsl(seedHue(seed), 0.42f, lightness)

/** Soft mesh of three colour fields: the stand-in when an album has no cover. */
fun Modifier.mesh(seed: String): Modifier = drawBehind {
    val h = seedHue(seed)
    drawRect(Color.hsl(h, 0.48f, 0.15f))
    fun blob(cx: Float, cy: Float, hue: Float, s: Float, l: Float, r: Float) {
        val center = Offset(size.width * cx, size.height * cy)
        drawRect(Brush.radialGradient(listOf(Color.hsl(hue % 360f, s, l), Color.Transparent), center, size.minDimension * r))
    }
    blob(0.22f, 0.18f, h + 25f, 0.9f, 0.68f, 0.75f)
    blob(0.85f, 0.35f, h + 330f, 0.75f, 0.58f, 0.65f)
    blob(0.40f, 0.95f, h + 250f, 0.70f, 0.45f, 0.80f)
}

/** Album art from your library, embedded art, or a generated colour field as fallback. */
@Composable
fun Artwork(
    path: String?,
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(6.dp),
    data: Any? = null,
) {
    val app = rememberApp()
    val cfg by app.settings.config.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    Box(modifier.clip(shape).mesh(seed), contentAlignment = Alignment.Center) {
        val model: Any? = data ?: path?.let { MusicSource.artUrl(cfg, it) }
        if (model != null) {
            val header = MusicSource.authHeader(cfg)
            val request = remember(model, header) {
                ImageRequest.Builder(ctx).data(model).crossfade(true).apply {
                    if (model is String && header != null) addHeader("Authorization", header)
                    // Stable cache key so artwork survives a password/token change.
                    if (data == null && path != null) {
                        diskCacheKey("art:$path")
                        memoryCacheKey("art:$path")
                    }
                }.build()
            }
            AsyncImage(
                model = request, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun LikedTile(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp)) {
    Box(
        modifier.clip(shape).background(
            Brush.linearGradient(listOf(Color(0xFF1ED45E), Color(0xFF0E7A6B)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Favorite, null, tint = Color.White, modifier = Modifier.fillMaxSize(0.42f))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleLarge,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 12.dp),
    )
}

/** Section title with a chevron, tappable when there's more to see. */
@Composable
fun SectionHeader(text: String, onMore: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 12.dp)
            .let { if (onMore != null) it.clickable(onClick = onMore) else it }
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge)
        if (onMore != null) {
            Icon(
                Icons.Filled.ChevronRight, "See all", tint = Tv.secondary,
                modifier = Modifier.padding(start = 2.dp).size(24.dp),
            )
        }
    }
}

/** Large screen title, with an optional small caps line above and an action on the right. */
@Composable
fun LargeTitle(title: String, eyebrow: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            if (eyebrow != null) Text(eyebrow.uppercase(), style = MaterialTheme.typography.labelSmall, color = Tv.secondary)
            Text(title, style = MaterialTheme.typography.displaySmall)
        }
        action?.invoke()
    }
}

/** Frosted capsule for floating chrome (mini player, tab bar). */
@Composable
fun GlassCapsule(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.shadow(18.dp, RoundedCornerShape(32.dp), ambientColor = Color.Black, spotColor = Color.Black),
        shape = RoundedCornerShape(32.dp),
        color = Tv.glass,
        contentColor = Tv.label,
        border = BorderStroke(0.5.dp, Tv.glassEdge),
        content = content,
    )
}

/** Room left at the bottom of scrolling screens so content can scroll out from under the floating chrome. */
val LocalBottomInset = staticCompositionLocalOf { 120.dp }

@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int? = null,
    playlistId: String? = null,
    /** Optional trailing slot, e.g. a drag handle. */
    trailing: (@Composable () -> Unit)? = null,
) {
    val app = rememberApp()
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val player by app.player.state.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val downloads by app.downloads.status.collectAsStateWithLifecycle()
    val isCurrent = player.currentId == song.id
    val liked = song.id in user.liked
    val dl = downloads[song.id]
    var menu by remember { mutableStateOf(false) }
    var pickPlaylist by remember { mutableStateOf(false) }

    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) {
            Text(
                "$index", modifier = Modifier.width(28.dp),
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Artwork(song.artPath, song.album, Modifier.size(48.dp), RoundedCornerShape(4.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (dl) {
                    DownloadStatus.DONE -> Icon(
                        Icons.Filled.DownloadDone, "Downloaded", tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 4.dp).size(14.dp),
                    )
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> Icon(
                        Icons.Filled.Downloading, "Downloading", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 4.dp).size(14.dp),
                    )
                    else -> {}
                }
                Text(
                    if (index != null) song.artist else "${song.artist} · ${song.album}",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (liked) {
            Icon(
                Icons.Filled.Favorite, "Liked", tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp).size(16.dp),
            )
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, "More options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Play next") },
                    leadingIcon = { Icon(Icons.Filled.SkipNext, null) },
                    onClick = {
                        menu = false; app.player.playNext(song)
                        Toast.makeText(ctx, "Playing next", Toast.LENGTH_SHORT).show()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                    onClick = {
                        menu = false; app.player.addToQueue(song)
                        Toast.makeText(ctx, "Added to queue", Toast.LENGTH_SHORT).show()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Play similar") },
                    leadingIcon = { Icon(Icons.Filled.Radio, null) },
                    onClick = {
                        menu = false
                        app.player.play(Recommender.radio(song, app.library.songs.value, app.library.user.value))
                        Toast.makeText(ctx, "Playing songs like “${song.title}”", Toast.LENGTH_SHORT).show()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to playlist…") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                    onClick = { menu = false; pickPlaylist = true },
                )
                DropdownMenuItem(
                    text = { Text("Share…") },
                    leadingIcon = { Icon(Icons.Filled.Share, null) },
                    onClick = {
                        menu = false
                        val now = app.player.state.value.currentId == song.id
                        Share.send(ctx, song, if (now) Share.nowSec(ctx, song) else 0)
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (liked) "Remove from Liked songs" else "Add to Liked songs") },
                    leadingIcon = { Icon(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null) },
                    onClick = { menu = false; app.library.toggleLike(song.id) },
                )
                if (playlistId != null) {
                    DropdownMenuItem(
                        text = { Text("Remove from this playlist") },
                        leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, null) },
                        onClick = { menu = false; app.library.removeFromPlaylist(playlistId, song.id) },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Go to album") },
                    leadingIcon = { Icon(Icons.Filled.Album, null) },
                    onClick = { menu = false; nav.navigate(Routes.album(song.albumKey)) },
                )
                DropdownMenuItem(
                    text = { Text("Go to artist") },
                    leadingIcon = { Icon(Icons.Filled.Person, null) },
                    onClick = { menu = false; nav.navigate(Routes.artist(song.artist)) },
                )
                HorizontalDivider()
                if (dl == DownloadStatus.DONE) {
                    DropdownMenuItem(
                        text = { Text("Remove download") },
                        leadingIcon = { Icon(Icons.Filled.FileDownloadOff, null) },
                        onClick = { menu = false; app.downloads.remove(listOf(song)) },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("Download") },
                        leadingIcon = { Icon(Icons.Filled.Download, null) },
                        onClick = {
                            menu = false; app.downloads.download(listOf(song))
                            Toast.makeText(ctx, "Downloading", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
        trailing?.invoke()
    }

    if (pickPlaylist) {
        AddToPlaylistDialog(songId = song.id, onDismiss = { pickPlaylist = false })
    }
}

@Composable
fun AddToPlaylistDialog(songId: String, onDismiss: () -> Unit) {
    val app = rememberApp()
    val ctx = LocalContext.current
    val user by app.library.user.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(user.playlists.isEmpty()) }
    var name by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (creating) "New playlist" else "Add to playlist") },
        text = {
            if (creating) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Playlist name") }, modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Add, null) }
                            Spacer(Modifier.width(12.dp))
                            Text("New playlist", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    items(user.playlists, key = { it.id }) { p ->
                        val first = p.songIds.firstOrNull()?.let { app.library.songMap.value[it] }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                app.library.addToPlaylist(p.id, songId)
                                Toast.makeText(ctx, "Added to ${p.name}", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(first?.artPath, p.name, Modifier.size(44.dp), RoundedCornerShape(4.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (songId in p.songIds) "Already added" else "${p.songIds.size} songs",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(onClick = {
                    val n = name.ifBlank { "My playlist" }
                    app.library.createPlaylist(n, songId)
                    Toast.makeText(ctx, "Added to $n", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("Create") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text("Name") }, modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Square card used in horizontal rows on Home and Search. */
@Composable
fun MediaCard(
    title: String,
    subtitle: String,
    artPath: String?,
    seed: String,
    onClick: () -> Unit,
    circle: Boolean = false,
    size: Dp = 148.dp,
) {
    Column(
        Modifier.width(size).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(bottom = 4.dp),
        horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Artwork(
            artPath, seed, Modifier.size(size),
            if (circle) CircleShape else RoundedCornerShape(8.dp),
        )
        Spacer(Modifier.padding(top = 8.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(
            subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

val RowSpacing = Arrangement.spacedBy(14.dp)

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
