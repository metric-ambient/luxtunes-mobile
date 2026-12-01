package io.github.metricambient.luxtunes.data

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reading a podcast's feed (RSS, sometimes Atom), as LuxTunes does (core/podcasts.py).
 * No Android code here, so it is unit-tested. Nothing here goes online.
 *
 * Safety: only https:// addresses; a feed that declares a DOCTYPE or ENTITY is refused
 * (podcast feeds never need one, and XML attacks rely on them); a web page is refused;
 * only audio and video episodes (AUDIO_TYPES) are listed; all text is plain text.
 */
object PodcastFeed {
    const val MAX_FEED = 16L * 1024 * 1024
    const val MAX_EPISODE = 4L * 1024 * 1024 * 1024
    const val MAX_IMAGE = 8L * 1024 * 1024

    private const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    private const val ATOM = "http://www.w3.org/2005/Atom"
    private const val MEDIA = "http://search.yahoo.com/mrss/"
    private const val CONTENT = "http://purl.org/rss/1.0/modules/content/"

    /** LuxTunes' list: an episode's type and the file extension it gets. */
    val AUDIO_TYPES = mapOf(
        "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mp4" to "m4a",
        "audio/x-m4a" to "m4a", "audio/aac" to "aac", "audio/m4b" to "m4b",
        "audio/x-m4b" to "m4b", "audio/ogg" to "ogg", "audio/opus" to "opus",
        "audio/flac" to "flac", "audio/wav" to "wav", "audio/x-wav" to "wav",
        "video/mp4" to "mp4", "video/x-m4v" to "m4v", "video/quicktime" to "mov",
    )
    val EXTENSIONS = AUDIO_TYPES.values.toSet()

    /** The address is not a feed the app can read; the message is shown as it is. */
    class FeedError(message: String) : Exception(message)

    data class Episode(
        val guid: String,
        val title: String,
        val url: String,
        val published: String? = null,     // ISO 8601, UTC ("2026-02-03T10:00:00Z")
        val description: String = "",
        val size: Long? = null,
        val duration: Long? = null,        // ms
        val kind: String = "",             // the enclosure's type, such as audio/mpeg
    )

    data class Feed(
        val url: String,
        val title: String,
        val author: String = "",
        val description: String = "",
        val imageUrl: String = "",
        val episodes: List<Episode> = emptyList(),   // newest first
    )

    // ---- Addresses ----------------------------------------------------------------------

    /** An https:// address with a host name. */
    fun secure(url: String): Boolean = try {
        val u = URI(url)
        u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrEmpty()
    } catch (e: Exception) {
        false
    }

    /**
     * What was typed or pasted, as a feed address: podcast apps' "feed://" and
     * "pcast://" links become https://. An http:// address is refused, as is anything
     * that is not a web address.
     */
    fun normalizeUrl(typed: String): String {
        var text = typed.trim()
        for (prefix in listOf("feed://", "pcast://", "itpc://", "podcast://")) {
            if (text.startsWith(prefix, ignoreCase = true)) text = "https://" + text.substring(prefix.length)
        }
        if (text.startsWith("feed:https://", ignoreCase = true)) text = text.substring(5)
        if ("://" !in text && "." in text.substringBefore('/')) text = "https://$text"
        if (text.startsWith("http://", ignoreCase = true)) {
            throw FeedError("LuxTunes only uses secure (https://) addresses. Most podcasts have one: try the same address starting with https://.")
        }
        if (!secure(text)) throw FeedError("That is not a web address.")
        return text
    }

    /**
     * An episode's address as the app downloads it: https:// as it is, and an http://
     * one tried as https:// (most podcast hosts have both). Null for anything else.
     */
    fun episodeUrl(url: String): String? = when {
        secure(url) -> url
        url.startsWith("http://", ignoreCase = true) -> ("https://" + url.substring(7)).takeIf { secure(it) }
        else -> null
    }

    /** The file extension for an episode: from its address if it is a known one, else from its type, else mp3. */
    fun extensionFor(url: String, kind: String): String {
        val path = try { URI(url).path.orEmpty() } catch (e: Exception) { "" }
        val suffix = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (suffix in EXTENSIONS) return suffix
        return AUDIO_TYPES[kind.lowercase()] ?: "mp3"
    }

    /** Audio or video: a type on LuxTunes' list, or no useful type and a known extension. */
    fun playable(url: String, kind: String): Boolean {
        val k = kind.lowercase().substringBefore(';').trim()
        if (k in AUDIO_TYPES) return true
        if (k.isNotEmpty() && k != "application/octet-stream" && k != "binary/octet-stream") return false
        val path = try { URI(url).path.orEmpty() } catch (e: Exception) { "" }
        return path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in EXTENSIONS
    }

