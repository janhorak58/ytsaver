package cz.jan.ytsaver.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdaterTest {

    private fun release(tag: String, assets: String, extra: String = "") =
        """{"tag_name": "$tag", "draft": false, "prerelease": false $extra, "assets": [$assets]}"""

    private val apk =
        """{"name": "ytsaver.apk", "size": 58816286,
            "browser_download_url": "https://github.com/janhorak58/ytsaver/releases/download/v1.2.0/ytsaver.apk"}"""
    private val mapping =
        """{"name": "ytsaver-mapping.txt", "size": 1, "browser_download_url": "https://example.com/m.txt"}"""

    @Test
    fun versionCodeMatchesGradleScheme() {
        assertEquals(10100L, versionCodeOf("v1.1.0"))
        assertEquals(10203L, versionCodeOf("1.2.3"))
        assertEquals(10000L, versionCodeOf("v1.0"))
        assertEquals(21099L, versionCodeOf("v2.10.99"))
        assertNull(versionCodeOf("v1.2.3-beta"))
        assertNull(versionCodeOf("latest"))
    }

    @Test
    fun picksTheApkAsset() {
        val r = parseRelease(release("v1.2.0", "$mapping, $apk"))!!
        assertEquals("1.2.0", r.version)
        assertEquals(10200L, r.versionCode)
        assertEquals(58816286L, r.size)
        assertEquals("https://github.com/janhorak58/ytsaver/releases/download/v1.2.0/ytsaver.apk", r.apkUrl)
    }

    @Test
    fun rejectsUnusableReleases() {
        assertNull(parseRelease(release("v1.2.0", mapping)))
        assertNull(parseRelease(release("nightly", apk)))
        assertNull(parseRelease(release("v1.2.0", apk.replace("https://", "http://"))))
        assertNull(parseRelease("""{"tag_name": "v1.2.0", "prerelease": true, "assets": [$apk]}"""))
    }
}
