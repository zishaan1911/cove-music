package dev.tunevault

import dev.tunevault.widget.FunWidgets
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.FlowPreview
import android.app.Application
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import dev.tunevault.data.Account
import dev.tunevault.data.Drive
import dev.tunevault.data.LibraryRepository
import dev.tunevault.data.MusicSource
import dev.tunevault.data.SettingsStore
import dev.tunevault.playback.Downloads
import dev.tunevault.playback.PlaybackPrefs
import dev.tunevault.playback.PlayerConnection
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
@kotlin.OptIn(FlowPreview::class)
class TuneVaultApp : Application(), ImageLoaderFactory {
    lateinit var settings: SettingsStore
        private set
    lateinit var library: LibraryRepository
        private set
    lateinit var player: PlayerConnection
        private set

    lateinit var downloads: Downloads
        private set
    lateinit var playback: PlaybackPrefs
        private set

    private val databaseProvider by lazy { StandaloneDatabaseProvider(this) }

    /** Songs you've streamed are kept here (up to 1 GB) so replays work offline. */
    val audioCache: SimpleCache by lazy {
        SimpleCache(File(cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(1024L * 1024 * 1024), databaseProvider)
    }

    /** Songs you chose to download. Never evicted; lives in app storage, not the cache. */
    val downloadCache: SimpleCache by lazy {
        SimpleCache(File(filesDir, "downloads"), NoOpCacheEvictor(), databaseProvider)
    }

    /**
     * Network access for songs, adding auth where needed. Runs on loader threads, so fetching a fresh
     * Drive token here is fine. GitHub tokens are read fresh each time so Settings changes apply at once;
     * Navidrome URLs carry their own auth.
     */
    val authedHttpFactory: DataSource.Factory by lazy {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("TuneVault-Android")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        ResolvingDataSource.Factory(http) { spec ->
            val host = spec.uri.host.orEmpty()
            val github = MusicSource.authHeader(settings.config.value)
            when {
                Drive.isDriveUrl(host) -> spec.withAdditionalHeaders(mapOf("Authorization" to "Bearer ${Drive.tokenBlocking()}"))
                github != null && host.endsWith("githubusercontent.com") -> spec.withAdditionalHeaders(mapOf("Authorization" to github))
                else -> spec
            }
        }
    }

    val downloadManager: DownloadManager by lazy {
        DownloadManager(this, databaseProvider, downloadCache, authedHttpFactory, Executors.newFixedThreadPool(3))
            .apply { maxParallelDownloads = 3 }
    }

    override fun onCreate() {
        super.onCreate()
        Drive.init(this) // before settings: the default source depends on whether a Drive key is bundled
        settings = SettingsStore(this)
        library = LibraryRepository(this, settings)
        player = PlayerConnection(this, settings, library)
        downloads = Downloads(this)
        playback = PlaybackPrefs(this)
        Account.init(this, library)
        // Song of the Day and Stats widgets follow the library and your listening.
        MainScope().launch {
            combine(library.songs, library.user) { _, _ -> }.debounce(1500).collect { FunWidgets.refresh(this@TuneVaultApp) }
        }
    }

    /** Album art loader that signs Google Drive requests (on Coil's background threads). */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (Drive.isDriveUrl(req.url.host) && Drive.available) {
                        chain.proceed(req.newBuilder().header("Authorization", "Bearer ${Drive.tokenBlocking()}").build())
                    } else {
                        chain.proceed(req)
                    }
                }
                .build()
        }
        .build()
}

val Context.app: TuneVaultApp get() = applicationContext as TuneVaultApp
