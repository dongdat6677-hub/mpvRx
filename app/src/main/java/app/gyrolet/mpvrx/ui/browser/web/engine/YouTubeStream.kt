package app.gyrolet.mpvrx.ui.browser.web.engine

import android.net.Uri

private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

fun youTubeStreamOf(pageUrl: String, pageTitle: String): DetectedMediaStream? {
    val uri = Uri.parse(pageUrl)
    if (uri.scheme !in setOf("http", "https")) return null
    val host = uri.host?.lowercase() ?: return null
    val path = uri.pathSegments

    val id = when {
        host == "youtu.be" -> path.firstOrNull()
        host == "youtube.com" || host.endsWith(".youtube.com") ->
            when (path.firstOrNull()) {
                "watch" -> uri.getQueryParameter("v")
                "shorts", "live", "embed" -> path.getOrNull(1)
                else -> null
            }
        else -> null
    }?.takeIf { VIDEO_ID.matches(it) } ?: return null

    return DetectedMediaStream(
        url = "https://www.youtube.com/watch?v=$id",
        type = "YOUTUBE",
        pageUrl = pageUrl,
        pageTitle = pageTitle.removeSuffix(" - YouTube"),
    )
}
