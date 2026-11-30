package dev.tunevault.data

/**
 * Made-up library used only in demo mode (started over USB by a developer to check the design).
 * Nothing here is saved, uploaded or mixed with a real library.
 */
object DemoLibrary {
    private val catalog = listOf(
        Triple("Halden Vale", "Night Atlas", listOf("Paper Satellites", "Northbound", "Lanterns", "Static Bloom")),
        Triple("Mira Okon", "Harbour Songs", listOf("Low Tide Lights", "Salt & Silver", "Ferry at Six", "Breakwater")),
        Triple("The Long Afternoons", "Glass Garden", listOf("Glass Garden", "Sunroom", "Petrichor", "Ivy Hours")),
        Triple("Juno Reyes", "Velvet Hours", listOf("Midnight Ledger", "Soft Machines", "Neon Orchard", "Afterimage")),
        Triple("Kestrel Park", "Field Notes", listOf("Wild Grass", "Paper Kites", "Overpass", "Morning Radio")),
        Triple("Ola Brandt", "Cold Cities", listOf("Frostline", "Tramlines", "Window Seat", "Last Train")),
    )
    private val genres = listOf("Indie", "Electronic", "Folk", "R&B", "Indie", "Electronic")

    fun songs(): List<Song> {
        val now = System.currentTimeMillis() / 1000
        var n = 0
        return catalog.flatMapIndexed { a, (artist, album, titles) ->
            titles.mapIndexed { t, title ->
                n++
                Song(
                    id = "demo$n", title = title, artist = artist, album = album, track = t + 1,
                    path = "demo$n", artPath = null, genre = genres[a], year = 2019 + a,
                    addedAt = now - n * 5400, durationSec = 180.0 + (n * 13) % 90, language = "English",
                )
            }
        }
    }

    fun user(songs: List<Song>): UserData {
        val now = System.currentTimeMillis() / 1000
        val history = songs.take(14).flatMapIndexed { i, s -> List(1 + i % 3) { k -> PlayEvent(s.id, now - (i * 3 + k) * 3600L) } }
        return UserData(
            liked = songs.filterIndexed { i, _ -> i % 4 == 0 }.map { it.id },
            playlists = listOf(
                Playlist("demo-p1", "Late Night Drive", songs.filterIndexed { i, _ -> i % 3 == 0 }.map { it.id }, 1),
                Playlist("demo-p2", "Focus", songs.filterIndexed { i, _ -> i % 5 == 1 }.map { it.id }, 2),
            ),
            recent = history.sortedByDescending { it.at }.map { it.id }.distinct(),
            plays = history.groupingBy { it.id }.eachCount(),
            history = history.sortedBy { it.at },
            onboarded = true,
            favArtists = listOf("Halden Vale", "Mira Okon", "Juno Reyes"),
            favGenres = listOf("Indie", "Electronic"),
        )
    }
}
