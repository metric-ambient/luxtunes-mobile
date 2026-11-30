package io.github.metricambient.luxtunes.data

import android.content.Context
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
import java.math.BigInteger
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
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * Wi-Fi sync with LuxTunes on the computer.
 *
 * Pairing, over the USB cable: turning Wi-Fi sync on makes the app's key (kept in
 * Android's key storage, never leaving it) and puts its certificate in the LuxTunes folder
 * (.luxtunes-wifi-phone.json). The next USB sync takes it, and leaves the computer's
 * certificate, name, address, and port (.luxtunes-wifi-computer.json); the app keeps a
 * copy of that. Nobody on the Wi-Fi can take part.
 *
 * Connecting: the phone connects (it never listens), only when the person taps Connect on
 * the Sync over Wi-Fi screen, to the computer it was paired with. TLS 1.3 with a
 * certificate on each side: LuxTunes only lets in the phone's, and the app only accepts the
 * computer's. A [WifiPhone] then answers LuxTunes' requests until it says goodbye, the
 * person taps Disconnect, the app goes to the background, or Wi-Fi drops.
 */
object WifiSync {
    private const val TAG = "WifiSync"
    private const val KEY_ALIAS = "luxtunes-wifi-sync"
    private const val PREFS = "wifi_sync"
    private const val CONNECT_TIME_MS = 10_000
    // LuxTunes closes a connection nobody has used for 30 minutes; a little longer here.
    private const val QUIET_TIME_MS = 31 * 60 * 1000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Wi-Fi sync on in the app, and the computer it is paired with (null: not paired yet). */
    data class Setup(val on: Boolean = false, val computer: WifiComputer? = null)

    sealed interface State {
        /** Not connected. `ended`: how the last connection ended (for the screen), or null. */
        data class Idle(val ended: String? = null, val failed: Boolean = false) : State
        data class Connecting(val computer: WifiComputer) : State
        data class Connected(val computer: WifiComputer, val luxtunes: String, val activity: WifiPhone.Activity?) : State
    }

    private val _setup = MutableStateFlow(Setup())
    val setup: StateFlow<Setup> = _setup.asStateFlow()

    private val _state = MutableStateFlow<State>(State.Idle())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var closing: String? = null       // why the person or the app closed it

