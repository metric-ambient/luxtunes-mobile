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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.data.LuxFolder
import io.github.metricambient.luxtunes.data.StorageChoice
import io.github.metricambient.luxtunes.data.WifiSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings → Library & Sync → Sync over Wi-Fi: turning it on, pairing with the computer
 * (by syncing once by cable), connecting, and the connection while LuxTunes syncs.
 */
@Composable
fun WifiSyncScreen(nav: NavHostController) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val setup by WifiSync.setup.collectAsState()
    val state by WifiSync.state.collectAsState()
    val library by app.repository.state.collectAsState()
    var askOff by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val busy = state is WifiSync.State.Connecting || state is WifiSync.State.Connected
    // The screen stays on while connected: the phone going to sleep would end the sync.
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    fun turnOn() {
        // The LuxTunes folder LuxTunes syncs to (or, before the first sync, where it will).
        val folder = library.folder ?: run {
            val roots = LuxFolder.storageRoots(context)
            val root = if (app.prefs.current.storage == StorageChoice.REMOVABLE) roots.getOrNull(1) ?: roots.first() else roots.first()
            File(root, LuxFolder.FOLDER)
        }
        scope.launch {
            problem = try {
                withContext(Dispatchers.IO) { WifiSync.turnOn(context, folder) }
                app.repository.refreshAsync()       // a computer file already there is picked up
                null
            } catch (e: Exception) {
                "Wi-Fi sync could not be turned on (${e.message ?: e.javaClass.simpleName})."
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Sync over Wi-Fi")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            problem?.let { Message(it, Lux.accent) }
            val computer = setup.computer
            when {
                !WifiSync.supported -> Body("Wi-Fi sync needs Android 10 or newer. You can still sync with a USB cable.")

                !setup.on -> {
                    Body("Sync with LuxTunes on your computer without a cable, when the phone and the computer are on the same network.")
                    Body("First, the phone and the computer are paired once, over the USB cable. After that, only that computer can sync with this phone over Wi-Fi, and only when you tap Connect here.", dim = true)
                    AccentButton("Turn On Wi-Fi Sync") { turnOn() }
                }

                busy || state is WifiSync.State.Idle && computer != null -> when (val s = state) {
                    is WifiSync.State.Connecting -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = Lux.accent, strokeWidth = 3.dp, modifier = Modifier.padding(4.dp))
                            Body("Connecting to ${s.computer.name}…")
                        }
                        OutlinedButton(onClick = { WifiSync.disconnect("Cancelled.") }) { Text("Cancel", color = Lux.text) }
                    }
                    is WifiSync.State.Connected -> {
                        Message("Connected to ${s.luxtunes} on ${s.computer.name}.", Lux.text)
                        Body("Sync the phone in LuxTunes on the computer. Keep this screen open until the sync finishes. The music library updates here when it is done.", dim = true)
                        s.activity?.let { a ->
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
                    is WifiSync.State.Idle -> {
                        val c = computer!!
                        s.ended?.let { Message(it, if (s.failed) Lux.accent else Lux.text) }
                        Message("Paired with ${c.name}.", Lux.text)
                        if (c.address == null) {
                            Body("${c.name} was not on a home or office network at the last USB sync. Connect it to the network, then sync the phone once by cable.")
                        } else {
                            Steps(
                                "1. In LuxTunes on ${c.name}, choose Devices → Network Device, then click Search for Phone.",
                                "2. Tap Connect below, then sync the phone in LuxTunes as you would over USB.",
                            )
                            AccentButton("Connect to ${c.name}") { WifiSync.connect(context) { app.repository.refreshAsync() } }
                            Body("If the computer's address may have changed (a new network, or a restarted router), sync once by cable to update it.", dim = true)
                        }
                    }
                }

                else -> {
                    // On, but not paired yet.
                    Message("Wi-Fi sync is on. Now pair this phone with your computer, once, by cable:", Lux.text)
                    Steps(
                        "1. Connect the phone to the computer with the USB cable.",
                        "2. In LuxTunes, open the phone's Summary and tick “Sync this phone over Wi-Fi”.",
                        "3. Sync the phone. The computer's name then shows here.",
                    )
                }
            }
            if (setup.on && !busy) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { askOff = true }) { Text("Turn Off Wi-Fi Sync", color = Lux.text) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (askOff) AlertDialog(
        onDismissRequest = { askOff = false },
        title = { Text("Turn off Wi-Fi sync?") },
        text = {
            Text("This phone forgets the computer it is paired with and deletes its own key. To sync over Wi-Fi again, turn it on and sync once by cable.")
        },
        confirmButton = {
            TextButton(onClick = {
                askOff = false
                scope.launch { withContext(Dispatchers.IO) { WifiSync.turnOff(context) } }
            }) { Text("Turn Off") }
        },
        dismissButton = { TextButton(onClick = { askOff = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AccentButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Lux.accent, contentColor = Lux.onAccent)) { Text(label) }
}

@Composable
private fun Message(text: String, color: Color) {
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
