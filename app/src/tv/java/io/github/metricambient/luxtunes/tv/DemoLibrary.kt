package io.github.metricambient.luxtunes.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.metricambient.luxtunes.data.LibrarySource
import io.github.metricambient.luxtunes.data.SourceFolder
import io.github.metricambient.luxtunes.data.SourcePlaylist
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.trackOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * An example library, so the TV screens work without a computer.
 * Every name is invented. Each item "plays" a soft tone made on the TV (videos too, over
 * a black picture), and covers are drawn from the album's name.
 */
class DemoLibrary(private val context: Context) : LibrarySource {
    override val name = "Example PC"

    private val all: List<Track> = build()
    private val byId: Map<String, Track> = all.associateBy { it.id }

    override val items: StateFlow<List<Track>> = MutableStateFlow(all)

    override val folders: StateFlow<List<SourceFolder>> = MutableStateFlow(
        listOf(SourceFolder("F000000000000001", "Road", null)),
    )

    override val playlists: StateFlow<List<SourcePlaylist>> = MutableStateFlow(
        listOf(
            SourcePlaylist("A000000000000001", "Moods", null, idsOf { it.genre == "Ambient" || it.genre == "Jazz" }),
            SourcePlaylist("A000000000000002", "Evening", null, idsOf { it.mediaKind == "music" }.reversed().take(6)),
            SourcePlaylist("A000000000000003", "Road Trip", "F000000000000001", idsOf { it.album == "Road" || it.album == "Lantern Valley" }),
        ),
    )

    private fun idsOf(keep: (Track) -> Boolean) = all.filter(keep).map { it.id }

    override fun track(id: String): Track? = byId[id.uppercase()]

