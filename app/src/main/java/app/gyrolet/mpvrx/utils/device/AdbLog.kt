package app.gyrolet.mpvrx.utils.device

import android.content.Context
import android.util.Log
import app.gyrolet.mpvrx.ui.player.PlaybackSession
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shows messages in mpv's console. The player only prints warnings and errors by default,
 * so successes are logged as warnings (yellow) and failures as errors (red).
 * Call every method from the same single thread.
 */
internal object AdbLog {
    private val history = ArrayDeque<Pair<String, String>>()
    private var sent = 0

    fun ok(message: String) = add("warn", "OK  $message")

    fun error(message: String) = add("error", "LOI $message")

    /** Show the recent history again for a new playback. */
    fun replay() {
        sent = 0
    }

    private fun add(level: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$time $message".replace('\n', ' ').take(220)
        Log.println(if (level == "error") Log.ERROR else Log.INFO, "AdbPerf", line)
        history.addLast(level to line)
        if (history.size > 40) {
            history.removeFirst()
            if (sent > 0) sent--
        }
    }

    fun flush(context: Context) {
        if (sent >= history.size) return
        runCatching {
            if (!PlaybackSession.isInitialized) return
            if (PlaybackSession.getPropertyString("user-data/adblog") != "1") {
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
            while (sent < history.size) {
                val (level, line) = history[sent]
                PlaybackSession.command("script-message-to", "adblog", "log", level, line)
                sent++
            }
        }
    }
}
