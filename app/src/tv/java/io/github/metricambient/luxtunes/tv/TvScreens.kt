package io.github.metricambient.luxtunes.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import io.github.metricambient.luxtunes.data.ProblemReport
import io.github.metricambient.luxtunes.ui.LIBRARIES
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.metricambient.luxtunes.BuildConfigInfo
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.SourceFolder
import io.github.metricambient.luxtunes.data.SourcePlaylist
import io.github.metricambient.luxtunes.data.ThemeColors
import io.github.metricambient.luxtunes.data.ThemeStyle
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.fold
import io.github.metricambient.luxtunes.data.shuffleGroups
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.LuxIcons
import io.github.metricambient.luxtunes.ui.UpdateCheck
import io.github.metricambient.luxtunes.ui.UpdateDialogs
import io.github.metricambient.luxtunes.ui.app
import io.github.metricambient.luxtunes.ui.formatLength
import io.github.metricambient.luxtunes.ui.formatTime
import io.github.metricambient.luxtunes.ui.plural
import io.github.metricambient.luxtunes.tv.streaming.StreamingLibrary
import io.github.metricambient.luxtunes.pairing.PairingMath
import io.github.metricambient.luxtunes.tv.remote.RemoteServer
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

private val RAIL = 72.dp            // the side bar, closed
private val RAIL_OPEN = 225.dp      // the side bar while it has focus

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvRoot() {
    val app = app()
    val nav = remember { TvNav() }
    val source by TvSources.current.collectAsState()
    val none = remember { MutableStateFlow(emptyList<Track>()) }
    val items by (source?.items ?: none).collectAsState()
    // Grouped and sorted away from the screen's thread; the last one stays on screen meanwhile.
    val lib by produceState(remember { TvLibrary(emptyList()) }, items) {
        value = withContext(Dispatchers.Default) { TvLibrary(items) }
    }
    val pages = rememberSaveableStateHolder()

    val activity = LocalContext.current as? android.app.Activity
    // Back is handled here, before focus sees it (otherwise it first moves focus out of a group
    // of controls, and only a second press goes back).
    val goBack: () -> Unit = {
        when {
            nav.stack.size > 1 -> nav.back()
            TvBack.home?.invoke() == true -> {}
            else -> activity?.finish()
        }
    }
    BackHandler(enabled = nav.stack.size > 1) { nav.back() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberCalmScrolling()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Lux.background)
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown) TvSounds.noteKey(e.key)
                    if (e.key != Key.Back) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyUp) goBack()
                    true
                },
        ) {
            val page = nav.page
            pages.SaveableStateProvider(page.toString()) {
                when (page) {
                    TvPage.Home -> HomePage(nav, lib)
                    is TvPage.Album -> lib.album(page.key)?.let { WithRail(nav) { AlbumPage(nav, it) } } ?: Gone(nav)
                    is TvPage.Artist -> WithRail(nav) { ArtistPage(nav, lib, page.name) }
                    is TvPage.Show -> lib.show(page.name)?.let { ShowPage(nav, it) } ?: Gone(nav)
                    is TvPage.Item -> app.repository.track(page.id)?.let { ItemPage(nav, lib, it, page.albumKey) } ?: Gone(nav)
                    is TvPage.Folder -> WithRail(nav) { FolderPage(nav, page.id) }
                    is TvPage.Playlist -> WithRail(nav) { PlaylistPage(nav, page.id) }
                    TvPage.NowPlaying -> NowPlayingPage(nav, lib)
                    TvPage.Radio -> WithRail(nav) { RadioPage(nav) }
                    TvPage.About -> AboutPage()
                    TvPage.Video -> VideoPage(nav)
                    TvPage.Pair -> PairPage(nav)
                }
            }
            (source as? StreamingLibrary)?.let { StreamingStatus(nav, it, empty = items.isEmpty()) }
        // Playing stopped on an error: find out whether the computer still answers.
        PhonePairing()
        val failed = app.player.state.collectAsState().value.failed
        LaunchedEffect(failed) { if (failed) (source as? StreamingLibrary)?.lost() }
        }
    }
    UpdateDialogs()
}

/** Loading the library, or the computer cannot be reached, or no longer knows this TV. */
@Composable
private fun StreamingStatus(nav: TvNav, library: StreamingLibrary, empty: Boolean) {
    val app = app()
    val status by library.status.collectAsState()
    var dismissed by remember(status) { mutableStateOf(false) }
    val name = library.computer.name
    when (val s = status) {
        StreamingLibrary.Status.Loading -> if (empty) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Loading the library from “$name”…", color = TvColors.second, fontSize = 18.sp)
            }
        }
        StreamingLibrary.Status.Unreachable -> if (!dismissed) AlertDialog(
            onDismissRequest = { dismissed = true },
            title = { Text("Cannot reach “$name”.") },
            text = { Text("Open LuxTunes on it, and check that TV Streaming is on in Preferences → Network.") },
            confirmButton = { TextButton(onClick = { library.refresh() }) { Text("Try Again") } },
            dismissButton = { TextButton(onClick = { dismissed = true; nav.go(TvPage.Pair) }) { Text("Choose Another Computer") } },
        )
        StreamingLibrary.Status.Stopped -> if (!dismissed) AlertDialog(
            onDismissRequest = { dismissed = true },
            title = { Text("“$name” stopped answering.") },
            text = { Text("The music stopped because LuxTunes on that computer was closed, or the computer is asleep or off the network. Open LuxTunes on it, then choose Try Again.") },
            confirmButton = { TextButton(onClick = { library.refresh(); app.player.retry() }) { Text("Try Again") } },
            dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Close") } },
        )
        StreamingLibrary.Status.Forgotten -> if (!dismissed) AlertDialog(
            onDismissRequest = { dismissed = true },
            title = { Text("“$name” no longer knows this TV.") },
            text = { Text("Pair it again: on the computer, open LuxTunes and choose Preferences → Network → Pair a TV….") },
            confirmButton = { TextButton(onClick = { dismissed = true; TvPairing.forget(); nav.go(TvPage.Pair) }) { Text("Pair Again") } },
            dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Not Now") } },
        )
        is StreamingLibrary.Status.Failed -> if (!dismissed) AlertDialog(
            onDismissRequest = { dismissed = true },
            title = { Text("The library could not be loaded.") },
            text = { Text("“$name” answered something this app does not understand (${s.why}). Update LuxTunes on the computer and this app.") },
            confirmButton = { TextButton(onClick = { library.refresh() }) { Text("Try Again") } },
            dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Close") } },
        )
        StreamingLibrary.Status.Ready -> {}
    }
}

