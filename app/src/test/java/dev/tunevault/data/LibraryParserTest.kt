package dev.tunevault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryParserTest {
    private fun blob(path: String, size: Long = 4_000_000) = GitHub.TreeEntry(path, "blob", size)

    @Test
    fun artistAlbumTrackLayout() {
        val songs = LibraryParser.parse(
            listOf(
                blob("music/Nova Lane/Night Drive/02 - City Lights.mp3"),
                blob("music/Nova Lane/Night Drive/01 - Intro.flac"),
                blob("music/Nova Lane/Night Drive/cover.jpg", 90_000),
                blob("music/Nova Lane/Night Drive/back.png", 90_000),
                blob("music", 0).copy(type = "tree"),
            ),
            folder = "music",
        )
        assertEquals(2, songs.size)
        val intro = songs[0]
        assertEquals("Intro", intro.title)
        assertEquals("Nova Lane", intro.artist)
        assertEquals("Night Drive", intro.album)
        assertEquals(1, intro.track)
        assertEquals("music/Nova Lane/Night Drive/cover.jpg", intro.artPath)
        assertEquals("City Lights", songs[1].title)
    }

    @Test
    fun flatAndSingleFolderLayouts() {
        val songs = LibraryParser.parse(
            listOf(
                blob("Some Artist - Big Tune.mp3"),
                blob("Road Trip/Other Artist - Highway.m4a"),
                blob("Road Trip/untitled_jam.ogg"),
                blob("README.md", 200),
            ),
            folder = "",
        )
        assertEquals(3, songs.size)
        val single = songs.first { it.title == "Big Tune" }
        assertEquals("Some Artist", single.artist)
        assertEquals("Singles", single.album)
        assertNull(single.artPath)

        val highway = songs.first { it.title == "Highway" }
        assertEquals("Other Artist", highway.artist)
        assertEquals("Road Trip", highway.album)

        val jam = songs.first { it.album == "Road Trip" && it.artist == "Unknown artist" }
        assertEquals("untitled jam", jam.title)
    }

    @Test
    fun folderFilterAndLfsDetection() {
        val songs = LibraryParser.parse(
            listOf(blob("music/A/B/song.mp3", 131), blob("other/x.mp3")),
            folder = "/music/",
        )
        assertEquals(1, songs.size)
        assertTrue(songs[0].lfs)
    }

    @Test
    fun repoInputParsing() {
        assertEquals("me" to "tunes", GitHub.parseRepo("me/tunes"))
        assertEquals("me" to "tunes", GitHub.parseRepo("https://github.com/me/tunes.git"))
        assertEquals("me" to "tunes", GitHub.parseRepo("github.com/me/tunes/"))
        assertNull(GitHub.parseRepo("justaname"))
    }
}
