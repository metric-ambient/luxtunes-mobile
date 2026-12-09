package io.github.metricambient.luxtunes.tv

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import io.github.metricambient.luxtunes.data.HeardThisSession
import io.github.metricambient.luxtunes.data.Repository
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.app
import kotlinx.coroutines.delay

// ---- Colors (the Material grey look) --------------------------------------------------------

/** The few colors the TV screens use besides the theme's. */
object TvColors {
    val rail = Color(0xFF262626)          // the side bar
    val chip = Color(0xFF4A4A4A)          // buttons and choices that are not focused
    val row = Color(0xFF3B3B3B)           // settings rows
    val track = Color(0xFF5F5F5F)         // the empty part of a progress bar
    val second = Color(0xFFC4C4C4)        // second lines
    val watched = Color(0xFF9E9E9E)       // names of episodes already watched
    val focus = Color.White               // what has focus is white
    val onFocus = Color.Black             // text on it
}

// ---- Pages ------------------------------------------------------------------------------------

/** What can be on screen. Back goes to the page before. */
sealed interface TvPage {
    data object Home : TvPage
    data class Album(val key: String) : TvPage
    data class Artist(val name: String) : TvPage
    data class Show(val name: String) : TvPage
    data class Item(val id: String, val albumKey: String?) : TvPage
    data class Folder(val id: String) : TvPage
    data class Playlist(val id: String) : TvPage
    data object NowPlaying : TvPage
    data object Radio : TvPage
    data object About : TvPage
    data object Video : TvPage
    data object Pair : TvPage
}

/** The pages opened so far; the last one shows. */
class TvNav {
    val stack = mutableStateListOf<TvPage>(TvPage.Home)
    val page: TvPage get() = stack.last()

    fun go(p: TvPage) {
        // Now Playing and the video screen are never stacked twice.
        if (p == TvPage.NowPlaying || p == TvPage.Video) stack.removeAll { it == TvPage.NowPlaying || it == TvPage.Video }
        stack.add(p)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Back to the home page, whatever was opened on the way. */
    fun home() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
}

// ---- Focus ------------------------------------------------------------------------------------

/** Which item had focus on each page, so coming back puts focus where it was. */
object TvFocus {
    val last = HashMap<String, String>()
}

/**
 * One page's focus. Its requester follows the item that had focus last, so `enter()` puts
 * focus back there; on arrival that is the item from last time, or the first item.
 */
class PageFocus(val page: String, first: String?) {
    val requester = FocusRequester()
    private var target by mutableStateOf(first)

    /** Focus went to the page once by itself (so it is not taken again later). */
    var arrived = false

    /** The page's items changed: keep the target if it is still there, else the last or first item. */
    fun adopt(keys: List<String>) {
        if (target != null && target in keys) return
        target = TvFocus.last[page]?.takeIf { it in keys } ?: keys.firstOrNull()
    }

    /** Put on each focusable item, with that item's key. */
    fun on(key: String): Modifier = if (key == target) Modifier.focusRequester(requester) else Modifier

    fun noteFocus(key: String) {
        TvFocus.last[page] = key
        target = key
    }

