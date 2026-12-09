package io.github.metricambient.luxtunes.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.launch
import android.content.Context
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Podcasts on the phone: the Podcasts tab's bar (Subscribe…, Refresh All, Settings),
 * a podcast's All Episodes screen, and their pop-ups. Going online is always a tap, and
 * asks first, every time (there is no setting to skip the question).
 */
object PodcastUi {
    sealed interface Ask {
        data object Subscribe : Ask
        data class Refresh(val count: Int, val url: String? = null) : Ask     // url: just that podcast
        data class Download(val episode: Podcasts.EpisodeInfo) : Ask
        data class DownloadAll(val podcast: String, val episodes: List<Podcasts.EpisodeInfo>) : Ask
        data class Unsubscribe(val feed: Podcasts.FeedInfo) : Ask
        data class Description(val title: String, val text: String) : Ask
    }

    internal val ask = mutableStateOf<Ask?>(null)

    /** Both always ask first: the app never goes online without a yes. */
    fun refresh() {
        ask.value = Ask.Refresh(Podcasts.feeds.value.size)
    }

    /** All Episodes' Refresh: just this podcast. */
    fun refreshOne(url: String) {
        ask.value = Ask.Refresh(1, url)
    }

    /** A download asks first, unless downloads are already under way (it then joins them). */
    fun download(episode: Podcasts.EpisodeInfo) {
        if (Podcasts.downloadsActive()) Podcasts.download(episode) else ask.value = Ask.Download(episode)
    }

    /** Download All for a podcast (from its menu on the Podcasts tab): as on All Episodes. */
    fun downloadAll(app: io.github.metricambient.luxtunes.LuxTunesApp, context: Context, feed: Podcasts.FeedInfo) {
        uiScope.launch {
            val episodes = withContext(Dispatchers.IO) { Podcasts.episodes(feed.url) }
            val onPhone = app.repository.state.value.allTracks.mapTo(HashSet()) { it.id.uppercase() }
            val missing = episodes.filter { e ->
                e.url.isNotBlank() && e.trackId?.uppercase() !in onPhone && e.libTrackId?.uppercase() !in onPhone
            }
            ask.value = when {
                missing.isEmpty() -> Ask.Description("Download All", "All episodes of \u201c${feed.title}\u201d are already on this phone.")
                !Podcasts.onWifi(context) -> Ask.Description("Download All", WIFI_ONLY)
                Podcasts.downloadsActive() -> { Podcasts.downloadMany(missing); null }
                else -> Ask.DownloadAll(feed.title, missing)
            }
        }
    }

    /** A podcast's own menu (⋮, or a long press): Copy RSS Link, Download All, and Unsubscribe…. */
    fun menuFor(app: io.github.metricambient.luxtunes.LuxTunesApp, context: Context, feed: Podcasts.FeedInfo): List<Pair<String, () -> Unit>> = listOf(
        "Copy RSS Link" to {
            context.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("RSS link", feed.url))
            Notice.show("Copied the RSS link.")
        },
        "Download All" to { downloadAll(app, context, feed) },
        "Unsubscribe…" to { ask.value = Ask.Unsubscribe(feed) },
    )

    private val uiScope = kotlinx.coroutines.MainScope()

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
    val fresh by Podcasts.fresh.collectAsState()
    val context = LocalContext.current
    val list = remember(shows, query) { shows.filter { matches(query, it.name, it.artist) } }
    // Subscriptions with no episodes on the phone: shown too, so they can be opened.
    val withEpisodes = remember(shows, feeds, episodeFeeds) { shows.mapNotNull { PodcastUi.feedFor(it, feeds, episodeFeeds) }.toSet() }
    val bare = remember(feeds, withEpisodes, query) { feeds.filter { it.url !in withEpisodes && matches(query, it.title, it.author) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalMiniSpace.current)) {
        item(key = "bar") { PodcastBar(nav, feeds.size) }
        items(list, key = { it.key }) { show ->
            val feed = PodcastUi.feedFor(show, feeds, episodeFeeds)?.let { u -> feeds.firstOrNull { it.url == u } }
            val own = feed?.let { PodcastUi.menuFor(app, context, it) }.orEmpty()
            ListRow(
                title = show.name,
                subtitle = "${show.artist} · ${plural(show.tracks.size, "item")}",
                onClick = { tapGroup(app, nav, show.tracks, action, Routes.album(show.key)) },
                leading = { Artwork(show.artTrack, Modifier.size(56.dp), noteSize = 28.dp) },
                menu = own + groupMenu(show.tracks, nav),
                onLongClick = if (own.isEmpty()) null else ({
                    Dialogs.show(DialogRequest.Choose(show.name, own.map { it.first }, -1) { i -> own[i].second() })
                }),
                badge = PodcastUi.feedFor(show, feeds, episodeFeeds)?.let { fresh[it] }?.let { n -> { NewEpisodes(n) } },
            )
        }
        items(bare, key = { "feed:" + it.url }) { feed ->
            val own = PodcastUi.menuFor(app, context, feed)
            ListRow(
                title = feed.title,
                subtitle = "No episodes on this phone",
                onClick = { nav.go(Routes.podcast(feed.url)) },
                menu = own,
                onLongClick = { Dialogs.show(DialogRequest.Choose(feed.title, own.map { it.first }, -1) { i -> own[i].second() }) },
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
                    "No podcasts on this phone. Tap Subscribe… and paste a podcast's feed address, " +
                        "or choose some on the Podcasts tab of the phone's page in LuxTunes.",
                color = Lux.dim, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(32.dp),
            )
        }
    }
}

