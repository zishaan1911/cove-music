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
        list.groupBy { it.artist }.map { (name, s) ->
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
