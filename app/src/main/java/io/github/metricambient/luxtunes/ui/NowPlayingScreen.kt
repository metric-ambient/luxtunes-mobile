package io.github.metricambient.luxtunes.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.Track
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import io.github.metricambient.luxtunes.data.SponsorSkips
import androidx.compose.ui.graphics.Brush
import io.github.metricambient.luxtunes.data.ThemeStyle
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.automirrored.filled.List
import io.github.metricambient.luxtunes.data.Chapters
import io.github.metricambient.luxtunes.data.SponsorFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NowPlayingScreen(nav: NavHostController) {
    val app = app()
    val library by app.repository.state.collectAsState()
    val state by app.player.state.collectAsState()
    val fileLyrics by app.repository.fileLyrics.collectAsState()
    val ratingsNow by app.repository.ratingsNow.collectAsState()
    val eq by app.repository.equalizer.collectAsState()
    var eqPopup by remember { mutableStateOf(false) }
    if (eqPopup) EqualizerPopup(nav) { eqPopup = false }
    val track = state.currentId?.let { library.byId[it] ?: app.repository.track(it) }      // (early: before the library is in)
    // A movie or TV episode belongs in the video screen.
    LaunchedEffect(track?.id) {
        if (track?.isVideo == true) nav.navigate(Routes.VIDEO) { popUpTo(Routes.NOW) { inclusive = true } }
    }
    var overlay by remember { mutableStateOf(false) }       // the lyrics over the art
    val hasLyrics = track != null && (track.lyrics != null || fileLyrics[track.id] != null || track.syncedLyrics != null)
    var noLyricsAt by remember { mutableLongStateOf(0L) }     // when "No lyrics for this song" was last asked for
    var noLyrics by remember { mutableStateOf(false) }
    LaunchedEffect(noLyricsAt) {
        if (noLyricsAt == 0L) return@LaunchedEffect
        noLyrics = true
        delay(1_500)
        noLyrics = false
    }
    // Tapping the art (or the space around it): the lyrics, or a word that there are none.
    val tapArt: () -> Unit = {
        if (track != null) {
            if (hasLyrics) {
                overlay = !overlay
            } else {
                noLyricsAt = System.nanoTime()
            }
        }
    }
    // Back (the arrow or the phone's) shrinks Now Playing into the floating player.
    BackHandler { Morph.close(nav) }
    var artShown by remember { mutableStateOf(true) }      // false when the window has no room for it

    // Position, polled while this screen is showing.
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val settings by app.prefs.settings.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            position = app.player.position
            duration = app.player.duration
            delay(if (overlay && settings.followLyrics) 100 else 400)      // lyrics follow closely
        }
    }

    // An audiobook's or podcast's chapters, read from its file (two or more to be worth showing).
    val chapters by produceState(emptyList<SponsorFinder.Chapter>(), track?.id) {
        val t = track
        value = if (t == null || t.mediaKind !in setOf("audiobook", "podcast")) emptyList() else withContext(Dispatchers.IO) {
            app.repository.fileOf(t)?.takeIf { it.isFile }?.let { Chapters.read(it, t.totalTime) }.orEmpty()
                .filter { it.endMs > it.startMs }.takeIf { it.size >= 2 }.orEmpty()
        }
    }
    var chapterList by remember { mutableStateOf(false) }
    if (chapterList && track != null && chapters.isNotEmpty()) {
        ChapterList(chapters, position + track.startTime, close = { chapterList = false }) { ms ->
            app.player.seekTo((ms - track.startTime).coerceAtLeast(0))
            position = (ms - track.startTime).coerceAtLeast(0)
            chapterList = false
        }
    }

    // The pieces of the screen, arranged below by orientation.
    val bottomBar: @Composable () -> Unit = {
        // Back at the left, the ⋮ menu at the right, the song's actions between
        Row(
            Modifier.fillMaxWidth().height(BOTTOM_BAR).background(Lux.bottomBar).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Get Info for the song (Back is the phone's own Back).
            IconButton(onClick = { track?.let { Dialogs.show(DialogRequest.Info(listOf(it.id))) } }, enabled = track != null) {
                Icon(infoIcon(), "Get Info", tint = Lux.icon)
            }
            if (chapters.isNotEmpty()) {
                // An audiobook or podcast with chapters: the chapter list, to go to one.
                IconButton(onClick = { chapterList = true }) {
                    Icon(Icons.AutoMirrored.Filled.List, "Chapters", tint = Lux.icon)
                }
            } else if (track != null) {
                // A Radio Mix from this song (it carries on playing, first in the mix).
                IconButton(onClick = { startRadio(app, nav, "song", track) }) {
                    Icon(LuxIcons.RadioMix, "Start Radio Mix from Song", tint = Lux.icon)
                }
            }
            SleepTimerBadge(alwaysShow = true)
            IconButton(onClick = { eqPopup = true }) {
                Icon(Icons.Filled.Equalizer, if (eq.on) "Equalizer (on)" else "Equalizer", tint = if (eq.on) Lux.accent else Lux.icon)
            }
            if (track != null) {
                IconButton(onClick = { Dialogs.show(DialogRequest.AddToPlaylist(listOf(track.id))) }) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to Playlist", tint = Lux.icon)
                }
            }
            // The queue opens over Now Playing, so Back comes back here. While a Radio Mix
            // plays, it is the Radio Mix screen instead.
            val radio by app.radio.radio.collectAsState()
            val onRadio = state.currentId != null && state.currentId in radio?.trackIds.orEmpty()
            IconButton(onClick = { nav.go(if (onRadio) Routes.RADIO else Routes.QUEUE) }) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, "Play Queue - Up Next", tint = Lux.icon)
            }
            val menu = mutableListOf<Pair<String, () -> Unit>>()
            if (track != null) {
                if (chapters.isNotEmpty()) menu += "Chapters…" to { chapterList = true }
                menu += "Start Radio Mix from Song" to { startRadio(app, nav, "song", track) }
                menu += "Go to Album" to { nav.upTo(track, album = true) }
                menu += "Go to Artist" to { nav.upTo(track, album = false) }
                menu += "Add to Playlist…" to { Dialogs.show(DialogRequest.AddToPlaylist(listOf(track.id))) }
                menu += "Set EQ…" to { Dialogs.show(DialogRequest.SetEq(listOf(track.id), track.displayName)) }
                menu += "Delete from Phone" to { Dialogs.show(DialogRequest.Delete(listOf(track.id))) }
            }
            menu += sleepTimerMenu()
            menu += "Add Folder to Library…" to { AddFolder.show() }
            menu += "Search" to { nav.goFromNowPlaying(Routes.SEARCH) }
            menu += "Rescan Device" to { Notice.show("Looking for a new sync…"); app.repository.refreshAsync() }
            // Settings opens over Now Playing, so Back comes back here.
            menu += "Settings" to { nav.go(Routes.SETTINGS) }
            MoreMenu(menu)
        }
    }
    val titleBlock: @Composable () -> Unit = {
        // The song on its own line, artist / album below it
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            ScrollingText(track?.displayName ?: "Not playing", Lux.text, 22.sp)
            if (track != null) ScrollingText("${track.artist} / ${track.album}", Lux.dim, 15.sp)
        }
    }
    // The stars, always shown: with the controls, or on the art (shaded) when there is no room beside it.
    val ratingBar: @Composable (Modifier, Boolean) -> Unit = { place, shaded ->
        // Settings → Appearance → Hide Ratings: none (their room stays empty, so the art does not move).
        if (track != null && !settings.hideRatings) Box(
            place.then(if (shaded) Modifier.background(Lux.shade) else Modifier).padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            // A tapped rating shows at once, before the library has caught up.
            val now = ratingsNow[track.id]
            StarRating(
                now ?: track.rating, if (now != null) false else track.ratingComputed,
                onRate = { app.repository.setRating(track.id, it) },
            )
        }
    }
    // ratingInside: the rating sits on the art; otherwise the layout puts it full width elsewhere.
    val artwork: @Composable (Dp, Boolean) -> Unit = { size, ratingInside ->
        // Art; tap it for the lyrics
        Box(
            Modifier.size(size)
                .onGloballyPositioned { Morph.nowArt = it.boundsInRoot() }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { tapArt() },
        ) {
            Artwork(track, Modifier.fillMaxSize(), noteSize = minOf(220.dp, size * 0.6f))
            if (overlay && track != null && hasLyrics) {
                Box(Modifier.fillMaxSize().background(Lux.shade)) {
                    // Room at the bottom for the stars only when they're on the art.
                    LyricsView(
                        track.id, track.lyrics ?: fileLyrics[track.id], track.syncedLyrics, position, settings.followLyrics,
                        bottomSpace = if (ratingInside) 64.dp else 0.dp,
                    )
                }
            }
            if (noLyrics) {
                Text(
                    "No lyrics for this song", color = Lux.text, fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Lux.shade)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            if (ratingInside && track != null) ratingBar(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), true)
        }
    }
    val controls: @Composable () -> Unit = {
        // Controls
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleButton(
                if (state.shuffle) LuxIcons.ShuffleOn else LuxIcons.Shuffle, "Shuffle", state.shuffle,
            ) { app.player.toggleShuffle() }
            SkipButton(Icons.Filled.SkipPrevious, "Previous", forward = false) { app.player.previous() }
            PlayPauseButton(state.isPlaying) { app.player.togglePlay() }
            SkipButton(Icons.Filled.SkipNext, "Next", forward = true) { app.player.next() }
            val repeatOn = state.repeatMode != Player.REPEAT_MODE_OFF
            ToggleButton(
                when {
                    state.repeatMode == Player.REPEAT_MODE_ONE -> LuxIcons.RepeatOneOn
                    repeatOn -> LuxIcons.RepeatOn
                    else -> LuxIcons.Repeat
                },
                "Repeat", repeatOn,
            ) { app.player.cycleRepeat() }
        }
    }
    // A podcast's sponsor segments, shaded on the bar.
    SponsorSkips.changed.collectAsState().value
    val sponsorMarks = if (track?.mediaKind == "podcast") SponsorSkips.segmentsOf(track) else emptyList()
    val seekBar: @Composable () -> Unit = {
        // Seek bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shown = if (dragging) (dragValue * duration).toLong() else position
            Text(formatTime(shown), color = Lux.text, fontSize = 18.sp, modifier = Modifier.width(64.dp))
            val start = track?.startTime ?: 0L
            fun part(ms: Long) = if (duration > 0) ((ms - start).toFloat() / duration).coerceIn(0f, 1f) else 0f
            ScrubBar(
                fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                fine = isLongForm(track, duration),
                onScrub = { f -> dragging = f != null; if (f != null) dragValue = f },
                onSeek = { f ->
                    app.player.seekTo((f * duration).toLong())
                    position = (f * duration).toLong()
                },
                marks = sponsorMarks.map { part(it.startMs) to part(it.endMs) },
                ticks = chapters.map { part(it.startMs) },
                modifier = Modifier.weight(1f),
            )
            Text(
                formatTime(duration), color = Lux.text, fontSize = 18.sp,
                textAlign = TextAlign.End, modifier = Modifier.width(64.dp),
            )
        }
    }

    // Split screen and small windows: the art shrinks first, then goes; the controls always stay.
    // Tapping the art, or the empty space around it, shows the lyrics over the art. The stars
    // are always shown: with the controls, or (landscape, with no room there) on the art.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val toggleOverlay = Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
    ) { tapArt() }
    var sideRoom by remember { mutableStateOf(true) }        // landscape: room for the rating beside the art
    // Hidden while it opens out of the floating player (the card and art grow over it), then fades in.
    Column(Modifier.fillMaxSize().graphicsLayer { alpha = Morph.contentAlpha() }.background(Lux.background)) {
        if (landscape) {
            // Art on the right at full height; everything else to its left; the bar below both.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val art = minOf(maxHeight, maxWidth - CONTROLS_WIDTH)
                val showArt = art >= MIN_ART
                LaunchedEffect(showArt) { artShown = showArt }
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        titleBlock()
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().then(toggleOverlay), contentAlignment = Alignment.BottomCenter) {
                            val room = maxHeight >= RATING_HEIGHT
                            SideEffect { sideRoom = room }
                            if (room) ratingBar(Modifier.fillMaxWidth(), false)
                        }
                        WifiSyncBar(nav)
                        controls()
                        seekBar()
                        Spacer(Modifier.height(8.dp))
                    }
                    if (showArt) artwork(art, !sideRoom && art >= RATING_ART)
                }
            }
            bottomBar()
        } else {
            // The song, the art, the stars, the controls, and the position sit together at the
            // bottom, evenly spaced; what room is left over stays empty at the top.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).then(toggleOverlay), contentAlignment = Alignment.BottomCenter) {
                val fits = minOf(maxWidth, maxHeight - TITLE_ROOM)
                val showArt = fits >= MIN_ART
                LaunchedEffect(showArt) { artShown = showArt }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    titleBlock()
                    Spacer(Modifier.height(8.dp))
                    if (showArt) artwork(fits, false)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (!settings.hideRatings) ratingBar(Modifier.fillMaxWidth(), false) else Spacer(Modifier.height(RATING_HEIGHT))
            Spacer(Modifier.height(4.dp))
            WifiSyncBar(nav)
            controls()
            seekBar()
            Spacer(Modifier.height(16.dp))
            bottomBar()
        }
    }
}

