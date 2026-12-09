package io.github.metricambient.luxtunes.tv.streaming

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import coil.ImageLoader
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.ImageRequest
import coil.request.Options
import io.github.metricambient.luxtunes.data.AppLog
import io.github.metricambient.luxtunes.data.LibrarySource
import io.github.metricambient.luxtunes.data.SourceFolder
import io.github.metricambient.luxtunes.data.SourcePlaylist
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.trackOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLException

/**
 * The paired computer's library, streamed over the home network (TV streaming protocol 1):
 * the list of items, their art, and their files, with plays, skips, places, and ratings
 * sent back as they happen (kept and sent later when the computer cannot be reached).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class StreamingLibrary(context: Context, val computer: PairedComputer) : LibrarySource {
    private val appContext = context.applicationContext
    private val client = TvPairing.client(computer)
    private val base = "https://${computer.address}:${computer.port}/tv/v1"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheFile = File(appContext.filesDir, "tv-library.json")
    private val eventsFile = File(appContext.filesDir, "tv-events.json")
    private val artDir = File(appContext.cacheDir, "tv-art").apply { mkdirs() }

    override val name: String get() = computer.name

    private companion object {
        const val ART_AT_ONCE = 4
    }

    /** How the library is doing: what the screens show besides the items. */
    sealed interface Status {
        data object Loading : Status
        data object Ready : Status
        data object Unreachable : Status
        data object Forgotten : Status
        /** Playing stopped because the computer stopped answering (LuxTunes closed, or the computer asleep or away). */
        data object Stopped : Status
        data class Failed(val why: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Loading)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _items = MutableStateFlow<List<Track>>(emptyList())
    override val items: StateFlow<List<Track>> = _items.asStateFlow()
    private val _playlists = MutableStateFlow<List<SourcePlaylist>>(emptyList())
    override val playlists: StateFlow<List<SourcePlaylist>> = _playlists.asStateFlow()
    private val _folders = MutableStateFlow<List<SourceFolder>>(emptyList())
    override val folders: StateFlow<List<SourceFolder>> = _folders.asStateFlow()

    @Volatile private var byId: Map<String, Track> = emptyMap()
    @Volatile private var version: String? = null
    private val loading = Mutex()
    /** What this LuxTunes can do besides streaming (from its hello). */
    @Volatile private var features: Set<String> = emptySet()
    /** Playlists made on the TV, until the computer's library has them (with when they were made). */
    private val madeHere = java.util.concurrent.ConcurrentHashMap<String, Pair<SourcePlaylist, Long>>()
    /** Playlists deleted here, kept out of the list until the computer's library no longer has them (or 120 s). */
    private val deletedHere = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Events waiting to be sent (declared before init, whose work may start at once on another thread).
    private val events = ArrayList<JSONObject>()
    private var sending: Job? = null

    init {
        scope.launch {
            // Last time's library first, so the screens fill at once; then what changed.
            runCatching { if (cacheFile.isFile) take(JSONObject(cacheFile.readText())) }
            loadEvents()
            refresh()
        }
    }

    /** Ask the computer for the library (only what changed is sent again), and send waiting events. */
    fun refresh() {
        scope.launch {
            loading.withLock {
                if (byId.isEmpty()) _status.value = Status.Loading
                try {
                    // What this LuxTunes can do besides streaming (making playlists, for one).
                    runCatching {
                        val (helloCode, helloText) = get("$base/hello")
                        if (helloCode == 200) {
                            val f = JSONObject(helloText).optJSONArray("features")
                            features = (0 until (f?.length() ?: 0)).map { f!!.optString(it) }.toSet()
                        }
                    }
                    val since = version?.let { "?since=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
                    val (code, text) = get("$base/library$since")
                    when (code) {
                        200 -> {
                            val json = JSONObject(text)
                            if (!json.optBoolean("unchanged", false)) {
                                take(json)
                                AppLog.i("TvStreaming", "library from the computer: ${byId.size} items, ${_playlists.value.size} playlists")
                                runCatching {
                                    val part = File(cacheFile.path + ".part")
                                    part.writeText(text)
                                    part.renameTo(cacheFile)
                                }
                            }
                            _status.value = Status.Ready
                            sendEvents()
                        }
                        403 -> {
                            AppLog.w("TvStreaming", "the computer no longer accepts this TV (403)")
                            _status.value = Status.Forgotten
                        }
                        else -> {
                            AppLog.w("TvStreaming", "library answer $code")
                            _status.value = Status.Failed("library $code")
                        }
                    }
                } catch (e: Exception) {
                    AppLog.w("TvStreaming", "could not reach the computer: $e")
                    _status.value = failure(e)
                }
            }
        }
    }


    /** Whether LuxTunes on the computer takes new playlists (and songs added to them) from the TV. */
    val makesPlaylists: Boolean get() = "playlists" in features

    /**
     * A new playlist (plain, at the top level) with these items. It shows at once; the computer
     * gets it as an event, and the library from it then replaces this copy. Returns its id.
     */
    fun newPlaylist(name: String, ids: List<String>): String {
        val id = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02X".format(it) }
        val made = SourcePlaylist(id, name, null, ids)
        madeHere[id] = made to System.currentTimeMillis()
        _playlists.value = _playlists.value + made
        add(JSONObject().put("type", "playlist_create").put("playlist", id).put("name", name).put("items", JSONArray(ids)))
        return id
    }

    /** These items added to the end of a plain playlist (shown at once, sent as an event). */
    fun addToPlaylist(id: String, ids: List<String>) {
        if (ids.isEmpty()) return
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(trackIds = it.trackIds + ids) else it }
        madeHere[id]?.let { (p, at) -> madeHere[id] = p.copy(trackIds = p.trackIds + ids) to at }
        add(JSONObject().put("type", "playlist_add").put("playlist", id).put("items", JSONArray(ids)))
    }

    /** Whether LuxTunes on the computer keeps a log the TV sends (for Report a Problem there). */
    val takesLog: Boolean get() = "log" in features

    /**
     * Send the TV's log (cleaned already) to the computer: at most 1,000,000 characters, the
     * end when it is longer. True when the computer kept it.
     */
    suspend fun sendLog(text: String): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("text", text.takeLast(1_000_000)).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        try {
            client.newCall(Request.Builder().url("$base/log").post(body).build()).execute().use { r ->
                r.code == 200 && runCatching { JSONObject(r.body?.string().orEmpty()).optBoolean("saved") }.getOrDefault(false)
            }
        } catch (e: IOException) {
            AppLog.w("TvStreaming", "log not sent: $e")
            false
        }
    }

    /** Whether LuxTunes on the computer also takes renamed and deleted playlists, and songs taken out. */
    val editsPlaylists: Boolean get() = makesPlaylists && "playlist_edits" in features

    /** A new name for a playlist (shown at once, sent as an event). */
    fun renamePlaylist(id: String, name: String) {
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(name = name) else it }
        madeHere[id]?.let { (p, at) -> madeHere[id] = p.copy(name = name) to at }
        add(JSONObject().put("type", "playlist_rename").put("playlist", id).put("name", name))
    }

    /** A playlist deleted (gone at once, sent as an event). */
    fun deletePlaylist(id: String) {
        deletedHere[id] = System.currentTimeMillis()
        madeHere.remove(id)
        _playlists.value = _playlists.value.filter { it.id != id }
        add(JSONObject().put("type", "playlist_delete").put("playlist", id))
    }

    /** The song at this place in a plain playlist taken out (gone at once, sent as an event). */
    fun removeFromPlaylist(id: String, position: Int, item: String) {
        fun cut(p: SourcePlaylist) =
            if (p.trackIds.getOrNull(position) == item) p.copy(trackIds = p.trackIds.filterIndexed { i, _ -> i != position }) else p
        _playlists.value = _playlists.value.map { if (it.id == id) cut(it) else it }
        madeHere[id]?.let { (p, at) -> madeHere[id] = cut(p) to at }
        add(JSONObject().put("type", "playlist_remove").put("playlist", id).put("position", position).put("item", item))
    }

    /** Playing stopped on an error: if the computer no longer answers, say so. */
    fun lost() {
        scope.launch {
            try {
                if (get("$base/hello").first == 403) _status.value = Status.Forgotten
            } catch (e: SSLException) {
                AppLog.w("TvStreaming", "playing stopped, the computer refused the connection: $e")
                _status.value = Status.Forgotten
            } catch (e: IOException) {
                AppLog.w("TvStreaming", "playing stopped, the computer is not answering: $e")
                _status.value = Status.Stopped
            }
        }
    }

    private fun failure(e: Exception): Status = when (e) {
        // The computer no longer accepts this TV's certificate (or is not the paired one).
        is SSLException -> Status.Forgotten
        is IOException -> Status.Unreachable
        else -> Status.Failed(e.message ?: e.javaClass.simpleName)
    }

    /** The library's JSON: items, playlists, and folders, replacing what was there. */
    private fun take(json: JSONObject) {
        val list = ArrayList<Track>()
        val items = json.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            trackOf(fields(o))?.let(list::add)
        }
        val playlists = ArrayList<SourcePlaylist>()
        val pl = json.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until pl.length()) {
            val o = pl.optJSONObject(i) ?: continue
            val ids = o.optJSONArray("items") ?: JSONArray()
            playlists += SourcePlaylist(
                o.optString("id"), o.optString("name"),
                if (o.isNull("folder")) null else o.optString("folder").ifBlank { null },
                (0 until ids.length()).map { ids.optString(it) },
                o.optBoolean("smart", false),
            )
        }
        val folders = ArrayList<SourceFolder>()
        val fl = json.optJSONArray("folders") ?: JSONArray()
        for (i in 0 until fl.length()) {
            val o = fl.optJSONObject(i) ?: continue
            folders += SourceFolder(o.optString("id"), o.optString("name"),
                if (o.isNull("parent")) null else o.optString("parent").ifBlank { null })
        }
        byId = list.associateBy { it.id }
        _items.value = list
        // Playlists made here that the computer has not answered with yet stay meanwhile.
        val now = System.currentTimeMillis()
        val known = playlists.map { it.id }.toSet()
        madeHere.entries.removeAll { it.key in known || now - it.value.second > 120_000 }
        deletedHere.entries.removeAll { it.key !in known || now - it.value > 120_000 }
        _playlists.value = playlists.filter { !deletedHere.containsKey(it.id) } + madeHere.values.map { it.first }
        _folders.value = folders
        version = json.optString("version").ifBlank { null }
    }

    /** One item's fields, as library.db has them (numbers as Long); its "path" is its id (there are no paths). */
    private fun fields(o: JSONObject): Map<String, Any?> {
        val m = HashMap<String, Any?>()
        for (k in o.keys()) {
            m[k] = when (val v = o.opt(k)) {
                null, JSONObject.NULL -> null
                is Int -> v.toLong()
                is Long -> v
                is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong() else v
                is Boolean -> v
                is Number -> v.toLong()
                else -> v.toString()
            }
        }
        m["path"] = m["id"]
        return m
    }

    override fun track(id: String): Track? = byId[id]

    /** The library as the computer last sent it (its JSON, with its version), for a phone remote. */
    fun libraryText(): String? = runCatching { cacheFile.takeIf { it.isFile }?.readText() }.getOrNull()

    /** The version of the library on hand. */
    val libraryVersion: String? get() = version

    /** An item's art as bytes (fetched from the computer if it is not kept yet), for a phone remote. */
    suspend fun artBytes(id: String, size: Int): ByteArray? {
        val t = track(id) ?: return null
        if (!hasArt(t)) return null
        return artFile(id, if (size > 256) 512 else 256)?.let { runCatching { it.readBytes() }.getOrNull() }
    }

    private fun itemUrl(kind: String, id: String) = "$base/$kind/" + URLEncoder.encode(id, "UTF-8")

    private fun hasArt(t: Track) = t.raw["artwork"] != false

    override fun mediaItem(t: Track): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(t.displayName)
            .setArtist(t.artist)
            .setAlbumTitle(t.album)
            .setAlbumArtist(t.albumArtist)
        // Art already kept on the TV goes with the item; nothing is fetched here, because a
        // whole list's items are made at once before the first one plays.
        if (hasArt(t)) cachedArt(t.id, 512)?.let { meta.setArtworkUri(Uri.fromFile(it)) }
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(Uri.parse(itemUrl("media", t.id)))
            .setMediaMetadata(meta.build())
            .build()
    }

    override val dataSources = OkHttpDataSource.Factory(client)

    // ---- Art -----------------------------------------------------------------------------------

    /** What the picture loader is given: an item's art at a size. */
    data class Art(val id: String, val size: Int)

    override fun artwork(t: Track, size: Int): Any? {
        if (!hasArt(t)) return null
        val px = if (size > 256) 512 else 256
        return ImageRequest.Builder(appContext)
            .data(Art(t.id, px))
            .fetcherFactory(ArtFactory())
            .memoryCacheKey("tv-art:${t.id}:$px")
            .build()
    }

    private inner class ArtFactory : Fetcher.Factory<Art> {
        override fun create(data: Art, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val file = artFile(data.id, data.size) ?: throw IOException("no artwork")
                return SourceResult(ImageSource(file.toOkioPath(), FileSystem.SYSTEM), null, coil.decode.DataSource.DISK)
            }
        }
    }

    private fun artPath(id: String, size: Int) = File(artDir, "${id.filter { it.isLetterOrDigit() }.take(40)}_$size")

    /** The item's art if it is already kept on the TV. */
    private fun cachedArt(id: String, size: Int): File? = artPath(id, size).takeIf { it.isFile && it.length() > 0 }

    /** Items with no art on the computer this session, so they are not asked for again and again. */
    private val noArt = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * Only a few pictures are asked for at once: the computer makes each one, and the song
     * playing needs a connection of its own. A picture scrolled past while it waits is not
     * asked for at all.
     */
    private val artTurns = kotlinx.coroutines.sync.Semaphore(ART_AT_ONCE)

    /** The item's art, fetched once and kept in the cache folder (null: none, or not reachable). */
    private suspend fun artFile(id: String, size: Int): File? {
        cachedArt(id, size)?.let { return it }
        if (id in noArt) return null
        return artTurns.withPermit {
            cachedArt(id, size) ?: withContext(Dispatchers.IO) { download(id, size) }
        }
    }

    private suspend fun download(id: String, size: Int): File? {
        val file = artPath(id, size)
        val call = client.newCall(Request.Builder().url("${itemUrl("art", id)}?size=$size").build())
        return try {
            val bytes = kotlinx.coroutines.suspendCancellableCoroutine<ByteArray?> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        if (cont.isActive) cont.resumeWith(Result.success(null))
                    }
                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        val body = response.use { r ->
                            when (r.code) {
                                200 -> runCatching { r.body?.bytes() }.getOrNull()
                                404 -> { noArt += id; null }
                                else -> null
                            }
                        }
                        if (cont.isActive) cont.resumeWith(Result.success(body))
                    }
                })
            } ?: return null
            val part = File(file.path + ".part")
            part.writeBytes(bytes)
            part.renameTo(file)
            file
        } catch (e: IOException) {
            null
        }
    }

    // ---- Requests --------------------------------------------------------------------------

    private fun get(url: String): Pair<Int, String> =
        client.newCall(Request.Builder().url(url).build()).execute().use { r -> r.code to (r.body?.string().orEmpty()) }

    // ---- Events ----------------------------------------------------------------------------


    override fun played(id: String) = add(JSONObject().put("type", "play").put("id", id))
    override fun skipped(id: String) = add(JSONObject().put("type", "skip").put("id", id))
    override fun rated(id: String, rating: Int) = add(JSONObject().put("type", "rating").put("id", id).put("rating", rating))

    override fun place(id: String, ms: Long, flush: Boolean) {
        if (track(id)?.remembersPlace != true) return
        synchronized(events) {
            // Only the latest place of an item is worth sending.
            events.removeAll { it.optString("type") == "position" && it.optString("id") == id }
        }
        add(JSONObject().put("type", "position").put("id", id).put("ms", ms), soon = flush)
    }

    /** Each event gets its own random id when it happens, so a repeat after a lost answer counts once. */
    private fun add(event: JSONObject, soon: Boolean = true) {
        val random = ByteArray(16).also { SecureRandom().nextBytes(it) }
        event.put("event", android.util.Base64.encodeToString(random, android.util.Base64.NO_WRAP))
            .put("at", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
        synchronized(events) { events += event }
        scope.launch { saveEvents() }
        scheduleSend(if (soon) 2_000L else 30_000L)
    }

    private fun scheduleSend(after: Long) {
        if (sending?.isActive == true && after > 2_000L) return
        sending?.cancel()
        sending = scope.launch {
            delay(after)
            sendEvents()
        }
    }

    /** Send what is waiting, 500 at a time; on a 200 those are done with, whatever was accepted. */
    private suspend fun sendEvents() {
        while (true) {
            val batch = synchronized(events) { events.take(500) }
            if (batch.isEmpty()) return
            val body = JSONObject().put("events", JSONArray(batch)).toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            try {
                val code = client.newCall(Request.Builder().url("$base/events").post(body).build()).execute().use { it.code }
                when (code) {
                    200 -> {
                        synchronized(events) { events.removeAll { e -> batch.any { it === e } } }
                        // A playlist changed on the computer: get the library it now has.
                        if (batch.any { it.optString("type").startsWith("playlist_") }) {
                            scope.launch { delay(1_500); refresh(); delay(5_000); refresh() }
                        }
                        saveEvents()
                    }
                    403 -> { _status.value = Status.Forgotten; return }
                    else -> return
                }
            } catch (e: Exception) {
                AppLog.i("TvStreaming", "events not sent: $e")
                return              // kept; sent with the next event or the next refresh
            }
        }
    }

    private fun loadEvents() {
        runCatching {
            if (!eventsFile.isFile) return
            val list = JSONArray(eventsFile.readText())
            synchronized(events) {
                for (i in 0 until list.length()) list.optJSONObject(i)?.let(events::add)
            }
        }
    }

    private fun saveEvents() {
        runCatching {
            val text = synchronized(events) { JSONArray(events).toString() }
            val part = File(eventsFile.path + ".part")
            part.writeText(text)
            part.renameTo(eventsFile)
        }
    }

    /** Forget This Computer: what was kept from it goes too. */
    fun clear() {
        scope.launch {
            runCatching { cacheFile.delete(); eventsFile.delete(); artDir.listFiles()?.forEach { it.delete() } }
        }
    }
}
