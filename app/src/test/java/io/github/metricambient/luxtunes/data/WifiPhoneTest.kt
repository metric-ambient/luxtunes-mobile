package io.github.metricambient.luxtunes.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream

/**
 * Wi-Fi sync, the phone's side (WifiPhone, WifiComputer), with this test playing LuxTunes on
 * the computer: the same requests LuxTunes sends (docs/wifi-sync-protocol.md), over
 * pipes instead of an encrypted connection.
 */
class WifiPhoneTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var internal: File
    private lateinit var toPhone: DataOutputStream
    private lateinit var fromPhone: DataInputStream
    private lateinit var phone: Thread
    private var ended: Throwable? = null
    private var nextId = 1

    @Before fun start() {
        internal = tmp.newFolder("internal")
        File(internal, "LuxTunes").mkdir()
        File(internal, "Private.txt").writeText("not for the computer")
        val a = PipedOutputStream(); val aIn = PipedInputStream(a, 4 * 1024 * 1024)
        val b = PipedOutputStream(); val bIn = PipedInputStream(b, 4 * 1024 * 1024)
        toPhone = DataOutputStream(a)
        fromPhone = DataInputStream(bIn)
        val wifiPhone = WifiPhone(mapOf("Internal shared storage" to internal), aIn, b)
        phone = Thread {
            try { wifiPhone.serve() } catch (e: Throwable) { ended = e } finally { b.close() }
        }.apply { isDaemon = true; start() }
    }

    @After fun stop() {
        runCatching { WifiFrames.writeJson(toPhone, JSONObject().put("id", 0).put("op", "bye")) }
        phone.join(2000)
    }

    private fun path(vararg names: String) = JSONArray(listOf("Internal shared storage", *names))

    private fun ask(op: String, fields: JSONObject = JSONObject(), data: ByteArray? = null): JSONObject {
        val id = nextId++
        WifiFrames.writeJson(toPhone, fields.put("id", id).put("op", op))
        if (data != null) {
            var at = 0
            while (at < data.size) {
                val n = minOf(1000, data.size - at)
                WifiFrames.write(toPhone, WifiFrames.DATA, data.copyOfRange(at, at + n))
                at += n
            }
            toPhone.flush()
        }
        val answer = WifiFrames.readJson(fromPhone)
        assertEquals(id, answer.getInt("id"))
        return answer
    }

    @Test fun aStorageShowsOnlyItsLuxTunesFolder() {
        val answer = ask("list", JSONObject().put("path", path()))
        assertTrue(answer.getBoolean("ok"))
        val entries = answer.getJSONArray("entries")
        assertEquals(1, entries.length())
        assertEquals("LuxTunes", entries.getJSONArray(0).getString(0))
        assertTrue(entries.getJSONArray(0).getBoolean(1))
    }

    @Test fun nothingOutsideTheLuxTunesFolder() {
        for (p in listOf(path("Private.txt"), path("Music", "x.mp3"), path("LuxTunes", "..", "Private.txt"),
                JSONArray(listOf("Internal shared storage", "LuxTunes/../Private.txt")))) {
            val answer = ask("read", JSONObject().put("path", p))
            assertFalse(answer.getBoolean("ok"))
            assertEquals("outside", answer.getString("error"))
        }
        assertEquals("missing", ask("info", JSONObject().put("path", JSONArray(listOf("Other storage", "LuxTunes")))).getString("error"))
        val write = ask("write", JSONObject().put("path", path("Hack.txt")).put("size", 3), "abc".toByteArray())
        assertEquals("outside", write.getString("error"))
        assertEquals("not for the computer", File(internal, "Private.txt").readText())
    }

    @Test fun aLinkCannotLeadOut() {
        java.nio.file.Files.createSymbolicLink(File(internal, "LuxTunes/out").toPath(), internal.toPath())
        assertEquals("outside", ask("read", JSONObject().put("path", path("LuxTunes", "out", "Private.txt"))).getString("error"))
        assertEquals("outside", ask("write", JSONObject().put("path", path("LuxTunes", "out", "New.txt")).put("size", 1), "x".toByteArray()).getString("error"))
        assertFalse(File(internal, "New.txt").exists())
    }

    @Test fun aFileWrittenThenReadBack() {
        assertTrue(ask("mkdir", JSONObject().put("path", path("LuxTunes", "LuxTunes Media"))).getBoolean("ok"))
        val song = ByteArray(700_000) { (it % 251).toByte() }
        val target = path("LuxTunes", "LuxTunes Media", "01 Lantern Valley.mp3")
        assertTrue(ask("write", JSONObject().put("path", target).put("size", song.size), song).getBoolean("ok"))
        val folder = File(internal, "LuxTunes/LuxTunes Media")
        assertArrayEquals(song, File(folder, "01 Lantern Valley.mp3").readBytes())
        assertFalse(folder.list()!!.any { it.endsWith(".luxtunes-part") })

        val info = ask("info", JSONObject().put("path", target))
        assertEquals(song.size.toLong(), info.getLong("size"))
        assertFalse(info.getBoolean("folder"))

        val read = ask("read", JSONObject().put("path", target))
        val size = read.getLong("size").toInt()
        val got = java.io.ByteArrayOutputStream()
        while (got.size() < size) got.write(WifiFrames.read(fromPhone).payload)
        assertArrayEquals(song, got.toByteArray())
    }

    @Test fun aRefusedFileIsStillReadToTheEnd() {
        // The folder isn't there: refused, but only after all of its pieces, so the next request still works.
        val refused = ask("write", JSONObject().put("path", path("LuxTunes", "No Folder", "a.mp3")).put("size", 5000), ByteArray(5000))
        assertEquals("missing", refused.getString("error"))
        File(internal, "LuxTunes/b.mp3").writeText("old")
        assertEquals("exists", ask("write", JSONObject().put("path", path("LuxTunes", "b.mp3")).put("size", 3), "new".toByteArray()).getString("error"))
        assertEquals("old", File(internal, "LuxTunes/b.mp3").readText())
        assertTrue(ask("usage", JSONObject().put("storage", "Internal shared storage")).getBoolean("ok"))
    }

    @Test fun removingFilesAndEmptyFolders() {
        val lux = File(internal, "LuxTunes")
        File(lux, "Full").mkdir(); File(lux, "Full/x.mp3").writeText("x")
        File(lux, "Empty").mkdir()
        File(lux, "song.mp3").writeText("s")
        val answer = ask("remove", JSONObject().put("paths", JSONArray(listOf(
            path("LuxTunes", "song.mp3"), path("LuxTunes", "Full"), path("LuxTunes", "Empty"),
            path("LuxTunes", "Gone.mp3"), path("Private.txt"),
        ))))
        assertTrue(answer.getBoolean("ok"))
        val failed = answer.getJSONObject("failed")
        assertEquals(setOf("1", "4"), failed.keySet())
        assertEquals("notempty", failed.getJSONObject("1").getString("error"))
        assertEquals("outside", failed.getJSONObject("4").getString("error"))
        assertFalse(File(lux, "song.mp3").exists())
        assertFalse(File(lux, "Empty").exists())
        assertTrue(File(internal, "Private.txt").exists())
    }

    @Test fun anUnknownRequestIsSaidSo() {
        assertEquals("unknown", ask("format").getString("error"))
    }

    @Test fun goodbyeEndsIt() {
        WifiFrames.writeJson(toPhone, JSONObject().put("id", 0).put("op", "bye"))
        phone.join(2000)
        assertFalse(phone.isAlive)
        assertEquals(null, ended)
    }

    // ---- What a USB sync left about the computer ------------------------------------------------

    private val der = ByteArray(300) { (it * 7).toByte() }        // stands in for a certificate
    private val pem = WifiComputer.derToPem(der)
    private val fp = WifiComputer.sha256Hex(der)
    private val secret = ByteArray(32) { it.toByte() }
    private val secretText = java.util.Base64.getEncoder().encodeToString(secret)

    private fun computerFile(
        address: Any? = "192.168.1.20", port: Int = 50123, fingerprint: String = fp, certificate: String = pem,
        network: String = "192.168.1.0/24", key: String = secretText, version: Int = 2,
    ) = JSONObject().put("version", version).put("computer", "Lantern Valley PC").put("certificate", certificate)
        .put("fingerprint", fingerprint).put("address", address ?: JSONObject.NULL).put("port", port)
        .put("network", network).put("secret", key).toString()

    @Test fun theComputerAPairingLeft() {
        val c = WifiComputer.parse(computerFile())!!
        assertEquals(WifiComputer("Lantern Valley PC", fp, "192.168.1.20", 50123, "192.168.1.0/24", secret), c)
        assertEquals(c, WifiComputer.fromJson(c.toJson()))          // kept in the app's storage and read back
        assertArrayEquals(der, WifiComputer.pemToDer(pem))
        // Not on a network at that sync: paired, but nowhere to connect yet.
        assertEquals(null, WifiComputer.parse(computerFile(address = null))!!.address)
        val none = JSONObject(computerFile(address = null)).put("network", JSONObject.NULL).toString()
        val reasons = ArrayList<String>()
        val c2 = WifiComputer.parse(none) { reasons += it }!!
        assertEquals(null, c2.address)
        assertEquals("", c2.network)
        assertEquals(c2, WifiComputer.fromJson(c2.toJson()))
        assertTrue(reasons.isEmpty())
    }

    @Test fun anAddressThatCannotBeUsedPairsWithNone() {
        for (odd in listOf(
            computerFile(address = "8.8.8.8", network = "8.8.8.0/24"),  // not a local network
            computerFile(address = "198.18.0.5", network = "198.18.0.0/15"),   // a test range, not a home network
            computerFile(address = "computer.local"),             // no names, only addresses
            computerFile(address = "192.168.2.20"),               // not on the network it names
            computerFile(network = "192.168.1.0"),
            computerFile(network = "0.0.0.0/0"),                  // the whole internet
            computerFile(network = "172.0.0.0/8"),                // wider than the private range
        )) {
            val reasons = ArrayList<String>()
            val c = WifiComputer.parse(odd) { reasons += it }
            assertEquals(odd, null, c!!.address)
            assertEquals(odd, "", c.network)
            assertEquals(odd, 1, reasons.size)
        }
    }

    @Test fun pairingFilesThatAreRefused() {
        for (bad in listOf(
            computerFile(version = 1),
            computerFile(port = 70000),
            computerFile(fingerprint = "ab".repeat(32)),          // not this certificate's
            computerFile(certificate = "not a certificate"),
            computerFile(key = java.util.Base64.getEncoder().encodeToString(ByteArray(16))),
            computerFile(key = "not base64!"),
            "not json",
        )) assertEquals(bad, null, WifiComputer.parse(bad))
    }

    @Test fun networkRanges() {
        assertTrue(WifiComputer.inRange("10.1.2.3", "10.0.0.0/8"))
        assertTrue(WifiComputer.inRange("192.168.1.200", "192.168.1.0/24"))
        assertFalse(WifiComputer.inRange("192.168.2.1", "192.168.1.0/24"))
        assertTrue(WifiComputer.inRange("172.20.0.9", "172.16.0.0/12"))
        assertTrue(WifiComputer.isLocalRange("192.168.0.0/16") && WifiComputer.isLocalRange("169.254.0.0/16"))
        assertFalse(WifiComputer.isLocalRange("192.0.0.0/8"))
    }

    @Test fun theOpeningMessage() {
        // The same 56 bytes LuxTunes works out (checked with Python's hmac).
        val random = ByteArray(16) { (100 + it).toByte() }
        val bytes = WifiComputer.opening(secret, random, 1_796_000_000L)
        assertEquals(56, bytes.size)
        assertEquals(
            "6465666768696a6b6c6d6e6f70717273000000006b0cc900069a647d3635c5f3ce0f048885b7207b97cedfb68190c7a195229dc36ef55e06",
            bytes.joinToString("") { "%02x".format(it) },
        )
    }

    @Test fun onlyLocalNetworkAddresses() {
        for (host in listOf("10.0.0.5", "172.16.3.4", "172.31.255.1", "192.168.0.1", "169.254.10.10"))
            assertTrue(host, WifiComputer.isLocal(host))
        for (host in listOf("8.8.8.8", "172.32.0.1", "127.0.0.1", "0.0.0.0", "192.168.1", "192.168.1.256", "example.com", "1.2.3.4.5"))
            assertFalse(host, WifiComputer.isLocal(host))
    }

    // ---- A sync started on the phone ---------------------------------------------------------

    @Test fun aSyncStartedOnThePhone() {
        // A second phone, with a Host that answers like the person would.
        val asked = mutableListOf<String>()
        val a = PipedOutputStream(); val aIn = PipedInputStream(a, 1 shl 20)
        val b = PipedOutputStream(); val bIn = PipedInputStream(b, 1 shl 20)
        val out = DataOutputStream(a); val back = DataInputStream(bIn)
        val host = object : WifiPhone.Host {
            override fun progress(request: JSONObject) { asked += "progress:" + request.getString("text") }
            override fun choices(request: JSONObject): JSONObject =
                JSONObject().put("action", "sync").put("settings", request.getJSONObject("settings").put("sync_music", false))
            override fun ask(request: JSONObject): String { asked += "ask"; return "keep" }
            override fun done(request: JSONObject): Boolean { asked += "done:" + request.getInt("added"); return false }
        }
        val phone2 = WifiPhone(mapOf("Internal shared storage" to internal), aIn, b, host)
        val t = Thread { try { phone2.serve() } catch (e: Throwable) { } finally { b.close() } }.apply { isDaemon = true; start() }

        WifiFrames.writeJson(out, JSONObject().put("id", 1).put("op", "choices").put("settings", JSONObject().put("sync_music", true)))
        val chosen = WifiFrames.readJson(back)
        assertEquals("sync", chosen.getString("action"))
        assertFalse(chosen.getJSONObject("settings").getBoolean("sync_music"))

        WifiFrames.writeJson(out, JSONObject().put("id", 2).put("op", "progress").put("text", "Copying 1 of 2 songs").put("done", 1).put("total", 2))
        val going = WifiFrames.readJson(back)
        assertTrue(going.getBoolean("ok") && !going.has("cancel"))
        WifiFrames.writeJson(out, JSONObject().put("id", 3).put("op", "ask").put("default", "keep")
            .put("choices", JSONArray().put(JSONArray(listOf("keep", "Keep", "normal")))))
        assertEquals("keep", WifiFrames.readJson(back).getString("choice"))
        // Cancel Sync: the next "progress" is answered with "cancel"; other requests as usual.
        phone2.cancelling = true
        WifiFrames.writeJson(out, JSONObject().put("id", 4).put("op", "info").put("path", path("LuxTunes")))
        assertTrue(WifiFrames.readJson(back).getBoolean("ok"))
        WifiFrames.writeJson(out, JSONObject().put("id", 5).put("op", "progress").put("text", "Copying 2 of 2 songs"))
        assertTrue(WifiFrames.readJson(back).getBoolean("cancel"))
        WifiFrames.writeJson(out, JSONObject().put("id", 6).put("op", "done").put("added", 2).put("removed", 0))
        assertTrue(WifiFrames.readJson(back).getBoolean("ok"))
        WifiFrames.writeJson(out, JSONObject().put("id", 0).put("op", "bye"))
        t.join(2000)
        assertEquals(listOf("progress:Copying 1 of 2 songs", "ask", "progress:Copying 2 of 2 songs", "done:2"), asked)
    }
}
