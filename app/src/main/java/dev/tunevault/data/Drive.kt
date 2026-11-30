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
