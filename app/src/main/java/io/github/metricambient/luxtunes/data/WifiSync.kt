package io.github.metricambient.luxtunes.data

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.CompletableFuture
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * Wi-Fi sync with LuxTunes on a computer (protocol version 2).
 *
 * Pairing, over the USB cable: the app always has its key (in Android's key storage, never
 * leaving it) and keeps its certificate in the library's LuxTunes folder
 * (.luxtunes-wifi-phone.json, with the computers forgotten here). A cable sync from a
 * computer with "Sync this phone over Wi-Fi" ticked leaves the computer's certificate,
 * address, network, and secret (.luxtunes-wifi-computer.json); the app keeps a copy, and a
 * newly paired computer turns the Wi-Fi Sync switch on, once.
 *
 * Connecting: only when the person taps Sync Now or Connect Only, only with the switch on,
 * only to a paired computer, and only from the network it was paired on. The opening
 * message (made with the secret) comes first, then TLS 1.3 with a certificate on each
 * side. A [WifiPhone] then answers LuxTunes until it says goodbye or the person taps
 * Disconnect. A foreground service (WifiSyncService) keeps it going with the screen off.
 */
object WifiSync {
    private const val TAG = "WifiSync"
    private const val KEY_ALIAS = "luxtunes-wifi-sync"
    private const val PREFS = "wifi_sync"
    private const val LOOK_FOR_MS = 2 * 60 * 1000L     // Looking for <computer>: this long at most
    private const val TRY_EVERY_MS = 3_000L
    // LuxTunes closes a connection nobody has used for 30 minutes; a little longer here.
    private const val QUIET_TIME_MS = 31 * 60 * 1000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** A paired computer, and when it last synced this phone over Wi-Fi (ms, or null). */
    data class Paired(val computer: WifiComputer, val lastSynced: Long?)

    /** The Wi-Fi Sync switch and the paired computers. */
    data class Setup(val on: Boolean = false, val computers: List<Paired> = emptyList()) {
        fun find(fingerprint: String): Paired? = computers.firstOrNull { it.computer.fingerprint == fingerprint }
    }

    /** "sync" (Sync Now: chosen and answered on the phone) or "connect" (Connect Only). */
    sealed interface Phase {
        /** Connected: nothing to show yet (Connect Only, or between steps). */
        object Waiting : Phase
        /** What to sync: LuxTunes' "choices" request (seq: which one, as they're re-sent with new estimates). */
        data class Choosing(val request: JSONObject, val seq: Int) : Phase
        /** A sync is running: its latest "progress" notice (null: just started). */
        data class Syncing(val progress: JSONObject?, val cancelling: Boolean = false) : Phase
    }

    sealed interface State {
        /** Not connected. `ended`: how the last connection ended (for the screen), or null. */
        data class Idle(val fingerprint: String? = null, val ended: String? = null, val failed: Boolean = false) : State
        data class Looking(val computer: WifiComputer, val start: String) : State
        data class Connected(
            val computer: WifiComputer, val luxtunes: String, val library: String, val start: String,
            val phase: Phase, val activity: WifiPhone.Activity? = null, val result: String? = null,
        ) : State
    }

    private val _setup = MutableStateFlow(Setup())
    val setup: StateFlow<Setup> = _setup.asStateFlow()

    private val _state = MutableStateFlow<State>(State.Idle())
    val state: StateFlow<State> = _state.asStateFlow()

    /** A question from the sync ("ask"), waiting for the person. */
    private val _question = MutableStateFlow<JSONObject?>(null)
    val question: StateFlow<JSONObject?> = _question.asStateFlow()

    /**
     * The floating sync bar (above the floating player, on the sync screen, and in Now
     * Playing): what a running sync is doing, then its result for a few seconds.
     * done/total: for the bar (total 0: no count, the bar moves by itself).
     * idle: Connect Only with nothing coming in ("Connected to …"): the bar stays still.
     */
    data class Banner(val fingerprint: String, val text: String, val done: Int = 0, val total: Int = 0, val finished: Boolean = false, val idle: Boolean = false)

    private val _banner = MutableStateFlow<Banner?>(null)
    val banner: StateFlow<Banner?> = _banner.asStateFlow()
    private var bannerJob: Job? = null
    private var quietJob: Job? = null       // Connect Only: back to "Connected to …" when requests stop
    private const val QUIET_BAR_MS = 3_000L

