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
