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

        mediaSources = DefaultMediaSourceFactory(this).setDataSourceFactory(cached)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSources)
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
                autoStarted = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || crossing
                if (!crossing) stopTail() // you skipped or picked a song: the fading one stops now
                crossing = false
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) stopTail() // paused (by you, a call, unplugged headphones...): both songs stop
                // "End of song" sleep timer did its job.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    player.pauseAtEndOfMediaItems = false
                    app.playback.cancelSleep()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyEq(audioSessionId, app.playback.settings.value)
                tail?.setAudioSessionId(audioSessionId) // the fading song shares the equalizer and booster
            }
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

    private fun tick(player: ExoPlayer) {
        val prefs = applicationContext.app.playback
        var vol = 1f
        val fadeMs = prefs.settings.value.fadeSeconds * 1000L
        val dur = player.duration
        val hasNext = player.hasNextMediaItem() && player.repeatMode != Player.REPEAT_MODE_ONE
        // Songs overlap unless there's nothing to overlap with, the song repeats, or the sleep timer stops here.
        val canCross = fadeMs > 0 && hasNext && !player.pauseAtEndOfMediaItems && player.isPlaying
        if (fadeMs > 0 && dur != C.TIME_UNSET && dur > fadeMs * 3) {
            val pos = player.currentPosition
            // Fade in only when the song started by itself (not after you skip or seek mid-song).
            val fadeIn = if (autoStarted) (pos.toFloat() / fadeMs) else 1f
            val oldStyle = !canCross && (player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF)
            val fadeOut = if (oldStyle) ((dur - pos).toFloat() / fadeMs) else 1f
            vol = minOf(1f, fadeIn, fadeOut).coerceIn(0f, 1f)
            if (pos > fadeMs) autoStarted = false
            if (canCross && tail?.isPlaying != true) {
                val left = dur - pos
                val id = player.currentMediaItem?.mediaId
                if (left <= fadeMs + 2000 && id != null && tailReadyFor != id) prepareTail(player, dur - fadeMs)
                if (left <= fadeMs) crossfade(player, dur)
            }
        }
        var sleepVol = 1f
        val sleep = prefs.sleep.value
        if (sleep.untilMs > 0) {
            val left = sleep.untilMs - System.currentTimeMillis()
            if (left <= 0) {
                player.pause()
                prefs.cancelSleep()
            } else if (left < 10_000) {
                sleepVol = left / 10_000f
            }
        }
        vol = minOf(vol, sleepVol)
        if (player.volume != vol) player.volume = vol
        tail?.let { t ->
            if (t.isPlaying) {
                t.volume = (((tailEnd - t.currentPosition).toFloat() / fadeMs.coerceAtLeast(1)).coerceIn(0f, 1f)) * sleepVol
            } else if (tailReadyFor == null || t.playbackState == Player.STATE_ENDED) {
                stopTail()
            }
        }
    }

    // ---- Crossfade: near the end of a song a second player carries on with it, fading out, while the
    // main player (the one the notification and lock screen follow) moves on and fades the next song in.
    private lateinit var mediaSources: DefaultMediaSourceFactory
    private var tail: ExoPlayer? = null
    private var tailReadyFor: String? = null
    private var tailEnd = 0L
    /** Set just before our own move to the next song, so that move doesn't stop the fading one. */
    private var crossing = false

    /** Loads the end of this song a moment early so the overlap starts cleanly. */
    private fun prepareTail(player: ExoPlayer, at: Long) {
        val item = player.currentMediaItem ?: return
        val t = tail ?: ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .build().also { tail = it }
        t.setAudioSessionId(player.audioSessionId)
        t.setMediaItem(item)
        t.playWhenReady = false
        t.prepare()
        t.seekTo(at.coerceAtLeast(0))
        tailReadyFor = item.mediaId
    }

    private fun crossfade(player: ExoPlayer, dur: Long) {
        val id = player.currentMediaItem?.mediaId ?: return
        if (tailReadyFor != id) prepareTail(player, player.currentPosition)
        val t = tail ?: return
        t.seekTo(player.currentPosition)
        t.volume = player.volume
        t.play()
        tailEnd = dur
        crossing = true
        player.seekToNextMediaItem()
    }

    private fun stopTail() {
        tail?.let { if (it.playWhenReady || it.isPlaying) it.pause() }
        tailReadyFor = null
    }

    /** True from an automatic move to the next song until its fade-in finishes. */
    private var autoStarted = false
    private var dp: DynamicsProcessing? = null
    private var eq: Equalizer? = null
    private var loud: LoudnessEnhancer? = null
    private var fxSession = 0

    /**
     * Equalizer, preamp, limiter and volume booster for the player's audio session.
     * Android 9+ gets DynamicsProcessing: our ten bands exactly, a preamp/boost stage and a peak limiter.
     * Older phones (or if that fails) fall back to the phone's own equalizer plus LoudnessEnhancer for the boost.
     */
    private fun applyEq(sessionId: Int, s: PlaybackSettings) {
        val eqOn = s.eqActive
        if ((!eqOn && !s.boostActive) || sessionId == C.AUDIO_SESSION_ID_UNSET) {
            try { dp?.enabled = false } catch (_: Throwable) {}
            try { eq?.enabled = false } catch (_: Throwable) {}
            try { loud?.enabled = false } catch (_: Throwable) {}
            return
        }
        if (fxSession != sessionId) { releaseFx(); fxSession = sessionId }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && applyDynamics(sessionId, s, eqOn)) return
        applyLegacy(sessionId, s, eqOn)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun applyDynamics(sessionId: Int, s: PlaybackSettings, eqOn: Boolean): Boolean = try {
        val n = EQ_FREQS.size
        val d = dp ?: DynamicsProcessing(
            0, sessionId,
            DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, n, false, 0, false, 0, true)
                .setPreferredFrameDuration(10f).build(),
        ).also { dp = it }
        val bands = DynamicsProcessing.Eq(true, true, n)
        for (i in 0 until n) {
            // each band covers up to halfway (in octaves) to the next one
            val top = if (i == n - 1) 20000f else sqrt(EQ_FREQS[i] * EQ_FREQS[i + 1])
            bands.setBand(i, DynamicsProcessing.EqBand(true, top, if (eqOn) s.eqGains[i] else 0f))
        }
        d.setPreEqAllChannelsTo(bands)
        d.setInputGainAllChannelsTo((if (eqOn) s.eqPreamp else 0f) + s.boostDb)
        val limit = s.boostActive || (eqOn && s.eqLimiter)
        d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, limit, 0, 1f, 60f, 10f, -1f, 0f))
        d.enabled = true
        try { eq?.enabled = false; loud?.enabled = false } catch (_: Throwable) {}
        true
    } catch (_: Throwable) {
        try { dp?.release() } catch (_: Throwable) {}
        dp = null
        false
    }

    /** Our ten bands, mapped onto however many bands this phone's equalizer has (by frequency). */
    private fun applyLegacy(sessionId: Int, s: PlaybackSettings, eqOn: Boolean) {
        try {
            if (!eqOn) eq?.enabled = false else {
                val e = eq ?: Equalizer(0, sessionId).also { eq = it }
                val (minMb, maxMb) = e.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
                val ours = EQ_FREQS.map { ln(it) }
                for (b in 0 until e.numberOfBands) {
                    val f = ln((e.getCenterFreq(b.toShort()) / 1000f).coerceAtLeast(20f))
                    val i = ours.indexOfLast { it <= f }
                    val db = s.eqPreamp + when {
                        i < 0 -> s.eqGains.first()
                        i >= ours.lastIndex -> s.eqGains.last()
                        else -> {
                            val t = (f - ours[i]) / (ours[i + 1] - ours[i])
                            s.eqGains[i] + (s.eqGains[i + 1] - s.eqGains[i]) * t
                        }
                    }
                    e.setBandLevel(b.toShort(), (db * 100).toInt().coerceIn(minMb, maxMb).toShort())
                }
                e.enabled = true
            }
        } catch (_: Throwable) {
            // Some phones don't allow app equalizers (or another app holds it); playback carries on.
        }
        try {
            if (!s.boostActive) loud?.enabled = false else {
                val l = loud ?: LoudnessEnhancer(sessionId).also { loud = it }
                l.setTargetGain(s.boostDb * 100)
                l.enabled = true
            }
        } catch (_: Throwable) {}
    }

    private fun releaseFx() {
        try { dp?.release() } catch (_: Throwable) {}
        try { eq?.release() } catch (_: Throwable) {}
        try { loud?.release() } catch (_: Throwable) {}
        dp = null; eq = null; loud = null
    }

    private val scope = MainScope()
    private var widgetJob: Job? = null
    private var widgetArtKey: Any? = null
    private var widgetArt: Bitmap? = null

    /** Pushes the current song to the home-screen widget, loading small cover art in the background. */
    private fun updateWidget(player: Player) {
        val md = player.mediaMetadata
        val title = md.title?.toString()
        val artist = md.artist?.toString()
        val playing = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        val artSource: Any? = md.artworkData ?: md.artworkUri
        if (artSource == widgetArtKey || artSource == null) {
            if (artSource == null) widgetArt = null
            NowPlayingWidget.update(this, title, artist, playing, widgetArt)
            return
        }
        NowPlayingWidget.update(this, title, artist, playing, null)
        widgetJob?.cancel()
        widgetJob = scope.launch {
            val result = imageLoader.execute(ImageRequest.Builder(this@PlaybackService).data(artSource).size(192).allowHardware(false).build())
            widgetArt = (result.drawable as? BitmapDrawable)?.bitmap
            widgetArtKey = artSource
            NowPlayingWidget.update(this@PlaybackService, title, artist, playing, widgetArt)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        try { tail?.release() } catch (_: Throwable) {}
        tail = null
        releaseFx()
        session?.player?.let { NowPlayingWidget.update(this, it.mediaMetadata.title?.toString(), it.mediaMetadata.artist?.toString(), false, widgetArt) }
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
