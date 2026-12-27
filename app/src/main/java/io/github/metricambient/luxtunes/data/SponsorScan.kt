package io.github.metricambient.luxtunes.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.metricambient.luxtunes.LuxTunesApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Looks through podcast episodes downloaded on the phone that LuxTunes has not looked through
 * yet, for sponsor segments ([SponsorFinder]), whenever the battery is not low and Skip
 * Sponsored is on (LuxTunes looks through the episodes it syncs).
 * Each episode's result is kept as soon as it is done, and fingerprints are kept in the cache,
 * so stopping and starting again carries on where it was.
 */
class SponsorScanJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            val done = try {
                SponsorScan.run(applicationContext as LuxTunesApp)
            } catch (e: Exception) {
                AppLog.w("SponsorScan", "looking through episodes stopped", e)
                true
            }
            jobFinished(params, !done)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true             // to be run again later, from where it stopped
    }

    companion object {
        private const val ID = 7201

        /** Look through episodes without a result as soon as the battery is not low (only with Skip Sponsored on). */
        fun schedule(context: Context) {
            val app = context.applicationContext as? LuxTunesApp ?: return
            if (!app.prefs.current.skipSponsors) return
            // Scheduling again would stop a look under way: it goes round once more instead.
            if (SponsorScan.lookAgain()) return
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val info = JobInfo.Builder(ID, ComponentName(context, SponsorScanJob::class.java))
                .setRequiresBatteryNotLow(true)
                .build()
            runCatching { jobs.schedule(info) }
        }

        /** Skip Sponsored was turned off: no more looking through, and any look under way ends. */
        fun cancel(context: Context) {
            runCatching { context.getSystemService(JobScheduler::class.java)?.cancel(ID) }
        }
    }
}

object SponsorScan {
    private const val TAG = "SponsorScan"
    private const val SAME_SHOW = 30           // the newest episodes of the same podcasts compared with
    private const val OTHER_SHOWS = 10         // and the newest of other podcasts (ads shared across shows)

    /** How far it is: steps done of all (reading episodes, then looking through the new ones), and what it is doing. */
    data class Progress(val done: Int, val total: Int, val text: String)

    private val _progress = MutableStateFlow<Progress?>(null)

    /** While it runs: how far it is (for the bar above the floating player). */
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    /** Stop asked for (from the bar): it ends now, and waits an hour before it starts again. */
    @Volatile private var stopping = false
    @Volatile private var stoppedAt = 0L

