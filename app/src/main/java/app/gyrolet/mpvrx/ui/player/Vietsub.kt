// Fork-only file: everything for automatic Vietnamese subtitles lives here, so upstream
// refactors only have to keep the few one-line hooks that call into it.
package app.gyrolet.mpvrx.ui.player

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gyrolet.mpvrx.R
import app.gyrolet.mpvrx.repository.ai.Tiny
import app.gyrolet.mpvrx.repository.ai.asrLanguage
import app.gyrolet.mpvrx.repository.ai.asrModel
import app.gyrolet.mpvrx.repository.subtitle.OnlineSubtitle
import app.gyrolet.mpvrx.repository.subtitle.vietsub.AdultSubtitleFinder
import app.gyrolet.mpvrx.repository.subtitle.vietsub.AdultVideoCode
import app.gyrolet.mpvrx.repository.subtitle.vietsub.Cue
import app.gyrolet.mpvrx.repository.subtitle.vietsub.CueTranslator
import app.gyrolet.mpvrx.repository.subtitle.vietsub.GoogleLineEngine
import app.gyrolet.mpvrx.repository.subtitle.vietsub.SubtitleDocument
import app.gyrolet.mpvrx.ui.icons.Icons
import app.gyrolet.mpvrx.ui.player.controls.components.sheets.PlaybackActionRow
import app.gyrolet.mpvrx.utils.logging.Log
import app.gyrolet.mpvrx.utils.media.MediaInfoParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

/** The audio the player is using, as TinyASR needs it. */
internal data class VietsubAudio(
  val source: Uri,
  val ordinal: Int,
  val trackCount: Int,
)

/** What the player lends to [Vietsub]; implemented by a few lambdas in PlayerViewModel. */
internal class VietsubHost(
  val context: Context,
  val title: () -> String,
  val mediaHint: () -> String?,
  val audio: () -> VietsubAudio?,
  val durationMs: () -> Long,
  val generation: () -> Long,
  val save: (videoUri: Uri, fileName: String, content: String) -> Uri?,
  val attach: (Uri) -> Unit,
  val toast: (String) -> Unit,
)

internal data class VietsubState(
  val running: Boolean = false,
  val progress: Float = 0f,
  val message: String = "",
)

