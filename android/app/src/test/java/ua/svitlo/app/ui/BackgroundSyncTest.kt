package ua.svitlo.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.CachedSchedule
import ua.svitlo.app.data.Persisted
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.data.withSchedule

class BackgroundSyncTest {
    private val home = Address("a", "Дім", "м. Вишневе", "вул. Південна", "5")
    private val fresh = CachedSchedule(Schedule(updated = "нове"), 200)

    @Test
    fun savesOnlyForAnAddressThatIsStillThere() {
        val data = Persisted(addresses = listOf(home))
        assertEquals(fresh, data.withSchedule(home, fresh).schedules["a"])
        val moved = Persisted(addresses = listOf(home.copy(house = "7")))
        assertSame(moved, moved.withSchedule(home, fresh))
    }

    @Test
    fun screenAdoptsOnlyNewerSchedules() {
        val saved = Persisted(addresses = listOf(home), schedules = mapOf("a" to fresh))
        val stale = CardUi(home, Schedule(updated = "старе"), savedAt = 100, fromCache = true)
        assertEquals(CardUi(home, fresh.schedule, savedAt = 200), adoptNewer(listOf(stale), saved).single())
        val newer = stale.copy(savedAt = 300)
        assertSame(newer, adoptNewer(listOf(newer), saved).single())
        val moved = stale.copy(address = home.copy(house = "7"))
        assertSame(moved, adoptNewer(listOf(moved), saved).single())
    }
}
