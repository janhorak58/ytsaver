package cz.jan.ytsaver.search

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import cz.jan.ytsaver.YtSaverApp
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

data class SearchResult(
    val id: String,
    val title: String,
    val channel: String?,
    val durationSeconds: Long?,
    val thumbnail: String,
    /** yt-dlp's `live_status`, e.g. "is_live" or "is_upcoming"; null when unknown. */
    val liveStatus: String?,
) {
    val url: String get() = YouTubeSearch.watchUrl(id)

    val isLive: Boolean get() = liveStatus == "is_live"
    val isUpcoming: Boolean get() = liveStatus == "is_upcoming"

    /** Running or scheduled live streams never finish downloading, so they can't be picked. */
    val downloadable: Boolean get() = !isLive && !isUpcoming
}

/** A video picked for download from search results or the in-app browser. */
data class DownloadTarget(val url: String, val title: String, val thumbnail: String?)

object YouTubeSearch {
    private const val RESULTS = 25

    /**
     * Runs a flat yt-dlp search; blocking, call off the main thread. Interrupting the calling
     * thread destroys the yt-dlp process and throws InterruptedException.
     */
    fun search(context: Context, query: String): List<SearchResult> {
        YtSaverApp.ensureYtDlp(context)
        val request = YoutubeDLRequest("ytsearch$RESULTS:$query").apply {
            addOption("--flat-playlist")
            addOption("--dump-single-json")
            addOption("--no-warnings")
            addOption("--socket-timeout", "15")
        }
        return parse(YoutubeDL.getInstance().execute(request).out)
    }

    internal fun parse(json: String): List<SearchResult> {
        val entries = JSONObject(json).optJSONArray("entries") ?: return emptyList()
        return (0 until entries.length()).mapNotNull { i ->
            val e = entries.optJSONObject(i) ?: return@mapNotNull null
            val ieKey = e.optString("ie_key")
            if (ieKey.isNotEmpty() && ieKey != "Youtube") return@mapNotNull null // channels, playlists
            val id = e.str("id") ?: return@mapNotNull null
            SearchResult(
                id = id,
                title = e.str("title") ?: id,
                channel = e.str("channel") ?: e.str("uploader"),
                durationSeconds = e.optDouble("duration").takeIf { !it.isNaN() && it > 0 }?.toLong(),
                thumbnail = thumbnail(e) ?: thumbnailUrl(id),
                liveStatus = e.str("live_status"),
            )
        }.distinctBy { it.id } // YouTube's follow-up result pages may repeat videos
    }

    /** The string value of [key], or null when it is missing, JSON null or blank. */
    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    /** The smallest listed thumbnail that is at least 320 px wide, else the largest one. */
    private fun thumbnail(entry: JSONObject): String? {
        val list = entry.optJSONArray("thumbnails")
        if (list != null && list.length() > 0) {
            val thumbs = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                .filter { it.optString("url").startsWith("http") }
            val pick = thumbs.filter { it.optInt("width") >= 320 }.minByOrNull { it.optInt("width") }
                ?: thumbs.maxByOrNull { it.optInt("width") }
            pick?.let { return it.optString("url") }
        }
        return entry.optString("thumbnail").takeIf { it.startsWith("http") }
    }

    fun thumbnailUrl(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"

    /** Video id from a YouTube "/watch?v=…" or "/shorts/…" URL, else null. */
    fun videoId(url: String?): String? {
        // java.net.URI rather than android.net.Uri, so plain JVM unit tests can call this.
        val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        return when (segments.firstOrNull()) {
            "watch" -> uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.startsWith("v=") }
                ?.let { URLDecoder.decode(it.removePrefix("v="), "UTF-8") }
            "shorts" -> segments.getOrNull(1)
            else -> null
        }?.takeIf { it.isNotBlank() }
    }
}
