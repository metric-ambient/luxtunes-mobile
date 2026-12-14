package io.github.metricambient.luxtunes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.data.Podcasts
import io.github.metricambient.luxtunes.data.SponsorScan
import io.github.metricambient.luxtunes.data.WifiSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/*
 * Wi-Fi sync's screens: Settings → Wi-Fi Sync (the switch and the paired computers), each
 * computer's sync screen (modeled on LuxTunes' device page), and the dialogs a sync can
 * bring up anywhere in the app (its questions, and the note after a new pairing).
 */

private val Warning = Color(0xFFE5484D)          // destructive choices

// ---- Settings → Wi-Fi Sync ------------------------------------------------------------------------

@Composable
fun WifiSettingsScreen(nav: NavHostController) {
    val context = LocalContext.current
    val app = app()
    val scope = rememberCoroutineScope()
    val setup by WifiSync.setup.collectAsState()
    var forgetting by remember { mutableStateOf<WifiSync.Paired?>(null) }
    // A cable sync may have just paired a computer (its file is read with the library).
    LaunchedEffect(Unit) { app.repository.refreshAsync() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Wi-Fi Sync")
        if (!WifiSync.supported) {
            Body("Wi-Fi sync needs Android 10 or newer. You can still sync with a USB cable.", Modifier.padding(horizontal = 20.dp))
            return@Column
        }
        ToggleRow(
            "Wi-Fi Sync",
            "To pair a computer, sync once by cable with “Sync this phone over Wi-Fi” ticked in LuxTunes.",
            setup.on,
        ) { on -> WifiSync.setOn(context, on) }
        HorizontalDivider(color = Lux.panel)
        Heading("Paired Computers")
        if (setup.computers.isEmpty()) {
            Body(
                "No computer is paired yet. Sync this phone by cable once, with “Sync this phone over Wi-Fi” ticked in LuxTunes.",
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp), dim = true,
            )
        } else {
            if (!setup.on) Body("Wi-Fi Sync is off.", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), dim = true)
            for (p in setup.computers) {
                val c = p.computer
                Box(Modifier.alpha(if (setup.on) 1f else 0.45f)) {
                    ListRow(
                        c.name,
                        p.lastSynced?.let { "Last synced " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)) }
                            ?: "Not synced over Wi-Fi yet",
                        onClick = { if (setup.on) nav.go(Routes.wifiSync(c.fingerprint)) },
                        leading = { Icon(Icons.Filled.Computer, null, tint = Lux.icon, modifier = Modifier.padding(4.dp)) },
                        menu = listOf("Forget This Computer" to { forgetting = p }),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    forgetting?.let { p ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget “${p.computer.name}”?") },
            text = {
                Text("This phone can no longer sync with it over Wi-Fi. To pair it again, sync by cable with " +
                    "“Sync this phone over Wi-Fi” ticked in LuxTunes.")
            },
            confirmButton = {
                TextButton(onClick = {
                    forgetting = null
                    val folder = app.repository.state.value.folder
                    scope.launch { withContext(Dispatchers.IO) { WifiSync.forget(context, p.computer.fingerprint, folder) } }
                }) { Text("Forget", color = Warning) }
            },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
        )
    }
}

// ---- A computer's sync screen ----------------------------------------------------------------------

