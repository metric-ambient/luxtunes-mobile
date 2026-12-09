package io.github.metricambient.luxtunes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.fold
import io.github.metricambient.luxtunes.data.matchesWords
import io.github.metricambient.luxtunes.data.searchWords

@Composable
fun app(): LuxTunesApp = LocalContext.current.applicationContext as LuxTunesApp

// ---- Text helpers ----------------------------------------------------------------------

/** "4:05" */
fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "44m" or "4h, 14m" */
fun formatLength(ms: Long): String {
    val minutes = (ms / 60000).coerceAtLeast(0)
    return if (minutes >= 60) "${minutes / 60}h, ${minutes % 60}m" else "${minutes}m"
}

fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

// ---- Pictures ----------------------------------------------------------------------------

/**
 * A song's picture: the album cover LuxTunes copied, else the art inside the
 * song file, else `note` (a music note).
 */
@Composable
fun Artwork(
    song: Track?,
    modifier: Modifier = Modifier,
    noteSize: Dp = 48.dp,
    note: ImageVector = Icons.Filled.MusicNote,
) {
    val app = app()
    val settings by app.prefs.settings.collectAsState()
    // Settings → Appearance → Disable Album Art: always the plain note.
    val art = if (settings.noAlbumArt) null else app.repository.art(song)
    Box(modifier.background(Lux.placeholder), contentAlignment = Alignment.Center) {
        Icon(note, null, tint = Lux.dim, modifier = Modifier.size(noteSize))
        if (art != null) {
            AsyncImage(
                model = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// ---- Rows ------------------------------------------------------------------------------------

/** A row's picture slot, only when `show` (null means no slot at all). */
fun optional(show: Boolean, content: @Composable () -> Unit): (@Composable () -> Unit)? =
    if (show) content else null

/** A list row: optional picture, two lines of text, optional ⋮ menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    highlighted: Boolean = false,
    menu: List<Pair<String, () -> Unit>> = emptyList(),
    onLongClick: (() -> Unit)? = null,       // long-press: start ticking (select mode)
    dimTitle: Boolean = false,              // greyed (a podcast episode already played)
    badge: (@Composable () -> Unit)? = null,  // between the picture or number and the title
    trailingSubtitle: String? = null,       // at the right end of the second line ("40%"); the line fades out before it
) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Box(Modifier.width(16.dp))
        }
        if (badge != null) {
            badge()
            Box(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (highlighted) Lux.accent else if (dimTitle) Lux.dim else Lux.text,
            )
            if (trailingSubtitle != null) {
                // Always shown, by the ⋮ button; a long second line fades out before it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        subtitle.orEmpty(), fontSize = 14.sp, color = Lux.dim, maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Clip, modifier = Modifier.weight(1f).fadeEnd(),
                    )
                    Text(trailingSubtitle, fontSize = 14.sp, color = Lux.dim, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(start = 6.dp))
                }
            } else if (subtitle != null) {
                Text(subtitle, fontSize = 14.sp, color = Lux.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (menu.isNotEmpty()) MoreMenu(menu, title = title) else Box(Modifier.width(16.dp))
    }
}

@Composable
fun MoreMenu(
    items: List<Pair<String, () -> Unit>>,
    icon: ImageVector = Icons.Filled.MoreVert,
    tint: Color = Lux.icon,
    title: String? = null,          // what the menu is for, shown at its top
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(icon, "More", tint = tint) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!title.isNullOrBlank()) MenuTitle(title)
            for ((label, action) in items) {
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
fun SongRow(
    track: Track,
    onClick: () -> Unit,
    current: Boolean,
    menu: List<Pair<String, () -> Unit>>,
    number: Int? = null,
    leading: (@Composable () -> Unit)? = null,
    subtitle: String = "${track.artist} (${formatTime(track.totalTime)})",
    onLongClick: (() -> Unit)? = null,
    played: Boolean = false,        // a podcast episode listened to: a check, and the title greyed
    percent: Int? = null,           // how far in (shown after the length)
    fresh: Boolean = false,         // a new podcast episode: a dot before its name
) {
    val done = percent?.let { "$it%" }
    val check: (@Composable () -> Unit)? = when {
        fresh -> ({ NewDot() })
        played -> ({ PlayedCheck() })
        else -> null
    }
    if (leading == null && number != null) {
        ListRow(track.displayName, subtitle, onClick, leading = { TrackNumber(number) }, highlighted = current, menu = menu,
            onLongClick = onLongClick, dimTitle = played, badge = check, trailingSubtitle = done)
    } else {
        ListRow(track.displayName, subtitle, onClick, leading = leading, highlighted = current, menu = menu,
            onLongClick = onLongClick, dimTitle = played, badge = check, trailingSubtitle = done)
    }
}

/** How far into a podcast, audiobook, movie, or TV episode you are (1 to 99 percent), else null. */
fun percentDone(repo: io.github.metricambient.luxtunes.data.Repository, t: Track): Int? {
    if (!t.remembersPlace || t.totalTime <= 0) return null
    val place = repo.resumePosition(t)
    return if (place > 0) (place * 100 / t.totalTime).toInt().takeIf { it in 1..99 } else null
}

/** The last few dp fade out (text running under something at its end). */
private fun Modifier.fadeEnd(width: Dp = 24.dp): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val w = width.toPx()
        drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
            blendMode = BlendMode.DstIn,
        )
    }

/** Listened to: a check in an accent circle. */
@Composable
fun PlayedCheck() {
    Box(Modifier.size(24.dp).clip(CircleShape).background(Lux.accent), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, "Played", tint = Lux.onAccent, modifier = Modifier.size(16.dp))
    }
}

/** A new podcast episode: a small dot in the accent color. */
@Composable
fun NewDot() {
    Box(
        Modifier.size(10.dp).clip(CircleShape).background(Lux.accent)
            .semantics { contentDescription = "New episode" },
    )
}

@Composable
private fun TrackNumber(n: Int) {
    // Smaller for three or four digits, so every number keeps the same width (and one line).
    val size = when {
        n < 100 -> 30.sp
        n < 1000 -> 21.sp
        else -> 16.sp
    }
    Text("$n", fontSize = size, color = Lux.text, maxLines = 1, softWrap = false, modifier = Modifier.width(44.dp))
}

// ---- Search box --------------------------------------------------------------------------

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, "Search", tint = Lux.text, modifier = Modifier.size(32.dp))
        TextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Lux.accent,
                unfocusedIndicatorColor = Lux.dim,
            ),
        )
    }
}

