package ua.svitlo.app.ui

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.dtek.KYIV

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
    fun warnsThatTheSavedScheduleMayBeOutdated() {
        val saved = LocalDateTime.of(2026, 12, 30, 14, 20).atZone(KYIV)
        val today = saved.toLocalDate()
        val fresh = CardUi(address, Schedule(), savedAt = saved.toInstant().toEpochMilli())
        val kept = fresh.copy(fromCache = true)

        assertNull(staleWarning(listOf(fresh), offline = false, today))
        assertNull(staleWarning(listOf(CardUi(address)), offline = true, today))
        assertEquals(
            "Немає з’єднання. Показано останнє збережене оновлення, 14:20. Дані можуть бути неактуальні.",
            staleWarning(listOf(fresh), offline = true, today),
        )
        assertEquals(
            "Не вдалося оновити графік. Показано останнє збережене оновлення, 30.12 14:20. Дані можуть бути неактуальні.",
            staleWarning(listOf(kept), offline = false, today.plusDays(1)),
        )
    }

    @Test
    fun dropsScheduleWhenThePlaceChangedOnTheServer() {
        val moved = address.copy(house = "7")
        val result = applyRemoteAddresses(listOf(card(1)), listOf(moved), emptyMap()).single()
        assertEquals("7", result.address.house)
        assertNull(result.schedule)
    }
}
