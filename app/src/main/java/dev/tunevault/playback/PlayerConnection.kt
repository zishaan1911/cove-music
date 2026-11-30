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
        // Skip the silence at both ends, so one song runs straight into the next.
        .apply {
            val endSec = if (trailSec > 0 && durationSec > trailSec + leadSec + 5) durationSec - trailSec else 0.0
            if (leadSec > 0 || endSec > 0) setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs((leadSec * 1000).toLong())
                    .apply { if (endSec > 0) setEndPositionMs((endSec * 1000).toLong()) }
                    .build()
            )
        }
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

    private fun withController(block: (MediaController) -> Unit) {
        if (demo) {
            _state.update { it.copy(isPlaying = !it.isPlaying) } // only play/pause does anything in demo mode
            return
        }
        val c = controller
        if (c != null) block(c) else {
            pending += block
            connect()
        }
    }

    // ---- Commands ----

    fun play(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty() || demo) return
        val cfg = settings.config.value
        val items = songs.map { it.toMediaItem(cfg) }
        withController { c ->
            c.shuffleModeEnabled = shuffle
            val start = if (shuffle) Random.nextInt(items.size) else startIndex.coerceIn(0, items.lastIndex)
            c.setMediaItems(items, start, 0)
            c.prepare()
            c.play()
        }
        _state.update { it.copy(error = null) }
    }

    fun playNext(song: Song) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song))
        else c.addMediaItem(c.currentMediaItemIndex + 1, song.toMediaItem(settings.config.value))
    }

    fun addToQueue(song: Song) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song))
        else c.addMediaItem(song.toMediaItem(settings.config.value))
    }

    /** Pauses if something is playing; never starts a connection just for this. */
    fun pauseIfPlaying() { controller?.let { if (it.isPlaying) it.pause() } }

    fun togglePlay() = withController { c ->
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
            c.play()
        }
    }

    fun next() = withController { c ->
        c.seekToNext()
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    fun previous() = withController { c ->
        c.seekToPrevious()
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    fun seekTo(ms: Long) = withController { c ->
        c.seekTo(ms)
        _state.update { it.copy(positionMs = ms) }
    }

    fun jumpTo(index: Int) = withController { c ->
        c.seekToDefaultPosition(index)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    fun removeFromQueue(index: Int) = withController { it.removeMediaItem(index) }

    /** Moves a queued song (by playlist position). Used by drag-to-reorder with shuffle off. */
    fun moveInQueue(from: Int, to: Int) = withController {
        if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount) it.moveMediaItem(from, to)
    }

    /** Current play position, read on demand (e.g. for synced lyrics). */
    fun positionNow(): Long = controller?.currentPosition ?: _state.value.positionMs

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // ---- State ----

    private fun sync() {
        if (demo) return
        val c = controller ?: return
        val item = c.currentMediaItem
        val own = item?.mediaMetadata
        val merged = c.mediaMetadata // includes tags read from the file itself

        val upNext = mutableListOf<QueueEntry>()
        val timeline = c.currentTimeline
        if (!timeline.isEmpty && c.currentMediaItemIndex != C.INDEX_UNSET) {
            var i = timeline.getNextWindowIndex(c.currentMediaItemIndex, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && upNext.size < 200) {
                val md = c.getMediaItemAt(i).mediaMetadata
                upNext += QueueEntry(i, c.getMediaItemAt(i).mediaId, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty())
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
            }
        }

        _state.update {
            it.copy(
                currentId = item?.mediaId,
                title = (own?.title ?: merged.title)?.toString().orEmpty(),
                artist = (own?.artist ?: merged.artist)?.toString().orEmpty(),
                album = (own?.albumTitle ?: merged.albumTitle)?.toString().orEmpty(),
                artUri = own?.artworkUri?.toString(),
                artData = merged.artworkData,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                positionMs = c.currentPosition,
                durationMs = c.duration.coerceAtLeast(0),
                shuffle = c.shuffleModeEnabled,
                repeatMode = c.repeatMode,
                upNext = upNext,
                error = if (c.playerError == null) null else it.error,
            )
        }
    }

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "GitHub couldn't serve this song. Check the file still exists, or your token for a private repo."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "No connection. Songs you've played before still work offline."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
            "This file's format can't be played."
        else -> "Playback error: ${e.errorCodeName}"
    }
}
