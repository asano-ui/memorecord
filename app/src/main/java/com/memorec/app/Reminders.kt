package com.memorec.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Reminders {
    private const val CHANNEL = "reminders"

    private fun pending(ctx: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(
        ctx, id.toInt(),
        Intent(ctx, ReminderReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(ctx: Context, m: Memo) {
        try { CalendarSync.upsert(ctx, m) } catch (e: Exception) {}
        if (m.remindAt <= System.currentTimeMillis()) return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx, m.id)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.remindAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.remindAt, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.remindAt, pi)
        }
    }

    fun cancel(ctx: Context, m: Memo) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(pending(ctx, m.id))
    }

    fun rescheduleAll(ctx: Context) {
        MemoDb(ctx).withReminders(System.currentTimeMillis()).forEach { schedule(ctx, it) }
    }

    fun format(t: Long): String {
        val today = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = t }
        val sameDay = today.get(Calendar.YEAR) == c.get(Calendar.YEAR) &&
            today.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
        val days = (c.timeInMillis - today.timeInMillis) / 86_400_000L
        val pattern = when {
            sameDay -> "h:mm a"
            days in -1..6 -> "EEE h:mm a"
            else -> "d MMM, h:mm a"
        }
        return SimpleDateFormat(pattern, Locale.ENGLISH).format(Date(t))
    }

    /** Shows quick choices; returns the chosen time, or 0 to clear. */
    fun pick(ctx: Context, hasCurrent: Boolean, onPicked: (Long) -> Unit) {
        val labels = mutableListOf("In 15 minutes", "In 1 hour", "Tonight 9:00 PM", "Tomorrow 9:00 AM", "Pick a time today…", "📅 Pick date & time…")
        if (hasCurrent) labels += "Clear reminder"
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Remind me")
            .setItems(labels.toTypedArray()) { _, which ->
                val now = System.currentTimeMillis()
                when (which) {
                    0 -> onPicked(now + 15 * 60_000L)
                    1 -> onPicked(now + 60 * 60_000L)
                    2 -> onPicked(at(21, 0))
                    3 -> onPicked(Calendar.getInstance().apply {
                        add(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
                    }.timeInMillis)
                    4 -> {
                        val c = Calendar.getInstance()
                        TimePickerDialog(ctx, { _, h, m -> onPicked(at(h, m)) },
                            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show()
                    }
                    5 -> pickDateTime(ctx, onPicked)
                    else -> onPicked(0)
                }
            }
            .show()
    }

    /** "Repeat?" after picking a reminder time. */
    fun askRepeat(ctx: Context, onPicked: (String) -> Unit) {
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Repeat?")
            .setItems(Recurring.CHOICES.map { it.second }.toTypedArray()) { _, w -> onPicked(Recurring.CHOICES[w].first) }
            .setNegativeButton("No", null)
            .show()
    }

    /** Calendar to choose any day, then the time on that day. */
    private fun pickDateTime(ctx: Context, onPicked: (Long) -> Unit) {
        val now = Calendar.getInstance()
        val dp = android.app.DatePickerDialog(ctx, { _, y, mo, d ->
            TimePickerDialog(ctx, { _, h, mi ->
                val c = Calendar.getInstance().apply {
                    set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0)
                }
                if (c.timeInMillis <= System.currentTimeMillis()) {
                    android.widget.Toast.makeText(ctx, "That time has already passed", android.widget.Toast.LENGTH_SHORT).show()
                } else onPicked(c.timeInMillis)
            }, 9, 0, false).show()
        }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH))
        dp.datePicker.minDate = now.timeInMillis - 1000
        dp.show()
    }

    /** Next occurrence of h:m (today, or tomorrow if already passed). */
    private fun at(h: Int, m: Int): Long {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    fun showNotification(ctx: Context, m: Memo) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Memo reminders", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            ctx, m.id.toInt(), Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val body = m.text.ifBlank {
            when (m.type) {
                MemoType.VOICE -> "Voice memo (${ShareUtil.formatDuration(m.durationMs)})"
                MemoType.PHOTO -> "Photo memo"
                MemoType.VIDEO -> "Video memo"
                MemoType.PROOF -> "Proof of delivery"
                MemoType.TRIP -> "Trip"
                else -> "Memo"
            }
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("⏰ Reminder ${Categories.label(ctx, m.tag)}".trim())
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "✓ Done", ReminderActionReceiver.pi(ctx, ReminderActionReceiver.DONE, m.id, 0))
            .addAction(0, "10 min", ReminderActionReceiver.pi(ctx, ReminderActionReceiver.SNOOZE, m.id, 1))
            .addAction(0, "Tomorrow", ReminderActionReceiver.pi(ctx, ReminderActionReceiver.TOMORROW, m.id, 2))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(10_000 + m.id.toInt(), n)
        } catch (e: SecurityException) {
            // notifications not allowed
        }
    }

    fun exactAlarmSettingsIntent(ctx: Context): Intent? =
        if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) else null
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val db = MemoDb(ctx)
        val m = db.get(id) ?: return
        Reminders.showNotification(ctx, m)
        db.update(m.copy(remindAt = 0))
        try { Recurring.process(ctx) } catch (e: Exception) {}
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Reminders.rescheduleAll(ctx)
        try {
            Recurring.process(ctx)
            DailyCheck.schedule(ctx)
            DebtReminders.rescheduleAll(ctx)
            Summaries.schedule(ctx)
            GeoReminders.registerAll(ctx)
            AutoBackup.schedule(ctx)
        } catch (e: Exception) {
        }
        if (Prefs.bubbleOn(ctx) && Settings.canDrawOverlays(ctx)) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    ctx, Intent(ctx, BubbleService::class.java)
                )
            } catch (e: Exception) {
                // not allowed right now
            }
        }
    }
}
