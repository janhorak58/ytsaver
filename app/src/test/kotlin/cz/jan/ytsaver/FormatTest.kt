package cz.jan.ytsaver

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {

    @Test
    fun formatSeconds_usesMinutesBelowAnHour() {
        assertEquals("0:00", formatSeconds(0))
        assertEquals("0:59", formatSeconds(59))
        assertEquals("10:00", formatSeconds(600))
        assertEquals("59:59", formatSeconds(3599))
    }

    @Test
    fun formatSeconds_addsHoursFromAnHour() {
        assertEquals("1:00:00", formatSeconds(3600))
        assertEquals("1:02:05", formatSeconds(3725))
    }

    @Test
    fun formatSeconds_clampsNegativeToZero() {
        assertEquals("0:00", formatSeconds(-5))
    }

    @Test
    fun formatMillis_truncatesToWholeSeconds() {
        assertEquals("1:01", formatMillis(61_999))
    }

    @Test
    fun formatProgress_showsCzechDecimalAndEta() {
        assertEquals("45,3 % · zbývá 1:23", formatProgress(45.3f, 83))
    }

    @Test
    fun formatProgress_omitsUnknownParts() {
        assertEquals("", formatProgress(-1f, -1))
        assertEquals("100,0 %", formatProgress(100f, 0))
        assertEquals("zbývá 0:05", formatProgress(-1f, 5))
    }
}
