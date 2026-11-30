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
            byId[e.id]?.let { session += it.artistNames }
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
        val allRelated = relatedArtists(user.history.filter { it.id in byId }, byId)
        val related = seed.artistNames.flatMap { allRelated[it].orEmpty().entries }.associate { it.key to it.value }
        val maxRel = related.values.maxOrNull() ?: 1.0
        val liked = user.liked.toHashSet()
        val rnd = Random(System.currentTimeMillis())
        val scored = allSongs.asSequence().filter { it.id != seed.id }.map { s ->
            var sc = 0.0
            if (s.artistNames.any { it in seed.artistNames }) sc += 3.0
            sc += 2.0 * ((s.artistNames.maxOfOrNull { related[it] ?: 0.0 } ?: 0.0) / maxRel)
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

    fun build(allSongs: List<Song>, user: UserData, nowSec: Long = System.currentTimeMillis() / 1000): List<Mix> {
        // Language filter: suggestions only come from the languages picked in onboarding / Settings.
        val songs = if (user.favLanguages.isEmpty()) allSongs
        else allSongs.filter { it.languageLabel in user.favLanguages }.ifEmpty { allSongs }
        if (songs.isEmpty()) return emptyList()
        val byId = songs.associateBy { it.id }
        val liked = user.liked.toHashSet()
        val history = user.history.filter { it.id in byId }
        val today = nowSec / DAY

        // ---- Taste profile: artist / genre affinity, recent plays weigh more ----
        val artistAff = HashMap<String, Double>()
        val genreAff = HashMap<String, Double>()
        val lastPlayed = HashMap<String, Long>()
        for (e in history) {
            val s = byId[e.id] ?: continue
            val w = exp(-(nowSec - e.at).coerceAtLeast(0) / (30.0 * DAY))
            s.artistNames.forEach { artistAff.merge(it, w, Double::plus) }
            if (s.genre.isNotBlank()) genreAff.merge(s.genre, w, Double::plus)
            lastPlayed[s.id] = maxOf(lastPlayed[s.id] ?: 0, e.at)
        }
        for (id in liked) {
            val s = byId[id] ?: continue
            s.artistNames.forEach { artistAff.merge(it, 2.0, Double::plus) }
            if (s.genre.isNotBlank()) genreAff.merge(s.genre, 1.5, Double::plus)
        }
        // Onboarding picks: a strong starting signal that real listening gradually outweighs.
        user.favArtists.forEach { artistAff.merge(it, 3.0, Double::plus) }
        user.favGenres.forEach { genreAff.merge(it, 2.0, Double::plus) }

        // ---- Artists you play together (same listening session) are treated as related ----
        val related = relatedArtists(history, byId)

        fun score(s: Song): Double =
            (s.artistNames.maxOfOrNull { artistAff[it] ?: 0.0 } ?: 0.0) + 0.6 * (genreAff[s.genre] ?: 0.0) + (if (s.id in liked) 1.5 else 0.0)

        val played = user.plays.keys
        val mixes = mutableListOf<Mix>()

        // ---- No history yet: a varied starter mix ----
        if (history.isEmpty() && liked.isEmpty() && user.favArtists.isEmpty() && user.favGenres.isEmpty()) {
            // Round-robin across artists so the mix is varied, but keep going until it has enough songs.
            val rnd = Random(today)
            val queues = songs.groupBy { it.artist }.values.map { ArrayDeque(it.shuffled(rnd)) }.shuffled(rnd)
            val starter = mutableListOf<Song>()
            while (starter.size < 40 && queues.any { it.isNotEmpty() }) {
                for (q in queues) if (q.isNotEmpty() && starter.size < 40) starter += q.removeFirst()
            }
            val label = if (user.favLanguages.isEmpty()) "your library" else user.favLanguages.joinToString(", ")
            mixes += Mix("starter", "Start here", "A bit of everything in $label", starter)
            return mixes
        }

        // ---- On Repeat: what you've played most in the last 30 days ----
        val recentCounts = history.filter { nowSec - it.at < 30 * DAY }.groupingBy { it.id }.eachCount()
        recentCounts.filterValues { it >= 2 }.entries.sortedByDescending { it.value }.take(30)
            .mapNotNull { byId[it.key] }
            .takeIf { it.size >= 3 }
            ?.let { mixes += Mix("on_repeat", "On Repeat", "Songs you can't stop playing", it) }

        // ---- Your picks: straight from onboarding, until there's real history ----
        if (history.size < 20 && (user.favArtists.isNotEmpty() || user.favGenres.isNotEmpty())) {
            val rnd = Random(today * 17)
            songs.filter { s -> s.artistNames.any { it in user.favArtists } || s.genre in user.favGenres }
                .sortedByDescending { score(it) }.take(60).shuffled(rnd).take(40)
                .takeIf { it.size >= 3 }
                ?.let { mixes += Mix("picks", "Your Picks", "Built from the artists and genres you chose", it) }
        }

        // ---- Daily Mixes: around your top genres (or artists when songs have no genre) ----
        val useGenres = genreAff.size >= 2
        val seeds = (if (useGenres) genreAff else artistAff).entries.sortedByDescending { it.value }.take(4).map { it.key }
        val usedSeeds = mutableListOf<String>()
        for (seed in seeds) {
            if (mixes.count { it.id.startsWith("daily") } >= 3) break
            val pool = if (useGenres) {
                songs.filter { it.genre == seed }
            } else {
                val neighbours = related[seed].orEmpty().entries.sortedByDescending { it.value }.take(3).map { it.key }
                songs.filter { s -> s.artistNames.any { it == seed || it in neighbours } }
            }
            if (pool.size < 5) continue
            val rnd = Random(today * 31 + seed.hashCode())
            val familiar = pool.filter { it.id in played || it.id in liked }.sortedByDescending { score(it) }.take(25).shuffled(rnd)
            val fresh = pool.filter { it.id !in played && it.id !in liked }.sortedByDescending { score(it) }.take(25).shuffled(rnd)
            val mix = interleave(familiar, fresh).take(40)
            val artists = mix.map { it.artist }.distinct().take(3).joinToString(", ")
            usedSeeds += seed
            mixes += Mix("daily${usedSeeds.size}", "Daily Mix ${usedSeeds.size}", artists.ifBlank { seed }, mix)
        }

        // ---- Discover: songs you haven't played that match your taste (changes weekly) ----
        val week = today / 7
        songs.filter { it.id !in played && it.id !in liked }
            .map { it to score(it) + Random(week * 7919 + it.id.hashCode()).nextDouble() * 0.5 }
            .filter { it.second > 0.2 }
            .sortedByDescending { it.second }.take(30).map { it.first }
            .takeIf { it.size >= 5 }
            ?.let { mixes += Mix("discover", "Discover", "New to you, picked from what you like", it) }

        // ---- Fresh Finds: recently added and not yet played, best matches first ----
        // addedAt below 1e9 is an upload-order fallback, not a date, so it can't tell us "recent".
        val dated = songs.filter { it.addedAt > 1_000_000_000L }
        val newest = dated.maxOfOrNull { it.addedAt } ?: 0
        dated.filter { newest - it.addedAt < 30 * DAY && it.id !in played }
            .sortedByDescending { score(it) }.take(30)
            .takeIf { it.size >= 3 }
            ?.let { mixes += Mix("fresh", "Fresh Finds", "Just added, not played yet", it) }

        // ---- Rediscover: favourites you haven't heard in two months ----
        songs.filter { (it.id in liked || (user.plays[it.id] ?: 0) >= 3) && nowSec - (lastPlayed[it.id] ?: 0) > 60 * DAY }
            .sortedByDescending { user.plays[it.id] ?: 0 }.take(30)
            .takeIf { it.size >= 3 }
            ?.let { mixes += Mix("rediscover", "Rediscover", "Old favourites you haven't played lately", it) }

        return mixes
    }

    /** Alternates two lists so a mix mixes known songs with new ones, avoiding the same artist twice in a row. */
    private fun interleave(a: List<Song>, b: List<Song>): List<Song> {
        val out = mutableListOf<Song>()
        val qa = ArrayDeque(a)
        val qb = ArrayDeque(b)
        var turn = 0
        while (qa.isNotEmpty() || qb.isNotEmpty()) {
            val q = if ((turn++ % 2 == 0 && qa.isNotEmpty()) || qb.isEmpty()) qa else qb
            val pick = q.firstOrNull { it.artist != out.lastOrNull()?.artist } ?: q.first()
            q.remove(pick)
            out += pick
        }
        return out
    }
}
