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
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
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
import io.github.metricambient.luxtunes.ui.LuxIcons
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

/** Where focus is on Now Playing: the controls hide by themselves only from the first two. */
private enum class Area { BUTTONS, BAR, MORE }

/**
 * Music playing: the album art in the bottom-left corner, the song and artist beside it, on the
 * album's own color in soft clouds.
 * - Any key shows the controls; they hide again after a few seconds of playing, or with Up.
 * - Down from the buttons is the position bar: Left and Right move through the song.
 * - Down again brings up the rest of the album and more by the artist.
 * Back leaves without stopping the music.
 */
@Composable
fun NowPlayingPage(nav: TvNav, lib: TvLibrary) {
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
    var area by remember { mutableStateOf(Area.BUTTONS) }
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(shown, pressed, state.isPlaying, area) {
        if (shown && state.isPlaying && area != Area.MORE) {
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
    val scroll = rememberScrollState()
    LaunchedEffect(area) { if (area != Area.MORE) scroll.animateScrollTo(0) }

    val album = t?.let { lib.albums.firstOrNull { a -> a.key == it.albumKey } }
    val moreAlbums = album?.let { a -> lib.artists.firstOrNull { it.first == a.artist }?.second.orEmpty().filter { it.key != a.key } }.orEmpty()

    val color by animateColorAsState(rememberAlbumColor(t), tween(800), label = "album color")
    BoxWithConstraints(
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
        val screen = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Row(
                Modifier.fillMaxWidth().height(screen).padding(start = 72.dp, end = 72.dp, top = 40.dp, bottom = 48.dp),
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
                            Controls(nav, t, state.isPlaying, state.shuffle, state.repeatMode, playButton,
                                onUp = { shown = false }, onFocus = { area = Area.BUTTONS })
                            PositionBar(position, duration, onFocus = { area = Area.BAR }) { to ->
                                app.player.seekTo(to)
                                position = to
                            }
                        }
                    }
                }
            }
            if (shown && album != null) {
                MorePanel(nav, lib, album, t, moreAlbums, onFocus = { area = Area.MORE })
            }
        }
    }
}

/** Back, Shuffle, Previous, Play/Pause, Next, and Repeat, as in the phone app; then Radio Mix and Add to Queue. */
@Composable
private fun Controls(
    nav: TvNav, t: Track?, playing: Boolean, shuffle: Boolean, repeatMode: Int, playButton: FocusRequester,
    onUp: () -> Unit, onFocus: () -> Unit,
) {
    val app = app()
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .onFocusChanged { if (it.hasFocus) onFocus() }
            .onPreviewKeyEvent { e ->
                // Up from the buttons lowers them: just the song again.
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) { onUp(); true } else false
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", 40.dp, filled = true) { nav.back() }
        Spacer(Modifier.width(6.dp))
        RoundButton(if (shuffle) LuxIcons.ShuffleOn else LuxIcons.Shuffle, "Shuffle", 42.dp, on = shuffle) { app.player.toggleShuffle() }
        RoundButton(Icons.Filled.SkipPrevious, "Previous", 44.dp, iconScale = 0.7f) { app.player.previous() }
        PlayPause(playing, Modifier.focusRequester(playButton)) { app.player.togglePlay() }
        RoundButton(Icons.Filled.SkipNext, "Next", 44.dp, iconScale = 0.7f) { app.player.next() }
        val repeatOn = repeatMode != Player.REPEAT_MODE_OFF
        RoundButton(
            when {
                repeatMode == Player.REPEAT_MODE_ONE -> LuxIcons.RepeatOneOn
                repeatOn -> LuxIcons.RepeatOn
                else -> LuxIcons.Repeat
            },
            "Repeat", 42.dp, on = repeatOn,
        ) { app.player.cycleRepeat() }
        Spacer(Modifier.weight(1f))
        if (t != null && t.mediaKind == "music") {
            LabeledButton(LuxIcons.RadioMix, "Radio Mix") { startTvRadio(app, nav, context, t) }
        }
        if (t != null) LabeledButton(Icons.AutoMirrored.Filled.QueueMusic, "Add to Queue") { addToTvQueue(app, context, t) }
    }
}

/**
 * Play/Pause, as on the phone: a solid accent circle while it has focus, and only the accent
 * ring (hollow) when focus is elsewhere, so it never looks chosen when it is not.
 */
