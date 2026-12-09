package io.github.metricambient.luxtunes.data

import android.content.Context
import android.provider.Settings
import io.github.metricambient.luxtunes.LuxTunesApp
import io.github.metricambient.luxtunes.remote.TvRemote
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Report a Problem: the logs asked for, with personal details taken out ([ReportCleaner]),
 * as one text the person sees in full before sending it.
 */
object ProblemReport {
    const val ADDRESS = "metric-ambient@mailbox.org"

    /** Other details to take out (the TV adds the paired computer and the phones it knows). */
    @Volatile var extraWords: () -> Map<String, String> = { emptyMap() }

    /** The logs asked for, cleaned (slow: off the main thread). */
    fun logs(context: Context, appLog: Boolean, crashLog: Boolean, syncLogs: Boolean): String {
        AppLog.flush()
        val cleaner = cleaner(context)
        val sb = StringBuilder()
        if (appLog) section(sb, "App log", cleaner.clean(AppLog.appLog()))
        if (crashLog) section(sb, "Crash log", cleaner.clean(AppLog.crashLog()))
        if (syncLogs) {
            val logs = AppLog.syncLogs()
            if (logs.isEmpty()) section(sb, "Sync logs", "")
            for (f in logs) section(sb, "Sync log ${f.name.removePrefix("sync-").removeSuffix(".log")}",
                cleaner.clean(runCatching { f.readText() }.getOrDefault("")))
        }
        return sb.toString()
    }

    /** The whole report: a heading, the app's version and the device, what happened, and the logs. */
    fun compose(title: String, what: String, logs: String): String {
        val sb = StringBuilder()
        sb.append(title).append('\n')
        sb.append("Made ").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append('\n')
        sb.append("LuxTunes ").append(AppLog.appVersion).append(", ").append(AppLog.device()).append("\n\n")
        if (what.isNotBlank()) sb.append("What happened:\n").append(what.trim()).append("\n\n")
        sb.append(logs)
        return sb.toString()
    }

    /** The app log and crash log alone, cleaned (what the TV sends to the computer). */
    fun tvLog(context: Context): String {
        AppLog.flush()
        val cleaner = cleaner(context)
        return "LuxTunes for TV ${AppLog.appVersion}, ${AppLog.device()}\n\n" +
            "== Crash log ==\n" + cleaner.clean(AppLog.crashLog()).ifBlank { "(none)\n" } + "\n" +
            "== App log ==\n" + cleaner.clean(AppLog.appLog())
    }

    private fun section(sb: StringBuilder, name: String, text: String) {
        sb.append("== ").append(name).append(" ==\n")
        sb.append(text.ifBlank { "(none)\n" })
        if (!text.endsWith("\n")) sb.append('\n')
        sb.append('\n')
    }

    private fun cleaner(context: Context): ReportCleaner {
        val app = context.applicationContext as LuxTunesApp
        val repo = app.repository
        val state = repo.state.value
        val names = HashSet<String>()
        fun addTrack(t: Track) {
            names += t.name
            names += t.artist
            names += t.albumArtist
            names += t.album
            t.raw["composer"]?.toString()?.let { names += it }
            t.raw["show"]?.toString()?.let { names += it }
            t.artists.forEach { names += it }
            t.featured.forEach { names += it }
        }
        state.allTracks.forEach(::addTrack)
        state.playlists.forEach { names += it.name }
        state.folders.forEach { names += it.name }
        repo.source?.let { src ->
            src.items.value.forEach(::addTrack)
            src.playlists.value.forEach { names += it.name }
            src.folders.value.forEach { names += it.name }
        }
        Podcasts.feeds.value.forEach { names += it.title; names += it.author }
        val words = HashMap<String, String>()
        state.libraryName.takeIf { it.isNotBlank() }?.let { words[it] = "<library>" }
        WifiSync.setup.value.computers.forEach { words[it.computer.name] = "<computer>" }
        TvRemote.known.value.forEach { words[it.name] = "<device>" }
        runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.let { words[it] = "<device>" }
        runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.let { words[it] = "<device>" }
        runCatching { words += extraWords() }
        // Names that are also everyday words in logs ("Music", "Podcasts") stay readable.
        names.removeAll { it.isBlank() || it.trim().lowercase() in KEEP }
        return ReportCleaner(names, words, state.folder?.path)
    }

    private val KEEP = setOf("music", "podcasts", "podcast", "movies", "tv shows", "audiobooks", "luxtunes",
        "unknown artist", "unknown album", "various artists", "library", "playlists")
}