/**
 * Search: every word typed appears somewhere in the texts, ignoring case and accents
 * ("lumen" finds Lümen, "sigur ros" finds Sigur Rós). Each word may be part of a word.
 */
fun matches(query: String, vararg texts: String): Boolean {
    if (query.isBlank()) return true
    val words = searchWords(query)
    return words.isEmpty() || matchesWords(fold(texts.joinToString(" ")), words)
}

/** Search on a song: its name, artist, album artist, album, composer, genre, featured artists, and Artists. */
fun matchesSong(query: String, t: Track): Boolean {
    if (query.isBlank()) return true
    val words = searchWords(query)
    return words.isEmpty() || matchesWords(t.searchText, words)
}

// ---- Stars -------------------------------------------------------------------------------------

/** Five stars; tapping the star already set clears the rating. */
@Composable
fun StarRating(rating: Int, computed: Boolean, onRate: (Int) -> Unit, size: Dp = 44.dp) {
    val stars = (rating + 10) / 20
    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..5) {
            val filled = i <= stars
            Icon(
                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "$i stars",
                tint = when {
                    filled && computed -> Lux.dim         // the album's rating, not this song's
                    filled -> Lux.accent
                    else -> Lux.dim
                },
                modifier = Modifier
                    .size(size)
                    .clickable { onRate(if (i == stars && !computed) 0 else i * 20) }
                    .padding(4.dp),
            )
        }
    }
}

// ---- Bottom action bar ------------------------------------------------------------------

@Composable
fun Heading(text: String) {
    Text(
        text, color = Lux.accent, fontWeight = FontWeight.Medium, fontSize = 15.sp,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** The name at the top of a ⋮ menu, on a lighter band, so you can see what it's for. */
@Composable
fun MenuTitle(text: String) {
    Text(
        text, color = Lux.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 280.dp)
            .fillMaxWidth()
            .background(lerp(Lux.panel, Lux.text, 0.12f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/**
 * One line of text. Too long to fit: after a few seconds it scrolls round once, pauses a
 * few seconds, and goes again, until the text changes. Short text stays still. Each time
 * it comes into view it starts again from the left, still.
 *
 * The slide is drawn at fractions of a pixel (a draw-time shift), not scrolled in whole
 * pixels, so it moves evenly at any refresh rate, and nothing is laid out again each frame.
 */
@Composable
fun ScrollingText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
) {
    val offset = remember { Animatable(0f) }
    val density = LocalDensity.current
    var boxWidth by remember { mutableIntStateOf(0) }
    var textWidth by remember(text) { mutableIntStateOf(0) }
    val gap = 48.dp
    val tooLong = boxWidth > 0 && textWidth > boxWidth
    LaunchedEffect(text, tooLong) {
        offset.snapTo(0f)
        if (!tooLong) return@LaunchedEffect
        val loop = textWidth + with(density) { gap.toPx() }      // one copy + the gap
        val millis = (loop / with(density) { 40.dp.toPx() } * 1000).toInt()   // 40 dp a second
        while (true) {
            delay(3000)
            offset.animateTo(loop, tween(millis, easing = LinearEasing))
            offset.snapTo(0f)           // the second copy is where the first was: no jump
        }
    }
    Box(modifier.fillMaxWidth().onSizeChanged { boxWidth = it.width }.clipToBounds()) {
        Row(
            Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .graphicsLayer { translationX = -offset.value },   // read only when drawing
        ) {
            Text(
                text, color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1, softWrap = false,
                onTextLayout = { textWidth = it.size.width },
            )
            if (tooLong) {
                Spacer(Modifier.width(gap))
                Text(text, color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1, softWrap = false)
            }
        }
    }
}
