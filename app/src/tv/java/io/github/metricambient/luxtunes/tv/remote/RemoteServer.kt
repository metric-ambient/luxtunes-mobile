package io.github.metricambient.luxtunes.tv.remote

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.media3.common.Player
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.AppLog
import io.github.metricambient.luxtunes.pairing.AnyClientTrust
import io.github.metricambient.luxtunes.pairing.PairingMath
import io.github.metricambient.luxtunes.tv.TvSources
import io.github.metricambient.luxtunes.tv.playRadio
import io.github.metricambient.luxtunes.tv.streaming.StreamingLibrary
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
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
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.SocketException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Phones on the home network controlling this TV (phone remote protocol 1), while Settings →
 * Phone Remote is on and the TV app is open. HTTPS over TLS 1.3 on port 52795, with the TV's own
 * certificate; each phone shows its own, and only phones that paired are answered.
 *
 * - Pairing: the phone asks (`pair/start`), the TV shows a one-time code, the person types it on
 *   the phone (`pair/finish`), and both prove they know it (the same arithmetic as pairing the TV
 *   with a computer). The TV keeps the phone only if "Remember this phone" was ticked; otherwise
 *   it forgets it when it says goodbye or is not heard from for two minutes.
 * - A paired phone gets the library (as the computer sent it), the art, what is playing and the
 *   queue (waiting for a change, up to 20 seconds at a time), and sends commands.
 */
object RemoteServer {
    const val PORT = 52795
    private const val PREFS = "tv_remote"
    private const val GUEST_IDLE_MS = 120_000L
    private const val CONNECTED_MS = 45_000L
    private const val CODE_MS = 5 * 60_000L
    private const val TRIES = 5
    private const val ITERATIONS = 100_000
    private const val MAX_BODY = 64 * 1024

