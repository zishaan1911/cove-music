package dev.tunevault.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** Talks to a Navidrome server through the Subsonic API. */
object Navidrome {
    private val json = Json { ignoreUnknownKeys = true }
    private const val PAGE = 500

    @Serializable private data class Envelope(@SerialName("subsonic-response") val r: Body)
    @Serializable private data class Body(
        val status: String = "",
        val error: Err? = null,
        val searchResult3: SearchResult? = null,
    )
    @Serializable private data class Err(val code: Int = 0, val message: String = "")
    @Serializable private data class SearchResult(val song: List<NdSong> = emptyList())
    @Serializable private data class NdSong(
        val id: String,
        val title: String = "",
        val artist: String? = null,
        val album: String? = null,
        val track: Int? = null,
        val discNumber: Int? = null,
        val coverArt: String? = null,
        val size: Long? = null,
        val displayAlbumArtist: String? = null,
    )

    fun normalizeServer(input: String): String {
        var s = input.trim().trimEnd('/')
        if (s.isNotEmpty() && !s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return s
    }

    /** Subsonic token auth: the server checks md5(password + salt). */
    fun tokenFor(password: String): Pair<String, String> {
        val bytes = ByteArray(9).also { SecureRandom().nextBytes(it) }
        val salt = bytes.joinToString("") { "%02x".format(it) }
        val md5 = MessageDigest.getInstance("MD5").digest((password + salt).toByteArray())
        return md5.joinToString("") { "%02x".format(it) } to salt
    }

    private fun auth(c: SourceConfig) =
        "u=${Uri.encode(c.username)}&t=${c.ndToken}&s=${c.ndSalt}&v=1.16.1&c=TuneVault&f=json"

    fun streamUrl(c: SourceConfig, songId: String) =
        "${c.serverUrl}/rest/stream?id=${Uri.encode(songId)}&${auth(c)}"

    fun coverUrl(c: SourceConfig, coverId: String) =
        "${c.serverUrl}/rest/getCoverArt?id=${Uri.encode(coverId)}&size=600&${auth(c)}"

    private suspend fun call(c: SourceConfig, endpoint: String, params: String = ""): Body = withContext(Dispatchers.IO) {
        val url = URL("${c.serverUrl}/rest/$endpoint?${auth(c)}${if (params.isEmpty()) "" else "&$params"}")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            val code = conn.responseCode
            if (code !in 200..299) throw SourceException("Your server returned error $code. Check the server address.")
            val body = json.decodeFromString(Envelope.serializer(), conn.inputStream.bufferedReader().use { it.readText() }).r
            if (body.status != "ok") {
                throw SourceException(
                    when (body.error?.code) {
                        40 -> "Wrong username or password."
                        else -> body.error?.message?.ifBlank { null } ?: "The server refused the request."
                    }
                )
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    suspend fun ping(c: SourceConfig) { call(c, "ping") }
