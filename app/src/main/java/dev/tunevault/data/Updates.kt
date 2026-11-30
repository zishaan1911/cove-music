package dev.tunevault.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.tunevault.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** What the publish script writes to app.json in the TuneVault Drive folder. */
@Serializable
data class AppRelease(
    val versionCode: Int,
    val versionName: String,
    val apkId: String,
    val notes: String = "",
    val size: Long = 0,
)

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
    data class Ready(val release: AppRelease, val apk: File) : UpdateState
    data class Failed(val release: AppRelease, val message: String) : UpdateState
}

/** Checks the Drive folder for a newer TuneVault and installs it on request. */
object Updates {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var dismissedCode = 0

    suspend fun check() {
        if (!Drive.available) return
        val release = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString(AppRelease.serializer(), Drive.findText("app.json") ?: return@runCatching null) }.getOrNull()
        } ?: return
        if (release.versionCode > BuildConfig.VERSION_CODE && release.versionCode != dismissedCode && _state.value is UpdateState.None) {
            _state.value = UpdateState.Available(release)
        }
    }

    fun dismiss() {
        (_state.value as? UpdateState.Available)?.let { dismissedCode = it.release.versionCode }
        _state.value = UpdateState.None
    }

    suspend fun download(context: Context, release: AppRelease) = withContext(Dispatchers.IO) {
        val out = File(context.cacheDir, "updates/TuneVault-${release.versionName}.apk").apply { parentFile?.mkdirs() }
        try {
            _state.value = UpdateState.Downloading(release, 0f)
            val conn = URL(Drive.fileUrl(release.apkId)).openConnection() as HttpURLConnection
            conn.setRequestProperty("Authorization", "Bearer ${Drive.tokenBlocking()}")
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            if (conn.responseCode !in 200..299) error("download failed (${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.size
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) _state.value = UpdateState.Downloading(release, (done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            conn.disconnect()
            _state.value = UpdateState.Ready(release, out)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(release, e.message ?: "download failed")
        }
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from TuneVault. */
    fun install(context: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
