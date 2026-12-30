package ua.svitlo.app.background

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.ZonedDateTime
import ua.svitlo.app.MainActivity
import ua.svitlo.app.R
import ua.svitlo.app.data.Address
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.dtek.KYIV
import ua.svitlo.app.dtek.scheduleChange

class ChangeNotifier(context: Context) {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Одне сповіщення на адресу: новіша зміна замінює попередню. */
    @SuppressLint("MissingPermission")
    fun notifyIfChanged(address: Address, old: Schedule?, new: Schedule) {
        if (old == null || AppVisibility.visible || !allowed(context)) return
        val change = scheduleChange(old, new, ZonedDateTime.now(KYIV)) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Зміни графіків", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${address.name}: ${change.title}")
            .setContentText(change.text.replace('\n', ' '))
            .setStyle(NotificationCompat.BigTextStyle().bigText(change.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(address.id, NOTIFICATION_ID, notification)
    }

    fun clear() = manager.cancelAll()

    companion object {
        private const val CHANNEL = "schedule_changes"
        private const val NOTIFICATION_ID = 1

        fun allowed(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
    }
}