@Composable
fun WifiComputerScreen(nav: NavHostController, fingerprint: String) {
    val context = LocalContext.current
    val app = app()
    val setup by WifiSync.setup.collectAsState()
    val state by WifiSync.state.collectAsState()
    val paired = setup.find(fingerprint)
    val s = state
    val mine = when (s) {
        is WifiSync.State.Looking -> s.computer.fingerprint == fingerprint
        is WifiSync.State.Connected -> s.computer.fingerprint == fingerprint
        is WifiSync.State.Idle -> s.fingerprint == fingerprint
    }
    val syncing = mine && s is WifiSync.State.Connected && s.phase is WifiSync.Phase.Syncing
    // Leaving while a sync runs: it goes on, so say so first.
    var askLeave by remember { mutableStateOf(false) }
    BackHandler(enabled = syncing) { askLeave = true }
    if (askLeave) AlertDialog(
        onDismissRequest = { askLeave = false },
        title = { Text("Leave this screen?") },
        text = { Text("The sync goes on in the background. The notification shows its progress.") },
        confirmButton = { TextButton(onClick = { askLeave = false; nav.popBackStack() }) { Text("Leave") } },
        dismissButton = { TextButton(onClick = { askLeave = false }) { Text("Stay") } },
    )

    if (paired == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(nav, "Wi-Fi Sync")
            Body("This computer is no longer paired with this phone.", Modifier.padding(horizontal = 20.dp))
        }
        return
    }
    val computer = paired.computer
    val busyElsewhere = !mine && s !is WifiSync.State.Idle
    fun go(start: String) = WifiSync.connect(context, fingerprint, start) { app.repository.refreshAsync() }

    when {
        mine && s is WifiSync.State.Connected && s.phase is WifiSync.Phase.Choosing ->
            ChoosingScreen(nav, s, s.phase as WifiSync.Phase.Choosing)
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            ScreenTitle(nav, computer.name)
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    !setup.on -> Body("Wi-Fi Sync is off. Turn it on in Settings → Wi-Fi Sync.")
                    busyElsewhere -> Body("Another computer is connected over Wi-Fi now. Disconnect it first.")
                    mine && s is WifiSync.State.Looking -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = Lux.accent, strokeWidth = 3.dp, modifier = Modifier.padding(4.dp))
                            Body("Looking for ${computer.name}…")
                        }
                        OutlinedButton(onClick = { WifiSync.disconnect("Cancelled.") }) { Text("Cancel", color = Lux.text) }
                    }
                    mine && s is WifiSync.State.Connected -> ConnectedPart(s)
                    else -> {
                        val idle = s as? WifiSync.State.Idle
                        if (mine && idle?.ended != null) Message(idle.ended, if (idle.failed) Lux.accent else Lux.text)
                        Body("Sync this phone with LuxTunes on ${computer.name} over Wi-Fi. LuxTunes has to be open there, with Wi-Fi sync turned on in Preferences → Network.", dim = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccentButton("Sync Now") { go("sync") }
                            OutlinedButton(onClick = { go("connect") }) { Text("Connect Only", color = Lux.text) }
                        }
                        Body("Sync Now: choose what to sync here, and sync. Connect Only: the phone shows under DEVICES in LuxTunes, and the sync is started and answered on the computer.", dim = true)
                    }
                }
            }
            // Room for the floating player and sync bar, which sit over the bottom of the screen.
            Spacer(Modifier.height(24.dp + LocalMiniSpace.current))
        }
    }
}

/** Connected, not choosing: the sync's progress (Sync Now), or what LuxTunes is doing (Connect Only). */
@Composable
private fun ConnectedPart(s: WifiSync.State.Connected) {
    Message("Connected to ${s.luxtunes} on ${s.computer.name}.", Lux.text)
    s.result?.let { Body(it) }
    when (val phase = s.phase) {
        is WifiSync.Phase.Syncing -> {
            // Its progress shows in the floating bar at the bottom of the screen.
            Body(if (phase.cancelling) "Cancelling. LuxTunes finishes the step it is in, then stops." else "Syncing. You can leave this screen: the sync goes on, and the bar at the bottom shows it everywhere in the app.", dim = true)
            OutlinedButton(onClick = { WifiSync.cancelSync() }, enabled = !phase.cancelling) { Text("Cancel Sync", color = Lux.text) }
        }
        else -> {
            if (s.start == "connect") {
                Body("The phone shows under DEVICES in LuxTunes. Start the sync there. The music library updates here when the connection ends.", dim = true)
                s.activity?.let { a ->
                    Body(a.now)
                    Body("${plural(a.received, "file")} received · ${plural(a.sent, "file")} sent" +
                        if (a.removed > 0) " · ${plural(a.removed, "file")} removed" else "", dim = true)
                }
            } else {
                Body("Waiting for LuxTunes…", dim = true)
            }
            OutlinedButton(onClick = { WifiSync.disconnect() }) { Text("Disconnect", color = Lux.text) }
        }
    }
}