/** A phone asking to pair: the code to type on it, and "Remember this phone". */
@Composable
private fun PhonePairing() {
    val ask by RemoteServer.ask.collectAsState()
    val keep by RemoteServer.rememberNext.collectAsState()
    val a = ask ?: return
    Dialog(onDismissRequest = { RemoteServer.cancelAsk() }) {
        val focus = rememberPageFocus("PhonePair:${a.code}", listOf("remember", "cancel"))
        Column(
            Modifier.width(460.dp).background(TvColors.row, RoundedCornerShape(14.dp)).padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Pair “${a.phone}”", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text("Enter this code on the phone:", color = TvColors.second, fontSize = 15.sp)
            Text(PairingMath.showCode(a.code), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            TvFocusable({ RemoteServer.rememberNext.value = !keep }, Modifier.fillMaxWidth(), focus, "remember",
                shape = RoundedCornerShape(10.dp), grow = 1.02f) { focused ->
                Row(
                    Modifier.fillMaxWidth().background(if (focused) TvColors.focus else Color.Transparent).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (keep) Lux.accent else Color.Transparent)
                            .border(2.dp, if (focused) Color.Black else Color.White, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (keep) Icon(Icons.Filled.Check, null, tint = Lux.onAccent, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.padding(start = 14.dp)) {
                        Text("Remember this phone", fontSize = 16.sp, color = if (focused) TvColors.onFocus else Color.White)
                        Text("It can connect again without a code, and rename and delete playlists", fontSize = 12.sp, color = if (focused) Color.DarkGray else TvColors.second)
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp)) { TvButton("Cancel", { RemoteServer.cancelAsk() }, focus = focus, key = "cancel") }
        }
    }
}

/** Something that is no longer in the library: go back. */
@Composable
private fun Gone(nav: TvNav) {
    LaunchedEffect(Unit) { nav.back() }
}

// ---- Playing ------------------------------------------------------------------------------

/**
 * Play `list` from `start`, and show Now Playing (or the video). A song that is already
 * playing from this same list just shows Now Playing, without starting again; from any other
 * list it starts again, with that list as the queue.
 */
fun play(app: LuxTunesApp, nav: TvNav, list: List<Track>, start: Int = 0) {
    if (list.isEmpty()) return
    val at = start.coerceIn(0, list.lastIndex)
    val t = list[at]
    if (!t.isVideo && app.player.isPlayingFrom(list.map { it.id }, t.id)) {
        nav.go(TvPage.NowPlaying)
        return
    }
    app.player.play(list, at)
    nav.go(if (t.isVideo) TvPage.Video else TvPage.NowPlaying)
}

fun shuffle(app: LuxTunesApp, nav: TvNav, list: List<Track>) {
    if (list.isEmpty()) return
    app.player.shuffle(list)
    nav.go(TvPage.NowPlaying)
}

// ---- Home: the side bar and a section ------------------------------------------------------

private enum class Section(val label: String, val icon: ImageVector) {
    SEARCH("Search", Icons.Filled.Search),
    MUSIC("Music", Icons.Filled.MusicNote),
    MOVIES("Movies", Icons.Filled.Movie),
    SHOWS("TV Shows", Icons.Filled.Tv),
    PODCASTS("Podcasts", Icons.Filled.Mic),
    BOOKS("Audiobooks", Icons.Filled.Book),
    SETTINGS("Settings", Icons.Filled.Settings),
}

/** What Back does on the home page (the side bar first); null when it is not on screen. */
private object TvBack {
    var home: (() -> Boolean)? = null
}

/** The section on screen: the side bar enters it with Right. */
private class SectionEntry {
    var focus: PageFocus? = null
    /** Back within the section first (true when it did something). */
    var back: (() -> Boolean)? = null
    fun enter(): Boolean = focus?.enter() == true
}

/** Settings asked for from another page's side bar: the home page opens on it. */
object TvHome {
    var settings = false
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HomePage(nav: TvNav, lib: TvLibrary) {
    val app = app()
    val state by app.player.state.collectAsState()
    // `section` shows: moving through the side bar shows each section on the way. `used` is the
    // section last gone into (or chosen with OK); Now Playing from the side bar puts it back first,
    // so Back from there returns to it, not to a section only passed on the way.
    var section by rememberSaveable { mutableStateOf(Section.MUSIC) }
    var used by rememberSaveable { mutableStateOf(Section.MUSIC) }
    var railOpen by remember { mutableStateOf(false) }
    // Settings chosen from another page's side bar.
    LaunchedEffect(Unit) {
        if (TvHome.settings) {
            TvHome.settings = false
            section = Section.SETTINGS
            used = Section.SETTINGS
        }
    }
    val entry = remember { SectionEntry() }
    val railChosen = remember { FocusRequester() }

    // Only sections with something in them (Search, Music, and Settings always).
    val shown = Section.entries.filter {
        when (it) {
            Section.MOVIES -> lib.movies.isNotEmpty()
            Section.SHOWS -> lib.shows.isNotEmpty()
            Section.PODCASTS -> lib.podcasts.isNotEmpty()
            Section.BOOKS -> lib.audiobooks.isNotEmpty()
            else -> true
        }
    }
    // Back from a section goes to the side bar first; from there it leaves the app.
    BackHandler(enabled = !railOpen) { runCatching { railChosen.requestFocus() } }
    // Back: to the top of a scrolled list first (Music), then to the side bar; from there it leaves the app.
    SideEffect {
        TvBack.home = { !railOpen && (entry.back?.invoke() == true || runCatching { railChosen.requestFocus() }.isSuccess) }
    }
    DisposableEffect(Unit) { onDispose { TvBack.home = null } }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(start = RAIL)) {
            SectionContent(nav, lib, section, entry, autoFocus = !railOpen)
        }

        val width by animateDpAsState(if (railOpen) RAIL_OPEN else RAIL, label = "rail")
        val current = state.currentId?.let { app.repository.track(it) }
        Column(
            Modifier
                .fillMaxHeight()
                .width(width)
                .then(if (railOpen) Modifier.shadow(24.dp) else Modifier)
                .background(TvColors.rail)
                .onFocusChanged {
                    if (!it.hasFocus && railOpen) used = section          // left the side bar into the section
                    railOpen = it.hasFocus
                }
                .focusProperties { enter = { railChosen } }
                .focusGroup()
                .onPreviewKeyEvent { e ->
                    // Right from the side bar goes back to where you were in the section.
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) entry.enter() else false
                }
                .padding(horizontal = 14.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Now Playing is at the top, a press or two from any section.
            if (current != null) {
                RailNowPlaying(current, open = railOpen) {
                    section = used
                    nav.go(if (current.isVideo) TvPage.Video else TvPage.NowPlaying)
                }
                Spacer(Modifier.height(10.dp))
            }
            val choose = { s: Section -> section = s; used = s; entry.enter() }
            for (s in shown.filter { it != Section.SETTINGS }) {
                RailItem(s.label, s.icon, open = railOpen, chosen = section == s,
                    modifier = if (section == s) Modifier.focusRequester(railChosen) else Modifier,
                    onFocused = { section = s }) { choose(s) }
            }
            Spacer(Modifier.weight(1f))
            RailItem(Section.SETTINGS.label, Section.SETTINGS.icon, open = railOpen, chosen = section == Section.SETTINGS,
                modifier = if (section == Section.SETTINGS) Modifier.focusRequester(railChosen) else Modifier,
                onFocused = { section = Section.SETTINGS }) { choose(Section.SETTINGS) }
        }
    }
}

/**
 * An album, artist, playlist, or folder page with a small side bar: Now Playing at the top and
 * Settings at the bottom (Left reaches it, as on the home page).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WithRail(nav: TvNav, content: @Composable () -> Unit) {
    val app = app()
    val state by app.player.state.collectAsState()
    val current = state.currentId?.let { app.repository.track(it) }
    var open by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(start = RAIL)) { content() }
        val width by animateDpAsState(if (open) RAIL_OPEN else RAIL, label = "rail")
        Column(
            Modifier
                .fillMaxHeight()
                .width(width)
                .then(if (open) Modifier.shadow(24.dp) else Modifier)
                .background(TvColors.rail)
                .onFocusChanged { open = it.hasFocus }
                .focusProperties { enter = { first } }
                .focusGroup()
                .padding(horizontal = 14.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (current != null) {
                Box(Modifier.focusRequester(first)) {
                    RailNowPlaying(current, open = open) { nav.go(if (current.isVideo) TvPage.Video else TvPage.NowPlaying) }
                }
            }
            Spacer(Modifier.weight(1f))
            RailItem(Section.SETTINGS.label, Section.SETTINGS.icon, open = open, chosen = false,
                modifier = if (current == null) Modifier.focusRequester(first) else Modifier, onFocused = {}) {
                TvHome.settings = true
                nav.home()
            }
        }
    }
}

/** A section in the side bar: chosen as soon as focus moves to it (`onFocused`). */
@Composable
private fun RailItem(
    label: String, icon: ImageVector, open: Boolean, chosen: Boolean, modifier: Modifier = Modifier,
    onFocused: () -> Unit, choose: () -> Unit,
) {
    TvFocusable(onClick = choose, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(50), grow = 1.02f, onFocused = onFocused) { focused ->
        Row(
            Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(if (focused) TvColors.focus else Color.Transparent)
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = when {
                focused -> TvColors.onFocus
                chosen -> Lux.accent
                else -> TvColors.second
            }
            Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
            if (open) {
                Spacer(Modifier.width(14.dp))
                Text(label, color = tint, fontSize = 15.sp, maxLines = 1,
                    fontWeight = if (focused || chosen) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

/** The song playing, at the bottom of the side bar: its cover in an accent ring. */
@Composable
private fun RailNowPlaying(t: Track, open: Boolean, onClick: () -> Unit) {
    TvFocusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(50), grow = 1.02f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) TvColors.focus else Color.Transparent).padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(Lux.accent).padding(2.dp).clip(CircleShape)) {
                TvArt(t, Modifier.fillMaxSize(), size = 128)
            }
            if (open) {
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.displayName, color = if (focused) TvColors.onFocus else Color.White, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = if (focused) Color.DarkGray else TvColors.second, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SectionContent(nav: TvNav, lib: TvLibrary, section: Section, entry: SectionEntry, autoFocus: Boolean) {
    val holder = rememberSaveableStateHolder()
    // Leaving Search for another section clears it (going to a result and back keeps it).
    val previous = remember { arrayOf(section) }
    LaunchedEffect(section) {
        if (previous[0] == Section.SEARCH && section != Section.SEARCH) holder.removeState(Section.SEARCH.name)
        previous[0] = section
    }
    holder.SaveableStateProvider(section.name) {
        when (section) {
            Section.MUSIC -> MusicSection(nav, lib, entry, autoFocus)
            Section.MOVIES -> {
                val focus = sectionFocus("Movies", lib.movies.map { it.id }, entry, autoFocus)
                CoverGrid(focus, lib.movies, { it.id }, "No movies yet. Add them in LuxTunes on the computer.") { t ->
                    TvCard(t.displayName, t.year.takeIf { it > 0 }?.toString(), t, { nav.go(TvPage.Item(t.id, null)) },
                        focus, t.id, marks = t)
                }
            }
            Section.SHOWS -> {
                val focus = sectionFocus("Shows", lib.shows.map { it.name }, entry, autoFocus)
                CoverGrid(focus, lib.shows, { it.name }, "No TV shows yet.") { show ->
                    TvCard(show.name, plural(show.seasons.size, "season"), show.seasons.first().first,
                        { nav.go(TvPage.Show(show.name)) }, focus, show.name)
                }
            }
            Section.PODCASTS -> {
                val focus = sectionFocus("Podcasts", lib.podcasts.map { it.key }, entry, autoFocus)
                CoverGrid(focus, lib.podcasts, { it.key }, "No podcasts yet.") { a ->
                    TvCard(a.name, a.artist, a.first, { nav.go(TvPage.Album(a.key)) }, focus, a.key)
                }
            }
            Section.BOOKS -> {
                val focus = sectionFocus("Books", lib.audiobooks.map { it.key }, entry, autoFocus)
                CoverGrid(focus, lib.audiobooks, { it.key }, "No audiobooks yet.") { a ->
                    TvCard(a.name, a.artist, a.first, { nav.go(TvPage.Album(a.key)) }, focus, a.key)
                }
            }
            Section.SEARCH -> SearchSection(nav, lib, entry, autoFocus)
            Section.SETTINGS -> SettingsSection(nav, entry, autoFocus)
        }
    }
}

/** A section's focus, which the side bar enters with Right. */
@Composable
private fun sectionFocus(page: String, keys: List<String>, entry: SectionEntry, autoFocus: Boolean): PageFocus {
    val focus = rememberPageFocus("Home:$page", keys, auto = autoFocus)
    entry.focus = focus
    entry.back = null
    return focus
}

// ---- Music: Playlists, Albums, and Artists ------------------------------------------------

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MusicSection(nav: TvNav, lib: TvLibrary, entry: SectionEntry, autoFocus: Boolean) {
    val app = app()
    var view by rememberSaveable { mutableStateOf("Playlists") }
    val source = app.repository.source
    val allPlaylists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val allFolders by (source?.folders ?: remember { MutableStateFlow(emptyList<SourceFolder>()) }).collectAsState()
    val (folders, playlists) = remember(allFolders, allPlaylists, lib) { musicPlaylists(allFolders, allPlaylists) { app.repository.track(it) } }
    val views = listOf("Playlists", "Artists", "Albums")
    val keys = when (view) {
        "Playlists" -> folders.filter { it.parent == null }.map { "f:${it.id}" } + playlists.filter { it.folder == null }.map { "p:${it.id}" }
        "Artists" -> lib.artists.map { it.first }
        else -> lib.albums.map { it.key }
    }
    val focus = sectionFocus("Music", keys + views.map { "view:$it" } + "all", entry, autoFocus)
    val holder = rememberSaveableStateHolder()
    val grids = remember { HashMap<String, LazyGridState>() }
    val grid = grids.getOrPut(view) { LazyGridState() }
    val scope = rememberCoroutineScope()
    // Back while down in the grid: up to the top, on the chosen view's button (then Back goes to the side bar).
    entry.back = {
        val at = TvFocus.last[focus.page]
        if (at == null || at.startsWith("view:") || at == "all") false
        else {
            scope.launch {
                grid.scrollToItem(0)
                focus.noteFocus("view:$view")
                withFrameNanos { }
                focus.enter()
            }
            true
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 27.dp)) {
        Row(Modifier.focusRestorer().padding(start = 36.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in views) TvButton(v, { view = v }, focus = focus, key = "view:$v", chosen = view == v, small = true, onFocused = { view = v })
            TvButton("Shuffle All", { shuffle(app, nav, lib.songs) }, focus = focus, key = "all", small = true)
        }
        holder.SaveableStateProvider(view) {
            when (view) {
                "Playlists" -> PlaylistGrid(nav, null, folders, playlists, focus, grid)
                "Artists" -> CoverGrid(focus, lib.artists, { it.first }, "No artists yet.", grid) { (artist, albums) ->
                    TvCard(artist, plural(albums.size, "album"), albums.first().cover, { nav.go(TvPage.Artist(artist)) },
                        focus, artist, round = true)
                }
                else -> CoverGrid(focus, lib.albums, { it.key }, "No music yet.", grid) { a ->
                    TvCard(a.name, a.artist, a.cover, { nav.go(TvPage.Album(a.key)) }, focus, a.key)
                }
            }
        }
    }
}

private const val COLUMNS = 5

/**
 * Covers in rows of five; a sentence instead when there is nothing. Up and Down keep the column:
 * a row not on screen yet is scrolled in first, so focus does not settle on the first cover
 * that appears in it.
 */
@Composable
private fun <T> CoverGrid(
    focus: PageFocus, list: List<T>, key: (T) -> String, empty: String,
    state: LazyGridState = rememberLazyGridState(), card: @Composable (T) -> Unit,
) {
    if (list.isEmpty()) {
        Text(empty, color = TvColors.second, fontSize = 16.sp, modifier = Modifier.padding(start = 36.dp, top = 27.dp))
        return
    }
    val scope = rememberCoroutineScope()
    val index = remember(list) { HashMap<String, Int>(list.size * 2).apply { list.forEachIndexed { i, t -> put(key(t), i) } } }
    val moving = remember { arrayOfNulls<Job>(1) }
    val heading = remember { intArrayOf(-1) }

    suspend fun bring(to: Int) {
        focus.noteFocus(key(list[to]))
        // A cover already laid out is scrolled to by focus itself; one that is not, a row first.
        val info = state.layoutInfo
        if (info.visibleItemsInfo.none { it.index == to }) {
            val row = (info.visibleItemsInfo.firstOrNull()?.size?.height ?: 0) + info.mainAxisItemSpacing
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: 0
            if (row > 0) state.animateScrollBy(if (to >= first) row.toFloat() else -row.toFloat())
        }
        withFrameNanos { }
        if (!focus.enter()) {
            withFrameNanos { }
            focus.enter()
        }
    }

    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(COLUMNS),
        contentPadding = PaddingValues(start = 36.dp, top = 20.dp, end = 30.dp, bottom = 27.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val step = when (e.key) {
                    Key.DirectionDown -> COLUMNS
                    Key.DirectionUp -> -COLUMNS
                    else -> return@onPreviewKeyEvent false
                }
                val from = if (moving[0]?.isActive == true) heading[0]
                    else TvFocus.last[focus.page]?.let { index[it] } ?: return@onPreviewKeyEvent false
                var to = from + step
                if (to < 0) return@onPreviewKeyEvent false           // up from the top row: what is above the grid
                if (to > list.lastIndex) {
                    if (from / COLUMNS == list.lastIndex / COLUMNS) return@onPreviewKeyEvent true
                    to = list.lastIndex                             // a shorter last row: its last cover
                }
                heading[0] = to
                moving[0]?.cancel()
                moving[0] = scope.launch { bring(to) }
                true
            },
    ) {
        items(list, key = key) { card(it) }
    }
}

@Composable
private fun PlaylistGrid(
    nav: TvNav, parent: String?, folders: List<SourceFolder>, playlists: List<SourcePlaylist>, focus: PageFocus,
    state: LazyGridState = rememberLazyGridState(),
) {
    val app = app()
    val tiles: List<Any> = folders.filter { it.parent == parent }.sortedBy { fold(it.name) } +
        playlists.filter { it.folder == parent }.sortedBy { fold(it.name) }
    CoverGrid(focus, tiles, { if (it is SourceFolder) "f:${it.id}" else "p:${(it as SourcePlaylist).id}" }, "No playlists here.", state) { tile ->
        when (tile) {
            is SourceFolder -> {
                val inside = folders.count { it.parent == tile.id } + playlists.count { it.folder == tile.id }
                Column {
                    TvFocusable({ nav.go(TvPage.Folder(tile.id)) }, Modifier.fillMaxWidth(), focus, "f:${tile.id}", outline = true) {
                        Box(Modifier.fillMaxWidth().background(TvColors.chip).padding(vertical = 44.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Folder, null, tint = TvColors.second, modifier = Modifier.size(56.dp))
                        }
                    }
                    Text(tile.name, color = Color.White, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                    Text(plural(inside, "item"), color = TvColors.second, fontSize = 12.sp)
                }
            }
            is SourcePlaylist -> {
                // The first song with art stands for the playlist; with none, a pastel color.
                val cover = tile.trackIds.asSequence().mapNotNull { app.repository.track(it) }.firstOrNull { hasArt(it) }
                TvCard(tile.name, plural(tile.trackIds.size, "song"), cover, { nav.go(TvPage.Playlist(tile.id)) }, focus, "p:${tile.id}",
                    fallback = if (cover == null) pastelFor(tile.id) else null)
            }
        }
    }
}

// ---- Pages you open --------------------------------------------------------------------------


/** A button on a list page's left side; `key` is also its place in the page's focus. */
private class SideButton(val key: String, val label: String, val short: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * Left from a list beside a page's buttons: focus goes to the button `to` gives (null: Left as
 * usual), not past the buttons to the side bar. Only while what has focus passes `from` (not a
 * row's ⋮ button, whose Left goes to its own row).
 */
private fun Modifier.leftTo(
    page: String, focus: PageFocus, scope: CoroutineScope, to: () -> String?,
    from: (String?) -> Boolean = { it?.startsWith("menu:") != true },
): Modifier = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionLeft) return@onPreviewKeyEvent false
    val key = to() ?: return@onPreviewKeyEvent false
    if (!from(TvFocus.last[page])) return@onPreviewKeyEvent false
    scope.launch {
        focus.noteFocus(key)
        withFrameNanos { }
        if (!focus.enter()) {
            withFrameNanos { }
            focus.enter()
        }
    }
    true
}

/**
 * An album, podcast, audiobook, or playlist: the cover, its name and a line under it, and
 * Play (and Shuffle, and `more` buttons) on the left; the list on the right, numbered when
 * `numbers` is given. `artists`: each song's artist under its name (playlists, Radio Mixes,
 * and albums by more than one artist).
 */
@Composable
private fun ListPage(
    nav: TvNav, page: String, cover: Track?, title: String, line: String, tracks: List<Track>,
    dates: Boolean = false, numbers: List<String>? = null, fallback: Color? = null,
    onPlay: (Int) -> Unit, onShuffle: (() -> Unit)?, more: List<SideButton> = emptyList(),
    artists: Boolean = tracks.mapTo(HashSet()) { it.artist }.size > 1,
) {
    val app = app()
    val state by app.player.state.collectAsState()
    app.repository.placesChanged.collectAsState().value
    val focus = rememberPageFocus(page, listOf("play", "shuffle") + more.map { it.key } + tracks.map { it.id })
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxSize().padding(horizontal = 60.dp, vertical = 36.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(
            Modifier
                .width(255.dp)
                .onPreviewKeyEvent { e ->
                    // Right from the last button in its row (Play → Shuffle, and along the small
                    // buttons): the first song, at the top of the list.
                    if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionRight) return@onPreviewKeyEvent false
                    val last = setOfNotNull(if (onShuffle != null) "shuffle" else "play", more.lastOrNull()?.key)
                    if (TvFocus.last[page] !in last || tracks.isEmpty()) return@onPreviewKeyEvent false
                    scope.launch {
                        list.scrollToItem(0)
                        focus.noteFocus(tracks.first().id)
                        withFrameNanos { }
                        if (!focus.enter()) {
                            withFrameNanos { }
                            focus.enter()
                        }
                    }
                    true
                },
        ) {
            TvArt(cover, Modifier.size(255.dp).clip(RoundedCornerShape(9.dp)), size = 512, fallback = fallback)
            Text(title, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp))
            Text(line, color = TvColors.second, fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("Play", { onPlay(0) }, focus = focus, key = "play")
                if (onShuffle != null) TvButton("Shuffle", onShuffle, focus = focus, key = "shuffle")
            }
            if (more.isNotEmpty()) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (b in more) TvIconButton(b.icon, b.label, b.onClick, focus = focus, key = b.key, text = b.short)
            }
        }
        // Left from the list goes to Play (the side bar is Left from the buttons).
        LazyColumn(Modifier.weight(1f).leftTo(page, focus, scope, to = { "play" }), state = list) {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                val second = when {
                    dates -> dateOf(t)
                    artists -> t.artist.ifBlank { null }
                    else -> null
                }
                TrackRow(nav, t, playing = state.currentId == t.id, focus = focus, second = second,
                    number = numbers?.getOrNull(i)) { onPlay(i) }
            }
        }
    }
}

