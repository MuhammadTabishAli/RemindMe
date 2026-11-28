package com.example.notifications

import android.Manifest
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
import com.example.MainActivity
import com.example.R
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TodoTask

object NotificationHelper {

    const val CHANNEL_REMINDERS_SILENT = "remindme_reminders_silent_v2"
    const val CHANNEL_MORNING_SUMMARY = "remindme_morning_summary_v2"
    const val MORNING_NOTIFICATION_ID = 9001

    private val VIBRATION_PATTERN = longArrayOf(0L, 280L, 140L, 280L, 140L, 420L)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS_SILENT,
            "RemindMe Silent Vibrating Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority silent vibration-only alerts for scheduled tasks."
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = VIBRATION_PATTERN
            setShowBadge(true)
        }

        val summaryChannel = NotificationChannel(
            CHANNEL_MORNING_SUMMARY,
            "RemindMe Morning Summary",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily morning silent summary of pending tasks."
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 220L)
            setShowBadge(true)
        }

        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(summaryChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showTaskReminder(
        context: Context,
        taskId: String,
        title: String,
        categoryLabel: String,
        priority: TaskPriority,
        recurrence: TaskRecurrence
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val notifId = taskId.hashCode()
        val openAppIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val completeAction = PendingIntent.getBroadcast(
            context,
            (taskId + "_done").hashCode(),
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_COMPLETE
                putExtra(ReminderActionReceiver.EXTRA_TASK_ID, taskId)
                putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze10mAction = PendingIntent.getBroadcast(
            context,
            (taskId + "_10m").hashCode(),
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_SNOOZE_10M
                putExtra(ReminderActionReceiver.EXTRA_TASK_ID, taskId)
                putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze1hAction = PendingIntent.getBroadcast(
            context,
            (taskId + "_1h").hashCode(),
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_SNOOZE_1H
                putExtra(ReminderActionReceiver.EXTRA_TASK_ID, taskId)
                putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val recurrenceTag = if (recurrence != TaskRecurrence.NONE) " • ${recurrence.label}" else ""
        val subText = "$categoryLabel • ${priority.label}$recurrenceTag"

        val builder = NotificationCompat.Builder(context, CHANNEL_REMINDERS_SILENT)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("RemindMe: $title")
            .setContentText(subText)
            .setSubText("Silent Vibrating Reminder")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setSilent(false)
            .setSound(null)
            .setVibrate(VIBRATION_PATTERN)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Done", completeAction)
            .addAction(0, "+10 Min", snooze10mAction)
            .addAction(0, "+1 Hour", snooze1hAction)

        try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun showMorningSummary(context: Context, pendingTasks: List<TodoTask>) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val openAppIntent = PendingIntent.getActivity(
            context,
            MORNING_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (pendingTasks.isEmpty()) {
            "Good Morning! No pending tasks today"
        } else {
            "Good Morning! ${pendingTasks.size} pending ${if (pendingTasks.size == 1) "task" else "tasks"}"
        }

        val summaryLine = if (pendingTasks.isEmpty()) {
            "Tap the mic in RemindMe anytime to add a new task."
        } else {
            pendingTasks.take(3).joinToString(" • ") { it.title }
        }

        val inboxStyle = NotificationCompat.InboxStyle().setBigContentTitle(title)
        if (pendingTasks.isEmpty()) {
            inboxStyle.addLine("Your schedule is clear for today.")
        } else {
            pendingTasks.take(5).forEach { task ->
                inboxStyle.addLine("• ${task.title} (${task.taskPriority.label})")
            }
            if (pendingTasks.size > 5) {
                inboxStyle.setSummaryText("+${pendingTasks.size - 5} more tasks in RemindMe")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_MORNING_SUMMARY)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(inboxStyle)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSound(null)
            .setVibrate(longArrayOf(0L, 220L, 120L, 220L))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)

        try {
            NotificationManagerCompat.from(context).notify(MORNING_NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun cancelNotification(context: Context, notifId: Int) {
        NotificationManagerCompat.from(context).cancel(notifId)
    }
}
