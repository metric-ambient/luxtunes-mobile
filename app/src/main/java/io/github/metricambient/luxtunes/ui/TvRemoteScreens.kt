package io.github.metricambient.luxtunes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.fold
import io.github.metricambient.luxtunes.data.shuffleGroups
import io.github.metricambient.luxtunes.pairing.PairingMath
import io.github.metricambient.luxtunes.remote.KnownTv
import io.github.metricambient.luxtunes.remote.TvRemote
import io.github.metricambient.luxtunes.remote.TvState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Danger = Color(0xFFE5484D)          // destructive choices

// ---- Settings → Connect to TV ----------------------------------------------------------------

/**
 * Connect to a TV paired before, or pair with one: the TV's address (as its Settings → Phone
 * Remote shows it), then the code the TV shows.
 */
@Composable
fun TvConnectScreen(nav: NavHostController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val known by TvRemote.known.collectAsState()
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf<TvRemote.Pairing?>(null) }
    var forgetting by remember { mutableStateOf<KnownTv?>(null) }
    var address by remember {
        val start = TvRemote.addressStart(context)
        mutableStateOf(TextFieldValue(start, TextRange(start.length)))
    }
    var code by remember { mutableStateOf(TextFieldValue("")) }
    // With a TV already paired, pairing another waits behind a button.
    var pairingNew by remember { mutableStateOf(false) }

    fun connect(tv: KnownTv) {
        working = true
        message = null
        scope.launch {
            val result = TvRemote.connect(tv)
            working = false
            message = when (result) {
                TvRemote.Connect.OK -> null
                TvRemote.Connect.NOT_PAIRED -> "“${tv.name}” does not know this phone anymore. Pair it again below."
                TvRemote.Connect.NOT_REACHABLE -> "Could not reach “${tv.name}”. Open LuxTunes on the TV, and check that Settings → Phone Remote is on there."
                TvRemote.Connect.FAILED -> "Connecting did not work."
            }
            if (result == TvRemote.Connect.NOT_PAIRED) {
                address = TextFieldValue(tv.address, TextRange(tv.address.length))
                pairingNew = true
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Connect to TV")
        if (!TvRemote.supported) {
            RemoteBody("Connecting to a TV needs Android 10 or newer.", Modifier.padding(horizontal = 20.dp))
            return@Column
        }
        RemoteBody(
            "Browse a TV's library and choose what it plays.",
            Modifier.padding(horizontal = 20.dp), dim = true,
        )
        if (known.isNotEmpty()) {
            Heading("Your TVs")
            for (tv in known) {
                var menu by remember(tv.fingerprint) { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !working) { connect(tv) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Tv, null, tint = Lux.icon, modifier = Modifier.padding(4.dp))
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(tv.name, color = Lux.text, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tv.address, color = Lux.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RemoteButton(if (working) "Connecting…" else "Connect", enabled = !working) { connect(tv) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Lux.icon) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Forget This TV") }, onClick = { menu = false; forgetting = tv })
                        }
                    }
                }
            }
            HorizontalDivider(color = Lux.panel, modifier = Modifier.padding(top = 8.dp))
        }
        val p = pairing
        if (known.isNotEmpty() && !pairingNew && p == null) {
            OutlinedButton(onClick = { pairingNew = true }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text("Pair a New TV")
            }
            message?.let { Text(it, color = Lux.text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp)) }
        } else Heading("Pair with a TV")
        if (known.isEmpty() || pairingNew || p != null) Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (p == null) {
                RemoteBody(
                    "On the TV, open LuxTunes and turn on Settings → Phone Remote. Then enter the address it shows there.",
                    dim = true,
                )
                OutlinedTextField(
                    value = address, singleLine = true, enabled = !working, label = { Text("TV address") },
                    onValueChange = { if (it.text.length <= 21) address = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                RemoteButton(if (working) "Asking the TV…" else "Pair", enabled = !working) {
                    working = true
                    message = null
                    scope.launch {
                        val result = TvRemote.startPairing(address.text)
                        working = false
                        when (result) {
                            is TvRemote.Start.Started -> { pairing = result.pairing; code = TextFieldValue("") }
                            TvRemote.Start.BadAddress -> message = "Enter the address the TV shows, such as 192.168.1.37. Only addresses on your home network work."
                            TvRemote.Start.NotReachable -> message = "Could not reach a TV at ${address.text.trim()}. Open LuxTunes on the TV, turn on Settings → Phone Remote, and check the address."
                            TvRemote.Start.NewerProtocol -> message = "LuxTunes on the TV and on this phone need to be the same version. Update both."
                            is TvRemote.Start.Failed -> message = "Pairing did not work (${result.why})."
                        }
                    }
                }
            } else {
                RemoteBody("The TV shows a code. Enter it here.", dim = true)
                OutlinedTextField(
                    value = code, singleLine = true, enabled = !working, label = { Text("Code") },
                    onValueChange = {
                        val (shown, at) = PairingMath.editCode(code.text, it.text, it.selection.end)
                        code = TextFieldValue(shown, TextRange(at))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters, autoCorrect = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RemoteButton(if (working) "Pairing…" else "Pair", enabled = !working) {
                        working = true
                        message = null
                        scope.launch {
                            val result = TvRemote.finishPairing(p, code.text)
                            working = false
                            when (result) {
                                is TvRemote.Finish.Paired -> pairing = null
                                is TvRemote.Finish.WrongCode -> message = "That code did not work. Check it on the TV and try again." +
                                    (result.triesLeft?.let { if (it == 1) " One try is left." else " $it tries are left." } ?: "")
                                TvRemote.Finish.Expired, TvRemote.Finish.Cancelled -> { pairing = null; message = "That code has expired. Choose Pair again for a new one." }
                                TvRemote.Finish.Mismatch -> { pairing = null; message = "The TV at that address could not prove it showed this code, so nothing was saved." }
                                TvRemote.Finish.NotReachable -> message = "Could not reach the TV. Check that LuxTunes is still open on it."
                                is TvRemote.Finish.Failed -> message = "Pairing did not work (${result.why})."
                            }
                        }
                    }
                    OutlinedButton(onClick = { pairing = null; message = null }, enabled = !working) { Text("Cancel") }
                }
            }
            message?.let { Text(it, color = Lux.text, fontSize = 15.sp) }
        }
        Spacer(Modifier.height(24.dp))
    }
    forgetting?.let { tv ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget “${tv.name}”?") },
            text = { Text("To connect to it again, pair it again with the code it shows.") },
            confirmButton = { TextButton(onClick = { TvRemote.forget(tv); forgetting = null }) { Text("Forget", color = Danger) } },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
        )
    }
}

