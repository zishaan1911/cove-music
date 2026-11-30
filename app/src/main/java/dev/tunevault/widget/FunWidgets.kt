package dev.tunevault.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.view.KeyEvent
import android.widget.RemoteViews
import coil.imageLoader
import coil.request.ImageRequest
import dev.tunevault.MainActivity
import dev.tunevault.R
import dev.tunevault.app
import dev.tunevault.data.MusicSource
import dev.tunevault.data.Song
import dev.tunevault.data.UserData
import dev.tunevault.data.artistNames
import dev.tunevault.playback.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** Vinyl: the song playing now as a record, its cover as the label. Tap the record to play/pause. */
class VinylWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = FunWidgets.vinylAgain(context)
}

/** Song of the Day: one song you love but haven't played lately, a new one each day. Tap to play it. */
class SongOfDayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = FunWidgets.refresh(context)
}

/** Listening stats: minutes this week, your listening streak and top artist. */
class StatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = FunWidgets.refresh(context)
}

/** Surprise Me: one tap plays a random mix. */
class SurpriseWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = FunWidgets.surprise(context)
}

object FunWidgets {
    const val EXTRA_ACTION = "tv_widget_action"
    const val EXTRA_SONG = "tv_widget_song"
    const val ACTION_PLAY_SONG = "play_song"
    const val ACTION_SURPRISE = "surprise"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private const val ACCENT = 0xFF1ED45E.toInt()
    private var vinylState: Triple<String?, String?, Boolean> = Triple(null, null, false)
    private var vinylArt: Bitmap? = null
    private var vinylAngle = 0f

