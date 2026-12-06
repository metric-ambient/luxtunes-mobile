package io.github.metricambient.luxtunes.tv.streaming

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The arithmetic of pairing with a one-time code (TV streaming protocol 1). Both sides prove
 * they know the code without sending it: each sends an HMAC over both certificates and both
 * nonces, keyed by a key made from the code.
 */
object PairingMath {
    const val PROTOCOL = 1
    const val CODE_LENGTH = 10
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"     // Crockford's Base32
    private const val LABEL = "luxtunes-tv-pair-1"

    /** The code as typed ("7k3qd-xm92a") -> "7K3QDXM92A"; null if it is not a whole code. */
    fun normalizeCode(typed: String): String? {
        val code = typed.uppercase().filter { it != ' ' && it != '-' }
            .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")
        return code.takeIf { it.length == CODE_LENGTH && it.all { c -> c in ALPHABET } }
    }

    /** The code characters in what was typed or pasted: capitals, O as 0, I and L as 1, anything else left out. */
    fun codeChars(typed: String): String =
        typed.uppercase().map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }
            .filter { it in ALPHABET }.joinToString("").take(CODE_LENGTH)

    /** How the code box shows code characters: a dash after the fifth ("7K3QD-X"). */
    fun showCode(chars: String): String = if (chars.length >= 5) chars.take(5) + "-" + chars.drop(5) else chars

    /**
     * The code box after an edit (`before` -> `after`, cursor at `cursor` in `after`): what it shows
     * and where the cursor goes. Deleting only the dash also deletes the character before it.
     */
    fun editCode(before: String, after: String, cursor: Int): Pair<String, Int> {
        var chars = codeChars(after)
        var at = codeChars(after.take(cursor.coerceIn(0, after.length))).length.coerceAtMost(chars.length)
        if (after.length < before.length && chars == codeChars(before) && at > 0) {
            chars = chars.removeRange(at - 1, at)
            at--
        }
        val shown = showCode(chars)
        return shown to (if (at >= 5) at + 1 else at).coerceAtMost(shown.length)
    }

    /** The key both sides make from the code. */
    fun key(code: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** What both proofs cover: the label, both fingerprints, and both nonces. */
    fun transcript(fpComputer: String, fpTv: String, nonceTv: ByteArray, nonceComputer: ByteArray): ByteArray =
        LABEL.toByteArray(Charsets.US_ASCII) + fpComputer.toByteArray(Charsets.US_ASCII) +
            fpTv.toByteArray(Charsets.US_ASCII) + nonceTv + nonceComputer

    /** "tv" or "computer"'s proof. */
    fun proof(key: ByteArray, role: String, transcript: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(role.toByteArray(Charsets.US_ASCII))
        return mac.doFinal(transcript)
    }

    /** Compared in constant time. */
    fun same(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** SHA-256 of a certificate's DER bytes, lowercase hex. */
    fun fingerprint(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

    /** "192.168.1.20" -> its four bytes; null if it is not exactly an IPv4 address. */
    fun ipv4(text: String): ByteArray? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val n = p.toInt()
            if (n > 255) return null
            bytes[i] = n.toByte()
        }
        return bytes
    }

    /**
     * "192.168.1.20" or "192.168.1.20:52800" -> the address and the streaming port (`defaultPort`
     * when none is given); null unless it is a private or link-local IPv4 address.
     */
    fun splitAddress(typed: String, defaultPort: Int): Pair<String, Int>? {
        val text = typed.trim()
        val colon = text.indexOf(':')
        val host = if (colon < 0) text else text.substring(0, colon)
        val port = if (colon < 0) defaultPort
            else text.substring(colon + 1).takeIf { it.isNotEmpty() && it.length <= 5 && it.all { c -> c in '0'..'9' } }?.toInt() ?: return null
        if (port !in 1..65534 || !isLocal(host)) return null
        return host to port
    }

    /** A home or office network address (private), or a link-local one: the only kind the TV connects to. */
    fun isLocal(text: String): Boolean {
        val b = ipv4(text)?.map { it.toInt() and 0xFF } ?: return false
        return b[0] == 10 ||
            (b[0] == 172 && b[1] in 16..31) ||
            (b[0] == 192 && b[1] == 168) ||
            (b[0] == 169 && b[1] == 254)
    }
}