/** The connection ended without Disconnect: say why, once. */
@Composable
fun TvRemoteDialogs() {
    val status by TvRemote.status.collectAsState()
    val lost = status as? TvRemote.Status.Lost ?: return
    AlertDialog(
        onDismissRequest = { TvRemote.dismissLost() },
        title = { Text("Disconnected from “${lost.tv.name}”") },
        text = { Text(lost.why) },
        confirmButton = { TextButton(onClick = { TvRemote.dismissLost() }) { Text("OK") } },
    )
}

// ---- The phone as a remote: its own screens until Disconnect --------------------------------------

private sealed interface RemotePage {
    data object Home : RemotePage
    data class Album(val key: String) : RemotePage
    data class Artist(val name: String) : RemotePage
    data class Playlist(val id: String) : RemotePage
    data object Playing : RemotePage
}

/** Going to another page, and the grouped library, for any part of the remote's screens (Go to Album, Go to Artist). */
private val LocalRemoteGo = staticCompositionLocalOf<(RemotePage) -> Unit> { {} }
private val LocalRemoteLibrary = staticCompositionLocalOf { RemoteLibrary(null) }

/** Go to Album and Go to Artist for a song, when the TV's library has them (the TV's own items as shown). */
@Composable
private fun goToItems(t: Track?): List<Pair<String, () -> Unit>> {
    val lib = LocalRemoteLibrary.current
    val go = LocalRemoteGo.current
    val raw = TvRemote.library.collectAsState().value
    val song = t?.let { raw?.byId?.get(it.id) ?: it } ?: return emptyList()
    val out = ArrayList<Pair<String, () -> Unit>>()
    lib.album(song.albumKey)?.let { a -> out += "Go to Album" to { go(RemotePage.Album(a.key)) } }
    if (lib.artists.any { it.first == song.browseArtist }) out += "Go to Artist" to { go(RemotePage.Artist(song.browseArtist)) }
    return out
}

