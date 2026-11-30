package io.github.metricambient.luxtunes.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.util.Log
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Wi-Fi sync with LuxTunes on the computer: the phone connects (it never listens), only
 * while this app is open and the person has said yes, to the computer whose code they
 * scanned. The connection is TLS 1.3, and the computer's certificate must match the
 * fingerprint in the code. Then a [WifiPhone] answers LuxTunes' requests until it says
 * goodbye, the person taps Disconnect, the app goes to the background, or Wi-Fi drops.
 */
object WifiSync {
    private const val TAG = "WifiSync"
    private const val CONNECT_TIME_MS = 10_000
    // LuxTunes closes a connection nobody has used for 30 minutes; a little longer here.
    private const val QUIET_TIME_MS = 31 * 60 * 1000

    sealed interface State {
        /** Nothing going on. `ended`: how the last connection ended (for the screen), or null. */
        data class Idle(val ended: String? = null, val failed: Boolean = false) : State
        /** A scanned code, waiting for the person to say yes. */
        data class Asking(val link: WifiLink) : State
        data class Connecting(val link: WifiLink) : State
        data class Connected(val link: WifiLink, val computer: String, val activity: WifiPhone.Activity?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle())
    val state: StateFlow<State> = _state.asStateFlow()

    /** A code arrived (scanned with the camera app): the Wi-Fi sync screen should show. */
    private val _show = MutableStateFlow(false)
    val show: StateFlow<Boolean> = _show.asStateFlow()
    fun shown() { _show.value = false }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var closing: String? = null       // why the person or the app closed it

    /** Wi-Fi sync needs TLS 1.3, which Android has from version 10. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** The text of a scanned code (a luxtunes://wifi-sync link). Shown for the person to confirm. */
    fun offer(text: String) {
        val now = _state.value
        if (now is State.Connecting || now is State.Connected) {
            _show.value = true                          // already syncing: just show it
            return
        }
        _state.value = try {
            State.Asking(WifiLink.parse(text))
        } catch (e: WifiLink.Companion.Problem) {
            State.Idle(e.message, failed = true)
        }
        _show.value = true
    }

    fun cancel() {
        if (_state.value is State.Asking) _state.value = State.Idle()
    }

