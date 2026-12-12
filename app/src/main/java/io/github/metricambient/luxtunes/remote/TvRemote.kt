package io.github.metricambient.luxtunes.remote

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import io.github.metricambient.luxtunes.data.AppLog
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.trackOf
import io.github.metricambient.luxtunes.pairing.DeviceIdentity
import io.github.metricambient.luxtunes.pairing.PairingMath
import io.github.metricambient.luxtunes.pairing.PinnedTrust
import io.github.metricambient.luxtunes.pairing.SeenTrust
import io.github.metricambient.luxtunes.pairing.Tls13
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory

/** A TV this phone paired with. */
data class KnownTv(val name: String, val address: String, val port: Int, val fingerprint: String) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("address", address).put("port", port).put("fingerprint", fingerprint)

    companion object {
        fun fromJson(o: JSONObject): KnownTv? = runCatching {
            KnownTv(o.getString("name"), o.getString("address"), o.getInt("port"), o.getString("fingerprint"))
        }.getOrNull()?.takeIf { PairingMath.isLocal(it.address) && it.port in 1..65535 && it.fingerprint.length == 64 }
    }
}

/** One song in the TV's queue. */
data class QueueEntry(val id: String, val name: String, val artist: String, val album: String, val length: Long)

/** What the TV is playing, as it last said. `at` is when this phone heard it (elapsed time). */
/** A playlist the TV has (for Add to Playlist): its id, name, and whether it is smart. */
data class TvPlaylistRef(val id: String, val name: String, val smart: Boolean)

data class TvState(
    val tv: String, val currentId: String?, val playing: Boolean, val shuffle: Boolean, val repeat: String,
    val position: Long, val duration: Long, val at: Long, val index: Int, val queueStart: Int, val total: Int,
    val queue: List<QueueEntry>,
    val libraryVersion: String? = null,
    /** LuxTunes on the computer takes new playlists from the TV (and songs added to them). */
    val makesPlaylists: Boolean = false,
    val playlists: List<TvPlaylistRef> = emptyList(),
    /** This phone may rename and delete playlists and take songs out of them (it is remembered by the TV). */
    val editsPlaylists: Boolean = false,
) {
    val current: QueueEntry? get() = queue.getOrNull(index - queueStart)

    /** Where the song is now: as said, plus the time since while it plays. */
    fun positionNow(): Long =
        (if (playing) position + (SystemClock.elapsedRealtime() - at) else position).coerceIn(0, duration.coerceAtLeast(0))
}

/**
 * The phone as a remote for LuxTunes on a TV (phone remote protocol 1). Only when the person
 * chooses Connect: nothing connects by itself, not even when the app opens, and closing the app
 * ends the connection. Only TVs on the home network, by the address the person types; pairing
 * with the code the TV shows, as the TV pairs with a computer.
 *
 * While connected, the phone browses the TV's library (as the TV has it from the computer) and
 * tells the TV what to play; no music comes to the phone.
 */
object TvRemote {
    const val PORT = 52795
    private const val PREFS = "tv_remote"
    private val identity = DeviceIdentity("luxtunes-remote", "CN=LuxTunes Phone")

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** TLS 1.3, which the remote needs, is in Android 10 and newer. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    private val _known = MutableStateFlow<List<KnownTv>>(emptyList())
    val known: StateFlow<List<KnownTv>> = _known.asStateFlow()

