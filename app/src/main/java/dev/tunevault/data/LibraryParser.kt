package dev.tunevault.data

/**
 * Turns the repo's file list into songs, using the folder layout as metadata:
 *
 *   Artist/Album/01 - Title.mp3   -> artist, album, track number, title
 *   Album/Artist - Title.mp3      -> album from folder, artist + title from file name
 *   Artist - Title.mp3            -> a "Singles" album for that artist
 *
 * An image in the album folder (cover.jpg, folder.png, ...) becomes the artwork.
 */
object LibraryParser {
    private val audioExt = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav")
    private val imageExt = setOf("jpg", "jpeg", "png", "webp")
    private val coverNames = listOf("cover", "folder", "front", "album", "artwork")
    private val trackRegex = Regex("""^(\d{1,3})(?:\s*[-._)]\s*|\s+)(.+)$""")

    private fun ext(path: String) = path.substringAfterLast('.', "").lowercase()
    private fun dir(path: String) = path.substringBeforeLast('/', "")
    private fun baseName(path: String) = path.substringAfterLast('/').substringBeforeLast('.')

    fun parse(entries: List<GitHub.TreeEntry>, folder: String): List<Song> {
        val prefix = folder.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val files = entries.filter { it.type == "blob" && it.path.startsWith(prefix) && !it.path.startsWith(".") }

        val imagesByDir = files.filter { ext(it.path) in imageExt }.groupBy { dir(it.path) }
        fun coverFor(d: String): String? = imagesByDir[d]?.minByOrNull {
            val i = coverNames.indexOf(baseName(it.path).lowercase())
            if (i < 0) 99 else i
        }?.path

        return files.filter { ext(it.path) in audioExt }.map { e ->
            val segments = e.path.removePrefix(prefix).split('/')
            val dirs = segments.dropLast(1)
            val name = baseName(segments.last()).replace('_', ' ').trim()

            var track = 0
            var rest = name
            if (dirs.isNotEmpty()) {
                trackRegex.find(name)?.let {
                    track = it.groupValues[1].toInt()
                    rest = it.groupValues[2]
                }
            }
            val dash = rest.split(" - ", limit = 2)
            val artist: String
            val album: String
            var title = rest
            when {
                dirs.size >= 2 -> {
                    artist = dirs[dirs.size - 2]
                    album = dirs.last()
                    if (dash.size == 2 && dash[0].trim().equals(artist, ignoreCase = true)) title = dash[1]
                }
                dirs.size == 1 -> {
                    album = dirs[0]
                    if (dash.size == 2) { artist = dash[0]; title = dash[1] } else artist = "Unknown artist"
                }
                else -> {
                    album = "Singles"
                    if (dash.size == 2) { artist = dash[0]; title = dash[1] } else artist = "Unknown artist"
                }
            }
            val size = e.size ?: 0
            Song(
                id = e.path,
                title = title.trim().ifBlank { name },
                artist = artist.trim(),
                album = album.trim(),
                track = track,
                path = e.path,
                artPath = coverFor(dir(e.path)),
                size = size,
                // LFS pointer files are ~130 bytes; real audio never is.
                lfs = size in 1..1023,
            )
        }.sortedWith(
            compareBy<Song>({ it.artist.lowercase() }, { it.album.lowercase() }, { it.track }, { it.title.lowercase() })
        )
    }
}