    /** A paired phone. */
    data class Phone(val id: String, val name: String, val fingerprint: String, val remembered: Boolean) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("fingerprint", fingerprint)
    }

    /** A phone asking to pair: its name and the code the TV shows for it. */
    data class Ask(val phone: String, val code: String)

    private lateinit var appContext: Context
    private lateinit var app: LuxTunesApp
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _on = MutableStateFlow(false)
    /** Settings → Phone Remote. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _remembered = MutableStateFlow<List<Phone>>(emptyList())
    /** Phones kept for next time. */
    val remembered: StateFlow<List<Phone>> = _remembered.asStateFlow()

    private val _connected = MutableStateFlow<List<String>>(emptyList())
    /** The names of the phones heard from lately. */
    val connected: StateFlow<List<String>> = _connected.asStateFlow()

    private val _ask = MutableStateFlow<Ask?>(null)
    /** A phone asking to pair, while its code is shown. */
    val ask: StateFlow<Ask?> = _ask.asStateFlow()

    /** "Remember this phone", as ticked on the TV while the code is shown. */
    val rememberNext = MutableStateFlow(false)

    private val guests = ConcurrentHashMap<String, Phone>()          // by fingerprint
    private val seen = ConcurrentHashMap<String, Long>()             // by fingerprint: when last heard from

    @Volatile private var server: SSLServerSocket? = null
    private var watching: Job? = null
    private val connections = Semaphore(16)

    fun load(context: Context, application: LuxTunesApp) {
        appContext = context.applicationContext
        app = application
        val prefs = prefs()
        _on.value = prefs.getBoolean("on", false)
        _remembered.value = runCatching {
            val a = JSONArray(prefs.getString("phones", "[]"))
            (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { o -> Phone(o.optString("id"), o.optString("name"), o.optString("fingerprint"), true) }
            }.filter { HEX64.matches(it.fingerprint) }
        }.getOrDefault(emptyList())
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setOn(value: Boolean) {
        _on.value = value
        prefs().edit().putBoolean("on", value).apply()
        if (value) start() else stop()
    }

    fun forget(phone: Phone) {
        _remembered.value = _remembered.value.filter { it.fingerprint != phone.fingerprint }
        saveRemembered()
    }

    private fun saveRemembered() {
        prefs().edit().putString("phones", JSONArray(_remembered.value.map { it.toJson() }).toString()).apply()
    }

    /** Cancel on the TV: the phone's code stops working. */
    fun cancelAsk() {
        pending = null
        _ask.value = null
    }

    // ---- Running ---------------------------------------------------------------------------

    /** Listen for phones (when Phone Remote is on and TLS 1.3 is there); called as the TV app comes on screen. */
    fun start() {
        if (!_on.value || server != null || !TvPairing.supported) return
        val made = try {
            val context = TvPairing.identity.context(AnyClientTrust)
            (context.serverSocketFactory.createServerSocket(PORT, 16) as SSLServerSocket).apply {
                enabledProtocols = arrayOf("TLSv1.3")
                needClientAuth = true
            }
        } catch (e: Exception) {
            AppLog.w("TvRemote", "cannot listen on $PORT: $e")
            return
        }
        server = made
        thread(name = "Phone remote", isDaemon = true) { accept(made) }
        watching = scope.launch { watch() }
    }

    /** Stop listening; called as the TV app leaves the screen. Phones see the TV as gone. */
    fun stop() {
        server?.let { runCatching { it.close() } }
        server = null
        watching?.cancel()
        watching = null
        guests.clear()
        seen.clear()
        _connected.value = emptyList()
        cancelAsk()
    }

    private fun accept(socket: SSLServerSocket) {
        while (!socket.isClosed) {
            val client = try { socket.accept() as SSLSocket } catch (e: IOException) { break }
            if (!isLocal(client.inetAddress)) {
                runCatching { client.close() }
                continue
            }
            thread(name = "Phone remote connection", isDaemon = true) {
                // Too many at once: wait a little for one to finish, rather than turning it away.
                if (!connections.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    runCatching { client.close() }
                    return@thread
                }
                try {
                    serve(client)
                } catch (e: IOException) {
                    // The phone went away, or the TV stopped listening.
                } catch (e: Exception) {
                    AppLog.w("TvRemote", "connection failed: $e")
                } finally {
                    runCatching { client.close() }
                    connections.release()
                }
            }
        }
    }

    private fun isLocal(a: InetAddress): Boolean = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress

    private fun serve(socket: SSLSocket) {
        socket.soTimeout = 15_000
        socket.startHandshake()
        val fingerprint = PairingMath.fingerprint(socket.session.peerCertificates.first().encoded)
        socket.soTimeout = 25_000        // (the queue's own requests wait up to 20 s for a change)
        val input = BufferedInputStream(socket.inputStream)
        val output = BufferedOutputStream(socket.outputStream)
        while (true) {
            val request = readRequest(input) ?: return
            val answer = try {
                handle(request, fingerprint)
            } catch (e: Exception) {
                AppLog.w("TvRemote", "request failed: $e")
                Answer.json(500, JSONObject().put("error", "failed"))
            }
            writeAnswer(output, answer)
            if (request.close) return
        }
    }

    // ---- HTTP, as little as is needed --------------------------------------------------------

    private class Request(val method: String, val path: String, val query: Map<String, String>, val body: ByteArray, val close: Boolean) {
        fun json(): JSONObject? = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
    }

    private class Answer(val status: Int, val type: String, val body: ByteArray) {
        companion object {
            fun json(status: Int, o: JSONObject) = Answer(status, "application/json; charset=utf-8", o.toString().toByteArray(Charsets.UTF_8))
            fun text(status: Int, json: String) = Answer(status, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > 8192) throw IOException("line too long")
        }
        return out.toString("ISO-8859-1")
    }

    private fun readRequest(input: InputStream): Request? {
        val first = try { readLine(input) } catch (e: SocketException) { null } ?: return null
        val parts = first.split(' ')
        if (parts.size < 3) throw IOException("bad request")
        var length = 0
        var close = false
        while (true) {
            val line = readLine(input) ?: throw IOException("cut off")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            when (name) {
                "content-length" -> length = value.toIntOrNull() ?: throw IOException("bad length")
                "connection" -> close = value.equals("close", ignoreCase = true)
            }
        }
        if (length !in 0..MAX_BODY) throw IOException("too long")
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val n = input.read(body, got, length - got)
            if (n < 0) throw IOException("cut off")
            got += n
        }
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { '=' in it }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        return Request(parts[0], path, query, body, close)
    }

    private fun writeAnswer(output: OutputStream, a: Answer) {
        val reason = when (a.status) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; 410 -> "Gone"; else -> "Error" }
        val head = "HTTP/1.1 ${a.status} $reason\r\nContent-Type: ${a.type}\r\nContent-Length: ${a.body.size}\r\nCache-Control: no-store\r\n\r\n"
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.write(a.body)
        output.flush()
    }

    // ---- What a phone can ask -------------------------------------------------------------------

    private fun handle(r: Request, fingerprint: String): Answer {
        when (r.method to r.path) {
            "POST" to "/remote/v1/pair/start" -> return pairStart(r, fingerprint)
            "POST" to "/remote/v1/pair/finish" -> return pairFinish(r, fingerprint)
        }
        val phone = phoneOf(fingerprint) ?: return Answer.json(403, JSONObject().put("error", "not paired"))
        seen[fingerprint] = SystemClock.elapsedRealtime()
        return when {
            r.path == "/remote/v1/hello" -> Answer.json(200, hello())
            r.path == "/remote/v1/library" -> library(r.query["since"].orEmpty())
            r.path.startsWith("/remote/v1/art/") -> art(URLDecoder.decode(r.path.removePrefix("/remote/v1/art/"), "UTF-8"), r.query["size"]?.toIntOrNull() ?: 256)
            r.path == "/remote/v1/state" -> Answer.json(200, waitForState(r.query["after"]?.toLongOrNull() ?: -1L)
                .put("edits", phone.remembered && (TvSources.current.value as? StreamingLibrary)?.editsPlaylists == true))
            r.method == "POST" && r.path == "/remote/v1/command" ->
                r.json()?.let { command(it, phone); Answer.json(200, JSONObject().put("ok", true)) } ?: Answer.json(400, JSONObject().put("error", "unreadable"))
            r.method == "POST" && r.path == "/remote/v1/bye" -> {
                seen.remove(fingerprint)
                if (!phone.remembered) guests.remove(fingerprint)
                Answer.json(200, JSONObject().put("ok", true))
            }
            else -> Answer.json(404, JSONObject().put("error", "unknown"))
        }
    }

    private fun phoneOf(fingerprint: String): Phone? =
        _remembered.value.firstOrNull { it.fingerprint == fingerprint } ?: guests[fingerprint]

    private fun tvName(): String = runCatching {
        android.provider.Settings.Global.getString(appContext.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
    }.getOrNull()?.trim()?.take(60)?.ifEmpty { null } ?: Build.MODEL.orEmpty().take(60).ifEmpty { "TV" }

    private fun hello(): JSONObject {
        val library = TvSources.current.value as? StreamingLibrary
        return JSONObject().put("protocol", PairingMath.PROTOCOL).put("tv", tvName())
            .put("library", library?.libraryVersion ?: JSONObject.NULL)
            .put("playlists", library?.makesPlaylists == true)
    }

    private fun library(since: String): Answer {
        val library = TvSources.current.value as? StreamingLibrary
            ?: return Answer.json(404, JSONObject().put("error", "no library"))
        val version = library.libraryVersion
        if (version != null && since == version) return Answer.json(200, JSONObject().put("version", version).put("unchanged", true))
        val text = library.libraryText() ?: return Answer.json(404, JSONObject().put("error", "no library"))
        return Answer.text(200, text)
    }

    private fun art(id: String, size: Int): Answer {
        val library = TvSources.current.value as? StreamingLibrary ?: return Answer.json(404, JSONObject().put("error", "no artwork"))
        val bytes = runBlocking { library.artBytes(id, size) } ?: return Answer.json(404, JSONObject().put("error", "no artwork"))
        val type = if (bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
        return Answer(200, type, bytes)
    }

    // ---- Pairing --------------------------------------------------------------------------------

    private class Pending(
        val fingerprint: String, val phone: String, val phoneId: String, val code: String, val salt: ByteArray,
        val nonceTv: ByteArray, val noncePhone: ByteArray, val until: Long, var tries: Int, val id: String,
    )

    @Volatile private var pending: Pending? = null

    private fun pairStart(r: Request, fingerprint: String): Answer {
        val body = r.json() ?: return Answer.json(400, JSONObject().put("error", "unreadable"))
        if (body.optInt("protocol", -1) != PairingMath.PROTOCOL) return Answer.json(400, JSONObject().put("error", "protocol"))
        val phone = body.optJSONObject("phone") ?: return Answer.json(400, JSONObject().put("error", "unreadable"))
        val noncePhone = runCatching { Base64.decode(body.getString("nonce"), Base64.DEFAULT) }.getOrNull()
            ?.takeIf { it.size == 16 } ?: return Answer.json(400, JSONObject().put("error", "unreadable"))
        val random = SecureRandom()
        val made = Pending(
            fingerprint = fingerprint,
            phone = phone.optString("name").trim().take(60).ifEmpty { "A phone" },
            phoneId = phone.optString("id").take(64),
            code = PairingMath.newCode(random),
            salt = ByteArray(16).also { random.nextBytes(it) },
            nonceTv = ByteArray(16).also { random.nextBytes(it) },
            noncePhone = noncePhone,
            until = SystemClock.elapsedRealtime() + CODE_MS,
            tries = TRIES,
            id = ByteArray(12).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) },
        )
        pending = made
        rememberNext.value = false
        _ask.value = Ask(made.phone, made.code)
        return Answer.json(200, JSONObject()
            .put("pairing", made.id)
            .put("nonce", b64(made.nonceTv))
            .put("salt", b64(made.salt))
            .put("iterations", ITERATIONS))
    }

    private fun pairFinish(r: Request, fingerprint: String): Answer {
        val body = r.json() ?: return Answer.json(400, JSONObject().put("error", "unreadable"))
        val p = pending
        if (p == null || p.id != body.optString("pairing")) return Answer.json(409, JSONObject().put("error", "not pairing"))
        if (SystemClock.elapsedRealtime() > p.until) {
            cancelAsk()
            return Answer.json(410, JSONObject().put("error", "expired"))
        }
        if (p.fingerprint != fingerprint) return Answer.json(403, JSONObject().put("error", "another phone"))
        val proof = runCatching { Base64.decode(body.getString("proof"), Base64.DEFAULT) }.getOrNull()
            ?: return Answer.json(400, JSONObject().put("error", "unreadable"))
        val key = PairingMath.key(p.code, p.salt, ITERATIONS)
        val t = PairingMath.transcript(TvPairing.identity.fingerprint, fingerprint, p.noncePhone, p.nonceTv, PairingMath.REMOTE_LABEL)
        if (!PairingMath.same(proof, PairingMath.proof(key, "tv", t))) {
            p.tries--
            if (p.tries <= 0) {
                cancelAsk()
                return Answer.json(403, JSONObject().put("error", "cancelled"))
            }
            return Answer.json(403, JSONObject().put("error", "wrong code").put("tries_left", p.tries))
        }
        val remember = rememberNext.value
        val phone = Phone(p.phoneId, p.phone, fingerprint, remember)
        if (remember) {
            _remembered.value = _remembered.value.filter { it.fingerprint != fingerprint } + phone
            saveRemembered()
        } else {
            guests[fingerprint] = phone
        }
        seen[fingerprint] = SystemClock.elapsedRealtime()
        cancelAsk()
        return Answer.json(200, JSONObject()
            .put("proof", b64(PairingMath.proof(key, "computer", t)))
            .put("tv", tvName())
            .put("remembered", remember))
    }

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)

    // ---- What is playing --------------------------------------------------------------------

    private val lock = Object()
    @Volatile private var seq = 0L
    @Volatile private var snapshot: String = "{}"
    private var snapshotAt = 0L                 // when it was made (elapsed time)
    private var snapshotPlaying = false

    private fun waitForState(after: Long): JSONObject {
        synchronized(lock) {
            val end = SystemClock.elapsedRealtime() + 20_000
            while (seq <= after) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                lock.wait(left)
            }
            // Nothing changed for a while: the place has moved on since the state was made.
            val o = JSONObject(snapshot).put("seq", seq)
            if (snapshotPlaying) {
                val moved = o.optLong("position") + (SystemClock.elapsedRealtime() - snapshotAt)
                val length = o.optLong("duration")
                o.put("position", if (length > 0) minOf(moved, length) else moved)
            }
            return o
        }
    }

    /**
     * Twice a second (on the screen's thread, where the player is reached): what is playing, made
     * into the state phones get when it changed, or when the place moved other than by playing.
     * Also lets go of guests not heard from in a while, and of a code that ran out.
     */
    private suspend fun watch() {
        var lastKey: List<Any?>? = null
        var lastPosition = 0L
        var lastAt = 0L
        var lastPlaying = false
        while (scope.isActive) {
            val st = app.player.state.value
            val position = app.player.position
            val now = SystemClock.elapsedRealtime()
            val expected = if (lastPlaying) lastPosition + (now - lastAt) else lastPosition
            val lib = TvSources.current.value as? StreamingLibrary
            val key = listOf(st.currentId, st.isPlaying, st.shuffle, st.repeatMode, st.queueIndex, st.queue.size, st.queue.hashCode(),
                lib?.libraryVersion, lib?.playlists?.value?.hashCode())
            if (key != lastKey || abs(position - expected) > 2_000) {
                val made = stateJson(position)
                synchronized(lock) {
                    snapshot = made.toString()
                    snapshotAt = now
                    snapshotPlaying = st.isPlaying
                    seq++
                    lock.notifyAll()
                }
                lastKey = key
            }
            lastPosition = position
            lastAt = now
            lastPlaying = st.isPlaying

            for (fp in guests.keys.toList()) {
                if (now - (seen[fp] ?: 0L) > GUEST_IDLE_MS) {
                    guests.remove(fp)
                    seen.remove(fp)
                }
            }
            val names = seen.filter { now - it.value < CONNECTED_MS }.keys.mapNotNull { phoneOf(it)?.name }.sorted()
            if (names != _connected.value) _connected.value = names
            pending?.let { if (now > it.until) cancelAsk() }
            delay(500)
        }
    }

    private fun stateJson(position: Long): JSONObject {
        val st = app.player.state.value
        val repo = app.repository
        val from = (st.queueIndex - 50).coerceAtLeast(0)
        val to = (st.queueIndex + 150).coerceAtMost(st.queue.size)
        val queue = JSONArray()
        for (i in from until to) {
            val id = st.queue[i]
            val t = repo.track(id)
            queue.put(JSONObject().put("id", id).put("name", t?.displayName.orEmpty()).put("artist", t?.artist.orEmpty())
                .put("album", t?.album.orEmpty()).put("length", t?.totalTime ?: 0L))
        }
        val library = TvSources.current.value as? StreamingLibrary
        return JSONObject()
            .put("tv", tvName())
            .put("library", library?.libraryVersion ?: JSONObject.NULL)
            .put("playlists", library?.makesPlaylists == true)
            .put("playlists_here", JSONArray(library?.playlists?.value.orEmpty().map { p ->
                JSONObject().put("id", p.id).put("name", p.name).put("smart", p.smart).put("count", p.trackIds.size)
            }))
            .put("current", st.currentId ?: JSONObject.NULL)
            .put("playing", st.isPlaying)
            .put("shuffle", st.shuffle)
            .put("repeat", when (st.repeatMode) { Player.REPEAT_MODE_ONE -> "one"; Player.REPEAT_MODE_ALL -> "all"; else -> "off" })
            .put("position", position)
            .put("duration", app.player.duration)
            .put("index", st.queueIndex)
            .put("queue_start", from)
            .put("total", st.queue.size)
            .put("queue", queue)
    }

    // ---- Commands -----------------------------------------------------------------------------

    /**
     * Any phone may play, queue, make playlists, and add to plain ones; only a remembered phone
     * may rename, delete, or take songs out of playlists.
     */
    private fun command(c: JSONObject, phone: Phone) {
        val ids = c.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        main.post {
            val player = app.player
            val tracks = ids.mapNotNull { app.repository.track(it) }
            when (c.optString("do")) {
                "toggle" -> player.togglePlay()
                "pause" -> player.pause()
                "next" -> player.next()
                "previous" -> player.previous()
                "seek" -> player.seekTo(c.optLong("ms").coerceAtLeast(0))
                "shuffle" -> player.toggleShuffle()
                "repeat" -> player.cycleRepeat()
                "jump" -> player.skipToQueueItem(c.optInt("index"))
                "play" -> if (tracks.isNotEmpty()) player.play(tracks, c.optInt("start").coerceIn(0, tracks.lastIndex))
                "shuffle_list" -> if (tracks.isNotEmpty()) player.shuffle(tracks)
                "queue" -> if (tracks.isNotEmpty()) player.addToQueue(tracks)
                "queue_end" -> if (tracks.isNotEmpty()) player.addToEnd(tracks)
                "radio" -> tracks.firstOrNull()?.let { playRadio(app, appContext, it, c.optString("kind").ifEmpty { "song" }) }
                "playlist_new" -> (TvSources.current.value as? StreamingLibrary)?.takeIf { it.makesPlaylists }
                    ?.newPlaylist(nameOf(c).ifEmpty { "New Playlist" }, tracks.map { it.id })
                "playlist_add" -> (TvSources.current.value as? StreamingLibrary)?.takeIf { it.makesPlaylists }?.let { lib ->
                    val id = c.optString("playlist")
                    if (lib.playlists.value.any { it.id == id && !it.smart }) lib.addToPlaylist(id, tracks.map { it.id })
                }
                "playlist_rename" -> editor(phone)?.let { lib ->
                    val id = c.optString("playlist")
                    val name = nameOf(c)
                    if (name.isNotEmpty() && lib.playlists.value.any { it.id == id }) lib.renamePlaylist(id, name)
                }
                "playlist_delete" -> editor(phone)?.let { lib ->
                    val id = c.optString("playlist")
                    if (lib.playlists.value.any { it.id == id }) lib.deletePlaylist(id)
                }
                "playlist_remove" -> editor(phone)?.let { lib ->
                    val id = c.optString("playlist")
                    val at = c.optInt("position", -1)
                    val item = c.optString("item")
                    val p = lib.playlists.value.firstOrNull { it.id == id && !it.smart }
                    if (p != null && p.trackIds.getOrNull(at) == item) lib.removeFromPlaylist(id, at, item)
                }
            }
        }
    }

    /** A playlist name as the computer takes it: no control characters, trimmed, at most 100 characters. */
    private fun nameOf(c: JSONObject): String =
        c.optString("name").filterNot { it.isISOControl() }.trim().take(100).trim()

    /** The library, when this phone may edit its playlists and the computer takes the edits. */
    private fun editor(phone: Phone): StreamingLibrary? =
        if (!phone.remembered) null else (TvSources.current.value as? StreamingLibrary)?.takeIf { it.editsPlaylists }

    private val HEX64 = Regex("^[0-9a-f]{64}$")
}