/** A playlist of the TV's library: its songs, and where each is in the playlist (for taking one out). */
private class RemotePlaylist(val id: String, val name: String, val smart: Boolean, val tracks: List<Track>, val positions: List<Int>)

/** An album of the TV's library. */

private class RemoteAlbum(val key: String, val name: String, val artist: String, val tracks: List<Track>) {
    val cover: Track? get() = coverOf(tracks)
}

/** Whether the library says an item has art. */
private fun hasArt(t: Track): Boolean = t.raw["artwork"] != false

/** The first of these items with art, for a list's cover; null when none has any. */
private fun coverOf(tracks: List<Track>): Track? = tracks.firstOrNull { hasArt(it) }

/** A soft pastel color that stays the same for the same name: the cover of a list with no art. */
private fun pastelFor(name: String): Color = Color.hsl(((name.hashCode().toLong() and 0xFFFFFFFFL) % 360).toFloat(), 0.45f, 0.72f)

/** The TV's library, grouped and sorted (each name folded once). */
private class RemoteLibrary(library: TvRemote.Library?) {
    private val folded = HashMap<String, String>()
    private fun f(text: String) = folded.getOrPut(text) { fold(text) }
    private val music = library?.items.orEmpty().filter { it.mediaKind == "music" }

    val songs: List<Track> = music.sortedBy { f(it.sortName) }
    val albums: List<RemoteAlbum> = music.groupBy { it.albumKey }.map { (key, list) ->
        RemoteAlbum(key, list.first().album, list.first().browseArtist,
            list.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { f(it.sortName) })))
    }.sortedWith(compareBy({ f(it.tracks.first().browseSortArtist) }, { it.tracks.first().year }, { f(it.tracks.first().sortAlbum) }))
    val artists: List<Pair<String, List<RemoteAlbum>>> = albums.groupBy { it.artist }.toList()
        .sortedBy { f(it.second.first().tracks.first().browseSortArtist) }
    /**
     * Playlists that are mostly songs (lists of mostly movies, TV shows, and the like are left out),
     * and empty plain ones (just made, waiting for songs).
     */
    val playlists: List<RemotePlaylist> = library?.playlists.orEmpty().map { p ->
        val found = p.ids.withIndex().mapNotNull { (i, id) -> library?.byId?.get(id)?.let { i to it } }
        RemotePlaylist(p.id, p.name, p.smart, found.map { it.second }, found.map { it.first })
    }.filter { p ->
        val music = p.tracks.count { it.mediaKind == "music" }
        (music > 0 && music * 2 >= p.tracks.size) || (p.tracks.isEmpty() && !p.smart)
    }
    private val byKey = albums.associateBy { it.key }
    fun album(key: String) = byKey[key]

    /** Artist and album names, folded once, for search. */
    val artistText: List<String> = artists.map { f(it.first) }
    val albumText: List<String> = albums.map { f(it.name + " " + it.artist) }

    init {
        for (t in music) t.searchText
        folded.clear()
    }
}

/**
 * While connected to a TV, these screens take the place of the app: the TV's music to browse
 * (Artists, Albums, Playlists, Songs, and Search), what the TV is playing, and its queue. The only
 * library changes are to playlists (relayed by the TV to the computer); the phone's own music is
 * back after Disconnect.
 */
