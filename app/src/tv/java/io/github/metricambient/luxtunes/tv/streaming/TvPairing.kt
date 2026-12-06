package io.github.metricambient.luxtunes.tv.streaming

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/** The computer this TV is paired with. */
data class PairedComputer(val name: String, val address: String, val port: Int, val fingerprint: String) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("address", address).put("port", port).put("fingerprint", fingerprint)

    companion object {
        private val HEX64 = Regex("^[0-9a-f]{64}$")

        fun fromJson(o: JSONObject): PairedComputer? = runCatching {
            PairedComputer(o.getString("name"), o.getString("address"), o.getInt("port"), o.getString("fingerprint"))
        }.getOrNull()?.takeIf { PairingMath.isLocal(it.address) && it.port in 1..65535 && HEX64.matches(it.fingerprint) }
    }
}

/**
 * Pairing this TV with LuxTunes on a computer (TV streaming protocol 1), and forgetting it.
 * The TV connects only when the person chooses Pair, only to the private address they type.
 */
object TvPairing {
    private const val PREFS = "tv_streaming"
    private const val KEY_ALIAS = "luxtunes-tv"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val TIMEOUT_MS = 10_000

    private lateinit var appContext: Context
    private val _paired = MutableStateFlow<PairedComputer?>(null)

    /** The paired computer, or null. */
    val paired: StateFlow<PairedComputer?> = _paired.asStateFlow()

