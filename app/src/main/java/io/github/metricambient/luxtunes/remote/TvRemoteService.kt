package io.github.metricambient.luxtunes.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import io.github.metricambient.luxtunes.R
import io.github.metricambient.luxtunes.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * While the phone is connected to a TV: the notification and the lock screen's controls show
 * what the TV is playing and control the TV (the phone's own player is stopped meanwhile, so
 * its notification goes). Keeps the connection going while the app is in the background;
 * closing the app (swiping it away) ends the connection.
 */
class TvRemoteService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSession
    private var artFor: String? = null
    private var art: android.graphics.Bitmap? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Connected to TV", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "LuxTunes TV remote").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = TvRemote.togglePlay()
                override fun onPause() = TvRemote.togglePlay()
                override fun onSkipToNext() = TvRemote.next()
                override fun onSkipToPrevious() = TvRemote.previous()
                override fun onSeekTo(pos: Long) = TvRemote.seekTo(pos)
                override fun onStop() = TvRemote.disconnect()
            })
            isActive = true
        }
        val first = build(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, first)
        }
        scope.launch {
            TvRemote.state.combine(TvRemote.status) { s, status -> s to status }.collect { (s, status) ->
                if (status !is TvRemote.Status.Connected && status !is TvRemote.Status.Connecting) {
                    stopSelf()
                    return@collect
                }
                val id = s?.current?.id
                if (id != artFor) {
                    artFor = id
                    art = id?.let { i ->
                        withContext(Dispatchers.IO) { TvRemote.art(i, 512)?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() } }
                    }
                }
                update(s)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> TvRemote.togglePlay()
            ACTION_NEXT -> TvRemote.next()
            ACTION_PREVIOUS -> TvRemote.previous()
            ACTION_DISCONNECT -> TvRemote.disconnect()
        }
        return START_NOT_STICKY
    }

    /** The app swiped away: the connection ends with it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        TvRemote.disconnect()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    private fun update(s: TvState?) {
        val now = s?.current
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, now?.name.orEmpty())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, now?.artist.orEmpty())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, now?.album.orEmpty())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, s?.duration ?: 0L)
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP,
                )
                .setState(
                    if (s?.playing == true) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    s?.position ?: 0L, if (s?.playing == true) 1f else 0f,
                )
                .build(),
        )
        getSystemService(NotificationManager::class.java).notify(ID, build(s))
    }

    private fun build(s: TvState?): Notification {
        val now = s?.current
        val playing = s?.playing == true
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val tv = (TvRemote.status.value as? TvRemote.Status.Connected)?.tv?.name
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_luxtunes)
            .setContentTitle(now?.name ?: "Connected to ${tv ?: "TV"}")
            .setContentText(now?.let { "${it.artist} · on ${tv ?: "TV"}" } ?: "Nothing is playing on the TV")
            .setSubText(tv?.let { "Playing on $it" })
            .apply { art?.let { setLargeIcon(it) } }
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous", ACTION_PREVIOUS, 1))
            .addAction(action(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play", ACTION_TOGGLE, 2))
            .addAction(action(android.R.drawable.ic_media_next, "Next", ACTION_NEXT, 3))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", ACTION_DISCONNECT, 4))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun action(icon: Int, label: String, what: String, code: Int): Notification.Action {
        val intent = PendingIntent.getService(
            this, code, Intent(this, TvRemoteService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), label, intent).build()
    }

    companion object {
        private const val CHANNEL = "tv_remote"
        private const val ID = 7101
        private const val ACTION_TOGGLE = "io.github.metricambient.luxtunes.remote.TOGGLE"
        private const val ACTION_NEXT = "io.github.metricambient.luxtunes.remote.NEXT"
        private const val ACTION_PREVIOUS = "io.github.metricambient.luxtunes.remote.PREVIOUS"
        private const val ACTION_DISCONNECT = "io.github.metricambient.luxtunes.remote.DISCONNECT"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, TvRemoteService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TvRemoteService::class.java))
        }
    }
}