    override fun mediaItem(t: Track): MediaItem? {
        val file = tone(t) ?: return null
        val art = runCatching {
            ByteArrayOutputStream().also { cover(t, 512).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }.getOrNull()
        val meta = MediaMetadata.Builder()
            .setTitle(t.displayName)
            .setArtist(t.artist)
            .setAlbumTitle(t.album)
            .setAlbumArtist(t.albumArtist)
        if (art != null) meta.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(meta.build())
            .build()
    }

    // ---- Covers ---------------------------------------------------------------------------

    private val covers = HashMap<String, Bitmap>()

    override fun artwork(t: Track, size: Int): Any = cover(t, if (size > 256) 512 else 256)

    /** A cover drawn from the album's name: two colors and its first letter. */
    @Synchronized
    private fun cover(t: Track, size: Int): Bitmap {
        val key = "${t.mediaKind}|${t.album}|$size"
        covers[key]?.let { return it }
        val hue = (abs(t.album.hashCode()) % 360).toFloat()
        val top = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.75f))
        val bottom = Color.HSVToColor(floatArrayOf((hue + 40f) % 360f, 0.7f, 0.35f))
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        paint.color = Color.argb(225, 255, 255, 255)
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size * 0.42f
        val letter = t.album.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
        canvas.drawText(letter, size / 2f, size / 2f - (paint.descent() + paint.ascent()) / 2f, paint)
        covers[key] = bitmap
        return bitmap
    }

    // ---- Sound ----------------------------------------------------------------------------

    /** A soft tone as long as the item (a WAV file in the cache), made the first time it plays. */
    private fun tone(t: Track): File? = runCatching {
        val dir = File(context.cacheDir, "example-library").apply { mkdirs() }
        val file = File(dir, "${t.id}.wav")
        if (file.length() > 44) return@runCatching file
        val rate = 16_000
        val samples = (t.totalTime / 1000 * rate).toInt()
        val pitch = 220.0 * (1.0 + (abs(t.album.hashCode()) % 12) / 12.0) * (1.0 + t.trackNumber % 3 * 0.25)
        val data = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val s = i.toDouble() / rate
            val swell = 0.6 + 0.4 * sin(2 * PI * 0.25 * s)          // rises and falls every 4 s
            val v = (sin(2 * PI * pitch * s) * 0.08 * swell * Short.MAX_VALUE).toInt()
            data[2 * i] = (v and 0xFF).toByte()
            data[2 * i + 1] = (v shr 8 and 0xFF).toByte()
        }
        val part = File(dir, "${t.id}.part")
        RandomAccessFile(part, "rw").use { f ->
            f.setLength(0)
            fun int(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun short(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            f.write("RIFF".toByteArray()); int(36 + data.size); f.write("WAVE".toByteArray())
            f.write("fmt ".toByteArray()); int(16); short(1); short(1); int(rate); int(rate * 2); short(2); short(16)
            f.write("data".toByteArray()); int(data.size); f.write(data)
        }
        part.renameTo(file)
        file
    }.getOrNull()

    // ---- The made-up items ----------------------------------------------------------------

    private fun build(): List<Track> {
        val list = ArrayList<Track>()
        var n = 0
        fun add(fields: Map<String, Any?>) {
            n++
            val id = "D%015X".format(n)
            trackOf(mapOf("id" to id, "path" to "Example/$id.wav") + fields)?.let(list::add)
        }
        fun album(artist: String, album: String, genre: String, year: Int, songs: List<String>) =
            songs.forEachIndexed { i, song ->
                add(mapOf(
                    "name" to song, "artist" to artist, "album_artist" to artist, "album" to album,
                    "genre" to genre, "year" to year.toLong(), "track_number" to (i + 1).toLong(),
                    "total_time" to 30_000L, "media_kind" to "music",
                ))
            }
        album("Lümen", "Harbor Lights", "Ambient", 2024, listOf("First Light", "Pier Seven", "Salt Air", "Low Tide", "Harbor Lights"))
        album("Grayfield", "Lantern Valley", "Folk", 2022, listOf("Lantern Valley", "Old Mill Road", "Kettle Song", "Northbound"))
        album("Grayfield", "Road", "Folk", 2019, listOf("Mile Marker", "Two Lanes", "Home by Dark"))
        album("Example Trio", "Morning Rooms", "Jazz", 2021, listOf("Coffee at Six", "Window Seat", "Slow Stairs", "Blue Kitchen"))

        val podcast = listOf(
            Triple("Episode 4: Lighthouses", "2026-03-02T10:00:00Z", 40_000L),
            Triple("Episode 3: Night Trains", "2026-02-23T10:00:00Z", 0L),
            Triple("Episode 2: Paper Maps", "2026-02-16T10:00:00Z", 0L),
            Triple("Episode 1: Hello", "2026-02-09T10:00:00Z", 0L),
        )
        podcast.forEachIndexed { i, (title, date, place) ->
            add(mapOf(
                "name" to title, "artist" to "Example Media", "album_artist" to "Example Media",
                "album" to "Example Radio Hour", "genre" to "Podcast", "total_time" to 90_000L,
                "media_kind" to "podcast", "bookmarkable" to 1L, "bookmark_time" to place,
                "release_date" to date, "track_number" to (podcast.size - i).toLong(),
                "play_count" to (if (i == 3) 1L else 0L),
                "description" to "A made-up episode, for trying the TV screens.",
            ))
        }

        fun book(author: String, title: String, chapters: Int) = (1..chapters).forEach { c ->
            add(mapOf(
                "name" to "Chapter $c", "artist" to author, "album_artist" to author, "album" to title,
                "genre" to "Audiobook", "track_number" to c.toLong(), "total_time" to 90_000L,
                "media_kind" to "audiobook", "bookmarkable" to 1L,
            ))
        }
        book("A. Example", "The Lantern Keeper", 3)
        book("B. Sample", "Tides of Paper", 2)

        fun movie(title: String, year: Int, genre: String, place: Long, watched: Boolean) = add(mapOf(
            "name" to title, "artist" to "Example Pictures", "album" to title, "genre" to genre,
            "year" to year.toLong(), "total_time" to 60_000L, "media_kind" to "movie",
            "bookmark_time" to place, "play_count" to (if (watched) 1L else 0L),
            "description" to "A made-up film, for trying the TV screens.",
        ))
        movie("Example Film", 2023, "Drama", 0L, watched = false)
        movie("Harbor at Night", 2021, "Mystery", 25_000L, watched = false)
        movie("The Long Road", 2019, "Adventure", 0L, watched = true)
        movie("Paper Moons", 2024, "Comedy", 0L, watched = false)

        fun show(name: String, season: Int, episodes: List<String>, startedAt: Int = -1) =
            episodes.forEachIndexed { i, title ->
                add(mapOf(
                    "name" to title, "artist" to name, "album_artist" to name, "album" to "$name, Season $season",
                    "show" to name, "season" to season.toLong(), "episode_number" to (i + 1).toLong(),
                    "track_number" to (i + 1).toLong(), "genre" to "Drama", "total_time" to 60_000L,
                    "media_kind" to "tvshow", "bookmark_time" to (if (i == startedAt) 30_000L else 0L),
                    "play_count" to (if (i < startedAt) 1L else 0L),
                    "description" to "A made-up episode, for trying the TV screens.",
                ))
            }
        show("Example Show", 1, listOf("Pilot", "The Second Door", "Lanterns"), startedAt = 2)
        show("Example Show", 2, listOf("Return", "Harbor Fog"))
        show("Grey Coast", 1, listOf("Arrival", "Low Tide"))
        return list
    }
}
