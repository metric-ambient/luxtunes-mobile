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
 * A saved Radio Mix: not a list of songs, but what the mix is made from. Opening it starts that
 * mix again, and it keeps growing as it plays. `name` is stored without " Radio"; it is shown
 * with it ([shownName]).
 */
data class SavedMix(
    val id: String,                 // 16 hex digits
    val name: String,
    val kind: String,               // "song", "album", or "artist"
    val seedId: String,             // the song it starts from
    val discover: Boolean = false,
    val dateAdded: Long = 0,        // Unix ms
    val dateModified: Long = 0,
) {
    val shownName: String get() = "$name Radio"

    companion object {
        private val RADIO_END = Regex("""\s*radio\s*$""", RegexOption.IGNORE_CASE)

        /** A typed name as it is stored: trimmed, and without a "Radio" ending (it is always shown). */
        fun cleanName(typed: String): String = typed.trim().replace(RADIO_END, "").trim()

        /** The name a mix gets when saved: its title without " Radio". */
        fun defaultName(radio: Radio): String = cleanName(radio.title).ifEmpty { radio.title.trim() }
    }
}

/** The saved Radio Mixes, kept in the app's own storage (radio/saved.json). */
class SavedMixes(context: Context) {
    private val file = File(File(context.filesDir, "radio").apply { mkdirs() }, "saved.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _mixes = MutableStateFlow(read())
    val mixes: StateFlow<List<SavedMix>> = _mixes.asStateFlow()

    fun byId(id: String?): SavedMix? = id?.let { i -> _mixes.value.firstOrNull { it.id == i } }

    /** The saved mix made from the same start (kind and song), if there is one. */
    fun sameAs(radio: Radio): SavedMix? =
        byId(radio.savedId) ?: _mixes.value.firstOrNull { it.kind == radio.kind && it.seedId == radio.seedId }

    /** Save this radio as a mix (its start and Discover). An already saved one is returned as it is. */
    fun save(radio: Radio): SavedMix {
        sameAs(radio)?.let { return it }
        val now = System.currentTimeMillis()
        val id = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02X".format(it) }
        val mix = SavedMix(id, SavedMix.defaultName(radio), radio.kind, radio.seedId, radio.discover, now, now)
        change { it + mix }
        return mix
    }

    /** A new name (without the " Radio" ending; an empty one keeps the old name). */
    fun rename(id: String, typed: String) {
        val name = SavedMix.cleanName(typed)
        if (name.isEmpty()) return
        change { list -> list.map { if (it.id == id) it.copy(name = name, dateModified = System.currentTimeMillis()) else it } }
    }

    fun setDiscover(id: String, on: Boolean) {
        change { list -> list.map { if (it.id == id && it.discover != on) it.copy(discover = on, dateModified = System.currentTimeMillis()) else it } }
    }

    fun delete(id: String) {
        change { list -> list.filter { it.id != id } }
    }

    private fun change(edit: (List<SavedMix>) -> List<SavedMix>) {
        val now = synchronized(lock) {
            val next = edit(_mixes.value)
            _mixes.value = next
            next
        }
        scope.launch { write(now) }
    }

    // ---- File ------------------------------------------------------------------------------

    private fun read(): List<SavedMix> = runCatching {
        if (!file.isFile) return emptyList()
        val list = JSONArray(file.readText())
        (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            val kind = o.optString("kind").takeIf { it in Radio.KINDS } ?: return@mapNotNull null
            SavedMix(
                id = o.optString("id").ifEmpty { return@mapNotNull null },
                name = o.optString("name"),
                kind = kind,
                seedId = o.optString("seed"),
                discover = o.optBoolean("discover"),
                dateAdded = o.optLong("added"),
                dateModified = o.optLong("modified"),
            )
        }
    }.getOrDefault(emptyList())

    private fun write(list: List<SavedMix>) = synchronized(file) {
        val json = JSONArray(list.map { m ->
            JSONObject().put("id", m.id).put("name", m.name).put("kind", m.kind).put("seed", m.seedId)
                .put("discover", m.discover).put("added", m.dateAdded).put("modified", m.dateModified)
        })
        runCatching {
            val part = File(file.path + ".part")
            part.writeText(json.toString())
            part.renameTo(file)
        }
    }
}
