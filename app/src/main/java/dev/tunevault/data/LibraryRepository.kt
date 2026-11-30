package dev.tunevault.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

class LibraryRepository(context: Context, private val settings: SettingsStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val libraryFile = File(context.filesDir, "library.json")
    private val userFile = File(context.filesDir, "user.json")
    private val writeLock = Mutex()

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _user = MutableStateFlow(UserData())
    val user: StateFlow<UserData> = _user.asStateFlow()

    private val _sync = MutableStateFlow<SyncState>(SyncState.Idle)
    val sync: StateFlow<SyncState> = _sync.asStateFlow()

    /** True once user.json has been read, so onboarding doesn't flash for existing users. */
    private val _userLoaded = MutableStateFlow(false)
    val userLoaded: StateFlow<Boolean> = _userLoaded.asStateFlow()

    val songMap: StateFlow<Map<String, Song>> = songs.map { list -> list.associateBy { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val albums: StateFlow<List<Album>> = songs.map { list ->
        list.groupBy { it.albumKey }.map { (key, s) ->
            Album(
                key = key,
                title = s[0].album,
                artist = s[0].albumOwner,
                artPath = s.firstNotNullOfOrNull { it.artPath },
                songs = s.sortedWith(songOrderInAlbum),
            )
        }.sortedBy { it.title.lowercase() }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val artists: StateFlow<List<Artist>> = songs.map { list ->
        list.flatMap { s -> s.artistNames.map { it to s } }.groupBy({ it.first }, { it.second }).map { (name, s) ->
            Artist(
                name = name,
                artPath = s.firstNotNullOfOrNull { it.artPath },
                songs = s,
                albumCount = s.map { it.album }.distinct().size,
            )
        }.sortedBy { it.name.lowercase() }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** True while showing made-up demo data; nothing is read from or written to the real library. */
    @Volatile var demo = false
        private set

    fun startDemo() {
        demo = true
        val s = DemoLibrary.songs()
        _songs.value = withArtistNames(s)
        _user.value = DemoLibrary.user(s)
        _sync.value = SyncState.Done(s.size)
        _userLoaded.value = true
    }

    init {
        scope.launch {
            runCatching {
                if (libraryFile.exists()) {
                    val loaded = json.decodeFromString(ListSerializer(Song.serializer()), libraryFile.readText())
                    if (!demo) _songs.value = withArtistNames(loaded)
                }
            }
            runCatching {
                if (userFile.exists()) {
                    val u = json.decodeFromString(UserData.serializer(), userFile.readText())
                    // People who were listening before onboarding existed don't need it.
                    if (!demo) _user.value = if (!u.onboarded && u.history.isNotEmpty()) u.copy(onboarded = true) else u
                }
            }
            _userLoaded.value = true
        }
    }

    fun refresh() {
        if (demo || _sync.value is SyncState.Loading) return
        val cfg = settings.config.value
        if (!cfg.isConfigured) {
            _sync.value = SyncState.Error("Connect your music in Settings first.")
            return
        }
        _sync.value = SyncState.Loading
        scope.launch {
            _sync.value = try {
                val (parsed, warning) = MusicSource.loadLibrary(cfg)
                _songs.value = withArtistNames(parsed)
                writeLock.withLock {
                    libraryFile.writeText(json.encodeToString(ListSerializer(Song.serializer()), parsed))
                }
                SyncState.Done(parsed.size, warning)
            } catch (e: SourceException) {
                SyncState.Error(e.message ?: "Sync failed.")
            } catch (e: IOException) {
                SyncState.Error("Couldn't reach ${cfg.label}. Check your internet connection.")
            } catch (e: Exception) {
                SyncState.Error(e.message ?: "Sync failed.")
            }
        }
    }

    // ---- Likes, playlists, history ----

    fun toggleLike(id: String) = editUser {
        val now = System.currentTimeMillis()
        if (id in it.liked) it.copy(liked = it.liked - id, likeTs = it.likeTs + (id to -now))
        else it.copy(liked = listOf(id) + it.liked, likeTs = it.likeTs + (id to now))
    }

    fun markPlayed(id: String) = editUser {
        it.copy(
            recent = (listOf(id) + it.recent.filter { r -> r != id }).take(50),
            plays = it.plays + (id to (it.plays[id] ?: 0) + 1),
            playsByDevice = it.playsByDevice + (deviceId to (it.playsByDevice[deviceId].orEmpty().let { m -> m + (id to (m[id] ?: 0) + 1) })),
            history = (it.history + PlayEvent(id, System.currentTimeMillis() / 1000, deviceId)).takeLast(3000),
        )
    }

    fun setOnlineLyrics(enabled: Boolean) = editUser { it.copy(onlineLyrics = enabled) }

    fun finishOnboarding(artists: List<String>, genres: List<String>, languages: List<String>) = editUser {
        it.copy(onboarded = true, favArtists = artists, favGenres = genres, favLanguages = languages, tasteAt = System.currentTimeMillis())
    }
    fun createPlaylist(name: String, firstSong: String? = null): String =
        createPlaylistWith(name, listOfNotNull(firstSong))

    fun createPlaylistWith(name: String, songIds: List<String>): String {
        val id = UUID.randomUUID().toString()
        editUser {
            it.copy(
                playlists = it.playlists + Playlist(
                    id = id,
                    name = name.trim().ifBlank { "My playlist" },
                    songIds = songIds.distinct(),
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                )
            )
        }
        return id
    }

    fun movePlaylistSong(playlistId: String, from: Int, to: Int) = editPlaylist(playlistId) {
        if (from !in it.songIds.indices || to !in it.songIds.indices) it
        else it.copy(songIds = it.songIds.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** "Made for you" mixes, recomputed when the library or listening history changes. */
    val mixes: StateFlow<List<Mix>> = combine(songs, user) { s, u -> Recommender.build(s, u) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun mix(id: String): Mix? = mixes.value.firstOrNull { it.id == id }

    fun addToPlaylist(playlistId: String, songId: String) = editPlaylist(playlistId) {
        if (songId in it.songIds) it else it.copy(songIds = it.songIds + songId)
    }

    fun removeFromPlaylist(playlistId: String, songId: String) = editPlaylist(playlistId) {
        it.copy(songIds = it.songIds - songId)
    }

    fun renamePlaylist(playlistId: String, name: String) = editPlaylist(playlistId) {
        it.copy(name = name.trim().ifBlank { it.name })
    }

    fun deletePlaylist(playlistId: String) = editUser {
        it.copy(
            playlists = it.playlists.filter { p -> p.id != playlistId },
            deletedPlaylists = it.deletedPlaylists + (playlistId to System.currentTimeMillis()),
        )
    }

    private fun editPlaylist(id: String, change: (Playlist) -> Playlist) = editUser {
        it.copy(playlists = it.playlists.map { p -> if (p.id == id) change(p).copy(updatedAt = System.currentTimeMillis()) else p })
    }

    /** This phone's id in synced play counts and history. */
    val deviceId: String = context.getSharedPreferences("account", Context.MODE_PRIVATE).let { prefs ->
        prefs.getString("deviceId", null) ?: ("a" + UUID.randomUUID().toString().take(8)).also { prefs.edit().putString("deviceId", it).apply() }
    }

    /** Called after any change, so a signed-in phone can sync it. */
    @Volatile var onChanged: (() -> Unit)? = null

    /** Applies the merged data that came back from a sync (no further sync triggered). */
    fun replaceUser(u: UserData) {
        if (demo) return
        _user.value = u
        persist(u)
    }

    private fun persist(snapshot: UserData) {
        scope.launch {
            writeLock.withLock {
                runCatching { userFile.writeText(json.encodeToString(UserData.serializer(), snapshot)) }
            }
        }
    }

    private fun editUser(change: (UserData) -> UserData) {
        _user.update(change)
        if (demo) return // demo changes are never saved
        onChanged?.invoke()
        val snapshot = _user.value
        scope.launch {
            writeLock.withLock {
                runCatching { userFile.writeText(json.encodeToString(UserData.serializer(), snapshot)) }
            }
        }
    }
}