    private fun showBanner(b: Banner?) {
        bannerJob?.cancel()
        _banner.value = b
    }

    /** The end of a sync: its result in the bar, gone after a few seconds. */
    private fun finishBanner(fingerprint: String, text: String) {
        bannerJob?.cancel()
        _banner.value = Banner(fingerprint, text, finished = true)
        bannerJob = scope.launch {
            kotlinx.coroutines.delay(6_000)
            _banner.value = null
        }
    }

    /** The one-time note after a cable sync paired a new computer. */
    private val _news = MutableStateFlow<String?>(null)
    val news: StateFlow<String?> = _news.asStateFlow()
    fun newsShown() { _news.value = null }

    /**
     * A Wi-Fi sync is running (or LuxTunes is driving one, with Connect Only): the library
     * isn't read again until it is done, so it doesn't change halfway (Repository.refresh).
     */
    @Volatile var holdingLibrary = false
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var closing: String? = null       // why the person or the app closed it
    @Volatile private var phone: WifiPhone? = null
    @Volatile private var pendingChoices: CompletableFuture<JSONObject?>? = null
    @Volatile private var queuedChoice: JSONObject? = null
    @Volatile private var pendingQuestion: CompletableFuture<String?>? = null
    private var forgotten = mutableListOf<String>()     // fingerprints forgotten on the phone
    private var lastFileFingerprint: String? = null     // whose computer file was last seen

    /** Wi-Fi sync needs TLS 1.3, which Android has from version 10. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    // ---- What's kept ---------------------------------------------------------------------------

    /** What was saved (once, when the app starts). */
    fun load(context: Context) {
        appContext = context.applicationContext
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val computers = runCatching {
            val a = JSONArray(p.getString("computers", "[]"))
            (0 until a.length()).mapNotNull { i ->
                val o = a.getJSONObject(i)
                WifiComputer.fromJson(o)?.let { Paired(it, if (o.isNull("last")) null else o.optLong("last")) }
            }
        }.getOrDefault(emptyList())
        forgotten = runCatching {
            val a = JSONArray(p.getString("forgotten", "[]"))
            (0 until a.length()).map { a.getString(it) }.toMutableList()
        }.getOrDefault(mutableListOf())
        lastFileFingerprint = p.getString("last_file", null)
        _setup.value = Setup(p.getBoolean("switch", false), computers)
    }

    private fun save(context: Context) {
        val a = JSONArray()
        for (c in _setup.value.computers) a.put(c.computer.toJson().put("last", c.lastSynced ?: JSONObject.NULL))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("switch", _setup.value.on)
            .putString("computers", a.toString())
            .putString("forgotten", JSONArray(forgotten).toString())
            .putString("last_file", lastFileFingerprint)
            .apply()
    }

    /** The Wi-Fi Sync switch. Off: never connects (the paired computers are kept). */
    fun setOn(context: Context, on: Boolean) {
        if (!on) disconnect()
        _setup.value = _setup.value.copy(on = on)
        save(context)
    }

    /**
     * Forget This Computer: its copy and secret are deleted, and its fingerprint goes in the
     * phone's file, so the computer forgets this phone at the next cable sync.
     */
    fun forget(context: Context, fingerprint: String, folder: File?) {
        val now = _state.value
        if ((now is State.Connected && now.computer.fingerprint == fingerprint) ||
            (now is State.Looking && now.computer.fingerprint == fingerprint)) disconnect()
        _setup.value = _setup.value.copy(computers = _setup.value.computers.filter { it.computer.fingerprint != fingerprint })
        if (fingerprint !in forgotten) forgotten.add(fingerprint)
        save(context)
        if (folder != null) runCatching { writePhoneFile(context, folder, ensureKey()) }
    }

