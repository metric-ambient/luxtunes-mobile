package io.github.metricambient.luxtunes.data

/**
 * Takes personal details out of log text before it is shown or sent (Report a Problem):
 * library names in quotes or in paths, the LuxTunes folder, storage paths, the names of the
 * library, the computer, and devices, e-mail addresses, web and network addresses. Times, steps,
 * errors, file kinds, and sizes stay. No Android code here, so it can be tested.
 *
 * @param names song, artist, album, show, composer, playlist, podcast, and episode names
 * @param words other details and what each becomes ("<library>", "<computer>", "<device>")
 * @param luxFolder the LuxTunes folder's path on this device, if known
 */
class ReportCleaner(
    names: Collection<String>,
    words: Map<String, String> = emptyMap(),
    private val luxFolder: String? = null,
) {
    private val names: Set<String> = names.mapNotNullTo(HashSet()) { n -> n.trim().lowercase().takeIf { it.isNotEmpty() } }

    /** Longest first, so a name that contains another is replaced whole. */
    private val words: List<Pair<Regex, String>> = words
        .filterKeys { it.trim().length >= 2 }
        .entries.sortedByDescending { it.key.length }
        .map { (word, becomes) ->
            Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word.trim()) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) to becomes
        }

    fun clean(text: String): String {
        var t = text
        t = CONTENT.replace(t) { "<storage address>" }
        t = WEB.replace(t) { m -> if (GITHUB.containsMatchIn(m.value)) m.value else "<web address>" }
        t = HOST.replace(t) { m -> m.groupValues[1] + "<web address>\"" }
        t = EMAIL.replace(t) { "<e-mail>" }
        t = PATH.replace(t) { m -> m.groupValues[1] + path(m.groupValues[2]) }
        for ((pattern, becomes) in words) t = pattern.replace(t) { becomes }
        t = IPV4.replace(t) { m -> if (m.value == "127.0.0.1") m.value else "<network address>" }
        t = IPV6.replace(t) { m -> if (m.value.contains("::") || m.value.count { it == ':' } >= 4) "<network address>" else m.value }
        t = QUOTED.replace(t) { m ->
            val open = m.groupValues[1]
            val inner = m.groupValues[2]
            val close = m.groupValues[3]
            val (stem, ext) = splitExtension(inner)
            when {
                inner.trim().lowercase() in names -> "$open<name>$close"
                ext.isNotEmpty() && stem.trim().lowercase() in names -> "$open<name>$ext$close"
                else -> m.value
            }
        }
        return t
    }

    /** One path: the LuxTunes folder, the storage it is on, and names as folder or file names. */
    private fun path(p: String): String {
        val lux = luxFolder?.trimEnd('/')
        if (lux != null && lux.isNotEmpty() && (p == lux || p.startsWith("$lux/"))) {
            val last = p.substringAfterLast('/')
            val ext = if (p == lux) "" else splitExtension(last).second
            return if (p == lux) "<LuxTunes folder>" else "<LuxTunes folder>/…$ext"
        }
        var rest = p
        val head = when {
            EMULATED.find(rest)?.also { rest = rest.substring(it.value.length) } != null -> "<storage>"
            SDCARD.find(rest)?.also { rest = rest.substring(it.value.length) } != null -> "<storage>"
            CARD.find(rest)?.also { rest = rest.substring(it.value.length) } != null -> "<card>"
            else -> ""
        }
        val parts = rest.split('/').map { part ->
            val (stem, ext) = splitExtension(part)
            when {
                part.isEmpty() -> part
                part.lowercase() in names -> "<name>"
                ext.isNotEmpty() && stem.lowercase() in names -> "<name>$ext"
                else -> part
            }
        }
        return head + parts.joinToString("/")
    }

    private fun splitExtension(s: String): Pair<String, String> {
        val dot = s.lastIndexOf('.')
        if (dot <= 0 || s.length - dot > 6) return s to ""
        val ext = s.substring(dot)
        return if (ext.drop(1).all { it.isLetterOrDigit() } && ext.length > 1) s.substring(0, dot) to ext else s to ""
    }

    private companion object {
        val CONTENT = Regex("""content://\S+""")
        val WEB = Regex("""https?://[^\s"'”’<>]+""")
        val GITHUB = Regex("""^https?://(api\.)?github\.com(/|$)""")
        val HOST = Regex("""(host "?)[A-Za-z0-9.-]+\.[A-Za-z]{2,}"?""")
        val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+""")
        // A path starts at a "/" at the start, after a space, a quote, "=", ":", or "(", and
        // runs to the closing quote or the end of the line (names have spaces in them).
        val PATH = Regex("""(^|[\s"'“‘=(:])(/(?:storage|sdcard|data|mnt)\b[^"”’\n]*?)(?=["”’)\n]|$|,\s|: )""",
            setOf(RegexOption.MULTILINE))
        val EMULATED = Regex("""^/storage/emulated/\d+""")
        val SDCARD = Regex("""^/sdcard""")
        val CARD = Regex("""^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}""")
        val IPV4 = Regex("""(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])""")
        val IPV6 = Regex("""(?<![\w:])(?:[0-9A-Fa-f]{0,4}:){2,7}[0-9A-Fa-f]{0,4}(?![\w:])""")
        val QUOTED = Regex("""(["“‘])([^"“”‘’\n]{1,300})(["”’])""")
    }
}