    // ---- Reading a feed -----------------------------------------------------------------

    /** Read an RSS or Atom podcast feed. Throws FeedError. */
    fun parse(data: ByteArray, url: String): Feed {
        val head = String(data, 0, minOf(data.size, 4096), Charsets.ISO_8859_1).lowercase()
        val start = String(data, 0, minOf(data.size, 65536), Charsets.ISO_8859_1).lowercase()
        // A web page first (they start with <!DOCTYPE html>), so it is named as such.
        if ("<html" in head) {
            throw FeedError("That address is a web page, not a podcast feed. Look for an RSS link on the podcast's website.")
        }
        if ("<!doctype" in head || "<!entity" in start) {
            throw FeedError("That feed declares a DOCTYPE, which podcast feeds do not need, so LuxTunes does not read it, to be safe.")
        }
        val root = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isValidating = false
            factory.isExpandEntityReferences = false
            // Each may be unknown to the phone's parser; DOCTYPEs are refused above anyway.
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { factory.isXIncludeAware = false }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
            builder.parse(ByteArrayInputStream(data)).documentElement
        } catch (e: Exception) {
            throw FeedError("That address is not a podcast feed (it could not be read).")
        }
        if (root.localNameOrTag() == "feed" && root.namespaceURI == ATOM) return parseAtom(root, url)
        val channel = root.children().firstOrNull { it.localNameOrTag() == "channel" && it.namespaceURI.isNullOrEmpty() }
            ?: throw FeedError("That address is not a podcast feed.")
        val itunesImage = channel.child(ITUNES, "image")?.getAttribute("href").orEmpty()
        val plainImage = channel.child(null, "image")?.let { text(it, null to "url") }.orEmpty()
        val episodes = ArrayList<Episode>()
        for (item in channel.children().filter { it.localNameOrTag() == "item" && it.namespaceURI.isNullOrEmpty() }) {
            val enclosure = item.child(null, "enclosure") ?: item.child(MEDIA, "content") ?: continue
            val href = enclosure.getAttribute("url").trim()
            if (href.isEmpty()) continue
            val address = resolve(url, href) ?: continue
            val kind = enclosure.getAttribute("type").trim().lowercase()
            if (!playable(address, kind)) continue
            episodes += Episode(
                guid = text(item, null to "guid").ifEmpty { address },
                title = text(item, null to "title", ITUNES to "title").ifEmpty { "Untitled Episode" },
                url = address,
                published = whenIso(text(item, null to "pubDate")),
                description = plainText(text(item, ITUNES to "summary", null to "description", CONTENT to "encoded")),
                size = number(enclosure.getAttribute("length").ifEmpty { enclosure.getAttribute("fileSize") }),
                duration = durationMs(text(item, ITUNES to "duration")),
                kind = kind,
            )
        }
        return Feed(
            url = url,
            title = text(channel, null to "title").ifEmpty { "Untitled Podcast" },
            author = text(channel, ITUNES to "author", null to "managingEditor"),
            description = plainText(text(channel, ITUNES to "summary", null to "description")),
            imageUrl = itunesImage.ifEmpty { plainImage },
            episodes = newestFirst(episodes),
        )
    }

    private fun parseAtom(root: Element, url: String): Feed {
        val episodes = ArrayList<Episode>()
        for (entry in root.children().filter { it.localNameOrTag() == "entry" && it.namespaceURI == ATOM }) {
            val enclosure = entry.children().firstOrNull {
                it.localNameOrTag() == "link" && it.namespaceURI == ATOM && it.getAttribute("rel") == "enclosure" &&
                    it.getAttribute("href").isNotBlank()
            } ?: continue
            val address = resolve(url, enclosure.getAttribute("href").trim()) ?: continue
            val kind = enclosure.getAttribute("type").trim().lowercase()
            if (!playable(address, kind)) continue
            episodes += Episode(
                guid = text(entry, ATOM to "id").ifEmpty { address },
                title = text(entry, ATOM to "title").ifEmpty { "Untitled Episode" },
                url = address,
                published = whenIso(text(entry, ATOM to "published", ATOM to "updated")),
                description = plainText(text(entry, ATOM to "summary", ATOM to "content")),
                size = number(enclosure.getAttribute("length")),
                kind = kind,
            )
        }
        return Feed(
            url = url,
            title = text(root, ATOM to "title").ifEmpty { "Untitled Podcast" },
            author = root.child(ATOM, "author")?.let { text(it, ATOM to "name") }.orEmpty(),
            description = plainText(text(root, ATOM to "subtitle")),
            imageUrl = text(root, ATOM to "logo", ATOM to "icon"),
            episodes = newestFirst(episodes),
        )
    }

    /** Newest first; episodes without a date last, in the feed's order. */
    private fun newestFirst(list: List<Episode>): List<Episode> =
        list.sortedByDescending { it.published.orEmpty() }

    private fun resolve(base: String, href: String): String? = try {
        URI(base).resolve(URI(href.replace(" ", "%20"))).toString()
    } catch (e: Exception) {
        null
    }

    // ---- Small readers ------------------------------------------------------------------

    private fun Element.localNameOrTag(): String = localName ?: tagName.substringAfter(':')

    private fun Element.children(): List<Element> {
        val out = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let { out += it }
        return out
    }

    /** The first child with this name, in this namespace (null: none). */
    private fun Element.child(ns: String?, name: String): Element? =
        children().firstOrNull { it.localNameOrTag() == name && (it.namespaceURI ?: "") == (ns ?: "") }

    /** The first of these children that has text, trimmed ("" if none). */
    private fun text(parent: Element, vararg names: Pair<String?, String>): String {
        for ((ns, name) in names) {
            val t = parent.child(ns, name)?.textContent?.trim()
            if (!t.isNullOrEmpty()) return t
        }
        return ""
    }

    private fun number(text: String?): Long? = text?.trim()?.toLongOrNull()?.takeIf { it > 0 }

    /** itunes:duration ("1:02:03", "62:03", or seconds) in ms; null if it cannot be read. */
    fun durationMs(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        var seconds = 0.0
        for (part in t.split(':')) {
            val n = part.trim().toDoubleOrNull() ?: return null
            seconds = seconds * 60 + n
        }
        return if (seconds > 0 && seconds < 100 * 3600) (seconds * 1000).toLong() else null
    }

    private val ZONES = mapOf(
        "GMT" to "+0000", "UT" to "+0000", "UTC" to "+0000", "Z" to "+0000",
        "EST" to "-0500", "EDT" to "-0400", "CST" to "-0600", "CDT" to "-0500",
        "MST" to "-0700", "MDT" to "-0600", "PST" to "-0800", "PDT" to "-0700",
    )
    private val RSS_DATES = listOf("d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm Z")
        .map { DateTimeFormatter.ofPattern(it, Locale.US) }
    private val ISO_OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)

    /** An RSS date ("Tue, 03 Feb 2026 10:00:00 GMT") or ISO date, as ISO UTC; null if it cannot be read. */
    fun whenIso(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        // RSS: drop the weekday, and spell the zone as an offset.
        var rss = t.substringAfter(',').trim().replace(Regex("\\s+"), " ")
        val last = rss.substringAfterLast(' ')
        ZONES[last.uppercase()]?.let { rss = rss.dropLast(last.length) + it }
        rss = rss.split(' ').mapIndexed { i, p -> if (i == 1) p.lowercase().replaceFirstChar { it.uppercase() } else p }.joinToString(" ")
        for (f in RSS_DATES) {
            try {
                return ZonedDateTime.parse(rss, f).withZoneSameInstant(ZoneOffset.UTC).format(ISO_OUT)
            } catch (e: Exception) { }
        }
        try { return OffsetDateTime.parse(t).atZoneSameInstant(ZoneOffset.UTC).format(ISO_OUT) } catch (e: Exception) { }
        try { return LocalDateTime.parse(t).atOffset(ZoneOffset.UTC).format(ISO_OUT) } catch (e: Exception) { }
        try { return LocalDate.parse(t.take(10)).atStartOfDay().atOffset(ZoneOffset.UTC).format(ISO_OUT) } catch (e: Exception) { }
        return null
    }

    /** A description as plain text (feeds often hold HTML): no tags, links, or pictures. */
    fun plainText(html: String): String {
        var t = html.replace(Regex("<\\s*(br|/p|/div|/li)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
        t = t.replace(Regex("<[^>]+>"), "")
        t = unescape(t)
        t = t.lines().joinToString("\n") { it.trim() }
        return t.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "#39" to "'", "hellip" to "…", "mdash" to "—", "ndash" to "–", "rsquo" to "’", "lsquo" to "‘",
        "rdquo" to "”", "ldquo" to "“")

    private fun unescape(text: String): String = Regex("&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(text) { m ->
        val name = m.groupValues[1]
        NAMED[name] ?: when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)
            name.startsWith("#") -> name.substring(1).toIntOrNull()
            else -> null
        }?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
    }
}
