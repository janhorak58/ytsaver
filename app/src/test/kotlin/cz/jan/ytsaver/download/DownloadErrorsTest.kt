package cz.jan.ytsaver.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadErrorsTest {

    @Test
    fun `bare 429 is a block, not a network error that would be retried`() {
        val e = Exception(
            "ERROR: [youtube] 3zS4If20Muk: Unable to download webpage: HTTP Error 429: Too Many Requests",
        )
        assertEquals(FailureCategory.BOT_CHECK, DownloadErrors.classify(e).category)
    }

    @Test
    fun `bot check with 429 warning is a block`() {
        val e = Exception(
            "WARNING: [youtube] x: Unable to download webpage: HTTP Error 429: Too Many Requests\n" +
                "ERROR: [youtube] x: Sign in to confirm you’re not a bot. Use --cookies-from-browser",
        )
        assertEquals(FailureCategory.BOT_CHECK, DownloadErrors.classify(e).category)
    }

    @Test
    fun `plain webpage failure stays a network error`() {
        val e = Exception("ERROR: [youtube] x: Unable to download webpage: <urlopen error timed out>")
        assertEquals(FailureCategory.NETWORK, DownloadErrors.classify(e).category)
    }
}
