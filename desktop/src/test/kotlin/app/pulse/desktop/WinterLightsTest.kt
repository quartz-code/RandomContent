package app.pulse.desktop

import com.metrolist.music.ui.player.isFestive
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WinterLightsTest {
    @Test
    fun seasonCrossesTheYearBoundary() {
        assertFalse(LocalDate.of(2026, 11, 30).isFestive())
        assertTrue(LocalDate.of(2026, 12, 1).isFestive())
        assertTrue(LocalDate.of(2027, 1, 14).isFestive())
        assertFalse(LocalDate.of(2027, 1, 15).isFestive())
    }
}
