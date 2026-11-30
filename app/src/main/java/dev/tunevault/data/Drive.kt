package dev.tunevault.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * Reads the TuneVault folder in the music Google account, signing in as the app's own
 * read-only service account (key bundled in assets). The phone never asks anyone to log in.
 */
object Drive {
    private val json = Json { ignoreUnknownKeys = true }
    private const val SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    private const val API = "https://www.googleapis.com/drive/v3"

    @Serializable private data class Key(
        val client_email: String,
        val private_key: String,
        val token_uri: String = "https://oauth2.googleapis.com/token",
    )
    @Serializable private data class TokenResponse(val access_token: String, val expires_in: Long = 3600)
    @Serializable private data class FileList(val files: List<FileRef> = emptyList())
    @Serializable private data class FileRef(val id: String)
    @Serializable private data class Index(val songs: List<IndexSong> = emptyList())
    @Serializable private data class IndexSong(
        val id: String,
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val albumArtist: String = "",
        val track: Int = 0,
        val disc: Int = 0,
        val size: Long = 0,
        val art: String? = null,
        val genre: String = "",
        val year: Int = 0,
        val added: Long = 0,
        val duration: Double = 0.0,
        val lyrics: String? = null,
        val lang: String = "",
        val lead: Double = 0.0,
        val trail: Double = 0.0,
    )

    private var key: Key? = null
    private var token: String? = null
    private var expiresAt = 0L

    fun init(context: Context) {
        key = runCatching {
            context.assets.open("service_account.json").bufferedReader().use {
                json.decodeFromString(Key.serializer(), it.readText())
            }
        }.getOrNull()
    }

    val available: Boolean get() = key != null

    fun fileUrl(id: String) = "$API/files/${Uri.encode(id)}?alt=media"

    fun isDriveUrl(host: String?) = host == "www.googleapis.com"

    /** A valid access token, fetching a new one if needed. Blocks: call off the main thread. */
    @Synchronized
    fun tokenBlocking(): String {
        val now = System.currentTimeMillis()
        token?.let { if (now < expiresAt) return it }
        val k = key ?: throw SourceException("This build of Cove has no Google Drive key.")

        val b64 = Base64.getUrlEncoder().withoutPadding()
        val iat = now / 1000
        val header = b64.encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val claims = b64.encodeToString(
            """{"iss":"${k.client_email}","scope":"$SCOPE","aud":"${k.token_uri}","iat":$iat,"exp":${iat + 3600}}""".toByteArray()
        )
        val pem = k.private_key.replace(Regex("-----[A-Z ]+-----"), "").replace(Regex("\\s"), "")
        val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update("$header.$claims".toByteArray())
            b64.encodeToString(sign())
        }

        val conn = URL(k.token_uri).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", "UTF-8") +
                "&assertion=$header.$claims.$sig"
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode !in 200..299) {
                throw SourceException("Google refused the app's Drive key (error ${conn.responseCode}).")
            }
            val t = json.decodeFromString(TokenResponse.serializer(), conn.inputStream.bufferedReader().use { it.readText() })
            token = t.access_token
            expiresAt = now + (t.expires_in - 120) * 1000
            return t.access_token
        } finally {
            conn.disconnect()
        }
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer ${tokenBlocking()}")
            if (conn.responseCode !in 200..299) throw SourceException("Google Drive returned error ${conn.responseCode}.")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Newest file with this exact name in the shared folder, as text; null if there is none. */
    fun findText(name: String): String? {
        val q = Uri.encode("name = '${name.replace("'", "\\'")}' and trashed = false")
        val id = json.decodeFromString(
            FileList.serializer(),
            get("$API/files?q=$q&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id)"),
        ).files.firstOrNull()?.id ?: return null
        return get(fileUrl(id))
    }

    /** Downloads a small text file (e.g. lyrics) from the TuneVault folder. */
    suspend fun fetchText(fileId: String): String = withContext(Dispatchers.IO) { get(fileUrl(fileId)) }

    /** Reads library.json, the index the PC uploader keeps in the TuneVault folder. */
    suspend fun listSongs(): List<Song> = withContext(Dispatchers.IO) {
        val q = Uri.encode("name = 'library.json' and trashed = false")
        val found = json.decodeFromString(
            FileList.serializer(),
            get("$API/files?q=$q&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id)"),
        ).files.firstOrNull()
            ?: throw SourceException("No songs in Google Drive yet. Upload some with the Cove uploader on your PC.")
        val index = json.decodeFromString(Index.serializer(), get(fileUrl(found.id)))
        index.songs.mapIndexed { position, s ->
            val artist = s.artist.ifBlank { "Unknown artist" }
            Song(
                genre = s.genre,
                year = s.year,
                // Older uploads have no date: keep their upload order (tiny values sort as oldest).
                addedAt = if (s.added > 0) s.added else position.toLong(),
                durationSec = s.duration,
                lyricsId = s.lyrics,
                language = s.lang,
                leadSec = s.lead,
                trailSec = s.trail,
                id = s.id,
                title = s.title.ifBlank { "Untitled" },
                artist = artist,
                album = s.album.ifBlank { "Unknown album" },
                track = s.track,
                disc = s.disc,
                path = s.id,
                artPath = s.art,
                size = s.size,
                albumArtist = s.albumArtist.takeIf { it.isNotBlank() && it != artist } ?: "",
            )
        }.sortedWith(
            compareBy<Song>({ it.albumOwner.lowercase() }, { it.album.lowercase() }, { it.disc }, { it.track }, { it.title.lowercase() })
        )
    }
}