// ---- Choosing what to sync -------------------------------------------------------------------------

/** Which settings each tab holds (LuxTunes' own names), and the catalogue list each list field picks from. */
private class Tab(val title: String, val fields: List<String>, val catalogue: List<String>)

private val TABS = listOf(
    // List buttons right under the choice that shows them ("Selected playlists, artists, …").
    Tab("Music", listOf("sync_music", "music_mode", "playlists", "artists", "albums", "genres", "include_music_videos", "autofill"),
        listOf("playlists", "artists", "albums", "genres")),
    Tab("Podcasts", listOf("sync_podcasts", "podcasts_auto", "podcasts_rule", "podcasts_scope", "podcast_shows", "podcast_episodes"), listOf("podcasts")),
    Tab("Books", listOf("sync_books", "books_mode", "books"), listOf("books")),
    Tab("Movies", listOf("sync_movies", "movies_auto", "movies_rule", "movies"), listOf("movies")),
    Tab("TV Shows", listOf("sync_tv", "tv_auto", "tv_rule", "tv_scope", "tv_shows", "tv_episodes"), listOf("tv")),
)

private val LABELS = mapOf(
    "sync_music" to "Sync Music", "include_music_videos" to "Include music videos",
    "autofill" to "Automatically fill free space with songs",
    "sync_podcasts" to "Sync Podcasts", "podcasts_auto" to "Automatically include",
    "podcasts_rule" to "Episodes", "podcasts_scope" to "Of",
    "sync_books" to "Sync Books", "books_mode" to "Books",
    "sync_movies" to "Sync Movies", "movies_auto" to "Automatically include", "movies_rule" to "Movies",
    "sync_tv" to "Sync TV Shows", "tv_auto" to "Automatically include", "tv_rule" to "Episodes", "tv_scope" to "Of",
    "music_mode" to "Music", "only_checked" to "Sync only checked songs and videos",
    "convert" to "Convert higher bit rate songs", "convert_kbps" to "Bit rate",
    "android_delete_unselected" to "Remove items that are no longer chosen",
    "playlists" to "Playlists", "artists" to "Artists", "albums" to "Albums", "genres" to "Genres",
    "podcast_shows" to "Podcasts", "podcast_episodes" to "Episodes", "books" to "Books", "movies" to "Movies",
    "tv_shows" to "Shows", "tv_episodes" to "Episodes",
)

private fun label(field: String) = LABELS[field] ?: field.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** A sync choice's current value, kept as Kotlin values the screen can watch. */
private fun valueOf(v: Any?): Any? = when (v) {
    is JSONArray -> (0 until v.length()).map { v.opt(it).toString() }
    JSONObject.NULL -> null
    else -> v
}

