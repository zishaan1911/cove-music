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
