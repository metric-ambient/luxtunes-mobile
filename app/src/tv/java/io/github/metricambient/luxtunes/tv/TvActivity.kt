package io.github.metricambient.luxtunes.tv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.ThemeStyle
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
import io.github.metricambient.luxtunes.ui.LuxTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The TV app's one screen. Everything is driven by the remote: the D-pad, OK, Back, and the media keys. */
class TvActivity : ComponentActivity() {
    private val app get() = application as LuxTunesApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The TV has one look: Material grey.
        app.prefs.update { if (it.themeStyle == ThemeStyle.MATERIAL) it else it.copy(themeStyle = ThemeStyle.MATERIAL) }
        TvPairing.load(applicationContext)
        TvSounds.load(applicationContext)
        // The library the screens show: the paired computer's, or the example library.
        TvSources.start(applicationContext, app.repository)
        // The screen stays on while something plays.
        lifecycleScope.launch {
            app.player.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent { LuxTheme { TvRoot() } }
    }

    override fun onStart() {
        super.onStart()
        app.player.connect()
        TvSources.refresh()
    }

    override fun onStop() {
        app.player.release()
        super.onStop()
    }
}
