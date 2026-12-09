package io.github.metricambient.luxtunes.data

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Podcasts on the phone, as in LuxTunes: subscribe to a podcast's feed, refresh to get
 * new episodes, and download older ones by hand. Only when asked: nothing here runs in
 * the background, on a schedule, or when the app opens. Every job starts from a tap
 * (Subscribe, Refresh, or Download), after the person said yes to it. There is no
 * setting to skip that question: the app never goes online by itself.
 *
 *  - Subscribe: the feed is read, every episode it lists is remembered, and the newest
 *    one is downloaded.
 *  - Refresh: each feed is read again; episodes it did not list before are downloaded.
 *  - An episode deleted from the library is not downloaded again (it is still listed).
 *  - Unsubscribe forgets the feed; downloaded episodes stay in the library.
 *
 * LuxTunes and the phone keep one set of subscriptions: LuxTunes' arrive in library.db
 * (podcast_feeds), the phone's go back in changes.json (podcast_subscriptions), and an
 * episode downloaded here goes to LuxTunes as a song added on the phone.
 *
 * Only https:// addresses (each redirect too); a feed is at most 16 MiB and an episode
 * at most 4 GiB; a download is written to a hidden part file first, which is removed if
 * it fails or is cancelled. Runs in a foreground service (PodcastService), so it goes on
 * with the screen off.
 */
object Podcasts {
    private const val TAG = "Podcasts"

    data class FeedInfo(
        val url: String,
        val title: String,
        val author: String,
        val description: String,
        val imageUrl: String,
        val lastChecked: String?,
        val lastError: String?,
    )

    data class EpisodeInfo(
        val feedUrl: String,
        val guid: String,
        val title: String,
        val description: String,
        val url: String,
        val published: String?,
        val size: Long?,
        val duration: Long?,
        val kind: String,
        val trackId: String?,
        val plays: Int = 0,             // from LuxTunes (0.9.9): played to the end this many times
        val position: Long? = null,     // from LuxTunes (0.9.9): where you stopped, ms
        val libTrackId: String? = null, // LuxTunes' own copy (it may be on the phone too)
    )

    /** What the floating bar shows: progress (0..1, null: moving by itself), or the result once finished. */
    data class Bar(val text: String, val progress: Float? = null, val finished: Boolean = false, val feedUrl: String? = null)

    /** Something to tell when a job is done: a feed that could not be read, a download that failed. */
    data class Report(val title: String, val text: String)

    private class Problem(message: String) : Exception(message)
    private class Stopped : Exception("Cancelled.")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var repo: Repository? = null
    private var appContext: Context? = null

    private val _feeds = MutableStateFlow<List<FeedInfo>>(emptyList())
    /** The podcasts subscribed to (LuxTunes' and the phone's), by name. */
    val feeds: StateFlow<List<FeedInfo>> = _feeds.asStateFlow()

    /** The new episodes (song IDs, upper case) of each podcast (by feed address), downloaded on the phone and not seen yet. */
    private val freshIds = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val _fresh = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** How many episodes each podcast (by feed address) got on the phone since it was last opened. */
    val fresh: StateFlow<Map<String, Int>> = _fresh.asStateFlow()

    private val _dots = MutableStateFlow<Set<String>>(emptySet())

    /** The new episodes (song IDs, upper case) marked with a dot on the podcast open now. */
    val dots: StateFlow<Set<String>> = _dots.asStateFlow()

    /** The podcast whose page is showing (its new episodes get dots, not a number). */
    @Volatile private var showing: String? = null

    private fun freshPrefs() = appContext?.getSharedPreferences("podcasts", Context.MODE_PRIVATE)

    private fun setFresh(map: Map<String, Set<String>>) {
        val kept = map.filterValues { it.isNotEmpty() }
        freshIds.value = kept
        _fresh.value = kept.mapValues { it.value.size }
        val json = org.json.JSONObject()
        for ((url, ids) in kept) json.put(url, org.json.JSONArray(ids.toList()))
        freshPrefs()?.edit()?.putString("new_episode_ids", json.toString())?.remove("new_episodes")?.apply()
    }

