package dev.tunevault.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

class SourceException(message: String) : Exception(message)

object GitHub {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class TreeEntry(val path: String, val type: String, val size: Long? = null)

    @Serializable
    data class TreeResponse(val tree: List<TreeEntry> = emptyList(), val truncated: Boolean = false)

    /** Accepts "owner/repo", "github.com/owner/repo" or a full https URL. */
    fun parseRepo(input: String): Pair<String, String>? {
        val cleaned = input.trim()
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("www.").removePrefix("github.com/")
            .removeSuffix("/").removeSuffix(".git")
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        return if (parts.size >= 2) parts[0] to parts[1] else null
    }

    private fun encodePath(path: String) = path.split('/').joinToString("/") { Uri.encode(it) }

    fun fileUrl(c: SourceConfig, path: String, lfs: Boolean = false): String {
        val host = if (lfs) "https://media.githubusercontent.com/media" else "https://raw.githubusercontent.com"
        return "$host/${Uri.encode(c.owner)}/${Uri.encode(c.repo)}/${encodePath(c.branch)}/${encodePath(path)}"
    }

    fun songUrl(c: SourceConfig, song: Song) = fileUrl(c, song.path, song.lfs)

    /** Lists every file in the repo with a single API call. */
    suspend fun listTree(c: SourceConfig): TreeResponse = withContext(Dispatchers.IO) {
        val url = URL(
            "https://api.github.com/repos/${Uri.encode(c.owner)}/${Uri.encode(c.repo)}" +
                "/git/trees/${encodePath(c.branch)}?recursive=1"
        )
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "TuneVault-Android")
            if (c.token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${c.token}")

            val code = conn.responseCode
            if (code !in 200..299) {
                val rateLimited = conn.getHeaderField("X-RateLimit-Remaining") == "0"
                throw SourceException(
                    when {
                        code == 401 -> "GitHub rejected the token. Check it in Settings."
                        rateLimited -> "GitHub rate limit reached. Add a token in Settings, or try again in an hour."
                        code == 403 -> "GitHub denied access. For a private repo, the token needs read access to Contents."
                        code == 404 -> "Couldn't find ${c.label} (branch '${c.branch}'). If the repo is private, add a token."
                        code == 409 -> "That repository is empty. Upload some songs first."
                        else -> "GitHub returned error $code."
                    }
                )
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            json.decodeFromString(TreeResponse.serializer(), body)
        } finally {
            conn.disconnect()
        }
    }
}
