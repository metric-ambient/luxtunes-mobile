package io.github.metricambient.luxtunes.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.metricambient.luxtunes.BuildConfigInfo
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.SourceFolder
import io.github.metricambient.luxtunes.data.SourcePlaylist
import io.github.metricambient.luxtunes.data.ThemeColors
import io.github.metricambient.luxtunes.data.ThemeStyle
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.fold
import io.github.metricambient.luxtunes.ui.Lux
import io.github.metricambient.luxtunes.ui.UpdateCheck
import io.github.metricambient.luxtunes.ui.UpdateDialogs
import io.github.metricambient.luxtunes.ui.app
import io.github.metricambient.luxtunes.ui.formatLength
import io.github.metricambient.luxtunes.ui.formatTime
import io.github.metricambient.luxtunes.ui.plural
import kotlinx.coroutines.flow.MutableStateFlow

/** Room for the TV's edges (some TVs cut off the outside of the picture). */
private val EDGE = PaddingValues(horizontal = 48.dp, vertical = 27.dp)

private val TABS = listOf("Music", "Movies", "TV Shows", "Podcasts", "Audiobooks", "Playlists", "Search", "Settings")

@Composable
fun TvRoot() {
    val app = app()
    val nav = remember { TvNav() }
    val source = app.repository.source
    val none = remember { MutableStateFlow(emptyList<Track>()) }
    val items by (source?.items ?: none).collectAsState()
    val lib = remember(items) { TvLibrary(items) }
    val pages = rememberSaveableStateHolder()

    BackHandler(enabled = nav.stack.size > 1) { nav.back() }
    Box(Modifier.fillMaxSize().background(Lux.background)) {
        val page = nav.page
        pages.SaveableStateProvider(page.toString()) {
            when (page) {
                TvPage.Home -> HomePage(nav, lib)
                is TvPage.Album -> lib.album(page.key)?.let { AlbumPage(nav, it) } ?: Gone(nav)
                is TvPage.Artist -> ArtistPage(nav, lib, page.name)
                is TvPage.Show -> lib.show(page.name)?.let { ShowPage(nav, it) } ?: Gone(nav)
                is TvPage.Item -> app.repository.track(page.id)?.let { ItemPage(nav, lib, it, page.albumKey) } ?: Gone(nav)
                is TvPage.Folder -> FolderPage(nav, page.id)
                is TvPage.Playlist -> PlaylistPage(nav, page.id)
                TvPage.NowPlaying -> NowPlayingPage(nav)
                TvPage.Video -> VideoPage(nav)
            }
        }
    }
    UpdateDialogs()
}

/** Something that is no longer in the library: go back. */
@Composable
private fun Gone(nav: TvNav) {
    androidx.compose.runtime.LaunchedEffect(Unit) { nav.back() }
}

// ---- Playing ------------------------------------------------------------------------------

/** Play `list` from `start`, and show Now Playing (or the video). */
fun play(app: LuxTunesApp, nav: TvNav, list: List<Track>, start: Int = 0) {
    if (list.isEmpty()) return
    app.player.play(list, start.coerceIn(0, list.lastIndex))
    nav.go(if (list[start.coerceIn(0, list.lastIndex)].isVideo) TvPage.Video else TvPage.NowPlaying)
}

fun shuffle(app: LuxTunesApp, nav: TvNav, list: List<Track>) {
    if (list.isEmpty()) return
    app.player.shuffle(list)
    nav.go(TvPage.NowPlaying)
}

/** Choosing an item in a list: a video opens its page (Resume or Play from Beginning); anything else plays. */
private fun choose(app: LuxTunesApp, nav: TvNav, list: List<Track>, index: Int, albumKey: String?) {
    val t = list[index]
    if (t.isVideo) nav.go(TvPage.Item(t.id, albumKey)) else play(app, nav, list, index)
}

