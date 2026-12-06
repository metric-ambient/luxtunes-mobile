package io.github.metricambient.luxtunes.tv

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

/** The source's items, grouped the way the TV screens show them. */
class TvLibrary(items: List<Track>) {
    private val byKind = items.groupBy { it.mediaKind }

    val songs: List<Track> = byKind["music"].orEmpty()
        .sortedWith(compareBy({ fold(it.sortName) }, { fold(it.sortArtist) }))

    val albums: List<TvAlbum> = groups("music", byKind["music"].orEmpty())
        .sortedWith(compareBy({ fold(it.first.browseSortArtist) }, { it.first.year }, { fold(it.first.sortAlbum) }))

    /** Each artist and their albums, by name. */
    val artists: List<Pair<String, List<TvAlbum>>> = albums.groupBy { it.artist }
        .toList().sortedBy { fold(it.second.first().first.browseSortArtist) }

    /** Episodes newest first. */
    val podcasts: List<TvAlbum> = groups("podcast", byKind["podcast"].orEmpty())
        .map { p -> p.copy(tracks = p.tracks.sortedByDescending { it.raw["release_date"]?.toString().orEmpty() }) }
        .sortedBy { fold(it.name) }

    val audiobooks: List<TvAlbum> = groups("audiobook", byKind["audiobook"].orEmpty()).sortedBy { fold(it.name) }

    val movies: List<Track> = byKind["movie"].orEmpty().sortedBy { fold(it.sortName) }

    val shows: List<TvShow> = byKind["tvshow"].orEmpty()
        .groupBy { (it.raw["show"] as? String)?.ifBlank { null } ?: it.album }
        .map { (show, episodes) ->
            val seasons = episodes.groupBy { num(it, "season") }.toSortedMap().map { (season, list) ->
                TvAlbum(
                    key = "season\u0003$show\u0003$season",
                    name = if (season > 0) "Season $season" else show,
                    artist = show,
                    kind = "tvshow",
                    tracks = list.sortedWith(compareBy({ num(it, "episode_number").takeIf { n -> n > 0 } ?: it.trackNumber.toLong() }, { fold(it.name) })),
                )
            }
            TvShow(show, seasons)
        }
        .sortedBy { fold(it.name) }

    private val everyAlbum: Map<String, TvAlbum> =
        (albums + podcasts + audiobooks + shows.flatMap { it.seasons }).associateBy { it.key }

    fun album(key: String): TvAlbum? = everyAlbum[key]

    fun show(name: String): TvShow? = shows.firstOrNull { it.name == name }

    private fun groups(kind: String, tracks: List<Track>): List<TvAlbum> =
        tracks.groupBy { it.albumKey }.map { (key, list) ->
            TvAlbum(
                key = key, name = list.first().album, artist = list.first().browseArtist, kind = kind,
                tracks = list.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { fold(it.sortName) })),
            )
        }
}