@Composable
private fun ChoosingScreen(nav: NavHostController, s: WifiSync.State.Connected, phase: WifiSync.Phase.Choosing) {
    val request = phase.request
    val fields = request.optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    val options = request.optJSONObject("options") ?: JSONObject()
    val catalogue = request.optJSONObject("catalogue") ?: JSONObject()
    // The person's choices: from LuxTunes, then as changed here. Each new "choices" (a new
    // estimate) is taken in only if nothing was changed since the last one was asked for.
    val values = remember(s.computer.fingerprint) { mutableStateMapOf<String, Any?>() }
    var edits by remember { mutableIntStateOf(0) }
    var sentEdits by remember { mutableIntStateOf(-1) }
    LaunchedEffect(phase.seq) {
        if (sentEdits == edits || values.isEmpty()) {
            val settings = request.optJSONObject("settings") ?: JSONObject()
            values.clear()
            for (k in settings.keys()) values[k] = valueOf(settings.opt(k))
        }
    }
    fun settingsJson(): JSONObject {
        val o = JSONObject()
        for (f in fields) if (values.containsKey(f)) {
            when (val v = values[f]) {
                is List<*> -> o.put(f, JSONArray(v))
                null -> o.put(f, JSONObject.NULL)
                else -> o.put(f, v)
            }
        }
        return o
    }
    // A change asks LuxTunes for a new estimate (after a short pause, so taps add up).
    LaunchedEffect(edits) {
        if (edits == 0) return@LaunchedEffect
        delay(600)
        sentEdits = edits
        WifiSync.answerChoices(JSONObject().put("action", "estimate").put("settings", settingsJson()))
    }
    fun change(field: String, value: Any?) { values[field] = value; edits++ }

    val tabs = TABS.filter { t -> t.catalogue.any { (catalogue.optJSONArray(it)?.length() ?: 0) > 0 } && t.fields.any { it in fields } }
    val general = fields.filter { f -> TABS.none { f in it.fields } && f !in STORAGE_FIELDS && values[f] != null }
    var tabIndex by remember { mutableIntStateOf(0) }
    val tab = tabs.getOrNull(tabIndex.coerceIn(0, maxOf(0, tabs.size - 1)))
    // The list being picked from (a pop-up over the screen), if any.
    var picking by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val phoneStorages = remember { WifiSync.storages(context).keys.toList() }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(nav, s.computer.name)
        CapacityBar(request, edits != sentEdits && edits > 0)
        s.result?.let { Body(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        if (tabs.size > 1) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEachIndexed { i, t ->
                val on = t === tab
                Text(
                    t.title, color = if (on) Lux.onAccent else Lux.text, fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Lux.accent else Lux.raised)
                        .clickable { tabIndex = i }.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item(key = "sync_to") { SyncToRow(request, fields, values, phoneStorages, ::change) }
            if (tab != null) tabItems(tab, fields, options, catalogue, values, ::change) { picking = it }
            if (general.isNotEmpty()) {
                item { Heading("Options") }
                for (f in general) fieldItem(f, options, values, ::change, enabled = true)
            }
        }
        // Sync and Disconnect stay at the bottom, above the floating player and sync bar.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + LocalMiniSpace.current),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Not while the choices are too much to fit (or a new estimate is still being worked out).
            val tooBig = request.optJSONObject("estimate")?.optBoolean("too_big") ?: false
            AccentButton("Sync", enabled = !tooBig && (edits == 0 || edits == sentEdits)) {
                WifiSync.answerChoices(JSONObject().put("action", "sync").put("settings", settingsJson()))
            }
            OutlinedButton(onClick = { WifiSync.closeChoices() }) { Text("Disconnect", color = Lux.text) }
        }
    }
    picking?.let { f ->
        @Suppress("UNCHECKED_CAST")
        val old = (values[f] as? List<String>).orEmpty()
        val entries = remember(f, catalogue) { entriesFor(f, catalogue) }
        ListPicker(label(f), entries, old.toSet(), onDismiss = { picking = null }) { picked ->
            picking = null
            // Keep the order LuxTunes had; add new ones in the list's order.
            val list = old.filter { it in picked } + entries.map { it.key }.filter { it in picked && it !in old }
            if (list.toSet() != old.toSet()) change(f, list)
        }
    }
}

/** Where the sync goes on the phone: LuxTunes' own settings, sent only if LuxTunes lets the phone change them. */
private val STORAGE_FIELDS = setOf("android_storage", "android_storage_kind")

/**
 * Sync To: the phone's internal storage or its SD card. The first storage is the internal
 * one. Older LuxTunes on the computer cannot take this choice, so the row then only shows where it goes.
 */