@Composable
fun TvRemoteScreens(tv: KnownTv) {
    val raw by TvRemote.library.collectAsState()
    val lib by produceState(RemoteLibrary(null), raw) { value = withContext(Dispatchers.Default) { RemoteLibrary(raw) } }
    val stack = remember { mutableStateListOf<RemotePage>(RemotePage.Home) }
    val page = stack.last()
    val go = { p: RemotePage -> if (p != stack.last()) stack.add(p) }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (stack.size > 1) {
                IconButton(onClick = { stack.removeAt(stack.lastIndex) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Lux.text) }
            } else {
                Icon(Icons.Filled.Tv, null, tint = Lux.accent, modifier = Modifier.padding(start = 12.dp, end = 8.dp).size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Connected to TV", color = Lux.dim, fontSize = 12.sp)
                Text(tv.name, color = Lux.text, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { TvRemote.disconnect() }) { Text("Disconnect", color = Lux.accent) }
        }
        Box(Modifier.weight(1f)) {
            CompositionLocalProvider(LocalRemoteGo provides go, LocalRemoteLibrary provides lib) { when (page) {
                RemotePage.Home -> RemoteHome(lib, raw == null, go)
                is RemotePage.Album -> lib.album(page.key)?.let { RemoteAlbumPage(it, go) }
                is RemotePage.Artist -> RemoteArtistPage(page.name, lib.artists.firstOrNull { it.first == page.name }?.second.orEmpty(), go)
                is RemotePage.Playlist -> lib.playlists.firstOrNull { it.id == page.id }?.let { p ->
                    RemoteListPage(p.name, plural(p.tracks.size, "song"), p.tracks, numbered = true, playlist = p,
                        back = { if (stack.size > 1) stack.removeAt(stack.lastIndex) })
                }
                RemotePage.Playing -> RemotePlaying()
            } }
        }
        if (page != RemotePage.Playing) PlayingOnTvBar { go(RemotePage.Playing) }
    }
}

@Composable
private fun RemoteHome(lib: RemoteLibrary, loading: Boolean, go: (RemotePage) -> Unit) {
    var tab by remember { mutableStateOf("Playlists") }
    var query by remember { mutableStateOf("") }
    val state by TvRemote.state.collectAsState()
    val makes = state?.makesPlaylists == true
    var naming by remember { mutableStateOf(false) }
    if (naming) NewPlaylistDialog(close = { naming = false }) { name ->
        TvRemote.newPlaylist(name, emptyList())
        Notice.show("Made “$name” in LuxTunes on the computer.")
    }
    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("Playlists", "Artists", "Albums", "Songs", "Search")) { t ->
                val chosen = t == tab
                Text(
                    t, color = if (chosen) Lux.onAccent else Lux.text, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (chosen) Lux.accent else Lux.panel)
                        .clickable { tab = t }.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
        if (loading) {
            RemoteBody("Getting the TV's library…", Modifier.padding(20.dp), dim = true)
            return@Column
        }
        when (tab) {
            "Artists" -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(lib.artists, key = { it.first }) { (name, albums) ->
                    RemoteRow(albums.firstNotNullOfOrNull { it.cover }, name, plural(albums.size, "album"), round = true) { go(RemotePage.Artist(name)) }
                }
            }
            "Albums" -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(lib.albums, key = { it.key }) { a -> RemoteRow(a.cover, a.name, a.artist) { go(RemotePage.Album(a.key)) } }
            }
            "Playlists" -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                if (makes) item {
                    Row(
                        Modifier.fillMaxWidth().clickable { naming = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(Lux.panel), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Add, null, tint = Lux.accent, modifier = Modifier.size(28.dp))
                        }
                        Text("New Playlist…", color = Lux.text, fontSize = 16.sp, modifier = Modifier.padding(start = 14.dp))
                    }
                }
                items(lib.playlists, key = { p -> p.id }) { p ->
                    val cover = coverOf(p.tracks)
                    RemoteRow(cover, p.name, plural(p.tracks.size, "song"), fallback = if (cover == null) pastelFor(p.name) else null) {
                        go(RemotePage.Playlist(p.id))
                    }
                }
            }
            "Songs" -> RemoteSongs(lib.songs, numbered = false)
            else -> {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Songs, albums, and artists") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                RemoteSearch(lib, query, go)
            }
        }
    }
}

