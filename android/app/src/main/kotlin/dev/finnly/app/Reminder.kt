package dev.finnly.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Row
import dev.finnly.engine.planReminder
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.concurrent.thread

object Reminder {
    const val OPEN_REVIEW = "open_review"
    private const val CHANNEL = "daily_review"
    private const val ID = 1

    /** Shows the reminder if it's due, then sets the alarm for the next one. Android forgets alarms after a restart, so this also runs then. */
    @Synchronized fun sync(app: FinnlyApp) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(app, 0, Intent(app, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val time = app.reminderTime
        if (time == null) { alarms.cancel(alarm); app.nextReminder = null; return }
        val plan = planReminder(app.nextReminder, time, LocalDateTime.now())
        app.nextReminder = plan.next
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), alarm)
        if (plan.show && app.setup() != null) show(app, app.store.waitingCount())
    }

    /** Only the count: the lock screen may be visible to others. */
    private fun show(app: FinnlyApp, waiting: Int) {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Daily review", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(app, MainActivity::class.java).putExtra(OPEN_REVIEW, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        manager.notify(ID, Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.icon_notification).setColor(0xFF17452F.toInt())
            .setContentTitle(if (waiting == 0) "Anything to add today?" else "$waiting to review")
            .setContentText(if (waiting == 0) "Nothing is waiting. Add any small spends your bank didn't message you about." else "Confirm them, and add anything that's missing.")
            .setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}

/** Runs for the alarm itself, and after a restart, an update or a clock change. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FinnlyApp; val pending = goAsync()
        thread { try { Reminder.sync(app); Backup.save(app) } finally { pending.finish() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderDialog(app: FinnlyApp, close: () -> Unit) {
    val now = app.reminderTime; val start = now ?: LocalTime.of(21, 0)
    val state = rememberTimePickerState(start.hour, start.minute)
    fun set(time: LocalTime?) { close(); app.change({ app.reminderTime = time; Reminder.sync(app) }) }
    AlertDialog(close, { TextButton({ set(LocalTime.of(state.hour, state.minute)) }) { Text("Save") } },
        dismissButton = { Row { if (now != null) TextButton({ set(null) }) { Text("Turn off") }; TextButton(close) { Text("Cancel") } } },
        title = { Text("Daily reminder") }, text = { TimePicker(state) })
}
