package io.github.metricambient.luxtunes.data

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.sin

/** A sponsor segment in an episode, in milliseconds from its start. `source`: "chapter" or "repeat". */
data class SkipSegment(val startMs: Long, val endMs: Long, val source: String)

/**
 * Finding sponsor segments in podcast episodes, by the rules LuxTunes on the computer uses
 * (version [VERSION]): chapters titled as ads, and audio an episode shares with other episodes.
 * No Android code here, so it can be tested.
 */
object SponsorFinder {
    const val VERSION = 2

    /** The fingerprints' own version: they are made again only when this changes. */
    const val PRINTS_VERSION = 1

    /** A chapter title that marks an ad. */
    val AD_CHAPTER = Regex(
        """\b(sponsors?|sponsored|sponsorship|ads?|ad\s*break|ad\s*read|advert\w*|promo\w*|""" +
            """commercials?|paid\s+promotion|brought\s+to\s+you\s+by|word\s+from\s+our)\b""",
        RegexOption.IGNORE_CASE,
    )

    data class Chapter(val startMs: Long, val endMs: Long, val title: String)

    /** The chapters whose titles mark ads, as segments. */
    fun chapterSegments(chapters: List<Chapter>): List<SkipSegment> =
        chapters.filter { it.endMs > it.startMs && AD_CHAPTER.containsMatchIn(it.title) }
            .map { SkipSegment(it.startMs, it.endMs, "chapter") }

    // ---- Fingerprints ----------------------------------------------------------------------

    const val RATE = 8000
    const val FRAME = 2944              // 368 ms
    const val HOP = 128                 // 16 ms
    private const val FFT = 4096        // the frame, zero-padded
    private const val BANDS = 33

    /** Frames per second of fingerprints (one every 16 ms). */
    const val PER_SECOND = 62.5