/** Numbers for a list: the track numbers when the items have them, else 1, 2, 3, … */
private fun numbersFor(tracks: List<Track>, own: Boolean): List<String> =
    if (own && tracks.any { it.trackNumber > 0 }) tracks.map { if (it.trackNumber > 0) it.trackNumber.toString() else "" }
    else tracks.indices.map { (it + 1).toString() }

/** "Mar 3, 2026" from an item's release date. */
private fun dateOf(t: Track): String? = (t.raw["release_date"] as? String)?.take(10)?.let { iso ->
    runCatching {
        java.time.LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US))
    }.getOrNull()
}

/**
 * A line in a list: its number, the name (accent while playing), and for long items a dot, a bar,
 * or grey once watched; then the length, and a ⋮ button for the song's menu.
 */
@Composable
private fun TrackRow(
    nav: TvNav, t: Track, playing: Boolean, focus: PageFocus, second: String? = null,
    number: String? = null, onClick: () -> Unit,
) {
    val repo = app().repository
    var menu by remember { mutableStateOf(false) }
    if (menu) SongMenu(nav, t) { menu = false }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvFocusable(onClick, Modifier.weight(1f), focus, t.id, grow = 1.02f) { focused ->
            Row(
                Modifier.fillMaxWidth().background(if (focused) TvColors.focus else Color.Transparent).padding(horizontal = 15.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (number != null) {
                    Text(number, fontSize = 14.sp, color = if (focused) Color.DarkGray else if (playing) Lux.accent else TvColors.second,
                        maxLines = 1, modifier = Modifier.width(36.dp))
                }
                val long = t.remembersPlace
                if (long) {
                    Box(Modifier.width(18.dp)) { if (unwatched(repo, t)) UnwatchedDot() }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        t.displayName, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                            focused -> TvColors.onFocus
                            playing -> Lux.accent
                            long && watched(t) -> TvColors.watched
                            else -> Color.White
                        },
                    )
                    if (second != null) {
                        Text(second, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (focused) Color.DarkGray else TvColors.second, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (long) progressOf(repo, t)?.let {
                        ProgressLine(it, Modifier.padding(top = 6.dp).width(165.dp))
                    }
                }
                Text(formatTime(t.totalTime), fontSize = 13.sp, color = if (focused) Color.DarkGray else TvColors.second,
                    modifier = Modifier.padding(start = 12.dp))
            }
        }
        if (!t.isVideo) {
            TvFocusable({ menu = true }, Modifier.padding(start = 6.dp).size(40.dp), focus, "menu:${t.id}", shape = CircleShape, grow = 1.1f) { focused ->
                Box(Modifier.fillMaxSize().background(if (focused) TvColors.focus else Color.Transparent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MoreVert, "More for ${t.displayName}", tint = if (focused) TvColors.onFocus else TvColors.second,
                        modifier = Modifier.size(22.dp))
                }
            }
        } else {
            Spacer(Modifier.width(46.dp))
        }
    }
}

