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
            "artist" -> songs.filter { it.artist == key }.takeIf { it.isNotEmpty() }?.let { s ->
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
