@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.tunevault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tunevault.data.Song
import dev.tunevault.playback.EQ_BAND_LABELS
import dev.tunevault.playback.EQ_PRESETS
import java.util.Calendar
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import dev.tunevault.playback.BOOST_MAX_DB
import dev.tunevault.playback.EQ_MAX_DB
import kotlin.math.roundToInt

// ---------------- Settings: Playback ----------------

/** Settings block: fade between songs, and a link to the equalizer. */
@Composable
fun PlaybackSection() {
    val app = rememberApp()
    val nav = LocalNav.current
    val s by app.playback.settings.collectAsStateWithLifecycle()
    Text("Playback", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    Text("Fade between songs", style = MaterialTheme.typography.bodyMedium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val options = listOf(0 to "Off", 3 to "3 s", 6 to "6 s", 10 to "10 s")
        options.forEachIndexed { i, (sec, label) ->
            SegmentedButton(
                selected = s.fadeSeconds == sec,
                onClick = { app.playback.setFade(sec) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
    Text(
        "The song fades out as it ends and the next one fades in. Songs follow straight on with no gap either way.",
        style = MaterialTheme.typography.bodySmall, color = Tv.secondary,
    )
    GroupedList {
        Row(
            Modifier.fillMaxWidth().height(52.dp).clickable { nav.navigate(Routes.EQUALIZER) }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.GraphicEq, null, tint = Tv.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text("Equalizer & Volume Boost", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(s.soundSummary, style = MaterialTheme.typography.bodyMedium, color = Tv.secondary)
            Icon(Icons.Filled.ChevronRight, null, tint = Tv.tertiary, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun BackTitle(title: String) {
    val nav = LocalNav.current
    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

// ---------------- Equalizer & volume boost ----------------

private fun dbText(db: Float, unit: Boolean = false): String =
    (if (db > 0) "+" else "") + (if (db % 1f == 0f) "${db.toInt()}" else "$db") + if (unit) " dB" else ""

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerScreen() {
    val app = rememberApp()
    val s by app.playback.settings.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    val presets = EQ_PRESETS + s.customPresets
    val isMine = s.customPresets.any { it.name == s.eqPreset }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = LocalBottomInset.current)) {
        BackTitle("Equalizer")

        // Volume boost: works with the equalizer on or off.
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Volume Boost", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = s.boostDb.toFloat(), onValueChange = { app.playback.setBoost(it.roundToInt()) },
                    valueRange = 0f..BOOST_MAX_DB.toFloat(), steps = BOOST_MAX_DB - 1, modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Tv.accent, activeTrackColor = Tv.accent),
                )
                Text(if (s.boostActive) "+${s.boostDb} dB" else "Off", style = MaterialTheme.typography.bodyMedium, color = Tv.secondary,
                    textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
            }
            Text(
                "Makes quiet songs louder than your phone allows, up to about 4×. Peaks are limited so it doesn't crackle; " +
                    "very high boost can flatten the sound. Mind your ears and speakers.",
                style = MaterialTheme.typography.bodySmall, color = Tv.secondary,
            )
        }

        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Equalizer", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = s.eqOn, onCheckedChange = app.playback::setEqOn,
                colors = SwitchDefaults.colors(checkedTrackColor = Tv.accent, checkedThumbColor = Tv.onAccent))
        }
        Column(Modifier.alpha(if (s.eqOn) 1f else 0.45f)) {
            FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (presets.map { it.name } + if (presets.none { it.name == s.eqPreset }) listOf(s.eqPreset) else emptyList()).forEach { name ->
                    FilterChip(
                        selected = s.eqPreset == name,
                        onClick = { presets.firstOrNull { it.name == name }?.let(app.playback::setPreset) },
                        label = { Text(name) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Tv.accent, selectedLabelColor = Tv.onAccent),
                    )
                }
            }
            EqGraph(s.eqGains, Modifier.padding(horizontal = 16.dp)) { i, db -> if (!s.eqOn) app.playback.setEqOn(true); app.playback.setBand(i, db) }
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Preamp", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(72.dp))
                Slider(
                    value = s.eqPreamp, onValueChange = { app.playback.setPreamp((it * 2).roundToInt() / 2f) },
                    valueRange = -EQ_MAX_DB..EQ_MAX_DB, modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Tv.accent, activeTrackColor = Tv.accent),
                )
                Text(dbText(s.eqPreamp, true), style = MaterialTheme.typography.bodySmall, color = Tv.secondary,
                    textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Prevent distortion", style = MaterialTheme.typography.bodyLarge)
                    Text("Limits peaks so big boosts don't crackle.", style = MaterialTheme.typography.bodySmall, color = Tv.secondary)
                }
                Switch(checked = s.eqLimiter || s.boostActive, enabled = !s.boostActive, onCheckedChange = app.playback::setLimiter,
                    colors = SwitchDefaults.colors(checkedTrackColor = Tv.accent, checkedThumbColor = Tv.onAccent))
            }
        }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { naming = true }) { Text("Save preset", color = Tv.accent) }
            TextButton(onClick = app.playback::resetEq) { Text("Reset", color = Tv.accent) }
            if (isMine) TextButton(onClick = { app.playback.deletePreset(s.eqPreset) }) { Text("Delete preset", color = MaterialTheme.colorScheme.error) }
        }
        Text(
            "Drag a band up to boost it or down to cut it. Boosting a lot? Lower the preamp to keep songs clean. " +
                "If your phone or headphones have their own equalizer, both apply." +
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) " On this Android version some phones limit how far each band can go." else "",
            style = MaterialTheme.typography.bodySmall, color = Tv.secondary, modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
    if (naming) {
        var name by remember { mutableStateOf(if (isMine) s.eqPreset else "") }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save preset") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it.take(30); error = "" }, singleLine = true,
                    label = { Text("Name") }, isError = error.isNotEmpty(), supportingText = { if (error.isNotEmpty()) Text(error) })
            },
            confirmButton = {
                TextButton(onClick = {
                    if (app.playback.savePreset(name)) naming = false
                    else error = if (name.isBlank()) "Give the preset a name" else "That name is a built-in preset"
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

/** Ten vertical band sliders drawn over the curve they make. Drag anywhere in a band's column to set it. */
@Composable
private fun EqGraph(gains: List<Float>, modifier: Modifier = Modifier, onChange: (Int, Float) -> Unit) {
    val n = gains.size
    val accent = Tv.accent
    val track = Tv.tertiary
    val thumb = Tv.label
    val zero = Tv.separator
    val latest by rememberUpdatedState(onChange)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tv.bg).padding(vertical = 10.dp, horizontal = 2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            gains.forEach { Text(dbText(it), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Tv.secondary, textAlign = TextAlign.Center) }
        }
        Canvas(
            Modifier.fillMaxWidth().height(180.dp).pointerInput(n) {
                val pad = 12.dp.toPx()
                fun dbAt(y: Float) = (((0.5f - ((y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)) * 2 * EQ_MAX_DB) * 2).roundToInt() / 2f
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val i = (down.position.x / size.width * n).toInt().coerceIn(0, n - 1)
                    down.consume()
                    latest(i, dbAt(down.position.y))
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        latest(i, dbAt(c.position.y))
                    }
                }
            },
        ) {
            val pad = 12.dp.toPx()
            val h = size.height - 2 * pad
            val col = size.width / n
            fun y(db: Float) = pad + (0.5f - db.coerceIn(-EQ_MAX_DB, EQ_MAX_DB) / (2 * EQ_MAX_DB)) * h
            val mid = y(0f)
            drawLine(zero, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            // smooth curve through the band values (Catmull-Rom), carried flat to both edges
            val pts = listOf(Offset(0f, y(gains.first()))) + gains.mapIndexed { i, g -> Offset(col * (i + 0.5f), y(g)) } +
                listOf(Offset(size.width, y(gains.last())))
            val curve = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 0 until pts.size - 1) {
                    val p0 = pts[maxOf(i - 1, 0)]; val p1 = pts[i]; val p2 = pts[i + 1]; val p3 = pts[minOf(i + 2, pts.size - 1)]
                    cubicTo(p1.x + (p2.x - p0.x) / 6, p1.y + (p2.y - p0.y) / 6, p2.x - (p3.x - p1.x) / 6, p2.y - (p3.y - p1.y) / 6, p2.x, p2.y)
                }
            }
            val area = Path().apply { addPath(curve); lineTo(size.width, mid); lineTo(0f, mid); close() }
            drawPath(area, accent.copy(alpha = 0.15f))
            for (i in 0 until n) {
                val x = col * (i + 0.5f)
                drawLine(track, Offset(x, pad), Offset(x, size.height - pad), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
            drawPath(curve, accent, style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round))
            for (i in 0 until n) {
                val c = Offset(col * (i + 0.5f), y(gains[i]))
                drawCircle(Color.Black.copy(alpha = 0.3f), radius = 10.dp.toPx(), center = c + Offset(0f, 1.dp.toPx()))
                drawCircle(thumb, radius = 9.dp.toPx(), center = c)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            EQ_BAND_LABELS.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Tv.secondary, textAlign = TextAlign.Center) }
        }
    }
}

