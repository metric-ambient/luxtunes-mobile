package io.github.metricambient.luxtunes.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pairing with a one-time code (made-up values only). */
class PairingMathTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun codesAreNormalized() {
        assertEquals("7K3QDXM92A", PairingMath.normalizeCode("7k3qd-xm92a"))
        assertEquals("7K3QDXM92A", PairingMath.normalizeCode(" 7K3QD XM92A "))
        assertEquals("01100ABCDE", PairingMath.normalizeCode("OIL0O-abcde"))
        assertNull(PairingMath.normalizeCode("7K3QD"))            // too short
        assertNull(PairingMath.normalizeCode("7K3QD-XM92U"))      // U is not in the alphabet
    }

    @Test
    fun theCodeBoxAddsTheDash() {
        assertEquals("7K3Q" to 4, PairingMath.editCode("7K3", "7k3q", 4))
        assertEquals("7K3QD-" to 6, PairingMath.editCode("7K3Q", "7K3Qd", 5))
        assertEquals("7K3QD-X" to 7, PairingMath.editCode("7K3QD-", "7K3QD-x", 7))
        assertEquals("7K3QD-" to 6, PairingMath.editCode("7K3QD-", "7K3QD--", 7))      // a typed dash is ignored
        assertEquals("7K3QD-" to 6, PairingMath.editCode("7K3QD-", "7K3QD- ", 7))      // and a space
        assertEquals("7K3Q" to 4, PairingMath.editCode("7K3QD-", "7K3QD", 5))          // Backspace after the dash
        assertEquals("7K3QD-XM92A" to 11, PairingMath.editCode("", "7k3qd-xm92a", 11)) // pasted
        assertEquals("7K3QD-XM92A" to 11, PairingMath.editCode("", "7K3QDXM92A", 10))
        assertEquals("01100-ABCD" to 10, PairingMath.editCode("", "OIL0OABCD", 9))      // O, I, and L
        assertEquals("7K3" to 3, PairingMath.editCode("7K3", "7K3U", 4))               // not in the alphabet
        assertEquals("7K3QD-XM92A" to 11, PairingMath.editCode("7K3QD-XM92A", "7K3QD-XM92AB", 12))   // at most 10
    }

    @Test
    fun proofsMatchTheProtocolsExample() {
        // The same values as the example in the protocol document, so both sides can check.
        val key = PairingMath.key("7K3QDXM92A", ByteArray(16) { it.toByte() }, 1000)
        assertEquals("d8e2f7e2af0bc397963f6bcc700cae14810e7dbcf81c72e7568c6c86d228ddb4", hex(key))
        val t = PairingMath.transcript("a".repeat(64), "b".repeat(64), ByteArray(16) { 1 }, ByteArray(16) { 2 })
        assertEquals("35dc5bd7d40fe985c0fd78669d08dd4dcfd24617d4ff70d7fda83d763bc57137", hex(PairingMath.proof(key, "tv", t)))
        assertEquals("4f2b4015f273bb59889c263096605b98313c468db03d6064dc027fdb2de85d38", hex(PairingMath.proof(key, "computer", t)))
        // Another certificate in between gives another proof.
        val other = PairingMath.transcript("c".repeat(64), "b".repeat(64), ByteArray(16) { 1 }, ByteArray(16) { 2 })
        assertFalse(PairingMath.same(PairingMath.proof(key, "tv", t), PairingMath.proof(key, "tv", other)))
    }

    @Test
    fun remotePairingIsKeptApart() {
        // The same code, certificates, and nonces give another proof for a phone pairing with a TV.
        val key = PairingMath.key("7K3QDXM92A", ByteArray(16) { it.toByte() }, 1000)
        val tv = PairingMath.transcript("a".repeat(64), "b".repeat(64), ByteArray(16) { 1 }, ByteArray(16) { 2 })
        val remote = PairingMath.transcript("a".repeat(64), "b".repeat(64), ByteArray(16) { 1 }, ByteArray(16) { 2 }, PairingMath.REMOTE_LABEL)
        assertFalse(PairingMath.same(PairingMath.proof(key, "tv", tv), PairingMath.proof(key, "tv", remote)))
        // New codes are whole codes.
        repeat(20) { assertEquals(PairingMath.newCode().let { PairingMath.normalizeCode(it) }?.length, 10) }
    }

    @Test
    fun onlyLocalAddresses() {
        assertTrue(PairingMath.isLocal("192.168.1.20"))
        assertTrue(PairingMath.isLocal("10.0.0.5"))
        assertTrue(PairingMath.isLocal("172.20.1.1"))
        assertTrue(PairingMath.isLocal("169.254.3.4"))
        assertFalse(PairingMath.isLocal("8.8.8.8"))
        assertFalse(PairingMath.isLocal("172.32.0.1"))
        assertFalse(PairingMath.isLocal("example.com"))
        assertFalse(PairingMath.isLocal("192.168.1"))
        assertEquals("192.168.1.20" to 52790, PairingMath.splitAddress(" 192.168.1.20 ", 52790))
        assertEquals("192.168.1.20" to 52800, PairingMath.splitAddress("192.168.1.20:52800", 52790))
        assertNull(PairingMath.splitAddress("8.8.8.8", 52790))
        assertNull(PairingMath.splitAddress("192.168.1.20:", 52790))
        assertNull(PairingMath.splitAddress("192.168.1.20:99999", 52790))
    }
}
