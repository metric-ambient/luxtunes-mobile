package io.github.metricambient.luxtunes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.Info
import io.github.metricambient.luxtunes.data.ThemeStyle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import io.github.metricambient.luxtunes.data.Track

/** The bar along the bottom of the main screen, the album, artist, and playlist pages, and Search. */
val BOTTOM_BAR = 64.dp

/** Room the floating player takes over a screen's list, so the end of the list can scroll clear of it. */
val LocalMiniSpace = compositionLocalOf { 0.dp }

/** The screen (back stack entry) being drawn, so it can hand its Play and Shuffle to the floating player. */
val LocalEntryId = compositionLocalOf { "" }

/**
 * Where the floating player is on the screen (as fractions of its width and height), so
 * Now Playing can open out of it and shrink back into it.
 */
object MiniSpot {
    var x = 0.5f
    var y = 0.9f
}

/** How far up the floating player sits on this screen: above its bottom bar, if it has one. */
fun miniLift(route: String?): Dp = when {
    route == null -> 0.dp
    route == Routes.HOME || route == Routes.SEARCH || route.startsWith("album/") ||
        route.startsWith("group/") || route.startsWith("playlist/") || route.startsWith(Routes.RADIO) -> BOTTOM_BAR
    else -> 0.dp
}

// ---- Play and Shuffle beside the floating player -------------------------------------------

/**
 * What the Shuffle and Play card plays: the screen showing. Shuffle is a switch,
 * remembered for that screen (`key`, see PlayChoices); Play plays from the top, or
 * shuffled while it's on. An artist's card also shuffles by songs or by albums
 * (`byAlbums`): shown under the icon while Shuffle is on, and chosen with a long press.
 */
class PlayCard(val owner: String) {
    var key by mutableStateOf("")
    var play: () -> Unit = {}                    // from the top
    var shuffle: () -> Unit = {}                 // shuffled
    var byAlbums by mutableStateOf<Boolean?>(null)        // an artist: shuffle by albums (else songs); null: neither
    var setByAlbums: ((Boolean) -> Unit)? = null
}

object PlayCards {
    var current by mutableStateOf<PlayCard?>(null)
}

/**
 * This screen has songs to play: show Shuffle and Play for them beside the floating player.
 * `key` names the screen for remembering its Shuffle switch ("album:…", "playlist:…").
 */
@Composable
fun PlayCardFor(
    key: String,
    play: () -> Unit,
    shuffle: () -> Unit,
    byAlbums: Boolean? = null,
    setByAlbums: ((Boolean) -> Unit)? = null,
) {
    val id = LocalEntryId.current
    val card = remember(id) { PlayCard(id) }
    SideEffect {
        card.key = key
        card.play = play
        card.shuffle = shuffle
        card.byAlbums = byAlbums
        card.setByAlbums = setByAlbums
    }
    DisposableEffect(card) {
        PlayCards.current = card
        onDispose { if (PlayCards.current === card) PlayCards.current = null }
    }
}

