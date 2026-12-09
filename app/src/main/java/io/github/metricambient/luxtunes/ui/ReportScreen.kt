package io.github.metricambient.luxtunes.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.navigation.NavHostController
import io.github.metricambient.luxtunes.data.ProblemReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TITLE = "LuxTunes for Android problem report"

/**
 * Settings → Report a Problem: which logs to include, what happened, and the cleaned report
 * in full, then Send by E-mail, Copy, or Share. Nothing is sent by the app itself.
 */
@Composable
fun ReportProblemScreen(nav: NavHostController) {
    val context = LocalContext.current
    var appLog by remember { mutableStateOf(true) }
    var crashLog by remember { mutableStateOf(true) }
    var syncLogs by remember { mutableStateOf(true) }
    var what by remember { mutableStateOf("") }
    var logs by remember { mutableStateOf<String?>(null) }
    var noMail by remember { mutableStateOf(false) }
    LaunchedEffect(appLog, crashLog, syncLogs) {
        logs = null
        logs = withContext(Dispatchers.IO) { ProblemReport.logs(context, appLog, crashLog, syncLogs) }
    }
    // Shown in two parts, so typing does not split the logs into lines again.
    val head = ProblemReport.compose(TITLE, what, "").trimEnd().lines()
    val logLines = remember(logs) { logs?.trimEnd()?.lines().orEmpty() }
    // The whole text, put together only when it is sent, copied, or shared.
    fun report(): String? = logs?.let { ProblemReport.compose(TITLE, what, it) }
    val ready = logs != null

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(nav, "Report a Problem")
        LazyColumn(Modifier.weight(1f)) {
            item {
                Text(
                    "The report goes to ${ProblemReport.ADDRESS}. Names, folders, and addresses are taken out first. " +
                        "Below is everything it contains.",
                    color = Lux.dim, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item { CheckRow("App log", appLog) { appLog = it } }
            item { CheckRow("Crash log", crashLog) { crashLog = it } }
            item { CheckRow("Sync logs", syncLogs) { syncLogs = it } }
            item {
                OutlinedTextField(
                    value = what, onValueChange = { what = it },
                    label = { Text("What happened (optional)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item { HorizontalDivider(color = Lux.panel) }
            item { Heading("The Report") }
            if (!ready) {
                item { Text("Preparing…", color = Lux.dim, modifier = Modifier.padding(horizontal = 16.dp)) }
            } else {
                items(head + listOf("") + logLines) { line ->
                    Text(line, color = Lux.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp,
                        modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        HorizontalDivider(color = Lux.panel)
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { report()?.let { if (!sendByEmail(context, it)) noMail = true } },
                enabled = ready,
                colors = ButtonDefaults.buttonColors(containerColor = Lux.accent),
                modifier = Modifier.weight(1f),
            ) { Text("Send by E-mail") }
            OutlinedButton(onClick = { report()?.let { copy(context, it) } }, enabled = ready) { Text("Copy", color = Lux.text) }
            OutlinedButton(onClick = { report()?.let { share(context, it) } }, enabled = ready) { Text("Share", color = Lux.text) }
        }
    }
    if (noMail) {
        AlertDialog(
            onDismissRequest = { noMail = false },
            title = { Text("No E-mail App") },
            text = { Text("There is no e-mail app on this phone. Share the report with another app instead?") },
            confirmButton = { TextButton(onClick = { noMail = false; report()?.let { share(context, it) } }) { Text("Share") } },
            dismissButton = { TextButton(onClick = { noMail = false }) { Text("Cancel") } },
        )
    }
}

/** The report as a .txt file in the cache, for the e-mail or share. */
private fun reportFile(context: Context, report: String): Uri {
    val dir = File(context.cacheDir, "reports").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, "LuxTunes problem report.txt")
    file.writeText(report)
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/** E-mail apps only (a mailto: selector). False when there is none. */
private fun sendByEmail(context: Context, report: String): Boolean {
    val uri = reportFile(context, report)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_EMAIL, arrayOf(ProblemReport.ADDRESS))
        putExtra(Intent.EXTRA_SUBJECT, TITLE)
        putExtra(Intent.EXTRA_TEXT, "The problem report from LuxTunes for Android is attached.")
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
    }
    return try {
        context.startActivity(send)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

/** Any app. */
private fun share(context: Context, report: String) {
    val uri = reportFile(context, report)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, TITLE)
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(send, "Share the Report")) }
        .onFailure { Notice.show("No app can take the report.") }
}

private fun copy(context: Context, report: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    // Android's clipboard cannot hold a very long text.
    if (report.length > 500_000 || runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText(TITLE, report)) }.isFailure) {
        Notice.show("The report is too long to copy. Use Send by E-mail or Share.")
    } else {
        Notice.show("Report copied.")
    }
}