/** How many episodes were downloaded on the phone and not seen yet: the number in an accent circle. */
@Composable
private fun NewEpisodes(count: Int) {
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(Lux.accent)
            .semantics { contentDescription = plural(count, "new episode") },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", color = Lux.onAccent, fontSize = if (count > 9) 10.sp else 12.sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Subscribe…, Refresh All, and Settings, with how many there are (or that they are updating). */
@Composable
private fun PodcastBar(nav: NavHostController, count: Int) {
    val busy by Podcasts.busy.collectAsState()
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Subscribe…", enabled = !busy) { PodcastUi.ask.value = PodcastUi.Ask.Subscribe }
            // While podcasts are being checked or downloaded, Refresh becomes Cancel, in the same spot.
            if (busy) Pill("Cancel", enabled = true) { Podcasts.cancel() }
            else Pill("Refresh All", enabled = count > 0) { PodcastUi.refresh() }
            Pill("Settings", enabled = true) { nav.go(Routes.SETTINGS_PODCASTS) }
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

/** A rounded button. `dimmed`: looks unavailable but can still be tapped (to say why). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pill(label: String, enabled: Boolean, dimmed: Boolean = !enabled, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Text(
        label, color = Lux.text, fontSize = 14.sp, maxLines = 1,
        modifier = Modifier
            .alpha(if (dimmed) 0.45f else 1f)
            .clip(RoundedCornerShape(18.dp))
            .background(Lux.raised)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Whether the phone is on Wi-Fi (or a cable) now, following it as it changes. */
@Composable
private fun rememberOnWifi(): Boolean {
    val context = LocalContext.current
    var wifi by remember { mutableStateOf(Podcasts.onWifi(context)) }
    DisposableEffect(Unit) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { wifi = Podcasts.onWifi(context) }
            override fun onLost(network: Network) { wifi = Podcasts.onWifi(context) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { wifi = Podcasts.onWifi(context) }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
    return wifi
}

private const val WIFI_ONLY = "Download All works on Wi-Fi only, since it can be many large files."

/** About how many bytes an episode takes: its feed's size, else its length at 128 kbps; 0 if neither is known. */
private fun estimate(e: Podcasts.EpisodeInfo): Long =
    e.size?.takeIf { it >= 1024 } ?: e.duration?.let { it * 16 } ?: 0L

// ---- All Episodes ------------------------------------------------------------------------------

/** Every episode a podcast's feed lists, newest first: download one, or unsubscribe. */
@Composable
fun PodcastScreen(nav: NavHostController, url: String) {
    // Opened: its number on the Podcasts tab goes.
    DisposableEffect(url) {
        Podcasts.open(url)
        onDispose { Podcasts.close(url) }
    }
    val app = app()
    val feeds by Podcasts.feeds.collectAsState()
    val version by Podcasts.version.collectAsState()
    val busy by Podcasts.busy.collectAsState()
    val queue by Podcasts.queue.collectAsState()
    val downloading by Podcasts.downloading.collectAsState()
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
    val onPhone = remember(library) { library.allTracks.associateBy { it.id.uppercase() } }
    app.repository.placesChanged.collectAsState().value     // read here, so the list redraws as places change
    val wifi = rememberOnWifi()
    // An episode is on the phone as the phone's own download or as LuxTunes' copy.
    fun trackOf(e: Podcasts.EpisodeInfo) = e.trackId?.uppercase()?.let { onPhone[it] } ?: e.libTrackId?.uppercase()?.let { onPhone[it] }
    val missing = episodes.filter { e -> e.url.isNotBlank() && trackOf(e) == null }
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
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // While podcasts are being checked or downloaded, Refresh becomes Cancel.
                        if (busy) Pill("Cancel", enabled = true) { Podcasts.cancel() }
                        else Pill("Refresh", enabled = true) { PodcastUi.refreshOne(url) }
                        // Wi-Fi only: on mobile data it looks unavailable, and a tap or long-press says why.
                        Pill(
                            "Download All", enabled = true,
                            dimmed = missing.isEmpty() || !wifi,
                            onLongClick = if (wifi) null else ({ PodcastUi.ask.value = PodcastUi.Ask.Description("Download All", WIFI_ONLY) }),
                        ) {
                            PodcastUi.ask.value = when {
                                missing.isEmpty() -> PodcastUi.Ask.Description("Download All",
                                    "All episodes of \u201c${feed.title}\u201d are already on this phone.")
                                !wifi -> PodcastUi.Ask.Description("Download All", WIFI_ONLY)
                                // Downloads under way: the rest join them without asking again.
                                Podcasts.downloadsActive() -> { Podcasts.downloadMany(missing); null }
                                else -> PodcastUi.Ask.DownloadAll(feed.title, missing)
                            }
                        }
                        Pill("Unsubscribe…", enabled = true) { PodcastUi.ask.value = PodcastUi.Ask.Unsubscribe(feed) }
                    }
                }
                HorizontalDivider(color = Lux.panel)
            }
            if (episodes.isEmpty()) item(key = "none") {
                Text(
                    "No episodes listed yet. Tap Refresh on the podcast's page, or Refresh All on the Podcasts tab.",
                    color = Lux.dim, modifier = Modifier.padding(20.dp),
                )
            }
            items(episodes, key = { it.guid }) { e ->
                val track = trackOf(e)
                // Played and where you stopped: the phone's own for an episode on it, else LuxTunes'.
                val plays = maxOf(e.plays, track?.playCount ?: 0)
                val place = if (track != null) app.repository.resumePosition(track).takeIf { it > 0 } else e.position
                val length = e.duration ?: track?.totalTime?.takeIf { it > 0 }
                val percent = if (place != null && length != null && length > 0) (place * 100 / length).toInt().takeIf { it in 1..99 } else null
                val state = when {
                    track != null -> Fetch.ON_PHONE
                    downloading?.let { it.feedUrl == e.feedUrl && it.guid == e.guid } == true -> Fetch.DOWNLOADING
                    queue.any { it.feedUrl == e.feedUrl && it.guid == e.guid } -> Fetch.WAITING
                    else -> Fetch.NONE
                }
                EpisodeRow(e, state, played = plays >= 1, percent = percent)
            }
        }
    }
}

