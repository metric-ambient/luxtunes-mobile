package io.github.metricambient.luxtunes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.metricambient.luxtunes.data.Track
import kotlin.math.abs

/** Movies, TV shows, audiobooks, podcasts, and anything of 30 minutes or more: the bar can scrub finely. */
fun isLongForm(t: Track?, durationMs: Long): Boolean =
    t?.mediaKind in setOf("movie", "tvshow", "audiobook", "podcast") || durationMs >= 30 * 60_000L

/**
 * The position bar. Tap or drag along it to move through the item. With `fine` (long items),
 * the finger can slide down off the bar while dragging, and the farther down it is, the slower
 * the place moves: hi-speed on the bar, then half speed, quarter speed, and fine, about a
 * finger's width apart. Grabbing the thumb itself starts from where it is, without a jump.
 *
 * @param fraction where the item is (0..1)
 * @param onScrub while dragging, where the bar shows (null once let go)
 * @param onSeek where it was let go
 * @param marks ranges to shade (0..1 each), such as sponsor segments
 * @param ticks small marks across the bar (0..1), such as chapter starts
 */
@Composable
fun ScrubBar(
    fraction: Float,
    fine: Boolean,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    marks: List<Pair<Float, Float>> = emptyList(),
    ticks: List<Float> = emptyList(),
    inactive: Color = Lux.track,
    labelColor: Color = Lux.dim,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    val now by rememberUpdatedState(fraction)
    val scrub by rememberUpdatedState(onScrub)
    val seek by rememberUpdatedState(onSeek)
    val shown = (drag ?: fraction).coerceIn(0f, 1f)
    val accent = Lux.accent
    Box(
        modifier
            .height(48.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                setProgress { to -> seek(to.coerceIn(0f, 1f)); true }
            }
            .pointerInput(fine) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val inset = INSET.toPx()
                    val width = (size.width - 2 * inset).coerceAtLeast(1f)
                    fun at(x: Float) = ((x - inset) / width).coerceIn(0f, 1f)
                    val onThumb = abs(down.position.x - (inset + now * width)) < THUMB_REACH.toPx()
                    var value = if (fine && onThumb) now else at(down.position.x)
                    var lastX = down.position.x
                    val step = SPEED_STEP.toPx()
                    speed = 1f
                    drag = value
                    scrub(value)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val below = abs(change.position.y - size.height / 2f)
                        speed = if (!fine) 1f else when {
                            below < step -> 1f
                            below < 2 * step -> 0.5f
                            below < 3 * step -> 0.25f
                            else -> 0.1f
                        }
                        value = if (!fine) at(change.position.x)
                            else (value + (change.position.x - lastX) / width * speed).coerceIn(0f, 1f)
                        lastX = change.position.x
                        change.consume()
                        drag = value
                        scrub(value)
                    }
                    drag?.let { seek(it) }
                    drag = null
                    speed = 1f
                    scrub(null)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val inset = INSET.toPx()
            val width = size.width - 2 * inset
            val y = size.height / 2
            val track = 4.dp.toPx()
            val corner = CornerRadius(track / 2, track / 2)
            drawRoundRect(inactive, Offset(inset, y - track / 2), Size(width, track), corner)
            drawRoundRect(accent, Offset(inset, y - track / 2), Size(width * shown, track), corner)
            val band = 10.dp.toPx()
            for ((a, b) in marks) {
                if (b <= a) continue
                drawRect(accent.copy(alpha = 0.35f), Offset(inset + a * width, y - band / 2), Size((b - a) * width, band))
            }
            val tick = 2.dp.toPx()
            for (t in ticks) {
                if (t <= 0f || t >= 1f) continue
                drawRect(labelColor.copy(alpha = 0.8f), Offset(inset + t * width - tick / 2, y - band / 2), Size(tick, band))
            }
            drawCircle(accent, radius = (if (drag != null) 12.dp else 10.dp).toPx(), center = Offset(inset + shown * width, y))
        }
        // While scrubbing slowly, the speed shows just above the bar.
        val label = when (speed) {
            0.5f -> "Half-Speed Scrubbing"
            0.25f -> "Quarter-Speed Scrubbing"
            0.1f -> "Fine Scrubbing"
            else -> null
        }
        if (drag != null && label != null) {
            Text(label, color = labelColor, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopCenter).offset(y = (-10).dp))
        }
    }
}

private val INSET = 10.dp
private val THUMB_REACH = 24.dp
private val SPEED_STEP = 48.dp
