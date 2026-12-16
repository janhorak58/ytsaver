package cz.jan.ytsaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtractUrlTest {

    @Test
    fun findsUrlInsideSharedText() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            MainViewModel.extractUrl("Podívej se na tohle https://youtu.be/dQw4w9WgXcQ?si=abc super"),
        )
    }

    @Test
    fun takesFirstUrlAndAcceptsHttp() {
        assertEquals(
            "http://www.youtube.com/watch?v=a",
            MainViewModel.extractUrl("http://www.youtube.com/watch?v=a\nhttps://example.com"),
        )
    }

    @Test
    fun returnsNullWithoutUrl() {
        assertNull(MainViewModel.extractUrl("jen text bez odkazu"))
        assertNull(MainViewModel.extractUrl(""))
    }
}
