package ua.svitlo.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import ua.svitlo.app.dtek.KYIV

internal const val SCHEDULE_TTL_MS = 30 * 60 * 1000L

/** Чи треба тягнути графік з ДТЕК, чи вистачить збереженого. */
internal fun needsRefresh(card: CardUi, now: Long): Boolean {
    if (card.schedule == null || card.fromCache) return true
    return now - card.savedAt !in 0 until SCHEDULE_TTL_MS
}

/** Час найстаршого з показаних графіків, 0 якщо показувати нічого. */
internal fun oldestSavedAt(cards: List<CardUi>): Long =
    cards.filter { it.schedule != null && it.savedAt > 0 }.minOfOrNull { it.savedAt } ?: 0

internal fun savedTime(savedAt: Long, today: LocalDate): String {
    val saved = Instant.ofEpochMilli(savedAt).atZone(KYIV)
    val pattern = if (saved.toLocalDate() == today) "HH:mm" else "dd.MM HH:mm"
    return saved.format(DateTimeFormatter.ofPattern(pattern))
}

/** Попередження, що на екрані збережений графік, а не щойно отриманий. */
internal fun staleWarning(cards: List<CardUi>, offline: Boolean, today: LocalDate): String? {
    val savedAt = oldestSavedAt(cards.filter { offline || it.fromCache })
    if (savedAt == 0L) return null
    val reason = if (offline) "Немає з’єднання" else "Не вдалося оновити графік"
    return "$reason. Показано останнє збережене оновлення, ${savedTime(savedAt, today)}. Дані можуть бути неактуальні."
}