// ---------------- Listening stats ----------------

private enum class Period(val label: String) { MONTH("This Month"), YEAR("This Year"), ALL("All Time") }

@Composable
fun StatsScreen() {
    val app = rememberApp()
    val user by app.library.user.collectAsStateWithLifecycle()
    val songMap by app.library.songMap.collectAsStateWithLifecycle()
    var periodIdx by rememberSaveable { mutableIntStateOf(0) }
    val period = Period.entries[periodIdx]

    val stats = remember(user.history, songMap, period) { computeStats(user.history.map { it.id to it.at }, songMap, period) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = LocalBottomInset.current)) {
        BackTitle("Listening Stats")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Period.entries.forEachIndexed { i, p ->
                SegmentedButton(selected = periodIdx == i, onClick = { periodIdx = i }, shape = SegmentedButtonDefaults.itemShape(i, Period.entries.size)) { Text(p.label) }
            }
        }
        if (stats.plays == 0) {
            Text(
                "Nothing played ${if (period == Period.ALL) "yet" else period.label.lowercase()}. Stats build up as you listen.",
                color = Tv.secondary, modifier = Modifier.padding(24.dp),
            )
            return@Column
        }
        // Headline card
        Column(
            Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).mesh(stats.title).padding(20.dp),
        ) {
            Text(stats.title, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
            Text("${stats.minutes}", color = androidx.compose.ui.graphics.Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold, lineHeight = 60.sp)
            Text("minutes listened", color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            Text(
                "${stats.plays} plays · ${stats.songsHeard} songs · ${stats.artistsHeard} artists",
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium,
            )
            stats.topArtist?.let {
                Text("Top artist: $it", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }

        if (stats.topSongs.isNotEmpty()) {
            SectionHeader("Top Songs")
            stats.topSongs.forEachIndexed { i, (song, n) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SongRow(song, onClick = { app.player.play(stats.topSongs.map { it.first }, i) }, index = i + 1)
                    }
                    Text("$n×", color = Tv.secondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 16.dp))
                }
            }
        }
        if (stats.topArtists.isNotEmpty()) {
            SectionHeader("Top Artists")
            RankedBars(stats.topArtists)
        }
        if (stats.topGenres.isNotEmpty()) {
            SectionHeader("Top Genres")
            RankedBars(stats.topGenres)
        }
        SectionHeader("When You Listen")
        RankedBars(stats.timeOfDay, keepOrder = true)
    }
}

