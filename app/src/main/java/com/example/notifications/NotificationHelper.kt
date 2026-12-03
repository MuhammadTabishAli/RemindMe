package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.TaskAlertMode
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TodoTask

object NotificationHelper {

    const val CHANNEL_REMINDERS_ALARM = "remindme_reminders_alarm_v1"
    const val CHANNEL_REMINDERS_SILENT = "remindme_reminders_silent_v2"
    const val CHANNEL_REMINDERS_BANNER = "remindme_reminders_banner_v1"
    const val CHANNEL_MORNING_SUMMARY = "remindme_morning_summary_v2"
    const val MORNING_NOTIFICATION_ID = 9001
    private const val TEST_ALERT_NOTIFICATION_ID = 9002

    private val ALARM_VIBRATION_PATTERN = longArrayOf(0L, 450L, 180L, 450L, 180L, 600L)
    private val SILENT_VIBRATION_PATTERN = longArrayOf(0L, 280L, 140L, 280L, 140L, 420L)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val alarmSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val alarmAudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val alarmChannel = NotificationChannel(
            CHANNEL_REMINDERS_ALARM,
            "RemindMe2 Alarm Alerts (Sound)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Loud ringing alarm alerts with vibration for urgent reminders."
            setSound(alarmSoundUri, alarmAudioAttributes)
            enableVibration(true)
            vibrationPattern = ALARM_VIBRATION_PATTERN
            setShowBadge(true)
        }

        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS_SILENT,
            "RemindMe2 Silent Vibrating Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority silent vibration-only alerts for scheduled tasks."
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = SILENT_VIBRATION_PATTERN
            setShowBadge(true)
        }

        val bannerChannel = NotificationChannel(
            CHANNEL_REMINDERS_BANNER,
            "RemindMe2 Standard Notifications",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Standard notification banners without alarm ringtone or heavy vibration."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(true)
        }

        val summaryChannel = NotificationChannel(
            CHANNEL_MORNING_SUMMARY,
            "RemindMe2 Morning Summary",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily morning silent summary of pending tasks."
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 220L)
            setShowBadge(true)
        }

        manager.createNotificationChannel(alarmChannel)
        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(bannerChannel)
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
        recurrence: TaskRecurrence,
        alertMode: TaskAlertMode = TaskAlertMode.SILENT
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

        val channelId = when (alertMode) {
            TaskAlertMode.ALARM -> CHANNEL_REMINDERS_ALARM
            TaskAlertMode.SILENT -> CHANNEL_REMINDERS_SILENT
            TaskAlertMode.NOTIFICATION -> CHANNEL_REMINDERS_BANNER
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("RemindMe2: $title")
            .setContentText(subText)
            .setSubText(alertMode.modalLabel)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Done", completeAction)
            .addAction(0, "+10 Min", snooze10mAction)
            .addAction(0, "+1 Hour", snooze1hAction)

        when (alertMode) {
            TaskAlertMode.ALARM -> {
                val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val fullScreenIntent = PendingIntent.getActivity(
                    context,
                    notifId + 1,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setFullScreenIntent(fullScreenIntent, true)
                    .setSilent(false)
                    .setSound(alarmSound)
                    .setVibrate(ALARM_VIBRATION_PATTERN)
            }
            TaskAlertMode.SILENT -> {
                builder
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setSilent(false)
                    .setSound(null)
                    .setVibrate(SILENT_VIBRATION_PATTERN)
            }
            TaskAlertMode.NOTIFICATION -> {
                builder
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setSilent(true)
                    .setSound(null)
            }
        }

        val notification = builder.build().apply {
            if (alertMode == TaskAlertMode.ALARM) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }

        try {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        } catch (_: SecurityException) {
        }
    }

    fun previewAlertMode(context: Context, alertMode: TaskAlertMode) {
        ensureChannels(context)
        when (alertMode) {
            TaskAlertMode.ALARM -> {
                triggerVibration(context, ALARM_VIBRATION_PATTERN)
                playBriefAlarmTone(context)
            }
            TaskAlertMode.SILENT -> {
                triggerVibration(context, SILENT_VIBRATION_PATTERN)
            }
            TaskAlertMode.NOTIFICATION -> Unit
        }

        if (hasNotificationPermission(context)) {
            val channelId = when (alertMode) {
                TaskAlertMode.ALARM -> CHANNEL_REMINDERS_ALARM
                TaskAlertMode.SILENT -> CHANNEL_REMINDERS_SILENT
                TaskAlertMode.NOTIFICATION -> CHANNEL_REMINDERS_BANNER
            }
            val openAppIntent = PendingIntent.getActivity(
                context,
                TEST_ALERT_NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val preview = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("RemindMe2 ${alertMode.badgeLabel} Test")
                .setContentText(alertMode.description)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setSilent(alertMode != TaskAlertMode.ALARM)
                .setAutoCancel(true)
                .setContentIntent(openAppIntent)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(TEST_ALERT_NOTIFICATION_ID, preview)
            } catch (_: SecurityException) {
            }
        }
    }

    private fun playBriefAlarmTone(context: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return
            val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = false
            }
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            ringtone.play()
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    if (ringtone.isPlaying) ringtone.stop()
                }
            }, 2_200L)
        } catch (_: Exception) {
        }
    }

    private fun triggerVibration(context: Context, pattern: LongArray) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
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
            "Tap the mic in RemindMe2 anytime to add a new task."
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
                inboxStyle.setSummaryText("+${pendingTasks.size - 5} more tasks in RemindMe2")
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
