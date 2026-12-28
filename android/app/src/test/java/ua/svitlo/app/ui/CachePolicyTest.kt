package ua.svitlo.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.Schedule

class CachePolicyTest {
    private val now = 1_800_000_000_000L
    private val address = Address("a", "Дім", "м. Вишневе", "вул. Південна", "5")

    private fun card(ageMinutes: Long, fromCache: Boolean = false) = CardUi(
        address = address,
        schedule = Schedule(),
        savedAt = now - ageMinutes * 60_000,
        fromCache = fromCache,
    )

    @Test
    fun keepsScheduleYoungerThanHalfAnHour() {
        assertFalse(needsRefresh(card(0), now))
        assertFalse(needsRefresh(card(29), now))
    }

    @Test
    fun refreshesOldMissingOrFailedSchedule() {
        assertTrue(needsRefresh(card(30), now))
        assertTrue(needsRefresh(CardUi(address), now))
        assertTrue(needsRefresh(card(1, fromCache = true), now))
    }

    @Test
    fun refreshesScheduleSavedInTheFuture() {
        assertTrue(needsRefresh(card(-5), now))
    }

    @Test
    fun showsTheOldestSavedTime() {
        assertEquals(now - 20 * 60_000, oldestSavedAt(listOf(card(5), card(20), CardUi(address))))
        assertEquals(0L, oldestSavedAt(listOf(CardUi(address))))
    }

    @Test
    fun dropsScheduleWhenThePlaceChangedOnTheServer() {
        val moved = address.copy(house = "7")
        val result = applyRemoteAddresses(listOf(card(1)), listOf(moved), emptyMap()).single()
        assertEquals("7", result.address.house)
        assertNull(result.schedule)
    }
}
