package io.github.metricambient.luxtunes.data

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.metricambient.luxtunes.BuildConfigInfo
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The app's own logs, kept in its private storage and never sent by themselves (Report a
 * Problem shows them, cleaned, and sends them only when asked):
 *
 *  - the app log: one line per notable event, with its time and level, in two files of
 *    1 MB that take turns (logs/app.log, then logs/app.1.log);
 *  - the crash log: each crash's stack trace, with the app's version, the Android version,
 *    and the device model (logs/crash.log, the newest 256 KB);
 *  - sync logs: one file per sync, the newest [SYNC_LOGS] kept (logs/sync-*.log).
 *
 * Each line also goes to Android's log. Writing happens on a thread of its own.
 */
object AppLog {
    private const val APP_LIMIT = 1_000_000L
    private const val CRASH_LIMIT = 256 * 1024
    private const val SYNC_LOGS = 5

    @Volatile private var dir: File? = null
    @Volatile private var version = ""
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "AppLog").apply { isDaemon = true } }
    private val stamp = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US) }

    fun attach(context: Context) {
        val d = File(context.filesDir, "logs").apply { mkdirs() }
        dir = d
        version = BuildConfigInfo.versionName(context)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { crashed(thread, error) }
            before?.uncaughtException(thread, error)
        }
        i("LuxTunes", "started: version $version, ${device()}")
    }

    /** The app's version, the Android version, and the device model. */
    fun device(): String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"

    val appVersion: String get() = version

    fun d(tag: String, message: String) = add('D', tag, message, null)
    fun i(tag: String, message: String) = add('I', tag, message, null)
    fun w(tag: String, message: String, error: Throwable? = null) = add('W', tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = add('E', tag, message, error)

    private fun add(level: Char, tag: String, message: String, error: Throwable?) {
        when (level) {
            'D' -> Log.d(tag, message, error)
            'I' -> Log.i(tag, message, error)
            'W' -> Log.w(tag, message, error)
            else -> Log.e(tag, message, error)
        }
        val line = "${now()} $level $tag: $message" + (error?.let { "\n" + trace(it) } ?: "") + "\n"
        val d = dir ?: return
        val sync = Sync.current()
        writer.execute {
            runCatching {
                val file = File(d, "app.log")
                if (file.length() > APP_LIMIT) file.renameTo(File(d, "app.1.log"))
                file.appendText(line)
            }
            sync?.let { runCatching { it.appendText(line) } }
        }
    }

    private fun now(): String = stamp.get()!!.format(Date())

    private fun trace(error: Throwable): String = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString().trimEnd()

    /** Written at once, on the crashing thread: the app is about to stop. */
    private fun crashed(thread: Thread, error: Throwable) {
        val d = dir ?: return
        val file = File(d, "crash.log")
        val entry = "---- ${now()} crash on thread \"${thread.name}\"\n" +
            "LuxTunes $version, ${device()}\n" + trace(error) + "\n\n"
        val old = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
        file.writeText((old + entry).takeLast(CRASH_LIMIT))
        runCatching { File(d, "app.log").appendText("${now()} E Crash: ${error.javaClass.name}: ${error.message}\n") }
    }

    // ---- Reading, for Report a Problem -----------------------------------------------------

    /** Lets what is waiting be written before the files are read. */
    fun flush() {
        runCatching { writer.submit {}.get(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    fun appLog(): String {
        val d = dir ?: return ""
        return listOf("app.1.log", "app.log").map { File(d, it) }.filter { it.isFile }
            .joinToString("") { runCatching { it.readText() }.getOrDefault("") }
    }

    fun crashLog(): String = dir?.let { File(it, "crash.log") }?.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()

    /** Sync logs, oldest first. */
    fun syncLogs(): List<File> =
        dir?.listFiles { f -> f.name.startsWith("sync-") && f.name.endsWith(".log") }?.sortedBy { it.name }.orEmpty()

    // ---- Sync logs -------------------------------------------------------------------------

    /**
     * One file per sync. A Wi-Fi sync opens its own with [begin] and closes it with [end];
     * while one is open, every app log line goes into it too. A new library.db or an emptied
     * changes.json found without one (a sync by cable) opens one with [noteSync], which the
     * library refresh closes with [endUpdate].
     */
    object Sync {
        private var file: File? = null
        private var lazy = false

        @Synchronized
        fun begin(title: String) {
            close("")
            open(title, lazyOne = false)
        }

        @Synchronized
        fun end(result: String) {
            if (file != null && !lazy) close(result)
        }

        /** Something a sync did, seen by the library: into the open sync log, or a new one. */
        fun noteSync(message: String) {
            synchronized(this) { if (file == null) open("Library from LuxTunes", lazyOne = true) }
            i("Sync", message)
        }

        @Synchronized
        fun endUpdate() {
            if (file != null && lazy) close("")
        }

        /** The open sync log, if any (each line goes into the one open when it was logged). */
        @Synchronized
        internal fun current(): File? = file

        private fun open(title: String, lazyOne: Boolean) {
            val d = dir ?: return
            val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val f = File(d, "sync-$name.log")
            runCatching { f.writeText("${now()} $title\nLuxTunes $version, ${device()}\n") }
            file = f
            lazy = lazyOne
            syncLogs().dropLast(SYNC_LOGS).forEach { it.delete() }
        }

        private fun close(result: String) {
            val f = file ?: return
            // After the lines still waiting to be written.
            writer.execute {
                runCatching { f.appendText("${now()} ended${if (result.isNotBlank()) ": $result" else ""}\n") }
            }
            file = null
            lazy = false
        }
    }
}