@Composable
private fun SyncToRow(request: JSONObject, fields: List<String>, values: Map<String, Any?>, storages: List<String>, change: (String, Any?) -> Unit) {
    val canChoose = "android_storage" in fields && storages.size > 1
    val current = (values["android_storage"] as? String)?.takeIf { it in storages }
        ?: request.optJSONObject("capacity")?.optString("storage")?.ifBlank { null }
        ?: storages.firstOrNull() ?: "Phone"
    val note = when {
        storages.size < 2 -> "No SD card found"
        !canChoose -> "To choose, update LuxTunes on the computer"
        else -> null
    }
    Column(Modifier.alpha(if (canChoose) 1f else 0.7f)) {
        ChoiceRow("Sync To", current + (note?.let { " · $it" } ?: "")) {
            if (!canChoose) return@ChoiceRow
            Dialogs.show(DialogRequest.Choose("Sync To", storages, storages.indexOf(current)) { i ->
                change("android_storage", storages[i])
                if ("android_storage_kind" in fields) change("android_storage_kind", if (i == 0) "internal" else "removable")
            })
        }
    }
    HorizontalDivider(color = Lux.panel)
}

/** Used and free space on the phone's storage, and what LuxTunes estimates is left after the sync. */
@Composable
private fun CapacityBar(request: JSONObject, waiting: Boolean) {
    val cap = request.optJSONObject("capacity") ?: JSONObject()
    val est = request.optJSONObject("estimate") ?: JSONObject()
    val total = cap.optLong("capacity", 0L)
    // LuxTunes' estimate, in the same parts as its capacity bar: audio, video, other, free.
    val audio = est.optLong("audio", 0L)
    val video = est.optLong("video", 0L)
    val other = est.optLong("other", 0L)
    val free = if (est.has("free")) est.optLong("free") else cap.optLong("free", 0L)
    val tooBig = est.optBoolean("too_big")
    val missing = est.optInt("missing", 0)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        if (total > 0) {
            Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Lux.panel)) {
                for ((part, color) in listOf(audio to Lux.accent, video to Lux.accent.copy(alpha = 0.6f), other to Lux.dim)) {
                    val share = (part.toFloat() / total).coerceIn(0f, 1f)
                    if (share > 0f) Box(Modifier.weight(share).fillMaxHeight().background(if (tooBig) Warning else color))
                }
                val rest = (1f - (audio + video + other).toFloat() / total).coerceIn(0f, 1f)
                if (rest > 0f) Spacer(Modifier.weight(rest))
            }
        }
        val counts = listOfNotNull(
            est.optInt("songs", 0).takeIf { it > 0 }?.let { plural(it, "song") },
            est.optInt("movies", 0).takeIf { it > 0 }?.let { plural(it, "movie") },
            est.optInt("episodes", 0).takeIf { it > 0 }?.let { plural(it, "episode") },
            est.optInt("podcasts", 0).takeIf { it > 0 }?.let { plural(it, "podcast episode") },
            est.optInt("books", 0).takeIf { it > 0 }?.let { plural(it, "book") },
        ).joinToString(" · ")
        Text(
            when {
                waiting -> "Working out the space…"
                tooBig -> "Too much to fit on the phone. Choose less to sync."
                else -> "${size(maxOf(0L, free))} free after the sync" + (cap.optString("storage").ifBlank { null }?.let { " ($it)" } ?: "")
            },
            color = if (tooBig && !waiting) Warning else Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
        )
        if (counts.isNotEmpty()) Text(counts, color = Lux.dim, fontSize = 13.sp)
        if (missing > 0) Text("${plural(missing, "item")} cannot be found on the computer.", color = Lux.dim, fontSize = 13.sp)
    }
}

private fun size(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1e6)
    else -> "%.0f KB".format(bytes / 1e3)
}

