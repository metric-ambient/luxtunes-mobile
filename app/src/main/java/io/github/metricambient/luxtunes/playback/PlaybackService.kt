package io.github.metricambient.luxtunes.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.R
import io.github.metricambient.luxtunes.data.AppLog
import io.github.metricambient.luxtunes.data.HeardThisSession
import io.github.metricambient.luxtunes.ui.Notice
import io.github.metricambient.luxtunes.data.OtherRadio
import io.github.metricambient.luxtunes.data.Podcasts
import io.github.metricambient.luxtunes.data.SkipSegment
import io.github.metricambient.luxtunes.data.SponsorSkips
import io.github.metricambient.luxtunes.data.Shuffle
import io.github.metricambient.luxtunes.data.RadioMix
import io.github.metricambient.luxtunes.data.ReplayGain
import io.github.metricambient.luxtunes.data.Track
import io.github.metricambient.luxtunes.Device
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Plays music in the background, with the notification, lock-screen and
 * Bluetooth controls Media3 provides. Also counts plays and skips the way
 * LuxTunes does on the computer: a play when a song ends, a skip when Next is
 * pressed between 2 and 20 seconds into it (from its start time, as in iTunes).
 *
 * Settings → Sound is applied here: the equalizer, ReplayGain, and mono (in the
 * audio processor), speed, autoplay, and crossfades between songs.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private lateinit var exo: ExoPlayer
    private var currentId: String? = null
    private lateinit var memory: PlaybackMemory
    private val handler = Handler(Looper.getMainLooper())
    // Turns song IDs into playable items (finding the file and cover) for the session.
    private val loader = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    /** While playing, note the position every few seconds (so a crash or reboot loses little). */
    private val saveTicker = object : Runnable {
        override fun run() {
            savePosition()
            if (exo.isPlaying) notePlace()
            if (exo.isPlaying) handler.postDelayed(this, 5_000)
        }
    }

    private val app get() = application as LuxTunesApp
    private val repository get() = app.repository
    private val scope = MainScope()
    private val processor = LuxAudioProcessor()
    private lateinit var focus: AudioFocusKeeper
    private var ducked = false

    /** A player whose sound goes through `audio`. Only the main one handles audio focus. */
    private fun buildPlayer(audio: LuxAudioProcessor, main: Boolean): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf<AudioProcessor>(audio))
                .build()
        }
        return ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ false,         // AudioFocusKeeper does it (Audio Priority)
            )
            .setHandleAudioBecomingNoisy(main)       // pause when headphones are unplugged
            // Keep going with the screen off (and the network up, for a streamed library).
            .setWakeMode(if (!main) C.WAKE_MODE_NONE else if (Device.IS_TV) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
            // Files from a library elsewhere (the TV's paired computer) open through that library.
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, DataSource.Factory {
                (repository.source?.dataSources ?: DefaultHttpDataSource.Factory()).createDataSource()
            })))
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        // The status bar icon while a song is playing or paused: the app's penguin.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_luxtunes) }
        )
        memory = PlaybackMemory(this)
        exo = buildPlayer(processor, main = true)
        exo.addListener(counter)
        exo.addListener(sound)
        exo.addListener(sponsors)
        exo.addListener(errors)
        focus = AudioFocusKeeper(this, exo, { app.prefs.current }) { on ->
            ducked = on
            if (fadeStart == 0L && sleepFadeStart == 0L) exo.volume = volumeFor(trackOf(exo.currentMediaItem))
        }
        // The sleep timer ends here: fade out, then pause. Turned off mid-fade: full volume again.
        SleepTimer.onEnd = { sleepFade() }
        scope.launch {
            SleepTimer.endsAt.collect { if (it == null && sleepFadeStart != 0L) stopSleepFade() }
        }
        // Settings → Sound and the equalizer: apply whenever either changes.
        scope.launch {
            app.prefs.settings.combine(repository.equalizer) { s, e -> s to e }.collect {
                applySound()
                focus.settingsChanged()
            }
        }

        // Every "next" (app, notification, headset, car) passes through here.
        val player = object : ForwardingPlayer(exo) {
            override fun play() {
                if (!allowFromOutside(play = true)) return
                super.play()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (!allowFromOutside(play = playWhenReady)) return
                super.setPlayWhenReady(playWhenReady)
            }

            override fun pause() {
                if (!allowFromOutside(play = false)) return
                super.pause()
            }

            override fun seekToPrevious() {
                if (!allowFromOutside(play = false)) return
                super.seekToPrevious()
            }

            override fun seekToNext() {
                if (!allowFromOutside(play = false)) return
                noteSkip()
                super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                if (!allowFromOutside(play = false)) return
                noteSkip()
                super.seekToNextMediaItem()
            }
        }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, Device.screen),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, callback)
            .setSessionActivity(open)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        savePosition()
        // Paused with songs queued: keep going, so the notification stays to play again.
        val player = session?.player
        if (player == null || player.mediaItemCount == 0) stopSelf()
    }

    /**
     * Stay a foreground service while paused too, as long as there's something to play.
     * Otherwise Android may stop the app in the background, and the notification goes with it.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val queued = session.player.mediaItemCount > 0 && session.player.playbackState != Player.STATE_IDLE
        super.onUpdateNotification(session, startInForegroundRequired || queued)
    }

    override fun onDestroy() {
        loader.shutdown()
        handler.removeCallbacks(saveTicker)
        endCrossfade()
        stopSleepFade()
        SleepTimer.onEnd = null
        focus.close()
        scope.cancel()
        savePosition()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private fun savePosition() {
        if (exo.mediaItemCount == 0) return
        memory.savePosition(
            exo.currentMediaItem?.mediaId, exo.currentMediaItemIndex, exo.currentPosition,
            exo.shuffleModeEnabled, exo.repeatMode,
        )
    }

    /** Podcasts and audiobooks (bookmarkable) remember where you stopped. */
    private fun remembersPlace(t: Track?): Boolean = t?.remembersPlace == true

    /** Note the place in the item playing (from the file's start), if it remembers one. */
    private fun notePlace(flush: Boolean = false) {
        val t = trackOf(exo.currentMediaItem) ?: return
        if (!remembersPlace(t)) return
        repository.notePosition(t.id, exo.currentPosition + t.startTime, flush)
    }

    /** Start an item that remembers its place where you stopped (not in its first or last seconds). */
    private fun resumePlace(t: Track?) {
        if (t == null || !remembersPlace(t)) return
        val at = repository.resumePosition(t) - t.startTime
        val length = (if (t.stopTime > 0) t.stopTime else t.totalTime) - t.startTime
        if (at > 2_000 && (length <= 0 || at < length - 10_000)) {
            quietSeek = true
            exo.seekTo(at)
        }
    }

    // ---- Sponsor segments in podcasts (Settings → Playback) ---------------------------------

    private var segmentsFor: String? = null             // the episode the marks below are for
    private val passed = HashSet<Int>()                 // segments skipped, or sought into, in this play
    private var quietSeek = false                       // the next seek is the app's own, not the listener's

    /** The playing podcast episode's sponsor segments (none for anything else, or with the setting off). */
    private fun sponsorSegments(t: Track?): List<SkipSegment> =
        if (t == null || t.mediaKind != "podcast" || !app.prefs.current.skipSponsors) emptyList() else SponsorSkips.segmentsOf(t)

    /** Reaching a segment jumps to its end, once per segment each time the episode plays. */
    private fun checkSponsors() {
        val t = trackOf(exo.currentMediaItem) ?: return
        if (t.id != segmentsFor) { segmentsFor = t.id; passed.clear() }
        val segments = sponsorSegments(t)
        if (segments.isEmpty()) return
        val at = exo.currentPosition + t.startTime          // segments count from the file's start
        for ((i, s) in segments.withIndex()) {
            if (i in passed || at < s.startMs || at >= s.endMs - 500) continue
            passed += i
            quietSeek = true
            exo.seekTo(s.endMs - t.startTime)
            val message = "Skipped a sponsor segment (${clock(s.endMs - s.startMs)})."
            if (Device.IS_TV) android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
            else Notice.show(message)
            return
        }
    }

    private fun clock(ms: Long): String {
        val seconds = (ms + 500) / 1000
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private val sponsorWatch = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            checkSponsors()
            if (exo.isPlaying) handler.postDelayed(this, 250)
        }
    }

    private val sponsors = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            segmentsFor = mediaItem?.mediaId
            passed.clear()
            handler.post(sponsorWatch)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) handler.post(sponsorWatch)
        }

        /**
         * Back to within 1 s of the start (Previous, a seek, or starting the episode again): a
         * new play, so every segment is skipped again. A seek by the listener into a segment
         * anywhere else: it plays this time.
         */
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val seek = reason == Player.DISCONTINUITY_REASON_SEEK
            if (seek && quietSeek) { quietSeek = false; return }
            val t = trackOf(exo.currentMediaItem) ?: return
            if (t.id != segmentsFor) { segmentsFor = t.id; passed.clear() }
            if (newPosition.positionMs < 1000) { passed.clear(); return }
            if (!seek) return
            val at = newPosition.positionMs + t.startTime
            sponsorSegments(t).forEachIndexed { i, s -> if (at >= s.startMs && at < s.endMs) passed += i }
        }
    }

    private fun saveQueue() {
        memory.saveQueue((0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaId })
    }

    private var lastIndex = -1

    /** A new pass with Repeat All: the song now playing stays first, the rest are shuffled again. */
    private fun reshufflePass() {
        val count = exo.mediaItemCount
        if (exo.currentMediaItemIndex != 0 || count < 3) return
        // (repository.track and the source's items cover the TV's streamed library too.)
        val rest = (1 until count).mapNotNull { repository.track(exo.getMediaItemAt(it).mediaId) }
        if (rest.isEmpty()) return
        val all = repository.source?.items?.value ?: repository.state.value.allTracks
        val order = Shuffle.order(rest, all, keepSkipped = true)
        exo.removeMediaItems(1, count)
        exo.addMediaItems(order.mapNotNull { repository.mediaItem(it.id) })
    }

    private var growingRadio = false

    /**
     * Radio never runs out: while the radio is playing (the song playing is on it and the
     * list still ends with its last song), within 10 songs of the end 25 more are added.
     */
    private fun growRadio() {
        // The TV keeps its own mixes (OtherRadio); the phone's are in RadioStore.
        val other = OtherRadio.current
        val ids = other?.trackIds ?: app.radio.radio.value?.trackIds ?: return
        val count = exo.mediaItemCount
        if (growingRadio || count == 0 || count - 1 - exo.currentMediaItemIndex >= RadioMix.TOP_UP_WHEN) return
        val onRadio = ids.filter { repository.track(it) != null }
        if (exo.currentMediaItem?.mediaId !in onRadio || exo.getMediaItemAt(count - 1).mediaId != onRadio.lastOrNull()) return
        growingRadio = true
        scope.launch {
            try {
                val added = other?.extend(RadioMix.TOP_UP) ?: app.radio.extend()
                val items = withContext(Dispatchers.IO) { added.mapNotNull { repository.mediaItem(it.id) } }
                if (items.isNotEmpty()) exo.addMediaItems(items)
            } finally {
                growingRadio = false
            }
        }
    }

    private fun noteSkip() {
        val id = exo.currentMediaItem?.mediaId ?: return
        // Positions count from the song's start time (the player clips to it).
        if (exo.currentPosition in SKIP_FROM_MS until SKIP_WINDOW_MS) repository.recordSkip(id)
    }

    /** Playing errors go to the app log: what kind of item, its file type, and the error. */
    private val errors = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            val t = trackOf(exo.currentMediaItem)
            val type = t?.path?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 }?.let { ".$it" } ?: "no file type"
            AppLog.w("Playback", "could not play (${t?.mediaKind ?: "unknown item"}, $type): ${error.errorCodeName}", error)
        }
    }

    private val counter = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val previous = currentId
            if (previous != null && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                repository.recordPlay(previous)      // it played to the end
                // Finished: a podcast or audiobook starts from the beginning next time.
                if (remembersPlace(repository.track(previous))) repository.notePosition(previous, 0, flush = true)
            }
            currentId = mediaItem?.mediaId
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) resumePlace(trackOf(mediaItem))
            if (exo.playWhenReady) currentId?.let(HeardThisSession::add)
            // Repeat All with Shuffle on: each new pass through the list is shuffled again.
            val index = exo.currentMediaItemIndex
            if (index == 0 && lastIndex == exo.mediaItemCount - 1 && exo.mediaItemCount > 2 &&
                exo.repeatMode == Player.REPEAT_MODE_ALL && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                getSharedPreferences("shuffle", Context.MODE_PRIVATE).getBoolean("on", false)
            ) handler.post { reshufflePass() }
            lastIndex = index
            handler.post { growRadio() }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) exo.currentMediaItem?.mediaId?.let { HeardThisSession.add(it); Podcasts.played(it) }
            else if (exo.playbackState != Player.STATE_ENDED) notePlace(flush = true)    // paused: where you stopped
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            // Moved while paused (a seek, or Back to the start): that is where you stopped now.
            if (reason == Player.DISCONTINUITY_REASON_SEEK && !exo.isPlaying &&
                oldPosition.mediaItemIndex == newPosition.mediaItemIndex) notePlace()
        }

        override fun onTracksChanged(tracks: Tracks) {
            // The file's own tags are read now: pass on any lyrics in them.
            val id = exo.currentMediaItem?.mediaId ?: return
            EmbeddedLyrics.find(tracks)?.let { repository.foundLyrics(id, it) }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) saveQueue()
            if (events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) savePosition()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) {
                handler.removeCallbacks(saveTicker)
                handler.postDelayed(saveTicker, 5_000)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The last song of the list played to the end.
            if (playbackState == Player.STATE_ENDED) exo.currentMediaItem?.mediaId?.let {
                repository.recordPlay(it)
                if (remembersPlace(repository.track(it))) repository.notePosition(it, 0, flush = true)
            }
        }
    }

    /**
     * The screens send song IDs; the file and its details are filled in here. Anything
     * that isn't a song in the library is dropped: the session is open to other apps
     * (the system's media controls, Bluetooth, car displays), and none of them may make
     * LuxTunes play a web address or a file outside the LuxTunes folder.
     */
    private val callback = object : MediaLibrarySession.Callback {
        /**
         * Everyone but the app's own screens gets Previous and Next, not "back 10 s" and
         * "forward 10 s": without these two commands the car (and the system's media
         * controls, which follow the notification's controller) show skip buttons.
         */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (controller.packageName == packageName && !session.isMediaNotificationController(controller)) return result
            val commands = result.availablePlayerCommands.buildUpon()
                .remove(Player.COMMAND_SEEK_BACK)
                .remove(Player.COMMAND_SEEK_FORWARD)
                .build()
            return MediaSession.ConnectionResult.accept(result.availableSessionCommands, commands)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            // Off the main thread: a whole library (thousands of songs) takes a moment,
            // and the screens must keep responding meanwhile. The session waits for it.
            // (A car sends its own IDs for songs in a list: CarLibrary.songId finds the song.)
            loader.submit(Callable { mediaItems.mapNotNull { repository.mediaItem(CarLibrary.songId(it.mediaId)) }.toMutableList() })

        /**
         * A car playing something: a song in a list plays that list from the song; "play …"
         * by voice plays what it names; "Start Radio Mix" makes a mix from the song playing.
         * Anything else (the app's own screens) goes as before.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val only = mediaItems.singleOrNull()
            if (only != null) {
                val library = repository.state.value
                val query = only.requestMetadata.searchQuery
                if (only.mediaId.isEmpty() && query != null) return itemsFor(CarLibrary.playFromSearch(query, library), 0)
                if (only.mediaId == CarLibrary.RADIO_START) return radioFromPlaying()
                CarLibrary.resolve(only.mediaId, library, app.radio.radio.value)?.let { (songs, at) -> return itemsFor(songs, at) }
            }
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }

        // ---- What a car can browse (CarLibrary) ----

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            if (!mayBrowse(browser)) Futures.immediateFuture(LibraryResult.ofError<MediaItem>(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
            else Futures.immediateFuture(LibraryResult.ofItem(CarLibrary.root(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError<ImmutableList<MediaItem>>(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
            val all = CarLibrary.children(parentId, repository.state.value, app.radio.radio.value)
            return Futures.immediateFuture(LibraryResult.ofItemList(paged(all, page, pageSize), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = if (mayBrowse(browser)) CarLibrary.item(mediaId, repository.state.value) else null
            return Futures.immediateFuture(
                if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError<MediaItem>(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError<Void>(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
            session.notifySearchResultChanged(browser, query, CarLibrary.search(query, repository.state.value).size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError<ImmutableList<MediaItem>>(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
            val all = CarLibrary.children("search:$query", repository.state.value, app.radio.radio.value)
            return Futures.immediateFuture(LibraryResult.ofItemList(paged(all, page, pageSize), params))
        }

        @Suppress("DEPRECATION")
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean = ignoreButton(controllerInfo, intent)

        /**
         * A headset's play button with LuxTunes not playing (High Priority Mode): pick up
         * where it left off, once the library is in.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                repository.refreshAsync()
                val saved = memory.load()
                val ready = withTimeoutOrNull(15_000) {
                    repository.state.first { it.loaded && it.allTracks.isNotEmpty() }
                }
                val items = if (ready == null || saved == null) emptyList()
                else saved.queue.mapNotNull { repository.mediaItem(it) }
                if (items.isEmpty()) {
                    result.setException(IllegalStateException("nothing to resume"))
                } else {
                    val index = items.indexOfFirst { it.mediaId == saved?.currentId }
                    result.set(MediaSession.MediaItemsWithStartPosition(
                        items, index.coerceAtLeast(0), if (index >= 0) saved?.positionMs ?: 0L else 0L,
                    ))
                }
            }
            return result
        }
    }

    // ---- Cars (Android Auto) ------------------------------------------------------------

    /** Only car apps, the system's media controls, and LuxTunes itself may list the library. */
    private fun mayBrowse(browser: MediaSession.ControllerInfo): Boolean =
        browser.packageName == packageName || browser.packageName in CarLibrary.ALLOWED_BROWSERS

    /** One page of a list (a car asks for long lists a page at a time). */
    private fun <T> paged(all: List<T>, page: Int, pageSize: Int): List<T> =
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) all
        else all.drop((page.toLong() * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)

    /** These songs as playable items, starting at `start` (songs whose file is missing are left out). */
    private fun itemsFor(
        tracks: List<Track>,
        start: Int,
        positionMs: Long = C.TIME_UNSET,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (tracks.isEmpty()) return Futures.immediateFailedFuture(IllegalStateException("nothing to play"))
        return loader.submit(Callable {
            val items = ArrayList<MediaItem>(tracks.size)
            var at = 0
            tracks.forEachIndexed { i, t ->
                val item = repository.mediaItem(t.id) ?: return@forEachIndexed
                if (i < start) at++
                items += item
            }
            if (items.isEmpty()) throw IllegalStateException("nothing to play")
            MediaSession.MediaItemsWithStartPosition(items, at.coerceAtMost(items.lastIndex), positionMs)
        })
    }

    /** The car's "Start Radio Mix": a new mix from the song playing, which carries on where it was. */
    private fun radioFromPlaying(): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val seed = exo.currentMediaItem?.mediaId?.let { repository.track(it) }
            ?: return Futures.immediateFailedFuture(IllegalStateException("nothing playing"))
        val position = exo.currentPosition
        val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        scope.launch {
            try {
                val tracks = app.radio.start("song", seed)
                result.setFuture(itemsFor(tracks, 0, if (tracks.firstOrNull()?.id == seed.id) position else C.TIME_UNSET))
            } catch (e: Exception) {
                result.setException(e)
            }
        }
        return result
    }

    // ---- Settings → Playback ----------------------------------------------------------
    // Commands from this app (its screens and its notification) always count. Others are
    // checked: Bluetooth devices send theirs through the system's Bluetooth service.

    private fun fromBluetooth(controller: MediaSession.ControllerInfo?): Boolean =
        controller != null && controller.packageName.contains("bluetooth", ignoreCase = true)

    /** May this command, from whoever sent it, go ahead? */
    private fun allowFromOutside(play: Boolean): Boolean {
        val controller = session?.controllerForCurrentRequest ?: return true
        if (controller.packageName == packageName) return true
        val s = app.prefs.current
        if (fromBluetooth(controller) && !s.obeyHeadset) return false
        // A car or speaker saying "play" as it connects.
        if (play && !exo.playWhenReady && s.blockReceiverPlay && DeviceWatch.justConnectedBluetooth()) return false
        return true
    }

    /** Headset buttons (wired, and Bluetooth ones sent as button presses). True: ignored. */
    private fun ignoreButton(controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
        if (controller.packageName == packageName) return false          // our own notification
        val s = app.prefs.current
        if (!s.obeyHeadset) return true
        val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
        val isPlay = key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        return isPlay && !exo.playWhenReady && s.blockReceiverPlay && DeviceWatch.justConnectedBluetooth()
    }

    // ---- Settings → Sound -----------------------------------------------------------------

    /** ReplayGain values read from each song file's tags (song, album), by song ID. */
    private val gains = HashMap<String, ReplayGainTags.Gains>()

    private fun trackOf(item: MediaItem?): Track? = item?.mediaId?.let { repository.track(it) }

    /** What a song's sound goes through: its equalizer preset, ReplayGain, and mono. */
    private fun filterFor(t: Track?): SoundFilter.Settings {
        val s = app.prefs.current
        if (t == null) return SoundFilter.Settings(mono = s.forceMono)
        // Video sound isn't filtered: on the computer it would drift out of step with the picture.
        val eq = if (t.isVideo) null else repository.equalizer.value.forSong(t.raw["equalizer"] as? String)
        val g = gains[t.id]
        val gain = when (s.replayGain) {
            ReplayGain.OFF -> null
            ReplayGain.SONG -> g?.track ?: g?.album
            ReplayGain.ALBUM -> g?.album ?: g?.track
        }
        return SoundFilter.Settings(eq, if (t.isVideo) 0.0 else gain ?: 0.0, s.forceMono)
    }

    /** LuxTunes' Volume Adjustment: -100…+100 % of the playing volume, never above full. */
    private fun volumeFor(t: Track?): Float {
        val adjust = (t?.raw?.get("volume_adjustment") as? Number)?.toFloat() ?: 0f
        // Quieter while another app speaks (navigation and the like).
        return (1f + adjust / 100f).coerceIn(0f, 1f) * if (ducked) 0.2f else 1f
    }

    private fun speedFor(t: Track?): PlaybackParameters {
        val s = app.prefs.current
        val (speed, fix) = when {
            t?.isVideo == true -> 1f to true
            t?.mediaKind == "audiobook" -> s.audiobookSpeed to s.audiobookPitchFix
            t?.mediaKind == "podcast" -> s.podcastSpeed to s.podcastPitchFix
            else -> s.musicSpeed to s.musicPitchFix
        }
        return PlaybackParameters(speed, if (fix) 1f else speed)
    }

    /** Apply everything for the song that's playing now. */
    private fun applySound() {
        val t = trackOf(exo.currentMediaItem)
        processor.settings = filterFor(t)
        exo.pauseAtEndOfMediaItems = !app.prefs.current.autoplay
        val speed = speedFor(t)
        if (exo.playbackParameters != speed) exo.playbackParameters = speed
        if (fadeStart == 0L && sleepFadeStart == 0L) exo.volume = volumeFor(t)
    }

    private val sound = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!startingFade) endCrossfade("another song was chosen")          // the listener skipped or chose another song
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) processor.songChanged()
            applySound()
        }

        override fun onTracksChanged(tracks: Tracks) {
            val id = exo.currentMediaItem?.mediaId ?: return
            gains[id] = ReplayGainTags.find(tracks)
            applySound()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            focus.playingChanged(playWhenReady)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) handler.post(crossfadeWatch) else if (!exo.playWhenReady) endCrossfade("paused")
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && !startingFade) endCrossfade("a seek")
        }
    }

    // ---- Crossfade -----------------------------------------------------------------------
    // Near the end of a song, a second player takes over its last seconds and fades
    // them out, while the main player moves on to the next song and fades it in.

    private var tail: ExoPlayer? = null
    private val tailProcessor = LuxAudioProcessor()
    private var fadeStart = 0L
    private var fadeLength = 0L
    private var tailVolume = 1f
    private var startingFade = false
    private var gaplessNoted: String? = null

    private val crossfadeWatch = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (!exo.isPlaying) return
            maybeStartCrossfade()
            handler.postDelayed(this, 250)
        }
    }

    private fun maybeStartCrossfade() {
        val s = app.prefs.current
        if (!s.crossfade || !s.autoplay || fadeStart != 0L || sleepFadeStart != 0L) return
        if (exo.repeatMode == Player.REPEAT_MODE_ONE || !exo.hasNextMediaItem()) return
        val duration = exo.duration
        if (duration == C.TIME_UNSET || duration <= 0) return
        val now = exo.currentMediaItem ?: return
        val next = exo.getMediaItemAt(exo.nextMediaItemIndex)
        if (trackOf(now)?.isVideo == true || trackOf(next)?.isVideo == true) return
        val left = ((duration - exo.currentPosition) / exo.playbackParameters.speed).toLong()
        val wanted = s.crossfadeSeconds * 1000L
        if (left > wanted || left < 400) return
        // Two songs of the same gapless album (a live album, a continuous mix): no fade, straight on.
        if (gaplessPair(trackOf(now), trackOf(next))) {
            if (gaplessNoted != now.mediaId) {
                gaplessNoted = now.mediaId
                AppLog.i("Playback", "no crossfade: both songs are part of the same gapless album")
            }
            return
        }
        startCrossfade(now, min(wanted, left))
    }

    /**
     * Both songs are marked "Part of a gapless album" and are on the same album (by name, and
     * album artist or else artist, ignoring case; the album named).
     */
    private fun gaplessPair(a: Track?, b: Track?): Boolean {
        if (a == null || b == null || !gapless(a) || !gapless(b)) return false
        fun albumArtist(t: Track) = t.albumArtist.ifBlank { t.artist }
        return a.album.isNotBlank() && a.album.equals(b.album, ignoreCase = true) &&
            albumArtist(a).equals(albumArtist(b), ignoreCase = true)
    }

    private fun gapless(t: Track): Boolean = when (val v = t.raw["part_of_gapless_album"]) {
        is Number -> v.toLong() == 1L
        is String -> v.trim() == "1"
        is Boolean -> v
        else -> false
    }

    private fun startCrossfade(item: MediaItem, length: Long) {
        endCrossfade()
        val t = buildPlayer(tailProcessor, main = false)
        tailProcessor.settings = processor.settings
        tailVolume = exo.volume
        t.setMediaItem(item, exo.currentPosition)
        t.playbackParameters = exo.playbackParameters
        t.volume = tailVolume
        t.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                AppLog.w("Playback", "crossfade: the outgoing song could not go on playing: ${error.errorCodeName}", error)
            }
        })
        t.prepare()
        t.play()
        tail = t
        AppLog.i("Playback", "crossfade: ${length} ms (${trackOf(item)?.mediaKind ?: "unknown"})")
        repository.recordPlay(item.mediaId)        // it played to its fade
        fadeStart = SystemClock.uptimeMillis()
        fadeLength = length.coerceAtLeast(1)
        startingFade = true
        try {
            exo.volume = 0f
            exo.seekToNextMediaItem()
        } finally {
            startingFade = false
        }
        handler.post(fadeTick)
    }

    private val fadeTick = object : Runnable {
        override fun run() {
            if (fadeStart == 0L) return
            val p = ((SystemClock.uptimeMillis() - fadeStart).toFloat() / fadeLength).coerceIn(0f, 1f)
            exo.volume = volumeFor(trackOf(exo.currentMediaItem)) * p
            tail?.volume = tailVolume * (1f - p)
            if (p >= 1f) endCrossfade("done") else handler.postDelayed(this, 40)
        }
    }

    /** Stop any crossfade: the outgoing song stops, the new one plays at its own volume. `why` goes to the app log. */
    private fun endCrossfade(why: String = "") {
        handler.removeCallbacks(fadeTick)
        tail?.release()
        tail = null
        if (fadeStart != 0L) {
            val after = SystemClock.uptimeMillis() - fadeStart
            if (after < fadeLength) AppLog.i("Playback", "crossfade ended after $after of $fadeLength ms: ${why.ifEmpty { "stopped" }}")
            fadeStart = 0L
            exo.volume = volumeFor(trackOf(exo.currentMediaItem))
        }
    }

    // ---- Sleep timer ---------------------------------------------------------------------------

    private var sleepFadeStart = 0L

    private fun sleepFade() {
        if (!exo.playWhenReady) {           // nothing playing: nothing to stop
            SleepTimer.stop()
            return
        }
        endCrossfade()
        sleepFadeStart = SystemClock.uptimeMillis()
        handler.post(sleepTick)
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            if (sleepFadeStart == 0L) return
            val p = ((SystemClock.uptimeMillis() - sleepFadeStart).toFloat() / SleepTimer.FADE_MS).coerceIn(0f, 1f)
            exo.volume = volumeFor(trackOf(exo.currentMediaItem)) * (1f - p)
            if (p < 1f) {
                handler.postDelayed(this, 50)
            } else {
                // Paused, not stopped: Play carries on from here, at full volume.
                exo.pause()
                stopSleepFade()
                SleepTimer.stop()
            }
        }
    }

    private fun stopSleepFade() {
        handler.removeCallbacks(sleepTick)
        if (sleepFadeStart != 0L) {
            sleepFadeStart = 0L
            exo.volume = volumeFor(trackOf(exo.currentMediaItem))
        }
    }

    companion object {
        const val SKIP_FROM_MS = 2_000L       // clicking quickly through songs isn't skipping them
        const val SKIP_WINDOW_MS = 20_000L
    }
}
