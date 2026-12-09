package io.github.metricambient.luxtunes

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.metricambient.luxtunes.data.Podcasts
import io.github.metricambient.luxtunes.data.Prefs
import io.github.metricambient.luxtunes.data.RadioStore
import io.github.metricambient.luxtunes.data.Repository
import io.github.metricambient.luxtunes.data.SavedMixes
import io.github.metricambient.luxtunes.data.UsbState
import io.github.metricambient.luxtunes.data.WifiSync
import io.github.metricambient.luxtunes.playback.DeviceWatch
import io.github.metricambient.luxtunes.playback.PlayerConnection
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import io.github.metricambient.luxtunes.ui.ArtFetcher
import io.github.metricambient.luxtunes.ui.ArtKeyer
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.PlayChoices
import io.github.metricambient.luxtunes.ui.LuxPalette

class LuxTunesApp : Application(), ImageLoaderFactory {
    lateinit var prefs: Prefs
        private set
    lateinit var repository: Repository
        private set
    lateinit var player: PlayerConnection
        private set
    lateinit var radio: RadioStore
        private set
    lateinit var mixes: SavedMixes
        private set

    override fun onCreate() {
        super.onCreate()
        io.github.metricambient.luxtunes.data.AppLog.attach(this)   // the app's logs, and crashes
        prefs = Prefs(this)
        PlayChoices.load(this)       // each screen's Shuffle switch and shuffle-by choice
        WifiSync.load(this)          // Wi-Fi sync on or off, and the paired computer
        mixes = SavedMixes(this)
        io.github.metricambient.luxtunes.data.SponsorSkips.attach(this)
        repository = Repository(this, prefs, mixes)
        Podcasts.attach(this, repository)   // reads the subscriptions; goes online only on a tap
        io.github.metricambient.luxtunes.data.SponsorScan.watch(this)   // follows Skip Sponsored
        player = PlayerConnection(this)
        radio = RadioStore(this, repository, mixes)
        prefs.current.let { Lux.use(LuxPalette(it.themeStyle, it.colors, it.autoAccent)) }
        UsbState.watch(this) { repository.transferMode = it }
        // Settings → Playback: play on connect, and High Priority Mode.
        DeviceWatch.start(this)
        MainScope().launch {
            prefs.settings.map { it.highPriority }.distinctUntilChanged().collect {
                DeviceWatch.setHighPriority(this@LuxTunesApp, it)
            }
        }
        // Check for a new sync whenever the app comes to the front.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repository.refreshAsync()
            }
        })
    }

    /** Pictures: album covers, falling back to the art inside the song file. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(ArtKeyer())
            add(ArtFetcher.Factory())
        }
        .build()
}
