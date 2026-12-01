package io.github.metricambient.luxtunes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.data.Album
import io.github.metricambient.luxtunes.data.GroupAction
import io.github.metricambient.luxtunes.data.Podcasts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Podcasts on the phone: the Podcasts tab's bar (Subscribe to Podcast…, Refresh Podcasts),
 * a podcast's All Episodes screen, and their pop-ups. Going online is always a tap, and
 * asks first unless Settings → Tabs & Browsing allows podcasts without asking.
 */
object PodcastUi {
    sealed interface Ask {
        data object Subscribe : Ask
        data class Refresh(val count: Int) : Ask
        data class Download(val episode: Podcasts.EpisodeInfo) : Ask
        data class Unsubscribe(val feed: Podcasts.FeedInfo) : Ask
        data class Description(val title: String, val text: String) : Ask
        data object AllowWithoutAsking : Ask
    }

    internal val ask = mutableStateOf<Ask?>(null)

    fun refresh(withoutAsking: Boolean) {
        if (withoutAsking) Podcasts.refreshAll() else ask.value = Ask.Refresh(Podcasts.feeds.value.size)
    }

    fun download(episode: Podcasts.EpisodeInfo, withoutAsking: Boolean) {
        if (withoutAsking) Podcasts.download(episode) else ask.value = Ask.Download(episode)
    }

    /** The subscribed feed a podcast's episodes came from, or null. */
    fun feedFor(album: Album, feeds: List<Podcasts.FeedInfo>, episodeFeeds: Map<String, String>): String? {
        val urls = feeds.map { it.url }.toSet()
        album.tracks.firstNotNullOfOrNull { t -> episodeFeeds[t.id.uppercase()]?.takeIf { it in urls } }?.let { return it }
        album.tracks.firstNotNullOfOrNull { t -> (t.raw["podcast_feed"] as? String)?.takeIf { it in urls } }?.let { return it }
        return feeds.firstOrNull { it.title.equals(album.name, ignoreCase = true) }?.url
    }
}

// ---- The Podcasts tab --------------------------------------------------------------------------

/** The podcasts on the phone (one row per show), with Subscribe and Refresh at the top. */
@Composable
internal fun PodcastsTab(nav: NavHostController, shows: List<Album>, query: String, action: GroupAction) {
    val app = app()
    val feeds by Podcasts.feeds.collectAsState()
    val episodeFeeds by Podcasts.episodeFeeds.collectAsState()
    val list = remember(shows, query) { shows.filter { matches(query, it.name, it.artist) } }
    // Subscriptions with no episodes on the phone: shown too, so they can be opened.
    val withEpisodes = remember(shows, feeds, episodeFeeds) { shows.mapNotNull { PodcastUi.feedFor(it, feeds, episodeFeeds) }.toSet() }
    val bare = remember(feeds, withEpisodes, query) { feeds.filter { it.url !in withEpisodes && matches(query, it.title, it.author) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalMiniSpace.current)) {
        item(key = "bar") { PodcastBar(feeds.size) }
        items(list, key = { it.key }) { show ->
            ListRow(
                title = show.name,
                subtitle = "${show.artist} · ${plural(show.tracks.size, "item")}",
                onClick = { tapGroup(app, nav, show.tracks, action, Routes.album(show.key)) },
                leading = { Artwork(show.artTrack, Modifier.size(56.dp), noteSize = 28.dp) },
                menu = groupMenu(show.tracks, nav),
            )
        }
        items(bare, key = { "feed:" + it.url }) { feed ->
            ListRow(
                title = feed.title,
                subtitle = "No episodes on this phone",
                onClick = { nav.go(Routes.podcast(feed.url)) },
                leading = {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(Lux.placeholder), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Mic, null, tint = Lux.icon, modifier = Modifier.size(28.dp))
                    }
                },
            )
        }
        if (list.isEmpty() && bare.isEmpty()) item(key = "empty") {
            Text(
                if (query.isNotBlank()) "No podcasts match." else
                    "No podcasts on this phone. Tap Subscribe to Podcast and paste a podcast's feed address, " +
                        "or choose some on the Podcasts tab of the phone's page in LuxTunes.",
                color = Lux.dim, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(32.dp),
            )
        }
    }
}

