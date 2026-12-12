package io.github.metricambient.luxtunes.tv

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.GenreCatalogue
import io.github.metricambient.luxtunes.data.OtherRadio
import io.github.metricambient.luxtunes.data.Radio
import io.github.metricambient.luxtunes.data.RadioMix
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.ui.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val scope = MainScope()

/**
 * The Radio Mix the TV made last: its title, what it started from, and its songs (for Go to
 * Radio Mix). The player keeps it growing as it plays, as on the phone.
 */
object TvRadio : OtherRadio {
    val current = MutableStateFlow<Radio?>(null)

    /** When a mix last started (elapsed time): Now Playing then shows Up Next, so the new songs are seen. */
    val started = MutableStateFlow(0L)

    private var app: LuxTunesApp? = null

    fun attach(app: LuxTunesApp) {
        this.app = app
        OtherRadio.current = this
    }

    override val trackIds: List<String>? get() = current.value?.trackIds

    override suspend fun extend(count: Int): List<Track> = withContext(Dispatchers.Default) {
        val a = app ?: return@withContext emptyList()
        val radio = current.value ?: return@withContext emptyList()
        val items = a.repository.source?.items?.value.orEmpty()
        val byId = items.associateBy { it.id }
        val added = runCatching {
            RadioMix.extend(RadioMix.Input(items, emptyList(), emptyMap(), GenreCatalogue.get(a)), radio, count)
        }.getOrDefault(emptyList()).mapNotNull { byId[it] }
        // Only if it is still the same mix (a new one may have started meanwhile).
        if (added.isNotEmpty() && current.compareAndSet(radio, radio.copy(trackIds = radio.trackIds + added.map { it.id }))) added
        else emptyList()
    }
}

/** A Radio Mix from this song (or its album or artist: `kind`), made from the TV's library, played at once. */
fun startTvRadio(app: LuxTunesApp, nav: TvNav, context: Context, seed: Track, kind: String = "song") =
    playRadio(app, context, seed, kind) { nav.go(TvPage.NowPlaying) }

/** A Radio Mix made and played (also for a phone remote); `then` runs once it plays. */
fun playRadio(app: LuxTunesApp, context: Context, seed: Track, kind: String, then: () -> Unit = {}) {
    val items = app.repository.source?.items?.value.orEmpty()
    scope.launch {
        val made = withContext(Dispatchers.Default) {
            runCatching {
                val input = RadioMix.Input(items, emptyList(), emptyMap(), GenreCatalogue.get(context))
                val byId = items.associateBy { it.id }
                val radio = RadioMix.start(input, kind, seed)
                val tracks = radio.trackIds.mapNotNull { byId[it] }
                radio.copy(trackIds = tracks.map { it.id }) to tracks
            }.getOrNull()
        }
        val tracks = made?.second.orEmpty()
        if (made == null || tracks.size < 2) {
            Toast.makeText(context, "No related songs found.", Toast.LENGTH_SHORT).show()
            return@launch
        }
        TvRadio.current.value = made.first
        val playing = app.player.state.value.currentId
        if (playing != null && tracks.any { it.id == playing }) app.player.replaceAround(tracks) else app.player.play(tracks)
        TvRadio.started.value = android.os.SystemClock.elapsedRealtime()
        then()
    }
}

/** Add to Queue: plays after the current song and anything queued before it. */
fun addToTvQueue(app: LuxTunesApp, context: Context, t: Track) = addToTvQueue(app, context, listOf(t))

fun addToTvQueue(app: LuxTunesApp, context: Context, tracks: List<Track>) {
    if (tracks.isEmpty()) return
    app.player.addToQueue(tracks)
    Toast.makeText(context, "Added to the queue.", Toast.LENGTH_SHORT).show()
}

/** Add to End of Queue: plays after everything already in the queue. */
fun addToTvQueueEnd(app: LuxTunesApp, context: Context, tracks: List<Track>) {
    if (tracks.isEmpty()) return
    app.player.addToEnd(tracks)
    Toast.makeText(context, "Added to the end of the queue.", Toast.LENGTH_SHORT).show()
}

/** The small menu a song's ⋮ button opens. */
@Composable
fun SongMenu(nav: TvNav, t: Track, close: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    Dialog(onDismissRequest = close) {
        val focus = rememberPageFocus("Menu:${t.id}", listOf("radio", "queue", "end"))
        Column(
            Modifier.width(320.dp).background(TvColors.row, RoundedCornerShape(14.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(t.displayName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(t.artist, color = TvColors.second, fontSize = 13.sp, maxLines = 1)
            Box(Modifier.padding(top = 4.dp)) {}
            if (t.mediaKind == "music") {
                TvButton("Start Radio Mix from Song", { close(); startTvRadio(app, nav, context, t) },
                    Modifier.fillMaxWidth(), focus = focus, key = "radio", wide = true)
            }
            TvButton("Add to Queue", { close(); addToTvQueue(app, context, t) }, Modifier.fillMaxWidth(), focus = focus, key = "queue", wide = true)
            TvButton("Add to End of Queue", { close(); addToTvQueueEnd(app, context, listOf(t)) }, Modifier.fillMaxWidth(),
                focus = focus, key = "end", wide = true)
        }
    }
}
