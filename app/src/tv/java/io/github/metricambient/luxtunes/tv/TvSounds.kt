package io.github.metricambient.luxtunes.tv

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import androidx.compose.ui.input.key.Key

/**
 * The system's own navigation sound, the one the TV's home screen and other apps make as focus
 * moves. The same sound is played when something is chosen. The TV's own setting for system
 * sounds turns it off.
 */
object TvSounds {
    private var audio: AudioManager? = null
    private var direction = AudioManager.FX_FOCUS_NAVIGATION_DOWN
    private var last = 0L
    private var lastChoice = 0L

    fun load(context: Context) {
        audio = context.applicationContext.getSystemService(AudioManager::class.java)
    }

    /** The direction key just pressed, so the sound for that direction is played. */
    fun noteKey(key: Key) {
        direction = when (key) {
            Key.DirectionUp -> AudioManager.FX_FOCUS_NAVIGATION_UP
            Key.DirectionDown -> AudioManager.FX_FOCUS_NAVIGATION_DOWN
            Key.DirectionLeft -> AudioManager.FX_FOCUS_NAVIGATION_LEFT
            Key.DirectionRight -> AudioManager.FX_FOCUS_NAVIGATION_RIGHT
            else -> return
        }
    }

    /** Focus moved (not when it lands on a page just opened by a choice). */
    fun moved() {
        if (SystemClock.uptimeMillis() - lastChoice < 400) return
        play()
    }

    /** Something was chosen: the same sound. */
    fun chosen() {
        play()
        lastChoice = SystemClock.uptimeMillis()
    }

    private fun play() {
        val a = audio ?: return
        // Held keys do not stack sounds.
        val now = SystemClock.uptimeMillis()
        if (now - last < 60) return
        last = now
        a.playSoundEffect(direction)
    }
}
