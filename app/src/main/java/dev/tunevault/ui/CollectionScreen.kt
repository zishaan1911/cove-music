package dev.tunevault.ui

import androidx.compose.foundation.layout.statusBarsPadding
import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tunevault.data.artistNames
import dev.tunevault.data.Song
import dev.tunevault.data.albumKey
import dev.tunevault.data.albumOwner
import dev.tunevault.data.songOrderInAlbum
import dev.tunevault.playback.DownloadStatus
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private data class Collection(
    val title: String,
    val subtitle: String,
    val songs: List<Song>,
    val artPath: String?,
    val numbered: Boolean = false,
    val playlistId: String? = null,
    val liked: Boolean = false,
    val circle: Boolean = false,
    /** Auto-generated list (mix, most played...) that can be saved as a playlist. */
    val saveable: Boolean = false,
    val emptyText: String = "No songs here yet. Use ⋮ → Add to playlist on any song.",
)

/** Album, artist, playlist, mix, Liked songs, Recently added, Most played, Downloaded or All songs. */
@Composable
fun CollectionScreen(type: String, key: String) {
    val app = rememberApp()
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val songs by app.library.songs.collectAsStateWithLifecycle()
    val songMap by app.library.songMap.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val mixes by app.library.mixes.collectAsStateWithLifecycle()
    val downloads by app.downloads.status.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val c: Collection? = remember(type, key, songs, songMap, user, mixes, downloads) {
        when (type) {
            "album" -> songs.filter { it.albumKey == key }.sortedWith(songOrderInAlbum).takeIf { it.isNotEmpty() }?.let { s ->
                Collection(s[0].album, "Album · ${s[0].albumOwner} · ${s.size} songs", s, s.firstNotNullOfOrNull { it.artPath }, numbered = true)
            }
            "artist" -> songs.filter { key in it.artistNames }.takeIf { it.isNotEmpty() }?.let { s ->
                Collection(key, "Artist · ${s.size} songs", s, s.firstNotNullOfOrNull { it.artPath }, circle = true)
            }
            "playlist" -> user.playlists.firstOrNull { it.id == key }?.let { p ->
                val s = p.songIds.mapNotNull { songMap[it] }
                Collection(p.name, "Playlist · ${s.size} songs", s, s.firstNotNullOfOrNull { it.artPath }, playlistId = p.id)
            }
            "mix" -> mixes.firstOrNull { it.id == key }?.let { m ->
                Collection(m.title, "Made for you · ${m.subtitle}", m.songs, m.artPath, saveable = true)
            }
            "liked" -> user.liked.mapNotNull { songMap[it] }.let { s ->
                Collection("Liked songs", "${s.size} songs", s, null, liked = true,
                    emptyText = "Songs you like will show up here. Tap ♥ on the player or use ⋮ on a song.")
            }
            "added" -> songs.newestFirst().take(200).let { s ->
                Collection("Recently added", "Your newest ${s.size} songs", s, s.firstNotNullOfOrNull { it.artPath }, saveable = true)
            }
            "top" -> songs.mostPlayed(user.plays).take(100).let { s ->
                Collection("Most played", "Your top ${s.size} songs", s, s.firstNotNullOfOrNull { it.artPath }, saveable = true,
                    emptyText = "Play some music and your favourites will show up here.")
            }
            "downloaded" -> songs.filter { downloads[it.id] == DownloadStatus.DONE }.let { s ->
                Collection("Downloaded", "${s.size} songs on this phone", s, s.firstNotNullOfOrNull { it.artPath },
                    emptyText = "Nothing downloaded yet. Use the download button on an album or playlist.")
            }
            else -> Collection("All songs", "${songs.size} songs", songs, null)
        }
    }

    if (c == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("This isn't in your library any more.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    // Download state for the whole list
    val doneCount = c.songs.count { downloads[it.id] == DownloadStatus.DONE }
    val activeCount = c.songs.count { downloads[it.id] == DownloadStatus.QUEUED || downloads[it.id] == DownloadStatus.DOWNLOADING }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun startDownload() {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        app.downloads.download(c.songs)
        Toast.makeText(ctx, "Downloading ${c.songs.size - doneCount} songs", Toast.LENGTH_SHORT).show()
    }

    // Drag-to-reorder (playlists only). Header is list item 0, songs follow.
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val pid = c.playlistId ?: return@rememberReorderableLazyListState
        val fromIdx = c.songs.indexOfFirst { it.id == from.key }
        val toIdx = c.songs.indexOfFirst { it.id == to.key }
        if (fromIdx >= 0 && toIdx >= 0) app.library.movePlaylistSong(pid, fromIdx, toIdx)
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
        item(key = "header") {
            Box(
                Modifier.fillMaxWidth().background(
                    Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f), MaterialTheme.colorScheme.background))
                )
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp)) {
                        IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        Spacer(Modifier.weight(1f))
                        if (c.songs.isNotEmpty() && type != "downloaded") {
                            IconButton(onClick = {
                                when {
                                    doneCount == c.songs.size -> app.downloads.remove(c.songs)
                                    activeCount > 0 -> Toast.makeText(ctx, "Downloading… ($doneCount of ${c.songs.size} done)", Toast.LENGTH_SHORT).show()
                                    else -> startDownload()
                                }
                            }) {
                                when {
                                    doneCount == c.songs.size -> Icon(Icons.Filled.DownloadDone, "Downloaded. Tap to remove", tint = MaterialTheme.colorScheme.primary)
                                    activeCount > 0 -> Icon(Icons.Filled.Downloading, "Downloading")
                                    else -> Icon(Icons.Filled.Download, "Download for offline")
                                }
                            }
                        }
                        if (c.saveable && c.songs.isNotEmpty()) {
                            IconButton(onClick = { saving = true }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Save as playlist") }
                        }
                        if (c.playlistId != null) {
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Playlist options") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                        onClick = { menu = false; renaming = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete playlist") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                        onClick = { menu = false; deleting = true },
                                    )
                                }
                            }
                        }
                    }
                    val artMod = Modifier.size(200.dp)
                    when {
                        c.liked -> LikedTile(artMod, RoundedCornerShape(8.dp))
                        else -> Artwork(c.artPath, c.title, artMod, if (c.circle) CircleShape else RoundedCornerShape(8.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(c.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                    Text(
                        c.subtitle, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp),
                    )
                    if (activeCount > 0) {
                        Text(
                            "Downloading: $doneCount of ${c.songs.size} done", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (c.songs.isNotEmpty()) {
                        PlayButtons(
                            onPlay = { app.player.play(c.songs) },
                            onShuffle = { app.player.play(c.songs, shuffle = true) },
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                    if (c.playlistId != null && c.songs.size > 1) {
                        Text(
                            "Drag ≡ to reorder", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
        if (c.songs.isEmpty()) {
            item(key = "empty") {
                Text(
                    c.emptyText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
        }
        itemsIndexed(c.songs, key = { _, s -> s.id }) { i, s ->
            ReorderableItem(reorderState, key = s.id, enabled = c.playlistId != null) { dragging ->
                SongRow(
                    s, onClick = { app.player.play(c.songs, i) },
                    modifier = if (dragging) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier,
                    index = if (c.numbered) (s.track.takeIf { it > 0 } ?: (i + 1)) else null,
                    playlistId = c.playlistId,
                    trailing = if (c.playlistId != null) {
                        {
                            IconButton(onClick = {}, modifier = Modifier.draggableHandle()) {
                                Icon(Icons.Filled.DragHandle, "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else null,
                )
            }
        }
    }

    if (renaming && c.playlistId != null) {
        NameDialog("Rename playlist", c.title, "Save", { app.library.renamePlaylist(c.playlistId, it) }, { renaming = false })
    }
    if (saving) {
        NameDialog("Save as playlist", c.title, "Save", { name ->
            val id = app.library.createPlaylistWith(name, c.songs.map { it.id })
            Toast.makeText(ctx, "Saved to your playlists", Toast.LENGTH_SHORT).show()
            nav.navigate(Routes.playlist(id))
        }, { saving = false })
    }
    if (deleting && c.playlistId != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete \"${c.title}\"?") },
            text = { Text("The playlist is removed from this phone. Your songs aren't touched.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    nav.popBackStack()
                    app.library.deletePlaylist(c.playlistId)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
