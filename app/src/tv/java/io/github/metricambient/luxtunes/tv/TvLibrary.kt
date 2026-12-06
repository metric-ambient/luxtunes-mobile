package io.github.metricambient.luxtunes.tv

import io.github.metricambient.luxtunes.data.SourceFolder
import io.github.metricambient.luxtunes.data.SourcePlaylist
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.fold

/** A group of items shown together: an album, a podcast, an audiobook, or a TV season. */
data class TvAlbum(val key: String, val name: String, val artist: String, val kind: String, val tracks: List<Track>) {
    val first: Track get() = tracks.first()

    /** The item whose art stands for the album: the first with art. */
    val cover: Track get() = coverOf(tracks) ?: first
}

/** A TV show and its seasons. */
data class TvShow(val name: String, val seasons: List<TvAlbum>)

private fun num(t: Track, column: String): Long = (t.raw[column] as? Number)?.toLong() ?: 0L

/**
 * The source's items, grouped the way the TV screens show them. Made away from the screen's
 * thread: with a big library, folding names for sorting takes a while, so each name is folded
 * once (and the search text made) here.
 */
class TvLibrary(items: List<Track>) {
    private val folded = HashMap<String, String>()
    private fun f(text: String): String = folded.getOrPut(text) { fold(text) }

    private val byKind = items.groupBy { it.mediaKind }

    val songs: List<Track> = byKind["music"].orEmpty()
        .sortedWith(compareBy({ f(it.sortName) }, { f(it.sortArtist) }))

    val albums: List<TvAlbum> = groups("music", byKind["music"].orEmpty())
        .sortedWith(compareBy({ f(it.first.browseSortArtist) }, { it.first.year }, { f(it.first.sortAlbum) }))

    /** Each artist and their albums, by name. */
    val artists: List<Pair<String, List<TvAlbum>>> = albums.groupBy { it.artist }
        .toList().sortedBy { f(it.second.first().first.browseSortArtist) }

    /** Episodes newest first. */
    val podcasts: List<TvAlbum> = groups("podcast", byKind["podcast"].orEmpty())
        .map { p -> p.copy(tracks = p.tracks.sortedByDescending { it.raw["release_date"]?.toString().orEmpty() }) }
        .sortedBy { f(it.name) }

    val audiobooks: List<TvAlbum> = groups("audiobook", byKind["audiobook"].orEmpty()).sortedBy { f(it.name) }

    val movies: List<Track> = byKind["movie"].orEmpty().sortedBy { f(it.sortName) }

    val shows: List<TvShow> = byKind["tvshow"].orEmpty()
        .groupBy { (it.raw["show"] as? String)?.ifBlank { null } ?: it.album }
        .map { (show, episodes) ->
            val seasons = episodes.groupBy { num(it, "season") }.toSortedMap().map { (season, list) ->
                TvAlbum(
                    key = "season\u0003$show\u0003$season",
                    name = if (season > 0) "Season $season" else show,
                    artist = show,
                    kind = "tvshow",
                    tracks = list.sortedWith(compareBy({ num(it, "episode_number").takeIf { n -> n > 0 } ?: it.trackNumber.toLong() }, { f(it.name) })),
                )
            }
            TvShow(show, seasons)
        }
        .sortedBy { f(it.name) }

    /** Artist and album names, folded once, for Search. */
    val artistText: List<String> = artists.map { f(it.first) }
    val albumText: List<String> = albums.map { f(it.name + " " + it.artist) }

    private val everyAlbum: Map<String, TvAlbum> =
        (albums + podcasts + audiobooks + shows.flatMap { it.seasons }).associateBy { it.key }

    init {
        // Search reads each item's folded text; made now rather than on the first search.
        for (t in items) t.searchText
        folded.clear()
    }

    fun album(key: String): TvAlbum? = everyAlbum[key]

    fun show(name: String): TvShow? = shows.firstOrNull { it.name == name }

    private fun groups(kind: String, tracks: List<Track>): List<TvAlbum> =
        tracks.groupBy { it.albumKey }.map { (key, list) ->
            TvAlbum(
                key = key, name = list.first().album, artist = list.first().browseArtist, kind = kind,
                tracks = list.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { f(it.sortName) })),
            )
        }
}

/**
 * The playlists Music shows: those that are mostly songs (lists of mostly movies, TV shows,
 * podcasts, or audiobooks are left out), and the folders that hold any of them.
 */
fun musicPlaylists(
    folders: List<SourceFolder>, playlists: List<SourcePlaylist>, track: (String) -> Track?,
): Pair<List<SourceFolder>, List<SourcePlaylist>> {
    val shown = playlists.filter { p -> mostlyMusic(p.trackIds.mapNotNull { track(it)?.mediaKind }) }
    val parentOf = folders.associate { it.id to it.parent }
    val keep = HashSet<String>()
    for (p in shown) {
        var f = p.folder
        while (f != null && keep.add(f)) f = parentOf[f]
    }
    return folders.filter { it.id in keep } to shown
}

/** At least one song, and no fewer songs than other items (movies, episodes, and the like). */
fun mostlyMusic(kinds: List<String>): Boolean {
    val music = kinds.count { it == "music" }
    return music > 0 && music * 2 >= kinds.size
}