/** An episode in All Episodes: on the phone, waiting to download, downloading, or neither. */
private enum class Fetch { ON_PHONE, WAITING, DOWNLOADING, NONE }

/**
 * An episode: a round button in front of one not on the phone (download it; while waiting or
 * downloading, a tap takes it out), its name and details, and a check once played.
 */
@Composable
private fun EpisodeRow(e: Podcasts.EpisodeInfo, state: Fetch, played: Boolean, percent: Int?) {
    Row(
        Modifier.fillMaxWidth()
            .clickable { PodcastUi.ask.value = PodcastUi.Ask.Description(e.title, e.description.ifBlank { "No description." }) }
            .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            when (state) {
                Fetch.ON_PHONE -> {}
                Fetch.NONE -> if (e.url.isNotBlank()) IconButton(onClick = { PodcastUi.download(e) }) {
                    Box(Modifier.size(30.dp).border(2.dp, Lux.accent, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Download, "Download", tint = Lux.accent, modifier = Modifier.size(18.dp))
                    }
                }
                Fetch.WAITING -> IconButton(onClick = { Podcasts.cancelEpisode(e) }) {
                    Box(Modifier.size(30.dp).border(2.dp, Lux.accent, CircleShape).semantics { contentDescription = "Waiting to download. Tap to cancel." })
                }
                Fetch.DOWNLOADING -> IconButton(onClick = { Podcasts.cancelEpisode(e) }) {
                    CircularProgressIndicator(
                        color = Lux.accent, trackColor = Lux.accent.copy(alpha = 0.2f), strokeWidth = 2.dp,
                        modifier = Modifier.size(30.dp).semantics { contentDescription = "Downloading. Tap to cancel." },
                    )
                }
            }
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            // Played: the title greyed, as on the computer.
            Text(e.title, color = if (played) Lux.dim else Lux.text, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(
                e.published?.let { dateOf(it) },
                e.duration?.let { lengthOf(it) },
                percent?.let { "$it%" },
                e.size?.let { sizeOf(it) },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, color = Lux.dim, fontSize = 13.sp, maxLines = 1)
        }
        if (played) Icon(Icons.Filled.Check, "Played", tint = Lux.accent, modifier = Modifier.padding(start = 8.dp).size(20.dp))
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
                            "Paste the podcast's feed address (its RSS link). Subscribing connects to the " +
                                "podcast's website and downloads the newest episode." +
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
        is PodcastUi.Ask.Refresh -> {
            val one = a.url?.let { u -> Podcasts.feeds.value.firstOrNull { it.url == u } }
            AlertDialog(
                onDismissRequest = close,
                title = { Text(if (one != null) "Refresh Podcast?" else "Refresh All?") },
                text = {
                    Text(
                        (if (one != null) "Check \u201c${one.title}\u201d for new episodes, and download them? " +
                            "This connects to the podcast's website."
                        else "Check ${plural(a.count, "podcast")} for new episodes, and download them? " +
                            "This connects to the podcasts' websites.") +
                            "\n\nOnly episodes that came out after the newest one you have are downloaded. " +
                            "Older ones are listed in All Episodes." + mobileNote
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        ask = null
                        if (one != null) Podcasts.refreshOne(one.url) else Podcasts.refreshAll()
                    }) { Text("Refresh") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
            )
        }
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
        is PodcastUi.Ask.DownloadAll -> {
            val bytes = a.episodes.sumOf { estimate(it) }
            val n = a.episodes.size
            AlertDialog(
                onDismissRequest = close,
                title = { Text("Download All?") },
                text = {
                    Text(
                        "Download ${plural(n, "episode")} of \u201c${a.podcast}\u201d? " +
                            (if (bytes > 0) (if (n == 1) "It takes" else "They take") + " about ${sizeOf(bytes)} of space on this phone."
                            else "The podcast does not say how large they are.") +
                            " This connects to the podcast's website."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        ask = null
                        // Still on Wi-Fi? (It may have changed while the question was open.)
                        if (Podcasts.onWifi(context)) Podcasts.downloadMany(a.episodes)
                        else ask = PodcastUi.Ask.Description("Download All", WIFI_ONLY)
                    }) { Text("Download") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
            )
        }
        is PodcastUi.Ask.Unsubscribe -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Unsubscribe?") },
            text = { Text("Unsubscribe from “${a.feed.title}”? The episodes you downloaded stay in your library.") },
            confirmButton = { TextButton(onClick = { ask = null; Podcasts.unsubscribe(a.feed.url) }) { Text("Yes") } },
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

// ---- Podcast Settings ----------------------------------------------------------------------

/**
 * Settings → Library & Sync → Podcasts (and Settings on the Podcasts tab): remove unplayed
 * or played episodes after some days. Both off at first; 30 and 7 days are offered. The same
 * as LuxTunes' Podcast Settings, which come with each sync (and go back when changed here).
 */
@Composable
fun PodcastSettingsScreen(nav: NavHostController) {
    val repo = app().repository
    val s by repo.podcastSettings.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Podcast Settings")
        DaysSetting("Remove unplayed episodes", s.unplayedDays, 30) { repo.setPodcastSettings(it, s.playedDays) }
        HorizontalDivider(color = Lux.panel)
        DaysSetting("Remove played episodes", s.playedDays, 7) { repo.setPodcastSettings(s.unplayedDays, it) }
        HorizontalDivider(color = Lux.panel)
        Text(
            "Unplayed episodes count from when they were downloaded, played ones from when they were last " +
                "played. Episodes you are partway through stay.",
            color = Lux.dim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        if (!s.computerKeeps) Text(
            "Update LuxTunes on your computer to keep these settings the same there.",
            color = Lux.dim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * A switch, and the days (1 to 3650) while it is on. A typed number is kept when the keyboard's
 * Done is tapped or the box is left (not on each digit: typing 30 must not remove at 3).
 */
@Composable
private fun DaysSetting(title: String, days: Int?, offered: Int, change: (Int?) -> Unit) {
    var text by remember(days) { mutableStateOf((days ?: offered).toString()) }
    val keep: () -> Unit = {
        val n = text.toIntOrNull()?.coerceIn(1, 3650)
        if (days != null && n != null && n != days) {
            change(n)
        } else {
            text = (days ?: offered).toString()
        }
    }
    // Leaving the screen with a number typed keeps it too.
    val latest = androidx.compose.runtime.rememberUpdatedState(keep)
    DisposableEffect(Unit) { onDispose { latest.value() } }
    // The days it would use, also while off, so turning it on holds no surprise.
    ToggleRow(title, "After ${plural(days ?: text.toIntOrNull()?.coerceIn(1, 3650) ?: offered, "day")}", days != null) { on ->
        change(if (on) (text.toIntOrNull()?.coerceIn(1, 3650) ?: offered) else null)
    }
    if (days != null) Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { v -> text = v.filter { it.isDigit() }.take(4) },
            singleLine = true,
            label = { Text("Days") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { keep() }),
            modifier = Modifier.width(120.dp).onFocusChanged { if (!it.isFocused) keep() },
        )
        Text("days (1 to 3650)", color = Lux.dim, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
    }
}