internal class Vietsub(
  private val scope: CoroutineScope,
  private val host: VietsubHost,
) : KoinComponent {
  private val http: OkHttpClient by inject()
  private var job: Job? = null
  private val mutableState = MutableStateFlow(VietsubState())
  val state = mutableState.asStateFlow()

  private fun text(
    id: Int,
    vararg args: Any,
  ) = host.context.getString(id, *args)

  private fun status(
    progress: Float,
    message: String,
  ) {
    mutableState.value = VietsubState(true, progress, message)
  }

  /** The product code of the current video, or of [query] when the user typed one. */
  fun adultCode(query: String = ""): String? =
    AdultVideoCode.find(query.ifBlank { host.title() })
      ?: host
        .mediaHint()
        ?.takeIf { query.isBlank() }
        ?.let { AdultVideoCode.find(Uri.decode(it.substringBefore('?')).substringAfterLast('/')) }

  /** Online results for a product code, Vietnamese first. */
  suspend fun searchByCode(code: String): List<OnlineSubtitle> =
    AdultSubtitleFinder(http)
      .search(code, isCode = true)
      .sortedWith(
        compareByDescending<OnlineSubtitle> { AdultSubtitleFinder.isVietnamese(it) }
          .thenByDescending { it.downloadCount ?: 0 },
      )

  /**
   * One tap: a Vietnamese subtitle from the web, else a good subtitle in another language
   * translated in full, else one made from the video's own audio. Tapping again cancels.
   */
  fun toggle() {
    if (job?.isActive == true) {
      job?.cancel()
      host.toast(text(R.string.vietsub_cancelled))
      return
    }
    val media = host.mediaHint()?.takeIf { it.isNotBlank() }
    if (media == null) {
      host.toast(text(R.string.vietsub_no_video))
      return
    }
    val videoUri = if (media.startsWith("/")) Uri.fromFile(File(media)) else Uri.parse(media)
    val title = host.title()
    val code = adultCode()
    val generation = host.generation()
    val audio = host.audio()
    val durationMs = host.durationMs()

    status(0f, "")
    job =
      scope.launch(Dispatchers.IO) {
        val finder = AdultSubtitleFinder(http)
        val translator = GoogleLineEngine(http)

        suspend fun deliver(
          cues: List<Cue>,
          message: Int,
        ) {
          val base = (code ?: title.substringBeforeLast('.')).replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(120)
          val saved =
            host.save(videoUri, "${base.ifBlank { "video" }}.vi.srt", SubtitleDocument.toSrt(cues))
              ?: error("Could not save the subtitle")
          withContext(Dispatchers.Main) {
            // Another video may have started while this one was being prepared.
            if (generation == host.generation()) host.attach(saved)
            host.toast(text(message))
          }
        }

        suspend fun translate(cues: List<Cue>): List<Cue>? {
          val report =
            CueTranslator.translate(cues, translator) { done, total ->
              status(done.toFloat() / total, text(R.string.vietsub_translating, done, total))
            }
          return report.cues.takeIf { report.untranslated <= cues.size / 10 }
        }

        try {
          val query = code ?: MediaInfoParser.parse(title).title.ifBlank { title.substringBeforeLast('.') }
          status(0.05f, text(R.string.vietsub_searching, query))
          val results =
            try {
              finder.search(query, isCode = code != null)
            } catch (cancellation: CancellationException) {
              throw cancellation
            } catch (error: Exception) {
              Log.w(TAG, "Subtitle search failed", error)
              emptyList()
            }

          status(0.3f, text(R.string.vietsub_downloading))
          val vietnamese =
            results
              .filter(AdultSubtitleFinder::isVietnamese)
              .sortedByDescending { it.downloadCount ?: 0 }
              .take(6)
              .firstNotNullOfOrNull { candidate ->
                finder.download(candidate).takeIf { SubtitleDocument.score(it, durationMs) > 0 }
              }
          if (vietnamese != null) {
            deliver(vietnamese, R.string.vietsub_found)
            return@launch
          }

          val foreign =
            AdultSubtitleFinder
              .translationCandidates(results)
              .map { finder.download(it) }
              .filter { SubtitleDocument.score(it, durationMs) > 0 }
              .maxByOrNull { SubtitleDocument.score(it, durationMs) }
          val translated = foreign?.let { translate(it) }
          if (translated != null) {
            deliver(translated, R.string.vietsub_translated)
            return@launch
          }

          val speech = recognise(audio, spoken = if (code != null) "ja" else asrLanguage(host.context), generation)
          val result = translate(speech) ?: error(text(R.string.vietsub_translate_failed))
          deliver(result, R.string.vietsub_generated)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.e(TAG, "Automatic Vietnamese subtitle failed", error)
          withContext(Dispatchers.Main) { host.toast(text(R.string.vietsub_failed, error.message.orEmpty())) }
        } catch (error: LinkageError) {
          Log.e(TAG, "TinyASR is unavailable", error)
          withContext(Dispatchers.Main) { host.toast(text(R.string.vietsub_no_tinyasr)) }
        } finally {
          mutableState.value = VietsubState()
        }
      }
  }

  /** On-device speech recognition with upstream's TinyASR; it reads local files only. */
  private suspend fun recognise(
    audio: VietsubAudio?,
    spoken: String,
    generation: Long,
  ): List<Cue> {
    check(Tiny.available) { text(R.string.vietsub_no_tinyasr) }
    check(audio != null && audio.source.scheme in listOf(null, "file", "content")) { text(R.string.vietsub_local_only) }
    val model = asrModel(host.context, spoken)
    check(model.isFile && File(model.parentFile, "silero_vad.onnx").isFile) { text(R.string.vietsub_need_pack, spoken) }
    status(0f, text(R.string.vietsub_generating))
    val srt =
      Tiny.generate(host.context, audio.source, model, false, spoken, audio.ordinal, audio.trackCount) { seconds ->
        check(generation == host.generation()) { "Video changed" }
        status(0f, text(R.string.vietsub_recognising, seconds))
      }
    return SubtitleDocument.collapseRepeats(SubtitleDocument.parse(srt))
  }

  private companion object {
    const val TAG = "Vietsub"
  }
}

/** The button and its progress, shown at the top of the subtitle sheet. */
@Composable
internal fun VietsubRow(vietsub: Vietsub) {
  val state by vietsub.state.collectAsState()
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    PlaybackActionRow(
      Icons.RoundedFilled.Translate,
      stringResource(if (state.running) R.string.vietsub_cancel else R.string.vietsub_action),
      vietsub::toggle,
      highlighted = true,
    )
    if (state.running) {
      Text(state.message, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
      if (state.progress > 0f) {
        LinearProgressIndicator(progress = { state.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
      } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }
    }
  }
}
