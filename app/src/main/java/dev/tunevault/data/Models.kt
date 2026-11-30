package dev.tunevault.data

import kotlinx.serialization.Serializable

@Serializable
data class Song(
    /** Path of the file inside the repo. Stable, so used as the id. */
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val track: Int = 0,
    val path: String,
    val artPath: String? = null,
    val size: Long = 0,
    /** True when the file is stored with Git LFS (served from a different host). */
    val lfs: Boolean = false,
    val disc: Int = 0,
    /** Album artist when it differs from the track artist (e.g. compilations). */
    val albumArtist: String = "",
    val genre: String = "",
    val year: Int = 0,
    /** When the song was added to the library (epoch seconds; falls back to upload order). */
    val addedAt: Long = 0,
    val durationSec: Double = 0.0,
    /** Drive file id of a .lrc/.txt lyrics file, if the uploader found lyrics. */
    val lyricsId: String? = null,
    /** Detected by the uploader ("Hindi", "English"...); blank when unknown, shown as "Other". */
    val language: String = "",
    /** Seconds of silence before the music starts and after it ends; skipped so songs follow on with no break. */
    val leadSec: Double = 0.0,
    val trailSec: Double = 0.0,
    /** Every artist on the song, collaborations split apart (worked out when the library loads). */
    @kotlinx.serialization.Transient val artists: List<String> = emptyList(),
)

val Song.languageLabel: String get() = language.ifBlank { "Other" }

val Song.albumOwner: String get() = albumArtist.ifBlank { artist }
val Song.albumKey: String get() = "$albumOwner\u001F$album"
val songOrderInAlbum: Comparator<Song> = compareBy({ it.disc }, { it.track }, { it.title.lowercase() })

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val songIds: List<String> = emptyList(),
    val createdAt: Long = 0,
    /** Last change (ms), so edits from different devices can be merged: newest wins. */
    val updatedAt: Long = 0,
)

/** One listen: which song, when (epoch seconds) and on which device. */
@Serializable
data class PlayEvent(val id: String, val at: Long, val d: String = "")

@Serializable
data class UserData(
    val liked: List<String> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val recent: List<String> = emptyList(),
    /** Total plays per song, for "most played". */
    val plays: Map<String, Int> = emptyMap(),
    /** Recent listening history (capped), used for recommendations. */
    val history: List<PlayEvent> = emptyList(),
    /** Off by default: looking up lyrics online sends the song title and artist to lrclib.net. */
    val onlineLyrics: Boolean = false,
    /** Taste picked during onboarding; seeds recommendations before there's any listening history. */
    val onboarded: Boolean = false,
    val favArtists: List<String> = emptyList(),
    val favGenres: List<String> = emptyList(),
    /** Languages to suggest music in; empty means all languages. */
    val favLanguages: List<String> = emptyList(),
    // ---- sync bookkeeping (see AccountSync) ----
    /** songId -> ms: positive = liked then, negative = unliked then. */
    val likeTs: Map<String, Long> = emptyMap(),
    /** Deleted playlist id -> ms, so a deletion reaches other devices. */
    val deletedPlaylists: Map<String, Long> = emptyMap(),
    /** deviceId -> songId -> plays on that device; totals in [plays] are the sum. */
    val playsByDevice: Map<String, Map<String, Int>> = emptyMap(),
    /** When the taste choices (onboarding) last changed, ms. */
    val tasteAt: Long = 0,
)

data class Album(
    val key: String,
    val title: String,
    val artist: String,
    val artPath: String?,
    val songs: List<Song>,
)

data class Artist(
    val name: String,
    val artPath: String?,
    val songs: List<Song>,
    val albumCount: Int,
)

enum class SourceKind { DRIVE, NAVIDROME, GITHUB }

data class SourceConfig(
    val kind: SourceKind = SourceKind.DRIVE,
    // GitHub
    val owner: String = "",
    val repo: String = "",
    val branch: String = "main",
    val folder: String = "",
    val token: String = "",
    // Navidrome (Subsonic API). The password itself is never stored: only md5(password + salt).
    val serverUrl: String = "",
    val username: String = "",
    val ndToken: String = "",
    val ndSalt: String = "",
) {
    val isConfigured: Boolean
        get() = when (kind) {
            SourceKind.DRIVE -> Drive.available
            SourceKind.GITHUB -> owner.isNotBlank() && repo.isNotBlank()
            SourceKind.NAVIDROME -> serverUrl.isNotBlank() && username.isNotBlank() && ndToken.isNotBlank()
        }
    val label: String
        get() = when (kind) {
            SourceKind.DRIVE -> "Google Drive"
            SourceKind.GITHUB -> "$owner/$repo"
            SourceKind.NAVIDROME -> serverUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        }
}

sealed interface SyncState {
    data object Idle : SyncState
    data object Loading : SyncState
    data class Done(val count: Int, val warning: String? = null) : SyncState
    data class Error(val message: String) : SyncState
}