// ---- Home: the tabs -----------------------------------------------------------------------

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HomePage(nav: TvNav, lib: TvLibrary) {
    val app = app()
    val state by app.player.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(TABS.first()) }
    var musicView by rememberSaveable { mutableStateOf("Albums") }
    val source = app.repository.source
    val playlists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val folders by (source?.folders ?: remember { MutableStateFlow(emptyList<SourceFolder>()) }).collectAsState()

    val keys = TABS.map { "tab:$it" } + when (tab) {
        "Music" -> listOf("music:Albums", "music:Artists", "music:Songs") + when (musicView) {
            "Artists" -> lib.artists.map { "artist:${it.first}" }
            "Songs" -> lib.songs.map { "song:${it.id}" }
            else -> lib.albums.map { "album:${it.key}" }
        }
        "Movies" -> lib.movies.map { "item:${it.id}" }
        "TV Shows" -> lib.shows.map { "show:${it.name}" }
        "Podcasts" -> lib.podcasts.map { "album:${it.key}" }
        "Audiobooks" -> lib.audiobooks.map { "album:${it.key}" }
        "Playlists" -> folders.map { "folder:${it.id}" } + playlists.map { "playlist:${it.id}" }
        else -> emptyList()
    }
    val focus = rememberPageFocus("Home", keys)
    val tabs = rememberSaveableStateHolder()

    Column(Modifier.fillMaxSize().padding(EDGE)) {
        // Moving up into the tabs goes back to the chosen one, not the nearest.
        Row(Modifier.focusRestorer(), verticalAlignment = Alignment.CenterVertically) {
            Text("LuxTunes", color = Lux.accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(28.dp))
            for (name in TABS) {
                TvTab(name, selected = tab == name, focus = focus, key = "tab:$name") { tab = name }
                Spacer(Modifier.width(6.dp))
            }
            Spacer(Modifier.weight(1f))
            val current = state.currentId?.let { app.repository.track(it) }
            if (current != null) {
                TvButton("Now Playing", { nav.go(if (current.isVideo) TvPage.Video else TvPage.NowPlaying) }, focus = focus, key = "now")
            }
        }
        Spacer(Modifier.height(18.dp))
        Box(Modifier.weight(1f)) {
            tabs.SaveableStateProvider(tab) {
                when (tab) {
                    "Music" -> Column {
                        Row(Modifier.focusRestorer()) {
                            for (view in listOf("Albums", "Artists", "Songs")) {
                                TvTab(view, selected = musicView == view, focus = focus, key = "music:$view", small = true) { musicView = view }
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        tabs.SaveableStateProvider("music:$musicView") {
                            when (musicView) {
                                "Artists" -> LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                    items(lib.artists, key = { it.first }) { (artist, albums) ->
                                        TvRow(artist, plural(albums.size, "album"), albums.first().first, focus, "artist:$artist") {
                                            nav.go(TvPage.Artist(artist))
                                        }
                                    }
                                }
                                "Songs" -> LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                    itemsIndexed(lib.songs, key = { _, t -> t.id }) { i, t ->
                                        TvRow(t.displayName, "${t.artist} · ${t.album}", t, focus, "song:${t.id}", trailing = formatTime(t.totalTime)) {
                                            play(app, nav, lib.songs, i)
                                        }
                                    }
                                }
                                else -> AlbumGrid(lib.albums, focus) { nav.go(TvPage.Album(it.key)) }
                            }
                        }
                    }
                    "Movies" -> CoverGrid(lib.movies, { it.id }) { t ->
                        TvCard(t.displayName, t.year.takeIf { it > 0 }?.toString(), t, { nav.go(TvPage.Item(t.id, null)) },
                            focus, "item:${t.id}", marks = t)
                    }
                    "TV Shows" -> CoverGrid(lib.shows, { it.name }) { show ->
                        TvCard(show.name, plural(show.seasons.size, "season"), show.seasons.first().first,
                            { nav.go(TvPage.Show(show.name)) }, focus, "show:${show.name}")
                    }
                    "Podcasts" -> AlbumGrid(lib.podcasts, focus) { nav.go(TvPage.Album(it.key)) }
                    "Audiobooks" -> AlbumGrid(lib.audiobooks, focus) { nav.go(TvPage.Album(it.key)) }
                    "Playlists" -> PlaylistList(nav, null, folders, playlists, focus)
                    "Search" -> SearchPane(nav, lib)
                    "Settings" -> SettingsPane()
                }
            }
        }
    }
}

