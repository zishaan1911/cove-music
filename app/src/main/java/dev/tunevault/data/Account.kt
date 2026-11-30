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
