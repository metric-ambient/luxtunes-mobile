package io.github.metricambient.luxtunes.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sponsor segments of podcast episodes: LuxTunes' (library.db `podcast_analysis` and
 * `podcast_skips`, when `info.podcast_skips` is 1) and the phone's own, for episodes LuxTunes
 * has not looked through. The phone's go to LuxTunes once each, in changes.json
 * (`podcast_skips`), and are used for playing until LuxTunes' own arrive. Kept in
 * podcast-skips.json in the app's storage.
 */
object SponsorSkips {
    private const val TAG = "SponsorSkips"

    /** A result made on the phone: its rules' version, its segments, and whether it went to LuxTunes. */
    private data class Mine(val version: Int, val segments: List<SkipSegment>, val state: Int)

    private var file: File? = null
    private val lock = Any()
    private var computer: Map<String, List<SkipSegment>> = emptyMap()      // by song ID, upper case
    private var mine: MutableMap<String, Mine> = mutableMapOf()
    /** LuxTunes sends sponsor segments, and the version of its rules (null: not yet known). */
    private var version: Int? = null

    private val _changed = MutableStateFlow(0)
    /** Goes up whenever the segments change (to redraw what shows them). */
    val changed: StateFlow<Int> = _changed.asStateFlow()

    fun attach(context: Context) {
        file = File(context.filesDir, "podcast-skips.json")
        read()
    }

    /** An episode's segments, in order (none when there are none or nobody has looked yet). */
    fun segmentsFor(id: String): List<SkipSegment> = synchronized(lock) {
        val key = id.uppercase()
        computer[key] ?: mine[key]?.segments ?: emptyList()
    }

    /**
     * The segments to skip in this episode: as above, or (the TV) the ones LuxTunes sends with
     * the streamed item (`sponsor_segments`: [[start, end], …] in milliseconds).
     */
    fun segmentsOf(t: Track): List<SkipSegment> = segmentsFor(t.id).ifEmpty { streamed(t.raw["sponsor_segments"]) }