    /** Wi-Fi sync needs TLS 1.3, which Android has from version 10. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    // ---- Turning it on and off ----------------------------------------------------------------

    /** What was saved (once, when the app starts). */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val on = p.getBoolean("on", false)
        val computer = p.getString("computer", null)?.let { saved ->
            runCatching {
                val o = JSONObject(saved)
                WifiComputer(o.getString("name"), o.getString("fingerprint"),
                    if (o.isNull("address")) null else o.getString("address"), o.getInt("port"))
            }.getOrNull()
        }
        _setup.value = Setup(on, if (on) computer else null)
    }

    /**
     * Turn Wi-Fi sync on: the app's key (made once) and its certificate in the LuxTunes
     * folder, for the next USB sync to pair with. `folder`: the LuxTunes folder LuxTunes
     * syncs to (made if there's none yet).
     */
    fun turnOn(context: Context, folder: File) {
        val certificate = ensureKey()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", true).apply()
        writePhoneFile(context, folder, certificate)
        _setup.value = Setup(true, null)
    }

    /** Turn it off: the key and both files are deleted, and the computer is forgotten. */
    fun turnOff(context: Context) {
        disconnect()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("on", false).remove("computer").apply()
        for (root in LuxFolder.storageRoots(context)) {
            val lux = File(root, LuxFolder.FOLDER)
            for (name in listOf(WifiComputer.PHONE_FILE, WifiComputer.FILE)) {
                val f = File(lux, name)
                if (f.exists() && f.delete()) scan(context, f)
            }
        }
        _setup.value = Setup(false, null)
    }

    /**
     * After the library is read (Repository.refresh). With Wi-Fi sync on: the phone's
     * certificate is put back if it's missing, and what the last USB sync left about the
     * computer is kept. `synced`: a new sync just arrived; then a computer file that is gone
     * means LuxTunes forgot this phone, and the app forgets the computer too.
     */
    fun afterRefresh(context: Context, folder: File, synced: Boolean) {
        if (!_setup.value.on) return
        val certificate = runCatching { ensureKey() }.getOrNull() ?: return
        writePhoneFile(context, folder, certificate)
        val file = File(folder, WifiComputer.FILE)
        val found = if (file.isFile) runCatching { WifiComputer.parse(file.readText()) }.getOrNull() else null
        when {
            found != null -> remember(context, found)
            synced && !file.exists() && _setup.value.computer != null -> remember(context, null)
        }
    }

    private fun remember(context: Context, computer: WifiComputer?) {
        if (computer == _setup.value.computer) return
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (computer == null) edit.remove("computer")
        else edit.putString("computer", JSONObject().put("name", computer.name).put("fingerprint", computer.fingerprint)
            .put("address", computer.address ?: JSONObject.NULL).put("port", computer.port).toString())
        edit.apply()
        _setup.value = _setup.value.copy(computer = computer)
    }

    /** .luxtunes-wifi-phone.json in the LuxTunes folder, written only when it differs. */
    private fun writePhoneFile(context: Context, folder: File, certificate: X509Certificate) {
        val text = JSONObject().put("version", 1).put("id", installId(context))
            .put("cert", WifiComputer.derToPem(certificate.encoded)).toString()
        val file = File(folder, WifiComputer.PHONE_FILE)
        if (file.isFile && runCatching { file.readText() }.getOrNull() == text) return
        folder.mkdirs()
        val part = File(folder, WifiComputer.PHONE_FILE + ".luxtunes-part")
        part.writeText(text)
        if (!part.renameTo(file)) { part.delete(); throw java.io.IOException("The pairing file could not be saved.") }
        scan(context, file)          // so the computer sees it over USB
    }

    private fun scan(context: Context, file: File) =
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)

    // ---- The app's key (Android's key storage) ------------------------------------------------

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** The app's certificate, its key made the first time (EC P-256, valid about 10 years). */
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

    /** The person tapped Connect: connect to the paired computer and answer LuxTunes until it is done. */
    fun connect(context: Context, onEnded: () -> Unit) {
        if (job?.isActive == true) return
        val computer = _setup.value.computer ?: return
        if (!supported) { end("Wi-Fi sync needs Android 10 or newer.", failed = true); return }
        val address = computer.address
        if (address == null || !WifiComputer.isLocal(address)) {
            end("${computer.name} was not on a home or office network at the last USB sync. Connect it to the network, then sync the phone once by cable.", failed = true)
            return
        }
        val app = context.applicationContext
        closing = null
        _state.value = State.Connecting(computer)
        job = scope.launch {
            var watch: ConnectivityManager.NetworkCallback? = null
            var mismatch = false
            var reached = false        // the computer answered on its port
            var talked = false         // and let this phone in
            try {
                val ks = keyStore()
                val key = ks.getKey(KEY_ALIAS, null) as? PrivateKey
                val mine = ks.getCertificate(KEY_ALIAS) as? X509Certificate
                if (key == null || mine == null) throw NotSetUp()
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
                // No name lookup: the address is used exactly as LuxTunes gave it.
                val raw = Socket()
                socket = raw
                raw.connect(InetSocketAddress(InetAddress.getByAddress(WifiComputer.ipv4(address)!!), computer.port), CONNECT_TIME_MS)
                reached = true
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
                watch = watchWifi(app)
                val input = DataInputStream(secure.inputStream.buffered(64 * 1024))
                val output = DataOutputStream(secure.outputStream.buffered(64 * 1024))
                WifiFrames.writeJson(output, hello(app))
                val answer = WifiFrames.readJson(input)
                when (answer.optString("type")) {
                    "welcome" -> {}
                    "refused" -> throw RefusedByComputer(answer.optString("reason"))
                    else -> throw WifiProtocolError("LuxTunes on the computer answered something the app does not understand.")
                }
                talked = true
                val luxtunes = answer.optString("name").take(100).ifBlank { "LuxTunes" }
                _state.value = State.Connected(computer, luxtunes, null)
                WifiPhone(storages(app), input, output) { a ->
                    (_state.value as? State.Connected)?.let { _state.value = it.copy(activity = a) }
                }.serve()
                end("LuxTunes on ${computer.name} is done. You can close this screen.")
            } catch (e: NotSetUp) {
                end("Wi-Fi sync is not set up on this phone. Turn it off and on again, then sync once by cable.", failed = true)
            } catch (e: RefusedByComputer) {
                end(if (e.reason == "protocol")
                    "This app and LuxTunes on the computer do not speak the same version of Wi-Fi sync. Update both, then try again."
                else "LuxTunes on the computer did not accept this phone.", failed = true)
            } catch (e: Exception) {
                Log.i(TAG, "Wi-Fi sync ended: $e")
                val why = closing
                when {
                    why != null -> end(why)
                    mismatch -> end("This is not the computer this phone was paired with, so the app disconnected. If it is a new computer, pair them again by syncing once by cable.", failed = true)
                    talked -> end("The connection to ${computer.name} was lost. If the sync did not finish, start it again.", failed = true)
                    // Reached, but turned away during the handshake or before hello was answered:
                    // LuxTunes doesn't know this phone's certificate.
                    reached -> end("LuxTunes on ${computer.name} did not accept this phone. In LuxTunes, check that “Sync this phone over Wi-Fi” is ticked on the phone's Summary, then sync once by cable.", failed = true)
                    else -> end("The app could not reach ${computer.name} at $address. Check that LuxTunes is searching (Devices → Network Device → Search for Phone), that the phone and the computer are on the same network, and, if the computer's address may have changed, sync once by cable.", failed = true)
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
        if (socket == null) return
        closing = why
        runCatching { socket?.close() }
    }

    private fun end(message: String, failed: Boolean = false) {
        _state.value = State.Idle(message, failed)
    }

    private class NotSetUp : Exception("no key")
    private class RefusedByComputer(val reason: String) : Exception("refused: $reason")

    private fun same(der: ByteArray, expected: String): Boolean =
        MessageDigest.isEqual(WifiComputer.sha256Hex(der).toByteArray(), expected.toByteArray())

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

    private fun hello(context: Context): JSONObject {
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
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("id", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("id", id).commit()
        return id
    }
}
