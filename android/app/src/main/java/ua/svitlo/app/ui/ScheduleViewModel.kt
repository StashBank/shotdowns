package ua.svitlo.app.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import ua.svitlo.app.background.ChangeNotifier
import ua.svitlo.app.data.AccountUser
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.ApiException
import ua.svitlo.app.data.AuthResponse
import ua.svitlo.app.data.CachedSchedule
import ua.svitlo.app.data.Persisted
import ua.svitlo.app.data.Store
import ua.svitlo.app.data.SvitloApi
import ua.svitlo.app.data.fetchLatestVersion
import ua.svitlo.app.data.isNewerVersion
import ua.svitlo.app.data.samePlace
import ua.svitlo.app.dtek.DtekClient
import ua.svitlo.app.dtek.DtekException
import ua.svitlo.app.dtek.DtekPageException
import ua.svitlo.app.dtek.HouseNotFound
import ua.svitlo.app.dtek.parseHouses
import ua.svitlo.app.dtek.parseSchedule
import ua.svitlo.app.dtek.parseStreets
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

class ScheduleViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val client = DtekClient(app)
    private val api = SvitloApi()
    private val notifier = ChangeNotifier(app)
    private val ready = CompletableDeferred<Unit>()
    private val stateFlow = MutableStateFlow(UiState(appVersion = installedVersion(app)))
    private val accountLock = Mutex()
    private val scheduleCache = LinkedHashMap<String, CachedSchedule>()
    private val toPush = LinkedHashMap<Pair<String, String>, JsonObject>()
    private var refreshJob: Job? = null
    private var houseJob: Job? = null
    private var generation = 0
    private var saving = false
    private var sessionToken = ""
    private var updateJob: Job? = null
    private var updateCheckedAt: Long? = null
    private var dismissedVersion: String? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            viewModelScope.launch {
                val wasOffline = stateFlow.value.offline
                stateFlow.update { it.copy(offline = false) }
                if (wasOffline) refreshIfStale()
            }
        }

        override fun onLost(network: Network) {
            viewModelScope.launch { stateFlow.update { it.copy(offline = true) } }
        }
    }

    val state: StateFlow<UiState> = stateFlow.asStateFlow()
    val webView: StateFlow<WebView> = client.webView

    init {
        viewModelScope.launch {
            client.showBrowser.collect { visible ->
                stateFlow.update { it.copy(showBrowser = visible) }
            }
        }
        viewModelScope.launch { loadFromDisk() }
        stateFlow.update { it.copy(offline = !online()) }
        runCatching { connectivity()?.registerDefaultNetworkCallback(networkCallback) }
            .onFailure { Log.w(TAG, "network callback: ${it.message}") }
    }

    fun markAttached(web: WebView) = client.markAttached(web)

    /** Кнопка «Оновити»: тягне всі графіки, хоч би які свіжі були збережені. */
    fun refresh() = startRefresh(showIndicator = true) { true }

    /** Відкриття застосунку і таймер: тягне лише те, чого немає або що старше за пів години. */
    fun refreshIfStale() {
        if (refreshJob?.isActive == true) return
        startRefresh { false }
    }

    /** Старт застосунку і повернення до нього: чи є новіша версія на GitHub. */
    fun checkForUpdate() {
        val current = stateFlow.value.appVersion ?: return
        val last = updateCheckedAt
        if (updateJob?.isActive == true) return
        if (last != null && SystemClock.elapsedRealtime() - last < UPDATE_CHECK_MS) return
        updateJob = viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { fetchLatestVersion() }
                updateCheckedAt = SystemClock.elapsedRealtime()
                if (latest == null || !isNewerVersion(latest, current)) return@launch
                stateFlow.update { it.copy(newVersion = latest, askUpdate = latest != dismissedVersion) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update check: ${e.message}")
            }
        }
    }

    fun closeUpdate() {
        dismissedVersion = stateFlow.value.newVersion
        stateFlow.update { it.copy(askUpdate = false) }
    }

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
        stateFlow.update {
            it.copy(editor = editor, auth = null, cabinet = null, houseOptions = emptyList(), housesLoading = false)
        }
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

    fun openAuth() {
        houseJob?.cancel()
        stateFlow.update {
            it.copy(
                editor = null,
                cabinet = null,
                houseOptions = emptyList(),
                housesLoading = false,
                auth = AuthUi(),
            )
        }
    }

    fun closeAuth() {
        stateFlow.update { it.copy(auth = null) }
    }

    fun openAccount() {
        if (stateFlow.value.user == null) {
            openAuth()
            return
        }
        houseJob?.cancel()
        stateFlow.update {
            it.copy(editor = null, auth = null, cabinet = CabinetUi(), houseOptions = emptyList(), housesLoading = false)
        }
    }

    fun closeAccount() {
        stateFlow.update { it.copy(cabinet = null) }
    }

    fun onLoginNick(value: String) = updateAuth { it.copy(loginNick = value.take(32), loginError = null) }

    fun onLoginPassword(value: String) = updateAuth { it.copy(loginPassword = value.take(128), loginError = null) }

    fun onRegisterNick(value: String) = updateAuth { it.copy(registerNick = value.take(32), registerError = null) }

    fun onRegisterPassword(value: String) = updateAuth { it.copy(registerPassword = value.take(128), registerError = null) }

    fun onCurrentPassword(value: String) = updateCabinet { it.copy(currentPassword = value.take(128), error = null, ok = null) }

    fun onNewPassword(value: String) = updateCabinet { it.copy(newPassword = value.take(128), error = null, ok = null) }

    fun onConfirmPassword(value: String) = updateCabinet { it.copy(confirmPassword = value.take(128), error = null, ok = null) }

    fun submitLogin() = submitCredentials(register = false)

    fun submitRegister() = submitCredentials(register = true)

    fun changePassword() {
        val form = stateFlow.value.cabinet ?: return
        if (form.busy) return
        if (form.newPassword != form.confirmPassword) {
            updateCabinet { it.copy(error = "Нові паролі не збігаються", ok = null) }
            return
        }
        updateCabinet { it.copy(busy = true, error = null, ok = null) }
        viewModelScope.launch {
            try {
                ready.await()
                val token = sessionToken
                withContext(Dispatchers.IO) {
                    api.changePassword(token, form.currentPassword, form.newPassword)
                }
                stateFlow.update { state ->
                    if (state.cabinet == null) state else state.copy(cabinet = CabinetUi(ok = "Пароль змінено"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.code == "auth") {
                    dropSession()
                    stateFlow.update { it.copy(banner = "Потрібен вхід") }
                } else {
                    updateCabinet { it.copy(busy = false, error = apiMessage(e), ok = null) }
                }
            }
        }
    }

    fun logout() {
        val token = sessionToken
        viewModelScope.launch {
            ready.await()
            accountLock.withLock {
                sessionToken = ""
                restoreGuest()
                persist()
            }
            withContext(Dispatchers.IO) {
                runCatching { if (token.isNotBlank()) api.logout(token) }
            }
        }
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
        updateEditor { it.copy(busy = true, error = null) }
        val existing = stateFlow.value.cards.firstOrNull { it.address.id == editor.id }
        val id = editor.id ?: UUID.randomUUID().toString()
        val address = Address(id, name, city, street, house, existing?.address?.notify ?: true)
        houseJob?.cancel()
        viewModelScope.launch {
            try {
                ready.await()
                accountLock.withLock {
                    val saved = if (sessionToken.isNotBlank()) {
                        val token = sessionToken
                        withContext(Dispatchers.IO) { api.saveFilter(token, address) }
                    } else {
                        address
                    }
                    val card = if (existing != null && samePlace(existing.address, saved)) {
                        existing.copy(address = saved, loading = true, error = null)
                    } else {
                        scheduleCache.remove(saved.id)
                        CardUi(address = saved, loading = true)
                    }
                    val cards = stateFlow.value.cards.toMutableList()
                    val index = cards.indexOfFirst { it.address.id == saved.id }
                    if (index >= 0) cards[index] = card else cards += card
                    stateFlow.update { state ->
                        val guest = if (state.user == null) cards.map { it.address } else state.guestAddresses
                        state.copy(
                            editor = null,
                            houseOptions = emptyList(),
                            housesLoading = false,
                            cards = cards,
                            guestAddresses = guest,
                        )
                    }
                    persist()
                }
                startRefresh { it.city == city && it.street == street }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.code == "auth") dropSession()
                updateEditor { it.copy(busy = false, error = apiMessage(e)) }
            } finally {
                saving = false
            }
        }
    }

    /** Чекбокс «Сповіщення про оновлення». Для акаунта вибір зберігає сервер. */
    fun setNotify(id: String, notify: Boolean) {
        val before = stateFlow.value.cards.firstOrNull { it.address.id == id }?.address ?: return
        if (before.notify == notify) return
        applyNotify(id, notify)
        viewModelScope.launch {
            ready.await()
            try {
                accountLock.withLock {
                    val address = stateFlow.value.cards.firstOrNull { it.address.id == id }?.address ?: return@withLock
                    if (sessionToken.isNotBlank()) {
                        val token = sessionToken
                        withContext(Dispatchers.IO) { api.saveFilter(token, address.copy(notify = notify)) }
                    }
                    applyNotify(id, notify)
                    persist()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                applyNotify(id, !notify)
                persist()
                if (e is ApiException && e.code == "auth") dropSession()
                stateFlow.update { it.copy(banner = "Вибір сповіщень не збережено. ${apiMessage(e)}") }
            }
        }
    }

    private fun applyNotify(id: String, notify: Boolean) {
        updateCard(id) { it.copy(address = it.address.copy(notify = notify)) }
        stateFlow.update { state ->
            if (state.user == null) state.copy(guestAddresses = state.cards.map { it.address }) else state
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            ready.await()
            try {
                accountLock.withLock {
                    if (sessionToken.isNotBlank()) {
                        val token = sessionToken
                        withContext(Dispatchers.IO) { api.deleteFilter(token, id) }
                    }
                    scheduleCache.remove(id)
                    stateFlow.update { state ->
                        val cards = state.cards.filterNot { it.address.id == id }
                        val guest = if (state.user == null) cards.map { it.address } else state.guestAddresses
                        state.copy(cards = cards, guestAddresses = guest)
                    }
                    persist()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.code == "auth") dropSession()
                stateFlow.update { it.copy(banner = apiMessage(e)) }
            }
        }
    }

    override fun onCleared() {
        runCatching { connectivity()?.unregisterNetworkCallback(networkCallback) }
        client.destroy()
    }

    private fun startRefresh(showIndicator: Boolean = false, force: (Address) -> Boolean) {
        val gen = ++generation
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val hideIndicator = launch {
                delay(MAX_INDICATOR_MS)
                if (gen == generation) stateFlow.update { it.copy(refreshing = false) }
            }
            try {
                stateFlow.update { it.copy(refreshing = showIndicator) }
                // PullToRefreshBox лишає індикатор на екрані, якщо refreshing вимкнути раніше, ніж екран перемалюється.
                if (showIndicator) delay(MIN_INDICATOR_MS)
                ready.await()
                val saved = withContext(Dispatchers.IO) { store.read() }
                stateFlow.update { it.copy(cards = adoptNewer(it.cards, saved)) }
                val done = withTimeoutOrNull(REFRESH_LIMIT_MS) {
                    doRefresh(force)
                    true
                }
                if (done == null) {
                    val waiting = stateFlow.value.cards.filter { it.loading }.map { it.address.id }.toSet()
                    failCards(waiting, "ДТЕК не відповів вчасно")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "refresh", e)
            } finally {
                hideIndicator.cancel()
                if (gen == generation) {
                    stateFlow.update { state ->
                        state.copy(
                            refreshing = false,
                            updating = false,
                            cards = state.cards.map { if (it.loading) it.copy(loading = false) else it },
                        )
                    }
                }
            }
        }
    }

    private fun refreshTargets(force: (Address) -> Boolean): List<Address> {
        val now = System.currentTimeMillis()
        return stateFlow.value.cards.filter { force(it.address) || needsRefresh(it, now) }.map { it.address }
    }

    private suspend fun doRefresh(force: (Address) -> Boolean) {
        // Спершу графіки, а вже потім список адрес: повільний сервер акаунтів не має затримувати ДТЕК.
        val first = refreshTargets(force)
        fetchSchedules(first)
        stateFlow.update { it.copy(updating = false) }
        val accountNote = syncAccountList()
        val added = refreshTargets { false }.filter { address ->
            first.none { it.id == address.id && samePlace(it, address) }
        }
        fetchSchedules(added)
        pushSchedules()
        if (accountNote != null || first.isNotEmpty() || added.isNotEmpty() || stateFlow.value.cards.isEmpty()) {
            stateFlow.update { it.copy(banner = accountNote) }
        }
    }

    private suspend fun fetchSchedules(targets: List<Address>) {
        if (targets.isEmpty()) return
        stateFlow.update { it.copy(updating = true) }
        val targetIds = targets.map { it.id }.toSet()
        stateFlow.update { state ->
            state.copy(
                cards = state.cards.map { card ->
                    if (card.address.id in targetIds) card.copy(loading = true, error = null) else card
                },
            )
        }
        val offline = !online()
        stateFlow.update { it.copy(offline = offline) }
        if (offline) {
            failCards(targetIds, "Немає з’єднання з інтернетом")
            return
        }
        var pageError: DtekPageException? = null
        for ((streetKey, group) in targets.groupBy { it.city to it.street }) {
            coroutineContext.ensureActive()
            val failed = pageError
            if (failed != null) {
                failCards(group.map { it.id }.toSet(), userMessage(failed))
                continue
            }
            val payload = try {
                client.street(streetKey.first, streetKey.second, fresh = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetch ${streetKey.first}, ${streetKey.second}: ${e.message}")
                if (e is DtekPageException) pageError = e
                failCards(group.map { it.id }.toSet(), userMessage(e))
                continue
            }
            val savedAt = System.currentTimeMillis()
            for (address in group) {
                try {
                    val schedule = parseSchedule(payload, address.house)
                    toPush[streetKey] = payload
                    val old = stateFlow.value.cards.firstOrNull { it.address.id == address.id }?.schedule
                    updateCard(address.id) {
                        it.copy(
                            loading = false,
                            schedule = schedule,
                            savedAt = savedAt,
                            fromCache = false,
                            error = null,
                        )
                    }
                    // Застосунок могли згорнути, поки ДТЕК відповідав.
                    notifier.notifyIfChanged(address, old, schedule)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "parse ${address.house}: ${e.message}")
                    failCards(setOf(address.id), userMessage(e))
                }
            }
            persist()
        }
    }

    /** Окремо від оновлення, щоб повільний сервер не тримав екран. Якщо надсилання не вдалося, графік піде з наступним оновленням. */
    private fun pushSchedules() {
        val batch = toPush.toMap()
        toPush.clear()
        val token = sessionToken
        if (token.isBlank() || batch.isEmpty()) return
        viewModelScope.launch {
            for ((place, payload) in batch) {
                try {
                    withContext(Dispatchers.IO) { api.pushSchedule(token, place.first, place.second, payload) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "push ${place.first}, ${place.second}: ${e.message}")
                }
            }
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
            sessionToken = data.sessionToken
            scheduleCache.clear()
            scheduleCache.putAll(data.schedules)
            val signedIn = data.sessionToken.isNotBlank() && data.userId.isNotBlank()
            val guest = if (signedIn) data.guestAddresses else data.guestAddresses.ifEmpty { data.addresses }
            val shown = if (signedIn) data.addresses else guest
            stateFlow.update { state ->
                state.copy(
                    cards = shown.map { address ->
                        val cached = data.schedules[address.id]
                        CardUi(address = address, schedule = cached?.schedule, savedAt = cached?.savedAt ?: 0)
                    },
                    streets = data.streets,
                    streetsSavedAt = data.streetsSavedAt,
                    user = if (signedIn) AccountUser(data.userId, data.nickname) else null,
                    guestAddresses = guest,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Не вдалося прочитати збережене", e)
        } finally {
            stateFlow.update { it.copy(loaded = true) }
            if (!ready.isCompleted) ready.complete(Unit)
        }
    }

    private suspend fun persist() {
        syncScheduleCache(stateFlow.value.cards)
        val state = stateFlow.value
        val user = state.user
        val data = Persisted(
            addresses = state.cards.map { it.address },
            schedules = scheduleCache.toMap(),
            streets = state.streets,
            streetsSavedAt = state.streetsSavedAt,
            sessionToken = sessionToken,
            userId = user?.id.orEmpty(),
            nickname = user?.nickname.orEmpty(),
            guestAddresses = if (user == null) state.cards.map { it.address } else state.guestAddresses,
        )
        withContext(Dispatchers.IO) { store.write(data) }
    }

    private fun syncScheduleCache(cards: List<CardUi>) {
        for (card in cards) {
            val schedule = card.schedule
            if (schedule != null) {
                scheduleCache[card.address.id] = CachedSchedule(schedule, card.savedAt)
            } else if (!card.loading) {
                scheduleCache.remove(card.address.id)
            }
        }
    }

    private fun submitCredentials(register: Boolean) {
        val auth = stateFlow.value.auth ?: return
        if (auth.busy) return
        val nickname = (if (register) auth.registerNick else auth.loginNick).trim()
        val password = if (register) auth.registerPassword else auth.loginPassword
        updateAuth {
            it.copy(
                busy = true,
                pending = if (register) "register" else "login",
                loginError = null,
                registerError = null,
            )
        }
        viewModelScope.launch {
            try {
                ready.await()
                val result = withContext(Dispatchers.IO) {
                    if (register) api.register(nickname, password) else api.login(nickname, password)
                }
                accountLock.withLock { acceptSession(result) }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateAuth { form ->
                    val message = apiMessage(e)
                    if (register) {
                        form.copy(busy = false, pending = null, registerError = message)
                    } else {
                        form.copy(busy = false, pending = null, loginError = message)
                    }
                }
            }
        }
    }

    private suspend fun acceptSession(result: AuthResponse) {
        sessionToken = result.token
        stateFlow.update { it.copy(user = result.user, auth = null, cabinet = null) }
        persist()
    }

    private suspend fun syncAccountList(): String? {
        if (sessionToken.isBlank() || stateFlow.value.user == null) return null
        return try {
            accountLock.withLock { pullFiltersLocked() }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            when (e.code) {
                "auth" -> {
                    dropSession()
                    "Потрібен вхід"
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "filters: ${e.message}")
            null
        }
    }

    private suspend fun pullFiltersLocked() {
        val token = sessionToken
        if (token.isBlank()) return
        var remote = withContext(Dispatchers.IO) { api.listFilters(token) }
        val known = remote.map { it.id }.toMutableSet()
        val pending = guestFiltersToUpload(stateFlow.value.guestAddresses, known)
        val left = mutableListOf<Address>()
        for (address in pending) {
            try {
                val saved = withContext(Dispatchers.IO) { api.saveFilter(token, address) }
                remote = remote + saved
                known += saved.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.code == "auth") throw e
                left += address
            } catch (_: Exception) {
                left += address
            }
        }
        val cache = scheduleCache.toMap()
        stateFlow.update { state ->
            state.copy(
                guestAddresses = left,
                cards = applyRemoteAddresses(state.cards, remote, cache),
            )
        }
        persist()
    }

    private suspend fun dropSession() {
        sessionToken = ""
        restoreGuest()
        persist()
    }

    private fun restoreGuest() {
        val cache = scheduleCache.toMap()
        stateFlow.update { state ->
            state.copy(
                user = null,
                auth = null,
                cabinet = null,
                cards = applyRemoteAddresses(state.cards, state.guestAddresses, cache),
                banner = null,
            )
        }
    }

    private fun updateAuth(block: (AuthUi) -> AuthUi) {
        stateFlow.update { state ->
            val auth = state.auth ?: return@update state
            state.copy(auth = block(auth))
        }
    }

    private fun updateCabinet(block: (CabinetUi) -> CabinetUi) {
        stateFlow.update { state ->
            val cabinet = state.cabinet ?: return@update state
            state.copy(cabinet = block(cabinet))
        }
    }

    private fun apiMessage(error: Throwable): String = when (error) {
        is ApiException -> error.message ?: "Помилка ${error.status}"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "Немає з’єднання з інтернетом"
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

    private fun installedVersion(app: Application): String? =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()

    private fun connectivity(): ConnectivityManager? =
        getApplication<Application>().getSystemService(ConnectivityManager::class.java)

    private fun online(): Boolean = try {
        val manager = connectivity() ?: return true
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
        const val MIN_INDICATOR_MS = 300L
        const val MAX_INDICATOR_MS = 20_000L
        const val REFRESH_LIMIT_MS = 180_000L
        const val STREETS_TTL_MS = 24 * 60 * 60 * 1000L
        const val UPDATE_CHECK_MS = 6 * 60 * 60 * 1000L
    }
}
