package dev.tunevault.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.tunevault.data.UpdateState
import dev.tunevault.data.Updates
import dev.tunevault.playback.PlayerUiState
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, "Listen Now", Icons.Outlined.PlayCircle, Icons.Filled.PlayCircle),
    Tab(Routes.LIBRARY, "Library", Icons.Outlined.LibraryMusic, Icons.Filled.LibraryMusic),
    Tab(Routes.SEARCH, "Search", Icons.Outlined.Search, Icons.Filled.Search),
)

@Composable
fun AppRoot() {
    val app = rememberApp()
    val nav = rememberNavController()
    val player by app.player.state.collectAsStateWithLifecycle()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val fullScreen = route == Routes.NOW_PLAYING || route == Routes.ONBOARDING
    val hasPlayer = player.currentId != null

    LaunchedEffect(Unit) { Updates.check() }
    UpdateDialog()

    // Listening needs a Google sign-in (demo mode for design checks is the only exception).
    val account by dev.tunevault.data.Account.user.collectAsStateWithLifecycle()
    if (account == null && !app.library.demo) {
        LaunchedEffect(Unit) { app.player.pauseIfPlaying() }
        SignInScreen()
        return
    }

    // First run: pick languages, genres and artists once the library has loaded.
    val userLoaded by app.library.userLoaded.collectAsStateWithLifecycle()
    val user by app.library.user.collectAsStateWithLifecycle()
    val songs by app.library.songs.collectAsStateWithLifecycle()
    if (userLoaded && !user.onboarded && songs.isNotEmpty()) {
        OnboardingScreen(onDone = {})
        return
    }

    val bottomInset = if (hasPlayer) 196.dp else 124.dp
    CompositionLocalProvider(LocalNav provides nav, LocalBottomInset provides bottomInset) {
        Box(Modifier.fillMaxSize().background(Tv.bg)) {
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(tween(200)) },
                exitTransition = { fadeOut(tween(140)) },
            ) {
                composable(Routes.HOME) { HomeScreen() }
                composable(Routes.SEARCH) { SearchScreen() }
                composable(Routes.LIBRARY) { LibraryScreen() }
                composable(Routes.LIBRARY_SECTION) { e -> LibraryListScreen(e.arguments?.getString("section").orEmpty()) }
                composable(Routes.SETTINGS) { SettingsScreen() }
                composable(Routes.STATS) { StatsScreen() }
                composable(Routes.EQUALIZER) { EqualizerScreen() }
                composable(Routes.ONBOARDING) { OnboardingScreen(onDone = { nav.popBackStack() }) }
                composable(Routes.COLLECTION) { e ->
                    CollectionScreen(
                        type = e.arguments?.getString("type").orEmpty(),
                        key = Uri.decode(e.arguments?.getString("key").orEmpty()),
                    )
                }
                composable(
                    Routes.NOW_PLAYING,
                    // Rises from the mini player and goes back down the same way.
                    enterTransition = { slideInVertically(tween(320)) { it } },
                    exitTransition = { fadeOut(tween(120)) },
                    popExitTransition = { slideOutVertically(tween(260)) { it } },
                ) { NowPlayingScreen() }
            }

            if (app.library.demo) {
                // Unmistakable marker that only made-up songs are on screen (checked before any screenshot).
                Text(
                    "DEMO MODE", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 2.dp)
                        .clip(CircleShape).background(Color(0xFFD70015)).padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            if (!fullScreen) {
                // Scroll-edge fade instead of a hard bar: content dissolves under the floating chrome.
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomInset + 40.dp)
                        .background(Brush.verticalGradient(listOf(Tv.bg.copy(alpha = 0f), Tv.bg.copy(alpha = 0.72f), Tv.bg.copy(alpha = 0.9f))))
                )
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AnimatedVisibility(visible = hasPlayer) {
                        MiniPlayer(
                            state = player,
                            onOpen = { nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true } },
                            onToggle = app.player::togglePlay,
                            onNext = app.player::next,
                        )
                    }
                    TabBar(route) { tab ->
                        nav.navigate(tab) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabBar(route: String?, onSelect: (String) -> Unit) {
    GlassCapsule(Modifier.fillMaxWidth().height(64.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val selected = route == tab.route || (tab.route == Routes.LIBRARY && route?.startsWith("library/") == true)
                Column(
                    Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp))
                        .background(if (selected) Tv.selection else Tv.selection.copy(alpha = 0f))
                        .clickable { onSelect(tab.route) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val tint = if (selected) Tv.accent else Tv.secondary
                    Icon(if (selected) tab.selectedIcon else tab.icon, null, tint = tint, modifier = Modifier.size(24.dp))
                    Text(tab.label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MiniPlayer(state: PlayerUiState, onOpen: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit) {
    val app = rememberApp()
    val song = state.currentId?.let { app.library.songMap.value[it] }
    GlassCapsule(Modifier.fillMaxWidth().height(60.dp)) {
        Box {
            Row(
                Modifier.fillMaxSize().clip(RoundedCornerShape(30.dp)).clickable(onClick = onOpen).padding(start = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(
                    song?.artPath, state.album.ifBlank { state.title }, Modifier.size(44.dp), CircleShape,
                    data = if (song?.artPath == null) state.artData else null,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(state.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Tv.secondary)
                }
                IconButton(onClick = onToggle) {
                    Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play", modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, "Next", modifier = Modifier.size(28.dp)) }
            }
            // Thin progress line along the bottom edge of the capsule.
            val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).fillMaxWidth().height(2.dp),
                color = Tv.label.copy(alpha = 0.8f),
                trackColor = Tv.label.copy(alpha = 0.12f),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}

/** "A new version is available" → download → Android's installer. */
@Composable
private fun UpdateDialog() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updates.state.collectAsStateWithLifecycle()
    val s = state
    if (s is UpdateState.None) return
    val release = when (s) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Ready -> s.release
        is UpdateState.Failed -> s.release
        UpdateState.None -> return
    }
    AlertDialog(
        onDismissRequest = { if (s is UpdateState.Available) Updates.dismiss() },
        title = { Text("Cove ${release.versionName} is available") },
        text = {
            Column {
                if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodyMedium)
                when (s) {
                    is UpdateState.Downloading -> {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Ready -> Text(
                        "Downloaded. Tap Install. If Android asks, allow installs from Cove, then come back and tap Install again.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                    )
                    is UpdateState.Failed -> Text(
                        "Download failed: ${s.message}", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                    )
                    else -> {}
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpdateState.Available, is UpdateState.Failed ->
                    TextButton(onClick = { scope.launch { Updates.download(ctx, release) } }) { Text("Update") }
                is UpdateState.Ready -> TextButton(onClick = { Updates.install(ctx, s.apk) }) { Text("Install") }
                else -> {}
            }
        },
        dismissButton = {
            if (s !is UpdateState.Downloading) TextButton(onClick = { Updates.dismiss() }) { Text("Later") }
        },
    )
}