    /**
     * Fingerprints audio fed to it in pieces (mono, 8000 Hz): one 32-bit value every 16 ms.
     * Bit k (bit 0 the most significant) is 1 when the difference between band k and band k + 1
     * grew since the frame before.
     */
    class Fingerprinter {
        // The last FRAME samples, kept twice over (at i and i + FRAME), so a frame is one run.
        private val ring = FloatArray(FRAME * 2)
        private var at = 0                   // where the next sample goes (0 until FRAME)
        private var filled = 0               // samples taken, up to FRAME
        private var sinceFrame = 0
        private val window = FloatArray(FRAME) { (0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
        private val bandOf = bandLimits()
        private val fft = RealFft(FFT)
        private val power = DoubleArray(FFT / 2 + 1)
        private val bands = DoubleArray(BANDS)
        private var diffs = DoubleArray(BANDS - 1)
        private var before = DoubleArray(BANDS - 1)
        private var first = true
        private var out = IntArray(1 shl 14)
        private var count = 0

        fun add(samples: FloatArray, n: Int = samples.size) {
            for (i in 0 until n) {
                val v = samples[i]
                ring[at] = v
                ring[at + FRAME] = v
                if (++at == FRAME) at = 0
                if (filled < FRAME) {
                    if (++filled == FRAME) frame()
                } else if (++sinceFrame == HOP) {
                    sinceFrame = 0
                    frame()
                }
            }
        }

        /** The fingerprints so far. */
        fun result(): IntArray = out.copyOf(count)

        private fun frame() {
            val input = fft.input
            for (i in 0 until FRAME) input[i] = (ring[at + i] * window[i]).toDouble()   // `at`: the oldest sample
            fft.power(power, bandOf[0], bandOf[2 * BANDS - 1])
            for (k in 0 until BANDS) {
                var sum = 0.0
                for (b in bandOf[k] until bandOf[k + BANDS]) sum += power[b]
                bands[k] = sum
            }
            for (k in 0 until BANDS - 1) diffs[k] = bands[k] - bands[k + 1]
            val was = before
            before = diffs
            diffs = was
            if (first) { first = false; return }
            var v = 0
            for (k in 0 until BANDS - 1) if (before[k] > was[k]) v = v or (1 shl (31 - k))
            if (count == out.size) out = out.copyOf(out.size * 2)
            out[count++] = v
        }
    }

    /**
     * The power spectrum of `n` real samples (zero beyond what is put in `input`), worked out as
     * a complex FFT of half the size: the even samples as the real part, the odd ones as the
     * imaginary part, then split apart. Twiddles and the bit-reversed order are made once.
     */
    internal class RealFft(private val n: Int) {
        val input = DoubleArray(n)
        private val m = n / 2
        private val re = DoubleArray(m)
        private val im = DoubleArray(m)
        private val cosM = DoubleArray(m / 2) { cos(-2 * PI * it / m) }
        private val sinM = DoubleArray(m / 2) { sin(-2 * PI * it / m) }
        private val cosN = DoubleArray(m + 1) { cos(-2 * PI * it / n) }
        private val sinN = DoubleArray(m + 1) { sin(-2 * PI * it / n) }
        private val reversed = IntArray(m).also { r ->
            var bits = 0
            while ((1 shl bits) < m) bits++
            for (i in 0 until m) r[i] = Integer.reverse(i) ushr (32 - bits)
        }

        /** |X[k]|² for k in [from, until) into `power`. */
        fun power(power: DoubleArray, from: Int, until: Int) {
            for (j in 0 until m) {
                val r = reversed[j]
                re[r] = input[2 * j]
                im[r] = input[2 * j + 1]
            }
            var len = 2
            while (len <= m) {
                val half = len / 2
                val step = m / len
                var i = 0
                while (i < m) {
                    var t = 0
                    for (k in 0 until half) {
                        val a = i + k
                        val b = a + half
                        val c = cosM[t]
                        val s = sinM[t]
                        val xr = re[b] * c - im[b] * s
                        val xi = re[b] * s + im[b] * c
                        re[b] = re[a] - xr; im[b] = im[a] - xi
                        re[a] += xr; im[a] += xi
                        t += step
                    }
                    i += len
                }
                len = len shl 1
            }
            for (k in from until until) {
                val j = if (k == 0) 0 else m - k
                val kk = if (k == m) 0 else k
                val er = (re[kk] + re[j]) * 0.5
                val ei = (im[kk] - im[j]) * 0.5
                val orr = (im[kk] + im[j]) * 0.5
                val oi = -(re[kk] - re[j]) * 0.5
                val xr = er + cosN[k] * orr - sinN[k] * oi
                val xi = ei + cosN[k] * oi + sinN[k] * orr
                power[k] = xr * xr + xi * xi
            }
        }
    }

    /** Each band's first bin (0 until 33) and its end (33 until 66), on the zero-padded frame's bins. */
    private fun bandLimits(): IntArray {
        val edges = DoubleArray(BANDS + 1) { exp(ln(300.0) + (ln(2000.0) - ln(300.0)) * it / BANDS) }
        val freqs = DoubleArray(FFT / 2 + 1) { it * RATE.toDouble() / FFT }
        fun searchsorted(x: Double): Int {
            var lo = 0
            var hi = freqs.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (freqs[mid] < x) lo = mid + 1 else hi = mid
            }
            return lo
        }
        val limits = IntArray(BANDS * 2)
        for (k in 0 until BANDS) {
            val from = searchsorted(edges[k])
            limits[k] = from
            limits[k + BANDS] = maxOf(from + 1, searchsorted(edges[k + 1]))
        }
        return limits
    }

    // ---- Repeated audio ---------------------------------------------------------------------

    /** An episode to compare: its fingerprints, its podcast (album), and its length (0: not known). */
    class Episode(val id: String, val album: String, val prints: IntArray, val durationMs: Long = 0)

    private const val STEP = 4                  // every 4th fingerprint goes in the lookup
    private const val MAX_SAME = 64             // a value seen more often (silence) is ignored
    private const val MIN_VOTES = 5
    private const val REACH = 875               // 12 s + 2 s
    private const val SMOOTH = 125              // 2 s
    private const val MIN_RUN = 750             // 12 s
    private const val THRESHOLD = 0.32
    private const val EDGE = 9375               // 150 s
    private const val MIN_LEFT = 375            // 6 s
    private const val THEME_SHARE = 0.8
    private const val JOIN_MS = 1500L

    /**
     * The lookup of every 4th fingerprint of every episode: value, episode, and frame, packed
     * into one number each and sorted (stored with the sign bit flipped, so the values sort as
     * unsigned numbers).
     */
    class Index(episodes: List<Episode>) {
        private val keys: LongArray