@Composable
private fun AlbumPage(nav: TvNav, album: TvAlbum) {
    val app = app()
    val context = LocalContext.current
    val tracks = album.tracks
    val line = when (album.kind) {
        "podcast" -> "${album.artist} · ${plural(tracks.size, "episode")}"
        "audiobook" -> "${album.artist} · ${formatLength(tracks.sumOf { it.totalTime })}"
        else -> listOfNotNull(album.artist, album.first.year.takeIf { it > 0 }?.toString()).joinToString(" · ")
    }
    val music = album.kind == "music"
    ListPage(
        nav, "Album:${album.key}", album.cover, album.name, line, tracks,
        dates = album.kind == "podcast",
        numbers = if (album.kind == "podcast") null else numbersFor(tracks, own = true),
        onPlay = { play(app, nav, tracks, it) },
        onShuffle = if (music) ({ shuffle(app, nav, tracks) }) else null,
        more = if (!music) emptyList() else listOf(
            SideButton("queue", "Add to Queue", "Queue", Icons.AutoMirrored.Filled.QueueMusic) { addToTvQueue(app, context, tracks) },
            SideButton("radio", "Start Radio Mix from Album", "Mix", LuxIcons.RadioMix) { startTvRadio(app, nav, context, album.first, "album") },
        ),
    )
}

