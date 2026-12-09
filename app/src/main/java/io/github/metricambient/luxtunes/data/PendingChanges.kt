package io.github.metricambient.luxtunes.data

import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * What happened to one song on the phone since the last sync, in the shape
 * changes.json needs (no Android code here, so it's unit-tested).
 *
 * The sent* fields remember what the last written changes.json held. When
 * LuxTunes empties the file, exactly that much has reached the computer;
 * anything recorded after the file was written is kept for next time.
 */
data class PendingEntry(
    val id: String,
    val plays: Int = 0,
    val lastPlayed: Long = 0,       // Unix ms, 0 = none
    val skips: Int = 0,
    val lastSkipped: Long = 0,
    val rating: Int? = null,        // set only when rated on the phone
    val sentPlays: Int = 0,
    val sentSkips: Int = 0,
    val sentRating: Int? = null,
) {
    val isEmpty: Boolean get() = plays == 0 && skips == 0 && rating == null

    fun played(at: Long) = copy(plays = plays + 1, lastPlayed = maxOf(lastPlayed, at))
    fun skipped(at: Long) = copy(skips = skips + 1, lastSkipped = maxOf(lastSkipped, at))
    fun rated(value: Int) = copy(rating = value.coerceIn(0, 100))

    /** The file now holds everything recorded so far. */
    fun markSent() = copy(sentPlays = plays, sentSkips = skips, sentRating = rating)

    /**
     * LuxTunes took what the file held: keep only what came after. If LuxTunes
     * left part of it in the file (written by the phone while it synced), that
     * part (`keptPlays`, `keptSkips`, `ratingKept`) hasn't arrived yet either.
     */
    fun delivered(keptPlays: Int = 0, keptSkips: Int = 0, ratingKept: Boolean = false): PendingEntry {
        val leftPlays = (plays - sentPlays + keptPlays).coerceIn(0, plays)
        val leftSkips = (skips - sentSkips + keptSkips).coerceIn(0, skips)
        return PendingEntry(
            id = id,
            plays = leftPlays,
            lastPlayed = if (leftPlays > 0) lastPlayed else 0,
            skips = leftSkips,
            lastSkipped = if (leftSkips > 0) lastSkipped else 0,
            rating = if (rating == sentRating && !ratingKept) null else rating,
        )
    }
}

object ChangesJson {
    const val VERSION = 1           // plays, skips, and ratings only (LuxTunes before 0.6.0)
    const val VERSION_2 = 2         // plus playlists (library.db format_version 2)

    /** UTC "YYYY-MM-DDTHH:MM:SSZ", the format LuxTunes uses. */
    fun isoTime(unixMs: Long): String =
        DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(unixMs / 1000))

    /**
     * The whole file. Only songs with something to report are listed. With
     * `playlists` (one JSON object each, see playlistEntry) it's version 2, and can
     * carry the phone's `equalizer` settings (a JSON object), songs added on the
     * phone, songs whose details were edited here (one JSON object each) and a new
     * `libraryName` chosen on the phone.
     */
    fun build(
        entries: List<PendingEntry>,
        libraryId: String?,
        playlists: List<String>? = null,
        equalizer: String? = null,
        addedTracks: List<String>? = null,
        editedTracks: List<String>? = null,
        libraryName: String? = null,
        podcastSubscriptions: List<String>? = null,
        positions: Map<String, Long> = emptyMap(),
        podcastSettings: String? = null,
        folders: List<String>? = null,
        radioMixes: List<String>? = null,
        podcastSkips: List<String>? = null,
    ): String {
        val sb = StringBuilder()
        sb.append("{\"version\": ").append(if (playlists != null) VERSION_2 else VERSION)
        if (!libraryId.isNullOrEmpty()) sb.append(", \"library_id\": \"").append(clean(libraryId)).append('"')
        sb.append(", \"tracks\": [")
        var first = true
        // Each song with plays, skips, or a rating, and (LuxTunes 0.9.9) where you stopped.
        val byId = entries.filter { !it.isEmpty }.associateBy { it.id }
        for (id in (byId.keys + positions.keys).sorted()) {
            val e = byId[id] ?: PendingEntry(id)
            sb.append(if (first) "\n  " else ",\n  ")
            first = false
            sb.append("{\"id\": \"").append(clean(e.id)).append('"')
            if (e.plays > 0) {
                sb.append(", \"plays\": ").append(e.plays)
                if (e.lastPlayed > 0) sb.append(", \"last_played\": \"").append(isoTime(e.lastPlayed)).append('"')
            }
            if (e.skips > 0) {
                sb.append(", \"skips\": ").append(e.skips)
                if (e.lastSkipped > 0) sb.append(", \"last_skipped\": \"").append(isoTime(e.lastSkipped)).append('"')
            }
            if (e.rating != null) sb.append(", \"rating\": ").append(e.rating)
            positions[id]?.let { sb.append(", \"position\": ").append(maxOf(0L, it)) }
            sb.append('}')
        }
        sb.append(if (first) "]" else "\n]")
        if (playlists != null) {
            // Folders first: LuxTunes applies them before playlists (LuxTunes 0.9.9).
            if (!folders.isNullOrEmpty()) {
                sb.append(", \"folders\": [")
                sb.append(folders.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
            sb.append(", \"playlists\": [")
            sb.append(playlists.joinToString(",") { "\n  $it" })
            sb.append(if (playlists.isEmpty()) "]" else "\n]")
            // Saved Radio Mixes (LuxTunes with a radio_mixes table in library.db).
            if (!radioMixes.isNullOrEmpty()) {
                sb.append(", \"radio_mixes\": [")
                sb.append(radioMixes.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
            // Sponsor segments found on the phone (LuxTunes with info.podcast_skips).
            if (!podcastSkips.isNullOrEmpty()) {
                sb.append(", \"podcast_skips\": [")
                sb.append(podcastSkips.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
            if (equalizer != null) sb.append(", \"equalizer\": ").append(equalizer)
            if (!addedTracks.isNullOrEmpty()) {
                sb.append(", \"added_tracks\": [")
                sb.append(addedTracks.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
            if (!editedTracks.isNullOrEmpty()) {
                sb.append(", \"edited_tracks\": [")
                sb.append(editedTracks.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
            if (!libraryName.isNullOrBlank()) sb.append(", \"library_name\": ").append(quote(libraryName.trim()))
            if (podcastSettings != null) sb.append(", \"podcast_settings\": ").append(podcastSettings)
            if (!podcastSubscriptions.isNullOrEmpty()) {
                sb.append(", \"podcast_subscriptions\": [")
                sb.append(podcastSubscriptions.joinToString(",") { "\n  $it" })
                sb.append("\n]")
            }
        }
        sb.append("}\n")
        return sb.toString()
    }

    /**
     * A song added on the phone (Add Folder to Library), as a JSON object: its ID,
     * where the file is (relative to the LuxTunes folder) and its details. A podcast
     * episode downloaded on the phone also has its date, its description, and
     * "podcast": {"feed": …, "guid": …}.
     */
    fun addedTrackEntry(row: Map<String, Any?>): String {
        val o = org.json.JSONObject()
        for ((k, v) in row.toSortedMap()) {
            if (v == null) continue
            if (k == "id" || k == "path" || k == "description" || k == "release_date" || k in AppDatabase.TRACK_COLUMNS) o.put(k, v)
        }
        val feed = row["podcast_feed"] as? String
        val guid = row["podcast_guid"] as? String
        if (!feed.isNullOrEmpty() && !guid.isNullOrEmpty()) {
            o.put("podcast", org.json.JSONObject().put("feed", feed).put("guid", guid))
        }
        return o.toString()
    }

    /** Podcast Settings changed on the phone: {"remove_unplayed_days": 30, "remove_played_days": null} (null: off). */
    fun podcastSettingsEntry(unplayedDays: Int?, playedDays: Int?): String =
        "{\"remove_unplayed_days\": ${unplayedDays ?: "null"}, \"remove_played_days\": ${playedDays ?: "null"}}"

    /** A subscription changed on the phone: {"url": …, "action": "subscribe", "title": …} or "unsubscribe". */
    fun subscriptionEntry(url: String, action: String, title: String?): String {
        val o = org.json.JSONObject().put("url", url).put("action", action)
        if (action == "subscribe" && !title.isNullOrBlank()) o.put("title", title)
        return o.toString()
    }

    /** A folder change: {"id", "action": "create"/"update", "name", "parent": id or null} or {"id", "action": "delete"}. */
    fun folderEntry(e: FolderEdit): String {
        val sb = StringBuilder()
        sb.append("{\"id\": \"").append(clean(e.id)).append("\", \"action\": \"").append(e.action).append('"')
        if (e.action != "delete") {
            sb.append(", \"name\": ").append(quote(e.name))
            sb.append(", \"parent\": ").append(e.parent?.let { "\"" + clean(it) + "\"" } ?: "null")
        }
        return sb.append('}').toString()
    }

    /** One playlist change for format v2, as a JSON object. `folders`: say which folder it is in (when it moved). */
    fun playlistEntry(e: PlaylistEdit, folders: Boolean = false): String {
        val sb = StringBuilder()
        sb.append("{\"id\": \"").append(clean(e.id)).append("\", \"action\": \"").append(e.action).append('"')
        if (e.action != "delete") {
            sb.append(", \"name\": ").append(quote(e.name))
            sb.append(", \"is_smart\": ").append(if (e.isSmart) 1 else 0)
            if (folders && e.moved) sb.append(", \"folder\": ").append(e.folder?.let { "\"" + clean(it) + "\"" } ?: "null")
            if (e.isSmart) {
                val b64 = java.util.Base64.getEncoder()
                sb.append(", \"smart_info\": \"").append(b64.encodeToString(e.smartInfo ?: ByteArray(0))).append('"')
                sb.append(", \"smart_criteria\": \"").append(b64.encodeToString(e.smartCriteria ?: ByteArray(0))).append('"')
            } else {
                sb.append(", \"items\": [").append(e.items.joinToString(", ") { "\"" + clean(it) + "\"" }).append(']')
            }
        }
        sb.append('}')
        return sb.toString()
    }

    /** A JSON string (names can hold quotes, backslashes, anything). */
    fun quote(text: String): String {
        val sb = StringBuilder("\"")
        for (ch in text) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch < ' ' -> sb.append("\\u%04x".format(ch.code))
                else -> sb.append(ch)
            }
        }
        return sb.append('"').toString()
    }

    /**
     * True when LuxTunes has emptied the file ("tracks": [] and nothing else to
     * report), meaning it took everything the file held.
     */
    fun isEmptied(text: String): Boolean {
        val compact = text.filterNot { it.isWhitespace() }
        return compact.contains("\"tracks\":[]") && !compact.contains("\"id\":")
    }

    // IDs are hex digits; this just keeps anything odd from breaking the JSON.
    private fun clean(text: String) = text.filter { it.isLetterOrDigit() }
}
