package ua.svitlo.app.ui

internal const val SCHEDULE_TTL_MS = 30 * 60 * 1000L

/** Чи треба тягнути графік з ДТЕК, чи вистачить збереженого. */
internal fun needsRefresh(card: CardUi, now: Long): Boolean {
    if (card.schedule == null || card.fromCache) return true
    return now - card.savedAt !in 0 until SCHEDULE_TTL_MS
}

/** Час найстаршого з показаних графіків, 0 якщо показувати нічого. */
internal fun oldestSavedAt(cards: List<CardUi>): Long =
    cards.filter { it.schedule != null && it.savedAt > 0 }.minOfOrNull { it.savedAt } ?: 0