/** Subscribe to Podcast… and Refresh Podcasts, with how many there are (or that they are updating). */
@Composable
private fun PodcastBar(count: Int) {
    val app = app()
    val busy by Podcasts.busy.collectAsState()
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Subscribe to Podcast…", enabled = !busy) { PodcastUi.ask.value = PodcastUi.Ask.Subscribe }
            Pill("Refresh Podcasts", enabled = !busy && count > 0) { PodcastUi.refresh(app.prefs.current.podcastsWithoutAsking) }
        }
        Text(
            when {
                busy -> "Updating podcasts…"
                count > 0 -> plural(count, "podcast subscription")
                else -> "No podcast subscriptions yet"
            },
            color = Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Pill(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label, color = Lux.text, fontSize = 14.sp, maxLines = 1,
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(18.dp))
            .background(Lux.raised)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

// ---- All Episodes ------------------------------------------------------------------------------

/** Every episode a podcast's feed lists, newest first: download one, or unsubscribe. */
@Composable
fun PodcastScreen(nav: NavHostController, url: String) {
    val app = app()
    val feeds by Podcasts.feeds.collectAsState()
    val version by Podcasts.version.collectAsState()
    val busy by Podcasts.busy.collectAsState()
    val library by app.repository.state.collectAsState()
    val feed = feeds.firstOrNull { it.url == url }
    if (feed == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(nav, "All Episodes")
            Text("You no longer subscribe to this podcast.", color = Lux.dim, modifier = Modifier.padding(20.dp))
        }
        return
    }
    val episodes by produceState(emptyList<Podcasts.EpisodeInfo>(), url, version) {
        value = withContext(Dispatchers.IO) { Podcasts.episodes(url) }
    }
    val onPhone = remember(library) { library.allTracks.map { it.id.uppercase() }.toSet() }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(nav, "All Episodes")
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = LocalMiniSpace.current)) {
            item(key = "about") {
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
                    Text(feed.title, color = Lux.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    if (feed.author.isNotBlank()) Text(feed.author, color = Lux.dim, fontSize = 15.sp)
                    val status = when {
                        feed.lastError != null -> "The last check did not work: ${feed.lastError}"
                        feed.lastChecked != null -> "Checked on this phone ${dateOf(feed.lastChecked)}"
                        else -> null
                    }
                    if (status != null) Text(status, color = Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    if (feed.description.isNotBlank()) Text(
                        feed.description, color = Lux.dim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp).clickable {
                            PodcastUi.ask.value = PodcastUi.Ask.Description(feed.title, feed.description)
                        },
                    )
                    OutlinedButton(
                        onClick = { PodcastUi.ask.value = PodcastUi.Ask.Unsubscribe(feed) }, enabled = !busy,
                        modifier = Modifier.padding(top = 10.dp),
                    ) { Text("Unsubscribe", color = Lux.text) }
                }
                HorizontalDivider(color = Lux.panel)
            }
            if (episodes.isEmpty()) item(key = "none") {
                Text(
                    "No episodes listed yet. Tap Refresh Podcasts on the Podcasts tab to check this podcast.",
                    color = Lux.dim, modifier = Modifier.padding(20.dp),
                )
            }
            items(episodes, key = { it.guid }) { e ->
                val here = e.trackId?.uppercase()?.let { it in onPhone } == true
                EpisodeRow(e, here, busy) { PodcastUi.download(e, app.prefs.current.podcastsWithoutAsking) }
            }
        }
    }
}

@Composable
private fun EpisodeRow(e: Podcasts.EpisodeInfo, onPhone: Boolean, busy: Boolean, download: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable { PodcastUi.ask.value = PodcastUi.Ask.Description(e.title, e.description.ifBlank { "No description." }) }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(e.title, color = Lux.text, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(
                e.published?.let { dateOf(it) },
                e.duration?.let { lengthOf(it) },
                e.size?.let { sizeOf(it) },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, color = Lux.dim, fontSize = 13.sp, maxLines = 1)
        }
        if (onPhone) {
            Text("On Phone", color = Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp))
        } else {
            IconButton(onClick = download, enabled = !busy && e.url.isNotBlank()) {
                Icon(Icons.Filled.Download, "Download", tint = if (busy) Lux.faint else Lux.accent)
            }
        }
    }
}