    /** The person said yes: connect and answer LuxTunes until it is done. */
    fun connect(context: Context, link: WifiLink, onEnded: () -> Unit) {
        if (job?.isActive == true) return
        if (!supported) {
            _state.value = State.Idle("Wi-Fi sync needs Android 10 or newer.", failed = true)
            return
        }
        val app = context.applicationContext
        closing = null
        _state.value = State.Connecting(link)
        job = scope.launch {
            var watch: ConnectivityManager.NetworkCallback? = null
            var mismatch = false
            var talked = false
            try {
                // No name lookup: the address is used exactly as the code gives it.
                val address = InetAddress.getByAddress(WifiLink.ipv4(link.host)!!)
                val trust = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        throw CertificateException("not used")
                    }
                    // The certificate is the computer's own (no authority signs it): it must be
                    // the one whose fingerprint the code holds.
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        val first = chain?.firstOrNull()
                        if (first == null || !sameFingerprint(first.encoded, link.fingerprint)) {
                            mismatch = true
                            throw CertificateException("not the computer that showed the code")
                        }
                    }
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
                val raw = Socket()
                socket = raw
                raw.connect(InetSocketAddress(address, link.port), CONNECT_TIME_MS)
                val secure = tls.socketFactory.createSocket(raw, link.host, link.port, true) as SSLSocket
                socket = secure
                secure.enabledProtocols = arrayOf("TLSv1.3")
                secure.soTimeout = QUIET_TIME_MS
                secure.startHandshake()
                // Checked again here, on the certificate the connection really uses.
                val seen = secure.session.peerCertificates.firstOrNull()?.encoded
                if (seen == null || !sameFingerprint(seen, link.fingerprint)) {
                    mismatch = true
                    throw CertificateException("not the computer that showed the code")
                }
                watch = watchWifi(app)
                val input = DataInputStream(secure.inputStream.buffered(64 * 1024))
                val output = DataOutputStream(secure.outputStream.buffered(64 * 1024))
                WifiFrames.writeJson(output, hello(app, link))
                val answer = WifiFrames.readJson(input)
                when (answer.optString("type")) {
                    "welcome" -> {}
                    "refused" -> throw RefusedByComputer(answer.optString("reason"))
                    else -> throw WifiProtocolError("LuxTunes on the computer answered something the app does not understand.")
                }
                talked = true
                val computer = answer.optString("name").take(100).ifBlank { "LuxTunes" }
                _state.value = State.Connected(link, computer, null)
                WifiPhone(storages(app), input, output) { a ->
                    (_state.value as? State.Connected)?.let { _state.value = it.copy(activity = a) }
                }.serve()
                end("LuxTunes on the computer is done. You can close this screen.")
            } catch (e: RefusedByComputer) {
                end(when (e.reason) {
                    "pairing" -> "The computer did not accept this code. Show a new code on the computer (File → Sync Phone over Wi-Fi…) and scan it again."
                    "protocol" -> "This app and LuxTunes on the computer do not speak the same version of Wi-Fi sync. Update both, then try again."
                    else -> "The computer did not accept this phone."
                }, failed = true)
            } catch (e: Exception) {
                Log.i(TAG, "Wi-Fi sync ended: $e")
                val why = closing
                when {
                    why != null -> end(why)
                    mismatch || (e is SSLHandshakeException && e.cause is CertificateException) ->
                        end("This is not the computer that showed the code, so the app disconnected. Scan the code on your computer's screen again.", failed = true)
                    talked -> end("The connection to the computer was lost. If the sync did not finish, start it again on the computer.", failed = true)
                    else -> end("The app could not reach the computer at ${link.host}. Check that the phone is on the same Wi-Fi network as the computer, and that the code is still showing there.", failed = true)
                }
            } finally {
                watch?.let { runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
                runCatching { socket?.close() }
                socket = null
                if (talked) onEnded()
            }
        }
    }

    /** Close the connection (Disconnect, the app going to the background, or Wi-Fi gone). */
    fun disconnect(why: String = "Disconnected.") {
        if (_state.value is State.Asking) { _state.value = State.Idle(); return }
        if (socket == null) return
        closing = why
        runCatching { socket?.close() }
    }

    private fun end(message: String, failed: Boolean = false) {
        _state.value = State.Idle(message, failed)
    }

    private class RefusedByComputer(val reason: String) : Exception("refused: $reason")

    private fun sameFingerprint(der: ByteArray, expected: String): Boolean {
        val hex = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(hex.toByteArray(), expected.toByteArray())
    }

    /** Wi-Fi going away ends the connection at once (rather than when a message times out). */
    private fun watchWifi(context: Context): ConnectivityManager.NetworkCallback? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) = disconnect("The phone left the Wi-Fi network, so the connection to the computer ended.")
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        callback
    }.getOrNull()

    // ---- Saying who the phone is -------------------------------------------------------------

    private fun hello(context: Context, link: WifiLink): JSONObject {
        val storages = JSONArray()
        for ((name, root) in storages(context)) {
            val stat = runCatching { StatFs(root.path) }.getOrNull()
            storages.put(JSONObject().put("name", name)
                .put("capacity", stat?.totalBytes ?: 0L).put("free", stat?.availableBytes ?: 0L))
        }
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev"
        return JSONObject()
            .put("type", "hello").put("protocol", WifiLink.PROTOCOL)
            .put("token", link.token)
            .put("id", installId(context))
            .put("maker", Build.MANUFACTURER.orEmpty().take(100))
            .put("model", Build.MODEL.orEmpty().take(100))
            .put("app", "LuxTunes Mobile $version")
            .put("storages", storages)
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
    private fun installId(context: Context): String {
        val prefs = context.getSharedPreferences("wifi_sync", Context.MODE_PRIVATE)
        prefs.getString("id", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("id", id).apply()
        return id
    }
}
