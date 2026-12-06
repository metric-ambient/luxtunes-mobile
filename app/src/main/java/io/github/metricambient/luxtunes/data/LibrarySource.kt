package io.github.metricambient.luxtunes.data

import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import kotlinx.coroutines.flow.StateFlow

/**
 * A library that is not the phone's own synced folder, such as the TV app's: an example
 * library, or LuxTunes on the computer, streamed over the home network.
 * Screens and the player only see this, so a new kind of library only has to add one.
 */
interface LibrarySource {
    /** Where it comes from, for messages ("Example PC"). */
    val name: String

    /** Every item: songs, podcast episodes, audiobooks, movies, and TV episodes (library.db's fields). */
    val items: StateFlow<List<Track>>

    /** Playlists, top level and in folders. */
    val playlists: StateFlow<List<SourcePlaylist>>

    /** Playlist folders. */
    val folders: StateFlow<List<SourceFolder>>

    fun track(id: String): Track?

    /** What the player plays: the item's address (a file or a stream), its names, and its art. Off the main thread. */
    fun mediaItem(t: Track): MediaItem?

    /** The item's picture, about `size` pixels wide, as something the picture loader takes (null: none). */
    fun artwork(t: Track, size: Int): Any?

    /** Opens the items' files when they are not on this device (null: the player's own). */
    val dataSources: DataSource.Factory? get() = null

    /** What happened to an item while it played, for the library it came from. */
    fun played(id: String) {}
    fun skipped(id: String) {}
    fun place(id: String, ms: Long, flush: Boolean) {}
    fun rated(id: String, rating: Int) {}
}

data class SourcePlaylist(val id: String, val name: String, val folder: String?, val trackIds: List<String>, val smart: Boolean = false)

data class SourceFolder(val id: String, val name: String, val parent: String?)
