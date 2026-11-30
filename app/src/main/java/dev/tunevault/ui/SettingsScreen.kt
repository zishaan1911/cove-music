@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.tunevault.ui

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Switch
import dev.tunevault.data.Drive
import dev.tunevault.data.LyricsRepository
import dev.tunevault.data.GitHub
import dev.tunevault.data.Navidrome
import dev.tunevault.data.SourceKind
import dev.tunevault.data.SyncState
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val app = rememberApp()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val cfg by app.settings.config.collectAsStateWithLifecycle()
    val sync by app.library.sync.collectAsStateWithLifecycle()

    var kind by rememberSaveable { mutableStateOf(cfg.kind) }

    // Navidrome
    var server by rememberSaveable { mutableStateOf(cfg.serverUrl) }
    var username by rememberSaveable { mutableStateOf(cfg.username) }
    var password by rememberSaveable { mutableStateOf("") }
    var checking by rememberSaveable { mutableStateOf(false) }

    // GitHub
    var repo by rememberSaveable { mutableStateOf(if (cfg.kind == SourceKind.GITHUB && cfg.isConfigured) cfg.label else "") }
    var branch by rememberSaveable { mutableStateOf(cfg.branch) }
    var folder by rememberSaveable { mutableStateOf(cfg.folder) }
    var token by rememberSaveable { mutableStateOf(cfg.token) }

    var showSecret by rememberSaveable { mutableStateOf(false) }
    var formError by rememberSaveable { mutableStateOf<String?>(null) }

    fun saveNavidrome() {
        val url = Navidrome.normalizeServer(server)
        if (url.isBlank() || username.isBlank()) { formError = "Enter the server address and username."; return }
        val sameAccount = url == cfg.serverUrl && username.trim() == cfg.username && cfg.ndToken.isNotBlank()
        if (password.isEmpty() && !sameAccount) { formError = "Enter your password."; return }
        val (t, s) = if (password.isEmpty()) cfg.ndToken to cfg.ndSalt else Navidrome.tokenFor(password)
        val candidate = cfg.copy(kind = SourceKind.NAVIDROME, serverUrl = url, username = username.trim(), ndToken = t, ndSalt = s)
        checking = true
        formError = null
        scope.launch {
            val result = runCatching { Navidrome.ping(candidate) }
            checking = false
            result.onSuccess {
                password = ""
                app.settings.save(candidate)
                app.library.refresh()
            }.onFailure { e ->
                formError = when (e) {
                    is java.net.UnknownHostException -> "Can't find that server. Check the address."
                    is java.io.IOException -> "Couldn't connect to the server. Check the address and your internet."
                    else -> e.message ?: "Couldn't sign in."
                }
            }
        }
    }

    fun saveGitHub() {
        val parsed = GitHub.parseRepo(repo)
        if (parsed == null) { formError = "Enter the repository as owner/repo."; return }
        formError = null
        app.settings.save(cfg.copy(kind = SourceKind.GITHUB, owner = parsed.first, repo = parsed.second, branch = branch, folder = folder, token = token))
        app.library.refresh()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).imePadding().padding(bottom = LocalBottomInset.current)) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AccountSection()
            PlaybackSection()
            Text("Music source", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val options = listOf(SourceKind.DRIVE to "Drive", SourceKind.NAVIDROME to "Server", SourceKind.GITHUB to "GitHub")
                options.forEachIndexed { i, (k, label) ->
                    SegmentedButton(
                        selected = kind == k,
                        onClick = { kind = k; formError = null },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    ) { Text(label) }
                }
            }

            val secretField: @Composable (String, String, String, (String) -> Unit) -> Unit = { label, help, value, onChange ->
                OutlinedTextField(
                    value = value, onValueChange = onChange,
                    label = { Text(label) },
                    supportingText = { Text(help) },
                    singleLine = true,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (showSecret) "Hide" else "Show")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (kind == SourceKind.DRIVE) {
                Text(
                    if (Drive.available) "Songs come from the TuneVault folder in your music Google account. " +
                        "Nothing to sign in to: the app has its own read-only access."
                    else "This copy of Cove was built without a Google Drive key.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (kind == SourceKind.NAVIDROME) {
                OutlinedTextField(
                    value = server, onValueChange = { server = it; formError = null },
                    label = { Text("Server address") },
                    placeholder = { Text("https://music.example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username, onValueChange = { username = it; formError = null },
                    label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                secretField(
                    "Password",
                    if (cfg.kind == SourceKind.NAVIDROME && cfg.isConfigured) "Leave blank to keep your current sign-in."
                    else "Only a scrambled token is saved on the phone, never the password itself.",
                    password,
                ) { password = it; formError = null }
            } else {
                OutlinedTextField(
                    value = repo, onValueChange = { repo = it; formError = null },
                    label = { Text("GitHub repository") },
                    placeholder = { Text("yourname/my-music") },
                    supportingText = { Text("owner/repo, or paste the repo's URL") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = branch, onValueChange = { branch = it },
                    label = { Text("Branch") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = folder, onValueChange = { folder = it },
                    label = { Text("Folder (optional)") },
                    placeholder = { Text("music") },
                    supportingText = { Text("Only look inside this folder. Leave blank to scan the whole repo.") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                secretField(
                    "Access token (private repos only)",
                    "Stored only on this phone. Use a fine-grained token with read-only Contents access.",
                    token,
                ) { token = it }
            }

            formError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = !checking && sync !is SyncState.Loading && (kind != SourceKind.DRIVE || Drive.available),
                    onClick = {
                        when (kind) {
                            SourceKind.DRIVE -> {
                                formError = null
                                app.settings.save(cfg.copy(kind = SourceKind.DRIVE))
                                app.library.refresh()
                            }
                            SourceKind.NAVIDROME -> saveNavidrome()
                            SourceKind.GITHUB -> saveGitHub()
                        }
                    },
                ) { Text(if (kind == SourceKind.NAVIDROME) "Sign in & sync" else "Save & sync") }
                Spacer(Modifier.padding(start = 16.dp))
                when {
                    checking || sync is SyncState.Loading -> CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                    sync is SyncState.Done && kind == cfg.kind -> {
                        val s = sync as SyncState.Done
                        Text(
                            "Found ${s.count} songs" + (s.warning?.let { "\n$it" } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    sync is SyncState.Error && kind == cfg.kind -> Text(
                        (sync as SyncState.Error).message,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            val user by app.library.user.collectAsStateWithLifecycle()
            Text("Your taste", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (user.favArtists.isEmpty() && user.favGenres.isEmpty() && user.favLanguages.isEmpty())
                        "Pick the languages, genres and artists you like to improve your mixes."
                    else buildString {
                        append(if (user.favLanguages.isEmpty()) "All languages" else user.favLanguages.joinToString(", "))
                        append(" · ${user.favGenres.size} genres · ${user.favArtists.size} artists")
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                androidx.compose.material3.OutlinedButton(onClick = { nav.navigate(Routes.ONBOARDING) }) { Text("Change") }
            }

            Spacer(Modifier.height(8.dp))
            Text("Lyrics", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Look up lyrics online", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "When a song has no lyrics in its files, ask LRCLIB (a free lyrics service). " +
                            "This sends the song's title and artist to lrclib.net.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = user.onlineLyrics,
                    onCheckedChange = { LyricsRepository.clearMisses(); app.library.setOnlineLyrics(it) },
                )
            }

            Spacer(Modifier.height(8.dp))
            if (kind == SourceKind.DRIVE) {
                Text("How to add songs", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On your PC, run the Cove uploader on a zip of songs. It shrinks them, skips any you already have, " +
                        "and puts the rest in Drive. Then pull down on Home to see them. Songs you play are kept on the " +
                        "phone (up to 1 GB) so replays work offline.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (kind == SourceKind.NAVIDROME) {
                Text("About your server", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Cove streams from your own Navidrome server. Song names, artists, albums and cover art come from " +
                        "the files' tags. Songs you play are kept on the phone (up to 1 GB) so replays work offline.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("How to add songs", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Upload audio files to the repo (MP3, M4A, FLAC, OGG, OPUS or WAV), then pull down on Home to sync. " +
                        "Folder names become the artist and album; a cover.jpg in an album folder becomes its artwork.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "music/\n  Artist Name/\n    Album Name/\n      cover.jpg\n      01 - First Song.mp3\n  Artist - Single Song.mp3",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }
    }
}
