package io.github.metricambient.luxtunes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.data.GroupAction
import io.github.metricambient.luxtunes.data.Playlist
import io.github.metricambient.luxtunes.data.SongAction
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.data.shuffleGroups

typealias Menu = List<Pair<String, () -> Unit>>

/**
 * A tap on a song in `list`: what plays follows Settings → Tabs & Browsing → Default Song
 * Action, and Now Playing always opens. The song already playing from this list (or on its
 * own, with Play Song Only) just opens Now Playing, without starting again.
 */
fun tapSong(app: LuxTunesApp, nav: NavHostController, list: List<Track>, index: Int) {
    val t = list.getOrNull(index) ?: return
    val ids = list.map { it.id }
    if (app.player.isPlayingFrom(ids, t.id) || app.player.isPlayingFrom(listOf(t.id), t.id)) {
        nav.go(if (t.isVideo) Routes.VIDEO else Routes.NOW)
        return
    }
    when (app.prefs.current.songAction) {
        SongAction.PLAY -> app.player.play(list, index)
        SongAction.PLAY_ONE -> app.player.play(listOf(t))
        SongAction.SHUFFLE -> { app.player.shuffleFrom(list, t) { showPlayer(nav, listOf(t)) }; return }
    }
    showPlayer(nav, listOf(t))
}

/**
 * After starting playback: Now Playing (or the video screen for movies and TV).
 * With Settings → Playback → Launch Now Playing View off, music stays where you are.
 */
fun showPlayer(nav: NavHostController, tracks: List<Track>) {
    val video = tracks.firstOrNull()?.isVideo == true
    val app = nav.context.applicationContext as LuxTunesApp
    if (video) nav.go(Routes.VIDEO) else if (app.prefs.current.launchNowPlaying) nav.go(Routes.NOW)
}

/** Movies and TV episodes: just this one (or the season from here), in the video screen. */
fun playVideo(app: LuxTunesApp, nav: NavHostController, list: List<Track>, index: Int) {
    app.player.play(list, index)
    nav.go(Routes.VIDEO)
}

/** Play a group of songs (artist, album, playlist) the way an action asks. */
fun playGroup(app: LuxTunesApp, nav: NavHostController, tracks: List<Track>, action: GroupAction) {
    if (tracks.isEmpty()) return
    when (action) {
        GroupAction.VIEW, GroupAction.PLAY -> app.player.play(tracks)
        GroupAction.SHUFFLE -> { app.player.shuffle(tracks) { showPlayer(nav, tracks) }; return }
        GroupAction.SHUFFLE_ALBUMS -> app.player.playShuffled(shuffleGroups(tracks) { it.albumKey }, tracks)
        GroupAction.SHUFFLE_ARTISTS -> app.player.playShuffled(shuffleGroups(tracks) { it.albumArtist.lowercase() }, tracks)
    }
    showPlayer(nav, tracks)
}

/** A tap on an artist, album, or playlist: open it, or play it (Settings → Tabs & Browsing). */
fun tapGroup(app: LuxTunesApp, nav: NavHostController, tracks: List<Track>, action: GroupAction, route: String) {
    if (action == GroupAction.VIEW) nav.go(route) else playGroup(app, nav, tracks, action)
}

/** The ⋮ menu of a song. `extra` adds items for where it's shown (e.g. remove from playlist). */
@Composable
fun songMenu(t: Track, nav: NavHostController, extra: Menu = emptyList()): Menu {
    val app = app()
    return listOf(
        "Play" to { app.player.play(listOf(t)); showPlayer(nav, listOf(t)) },
        "Add to Queue" to { app.player.addToQueue(listOf(t)) },
        "Add to End of Queue" to { app.player.addToEnd(listOf(t)) },
        "Add to Playlist…" to { Dialogs.show(DialogRequest.AddToPlaylist(listOf(t.id))) },
        "Set EQ…" to { Dialogs.show(DialogRequest.SetEq(listOf(t.id), t.displayName)) },
        "Start Radio Mix…" to { chooseRadio(app, nav, t) },
        "Go to Album" to { nav.go(Routes.album(t.albumKey)) },
        "Go to Artist" to { nav.go(Routes.artist(app.repository.state.value.artistPageFor(t))) },
        "Get Info" to { Dialogs.show(DialogRequest.Info(listOf(t.id))) },
    ) + extra + listOf(
        "Delete from Phone" to { Dialogs.show(DialogRequest.Delete(listOf(t.id))) },
    )
}

/** The ⋮ menu of a group of songs (artist, album). */
@Composable
fun groupMenu(tracks: List<Track>, nav: NavHostController, title: String = tracks.firstOrNull()?.album.orEmpty(), radio: Boolean = false): Menu {
    val app = app()
    val ids = tracks.map { it.id }
    return listOf(
        "Play" to { playGroup(app, nav, tracks, GroupAction.PLAY) },
        "Shuffle" to { playGroup(app, nav, tracks, GroupAction.SHUFFLE) },
    ) + (if (radio && tracks.isNotEmpty()) listOf("Start Radio Mix from Album" to { startRadio(app, nav, "album", tracks.first()) }) else emptyList()) + listOf(
        "Add to Queue" to { app.player.addToQueue(tracks) },
        "Add to End of Queue" to { app.player.addToEnd(tracks) },
        "Add to Playlist…" to { Dialogs.show(DialogRequest.AddToPlaylist(ids)) },
        "Set EQ…" to { Dialogs.show(DialogRequest.SetEq(ids, title)) },
        "Get Info" to { Dialogs.show(DialogRequest.Info(ids)) },
        "Delete from Phone" to { Dialogs.show(DialogRequest.Delete(ids)) },
    )
}

/** The ⋮ menu of a playlist. Phone playlists can also be renamed and deleted. */
@Composable
fun playlistMenu(p: Playlist, nav: NavHostController): Menu {
    val app = app()
    val library by app.repository.state.collectAsState()
    val tracks = p.trackIds.mapNotNull { library.byId[it] }
    val base: Menu = listOf(
        "Play" to { playGroup(app, nav, tracks, GroupAction.PLAY) },
        "Shuffle" to { playGroup(app, nav, tracks, GroupAction.SHUFFLE) },
        "Add to Queue" to { app.player.addToQueue(tracks) },
        "Set EQ…" to { Dialogs.show(DialogRequest.SetEq(tracks.map { it.id }, p.name)) },
    )
    if (!library.canEdit(p)) return base
    val smart: Menu = if (p.isSmart && p.smart != null) {
        listOf("Edit Smart Playlist…" to { nav.go(Routes.smartEdit(p.id)) })
    } else emptyList()
    // Move to Folder…, when LuxTunes sends folders (0.9.9).
    val move: Menu = if (library.playlistFolders) {
        listOf("Move to Folder…" to { chooseFolder(library, p.folderId) { app.repository.movePlaylist(p.id, it) } })
    } else emptyList()
    return base + smart + listOf(
        "Rename…" to { Dialogs.show(DialogRequest.RenamePlaylist(p.id, p.name)) },
    ) + move + listOf(
        "Delete Playlist" to { Dialogs.show(DialogRequest.DeletePlaylist(p.id, p.name)) },
    )
}