/** One tab's settings: its switch first; the rest only while it is on, lists as their mode says. */
private fun LazyListScope.tabItems(
    tab: Tab, fields: List<String>, options: JSONObject, catalogue: JSONObject,
    values: Map<String, Any?>, change: (String, Any?) -> Unit, open: (String) -> Unit,
) {
    val switch = tab.fields.first()
    val on = if (switch in fields) values[switch] as? Boolean ?: true else true
    for (f in tab.fields) {
        if (f !in fields || !values.containsKey(f)) continue
        if (f != switch && !on) continue
        if (values[f] is List<*>) {
            if (!listShown(f, values)) continue
            // A button under the mode choice; the list opens in a pop-up.
            val entries = entriesFor(f, catalogue)
            @Suppress("UNCHECKED_CAST")
            val chosen = (values[f] as List<String>).toSet()
            val count = entries.count { it.key in chosen }
            val summary = when {
                entries.isEmpty() -> "None on the computer"
                count == 0 -> "None chosen"
                count == entries.size -> "All ${entries.size} chosen"
                else -> "$count of ${entries.size} chosen"
            }
            item(key = "list:$f") { ListButton(label(f), summary, enabled = entries.isNotEmpty()) { open(f) } }
        } else {
            fieldItem(f, options, values, change, enabled = true)
        }
    }
}

/** Lists that are only picked from in some modes ("selected" playlists, artists, …). */
private fun listShown(field: String, values: Map<String, Any?>): Boolean {
    val music = values["music_mode"] as? String
    return when (field) {
        "playlists" -> music == null || music != "all"
        "artists", "albums", "genres" -> music == null || music == "selected"
        "books" -> (values["books_mode"] as? String).let { it == null || it != "all" }
        else -> true
    }
}

private class Entry(val key: String, val title: String, val detail: String?)

/** The catalogue items a list field picks from: their keys (as LuxTunes saves them) and names. */
private fun entriesFor(field: String, catalogue: JSONObject): List<Entry> {
    // Each catalogue item is an object, or just a name (artists, genres).
    fun list(name: String): List<Any> = catalogue.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) } }.orEmpty()
    fun text(o: Any, key: String): String? = (o as? JSONObject)?.optString(key)?.ifBlank { null }
    fun detail(o: Any): String? {
        val j = o as? JSONObject ?: return null
        val count = j.optInt("count", -1)
        val bytes = j.optLong("bytes", -1L)
        val minutes = j.optInt("minutes", -1)
        val season = j.optInt("season", -1)
        val episode = j.optInt("episode", -1)
        return listOfNotNull(
            text(o, "artist") ?: text(o, "author"),
            if (season > 0 && episode > 0) "Season $season, episode $episode" else null,
            text(o, "date"),
            if (minutes > 0) "$minutes min" else null,
            if (count >= 0) plural(count, "item") else null,
            if (bytes >= 0) size(bytes) else null,
            if (j.optBoolean("played", true)) null else "Not played",
        ).joinToString(" · ").ifBlank { null }
    }
    fun keyOf(o: Any, prefer: String): String =
        if (o is String) o else text(o, prefer) ?: text(o, "key") ?: text(o, "id") ?: text(o, "name").orEmpty()
    fun titleOf(o: Any): String =
        if (o is String) o else text(o, "name") ?: text(o, "title") ?: text(o, "album") ?: keyOf(o, "key")
    fun episodes(group: String): List<Entry> = list(group).flatMap { show ->
        val a = (show as? JSONObject)?.optJSONArray("episodes") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { ep ->
            Entry(keyOf(ep, "id"), titleOf(ep), listOfNotNull(text(show, "name"), detail(ep)).joinToString(" · "))
        }
    }
    fun plain(name: String, prefer: String) = list(name).map { Entry(keyOf(it, prefer), titleOf(it), detail(it)) }
    return when (field) {
        "playlists" -> plain("playlists", "id")
        "artists" -> plain("artists", "name")
        "albums" -> plain("albums", "key")
        "genres" -> plain("genres", "name")
        "podcast_shows" -> plain("podcasts", "name")
        "podcast_episodes" -> episodes("podcasts")
        "books" -> plain("books", "key")
        "movies" -> plain("movies", "id")
        "tv_shows" -> plain("tv", "key")
        "tv_episodes" -> episodes("tv")
        else -> emptyList()
    }.filter { it.key.isNotEmpty() }.distinctBy { it.key }
}

