package dev.tunevault.data

/**
 * Collaborations: "A, B", "A/B", "A feat. B" and "A x B" are always several artists. "A & B" and "A and B"
 * only when every part is also an artist on their own somewhere in the library, so duos ("Simon & Garfunkel",
 * "Vishal & Shekhar") stay one artist. "(feat. C)" in a title adds C too. Same rules as the web app.
 */
private val SPLIT = Regex("""\s*(?:,|;|\s+(?:feat\.?|ft\.?|featuring|x|vs\.?)\s+)\s*""", RegexOption.IGNORE_CASE)
private val AND = Regex("""\s+(?:&|and)\s+""", RegexOption.IGNORE_CASE)
private val TITLE_FEAT = Regex("""[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)

private val SLASH = Regex("""\s*/\s*""")

/** "A/B" is two artists, but not names like "AC/DC" where every part is tiny. */
private fun slashParts(p: String): List<String> {
    val w = p.split(SLASH).map { it.trim() }.filter { it.isNotEmpty() }
    return if (w.size > 1 && w.any { it.length > 2 }) w else listOf(p)
}

private fun parts(text: String) = text.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }.flatMap(::slashParts)

/** Returns the songs with [Song.artists] filled in. */
fun withArtistNames(songs: List<Song>): List<Song> {
    val solo = songs.flatMap { parts(it.artist) }.filterNot { AND.containsMatchIn(it) }.map { it.lowercase() }.toHashSet()
    val spelling = HashMap<String, String>() // one spelling per artist, whatever the case
    return songs.map { s ->
        val raw = parts(s.artist) + TITLE_FEAT.find(s.title)?.groupValues?.get(1)?.let(::parts).orEmpty()
        val names = raw.flatMap { p ->
            val w = p.split(AND).map { it.trim() }.filter { it.isNotEmpty() }
            if (w.size > 1 && w.all { it.lowercase() in solo }) w else listOf(p)
        }.ifEmpty { listOf(s.artist) }.map { spelling.getOrPut(it.lowercase()) { it } }.distinct()
        s.copy(artists = names)
    }
}

/** Every artist on a song (the main one when the list hasn't been worked out). */
val Song.artistNames: List<String> get() = artists.ifEmpty { listOf(artist) }
