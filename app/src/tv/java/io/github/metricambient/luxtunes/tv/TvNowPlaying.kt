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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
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
import io.github.metricambient.luxtunes.data.Lyrics
import io.github.metricambient.luxtunes.data.SkipSegment
import io.github.metricambient.luxtunes.data.SponsorSkips
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.LuxIcons
import io.github.metricambient.luxtunes.ui.app
import io.github.metricambient.luxtunes.ui.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How dark the filter over the album's color is, so the art and the words stay in front. */
private const val DIM = 0.55f


/** Where focus is on Now Playing: the controls hide by themselves only from the first two. */
private enum class Area { BUTTONS, BAR, QUEUE, MORE }

/**
 * Music playing: the album art in the bottom-left corner, the song and artist beside it, on the
 * album's own color in soft clouds, with timed lyrics above the song when it has them.
 * - While the controls are hidden, a key only brings them back: Down with the position bar
 *   chosen, Up, Left, or Right with Play/Pause chosen; OK also pauses (or plays).
 * - They hide again after a while of playing (longer once a key has been pressed), or with Up.
 * - Down from the buttons is the position bar: Left and Right move through the song.
 * - Down again brings up what plays next (and what played before), and more by the artist.
 * Back leaves without stopping the music.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingPage(nav: TvNav, lib: TvLibrary) {
    val app = app()
    val state by app.player.state.collectAsState()
    val t = state.currentId?.let { app.repository.track(it) }

    // The list moved on to a video: show it.
    LaunchedEffect(t?.id) { if (t?.isVideo == true) nav.go(TvPage.Video) }

    val fileLyrics by app.repository.fileLyrics.collectAsState()
    val found = t?.id?.let { fileLyrics[it] }
    val lyrics = remember(t?.id, t?.syncedLyrics, t?.lyrics, found) {
        t?.let { Lyrics.parse(it.syncedLyrics) ?: Lyrics.parse(it.lyrics ?: found) }
    }

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lyrics != null) {
        while (true) {
            position = app.player.position
            duration = app.player.duration
            delay(if (lyrics != null) 200 else 500)       // lyrics follow closely
        }
    }

    var shown by remember { mutableStateOf(true) }
    var area by remember { mutableStateOf(Area.BUTTONS) }
    var reveal by remember { mutableStateOf(Area.BUTTONS) }      // where focus goes when the controls appear
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(shown, pressed, state.isPlaying, area) {
        if (shown && state.isPlaying && (area == Area.BUTTONS || area == Area.BAR)) {
            delay(if (pressed == 0) 6_000 else 15_000)
            shown = false
        }
    }
    val holder = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    val bar = remember { FocusRequester() }
    LaunchedEffect(shown, reveal) {
        delay(60)
        runCatching {
            when {
                !shown -> { area = Area.BUTTONS; holder.requestFocus() }
                reveal == Area.BAR -> bar.requestFocus()
                else -> playButton.requestFocus()
            }
        }
    }
    // The page scrolls itself by where focus is: the song and its controls; the queue with room
    // under it and the start of what follows; or all the way down for the artist's albums.
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    var queueEnd by remember { mutableIntStateOf(0) }
    LaunchedEffect(area, queueEnd, scroll.maxValue) {
        val to = when (area) {
            Area.BUTTONS, Area.BAR -> 0
            Area.QUEUE -> scroll.maxValue.coerceAtMost(queueEnd + with(density) { 110.dp.roundToPx() })
            Area.MORE -> scroll.maxValue
        }
        scroll.animateScrollTo(to)
    }

    val album = t?.let { lib.album(it.albumKey) }?.takeIf { it.kind == "music" }
    val upNext = remember { PageFocus("NowPlaying:more", null) }
    // A Radio Mix just started (here, from another page, or from a phone): Up Next comes up,
    // with the next song chosen, so the new queue is seen.
    val mixStarted by TvRadio.started.collectAsState()
    LaunchedEffect(mixStarted) {
        if (mixStarted == 0L || android.os.SystemClock.elapsedRealtime() - mixStarted > 5_000) return@LaunchedEffect
        shown = true
        delay(250)                 // after the controls have taken focus on appearing
        if (!upNext.enter()) { delay(300); upNext.enter() }
    }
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
                if (shown) return@onPreviewKeyEvent false
                // The first press only shows the controls (OK also pauses or plays).
                when (e.key) {
                    Key.DirectionDown -> reveal = Area.BAR
                    Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight -> reveal = Area.BUTTONS
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        reveal = Area.BUTTONS
                        app.player.togglePlay()
                        TvSounds.chosen()
                    }
                    else -> return@onPreviewKeyEvent false
                }
                shown = true
                true
            }
            .focusRequester(holder)
            .focusable(),
    ) {
        val screen = maxHeight
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides rememberCalmScrolling()) {
                    Row(
                        Modifier.fillMaxWidth().height(screen).padding(start = 72.dp, end = 72.dp, top = 40.dp, bottom = 48.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        TvArt(t, Modifier.size(260.dp).shadow(18.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)), size = 512)
                        Spacer(Modifier.width(36.dp))
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                if (lyrics != null) TimedLyrics(lyrics, position)
                            }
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
                                    PositionBar(position, duration, Modifier.focusRequester(bar), onFocus = { area = Area.BAR },
                                        onDown = { upNext.enter() },
                                        marks = if (t?.mediaKind == "podcast") SponsorSkips.segmentsOf(t) else emptyList()) { to ->
                                        app.player.seekTo(to)
                                        position = to
                                    }
                                }
                            }
                        }
                    }
                    if (shown && t != null) {
                        val radio by TvRadio.current.collectAsState()
                        MorePanel(
                            nav, state.queue, state.queueIndex, album, moreAlbums, upNext,
                            inRadio = state.currentId != null && radio?.trackIds?.contains(state.currentId) == true,
                            onQueue = { area = Area.QUEUE }, onMore = { area = Area.MORE }, queueEnd = { queueEnd = it },
                        )
                    }
                }
            }
        }
    }
}

/** Back, Shuffle, Previous, Play/Pause, Next, and Repeat, as in the phone app; then Radio Mix. */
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
            if (on) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).clip(CircleShape)
                    .background(if (focused) Color.Black else Lux.accent))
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
private fun PositionBar(
    position: Long, duration: Long, modifier: Modifier, onFocus: () -> Unit, onDown: () -> Boolean,
    marks: List<SkipSegment> = emptyList(), seek: (Long) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .onFocusChanged {
                if (it.isFocused && !focused) TvSounds.moved()
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> duration > 0 && run { TvSounds.moved(); seek((position - 10_000).coerceAtLeast(0)); true }
                    Key.DirectionRight -> duration > 0 && run { TvSounds.moved(); seek((position + 10_000).coerceAtMost(duration - 1_000)); true }
                    Key.DirectionDown -> onDown()        // to what plays next, not just the nearest thing below
                    else -> false
                }
            }
            .then(modifier)
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.CenterStart) {
            val width = maxWidth
            ProgressLine(
                fraction, Modifier.height(if (focused) 6.dp else 4.dp),
                color = if (focused) Lux.accent else Color.White, empty = Color.White.copy(alpha = 0.25f),
            )
            // Sponsor segments, shaded.
            if (duration > 0) for (m in marks) {
                val a = (m.startMs.toFloat() / duration).coerceIn(0f, 1f)
                val b = (m.endMs.toFloat() / duration).coerceIn(0f, 1f)
                if (b > a) Box(Modifier.offset(x = width * a).width(width * (b - a)).height(10.dp).background(Lux.accent.copy(alpha = 0.35f)))
            }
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

/**
 * Below the song: the play queue, from the song after this one (earlier ones are to the left),
 * then more by the artist with Go to Artist and Go to Album, then the artist's other albums.
 * Each row keeps its own place: Down from the queue goes to Go to Artist, and Down from the
 * buttons to the first album, wherever the row above was.
 */
@Composable
private fun MorePanel(
    nav: TvNav, queue: List<String>, at: Int, album: TvAlbum?, moreAlbums: List<TvAlbum>, focus: PageFocus,
    inRadio: Boolean, onQueue: () -> Unit, onMore: () -> Unit, queueEnd: (Int) -> Unit,
) {
    val app = app()
    val scope = rememberCoroutineScope()
    val total = queue.size
    val next = (at + 1).coerceAtMost(total - 1).coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = next)
    val buttons = remember { PageFocus("NowPlaying:buttons", "artist") }
    val radioButton = remember { PageFocus("NowPlaying:radio", "radio") }
    val firstAlbum = moreAlbums.firstOrNull()?.key
    val albums = remember(firstAlbum) { PageFocus("NowPlaying:albums", firstAlbum) }
    val albumRow = rememberLazyListState()
    // Down from the position bar lands on the next song.
    LaunchedEffect(at, total) {
        if (total > 0) focus.noteFocus("q:$next")
        list.scrollToItem(next)
    }
    fun keys(up: () -> Boolean, down: () -> Boolean) = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.DirectionUp -> up()
            Key.DirectionDown -> down()
            else -> false
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .padding(top = 20.dp, bottom = 36.dp),
    ) {
        Column(
            Modifier
                .onFocusChanged { if (it.hasFocus) onQueue() }
                .onGloballyPositioned { queueEnd((it.positionInParent().y + it.size.height).toInt()) },
        ) {
            Text(if (at + 1 < total) "Up Next" else "Played", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 72.dp))
            // Playing a Radio Mix: Go to Radio Mix under the heading (Down from it goes to the queue).
            if (inRadio) {
                TvButton("Go to Radio Mix", { nav.go(TvPage.Radio) },
                    Modifier.padding(start = 72.dp, top = 10.dp).then(keys(up = { false }, down = { focus.enter() })),
                    focus = radioButton, key = "radio", small = true)
            }
            LazyRow(
                modifier = keys(up = { inRadio && radioButton.enter() }, down = { album != null && buttons.enter() }),
                state = list,
                contentPadding = PaddingValues(horizontal = 72.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(queue, key = { i, id -> "$i:$id" }) { i, id ->
                    val s = app.repository.track(id)
                    TvFocusable({ app.player.skipToQueueItem(i) }, Modifier.width(230.dp), focus, "q:$i", grow = 1.05f) { focused ->
                        Column(
                            Modifier.fillMaxWidth().background(if (focused) Color.White else Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            val playing = i == at
                            Text(
                                s?.displayName ?: "", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                                color = if (focused) Color.Black else if (playing) Lux.accent else if (i < at) Color.White.copy(alpha = 0.6f) else Color.White,
                            )
                            Text(
                                listOfNotNull(s?.artist?.ifBlank { null }, s?.let { formatTime(it.totalTime) }).joinToString(" · "),
                                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (focused) Color.DarkGray else TvColors.second,
                            )
                        }
                    }
                }
            }
        }
        if (album != null) {
            Text("More by ${album.artist}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 72.dp, top = 14.dp))
            Row(
                Modifier
                    .padding(start = 72.dp, top = 10.dp)
                    .onFocusChanged { if (it.hasFocus) onMore() }
                    .then(keys(up = { focus.enter() }, down = { firstAlbum != null && albums.enter() })),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvButton("Go to Artist", { nav.go(TvPage.Artist(album.artist)) }, focus = buttons, key = "artist", small = true)
                TvButton("Go to Album", { nav.go(TvPage.Album(album.key)) }, focus = buttons, key = "album", small = true)
            }
            if (moreAlbums.isNotEmpty()) {
                LazyRow(
                    state = albumRow,
                    contentPadding = PaddingValues(horizontal = 72.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier
                        .onFocusChanged {
                            if (it.hasFocus) onMore()
                            else if (firstAlbum != null) {
                                // Next time the row starts at its first album again.
                                albums.noteFocus(firstAlbum)
                                scope.launch { albumRow.scrollToItem(0) }
                            }
                        }
                        .then(keys(up = { buttons.enter() }, down = { false })),
                ) {
                    items(moreAlbums, key = { it.key }) { a ->
                        TvCard(a.name, a.first.year.takeIf { it > 0 }?.toString(), a.cover, { nav.go(TvPage.Album(a.key)) },
                            albums, a.key, Modifier.width(130.dp))
                    }
                }
            }
        }
    }
}

/** Timed lyrics: the line being sung, with the two before it and three after, dimmer. */
@Composable
private fun TimedLyrics(lines: List<Lyrics.Line>, position: Long) {
    val now = Lyrics.lineAt(lines, position)
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in now - 2..now + 3) {
            val line = lines.getOrNull(i)
            val current = i == now
            Text(
                line?.text?.ifBlank { "♪" } ?: "", maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontSize = if (current) 26.sp else 19.sp,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                color = Color.White.copy(alpha = if (current) 1f else if (i < now) 0.35f else 0.5f),
            )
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
