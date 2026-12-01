package io.github.metricambient.luxtunes.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.metricambient.luxtunes.R
import io.github.metricambient.luxtunes.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps a podcast refresh or download going with the screen off: a foreground service
 * (data sync) with a notification showing the progress and Cancel, holding a Wi-Fi lock
 * and a wake lock. Started only by a tap (Subscribe, Refresh, or Download), and it stops
 * by itself when the job is done.
 */
class PodcastService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            Podcasts.cancel()
            return START_NOT_STICKY
        }
        channel(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(Podcasts.bar.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        hold()
        if (watching == null) watching = scope.launch {
            combine(Podcasts.busy, Podcasts.bar) { busy, bar -> busy to bar }.collect { (busy, bar) ->
                if (!busy) {
                    stop()
                } else {
                    runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(bar)) }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hold() {
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LuxTunes:Podcasts")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LuxTunes:Podcasts")
                ?.apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }   // let go after 6 hours at most
        }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(bar: Podcasts.Bar?): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 2, Intent(this, PodcastService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_luxtunes)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentTitle("Podcasts")
            .setContentText(bar?.text ?: "Starting…")
            .addAction(0, "Cancel", cancel)
        val p = bar?.progress
        if (p != null) b.setProgress(1000, (p * 1000).toInt(), false) else b.setProgress(0, 0, true)
        return b.build()
    }

    companion object {
        private const val CHANNEL = "podcasts"
        private const val NOTIFICATION_ID = 4712
        private const val ACTION_CANCEL = "io.github.metricambient.luxtunes.PODCASTS_CANCEL"

        private fun channel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Podcasts", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}
