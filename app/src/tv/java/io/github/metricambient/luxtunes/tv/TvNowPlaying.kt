package io.github.metricambient.luxtunes.tv

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.github.metricambient.luxtunes.data.AccentPicker
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.app
import io.github.metricambient.luxtunes.ui.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How dark the filter over the album's color is, so the art and the words stay in front. */
private const val DIM = 0.55f

/** The remote's keys that move or choose: while the controls are hidden, these only bring them back. */
private val MOVE_KEYS = setOf(
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter,
)

/**
 * Music playing: the album art in the bottom-left corner, the song and artist beside it, on the
 * album's own color in soft clouds. The controls (Back, Shuffle, Previous, Play/Pause, Next,
 * Repeat, and the position) show when a key is pressed and hide again after a few seconds of
 * playing. Back leaves without stopping the music.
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

    var shown by remember { mutableStateOf(true) }
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(shown, pressed, state.isPlaying) {
        if (shown && state.isPlaying) {
            delay(5_000)
            shown = false
        }
    }
    val holder = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    LaunchedEffect(shown) {
        delay(60)
        runCatching { if (shown) playButton.requestFocus() else holder.requestFocus() }
    }

    val color by animateColorAsState(rememberAlbumColor(t), tween(800), label = "album color")
    Box(
        Modifier
            .fillMaxSize()
            .background(color)
            .drawBehind { clouds() }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                pressed++
                if (!shown) {
                    shown = true
                    e.key in MOVE_KEYS      // the first press only shows the controls
                } else {
                    false
                }
            }
            .focusRequester(holder)
            .focusable(),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 72.dp, end = 72.dp, top = 40.dp, bottom = 48.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            TvArt(t, Modifier.size(260.dp).shadow(18.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)), size = 512)
            Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f)) {
                Text(t?.displayName ?: "Nothing playing", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (t != null) {
                    Text(listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" — "),
                        color = Color.White.copy(alpha = 0.78f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp))
                }
                AnimatedVisibility(
                    shown,
                    enter = fadeIn(tween(200)) + expandVertically(tween(250)),
                    exit = fadeOut(tween(400)) + shrinkVertically(tween(450)),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", 40.dp, filled = true) { nav.back() }
                            Spacer(Modifier.width(8.dp))
                            RoundButton(Icons.Filled.Shuffle, "Shuffle", 40.dp, on = state.shuffle) { app.player.toggleShuffle() }
                            RoundButton(Icons.Filled.SkipPrevious, "Previous", 42.dp) { app.player.previous() }
                            RoundButton(
                                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (state.isPlaying) "Pause" else "Play", 52.dp, main = true,
                                modifier = Modifier.focusRequester(playButton),
                            ) { app.player.togglePlay() }
                            RoundButton(Icons.Filled.SkipNext, "Next", 42.dp) { app.player.next() }
                            RoundButton(
                                if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                "Repeat", 40.dp, on = state.repeatMode != Player.REPEAT_MODE_OFF,
                            ) { app.player.cycleRepeat() }
                        }
                        ProgressLine(
                            if (duration > 0) position.toFloat() / duration else 0f,
                            Modifier.padding(top = 14.dp), color = Color.White, empty = Color.White.copy(alpha = 0.25f),
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text(formatTime(position), color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text(formatTime(duration), color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

/** A round control: white when focused; `main` (Play/Pause) is always light; `on` shows in the accent. */
@Composable
private fun RoundButton(
    icon: ImageVector, label: String, size: Dp, modifier: Modifier = Modifier,
    main: Boolean = false, filled: Boolean = false, on: Boolean = false, onClick: () -> Unit,
) {
    TvFocusable(onClick, modifier.size(size), shape = CircleShape, grow = 1.12f) { focused ->
        val back = when {
            focused -> Color.White
            main -> Color.White.copy(alpha = 0.85f)
            filled -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        }
        val tint = when {
            focused || main -> Color.Black
            on -> Lux.accent
            else -> Color.White
        }
        Box(Modifier.fillMaxSize().background(back), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(size * 0.5f))
        }
    }
}

/** Soft light and dark patches over the album's color, then the dimming filter. */
private fun DrawScope.clouds() {
    fun patch(x: Float, y: Float, r: Float, c: Color) = drawRect(
        Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(size.width * x, size.height * y), radius = size.width * r),
    )
    patch(0.15f, 0.2f, 0.45f, Color.White.copy(alpha = 0.16f))
    patch(0.85f, 0.3f, 0.4f, Color.Black.copy(alpha = 0.35f))
    patch(0.6f, 0.9f, 0.45f, Color.White.copy(alpha = 0.10f))
    patch(0.35f, 0.65f, 0.3f, Color.Black.copy(alpha = 0.25f))
    drawRect(Color.Black.copy(alpha = DIM))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)), startY = size.height * 0.45f))
}

/** The album's own color, taken from its art (Material grey while there is none). */
@Composable
private fun rememberAlbumColor(t: Track?): Color {
    val context = LocalContext.current
    val source = app().repository.source
    val art = remember(t?.id, t?.album) { t?.let { source?.artwork(it, 128) } }
    val color by produceState(Lux.background, art) {
        val bitmap: Bitmap? = when (art) {
            null -> null
            is Bitmap -> art
            else -> {
                val request = ImageRequest.Builder(context).data(art).size(96).allowHardware(false).build()
                ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }
        }
        value = bitmap?.let { withContext(Dispatchers.Default) { colorOf(it) } }?.let { Color(it) } ?: Lux.background
    }
    return color
}

/** The cover's most telling color, or its average when it has none. */
private fun colorOf(bitmap: Bitmap): Int {
    val small = Bitmap.createScaledBitmap(bitmap, 48, 48, true)
    val pixels = IntArray(48 * 48)
    small.getPixels(pixels, 0, 48, 0, 0, 48, 48)
    AccentPicker.pick(pixels, 0xFF000000.toInt())?.let { return it }
    var r = 0L; var g = 0L; var b = 0L
    for (p in pixels) { r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF }
    val n = pixels.size
    return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
}
