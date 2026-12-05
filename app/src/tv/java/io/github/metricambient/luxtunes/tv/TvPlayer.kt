package io.github.metricambient.luxtunes.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.app
import io.github.metricambient.luxtunes.ui.formatTime
import kotlinx.coroutines.delay

/** The remote's keys that move or choose (a key that wakes the screen is not used for anything else). */
private val MOVE_KEYS = setOf(
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back,
)

// ---- Music: Now Playing ---------------------------------------------------------------------

/**
 * Large art, the song, the artist and album, the time, and Up Next. After 30 seconds with no
 * key pressed it dims to just the art and the song, like a screen saver; any key brings it back.
 */
@Composable
fun NowPlayingPage(nav: TvNav) {
    val app = app()
    val state by app.player.state.collectAsState()
    val t = state.currentId?.let { app.repository.track(it) }

    // The list moved on to a video: show it.
    LaunchedEffect(t?.id) { if (t?.isVideo == true) nav.go(TvPage.Video) }

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            position = app.player.position
            duration = app.player.duration
            delay(500)
        }
    }

    var dimmed by remember { mutableStateOf(false) }
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(pressed) {
        delay(30_000)
        dimmed = true
    }
    val focus = rememberPageFocus("NowPlaying", listOf("play"))

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown) pressed++
                // Asleep: the first press only wakes the screen (play and pause still work).
                if (dimmed && e.key in MOVE_KEYS) {
                    if (e.type == KeyEventType.KeyDown) dimmed = false
                    true
                } else {
                    false
                }
            },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            TvArt(t, Modifier.size(420.dp).clip(RoundedCornerShape(12.dp)), size = 512)
            Spacer(Modifier.width(56.dp))
            Column(Modifier.weight(1f)) {
                Text(t?.displayName ?: "Nothing playing", color = Lux.text, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (t != null) {
                    Text(listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" — "), color = Lux.dim, fontSize = 22.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(28.dp))
                ProgressLine(if (duration > 0) position.toFloat() / duration else 0f)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(formatTime(position), color = Lux.dim, fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(duration), color = Lux.dim, fontSize = 16.sp)
                }
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvButton("Previous", { app.player.previous() }, focus = focus, key = "previous")
                    TvButton(if (state.isPlaying) "Pause" else "Play", { app.player.togglePlay() }, focus = focus, key = "play")
                    TvButton("Next", { app.player.next() }, focus = focus, key = "next")
                }
                val next = state.queue.drop(state.queueIndex + 1).take(4).mapNotNull { app.repository.track(it) }
                if (next.isNotEmpty()) {
                    Spacer(Modifier.height(32.dp))
                    Text("Up Next", color = Lux.text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    for (n in next) {
                        Text("${n.displayName}  ·  ${n.artist}", color = Lux.dim, fontSize = 17.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        // Asleep: just the art and the song, on black.
        AnimatedVisibility(dimmed, enter = fadeIn(tween(1200)), exit = fadeOut(tween(300)), modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().background(Color.Black),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TvArt(t, Modifier.size(360.dp).clip(RoundedCornerShape(12.dp)), size = 512)
                Spacer(Modifier.height(24.dp))
                Text(t?.displayName.orEmpty(), color = Color.White.copy(alpha = 0.8f), fontSize = 26.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

// ---- Video ----------------------------------------------------------------------------------

/**
 * A movie or TV episode, full screen. OK shows the controls (and, while they show, plays or
 * pauses); left goes back 10 seconds and right skips ahead 30; Back leaves, and pauses.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoPage(nav: TvNav) {
    val app = app()
    val state by app.player.state.collectAsState()
    val t = state.currentId?.let { app.repository.track(it) }

    // The list moved on to a song: Now Playing.
    LaunchedEffect(t?.id) { if (t != null && !t.isVideo) nav.go(TvPage.NowPlaying) }

    DisposableEffect(Unit) {
        onDispose {
            if (app.repository.track(app.player.state.value.currentId ?: "")?.isVideo == true) app.player.pause()
        }
    }

    var controls by remember { mutableStateOf(true) }
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(controls, state.isPlaying, pressed) {
        if (controls && state.isPlaying) {
            delay(4_000)
            controls = false
        }
    }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            position = app.player.position
            duration = app.player.duration
            delay(400)
        }
    }

    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { keys.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (controls) app.player.togglePlay() else controls = true
                        pressed++
                        true
                    }
                    Key.DirectionLeft -> {
                        app.player.seekTo((app.player.position - 10_000).coerceAtLeast(0))
                        controls = true
                        pressed++
                        true
                    }
                    Key.DirectionRight -> {
                        val end = app.player.duration
                        val to = app.player.position + 30_000
                        app.player.seekTo(if (end > 0) to.coerceAtMost(end - 1_000) else to)
                        controls = true
                        pressed++
                        true
                    }
                    Key.DirectionUp, Key.DirectionDown -> {
                        controls = true
                        pressed++
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(keys)
            .focusable(),
    ) {
        val controller = app.player.controllerOrNull
        if (state.connected && controller != null) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        useController = false           // the controls below are the app's own
                        isFocusable = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                update = { view -> view.player = controller },
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        AnimatedVisibility(controls, enter = fadeIn(tween(200)), exit = fadeOut(tween(500)), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Text(
                    t?.displayName.orEmpty(), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                        .padding(horizontal = 48.dp, vertical = 27.dp),
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                        .padding(horizontal = 48.dp, vertical = 27.dp),
                ) {
                    ProgressLine(if (duration > 0) position.toFloat() / duration else 0f)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(position), color = Color.White, fontSize = 16.sp)
                        Spacer(Modifier.weight(1f))
                        Text(
                            (if (state.isPlaying) "OK: Pause" else "OK: Play") + "    ◀ 10 seconds    30 seconds ▶",
                            color = Color.White.copy(alpha = 0.8f), fontSize = 16.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(formatTime(duration), color = Color.White, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}
