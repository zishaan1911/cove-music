package dev.tunevault.ui

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SearchScreen() {
    val app = rememberApp()
    val nav = LocalNav.current
    val songs by app.library.songs.collectAsStateWithLifecycle()
    val albums by app.library.albums.collectAsStateWithLifecycle()
    val artists by app.library.artists.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim()

    val matchedSongs = remember(q, songs) {
        if (q.isEmpty()) emptyList() else songs.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }
    val matchedAlbums = remember(q, albums) {
        if (q.isEmpty()) albums else albums.filter { it.title.contains(q, true) || it.artist.contains(q, true) }
    }
    val matchedArtists = remember(q, artists) {
        if (q.isEmpty()) emptyList() else artists.filter { it.name.contains(q, true) }
    }

    Column(Modifier.fillMaxSize()) {
        Text("Search", style = MaterialTheme.typography.displaySmall, modifier = Modifier.statusBarsPadding().padding(start = 20.dp, top = 12.dp, bottom = 12.dp))
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Songs, albums or artists") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") }
            },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
            if (q.isNotEmpty() && matchedSongs.isEmpty() && matchedAlbums.isEmpty() && matchedArtists.isEmpty()) {
                item {
                    Text(
                        "Nothing matches \"$q\"",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp, 32.dp),
                    )
                }
            }
            if (matchedArtists.isNotEmpty()) {
                item { SectionTitle("Artists") }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = RowSpacing) {
                        items(matchedArtists, key = { it.name }) { a ->
                            MediaCard(a.name, "Artist", a.artPath, a.name, { nav.navigate(Routes.artist(a.name)) }, circle = true, size = 112.dp)
                        }
                    }
                }
            }
            if (matchedAlbums.isNotEmpty()) {
                item { SectionTitle(if (q.isEmpty()) "Browse albums" else "Albums") }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = RowSpacing) {
                        items(matchedAlbums, key = { it.key }) { a ->
                            MediaCard(a.title, a.artist, a.artPath, a.title, { nav.navigate(Routes.album(a.key)) })
                        }
                    }
                }
            }
            if (matchedSongs.isNotEmpty()) {
                item { SectionTitle("Songs") }
                items(matchedSongs, key = { it.id }) { s ->
                    SongRow(s, onClick = { app.player.play(matchedSongs, matchedSongs.indexOf(s)) })
                }
            }
        }
    }
}
