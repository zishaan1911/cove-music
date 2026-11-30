package dev.tunevault.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import dev.tunevault.app
import dev.tunevault.widget.NowPlayingWidget
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.os.Build
import androidx.annotation.RequiresApi
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Runs the player in the background. Media3 turns this into a foreground service with a
 * media notification, lock-screen controls, Bluetooth/headset buttons and audio focus handling.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val app = applicationContext.app

        // Downloaded songs first (read-only, never evicted), then the 1 GB play cache, then the network.
        val streamed = CacheDataSource.Factory()
            .setCache(app.audioCache)
            .setUpstreamDataSourceFactory(app.authedHttpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val cached = CacheDataSource.Factory()
            .setCache(app.downloadCache)
            .setUpstreamDataSourceFactory(streamed)
            .setCacheWriteDataSinkFactory(null)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(cached))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val openApp = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        session = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                // Media items arriving from a controller may lose their URI; restore it.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { item ->
                        val uri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
                        if (uri != null) item.buildUpon().setUri(uri).setCustomCacheKey(item.mediaId).build() else item
                    }.toMutableList()
                )
            })
            // Load notification / lock-screen art through the same signed-in connection as songs
            // (Drive needs a token; the default loader would get "403 Forbidden").
            .setBitmapLoader(
                CacheBitmapLoader(DataSourceBitmapLoader(DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(), app.authedHttpFactory))
            )
            .apply { if (openApp != null) setSessionActivity(openApp) }
            .build()

        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    )
                ) updateWidget(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                autoStarted = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // "End of song" sleep timer did its job.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    player.pauseAtEndOfMediaItems = false
                    app.playback.cancelSleep()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) = applyEq(audioSessionId, app.playback.settings.value)
        })

        // Sleep timer "end of song" maps straight onto the player.
        scope.launch {
            app.playback.sleep.collectLatest { player.pauseAtEndOfMediaItems = it.endOfSong }
        }
        // Equalizer follows the saved settings.
        scope.launch {
            app.playback.settings.collectLatest { applyEq(player.audioSessionId, it) }
        }
        // Volume ticker: fades at song edges and a gentle fade-out before the sleep timer pauses.
        scope.launch {
            while (isActive) {
                delay(100)
                tick(player)
            }
        }
    }
