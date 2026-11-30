package dev.tunevault.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.tunevault.data.MusicSource
import dev.tunevault.data.albumOwner
import dev.tunevault.data.SourceConfig
import dev.tunevault.data.LibraryRepository
import dev.tunevault.data.SettingsStore
import dev.tunevault.data.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

data class QueueEntry(val index: Int, val mediaId: String, val title: String, val artist: String)

data class PlayerUiState(
    val currentId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artUri: String? = null,
    /** Cover art embedded in the audio file (ID3/FLAC), used when the folder has no image. */
    val artData: ByteArray? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val upNext: List<QueueEntry> = emptyList(),
    val error: String? = null,
)

fun Song.toMediaItem(c: SourceConfig): MediaItem {
    val uri = Uri.parse(MusicSource.songUrl(c, this))
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        // Cache by song id, not URL, so changing a password or token doesn't throw away downloaded songs.
        .setCustomCacheKey(id)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setAlbumArtist(albumOwner)
                .setTrackNumber(track.takeIf { it > 0 })
                .setArtworkUri(artPath?.let { Uri.parse(MusicSource.artUrl(c, it)) })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build()
        )
        .build()
}

/** The UI's handle on the background player. */
class PlayerConnection(
    private val context: Context,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
) {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val scope = MainScope()
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.mediaId?.let(library::markPlayed)
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(error = describe(error)) }
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            if (future !== f) { c.release(); return@addListener }
            controller = c
            c.addListener(listener)
            sync()
            pending.toList().forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(context))

        ticker = scope.launch {
            while (isActive) {
                controller?.let { c ->
                    if (c.isPlaying) {
                        _state.update { it.copy(positionMs = c.currentPosition, durationMs = c.duration.coerceAtLeast(0)) }
                    }
                }
                delay(500)
            }
        }
    }

    fun disconnect() {
        ticker?.cancel()
        ticker = null
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }

    // ---- Demo mode: a pretend "now playing" for design checks; no audio, nothing touches the real player ----
    @Volatile private var demo = false

    fun startDemo(songs: List<Song>) {
        if (songs.isEmpty()) return
        demo = true
        val s = songs.first()
        _state.value = PlayerUiState(
            currentId = s.id, title = s.title, artist = s.artist, album = s.album,
            isPlaying = true, positionMs = 84_000, durationMs = 221_000,
            upNext = songs.drop(1).take(8).mapIndexed { i, x -> QueueEntry(i + 1, x.id, x.title, x.artist) },
        )
    }
