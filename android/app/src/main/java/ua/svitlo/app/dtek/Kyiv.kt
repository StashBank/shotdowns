package ua.svitlo.app.dtek

import java.time.DateTimeException
import java.time.ZoneId

// Телефони зі старою базою часових поясів знають лише Europe/Kiev.
val KYIV: ZoneId = firstKnownZone("Europe/Kyiv", "Europe/Kiev")

internal fun firstKnownZone(name: String, oldName: String): ZoneId =
    try {
        ZoneId.of(name)
    } catch (_: DateTimeException) {
        ZoneId.of(oldName)
    }