/** A tab at the top: chosen as soon as it has focus. */
@Composable
private fun TvTab(name: String, selected: Boolean, focus: PageFocus, key: String, small: Boolean = false, choose: () -> Unit) {
    TvFocusable(onClick = choose, focus = focus, key = key, shape = RoundedCornerShape(50), grow = 1.04f, onFocused = choose) { focused ->
        Text(
            name,
            fontSize = if (small) 17.sp else 19.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = when {
                focused -> Lux.background
                selected -> Lux.accent
                else -> Lux.dim
            },
            modifier = Modifier
                .background(if (focused) Lux.accent else Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** Covers in rows, as many across as fit. */
@Composable
private fun <T> CoverGrid(list: List<T>, key: (T) -> String, card: @Composable (T) -> Unit) {
    if (list.isEmpty()) {
        Text("Nothing here yet.", color = Lux.dim, fontSize = 18.sp, modifier = Modifier.padding(12.dp))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(170.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(list, key = key) { card(it) }
    }
}

@Composable
private fun AlbumGrid(albums: List<TvAlbum>, focus: PageFocus, open: (TvAlbum) -> Unit) =
    CoverGrid(albums, { it.key }) { a ->
        TvCard(a.name, a.artist, a.first, { open(a) }, focus, "album:${a.key}")
    }

/** A line in a list: a small picture (or number), the name, a second line, and something at the end. */
@Composable
private fun TvRow(
    title: String, subtitle: String?, art: Track?, focus: PageFocus, key: String,
    trailing: String? = null, number: Int? = null, dimTitle: Boolean = false, marks: Track? = null,
    onClick: () -> Unit,
) {
    val repo = app().repository
    repo.placesChanged.collectAsState().value       // redraw when a place changes
    TvFocusable(onClick, Modifier.fillMaxWidth().padding(vertical = 3.dp), focus, key, grow = 1.02f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) Lux.panel else Color.Transparent).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (number != null) {
                Text("$number", color = Lux.dim, fontSize = 17.sp, modifier = Modifier.width(40.dp))
            } else if (art != null) {
                TvArt(art, Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)), size = 128)
                Spacer(Modifier.width(16.dp))
            }
            if (marks != null && unwatched(repo, marks)) {
                UnwatchedDot()
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = if (dimTitle) Lux.dim else Lux.text, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, color = Lux.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (marks != null) progressOf(repo, marks)?.let {
                    Spacer(Modifier.height(6.dp))
                    ProgressLine(it, Modifier.width(220.dp))
                }
            }
            if (trailing != null) Text(trailing, color = Lux.dim, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp))
        }
    }
}

// ---- An album, podcast, audiobook, or season ----------------------------------------------