    private fun ids(context: Context, cls: Class<*>) =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, cls))

    private fun openApp(context: Context, code: Int, action: String? = null, songId: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (action != null) intent.putExtra(EXTRA_ACTION, action)
        if (songId != null) intent.putExtra(EXTRA_SONG, songId)
        return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // ---------------- Vinyl ----------------

    /** Called with every song or play-state change (from the Now Playing widget update). */
    fun vinyl(context: Context, title: String?, artist: String?, playing: Boolean, art: Bitmap?) {
        if (title != vinylState.first) vinylAngle = Random.nextFloat() * 360f // a new song lands at a new spot
        vinylState = Triple(title, artist, playing)
        vinylArt = art
        vinylAgain(context)
    }

    fun vinylAgain(context: Context) {
        val ids = ids(context, VinylWidget::class.java)
        if (ids.isEmpty()) return
        val (title, artist, playing) = vinylState
        val views = RemoteViews(context.packageName, R.layout.widget_vinyl).apply {
            setImageViewBitmap(R.id.vinyl_disc, record(vinylArt, vinylAngle, playing))
            setTextViewText(R.id.vinyl_title, title ?: "Cove")
            setTextViewText(R.id.vinyl_artist, artist ?: "Tap the record to play")
            val toggle = Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(ComponentName(context, PlaybackService::class.java))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            setOnClickPendingIntent(R.id.vinyl_disc, PendingIntent.getForegroundService(context, 801, toggle,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            setOnClickPendingIntent(R.id.vinyl_text, openApp(context, 802))
        }
        AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
    }

    /** Draws a record: black grooved disc, the cover as a round label, a spindle hole and a shine. */
    private fun record(art: Bitmap?, angle: Float, playing: Boolean): Bitmap {
        val size = 420
        val c = size / 2f
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(c, c, c, intArrayOf(0xFF1C1C1F.toInt(), 0xFF0A0A0B.toInt(), 0xFF151517.toInt()), floatArrayOf(0.3f, 0.85f, 1f), Shader.TileMode.CLAMP)
        cv.drawCircle(c, c, c - 2, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        var r = c * 0.48f
        var i = 0
        while (r < c - 6) { // grooves
            p.color = if (i % 3 == 0) 0x33FFFFFF else 0x14FFFFFF
            cv.drawCircle(c, c, r, p)
            r += 4.5f; i++
        }
        p.style = Paint.Style.FILL
        val label = c * 0.42f
        if (art != null) {
            val shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = (label * 2) / minOf(art.width, art.height)
            shader.setLocalMatrix(Matrix().apply {
                postTranslate(-art.width / 2f, -art.height / 2f)
                postScale(scale, scale)
                postRotate(angle)
                postTranslate(c, c)
            })
            p.shader = shader
            cv.drawCircle(c, c, label, p)
            p.shader = null
        } else {
            p.color = ACCENT
            cv.drawCircle(c, c, label, p)
        }
        p.color = 0x55000000
        cv.drawCircle(c, c, label * 0.18f, p)
        p.color = 0xFF0A0A0B.toInt()
        cv.drawCircle(c, c, label * 0.09f, p) // spindle hole
        // light catching the vinyl: two soft wedges
        p.shader = RadialGradient(c * 0.55f, c * 0.45f, c * 0.9f, 0x22FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        cv.drawCircle(c, c, c - 2, p)
        p.shader = null
        if (!playing) { // paused: a small play badge on the label
            p.color = 0xCC000000.toInt()
            cv.drawCircle(c, c, label * 0.42f, p)
            p.color = Color.WHITE
            val t = label * 0.2f
            cv.drawPath(android.graphics.Path().apply {
                moveTo(c - t * 0.7f, c - t); lineTo(c + t, c); lineTo(c - t * 0.7f, c + t); close()
            }, p)
        }
        return out
    }

    // ---------------- Surprise Me ----------------

    fun surprise(context: Context) {
        val ids = ids(context, SurpriseWidget::class.java)
        if (ids.isEmpty()) return
        val views = RemoteViews(context.packageName, R.layout.widget_surprise).apply {
            setOnClickPendingIntent(R.id.surprise_root, openApp(context, 803, ACTION_SURPRISE))
        }
        AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
    }

    // ---------------- Song of the Day + Stats ----------------

    /** Redraws the widgets that depend on the library and your listening (cheap; safe to call often). */
    fun refresh(context: Context) {
        val ctx = context.applicationContext
        val songs = ctx.app.library.songs.value
        val user = ctx.app.library.user.value
        stats(ctx, songs, user)
        songOfDay(ctx, songs, user)
        surprise(ctx)
    }

    private fun today() = LocalDate.now()
    private fun dayOf(epochSec: Long) = java.time.Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun stats(context: Context, songs: List<Song>, user: UserData) {
        val ids = ids(context, StatsWidget::class.java)
        if (ids.isEmpty()) return
        val byId = songs.associateBy { it.id }
        val weekStart = today().minusDays(6)
        val week = user.history.filter { !dayOf(it.at).isBefore(weekStart) }
        val minutes = (week.sumOf { byId[it.id]?.durationSec?.takeIf { d -> d > 0 } ?: 210.0 } / 60).toInt()
        val days = user.history.map { dayOf(it.at) }.toHashSet()
        var d = if (today() in days) today() else today().minusDays(1)
        var streak = 0
        while (d in days) { streak++; d = d.minusDays(1) }
        val top = week.mapNotNull { byId[it.id] }.flatMap { it.artistNames }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val views = RemoteViews(context.packageName, R.layout.widget_stats).apply {
            setTextViewText(R.id.stats_minutes, "%,d".format(minutes))
            setTextViewText(R.id.stats_streak, when {
                streak >= 2 -> "🔥 $streak-day streak"
                streak == 1 -> "🔥 Listened today"
                else -> "Play something to start a streak"
            })
            setTextViewText(R.id.stats_top, top?.let { "Top: $it" } ?: "Your top artist shows here")
            setOnClickPendingIntent(R.id.stats_root, openApp(context, 804))
        }
        AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
    }

    /** Liked or often-played songs not heard in the last few days; the same pick all day. */
    fun pickOfTheDay(songs: List<Song>, user: UserData): Song? {
        if (songs.isEmpty()) return null
        val recent = user.history.filter { !dayOf(it.at).isBefore(today().minusDays(3)) }.map { it.id }.toHashSet()
        val loved = (user.liked + user.plays.filterValues { it >= 2 }.keys).toSet()
        val byId = songs.associateBy { it.id }
        val pool = loved.mapNotNull { byId[it] }.filter { it.id !in recent }.sortedBy { it.id }
            .ifEmpty { loved.mapNotNull { byId[it] }.sortedBy { it.id } }
            .ifEmpty { songs.sortedBy { it.id } }
        return pool[Random(today().toEpochDay()).nextInt(pool.size)]
    }

    private var dayArt: Pair<String, Bitmap?>? = null

    private fun songOfDay(context: Context, songs: List<Song>, user: UserData) {
        val ids = ids(context, SongOfDayWidget::class.java)
        if (ids.isEmpty()) return
        val pick = pickOfTheDay(songs, user)
        fun draw(art: Bitmap?) {
            val views = RemoteViews(context.packageName, R.layout.widget_song_of_day).apply {
                setTextViewText(R.id.sod_title, pick?.title ?: "Your song of the day")
                setTextViewText(R.id.sod_artist, pick?.artist ?: "Open Cove to load your library")
                if (art != null) setImageViewBitmap(R.id.sod_art, art) else setImageViewResource(R.id.sod_art, R.drawable.ic_w_note)
                val tap = openApp(context, 805, if (pick != null) ACTION_PLAY_SONG else null, pick?.id)
                setOnClickPendingIntent(R.id.sod_root, tap)
                setOnClickPendingIntent(R.id.sod_play, tap)
            }
            AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
        }
        val cached = dayArt?.takeIf { it.first == pick?.id }
        draw(cached?.second)
        val artPath = pick?.artPath ?: return
        if (cached != null) return
        scope.launch {
            val url = MusicSource.artUrl(context.app.settings.config.value, artPath)
            val result = context.imageLoader.execute(ImageRequest.Builder(context).data(url).size(300).allowHardware(false).build())
            val bmp = (result.drawable as? BitmapDrawable)?.bitmap
            dayArt = pick.id to bmp
            draw(bmp)
        }
    }

    /** What a widget tap asked the app to do (from MainActivity). */
    fun handle(context: Context, intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_ACTION) ?: return
        intent.removeExtra(EXTRA_ACTION)
        val app = context.app
        scope.launch {
            // On a cold start the library is still loading from storage; wait a moment for it.
            var songs = app.library.songs.value
            var waited = 0
            while (songs.isEmpty() && waited < 50) { kotlinx.coroutines.delay(100); waited++; songs = app.library.songs.value }
            if (songs.isEmpty()) return@launch
            when (action) {
                ACTION_PLAY_SONG -> {
                    val id = intent.getStringExtra(EXTRA_SONG)
                    val song = songs.firstOrNull { it.id == id } ?: return@launch
                    app.player.play(listOf(song))
                }
                ACTION_SURPRISE -> {
                    val mixes = app.library.mixes.value.filter { it.songs.size >= 5 }
                    if (mixes.isNotEmpty()) app.player.play(mixes.random().songs, shuffle = true)
                    else app.player.play(songs, shuffle = true)
                }
            }
        }
    }
}