/**
 * The floating player: what's playing (tap it for Now Playing) with pause and next, and
 * beside it the screen's Play and Shuffle card when it has one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingPlayer(nav: NavHostController, entryId: String?, modifier: Modifier = Modifier) {
    val app = app()
    val library by app.repository.state.collectAsState()
    val state by app.player.state.collectAsState()
    val track = state.currentId?.let { library.byId[it] ?: app.repository.track(it) }      // (early: before the library is in)
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            val d = app.player.duration
            progress = if (d > 0) (app.player.position.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    val card = PlayCards.current?.takeIf { it.owner == entryId }
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().height(62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onGloballyPositioned { c ->
                    Morph.miniCard = c.boundsInRoot()
                    val root = c.findRootCoordinates().size
                    val at = c.boundsInRoot().center
                    if (root.width > 0 && root.height > 0) {
                        MiniSpot.x = at.x / root.width
                        MiniSpot.y = at.y / root.height
                    }
                }
                .shadow(10.dp, shape)
                .clip(shape)
                .background(Lux.raised)
                .clickable(onClickLabel = "Open Now Playing") {
                    if (track?.isVideo == true) nav.go(Routes.VIDEO) else Morph.open(nav)
                },
        ) {
            Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(
                    track,
                    Modifier.size(44.dp).onGloballyPositioned { Morph.miniArt = it.boundsInRoot() }.clip(RoundedCornerShape(10.dp)),
                    noteSize = 24.dp,
                )
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    ScrollingText(track?.displayName ?: "Not playing", Lux.text, 15.sp)
                    if (track != null) ScrollingText(track.artist, Lux.dim, 13.sp)
                }
                SleepTimerBadge()
                IconButton(onClick = { app.player.togglePlay() }, modifier = Modifier.size(42.dp)) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.isPlaying) "Pause" else "Play", tint = Lux.text, modifier = Modifier.size(30.dp),
                    )
                }
                IconButton(onClick = { app.player.next() }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Filled.SkipNext, "Next", tint = Lux.text, modifier = Modifier.size(30.dp))
                }
            }
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(2.dp).background(Lux.accent))
        }
        if (card != null) {
            Row(
                Modifier
                    .width(110.dp)
                    .fillMaxHeight()
                    .shadow(10.dp, shape)
                    .clip(shape)
                    .background(Lux.raised)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Shuffle: a switch for this screen, accent while on (as in Now Playing).
                val shuffleOn = PlayChoices.shuffleOn(card.key)
                // An artist's choice, under the icon while Shuffle is on: "Album" or "Song".
                val label = card.byAlbums?.takeIf { shuffleOn }?.let { if (it) "Album" else "Song" }
                val setBy = card.setByAlbums
                var choosing by remember { mutableStateOf(false) }
                Column(
                    Modifier
                        .size(44.dp, 50.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .combinedClickable(
                            onClickLabel = if (shuffleOn) "Turn Shuffle off" else "Turn Shuffle on",
                            onLongClickLabel = if (setBy != null) "Choose shuffling by song or by album" else null,
                            onLongClick = if (setBy != null) {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    choosing = true
                                }
                            } else null,
                        ) { PlayChoices.setShuffle(card.key, !shuffleOn) }
                        .semantics { role = Role.Switch; contentDescription = "Shuffle" + if (shuffleOn) ", on" else ", off" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val tint = if (shuffleOn) Lux.accent else Lux.icon
                    Icon(
                        if (shuffleOn) LuxIcons.ShuffleOn else LuxIcons.Shuffle, null, tint = tint,
                        modifier = Modifier.size(if (label == null) 26.dp else 22.dp),
                    )
                    if (label != null) {
                        Text(label, color = tint, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 1)
                    } else if (shuffleOn) {
                        Box(Modifier.padding(top = 3.dp).size(5.dp).clip(CircleShape).background(Lux.accent))
                    }
                    // Long press: a small bubble above the button to pick song or album
                    // (picking one also turns Shuffle on). A tap elsewhere closes it.
                    if (choosing && setBy != null) {
                        Popup(
                            popupPositionProvider = remember { AboveAnchor(gapPx = 24) },
                            onDismissRequest = { choosing = false },
                            properties = PopupProperties(focusable = true),
                        ) {
                            ShuffleByBubble(card.byAlbums == true) { albums ->
                                choosing = false
                                setBy(albums)
                                PlayChoices.setShuffle(card.key, true)
                            }
                        }
                    }
                }
                // Play: the screen's songs, shuffled while Shuffle is on.
                Box(
                    Modifier
                        .size(52.dp, 50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Lux.accent)
                        .clickable(onClickLabel = if (shuffleOn) "Play shuffled" else "Play from the top") {
                            if (shuffleOn) card.shuffle() else card.play()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, if (shuffleOn) "Play shuffled" else "Play from the top", tint = Lux.onAccent, modifier = Modifier.size(32.dp))
                }
            }
        }
    }
}

/** Places a popup just above what it's attached to, kept inside the window. */
private class AboveAnchor(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
        val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

/** The bubble from a long press on an artist's Shuffle: Shuffle by Song or by Album (the current one lit). */
@Composable
private fun ShuffleByBubble(byAlbums: Boolean, onPick: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.shadow(10.dp, shape).clip(shape).background(Lux.raised).padding(vertical = 4.dp)) {
        for ((albums, text) in listOf(false to "Shuffle by Song", true to "Shuffle by Album")) {
            val chosen = albums == byAlbums
            Text(
                text,
                color = if (chosen) Lux.accent else Lux.text,
                fontSize = 15.sp,
                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.clickable { onPick(albums) }.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

// ---- Bottom bars -----------------------------------------------------------------------------

/** A bottom-bar button: an icon, with its name under it on the main screen (`named`). */
@Composable
fun BarButton(
    icon: ImageVector, label: String, modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = Lux.icon, named: Boolean = true, onClick: () -> Unit,
) {
    Column(
        modifier
            .width(if (named) 60.dp else 52.dp)
            .fillMaxHeight()
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, if (named) null else label, tint = tint, modifier = Modifier.size(if (named) 25.dp else 26.dp))
        if (named) Text(label, color = tint, fontSize = 12.sp, maxLines = 1)
    }
}

/** One item of the More menu: its name, what it does, and an icon if it has one. */
class MoreItem(val label: String, val icon: ImageVector? = null, val action: () -> Unit)

/** The More button at the bottom right of every screen, and its menu (just as wide as it needs). */
@Composable
fun MoreButton(items: List<MoreItem>, title: String? = null, named: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(Icons.Filled.MoreVert, "More", named = named) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!title.isNullOrBlank()) MenuTitle(title)
            for (item in items) {
                DropdownMenuItem(
                    text = { Text(item.label) },
                    leadingIcon = if (item.icon != null) {
                        { Icon(item.icon, null, tint = if (item.label == "Settings") Lux.accent else Lux.icon) }
                    } else null,
                    onClick = { open = false; item.action() },
                )
            }
        }
    }
}