    fun load(context: Context) {
        appContext = context.applicationContext
        val text = prefs().getString("computer", null)
        _paired.value = text?.let { runCatching { PairedComputer.fromJson(JSONObject(it)) }.getOrNull() }
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Forget This Computer: the TV keeps nothing of it (its own key stays, for pairing again). */
    fun forget() {
        val last = _paired.value?.let { if (it.port == DEFAULT_PORT) it.address else "${it.address}:${it.port}" }
        val edit = prefs().edit().remove("computer")
        if (last != null) edit.putString("last_address", last)
        edit.apply()
        _paired.value = null
    }

    /**
     * What the address box starts with: the computer this TV was last paired with, or else the
     * first three parts of the TV's own address ("192.168.1."), so only the last part is typed.
     */
    fun addressToFill(context: Context): String {
        _paired.value?.let { return if (it.port == DEFAULT_PORT) it.address else "${it.address}:${it.port}" }
        if (::appContext.isInitialized) prefs().getString("last_address", null)?.let { return it }
        return addressStart(context)
    }

    /** TLS 1.3, which pairing and streaming need, is in Android 10 and newer. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** The first three parts of the TV's own address ("192.168.1."), to start the address with. */
    fun addressStart(context: Context): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val links = cm.getLinkProperties(cm.activeNetwork)
        val mine = links?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && PairingMath.isLocal(it.hostAddress ?: "") }
        mine?.hostAddress?.substringBeforeLast('.')?.plus(".")
    }.getOrNull() ?: ""

    /** How pairing ended. */
    sealed interface Result {
        data class Paired(val computer: PairedComputer) : Result
        data class WrongCode(val triesLeft: Int?) : Result
        data object Expired : Result
        data object Cancelled : Result
        data object NotPairing : Result
        data object BadAddress : Result
        data object NotReachable : Result
        data object Mismatch : Result
        data object NewerProtocol : Result
        data object NotATv : Result
        data class Failed(val why: String) : Result
    }

    /** Pair with the computer at `address`, using the one-time code it shows. */
    suspend fun pair(address: String, typedCode: String): Result = withContext(Dispatchers.IO) {
        val (host, streamingPort) = PairingMath.splitAddress(address, DEFAULT_PORT) ?: return@withContext Result.BadAddress
        val code = PairingMath.normalizeCode(typedCode) ?: return@withContext Result.WrongCode(null)
        try {
            val key = ensureKey()
            val mine = key.second
            val fpTv = PairingMath.fingerprint(mine.encoded)
            val seen = Seen()
            val factory = tlsFactory(key.first, mine, seen)
            val nonceTv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val base = "https://$host:${streamingPort + 1}"

            val start = post(factory, "$base/tv/v1/pair/start", JSONObject()
                .put("protocol", PairingMath.PROTOCOL)
                .put("tv", JSONObject().put("id", tvId()).put("name", tvName()))
                .put("certificate", pem(mine.encoded))
                .put("nonce", b64(nonceTv)))
            when (start.first) {
                200 -> {}
                409 -> return@withContext Result.NotPairing
                403 -> return@withContext if (start.second.optString("error") == "not a tv") Result.NotATv else Result.Failed("start 403")
                400 -> return@withContext if (start.second.optString("error") == "protocol") Result.NewerProtocol
                    else Result.Failed(start.second.optString("error").ifBlank { "start 400" })
                else -> return@withContext Result.Failed("start ${start.first}")
            }
            val fpComputer = seen.fingerprint ?: return@withContext Result.Mismatch
            val s = start.second
            val pairing = s.getString("pairing")
            val nonceComputer = unb64(s.getString("nonce"))
            val salt = unb64(s.getString("salt"))
            val iterations = s.getInt("iterations").coerceIn(10_000, 10_000_000)
            // The computer's name comes only with its proof; until then it is known by its address.
            val name = host

            val k = PairingMath.key(code, salt, iterations)
            val t = PairingMath.transcript(fpComputer, fpTv, nonceTv, nonceComputer)
            val finish = post(factory, "$base/tv/v1/pair/finish", JSONObject()
                .put("pairing", pairing).put("proof", b64(PairingMath.proof(k, "tv", t))))
            // The same computer must answer both times.
            if (seen.fingerprint != fpComputer) return@withContext Result.Mismatch
            when (finish.first) {
                200 -> {}
                403 -> return@withContext when (finish.second.optString("error")) {
                    "cancelled" -> Result.Cancelled
                    else -> Result.WrongCode(finish.second.optInt("tries_left", -1).takeIf { it >= 0 })
                }
                410 -> return@withContext Result.Expired
                else -> return@withContext Result.Failed("finish ${finish.first}")
            }
            val theirs = unb64(finish.second.getString("proof"))
            if (!PairingMath.same(theirs, PairingMath.proof(k, "computer", t))) return@withContext Result.Mismatch
            val port = finish.second.optInt("port", streamingPort).takeIf { it in 1..65535 } ?: streamingPort
            val computer = PairedComputer(finish.second.optString("computer").trim().take(100).ifEmpty { name }, host, port, fpComputer)
            prefs().edit().putString("computer", computer.toJson().toString()).apply()
            _paired.value = computer
            Result.Paired(computer)
        } catch (e: IOException) {
            Result.NotReachable
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    const val DEFAULT_PORT = 52790

    /** HTTPS to the paired computer: TLS 1.3 with the TV's certificate, accepting only the computer's. */
    fun client(computer: PairedComputer): OkHttpClient {
        val (key, mine) = ensureKey()
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("not used")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val first = chain?.firstOrNull() ?: throw CertificateException("no certificate")
                if (PairingMath.fingerprint(first.encoded) != computer.fingerprint) throw CertificateException("not the paired computer")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(TvKey(key, mine)), arrayOf(trust), SecureRandom()) }
        return OkHttpClient.Builder()
            .sslSocketFactory(Tls13(context.socketFactory), trust)
            .hostnameVerifier { _, _ -> true }      // the certificate is checked by fingerprint
            .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_3).build()))
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // Connections are kept and used again: each new one is a full TLS handshake.
            .connectionPool(okhttp3.ConnectionPool(8, 50, TimeUnit.SECONDS))
            .build()
    }

    // ---- HTTPS with the TV's own certificate, accepting the computer's for pairing ----------

    /** The certificate the computer showed on this pairing's connections. */
    private class Seen {
        @Volatile var fingerprint: String? = null
    }

    private fun tlsFactory(key: PrivateKey, mine: X509Certificate, seen: Seen): SSLSocketFactory {
        // Pairing is where the TV learns the computer's certificate: any is taken here, and the
        // proofs then show whether it really is the computer that showed the code.
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("not used")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val first = chain?.firstOrNull() ?: throw CertificateException("no certificate")
                val fp = PairingMath.fingerprint(first.encoded)
                val before = seen.fingerprint
                if (before != null && before != fp) throw CertificateException("another certificate")
                seen.fingerprint = fp
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(TvKey(key, mine)), arrayOf(trust), SecureRandom()) }
        return Tls13(context.socketFactory)
    }

    /** Only TLS 1.3. */
    private class Tls13(private val base: SSLSocketFactory) : SSLSocketFactory() {
        private fun only13(s: Socket): Socket = s.also { (it as? SSLSocket)?.enabledProtocols = arrayOf("TLSv1.3") }
        override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites
        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket = only13(base.createSocket(s, host, port, autoClose))
        override fun createSocket(host: String?, port: Int): Socket = only13(base.createSocket(host, port))
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            only13(base.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress?, port: Int): Socket = only13(base.createSocket(host, port))
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            only13(base.createSocket(address, port, localAddress, localPort))
    }

    /** POST `body`; the answer's status and JSON body (empty when it has none). */
    private fun post(factory: SSLSocketFactory, url: String, body: JSONObject): Pair<Int, JSONObject> {
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.sslSocketFactory = factory
            conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }   // the certificate is checked by fingerprint
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = 60_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input -> String(input.readNBytesCompat(64 * 1024), Charsets.UTF_8) }.orEmpty()
            return status to (runCatching { JSONObject(text) }.getOrNull() ?: JSONObject())
        } finally {
            conn.disconnect()
        }
    }

    /** At most `limit` bytes. */
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    // ---- The TV's key (Android's key storage) -------------------------------------------

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** The TV's key and certificate, made the first time (EC P-256, valid about ten years). */
    @Synchronized
    private fun ensureKey(): Pair<PrivateKey, X509Certificate> {
        val ks = keyStore()
        val key = ks.getKey(KEY_ALIAS, null) as? PrivateKey
        val cert = ks.getCertificate(KEY_ALIAS) as? X509Certificate
        if (key != null && cert != null) return key to cert
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(X500Principal("CN=LuxTunes TV"))
            .setCertificateSerialNumber(BigInteger(63, SecureRandom()).add(BigInteger.ONE))
            .setCertificateNotBefore(Date(now - DAY_MS))
            .setCertificateNotAfter(Date(now + 3650 * DAY_MS))
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec)
            generateKeyPair()
        }
        val again = keyStore()
        return (again.getKey(KEY_ALIAS, null) as PrivateKey) to (again.getCertificate(KEY_ALIAS) as X509Certificate)
    }

    /** Shows the TV's certificate when the computer asks for it (the key never leaves the key storage). */
    private class TvKey(private val key: PrivateKey, private val certificate: X509Certificate) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = KEY_ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = KEY_ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(KEY_ALIAS)
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    }

    // ---- Who the TV is ---------------------------------------------------------------------

    /** A random identifier made once and kept: not tied to the TV or the person. */
    @Synchronized
    private fun tvId(): String {
        prefs().getString("id", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs().edit().putString("id", id).commit()
        return id
    }

    /** The TV's own name ("Living Room TV"), as set in its settings. */
    private fun tvName(): String =
        runCatching { Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.trim()?.take(60)?.ifEmpty { null } ?: Build.MODEL.orEmpty().take(60).ifEmpty { "TV" }

    private fun pem(der: ByteArray): String =
        "-----BEGIN CERTIFICATE-----\n" + java.util.Base64.getEncoder().encodeToString(der).chunked(64).joinToString("\n") +
            "\n-----END CERTIFICATE-----\n"

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.DEFAULT)
}