@Composable
private fun RemoteAlbumPage(album: RemoteAlbum, go: (RemotePage) -> Unit) {
    val year = album.tracks.first().year.takeIf { it > 0 }?.toString()
    RemoteListPage(album.name, listOfNotNull(album.artist, year).joinToString(" · "), album.tracks, numbered = true, album = true) {
        TextButton(onClick = { go(RemotePage.Artist(album.artist)) }) { Text("Go to Artist", color = Lux.accent) }
    }
}

@Composable
private fun RemoteArtistPage(name: String, albums: List<RemoteAlbum>, go: (RemotePage) -> Unit) {
    val songs = remember(albums) { albums.flatMap { it.tracks } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(name, color = Lux.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (songs.isNotEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton("Shuffle Songs") { TvRemote.shuffle(songs.map { it.id }) }
                    OutlinedButton(onClick = { TvRemote.play(shuffleGroups(songs) { it.albumKey }.map { it.id }) }) { Text("Shuffle Albums") }
                    OutlinedButton(onClick = { TvRemote.radio(songs.first().id, "artist") }) { RadioLabel() }
                }
            }
        }
        items(albums, key = { it.key }) { a ->
            RemoteRow(a.cover, a.name, a.tracks.first().year.takeIf { it > 0 }?.toString() ?: plural(a.tracks.size, "song")) {
                go(RemotePage.Album(a.key))
            }
        }
    }
}

/**
 * An album or playlist: its cover, name, and buttons, then the songs. On a playlist, a phone the
 * TV remembers also gets ⋮ (Rename and Delete) and Remove from Playlist on each song.
 */
@Composable
private fun RemoteListPage(
    title: String, line: String, tracks: List<Track>, numbered: Boolean, album: Boolean = false,
    playlist: RemotePlaylist? = null, back: () -> Unit = {},
    extra: @Composable () -> Unit = {},
) {
    val state by TvRemote.state.collectAsState()
    val edits = playlist != null && state?.editsPlaylists == true
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (renaming && playlist != null) {
        NewPlaylistDialog(close = { renaming = false }, title = "Rename Playlist", button = "Rename", start = playlist.name) { name ->
            TvRemote.renamePlaylist(playlist.id, name)
        }
    }
    if (deleting && playlist != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete “${playlist.name}”?") },
            text = { Text("The playlist is deleted in LuxTunes on the computer too. Its songs stay in the library.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    TvRemote.deletePlaylist(playlist.id)
                    Notice.show("Deleted “${playlist.name}”.")
                    back()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
    val ids = remember(tracks) { tracks.map { it.id } }
    val numbers = remember(tracks, album) {
        if (album && tracks.any { it.trackNumber > 0 }) tracks.map { if (it.trackNumber > 0) it.trackNumber.toString() else "" }
        else tracks.indices.map { (it + 1).toString() }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val cover = coverOf(tracks)
                RemoteArt(cover?.id, Modifier.size(120.dp).clip(RoundedCornerShape(8.dp)), 512, if (cover == null) pastelFor(title) else null)
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(title, color = Lux.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(line, color = Lux.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    extra()
                }
                if (edits) Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Lux.icon) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename Playlist…") }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(text = { Text("Delete Playlist…") }, onClick = { menu = false; deleting = true })
                    }
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("Play") { TvRemote.play(ids) }
                OutlinedButton(onClick = { TvRemote.shuffle(ids) }) { Text("Shuffle") }
                OutlinedButton(onClick = { TvRemote.addToQueue(ids) ; Notice.show("Added to the TV's queue.") }) { Text("Add to Queue") }
            }
            val makes = TvRemote.state.collectAsState().value?.makesPlaylists == true
            var adding by remember { mutableStateOf(false) }
            if (adding) AddToTvPlaylist(ids) { adding = false }
            if ((album || makes) && tracks.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (album) OutlinedButton(onClick = { TvRemote.radio(tracks.first().id, "album") }) { RadioLabel() }
                if (makes) OutlinedButton(onClick = { adding = true }) { Text("Add to Playlist…") }
            }
        }
        itemsIndexed(tracks, key = { i, t -> "$i:${t.id}" }) { i, t ->
            val plain = playlist?.takeIf { edits && !it.smart }
            val remove: (() -> Unit)? = plain?.let { p ->
                {
                    TvRemote.removeFromPlaylist(p.id, p.positions[i], t.id)
                    Notice.show("Removed from “${p.name}”.")
                }
            }
            RemoteSongRow(t, if (numbered) numbers[i] else null, remove = remove) { TvRemote.play(ids, i) }
        }
    }
}