    /** Focus the item that had it last; false if it is not on screen. */
    fun enter(): Boolean = runCatching { requester.requestFocus() }.isSuccess
}

/** `auto`: focus moves to the page when it appears (not when the side bar has it). */
@Composable
fun rememberPageFocus(page: String, keys: List<String>, auto: Boolean = true): PageFocus {
    val focus = remember(page) { PageFocus(page, TvFocus.last[page]?.takeIf { it in keys } ?: keys.firstOrNull()) }
    val autoAtStart = remember(page) { auto }
    // Items can arrive after the page (a library still loading): focus goes to them then.
    LaunchedEffect(focus, keys.firstOrNull()) {
        focus.adopt(keys)
        if (!autoAtStart || focus.arrived || keys.isEmpty()) return@LaunchedEffect
        delay(60)          // the item is laid out by now
        if (focus.enter()) focus.arrived = true
    }
    return focus
}

/**
 * Anything you can move to with the D-pad and choose with OK. When focused it grows a little
 * and is drawn over its neighbors; `content` draws the rest of the focused look.
 */
@Composable
fun TvFocusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focus: PageFocus? = null,
    key: String = "",
    shape: Shape = RoundedCornerShape(8.dp),
    grow: Float = 1.06f,
    outline: Boolean = false,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var longFired by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val grown by animateFloatAsState(if (focused) grow else 1f, label = "focus")
    LaunchedEffect(focused) {
        if (focused) {
            focus?.noteFocus(key)
            TvSounds.moved()
            onFocused()
        }
    }
    Box(
        modifier
            .zIndex(if (focused) 1f else 0f)
            .then(focus?.on(key) ?: Modifier)
            // Drawn larger, not laid out larger, so lists scroll by the item's real size.
            .drawWithContent { scale(grown) { this@drawWithContent.drawContent() } }
            .then(if (focused && outline) Modifier.border(3.dp, TvColors.focus, shape) else Modifier)
            .clip(shape)
            .then(if (onLongClick == null) Modifier else Modifier.onPreviewKeyEvent { e ->
                // OK held down: the long press, once; letting go then does not also choose.
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!ok) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount == 0) {
                        longFired = false
                        false
                    } else {
                        if (!longFired && (e.nativeKeyEvent.isLongPress || e.nativeKeyEvent.repeatCount >= 10)) {
                            longFired = true
                            TvSounds.chosen()
                            onLongClick()
                        }
                        true
                    }
                    KeyEventType.KeyUp -> if (longFired) { longFired = false; true } else false
                    else -> false
                }
            })
            .clickable(interactionSource = source, indication = null) { TvSounds.chosen(); onClick() },
    ) { content(focused) }
}

/**
 * A rounded button: white when focused, `chosen` (the accent's place) or grey otherwise.
 * `wide`: as wide as `modifier` makes it, the name centred (buttons stacked in a menu).
 */
@Composable
fun TvButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, focus: PageFocus? = null, key: String = text,
    chosen: Boolean = false, small: Boolean = false, onFocused: () -> Unit = {}, wide: Boolean = false,
) {
    TvFocusable(onClick, modifier, focus, key, shape = RoundedCornerShape(50), onFocused = onFocused) { focused ->
        Text(
            text, fontSize = if (small) 14.sp else 15.sp, maxLines = 1,
            fontWeight = if (focused || chosen) FontWeight.Bold else FontWeight.Normal,
            color = if (focused) TvColors.onFocus else if (chosen) Lux.background else Color.White,
            textAlign = if (wide) TextAlign.Center else null,
            modifier = Modifier
                .then(if (wide) Modifier.fillMaxWidth() else Modifier)
                .background(if (focused) TvColors.focus else if (chosen) Color(0xFFDADADA) else TvColors.chip)
                .padding(horizontal = if (small) 17.dp else 24.dp, vertical = if (small) 7.dp else 10.dp),
        )
    }
}

/**
 * A small button: its icon, and `text` beside it if given (otherwise round, its name only for
 * screen readers). White when focused, grey otherwise.
 */
