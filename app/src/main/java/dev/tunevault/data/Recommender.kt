package dev.tunevault.data

import kotlin.math.exp
import kotlin.random.Random

/** An auto-generated playlist shown under "Made for you". */
data class Mix(
    val id: String,
    val title: String,
    val subtitle: String,
    val songs: List<Song>,
) {
    val artPath: String? get() = songs.firstNotNullOfOrNull { it.artPath }
}

/**
 * Builds personal mixes entirely on the phone from your plays, likes, listening sessions
 * and song tags. Nothing is sent anywhere. Mixes refresh daily (Daily Mixes) or weekly (Discover).
 */
object Recommender {
    private const val DAY = 86_400L

    /** Artists you play in the same sitting (within 30 minutes) count as related. */
    private fun relatedArtists(history: List<PlayEvent>, byId: Map<String, Song>): Map<String, Map<String, Double>> {
        val related = HashMap<String, HashMap<String, Double>>()
        var session = mutableListOf<String>()
        var lastAt = 0L
        fun close() {
            val artists = session.distinct()
            for (a in artists) for (b in artists) if (a != b) related.getOrPut(a) { HashMap() }.merge(b, 1.0, Double::plus)
            session = mutableListOf()
        }
        for (e in history.sortedBy { it.at }) {
            if (e.at - lastAt > 30 * 60) close()
            byId[e.id]?.let { session += it.artist }
            lastAt = e.at
        }
        close()
        return related
    }

    /**
     * "Play Similar": a station that starts with [seed] and continues with songs close to it —
     * same artist, artists you play together, same genre and language — nudged by your taste,
     * and spread out so one artist doesn't play twice in a row.
     */
    fun radio(seed: Song, library: List<Song>, user: UserData, size: Int = 50): List<Song> {
        // Same language filter as the mixes, but always keep the seed's own language in.
        val allSongs = if (user.favLanguages.isEmpty()) library
        else library.filter { it.languageLabel in user.favLanguages || it.languageLabel == seed.languageLabel }
        val byId = allSongs.associateBy { it.id }
        val related = relatedArtists(user.history.filter { it.id in byId }, byId)[seed.artist].orEmpty()
        val maxRel = related.values.maxOrNull() ?: 1.0
        val liked = user.liked.toHashSet()
        val rnd = Random(System.currentTimeMillis())
        val scored = allSongs.asSequence().filter { it.id != seed.id }.map { s ->
            var sc = 0.0
            if (s.artist == seed.artist) sc += 3.0
            sc += 2.0 * ((related[s.artist] ?: 0.0) / maxRel)
            if (s.genre.isNotBlank() && s.genre == seed.genre) sc += 1.6
            if (s.language.isNotBlank() && s.language == seed.language) sc += 0.6
            if (s.year > 0 && seed.year > 0 && kotlin.math.abs(s.year - seed.year) <= 3) sc += 0.4
            if (s.id in liked) sc += 0.5
            sc += minOf(user.plays[s.id] ?: 0, 10) * 0.05
            s to sc + rnd.nextDouble() * 0.9 // a little chance so each station is different
        }.filter { it.second > 0.9 }.sortedByDescending { it.second }.take(size * 2).map { it.first }.toList()
        // Spread artists out: never the same artist twice in a row, and at most a few per station.
        val out = mutableListOf(seed)
        val perArtist = HashMap<String, Int>().apply { put(seed.artist, 1) }
        val pool = ArrayDeque(scored)
        while (out.size < size && pool.isNotEmpty()) {
            val pick = pool.firstOrNull { it.artist != out.last().artist && (perArtist[it.artist] ?: 0) < 6 } ?: break
            pool.remove(pick)
            out += pick
            perArtist.merge(pick.artist, 1, Int::plus)
        }
        // Small libraries: top up with whatever fits best so the station doesn't stop early.
        if (out.size < 15) out += scored.filter { it !in out }.take(15 - out.size)
        return out
    }
