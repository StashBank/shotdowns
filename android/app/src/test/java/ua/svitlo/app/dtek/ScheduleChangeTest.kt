package ua.svitlo.app.dtek

import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.LineSchedule
import ua.svitlo.app.data.Schedule

class ScheduleChangeTest {
    private val now: ZonedDateTime = LocalDate.of(2026, 12, 30).atTime(15, 10).atZone(KYIV)
    private val today = "2026-12-30"
    private val tomorrow = "2026-12-31"

    private fun day(date: String, vararg hours: Pair<Int, String>) =
        DaySchedule(date, List(24) { hour -> hours.toMap()[hour] ?: "yes" })

    private fun one(vararg days: DaySchedule, group: String = "GPV1.2") =
        Schedule(lines = listOf(LineSchedule(group, "Черга", days.toList())))

    @Test
    fun sameScheduleIsSilentEvenWithNewUpdateTime() {
        val old = one(day(today, 18 to "no"))
        assertNull(scheduleChange(old, old.copy(updated = "30.12.2026 15:00"), now))
    }

    @Test
    fun changeInThePastIsSilent() {
        assertNull(scheduleChange(one(day(today, 10 to "no")), one(day(today)), now))
    }

    @Test
    fun reportsWhatIsLeftOfToday() {
        val change = scheduleChange(
            one(day(today, 9 to "no", 18 to "no")),
            one(day(today, 9 to "no", 14 to "second", 15 to "no", 18 to "no", 19 to "first", 23 to "maybe")),
            now,
        )
        assertEquals("графік змінився", change?.title)
        assertEquals(
            "Сьогодні, 30.12: без світла 14:30–16:00, 18:00–19:30; можливе відключення 23:00–00:00",
            change?.text,
        )
    }

    @Test
    fun reportsCancelledOutages() {
        val change = scheduleChange(one(day(today, 18 to "no")), one(day(today)), now)
        assertEquals("Сьогодні, 30.12: відключень немає", change?.text)
    }

    @Test
    fun newDayMattersOnlyWithOutages() {
        val old = one(day(today))
        assertNull(scheduleChange(old, one(day(today), day(tomorrow)), now))
        val change = scheduleChange(old, one(day(today), day(tomorrow, 0 to "no")), now)
        assertEquals("графік на завтра", change?.title)
        assertEquals("Завтра, 31.12: без світла 00:00–01:00", change?.text)
    }

    @Test
    fun anotherQueueIsComparedByHours() {
        val old = one(day(today, 18 to "no"))
        assertNull(scheduleChange(old, one(day(today, 18 to "no"), group = "GPV4"), now))
        assertEquals(
            "графік змінився",
            scheduleChange(old, one(day(today, 20 to "no"), group = "GPV4"), now)?.title,
        )
    }
}