private val DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

/** "Mar 3, 2026" from an ISO date. */
private fun dateOf(iso: String): String =
    runCatching { LocalDate.parse(iso.take(10)).format(DATE) }.getOrDefault(iso.take(10))

/** "42 min" or "1 h 5 min". */
private fun lengthOf(ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

private fun sizeOf(bytes: Long): String =
    if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(maxOf(1.0, bytes / 1e6))

// ---- The pop-ups (placed once, at the root) ----------------------------------------------------------

@Composable
fun PodcastDialogs() {
    val app = app()
    val context = LocalContext.current
    var ask by PodcastUi.ask
    val report by Podcasts.report.collectAsState()
    val close = { ask = null }
    val mobile = remember(ask) { Podcasts.onMobileData(context) }
    val mobileNote = if (mobile) "\n\nThis phone is on mobile data, and episodes can be large." else ""

    when (val a = ask) {
        null -> {}
        PodcastUi.Ask.Subscribe -> {
            var address by remember { mutableStateOf("") }
            val keeps = remember { Podcasts.computerKeepsPodcasts() }
            AlertDialog(
                onDismissRequest = close,
                title = { Text("Subscribe to Podcast") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        OutlinedTextField(
                            value = address, onValueChange = { address = it }, singleLine = true,
                            label = { Text("Feed address (RSS link)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Paste the podcast's feed address (its RSS link, from the podcast's website). Subscribing " +
                                "connects to the podcast's website, reads its list of episodes, and downloads the newest one." +
                                mobileNote +
                                if (!keeps) "\n\nLuxTunes on your computer does not keep podcasts from the phone yet. Until it " +
                                    "does, a sync may remove episodes downloaded on the phone." else "",
                            fontSize = 14.sp,
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = address.isNotBlank(), onClick = {
                        ask = null
                        Podcasts.subscribe(address)
                    }) { Text("Subscribe") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
            )
        }
        is PodcastUi.Ask.Refresh -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Refresh Podcasts?") },
            text = {
                Text(
                    "Check ${plural(a.count, "podcast")} for new episodes, and download them? " +
                        "This connects to the podcasts' websites." + mobileNote
                )
            },
            confirmButton = { TextButton(onClick = { ask = null; Podcasts.refreshAll() }) { Text("Refresh") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
        is PodcastUi.Ask.Download -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Download Episode?") },
            text = {
                Text(
                    "Download “${a.episode.title}”" + (a.episode.size?.let { " (${sizeOf(it)})" } ?: "") +
                        "? This connects to the podcast's website." + mobileNote
                )
            },
            confirmButton = { TextButton(onClick = { ask = null; Podcasts.download(a.episode) }) { Text("Download") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
        is PodcastUi.Ask.Unsubscribe -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Unsubscribe?") },
            text = { Text("Unsubscribe from “${a.feed.title}”? The episodes you downloaded stay in your library.") },
            confirmButton = { TextButton(onClick = { ask = null; Podcasts.unsubscribe(a.feed.url) }) { Text("Unsubscribe") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
        is PodcastUi.Ask.Description -> AlertDialog(
            onDismissRequest = close,
            title = { Text(a.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(a.text) }
            },
            confirmButton = { TextButton(onClick = close) { Text("Close") } },
        )
        PodcastUi.Ask.AllowWithoutAsking -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Allow podcasts without asking?") },
            text = {
                Text(
                    "Refresh Podcasts and Download then go ahead without asking each time. The app contacts the " +
                        "website of each podcast you subscribe to, and downloads new episodes from it. Those sites " +
                        "(and services they use to count listeners) see your internet address, as they would for any " +
                        "podcast app. Nothing happens in the background: only when you tap."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    ask = null
                    app.prefs.update { it.copy(podcastsWithoutAsking = true) }
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
    }

    report?.let { r ->
        if (ask == null) AlertDialog(
            onDismissRequest = { Podcasts.reportShown() },
            title = { Text(r.title) },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(r.text) } },
            confirmButton = { TextButton(onClick = { Podcasts.reportShown() }) { Text("OK") } },
        )
    }
}
