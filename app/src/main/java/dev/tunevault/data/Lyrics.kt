package dev.tunevault.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class LyricLine(val timeMs: Long, val text: String)

/** Lyrics for a song: [lines] have timestamps when synced, [plain] otherwise. */
data class Lyrics(val lines: List<LyricLine>, val plain: String, val source: String) {
    val synced: Boolean get() = lines.isNotEmpty()
}

object LyricsRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val memory = HashMap<String, Lyrics?>()
    private val lrcTime = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    @Serializable private data class LrcLib(val syncedLyrics: String? = null, val plainLyrics: String? = null)
    @Serializable private data class Cached(val text: String, val source: String)

    /**
     * Looks for lyrics in this order: in-memory cache, on-phone cache, the lyrics file the uploader put
     * in Drive, and (only if the user turned it on) the free LRCLIB service.
     */
    suspend fun load(context: Context, song: Song, allowOnline: Boolean): Lyrics? = withContext(Dispatchers.IO) {
        memory[song.id]?.let { return@withContext it }
        val cacheFile = File(context.filesDir, "lyrics/${sha1(song.id)}.json")

        val found: Lyrics? = runCatching {
            if (cacheFile.exists()) {
                val c = json.decodeFromString(Cached.serializer(), cacheFile.readText())
                return@runCatching parse(c.text, c.source)
            }
            var text: String? = null
            var source = ""
            if (song.lyricsId != null && Drive.available) {
                text = Drive.fetchText(song.lyricsId)
                source = "From your files"
            }
            if (text.isNullOrBlank() && allowOnline) {
                text = fetchOnline(song)
                source = "Lyrics from LRCLIB"
            }
            if (text.isNullOrBlank()) return@runCatching null
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(json.encodeToString(Cached.serializer(), Cached(text, source)))
            parse(text, source)
        }.getOrNull()

        memory[song.id] = found
        found
    }

    /** Forget a "not found" result, e.g. after turning online lyrics on. */
    fun clearMisses() {
        memory.entries.removeAll { it.value == null }
    }

    fun parse(text: String, source: String): Lyrics {
        val lines = mutableListOf<LyricLine>()
        for (raw in text.lines()) {
            val stamps = lrcTime.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val words = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val (min, sec, frac) = m.destructured
                val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                lines += LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + ms, words)
            }
        }
        lines.sortBy { it.timeMs }
        val plain = if (lines.isNotEmpty()) lines.joinToString("\n") { it.text }
        else text.lines().filterNot { it.trim().matches(Regex("""\[[a-z]+:.*]""")) }.joinToString("\n").trim()
        return Lyrics(lines, plain, source)
    }

    private fun fetchOnline(song: Song): String? {
        val params = buildString {
            append("artist_name=").append(Uri.encode(song.artist))
            append("&track_name=").append(Uri.encode(song.title))
            if (song.album.isNotBlank() && !song.album.startsWith("Unknown")) append("&album_name=").append(Uri.encode(song.album))
            if (song.durationSec > 0) append("&duration=").append(song.durationSec.toInt())
        }
        val conn = URL("https://lrclib.net/api/get?$params").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "TuneVault (personal music player)")
            if (conn.responseCode != 200) return null
            val r = json.decodeFromString(LrcLib.serializer(), conn.inputStream.bufferedReader().use { it.readText() })
            r.syncedLyrics?.takeIf { it.isNotBlank() } ?: r.plainLyrics
        } finally {
            conn.disconnect()
        }
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
