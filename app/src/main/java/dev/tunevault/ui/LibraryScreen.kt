package dev.tunevault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tunevault.data.Album
import dev.tunevault.playback.DownloadStatus

private val songSorts = listOf("A–Z", "Recently Added", "Most Played")

/** Library home: grouped rows into each collection, then recently added albums. */
@Composable
fun LibraryScreen() {
    val app = rememberApp()
    val nav = LocalNav.current
    val songs by app.library.songs.collectAsStateWithLifecycle()
    val albums by app.library.albums.collectAsStateWithLifecycle()
    val artists by app.library.artists.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val downloads by app.downloads.status.collectAsStateWithLifecycle()
    val downloaded = remember(downloads) { downloads.values.count { it == DownloadStatus.DONE } }
    var creating by rememberSaveable { mutableStateOf(false) }
    val newestAlbums = remember(albums) { albums.sortedByDescending { a -> a.songs.maxOf { it.addedAt } }.take(6) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
        item {
            LargeTitle("Library") {
                IconButton(
                    onClick = { creating = true },
                    modifier = Modifier.padding(bottom = 2.dp).size(40.dp).clip(CircleShape).background(Tv.grouped),
                ) { Icon(Icons.Filled.Add, "New playlist", tint = Tv.accent) }
            }
        }
        item {
            GroupedList(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp)) {
                GroupRow(Icons.AutoMirrored.Filled.QueueMusic, "Playlists", user.playlists.size) { nav.navigate(Routes.librarySection("playlists")) }
                GroupDivider()
                GroupRow(Icons.Filled.Person, "Artists", artists.size) { nav.navigate(Routes.librarySection("artists")) }
                GroupDivider()
                GroupRow(Icons.Filled.Album, "Albums", albums.size) { nav.navigate(Routes.librarySection("albums")) }
                GroupDivider()
                GroupRow(Icons.Filled.MusicNote, "Songs", songs.size) { nav.navigate(Routes.librarySection("songs")) }
                GroupDivider()
                GroupRow(Icons.Filled.DownloadDone, "Downloaded", downloaded) { nav.navigate(Routes.DOWNLOADED) }
                GroupDivider()
                GroupRow(Icons.Filled.Favorite, "Liked Songs", user.liked.size) { nav.navigate(Routes.LIKED) }
            }
        }
        item {
            GroupedList(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                GroupRow(Icons.Filled.BarChart, "Listening Stats", null) { nav.navigate(Routes.STATS) }
            }
        }
        if (newestAlbums.isNotEmpty()) {
            item { SectionHeader("Recently Added") { nav.navigate(Routes.RECENTLY_ADDED) } }
            item { AlbumGrid(newestAlbums) { nav.navigate(Routes.album(it.key)) } }
        }
        item {
            Text(
                "Change your music taste", color = Tv.accent, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 20.dp, top = 28.dp).clickable { nav.navigate(Routes.ONBOARDING) },
            )
        }
    }

    if (creating) {
        NameDialog(
            title = "New playlist", initial = "", confirm = "Create",
            onConfirm = { name -> nav.navigate(Routes.playlist(app.library.createPlaylist(name))) },
            onDismiss = { creating = false },
        )
    }
}
