package io.github.metricambient.luxtunes.tv

import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.trackOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** How the TV groups a library (made-up names only). */
class TvLibraryTest {
    private var n = 0
    private fun item(fields: Map<String, Any?>): Track {
        n++
        return trackOf(mapOf("id" to "%016X".format(n), "path" to "x/$n.mp3") + fields)!!
    }

    @Test
    fun groupsAlbumsPodcastsAndShows() {
        val items = listOf(
            item(mapOf("name" to "Salt Air", "artist" to "Lümen", "album" to "Harbor Lights", "track_number" to 2L)),
            item(mapOf("name" to "First Light", "artist" to "Lümen", "album" to "Harbor Lights", "track_number" to 1L)),
            item(mapOf("name" to "Kettle Song", "artist" to "Grayfield", "album" to "Lantern Valley", "track_number" to 1L)),
            item(mapOf("name" to "Episode 1", "album" to "Example Radio Hour", "media_kind" to "podcast", "release_date" to "2026-02-09T10:00:00Z")),
            item(mapOf("name" to "Episode 2", "album" to "Example Radio Hour", "media_kind" to "podcast", "release_date" to "2026-02-16T10:00:00Z")),
            item(mapOf("name" to "Return", "album" to "Example Show, Season 2", "show" to "Example Show", "season" to 2L, "episode_number" to 1L, "media_kind" to "tvshow")),
            item(mapOf("name" to "Lanterns", "album" to "Example Show, Season 1", "show" to "Example Show", "season" to 1L, "episode_number" to 3L, "media_kind" to "tvshow")),
            item(mapOf("name" to "Pilot", "album" to "Example Show, Season 1", "show" to "Example Show", "season" to 1L, "episode_number" to 1L, "media_kind" to "tvshow")),
            item(mapOf("name" to "Example Film", "media_kind" to "movie")),
        )
        val lib = TvLibrary(items)
        // Albums by artist; songs in track order.
        assertEquals(listOf("Lantern Valley", "Harbor Lights"), lib.albums.map { it.name })
        assertEquals(listOf("First Light", "Salt Air"), lib.albums[1].tracks.map { it.name })
        assertEquals(listOf("Grayfield", "Lümen"), lib.artists.map { it.first })
        // Podcast episodes newest first.
        assertEquals(listOf("Episode 2", "Episode 1"), lib.podcasts.single().tracks.map { it.name })
        // A show's seasons in order, each season's episodes in order.
        val show = lib.shows.single()
        assertEquals("Example Show", show.name)
        assertEquals(listOf("Season 1", "Season 2"), show.seasons.map { it.name })
        assertEquals(listOf("Pilot", "Lanterns"), show.seasons[0].tracks.map { it.name })
        assertEquals(show.seasons[0], lib.album(show.seasons[0].key))
        assertEquals(listOf("Example Film"), lib.movies.map { it.name })
    }
}