        init {
            var n = 0
            for (e in episodes) n += (e.prints.size + STEP - 1) / STEP
            val k = LongArray(n)
            var at = 0
            for ((ei, e) in episodes.withIndex()) {
                var f = 0
                while (f < e.prints.size) {
                    k[at++] = ((e.prints[f].toLong() and 0xFFFFFFFFL) shl 32 or (ei.toLong() shl 24) or f.toLong()) xor Long.MIN_VALUE
                    f += STEP
                }
            }
            k.sort()
            keys = k
        }

        /** The entries with this value (index range), or null when there are none or too many. */
        fun find(value: Int): IntRange? {
            val v = value.toLong() and 0xFFFFFFFFL
            val lo = bound((v shl 32) xor Long.MIN_VALUE)
            val hi = if (v == 0xFFFFFFFFL) keys.size else bound(((v + 1) shl 32) xor Long.MIN_VALUE)
            if (hi == lo || hi - lo > MAX_SAME) return null
            return lo until hi
        }

        /** The episode (by its place in the list) of entry `i`. */
        fun episode(i: Int): Int = (((keys[i] xor Long.MIN_VALUE) ushr 24) and 0xFF).toInt()

        /** The frame of entry `i`. */
        fun frame(i: Int): Int = ((keys[i] xor Long.MIN_VALUE) and 0xFFFFFF).toInt()

        private fun bound(key: Long): Int {
            var lo = 0
            var hi = keys.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (keys[mid] < key) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }

    /**
     * Sponsor segments in episode `target` of `episodes`, found as audio it shares with the
     * others. `index` is [Index] of the same `episodes` (built once for every target).
     * `stop` is checked now and then: true ends the work early (with nothing).
     */
    fun repeatSegments(target: Int, episodes: List<Episode>, index: Index, stop: () -> Boolean = { false }): List<SkipSegment>? {
        val t = episodes[target].prints
        if (t.isEmpty()) return emptyList()
        val votes = HashMap<Long, IntList>()
        for (f in t.indices) {
            if (f and 0xFFFF == 0 && stop()) return null
            val range = index.find(t[f]) ?: continue
            for (i in range) {
                val e = index.episode(i)
                if (e == target) continue
                val key = (e.toLong() shl 32) or ((index.frame(i) - f).toLong() and 0xFFFFFFFFL)
                votes.getOrPut(key) { IntList() }.add(f)
            }
        }
        val shared = ArrayList<Triple<Int, Int, Int>>()          // start frame, end frame (exclusive), episode
        val tried = HashSet<Long>()
        val candidates = votes.entries.filter { it.value.size >= MIN_VOTES }
            .sortedWith(compareBy({ (it.key ushr 32).toInt() }, { it.key.toInt() }))
        for ((key, frames) in candidates) {
            if (stop()) return null
            val e = (key ushr 32).toInt()
            val offset = key.toInt()
            val half = floor(offset / 2.0).toLong()
            if (!tried.add((e.toLong() shl 32) or (half and 0xFFFFFFFFL))) continue
            val other = episodes[e].prints
            for ((a, b) in spans(frames.sortedDistinct(), t.size)) {
                for ((s, en) in runs(t, other, offset, a, b)) shared += Triple(s, en, e)
            }
        }
        return classify(target, episodes, shared)
    }

    /** Spans around the voting frames (875 frames each side), joined; only those with 5 or more voting frames. */
    internal fun spans(frames: IntArray, length: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < frames.size) {
            val a = frames[i] - REACH
            var b = frames[i] + REACH
            var n = 1
            var j = i + 1
            while (j < frames.size && frames[j] - REACH <= b) {
                b = frames[j] + REACH
                n++
                j++
            }
            if (n >= MIN_VOTES) out += maxOf(0, a) to minOf(length, b + 1)
            i = j
        }
        return out
    }

