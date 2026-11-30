package io.github.metricambient.luxtunes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.data.WifiSync

/**
 * Settings → Library & Sync → Sync over Wi-Fi: how to start, the computer to confirm
 * after its code is scanned, and the connection while LuxTunes syncs (with Disconnect).
 */
@Composable
fun WifiSyncScreen(nav: NavHostController) {
    val app = app()
    val context = LocalContext.current
    val state by WifiSync.state.collectAsState()
    val busy = state is WifiSync.State.Connecting || state is WifiSync.State.Connected
    // The screen stays on while connected: the phone going to sleep would end the sync.
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Sync over Wi-Fi")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = state) {
                is WifiSync.State.Idle -> {
                    if (s.ended != null) Message(s.ended, if (s.failed) Lux.accent else Lux.text)
                    if (!WifiSync.supported) {
                        Body("Wi-Fi sync needs Android 10 or newer. You can still sync with a USB cable.")
                    } else {
                        Body("Sync with LuxTunes on your computer without a cable, when the phone and the computer are on the same Wi-Fi network.")
                        Steps(
                            "1. On the computer, in LuxTunes, choose File → Sync Phone over Wi-Fi…. A code appears.",
                            "2. Scan the code with this phone's camera app, and open the link it finds.",
                            "3. Check the computer's address here, then tap Connect.",
                            "4. Sync the phone in LuxTunes as you would over USB. Keep this screen open until it finishes.",
                        )
                        Body("The phone only connects to the computer whose code you scanned, only while this screen is open, and only after you tap Connect. The connection is encrypted, and the computer can only reach the LuxTunes folder.", dim = true)
                    }
                }
                is WifiSync.State.Asking -> {
                    Body("Connect to LuxTunes on the computer at ${s.link.host}?")
                    Body("Connect only if this is the code on your own computer's screen.", dim = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { WifiSync.connect(context, s.link) { app.repository.refreshAsync() } },
                            colors = ButtonDefaults.buttonColors(containerColor = Lux.accent, contentColor = Lux.onAccent),
                        ) { Text("Connect") }
                        OutlinedButton(onClick = { WifiSync.cancel() }) { Text("Cancel", color = Lux.text) }
                    }
                }
                is WifiSync.State.Connecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = Lux.accent, strokeWidth = 3.dp, modifier = Modifier.padding(4.dp))
                        Body("Connecting to the computer at ${s.link.host}…")
                    }
                    OutlinedButton(onClick = { WifiSync.disconnect("Cancelled.") }) { Text("Cancel", color = Lux.text) }
                }
                is WifiSync.State.Connected -> {
                    Message("Connected to ${s.computer} at ${s.link.host}.", Lux.text)
                    Body("Sync the phone in LuxTunes on the computer. Keep this screen open until the sync finishes. The music library updates here when it is done.", dim = true)
                    val a = s.activity
                    if (a != null) {
                        Body(a.now)
                        Body(
                            listOfNotNull(
                                "${plural(a.received, "file")} received" + if (a.receivedBytes > 0) " (${megabytes(a.receivedBytes)})" else "",
                                "${plural(a.sent, "file")} sent",
                                if (a.removed > 0) "${plural(a.removed, "file")} removed" else null,
                            ).joinToString(" · "),
                            dim = true,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { WifiSync.disconnect() }) { Text("Disconnect", color = Lux.text) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Message(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, color = color, fontSize = 17.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Body(text: String, dim: Boolean = false) {
    Text(text, color = if (dim) Lux.dim else Lux.text, fontSize = 15.sp, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Steps(vararg steps: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for (s in steps) Body(s) }
}

private fun megabytes(bytes: Long): String =
    if (bytes >= 1024L * 1024 * 1024) "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    else "%.1f MB".format(bytes / (1024.0 * 1024))