    private fun loadFresh(): Map<String, Set<String>> = runCatching {
        val json = org.json.JSONObject(freshPrefs()?.getString("new_episode_ids", null) ?: return emptyMap())
        json.keys().asSequence().associateWith { url ->
            val a = json.optJSONArray(url)
            (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.toSet()
        }.filterValues { it.isNotEmpty() }
    }.getOrDefault(emptyMap())

    /** A new episode on the phone: a dot at once if its podcast is showing, else counted on the Podcasts tab. */
    @Synchronized
    private fun markFresh(url: String, id: String) {
        val key = id.uppercase()
        if (showing == url) _dots.value = _dots.value + key
        else setFresh(freshIds.value + (url to (freshIds.value[url].orEmpty() + key)))
    }

    /** A podcast's page opened: its new episodes get dots, and its number goes. */
    @Synchronized
    fun open(url: String) {
        showing = url
        val ids = freshIds.value[url].orEmpty()
        _dots.value = ids
        if (ids.isNotEmpty()) setFresh(freshIds.value - url)
    }

    /** That page closed: the dots go, and do not come back. */
    @Synchronized
    fun close(url: String) {
        if (showing != url) return
        showing = null
        _dots.value = emptySet()
    }

    /** An episode started playing: no longer new (no dot, and not counted). */
    @Synchronized
    fun played(id: String) {
        val key = id.uppercase()
        if (key in _dots.value) _dots.value = _dots.value - key
        if (freshIds.value.values.any { key in it }) setFresh(freshIds.value.mapValues { it.value - key })
    }

    private val _episodeFeeds = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Which feed each downloaded episode came from (song ID in upper case to feed address). */
    val episodeFeeds: StateFlow<Map<String, String>> = _episodeFeeds.asStateFlow()

    private val _episodeDates = MutableStateFlow<Map<String, String>>(emptyMap())
    /** When each downloaded episode came out (song ID in upper case to its ISO date), for newest-first lists. */
    val episodeDates: StateFlow<Map<String, String>> = _episodeDates.asStateFlow()

    private val _version = MutableStateFlow(0)
    /** Goes up whenever the episode lists change (screens read them again). */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _bar = MutableStateFlow<Bar?>(null)
    val bar: StateFlow<Bar?> = _bar.asStateFlow()

    private val _report = MutableStateFlow<Report?>(null)
    val report: StateFlow<Report?> = _report.asStateFlow()
    fun reportShown() { _report.value = null }

    private var job: Job? = null
    private var barJob: Job? = null
    @Volatile private var cancelling = false
    @Volatile private var connection: HttpURLConnection? = null

    fun attach(context: Context, repository: Repository) {
        appContext = context.applicationContext
        repo = repository
        loadFresh().let { freshIds.value = it; _fresh.value = it.mapValues { e -> e.value.size } }
        scope.launch { reload() }
    }

    // ---- What the screens show ------------------------------------------------------------

    /** Read the subscriptions again (after a sync, or a change here). */
    fun reload() {
        val db = repo?.db ?: return
        try {
            val library = db.libraryFeeds().associateBy { it["url"] as String }
            val phone = db.phoneFeeds().associateBy { it["url"] as String }
            val subs = db.podcastSubscriptions()
            val urls = (library.keys + subs.filter { it.value.first == "subscribe" }.keys) -
                subs.filter { it.value.first == "unsubscribe" }.keys
            _feeds.value = urls.map { url ->
                val p = phone[url]
                val l = library[url]
                fun pick(key: String) = (p?.get(key) as? String)?.ifBlank { null } ?: (l?.get(key) as? String)?.ifBlank { null }
                FeedInfo(
                    url = url,
                    title = pick("title") ?: subs[url]?.second?.ifBlank { null } ?: url,
                    author = pick("author").orEmpty(),
                    description = pick("description").orEmpty(),
                    imageUrl = pick("image_url").orEmpty(),
                    lastChecked = p?.get("last_checked") as? String,
                    lastError = p?.get("last_error") as? String,
                )
            }.sortedBy { it.title.lowercase() }
            _episodeFeeds.value = db.episodeFeeds()
            _episodeDates.value = db.episodeDates()
            _version.value++
        } catch (e: Exception) {
            AppLog.w(TAG, "couldn't read the podcasts: $e")
        }
    }

    /** A feed's episodes, newest first (call off the main thread). */
    fun episodes(url: String): List<EpisodeInfo> {
        val db = repo?.db ?: return emptyList()
        return db.podcastEpisodes(url).map { r ->
            EpisodeInfo(
                feedUrl = url,
                guid = r["guid"].toString(),
                title = (r["title"] as? String)?.ifBlank { null } ?: "Untitled Episode",
                description = (r["description"] as? String).orEmpty(),
                url = (r["url"] as? String).orEmpty(),
                published = r["published"] as? String,
                size = (r["size"] as? Long)?.takeIf { it > 0 },
                duration = (r["duration"] as? Long)?.takeIf { it > 0 },
                kind = (r["kind"] as? String).orEmpty(),
                trackId = r["track_id"] as? String,
                plays = (r["plays"] as? Long)?.toInt() ?: 0,
                position = (r["position"] as? Long)?.takeIf { it > 0 },
                libTrackId = (r["lib_track_id"] as? String)?.ifBlank { null },
            )
        }.sortedByDescending { it.published.orEmpty() }
    }

    /** Whether LuxTunes on the computer keeps podcast subscriptions (its library.db says so). */
    fun computerKeepsPodcasts(): Boolean = repo?.db?.meta("podcast_feeds") == "1"

    /** On Wi-Fi (or a cable) now: Download All only goes ahead then. */
    fun onWifi(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** On mobile data (or another network that counts what it sends): episodes can be large. */
    fun onMobileData(context: Context): Boolean =
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered }.getOrNull() == true

    // ---- Doing (each starts from a tap) -------------------------------------------------------

    /** Subscribe to the feed at this address (as typed or pasted), and download its newest episode. */
    fun subscribe(typed: String) {
        val url = try {
            PodcastFeed.normalizeUrl(typed)
        } catch (e: PodcastFeed.FeedError) {
            _report.value = Report("Could not subscribe", e.message.orEmpty())
            return
        }
        _feeds.value.firstOrNull { it.url.equals(url, ignoreCase = true) }?.let {
            _report.value = Report("Already subscribed", "You already subscribe to “${it.title}”.")
            return
        }
        start(url) {
            showBar(Bar("Reading the feed…", feedUrl = url))
            val feed = try {
                fetchFeed(url)
            } catch (e: Stopped) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "could not subscribe: ${message(e)}")
                finish("Could not subscribe.", Report("Could not subscribe", message(e)))
                return@start
            }
            val db = repo!!.db
            val known = db.knownGuids(url)
            savePhoneFeed(feed, null)
            db.savePhoneEpisodes(url, feed.episodes)
            if (url !in db.libraryFeeds().mapNotNull { it["url"] as? String }) db.setPodcastSubscription(url, "subscribe", feed.title)
            repo!!.podcastsChanged()
            reload()
            AppLog.i(TAG, "subscribed to “${feed.title}”: ${feed.episodes.size} episodes listed")
            val newest = feed.episodes.firstOrNull { it.guid !in known }
            if (newest == null) {
                finish("Subscribed to “${feed.title}”.", null)
                return@start
            }
            val problems = downloadAll(listOf(feed to newest))
            finish(
                if (problems.isEmpty()) "Subscribed to “${feed.title}”." else "Subscribed, but the newest episode could not be downloaded.",
                problems.takeIf { it.isNotEmpty() }?.let { Report("Subscribed to “${feed.title}”", it.joinToString("\n\n")) },
            )
        }
    }

    /** Check every subscribed podcast for new episodes, and download them. */
    fun refreshAll() = refresh(_feeds.value)

    /** Check just this podcast for new episodes (All Episodes' Refresh). */
    fun refreshOne(url: String) {
        refresh(_feeds.value.filter { it.url == url })
    }

    /**
     * The date a refresh counts from, the latest of: the newest episode already listed for this
     * podcast (on the phone or by LuxTunes), the newest of its episodes in the library (when it
     * came out, else when it was added), and when it was subscribed to. Null when none is known:
     * then a refresh only lists the episodes and downloads none.
     */
    private fun newestKnown(info: FeedInfo): String? {
        val r = repo!!
        val db = r.db
        val listed = db.podcastEpisodes(info.url).mapNotNull { (it["published"] as? String)?.ifBlank { null } }.maxOrNull()
        val added = db.libraryFeeds().firstOrNull { it["url"] == info.url }?.let { (it["added"] as? String)?.ifBlank { null } }
        val feeds = _episodeFeeds.value
        val dates = _episodeDates.value
        val inLibrary = r.state.value.allTracks
            .filter { t -> t.mediaKind == "podcast" && (feeds[t.id.uppercase()] == info.url || t.album.equals(info.title, ignoreCase = true)) }
            .mapNotNull { t ->
                dates[t.id.uppercase()] ?: (t.raw["release_date"] as? String)?.ifBlank { null } ?: (t.raw["date_added"] as? String)?.ifBlank { null }
            }.maxOrNull()
        return listOfNotNull(listed, added, inLibrary).maxOrNull()
    }

    /**
     * What a refresh downloads: episodes not listed before AND published after `cutoff`, newest
     * first. Never the podcast's older episodes (All Episodes lists them, to download by hand).
     */
    fun newEpisodes(episodes: List<PodcastFeed.Episode>, known: Set<String>, cutoff: String?): List<PodcastFeed.Episode> {
        if (cutoff == null) return emptyList()
        return episodes.filter { it.guid !in known && it.published != null && it.published > cutoff }
            .sortedByDescending { it.published }
    }

    private fun refresh(list: List<FeedInfo>) {
        if (list.isEmpty()) return
        start(list.singleOrNull()?.url) {
            val problems = ArrayList<String>()
            val wanted = ArrayList<Pair<PodcastFeed.Feed, PodcastFeed.Episode>>()
            val db = repo!!.db
            list.forEachIndexed { i, info ->
                showBar(Bar("Checking ${i + 1} of ${list.size}: ${info.title}", i.toFloat() / list.size, feedUrl = info.url))
                try {
                    val feed = fetchFeed(info.url)
                    val cutoff = newestKnown(info)
                    val known = db.knownGuids(info.url)
                    savePhoneFeed(feed, null)
                    db.savePhoneEpisodes(info.url, feed.episodes)       // the All Episodes list, brought up to date
                    wanted += newEpisodes(feed.episodes, known, cutoff).map { feed to it }
                } catch (e: Stopped) {
                    throw e
                } catch (e: Exception) {
                    val text = message(e)
                    AppLog.w(TAG, "could not check “${info.title}”: $text")
                    db.savePhoneFeed(info.url, null, null, null, null, now(), text)
                    problems += "${info.title}: $text"
                }
            }
            reload()
            AppLog.i(TAG, "checked ${list.size} podcasts: ${wanted.size} new episodes")
            problems += downloadAll(wanted)
            val got = wanted.size - problems.count { it.startsWith("\u0001") }
            val clean = problems.map { it.removePrefix("\u0001") }
            finish(
                when {
                    wanted.isEmpty() && clean.isEmpty() -> "No new episodes."
                    wanted.isEmpty() -> "No new episodes. Some podcasts could not be checked."
                    else -> "${plural(got, "new episode")} downloaded." + if (clean.isNotEmpty()) " Some had problems." else ""
                },
                clean.takeIf { it.isNotEmpty() }?.let { Report("Refresh All", it.joinToString("\n\n")) },
            )
        }
    }

    private val _queue = MutableStateFlow<List<EpisodeInfo>>(emptyList())

    /** Episodes waiting to be downloaded, in order. */
    val queue: StateFlow<List<EpisodeInfo>> = _queue.asStateFlow()

    private val _downloading = MutableStateFlow<EpisodeInfo?>(null)

    /** The episode being downloaded now. */
    val downloading: StateFlow<EpisodeInfo?> = _downloading.asStateFlow()

    /** The episode being downloaded is to stop (just that one). */
    @Volatile private var skipCurrent = false

    private fun same(a: EpisodeInfo, b: EpisodeInfo) = a.feedUrl == b.feedUrl && a.guid == b.guid

    /** Downloads are waiting or under way (a new one joins them without asking again). */
    fun downloadsActive(): Boolean = _downloading.value != null || _queue.value.isNotEmpty()

    /** Download one episode the feed lists (from All Episodes). */
    fun download(episode: EpisodeInfo) = downloadMany(listOf(episode))

    /**
     * Add these episodes to the downloads (ones already waiting or downloading are left out).
     * They download one after another; Cancel stops them all, and cancelEpisode just one.
     */
    fun downloadMany(episodes: List<EpisodeInfo>) {
        synchronized(this) {
            val known = _queue.value + listOfNotNull(_downloading.value)
            _queue.value = _queue.value + episodes.filter { e -> known.none { same(it, e) } }.distinctBy { it.feedUrl to it.guid }
        }
        startQueue()
    }

    /** Stop one episode: taken out of the queue, or (downloading) stopped, its partial file removed. */
    fun cancelEpisode(episode: EpisodeInfo) {
        synchronized(this) {
            if (_queue.value.any { same(it, episode) }) {
                _queue.value = _queue.value.filter { !same(it, episode) }
                return
            }
            if (_downloading.value?.let { same(it, episode) } != true) return
            skipCurrent = true
        }
        runCatching { connection?.disconnect() }
    }

    private fun startQueue() {
        val first = _queue.value.firstOrNull() ?: return
        start(first.feedUrl) { runQueue() }
    }

    /** The downloads, one at a time, until none wait. */
    private suspend fun runQueue() {
        val db = repo!!.db
        var got = 0
        var stopped = 0
        var lastTitle = ""
        val problems = ArrayList<String>()
        try {
            while (true) {
                val e = synchronized(this) {
                    val next = _queue.value.firstOrNull()
                    if (next != null) {
                        _queue.value = _queue.value.drop(1)
                        _downloading.value = next
                        skipCurrent = false
                    }
                    next
                } ?: break
                try {
                    val info = _feeds.value.firstOrNull { it.url == e.feedUrl } ?: continue
                    // Never a second copy: an episode whose LuxTunes copy is already on the phone is left out.
                    if (db.computerCopy(info.url, e.guid) != null) continue
                    val feed = PodcastFeed.Feed(info.url, info.title, info.author, info.description, info.imageUrl)
                    val episode = PodcastFeed.Episode(e.guid, e.title, e.url, e.published, e.description, e.size, e.duration, e.kind)
                    fun text() = _queue.value.size.let { left -> if (left > 0) "Downloading ($left more): ${e.title}" else "Downloading: ${e.title}" }
                    showBar(Bar(text(), 0f, feedUrl = feed.url))
                    try {
                        downloadOne(feed, episode) { p -> _bar.value = Bar(text(), p, feedUrl = feed.url) }
                        got++
                        lastTitle = e.title
                    } catch (x: Stopped) {
                        throw x
                    } catch (x: Exception) {
                        when {
                            cancelling -> throw Stopped()
                            skipCurrent -> stopped++
                            else -> {
                                AppLog.w(TAG, "download failed (“${info.title}”): ${message(x)}")
                                problems += "${e.title}: ${message(x)}"
                            }
                        }
                    }
                } finally {
                    _downloading.value = null
                }
            }
        } catch (x: Stopped) {
            _queue.value = emptyList()
            AppLog.i(TAG, "downloads cancelled after $got")
            finish(if (got > 0) "${plural(got, "episode")} downloaded, then cancelled." else "Download cancelled.", null)
            return
        }
        finish(
            when {
                problems.isEmpty() && got == 0 -> if (stopped > 0) "Download cancelled." else "Nothing to download."
                problems.isEmpty() && got == 1 -> "Downloaded \u201c$lastTitle\u201d."
                problems.isEmpty() -> "${plural(got, "episode")} downloaded."
                got == 0 && problems.size == 1 -> "The episode could not be downloaded."
                else -> "${plural(got, "episode")} downloaded. Some had problems."
            },
            problems.takeIf { it.isNotEmpty() }?.let { Report("Download", it.joinToString("\n\n")) },
        )
    }

    /** Forget the feed. The episodes downloaded stay in the library. */
    fun unsubscribe(url: String) {
        if (_busy.value) return
        val r = repo ?: return
        scope.launch {
            val db = r.db
            val onComputer = url in db.libraryFeeds().mapNotNull { it["url"] as? String }
            // LuxTunes is told (if it keeps podcasts); a subscription it never had is just dropped.
            if (onComputer || computerKeepsPodcasts()) db.setPodcastSubscription(url, "unsubscribe", null)
            else db.deletePodcastSubscriptions(listOf(url))
            db.deletePhoneFeed(url)
            r.podcastsChanged()
            reload()
        }
    }

    /** Cancel Refresh or a download: the file being downloaded is removed. */
    fun cancel() {
        _queue.value = emptyList()
        if (!_busy.value) return
        cancelling = true
        _bar.value?.let { if (!it.finished) _bar.value = it.copy(text = "Cancelling…", progress = null) }
        runCatching { connection?.disconnect() }
    }

    // ---- The job --------------------------------------------------------------------------

    /** One job at a time, kept going by the foreground service. */
    private fun start(feedUrl: String?, work: suspend () -> Unit) {
        val context = appContext ?: return
        if (repo == null) return
        synchronized(this) {
            if (_busy.value) return
            _busy.value = true
        }
        cancelling = false
        barJob?.cancel()
        _bar.value = Bar("Starting…", feedUrl = feedUrl)
        runCatching { ContextCompat.startForegroundService(context, Intent(context, PodcastService::class.java)) }
        job = scope.launch {
            try {
                work()
            } catch (e: Stopped) {
                finish("Cancelled.", null)
            } catch (e: Exception) {
                AppLog.w(TAG, "podcast job failed", e)
                finish("Something went wrong.", Report("Podcasts", message(e)))
            } finally {
                connection = null
                _busy.value = false
                reload()
                startQueue()            // downloads asked for while something else ran
            }
        }
    }

    private fun showBar(b: Bar) {
        if (cancelling) throw Stopped()
        _bar.value = b
    }

    /** The result in the bar for a few seconds; problems in a pop-up. */
    private fun finish(text: String, report: Report?) {
        val shown = Bar(text, 1f, finished = true, feedUrl = _bar.value?.feedUrl)
        _bar.value = shown
        if (report != null) _report.value = report
        barJob?.cancel()
        barJob = scope.launch {
            delay(6_000)
            if (_bar.value == shown) _bar.value = null
        }
    }

    private fun savePhoneFeed(feed: PodcastFeed.Feed, error: String?) {
        repo!!.db.savePhoneFeed(feed.url, feed.title, feed.author, feed.description, feed.imageUrl, now(), error)
    }

    /**
     * Download these episodes one after another. Returns the problems, each starting with
     * "\u0001" (so the caller can count the episodes that failed).
     */
    private suspend fun downloadAll(all: List<Pair<PodcastFeed.Feed, PodcastFeed.Episode>>): List<String> {
        val problems = ArrayList<String>()
        // Never a second copy: an episode whose LuxTunes copy is already on the phone is left out.
        val db = repo!!.db
        val list = all.filter { (feed, e) -> db.computerCopy(feed.url, e.guid) == null }
        list.forEachIndexed { i, (feed, e) ->
            val prefix = if (list.size > 1) "Downloading ${i + 1} of ${list.size}: " else "Downloading: "
            showBar(Bar(prefix + e.title, 0f, feedUrl = feed.url))
            try {
                downloadOne(feed, e) { p -> _bar.value = Bar(prefix + e.title, p, feedUrl = feed.url) }
            } catch (x: Stopped) {
                throw x
            } catch (x: Exception) {
                if (cancelling) throw Stopped()
                AppLog.w(TAG, "download failed (“${feed.title}”): ${message(x)}")
                problems += "\u0001${e.title}: ${message(x)}"
            }
        }
        return problems
    }

    /** One episode: into the LuxTunes folder where LuxTunes would put it, then into the library. */
    private suspend fun downloadOne(feed: PodcastFeed.Feed, e: PodcastFeed.Episode, progress: (Float) -> Unit) {
        val r = repo!!
        val folder = r.libraryFolder() ?: throw Problem("There is no LuxTunes library on this phone yet. Sync once with LuxTunes on the computer.")
        val address = PodcastFeed.episodeUrl(e.url) ?: throw Problem("The episode's address is not a web address.")
        val ext = PodcastFeed.extensionFor(e.url, e.kind)
        // LuxTunes Media/Podcasts/<podcast>/<episode title>.mp3, with " 2", " 3"… on a clash.
        val base = listOf(
            FolderImport.MEDIA, "Podcasts",
            FolderImport.safeName(feed.title.ifBlank { "Unknown Podcast" }, FolderImport.FOLDER_MAX, true),
            FolderImport.safeName(e.title.ifBlank { "Untitled Episode" }, FolderImport.FILE_MAX, false),
        ).joinToString("/")
        // A download cut off before (the app was closed meanwhile) left its part file: gone now.
        File(folder, base.substringBeforeLast('/')).listFiles { f -> f.name.startsWith(".") && f.name.endsWith(PART) }
            ?.forEach { it.delete() }
        val taken = r.pathsInUse()
        var relative = "$base.$ext"
        var n = 2
        while (relative.lowercase() in taken || File(folder, relative).exists() || partFile(File(folder, relative)).exists()) {
            relative = "$base ${n++}.$ext"
        }
        val target = LuxFolder.inside(folder, relative) ?: throw Problem("The episode's name could not be used.")
        target.parentFile?.mkdirs()
        val part = partFile(target)
        try {
            fetchTo(address, part, e.size, progress)
            if (!part.renameTo(target)) throw IOException("the finished download could not be renamed")
        } finally {
            if (part.exists()) part.delete()
        }
        appContext?.let { MediaScannerConnection.scanFile(it, arrayOf(target.path), null, null) }
        val cover = coverFor(folder, relative.substringBeforeLast('/'), feed.imageUrl)

        // Its details: the feed's win; the file's own tags only where the feed says nothing.
        val tags = FolderImport.readTags(target) ?: emptyMap()
        val id = r.newTrackId()
        val year = e.published?.take(4)?.toIntOrNull() ?: (tags["year"] as? Int ?: 0)
        val video = ext in setOf("mp4", "m4v", "mov")
        val row = HashMap<String, Any?>(tags)
        row += mapOf(
            "id" to id,
            "path" to relative,
            "media_kind" to "podcast",
            "name" to e.title,
            "album" to feed.title,
            "genre" to "Podcast",
            "artist" to ((tags["artist"] as? String)?.ifBlank { null } ?: feed.author.ifBlank { null } ?: feed.title),
            "year" to year,
            "release_date" to e.published,
            "description" to e.description.ifBlank { null },
            "total_time" to ((tags["total_time"] as? Long)?.takeIf { it > 0 } ?: e.duration ?: 0L),
            "size" to target.length(),
            "kind" to if (video) "MPEG-4 video file" else (tags["kind"] ?: "Audio file"),
            "bookmarkable" to 1,
            "skip_when_shuffling" to 1,
            "date_added" to (tags["date_added"] ?: now()),
            "podcast_feed" to feed.url,
            "podcast_guid" to e.guid,
            "artwork" to cover,
        )
        // Listed on the phone's side too (an episode only LuxTunes' list had), then marked downloaded.
        r.db.savePhoneEpisodes(feed.url, listOf(e))
        r.db.setEpisodeTrack(feed.url, e.guid, id)
        r.addDownloaded(row)
        AppLog.i(TAG, "downloaded an episode of “${feed.title}” (.$ext, ${target.length() / 1024} KB)")
        appContext?.let { SponsorScan.downloaded(it) }      // looked through for sponsor segments right away
        markFresh(feed.url, id)
        reload()
    }

    /**
     * The podcast's cover, beside its episodes ("…/Podcasts/<podcast>/cover.jpg"): downloaded
     * once (with the episode the person asked for), at most 8 MiB, and kept only if it really
     * is a JPEG or PNG. Returns its path in the LuxTunes folder, or null (the episode then shows
     * the art inside its file). A cover that cannot be had never stops the episode.
     */
    private fun coverFor(folder: File, dir: String, imageUrl: String): String? {
        for (name in listOf("cover.jpg", "cover.png")) {
            if (File(folder, "$dir/$name").isFile) return "$dir/$name"
        }
        val address = PodcastFeed.episodeUrl(imageUrl.trim()) ?: return null
        return try {
            val conn = open(address, "image/jpeg, image/png", 30_000)
            val data = try {
                conn.inputStream.use { readLimited(it, PodcastFeed.MAX_IMAGE, "The cover is larger than 8 MB.") }
            } finally {
                conn.disconnect()
            }
            val jpeg = data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() && data[2] == 0xFF.toByte()
            val png = data.size > 8 && data.copyOfRange(0, 8).contentEquals(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            if (!jpeg && !png) return null
            val name = if (jpeg) "cover.jpg" else "cover.png"
            val target = LuxFolder.inside(folder, "$dir/$name") ?: return null
            val part = partFile(target)
            try {
                part.writeBytes(data)
                if (!part.renameTo(target)) return null
            } finally {
                if (part.exists()) part.delete()
            }
            appContext?.let { MediaScannerConnection.scanFile(it, arrayOf(target.path), null, null) }
            "$dir/$name"
        } catch (e: Stopped) {
            throw e
        } catch (e: Exception) {
            AppLog.i(TAG, "no cover for $dir: $e")
            null
        }
    }

    /** Hidden while it downloads, so nothing takes a half-finished file. */
    private fun partFile(target: File) = File(target.parentFile, ".${target.name}$PART")
    private const val PART = ".luxtunes-download"

    // ---- Going online ---------------------------------------------------------------------

    private fun now(): String = DateTimeFormatter.ISO_INSTANT.format(Instant.now().atOffset(ZoneOffset.UTC).withNano(0).toInstant())

    private fun userAgent(): String {
        val version = runCatching {
            val c = appContext!!
            c.packageManager.getPackageInfo(c.packageName, 0).versionName
        }.getOrNull() ?: "dev"
        return "LuxTunes-Mobile/$version"
    }

    /** GET an https:// address, following redirects only to other https:// addresses. */
    private fun open(url: String, accept: String, readTimeout: Int): HttpURLConnection {
        var address = url
        for (hop in 0 until 10) {
            if (cancelling) throw Stopped()
            if (!PodcastFeed.secure(address)) {
                throw Problem(if (hop == 0) "LuxTunes only uses secure (https://) addresses for podcasts."
                    else "The podcast's website sent the app to an address that is not secure (https://).")
            }
            val conn = try {
                (URL(address).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    this.readTimeout = readTimeout
                    setRequestProperty("User-Agent", userAgent())
                    setRequestProperty("Accept", accept)
                }
            } catch (e: Exception) {
                throw Problem("That is not a web address.")
            }
            connection = conn
            val code = try {
                conn.responseCode
            } catch (e: IOException) {
                conn.disconnect()
                if (cancelling) throw Stopped()
                throw Problem("Could not reach the podcast's website.")
            }
            if (code in 300..399) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) throw Problem("The podcast's website answered with an error ($code).")
                address = try { URI(address).resolve(next.trim()).toString() } catch (e: Exception) {
                    throw Problem("The podcast's website sent the app to an address that could not be read.")
                }
                continue
            }
            if (code != 200) {
                conn.disconnect()
                throw Problem("The podcast's website answered with an error ($code).")
            }
            return conn
        }
        throw Problem("The podcast's website redirected too many times.")
    }

    private fun fetchFeed(url: String): PodcastFeed.Feed {
        val conn = open(url, "application/rss+xml, application/atom+xml, application/xml, text/xml, */*", 30_000)
        val data = try {
            conn.inputStream.use { readLimited(it, PodcastFeed.MAX_FEED, "The feed is larger than 16 MB.") }
        } catch (e: Problem) {
            throw e
        } catch (e: IOException) {
            if (cancelling) throw Stopped()
            throw Problem("Could not reach the podcast's website.")
        } finally {
            conn.disconnect()
        }
        return PodcastFeed.parse(data, url)
    }

    private fun readLimited(input: InputStream, limit: Long, tooBig: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (cancelling) throw Stopped()
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw Problem(tooBig)
            out.write(buffer, 0, n)
        }
    }

    /** Download to `part`; progress(0..1) when the size is known. The caller removes `part` on failure. */
    private fun fetchTo(url: String, part: File, expected: Long?, progress: (Float) -> Unit) {
        val conn = open(url, "*/*", 60_000)
        try {
            val kind = conn.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (kind.startsWith("text/")) throw Problem("The podcast's website sent a web page instead of the episode.")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: expected ?: 0L
            if (total > PodcastFeed.MAX_EPISODE) throw Problem("The episode is larger than 4 GB.")
            var done = 0L
            var shown = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (cancelling) throw Stopped()
                        if (skipCurrent) throw Problem("Cancelled.")
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > PodcastFeed.MAX_EPISODE) throw Problem("The episode is larger than 4 GB.")
                        out.write(buffer, 0, n)
                        val t = System.currentTimeMillis()
                        if (total > 0 && t - shown > 300) {
                            shown = t
                            progress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (done == 0L) throw Problem("The podcast's website sent an empty file.")
        } catch (e: IOException) {
            if (cancelling) throw Stopped()
            throw Problem("The download stopped: could not reach the podcast's website.")
        } finally {
            conn.disconnect()
        }
    }

    private fun message(e: Exception): String = when (e) {
        is Problem -> e.message.orEmpty()
        is PodcastFeed.FeedError -> e.message.orEmpty()
        is IOException -> "Could not reach the podcast's website."
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun plural(n: Int, one: String) = "$n ${if (n == 1) one else one + "s"}"
}
