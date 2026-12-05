package io.github.metricambient.luxtunes.data

import io.github.metricambient.luxtunes.Device
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL
import java.nio.file.Files

class HardeningTest {
    @Test
    fun libraryPathsStayInsideTheLuxTunesFolder() {
        val root = Files.createTempDirectory("lux").toFile()
        val folder = File(root, "LuxTunes").apply { mkdirs() }
        File(root, "secret.jpg").writeText("not music")
        val song = "LuxTunes Media/Music/A/B/01 Song.mp3"
        assertEquals(File(folder, song), LuxFolder.inside(folder, song))
        assertEquals(File(folder, song).canonicalFile, LuxFolder.insideStrict(folder, song))
        assertNull(LuxFolder.inside(folder, "../secret.jpg"))
        assertNull(LuxFolder.inside(folder, "LuxTunes Media/../../secret.jpg"))
        assertNull(LuxFolder.inside(folder, File(root, "secret.jpg").path))
        assertNull(LuxFolder.inside(folder, ""))
        assertNull(LuxFolder.inside(folder, null))
        assertNull(LuxFolder.insideStrict(folder, "../secret.jpg"))
        Files.createSymbolicLink(File(folder, "out").toPath(), root.toPath())
        assertNull(LuxFolder.insideStrict(folder, "out/secret.jpg"))     // a link can't lead out when deleting
        root.deleteRecursively()
    }

    @Test
    fun updatesOnlyComeFromGitHubOverHttps() {
        assertTrue(Updater.allowed(URL("https://api.github.com/repos/x/releases/latest")))
        assertTrue(Updater.allowed(URL("https://github.com/x/releases/download/v1/a.apk")))
        assertTrue(Updater.allowed(URL("https://release-assets.githubusercontent.com/x")))
        assertFalse(Updater.allowed(URL("http://github.com/x")))
        assertFalse(Updater.allowed(URL("https://github.com.example.com/x")))
        assertFalse(Updater.allowed(URL("https://evilgithub.com/x")))
    }

    @Test
    fun updatesCompareTheReleaseTag() {
        assertTrue(Updater.isNewer("v0.9.8", "0.9.7"))
        assertTrue(Updater.isNewer("v0.9.10", "0.9.9"))
        assertTrue(Updater.isNewer("v1.0", "0.9.9"))
        assertFalse(Updater.isNewer("v0.9.7", "0.9.7"))
        assertFalse(Updater.isNewer("v0.9.7.0", "0.9.7"))
        assertFalse(Updater.isNewer("v0.9.6", "0.9.7"))
        assertTrue(Updater.isNewer("v0.9.8", "dev"))         // a test build is offered the release
        assertFalse(Updater.isNewer("nightly", "0.9.7"))
        // Each app takes only its own file from a release.
        assertEquals(if (Device.IS_TV) "LuxTunes-TV.apk" else "LuxTunes-Mobile.apk", Updater.APK_NAME)
    }
}
