package io.github.metricambient.luxtunes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SponsorFinderTest {
    /** Made-up audio: filtered noise from a seed, `seconds` long at 8000 Hz. */
    private fun noise(seed: Int, seconds: Int): FloatArray {
        val r = Random(seed)
        var a = 0f
        var b = 0f
        return FloatArray(seconds * SponsorFinder.RATE) {
            a = 0.7f * a + r.nextFloat() - 0.5f
            b = 0.5f * b + a
            b
        }
    }

    private fun prints(vararg parts: FloatArray): IntArray {
        val f = SponsorFinder.Fingerprinter()
        for (p in parts) f.add(p)
        return f.result()
    }

    @Test
    fun aChapterTitledAsAnAdIsASegment() {
        val chapters = listOf(
            SponsorFinder.Chapter(0, 60_000, "Intro"),
            SponsorFinder.Chapter(60_000, 90_000, "A word from our sponsors"),
            SponsorFinder.Chapter(90_000, 120_000, "Adam's road trip"),
            SponsorFinder.Chapter(120_000, 150_000, "Ad break"),
        )
        assertEquals(
            listOf(SkipSegment(60_000, 90_000, "chapter"), SkipSegment(120_000, 150_000, "chapter")),
            SponsorFinder.chapterSegments(chapters),
        )
    }

    @Test
    fun oneFingerprintEvery16Ms() {
        val p = prints(noise(1, 10))
        assertEquals((10 * 8000 - SponsorFinder.FRAME) / SponsorFinder.HOP, p.size)
    }

    @Test
    fun anAdSharedWithOtherShowsIsFoundAndTheThemeIsNot() {
        val ad = noise(99, 30)
        val theme = noise(7, 15)
        val episodes = (0 until 4).map { k ->
            SponsorFinder.Episode("E$k", "Example Show", prints(theme, noise(k, 160 + k), ad, noise(100 + k, 170)))
        }
        val index = SponsorFinder.Index(episodes)
        for (k in episodes.indices) {
            val found = SponsorFinder.join(SponsorFinder.repeatSegments(k, episodes, index)!!)
            assertEquals(1, found.size)
            val adStart = (175 + k) * 1000L
            assertTrue(found[0].startMs in adStart - 2000..adStart + 2000)
            assertTrue(found[0].endMs in adStart + 28_000..adStart + 32_000)
        }
    }

    @Test
    fun anAdReadStraightAfterTheThemeIsSkippedAndTheThemePlays() {
        val theme = noise(7, 15)
        val read = noise(55, 30)              // heard in two of the five episodes
        val episodes = (0 until 5).map { k ->
            val parts = if (k < 2) arrayOf(theme, read, noise(k, 300)) else arrayOf(theme, noise(k, 330))
            SponsorFinder.Episode("E$k", "Example Show", prints(*parts), 345_000)
        }
        val index = SponsorFinder.Index(episodes)
        for (k in 0 until 2) {
            val found = SponsorFinder.join(SponsorFinder.repeatSegments(k, episodes, index)!!)
            assertEquals(1, found.size)
            assertTrue(found[0].startMs in 13_000L..17_000L)
            assertTrue(found[0].endMs in 43_000L..47_000L)
        }
        for (k in 2 until 5) assertEquals(emptyList<SkipSegment>(), SponsorFinder.repeatSegments(k, episodes, index))
    }

    @Test
    fun closeSegmentsAreJoined() {
        val joined = SponsorFinder.join(listOf(
            SkipSegment(10_000, 20_000, "repeat"), SkipSegment(21_000, 30_000, "chapter"), SkipSegment(40_000, 50_000, "repeat"),
        ))
        assertEquals(listOf(SkipSegment(10_000, 30_000, "chapter"), SkipSegment(40_000, 50_000, "repeat")), joined)
    }
}