@Composable
private fun PlayPause(playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    TvFocusable(onClick, modifier.size(56.dp), shape = CircleShape, grow = 1.1f) { focused ->
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(if (focused) Lux.accent else Color.Transparent)
                .then(if (focused) Modifier else Modifier.border(2.5.dp, Lux.accent, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play",
                tint = if (focused) Lux.onAccent else Lux.accent, modifier = Modifier.size(34.dp),
            )
        }
    }
}

/** A round control: white when focused; `on` (shuffle or repeat) in the accent with a dot under it. */
@Composable
private fun RoundButton(
    icon: ImageVector, label: String, size: Dp, modifier: Modifier = Modifier,
    filled: Boolean = false, on: Boolean = false, iconScale: Float = 0.55f, onClick: () -> Unit,
) {
    TvFocusable(onClick, modifier.size(size), shape = CircleShape, grow = 1.12f) { focused ->
        val back = when {
            focused -> Color.White
            filled -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        }
        val tint = when {
            focused -> Color.Black
            on -> Lux.accent
            else -> Color.White
        }
        Box(Modifier.fillMaxSize().background(back), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(size * iconScale))
            if (on && !focused) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).clip(CircleShape).background(Lux.accent))
            }
        }
    }
}

/** A round control with its name under it (Radio Mix, Add to Queue). */
@Composable
private fun LabeledButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        RoundButton(icon, label, 38.dp, filled = true, onClick = onClick)
        Text(label, color = Color.White.copy(alpha = 0.78f), fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
    }
}

/** The song's position. Focused, it grows a knob, and Left and Right move 10 seconds (held down: on and on). */
@Composable
private fun PositionBar(position: Long, duration: Long, onFocus: () -> Unit, seek: (Long) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || duration <= 0) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { seek((position - 10_000).coerceAtLeast(0)); true }
                    Key.DirectionRight -> { seek((position + 10_000).coerceAtMost(duration - 1_000)); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.CenterStart) {
            val width = maxWidth
            ProgressLine(
                fraction, Modifier.height(if (focused) 6.dp else 4.dp),
                color = if (focused) Lux.accent else Color.White, empty = Color.White.copy(alpha = 0.25f),
            )
            if (focused) {
                Box(Modifier.offset(x = width * fraction - 8.dp).size(16.dp).clip(CircleShape).background(Color.White))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text(formatTime(position), color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(formatTime(duration), color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
        }
    }
}

/** Below the song: the rest of its album, then more by the artist with Go to Artist. */
@Composable
private fun MorePanel(nav: TvNav, lib: TvLibrary, album: TvAlbum, t: Track?, moreAlbums: List<TvAlbum>, onFocus: () -> Unit) {
    val app = app()
    val focus = remember { PageFocus("NowPlaying:more", null) }
    Column(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.hasFocus) onFocus() }
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .padding(top = 20.dp, bottom = 36.dp),
    ) {
        Text("On This Album", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 72.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 72.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(album.tracks, key = { _, s -> s.id }) { i, s ->
                TvFocusable({ play(app, nav, album.tracks, i) }, Modifier.width(210.dp), focus, s.id, grow = 1.05f) { focused ->
                    Row(
                        Modifier.fillMaxWidth().background(if (focused) Color.White else Color.White.copy(alpha = 0.10f))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val playing = s.id == t?.id
                        Text(
                            s.displayName, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                            color = if (focused) Color.Black else if (playing) Lux.accent else Color.White,
                        )
                        Text(formatTime(s.totalTime), fontSize = 12.sp, color = if (focused) Color.DarkGray else TvColors.second,
                            modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
        Text("More by ${album.artist}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 72.dp, top = 14.dp))
        Row(Modifier.padding(start = 72.dp, top = 10.dp)) {
            TvButton("Go to Artist", { nav.go(TvPage.Artist(album.artist)) }, focus = focus, key = "artist", small = true)
        }
        if (moreAlbums.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 72.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(moreAlbums, key = { it.key }) { a ->
                    TvCard(a.name, a.first.year.takeIf { it > 0 }?.toString(), a.first, { nav.go(TvPage.Album(a.key)) },
                        focus, a.key, Modifier.width(130.dp))
                }
            }
        }
        @Suppress("UNUSED_EXPRESSION") lib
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
            is ImageRequest -> {
                val request = art.newBuilder().size(96).allowHardware(false).build()
                ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }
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