/** Label + bar + count rows, bars scaled to the biggest value. */
@Composable
private fun RankedBars(rows: List<Pair<String, Int>>, keepOrder: Boolean = false) {
    val max = rows.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    GroupedList(Modifier.padding(horizontal = 20.dp)) {
        rows.forEachIndexed { i, (label, n) ->
            if (i > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!keepOrder) Text("${i + 1}", color = Tv.secondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Tv.separator.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxWidth(n / max.toFloat()).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Tv.accent))
                    }
                }
                Text("$n", color = Tv.secondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

private class Stats(
    val title: String,
    val plays: Int,
    val minutes: Int,
    val songsHeard: Int,
    val artistsHeard: Int,
    val topArtist: String?,
    val topSongs: List<Pair<Song, Int>>,
    val topArtists: List<Pair<String, Int>>,
    val topGenres: List<Pair<String, Int>>,
    val timeOfDay: List<Pair<String, Int>>,
)

/** Everything comes from the play history kept on this device (and synced, if you're signed in). */
private fun computeStats(history: List<Pair<String, Long>>, songMap: Map<String, Song>, period: Period): Stats {
    val cal = Calendar.getInstance()
    val year = cal.get(Calendar.YEAR)
    val monthName = cal.getDisplayName(Calendar.MONTH, Calendar.LONG, java.util.Locale.getDefault()) ?: ""
    cal.set(Calendar.DAY_OF_MONTH, 1); cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
    val monthStart = cal.timeInMillis / 1000
    cal.set(Calendar.MONTH, Calendar.JANUARY)
    val yearStart = cal.timeInMillis / 1000
    val from = when (period) { Period.MONTH -> monthStart; Period.YEAR -> yearStart; Period.ALL -> 0L }
    val events = history.filter { it.second >= from }.mapNotNull { (id, at) -> songMap[id]?.let { it to at } }

    val bySong = events.groupingBy { it.first.id }.eachCount()
    val byArtist = events.groupingBy { it.first.artist }.eachCount()
    val byGenre = events.filter { it.first.genre.isNotBlank() }.groupingBy { it.first.genre }.eachCount()
    val seconds = events.sumOf { (s, _) -> if (s.durationSec > 0) s.durationSec else 210.0 }
    val hourCal = Calendar.getInstance()
    val slots = IntArray(4)
    for ((_, at) in events) {
        hourCal.timeInMillis = at * 1000
        val h = hourCal.get(Calendar.HOUR_OF_DAY)
        slots[when (h) { in 5..11 -> 0; in 12..16 -> 1; in 17..21 -> 2; else -> 3 }]++
    }
    val topArtists = byArtist.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value }
    return Stats(
        title = when (period) { Period.MONTH -> "$monthName $year"; Period.YEAR -> "Your $year so far"; Period.ALL -> "All time" },
        plays = events.size,
        minutes = (seconds / 60).toInt(),
        songsHeard = bySong.size,
        artistsHeard = byArtist.size,
        topArtist = topArtists.firstOrNull()?.first,
        topSongs = bySong.entries.sortedByDescending { it.value }.take(10).mapNotNull { e -> songMap[e.key]?.let { it to e.value } },
        topArtists = topArtists,
        topGenres = byGenre.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
        timeOfDay = listOf("Morning" to slots[0], "Afternoon" to slots[1], "Evening" to slots[2], "Night" to slots[3]),
    )
}
