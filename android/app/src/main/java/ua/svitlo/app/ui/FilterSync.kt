package ua.svitlo.app.ui

import ua.svitlo.app.data.Address
import ua.svitlo.app.data.CachedSchedule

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
            existing.copy(address = address)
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
