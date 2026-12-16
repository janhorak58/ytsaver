package cz.jan.ytsaver.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeSearchTest {

    /** Shaped like `yt-dlp ytsearchN:… --flat-playlist --dump-single-json` output. */
    private val json = """
        {
          "_type": "playlist",
          "entries": [
            {
              "ie_key": "Youtube", "id": "vid1", "title": "První", "channel": "Kanál",
              "duration": 213.0, "live_status": "not_live",
              "thumbnails": [
                {"url": "https://i.ytimg.com/vi/vid1/default.jpg", "width": 168},
                {"url": "https://i.ytimg.com/vi/vid1/hq720.jpg", "width": 720},
                {"url": "https://i.ytimg.com/vi/vid1/mq.jpg", "width": 336}
              ]
            },
            {"ie_key": "YoutubeTab", "id": "UCchannel", "title": "A channel"},
            {"ie_key": "Youtube", "title": "No id"},
            {
              "ie_key": "Youtube", "id": "live1", "title": null, "channel": null, "uploader": "Uploader",
              "duration": null, "live_status": "is_live",
              "thumbnails": [
                {"url": "https://i.ytimg.com/vi/live1/a.jpg", "width": 120},
                {"url": "https://i.ytimg.com/vi/live1/b.jpg", "width": 246}
              ]
            },
            {"id": "plain", "thumbnail": "https://i.ytimg.com/vi/plain/x.jpg"},
            {"ie_key": "Youtube", "id": "vid1", "title": "Duplicate"},
            {"ie_key": "Youtube", "id": "bare", "duration": 0}
          ]
        }
    """.trimIndent()

    private val results = YouTubeSearch.parse(json).associateBy { it.id }

    @Test
    fun keepsVideosOnly_skipsMissingIds_andDropsDuplicates() {
        assertEquals(listOf("vid1", "live1", "plain", "bare"), YouTubeSearch.parse(json).map { it.id })
        assertEquals("První", results.getValue("vid1").title)
    }

    @Test
    fun readsFields() {
        val r = results.getValue("vid1")
        assertEquals("Kanál", r.channel)
        assertEquals(213L, r.durationSeconds)
        assertEquals("not_live", r.liveStatus)
        assertEquals(true, r.downloadable)
    }

    @Test
    fun jsonNullsFallBack() {
        val r = results.getValue("live1")
        assertEquals("live1", r.title)
        assertEquals("Uploader", r.channel)
        assertNull(r.durationSeconds)
        assertEquals(true, r.isLive)
        assertEquals(false, r.downloadable)
        val bare = results.getValue("bare")
        assertNull(bare.channel)
        assertNull(bare.durationSeconds)
        assertNull(bare.liveStatus)
    }

    @Test
    fun thumbnail_prefersSmallestAtLeast320Wide() {
        assertEquals("https://i.ytimg.com/vi/vid1/mq.jpg", results.getValue("vid1").thumbnail)
    }

    @Test
    fun thumbnail_fallsBackToLargest_thenThumbnailField_thenMqDefault() {
        assertEquals("https://i.ytimg.com/vi/live1/b.jpg", results.getValue("live1").thumbnail)
        assertEquals("https://i.ytimg.com/vi/plain/x.jpg", results.getValue("plain").thumbnail)
        assertEquals("https://i.ytimg.com/vi/bare/mqdefault.jpg", results.getValue("bare").thumbnail)
    }

    @Test
    fun parse_withoutEntries_isEmpty() {
        assertEquals(emptyList<SearchResult>(), YouTubeSearch.parse("{}"))
    }

    @Test
    fun videoId_readsWatchAndShortsUrls() {
        assertEquals("abc123", YouTubeSearch.videoId("https://m.youtube.com/watch?v=abc123&t=10"))
        assertEquals("abc123", YouTubeSearch.videoId("https://www.youtube.com/watch?t=10&v=abc123"))
        assertEquals("xyz789", YouTubeSearch.videoId("https://www.youtube.com/shorts/xyz789"))
    }

    @Test
    fun videoId_rejectsOtherUrls() {
        assertNull(YouTubeSearch.videoId("https://youtube.com/watch?v="))
        assertNull(YouTubeSearch.videoId("https://www.youtube.com/"))
        assertNull(YouTubeSearch.videoId("https://www.youtube.com/@channel"))
        assertNull(YouTubeSearch.videoId("https://notyoutube.com/watch?v=abc"))
        assertNull(YouTubeSearch.videoId(null))
        assertNull(YouTubeSearch.videoId("not a url"))
    }

    @Test
    fun watchUrl_roundTripsThroughVideoId() {
        assertEquals("abc123", YouTubeSearch.videoId(YouTubeSearch.watchUrl("abc123")))
    }
}
