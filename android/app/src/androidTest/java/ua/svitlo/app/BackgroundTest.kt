package ua.svitlo.app

import android.app.NotificationManager
import android.content.Intent
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import ua.svitlo.app.background.*
import ua.svitlo.app.data.*
import ua.svitlo.app.dtek.*

class BackgroundTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext
    private fun sh(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).readBytes()
    private fun shot(name: String) = File(app.getExternalFilesDir(null), name).writeBytes(sh("screencap -p"))
    private val home = Address("a", "Дім", "м. Вишневе", "вул. Південна", "5")
    private fun sched(vararg h: Int) = Schedule(listOf(LineSchedule("GPV1.2", "Черга 1.2", listOf(
        DaySchedule(LocalDate.now(KYIV).plusDays(1).toString(), List(24) { if (it in h) "no" else "yes" })))))

    @Test fun all() = runBlocking {
        sh("pm grant ua.svitlo.app android.permission.POST_NOTIFICATIONS")
        val nm = app.getSystemService(NotificationManager::class.java)
        ChangeNotifier(app).notifyIfChanged(home, sched(10), sched(10, 14, 15, 20))
        delay(2000); shot("headsup.png")
        val n = nm.activeNotifications.single()
        Log.i("CHECK", "notification: ${n.notification.extras.getString("android.title")} | ${n.notification.extras.getCharSequence("android.text")}")
        sh("cmd statusbar expand-notifications"); delay(2000); shot("shade.png"); sh("cmd statusbar collapse")
        nm.cancelAll()

        val client = withContext(Dispatchers.Main) { DtekClient(app, headless = true) }
        val streets = runCatching { client.fetchStreets() }
        Log.i("CHECK", "headless DTEK streets: ${streets.map { parseStreets(it)["м. Вишневе"]?.size }}")
        val street = streets.getOrNull()?.let { parseStreets(it)["м. Вишневе"]?.firstOrNull { s -> "Південна" in s } ?: parseStreets(it)["м. Вишневе"]?.first() }
        var target = home
        if (street != null) {
            val p = client.street(home.city, street, true)
            val house = parseHouses(p).first()
            target = home.copy(street = street, house = house)
            Log.i("CHECK", "house parsed, days: ${parseSchedule(p, house).lines.map { l -> l.days.map { it.date to it.slots.toSet() } }}")
        }
        withContext(Dispatchers.Main) { client.destroy() }
        val old = Schedule(listOf(LineSchedule("x", "Черга", (0L..1L).map { DaySchedule(LocalDate.now(KYIV).plusDays(it).toString(), List(24) { h -> if (h % 2 == 0) "no" else "maybe" }) })))
        Store(app).write(Persisted(addresses = listOf(target), guestAddresses = listOf(target), schedules = mapOf("a" to CachedSchedule(old, 1))))
        val req = OneTimeWorkRequestBuilder<RefreshWorker>().build()
        val wm = WorkManager.getInstance(app)
        wm.enqueue(req)
        val state = withTimeout(400_000) { var s: WorkInfo.State; do { delay(1000); s = wm.getWorkInfoById(req.id).get()!!.state } while (!s.isFinished); s }
        Log.i("CHECK", "worker $state, savedAt=${Store(app).read().schedules["a"]?.savedAt}, notifications=${nm.activeNotifications.map { it.notification.extras.getString("android.title") }}")
        assertEquals(WorkInfo.State.SUCCEEDED, state)

        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(8000); shot("app.png")
        Log.i("CHECK", "visible=${AppVisibility.visible}, periodic=${wm.getWorkInfosForUniqueWork("refresh_schedules").get().map { it.state }}, left=${nm.activeNotifications.size}")
        assertTrue(AppVisibility.visible)
        sh("input keyevent HOME"); delay(3000)
        assertFalse(AppVisibility.visible)
    }
}
