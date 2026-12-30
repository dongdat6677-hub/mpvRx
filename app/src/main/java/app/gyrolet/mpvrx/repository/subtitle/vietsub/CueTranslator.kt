package app.gyrolet.mpvrx.repository.subtitle.vietsub

import kotlinx.coroutines.delay

/** Translates a block of lines; the answer must have one line per input line, or null on failure. */
fun interface LineEngine {
  suspend fun translate(lines: List<String>): List<String>?
}

data class TranslationReport(
  val cues: List<Cue>,
  val untranslated: Int,
)

/**
 * Translates subtitle text only; timestamps never leave the device, so no cue can be lost.
 * A block that comes back incomplete is split in half and retried down to single lines.
 */
object CueTranslator {
  suspend fun translate(
    cues: List<Cue>,
    engine: LineEngine,
    fallback: LineEngine? = null,
    batchLines: Int = 40,
    batchChars: Int = 3_000,
    retryDelayMs: Long = 1_500,
    translated: MutableMap<String, String> = HashMap(), // lines already done, for resuming
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
  ): TranslationReport {
    fun flat(text: String) = text.replace(Regex("\\s+"), " ").trim()

    val unique = cues.map { flat(it.text) }.distinct()

    suspend fun run(
      lines: List<String>,
      with: LineEngine,
    ) {
      var answer: List<String>? = null
      for (attempt in 0 until 3) {
        answer = with.translate(lines)
        if (answer != null) break
        delay(retryDelayMs * (attempt + 1))
      }
      if (answer != null && answer.size == lines.size && answer.none(String::isBlank)) {
        lines.indices.forEach { translated[lines[it]] = answer[it].trim() }
      } else if (lines.size > 1 && answer != null) {
        run(lines.subList(0, lines.size / 2), with)
        run(lines.subList(lines.size / 2, lines.size), with)
      }
    }

    val batches = mutableListOf<MutableList<String>>()
    var chars = 0
    for (line in unique.filterNot(translated::containsKey)) {
      if (batches.isEmpty() || batches.last().size >= batchLines || chars + line.length > batchChars) {
        batches += mutableListOf<String>()
        chars = 0
      }
      batches.last() += line
      chars += line.length
    }

    var done = unique.count(translated::containsKey)
    var failedInARow = 0
    for (batch in batches) {
      // An engine that is down would otherwise cost minutes of retries for every batch.
      if (failedInARow < 3) {
        run(batch, engine)
        // Judged before the fallback, which would otherwise hide that the main engine is down.
        failedInARow = if (batch.none(translated::containsKey)) failedInARow + 1 else 0
      }
      val missing = batch.filterNot(translated::containsKey)
      if (missing.isNotEmpty() && fallback != null) run(missing, fallback)
      done += batch.size
      onProgress(done, unique.size)
    }

    return TranslationReport(
      cues = cues.map { it.copy(text = translated[flat(it.text)] ?: it.text) },
      untranslated = cues.count { flat(it.text) !in translated },
    )
  }
}
