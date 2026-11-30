package dev.tunevault.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {
    // Private app storage; backups are disabled in the manifest so credentials never leave the phone.
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<SourceConfig> = _config.asStateFlow()

    private fun str(key: String, default: String = "") = prefs.getString(key, default) ?: default

    private fun read(): SourceConfig {
        val owner = str("owner")
        // Builds with a bundled Drive key use Drive unless another source was explicitly chosen.
        val defaultKind = when {
            Drive.available -> SourceKind.DRIVE
            owner.isNotBlank() -> SourceKind.GITHUB
            else -> SourceKind.NAVIDROME
        }.name
        return SourceConfig(
            kind = runCatching { SourceKind.valueOf(str("kind", defaultKind)) }.getOrDefault(SourceKind.DRIVE),
            owner = owner,
            repo = str("repo"),
            branch = str("branch", "main"),
            folder = str("folder"),
            token = str("token"),
            serverUrl = str("serverUrl"),
            username = str("username"),
            ndToken = str("ndToken"),
            ndSalt = str("ndSalt"),
        )
    }

    fun save(c: SourceConfig) {
        val clean = c.copy(
            owner = c.owner.trim(),
            repo = c.repo.trim().removeSuffix(".git"),
            branch = c.branch.trim().ifBlank { "main" },
            folder = c.folder.trim().trim('/'),
            token = c.token.trim(),
            serverUrl = Navidrome.normalizeServer(c.serverUrl),
            username = c.username.trim(),
        )
        prefs.edit()
            .putString("kind", clean.kind.name)
            .putString("owner", clean.owner)
            .putString("repo", clean.repo)
            .putString("branch", clean.branch)
            .putString("folder", clean.folder)
            .putString("token", clean.token)
            .putString("serverUrl", clean.serverUrl)
            .putString("username", clean.username)
            .putString("ndToken", clean.ndToken)
            .putString("ndSalt", clean.ndSalt)
            .apply()
        _config.value = clean
    }
}
