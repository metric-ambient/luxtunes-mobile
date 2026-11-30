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
 * Keeps a Wi-Fi sync going while the screen is off or the person is in another app: a
 * foreground service (data sync) with a notification showing the progress and Cancel,
 * holding a Wi-Fi lock and a wake lock. It runs only while WifiSync is looking for the
 * computer or connected, and stops by itself when the connection ends.
 */
class WifiSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // Cancel: the sync if one is running, else the connection.
            val s = WifiSync.state.value
            if (s is WifiSync.State.Connected && s.phase is WifiSync.Phase.Syncing) WifiSync.cancelSync()
            else WifiSync.disconnect("Cancelled.")
            return START_NOT_STICKY
        }
        channel(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(WifiSync.state.value, null),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        hold()
        if (watching == null) watching = scope.launch {
            // The bar's text too: Connect Only shows "Syncing…" only while files come and go.
            combine(WifiSync.state, WifiSync.question, WifiSync.banner) { s, q, _ -> s to q }.collect { (s, q) ->
                if (s is WifiSync.State.Idle) {
                    stop()
                } else {
                    runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(s, q)) }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hold() {
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LuxTunes:WifiSync")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LuxTunes:WifiSync")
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

    private fun notification(s: WifiSync.State, question: org.json.JSONObject?): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, WifiSyncService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_luxtunes)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            // Cancel during a sync; otherwise Disconnect.
            .addAction(0, if (s is WifiSync.State.Connected && s.phase is WifiSync.Phase.Syncing) "Cancel" else "Disconnect", cancel)
        when (s) {
            is WifiSync.State.Looking -> b.setContentTitle("Looking for ${s.computer.name}…").setProgress(0, 0, true)
            is WifiSync.State.Connected -> {
                val phase = s.phase
                if (phase is WifiSync.Phase.Syncing) {
                    b.setContentTitle("Syncing with ${s.computer.name}")
                    val p = phase.progress
                    b.setContentText(if (phase.cancelling) "Cancelling…" else p?.optString("text")?.ifBlank { null } ?: "Starting…")
                    val done = p?.optInt("done", -1) ?: -1
                    val total = p?.optInt("total", -1) ?: -1
                    if (done >= 0 && total > 0) b.setProgress(total, done.coerceAtMost(total), false) else b.setProgress(0, 0, true)
                } else {
                    b.setContentTitle("Connected to ${s.computer.name}")
                    // No file names: "Syncing…" while LuxTunes moves files (Connect Only), else "Over Wi-Fi".
                    val busy = s.start == "connect" && WifiSync.banner.value?.let { !it.idle && !it.finished } == true
                    b.setContentText(s.result?.lineSequence()?.firstOrNull() ?: if (busy) "Syncing…" else "Over Wi-Fi")
                }
            }
            is WifiSync.State.Idle -> b.setContentTitle("Wi-Fi sync")
        }
        if (question != null) b.setContentText("A question is waiting in LuxTunes.")
        return b.build()
    }

    companion object {
        private const val CHANNEL = "wifi_sync"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_CANCEL = "io.github.metricambient.luxtunes.WIFI_SYNC_CANCEL"

        private fun channel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Wi-Fi sync", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}