    /** Within [a, b): runs of at least 12 s where the target matches `other` at `offset` (±1). */
    internal fun runs(t: IntArray, other: IntArray, offset: Int, a: Int, b: Int): List<Pair<Int, Int>> {
        val n = b - a
        if (n <= 0) return emptyList()
        val d = DoubleArray(n)
        for (i in 0 until n) {
            val f = a + i
            var best = 32
            for (o in offset - 1..offset + 1) {
                val g = f + o
                if (g in other.indices) best = minOf(best, Integer.bitCount(t[f] xor other[g]))
            }
            d[i] = best / 32.0
        }
        // Average over 2 s, centered, counting 1.0 beyond the ends.
        val half = SMOOTH / 2
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + d[i]
        val avg = DoubleArray(n) { i ->
            val lo = i - half
            val hi = i - half + SMOOTH
            val inLo = maxOf(lo, 0)
            val inHi = minOf(hi, n)
            (prefix[inHi] - prefix[inLo] + (inLo - lo) + (hi - inHi)) / SMOOTH
        }
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < n) {
            if (avg[i] < THRESHOLD) {
                var j = i
                while (j < n && avg[j] < THRESHOLD) j++
                if (j - i >= MIN_RUN) out += (a + i) to (a + j)
                i = j
            } else i++
        }
        return out
    }

    /**
     * Decides frame by frame what to skip. A frame heard only in the show's own episodes, in at
     * least 80% of them, is the show's theme, and a run of it that starts or ends within 150 s
     * of the episode's edges plays. Every other shared frame is skipped, in runs of at least 6 s
     * (so an ad read straight after the theme, heard in fewer episodes, is skipped).
     */
    private fun classify(target: Int, episodes: List<Episode>, shared: List<Triple<Int, Int, Int>>): List<SkipSegment> {
        if (shared.isEmpty()) return emptyList()
        val me = episodes[target]
        val count = me.prints.size
        val sameShow = episodes.indices.count { it != target && episodes[it].album == me.album }
        // Each other episode's shared frames, so one sharing a frame twice counts once.
        val heard = HashMap<Int, BooleanArray>()
        for ((start, end, e) in shared) {
            val frames = heard.getOrPut(e) { BooleanArray(count) }
            for (f in maxOf(0, start) until minOf(count, end)) frames[f] = true
        }
        val inShow = IntArray(count)                 // how many of the show's episodes share the frame
        val elsewhere = BooleanArray(count)          // shared with another show
        for ((e, frames) in heard) {
            val own = episodes[e].album == me.album
            for (f in 0 until count) if (frames[f]) { if (own) inShow[f]++ else elsewhere[f] = true }
        }
        val skip = BooleanArray(count) { elsewhere[it] || inShow[it] > 0 }
        if (sameShow > 0) {
            val theme = BooleanArray(count) { !elsewhere[it] && inShow[it] >= THEME_SHARE * sameShow }
            val lengthFrames = if (me.durationMs > 0) me.durationMs * PER_SECOND / 1000 else 0.0
            for ((a, b) in trueRuns(theme, 1)) {
                val nearEdge = a < EDGE || (lengthFrames > 0 && b > lengthFrames - EDGE)
                if (nearEdge) for (f in a until b) skip[f] = false
            }
        }
        return trueRuns(skip, MIN_LEFT).map { (a, b) -> SkipSegment(msOf(a), msOf(b), "repeat") }
    }

    /** [start, end) of each run of true at least `shortest` long. */
    private fun trueRuns(mask: BooleanArray, shortest: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < mask.size) {
            if (mask[i]) {
                var j = i
                while (j < mask.size && mask[j]) j++
                if (j - i >= shortest) out += i to j
                i = j
            } else i++
        }
        return out
    }

    /** Frame to milliseconds (frame ÷ 62.5 × 1000). */
    fun msOf(frame: Int): Long = (frame / PER_SECOND * 1000).toLong()

    /** Segments that overlap or are 1.5 s or less apart, joined (a chapter's name wins for a joined one). */
    fun join(segments: List<SkipSegment>): List<SkipSegment> {
        val out = ArrayList<SkipSegment>()
        for (s in segments.sortedBy { it.startMs }) {
            val last = out.lastOrNull()
            if (last != null && s.startMs - last.endMs <= JOIN_MS) {
                out[out.lastIndex] = SkipSegment(last.startMs, maxOf(last.endMs, s.endMs),
                    if (last.source == "chapter" || s.source == "chapter") "chapter" else "repeat")
            } else out += s
        }
        return out
    }

    /** A small growable list of ints. */
    internal class IntList {
        var data = IntArray(8)
        var size = 0
        fun add(v: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v
        }
        fun sortedDistinct(): IntArray = data.copyOf(size).also { it.sort() }.distinct().toIntArray()
    }
}
