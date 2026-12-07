package io.github.metricambient.luxtunes.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * A saved Radio Mix: what the mix is made from (`kind` and `seedId`, and Discover), and the
 * songs it had when last played on this phone. Opening it goes back to those songs, and it
 * keeps growing as it plays. `name` is stored without " Radio"; it is shown with it
 * ([shownName]). The songs stay on the phone; the rest syncs with LuxTunes.
 */
data class SavedMix(
    val id: String,                 // 16 hex digits
    val name: String,
    val kind: String,               // "song", "album", or "artist"
    val seedId: String,             // the song it starts from
    val discover: Boolean = false,
    val dateAdded: Long = 0,        // Unix ms
    val dateModified: Long = 0,
    val songs: List<String> = emptyList(),
) {
    val shownName: String get() = "$name Radio"

    companion object {
        private val RADIO_END = Regex("""\s*radio\s*$""", RegexOption.IGNORE_CASE)
        private val SPACES = Regex("""\s+""")

        /** A typed name as it is stored: spaces tidied, and without a "Radio" ending (it is always shown). */
        fun cleanName(typed: String): String = typed.replace(SPACES, " ").trim().replace(RADIO_END, "").trim()

        /** The name a mix gets when saved: its title without " Radio". */
        fun defaultName(radio: Radio): String = cleanName(radio.title).ifEmpty { radio.title.trim() }
    }
}

/**
 * A change to a saved mix that LuxTunes has not taken yet, for changes.json. `action` is
 * "create" until it has been written once; a later change is an "update" carrying the kind and
 * the song too (so it still makes the mix if the create was missed). `state` is a
 * [PlaylistEdit] state: new, written to changes.json, or taken by LuxTunes.
 */
private data class MixEdit(val id: String, val action: String, val state: Int)

/**
 * The saved Radio Mixes, kept in the app's own storage (radio/saved.json), with the changes
 * LuxTunes has not taken yet. They sync once LuxTunes sends a `radio_mixes` table in
 * library.db; until then they stay on the phone, and are sent at the first such sync.
 */
