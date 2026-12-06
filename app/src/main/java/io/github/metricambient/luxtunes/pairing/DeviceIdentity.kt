package io.github.metricambient.luxtunes.pairing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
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
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * This device's own key and certificate for pairing (EC P-256, valid about ten years), made the
 * first time and kept in Android's key storage under `alias`. The key never leaves it.
 */
class DeviceIdentity(private val alias: String, private val subject: String) {
    @Volatile private var cached: Pair<PrivateKey, X509Certificate>? = null

    @Synchronized
    fun get(): Pair<PrivateKey, X509Certificate> {
        cached?.let { return it }
        val ks = keyStore()
        val key = ks.getKey(alias, null) as? PrivateKey
        val cert = ks.getCertificate(alias) as? X509Certificate
        if (key != null && cert != null) return (key to cert).also { cached = it }
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(X500Principal(subject))
            .setCertificateSerialNumber(BigInteger(63, SecureRandom()).add(BigInteger.ONE))
            .setCertificateNotBefore(Date(now - DAY_MS))
            .setCertificateNotAfter(Date(now + 3650 * DAY_MS))
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec)
            generateKeyPair()
        }
        val again = keyStore()
        return ((again.getKey(alias, null) as PrivateKey) to (again.getCertificate(alias) as X509Certificate)).also { cached = it }
    }

    val certificate: X509Certificate get() = get().second

    val fingerprint: String get() = PairingMath.fingerprint(certificate.encoded)

    /** Shows this device's certificate, as a client or as a server. */
    fun keyManager(): X509ExtendedKeyManager {
        val (key, cert) = get()
        return OwnKey(alias, key, cert)
    }

    /** TLS 1.3 with this device's certificate, accepting the other side's as `trust` decides. */
    fun context(trust: X509TrustManager): SSLContext =
        SSLContext.getInstance("TLS").apply { init(arrayOf(keyManager()), arrayOf(trust), SecureRandom()) }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private class OwnKey(private val alias: String, private val key: PrivateKey, private val certificate: X509Certificate) :
        X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = alias
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

/** Accepts only the other side's certificate with this fingerprint. */
class PinnedTrust(private val fingerprint: String) : X509TrustManager {
    private fun check(chain: Array<out X509Certificate>?) {
        val first = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        if (PairingMath.fingerprint(first.encoded) != fingerprint) throw CertificateException("not the paired device")
    }
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * Takes whatever certificate the other side shows, and notes it: for pairing, where the proofs
 * then show whether it really is the device that showed (or typed) the code. Once one is noted,
 * another is turned away.
 */
class SeenTrust : X509TrustManager {
    @Volatile var fingerprint: String? = null
        private set

    private fun note(chain: Array<out X509Certificate>?) {
        val first = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        val fp = PairingMath.fingerprint(first.encoded)
        val before = fingerprint
        if (before != null && before != fp) throw CertificateException("another certificate")
        fingerprint = fp
    }
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = note(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = note(chain)
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** A server's trust: any client certificate is let through the handshake; the server then checks its fingerprint. */
object AnyClientTrust : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty()) throw CertificateException("no certificate")
    }
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("not used")
    }
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** Only TLS 1.3. */
class Tls13(private val base: SSLSocketFactory) : SSLSocketFactory() {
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

/** A certificate as PEM text. */
fun pemOf(der: ByteArray): String =
    "-----BEGIN CERTIFICATE-----\n" + java.util.Base64.getEncoder().encodeToString(der).chunked(64).joinToString("\n") +
        "\n-----END CERTIFICATE-----\n"
