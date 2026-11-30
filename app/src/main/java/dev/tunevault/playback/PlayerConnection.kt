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
