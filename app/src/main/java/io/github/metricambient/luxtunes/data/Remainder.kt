package io.github.metricambient.luxtunes.data

import org.json.JSONObject

/**
 * What LuxTunes left in changes.json when it emptied it: entries the phone wrote
 * while LuxTunes was reading, which haven't been taken yet.
 */
data class Remainder(
    val tracks: Map<String, Kept>,       // song ID (upper case) -> what's still in the file
    val playlists: Set<String>,          // playlist IDs (upper case) still in the file
    val edited: Set<String> = emptySet(),   // song IDs (upper case) whose edited details are still in the file
    val positions: Set<String> = emptySet(),   // song IDs (upper case) whose place is still in the file
    val folders: Set<String> = emptySet(),     // folder IDs (upper case) still in the file
    val radioMixes: Set<String> = emptySet(),  // saved Radio Mix IDs (upper case) still in the file
    val podcastSkips: Set<String> = emptySet(),  // episode IDs (upper case) whose sponsor segments are still in the file
) {
    data class Kept(val plays: Int, val skips: Int, val rated: Boolean)

    companion object {
        /** null if the file isn't readable JSON. */
        fun parse(text: String): Remainder? = try {
            val json = JSONObject(text)
            val tracks = mutableMapOf<String, Kept>()
            val positions = mutableSetOf<String>()
            json.optJSONArray("tracks")?.let { list ->
                for (i in 0 until list.length()) {
                    val e = list.optJSONObject(i) ?: continue
                    val id = e.optString("id").uppercase()
                    if (id.isEmpty()) continue
                    tracks[id] = Kept(e.optInt("plays", 0).coerceAtLeast(0), e.optInt("skips", 0).coerceAtLeast(0), e.has("rating"))
                    if (e.has("position")) positions += id
                }
            }
            val playlists = mutableSetOf<String>()
            json.optJSONArray("playlists")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("id")?.uppercase()?.takeIf { it.isNotEmpty() }?.let { playlists += it }
                }
            }
            val edited = mutableSetOf<String>()
            json.optJSONArray("edited_tracks")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("id")?.uppercase()?.takeIf { it.isNotEmpty() }?.let { edited += it }
                }
            }
            val folders = mutableSetOf<String>()
            json.optJSONArray("folders")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("id")?.uppercase()?.takeIf { it.isNotEmpty() }?.let { folders += it }
                }
            }
            val mixes = mutableSetOf<String>()
            json.optJSONArray("radio_mixes")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("id")?.uppercase()?.takeIf { it.isNotEmpty() }?.let { mixes += it }
                }
            }
            val skips = mutableSetOf<String>()
            json.optJSONArray("podcast_skips")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("id")?.uppercase()?.takeIf { it.isNotEmpty() }?.let { skips += it }
                }
            }
            Remainder(tracks, playlists, edited, positions, folders, mixes, skips)
        } catch (e: Exception) {
            null
        }
    }
}
