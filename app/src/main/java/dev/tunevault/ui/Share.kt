package dev.tunevault.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import dev.tunevault.app
import dev.tunevault.data.Account
import dev.tunevault.data.Recommender
import dev.tunevault.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Share a song as a link, optionally from a moment in it. The link opens the web app, or this app when it's
 * installed, and plays the song from that point, then similar songs.
 */
object Share {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun link(song: Song, atSec: Long = 0) =
        "${Account.SERVER}/moment?s=${Uri.encode(song.id)}" + if (atSec >= 1) "&t=$atSec" else ""

    /** [atSec] is a time in the song file (not counting skipped silence). */
    fun send(context: Context, song: Song, atSec: Long = 0) {
        val text = "Listen to ${song.title} by ${song.artist} on Cove\n${link(song, atSec)}"
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "${song.title} · ${song.artist}")
            .putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Share song").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Where the current song is, in seconds of the file, for sharing "from here". */
    fun nowSec(context: Context, song: Song): Long =
        ((context.app.player.positionNow() / 1000.0) + song.leadSec).toLong()

    /** Opened from a shared link: https://cove-music.vercel.app/moment?s=<id>&t=<seconds> */
    fun handle(context: Context, intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW || data.path?.trimEnd('/') != "/moment") return
        intent.data = null // handled once, not again on rotation
        val id = data.getQueryParameter("s") ?: return
        val at = data.getQueryParameter("t")?.toLongOrNull() ?: 0L
        val app = context.app
        scope.launch {
            var songs = app.library.songs.value
            var waited = 0
            while (songs.isEmpty() && waited < 80) { delay(100); waited++; songs = app.library.songs.value }
            val song = songs.firstOrNull { it.id == id }
            if (song == null) {
                Toast.makeText(context, if (songs.isEmpty()) "Couldn't load the library" else "That song isn't in the library anymore", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val similar = Recommender.radio(song, songs, app.library.user.value).filter { it.id != song.id }
            app.player.play(listOf(song) + similar)
            if (at > 0) {
                delay(400)
                app.player.seekTo(((at - song.leadSec) * 1000).toLong().coerceAtLeast(0))
            }
        }
    }
}
