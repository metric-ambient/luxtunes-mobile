package io.github.metricambient.luxtunes.tv

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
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
    data object Video : TvPage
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
}

// ---- Focus ------------------------------------------------------------------------------------

/** Which item had focus on each page, so coming back puts focus where it was. */
object TvFocus {
    val last = HashMap<String, String>()
}

/** One page's focus: on arrival, the item that had it last time (or the first item) gets it. */
class PageFocus(val page: String, private val target: String?) {
    val requester = FocusRequester()

    /** Put on each focusable item, with that item's key. */
    fun on(key: String): Modifier = if (key == target) Modifier.focusRequester(requester) else Modifier

    fun noteFocus(key: String) {
        TvFocus.last[page] = key
    }
}

@Composable
fun rememberPageFocus(page: String, keys: List<String>): PageFocus {
    val focus = remember(page) { PageFocus(page, TvFocus.last[page]?.takeIf { it in keys } ?: keys.firstOrNull()) }
    LaunchedEffect(focus) {
        delay(60)          // the item is laid out by now
        runCatching { focus.requester.requestFocus() }
    }
    return focus
}

/**
 * Anything you can move to with the D-pad and choose with OK. When focused it grows a little
 * and gets an accent outline, and it is drawn over its neighbors.
 */
@Composable
fun TvFocusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focus: PageFocus? = null,
    key: String = "",
    shape: Shape = RoundedCornerShape(10.dp),
    grow: Float = 1.06f,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) grow else 1f, label = "focus")
    LaunchedEffect(focused) {
        if (focused) {
            focus?.noteFocus(key)
            onFocused()
        }
    }
    Box(
        modifier
            .zIndex(if (focused) 1f else 0f)
            .then(focus?.on(key) ?: Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (focused) Modifier.border(3.dp, Lux.accent, shape) else Modifier)
            .clip(shape)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
    ) { content(focused) }
}

/** A button: the accent when focused. */
@Composable
fun TvButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, focus: PageFocus? = null, key: String = text) {
    TvFocusable(onClick, modifier, focus, key, shape = RoundedCornerShape(50)) { focused ->
        Text(
            text, fontSize = 18.sp, fontWeight = FontWeight.Medium,
            color = if (focused) Lux.background else Lux.text,
            modifier = Modifier
                .background(if (focused) Lux.accent else Lux.raised)
                .padding(horizontal = 24.dp, vertical = 10.dp),
        )
    }
}

// ---- Pictures and marks -----------------------------------------------------------------------

/** An item's picture from the library, or a plain square while there is none. */
@Composable
fun TvArt(t: Track?, modifier: Modifier = Modifier, size: Int = 256) {
    val source = app().repository.source
    val art = remember(t?.id, t?.album, size) { t?.let { source?.artwork(it, size) } }
    Box(modifier.background(Lux.placeholder)) {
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

/** Never played or started. */
fun unwatched(repo: Repository, t: Track): Boolean =
    t.playCount == 0 && t.id !in HeardThisSession && progressOf(repo, t) == null

/** The accent dot of an item not watched yet. */
@Composable
fun UnwatchedDot(modifier: Modifier = Modifier) {
    Box(modifier.size(12.dp).clip(CircleShape).background(Lux.accent))
}

/** A thin bar showing how far in you are. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(5.dp).background(Lux.track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(Lux.accent))
    }
}

/** A cover with a name under it, for grids. */
@Composable
fun TvCard(
    title: String, subtitle: String?, art: Track?, onClick: () -> Unit,
    focus: PageFocus, key: String, modifier: Modifier = Modifier, marks: Track? = null,
) {
    Column(modifier) {
        TvFocusable(onClick, Modifier.fillMaxWidth(), focus, key) {
            Box(Modifier.fillMaxWidth()) {
                TvArt(art, Modifier.fillMaxWidth().aspectRatio(1f))
                if (marks != null) {
                    val repo = app().repository
                    repo.placesChanged.collectAsState().value      // redraw when a place changes
                    if (unwatched(repo, marks)) UnwatchedDot(Modifier.align(Alignment.TopEnd).padding(8.dp))
                    progressOf(repo, marks)?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter)) }
                }
            }
        }
        Text(title, color = Lux.text, fontSize = 16.sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
        if (subtitle != null) Text(subtitle, color = Lux.dim, fontSize = 14.sp, maxLines = 1)
    }
}
