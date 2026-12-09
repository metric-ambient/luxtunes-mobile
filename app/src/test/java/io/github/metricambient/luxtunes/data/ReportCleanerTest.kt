package io.github.metricambient.luxtunes.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportCleanerTest {
    private val cleaner = ReportCleaner(
        names = listOf("Harbor Lights", "Lümen", "Lantern Valley", "Example Show"),
        words = mapOf("Example Library" to "<library>", "Example PC" to "<computer>", "Pixel Test" to "<device>"),
        luxFolder = "/storage/emulated/0/LuxTunes",
    )

    @Test
    fun namesInQuotesGo() {
        assertEquals("Playing “<name>” by “<name>”", cleaner.clean("Playing “Harbor Lights” by “Lümen”"))
        assertEquals("could not read \"<name>.mp3\"", cleaner.clean("could not read \"Harbor Lights.mp3\""))
        assertEquals("the “Intro” chapter", cleaner.clean("the “Intro” chapter"))
    }

    @Test
    fun pathsGo() {
        assertEquals("couldn't delete <LuxTunes folder>/….mp3",
            cleaner.clean("couldn't delete /storage/emulated/0/LuxTunes/Music/Lümen/Lantern Valley/01 Harbor Lights.mp3"))
        assertEquals("no cover for <storage>/Podcasts/<name>",
            cleaner.clean("no cover for /storage/emulated/0/Podcasts/Example Show"))
        assertEquals("copied <card>/Music/<name>.m4a", cleaner.clean("copied /storage/1A2B-3C4D/Music/Harbor Lights.m4a"))
    }

    @Test
    fun devicesAndAddressesGo() {
        assertEquals("Connected to <computer> (<library>) from <device>",
            cleaner.clean("Connected to Example PC (Example Library) from Pixel Test"))
        assertEquals("<network address>:8443 and 127.0.0.1", cleaner.clean("192.168.1.20:8443 and 127.0.0.1"))
        assertEquals("network <network address>/24", cleaner.clean("network 192.0.2.0/24"))
        assertEquals("from <e-mail>", cleaner.clean("from someone@example.com"))
        assertEquals("at <network address> now", cleaner.clean("at fe80::1c2d:3e4f now"))
        assertEquals("feed <web address> failed", cleaner.clean("feed https://feeds.example.com/show.xml failed"))
        assertEquals("Unable to resolve host \"<web address>\"", cleaner.clean("Unable to resolve host \"feeds.example.com\""))
        assertEquals("from https://github.com/example/app/releases", cleaner.clean("from https://github.com/example/app/releases"))
    }

    @Test
    fun usefulDetailsStay() {
        val line = "2026-12-09 12:34:56 W Repository: refresh failed: java.io.IOException: EIO (12 MB, version 0.9.12, Android 14)"
        assertEquals(line, cleaner.clean(line))
    }
}