/** A switch, or a choice from LuxTunes' list of values (with its labels). Other kinds are kept as they are. */
private fun LazyListScope.fieldItem(field: String, options: JSONObject, values: Map<String, Any?>, change: (String, Any?) -> Unit, enabled: Boolean) {
    val value = values[field]
    val choices = options.optJSONArray(field)
    when {
        value is Boolean -> item(key = field) { ToggleRow(label(field), "", value) { if (enabled) change(field, it) } }
        choices != null -> item(key = field) {
            val pairs = (0 until choices.length()).mapNotNull { choices.optJSONArray(it) }.map { it.opt(0) to it.optString(1) }
            val current = pairs.indexOfFirst { it.first.toString() == value.toString() }
            ChoiceRow(label(field), pairs.getOrNull(current)?.second ?: value.toString()) {
                Dialogs.show(DialogRequest.Choose(label(field), pairs.map { it.second }, current) { i ->
                    change(field, pairs[i].first)
                })
            }
        }
    }
}

/** A list field's button: its name, how many are chosen, and an arrow. Set in a little, under its mode choice. */
@Composable
private fun ListButton(label: String, summary: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clickable(enabled = enabled, onClick = onClick)
            .padding(start = 32.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Lux.text, fontSize = 17.sp)
            Text(summary, color = Lux.dim, fontSize = 14.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Lux.icon)
    }
}

/**
 * Picks items from one list (artists, playlists, …) in a full-screen pop-up: search, Select All,
 * Clear, and ticks. Nothing changes until Done, so LuxTunes is asked for one new estimate.
 */
@Composable
private fun ListPicker(title: String, entries: List<Entry>, chosen: Set<String>, onDismiss: () -> Unit, onDone: (Set<String>) -> Unit) {
    var picked by remember { mutableStateOf(chosen) }
    var query by remember { mutableStateOf("") }
    val shown = remember(query, entries) { entries.filter { matches(query, it.title, it.detail.orEmpty()) } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Lux.background) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = Lux.text) }
                    Text(title, color = Lux.text, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    TextButton(onClick = { onDone(picked) }) { Text("Done", color = Lux.accent, fontWeight = FontWeight.Medium) }
                }
                if (entries.size > 8) SearchField(query, { query = it })
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val n = entries.count { it.key in picked }
                    Text("$n of ${entries.size} chosen", color = Lux.dim, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    // Both act on what the search shows.
                    TextButton(onClick = { picked = picked + shown.map { it.key } }) { Text("Select All", color = Lux.accent) }
                    TextButton(onClick = { picked = picked - shown.map { it.key }.toSet() }) { Text("Clear", color = Lux.accent) }
                }
                HorizontalDivider(color = Lux.panel)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(shown, key = { it.key }) { e ->
                        CheckRow(e.title, e.detail, e.key in picked) { tick -> picked = if (tick) picked + e.key else picked - e.key }
                    }
                    if (shown.isEmpty()) item { Body("Nothing matches.", Modifier.padding(20.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = onChange, colors = CheckboxDefaults.colors(checkedColor = Lux.accent, checkmarkColor = Lux.onAccent, uncheckedColor = Lux.dim))
        Column(Modifier.weight(1f)) {
            Text(title, color = Lux.text, fontSize = 16.sp, maxLines = 1)
            if (!detail.isNullOrBlank()) Text(detail, color = Lux.dim, fontSize = 13.sp, maxLines = 1)
        }
    }
}

// ---- The floating sync bar ----------------------------------------------------------------------

/** How tall the floating sync bar is (lists leave room for it). */
val SYNC_BAR = 46.dp

/**
 * While a Wi-Fi sync runs: what it is doing and a progress bar, hovering above the floating
 * player (and on the sync screen and in Now Playing). Then the computer's result for a few
 * seconds. Tapping it opens the computer's sync screen. The same bar shows a podcast refresh
 * or download (with Cancel); tapping it opens that podcast's All Episodes. A Wi-Fi sync
 * comes first if both run. Nothing shows when neither runs. `onOpen` gets the screen's route.
 */
