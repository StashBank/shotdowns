package ua.svitlo.app.background

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.CachedSchedule
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.data.Store
import ua.svitlo.app.data.SvitloApi
import ua.svitlo.app.data.withSchedule
import ua.svitlo.app.dtek.DtekClient
import ua.svitlo.app.dtek.DtekPageException
import ua.svitlo.app.dtek.parseSchedule

/** Тягне графіки збережених адрес, поки застосунок закритий, і сповіщає про зміни. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = Store(context)
    private val notifier = ChangeNotifier(context)
    private val api = SvitloApi()

    override suspend fun doWork(): Result {
        // Відкритий застосунок оновлює графіки сам.
        if (AppVisibility.visible) return Result.success()
        val saved = withContext(Dispatchers.IO) { store.read() }
        if (saved.addresses.isEmpty()) return Result.success()
        val client = try {
            withContext(Dispatchers.Main) { DtekClient(applicationContext, headless = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "WebView", e)
            return Result.success()
        }
        try {
            withTimeoutOrNull(LIMIT_MS) { refresh(client, saved.addresses, saved.sessionToken) }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { client.destroy() }
        }
        // Невдалу спробу не повторюємо одразу: наступна буде за пів години.
        return Result.success()
    }

    private suspend fun refresh(client: DtekClient, addresses: List<Address>, token: String) {
        for ((place, group) in addresses.groupBy { it.city to it.street }) {
            val payload = try {
                client.street(place.first, place.second, fresh = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "background ${place.first}, ${place.second}: ${e.message}")
                if (e is DtekPageException) return
                continue
            }
            for (address in group) {
                val schedule = runCatching { parseSchedule(payload, address.house) }
                    .onFailure { Log.w(TAG, "background parse ${address.house}: ${it.message}") }
                    .getOrNull() ?: continue
                save(address, schedule)
            }
            if (token.isNotBlank()) push(token, place, payload)
        }
    }

    private suspend fun save(address: Address, schedule: Schedule) {
        var old: Schedule? = null
        withContext(Dispatchers.IO) {
            store.update { data ->
                old = data.schedules[address.id]?.schedule
                data.withSchedule(address, CachedSchedule(schedule, System.currentTimeMillis()))
                    .also { if (it === data) old = null }
            }
        }
        notifier.notifyIfChanged(address, old, schedule)
    }

    private suspend fun push(token: String, place: Pair<String, String>, payload: JsonObject) {
        try {
            withContext(Dispatchers.IO) { api.pushSchedule(token, place.first, place.second, payload) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "background push: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "Svitlo"
        private const val WORK = "refresh_schedules"
        private const val PERIOD_MINUTES = 30L
        // Android зупиняє фонове завдання після 10 хвилин.
        private const val LIMIT_MS = 5 * 60 * 1000L

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
