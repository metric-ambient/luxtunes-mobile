package io.github.metricambient.luxtunes.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The Search screen's work, kept off the screen's thread: every word typed must appear
 * somewhere (case and accents ignored, see [fold]), as before. What makes it quick:
 *  - the typed words are folded once, not once per song;
 *  - songs keep their folded text ([Track.searchText]), and names of artists, albums and
 *    playlists are folded once and remembered ([folded]);
 *  - each list stops as soon as it has as many results as it shows.
 */
object LibrarySearch {
    /** What a search found. Artists come with the kind of page they open ("artist" or "trackartist"). */
    data class Results(
        val artists: List<Pair<Artist, String>> = emptyList(),
        val albums: List<Album> = emptyList(),
        val songs: List<Track> = emptyList(),
        val playlists: List<Playlist> = emptyList(),
    ) {
        val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty() && playlists.isEmpty()
    }

    val NONE = Results()

    /** `scope`: "All", "Artists", "Albums", "Songs" or "Playlists" (the buttons along the top). */
    fun run(library: LibraryState, query: String, scope: String): Results {
        val words = searchWords(query)
        if (words.isEmpty()) return NONE
        val all = scope == "All"
        fun wants(kind: String) = all || scope == kind
        fun hit(text: String) = matchesWords(folded(text), words)

        val artists = if (!wants("Artists")) emptyList() else {
            // Album artists, then artists with songs of their own (also each name in a song's Artists).
            val own = library.artists.mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
            (library.artists.asSequence().map { it to "artist" } +
                library.trackArtists.asSequence().filter { it.name.lowercase(Locale.ROOT) !in own }.map { it to "trackartist" })
                .filter { hit(it.first.name) }
                .take(if (all) 20 else 200).toList()
        }
        val albums = if (!wants("Albums")) emptyList() else
            library.albums.asSequence().filter { hit(it.name + " " + it.artist) }.take(if (all) 30 else 300).toList()
        val songs = if (!wants("Songs")) emptyList() else
            library.tracks.asSequence().filter { matchesWords(it.searchText, words) }.take(if (all) 100 else 500).toList()
        val playlists = if (!wants("Playlists")) emptyList() else library.playlists.filter { hit(it.name) }
        return Results(artists, albums, songs, playlists)
    }

    /**
     * Work out every song's folded text ahead of time (each song does it once, then keeps
     * it), so the first search doesn't have to. Safe to run beside a search.
     */
    fun warmUp(library: LibraryState) {
        for (t in library.tracks) t.searchText
        for (a in library.albums) folded(a.name + " " + a.artist)
        for (a in library.artists) folded(a.name)
        for (a in library.trackArtists) folded(a.name)
    }

    // Folded names, remembered. A library has a few thousand names; if it ever grows far
    // past that (many renames in one session), it simply starts over.
    private val foldedNames = ConcurrentHashMap<String, String>()

    private fun folded(text: String): String {
        foldedNames[text]?.let { return it }
        if (foldedNames.size > 50_000) foldedNames.clear()
        return fold(text).also { foldedNames[text] = it }
    }
}