/** The Radio Mix the TV made last: its songs, and New Mix (a fresh one from the same start). */
@Composable
private fun RadioPage(nav: TvNav) {
    val app = app()
    val context = LocalContext.current
    val radio = TvRadio.current.collectAsState().value ?: return Gone(nav)
    val tracks = remember(radio) { radio.trackIds.mapNotNull { app.repository.track(it) } }
    val seed = app.repository.track(radio.seedId)
    val cover = coverOf(tracks)
    ListPage(
        nav, "Radio", cover, radio.title, plural(tracks.size, "song"), tracks,
        numbers = numbersFor(tracks, own = false), fallback = if (cover == null) pastelFor(radio.title) else null,
        onPlay = { play(app, nav, tracks, it) }, onShuffle = null, artists = true,
        more = listOfNotNull(seed?.let { s ->
            SideButton("new", "New Radio Mix", "New Mix", LuxIcons.RadioMix) { playRadio(app, context, s, radio.kind) }
        }),
    )
}

@Composable
private fun PlaylistPage(nav: TvNav, id: String) {
    val app = app()
    val source = app.repository.source
    val playlists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val playlist = playlists.firstOrNull { it.id == id } ?: return Gone(nav)
    val tracks = playlist.trackIds.mapNotNull { app.repository.track(it) }
    val cover = coverOf(tracks)
    ListPage(
        nav, "Playlist:$id", cover, playlist.name, plural(tracks.size, "song"), tracks,
        numbers = numbersFor(tracks, own = false), fallback = if (cover == null) pastelFor(id) else null,
        onPlay = { play(app, nav, tracks, it) }, onShuffle = { shuffle(app, nav, tracks) }, artists = true,
    )
}

@Composable
private fun FolderPage(nav: TvNav, id: String) {
    val source = app().repository.source
    val allFolders by (source?.folders ?: remember { MutableStateFlow(emptyList<SourceFolder>()) }).collectAsState()
    val allPlaylists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val repo = app().repository
    val (folders, playlists) = remember(allFolders, allPlaylists) { musicPlaylists(allFolders, allPlaylists) { repo.track(it) } }
    val folder = allFolders.firstOrNull { it.id == id } ?: return Gone(nav)
    val keys = folders.filter { it.parent == id }.map { "f:${it.id}" } + playlists.filter { it.folder == id }.map { "p:${it.id}" }
    val focus = rememberPageFocus("Folder:$id", keys)
    Column(Modifier.fillMaxSize().padding(top = 27.dp)) {
        Text(folder.name, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 36.dp))
        PlaylistGrid(nav, id, folders, playlists, focus)
    }
}

