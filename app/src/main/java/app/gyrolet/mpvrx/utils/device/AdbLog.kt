package app.gyrolet.mpvrx.utils.device

import android.content.Context
import android.util.Log
import app.gyrolet.mpvrx.ui.player.PlaybackSession
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Keeps a log on disk (shown on the "mpvRx ADB" screen) and copies it to mpv's console.
 * The player only prints warnings and errors by default, so successes are logged as
 * warnings (yellow) and failures as errors (red).
 */
internal object AdbLog {
    private class Entry(val id: Long, val level: String, val line: String)

    private val history = ArrayDeque<Entry>()
    private var nextId = 0L
    @Volatile private var sentId = -1L
    private var file: File? = null
    private var lastLoad = 0L
    private var started = false

    /** Sending runs on its own thread, so the player and the ADB commands never wait on each other. */
    @Synchronized
    fun attach(context: Context) {
        val app = context.applicationContext
        if (file == null) file = File(app.filesDir, "adblog.txt")
        if (started) return
        started = true
        Executors.newSingleThreadScheduledExecutor()
            .scheduleWithFixedDelay({ flush(app) }, 1, 1, TimeUnit.SECONDS)
    }

    fun ok(message: String) = add("warn", "OK  $message")

    fun error(message: String) = add("error", "LOI $message")

    /** Show the recent history again for a new playback. */
    fun replay() {
        sentId = -1L
    }

    fun read(context: Context): String =
        runCatching {
            File(context.filesDir, "adblog.txt").readLines().asReversed().joinToString("\n")
        }.getOrDefault("Chưa có log")

    @Synchronized
    private fun add(level: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$time $message".replace('\n', ' ').take(220)
        Log.println(if (level == "error") Log.ERROR else Log.INFO, "AdbPerf", line)
        history.addLast(Entry(nextId++, level, line))
        if (history.size > 40) history.removeFirst()
        runCatching {
            val f = file ?: return@runCatching
            if (f.length() > 30_000) f.writeText(f.readLines().takeLast(100).joinToString("\n") + "\n")
            f.appendText("$line\n")
        }
    }

    private fun flush(context: Context) {
        runCatching {
            val pending = synchronized(this) { history.filter { it.id > sentId } }
            if (pending.isEmpty() || !PlaybackSession.isInitialized) return
            // mpv returns user-data strings as JSON, i.e. with quotes around them.
            val loaded = PlaybackSession.getPropertyString("user-data/adblog")?.trim('"') == "1"
            if (!loaded) {
                if (System.currentTimeMillis() - lastLoad < 10_000) return
                lastLoad = System.currentTimeMillis()
                val script = File(context.filesDir, "adblog.lua")
                script.writeText(
                    """
                    mp.register_script_message("log", function(level, text)
                        mp.msg[level](text)
                    end)
                    mp.set_property("user-data/adblog", "1")
                    """.trimIndent(),
                )
                PlaybackSession.command("load-script", script.absolutePath)
                return // Send on the next pass, after the script has started.
            }
            pending.forEach {
                PlaybackSession.command("script-message-to", "adblog", "log", it.level, it.line)
                sentId = it.id
            }
        }
    }
}