/** A Wi-Fi sync or a podcast download running: its bar, between the rating and the controls. Tapping it opens its screen. */
@Composable
private fun WifiSyncBar(nav: NavHostController) {
    SyncBar({ r -> nav.goFromNowPlaying(r) }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
}

/** Shuffle or repeat: in the accent color with a dot under it when on. */
@Composable
internal fun ToggleButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { role = Role.Switch; contentDescription = label + if (on) ", on" else ", off" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (on) Lux.accent else Lux.icon, modifier = Modifier.size(30.dp))
        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(6.dp).clip(CircleShape).background(Lux.accent))
    }
}

/**
 * Play/pause. Dark and Light: an accent ring with a soft glow around it. Material: the
 * solid button as before (accent while playing, grey while paused).
 */
@Composable
internal fun PlayPauseButton(playing: Boolean, onClick: () -> Unit) {
    val material = Lux.style == ThemeStyle.MATERIAL
    val accent = Lux.accent
    Box(
        Modifier
            .size(96.dp)
            .then(
                if (material) Modifier
                else Modifier.drawBehind {
                    // The glow: fading out from just inside the ring to well beyond it.
                    drawCircle(
                        Brush.radialGradient(
                            0.55f to accent.copy(alpha = 0.45f), 1f to Color.Transparent,
                            center = center, radius = size.minDimension * 0.75f,
                        ),
                        radius = size.minDimension * 0.75f,
                    )
                }
            )
            .clip(CircleShape)
            .background(if (!material) Lux.background else if (playing) accent else Lux.dim)
            .then(if (material) Modifier else Modifier.border(3.dp, accent, CircleShape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            if (playing) "Pause" else "Play",
            tint = when {
                !material -> accent
                playing -> Lux.onAccent
                else -> Lux.background
            },
            modifier = Modifier.size(62.dp),
        )
    }
}

/**
 * Previous or Next: a tap skips; holding it down rewinds or fast-forwards through the
 * song (2 s every 150 ms, about 13× speed) until let go.
 */
@Composable
private fun SkipButton(icon: ImageVector, label: String, forward: Boolean, onTap: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .semantics { role = Role.Button; contentDescription = label }
            .pointerInput(forward) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { },              // (so a hold isn't also a tap)
                    onPress = {
                        val scan = scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            while (true) {
                                val end = app.player.duration
                                val to = app.player.position + if (forward) 2_000 else -2_000
                                app.player.seekTo(if (end > 0) to.coerceIn(0, end - 500) else to.coerceAtLeast(0))
                                delay(150)
                            }
                        }
                        tryAwaitRelease()
                        scan.cancel()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Lux.icon, modifier = Modifier.size(56.dp))
    }
}

