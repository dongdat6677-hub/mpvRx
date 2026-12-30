package app.gyrolet.mpvrx.repository.subtitle.vietsub

import app.gyrolet.mpvrx.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Google's keyless translation endpoint, the same service subtitle sites use for their
 * "Translate" button. It needs no API key and does not refuse adult dialogue.
 */
class GoogleLineEngine(
  private val client: OkHttpClient,
  private val targetLanguage: String = "vi",
) : LineEngine {
  override suspend fun translate(lines: List<String>): List<String>? =
    try {
      val request =
        Request
          .Builder()
          .url("https://translate.googleapis.com/translate_a/single")
          .post(
            FormBody
              .Builder()
              .add("client", "gtx")
              .add("sl", "auto")
              .add("tl", targetLanguage)
              .add("dt", "t")
              .add("q", lines.joinToString("\n"))
              .build(),
          ).build()
      client.newCall(request).awaitResponse().use { response ->
        if (!response.isSuccessful) return null
        val sentences = Json.parseToJsonElement(response.body.string()).jsonArray[0].jsonArray
        val text = sentences.joinToString("") { it.jsonArray[0].jsonPrimitive.content }.trim()
        if (lines.size == 1) listOf(text.replace('\n', ' ')) else text.split('\n').map(String::trim)
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (_: Exception) {
      null
    }
}