/** An artist: the name with Shuffle Songs, Shuffle Albums, and Radio Mix beside it, then the albums. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ArtistPage(nav: TvNav, lib: TvLibrary, name: String) {
    val app = app()
    val context = LocalContext.current
    val albums = lib.artists.firstOrNull { it.first == name }?.second.orEmpty()
    val songs = remember(albums) { albums.flatMap { it.tracks } }
    val focus = rememberPageFocus("Artist:$name", listOf("songs", "albums", "radio") + albums.map { it.key })
    Column(Modifier.fillMaxSize().padding(top = 27.dp)) {
        Row(Modifier.padding(start = 36.dp, end = 30.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(24.dp))
            if (songs.isNotEmpty()) {
                Row(Modifier.focusRestorer(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton("Shuffle Songs", { shuffle(app, nav, songs) }, focus = focus, key = "songs", small = true)
                    TvButton("Shuffle Albums", {
                        app.player.playShuffled(shuffleGroups(songs) { it.albumKey }, songs)
                        nav.go(TvPage.NowPlaying)
                    }, focus = focus, key = "albums", small = true)
                    TvButton("Radio Mix", { startTvRadio(app, nav, context, songs.first(), "artist") },
                        focus = focus, key = "radio", small = true)
                }
            }
        }
        CoverGrid(focus, albums, { it.key }, "No albums.") { a ->
            TvCard(a.name, a.first.year.takeIf { it > 0 }?.toString(), a.cover, { nav.go(TvPage.Album(a.key)) }, focus, a.key)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ShowPage(nav: TvNav, show: TvShow) {
    val app = app()
    val state by app.player.state.collectAsState()
    app.repository.placesChanged.collectAsState().value
    var season by rememberSaveable { mutableIntStateOf(0) }
    val chosen = show.seasons.getOrElse(season) { show.seasons.first() }
    val all = show.seasons.flatMap { it.tracks }
    // The episode to go on with: one you are partway through, else the first not watched.
    val next = all.firstOrNull { progressOf(app.repository, it) != null } ?: all.firstOrNull { !watched(it) }
    val nextSeason = show.seasons.firstOrNull { s -> s.tracks.any { it.id == next?.id } }
    val nextLabel = when {
        next == null -> "Play"
        progressOf(app.repository, next) != null -> "Resume ${episodeName(next)}"
        else -> "Play ${episodeName(next)}"
    }
    val focus = rememberPageFocus("Show:${show.name}", listOf("next") + show.seasons.map { "s:${it.key}" } + all.map { it.id })
    val scope = rememberCoroutineScope()
    val page = "Show:${show.name}"

    Row(Modifier.fillMaxSize().padding(horizontal = 60.dp, vertical = 36.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(Modifier.width(255.dp)) {
            TvArt(show.seasons.first().first, Modifier.size(255.dp).clip(RoundedCornerShape(9.dp)), size = 512)
            Text(show.name, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                modifier = Modifier.padding(top = 18.dp))
            Text(plural(show.seasons.size, "season"), color = TvColors.second, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 20.dp)) {
                TvButton(nextLabel, {
                    val list = (nextSeason ?: show.seasons.first()).tracks
                    play(app, nav, list, list.indexOfFirst { it.id == next?.id }.coerceAtLeast(0))
                }, focus = focus, key = "next")
            }
        }
        Column(Modifier.weight(1f)) {
            if (show.seasons.size > 1) {
                // Left from the first season goes to the Play button.
                Row(
                    Modifier.focusRestorer().padding(bottom = 10.dp)
                        .leftTo(page, focus, scope, to = { "next" }, from = { it == "s:${show.seasons.first().key}" }),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    show.seasons.forEachIndexed { i, s ->
                        TvButton(s.name, { season = i }, focus = focus, key = "s:${s.key}", chosen = i == season, small = true,
                            onFocused = { season = i })
                    }
                }
            }
            LazyColumn(Modifier.leftTo(page, focus, scope, to = { "next" })) {
                itemsIndexed(chosen.tracks, key = { _, t -> t.id }) { i, t ->
                    TrackRow(nav, t, playing = state.currentId == t.id, focus = focus) { play(app, nav, chosen.tracks, i) }
                }
            }
        }
    }
}

/** "Episode 3", or the episode's name when it has no number. */
private fun episodeName(t: Track): String =
    ((t.raw["episode_number"] as? Number)?.toInt()?.takeIf { it > 0 } ?: t.trackNumber.takeIf { it > 0 })
        ?.let { "Episode $it" } ?: t.displayName