    /**
     * After the library is read (Repository.refresh): the phone's file is kept up to date,
     * and what a cable sync left about a computer is taken in. `synced`: a new sync just
     * arrived. Then a computer file that is gone means that computer forgot this phone,
     * and the computers forgotten here are done with once their file is gone or replaced.
     */
    fun afterRefresh(context: Context, folder: File, synced: Boolean) {
        val file = File(folder, WifiComputer.FILE)
        val found = if (file.isFile) {
            runCatching { file.readText() }
                .onFailure { AppLog.w(TAG, "the computer's pairing file could not be read: $it") }
                .getOrNull()
                ?.let { text -> WifiComputer.parse(text) { AppLog.w(TAG, "the computer's pairing file: $it") } }
        } else null
        var changed = false
        if (synced) {
            if (forgotten.removeAll { found == null || found.fingerprint != it }) changed = true
            val last = lastFileFingerprint
            if (!file.exists() && last != null) {
                // The computer whose file it was unticked (or forgot) this phone: forget it here
                // too, and Wi-Fi Sync goes off, with a note.
                val gone = _setup.value.find(last)
                if (gone != null) {
                    _setup.value = Setup(false, _setup.value.computers.filter { it.computer.fingerprint != last })
                    _news.value = "Wi-Fi sync is off: \u201c${gone.computer.name}\u201d no longer syncs with this phone over Wi-Fi. " +
                        "To turn it on again, tick \u201cSync this phone over Wi-Fi\u201d in LuxTunes and sync by cable."
                }
                lastFileFingerprint = null
                changed = true
            }
        }
        if (found != null && found.fingerprint !in forgotten) {
            val setup = _setup.value
            val known = setup.find(found.fingerprint)
            if (known == null) {
                // Newly paired by cable: on, once, with a note.
                _setup.value = Setup(true, setup.computers + Paired(found, null))
                _news.value = "Wi-Fi sync is on. “${found.name}” can now sync with this phone over Wi-Fi. " +
                    "You can turn it off or forget the computer in Settings → Wi-Fi Sync."
                changed = true
            } else if (known.computer != found) {
                _setup.value = setup.copy(computers = setup.computers.map { if (it === known) it.copy(computer = found) else it })
                changed = true
            }
            if (lastFileFingerprint != found.fingerprint) { lastFileFingerprint = found.fingerprint; changed = true }
        }
        if (changed) save(context)
        writePhoneFile(context, folder, ensureKey())
    }

    /** .luxtunes-wifi-phone.json in the LuxTunes folder, written only when it differs. */
    private fun writePhoneFile(context: Context, folder: File, certificate: X509Certificate) {
        if (!folder.isDirectory) return
        val text = JSONObject().put("version", 2).put("id", installId(context))
            .put("cert", WifiComputer.derToPem(certificate.encoded))
            .put("forgotten", JSONArray(forgotten)).toString()
        val file = File(folder, WifiComputer.PHONE_FILE)
        if (file.isFile && runCatching { file.readText() }.getOrNull() == text) return
        val part = File(folder, WifiComputer.PHONE_FILE + ".luxtunes-part")
        part.writeText(text)
        if (!part.renameTo(file)) { part.delete(); throw IOException("The pairing file could not be saved.") }
        // So the computer sees it over USB.
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
    }

