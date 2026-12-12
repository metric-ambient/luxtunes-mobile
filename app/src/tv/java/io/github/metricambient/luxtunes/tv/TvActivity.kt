package io.github.metricambient.luxtunes.tv

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.ThemeStyle
import io.github.metricambient.luxtunes.tv.remote.RemoteServer
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
import io.github.metricambient.luxtunes.ui.LuxTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import kotlin.concurrent.thread

/** The TV app's one screen. Everything is driven by the remote: the D-pad, OK, Back, and the media keys. */
class TvActivity : ComponentActivity() {
    private val app get() = application as LuxTunesApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The TV has one look: Material grey.
        app.prefs.update { if (it.themeStyle == ThemeStyle.MATERIAL) it else it.copy(themeStyle = ThemeStyle.MATERIAL) }
        TvPairing.load(applicationContext)
        TvSounds.load(applicationContext)
        RemoteServer.load(applicationContext, app)
        // The library the screens show: the paired computer's, or the example library.
        TvSources.start(applicationContext, app.repository)
        TvRadio.attach(app)                   // the TV's Radio Mixes keep growing as they play
        // The screen stays on while something plays.
        lifecycleScope.launch {
            app.player.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent { LuxTheme { TvRoot() } }
        keepLastProblem()
    }

    /**
     * When the app last stopped responding (or failed in native code), Android keeps a report of
     * what each thread was doing. It is copied to the app's own folder on the TV's storage
     * (Android/data/<this app>/files/last-problem.txt), where adb can read it; nothing is sent.
     */
    private fun keepLastProblem() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val am = getSystemService(ActivityManager::class.java) ?: return
        val dir = getExternalFilesDir(null) ?: return
        thread(name = "Last problem") {
            runCatching {
                val info = am.getHistoricalProcessExitReasons(packageName, 0, 10).firstOrNull {
                    it.reason == ApplicationExitInfo.REASON_ANR || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
                } ?: return@runCatching
                val file = File(dir, "last-problem.txt")
                val heading = "${java.time.Instant.ofEpochMilli(info.timestamp)} ${info.description.orEmpty()}"
                if (file.isFile && file.bufferedReader().use { it.readLine() } == heading) return@runCatching
                val trace = info.traceInputStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return@runCatching
                file.writeText(heading + "\n\n" + trace)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.player.connect()
        TvSources.refresh()
        RemoteServer.start()
    }

    override fun onStop() {
        RemoteServer.stop()
        app.player.release()
        super.onStop()
    }
}