@Composable
fun TvIconButton(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, focus: PageFocus? = null, key: String = label,
    text: String? = null,
) {
    if (text == null) {
        TvFocusable(onClick, modifier.size(46.dp), focus, key, shape = CircleShape, grow = 1.1f) { focused ->
            Box(Modifier.fillMaxSize().background(if (focused) TvColors.focus else TvColors.chip), contentAlignment = Alignment.Center) {
                Icon(icon, label, tint = if (focused) TvColors.onFocus else Color.White, modifier = Modifier.size(24.dp))
            }
        }
        return
    }
    TvFocusable(onClick, modifier.height(46.dp), focus, key, shape = RoundedCornerShape(50), grow = 1.08f) { focused ->
        Row(
            Modifier.fillMaxHeight().background(if (focused) TvColors.focus else TvColors.chip).padding(start = 14.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, label, tint = if (focused) TvColors.onFocus else Color.White, modifier = Modifier.size(22.dp))
            Text(text, fontSize = 15.sp, maxLines = 1, color = if (focused) TvColors.onFocus else Color.White,
                fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

// ---- Pictures and marks -----------------------------------------------------------------------

/** An item's picture from the library, or a plain square (in `fallback`, if given) while there is none. */
@Composable
fun TvArt(t: Track?, modifier: Modifier = Modifier, size: Int = 256, fallback: Color? = null) {
    val source = app().repository.source
    val art = remember(t?.id, t?.album, size) { t?.let { source?.artwork(it, size) } }
    Box(modifier.background(fallback ?: Lux.placeholder)) {
        when (art) {
            null -> {}
            is Bitmap -> Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** Where you stopped, as a share of the item (null: not started, or finished). */
fun progressOf(repo: Repository, t: Track): Float? {
    if (!t.remembersPlace || t.totalTime <= 0) return null
    val place = repo.resumePosition(t)
    return (place.toFloat() / t.totalTime).takeIf { it > 0.01f && it < 0.99f }
}

/** Played to the end, or played before. */
fun watched(t: Track): Boolean = t.playCount > 0

/** Never played or started. */
fun unwatched(repo: Repository, t: Track): Boolean =
    t.playCount == 0 && t.id !in HeardThisSession && progressOf(repo, t) == null

/** The accent dot of an item not watched yet. */
@Composable
fun UnwatchedDot(modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).clip(CircleShape).background(Lux.accent))
}

/** A thin bar showing how far in you are. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, color: Color = Lux.accent, empty: Color = TvColors.track) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(empty)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}

/** A cover with a name (and a second line) under it, for grids. Round for artists. */
@Composable
fun TvCard(
    title: String, subtitle: String?, art: Track?, onClick: () -> Unit,
    focus: PageFocus, key: String, modifier: Modifier = Modifier, marks: Track? = null, round: Boolean = false,
    fallback: Color? = null,
) {
    val shape = if (round) CircleShape else RoundedCornerShape(8.dp)
    Column(modifier) {
        TvFocusable(onClick, Modifier.fillMaxWidth(), focus, key, shape = shape, outline = true) {
            Box(Modifier.fillMaxWidth()) {
                TvArt(art, Modifier.fillMaxWidth().aspectRatio(1f).clip(shape), fallback = fallback)
                if (marks != null) {
                    val repo = app().repository
                    repo.placesChanged.collectAsState().value      // redraw when a place changes
                    if (unwatched(repo, marks)) UnwatchedDot(Modifier.align(Alignment.TopEnd).padding(8.dp))
                    progressOf(repo, marks)?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter)) }
                }
            }
        }
        Text(title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp))
        if (subtitle != null) Text(subtitle, color = TvColors.second, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A row as wide as its place plus `by` on each side, drawn that far out to the left: with the
 * same content padding, its first card lines up with the page, and a growing card at either
 * end has room instead of being cut off.
 */
fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.copy(
        minWidth = constraints.minWidth + 2 * extra, maxWidth = constraints.maxWidth + 2 * extra,
    ) else constraints
    val placeable = measurable.measure(wide)
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
    layout(width, placeable.height) { placeable.place(-extra, 0) }
}

/** Whether the library says an item has art (sources that do not say are taken to have it). */
fun hasArt(t: Track): Boolean = t.raw["artwork"] != false

/** The first of these items with art, for a list's cover; null when none has any. */
fun coverOf(tracks: List<Track>): Track? = tracks.firstOrNull { hasArt(it) }

/** A soft pastel color that stays the same for the same name: the cover of a list with no art. */
fun pastelFor(name: String): Color {
    val hue = ((name.hashCode().toLong() and 0xFFFFFFFFL) % 360).toFloat()
    return Color.hsl(hue, 0.45f, 0.72f)
}

/**
 * Lists and grids scroll only when what has focus would be cut off or come within `margin` of an
 * edge, and then bring it in with `margin` beside it (the same room the lists leave at their
 * ends). The TV's usual scrolling instead keeps the focused item at a set place.
 */
@OptIn(ExperimentalFoundationApi::class)
class CalmScrolling(private val margin: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        val room = margin.coerceAtMost(((containerSize - size) / 2f).coerceAtLeast(0f))
        // Within `room` of an edge counts as cut off too: a list scrolled back to its start (whose
        // first item can land right at the edge) then comes to rest with its usual room again.
        return when {
            size >= containerSize -> offset
            offset < room -> offset - room
            end > containerSize - room -> end - containerSize + room
            else -> 0f
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberCalmScrolling(): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(density) { CalmScrolling(with(density) { 72.dp.toPx() }) }
}

/** Never scrolls by itself: for a page that scrolls itself to what has focus. */
@OptIn(ExperimentalFoundationApi::class)
val NoAutoScroll: BringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}