    // ---- The app's key (Android's key storage) ------------------------------------------------

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** The app's certificate, its key made the first time (EC P-256, valid about 10 years). */
    @Synchronized
    private fun ensureKey(): X509Certificate {
        (keyStore().getCertificate(KEY_ALIAS) as? X509Certificate)?.let { return it }
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(X500Principal("CN=LuxTunes phone"))
            .setCertificateSerialNumber(BigInteger(63, SecureRandom()).add(BigInteger.ONE))
            .setCertificateNotBefore(Date(now - DAY_MS))
            .setCertificateNotAfter(Date(now + 3650 * DAY_MS))
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec)
            generateKeyPair()
        }
        return keyStore().getCertificate(KEY_ALIAS) as X509Certificate
    }

    /** Shows the app's certificate when LuxTunes asks for it (the key itself never leaves the key storage). */
    private class PhoneKey(private val key: PrivateKey, private val certificate: X509Certificate) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = KEY_ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = KEY_ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(KEY_ALIAS)
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    }

    // ---- Connecting -----------------------------------------------------------------------------

    /**
     * The phone's network, if it is Wi-Fi or Ethernet (not mobile data) and one of its IPv4
     * addresses is in the range the computer was paired on; otherwise null.
     */
    private fun pairedNetwork(context: Context, computer: WifiComputer): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
        val links = cm.getLinkProperties(net) ?: return null
        val inRange = links.linkAddresses.any { la ->
            val a = la.address
            a is Inet4Address && WifiComputer.inRange(a.address, computer.network)
        }
        return if (inRange) net else null
    }

    /**
     * Sync Now (`start` "sync") or Connect Only ("connect"), tapped on a computer's sync
     * screen. `onLibrary`: read the library again (after a sync, and when it all ends).
     */
    fun connect(context: Context, fingerprint: String, start: String, onLibrary: () -> Unit) {
        if (job?.isActive == true) return
        val setup = _setup.value
        val computer = setup.find(fingerprint)?.computer ?: return
        if (!setup.on) return
        fun fail(message: String) { _state.value = State.Idle(fingerprint, message, failed = true) }
        if (!supported) return fail("Wi-Fi sync needs Android 10 or newer.")
        val address = computer.address
            ?: return fail("“${computer.name}” was not on a home or office network when it was paired. Connect it to the network, then sync this phone once by cable.")
        val app = context.applicationContext
        // Nothing is sent unless the phone is on the network it was paired on.
        val network = pairedNetwork(app, computer)
            ?: return fail("This phone is not on the network where it was paired with “${computer.name}”. Connect to that network, or sync by cable if it has changed.")
        closing = null
        queuedChoice = null
        _question.value = null
        _state.value = State.Looking(computer, start)
        ContextCompat.startForegroundService(app, Intent(app, WifiSyncService::class.java))
        AppLog.Sync.begin(if (start == "sync") "Wi-Fi sync (Sync Now) with “${computer.name}”" else "Wi-Fi sync (Connect Only) with “${computer.name}”")
        job = scope.launch {
            var watch: ConnectivityManager.NetworkCallback? = null
            var mismatch = false
            var opened = false         // the computer was reached (the opening message goes out next)
            var talked = false         // LuxTunes let this phone in
            try {
                val ks = keyStore()
                val key = ks.getKey(KEY_ALIAS, null) as? PrivateKey
                val mine = ks.getCertificate(KEY_ALIAS) as? X509Certificate
                if (key == null || mine == null) { ensureKey(); throw NotSetUp() }
                val trust = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        throw CertificateException("not used")
                    }
                    // The computer's own certificate (no authority signs it): it must be the
                    // one it gave this phone over the cable.
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        val first = chain?.firstOrNull()
                        if (first == null || !same(first.encoded, computer.fingerprint)) {
                            mismatch = true
                            throw CertificateException("not the computer this phone was paired with")
                        }
                    }
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(PhoneKey(key, mine)), arrayOf(trust), SecureRandom()) }
                // Looking for it: a try every 3 seconds, for 2 minutes at most. No name lookup:
                // the address is used exactly as LuxTunes gave it, on the paired network.
                val target = InetSocketAddress(InetAddress.getByAddress(WifiComputer.ipv4(address)!!), computer.port)
                val deadline = System.currentTimeMillis() + LOOK_FOR_MS
                var found: Socket? = null
                while (found == null) {
                    closing?.let { throw IOException(it) }
                    val tried = System.currentTimeMillis()
                    val attempt = Socket()
                    socket = attempt
                    try {
                        network.bindSocket(attempt)
                        attempt.connect(target, TRY_EVERY_MS.toInt())
                        found = attempt
                    } catch (e: IOException) {
                        runCatching { attempt.close() }
                        closing?.let { throw IOException(it) }
                        if (System.currentTimeMillis() + TRY_EVERY_MS > deadline) throw NotFound()
                        Thread.sleep(maxOf(0L, TRY_EVERY_MS - (System.currentTimeMillis() - tried)))
                    }
                }
                val raw: Socket = found!!
                AppLog.i(TAG, "found the computer at $address:${computer.port}")
                // Reached: from here, a connection closed before LuxTunes answers means it did
                // not accept this phone (it closes straight after the opening message), not "not found".
                opened = true
                watch = watchNetwork(app, network)
                // The opening message, before TLS: LuxTunes says nothing to anything else.
                val random = ByteArray(16).also { SecureRandom().nextBytes(it) }
                raw.getOutputStream().apply {
                    write(WifiComputer.opening(computer.secret, random, System.currentTimeMillis() / 1000))
                    flush()
                }
                val secure = tls.socketFactory.createSocket(raw, address, computer.port, true) as SSLSocket
                socket = secure
                secure.enabledProtocols = arrayOf("TLSv1.3")
                secure.soTimeout = QUIET_TIME_MS
                secure.startHandshake()
                // Checked again here, on the certificate the connection really uses.
                val seen = secure.session.peerCertificates.firstOrNull()?.encoded
                if (seen == null || !same(seen, computer.fingerprint)) {
                    mismatch = true
                    throw CertificateException("not the computer this phone was paired with")
                }
                val input = DataInputStream(secure.inputStream.buffered(64 * 1024))
                val output = DataOutputStream(secure.outputStream.buffered(64 * 1024))
                WifiFrames.writeJson(output, hello(app, start))
                val answer = WifiFrames.readJson(input)
                when (answer.optString("type")) {
                    "welcome" -> {}
                    "refused" -> throw RefusedByComputer(answer.optString("reason"))
                    else -> throw WifiProtocolError("LuxTunes on the computer answered something the app does not understand.")
                }
                talked = true
                AppLog.i(TAG, "LuxTunes let this phone in (TLS ${secure.session.protocol})")
                // Connect Only: LuxTunes runs the sync, so the library waits until the end.
                holdingLibrary = start == "connect"
                _state.value = State.Connected(computer, answer.optString("name").take(100).ifBlank { "LuxTunes" },
                    answer.optString("library").take(100), start, Phase.Waiting)
                // Connect Only: the bar shows the connection for as long as it is open.
                if (start == "connect") showBanner(Banner(computer.fingerprint, "Connected to ${computer.name}", idle = true))
                val host = Host(app, computer, onLibrary)
                val p = WifiPhone(storages(app), input, output, host)
                phone = p
                p.serve()
                // Done (the phone closes the connection after a sync), or LuxTunes said goodbye.
                end(fingerprint, host.result ?: closing ?: "“${computer.name}” ended the connection.")
            } catch (e: NotSetUp) {
                end(fingerprint, "Wi-Fi sync was not ready on this phone. Try again.", failed = true)
            } catch (e: NotFound) {
                end(fingerprint, "Could not find “${computer.name}” on this network. Check that LuxTunes is open on it, with Wi-Fi sync turned on in Preferences → Network.", failed = true)
            } catch (e: RefusedByComputer) {
                end(fingerprint, if (e.reason == "protocol")
                    "LuxTunes on “${computer.name}” and this app need to be the same version of Wi-Fi sync. Update both."
                else notAccepted(computer), failed = true)
            } catch (e: Exception) {
                AppLog.w(TAG, "Wi-Fi sync ended: $e")
                val why = closing
                when {
                    why != null -> end(fingerprint, why)
                    mismatch -> end(fingerprint, "This is not the computer this phone was paired with, so the app disconnected. If “${computer.name}” is new, pair it again by syncing once by cable.", failed = true)
                    talked -> end(fingerprint, "The connection to “${computer.name}” was lost. If a sync was running, start it again.", failed = true)
                    // Reached, then closed right after the opening message, or turned away during TLS.
                    opened -> end(fingerprint, notAccepted(computer), failed = true)
                    else -> end(fingerprint, "Could not connect to “${computer.name}” (${e.message ?: e.javaClass.simpleName}).", failed = true)
                }
            } finally {
                val idle = _state.value as? State.Idle
                AppLog.Sync.end(idle?.ended?.let { m -> (if (idle.failed) "failed: " else "") + m.replace('\n', ' ') } ?: "")
                watch?.let { runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
                runCatching { socket?.close() }
                socket = null
                phone = null
                pendingChoices?.complete(null)
                pendingQuestion?.complete(null)
                _question.value = null
                holdingLibrary = false
                if (talked) onLibrary()
            }
        }
    }

    private fun notAccepted(computer: WifiComputer) =
        "“${computer.name}” did not accept this phone. Sync by cable once with “Sync this phone over Wi-Fi” " +
            "ticked in LuxTunes, and check that this phone's date and time are set automatically."

    /** Disconnect (or Cancel while looking): close the connection. */
    fun disconnect(why: String = "Disconnected.") {
        if (_state.value is State.Idle) return
        closing = why
        pendingChoices?.complete(null)
        pendingQuestion?.complete(null)
        runCatching { socket?.close() }
    }

    /** Cancel Sync: LuxTunes is told in the answer to its next "progress", finishes the step it is in, and sends done. */
    fun cancelSync() {
        val p = phone ?: return
        AppLog.i(TAG, "Cancel Sync tapped")
        p.cancelling = true
        _banner.value?.let { if (!it.finished) showBanner(it.copy(text = "Cancelling…", done = 0, total = 0)) }
        (_state.value as? State.Connected)?.let { s ->
            (s.phase as? Phase.Syncing)?.let { _state.value = s.copy(phase = it.copy(cancelling = true)) }
        }
    }

    /** The person's answer to "choices": {"action": "estimate" | "sync" | "close", "settings": …}. */
    fun answerChoices(answer: JSONObject) {
        val pending = pendingChoices
        if (pending != null && !pending.isDone) pending.complete(answer)
        else queuedChoice = answer           // between two "choices" (an estimate under way): for the next one
    }

    /** Disconnect while choosing: LuxTunes is told ("close") and says goodbye. */
    fun closeChoices() {
        closing = "Disconnected."
        answerChoices(JSONObject().put("action", "close"))
    }

    /** The person's answer to "ask" (the chosen key). */
    fun answer(choice: String) {
        pendingQuestion?.complete(choice)
    }

    /** What the person sees and answers while LuxTunes syncs a sync started on the phone. */
    private class Host(val context: Context, val computer: WifiComputer, val onLibrary: () -> Unit) : WifiPhone.Host {
        var seq = 0
        private var lastStep = ""

        /** The sync's result ("Synced: 40 added, 3 removed."), once it is done. */
        @Volatile var result: String? = null

        override fun activity(a: WifiPhone.Activity) {
            update { it.copy(activity = a) }
            // Connect Only: LuxTunes runs the sync and sends no progress. No file names in the
            // bar: "Syncing with …" while files come and go, then "Connected to …" again.
            if ((_state.value as? State.Connected)?.start != "connect") return
            val syncing = "Syncing with ${computer.name}…"
            if (_banner.value?.text != syncing) showBanner(Banner(computer.fingerprint, syncing))
            quietJob?.cancel()
            quietJob = scope.launch {
                kotlinx.coroutines.delay(QUIET_BAR_MS)
                val b = _banner.value
                if (_state.value is State.Connected && b != null && !b.finished && b.text == syncing) {
                    showBanner(Banner(computer.fingerprint, "Connected to ${computer.name}", idle = true))
                }
            }
        }

        override fun progress(notice: JSONObject) {
            // Each step once, without the file it is on ("Copying 3 of 40: …" is "Copying").
            val step = notice.optString("text").substringBefore(':').substringBefore('…').replace(Regex("\\d+( of \\d+)?"), "").trim()
            if (step.isNotEmpty() && step != lastStep) { lastStep = step; AppLog.i(TAG, "step: $step") }
            val cancelling = ((_state.value as? State.Connected)?.phase as? Phase.Syncing)?.cancelling ?: false
            update { it.copy(phase = Phase.Syncing(notice, cancelling)) }
            if (!cancelling) showBanner(Banner(computer.fingerprint,
                notice.optString("text").ifBlank { "Syncing with ${computer.name}…" },
                notice.optInt("done", 0), notice.optInt("total", 0)))
        }

        override fun choices(request: JSONObject): JSONObject? {
            val f = CompletableFuture<JSONObject?>()
            pendingChoices = f
            seq++
            update { it.copy(phase = Phase.Choosing(request, seq)) }
            queuedChoice?.let { queuedChoice = null; f.complete(it) }
            val answer = f.get()
            pendingChoices = null
            AppLog.i(TAG, "chosen: ${answer?.optString("action") ?: "nothing (closed)"}")
            if (answer?.optString("action") == "sync") {
                holdingLibrary = true
                update { it.copy(phase = Phase.Syncing(null), result = null) }
                showBanner(Banner(computer.fingerprint, "Syncing with ${computer.name}…"))
            }
            return answer
        }

        override fun ask(request: JSONObject): String? {
            val f = CompletableFuture<String?>()
            pendingQuestion = f
            _question.value = request
            val choice = f.get()
            pendingQuestion = null
            _question.value = null
            return choice
        }

        override fun done(request: JSONObject): Boolean {
            val parts = mutableListOf<String>()
            parts += if (request.optBoolean("cancelled")) "Sync cancelled" else "Synced"
            val counts = listOfNotNull(
                request.optInt("added").takeIf { it > 0 }?.let { "$it added" },
                request.optInt("removed").takeIf { it > 0 }?.let { "$it removed" },
            )
            val head = parts.first() + if (counts.isNotEmpty()) ": " + counts.joinToString(", ") + "." else "."
            val problems = request.optJSONArray("problems")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            val text = (listOf(head) + problems).joinToString("\n")
            AppLog.i(TAG, "done: " + text.replace('\n', ' '))
            synced(context, computer.fingerprint)
            holdingLibrary = false
            onLibrary()                                     // the new library.db, now
            result = text
            finishBanner(computer.fingerprint, text)
            update { it.copy(phase = Phase.Waiting, result = text) }
            // The sync is over: the phone closes the connection. Another sync is a new tap.
            return true
        }

        private fun update(change: (State.Connected) -> State.Connected) {
            (_state.value as? State.Connected)?.let { _state.value = change(it) }
        }
    }

    private fun synced(context: Context, fingerprint: String) {
        val now = System.currentTimeMillis()
        _setup.value = _setup.value.copy(computers = _setup.value.computers.map {
            if (it.computer.fingerprint == fingerprint) it.copy(lastSynced = now) else it
        })
        save(context)
    }

    private fun end(fingerprint: String, message: String, failed: Boolean = false) {
        quietJob?.cancel()
        // A sync was running and ended some other way: say how in the bar, for a moment.
        _banner.value?.let { if (!it.finished) finishBanner(fingerprint, message) }
        // Connect Only: LuxTunes ran a sync, so count it.
        (_state.value as? State.Connected)?.let { s ->
            val a = s.activity
            if (s.start == "connect" && a != null && (a.received > 0 || a.removed > 0)) appContext?.let { synced(it, fingerprint) }
        }
        _state.value = State.Idle(fingerprint, message, failed)
    }

    @Volatile private var appContext: Context? = null      // for saving from the connection's thread

    private class NotSetUp : Exception("no key")
    private class NotFound : Exception("not found")
    private class RefusedByComputer(val reason: String) : Exception("refused: $reason")

    private fun same(der: ByteArray, expected: String): Boolean =
        MessageDigest.isEqual(WifiComputer.sha256Hex(der).toByteArray(), expected.toByteArray())

    /** The network going away ends the connection at once (rather than when a message times out). */
    private fun watchNetwork(context: Context, network: Network): ConnectivityManager.NetworkCallback? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(lost: Network) {
                if (lost == network) disconnect("The phone left the network, so the connection to the computer ended.")
            }
        }
        // Any network (a local one may have no internet): only the one connected on matters.
        cm.registerNetworkCallback(NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        callback
    }.getOrNull()

    // ---- Saying who the phone is -------------------------------------------------------------

    private fun hello(context: Context, start: String): JSONObject {
        val storages = JSONArray()
        for ((name, root) in storages(context)) {
            val stat = runCatching { StatFs(root.path) }.getOrNull()
            storages.put(JSONObject().put("name", name)
                .put("capacity", stat?.totalBytes ?: 0L).put("free", stat?.availableBytes ?: 0L))
        }
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev"
        return JSONObject()
            .put("type", "hello").put("protocol", WifiComputer.PROTOCOL)
            .put("id", installId(context))
            .put("maker", Build.MANUFACTURER.orEmpty().take(100))
            .put("model", Build.MODEL.orEmpty().take(100))
            .put("app", "LuxTunes Mobile $version")
            .put("storages", storages)
            .put("start", start)
    }

    /**
     * The storages, named as over USB (the name Android gives each one, such as
     * "Internal shared storage" or the SD card's name), with their top folders.
     */
    fun storages(context: Context): Map<String, File> {
        val manager = context.getSystemService(StorageManager::class.java)
        val found = LinkedHashMap<String, File>()
        for (root in LuxFolder.storageRoots(context)) {
            val name = runCatching { manager.getStorageVolume(root)?.getDescription(context) }.getOrNull()
                ?.trim()?.takeIf { WifiPhone.goodName(it) }
                ?: if (found.isEmpty()) "Internal shared storage" else root.name
            if (name !in found && WifiPhone.goodName(name)) found[name] = root
            if (found.size == 8) break
        }
        return found
    }

    /** A random identifier made once and kept: not tied to the phone or the person. */
    @Synchronized
    private fun installId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("id", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("id", id).commit()
        return id
    }
}