    fun stop() {
        stopping = true
        stoppedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** Skip Sponsored on or off (from [watch]). */
    @Volatile private var on = true

    private suspend fun going(): Boolean = coroutineContext.isActive && !stopping && on

    /**
     * Follows Settings → Playback → Skip Sponsored: off ends any look under way and starts no
     * more (results already found stay); on looks through every episode without a result.
     */
    fun watch(app: LuxTunesApp) {
        MainScope().launch {
            app.prefs.settings.map { it.skipSponsors }.distinctUntilChanged().collect { skip ->
                on = skip
                if (skip) {
                    stoppedAt = 0L
                    SponsorScanJob.schedule(app)
                } else {
                    SponsorScanJob.cancel(app)
                }
            }
        }
    }

    /** An episode was downloaded on the phone: look through it now, even after a Stop. */
    fun downloaded(context: Context) {
        stoppedAt = 0L
        SponsorScanJob.schedule(context)
    }

    /** Whether there is anything to look through now. */
    fun waiting(app: LuxTunesApp): Boolean =
        on && app.repository.state.value.allTracks.any {
            it.mediaKind == "podcast" && it.id.uppercase() in app.repository.phoneOnly && SponsorSkips.needsLook(it.id)
        }

    /** Looks through what waits. True when all is done (or nothing can be done now, or it was stopped). */
    suspend fun run(app: LuxTunesApp): Boolean {
        if (!on || !app.prefs.current.skipSponsors) return true
        if (stoppedAt != 0L && android.os.SystemClock.elapsedRealtime() - stoppedAt < 3_600_000L) return true
        stopping = false
        running = true
        try {
            do {
                again = false
                if (!work(app)) return stopping || !on
            } while (again && going())
            return true
        } finally {
            running = false
            _progress.value = null
        }
    }

    /** A look is under way, and new episodes may have come since it started. */
    @Volatile private var running = false
    @Volatile private var again = false

    /** If a look is under way: it goes round once more when done (true). */
    fun lookAgain(): Boolean {
        if (!running) return false
        again = true
        return true
    }

    private suspend fun work(app: LuxTunesApp): Boolean {
        val repo = app.repository
        val library = repo.state.value
        if (!library.loaded) return true
        val podcasts = library.allTracks.filter { it.mediaKind == "podcast" && repo.fileOf(it)?.isFile == true }
        // Only episodes downloaded on the phone: LuxTunes looks through the ones it syncs.
        val downloaded = repo.phoneOnly
        val own = podcasts.filter { it.id.uppercase() in downloaded }
        val fresh = own.filter { SponsorSkips.needsLook(it.id) }
        if (fresh.isEmpty()) return true
        // New episodes can show that audio in an older one repeats: the phone's own results are
        // worked out again too (from the kept fingerprints).
        val freshIds = fresh.mapTo(HashSet()) { it.id }
        val again = own.filter { it.id !in freshIds && SponsorSkips.isMine(it.id) }
        val targets = fresh + again
        // Compared with other episodes downloaded on the phone, and episodes whose fingerprints
        // are kept already: no synced episode is read just to compare with (LuxTunes compares
        // with all of them at the next sync, and its result then takes the place of this one).
        // The newest of the same podcasts first, then the newest of others.
        val cache = File(app.cacheDir, "podcast-prints").apply { mkdirs() }
        fun dateOf(t: Track) = (t.raw["release_date"] as? String) ?: (t.raw["date_added"] as? String) ?: ""
        fun ready(t: Track) = t.id.uppercase() in downloaded || repo.fileOf(t)?.let { keptFile(cache, t, it).isFile } == true
        val shows = targets.mapTo(HashSet()) { it.albumKey }
        val usable = podcasts.filter(::ready).sortedByDescending { dateOf(it) }
        val sameShows = usable.filter { it.albumKey in shows }.take(SAME_SHOW)
        val others = usable.filter { it.albumKey !in shows }.take(OTHER_SHOWS)
        val compared = (targets + sameShows + others).distinctBy { it.id }.take(255)
        val episodes = ArrayList<SponsorFinder.Episode>()
        val steps = compared.size + targets.size
        for ((i, t) in compared.withIndex()) {
            if (!going()) return false
            _progress.value = Progress(i, steps, "Getting ready to look for sponsor segments (${i + 1} of ${compared.size})")
            val file = repo.fileOf(t) ?: continue
            val prints = printsOf(t, file, cache) ?: if (!going()) return false else IntArray(0)
            episodes += SponsorFinder.Episode(t.id, t.albumKey, prints, t.totalTime)
        }
        val index = SponsorFinder.Index(episodes)
        for ((i, t) in targets.withIndex()) {
            if (!going()) return false
            _progress.value = Progress(compared.size + i, steps,
                "Looking for sponsor segments: ${i + 1} of ${targets.size}, ${t.displayName}")
            val at = episodes.indexOfFirst { it.id == t.id }
            if (at < 0) continue
            val file = repo.fileOf(t) ?: continue
            val ctx = coroutineContext
            val started = android.os.SystemClock.elapsedRealtime()
            val repeats = SponsorFinder.repeatSegments(at, episodes, index) { !ctx.isActive || stopping } ?: return false
            AppLog.i(TAG, "compared an episode with ${episodes.size - 1} others in " +
                "${android.os.SystemClock.elapsedRealtime() - started} ms: ${repeats.size} repeated segments")
            val chapters = SponsorFinder.chapterSegments(Chapters.read(file, t.totalTime))
            SponsorSkips.putMine(t.id, SponsorFinder.join(chapters + repeats))
            repo.podcastsChanged()                 // into changes.json
        }
        return true
    }

    /** An episode's fingerprints: from the cache, else worked out (and kept). Null if stopped. */
    private fun keptFile(cache: File, t: Track, file: File) =
        File(cache, "${t.id.uppercase()}-${file.length()}-v${SponsorFinder.PRINTS_VERSION}.bin")

    private suspend fun printsOf(t: Track, file: File, cache: File): IntArray? {
        val kept = keptFile(cache, t, file)
        if (kept.isFile) runCatching {
            DataInputStream(kept.inputStream().buffered()).use { input ->
                val n = input.readInt()
                return IntArray(n) { input.readInt() }
            }
        }
        val started = android.os.SystemClock.elapsedRealtime()
        printNs = 0L
        val prints = try {
            decode(file) ?: return null
        } catch (e: Exception) {
            AppLog.i(TAG, "could not read ${file.name}: $e")
            IntArray(0)
        }
        // How long reading took, and how much of it was the fingerprints (the rest is decoding).
        val total = android.os.SystemClock.elapsedRealtime() - started
        AppLog.i(TAG, String.format(java.util.Locale.US,
            "read an episode (.%s, %.1f min of audio) in %.1f s: fingerprints %.1f s, decoding the rest",
            file.extension, prints.size / SponsorFinder.PER_SECOND / 60, total / 1000.0, printNs / 1e9))
        runCatching {
            val part = File(kept.path + ".part")
            DataOutputStream(part.outputStream().buffered()).use { out ->
                out.writeInt(prints.size)
                for (v in prints) out.writeInt(v)
            }
            part.renameTo(kept)
        }
        return prints
    }

    /** Time spent making fingerprints (and turning the audio into 8000 Hz mono) for the episode being read. */
    private var printNs = 0L

    /** The episode's audio, mono at 8000 Hz, fingerprinted as it is decoded. Null if stopped. */
    private suspend fun decode(file: File): IntArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return IntArray(0)
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val printer = SponsorFinder.Fingerprinter()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val down = Downsampler { rate }
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var steps = 0
            // Every free input buffer is filled and every finished output taken each time round;
            // it waits (briefly) only when the decoder had nothing to give or take.
            while (!outputDone) {
                if (++steps % 16 == 0 && !going()) return null
                var busy = false
                while (!inputDone) {
                    val i = c.dequeueInputBuffer(0)
                    if (i < 0) break
                    busy = true
                    val buffer = c.getInputBuffer(i)!!
                    val n = extractor.readSampleData(buffer, 0)
                    if (n < 0) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
                while (!outputDone) {
                    val o = c.dequeueOutputBuffer(info, if (busy) 0L else 5_000L)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    busy = true
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = c.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            val buffer = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val before = System.nanoTime()
                            down.add(buffer, channels.coerceAtLeast(1), float, printer)
                            printNs += System.nanoTime() - before
                            c.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            }
            down.flush(printer)
            return printer.result()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    /** Mono at 8000 Hz from decoded audio: each output sample the average of the input it covers. */
    private class Downsampler(val rate: () -> Int) {
        private var sum = 0.0
        private var count = 0
        private var position = 0.0             // input samples since the last output, in output steps
        private val out = FloatArray(4096)
        private var n = 0

        private var shorts = ShortArray(0)
        private var floats = FloatArray(0)

        fun add(buffer: ByteBuffer, channels: Int, float: Boolean, printer: SponsorFinder.Fingerprinter) {
            val step = SponsorFinder.RATE.toDouble() / rate()
            // Read in one go, then work on the array (much quicker than a sample at a time).
            val frames: Int
            if (float) {
                val view = buffer.asFloatBuffer()
                frames = view.remaining() / channels
                if (floats.size < frames * channels) floats = FloatArray(frames * channels)
                view.get(floats, 0, frames * channels)
            } else {
                val view = buffer.asShortBuffer()
                frames = view.remaining() / channels
                if (shorts.size < frames * channels) shorts = ShortArray(frames * channels)
                view.get(shorts, 0, frames * channels)
            }
            var at = 0
            for (f in 0 until frames) {
                var mono = 0.0
                if (float) for (ch in 0 until channels) mono += floats[at++]
                else for (ch in 0 until channels) mono += shorts[at++] / 32768.0
                sum += mono / channels
                count++
                position += step
                if (position >= 1.0) {
                    position -= 1.0
                    out[n++] = (sum / count).toFloat()
                    sum = 0.0
                    count = 0
                    if (n == out.size) { printer.add(out, n); n = 0 }
                }
            }
        }

        fun flush(printer: SponsorFinder.Fingerprinter) {
            if (n > 0) printer.add(out, n)
            n = 0
        }
    }
}

/**
 * An episode's or audiobook's chapters: ID3 `CHAP` frames in an MP3; in an M4A or M4B, the
 * chapter list (`chpl`), or else the chapter track (a text track, as iTunes and most
 * audiobook tools make).
 */
object Chapters {
    fun read(file: File, lengthMs: Long): List<SponsorFinder.Chapter> = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val head = ByteArray(10)
            if (f.length() < 10) return emptyList()
            f.readFully(head)
            when {
                head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() -> id3(f, head)
                String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> mp4(f, lengthMs)
                else -> emptyList()
            }
        }
    }.getOrDefault(emptyList())

    private fun syncsafe(b: ByteArray, at: Int) =
        (b[at].toInt() and 0x7F shl 21) or (b[at + 1].toInt() and 0x7F shl 14) or (b[at + 2].toInt() and 0x7F shl 7) or (b[at + 3].toInt() and 0x7F)

    private fun int32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun id3(f: RandomAccessFile, head: ByteArray): List<SponsorFinder.Chapter> {
        val major = head[3].toInt()
        if (major != 3 && major != 4) return emptyList()
        val size = syncsafe(head, 6)
        if (size <= 0 || size > 32 shl 20) return emptyList()
        val tag = ByteArray(size)
        f.readFully(tag)
        var at = 0
        if (head[5].toInt() and 0x40 != 0) {          // an extended header
            at = if (major == 4) syncsafe(tag, 0) else int32(tag, 0) + 4
        }
        val out = ArrayList<SponsorFinder.Chapter>()
        frames(tag, at, tag.size, major) { id, from, to ->
            if (id == "CHAP") chapter(tag, from, to, major)?.let(out::add)
        }
        return out.sortedBy { it.startMs }
    }

    /** Each frame in tag[from, to): its ID and where its content is. */
    private fun frames(tag: ByteArray, from: Int, to: Int, major: Int, each: (String, Int, Int) -> Unit) {
        var at = from
        while (at + 10 <= to) {
            if (tag[at].toInt() == 0) break           // padding
            val id = String(tag, at, 4, Charsets.ISO_8859_1)
            val size = if (major == 4) syncsafe(tag, at + 4) else int32(tag, at + 4)
            if (size < 0 || at + 10 + size > to) break
            each(id, at + 10, at + 10 + size)
            at += 10 + size
        }
    }

    private fun chapter(tag: ByteArray, from: Int, to: Int, major: Int): SponsorFinder.Chapter? {
        var at = from
        while (at < to && tag[at].toInt() != 0) at++            // the element ID
        at++
        if (at + 16 > to) return null
        val start = int32(tag, at).toLong() and 0xFFFFFFFFL
        val end = int32(tag, at + 4).toLong() and 0xFFFFFFFFL
        var title = ""
        frames(tag, at + 16, to, major) { id, a, b -> if (id == "TIT2" && b > a) title = text(tag, a, b) }
        return SponsorFinder.Chapter(start, end, title)
    }

    private fun text(tag: ByteArray, from: Int, to: Int): String {
        val body = tag.copyOfRange(from + 1, to)
        val s = when (tag[from].toInt()) {
            1 -> String(body, Charsets.UTF_16)
            2 -> String(body, Charsets.UTF_16BE)
            3 -> String(body, Charsets.UTF_8)
            else -> String(body, Charsets.ISO_8859_1)
        }
        return s.trimEnd('\u0000').trim()
    }

    private fun mp4(f: RandomAccessFile, lengthMs: Long): List<SponsorFinder.Chapter> {
        val moov = findAtom(f, 0, f.length(), "moov") ?: return emptyList()
        return chpl(f, moov, lengthMs).ifEmpty { chapterTrack(f, moov, lengthMs) }
    }

    /** moov → udta → chpl: start times in 100 ns, each chapter ending where the next starts (the last at the end). */
    private fun chpl(f: RandomAccessFile, moov: Pair<Long, Long>, lengthMs: Long): List<SponsorFinder.Chapter> {
        val udta = findAtom(f, moov.first, moov.second, "udta") ?: return emptyList()
        val chpl = findAtom(f, udta.first, udta.second, "chpl") ?: return emptyList()
        val size = (chpl.second - chpl.first).toInt()
        if (size < 5 || size > 1 shl 20) return emptyList()
        val b = ByteArray(size)
        f.seek(chpl.first)
        f.readFully(b)
        var at = 4
        if (b[0].toInt() != 0) at += 4
        val count = b[at++].toInt() and 0xFF
        val starts = ArrayList<Pair<Long, String>>()
        repeat(count) {
            if (at + 9 > b.size) return@repeat
            var t = 0L
            for (k in 0 until 8) t = (t shl 8) or (b[at + k].toLong() and 0xFF)
            at += 8
            val len = b[at++].toInt() and 0xFF
            if (at + len > b.size) return@repeat
            starts += t / 10_000 to String(b, at, len, Charsets.UTF_8)
            at += len
        }
        return starts.mapIndexed { i, (start, title) ->
            SponsorFinder.Chapter(start, starts.getOrNull(i + 1)?.first ?: lengthMs, title)
        }
    }

    /**
     * The chapter track: a text track (handler `text`) whose samples are the chapter titles
     * (a 2-byte length, then the text), timed by the track's own sample table.
     */
    private fun chapterTrack(f: RandomAccessFile, moov: Pair<Long, Long>, lengthMs: Long): List<SponsorFinder.Chapter> {
        for (trak in atoms(f, moov.first, moov.second, "trak")) {
            val mdia = findAtom(f, trak.first, trak.second, "mdia") ?: continue
            val hdlr = findAtom(f, mdia.first, mdia.second, "hdlr") ?: continue
            if (String(bytes(f, hdlr.first + 8, 4), Charsets.ISO_8859_1) != "text") continue
            val mdhd = findAtom(f, mdia.first, mdia.second, "mdhd") ?: continue
            val v1 = bytes(f, mdhd.first, 1)[0].toInt() == 1
            val scale = u32(f, mdhd.first + if (v1) 20 else 12)
            if (scale <= 0) continue
            val minf = findAtom(f, mdia.first, mdia.second, "minf") ?: continue
            val stbl = findAtom(f, minf.first, minf.second, "stbl") ?: continue
            val stts = findAtom(f, stbl.first, stbl.second, "stts") ?: continue
            val stsz = findAtom(f, stbl.first, stbl.second, "stsz") ?: continue
            val stsc = findAtom(f, stbl.first, stbl.second, "stsc") ?: continue
            val co64 = findAtom(f, stbl.first, stbl.second, "co64")
            val stco = co64 ?: findAtom(f, stbl.first, stbl.second, "stco") ?: continue
            // When each sample starts (in the track's time scale).
            val starts = ArrayList<Long>()
            var t = 0L
            for (i in 0 until u32(f, stts.first + 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()) {
                val count = u32(f, stts.first + 8 + i * 8L)
                val delta = u32(f, stts.first + 12 + i * 8L)
                for (k in 0 until count.coerceAtMost(MAX_CHAPTERS.toLong())) {
                    if (starts.size >= MAX_CHAPTERS) break
                    starts += t
                    t += delta
                }
            }
            val n = starts.size
            if (n == 0) continue
            val fixed = u32(f, stsz.first + 4)
            fun sizeOf(i: Int) = if (fixed > 0) fixed else u32(f, stsz.first + 12 + i * 4L)
            // Where each sample is: chunks, each holding a number of samples (stsc), one after another.
            val chunkCount = u32(f, stco.first + 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
            fun chunkOffset(c: Int) = if (co64 != null) u64(f, stco.first + 8 + c * 8L) else u32(f, stco.first + 8 + c * 4L)
            val runs = (0 until u32(f, stsc.first + 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()).map { i ->
                u32(f, stsc.first + 8 + i * 12L).toInt() to u32(f, stsc.first + 12 + i * 12L).toInt()
            }
            val offsets = ArrayList<Long>()
            for (c in 0 until chunkCount) {
                val perChunk = runs.lastOrNull { it.first <= c + 1 }?.second ?: 1
                var at = chunkOffset(c)
                repeat(perChunk) {
                    if (offsets.size < n) { offsets += at; at += sizeOf(offsets.size - 1) }
                }
            }
            if (offsets.size < n) continue
            val titles = (0 until n).map { i ->
                val size = sizeOf(i).toInt()
                if (size < 2 || size > 4096) "" else {
                    val b = bytes(f, offsets[i], size)
                    val len = ((b[0].toInt() and 0xFF) shl 8 or (b[1].toInt() and 0xFF)).coerceAtMost(size - 2)
                    val text = b.copyOfRange(2, 2 + len)
                    if (len >= 2 && text[0] == 0xFE.toByte() && text[1] == 0xFF.toByte()) String(text, 2, len - 2, Charsets.UTF_16BE)
                    else String(text, Charsets.UTF_8)
                }.trim()
            }
            val ms = starts.map { it * 1000 / scale }
            return ms.mapIndexed { i, start -> SponsorFinder.Chapter(start, ms.getOrNull(i + 1) ?: lengthMs, titles[i]) }
        }
        return emptyList()
    }

    private const val MAX_CHAPTERS = 5_000

    private fun bytes(f: RandomAccessFile, at: Long, n: Int): ByteArray = ByteArray(n).also { f.seek(at); f.readFully(it) }

    private fun u32(f: RandomAccessFile, at: Long): Long = int32(bytes(f, at, 4), 0).toLong() and 0xFFFFFFFFL

    private fun u64(f: RandomAccessFile, at: Long): Long = bytes(f, at, 8).fold(0L) { v, b -> (v shl 8) or (b.toLong() and 0xFF) }

    /** The content ranges of every atom of this type in [from, to) (one level). */
    private fun atoms(f: RandomAccessFile, from: Long, to: Long, type: String): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var at = from
        while (at < to) {
            val found = findAtom(f, at, to, type) ?: break
            out += found
            at = found.second
        }
        return out
    }

    /** The content range of the first atom of this type in [from, to). */
    private fun findAtom(f: RandomAccessFile, from: Long, to: Long, type: String): Pair<Long, Long>? {
        var at = from
        val head = ByteArray(16)
        while (at + 8 <= to) {
            f.seek(at)
            f.readFully(head, 0, 8)
            var size = int32(head, 0).toLong() and 0xFFFFFFFFL
            val name = String(head, 4, 4, Charsets.ISO_8859_1)
            var content = at + 8
            if (size == 1L) {
                f.readFully(head, 8, 8)
                size = 0L
                for (k in 8 until 16) size = (size shl 8) or (head[k].toLong() and 0xFF)
                content = at + 16
            } else if (size == 0L) {
                size = to - at
            }
            if (size < 8) return null
            if (name == type) return content to minOf(at + size, to)
            at += size
        }
        return null
    }
}