@Composable
private fun RemoteSongs(tracks: List<Track>, numbered: Boolean) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
            RemoteSongRow(t, if (numbered) "${i + 1}" else null, second = "${t.artist} · ${t.album}") { TvRemote.play(listOf(t.id)) }
        }
    }
}

/** A song: tap plays it on the TV; ⋮ adds it to the queue or a playlist, starts a Radio Mix, or (with `remove`) takes it out of the playlist. */
@Composable
private fun RemoteSongRow(t: Track, number: String?, second: String? = null, remove: (() -> Unit)? = null, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    if (adding) AddToTvPlaylist(listOf(t.id)) { adding = false }
    val makes = TvRemote.state.collectAsState().value?.makesPlaylists == true
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Text(number, color = Lux.dim, fontSize = 14.sp, modifier = Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Text(t.displayName, color = Lux.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (second != null) Text(second, color = Lux.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(formatTime(t.totalTime), color = Lux.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Lux.icon) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Start Radio Mix from Song") }, onClick = { menu = false; TvRemote.radio(t.id) })
                for ((label, action) in goToItems(t)) DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                DropdownMenuItem(text = { Text("Add to Queue") }, onClick = { menu = false; TvRemote.addToQueue(listOf(t.id)); Notice.show("Added to the TV's queue.") })
                DropdownMenuItem(text = { Text("Add to End of Queue") }, onClick = { menu = false; TvRemote.addToEnd(listOf(t.id)); Notice.show("Added to the end of the TV's queue.") })
                if (makes) DropdownMenuItem(text = { Text("Add to Playlist…") }, onClick = { menu = false; adding = true })
                if (remove != null) DropdownMenuItem(text = { Text("Remove from Playlist") }, onClick = { menu = false; remove() })
            }
        }
    }
}

