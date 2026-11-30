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