/** A movie (or an episode opened by itself): Resume or Start Over, or Play. */
@Composable
private fun ItemPage(nav: TvNav, lib: TvLibrary, t: Track, albumKey: String?) {
    val app = app()
    app.repository.placesChanged.collectAsState().value
    val place = app.repository.resumePosition(t)
    val resumable = place > 2_000 && place < t.totalTime - 10_000
    val focus = rememberPageFocus("Item:${t.id}", listOf(if (resumable) "resume" else "play", "start"))
    val list = albumKey?.let { lib.album(it) }?.tracks?.let { all -> all.drop(all.indexOfFirst { it.id == t.id }.coerceAtLeast(0)) } ?: listOf(t)

    Row(Modifier.fillMaxSize().padding(horizontal = 72.dp), verticalAlignment = Alignment.CenterVertically) {
        TvArt(t, Modifier.size(285.dp).clip(RoundedCornerShape(9.dp)), size = 512)
        Spacer(Modifier.width(48.dp))
        Column(Modifier.weight(1f)) {
            Text(t.displayName, color = Color.White, fontSize = 33.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(listOfNotNull(t.year.takeIf { it > 0 }?.toString(), formatLength(t.totalTime)).joinToString(" · "),
                color = TvColors.second, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
            if (resumable) {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProgressLine(place.toFloat() / t.totalTime, Modifier.width(225.dp))
                    Text("${formatLength(t.totalTime - place)} left", color = TvColors.second, fontSize = 12.sp,
                        modifier = Modifier.padding(start = 12.dp))
                }
            }
            Row(Modifier.padding(top = 26.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (resumable) {
                    TvButton("Resume", { play(app, nav, list) }, focus = focus, key = "resume")
                    TvButton("Start Over", {
                        app.repository.notePosition(t.id, 0L)
                        play(app, nav, list)
                    }, focus = focus, key = "start")
                } else {
                    TvButton("Play", { play(app, nav, list) }, focus = focus, key = "play")
                }
            }
        }
    }
}

// ---- About ---------------------------------------------------------------------------------

private val ABOUT =
    "Plays your library from LuxTunes on your computer, streamed over your home network. Plays, " +
        "skips, and where you stopped go back to the computer.\n\n" +
        "Written entirely by an AI, Claude Opus 5.5 (\"vibe-coded\"). For copyright purposes, " +
        "metric-ambient is the author.\n\n" +
        "Provided \"as is\", without warranty of any kind. Keep backups of your music.\n\n" +
        "License: GNU General Public License, version 3 or later. You may share and change it under " +
        "those terms; it comes with no warranty."

private val PRIVACY =
    "No account, no ads, and no usage data is sent.\n\n" +
        "Going online: only for Check for Updates (github.com), after you choose it. It uses HTTPS, " +
        "and the update is checked against GitHub's published checksum.\n\n" +
        "On your home network: the TV connects only to the computer it was paired with (using the " +
        "one-time code LuxTunes shows), only while this app is open. With Settings → Phone Remote on, " +
        "it accepts phones (port 52795) that paired with the code it shows; remembered phones connect " +
        "again without a code, and others are forgotten when they leave. Local addresses only.\n\n" +
        "Both sides check certificates (TLS 1.3), and there is no server in between. Nothing searches " +
        "the network or announces itself.\n\n" +
        "Settings → Send Log to Computer sends this TV's log to the paired computer, with names and " +
        "addresses taken out, only when you choose it."

/**
 * About: the version, what the app is, privacy, and the open-source licenses (each full text
 * opens in a panel). Up and Down move through the parts.
 */
@Composable
private fun AboutPage() {
    val context = LocalContext.current
    val focus = rememberPageFocus("About", listOf("about", "privacy", "gpl", "libraries", "apache"))
    var reading by remember { mutableStateOf<Pair<String, String>?>(null) }
    Row(Modifier.fillMaxSize().padding(horizontal = 60.dp, vertical = 36.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(Modifier.width(300.dp)) {
            Text("LuxTunes for TV", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text("Version ${BuildConfigInfo.versionName(context)}", color = TvColors.second, fontSize = 15.sp,
                modifier = Modifier.padding(top = 6.dp))
            Text("Signed by ${BuildConfigInfo.signer(context)}", color = TvColors.second, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { AboutBlock("About", ABOUT, focus, "about") }
            item { AboutBlock("Privacy", PRIVACY, focus, "privacy") }
            item {
                AboutBlock("LuxTunes's license", "GNU General Public License, version 3 or later. Press OK to read it.",
                    focus, "gpl") { reading = "GNU General Public License 3.0" to "gpl-3.0.txt" }
            }
            item {
                AboutBlock("Built with", LIBRARIES.joinToString("\n") { (name, license) -> "$name: $license" }, focus, "libraries")
            }
            item {
                AboutBlock("Apache License 2.0", "The license of most of the parts above. Press OK to read it.",
                    focus, "apache") { reading = "Apache License 2.0" to "apache-2.0.txt" }
            }
        }
    }
    reading?.let { (title, file) -> LicensePanel(title, file) { reading = null } }
}

/** A part of About: a heading and its text, focusable so the page scrolls with Up and Down. */
@Composable
private fun AboutBlock(title: String, text: String, focus: PageFocus, key: String, onClick: () -> Unit = {}) {
    TvFocusable(onClick, Modifier.fillMaxWidth(), focus, key, grow = 1.01f) { focused ->
        Column(
            Modifier.fillMaxWidth().background(if (focused) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(text, color = TvColors.second, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** A license's full text in a panel: Up and Down scroll it, Back closes it. */
@Composable
private fun LicensePanel(title: String, file: String, close: () -> Unit) {
    val context = LocalContext.current
    val text = remember(file) {
        runCatching { context.assets.open("licenses/$file").bufferedReader().use { it.readText() } }.getOrDefault("")
    }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { here.requestFocus() } }
    Dialog(onDismissRequest = close) {
        Column(
            Modifier.width(720.dp).heightIn(max = 520.dp).background(TvColors.row, RoundedCornerShape(14.dp)).padding(24.dp),
        ) {
            Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                text, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 12.dp).verticalScroll(scroll).focusRequester(here).focusable()
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(400f) }; true }
                            Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-400f) }; true }
                            else -> false
                        }
                    },
            )
        }
    }
}

// ---- Search -------------------------------------------------------------------------------

/** Search, grouped as on the phone: Artists and Albums (in rows), then Songs, then everything else. */
@Composable
private fun SearchSection(nav: TvNav, lib: TvLibrary, entry: SectionEntry, autoFocus: Boolean) {
    val app = app()
    val items = app.repository.source?.items?.collectAsState()?.value.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    val words = remember(query) { fold(query).split(' ').filter { it.isNotBlank() } }
    val artists = remember(lib, words) {
        if (words.isEmpty()) emptyList() else lib.artists.filterIndexed { i, _ -> words.all { it in lib.artistText[i] } }.take(30)
    }
    val albums = remember(lib, words) {
        if (words.isEmpty()) emptyList() else lib.albums.filterIndexed { i, _ -> words.all { it in lib.albumText[i] } }.take(40)
    }
    val found = remember(items, words) { if (words.isEmpty()) emptyList() else items.filter { t -> words.all { it in t.searchText } }.take(200) }
    val songs = found.filter { it.mediaKind == "music" }
    val others = found.filter { it.mediaKind != "music" }
    val focus = sectionFocus(
        "Search", listOf("field") + artists.map { "a:" + it.first } + albums.map { "b:" + it.key } + found.map { it.id }, entry, autoFocus,
    )
    val state by app.player.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 36.dp, top = 27.dp, end = 30.dp, bottom = 27.dp)) {
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Songs, albums, artists, movies, and shows") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = Color.White, unfocusedBorderColor = TvColors.chip,
                    focusedPlaceholderColor = TvColors.second, unfocusedPlaceholderColor = TvColors.second,
                    cursorColor = Color.White,
                ),
                modifier = Modifier.width(480.dp).then(focus.on("field")),
            )
            if (words.isNotEmpty() && artists.isEmpty() && albums.isEmpty() && found.isEmpty()) {
                Text("Nothing found.", color = TvColors.second, fontSize = 16.sp, modifier = Modifier.padding(top = 18.dp))
            }
        }
        if (artists.isNotEmpty()) {
            item { SearchHeading("Artists") }
            item {
                LazyRow(Modifier.bleed(24.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    items(artists, key = { "a:" + it.first }) { (name, list) ->
                        TvCard(name, plural(list.size, "album"), list.first().cover, { nav.go(TvPage.Artist(name)) },
                            focus, "a:$name", Modifier.width(140.dp), round = true)
                    }
                }
            }
        }
        if (albums.isNotEmpty()) {
            item { SearchHeading("Albums") }
            item {
                LazyRow(Modifier.bleed(24.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    items(albums, key = { "b:" + it.key }) { a ->
                        TvCard(a.name, a.artist, a.cover, { nav.go(TvPage.Album(a.key)) }, focus, "b:${a.key}", Modifier.width(140.dp))
                    }
                }
            }
        }
        if (songs.isNotEmpty()) {
            item { SearchHeading("Songs") }
            items(songs, key = { it.id }) { t ->
                TrackRow(nav, t, playing = state.currentId == t.id, focus = focus, second = "${t.artist} · ${t.album}") {
                    play(app, nav, songs, songs.indexOf(t))
                }
            }
        }
        if (others.isNotEmpty()) {
            item { SearchHeading("Movies, Shows, and More") }
            items(others, key = { it.id }) { t ->
                TrackRow(nav, t, playing = state.currentId == t.id, focus = focus, second = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · ")) {
                    if (t.isVideo) nav.go(TvPage.Item(t.id, null)) else play(app, nav, listOf(t))
                }
            }
        }
    }
}

@Composable
private fun SearchHeading(text: String) {
    Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
}