@Composable
fun SyncBar(onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val wifi by WifiSync.banner.collectAsState()
    val podcast by Podcasts.bar.collectAsState()
    val scan by SponsorScan.progress.collectAsState()
    val w = wifi
    if (w != null) {
        val progress = when {
            w.idle -> 0f
            w.finished -> 1f
            w.total > 0 -> (w.done.toFloat() / w.total).coerceIn(0f, 1f)
            else -> null
        }
        FloatingBar(w.text, progress, modifier, onClick = { onOpen(Routes.wifiSync(w.fingerprint)) })
        return
    }
    val p = podcast
    if (p == null) {
        // Looking through podcast episodes for sponsor segments: Stop ends it for now.
        val s = scan ?: return
        FloatingBar(s.text, if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null, modifier,
            onClick = null, onCancel = { SponsorScan.stop() }, cancelLabel = "Stop")
        return
    }
    FloatingBar(
        p.text, p.progress, modifier,
        onClick = p.feedUrl?.let { url -> { onOpen(Routes.podcast(url)) } },
        onCancel = if (p.finished) null else ({ Podcasts.cancel() }),
    )
}

/** The floating bar itself: a line of text (and Cancel), and a progress bar (null: it moves by itself). */
@Composable
private fun FloatingBar(
    text: String, progress: Float?, modifier: Modifier, onClick: (() -> Unit)?, onCancel: (() -> Unit)? = null,
    cancelLabel: String = "Cancel",
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .height(SYNC_BAR)
            .shadow(8.dp, shape)
            .clip(shape)
            .background(Lux.raised)
            .let { if (onClick != null) it.clickable(onClickLabel = "Open", onClick = onClick) else it }
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Lux.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (onCancel != null) Text(
                cancelLabel, color = Lux.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(onClick = onCancel).padding(start = 12.dp),
            )
        }
        Spacer(Modifier.height(5.dp))
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, color = Lux.accent, trackColor = Lux.panel, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(color = Lux.accent, trackColor = Lux.panel, modifier = Modifier.fillMaxWidth())
        }
    }
}

// ---- Dialogs that can come up anywhere ------------------------------------------------------------

/** A question from a sync started on the phone, and the note after a cable sync paired a new computer. */
@Composable
fun WifiSyncDialogs() {
    val question by WifiSync.question.collectAsState()
    val news by WifiSync.news.collectAsState()
    question?.let { q ->
        val choices = q.optJSONArray("choices")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it) } }.orEmpty()
        val default = q.optString("default").ifBlank { choices.firstOrNull()?.optString(0).orEmpty() }
        val details = q.optJSONArray("details")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        var showDetails by remember(q) { mutableStateOf(false) }
        AlertDialog(
            // Back or a tap outside: the default answer.
            onDismissRequest = { WifiSync.answer(default) },
            title = { Text(q.optString("title").ifBlank { "Sync" }) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(q.optString("text"))
                    if (details.isNotEmpty()) {
                        TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "Hide Details" else "Show Details") }
                        if (showDetails) for (line in details) Text(line, fontSize = 13.sp, color = Lux.dim)
                    }
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    for (c in choices) {
                        val destructive = c.optString(2) == "destructive"
                        TextButton(onClick = { WifiSync.answer(c.optString(0)) }) {
                            Text(c.optString(1), color = if (destructive) Warning else Lux.accent)
                        }
                    }
                }
            },
        )
    }
    if (question == null) news?.let { text ->
        AlertDialog(
            onDismissRequest = { WifiSync.newsShown() },
            title = { Text("Wi-Fi Sync") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { WifiSync.newsShown() }) { Text("OK") } },
        )
    }
}

// ---- Small pieces -------------------------------------------------------------------------------

@Composable
private fun AccentButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = Lux.accent, contentColor = Lux.onAccent)) { Text(label) }
}

@Composable
private fun Message(text: String, color: Color) {
    Text(text, color = color, fontSize = 17.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Body(text: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    Text(text, color = if (dim) Lux.dim else Lux.text, fontSize = 15.sp, modifier = modifier.fillMaxWidth())
}
