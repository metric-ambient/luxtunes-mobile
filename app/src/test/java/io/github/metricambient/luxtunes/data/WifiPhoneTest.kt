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
 * Wi-Fi sync, the phone's side (WifiPhone, WifiLink), with this test playing LuxTunes on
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

    // ---- The code LuxTunes shows ----------------------------------------------------------

    private val fp = "ab".repeat(32)

    @Test fun aCodeFromTheComputer() {
        val link = WifiLink.parse("luxtunes://wifi-sync?v=1&host=192.168.1.20&port=50123&fp=$fp&token=Abc_def-1234567890")
        assertEquals(WifiLink("192.168.1.20", 50123, fp, "Abc_def-1234567890"), link)
    }

    @Test fun onlyLocalNetworkAddresses() {
        for (host in listOf("10.0.0.5", "172.16.3.4", "172.31.255.1", "192.168.0.1", "169.254.10.10"))
            assertTrue(host, WifiLink.isLocal(host))
        for (host in listOf("8.8.8.8", "172.32.0.1", "127.0.0.1", "0.0.0.0", "192.168.1", "192.168.1.256", "example.com", "1.2.3.4.5"))
            assertFalse(host, WifiLink.isLocal(host))
    }

    @Test fun codesThatAreRefused() {
        val good = "luxtunes://wifi-sync?v=1&host=192.168.1.20&port=50123&fp=$fp&token=Abc_def-1234567890"
        for (bad in listOf(
            good.replace("v=1", "v=2"),
            good.replace("192.168.1.20", "8.8.8.8"),
            good.replace("192.168.1.20", "computer.local"),
            good.replace("port=50123", "port=70000"),
            good.replace("fp=$fp", "fp=1234"),
            good.replace("token=Abc_def-1234567890", "token="),
            good.replace("wifi-sync", "other"),
            "https://example.com/?v=1",
        )) {
            try {
                WifiLink.parse(bad)
                throw AssertionError("accepted $bad")
            } catch (e: WifiLink.Companion.Problem) {
                // refused, as it should be
            }
        }
    }
}
