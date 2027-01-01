package ua.svitlo.app.ui

import ua.svitlo.app.data.Address
import ua.svitlo.app.data.CachedSchedule
import ua.svitlo.app.data.Persisted
import ua.svitlo.app.data.samePlace

internal fun guestFiltersToUpload(local: List<Address>, remoteIds: Set<String>): List<Address> =
    local.filter { address ->
        address.id !in remoteIds &&
            address.id.isNotBlank() &&
            address.name.isNotBlank() &&
            address.city.isNotBlank() &&
            address.street.isNotBlank() &&
            address.house.isNotBlank()
    }

internal fun applyRemoteAddresses(
    cards: List<CardUi>,
    remote: List<Address>,
    cache: Map<String, CachedSchedule>,
): List<CardUi> {
    val byId = cards.associateBy { it.address.id }
    return remote.map { address ->
        val existing = byId[address.id]
        if (existing != null) {
            if (samePlace(existing.address, address)) existing.copy(address = address) else CardUi(address)
        } else {
            val cached = cache[address.id]
            CardUi(
                address = address,
                schedule = cached?.schedule,
                savedAt = cached?.savedAt ?: 0,
                fromCache = cached != null,
            )
        }
    }
}

/** Підхоплює графіки, які фонове оновлення зберегло новішими за показані. */
internal fun adoptNewer(cards: List<CardUi>, saved: Persisted): List<CardUi> = cards.map { card ->
    val cached = saved.schedules[card.address.id]
    val same = saved.addresses.any { it.id == card.address.id && samePlace(it, card.address) }
    if (cached == null || !same || cached.savedAt <= card.savedAt) {
        card
    } else {
        card.copy(schedule = cached.schedule, savedAt = cached.savedAt, fromCache = false, error = null)
    }
}
