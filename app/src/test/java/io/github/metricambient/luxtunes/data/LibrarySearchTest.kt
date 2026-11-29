package io.github.metricambient.luxtunes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Search screen's results (made-up library). */
class LibrarySearchTest {
    private fun song(n: Int, artist: String, album: String, name: String = "Song $n"): Track =
        trackOf(mapOf("id" to "%016X".format(n), "path" to "x/$n.mp3", "name" to name,
            "artist" to artist, "album" to album, "track_number" to n.toLong()))!!

    private val first = (1..3).map { song(it, "Lümen", "Paper Tales EP") }
    private val second = listOf(song(4, "Grayfield", "Harbor Lights"), song(5, "Grayfield", "Harbor Lights", "Lantern Valley"))
    private val all = first + second
    private val albums = listOf(
        Album(first[0].albumKey, "Paper Tales EP", "Lümen", 2020, null, first),
        Album(second[0].albumKey, "Harbor Lights", "Grayfield", 2021, null, second),
    )
    private val library = LibraryState(
        loaded = true, tracks = all, albums = albums, allTracks = all,
        artists = listOf(Artist("Lümen", listOf(albums[0])), Artist("Grayfield", listOf(albums[1]))),
        trackArtists = listOf(Artist("Lümen", listOf(albums[0])), Artist("Grayfield", listOf(albums[1]))),
        playlists = listOf(Playlist("P1", "Lantern Mix", false, listOf(second[1].id))),
    )

    @Test
    fun everyWordCountsAndAccentsDoNot() {
        val r = LibrarySearch.run(library, "lumen paper", "All")
        assertEquals(listOf("Paper Tales EP"), r.albums.map { it.name })
        assertEquals(first, r.songs)
        assertTrue(r.artists.isEmpty())        // no artist is named both words
        assertEquals(listOf("Lümen"), LibrarySearch.run(library, "LUMEN", "All").artists.map { it.first.name })
    }

    @Test
    fun anArtistIsListedOnceAndOpensItsAlbumArtistPage() {
        assertEquals(listOf("Grayfield" to "artist"), LibrarySearch.run(library, "gray", "All").artists.map { it.first.name to it.second })
    }

    @Test
    fun theButtonsNarrowIt() {
        val r = LibrarySearch.run(library, "lantern", "Songs")
        assertEquals(listOf(second[1]), r.songs)
        assertTrue(r.playlists.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty())
        assertEquals(listOf("Lantern Mix"), LibrarySearch.run(library, "lantern", "Playlists").playlists.map { it.name })
    }

    @Test
    fun nothingTypedFindsNothing() {
        assertTrue(LibrarySearch.run(library, "   ", "All").isEmpty)
        assertTrue(LibrarySearch.run(library, "nowhere", "All").isEmpty)
    }

    @Test
    fun allShowsAtMostAHundredSongs() {
        val many = (1..150).map { song(100 + it, "Lümen", "Paper Tales EP") }
        val big = library.copy(tracks = many)
        LibrarySearch.warmUp(big)
        assertEquals(100, LibrarySearch.run(big, "song", "All").songs.size)
        assertEquals(150, LibrarySearch.run(big, "song", "Songs").songs.size)
    }
}