@Composable
private fun RemoteRow(art: Track?, title: String, line: String, round: Boolean = false, fallback: Color? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteArt(art?.id, Modifier.size(52.dp).clip(if (round) CircleShape else RoundedCornerShape(6.dp)), 256, fallback)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(title, color = Lux.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = Lux.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** An item's picture, from the TV; with no item, a note on `fallback` (or the usual grey). */
@Composable
private fun RemoteArt(id: String?, modifier: Modifier, size: Int, fallback: Color? = null) {
    val file by produceState<java.io.File?>(null, id, size) { value = id?.let { TvRemote.art(it, size) } }
    Box(modifier.background(fallback ?: Lux.placeholder), contentAlignment = Alignment.Center) {
        if (fallback == null) Icon(Icons.Filled.MusicNote, null, tint = Lux.dim, modifier = Modifier.size(22.dp))
        file?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// ---- What the TV is playing ---------------------------------------------------------------------------

/** "Playing on TV", at the bottom: tap for the TV's Now Playing. */
@Composable
private fun PlayingOnTvBar(open: () -> Unit) {
    val state by TvRemote.state.collectAsState()
    val now = state?.current ?: return
    Row(
        Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(14.dp)).background(Lux.raised).clickable(onClick = open)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteArt(now.id, Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)), 256)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text("Playing on TV", color = Lux.accent, fontSize = 11.sp)
            Text(now.name, color = Lux.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(now.artist, color = Lux.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { TvRemote.togglePlay() }) {
            Icon(if (state?.playing == true) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state?.playing == true) "Pause" else "Play",
                tint = Lux.text, modifier = Modifier.size(32.dp))
        }
    }
}

/** The TV's Now Playing: the song, its place, the controls, and Up Next (tap a song to play it). */
@Composable
private fun RemotePlaying() {
    val state by TvRemote.state.collectAsState()
    val s = state
    val now = s?.current
    if (s == null || now == null) {
        RemoteBody("Nothing is playing on the TV.", Modifier.padding(20.dp), dim = true)
        return
    }
    var position by remember { mutableLongStateOf(s.positionNow()) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(s) {
        while (true) {
            if (dragging == null) position = s.positionNow()
            delay(250)
        }
    }
    val list = rememberLazyListState()
    // Radio Mix from here: once the TV's new queue arrives, the list moves to Up Next.
    var mixAsked by remember { mutableStateOf(false) }
    LaunchedEffect(s.queue) {
        if (!mixAsked) return@LaunchedEffect
        mixAsked = false
        list.animateScrollToItem((s.index - s.queueStart + 1).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 28.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RemoteArt(now.id, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)), 512)
                Spacer(Modifier.height(16.dp))
                Text(now.name, color = Lux.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOf(now.artist, now.album).filter { it.isNotBlank() }.joinToString(" — "), color = Lux.dim, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val duration = s.duration.coerceAtLeast(1)
                Slider(
                    value = dragging ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { TvRemote.seekTo((it * duration).toLong()); position = (it * duration).toLong() }
                        dragging = null
                    },
                    colors = SliderDefaults.colors(thumbColor = Lux.accent, activeTrackColor = Lux.accent, inactiveTrackColor = Lux.track),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatTime(position), color = Lux.dim, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(s.duration), color = Lux.dim, fontSize = 12.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    // The same buttons as the phone's own Now Playing.
                    ToggleButton(if (s.shuffle) LuxIcons.ShuffleOn else LuxIcons.Shuffle, "Shuffle", s.shuffle) { TvRemote.toggleShuffle() }
                    IconButton(onClick = { TvRemote.previous() }, modifier = Modifier.size(64.dp)) {
                        Icon(Icons.Filled.SkipPrevious, "Previous", tint = Lux.icon, modifier = Modifier.size(56.dp))
                    }
                    PlayPauseButton(s.playing) { TvRemote.togglePlay() }
                    IconButton(onClick = { TvRemote.next() }, modifier = Modifier.size(64.dp)) {
                        Icon(Icons.Filled.SkipNext, "Next", tint = Lux.icon, modifier = Modifier.size(56.dp))
                    }
                    ToggleButton(
                        when (s.repeat) { "one" -> LuxIcons.RepeatOneOn; "all" -> LuxIcons.RepeatOn; else -> LuxIcons.Repeat },
                        "Repeat", s.repeat != "off",
                    ) { TvRemote.cycleRepeat() }
                }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { mixAsked = true; TvRemote.radio(now.id) }) { RadioLabel() }
                    // Go to Album and Go to Artist, and Add to Playlist when the computer takes playlists.
                    val playing = TvRemote.library.collectAsState().value?.byId?.get(now.id)
                    val more = goToItems(playing)
                    var menu by remember { mutableStateOf(false) }
                    var adding by remember { mutableStateOf(false) }
                    if (adding) AddToTvPlaylist(listOf(now.id)) { adding = false }
                    if (more.isNotEmpty() || s.makesPlaylists) Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Lux.icon) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            for ((label, action) in more) DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                            if (s.makesPlaylists) DropdownMenuItem(text = { Text("Add to Playlist…") }, onClick = { menu = false; adding = true })
                        }
                    }
                }
            }
            Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = Lux.icon, modifier = Modifier.size(20.dp))
                Text("Up Next", color = Lux.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
            }
        }
        itemsIndexed(s.queue, key = { i, e -> "${s.queueStart + i}:${e.id}" }) { i, e ->
            val at = s.queueStart + i
            if (at <= s.index) return@itemsIndexed        // what played before, and the song playing, are above
            Row(
                Modifier.fillMaxWidth().clickable { TvRemote.jump(at) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RemoteArt(e.id, Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)), 256)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(e.name, color = Lux.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(e.artist, color = Lux.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(formatTime(e.length), color = Lux.dim, fontSize = 12.sp)
            }
        }
    }
}

// ---- Search ------------------------------------------------------------------------------------------------