    private fun streamed(value: Any?): List<SkipSegment> {
        val text = value as? String ?: return emptyList()
        return runCatching {
            val a = JSONArray(text)
            (0 until a.length()).mapNotNull { i ->
                val pair = a.optJSONArray(i) ?: return@mapNotNull null
                val start = pair.optLong(0, -1)
                val end = pair.optLong(1, -1)
                if (start >= 0 && end > start) SkipSegment(start, end, "") else null
            }.sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }

    /** Whether this episode still needs looking through on the phone (no result yet from either side). */
    fun needsLook(id: String): Boolean = synchronized(lock) {
        val key = id.uppercase()
        key !in computer && mine[key]?.version != SponsorFinder.VERSION
    }

    /** Whether the segments in use for this episode are the phone's own, by these rules (LuxTunes has none yet). */
    fun isMine(id: String): Boolean = synchronized(lock) {
        val key = id.uppercase()
        key !in computer && mine[key]?.version == SponsorFinder.VERSION
    }

    /**
     * The phone looked through an episode: its segments (maybe none). Sent to LuxTunes once,
     * when LuxTunes takes the phone's results and uses the same rules' version.
     */
    fun putMine(id: String, segments: List<SkipSegment>) {
        synchronized(lock) {
            val key = id.uppercase()
            val before = mine[key]
            if (before != null && before.version == SponsorFinder.VERSION && before.segments == segments) return
            mine[key] = Mine(SponsorFinder.VERSION, segments, PlaylistEdit.NEW)
            write()
        }
        _changed.value++
    }

    /**
     * A new library.db (`file`, a copy): LuxTunes' segments when it sends them. Episodes it has
     * looked through use its result from now on, in place of the phone's.
     */
    fun takeLibrary(file: File, newLibrary: Boolean) {
        val read = readLibrary(file)
        synchronized(lock) {
            if (newLibrary) mine.clear()
            if (read == null) {
                computer = emptyMap()
                version = null
            } else {
                computer = read.first
                version = read.second
                mine.keys.removeAll { it in computer }
            }
            write()
        }
        _changed.value++
    }

    private fun readLibrary(file: File): Pair<Map<String, List<SkipSegment>>, Int?>? = try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { sql ->
            fun info(key: String): String? =
                sql.rawQuery("SELECT value FROM info WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
            if (info("podcast_skips")?.trim() != "1") return null
            val v = info("podcast_skips_version")?.trim()?.toIntOrNull()
            val found = HashMap<String, MutableList<SkipSegment>>()
            sql.rawQuery("SELECT track_id FROM podcast_analysis", null).use { c ->
                while (c.moveToNext()) c.getString(0)?.uppercase()?.let { found.getOrPut(it) { ArrayList() } }
            }
            sql.rawQuery("SELECT track_id, start_ms, end_ms, source FROM podcast_skips ORDER BY start_ms", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)?.uppercase() ?: continue
                    val start = c.getLong(1)
                    val end = c.getLong(2)
                    if (end > start) found.getOrPut(id) { ArrayList() } += SkipSegment(start, end, c.getString(3).orEmpty())
                }
            }
            found to v
        }
    } catch (e: Exception) {
        Log.w(TAG, "could not read the sponsor segments in library.db: $e")
        null
    }

    // ---- changes.json ------------------------------------------------------------------------

    /** The phone's results LuxTunes has not had yet, as changes.json entries, with their IDs. */
    fun pending(): Pair<List<String>, Set<String>> = synchronized(lock) {
        val v = version ?: return emptyList<String>() to emptySet()
        val waiting = mine.filterValues { it.state != PlaylistEdit.DELIVERED && it.version == v }.toSortedMap()
        waiting.map { (id, m) ->
            JSONObject().put("id", id).put("version", m.version).put("segments", JSONArray(m.segments.map { s ->
                JSONObject().put("start_ms", s.startMs).put("end_ms", s.endMs).put("source", s.source)
            })).toString()
        } to waiting.filterValues { it.state == PlaylistEdit.NEW }.keys
    }

    /** changes.json now holds these. */
    fun markWritten(ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            for (id in ids) mine[id]?.let { if (it.state == PlaylistEdit.NEW) mine[id] = it.copy(state = PlaylistEdit.WRITTEN) }
            write()
        }
    }

    /** LuxTunes emptied changes.json: each result written went to it (LuxTunes reads every entry once), less those still in the file. */
    fun delivered(stillThere: Set<String>): Unit = synchronized(lock) {
        var changed = false
        for ((id, m) in mine.entries.toList()) {
            if (m.state == PlaylistEdit.WRITTEN && id !in stillThere) {
                mine[id] = m.copy(state = PlaylistEdit.DELIVERED)
                changed = true
            }
        }
        if (changed) write()
    }

    // ---- File --------------------------------------------------------------------------------

    private fun segmentsJson(list: List<SkipSegment>) = JSONArray(list.map { s ->
        JSONArray().put(s.startMs).put(s.endMs).put(s.source)
    })

    private fun segmentsOf(a: JSONArray?): List<SkipSegment> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val s = a!!.optJSONArray(i) ?: return@mapNotNull null
        SkipSegment(s.optLong(0), s.optLong(1), s.optString(2))
    }

    private fun write() {
        val f = file ?: return
        val o = JSONObject()
            .put("version", version ?: JSONObject.NULL)
            .put("computer", JSONObject().also { j -> for ((id, l) in computer) j.put(id, segmentsJson(l)) })
            .put("mine", JSONObject().also { j ->
                for ((id, m) in mine) j.put(id, JSONObject().put("version", m.version).put("state", m.state).put("segments", segmentsJson(m.segments)))
            })
        runCatching {
            val part = File(f.path + ".part")
            part.writeText(o.toString())
            part.renameTo(f)
        }
    }

    private fun read() {
        val f = file ?: return
        runCatching {
            if (!f.isFile) return
            val o = JSONObject(f.readText())
            version = if (o.isNull("version")) null else o.optInt("version")
            val c = o.optJSONObject("computer") ?: JSONObject()
            computer = c.keys().asSequence().associateWith { segmentsOf(c.optJSONArray(it)) }
            val m = o.optJSONObject("mine") ?: JSONObject()
            mine = m.keys().asSequence().associateWith { id ->
                val e = m.getJSONObject(id)
                Mine(e.optInt("version"), segmentsOf(e.optJSONArray("segments")), e.optInt("state"))
            }.toMutableMap()
        }
    }
}