    /** Where the connection stands. */
    sealed interface Status {
        data object Off : Status
        data class Connecting(val tv: KnownTv) : Status
        data class Connected(val tv: KnownTv) : Status
        /** It ended without Disconnect: `why` says what to tell the person. */
        data class Lost(val tv: KnownTv, val why: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _state = MutableStateFlow<TvState?>(null)
    val state: StateFlow<TvState?> = _state.asStateFlow()

    /** A playlist of the TV's library. */
    data class Playlist(val id: String, val name: String, val smart: Boolean, val ids: List<String>)

    /** The TV's library: its items and playlists, while connected. */
    data class Library(val items: List<Track>, val playlists: List<Playlist>) {
        val byId: Map<String, Track> by lazy { items.associateBy { it.id } }
    }

    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private var connection: Connection? = null
    private var polling: Job? = null

    private class Connection(val tv: KnownTv, val factory: SSLSocketFactory) {
        val base = "https://${tv.address}:${tv.port}/remote/v1"
    }

    fun load(context: Context) {
        appContext = context.applicationContext
        _known.value = runCatching {
            val a = JSONArray(prefs().getString("tvs", "[]"))
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(KnownTv::fromJson) }
        }.getOrDefault(emptyList())
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun saveKnown(list: List<KnownTv>) {
        _known.value = list
        prefs().edit().putString("tvs", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    fun forget(tv: KnownTv) = saveKnown(_known.value.filter { it.fingerprint != tv.fingerprint })

    /** The first three parts of the phone's own address ("192.168.1."), to start the address box with. */
    fun addressStart(context: Context): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val links = cm.getLinkProperties(cm.activeNetwork)
        links?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && PairingMath.isLocal(it.hostAddress ?: "") }
            ?.hostAddress?.substringBeforeLast('.')?.plus(".")
    }.getOrNull() ?: ""

    // ---- Connecting -----------------------------------------------------------------------------

    /** How connecting to a known TV ended. */
    enum class Connect { OK, NOT_PAIRED, NOT_REACHABLE, FAILED }

    /** Connect to a TV paired before (it may have forgotten this phone: then pair again). */
    suspend fun connect(tv: KnownTv): Connect = withContext(Dispatchers.IO) {
        disconnectQuietly()
        _status.value = Status.Connecting(tv)
        val c = Connection(tv, Tls13(identity.context(PinnedTrust(tv.fingerprint)).socketFactory))
        val result = try {
            val (code, body) = request(c, "GET", "/hello")
            when (code) {
                200 -> {
                    val renamed = body.optString("tv").trim().take(60).ifEmpty { tv.name }
                    val now = if (renamed != tv.name) tv.copy(name = renamed).also { t -> saveKnown(_known.value.map { if (it.fingerprint == t.fingerprint) t else it }) } else tv
                    noArt.clear()
                    connection = Connection(now, c.factory)
                    _status.value = Status.Connected(now)
                    startPolling()
                    // The phone's own music stops (its notification goes); the TV's takes its place.
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        (appContext as? io.github.metricambient.luxtunes.LuxTunesApp)?.player?.stop()
                    }
                    TvRemoteService.start(appContext)
                    Connect.OK
                }
                403 -> Connect.NOT_PAIRED
                else -> Connect.FAILED
            }
        } catch (e: SSLException) {
            Connect.NOT_PAIRED
        } catch (e: IOException) {
            Connect.NOT_REACHABLE
        }
        if (result != Connect.OK) _status.value = Status.Off
        result
    }

    /** End the connection (Disconnect, or the app closing). The TV is told, so a TV that did not remember this phone forgets it. */
    fun disconnect() {
        val c = connection ?: run { _status.value = Status.Off; return }
        disconnectQuietly()
        scope.launch { runCatching { request(c, "POST", "/bye", JSONObject()) } }
    }

    private fun disconnectQuietly() {
        polling?.cancel()
        polling = null
        connection = null
        _state.value = null
        _library.value = null
        _status.value = Status.Off
    }

    /** After "the TV cannot be reached" was shown: back to not connected. */
    fun dismissLost() {
        if (_status.value is Status.Lost) _status.value = Status.Off
    }

    // ---- Pairing --------------------------------------------------------------------------------

    /** A pairing waiting for the code the TV shows. */
    class Pairing internal constructor(
        val address: String, val port: Int, internal val seen: SeenTrust, internal val factory: SSLSocketFactory,
        internal val noncePhone: ByteArray, internal val id: String, internal val nonceTv: ByteArray,
        internal val salt: ByteArray, internal val iterations: Int, internal val fingerprintTv: String,
    )

    sealed interface Start {
        data class Started(val pairing: Pairing) : Start
        data object BadAddress : Start
        /** Nothing answered: the TV app is not open, Phone Remote is off, or the address is wrong. */
        data object NotReachable : Start
        data object NewerProtocol : Start
        data class Failed(val why: String) : Start
    }

    sealed interface Finish {
        data class Paired(val tv: KnownTv) : Finish
        data class WrongCode(val triesLeft: Int?) : Finish
        data object Expired : Finish
        data object Cancelled : Finish
        data object Mismatch : Finish
        data object NotReachable : Finish
        data class Failed(val why: String) : Finish
    }

