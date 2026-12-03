package io.github.metricambient.luxtunes.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Reading podcast feeds (made-up feeds and names only). */
class PodcastFeedTest {
    private val feedXml = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
<channel>
  <title>Example Radio Hour</title>
  <itunes:author>Example Media</itunes:author>
  <description><![CDATA[<p>Stories &amp; songs.</p>]]></description>
  <itunes:image href="https://example.com/cover.jpg"/>
  <item>
    <title>Episode 11</title>
    <guid>episode-11</guid>
    <pubDate>Tue, 03 Feb 2026 10:00:00 GMT</pubDate>
    <enclosure url="https://cdn.example.com/ep11.mp3" length="1234567" type="audio/mpeg"/>
    <itunes:duration>1:02:03</itunes:duration>
  </item>
  <item>
    <title>Episode 12</title>
    <guid>episode-12</guid>
    <pubDate>Tue, 10 Feb 2026 10:00:00 -0500</pubDate>
    <enclosure url="media/ep12.m4a" type="audio/x-m4a"/>
    <itunes:summary>Line one&lt;br&gt;Line two</itunes:summary>
  </item>
  <item>
    <title>Show notes</title>
    <guid>notes</guid>
    <enclosure url="https://example.com/notes.pdf" type="application/pdf"/>
  </item>
</channel>
</rss>"""

    @Test
    fun readsAnRssFeed() {
        val feed = PodcastFeed.parse(feedXml.toByteArray(), "https://example.com/feed.xml")
        assertEquals("Example Radio Hour", feed.title)
        assertEquals("Example Media", feed.author)
        assertEquals("Stories & songs.", feed.description)
        assertEquals("https://example.com/cover.jpg", feed.imageUrl)
        // Only audio and video; newest first.
        assertEquals(listOf("episode-12", "episode-11"), feed.episodes.map { it.guid })
        val newest = feed.episodes[0]
        assertEquals("https://example.com/media/ep12.m4a", newest.url)
        assertEquals("2026-02-10T15:00:00Z", newest.published)
        assertEquals("Line one\nLine two", newest.description)
        val older = feed.episodes[1]
        assertEquals("2026-02-03T10:00:00Z", older.published)
        assertEquals(3_723_000L, older.duration)
        assertEquals(1_234_567L, older.size)
        assertEquals("audio/mpeg", older.kind)
    }

    @Test
    fun refusesDoctypesAndWebPages() {
        try {
            PodcastFeed.parse("""<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY x "y">]><rss><channel/></rss>""".toByteArray(), "https://example.com/f")
            fail("a DOCTYPE was read")
        } catch (e: PodcastFeed.FeedError) {
            assertTrue(e.message!!.contains("DOCTYPE"))
        }
        try {
            PodcastFeed.parse("<!DOCTYPE html><html><body>Hello</body></html>".toByteArray(), "https://example.com/")
            fail("a web page was read")
        } catch (e: PodcastFeed.FeedError) {
            assertTrue(e.message!!.contains("web page"))
        }
        try {
            PodcastFeed.parse("<rss><nothing/></rss>".toByteArray(), "https://example.com/f")
            fail("a feed without a channel was read")
        } catch (e: PodcastFeed.FeedError) {
            assertTrue(e.message!!.contains("not a podcast feed"))
        }
    }

    @Test
    fun addresses() {
        assertEquals("https://example.com/feed.xml", PodcastFeed.normalizeUrl(" feed://example.com/feed.xml "))
        assertEquals("https://example.com/feed.xml", PodcastFeed.normalizeUrl("example.com/feed.xml"))
        assertEquals("https://example.com/feed.xml", PodcastFeed.normalizeUrl("https://example.com/feed.xml"))
        for (bad in listOf("http://example.com/feed.xml", "not an address", "ftp://example.com/feed")) {
            try {
                PodcastFeed.normalizeUrl(bad)
                fail("$bad was taken")
            } catch (e: PodcastFeed.FeedError) {
            }
        }
        assertEquals("https://cdn.example.com/a.mp3", PodcastFeed.episodeUrl("http://cdn.example.com/a.mp3"))
        assertEquals("https://cdn.example.com/a.mp3", PodcastFeed.episodeUrl("https://cdn.example.com/a.mp3"))
        assertNull(PodcastFeed.episodeUrl("ftp://cdn.example.com/a.mp3"))
    }

    @Test
    fun extensionsAndTypes() {
        assertEquals("mp3", PodcastFeed.extensionFor("https://example.com/a/b.MP3?x=1", ""))
        assertEquals("m4a", PodcastFeed.extensionFor("https://example.com/play?id=3", "audio/x-m4a"))
        assertEquals("mp3", PodcastFeed.extensionFor("https://example.com/play", ""))
        assertTrue(PodcastFeed.playable("https://example.com/play", "audio/mpeg"))
        assertTrue(PodcastFeed.playable("https://example.com/a.ogg", "application/octet-stream"))
        assertFalse(PodcastFeed.playable("https://example.com/a.pdf", "application/pdf"))
        assertFalse(PodcastFeed.playable("https://example.com/a.mp3", "text/html"))
    }

    @Test
    fun datesLengthsAndText() {
        assertEquals("2026-02-03T10:00:00Z", PodcastFeed.whenIso("Tue, 3 Feb 2026 10:00:00 GMT"))
        assertEquals("2026-02-03T15:00:00Z", PodcastFeed.whenIso("Tue, 03 Feb 2026 10:00 EST"))
        assertEquals("2026-02-03T10:00:00Z", PodcastFeed.whenIso("2026-02-03T10:00:00Z"))
        assertEquals("2026-02-03T00:00:00Z", PodcastFeed.whenIso("2026-02-03"))
        assertNull(PodcastFeed.whenIso("someday"))
        assertEquals(3_723_000L, PodcastFeed.durationMs("62:03"))
        assertEquals(45_000L, PodcastFeed.durationMs("45"))
        assertNull(PodcastFeed.durationMs("abc"))
        assertNull(PodcastFeed.durationMs("0"))
        assertEquals("One\nTwo & three", PodcastFeed.plainText("<p>One</p><p>Two &amp; three</p>"))
        assertEquals("A link and a picture.", PodcastFeed.plainText("A <a href=\"https://example.com\">link</a> and a picture.<img src=\"x.png\">"))
    }

    @Test
    fun episodesAndSubscriptionsGoToLuxTunes() {
        val entry = JSONObject(ChangesJson.addedTrackEntry(mapOf(
            "id" to "1A2B3C4D5E6F7081",
            "path" to "LuxTunes Media/Podcasts/Example Radio Hour/Episode 12.mp3",
            "media_kind" to "podcast",
            "name" to "Episode 12",
            "album" to "Example Radio Hour",
            "release_date" to "2026-02-10T15:00:00Z",
            "podcast_feed" to "https://example.com/feed.xml",
            "podcast_guid" to "episode-12",
            "state" to 0L,
        )))
        assertEquals("podcast", entry.getString("media_kind"))
        assertEquals("https://example.com/feed.xml", entry.getJSONObject("podcast").getString("feed"))
        assertEquals("episode-12", entry.getJSONObject("podcast").getString("guid"))
        assertEquals("2026-02-10T15:00:00Z", entry.getString("release_date"))
        assertFalse(entry.has("podcast_feed"))
        assertFalse(entry.has("state"))

        val text = ChangesJson.build(
            emptyList(), "ABCDEF0123456789", emptyList(),
            podcastSubscriptions = listOf(
                ChangesJson.subscriptionEntry("https://example.com/feed.xml", "subscribe", "Example Radio Hour"),
                ChangesJson.subscriptionEntry("https://example.org/other.xml", "unsubscribe", "Other"),
            ),
        )
        val subs = JSONObject(text).getJSONArray("podcast_subscriptions")
        assertEquals(2, subs.length())
        assertEquals("subscribe", subs.getJSONObject(0).getString("action"))
        assertEquals("Example Radio Hour", subs.getJSONObject(0).getString("title"))
        assertEquals("https://example.org/other.xml", subs.getJSONObject(1).getString("url"))
        assertFalse(subs.getJSONObject(1).has("title"))
        // Nothing to send: no list at all.
        assertFalse(ChangesJson.build(emptyList(), null, emptyList()).contains("podcast_subscriptions"))
    }

    @Test
    fun placesAndPodcastSettingsGoToLuxTunes() {
        val played = PendingEntry("00000000000000AA").played(1_700_000_000_000)
        val text = ChangesJson.build(
            listOf(played), "ABCDEF0123456789", emptyList(),
            positions = mapOf("00000000000000AA" to 0L, "00000000000000BB" to 240_000L),
            podcastSettings = ChangesJson.podcastSettingsEntry(30, null),
        )
        val json = JSONObject(text)
        val tracks = json.getJSONArray("tracks")
        assertEquals(2, tracks.length())
        assertEquals(1, tracks.getJSONObject(0).getInt("plays"))
        assertEquals(0L, tracks.getJSONObject(0).getLong("position"))
        assertEquals("00000000000000BB", tracks.getJSONObject(1).getString("id"))
        assertEquals(240_000L, tracks.getJSONObject(1).getLong("position"))
        assertFalse(tracks.getJSONObject(1).has("plays"))
        val settings = json.getJSONObject("podcast_settings")
        assertEquals(30, settings.getInt("remove_unplayed_days"))
        assertTrue(settings.isNull("remove_played_days"))
        // A place LuxTunes left in the file has not arrived yet.
        val left = Remainder.parse("""{"tracks": [{"id": "00000000000000bb", "position": 240000}]}""")!!
        assertTrue("00000000000000BB" in left.positions)
    }

    @Test
    fun refreshTakesOnlyEpisodesNewerThanTheNewestKnown() {
        fun ep(guid: String, date: String?) = PodcastFeed.Episode(guid, "Episode $guid", "https://example.com/$guid.mp3", date)
        val feed = listOf(ep("13", "2026-03-01T10:00:00Z"), ep("12", "2026-02-20T10:00:00Z"),
            ep("11", "2026-02-10T10:00:00Z"), ep("old", "2025-01-01T10:00:00Z"), ep("nodate", null))
        // Known up to episode 11: only 13 and 12 are new (never the old one LuxTunes did not list).
        val got = Podcasts.newEpisodes(feed, setOf("11"), "2026-02-10T10:00:00Z")
        assertEquals(listOf("13", "12"), got.map { it.guid })
        // Nothing known about the podcast: nothing is downloaded, only listed.
        assertTrue(Podcasts.newEpisodes(feed, emptySet(), null).isEmpty())
    }
}
