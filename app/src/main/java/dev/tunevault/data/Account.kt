package dev.tunevault.data

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sign in with Google + sync. Likes, playlists, plays and taste follow the person across the
 * Android app, the desktop app and the web app. The TuneVault server merges devices (newest
 * like/unlike and playlist edit win; play counts add up per device).
 */
object Account {
    const val SERVER = "https://cove-music.vercel.app"
    /** Public "Sign in with Google" web client id (not a secret); Android asks Google for a token addressed to it. */
    private const val WEB_CLIENT_ID = "929642697090-vn8tj13ugrh4u4qtj0qbld7uj51hmhcg.apps.googleusercontent.com"

    data class User(val name: String, val email: String, val picture: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var library: LibraryRepository
    private var pending: Job? = null

    private val _user = MutableStateFlow<User?>(null)
    val user: StateFlow<User?> = _user.asStateFlow()
    private val _lastSync = MutableStateFlow(0L)
    val lastSync: StateFlow<Long> = _lastSync.asStateFlow()

    private val token: String get() = prefs.getString("token", "") ?: ""

    fun init(context: Context, lib: LibraryRepository) {
        prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
        library = lib
        if (token.isNotBlank()) {
            _user.value = User(prefs.getString("name", "") ?: "", prefs.getString("email", "") ?: "", prefs.getString("picture", "") ?: "")
        }
        lib.onChanged = { schedule() }
    }

    /** Shows Android's Google sign-in sheet. Returns an error message, or null on success or when cancelled. */
    suspend fun signIn(activity: Activity): String? {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(WEB_CLIENT_ID).build())
            .build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (e: GetCredentialCancellationException) {
            return null
        } catch (e: GetCredentialException) {
            return "Google sign-in didn't work (${e.type.substringAfterLast('.')}). If you aren't on the app's test-user list, ask whoever runs Cove to add you."
        }
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return "Google sign-in returned something unexpected."
        }
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        return withContext(Dispatchers.IO) {
            runCatching {
                val (code, body) = http("POST", "/api/auth/google", buildJsonObject { put("credential", idToken); put("device", library.deviceId) }.toString(), auth = false)
                val j = json.parseToJsonElement(body).jsonObject
                if (code !in 200..299) return@runCatching j["error"]?.jsonPrimitive?.contentOrNull ?: "Sign-in failed."
                val u = j["user"]!!.jsonObject
                val user = User(u.str("name"), u.str("email"), u.str("picture"))
                prefs.edit().putString("token", j.str("token")).putString("name", user.name)
                    .putString("email", user.email).putString("picture", user.picture).apply()
                _user.value = user
                sync()
                null
            }.getOrElse { "Couldn't reach Cove. Check your connection." }
        }
    }

    /** Tells the library owner this phone opened TuneVault without signing in (phone model and app version only). */
    fun hello() {
        if (token.isNotBlank() || library.demo) return
        scope.launch {
            runCatching {
                val body = buildJsonObject {
                    put("device", library.deviceId)
                    put("platform", "Android · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".take(40))
                    put("app", "Android app ${dev.tunevault.BuildConfig.VERSION_NAME}")
                }.toString()
                http("POST", "/api/hello", body, auth = false)
            }
        }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        runCatching { http("DELETE", "/api/auth/me", null) }
        prefs.edit().remove("token").remove("name").remove("email").remove("picture").apply()
        _user.value = null
    }

    /** Sends this phone's data, gets everyone's merged data back. Safe to call any time. */
    suspend fun sync() {
        if (token.isBlank() || library.demo) return
        lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = buildJsonObject { put("data", toSync(library.user.value, library.deviceId)) }.toString()
                    val (code, resp) = http("PUT", "/api/sync", body)
                    if (code == 401) { signOut(); return@runCatching }
                    if (code !in 200..299) return@runCatching
                    val data = json.parseToJsonElement(resp).jsonObject["data"]?.jsonObject ?: return@runCatching
                    library.replaceUser(fromSync(data, library.user.value))
                    _lastSync.value = System.currentTimeMillis()
                }
            }
        }
    }

    /** Batches quick changes (e.g. several likes) into one sync a few seconds later. */
    fun schedule() {
        if (token.isBlank()) return
        pending?.cancel()
        pending = scope.launch { delay(3000); sync() }
    }

    // ---- conversion to/from the server's format ----

    private fun toSync(u: UserData, deviceId: String): JsonObject = buildJsonObject {
        val now = System.currentTimeMillis()
        putJsonObject("likes") {
            u.likeTs.forEach { (id, t) -> put(id, t) }
            u.liked.forEachIndexed { i, id -> if ((u.likeTs[id] ?: 0) <= 0) put(id, now - i) } // likes from before signing in
        }
        putJsonObject("playlists") {
            u.playlists.forEach { p ->
                putJsonObject(p.id) {
                    put("name", p.name)
                    putJsonArray("songIds") { p.songIds.forEach { add(JsonPrimitive(it)) } }
                    put("createdAt", p.createdAt)
                    put("updatedAt", if (p.updatedAt > 0) p.updatedAt else maxOf(p.createdAt, 1))
                }
            }
            u.deletedPlaylists.forEach { (id, t) ->
                if (u.playlists.none { it.id == id }) putJsonObject(id) { put("deleted", true); put("updatedAt", t) }
            }
        }
        putJsonObject("plays") {
            val byDevice = u.playsByDevice.ifEmpty { mapOf(deviceId to u.plays) } // plays from before signing in
            byDevice.forEach { (dev, counts) -> putJsonObject(dev) { counts.forEach { (id, n) -> put(id, n) } } }
        }
        put("history", buildJsonArray {
            u.history.forEach { e -> add(buildJsonObject { put("id", e.id); put("at", e.at); put("d", e.d.ifBlank { deviceId }) }) }
        })
        putJsonObject("taste") {
            put("onboarded", u.onboarded)
            putJsonArray("favArtists") { u.favArtists.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("favGenres") { u.favGenres.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("favLanguages") { u.favLanguages.forEach { add(JsonPrimitive(it)) } }
            put("updatedAt", u.tasteAt)
        }
    }

    private fun fromSync(d: JsonObject, local: UserData): UserData {
        val likeTs = d.obj("likes").mapValues { it.value.jsonPrimitive.longOrNull ?: 0L }
        val pls = d.obj("playlists")
        val playlists = pls.filter { it.value.jsonObject["deleted"]?.jsonPrimitive?.booleanOrNull != true }.map { (id, v) ->
            val o = v.jsonObject
            Playlist(id, o.str("name").ifBlank { "My playlist" }, o.arr("songIds").map { it.jsonPrimitive.content }, o.long("createdAt"), o.long("updatedAt"))
        }.sortedBy { it.createdAt }
        val deleted = pls.filter { it.value.jsonObject["deleted"]?.jsonPrimitive?.booleanOrNull == true }
            .mapValues { it.value.jsonObject.long("updatedAt") }
        val byDevice = d.obj("plays").mapValues { (_, v) -> v.jsonObject.mapValues { it.value.jsonPrimitive.intOrNull ?: 0 } }
        val totals = HashMap<String, Int>()
        byDevice.values.forEach { m -> m.forEach { (id, n) -> totals[id] = (totals[id] ?: 0) + n } }
        val history = (d["history"] as? JsonArray).orEmpty().map { val o = it.jsonObject; PlayEvent(o.str("id"), o.long("at"), o.str("d")) }
        val recent = history.asReversed().map { it.id }.distinct().take(50)
        var u = local.copy(
            likeTs = likeTs,
            liked = likeTs.filter { it.value > 0 }.entries.sortedByDescending { it.value }.map { it.key },
            playlists = playlists, deletedPlaylists = deleted,
            playsByDevice = byDevice, plays = totals,
            history = history, recent = recent,
        )
        val t = d["taste"] as? JsonObject
        val tAt = t?.long("updatedAt") ?: 0L
        if (t != null && tAt > 0 && tAt >= local.tasteAt) {
            u = u.copy(
                onboarded = t["onboarded"]?.jsonPrimitive?.booleanOrNull ?: u.onboarded,
                favArtists = t.arr("favArtists").map { it.jsonPrimitive.content },
                favGenres = t.arr("favGenres").map { it.jsonPrimitive.content },
                favLanguages = t.arr("favLanguages").map { it.jsonPrimitive.content },
                tasteAt = tAt,
            )
        }
        return u
    }

    private fun http(method: String, path: String, body: String?, auth: Boolean = true): Pair<Int, String> {
        val conn = URL(SERVER + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("content-type", "application/json")
            if (auth && token.isNotBlank()) conn.setRequestProperty("authorization", "Bearer $token")
            if (body != null) { conn.doOutput = true; conn.outputStream.use { it.write(body.toByteArray()) } }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.obj(k: String) = (this[k] as? JsonObject) ?: JsonObject(emptyMap())
    private fun JsonObject.arr(k: String) = (this[k] as? JsonArray) ?: JsonArray(emptyList())
}