// ---- Settings -----------------------------------------------------------------------------

private val ACCENTS = listOf(
    "Blue" to ThemeColors.BLUE, "Green" to 0xFF2BB673.toInt(), "Gold" to 0xFFE5A50A.toInt(),
    "Orange" to 0xFFE8603C.toInt(), "Pink" to 0xFFD94A7A.toInt(), "Purple" to 0xFF8E6AD8.toInt(),
)

@Composable
private fun SettingsSection(nav: TvNav, entry: SectionEntry, autoFocus: Boolean) {
    val app = app()
    val context = LocalContext.current
    val settings by app.prefs.settings.collectAsState()
    val computer by TvPairing.paired.collectAsState()
    var forgetting by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val focus = sectionFocus("Settings", listOf("pair", "remote", "phones", "accent", "sponsors", "updates", "log", "about"), entry, autoFocus)
    val remoteOn by RemoteServer.on.collectAsState()
    val phones by RemoteServer.remembered.collectAsState()
    val connected by RemoteServer.connected.collectAsState()
    var phoneList by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var sendingLog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val accentName = ACCENTS.firstOrNull { it.second == settings.colors.accent }?.first ?: "Custom"

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.width(540.dp).padding(top = 42.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Settings", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp))
            val c = computer
            if (c != null) {
                SettingRow(c.name, "Paired · ${c.address}", null, focus, "pair") { forgetting = true }
            } else {
                SettingRow("Pair with a Computer", "This TV is not paired with a computer yet.", null, focus, "pair") {
                    if (TvPairing.supported) nav.go(TvPage.Pair)
                    else message = "Pair with a Computer" to "Pairing with a computer needs Android 10 or newer on this TV."
                }
            }
            val remoteLine = when {
                !remoteOn -> "Let phones with LuxTunes control this TV"
                connected.isNotEmpty() -> "Connected: " + connected.joinToString(", ")
                else -> "On the phone: Settings → Connect to TV · this TV is at " + (TvPairing.ownAddress(context) ?: "an unknown address")
            }
            SettingRow("Phone Remote", remoteLine, if (remoteOn) "On" else "Off", focus, "remote") {
                if (TvPairing.supported) RemoteServer.setOn(!remoteOn)
                else message = "Phone Remote" to "The phone remote needs Android 10 or newer on this TV."
            }
            if (phones.isNotEmpty()) {
                SettingRow("Remembered Phones", phones.joinToString(", ") { it.name }, null, focus, "phones") { phoneList = true }
            }
            SettingRow("Accent Color", "Used for what is playing and what is chosen", accentName, focus, "accent") {
                picking = true
            }
            SettingRow("Skip Sponsored Podcast Segments", "Jumps over ads that LuxTunes found in podcast episodes",
                if (settings.skipSponsors) "On" else "Off", focus, "sponsors") {
                app.prefs.update { it.copy(skipSponsors = !it.skipSponsors) }
            }
            SettingRow("Check for Updates", "This copy: ${BuildConfigInfo.versionName(context)}", null, focus, "updates") {
                UpdateCheck.start()
            }
            if (c != null) {
                val library = TvSources.current.collectAsState().value as? StreamingLibrary
                val takesLog = library?.takesLog == true
                SettingRow("Send Log to Computer",
                    if (takesLog) "For Help → Report a Problem… on ${c.name}" else "Needs a newer LuxTunes on ${c.name}",
                    null, focus, "log") {
                    if (!takesLog || library == null) {
                        message = "Send Log to Computer" to "LuxTunes on ${c.name} needs to be updated before it can take this TV's log."
                    } else if (!sendingLog) {
                        sendingLog = true
                        scope.launch {
                            val text = withContext(Dispatchers.IO) { ProblemReport.tvLog(context) }
                            val saved = library.sendLog(text)
                            sendingLog = false
                            message = "Send Log to Computer" to if (saved) {
                                "Log sent to ${c.name}. Use Help → Report a Problem… there to send it."
                            } else {
                                "The log could not be sent. Check that LuxTunes is open on ${c.name}."
                            }
                        }
                    }
                }
            }
            SettingRow("About", "Version, privacy, and licenses", null, focus, "about") { nav.go(TvPage.About) }
        }
    }
    if (phoneList) {
        AlertDialog(
            onDismissRequest = { phoneList = false },
            title = { Text("Remembered Phones") },
            text = { Text("These phones connect without a code. Forget one, and it has to pair again with a new code.") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    for (p in phones) TextButton(onClick = { RemoteServer.forget(p); if (phones.size <= 1) phoneList = false }) { Text("Forget “${p.name}”") }
                    TextButton(onClick = { phoneList = false }) { Text("Done") }
                }
            },
        )
    }
    val c = computer
    if (forgetting && c != null) {
        AlertDialog(
            onDismissRequest = { forgetting = false },
            title = { Text(c.name) },
            text = { Text("This TV is paired with “${c.name}” at ${c.address}. To pair with another computer, forget this one first.") },
            confirmButton = { TextButton(onClick = { TvPairing.forget(); forgetting = false }) { Text("Forget This Computer") } },
            dismissButton = { TextButton(onClick = { forgetting = false }) { Text("Cancel") } },
        )
    }
    if (picking) {
        AccentPanel(settings.colors.accent, close = { picking = false }) { color ->
            app.prefs.update { st -> st.copy(themeColors = st.themeColors + (ThemeStyle.MATERIAL to st.colors.copy(accent = color))) }
            picking = false
        }
    }
    message?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { message = null },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun SettingRow(title: String, line: String, value: String?, focus: PageFocus, key: String, onClick: () -> Unit) {
    TvFocusable(onClick, Modifier.fillMaxWidth(), focus, key, shape = RoundedCornerShape(10.dp), grow = 1.03f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) TvColors.focus else TvColors.row).padding(horizontal = 21.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (focused) TvColors.onFocus else Color.White)
                Text(line, fontSize = 12.sp, color = if (focused) Color.DarkGray else TvColors.second)
            }
            if (value != null) Text(value, fontSize = 14.sp, color = if (focused) Color.DarkGray else TvColors.second)
        }
    }
}

/** The accent colors, in a panel on the right side; OK picks one, Back leaves it as it was. */
@Composable
private fun AccentPanel(current: Int, close: () -> Unit, pick: (Int) -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            val chosen = ACCENTS.firstOrNull { it.second == current }?.first ?: ACCENTS.first().first
            val focus = rememberPageFocus("Accent:$chosen", listOf(chosen) + ACCENTS.map { it.first })
            Column(
                Modifier.fillMaxHeight().width(300.dp).background(TvColors.rail).padding(horizontal = 18.dp, vertical = 36.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Accent Color", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
                for ((name, color) in ACCENTS) {
                    TvFocusable({ pick(color) }, Modifier.fillMaxWidth(), focus, name, shape = RoundedCornerShape(50), grow = 1.03f) { focused ->
                        Row(
                            Modifier.fillMaxWidth().background(if (focused) TvColors.focus else Color.Transparent)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(24.dp).clip(CircleShape).background(Color(color)))
                            Text(name, fontSize = 16.sp, color = if (focused) TvColors.onFocus else Color.White,
                                fontWeight = if (color == current) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(start = 14.dp).weight(1f))
                            if (color == current) Icon(Icons.Filled.Check, "Chosen", tint = if (focused) TvColors.onFocus else Color.White,
                                modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