    /** Ask the TV at `typed` to pair: it shows a code. */
    suspend fun startPairing(typed: String): Start = withContext(Dispatchers.IO) {
        val (host, port) = PairingMath.splitAddress(typed, PORT) ?: return@withContext Start.BadAddress
        val seen = SeenTrust()
        val factory = Tls13(identity.context(seen).socketFactory)
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        try {
            val c = Connection(KnownTv(host, host, port, "0".repeat(64)), factory)
            val (code, body) = request(c, "POST", "/pair/start", JSONObject()
                .put("protocol", PairingMath.PROTOCOL)
                .put("phone", JSONObject().put("id", phoneId()).put("name", phoneName()))
                .put("nonce", b64(nonce)))
            when (code) {
                200 -> {}
                400 -> return@withContext if (body.optString("error") == "protocol") Start.NewerProtocol else Start.Failed("start 400")
                else -> return@withContext Start.Failed("start $code")
            }
            val fpTv = seen.fingerprint ?: return@withContext Start.Failed("no certificate")
            Start.Started(Pairing(
                host, port, seen, factory, nonce, body.getString("pairing"), unb64(body.getString("nonce")),
                unb64(body.getString("salt")), body.getInt("iterations").coerceIn(10_000, 10_000_000), fpTv,
            ))
        } catch (e: IOException) {
            Start.NotReachable
        } catch (e: Exception) {
            Start.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Finish pairing with the code typed; on success, connect. */
    suspend fun finishPairing(p: Pairing, typedCode: String): Finish = withContext(Dispatchers.IO) {
        val code = PairingMath.normalizeCode(typedCode) ?: return@withContext Finish.WrongCode(null)
        try {
            val key = PairingMath.key(code, p.salt, p.iterations)
            val t = PairingMath.transcript(p.fingerprintTv, identity.fingerprint, p.noncePhone, p.nonceTv, PairingMath.REMOTE_LABEL)
            val c = Connection(KnownTv(p.address, p.address, p.port, p.fingerprintTv), p.factory)
            val (status, body) = request(c, "POST", "/pair/finish", JSONObject().put("pairing", p.id).put("proof", b64(PairingMath.proof(key, "tv", t))))
            if (p.seen.fingerprint != p.fingerprintTv) return@withContext Finish.Mismatch
            when (status) {
                200 -> {}
                403 -> return@withContext when (body.optString("error")) {
                    "cancelled" -> Finish.Cancelled
                    "wrong code" -> Finish.WrongCode(body.optInt("tries_left", -1).takeIf { it >= 0 })
                    else -> Finish.Failed(body.optString("error"))
                }
                409, 410 -> return@withContext Finish.Expired
                else -> return@withContext Finish.Failed("finish $status")
            }
            if (!PairingMath.same(unb64(body.getString("proof")), PairingMath.proof(key, "computer", t))) return@withContext Finish.Mismatch
            val tv = KnownTv(body.optString("tv").trim().take(60).ifEmpty { p.address }, p.address, p.port, p.fingerprintTv)
            saveKnown(_known.value.filter { it.fingerprint != tv.fingerprint && it.address != tv.address } + tv)
            when (connect(tv)) {
                Connect.OK -> Finish.Paired(tv)
                Connect.NOT_REACHABLE -> Finish.NotReachable
                else -> Finish.Failed("connect")
            }
        } catch (e: IOException) {
            Finish.NotReachable
        } catch (e: Exception) {
            Finish.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    // ---- While connected -------------------------------------------------------------------------

    private fun startPolling() {
        polling?.cancel()
        polling = scope.launch {
            launch { loadLibrary() }
            var after = -1L
            var misses = 0
            while (isActive) {
                val c = connection ?: break
                try {
                    val (code, body) = request(c, "GET", "/state?after=$after", timeoutMs = 35_000)
                    when (code) {
                        200 -> {
                            misses = 0
                            val seq = body.optLong("seq", after)
                            // Nothing changed on the TV (the wait ran out): the state on hand, with
                            // its place counted on from when it came, is still right.
                            if (seq == after && _state.value != null) continue
                            after = seq
                            val fresh = parseState(body)
                            // The TV's library changed (a playlist made, a sync on the computer): get it again.
                            if (fresh.libraryVersion != null && _state.value?.libraryVersion != null &&
                                fresh.libraryVersion != _state.value?.libraryVersion) launch { loadLibrary() }
                            _state.value = fresh
                        }
                        403 -> { lose(c.tv, "“${c.tv.name}” no longer knows this phone. Pair it again."); break }
                        else -> delay(2_000)
                    }
                } catch (e: IOException) {
                    if (++misses >= 3) { lose(c.tv, "“${c.tv.name}” cannot be reached. The LuxTunes app may have closed on it, or Phone Remote is off."); break }
                    delay(2_000)
                }
            }
        }
    }

    private fun lose(tv: KnownTv, why: String) {
        connection = null
        _state.value = null
        _library.value = null
        _status.value = Status.Lost(tv, why)
    }

    private fun parseState(o: JSONObject): TvState {
        val q = o.optJSONArray("queue") ?: JSONArray()
        return TvState(
            tv = o.optString("tv"),
            currentId = o.optString("current").takeIf { !o.isNull("current") && it.isNotEmpty() },
            playing = o.optBoolean("playing"),
            shuffle = o.optBoolean("shuffle"),
            repeat = o.optString("repeat", "off"),
            position = o.optLong("position"),
            duration = o.optLong("duration"),
            at = SystemClock.elapsedRealtime(),
            index = o.optInt("index", -1),
            queueStart = o.optInt("queue_start"),
            total = o.optInt("total"),
            queue = (0 until q.length()).mapNotNull { i ->
                q.optJSONObject(i)?.let { e -> QueueEntry(e.optString("id"), e.optString("name"), e.optString("artist"), e.optString("album"), e.optLong("length")) }
            },
            libraryVersion = o.optString("library").takeIf { !o.isNull("library") && it.isNotEmpty() },
            makesPlaylists = o.optBoolean("playlists"),
            playlists = o.optJSONArray("playlists_here")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { TvPlaylistRef(it.optString("id"), it.optString("name"), it.optBoolean("smart")) } }
            }.orEmpty(),
            editsPlaylists = o.optBoolean("edits"),
        )
    }

    /** The TV's library, kept on the phone between connections and fetched again only when it changed. */
    private suspend fun loadLibrary() {
        val c = connection ?: return
        val dir = File(appContext.cacheDir, "tv-remote").apply { mkdirs() }
        val file = File(dir, c.tv.fingerprint.take(16) + ".json")
        val kept = runCatching { if (file.isFile) JSONObject(file.readText()) else null }.getOrNull()
        kept?.let { _library.value = parseLibrary(it) }
        try {
            val since = kept?.optString("version")?.takeIf { it.isNotEmpty() }?.let { "?since=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val (code, text) = requestText(c, "GET", "/library$since", timeoutMs = 60_000)
            if (code != 200) return
            val json = JSONObject(text)
            if (json.optBoolean("unchanged", false)) return
            _library.value = parseLibrary(json)
            runCatching { File(file.path + ".part").apply { writeText(text) }.renameTo(file) }
        } catch (e: Exception) {
            AppLog.i("TvRemote", "library not loaded: $e")
        }
    }

    private fun parseLibrary(json: JSONObject): Library {
        val items = ArrayList<Track>()
        val a = json.optJSONArray("items") ?: JSONArray()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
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
            trackOf(m)?.let(items::add)
        }
        val playlists = ArrayList<Playlist>()
        val pl = json.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until pl.length()) {
            val o = pl.optJSONObject(i) ?: continue
            val ids = o.optJSONArray("items") ?: JSONArray()
            playlists += Playlist(o.optString("id"), o.optString("name"), o.optBoolean("smart"), (0 until ids.length()).map { ids.optString(it) })
        }
        return Library(items, playlists)
    }

    /**
     * Only a few pictures are asked for at once (the TV answers a few connections at a time,
     * and the queue needs one of its own).
     */
    private val artTurns = kotlinx.coroutines.sync.Semaphore(3)

    /** Items the TV has no art for, this connection: not asked for again. */
    private val noArt = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** An item's art from the TV, kept on the phone; null if it has none or the TV cannot be reached. */
    suspend fun art(id: String, size: Int): File? = withContext(Dispatchers.IO) {
        val dir = File(appContext.cacheDir, "tv-remote-art").apply { mkdirs() }
        val px = if (size > 256) 512 else 256
        val file = File(dir, id.filter { it.isLetterOrDigit() }.take(40) + "_$px")
        if (file.isFile && file.length() > 0) return@withContext file
        if (id in noArt) return@withContext null
        artTurns.withPermit {
            if (file.isFile && file.length() > 0) return@withPermit file
            // A picture that did not come (the TV busy for a moment) is asked for once more.
            repeat(2) { attempt ->
                val c = connection ?: return@withPermit null
                try {
                    val conn = open(c, "GET", "/art/" + URLEncoder.encode(id, "UTF-8") + "?size=$px", 20_000)
                    val status = conn.responseCode
                    if (status == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        File(file.path + ".part").apply { writeBytes(bytes) }.renameTo(file)
                        return@withPermit file
                    }
                    conn.errorStream?.use { it.readBytes() }      // read to the end, so the connection is used again
                    if (status == 404) {
                        noArt += id
                        return@withPermit null
                    }
                } catch (e: IOException) {
                    // tried again below
                }
                if (attempt == 0) delay(700)
            }
            null
        }
    }

    // ---- Commands ---------------------------------------------------------------------------------

    private fun send(o: JSONObject) {
        val c = connection ?: return
        scope.launch {
            try {
                request(c, "POST", "/command", o)
            } catch (e: IOException) {
                AppLog.i("TvRemote", "command not sent: $e")
            }
        }
    }

    private fun ids(list: List<String>) = JSONArray(list)

    fun togglePlay() = send(JSONObject().put("do", "toggle"))
    fun next() = send(JSONObject().put("do", "next"))
    fun previous() = send(JSONObject().put("do", "previous"))
    fun seekTo(ms: Long) = send(JSONObject().put("do", "seek").put("ms", ms))
    fun toggleShuffle() = send(JSONObject().put("do", "shuffle"))
    fun cycleRepeat() = send(JSONObject().put("do", "repeat"))
    fun jump(index: Int) = send(JSONObject().put("do", "jump").put("index", index))
    fun play(ids: List<String>, start: Int = 0) = send(JSONObject().put("do", "play").put("ids", ids(ids)).put("start", start))
    fun shuffle(ids: List<String>) = send(JSONObject().put("do", "shuffle_list").put("ids", ids(ids)))
    fun addToQueue(ids: List<String>) = send(JSONObject().put("do", "queue").put("ids", ids(ids)))
    fun newPlaylist(name: String, ids: List<String>) = send(JSONObject().put("do", "playlist_new").put("name", name).put("ids", ids(ids)))
    fun addToPlaylist(playlist: String, ids: List<String>) =
        send(JSONObject().put("do", "playlist_add").put("playlist", playlist).put("ids", ids(ids)))
    /** The next three change the phone's copy of the library at once; the TV's next library replaces it. */
    fun renamePlaylist(playlist: String, name: String) {
        send(JSONObject().put("do", "playlist_rename").put("playlist", playlist).put("name", name))
        editLibrary { list -> list.map { if (it.id == playlist) it.copy(name = name) else it } }
    }

    fun deletePlaylist(playlist: String) {
        send(JSONObject().put("do", "playlist_delete").put("playlist", playlist))
        editLibrary { list -> list.filter { it.id != playlist } }
    }

    /** The song at this place in a playlist taken out (the TV checks it is still that song). */
    fun removeFromPlaylist(playlist: String, position: Int, id: String) {
        send(JSONObject().put("do", "playlist_remove").put("playlist", playlist).put("position", position).put("item", id))
        editLibrary { list ->
            list.map { p ->
                if (p.id == playlist && p.ids.getOrNull(position) == id) p.copy(ids = p.ids.filterIndexed { i, _ -> i != position }) else p
            }
        }
    }

    private fun editLibrary(change: (List<Playlist>) -> List<Playlist>) {
        _library.value?.let { _library.value = it.copy(playlists = change(it.playlists)) }
    }

    fun addToEnd(ids: List<String>) = send(JSONObject().put("do", "queue_end").put("ids", ids(ids)))
    fun radio(id: String, kind: String = "song") = send(JSONObject().put("do", "radio").put("ids", ids(listOf(id))).put("kind", kind))

    // ---- Requests -----------------------------------------------------------------------------------

    private fun open(c: Connection, method: String, path: String, timeoutMs: Int): HttpsURLConnection {
        val conn = URL(c.base + path).openConnection() as HttpsURLConnection
        conn.sslSocketFactory = c.factory
        conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }    // the certificate is checked by fingerprint
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 5_000
        conn.readTimeout = timeoutMs
        conn.requestMethod = method
        conn.useCaches = false
        return conn
    }

    private fun requestText(c: Connection, method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 15_000): Pair<Int, String> {
        // The connection is left open for the next request (each new one is a TLS handshake).
        val conn = open(c, method, path, timeoutMs)
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        return status to (stream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty())
    }

    private fun request(c: Connection, method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 15_000): Pair<Int, JSONObject> {
        val (status, text) = requestText(c, method, path, body, timeoutMs)
        return status to (runCatching { JSONObject(text) }.getOrNull() ?: JSONObject())
    }

    // ---- Who the phone is ---------------------------------------------------------------------------

    /** A random identifier made once and kept: not tied to the phone or the person. */
    @Synchronized
    private fun phoneId(): String {
        prefs().getString("id", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs().edit().putString("id", id).commit()
        return id
    }

    /** The phone's own name, as set in its settings. */
    private fun phoneName(): String =
        runCatching { Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.trim()?.take(60)?.ifEmpty { null } ?: Build.MODEL.orEmpty().take(60).ifEmpty { "Phone" }

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.DEFAULT)
}