/** A page's ⋮ menu items as More items (no icons). */
fun Menu.asMoreItems(): List<MoreItem> = map { (label, action) -> MoreItem(label, null, action) }

/**
 * A page's bottom bar: Get Info for the page's songs at the left (Search on pages without
 * songs; Back is the phone's own), More at the right (icons only; names are for the main
 * screen). With `tracks` (album, artist, and playlist pages), the same buttons as Now
 * Playing's between them: Radio Mix, the sleep timer, the equalizer, Add to Playlist (for the
 * page's songs) and the queue. `radio` starts a Radio Mix from what the page shows (album,
 * artist); without it the Radio Mix button opens the Radio Mix screen.
 */
@Composable
fun PageBottomBar(
    nav: NavHostController,
    menu: Menu,
    title: String? = null,
    tracks: List<Track>? = null,
    radio: (() -> Unit)? = null,
    trim: Set<String> = emptySet(),          // More items this page leaves out
) {
    val app = app()
    val eq by app.repository.equalizer.collectAsState()
    var eqPopup by remember { mutableStateOf(false) }
    if (eqPopup) EqualizerPopup(nav) { eqPopup = false }
    Row(
        Modifier.fillMaxWidth().height(BOTTOM_BAR).background(Lux.bottomBar).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // At the left (Back is the phone's own Back): Get Info for the page's songs, or else Search.
        val onSearch = nav.currentDestination?.route == Routes.SEARCH
        val lead = when {
            !tracks.isNullOrEmpty() -> "Get Info"
            !onSearch -> "Search"
            else -> null
        }
        when (lead) {
            "Get Info" -> BarButton(infoIcon(), "Get Info", tint = Lux.text, named = false) {
                Dialogs.show(DialogRequest.Info(tracks.orEmpty().map { it.id }))
            }
            "Search" -> BarButton(Icons.Filled.Search, "Search", tint = Lux.text, named = false) { nav.go(Routes.SEARCH) }
            else -> Spacer(Modifier.size(48.dp))
        }
        if (tracks != null) {
            val ids = tracks.map { it.id }
            IconButton(onClick = radio ?: { nav.go(Routes.RADIO) }) {
                Icon(LuxIcons.RadioMix, if (radio != null) "Start Radio Mix" else "Radio Mix", tint = Lux.icon)
            }
            SleepTimerBadge(alwaysShow = true)
            IconButton(onClick = { eqPopup = true }) {
                Icon(Icons.Filled.Equalizer, if (eq.on) "Equalizer (on)" else "Equalizer", tint = if (eq.on) Lux.accent else Lux.icon)
            }
            IconButton(onClick = { if (ids.isNotEmpty()) Dialogs.show(DialogRequest.AddToPlaylist(ids)) }) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to Playlist", tint = Lux.icon)
            }
            IconButton(onClick = { nav.go(Routes.QUEUE) }) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, "Play Queue - Up Next", tint = Lux.icon)
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        // Every page's More menu ends with Search (not on Search itself), Rescan Device, and
        // Settings; what is at the left of the bar, and what the page leaves out, are not in it.
        val labels = menu.map { it.first }.toSet()
        val end = listOfNotNull(
            MoreItem("Search") { nav.go(Routes.SEARCH) }.takeIf { !onSearch && "Search" !in labels },
            MoreItem("Rescan Device") { Notice.show("Looking for a new sync…"); app.repository.refreshAsync() }.takeIf { "Rescan Device" !in labels },
            MoreItem("Settings") { nav.go(Routes.SETTINGS) }.takeIf { "Settings" !in labels },
        )
        val items = (menu.asMoreItems() + end).filter { it.label != lead && it.label !in trim }
        MoreButton(items, title, named = false)
    }
}

/** Get Info's (i): an outline on dark backgrounds (Dark and Material), filled on Light. */
@Composable
fun infoIcon(): ImageVector = if (Lux.style == ThemeStyle.LIGHT) Icons.Filled.Info else Icons.Outlined.Info