/** The song's name and artist above the art. */
private val TITLE_ROOM = 76.dp
/** Below this the art isn't worth showing. */
private val MIN_ART = 120.dp
/** Art smaller than this gets the rating below it instead of on it. */
private val RATING_ART = 280.dp
private val RATING_HEIGHT = 56.dp
/** What the controls need beside the art in landscape. */
private val CONTROLS_WIDTH = 344.dp

/**
 * Go to the song's album or artist the way the library is laid out, so Back goes up:
 * album → its artist → the main screen. An artist or album page already under Now
 * Playing is kept (with its scroll position); anything else above the main screen goes.
 */
private fun NavHostController.upTo(track: Track, album: Boolean) {
    fun arg(e: NavBackStackEntry, key: String) = e.arguments?.getString(key).orEmpty()
    fun isAlbum(e: NavBackStackEntry) = e.destination.route == "album/{key}" && arg(e, "key") == track.albumKey
    fun isArtist(e: NavBackStackEntry) = e.destination.route == "group/{kind}/{name}" &&
        arg(e, "kind") in listOf("artist", "trackartist") &&
        (arg(e, "name").equals(track.browseArtist, ignoreCase = true) || arg(e, "name").equals(track.artist, ignoreCase = true) ||
            track.artists.any { arg(e, "name").equals(it, ignoreCase = true) })
    fun wanted(e: NavBackStackEntry) = if (album) isAlbum(e) else isArtist(e)

    if (currentBackStackEntry?.destination?.route == Routes.NOW) popBackStack()
    while (true) {
        val top = currentBackStackEntry ?: break
        if (top.destination.route == Routes.HOME || wanted(top) || (album && isArtist(top))) break
        if (!popBackStack()) break
    }
    val top = currentBackStackEntry
    if (top != null && wanted(top)) return
    if (top?.destination?.route == Routes.HOME && track.browseArtist.isNotBlank()) {
        val library = (context.applicationContext as LuxTunesApp).repository.state.value
        navigate(Routes.artist(library.artistPageFor(track)))
    }
    if (album) navigate(Routes.album(track.albumKey))
}

/** An item's chapters, the one playing marked; tapping one goes to its start. */
@Composable
private fun ChapterList(chapters: List<SponsorFinder.Chapter>, atMs: Long, close: () -> Unit, go: (Long) -> Unit) {
    val playing = chapters.indexOfLast { it.startMs <= atMs }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (playing - 2).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Chapters") },
        text = {
            LazyColumn(state = list, modifier = Modifier.heightIn(max = 420.dp)) {
                itemsIndexed(chapters) { i, c ->
                    val now = i == playing
                    Row(
                        Modifier.fillMaxWidth().clickable { go(c.startMs) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", color = if (now) Lux.accent else Lux.dim, fontSize = 14.sp, modifier = Modifier.width(36.dp))
                        Text(
                            c.title.ifBlank { "Chapter ${i + 1}" }, color = if (now) Lux.accent else Lux.text, fontSize = 16.sp,
                            fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text(formatTime(c.startMs), color = Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}