@Composable
private fun AlbumPage(nav: TvNav, album: TvAlbum) {
    val app = app()
    val tracks = album.tracks
    val focus = rememberPageFocus("Album:${album.key}", listOf("play", "shuffle") + tracks.map { it.id })
    val videos = album.kind == "tvshow"
    Column(Modifier.fillMaxSize().padding(EDGE)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvArt(album.first, Modifier.size(190.dp).clip(RoundedCornerShape(10.dp)), size = 512)
            Spacer(Modifier.width(32.dp))
            Column {
                Text(album.name, color = Lux.text, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(album.artist, color = Lux.dim, fontSize = 20.sp, maxLines = 1)
                val count = when (album.kind) {
                    "podcast", "tvshow" -> plural(tracks.size, "episode")
                    "audiobook" -> plural(tracks.size, "chapter")
                    else -> plural(tracks.size, "song")
                }
                Text("$count · ${formatLength(tracks.sumOf { it.totalTime })}", color = Lux.dim, fontSize = 16.sp)
                Spacer(Modifier.height(16.dp))
                Row {
                    TvButton("Play", { choose(app, nav, tracks, 0, album.key) }, focus = focus, key = "play")
                    if (!videos) {
                        Spacer(Modifier.width(14.dp))
                        TvButton("Shuffle", { shuffle(app, nav, tracks) }, focus = focus, key = "shuffle")
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        LazyColumn(contentPadding = PaddingValues(12.dp), modifier = Modifier.weight(1f)) {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                val long = t.remembersPlace
                TvRow(
                    t.displayName,
                    subtitle = if (album.kind == "podcast") t.raw["release_date"]?.toString()?.take(10) else null,
                    art = null, focus = focus, key = t.id,
                    trailing = formatTime(t.totalTime),
                    number = if (album.kind == "podcast") null else (if (videos) (t.raw["episode_number"] as? Number)?.toInt() else null) ?: t.trackNumber.takeIf { it > 0 } ?: (i + 1),
                    marks = if (long) t else null,
                ) { choose(app, nav, tracks, i, album.key) }
            }
        }
    }
}

@Composable
private fun ArtistPage(nav: TvNav, lib: TvLibrary, name: String) {
    val albums = lib.artists.firstOrNull { it.first == name }?.second.orEmpty()
    val focus = rememberPageFocus("Artist:$name", albums.map { "album:${it.key}" })
    Column(Modifier.fillMaxSize().padding(EDGE)) {
        Text(name, color = Lux.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(plural(albums.size, "album"), color = Lux.dim, fontSize = 18.sp)
        Spacer(Modifier.height(16.dp))
        AlbumGrid(albums, focus) { nav.go(TvPage.Album(it.key)) }
    }
}

@Composable
private fun ShowPage(nav: TvNav, show: TvShow) {
    val focus = rememberPageFocus("Show:${show.name}", show.seasons.map { "album:${it.key}" })
    Column(Modifier.fillMaxSize().padding(EDGE)) {
        Text(show.name, color = Lux.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(plural(show.seasons.size, "season") + " · " + plural(show.seasons.sumOf { it.tracks.size }, "episode"), color = Lux.dim, fontSize = 18.sp)
        Spacer(Modifier.height(16.dp))
        CoverGrid(show.seasons, { it.key }) { s ->
            TvCard(s.name, plural(s.tracks.size, "episode"), s.first, { nav.go(TvPage.Album(s.key)) }, focus, "album:${s.key}")
        }
    }
}

// ---- A movie or TV episode: Resume or Play from Beginning ---------------------------------

@Composable
private fun ItemPage(nav: TvNav, lib: TvLibrary, t: Track, albumKey: String?) {
    val app = app()
    app.repository.placesChanged.collectAsState().value
    val place = app.repository.resumePosition(t)
    val resumable = place > 2_000 && place < t.totalTime - 10_000
    val focus = rememberPageFocus("Item:${t.id}", listOf(if (resumable) "resume" else "play", "start"))
    // A season plays on from this episode; a movie is just itself.
    val list = albumKey?.let { lib.album(it) }?.tracks?.let { all -> all.drop(all.indexOfFirst { it.id == t.id }.coerceAtLeast(0)) } ?: listOf(t)

    Row(Modifier.fillMaxSize().padding(EDGE), verticalAlignment = Alignment.CenterVertically) {
        TvArt(t, Modifier.size(340.dp).clip(RoundedCornerShape(12.dp)), size = 512)
        Spacer(Modifier.width(44.dp))
        Column(Modifier.weight(1f)) {
            Text(t.displayName, color = Lux.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            val season = (t.raw["season"] as? Number)?.toInt() ?: 0
            val episode = (t.raw["episode_number"] as? Number)?.toInt() ?: 0
            val line = if (t.mediaKind == "tvshow") {
                listOfNotNull(t.raw["show"]?.toString(), if (season > 0 && episode > 0) "Season $season, Episode $episode" else null, formatLength(t.totalTime))
            } else {
                listOfNotNull(t.year.takeIf { it > 0 }?.toString(), t.genre.ifBlank { null }, formatLength(t.totalTime))
            }
            Text(line.joinToString(" · "), color = Lux.dim, fontSize = 18.sp)
            progressOf(app.repository, t)?.let {
                Spacer(Modifier.height(12.dp))
                ProgressLine(it, Modifier.width(320.dp))
            }
            (t.raw["description"] as? String)?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, color = Lux.text, fontSize = 17.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(26.dp))
            Row {
                if (resumable) {
                    TvButton("Resume from ${formatTime(place)}", { play(app, nav, list) }, focus = focus, key = "resume")
                    Spacer(Modifier.width(14.dp))
                    TvButton("Play from Beginning", {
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

// ---- Playlists and folders ----------------------------------------------------------------

@Composable
private fun PlaylistList(nav: TvNav, parent: String?, folders: List<SourceFolder>, playlists: List<SourcePlaylist>, focus: PageFocus) {
    val app = app()
    val shownFolders = folders.filter { it.parent == parent }.sortedBy { fold(it.name) }
    val shownLists = playlists.filter { it.folder == parent }.sortedBy { fold(it.name) }
    if (shownFolders.isEmpty() && shownLists.isEmpty()) {
        Text("No playlists here.", color = Lux.dim, fontSize = 18.sp, modifier = Modifier.padding(12.dp))
        return
    }
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        items(shownFolders, key = { "folder:${it.id}" }) { f ->
            val inside = folders.count { it.parent == f.id } + playlists.count { it.folder == f.id }
            TvRow(f.name, "Folder · " + plural(inside, "item"), null, focus, "folder:${f.id}", trailing = "›") {
                nav.go(TvPage.Folder(f.id))
            }
        }
        items(shownLists, key = { "playlist:${it.id}" }) { p ->
            val first = p.trackIds.firstNotNullOfOrNull { app.repository.track(it) }
            TvRow(p.name, plural(p.trackIds.size, "item"), first, focus, "playlist:${p.id}") {
                nav.go(TvPage.Playlist(p.id))
            }
        }
    }
}

@Composable
private fun FolderPage(nav: TvNav, id: String) {
    val source = app().repository.source
    val folders by (source?.folders ?: remember { MutableStateFlow(emptyList<SourceFolder>()) }).collectAsState()
    val playlists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val folder = folders.firstOrNull { it.id == id } ?: return Gone(nav)
    val keys = folders.filter { it.parent == id }.map { "folder:${it.id}" } + playlists.filter { it.folder == id }.map { "playlist:${it.id}" }
    val focus = rememberPageFocus("Folder:$id", keys)
    Column(Modifier.fillMaxSize().padding(EDGE)) {
        Text(folder.name, color = Lux.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        PlaylistList(nav, id, folders, playlists, focus)
    }
}

@Composable
private fun PlaylistPage(nav: TvNav, id: String) {
    val app = app()
    val source = app.repository.source
    val playlists by (source?.playlists ?: remember { MutableStateFlow(emptyList<SourcePlaylist>()) }).collectAsState()
    val playlist = playlists.firstOrNull { it.id == id } ?: return Gone(nav)
    val tracks = playlist.trackIds.mapNotNull { app.repository.track(it) }
    val focus = rememberPageFocus("Playlist:$id", listOf("play", "shuffle") + tracks.map { it.id })
    Column(Modifier.fillMaxSize().padding(EDGE)) {
        Text(playlist.name, color = Lux.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("${plural(tracks.size, "item")} · ${formatLength(tracks.sumOf { it.totalTime })}", color = Lux.dim, fontSize = 18.sp)
        Spacer(Modifier.height(16.dp))
        Row {
            TvButton("Play", { choose(app, nav, tracks, 0, null) }, focus = focus, key = "play")
            Spacer(Modifier.width(14.dp))
            TvButton("Shuffle", { shuffle(app, nav, tracks) }, focus = focus, key = "shuffle")
        }
        Spacer(Modifier.height(16.dp))
        LazyColumn(contentPadding = PaddingValues(12.dp), modifier = Modifier.weight(1f)) {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                TvRow(t.displayName, "${t.artist} · ${t.album}", t, focus, t.id, trailing = formatTime(t.totalTime),
                    marks = if (t.remembersPlace) t else null) { choose(app, nav, tracks, i, null) }
            }
        }
    }
}

// ---- Search -------------------------------------------------------------------------------

@Composable
private fun SearchPane(nav: TvNav, lib: TvLibrary) {
    val app = app()
    val items = app.repository.source?.items?.collectAsState()?.value.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    val words = fold(query).split(' ').filter { it.isNotBlank() }
    val found = if (words.isEmpty()) emptyList() else items.filter { t -> words.all { it in t.searchText } }.take(200)
    val focus = rememberPageFocus("Search", found.map { it.id })
    Column {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text("Search") },
            placeholder = { Text("Songs, artists, albums, movies, and shows") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Lux.text, unfocusedTextColor = Lux.text,
                focusedBorderColor = Lux.accent, unfocusedBorderColor = Lux.faint,
                focusedLabelColor = Lux.accent, unfocusedLabelColor = Lux.dim,
                cursorColor = Lux.accent,
            ),
            modifier = Modifier.width(560.dp).padding(start = 12.dp),
        )
        Spacer(Modifier.height(12.dp))
        if (words.isNotEmpty() && found.isEmpty()) {
            Text("Nothing found.", color = Lux.dim, fontSize = 18.sp, modifier = Modifier.padding(12.dp))
        }
        val songs = found.filter { it.mediaKind == "music" }
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            items(found, key = { it.id }) { t ->
                val kind = when (t.mediaKind) {
                    "movie" -> "Movie"; "tvshow" -> "TV episode"; "podcast" -> "Podcast episode"; "audiobook" -> "Audiobook"; else -> "Song"
                }
                TvRow(t.displayName, "$kind · ${t.artist} · ${t.album}", t, focus, t.id, trailing = formatTime(t.totalTime)) {
                    when {
                        t.isVideo -> nav.go(TvPage.Item(t.id, null))
                        t.mediaKind == "music" -> play(app, nav, songs, songs.indexOf(t))
                        else -> play(app, nav, listOf(t))
                    }
                }
            }
        }
    }
}

// ---- Settings -----------------------------------------------------------------------------

private val ACCENTS = listOf(
    ThemeColors.BLUE, 0xFF2BB673.toInt(), 0xFFE5A50A.toInt(), 0xFFE8603C.toInt(), 0xFFD94A7A.toInt(), 0xFF8E6AD8.toInt(),
)

@Composable
private fun SettingsPane() {
    val app = app()
    val context = LocalContext.current
    val settings by app.prefs.settings.collectAsState()
    val focus = rememberPageFocus("Settings", emptyList())
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Text("Theme", color = Lux.text, fontSize = 20.sp)
            Spacer(Modifier.height(8.dp))
            Row {
                for (style in ThemeStyle.entries) {
                    val mark = if (settings.themeStyle == style) "✓ " else ""
                    TvButton(mark + style.label, { app.prefs.update { it.copy(themeStyle = style) } }, focus = focus, key = "theme:$style")
                    Spacer(Modifier.width(12.dp))
                }
            }
        }
        item {
            Text("Accent", color = Lux.text, fontSize = 20.sp)
            Spacer(Modifier.height(8.dp))
            Row {
                for (color in ACCENTS) {
                    val chosen = settings.colors.accent == color
                    TvFocusable(
                        onClick = {
                            app.prefs.update { st -> st.copy(themeColors = st.themeColors + (st.themeStyle to st.colors.copy(accent = color))) }
                        },
                        focus = focus, key = "accent:$color", shape = CircleShape, grow = 1.15f,
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).background(Color(color)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (chosen) Text("✓", color = Color.White, fontSize = 20.sp)
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                }
            }
        }
        item {
            Text("Updates", color = Lux.text, fontSize = 20.sp)
            Text("This copy: ${BuildConfigInfo.versionName(context)}", color = Lux.dim, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            TvButton("Check for Updates", { UpdateCheck.start() }, focus = focus, key = "updates")
        }
        item {
            Text("Library", color = Lux.text, fontSize = 20.sp)
            Text(
                "This version shows an example library with made-up items. Each item plays a soft tone, " +
                    "and videos show a black picture. Streaming from LuxTunes on your computer is not in this version yet.",
                color = Lux.dim, fontSize = 16.sp, modifier = Modifier.width(760.dp),
            )
        }
        item {
            Text("Help", color = Lux.text, fontSize = 20.sp)
            Text(TV_HELP, color = Lux.dim, fontSize = 16.sp, modifier = Modifier.width(760.dp))
        }
    }
}

private const val TV_HELP =
    "Move with the arrows on the remote, and press OK to choose. Back goes to the page before.\n\n" +
        "Movies and TV episodes you have started show a bar with how far in you are, and ones you " +
        "haven't watched have a dot. Choose one to resume where you stopped, or to play it from the beginning.\n\n" +
        "While a video plays, press OK to show the controls, and OK again to pause or play. Left goes " +
        "back 10 seconds, and right skips ahead 30 seconds.\n\n" +
        "Now Playing dims to just the picture and the song after 30 seconds. Press any arrow or OK to bring it back. " +
        "The remote's play and pause buttons work everywhere."
