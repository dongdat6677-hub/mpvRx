package app.gyrolet.mpvrx.repository.subtitle.vietsub

data class Cue(
  val startMs: Long,
  val endMs: Long,
  val text: String,
)

object SubtitleDocument {
  private val timing =
    Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
  private val tags = Regex("""<[^>]*>|\{\\[^}]*\}""")

  /** Reads SRT or WebVTT. Cue numbers, settings and styling tags are dropped. */
  fun parse(content: String): List<Cue> {
    val lines = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val cues = mutableListOf<Cue>()
    var index = 0
    while (index < lines.size) {
      val match = timing.find(lines[index])
      index++
      if (match == null) continue
      val g = match.groupValues

      fun millis(offset: Int): Long =
        (g[offset].toLongOrNull() ?: 0L) * 3_600_000L + g[offset + 1].toLong() * 60_000L +
          g[offset + 2].toLong() * 1_000L + g[offset + 3].padEnd(3, '0').toLong()

      val text = mutableListOf<String>()
      while (index < lines.size && lines[index].isNotBlank() && timing.find(lines[index]) == null) {
        text += tags.replace(lines[index], "").trim()
        index++
      }
      val joined = text.filter(String::isNotBlank).joinToString("\n")
      if (joined.isNotBlank()) cues += Cue(millis(1), millis(5), joined)
    }
    return cues
  }

  fun toSrt(cues: List<Cue>): String =
    cues.withIndex().joinToString("\n\n", postfix = "\n") { (index, cue) ->
      "${index + 1}\n${time(cue.startMs)} --> ${time(cue.endMs)}\n${cue.text}"
    }

  fun toVtt(cues: List<Cue>): String =
    "WEBVTT\n\n" + cues.joinToString("\n\n", postfix = "\n") { cue ->
      "${time(cue.startMs).replace(',', '.')} --> ${time(cue.endMs).replace(',', '.')}\n${cue.text}"
    }

  private fun time(ms: Long): String =
    listOf(ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60)
      .joinToString(":") { it.toString().padStart(2, '0') } + "," + (ms % 1_000).toString().padStart(3, '0')

  /**
   * How usable a downloaded file looks for a video of [durationMs] (0 when unknown):
   * the number of cues, or 0 for a stub or a file that only covers a small part of the video.
   */
  fun score(
    cues: List<Cue>,
    durationMs: Long,
  ): Int {
    if (cues.size < MIN_CUES) return 0
    if (durationMs > 0) {
      val last = cues.maxOf(Cue::endMs)
      if (last < durationMs * 3 / 10 || cues.minOf(Cue::startMs) > durationMs) return 0
      if (last > durationMs * 13 / 10) return 0 // timed for a different, longer video
    }
    return cues.size
  }

  /** Speech recognition repeats one phrase over long non-speech audio; keep at most two in a row. */
  fun collapseRepeats(cues: List<Cue>): List<Cue> {
    val kept = mutableListOf<Cue>()
    for (cue in cues) {
      val size = kept.size
      if (size >= 2 && kept[size - 1].text == cue.text && kept[size - 2].text == cue.text) continue
      kept += cue
    }
    return kept
  }

  private const val MIN_CUES = 20
}
