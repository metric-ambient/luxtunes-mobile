package io.github.metricambient.luxtunes.tv

import android.content.Context
import io.github.metricambient.luxtunes.data.LibrarySource
import io.github.metricambient.luxtunes.data.Repository
import io.github.metricambient.luxtunes.tv.streaming.StreamingLibrary
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The library the TV shows: the paired computer's, streamed, or the example library before pairing. */
object TvSources {
    private val _current = MutableStateFlow<LibrarySource?>(null)
    val current: StateFlow<LibrarySource?> = _current.asStateFlow()
    private var started = false

    fun start(context: Context, repository: Repository) {
        if (started) return
        started = true
        val app = context.applicationContext
        fun use(computer: io.github.metricambient.luxtunes.tv.streaming.PairedComputer?) {
            val before = _current.value
            val next: LibrarySource = if (computer != null) {
                (before as? StreamingLibrary)?.takeIf { it.computer == computer } ?: StreamingLibrary(app, computer)
            } else {
                (before as? StreamingLibrary)?.clear()
                before as? DemoLibrary ?: DemoLibrary(app)
            }
            repository.source = next
            _current.value = next
        }
        use(TvPairing.paired.value)         // at once, before the player asks for anything
        MainScope().launch { TvPairing.paired.collect { use(it) } }
    }

    /** The app came to the front: see what changed on the computer. */
    fun refresh() {
        (_current.value as? StreamingLibrary)?.refresh()
    }
}
