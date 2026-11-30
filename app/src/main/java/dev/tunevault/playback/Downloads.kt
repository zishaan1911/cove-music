package dev.tunevault.playback

import android.app.Notification
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import dev.tunevault.R
import dev.tunevault.app
import dev.tunevault.data.MusicSource
import dev.tunevault.data.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

/** Tracks which songs are downloaded for offline play, and starts/removes downloads. */
@OptIn(UnstableApi::class)
class Downloads(private val context: Context) {
    private val manager: DownloadManager = context.app.downloadManager
    private val _status = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    val status: StateFlow<Map<String, DownloadStatus>> = _status.asStateFlow()

    init {
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) = reload()
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = reload()
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = reload()
        })
        reload()
    }

    private fun reload() {
        val map = HashMap<String, DownloadStatus>()
        runCatching {
            manager.downloadIndex.getDownloads().use { c ->
                while (c.moveToNext()) {
                    val d = c.download
                    val s = when (d.state) {
                        Download.STATE_COMPLETED -> DownloadStatus.DONE
                        Download.STATE_DOWNLOADING -> DownloadStatus.DOWNLOADING
                        Download.STATE_FAILED -> DownloadStatus.FAILED
                        Download.STATE_REMOVING -> null
                        else -> DownloadStatus.QUEUED
                    }
                    if (s != null) map[d.request.id] = s
                }
            }
        }
        _status.value = map
    }

    fun download(songs: List<Song>) {
        val cfg = context.app.settings.config.value
        songs.filter { _status.value[it.id] != DownloadStatus.DONE }.forEach { s ->
            val request = DownloadRequest.Builder(s.id, Uri.parse(MusicSource.songUrl(cfg, s)))
                .setCustomCacheKey(s.id) // same key the player uses, so playback finds the download
                .setData(s.title.toByteArray())
                .build()
            DownloadService.sendAddDownload(context, TuneVaultDownloadService::class.java, request, false)
        }
    }

    fun remove(songs: List<Song>) {
        songs.forEach { DownloadService.sendRemoveDownload(context, TuneVaultDownloadService::class.java, it.id, false) }
    }
}

/** Runs downloads in the background with a progress notification. */
@OptIn(UnstableApi::class)
class TuneVaultDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID, R.string.downloads_channel, 0,
) {
    private val helper by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun getDownloadManager(): DownloadManager = applicationContext.app.downloadManager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        helper.buildProgressNotification(
            this, R.drawable.ic_download, null,
            "Downloading ${downloads.size} ${if (downloads.size == 1) "song" else "songs"}",
            downloads, notMetRequirements,
        )

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val FOREGROUND_NOTIFICATION_ID = 7001
    }
}