/** Search, grouped as on the phone's own Search: Artists, Albums, then Songs. */
@Composable
private fun RemoteSearch(lib: RemoteLibrary, query: String, go: (RemotePage) -> Unit) {
    val words = remember(query) { fold(query).split(' ').filter { it.isNotBlank() } }
    val artists = remember(lib, words) {
        if (words.isEmpty()) emptyList() else lib.artists.filterIndexed { i, _ -> words.all { it in lib.artistText[i] } }.take(30)
    }
    val albums = remember(lib, words) {
        if (words.isEmpty()) emptyList() else lib.albums.filterIndexed { i, _ -> words.all { it in lib.albumText[i] } }.take(50)
    }
    val songs = remember(lib, words) {
        if (words.isEmpty()) emptyList() else lib.songs.filter { t -> words.all { it in t.searchText } }.take(200)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        if (words.isNotEmpty() && artists.isEmpty() && albums.isEmpty() && songs.isEmpty()) item {
            RemoteBody("Nothing found.", Modifier.padding(20.dp), dim = true)
        }
        if (artists.isNotEmpty()) {
            item { RemoteHeading("Artists") }
            items(artists, key = { "a:" + it.first }) { (name, list) ->
                RemoteRow(list.firstNotNullOfOrNull { it.cover }, name, plural(list.size, "album"), round = true) { go(RemotePage.Artist(name)) }
            }
        }
        if (albums.isNotEmpty()) {
            item { RemoteHeading("Albums") }
            items(albums, key = { "b:" + it.key }) { a -> RemoteRow(a.cover, a.name, a.artist) { go(RemotePage.Album(a.key)) } }
        }
        if (songs.isNotEmpty()) {
            item { RemoteHeading("Songs") }
            items(songs, key = { "s:" + it.id }) { t ->
                RemoteSongRow(t, null, second = "${t.artist} · ${t.album}") { TvRemote.play(listOf(t.id)) }
            }
        }
    }
}

@Composable
private fun RemoteHeading(text: String) {
    Text(text, color = Lux.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
}

// ---- Playlists made from the phone --------------------------------------------------------------------------

/** A name for a new playlist, or a new name for one (changed in LuxTunes on the computer, through the TV). */
@Composable
private fun NewPlaylistDialog(
    close: () -> Unit, title: String = "New Playlist", button: String = "Make Playlist", start: String = "",
    make: (String) -> Unit,
) {
    var name by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, singleLine = true, label = { Text("Name") })
        },
        confirmButton = {
            TextButton(onClick = { make(name.trim().ifEmpty { start.ifEmpty { "New Playlist" } }); close() }) { Text(button) }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

/** Add to Playlist…: the TV's plain playlists, or a new one with these songs. */
@Composable
private fun AddToTvPlaylist(ids: List<String>, close: () -> Unit) {
    val state by TvRemote.state.collectAsState()
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        NewPlaylistDialog(close = close) { name ->
            TvRemote.newPlaylist(name, ids)
            Notice.show("Made “$name” in LuxTunes on the computer.")
        }
        return
    }
    val lists = state?.playlists.orEmpty().filter { !it.smart }.sortedBy { fold(it.name) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Add to Playlist") },
        text = {
            LazyColumn(Modifier.height(360.dp)) {
                item {
                    Text("New Playlist…", color = Lux.accent, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clickable { naming = true }.padding(vertical = 12.dp))
                }
                items(lists, key = { it.id }) { p ->
                    Text(p.name, color = Lux.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable {
                            TvRemote.addToPlaylist(p.id, ids)
                            Notice.show("Added to “${p.name}”.")
                            close()
                        }.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

// ---- Small pieces ---------------------------------------------------------------------------------------

@Composable
private fun RadioLabel() {
    Icon(LuxIcons.RadioMix, null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text("Radio Mix")
}

@Composable
private fun RemoteButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = Lux.accent, contentColor = Lux.onAccent)) { Text(label) }
}

@Composable
private fun RemoteBody(text: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    Text(text, color = if (dim) Lux.dim else Lux.text, fontSize = 15.sp, modifier = modifier.fillMaxWidth())
}
