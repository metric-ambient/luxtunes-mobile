package io.github.metricambient.luxtunes.tv

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The soft clicks the remote makes: one when focus moves, another when something is chosen.
 * The sounds are made here (short tones written once to the cache folder), so the app carries
 * no sound files. Settings → Click Sounds turns them off.
 */
object TvSounds {
    private const val PREFS = "tv_ui"
    private const val RATE = 44_100

    private var pool: SoundPool? = null
    private var move = 0
    private var choose = 0
    private var last = 0L
    private var lastChoice = 0L
    private lateinit var appContext: Context

    @Volatile var on: Boolean = true
        private set

    fun load(context: Context) {
        appContext = context.applicationContext
        on = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("clicks", true)
        if (pool != null) return
        val made = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        runCatching {
            move = made.load(tone(appContext, "tv-move.wav", 2_400.0, 0.018, 0.30).path, 1)
            choose = made.load(tone(appContext, "tv-choose.wav", 1_300.0, 0.035, 0.40).path, 1)
            pool = made
        }.onFailure { made.release() }
    }

    fun setOn(value: Boolean) {
        on = value
        if (::appContext.isInitialized) {
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("clicks", value).apply()
        }
    }

    /** Focus moved. */
    fun moved() = play(move, 0.35f)

    /** Something was chosen. */
    fun chosen() = play(choose, 0.45f)

    private fun play(id: Int, volume: Float) {
        val p = pool ?: return
        if (!on || id == 0) return
        // Held keys and focus landing after a choice do not stack clicks.
        val now = SystemClock.uptimeMillis()
        if (now - last < 45) return
        if (id == move && now - lastChoice < 300) return
        last = now
        if (id == choose) lastChoice = now
        p.play(id, volume, volume, 1, 0, 1f)
    }

    /** A short tone that dies away, as a WAV file (16-bit mono). */
    private fun tone(context: Context, name: String, hz: Double, seconds: Double, decay: Double): File {
        val file = File(context.cacheDir, name)
        if (file.isFile && file.length() > 44) return file
        val count = (RATE * seconds).toInt()
        val data = ByteBuffer.allocate(44 + count * 2).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + count * 2).put("WAVE".toByteArray())
        data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2)
            .putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(count * 2)
        for (i in 0 until count) {
            val t = i.toDouble() / RATE
            val fadeIn = (i / (RATE * 0.001)).coerceAtMost(1.0)            // 1 ms, so it does not pop
            val level = fadeIn * exp(-t / (seconds * decay)) * 0.6
            data.putShort((sin(2 * PI * hz * t) * level * Short.MAX_VALUE).toInt().toShort())
        }
        val part = File(file.path + ".part")
        part.writeBytes(data.array())
        part.renameTo(file)
        return file
    }
}
