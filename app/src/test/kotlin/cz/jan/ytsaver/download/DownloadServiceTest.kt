package cz.jan.ytsaver.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadServiceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun dirWith(vararg files: Pair<String, Int>): File = tmp.newFolder().also { dir ->
        files.forEach { (name, size) -> dir.resolve(name).writeBytes(ByteArray(size)) }
    }

    @Test
    fun findOutput_picksMergedVideoOverStreamsPartsAndThumbnails() {
        val dir = dirWith(
            "media.f137.mp4" to 5000, // unmerged video stream
            "media.f140-1.m4a" to 4000, // unmerged audio stream
            "media.mp4.part" to 6000,
            "media.temp.mp4" to 7000,
            "media.webp" to 8000,
            "media.jpg" to 8000,
            "title.txt" to 10,
            "media.mp4" to 1000,
        )
        assertEquals("media.mp4", DownloadService.findOutput(dir, MediaKind.VIDEO)?.name)
    }

    @Test
    fun findOutput_picksAudioFile() {
        val dir = dirWith("media.m4a" to 1000, "media.webp" to 3000)
        assertEquals("media.m4a", DownloadService.findOutput(dir, MediaKind.AUDIO)?.name)
    }

    @Test
    fun findOutput_rejectsWrongKindAndEmptyFiles() {
        assertNull(DownloadService.findOutput(dirWith("media.m4a" to 1000), MediaKind.VIDEO))
        assertNull(DownloadService.findOutput(dirWith("media.mp4" to 0), MediaKind.VIDEO))
        assertNull(DownloadService.findOutput(tmp.newFolder(), MediaKind.AUDIO))
    }

    @Test
    fun errorMessage_returnsLastErrorLineWithoutPrefix() {
        val e = RuntimeException(
            "[generic] abc: Downloading webpage\nERROR: first\nWARNING: x\nERROR: [generic] abc: Something odd\n",
        )
        assertEquals("[generic] abc: Something odd", DownloadService.errorMessage(e))
    }

    @Test
    fun errorMessage_fallsBackToLastLineThenCauseThenClassName() {
        assertEquals("second", DownloadService.errorMessage(RuntimeException("first\n second \n\n")))
        assertEquals(
            "inner odd thing",
            DownloadService.errorMessage(RuntimeException("", IllegalArgumentException("ERROR: inner odd thing"))),
        )
        assertEquals("IllegalStateException", DownloadService.errorMessage(IllegalStateException()))
    }

    @Test
    fun errorMessage_isCappedAt300Chars() {
        assertEquals(300, DownloadService.errorMessage(RuntimeException("ERROR: " + "x".repeat(500))).length)
    }
}
