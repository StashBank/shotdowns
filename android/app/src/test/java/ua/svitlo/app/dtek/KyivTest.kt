package ua.svitlo.app.dtek

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class KyivTest {
    @Test
    fun fallsBackToOldNameWhenPhoneDoesNotKnowNewOne() {
        assertEquals(ZoneId.of("Europe/Kiev"), firstKnownZone("Europe/Unknown", "Europe/Kiev"))
    }

    @Test
    fun prefersFirstName() {
        assertEquals(ZoneId.of("Europe/Kiev"), firstKnownZone("Europe/Kiev", "Europe/Warsaw"))
    }
}