class SavedMixes(context: Context) {
    private val file = File(File(context.filesDir, "radio").apply { mkdirs() }, "saved.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _mixes = MutableStateFlow<List<SavedMix>>(emptyList())
    val mixes: StateFlow<List<SavedMix>> = _mixes.asStateFlow()
    private var edits: MutableMap<String, MixEdit> = mutableMapOf()
    /** LuxTunes sends saved mixes (library.db has the table): changes go to it. */
    private var syncs = false

    init { read() }

    fun byId(id: String?): SavedMix? = id?.let { i -> _mixes.value.firstOrNull { it.id == i } }

    /** The saved mix this radio is, or one made from the same start (kind and song). */
    fun sameAs(radio: Radio): SavedMix? =
        byId(radio.savedId) ?: _mixes.value.firstOrNull { it.kind == radio.kind && it.seedId == radio.seedId }

    /** Save this radio as a mix (its start, Discover, and songs). An already saved one is returned as it is. */
    fun save(radio: Radio): SavedMix {
        sameAs(radio)?.let { return it }
        val now = System.currentTimeMillis()
        val id = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02X".format(it) }
        val mix = SavedMix(id, SavedMix.defaultName(radio), radio.kind, radio.seedId, radio.discover, now, now, radio.trackIds)
        change(id, "create") { it + mix }
        return mix
    }

    /** A new name (without the " Radio" ending; an empty one keeps the old name). */
    fun rename(id: String, typed: String) {
        val name = SavedMix.cleanName(typed)
        if (name.isEmpty()) return
        change(id, "update") { list -> list.map { if (it.id == id) it.copy(name = name, dateModified = System.currentTimeMillis()) else it } }
    }

    fun setDiscover(id: String, on: Boolean) {
        if (byId(id)?.discover == on) return
        change(id, "update") { list -> list.map { if (it.id == id) it.copy(discover = on, dateModified = System.currentTimeMillis()) else it } }
    }

    fun delete(id: String) {
        change(id, "delete") { list -> list.filter { it.id != id } }
    }

    /** The radio playing is this saved mix: keep its songs with it (they stay on the phone). */
    fun keepSongs(radio: Radio) {
        val id = radio.savedId ?: return
        val now = synchronized(lock) {
            val mix = byId(id) ?: return
            if (mix.songs == radio.trackIds) return
            _mixes.value = _mixes.value.map { if (it.id == id) it.copy(songs = radio.trackIds) else it }
            snapshot()
        }
        scope.launch { write(now) }
    }

    /** A change on the phone, noted for LuxTunes. */
    private fun change(id: String, action: String, edit: (List<SavedMix>) -> List<SavedMix>) {
        val now = synchronized(lock) {
            _mixes.value = edit(_mixes.value)
            val old = edits[id]
            val unsent = old?.action == "create" && old.state == PlaylistEdit.NEW
            val next = when {
                action == "delete" && unsent -> null                     // never sent: nothing to say
                action == "delete" -> MixEdit(id, "delete", PlaylistEdit.NEW)
                unsent -> old                                            // still a create, not written yet
                action == "create" -> MixEdit(id, "create", PlaylistEdit.NEW)
                else -> MixEdit(id, "update", PlaylistEdit.NEW)
            }
            if (next == null) edits.remove(id) else edits[id] = next
            snapshot()
        }
        scope.launch { write(now) }
    }

    // ---- Sync with LuxTunes (called by Repository, on its own thread) ------------------------

    /**
     * library.db's `radio_mixes` (null: this LuxTunes does not sync them). LuxTunes' mixes with
     * the phone's changes not taken yet laid over them. A mix made here that LuxTunes does not
     * have after taking it is sent again; one deleted here that LuxTunes kept (it asked, and the
     * answer was no) comes back. `newLibrary`: synced from a different library, so changes made
     * for the old one are dropped.
     */
    fun takeLibrary(rows: List<SavedMix>?, newLibrary: Boolean) {
        val now = synchronized(lock) {
            if (newLibrary) edits.clear()
            if (rows == null) {
                syncs = false
                if (newLibrary) _mixes.value = emptyList()
                return@synchronized snapshot()
            }
            syncs = true
            val there = rows.map { it.id.uppercase() }.toSet()
            for (e in edits.values.toList()) {
                if (e.state != PlaylistEdit.DELIVERED) continue
                if (e.action != "delete" && e.id.uppercase() !in there) edits[e.id] = e.copy(state = PlaylistEdit.NEW)
                else edits.remove(e.id)
            }
            val mine = _mixes.value.associateBy { it.id.uppercase() }
            val merged = LinkedHashMap<String, SavedMix>()
            for (r in rows) {
                val key = r.id.uppercase()
                merged[key] = r.copy(songs = mine[key]?.songs.orEmpty(), dateAdded = mine[key]?.dateAdded ?: r.dateAdded)
            }
            for (e in edits.values) {
                val key = e.id.uppercase()
                if (e.action == "delete") merged.remove(key)
                else mine[key]?.let { merged[key] = it }
            }
            _mixes.value = merged.values.toList()
            snapshot()
        }
        scope.launch { write(now) }
    }

    /** The changes for changes.json (JSON objects), when LuxTunes takes them; empty otherwise. */
    fun pendingEntries(): List<String> = synchronized(lock) {
        if (!syncs) return emptyList()
        edits.values.filter { it.state != PlaylistEdit.DELIVERED }.sortedBy { it.id }.map { e ->
            val o = JSONObject().put("id", e.id).put("action", e.action)
            val m = byId(e.id)
            if (e.action != "delete" && m != null) {
                o.put("name", m.name).put("kind", m.kind).put("seed", m.seedId).put("discover", if (m.discover) 1 else 0)
            }
            o.toString()
        }
    }

    /** The IDs of the changes [pendingEntries] gives now (to mark them written once the file holds them). */
    fun pendingIds(): Set<String> = synchronized(lock) {
        if (!syncs) emptySet() else edits.values.filter { it.state == PlaylistEdit.NEW }.map { it.id }.toSet()
    }

    /** changes.json now holds the changes with these IDs (from [pendingIds], taken with [pendingEntries]). */
    fun markWritten(ids: Set<String>) {
        if (ids.isEmpty()) return
        val now = synchronized(lock) {
            var changed = false
            for (id in ids) {
                val e = edits[id] ?: continue
                if (e.state == PlaylistEdit.NEW) { edits[id] = e.copy(state = PlaylistEdit.WRITTEN); changed = true }
            }
            if (!changed) return
            snapshot()
        }
        scope.launch { write(now) }
    }

    /** LuxTunes emptied changes.json: what was written has arrived, less the IDs still in the file. */
    fun delivered(stillThere: Set<String>) {
        val now = synchronized(lock) {
            var changed = false
            for (e in edits.values.toList()) {
                if (e.state == PlaylistEdit.WRITTEN && e.id.uppercase() !in stillThere) {
                    // A create taken becomes an update for anything changed after.
                    edits[e.id] = e.copy(state = PlaylistEdit.DELIVERED, action = if (e.action == "create") "update" else e.action)
                    changed = true
                }
            }
            if (!changed) return
            snapshot()
        }
        scope.launch { write(now) }
    }

    // ---- File ------------------------------------------------------------------------------

    private data class Snapshot(val mixes: List<SavedMix>, val edits: List<MixEdit>, val syncs: Boolean)

    private fun snapshot() = Snapshot(_mixes.value, edits.values.toList(), syncs)

    private fun read() {
        runCatching {
            if (!file.isFile) return
            val text = file.readText().trim()
            val o = if (text.startsWith("[")) JSONObject().put("mixes", JSONArray(text)) else JSONObject(text)
            val list = o.optJSONArray("mixes") ?: JSONArray()
            _mixes.value = (0 until list.length()).mapNotNull { i ->
                val m = list.optJSONObject(i) ?: return@mapNotNull null
                val kind = m.optString("kind").takeIf { it in Radio.KINDS } ?: return@mapNotNull null
                val id = m.optString("id").ifEmpty { return@mapNotNull null }
                val songs = m.optJSONArray("songs")
                SavedMix(
                    id = id, name = m.optString("name"), kind = kind, seedId = m.optString("seed"),
                    discover = m.optBoolean("discover"), dateAdded = m.optLong("added"), dateModified = m.optLong("modified"),
                    songs = (0 until (songs?.length() ?: 0)).map { songs!!.optString(it) },
                )
            }
            val pending = o.optJSONArray("edits")
            edits = (0 until (pending?.length() ?: 0)).mapNotNull { i ->
                val e = pending!!.optJSONObject(i) ?: return@mapNotNull null
                MixEdit(e.optString("id").ifEmpty { return@mapNotNull null }, e.optString("action"), e.optInt("state"))
            }.associateBy { it.id }.toMutableMap()
            // Saved before edits were kept: each is a create, sent at the first sync that takes them.
            if (!o.has("edits")) for (m in _mixes.value) edits[m.id] = MixEdit(m.id, "create", PlaylistEdit.NEW)
            syncs = o.optBoolean("syncs")
        }
    }

    private fun write(s: Snapshot) = synchronized(file) {
        val json = JSONObject()
            .put("syncs", s.syncs)
            .put("mixes", JSONArray(s.mixes.map { m ->
                JSONObject().put("id", m.id).put("name", m.name).put("kind", m.kind).put("seed", m.seedId)
                    .put("discover", m.discover).put("added", m.dateAdded).put("modified", m.dateModified)
                    .put("songs", JSONArray(m.songs))
            }))
            .put("edits", JSONArray(s.edits.map { e -> JSONObject().put("id", e.id).put("action", e.action).put("state", e.state) }))
        runCatching {
            val part = File(file.path + ".part")
            part.writeText(json.toString())
            part.renameTo(file)
        }
    }
}
