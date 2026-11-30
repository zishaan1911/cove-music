package dev.tunevault.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ln
import kotlin.math.roundToInt

/** Ten bands an octave apart, ±12 dB. Same bands and presets as the web and desktop apps. */
val EQ_FREQS = listOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
val EQ_BAND_LABELS = listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
const val EQ_MAX_DB = 12f
const val BOOST_MAX_DB = 12

/** Equalizer preset: gains in dB for the ten bands, plus a preamp (only custom presets set one). */
data class EqPreset(val name: String, val gains: List<Float>, val preamp: Float = 0f)

private fun p(name: String, vararg g: Int) = EqPreset(name, g.map { it.toFloat() })

val EQ_PRESETS = listOf(
    p("Flat", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    p("Bass Boost", 6, 5, 4, 2, 0, 0, 0, 0, 0, 0),
    p("Bass Reducer", -6, -5, -4, -2, 0, 0, 0, 0, 0, 0),
    p("Treble Boost", 0, 0, 0, 0, 0, 0, 1, 3, 5, 6),
    p("Treble Reducer", 0, 0, 0, 0, 0, 0, -1, -3, -5, -6),
    p("Vocal", -3, -2, -1, 0, 2, 4, 4, 3, 1, 0),
    p("Rock", 5, 4, 3, 1, -1, -1, 1, 3, 4, 5),
    p("Pop", -1, 0, 2, 3, 4, 3, 1, 0, -1, -1),
    p("Hip-Hop", 6, 5, 2, 3, -1, -1, 1, 0, 2, 3),
    p("Electronic", 5, 4, 1, 0, -2, 1, 0, 2, 4, 5),
    p("Bollywood", 3, 3, 1, 0, 1, 2, 3, 2, 2, 1),
    p("Acoustic", 3, 3, 2, 1, 1, 1, 2, 3, 2, 1),
    p("Classical", 4, 3, 2, 1, -1, -1, 0, 2, 3, 4),
    p("Jazz", 3, 2, 1, 2, -1, -1, 0, 1, 2, 3),
    p("Loudness", 5, 4, 2, 0, -1, -1, 0, 2, 4, 5),
    p("Podcast", -4, -3, -1, 1, 3, 4, 3, 1, -1, -3),
    p("Small Speakers", 5, 5, 4, 2, 0, -1, 0, 1, 2, 2),
    p("Late Night", -5, -4, -2, 0, 1, 2, 1, 0, -2, -3),
)
private val FLAT = EQ_PRESETS[0].gains

/** Older versions saved five bands (60, 230, 910, 3600, 14000 Hz): spread them over the ten. */
internal fun upgradeGains(g: List<Float>): List<Float> {
    if (g.size == EQ_FREQS.size) return g
    if (g.size != 5) return FLAT
    val old = listOf(60f, 230f, 910f, 3600f, 14000f).map { ln(it) }
    return EQ_FREQS.map { f ->
        val x = ln(f)
        val i = old.indexOfLast { it <= x }
        when {
            i < 0 -> g.first()
            i >= old.lastIndex -> g.last()
            else -> {
                val t = (x - old[i]) / (old[i + 1] - old[i])
                ((g[i] + (g[i + 1] - g[i]) * t) * 2).roundToInt() / 2f
            }
        }
    }
}

data class PlaybackSettings(
    /** Fade out at the end of a song and in at the start of the next; 0 = off. */
    val fadeSeconds: Int = 0,
    /** The equalizer switch; turning it off keeps the bands as they were. */
    val eqOn: Boolean = false,
    val eqPreset: String = "Flat",
    /** Band gains in dB (the preset's, or the person's own when they move a band). */
    val eqGains: List<Float> = FLAT,
    val eqPreamp: Float = 0f,
    /** Limit peaks so boosts don't crackle (always on while the volume booster is). */
    val eqLimiter: Boolean = true,
    /** Volume booster, in dB (0 = off). Works with the equalizer on or off. */
    val boostDb: Int = 0,
    val customPresets: List<EqPreset> = emptyList(),
) {
    val eqActive: Boolean get() = eqOn && (eqGains.any { it != 0f } || eqPreamp != 0f)
    val boostActive: Boolean get() = boostDb > 0
    /** Short summary for the settings row. */
    val soundSummary: String get() = listOfNotNull(eqPreset.takeIf { eqActive }, "Boost +$boostDb dB".takeIf { boostActive })
        .joinToString(" · ").ifEmpty { "Off" }
}
