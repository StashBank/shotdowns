package ua.svitlo.app.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.CachedSchedule
import ua.svitlo.app.data.Persisted
import ua.svitlo.app.data.Store
import ua.svitlo.app.dtek.DtekClient
import ua.svitlo.app.dtek.DtekException
import ua.svitlo.app.dtek.HouseNotFound
import ua.svitlo.app.dtek.parseHouses
import ua.svitlo.app.dtek.parseSchedule
import ua.svitlo.app.dtek.parseStreets
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

class ScheduleViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val client = DtekClient(app)
    private val ready = CompletableDeferred<Unit>()
    private val stateFlow = MutableStateFlow(UiState())
    private var refreshJob: Job? = null
    private var houseJob: Job? = null
    private var generation = 0
    private var saving = false

    val state: StateFlow<UiState> = stateFlow.asStateFlow()
    val webView: WebView get() = client.webView

    init {
        viewModelScope.launch {
            client.showBrowser.collect { visible ->
                stateFlow.update { it.copy(showBrowser = visible) }
            }
        }
        viewModelScope.launch { loadFromDisk() }
    }

    fun markAttached() = client.markAttached()

    fun refresh() = startRefresh(null)

    fun retry() {
        client.invalidate()
        refresh()
    }

    fun openEditor(id: String?) {
        val address = stateFlow.value.cards.firstOrNull { it.address.id == id }?.address
        val editor = if (address == null) {
            EditorUi(id = null, name = "", city = "м. Вишневе", street = "", house = "")
        } else {
            EditorUi(address.id, address.name, address.city, address.street, address.house)
        }
        stateFlow.update { it.copy(editor = editor, houseOptions = emptyList(), housesLoading = false) }
        viewModelScope.launch {
            ready.await()
            ensureStreets()
            val current = stateFlow.value.editor ?: return@launch
            requestHouses(current.city, current.street)
        }
    }

    fun closeEditor() {
        houseJob?.cancel()
        stateFlow.update { it.copy(editor = null, houseOptions = emptyList(), housesLoading = false) }
    }

    fun onName(value: String) = updateEditor { it.copy(name = value.take(40), error = null) }

    fun onCity(value: String) = updateEditor { it.copy(city = value, error = null) }

    fun onStreet(value: String) = updateEditor { it.copy(street = value, error = null) }

    fun onHouse(value: String) = updateEditor { it.copy(house = value, error = null) }

    fun pickCity(city: String) {
        updateEditor { editor ->
            val changed = !editor.city.equals(city, ignoreCase = true)
            editor.copy(
                city = city,
                street = if (changed) "" else editor.street,
                house = if (changed) "" else editor.house,
                error = null,
            )
        }
        if (stateFlow.value.editor?.street.isNullOrBlank()) {
            stateFlow.update { it.copy(houseOptions = emptyList()) }
        }
    }

    fun pickStreet(street: String) {
        val city = stateFlow.value.editor?.city ?: return
        updateEditor { it.copy(street = street, house = "", error = null) }
        stateFlow.update { it.copy(houseOptions = emptyList()) }
        requestHouses(city, street)
    }

    fun pickHouse(house: String) = updateEditor { it.copy(house = house, error = null) }

    fun onHouseFocus() {
        val editor = stateFlow.value.editor ?: return
        requestHouses(editor.city, editor.street)
    }

    fun saveEditor() {
        if (saving) return
        val editor = stateFlow.value.editor ?: return
        val name = editor.name.trim()
        val city = editor.city.trim()
        val street = editor.street.trim()
        val house = editor.house.trim()
        if (name.isEmpty() || city.isEmpty() || street.isEmpty() || house.isEmpty()) {
            updateEditor { it.copy(error = "Заповніть назву, населений пункт, вулицю і будинок") }
            return
        }
        saving = true
        val existing = stateFlow.value.cards.firstOrNull { it.address.id == editor.id }
        val id = editor.id ?: UUID.randomUUID().toString()
        val address = Address(id, name, city, street, house)
        val samePlace = existing?.address?.city == city &&
            existing.address.street == street &&
            existing.address.house == house
        val card = if (existing != null && samePlace) {
            existing.copy(address = address, loading = true, error = null)
        } else {
            CardUi(address = address, loading = true)
        }
        val cards = stateFlow.value.cards.toMutableList()
        val index = cards.indexOfFirst { it.address.id == id }
        if (index >= 0) cards[index] = card else cards += card
        houseJob?.cancel()
        stateFlow.update {
            it.copy(editor = null, houseOptions = emptyList(), housesLoading = false, cards = cards)
        }
        viewModelScope.launch {
            try {
                ready.await()
                persist()
                startRefresh(city to street)
            } finally {
                saving = false
            }
        }
    }

    fun delete(id: String) {
        stateFlow.update { state -> state.copy(cards = state.cards.filterNot { it.address.id == id }) }
        viewModelScope.launch {
            ready.await()
            persist()
        }
    }

    override fun onCleared() {
        client.destroy()
    }

    private fun startRefresh(only: Pair<String, String>?) {
        val gen = ++generation
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                ready.await()
                stateFlow.update { it.copy(refreshing = true) }
                doRefresh(only)
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (gen == generation) stateFlow.update { it.copy(refreshing = false) }
            }
        }
    }

    private suspend fun doRefresh(only: Pair<String, String>?) {
        val targets = stateFlow.value.cards.map { it.address }.filter { address ->
            only == null || (address.city to address.street) == only
        }
        if (targets.isEmpty()) {
            stateFlow.update { it.copy(banner = null, refreshedAt = System.currentTimeMillis()) }
            return
        }
        if (!online()) {
            failCards(targets.map { it.id }.toSet(), "Немає з’єднання з інтернетом")
            val kept = stateFlow.value.cards.any { it.address.id in targets.map { addr -> addr.id } && it.schedule != null }
            stateFlow.update {
                it.copy(
                    banner = if (kept) OFFLINE_BANNER else null,
                    refreshedAt = System.currentTimeMillis(),
                )
            }
            return
        }
        val targetIds = targets.map { it.id }.toSet()
        stateFlow.update { state ->
            state.copy(
                cards = state.cards.map { card ->
                    if (card.address.id in targetIds) card.copy(loading = true, error = null) else card
                },
            )
        }
        for ((streetKey, group) in targets.groupBy { it.city to it.street }) {
            coroutineContext.ensureActive()
            val payload = try {
                client.street(streetKey.first, streetKey.second, fresh = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetch ${streetKey.first}, ${streetKey.second}: ${e.message}")
                failCards(group.map { it.id }.toSet(), userMessage(e))
                continue
            }
            val savedAt = System.currentTimeMillis()
            for (address in group) {
                try {
                    val schedule = parseSchedule(payload, address.house)
                    updateCard(address.id) {
                        it.copy(
                            loading = false,
                            schedule = schedule,
                            savedAt = savedAt,
                            fromCache = false,
                            error = null,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    updateCard(address.id) {
                        it.copy(loading = false, schedule = null, savedAt = 0, fromCache = false, error = userMessage(e))
                    }
                }
            }
        }
        persist()
        val stale = stateFlow.value.cards.any { it.fromCache }
        stateFlow.update {
            it.copy(
                banner = if (stale) STALE_BANNER else null,
                refreshedAt = System.currentTimeMillis(),
            )
        }
    }

    private fun failCards(ids: Set<String>, message: String) {
        stateFlow.update { state ->
            state.copy(
                cards = state.cards.map { card ->
                    if (card.address.id !in ids) card
                    else if (card.schedule != null) card.copy(loading = false, fromCache = true, error = null)
                    else card.copy(loading = false, fromCache = false, error = message)
                },
            )
        }
    }

    private suspend fun ensureStreets() {
        val state = stateFlow.value
        val fresh = state.streets.isNotEmpty() && System.currentTimeMillis() - state.streetsSavedAt < STREETS_TTL_MS
        if (fresh) return
        try {
            val map = parseStreets(client.fetchStreets())
            val savedAt = System.currentTimeMillis()
            stateFlow.update { it.copy(streets = map, streetsSavedAt = savedAt) }
            persist()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateEditor { it.copy(error = userMessage(e)) }
        }
    }

    private fun requestHouses(city: String, street: String) {
        houseJob?.cancel()
        houseJob = viewModelScope.launch { loadHousesIfKnown(city, street) }
    }

    private suspend fun loadHousesIfKnown(city: String, street: String) {
        if (city.isBlank() || street.isBlank()) return
        val known = stateFlow.value.streets.entries
            .firstOrNull { it.key.equals(city.trim(), ignoreCase = true) }
            ?.value
            .orEmpty()
        if (known.none { it.equals(street.trim(), ignoreCase = true) }) return
        stateFlow.update { it.copy(housesLoading = true) }
        try {
            val houses = parseHouses(client.street(city, street, fresh = false))
            stateFlow.update { state ->
                val editor = state.editor
                if (editor == null || !editor.city.equals(city, true) || !editor.street.equals(street, true)) {
                    state.copy(housesLoading = false)
                } else {
                    state.copy(housesLoading = false, houseOptions = houses)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "houses: ${e.message}")
            stateFlow.update { it.copy(housesLoading = false) }
        }
    }

    private suspend fun loadFromDisk() {
        try {
            val data = withContext(Dispatchers.IO) { store.read() }
            stateFlow.update { state ->
                state.copy(
                    cards = data.addresses.map { address ->
                        val cached = data.schedules[address.id]
                        CardUi(address = address, schedule = cached?.schedule, savedAt = cached?.savedAt ?: 0)
                    },
                    streets = data.streets,
                    streetsSavedAt = data.streetsSavedAt,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Не вдалося прочитати збережене", e)
        } finally {
            if (!ready.isCompleted) ready.complete(Unit)
        }
    }

    private suspend fun persist() {
        val state = stateFlow.value
        val data = Persisted(
            addresses = state.cards.map { it.address },
            schedules = state.cards.mapNotNull { card ->
                val schedule = card.schedule ?: return@mapNotNull null
                card.address.id to CachedSchedule(schedule, card.savedAt)
            }.toMap(),
            streets = state.streets,
            streetsSavedAt = state.streetsSavedAt,
        )
        withContext(Dispatchers.IO) { store.write(data) }
    }

    private fun updateCard(id: String, block: (CardUi) -> CardUi) {
        stateFlow.update { state ->
            state.copy(cards = state.cards.map { if (it.address.id == id) block(it) else it })
        }
    }

    private fun updateEditor(block: (EditorUi) -> EditorUi) {
        stateFlow.update { state ->
            val editor = state.editor ?: return@update state
            state.copy(editor = block(editor))
        }
    }

    private fun online(): Boolean = try {
        val manager = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
            ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    private fun userMessage(error: Throwable): String = when (error) {
        is HouseNotFound -> error.message ?: "Будинок не знайдено"
        is DtekException -> error.message ?: "ДТЕК не відповів"
        else -> "ДТЕК не відповів"
    }

    private companion object {
        const val TAG = "Svitlo"
        const val STREETS_TTL_MS = 24 * 60 * 60 * 1000L
        const val OFFLINE_BANNER = "Немає мережі, показано збережений графік."
        const val STALE_BANNER = "ДТЕК не відповів, показано збережений графік."
    }
}
