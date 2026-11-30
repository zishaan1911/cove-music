@file:kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.tunevault.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tunevault.data.Artist
import dev.tunevault.data.languageLabel

private enum class Step { LANGUAGES, GENRES, ARTISTS }

/**
 * First-run taste picker: languages, genres, then artists. Seeds "Made for you" before there's any
 * listening history, and the language choice filters all suggestions. Can be re-run from Settings.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val app = rememberApp()
    val songs by app.library.songs.collectAsStateWithLifecycle()
    val artists by app.library.artists.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()

    val languages = remember(songs) {
        songs.groupingBy { it.languageLabel }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }
    }
    val pickedLangs = remember { mutableStateListOf<String>().apply { addAll(user.favLanguages) } }
    val pickedGenres = remember { mutableStateListOf<String>().apply { addAll(user.favGenres) } }
    val pickedArtists = remember { mutableStateListOf<String>().apply { addAll(user.favArtists) } }
    var query by rememberSaveable { mutableStateOf("") }

    // Songs in the chosen languages (all songs if none chosen).
    val inLanguage = songs.filter { pickedLangs.isEmpty() || it.languageLabel in pickedLangs }
    val genres = inLanguage.filter { it.genre.isNotBlank() }.groupingBy { it.genre }.eachCount()
        .entries.sortedByDescending { it.value }.map { it.key }

    val steps = buildList {
        if (languages.size > 1) add(Step.LANGUAGES)
        if (songs.any { it.genre.isNotBlank() }) add(Step.GENRES)
        add(Step.ARTISTS)
    }
    var stepIndex by rememberSaveable { mutableStateOf(0) }
    val step = steps[stepIndex.coerceIn(0, steps.lastIndex)]

    fun finish() {
        app.library.finishOnboarding(pickedArtists.toList(), pickedGenres.filter { it in genres }, pickedLangs.toList())
        onDone()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Step ${stepIndex + 1} of ${steps.size}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (stepIndex > 0) TextButton(onClick = { stepIndex-- }) { Text("Back") }
            TextButton(onClick = ::finish) { Text("Skip") }
        }

        AnimatedContent(targetState = step, label = "onboarding", modifier = Modifier.weight(1f)) { s ->
            when (s) {
                Step.LANGUAGES -> ChipStep(
                    title = "Which languages do you listen to?",
                    subtitle = "Your mixes and suggestions will stick to these. Pick none to hear everything.",
                    options = languages.map { (lang, n) -> lang to "$lang · $n" },
                    picked = pickedLangs,
                )
                Step.GENRES -> ChipStep(
                    title = "What do you like to listen to?",
                    subtitle = "Pick a few genres. Cove uses them to build your first mixes.",
                    options = genres.map { it to it },
                    picked = pickedGenres,
                )
                Step.ARTISTS -> Column(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text("Choose artists you like", style = MaterialTheme.typography.headlineMedium)
                        Spacer(Modifier.height(8.dp))
                        Text("Pick 3 or more.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(16.dp))
                        TextField(
                            value = query, onValueChange = { query = it },
                            placeholder = { Text("Search artists") },
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            singleLine = true, shape = RoundedCornerShape(8.dp),
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // Only artists with songs in the chosen languages; the chosen genres first.
                    val ordered = remember(artists, pickedLangs.toList(), pickedGenres.toList(), query) {
                        val q = query.trim()
                        artists.filter { a ->
                            (q.isEmpty() || a.name.contains(q, ignoreCase = true)) &&
                                (pickedLangs.isEmpty() || a.songs.any { it.languageLabel in pickedLangs })
                        }.sortedWith(
                            compareByDescending<Artist> { a -> a.songs.count { it.genre in pickedGenres } }
                                .thenByDescending { it.songs.size }
                        )
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        items(ordered, key = { it.name }) { a ->
                            val on = a.name in pickedArtists
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { if (on) pickedArtists.remove(a.name) else pickedArtists.add(a.name) },
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Artwork(
                                        a.artPath, a.name,
                                        Modifier.fillMaxWidth().aspectRatio(1f).let {
                                            if (on) it.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else it
                                        },
                                        CircleShape,
                                    )
                                    if (on) {
                                        Box(
                                            Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                                            contentAlignment = Alignment.Center,
                                        ) { Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp)) }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    a.name, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }

        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
            if (step != Step.ARTISTS) {
                val n = if (step == Step.LANGUAGES) pickedLangs.size else pickedGenres.count { it in genres }
                Button(onClick = { stepIndex++ }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (n == 0) "Next" else "Next ($n picked)")
                }
            } else {
                Button(onClick = ::finish, enabled = pickedArtists.size >= 3 || pickedArtists.isEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            pickedArtists.isEmpty() -> "Done"
                            pickedArtists.size < 3 -> "Pick ${3 - pickedArtists.size} more"
                            else -> "Done (${pickedArtists.size} artists)"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChipStep(title: String, subtitle: String, options: List<Pair<String, String>>, picked: MutableList<String>) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                val on = value in picked
                FilterChip(
                    selected = on,
                    onClick = { if (on) picked.remove(value) else picked.add(value) },
                    label = { Text(label, style = MaterialTheme.typography.titleSmall) },
                    leadingIcon = if (on) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }
    }
}
