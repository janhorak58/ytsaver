package cz.jan.ytsaver.download

import java.net.URI
import java.net.URISyntaxException

/** Decides whether a link is a single video that the app can download as one file. */
object VideoUrl {
    private val YOUTUBE_HOSTS = setOf("youtube.com", "m.youtube.com", "music.youtube.com", "youtube-nocookie.com")
    private val VIDEO_PATH_PREFIXES = listOf("/shorts/", "/live/", "/embed/", "/v/")

    const val COLLECTION_MESSAGE = "Odkaz vede na playlist, album nebo kanál – otevři konkrétní video"

    /**
     * Null for a link to one video, otherwise a Czech reason. yt-dlp's --no-playlist only
     * applies when the URL also names a video, so YouTube playlist, album and channel links
     * would download every entry. Other sites are passed through (capped by --playlist-items 1).
     */
    fun rejectReason(url: String): String? {
        val uri = try {
            URI(url.trim())
        } catch (_: URISyntaxException) {
            return "Odkaz není platný"
        }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return "Odkaz není platný"
        val path = uri.path.orEmpty()
        if (host == "youtu.be") return if (path.trim('/').isNotEmpty()) null else COLLECTION_MESSAGE
        if (host !in YOUTUBE_HOSTS) return null
        val hasVideoId = uri.rawQuery.orEmpty().split('&').any { it.startsWith("v=") && it.length > 2 }
        if (path == "/watch" && hasVideoId) return null
        if (VIDEO_PATH_PREFIXES.any { path.startsWith(it) && path.length > it.length }) return null
        return COLLECTION_MESSAGE
    }
}
