package app.gyrolet.mpvrx.repository.subtitle.vietsub

import app.gyrolet.mpvrx.network.awaitResponse
import app.gyrolet.mpvrx.repository.subtitle.OnlineSubtitle
import app.gyrolet.mpvrx.repository.subtitle.SubtitleProvider
import app.gyrolet.mpvrx.repository.subtitlehub.SubtitleCatHtmlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset

/**
 * Searches SubtitleCat, which carries a large JAV and adult catalogue, by product code.
 * Unlike the general search it reads more releases and keeps every language.
 */
class AdultSubtitleFinder(
  private val client: OkHttpClient,
) {
  suspend fun search(
    query: String,
    isCode: Boolean,
  ): List<OnlineSubtitle> =
    withContext(Dispatchers.IO) {
      val html = fetch("$BASE_URL/index.php?search=${URLEncoder.encode(query, "UTF-8")}&show=10000")
        .toString(Charsets.UTF_8)
      val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }
      val listings =
        SubtitleCatHtmlParser
          .parseSearchResults(html)
          .filter { listing ->
            if (isCode) {
              AdultVideoCode.matches(query, listing.title)
            } else {
              words.isNotEmpty() && words.all { it in listing.title.lowercase() }
            }
          }.sortedByDescending { it.downloads }
          .take(MAX_RELEASES)

      val limit = Semaphore(4)
      coroutineScope {
        listings
          .map { listing ->
            async {
              limit.withPermit {
                try {
                  val detailsUrl = URL(URL(BASE_URL), listing.path).toString()
                  SubtitleCatHtmlParser.parseDownloadLinks(fetch(detailsUrl).toString(Charsets.UTF_8)).map { link ->
                    val url = URL(URL(BASE_URL), link.path).toString()
                    OnlineSubtitle(
                      provider = SubtitleProvider.MPVRX_SUBTITLE_HUB,
                      id = "adult:${listing.path}:${link.languageCode}",
                      url = url,
                      fileName = link.fileName,
                      release = listing.title,
                      displayName = link.fileName ?: listing.title,
                      displayLanguage = link.languageLabel ?: link.languageCode,
                      language = link.languageCode.lowercase(),
                      source = "SubtitleCat",
                      format = "srt",
                      downloadCount = listing.downloads,
                      metadata = mapOf("detailsUrl" to detailsUrl),
                    )
                  }
                } catch (cancellation: CancellationException) {
                  throw cancellation
                } catch (_: Exception) {
                  emptyList()
                }
              }
            }
          }.awaitAll()
          .flatten()
          .distinctBy { it.url.lowercase() }
      }
    }

  /** Downloads one result as cues; an unreadable or missing file gives an empty list. */
  suspend fun download(subtitle: OnlineSubtitle): List<Cue> =
    withContext(Dispatchers.IO) {
      try {
        SubtitleDocument.parse(decode(fetch(subtitle.url), subtitle.language.orEmpty()))
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (_: Exception) {
        emptyList()
      }
    }

  private fun decode(
    bytes: ByteArray,
    language: String,
  ): String {
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, Charsets.UTF_16)
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, Charsets.UTF_16)
    val utf8 = String(bytes, Charsets.UTF_8)
    if (utf8.count { it == '\uFFFD' } < 10) return utf8
    val legacy =
      when {
        language.startsWith("zh") -> "GB18030"
        language.startsWith("ja") -> "Shift_JIS"
        language.startsWith("ko") -> "EUC-KR"
        else -> "windows-1252"
      }
    return String(bytes, Charset.forName(legacy))
  }

  private suspend fun fetch(url: String): ByteArray {
    val request =
      Request
        .Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", "$BASE_URL/")
        .build()
    return client.newCall(request).awaitResponse().use { response ->
      check(response.isSuccessful) { "HTTP ${response.code} for $url" }
      response.body.bytes()
    }
  }

  companion object {
    private const val BASE_URL = "https://www.subtitlecat.com"
    private const val MAX_RELEASES = 12
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14; mpvRx) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36"

    /** Source languages in the order worth translating from. */
    private val SOURCE_ORDER = listOf("zh", "en", "ja", "ko", "th", "id")

    fun isVietnamese(subtitle: OnlineSubtitle): Boolean = subtitle.language?.startsWith("vi") == true

    /** Other-language candidates, at most two per language, best sources first. */
    fun translationCandidates(results: List<OnlineSubtitle>): List<OnlineSubtitle> =
      results
        .filterNot(::isVietnamese)
        .groupBy { it.language.orEmpty().substringBefore('-') }
        .entries
        .sortedBy { (language, _) -> SOURCE_ORDER.indexOf(language).let { if (it < 0) SOURCE_ORDER.size else it } }
        .flatMap { (_, group) -> group.sortedByDescending { it.downloadCount ?: 0 }.take(2) }
        .take(6)
  }
}
